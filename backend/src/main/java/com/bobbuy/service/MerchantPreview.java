package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.OrderLine;
import com.bobbuy.service.MerchantProductLookup.Choice;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class MerchantPreview {
    public record Request(UUID profileId, Long tripId, Long orderId, String text, List<Long> messageIds, UUID pasteEventId) {
        public Request(UUID profileId, Long tripId, Long orderId, String text, List<Long> messageIds) {
            this(profileId, tripId, orderId, text, messageIds, null);
        }
    }
    public record PasteEvent(UUID pasteEventId, String binding) {}
    private static final MerchantOperations.Operation<Request,PasteEvent> PASTE =
        new MerchantOperations.Operation<>("preview-paste",PasteEvent.class);
    public record Result(UUID profileId, Long tripId, Long orderId, Long orderRevision, String currency,
                         String source, boolean aiAvailable, List<Original> originals, List<Fragment> fragments, UUID pasteEventId,
                         MerchantAmendments.State amendment) {}
    public record Original(Long messageId, String sourceKey, String text) {}
    public record Fragment(Long messageId, String sourceKey, UUID fragmentId, String text, String action,
                           Integer quantity, String unit, String query, String productId,
                           List<Choice> candidates, String review, List<Change> changes) {}
    public record Change(String productId, Long lineId, int original, int purchased, int before,
                         int after, int deltaFromOriginal, int remaining) {}

    private static final Pattern AMOUNT = Pattern.compile(
        "([0-9]+|[零一二两三四五六七八九十]+)\\s*(盒|箱|瓶|袋|包|个|份|件|套|罐|支|桶|提|杯|块|斤|公斤|千克|克|kg|g)");
    private static final Pattern SWAP = Pattern.compile("换成|换为");
    private static final Pattern COMMAND = Pattern.compile(
        "(改为总共|改成一共|帮我拿|给我拿|再加|加购|再来|也来|少要|减少|减掉|一共|总共|改成|改为|改共|只要|拿|要|加|减|来)$");
    private final MerchantPreviewSource sources;
    private final MerchantProductLookup lookup;
    private final LlmGateway ai;
    private final MerchantOperations operations;
    private final MerchantAmendments amendments;

    public MerchantPreview(MerchantPreviewSource sources, MerchantProductLookup lookup, LlmGateway ai, MerchantOperations operations,
                           MerchantAmendments amendments) {
        this.amendments = amendments;
        this.sources = sources;
        this.lookup = lookup;
        this.ai = ai;
        this.operations = operations;
    }

    // A3 records an immutable input binding without persisting unconfirmed text.
    public UUID registerPaste(UUID key, Request request) {
        if (key == null || request == null || request.profileId() == null || request.pasteEventId() != null
                || request.messageIds() != null || request.text() == null || request.text().isBlank()
                || request.text().length() > 4000) throw invalid();
        var snapshot = sources.read(request);
        return operations.execute(PASTE,key,request,
            () -> new PasteEvent(key,binding(snapshot.merchant(),request)), event -> {
                if (!event.binding().equals(binding(snapshot.merchant(),request))) throw new MerchantOperations.Conflict();
            }).pasteEventId();
    }

    private static String binding(long merchant, Request request) {
        return digest(merchant + "/" + request.profileId() + "/" + request.tripId() + "/"
            + request.orderId() + "/" + request.text());
    }

    public Result preview(Request request) {
        return resolve(request, true);
    }

    // Confirm under the writer locks without making an external model call.
    Result resolve(Request request, boolean useModel) {
        if (request == null || request.profileId() == null || (request.text() == null) == (request.messageIds() == null))
            throw invalid();
        var ids = request.messageIds();
        if (ids != null && (ids.isEmpty() || ids.size() > 20 || ids.stream().anyMatch(id -> id == null || id <= 0)))
            throw invalid();
        var snapshot = sources.read(request);
        if (request.pasteEventId() != null) {
            if (ids != null) throw invalid();
            operations.result(PASTE,request.pasteEventId(),event -> {
                if (!request.pasteEventId().equals(event.pasteEventId())
                        || !event.binding().equals(binding(snapshot.merchant(),request))) throw invalid();
            });
        }
        var order = snapshot.order();
        var amendment = order == null ? null : amendments.snapshot(order,snapshot.merchant());
        var basket = new Basket(order == null ? List.of() : order.getLines(),amendment);
        String currency = order == null ? "JPY" : order.getCurrency();
        var parts = new LinkedHashMap<UUID,Part>();
        var originals = new ArrayList<Original>();
        var input = new StringJoiner("\n");
        for (var message : snapshot.messages()) {
            String raw = message.text();
            if (raw == null || raw.isBlank() || raw.length() > 4000) throw invalid();
            input.add(raw);
            if (input.length() > 4000) throw invalid();
            String identity = message.id() != null ? "/chat/" + message.id()
                : request.pasteEventId() != null ? "/paste-event/" + request.pasteEventId() : "/paste/" + raw;
            String key = digest(snapshot.merchant() + "/" + request.profileId() + identity);
            originals.add(new Original(message.id(), key, raw));
            int index = 0;
            for (String clause : raw.split("[，,。；;\\r\\n]+")) {
                if (clause.isBlank()) continue;
                var id = UUID.nameUUIDFromBytes((key + "/" + index++).getBytes(StandardCharsets.UTF_8));
                parts.putIfAbsent(id, new Part(message.id(), key, id, clause));
                if (parts.size() > 20) throw invalid();
            }
        }
        if (parts.isEmpty()) throw invalid();
        Optional<List<String>> hints = useModel ? hints(input.toString()) : Optional.empty();
        var result = new ArrayList<Fragment>();
        for (var part : parts.values())
            result.add(resolve(part, basket, currency, hints.orElse(List.of())));
        return new Result(request.profileId(), request.tripId(), request.orderId(),
            order == null ? null : order.getOrderRevision(), currency, ids == null ? "PASTE" : "CHAT",
            hints.isPresent(), originals, result, request.pasteEventId(),amendment);
    }

    private record Part(Long message, String source, UUID id, String text) {}

    private Optional<List<String>> hints(String text) {
        try {
            return ai.parseItems(text).map(items -> items.stream().filter(Objects::nonNull)
                .map(item -> item.get("name")).filter(String.class::isInstance).map(String.class::cast)
                .filter(name -> !name.isBlank() && name.length() <= 100 && text.contains(name))
                .distinct().limit(40).toList());
        } catch (RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    private Fragment resolve(Part part, Basket basket, String currency, List<String> hints) {
        String text = part.text().strip();
        String[] swap = SWAP.split(text, -1);
        String target = swap[swap.length - 1].strip();
        var amount = AMOUNT.matcher(target);
        boolean found = amount.find();
        Integer quantity = found ? number(amount.group(1)) : null;
        String unit = found ? amount.group(2) : null;
        // Parse a command immediately before the amount. Never remove words inside a product label.
        String label = (found ? target.substring(0,amount.start()) : target).strip();
        String tail = found ? target.substring(amount.end()).strip() : "";
        String name = label;
        String action = "ADD";
        boolean conflict = false;
        var command = COMMAND.matcher(label);
        if (found && command.find()) {
            name = label.substring(0,command.start()).strip();
            action = switch (command.group()) {
                case "减", "减少", "减掉", "少要" -> "REMOVE";
                case "改为总共", "改成一共", "一共", "总共", "改成", "改为", "改共", "只要" -> "SET";
                default -> "ADD";
            };
            conflict = COMMAND.matcher(name).find();
        } else if (!found && (label.startsWith("取消") || label.endsWith("不要了"))) {
            action = "CANCEL";
            name = label.replaceFirst("^取消|不要了$","").strip();
        }
        if (!tail.matches("[了吧的]?")) {
            if (name.isEmpty() && action.equals("ADD")) name = tail;
            else conflict = true;
        }
        if (swap.length > 1) {
            conflict |= !action.equals("ADD");
            action = "SWAP";
        }
        // B1 also matches substrings. A literal product hit makes a competing command unsafe.
        String literal = swap.length > 1 ? text.substring(0,text.length()-target.length()) + label : label;
        var literalPage = !literal.equals(name) && !name.isEmpty() && literal.length() <= 100 && !literal.isEmpty()
            ? lookup.search(literal,0,8,currency,null) : null;
        if (literalPage != null && literalPage.total() > 0) {
            name = literal;
            conflict = true;
        }
        var names = hints.stream().filter(target::contains).toList();
        String prior = swap.length > 1 ? basket.identify(swap[0].replaceFirst("^把","").strip()) : null;
        String implicit = name.isEmpty() && swap.length == 1 ? basket.identify("") : null;
        var page = literalPage != null && literalPage.total() > 0 ? literalPage
            : name.isEmpty() && implicit == null || name.length() > 100
            ? new MerchantProductLookup.Page(List.of(),0,false) : lookup.search(name,0,8,currency,implicit);
        // AI may suggest a search term, but dropping qualifiers requires review.
        boolean suggested = page.total() == 0 && names.size() == 1 && !name.equals(names.get(0));
        if (suggested) page = lookup.search(names.get(0),0,8,currency,null);
        Choice choice = page.total() == 1 ? page.items().get(0) : null;
        String review = null;
        if (conflict || swap.length > 2 || names.size() > 1 || found && amount.find()
                || text.matches(".*(或者|还是|不要[^了]|[?？]|[0-9]\\.[0-9]).*")) review = "INTENT";
        else if (suggested && choice != null) review = "SPEC";
        else if (choice == null) review = page.total() > 1 ? "SPEC" : name.isEmpty() ? "REFERENCE" : "UNMATCHED";
        else if (choice.reason() != null) review = choice.reason();
        else if (action.equals("SWAP") && (prior == null || prior.equals(choice.id()))) review = "REFERENCE";
        else if (action.equals("CANCEL") && found) review = "INTENT";
        else if (!action.equals("CANCEL") && (quantity == null || quantity < 1)) review = "QUANTITY";
        else if (!action.equals("CANCEL") && !unit.equals(choice.unit())) review = "UNIT";
        else if (basket.ambiguous(choice.id()) || prior != null && basket.ambiguous(prior)) review = "LINE";
        else if (!basket.compatible(choice)) review = "UNIT";

        var changes = new ArrayList<Change>();
        if (review == null) {
            String id = choice.id();
            int before = basket.current(id);
            int after = switch (action) {
                case "CANCEL" -> 0;
                case "SET" -> quantity;
                case "REMOVE" -> before - quantity;
                default -> before + quantity;
            };
            if (prior != null) changes.add(basket.change(prior,0));
            changes.add(basket.change(id,after));
            if (action.equals("CANCEL") && before == 0) review = "REFERENCE";
            else if (changes.stream().anyMatch(c -> c.after() < 0 || c.after() > 99)) review = "RANGE";
            else if (changes.stream().anyMatch(c -> c.remaining() < 0)) review = "PURCHASED";
            if (review == null) basket.apply(changes,choice);
            else changes.clear();
        }
        if (review != null) basket.unresolved = true;
        return new Fragment(part.message(),part.source(),part.id(),part.text(),action,quantity,unit,name,
            review == null ? choice.id() : null,page.items(),review,changes);
    }

    private static class Basket {
        private final Map<String,OrderLine> originals = new HashMap<>();
        private final Set<String> duplicates = new HashSet<>();
        private final Map<String,Integer> totals = new HashMap<>();
        private final Map<String,Set<String>> names = new HashMap<>();
        private String last;
        private boolean unresolved;

        private final Map<Long,MerchantAmendments.Row> balances = new HashMap<>();
        Basket(List<OrderLine> lines,MerchantAmendments.State state) {
            if (state != null) state.rows().forEach(row -> balances.put(row.lineId(),row));
            for (var line : lines) {
                String id = line.getSkuId();
                if (id == null) continue;
                if (originals.put(id,line) != null) duplicates.add(id);
                totals.put(id,line.getQuantity());
                var labels = new HashSet<>(line.getNames().values());
                labels.add(line.getItemName());
                names.put(id,labels);
            }
        }

        boolean ambiguous(String id) { return duplicates.contains(id); }
        boolean compatible(Choice choice) {
            var line = originals.get(choice.id());
            return line == null || line.getSaleUnit() == null || line.getSaleUnit().equals(choice.unit());
        }
        int current(String id) { return totals.getOrDefault(id,0); }
        String identify(String name) {
            if (name.isEmpty() && unresolved) return null;
            if (name.isEmpty() && last != null) return last;
            var ids = totals.keySet().stream().filter(id -> current(id) > 0 &&
                (name.isEmpty() || names.get(id).contains(name) || id.equals(name))).toList();
            return ids.size() == 1 ? ids.get(0) : null;
        }
        Change change(String id, int after) {
            var line = originals.get(id);
            int original = line == null ? 0 : line.getQuantity();
            var balance = line == null ? null : balances.get(line.getId());
            int purchased = balance != null ? balance.allocated() : line == null ? 0 : line.getPurchasedQuantity();
            int shortage = balance == null ? 0 : balance.shortage();
            return new Change(id,line == null ? null : line.getId(),original,purchased,current(id),
                after,after-original,after-purchased-shortage);
        }
        void apply(List<Change> changes, Choice choice) {
            for (var change : changes) totals.put(change.productId(),change.after());
            names.computeIfAbsent(choice.id(),id -> new HashSet<>()).addAll(choice.name().values());
            unresolved = false;
            last = current(choice.id()) > 0 ? choice.id() : null;
        }
    }

    private static Integer number(String value) {
        String digits = "零一二三四五六七八九";
        value = value.replace('两','二');
        if (value.matches("[0-9]{1,2}")) return Integer.valueOf(value);
        if (value.matches("[一二三四五六七八九]?十[一二三四五六七八九]?"))
            return (value.startsWith("十") ? 10 : digits.indexOf(value.charAt(0))*10)
                + (value.endsWith("十") ? 0 : digits.indexOf(value.charAt(value.length()-1)));
        return value.length() == 1 ? digits.indexOf(value) : null;
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ApiException invalid() {
        return new ApiException(ErrorCode.INVALID_REQUEST, "请检查客户和预览原文或消息编号");
    }
}

package com.bobbuy.livecart;

import com.bobbuy.service.LlmGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Splits a free-text purchase list. Matching against the catalog is separate. */
public final class TextRequestParser {
    public record Item(String fragment, String name, int quantity, String unit, String constraints, boolean quantityConfirmed, List<String> hints) {}

    private static final Pattern ITEM_NUMBER = Pattern.compile("\\d{4,}");
    private static final String SEPARATOR = "[\\s,，、;；。.!！？?]";
    private static final Pattern PUNCTUATION_GAP = Pattern.compile(SEPARATOR + "*");
    private static final Pattern LIST_GAP = Pattern.compile(SEPARATOR + "*|" + SEPARATOR + "+and" + SEPARATOR + "+", Pattern.CASE_INSENSITIVE);
    private static final Pattern NEGATION = Pattern.compile("不要|不含|无糖|ではない|なし|not |without|except|或者|或是|代替|instead|either|もしくは");

    private TextRequestParser() {}

    public static List<Item> parse(String text, boolean recognize, LlmGateway llm, ObjectMapper json) {
        if (text == null || text.isBlank() || text.length() > 12000) throw LiveCartException.invalid("CART_REQUEST_TEXT_INVALID");
        if (!recognize) return List.of(new Item(text.trim(), text.trim(), 1, null, null, false, List.of()));
        String generated;
        try {
            var response = llm.generate(prompt(text), null, null);
            generated = response == null ? null : response.orElse(null);
        } catch (RuntimeException ex) {
            throw LiveCartException.invalid("CART_REQUEST_RECOGNITION_FAILED");
        }
        if (generated == null || generated.isBlank()) throw LiveCartException.invalid("CART_REQUEST_RECOGNITION_FAILED");
        try {
            JsonNode root = json.readTree(generated.replaceAll("^```(?:json)?\\s*|\\s*```$", ""));
            if (!root.isArray() || root.isEmpty() || root.size() > 30) throw LiveCartException.invalid("CART_REQUEST_RECOGNITION_FAILED");
            List<Item> items = new ArrayList<>();
            int cursor = 0;
            for (JsonNode node : root) {
                String fragment = node.path("fragment").asText("").trim();
                String name = node.path("name").asText("").trim();
                int quantity = node.path("quantity").asInt(1);
                int at = text.indexOf(fragment, cursor);
                if (fragment.isBlank() || name.isBlank() || quantity < 1 || quantity > 99 || at < 0) {
                    throw LiveCartException.invalid("CART_REQUEST_RECOGNITION_FAILED");
                }
                var gap = items.isEmpty() ? PUNCTUATION_GAP : LIST_GAP;
                if (!gap.matcher(text).region(cursor, at).matches()) throw LiveCartException.invalid("CART_REQUEST_RECOGNITION_FAILED");
                cursor = at + fragment.length();
                items.addAll(splitItemNumbers(new Item(fragment, name, quantity, blank(node, "unit"), blank(node, "constraints"),
                    node.path("quantityConfirmed").asBoolean(false), hints(node))));
            }
            if (!PUNCTUATION_GAP.matcher(text).region(cursor, text.length()).matches()) throw LiveCartException.invalid("CART_REQUEST_RECOGNITION_FAILED");
            return items;
        } catch (LiveCartException ex) {
            throw ex;
        } catch (Exception ex) {
            throw LiveCartException.invalid("CART_REQUEST_RECOGNITION_FAILED");
        }
    }

    private static List<Item> splitItemNumbers(Item item) {
        String[] tokens = item.fragment.split("[,，、;；]+");
        boolean hasNumber = false;
        boolean hasWords = false;
        for (String token : tokens) {
            String trimmed = token.trim();
            if (trimmed.isEmpty()) continue;
            if (ITEM_NUMBER.matcher(trimmed).matches()) hasNumber = true;
            else hasWords = true;
        }
        if (!hasNumber || !hasWords) return List.of(item);
        if (NEGATION.matcher(item.fragment).find()) throw LiveCartException.invalid("CART_REQUEST_RECOGNITION_FAILED");
        List<Item> split = new ArrayList<>();
        int textStart = 0;
        var numbers = ITEM_NUMBER.matcher(item.fragment);
        while (numbers.find()) {
            if (!standaloneToken(item.fragment, numbers.start(), numbers.end())) continue;
            addUncertainText(split, item.fragment.substring(textStart, numbers.start()));
            String number = numbers.group();
            split.add(new Item(number, number, 1, null, null, false, List.of()));
            textStart = numbers.end();
        }
        addUncertainText(split, item.fragment.substring(textStart));
        return split.isEmpty() ? List.of(item) : split;
    }

    private static boolean standaloneToken(String fragment, int start, int end) {
        return tokenBoundary(fragment, start, -1) && tokenBoundary(fragment, end, 1);
    }

    private static boolean tokenBoundary(String value, int index, int direction) {
        int cursor = direction < 0 ? index - 1 : index;
        while (cursor >= 0 && cursor < value.length() && Character.isWhitespace(value.charAt(cursor))) cursor += direction;
        return cursor < 0 || cursor >= value.length() || separator(value.charAt(cursor));
    }

    private static boolean separator(char value) {
        return ",，、;；".indexOf(value) >= 0;
    }

    private static void addUncertainText(List<Item> items, String value) {
        String fragment = value.replaceAll("^[\\s,，、;；]+|[\\s,，、;；]+$", "");
        if (!fragment.isEmpty()) items.add(new Item(fragment, fragment, 1, null, null, false, List.of()));
    }

    private static List<String> hints(JsonNode node) {
        List<String> values = new ArrayList<>();
        JsonNode hints = node.path("hints");
        if (hints.isArray()) hints.forEach(hint -> {
            String value = hint.asText("").trim();
            if (!value.isEmpty()) values.add(value);
        });
        return values;
    }

    private static String blank(JsonNode node, String field) {
        String value = node.path(field).asText("").trim();
        return value.isEmpty() ? null : value;
    }

    private static String prompt(String text) {
        return "Split this shopping request into every independent item. Each fragment MUST be an exact non-overlapping substring, "
            + "and together the fragments must cover every non-separator character. Preserve negations, brands and quantities. "
            + "Add short semantic aliases in hints when a literal catalog name may differ, such as kiwi for 猕猴桃. "
            + "Return only a JSON array of {fragment,name,quantity,unit,constraints,quantityConfirmed,hints}. Never invent an item. Request: " + text;
    }
}

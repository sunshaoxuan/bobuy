package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.*;
import com.bobbuy.service.MerchantMultiDrafts.*;
import com.bobbuy.service.MerchantPreview.Change;
import com.bobbuy.service.MerchantPreview.Result;
import com.bobbuy.service.MerchantProductLookup.Choice;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantPreviewConfirmation {
    public record Input(boolean confirmed, Result expected) {}
    public record Receipt(UUID operationId, UUID draftId, Long orderId, long revision) {}
    public record History(Receipt receipt, Result evidence) {}
    public static class Review extends RuntimeException {
        public final Result current;
        Review(String reason, Result current) {
            super(reason);
            this.current = current;
        }
    }
    private static final MerchantOperations.Operation<Input,Receipt> CONFIRM =
        new MerchantOperations.Operation<>("preview-confirm", Receipt.class);

    private final MerchantOperations operations;
    private final MerchantWorkScope scope;
    private final MerchantPreview previews;
    private final MerchantPreviewSource sources;
    private final MerchantMultiDrafts drafts;
    private final OrderWriteCoordinator writers;
    private final TripCustomers customers;
    private final OrderReassignment binding;
    private final JdbcClient db;
    private final ObjectMapper json;
    private final MerchantAmendments amendments;

    public MerchantPreviewConfirmation(MerchantOperations operations, MerchantWorkScope scope,
            MerchantPreview previews, MerchantPreviewSource sources, MerchantMultiDrafts drafts, OrderWriteCoordinator writers,
            TripCustomers customers, OrderReassignment binding, JdbcClient db, ObjectMapper json, MerchantAmendments amendments) {
        this.amendments = amendments;
        this.operations = operations;
        this.scope = scope;
        this.previews = previews;
        this.sources = sources;
        this.drafts = drafts;
        this.writers = writers;
        this.customers = customers;
        this.binding = binding;
        this.db = db;
        this.json = json;
    }

    @Transactional
    public Receipt confirm(UUID key, Input input) {
        if (key == null || input == null || !input.confirmed() || input.expected() == null) throw invalid();
        return operations.execute(CONFIRM,key,input,() -> apply(key,input.expected()),this::authorize);
    }

    private void authorize(Receipt receipt) {
        if (receipt.draftId() != null) drafts.get(receipt.draftId());
        else scope.order(receipt.orderId());
    }

    @Transactional(readOnly = true)
    public History history(UUID key) {
        var receipt = operations.result(CONFIRM,key,this::authorize);
        String payload = db.sql("select evidence_json from bb_preview_confirmation where merchant_id=? and operation_id=?")
            .params(scope.merchant().merchantId(),key).query(String.class).single();
        try {
            Result saved = json.readValue(payload,Result.class);
            sources.read(new MerchantPreview.Request(saved.profileId(),saved.tripId(),saved.orderId(),
                "PASTE".equals(saved.source()) ? saved.originals().get(0).text() : null,
                "CHAT".equals(saved.source()) ? saved.originals().stream()
                    .map(MerchantPreview.Original::messageId).toList() : null));
            return new History(receipt,saved);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable preview evidence");
        }
    }

    private Receipt apply(UUID key, Result expected) {
        if (expected.originals() == null || expected.originals().isEmpty() || expected.originals().size() > 20
                || expected.originals().stream().anyMatch(Objects::isNull) || expected.fragments() == null || expected.fragments().isEmpty()
                || expected.fragments().size() > 20 || expected.profileId() == null) throw invalid();
        boolean paste = "PASTE".equals(expected.source());
        if (paste != (expected.pasteEventId() != null)) throw invalid();
        var request = new MerchantPreview.Request(expected.profileId(),expected.tripId(),expected.orderId(),
            paste ? expected.originals().get(0).text() : null,
            paste ? null : expected.originals().stream().map(MerchantPreview.Original::messageId).toList(),
            expected.pasteEventId());
        long merchant = scope.profile(expected.profileId()).merchantId();
        if (expected.orderId() != null) scope.lockForEdit(expected.orderId());
        else if (expected.tripId() != null) scope.lockForPlacement(expected.tripId());

        // Serialize customer link changes and reload authorized messages before using any client data.
        db.sql("select id from bb_merchant_customer_profile where merchant_id=? and id=? for update")
            .params(merchant,expected.profileId()).query(UUID.class).optional().orElseThrow(this::invalid);
        var ids = new TreeSet<String>();
        for (var f : expected.fragments()) {
            if (f == null || f.changes() == null || f.changes().size() > 2) throw invalid();
            for (var c : f.changes()) {
                if (c == null || c.productId() == null) throw invalid();
                ids.add(c.productId());
            }
        }
        for (var id : ids) db.sql("select id from bb_product where merchant_id=? and id=? for update")
            .params(merchant,id).query(String.class).optional();
        var current = previews.resolve(request,false);
        if (!Objects.equals(current.amendment(),expected.amendment())
                || !Objects.equals(current.orderRevision(),expected.orderRevision())
                || !current.currency().equals(expected.currency()) || !current.source().equals(expected.source())
                || !current.originals().equals(expected.originals()) || !current.fragments().equals(expected.fragments()))
            throw new Review("PREVIEW_CHANGED",current);

        for (var source : current.originals()) {
            if (db.sql("select 1 from bb_preview_source where merchant_id=? and source_key=?")
                    .params(merchant,source.sourceKey()).query(Integer.class).optional().isPresent())
                throw new Review("SOURCE_USED",current);
        }
        var changes = new LinkedHashMap<String,Change>();
        var labels = new HashMap<String,Choice>();
        for (var f : current.fragments()) {
            if (current.amendment()!=null && "PURCHASED".equals(f.review()))
                throw new Review("D4_DISPOSITION_REQUIRED",current);
            if (f.review() != null && current.orderId() != null) throw new Review("FRAGMENT_REVIEW",current);
            for (var change : f.changes()) changes.put(change.productId(),change);
            if (f.productId() != null) labels.put(f.productId(),f.candidates().get(0));
        }
        Receipt receipt;
        if (current.orderId() == null) {
            var created = drafts.create(UUID.randomUUID(),draft(current,changes,labels));
            receipt = new Receipt(key,created.draftId(),null,created.revision());
        } else {
            long revision = current.amendment()==null ? amend(current,changes,labels)
                : amendments.fromPreview(key,current,changes.values(),labels).revision();
            receipt = new Receipt(key,null,current.orderId(),revision);
        }
        recordEvidence(merchant,receipt,current);
        return receipt;
    }

    private Create draft(Result result, Map<String,Change> changes, Map<String,Choice> labels) {
        var fragments = result.fragments().stream().map(f -> new Fragment(f.fragmentId(),f.text())).toList();
        var lines = new ArrayList<Line>();
        for (var c : changes.values()) {
            if (c.after() == 0) continue;
            var label = labels.get(c.productId());
            var refs = result.fragments().stream().filter(f -> f.changes().stream()
                .anyMatch(change -> change.productId().equals(c.productId()))).map(MerchantPreview.Fragment::fragmentId).toList();
            String spec = label.specification() == null ? null : label.specification().values().stream()
                .filter(Objects::nonNull).filter(v -> !v.isBlank()).sorted().findFirst().orElse(null);
            lines.add(new Line(UUID.randomUUID(),refs,c.productId(),spec,c.after(),label.unit(),
                Pricing.PENDING,null,spec == null ? Match.REVIEW : Match.MATCHED));
        }
        return new Create(result.profileId(),result.tripId(),new Content(Source.valueOf(result.source()),
            result.currency(),fragments,lines));
    }

    private long amend(Result result, Map<String,Change> changes, Map<String,Choice> labels) {
        var order = writers.order(result.orderId());
        if (result.tripId() == null || order.isHeld() || order.getDeliveryStatus() != DeliveryStatus.PENDING_DELIVERY
                || order.getStatus() != OrderStatus.NEW && order.getStatus() != OrderStatus.CONFIRMED)
            throw new Review("ORDER_LOCKED",result);
        if (protectedOrder(order.getId()) || order.getLines().stream().anyMatch(l ->
                l.getPurchasedQuantity() != 0 || l.isPickingConfirmed()) || binding.bound(order))
            throw new Review("PURCHASE_OR_PRICING_REVIEW",result);
        for (var line : order.getLines()) {
            if (!Double.isFinite(line.getUnitPrice()) || line.getUnitPrice() <= 0
                    || !result.currency().equals(line.getCurrency())) throw new Review("PRICE_REVIEW",result);
            Choice product = labels.get(line.getSkuId());
            if (product != null && (product.unit() == null || product.unit().isBlank()
                    || !product.unit().equals(line.getSaleUnit() == null ? line.getSpec() : line.getSaleUnit())))
                throw new Review("UNIT_REVIEW",result);
        }
        var edits = changes.values().stream().filter(c -> c.after() != c.original())
            .sorted(Comparator.comparing(c -> c.after() == 0)).toList();
        long removed = edits.stream().filter(c -> c.after() == 0).count();
        long added = edits.stream().filter(c -> c.lineId() == null).count();
        if (edits.isEmpty() || order.getLines().size()+added <= removed) throw new Review("ORDER_REVIEW",result);
        for (var c : edits) {
            TripCustomers.Item addition = null;
            if (c.lineId() == null) {
                var label = labels.get(c.productId());
                if (c.original() != 0 || label == null || label.unit() == null || label.unit().isBlank()
                        || label.price() == null || label.price().signum() <= 0)
                    throw new Review("PRICE_REVIEW",result);
                addition = new TripCustomers.Item(c.productId(),c.after(),label.price().doubleValue());
            }
            customers.change(result.tripId(),order.getId(),new TripCustomers.Change(order.getMerchantProfileId(),
                order.getCustomerId(),order.getOrderRevision(),c.lineId(),c.after(),addition,null));
        }
        return order.getOrderRevision();
    }

    private boolean protectedOrder(long order) {
        return db.sql("""
            select 1 from bb_merchant_multi_draft where order_id=?
            union all select 1 from bb_draft_order_snapshot where order_id=?
            union all select 1 from bb_order_line_ref r join bb_draft_order_snapshot s
              on s.order_id=r.origin_order_id and s.line_id=r.origin_line_id where r.order_id=?
            union all select 1 from bb_request_unit where source_order_id=?
            """).params(order,order,order,order).query(Integer.class).list().size() > 0;
    }

    private void recordEvidence(long merchant, Receipt receipt, Result result) {
        String payload;
        try {
            payload = json.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot record preview");
        }
        db.sql("""
            insert into bb_preview_confirmation(merchant_id,operation_id,profile_id,draft_id,order_id,
                before_revision,after_revision,evidence_json) values (?,?,?,?,?,?,?,?)
            """).params(merchant,receipt.operationId(),result.profileId(),receipt.draftId(),receipt.orderId(),
                result.orderRevision(),receipt.revision(),payload).update();
        for (var source : result.originals()) {
            if (db.sql("""
                insert into bb_preview_source(merchant_id,source_key,message_id,operation_id)
                values (?,?,?,?) on conflict do nothing
                """).params(merchant,source.sourceKey(),source.messageId(),receipt.operationId()).update() != 1)
                throw new Review("SOURCE_USED",result);
        }
        for (var f : result.fragments()) {
            if (db.sql("""
                insert into bb_preview_fragment(merchant_id,fragment_id,source_key)
                values (?,?,?) on conflict do nothing
                """).params(merchant,f.fragmentId(),f.sourceKey()).update() != 1)
                throw new Review("FRAGMENT_USED",result);
        }
    }

    private ApiException invalid() {
        return new ApiException(ErrorCode.INVALID_REQUEST,"error.merchant.draft_invalid");
    }
}

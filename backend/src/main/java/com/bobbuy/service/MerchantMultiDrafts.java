package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.service.MerchantOperations.Operation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantMultiDrafts {
    public enum State { DRAFT, VOIDED, SUBMITTED }
    public enum Pricing { MANUAL, PENDING, DEFAULT, GIFT }
    public enum PriceMode { PIECE, PER_100G }
    public enum Match { MATCHED, UNMATCHED, REVIEW }
    public enum Source { MANUAL, PASTE, CHAT }
    public record Fragment(UUID fragmentId, String text) {}
    public record Line(UUID draftLineId, List<UUID> fragmentIds, String productId, String spec,
                       int quantity, String unit, Pricing pricing, BigDecimal unitPrice, Match match,
                       @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                       PriceMode priceMode,
                       @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                       String giftReason) {
        // Omitted fields retain the original A3 request fingerprint.
        public Line(UUID draftLineId, List<UUID> fragmentIds, String productId, String spec, int quantity,
                    String unit, Pricing pricing, BigDecimal unitPrice, Match match) {
            this(draftLineId, fragmentIds, productId, spec, quantity, unit, pricing, unitPrice, match, null, null);
        }

        public PriceMode mode() { return priceMode == null ? PriceMode.PIECE : priceMode; }
    }
    public record Content(Source source, String currency, List<Fragment> fragments, List<Line> lines) {}
    public record Create(UUID profileId, Long tripId, Content content) {}
    public record Edit(long revision, Content content) {}
    public record VoidInput(long revision, String reason) {}
    private record Change<T>(UUID draftId, T input) {}
    public record Receipt(UUID draftId, long revision, State state) {}
    public record Summary(UUID draftId, UUID profileId, Long tripId, long revision, State state,
                          OffsetDateTime updatedAt, Long orderId) {}
    public record Draft(UUID draftId, UUID profileId, Long tripId, long revision, State state,
                        OffsetDateTime updatedAt, Content content, String voidReason, Long voidBy,
                        OffsetDateTime voidAt, Long orderId) {}

    public static class Conflict extends RuntimeException {
        Conflict(String reason) { super(reason); }
    }

    private static final Operation<Create, Receipt> CREATE = new Operation<>("multi-create", Receipt.class);
    private static final Operation<Change<Edit>, Receipt> EDIT = new Operation<>("multi-edit", Receipt.class);
    private static final Operation<Change<VoidInput>, Receipt> VOID = new Operation<>("multi-void", Receipt.class);

    private final MerchantWorkScope scopes;
    private final MerchantOperations operations;
    private final JdbcClient db;
    private final ProductRepository products;
    private final ObjectMapper json;

    public MerchantMultiDrafts(MerchantWorkScope scopes, MerchantOperations operations, JdbcClient db,
                               ProductRepository products, ObjectMapper json) {
        this.scopes = scopes;
        this.operations = operations;
        this.db = db;
        this.products = products;
        this.json = json;
    }

    @Transactional
    public Receipt create(UUID key, Create input) {
        return operations.execute(CREATE, key, input, () -> {
            long owner = scopes.profile(input.profileId()).merchantId();
            if (input.tripId() != null) scopes.lockForPlacement(input.tripId());
            validate(owner, input.content());
            UUID id = UUID.randomUUID();
            db.sql("""
                insert into bb_merchant_multi_draft(id,merchant_id,profile_id,trip_id,content_json)
                values (?,?,?,?,?)
                """).params(id, owner, input.profileId(), input.tripId(), encode(input.content())).update();
            return new Receipt(id, 1, State.DRAFT);
        }, this::authorize);
    }

    @Transactional
    public Receipt edit(UUID key, UUID id, Edit input) {
        return operations.execute(EDIT, key, new Change<>(id, input), () -> {
            Draft draft = writable(id, input.revision());
            validate(scopes.merchant().merchantId(), input.content());
            db.sql("""
                update bb_merchant_multi_draft set content_json=?, revision=revision+1,
                updated_at=current_timestamp where id=?
                """).params(encode(input.content()), id).update();
            return new Receipt(id, draft.revision()+1, State.DRAFT);
        }, this::authorize);
    }

    @Transactional
    public Receipt voidDraft(UUID key, UUID id, VoidInput input) {
        return operations.execute(VOID, key, new Change<>(id, input), () -> {
            Draft draft = writable(id, input.revision());
            if (blank(input.reason()) || input.reason().length() > 500) throw invalid();
            db.sql("""
                update bb_merchant_multi_draft set state='VOIDED', revision=revision+1,
                updated_at=current_timestamp, void_at=current_timestamp, void_reason=?, void_by=? where id=?
                """).params(input.reason().strip(), scopes.merchant().merchantId(), id).update();
            return new Receipt(id, draft.revision()+1, State.VOIDED);
        }, this::authorize);
    }

    public Receipt result(String action, UUID key) {
        return switch (action) {
            case "create" -> operations.result(CREATE, key, this::authorize);
            case "edit" -> operations.result(EDIT, key, this::authorize);
            case "void" -> operations.result(VOID, key, this::authorize);
            default -> throw invalid();
        };
    }

    private void authorize(Receipt receipt) {
        get(receipt.draftId());
    }

    public Draft get(UUID id) {
        return read(id, false);
    }

    public List<Summary> list(State state, UUID profileId) {
        long owner = scopes.merchant().merchantId();
        if (profileId != null) scopes.profile(profileId);
        String filter = profileId == null ? "" : " and profile_id=:profile";
        var query = db.sql("""
            select id, profile_id, trip_id, revision, state, updated_at, order_id from bb_merchant_multi_draft d
            where merchant_id=:owner and state=:state
            and (trip_id is null or exists (select 1 from bb_trip t where t.id=d.trip_id and t.agent_id=:owner))
            """ + filter + " order by updated_at desc, id")
            .param("owner", owner).param("state", state.name());
        if (profileId != null) query.param("profile", profileId);
        return query.query((r,n) -> new Summary(r.getObject(1, UUID.class), r.getObject(2, UUID.class),
                r.getObject(3, Long.class), r.getLong(4), State.valueOf(r.getString(5)),
                r.getObject(6, OffsetDateTime.class), r.getObject(7, Long.class))).list();
    }

    private Draft read(UUID id, boolean lock) {
        Draft draft = db.sql("select * from bb_merchant_multi_draft where merchant_id=? and id=?"
                + (lock ? " for update" : "")).params(scopes.merchant().merchantId(), id)
                .query(this::map).optional().orElseThrow(this::forbidden);
        scopes.profile(draft.profileId());
        if (draft.tripId() != null && !lock) scopes.legacyTrip(draft.tripId());
        return draft;
    }

    private Draft writable(UUID id, long revision) {
        Draft draft = read(id, true);
        if (draft.tripId() != null) scopes.lockForPlacement(draft.tripId());
        return checkRevision(draft, revision);
    }

    Draft checkRevision(Draft draft, long revision) {
        if (draft.state() != State.DRAFT) throw new Conflict("DRAFT_" + draft.state());
        if (draft.revision() != revision) throw new Conflict("DRAFT_REVISION");
        return draft;
    }

    // Serialize different A3 keys on the same draft before checking terminal state.
    @Transactional(propagation = Propagation.MANDATORY)
    public Draft lockForSubmissionOrReplay(UUID id, long revision) {
        Draft draft = read(id, true);
        if (draft.state() == State.SUBMITTED) {
            if (draft.tripId() != null) scopes.legacyTrip(draft.tripId());
            if (draft.revision() != revision + 1) throw new Conflict("DRAFT_REVISION");
            return draft;
        }
        return lockForSubmission(id, revision);
    }

    /** Caller owns the A3 submission transaction, order creation and complete line registration. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Draft lockForSubmission(UUID id, long revision) {
        Draft draft = writable(id, revision);
        if (draft.content().lines().isEmpty()) throw invalid();
        validate(scopes.merchant().merchantId(), draft.content());
        return draft;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Receipt markSubmitted(UUID id, long revision, long orderId) {
        Draft draft = writable(id, revision);
        if (draft.content().lines().isEmpty()) throw invalid();
        var order = scopes.lockForEdit(orderId);
        if (!draft.profileId().equals(order.profileId()) || !Objects.equals(draft.tripId(), order.tripId()))
            throw forbidden();
        db.sql("""
            update bb_merchant_multi_draft set state='SUBMITTED', order_id=?, revision=revision+1,
            updated_at=current_timestamp where id=?
            """).params(orderId, id).update();
        return new Receipt(id, revision+1, State.SUBMITTED);
    }

    private void validate(long owner, Content content) {
        validate(owner,content,false);
    }

    void validate(long owner, Content content, boolean incomplete) {
        if (content == null || content.source() == null || content.currency() == null
                || !content.currency().matches("[A-Z]{3}") || content.fragments() == null
                || content.lines() == null) throw invalid();
        Set<UUID> fragments = new HashSet<>();
        for (Fragment f : content.fragments()) {
            if (f == null || f.fragmentId() == null || !fragments.add(f.fragmentId()) || blank(f.text()))
                throw invalid();
        }
        Set<UUID> lines = new HashSet<>();
        Set<String> ids = new HashSet<>();
        for (Line line : content.lines()) {
            if (line == null || line.draftLineId() == null || !lines.add(line.draftLineId())
                    || line.fragmentIds() == null || !fragments.containsAll(line.fragmentIds())
                    || line.match() == null || line.pricing() == null || line.quantity() < 1
                    || line.quantity() > 99 || (!incomplete && blank(line.unit()))) throw invalid();
            if (line.pricing() == Pricing.GIFT) {
                if (blank(line.giftReason()) || line.giftReason().length() > 500) throw invalid();
            } else if (line.giftReason() != null) throw invalid();
            if (line.pricing() == Pricing.MANUAL) {
                if (line.unitPrice() == null ? !incomplete : line.unitPrice().signum() <= 0) throw invalid();
            } else if (line.unitPrice() != null) throw invalid();
            if (line.productId() != null) {
                if (blank(line.productId()) || line.match() == Match.UNMATCHED) throw invalid();
                ids.add(line.productId());
            } else if (line.match() == Match.MATCHED) throw invalid();
        }
        if (ids.isEmpty()) return;
        var found = products.findAllByMerchantIdAndIdIn(owner, ids);
        if (found.size() != ids.size()) throw forbidden();
        if (found.stream().anyMatch(p -> p.isDeleted() || !content.currency().equals(p.getCurrency())))
            throw invalid();
    }

    private String encode(Content content) {
        try {
            return json.writeValueAsString(content);
        } catch (JsonProcessingException ex) {
            throw invalid();
        }
    }

    private Draft map(ResultSet row, int n) throws SQLException {
        try {
            return new Draft(row.getObject("id", UUID.class), row.getObject("profile_id", UUID.class),
                    row.getObject("trip_id", Long.class), row.getLong("revision"), State.valueOf(row.getString("state")),
                    row.getObject("updated_at", OffsetDateTime.class),
                    json.readValue(row.getString("content_json"), Content.class), row.getString("void_reason"),
                    row.getObject("void_by", Long.class), row.getObject("void_at", OffsetDateTime.class),
                    row.getObject("order_id", Long.class));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unreadable merchant draft");
        }
    }

    private boolean blank(String value) { return value == null || value.isBlank(); }
    private ApiException invalid() { return new ApiException(ErrorCode.INVALID_REQUEST, "error.merchant.draft_invalid"); }
    private ApiException forbidden() { return new ApiException(ErrorCode.FORBIDDEN, "error.merchant.customer_scope"); }
}

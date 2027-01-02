package com.bobbuy.statements;

import static java.lang.Math.*;

import com.bobbuy.fees.FeePreview;
import com.bobbuy.fees.WholeNumber;
import com.bobbuy.service.MerchantOperations;
import com.bobbuy.service.MerchantWorkScope;
import com.bobbuy.statements.StatementPayments.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class Statements {
    public record Ref(@JsonDeserialize(using=WholeNumber.class) Long orderId, UUID allocationId) {}
    public record Draft(List<Ref> items, @JsonDeserialize(contentUsing=WholeNumber.class) Map<String,Long> freightOverrides,
                        @JsonDeserialize(using=WholeNumber.class) Long serviceOverride,
                        @JsonDeserialize(using=WholeNumber.class) Long applyYen, Payment payment) {}
    public record Balance(long version, long yen) {}
    public record Snapshot(long merchantId, UUID profileId, String currency, Balance previous,
                           List<StatementSelection.Share> shares, FeePreview.Line service, List<FeePreview.Line> freight,
                           long goodsYen, List<Existing> existing, Payment payment, StatementAmounts amounts) {}
    public record Preview(Snapshot snapshot, String token) {}
    public record Issue(UUID profile, Draft draft, String token) {}
    public record Post(UUID profile, UUID statementId, @JsonDeserialize(using=WholeNumber.class) Long version,
                       Payment payment) {}
    public record Receipt(UUID profile, UUID statementId, UUID operationId, Balance balance) {}
    public record Detail(UUID statementId, Instant issuedAt, Snapshot snapshot, List<Entry> payments, long received,
                         long outstanding, String state, boolean carriedForward, Balance current) {}
    public static class Conflict extends RuntimeException {
        Conflict(String code) { super(code); }
    }
    static void check(boolean valid, String code) { if (!valid) throw new Conflict(code); }

    private static final MerchantOperations.Operation<Issue,Receipt> ISSUE =
            new MerchantOperations.Operation<>("statement-issue", Receipt.class);
    private static final MerchantOperations.Operation<Post,Receipt> POST =
            new MerchantOperations.Operation<>("statement-payment", Receipt.class);
    private final JdbcTemplate db;
    private final MerchantOperations operations;
    private final MerchantWorkScope scope;
    private final StatementSelection selection;
    private final StatementPayments payments;
    private final ObjectMapper json;

    public Statements(JdbcTemplate db, MerchantOperations operations, MerchantWorkScope scope,
                      StatementSelection selection, StatementPayments payments, ObjectMapper mapper) {
        this.db = db;
        this.operations = operations;
        this.scope = scope;
        this.selection = selection;
        this.payments = payments;
        this.json = mapper.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    }

    private long lock(UUID profile) {
        long merchant = scope.profile(profile).merchantId();
        db.queryForObject("select id from bb_merchant_customer_profile where merchant_id=? and id=? for update",
                UUID.class, merchant, profile);
        return merchant;
    }

    private Balance latest(long merchant, UUID profile) {
        return db.query("""
            select version,closing_yen from bb_statement_event where merchant_id=? and profile_id=?
            order by version desc limit 1
            """, (rs,n) -> new Balance(rs.getLong(1),rs.getLong(2)), merchant, profile)
                .stream().findFirst().orElse(new Balance(0,0));
    }

    public Preview preview(UUID profile, Draft draft) {
        long merchant = lock(profile);
        Balance previous = latest(merchant, profile);
        var selected = selection.resolve(merchant, profile, draft);
        long received = 0;
        if (draft.payment != null) {
            check(draft.payment.kind() == Kind.RECEIVE, "RECEIVE_ONLY");
            received = draft.payment.net();
        }
        for (Existing e : selected.existing()) received = addExact(received, e.yen());
        var fees = selected.fees();
        var amounts = StatementAmounts.calculate(previous.yen, fees.totalYen(), draft.applyYen, received);
        var snapshot = new Snapshot(merchant, profile, "JPY", previous, selected.shares(), fees.service(),
                fees.freight(), fees.goodsYen(), selected.existing(), draft.payment, amounts);
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(encode(snapshot).getBytes(StandardCharsets.UTF_8));
            return new Preview(snapshot, HexFormat.of().formatHex(digest));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public Receipt issue(UUID operation, Issue request) {
        check(operation != null && request != null, "INVALID_ISSUE");
        return operations.execute(ISSUE, operation, request, () -> {
            var confirmed = preview(request.profile, request.draft);
            check(confirmed.token.equals(request.token), "REFRESH_PREVIEW");
            Snapshot s = confirmed.snapshot;
            UUID id = UUID.randomUUID();
            db.update("""
                insert into bb_statement(id,merchant_id,profile_id,currency,total_yen,due_yen,snapshot_json)
                values(?,?,?,'JPY',?,?,?)
                """, id, s.merchantId, s.profileId, s.amounts.total(), s.amounts.due(), encode(s));
            for (var share : s.shares) selection.freeze(id, share);
            for (var line : s.freight) {
                db.update("""
                    insert into bb_statement_visit(statement_id,merchant_id,profile_id,visit_key,yen)
                    values(?,?,?,?,?)
                    """, id, s.merchantId, s.profileId, line.source(), line.finalYen());
            }
            var receipt = event(s.merchantId, s.profileId, id, operation, s.previous, s.amounts.total(), s.amounts.net());
            for (Existing e : s.existing) payments.link(s.merchantId, operation, e);
            if (s.payment != null) payments.append(s.merchantId, id, operation, s.payment);
            return receipt;
        }, this::authorize);
    }

    public Receipt post(UUID operation, Post request) {
        check(operation != null && request != null && request.payment != null && request.version != null, "INVALID_POST");
        return operations.execute(POST, operation, request, () -> {
            long merchant = lock(request.profile);
            var detail = detail(request.profile, request.statementId);
            check(request.version == detail.current.version, "REFRESH_BALANCE");
            long net = request.payment.net();
            if (net > 0) {
                // A previously issued inconsistent statement must not collect more. Allow corrections.
                check(db.queryForObject("""
                        select count(*) from bb_statement_share s join bb_draft_order_gift g
                        on g.order_id=s.order_id and g.line_id=s.line_id where s.statement_id=?
                        """, Long.class, request.statementId) == 0, "GIFT_NOT_CHARGEABLE");
                check(net <= detail.outstanding, "CHECK_REMAINING");
                selection.requireCollection(detail.snapshot.shares);
            }
            var result = event(merchant, request.profile, request.statementId, operation, detail.current, 0, net);
            payments.append(merchant, request.statementId, operation, request.payment);
            return result;
        }, this::authorize);
    }

    private Receipt event(long merchant, UUID profile, UUID id, UUID operation, Balance previous, long charge, long net) {
        long closing = subtractExact(addExact(previous.yen, net), charge);
        long version = incrementExact(previous.version);
        db.update("""
            insert into bb_statement_event(merchant_id,profile_id,version,statement_id,operation_id,
                actor_id,opening_yen,net_yen,charge_yen,closing_yen) values(?,?,?,?,?,?,?,?,?,?)
            """, merchant, profile, version, id, operation, merchant, previous.yen, net, charge, closing);
        return new Receipt(profile, id, operation, new Balance(version,closing));
    }

    private void authorize(Receipt receipt) { scope.profile(receipt.profile); }

    @Transactional(readOnly=true)
    public Receipt result(UUID operation, boolean payment) {
        return operations.result(payment ? POST : ISSUE, operation, this::authorize);
    }

    @Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Detail detail(UUID profile, UUID id) {
        long merchant = scope.profile(profile).merchantId();
        record Stored(Instant at, Snapshot snapshot) {}
        var row = db.query("""
            select issued_at,snapshot_json from bb_statement where merchant_id=? and profile_id=? and id=?
            """, (rs,n) -> new Stored(rs.getTimestamp(1).toInstant(), decode(rs.getString(2))), merchant, profile, id)
                .stream().findFirst().orElseThrow(() -> new Conflict("UNKNOWN_STATEMENT"));
        var entries = payments.history(id);
        long received = entries.stream().mapToLong(Entry::netYen).reduce(0L,Math::addExact);
        long delta = subtractExact(row.snapshot.amounts.due(), received);
        String state = delta < 0 ? "OVERPAID" : delta == 0 ? "SETTLED" : received == 0 ? "UNPAID" : "PARTIAL";
        // Historical shortfalls have already entered the next opening balance.
        boolean carried = db.queryForObject("""
            select count(*) from bb_statement_event where merchant_id=? and profile_id=?
              and charge_yen>0 and version>?
            """, Long.class, merchant, profile, incrementExact(row.snapshot.previous.version)) > 0;
        return new Detail(id, row.at, row.snapshot, entries, received, carried ? 0 : max(0,delta),
                state, carried, latest(merchant,profile));
    }

    @Transactional(readOnly=true)
    public List<UUID> list(UUID profile) {
        return db.queryForList("""
            select statement_id from bb_statement_event where merchant_id=? and profile_id=? and charge_yen>0
            order by version desc
            """, UUID.class, scope.profile(profile).merchantId(), profile);
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException ex) { throw new IllegalStateException(ex); }
    }

    private Snapshot decode(String text) {
        try { return json.readValue(text, Snapshot.class); }
        catch (JsonProcessingException ex) { throw new IllegalStateException(ex); }
    }
}

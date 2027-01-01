package com.bobbuy.statements;

import static com.bobbuy.statements.Statements.check;

import com.bobbuy.fees.WholeNumber;
import com.bobbuy.model.CustomerPaymentLedger;
import com.bobbuy.model.OfflinePaymentMethod;
import com.bobbuy.model.OrderHeader;
import com.bobbuy.repository.CustomerPaymentLedgerRepository;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class StatementPayments {
    public enum Kind { RECEIVE, REFUND, REVERSAL }
    public record Payment(UUID sourceId, Kind kind, OfflinePaymentMethod method,
                          @JsonDeserialize(using=WholeNumber.class) Long tenderYen,
                          @JsonDeserialize(using=WholeNumber.class) Long changeYen,
                          @JsonDeserialize(using=WholeNumber.class) Long originalLedgerId, String reason) {
        long net() {
            check(sourceId != null && kind != null && method != null && tenderYen != null
                    && tenderYen > 0 && tenderYen <= 9_007_199_254_740_991L
                    && changeYen != null && changeYen >= 0 && changeYen < tenderYen
                    && (reason == null || reason.length() <= 255), "INVALID_PAYMENT");
            if (kind == Kind.RECEIVE) {
                check(originalLedgerId == null && (changeYen == 0 || method == OfflinePaymentMethod.CASH),
                        "INVALID_RECEIPT");
                return tenderYen - changeYen;
            }
            check(originalLedgerId != null && changeYen == 0 && reason != null && !reason.isBlank(),
                    "CORRECTION_REFERENCE_REQUIRED");
            return -tenderYen;
        }
    }
    public record Existing(long ledgerId, long yen) {}
    public record Entry(long ledgerId, String source, String kind, String method, long tenderYen, long changeYen,
                        long netYen, Long originalLedgerId, String reason, LocalDateTime occurredAt, long version) {}

    private final JdbcTemplate db;
    private final CustomerPaymentLedgerRepository ledger;

    public StatementPayments(JdbcTemplate db, CustomerPaymentLedgerRepository ledger) {
        this.db = db;
        this.ledger = ledger;
    }

    List<Existing> existing(OrderHeader order) {
        var rows = ledger.findByTripIdAndBusinessIdOrderByCreatedAtAscIdAsc(order.getTripId(), order.getBusinessId());
        var incoming = new ArrayList<Existing>();
        for (var row : rows) {
            check(Objects.equals(order.getCustomerId(), row.getCustomerId()) && row.getCreatedAt() != null
                    && row.getAmount() > 0 && row.getAmount() <= 9_007_199_254_740_991L, "CHECK_OLD_PAYMENT");
            if (db.queryForObject("select count(*) from bb_statement_payment where ledger_id=?",
                    Long.class, row.getId()) == 0) {
                incoming.add(new Existing(row.getId(), BigDecimal.valueOf(row.getAmount()).longValueExact()));
            }
        }
        check(ledger.findUnassignedByBusinessId(order.getBusinessId()).isEmpty(), "CHECK_UNASSIGNED_PAYMENT");
        return incoming;
    }

    void link(long merchant, UUID operation, Existing source) {
        db.update("""
            insert into bb_statement_payment(ledger_id,merchant_id,operation_id,source_key,kind,tender_yen,change_yen)
            values(?,?,?,?,'EXISTING',?,0)
            """, source.ledgerId, merchant, operation, "ledger:" + source.ledgerId, source.yen);
    }

    void append(long merchant, UUID statement, UUID operation, Payment payment) {
        long net = payment.net();
        if (net < 0) {
            var entries = history(statement);
            Entry original = entries.stream().filter(e -> Objects.equals(e.ledgerId, payment.originalLedgerId)
                    && e.netYen > 0).findFirst().orElseThrow(() -> new Statements.Conflict("UNKNOWN_RECEIPT"));
            long remaining = original.netYen;
            for (var e : entries) {
                if (Objects.equals(e.originalLedgerId, original.ledgerId)) remaining = Math.addExact(remaining, e.netYen);
            }
            check(-net <= remaining && (payment.kind != Kind.REVERSAL || -net == remaining),
                    "CORRECTION_EXCEEDS_RECEIPT");
        }
        // Cross-trip receipts belong to a statement, never to a fabricated trip or a single order.
        // Profile ownership is resolved via the event. Do not feed legacy customer-wide aggregation.
        var receipt = ledger.saveAndFlush(new CustomerPaymentLedger(null, "statement:" + statement, null,
                net, payment.method.name(), payment.reason, LocalDateTime.now(), Long.toString(merchant)));
        db.update("""
            insert into bb_statement_payment(ledger_id,merchant_id,operation_id,source_key,kind,tender_yen,
                change_yen,original_id,reason) values (?,?,?,?,?,?,?,?,?)
            """, receipt.getId(), merchant, operation, payment.sourceId.toString(), payment.kind.name(),
                payment.tenderYen, payment.changeYen, payment.originalLedgerId, payment.reason);
    }

    List<Entry> history(UUID id) {
        return db.query("""
            select p.*,l.payment_method,l.created_at,e.version from bb_statement_payment p
            join bb_statement_event e on e.merchant_id=p.merchant_id and e.operation_id=p.operation_id
            join bb_customer_payment_ledger l on l.id=p.ledger_id
            where e.statement_id=? order by e.version,p.ledger_id
            """, (r,n) -> {
                long tender = r.getLong("tender_yen"), change = r.getLong("change_yen");
                var original = r.getObject("original_id", Long.class);
                return new Entry(r.getLong("ledger_id"), r.getString("source_key"), r.getString("kind"),
                        r.getString("payment_method"), tender, change, original == null ? tender - change : -tender,
                        original, r.getString("reason"), r.getTimestamp("created_at").toLocalDateTime(), r.getLong("version"));
            }, id);
    }
}

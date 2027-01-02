package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.service.MerchantPriceRevisions.*;
import com.bobbuy.service.MerchantSharePricing.Detail;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantPriceDesk {
    public record Row(long lineId, String spec, String unit, String mode, boolean gift,
                      Target target, BigDecimal grams, boolean review, boolean refresh, Detail detail) {}
    public record View(String currency, List<Row> rows) {}
    public enum Change { MANUAL, REFRESH, CONFIRM }
    public record Input(Target target, Change action, BigDecimal rate, boolean packageTotal, String reason) {}
    private record Basis(String spec, String unit, String mode, boolean gift) {}
    private final MerchantWorkScope scope;
    private final Optional<MerchantPurchases.Admission> gate;
    private final MerchantPriceRevisions prices;
    private final JdbcClient db;

    public MerchantPriceDesk(MerchantWorkScope scope, Optional<MerchantPurchases.Admission> gate,
                             MerchantPriceRevisions prices, JdbcClient db) {
        this.scope = scope;
        this.gate = gate;
        this.prices = prices;
        this.db = db;
    }

    private boolean allowed(MerchantWorkScope.Scope owner) {
        return owner.tripId() != null && gate.isPresent()
                && gate.get().allowed(owner.merchantId(), owner.tripId());
    }

    private ApiException denied() {
        return new ApiException(ErrorCode.FORBIDDEN, "error.merchant.customer_scope");
    }

    private Map<Long,Basis> lines(long order) {
        var result = new HashMap<Long,Basis>();
        db.sql("""
            select s.line_id,s.spec,s.sale_unit,s.price_mode,g.line_id as gift
            from bb_draft_order_snapshot s left join bb_draft_order_gift g
            on g.order_id=s.order_id and g.line_id=s.line_id where s.order_id=?
            """).param(order).query(r -> { result.put(r.getLong(1),
                    new Basis(r.getString(2),r.getString(3),r.getString(4),r.getObject(5)!=null)); });
        return result;
    }

    @Transactional(readOnly=true)
    public boolean enabled(long order) {
        return allowed(scope.order(order)) && !lines(order).isEmpty();
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public View view(long order) {
        if (!allowed(scope.order(order))) throw denied();
        var lines = lines(order);
        var summary = prices.prices(order);
        return new View(summary.currency().getCurrencyCode(), summary.items().stream().map(item -> {
            var evidence = item.evidence();
            long line = evidence.detail().key().lineId();
            var basis = lines.get(line);
            var unit = evidence.unit();
            return new Row(line,basis.spec,basis.unit,basis.mode,basis.gift,basis.gift ? null : item.target(),
                    unit == null ? null : unit.grams(),unit != null && unit.receiptIssue()!=null,
                    item.needsRefresh(),basis.gift ? null : evidence.detail());
        }).toList());
    }

    @Transactional(readOnly=true)
    public List<Audit> history(long order, long line, UUID allocation) {
        if (!allowed(scope.order(order))) throw denied();
        var basis = lines(order).get(line);
        if (basis == null || basis.gift) throw denied();
        return prices.history(order,line,allocation);
    }

    @Transactional
    public Receipt write(UUID key, Input input) {
        var t = input.target;
        if (t == null || t.allocationId()==null || input.action==null || input.reason==null
                || input.reason.isBlank() || input.reason.length()>500) throw new IllegalArgumentException();
        if (!allowed(scope.lockForEdit(t.orderId()))) throw denied();
        var basis = lines(t.orderId()).get(t.lineId());
        if (basis == null || basis.gift) throw denied();
        if (input.action == Change.MANUAL) {
            if (input.rate==null || input.rate.signum()<=0 || input.rate.scale()>8
                    || input.rate.scale()<0 || input.rate.precision()-input.rate.scale()>16
                    || (input.packageTotal && !"PER_100G".equals(basis.mode))) throw new IllegalArgumentException();
        } else if (input.rate!=null || input.packageTotal) throw new IllegalArgumentException();
        if (input.action==Change.CONFIRM) return prices.confirm(key,t,input.reason);
        return prices.revise(key,new Edit(t,input.rate,input.packageTotal,input.reason));
    }

    @Transactional(readOnly=true)
    public Receipt result(UUID id) {
        var receipt = prices.result(id);
        if (!enabled(receipt.orderId())) throw denied();
        return receipt;
    }
}

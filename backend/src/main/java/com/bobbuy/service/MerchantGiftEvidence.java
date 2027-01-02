package com.bobbuy.service;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** D3 price evidence only. The caller retains its own review, version, freeze and delivery guards. */
@Service
public class MerchantGiftEvidence {
    private final MerchantWorkScope scope;
    private final JdbcClient db;

    public MerchantGiftEvidence(MerchantWorkScope scope, JdbcClient db) {
        this.scope = scope;
        this.db = db;
    }

    @Transactional(readOnly = true)
    public boolean current(long orderId, long lineId, UUID allocationId, MerchantPurchases.Selection unit) {
        long owner = scope.order(orderId).merchantId();
        if (allocationId == null || unit == null || unit.stockUnitId() == null) return false;
        return db.sql("""
            select count(*) from bb_draft_order_gift g
            join bb_order_line_ref r on r.order_id=g.order_id and r.line_id=g.line_id
            join bb_purchase_decision d on d.order_id=r.order_id and d.line_id=r.line_id
            join bb_purchase_allocation a on a.decision_id=d.id
            join bb_stock_unit u on u.id=a.stock_unit_id
            where g.order_id=? and g.line_id=? and not r.inactive and r.merchant_id=? and d.merchant_id=?
              and a.id=? and u.id=? and u.revision=? and u.state='ALLOCATED'
            """).params(orderId, lineId, owner, owner, allocationId, unit.stockUnitId(), unit.revision())
            .query(Long.class).single() == 1L;
    }
}

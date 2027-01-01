package com.bobbuy.service;

import com.bobbuy.model.Category;
import com.bobbuy.model.Product;
import com.bobbuy.model.Trip;
import com.bobbuy.service.MerchantPicking.Portion;
import jakarta.persistence.EntityManager;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MobilePicking {
    public record Row(UUID profileId, String customer, long orderId, long lineId, String categoryId,
                      Map<String,String> category, Map<String,String> product, MerchantPurchases.Item item,
                      int requested, int pending, int shortage, List<Portion> portions) {}
    public record View(boolean legacy, boolean writable, List<Row> rows) {}

    private final MerchantPicking picking;
    private final MerchantWorkScope scope;
    private final MerchantPicking.Evidence evidence;
    private final JdbcClient db;
    private final EntityManager em;

    public MobilePicking(MerchantPicking picking, MerchantWorkScope scope, MerchantPicking.Evidence evidence,
                         JdbcClient db, EntityManager em) {
        this.picking = picking;
        this.scope = scope;
        this.evidence = evidence;
        this.db = db;
        this.em = em;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public View view(long tripId) {
        long owner = scope.legacyTrip(tripId).merchantId();
        boolean admitted = picking.admitted(owner,tripId);
        // A converted trip stays on the read-only board even after revoking admission.
        if (!admitted && db.sql("""
            select id from bb_merchant_multi_draft where merchant_id=? and trip_id=? and state='SUBMITTED' limit 1
            """).params(owner,tripId).query(UUID.class).optional().isEmpty())
            return new View(true,false,List.of());
        Trip trip = em.find(Trip.class,tripId);
        boolean writable = admitted && !evidence.missingDeliveryFacts() && !trip.isDeleted()
                && trip.getStatus() != null && !trip.isSettlementFrozen();
        var customers = new HashMap<UUID,String>();
        var rows = new ArrayList<Row>();
        for (var r : picking.board(tripId).rows()) {
            var d = r.demand();
            var b = d.balance();
            var customer = customers.computeIfAbsent(d.profileId(),id -> db.sql("""
                    select alias,profile_number from bb_merchant_customer_profile where merchant_id=? and id=?
                    """).params(owner,id).query((rs,n) -> rs.getString(1)+" #"+rs.getLong(2)).single());
            var product = em.find(Product.class,r.item().productId());
            var category = r.categoryId().isBlank() ? null : em.find(Category.class,r.categoryId());
            rows.add(new Row(d.profileId(),customer,d.target().orderId(),d.target().lineId(),r.categoryId(),
                    category != null && Objects.equals(category.getMerchantId(),owner) ? category.getName() : Map.of(),
                    product != null && Objects.equals(product.getMerchantId(),owner) ? product.getName() : Map.of(),
                    r.item(),b.requested(),b.pending(),b.shortage(),r.portions()));
        }
        return new View(false,writable,List.copyOf(rows));
    }
}

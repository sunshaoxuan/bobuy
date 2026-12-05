package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.Role;
import com.bobbuy.model.OrderHeader;
import com.bobbuy.model.OrderLine;
import com.bobbuy.model.OrderStatus;
import com.bobbuy.model.PaymentStatus;
import com.bobbuy.model.DeliveryStatus;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.UserRepository;
import com.bobbuy.security.MerchantScope;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantOrderDrafts {
    public record Profile(UUID id, String alias, Long accountId) {}
    public record Draft(UUID id, long tripId, UUID profileId, Long accountId, boolean bookable, Long orderId) {}
    public record Create(UUID id, Long tripId, UUID profileId, Long accountId, String newAlias) {}

    private final JdbcClient db;
    private final UserRepository users;
    private final OrderWriteCoordinator writers;
    private final BobbuyStore store;
    private final OrderHeaderRepository orders;

    public MerchantOrderDrafts(JdbcClient db, UserRepository users, OrderWriteCoordinator writers, BobbuyStore store, OrderHeaderRepository orders) {
        this.db = db;
        this.users = users;
        this.writers = writers;
        this.store = store;
        this.orders = orders;
    }

    public List<Profile> profiles() {
        return db.sql("select id,alias,account_id from bb_merchant_customer_profile where merchant_id=? order by created_at,id")
            .param(owner()).query((row,i) -> new Profile(row.getObject(1, UUID.class), row.getString(2), row.getObject(3, Long.class))).list();
    }

    public List<Draft> drafts() {
        return db.sql("""
            select d.id,d.trip_id,d.profile_id,d.account_id,t.status,t.delivery_date,d.order_id
            from bb_merchant_order_draft d join bb_trip t on t.id=d.trip_id
            where d.merchant_id=? order by d.created_at,d.id
            """).param(owner()).query((row,i) -> new Draft(row.getObject(1, UUID.class),row.getLong(2),row.getObject(3, UUID.class),
                row.getObject(4, Long.class), "PUBLISHED".equals(row.getString(5)) && !row.getObject(6, LocalDate.class).isBefore(LocalDate.now()),row.getObject(7,Long.class))).list();
    }

    @Transactional
    public Profile createProfile(UUID id, String alias) {
        long merchant = owner();
        lockMerchant(merchant);
        return createProfile(merchant,id,alias);
    }

    @Transactional
    public Profile link(UUID id, Long accountId) {
        long merchant = owner();
        lockMerchant(merchant);
        Profile current = profile(merchant,id);
        requireAccount(merchant,accountId,true);
        if (Objects.equals(current.accountId(),accountId)) return current;
        if (current.accountId()!=null || db.sql("select count(*) from bb_merchant_customer_profile where merchant_id=? and account_id=?")
                .params(merchant,accountId).query(Integer.class).single()>0) throw invalid();
        db.sql("update bb_merchant_customer_profile set account_id=? where merchant_id=? and id=?").params(accountId,merchant,id).update();
        return new Profile(id,current.alias(),accountId);
    }

    @Transactional
    public Draft create(Create input) {
        long merchant = owner();
        if (input.id()==null || input.tripId()==null || (input.profileId()!=null?1:0)+(input.accountId()!=null?1:0)+(input.newAlias()!=null?1:0)!=1)
            throw invalid();
        var trip = writers.trip(input.tripId());
        if (!Objects.equals(merchant,trip.getAgentId())) throw forbidden();
        lockMerchant(merchant);
        UUID profileId = input.newAlias() == null ? input.profileId() : input.id();
        if (input.newAlias()!=null && !trip.bookableOn(LocalDate.now())) {
            // A saved draft remains replayable after cancellation; cancelled trips accept no new rows.
            if (drafts().stream().noneMatch(d -> d.id().equals(input.id()))) throw invalid();
        }
        if (input.newAlias()!=null) createProfile(merchant,profileId,input.newAlias());
        else if (profileId!=null) profile(merchant,profileId);
        else requireAccount(merchant,input.accountId(),false);
        var match = drafts().stream().filter(d -> d.id().equals(input.id())).findFirst();
        if (match.isPresent()) {
            Draft saved = match.get();
            if (!Objects.equals(saved.tripId(), input.tripId()) || !Objects.equals(saved.profileId(),profileId)
                    || !Objects.equals(saved.accountId(),input.accountId())) throw invalid();
            return saved;
        }
        if (!trip.bookableOn(LocalDate.now())) throw invalid();
        db.sql("insert into bb_merchant_order_draft(id,merchant_id,trip_id,profile_id,account_id) values (?,?,?,?,?)")
            .params(input.id(),merchant,input.tripId(),profileId,input.accountId()).update();
        return new Draft(input.id(),input.tripId(),profileId,input.accountId(),true,null);
    }

    @Transactional
    public OrderHeader submit(UUID id, String productId, int quantity, double unitPrice) {
        long merchant = owner();
        Draft initial = draft(id);
        var trip = writers.trip(initial.tripId());
        if (!Objects.equals(merchant,trip.getAgentId())) throw forbidden();
        lockMerchant(merchant);
        Draft current = draft(id);
        if (current.orderId()!=null) return orders.findById(current.orderId()).orElseThrow(this::invalid);
        if (!trip.bookableOn(LocalDate.now()) || quantity<1 || quantity>99 || !Double.isFinite(unitPrice) || unitPrice<0)
            throw invalid();
        Long account = current.profileId()==null ? current.accountId() : profile(merchant,current.profileId()).accountId();
        if (account!=null) requireAccount(merchant,account,current.profileId()!=null);
        if (productId==null || productId.isBlank()) throw invalid();
        var product = store.getProduct(productId).filter(p -> Objects.equals(p.getMerchantId(),merchant)).orElseThrow(this::forbidden);
        String name = product.getName().getOrDefault("ja-JP",product.getName().values().stream().findFirst().orElse(productId));
        OrderLine line = new OrderLine(productId,name,null,quantity,unitPrice);
        OrderProductSnapshot.capture(line,product);
        OrderHeader header = new OrderHeader("draft-"+id,account,trip.getId());
        header.setMerchantProfileId(current.profileId());
        header.setStatus(OrderStatus.NEW);
        header.setPaymentStatus(PaymentStatus.UNPAID);
        header.setDeliveryStatus(DeliveryStatus.PENDING_DELIVERY);
        header.addLine(line);
        OrderHeader saved = store.upsertOrder(header);
        db.sql("update bb_merchant_order_draft set order_id=? where merchant_id=? and id=?").params(saved.getId(),merchant,id).update();
        return saved;
    }

    private Draft draft(UUID id) {
        return drafts().stream().filter(d -> d.id().equals(id)).findFirst().orElseThrow(this::forbidden);
    }

    private Profile createProfile(long merchant, UUID id, String alias) {
        if (id==null || alias==null || alias.isBlank() || alias.strip().length()>120) throw invalid();
        String normalized = alias.strip();
        Profile existing = profiles().stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
        if (existing!=null) {
            if (!existing.alias().equals(normalized)) throw invalid();
            return existing;
        }
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,?,?)").params(id,merchant,normalized).update();
        return new Profile(id,normalized,null);
    }

    private Profile profile(long merchant, UUID id) {
        return db.sql("select alias,account_id from bb_merchant_customer_profile where merchant_id=? and id=?")
            .params(merchant,id).query((row,i) -> new Profile(id,row.getString(1),row.getObject(2,Long.class))).optional().orElseThrow(this::forbidden);
    }

    private void requireAccount(long merchant, Long account, boolean verified) {
        if (account==null || users.findById(account).filter(user -> user.hasRole(Role.CUSTOMER)
                && (!verified || user.getEmailVerifiedAt()!=null)).isEmpty()) throw forbidden();
        int approved = db.sql("select count(*) from bb_merchant_customer where merchant_id=? and customer_id=? and approved_at is not null")
            .params(merchant,account).query(Integer.class).single();
        if (approved>0) return;
        if (verified || db.sql("select count(*) from bb_order_header o join bb_trip t on t.id=o.trip_id where t.agent_id=? and o.customer_id=?")
                .params(merchant,account).query(Integer.class).single()==0) throw forbidden();
    }

    private void lockMerchant(long merchant) { users.lockById(merchant).orElseThrow(this::forbidden); }

    private long owner() {
        Long id = MerchantScope.current();
        if (id==null) throw forbidden();
        return id;
    }

    private ApiException forbidden() { return new ApiException(ErrorCode.FORBIDDEN,"error.merchant.customer_scope"); }
    private ApiException invalid() { return new ApiException(ErrorCode.INVALID_REQUEST,"error.merchant.draft_invalid"); }
}

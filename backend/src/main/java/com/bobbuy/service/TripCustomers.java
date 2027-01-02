package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.*;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.repository.UserRepository;
import com.bobbuy.security.MerchantScope;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TripCustomers {
    public record Entry(OrderHeader order, UUID profileId, boolean editable) {}
    public record CategoryLabel(String id, Map<String,String> name) {}
    public record View(Trip trip, boolean bookable, List<UUID> members, List<Entry> entries,
                       Map<String,CategoryLabel> categories, Map<Long,String> accounts, TripAdmission.Mode orderMode) {}
    public record Choice(String id, Map<String,String> name, String number, String unit, String currency, double price) {}
    public record Item(String productId, int quantity, Double unitPrice) {}
    public record Create(UUID requestId, UUID profileId, Long accountId, Item item) {}
    public record Change(UUID profileId, Long customerId, Long revision, Long lineId, Integer quantity,
                         Item addition, OrderStatus status) {}

    private final TripAdmission admission;
    private final JdbcClient db;
    private final BobbuyStore store;
    private final OrderWriteCoordinator writers;
    private final MerchantOrderDrafts drafts;
    private final OrderReassignment reassignment;
    private final ProductRepository products;
    private final UserRepository users;
    private final MerchantProductLookup lookup;

    public TripCustomers(JdbcClient db, BobbuyStore store, OrderWriteCoordinator writers,
                         MerchantOrderDrafts drafts, OrderReassignment reassignment, ProductRepository products, UserRepository users,
                         MerchantProductLookup lookup, TripAdmission admission) {
        this.admission = admission;
        this.lookup = lookup;
        this.db = db;
        this.store = store;
        this.writers = writers;
        this.drafts = drafts;
        this.reassignment = reassignment;
        this.products = products;
        this.users = users;
    }

    private Trip owned(long id, boolean lock) {
        Long owner = MerchantScope.current();
        if (owner == null) throw forbidden();
        Trip trip = lock ? writers.trip(id) : store.getTrip(id).orElseThrow(this::forbidden);
        if (!owner.equals(trip.getAgentId())) throw forbidden();
        return trip;
    }

    private List<UUID> members(Trip trip) {
        return db.sql("select profile_id from bb_trip_customer where merchant_id=? and trip_id=?")
            .params(trip.getAgentId(), trip.getId()).query(UUID.class).list();
    }

    private static boolean active(Trip trip) {
        return !trip.isSettlementFrozen() &&
            (trip.getStatus()==TripStatus.PUBLISHED || trip.getStatus()==TripStatus.IN_PROGRESS);
    }

    static boolean canPlaceOrder(Trip trip) {
        return active(trip) && (trip.getStatus()==TripStatus.IN_PROGRESS || trip.bookableOn(LocalDate.now()));
    }

    @Transactional
    public void join(long id, UUID profileId) {
        Trip trip = owned(id, true);
        if (!active(trip)) throw invalid();
        if (members(trip).contains(profileId)) return;
        writers.requireWritableFlow(id);
        if (db.sql("""
            insert into bb_trip_customer(trip_id,merchant_id,profile_id)
            select ?,merchant_id,id from bb_merchant_customer_profile where merchant_id=? and id=?
            """).params(id,trip.getAgentId(),profileId).update() != 1) throw forbidden();
    }

    private boolean editable(Trip trip, OrderHeader order) {
        return active(trip) && !order.isHeld()
            && (order.getStatus()==OrderStatus.NEW || order.getStatus()==OrderStatus.CONFIRMED)
            && order.getLines().stream().noneMatch(l -> l.getPurchasedQuantity()>0 || l.isPickingConfirmed())
            && !reassignment.bound(order);
    }

    @Transactional(readOnly=true)
    public View view(long id) {
        Trip trip = owned(id, false);
        var entries = store.listOrders(id).stream()
            .map(o -> new Entry(o,o.getMerchantProfileId(),editable(trip,o))).toList();
        Set<String> skus = new HashSet<>();
        entries.forEach(e -> e.order().getLines().forEach(l -> {
            if (l.getSkuId()!=null) skus.add(l.getSkuId());
        }));
        Map<String,CategoryLabel> labels = new HashMap<>();
        store.listCategories().forEach(c -> labels.put(c.getId(),new CategoryLabel(c.getId(),c.getName())));
        Map<String,CategoryLabel> categories = new HashMap<>();
        for (Product p : products.findAllById(skus)) {
            if (trip.getAgentId().equals(p.getMerchantId()) && labels.containsKey(p.getCategoryId()))
                categories.put(p.getId(),labels.get(p.getCategoryId()));
        }
        var ids = entries.stream().map(e -> e.order().getCustomerId()).filter(Objects::nonNull).distinct().toList();
        Map<Long,String> accounts = new HashMap<>();
        users.findAllById(ids).forEach(user -> accounts.put(user.getId(),user.getName()));
        return new View(trip,canPlaceOrder(trip),members(trip),entries,categories,accounts,admission.effectiveMode(id));
    }

    public List<Choice> choices(long id) {
        owned(id,false);
        return lookup.catalog().stream()
            .map(p -> new Choice(p.getId(),p.getName(),p.getItemNumber(),p.getSale()==null?null:p.getSale().unit(),
                p.getCurrency(),p.getBasePrice())).toList();
    }

    public MerchantProductLookup.Page search(long id, String q, int page, int size, String currency, String productId) {
        owned(id,false);
        return lookup.search(q,page,size,currency,productId);
    }

    private Product product(Trip trip, Item item) {
        if (item==null || item.productId()==null || item.quantity()<1 || item.quantity()>99
                || item.unitPrice()==null || !Double.isFinite(item.unitPrice()) || item.unitPrice()<0) throw invalid();
        return products.lockById(item.productId())
            .filter(p -> MerchantProductLookup.enabled(p) && trip.getAgentId().equals(p.getMerchantId())).orElseThrow(this::forbidden);
    }

    @Transactional
    public MerchantOrderDrafts.Draft accountDraft(long id, Create input) {
        if (input.accountId()==null || input.profileId()!=null || input.item()!=null) throw invalid();
        return start(owned(id,true),input);
    }

    private MerchantOrderDrafts.Draft start(Trip trip, Create input) {
        long id = trip.getId();
        if (trip.isDeleted()) throw invalid();
        if (!canPlaceOrder(trip)) throw invalid();
        if (input.requestId()==null || (input.profileId()==null)==(input.accountId()==null)) throw invalid();
        boolean joined = input.profileId()!=null && members(trip).contains(input.profileId());
        if (!joined && store.listOrders(id).stream().noneMatch(o -> input.profileId()!=null
                ? input.profileId().equals(o.getMerchantProfileId()) : input.accountId().equals(o.getCustomerId())))
            throw forbidden();
        return drafts.createForTrip(new MerchantOrderDrafts.Create(input.requestId(),id,input.profileId(),input.accountId(),null));
    }

    @Transactional
    public void create(long id, Create input) {
        Trip trip = owned(id,true);
        var draft = start(trip,input);
        Item item = input.item();
        product(trip,item);
        if (draft.orderId()!=null) return;
        drafts.submit(draft.id(),item.productId(),item.quantity(),item.unitPrice(),true);
    }

    @Transactional
    public void change(long id, long orderId, Change input) {
        Trip trip = owned(id,true);
        OrderHeader order = writers.order(orderId);
        if (!Objects.equals(order.getTripId(),id) || !Objects.equals(order.getCustomerId(),input.customerId())
                || !Objects.equals(order.getMerchantProfileId(),input.profileId())) throw forbidden();
        if (input.revision()==null || !input.revision().equals(order.getOrderRevision()))
            throw new org.springframework.orm.ObjectOptimisticLockingFailureException(OrderHeader.class,orderId);
        if ((input.lineId()!=null?1:0)+(input.addition()!=null?1:0)+(input.status()!=null?1:0)!=1) throw invalid();
        if (input.status()!=null) {
            store.updateOrderStatus(orderId,input.status());
            return;
        }
        writers.requireLegacyOrder(order);
        if (!editable(trip,order)) throw invalid();
        OrderLine addition = null;
        if (input.addition()!=null) {
            Item item = input.addition();
            Product p = product(trip,item);
            if (!Objects.equals(order.getCurrency(),p.getCurrency())) throw invalid();
            String name = p.getName().values().stream().findFirst().orElse(p.getId());
            addition = new OrderLine(p.getId(),name,p.getSale()==null?null:p.getSale().unit(),item.quantity(),item.unitPrice());
            addition.setCurrency(p.getCurrency());
            OrderProductSnapshot.capture(addition,p);
        } else {
            OrderLine line = order.getLines().stream().filter(l -> input.lineId().equals(l.getId()))
                .findFirst().orElseThrow(this::invalid);
            if (input.quantity()==null || input.quantity()<0 || input.quantity()>99) throw invalid();
            if (input.quantity()==0) {
                if (order.getLines().size()==1) throw invalid();
                order.getLines().removeIf(l -> input.lineId().equals(l.getId()));
            } else line.setQuantity(input.quantity());
        }
        store.saveTripLines(order,addition);
    }

    private ApiException forbidden() { return new ApiException(ErrorCode.FORBIDDEN,"error.merchant.customer_scope"); }
    private ApiException invalid() { return new ApiException(ErrorCode.INVALID_REQUEST,"error.merchant.draft_invalid"); }
}

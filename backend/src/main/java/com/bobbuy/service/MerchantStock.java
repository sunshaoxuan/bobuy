package com.bobbuy.service;

import com.bobbuy.model.OrderLineRef.Key;
import com.bobbuy.service.MerchantOperations.Operation;
import com.bobbuy.service.MerchantPurchases.*;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Merchant-only inventory. Nothing in this service posts a sale or an expense. */
@Service
public class MerchantStock {
    public record Intake(Purchase purchase, List<Selection> existing, List<MerchantRequests.Selection> requests) {
        public Intake {
            existing = existing == null ? List.of() : List.copyOf(existing);
            requests = requests == null ? List.of() : List.copyOf(requests);
        }
    }
    public record Assign(Selection unit, UUID profileId, String reason) {}
    public enum Action { ADD, RETURN_PUBLIC, KEEP_FOR_CUSTOMER }
    public record DeliveryLine(long orderId, long orderRevision, java.math.BigDecimal price) {}
    public record Move(long tripId, UUID profileId, Target target, List<Selection> units, Action action, String reason,
                       @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                       DeliveryLine deliveryLine) {
        public Move(long tripId, UUID profileId, Target target, List<Selection> units, Action action, String reason) {
            this(tripId,profileId,target,units,action,reason,null);
        }
        public Move { units = List.copyOf(units); }
    }
    public record Receipt(List<Selection> units, MerchantRequests.Receipt requests, Decision decision) {}
    public record Counts(long shared, Map<UUID,Long> reserved) {}
    public record Entry(Stock stock, UUID profileId) {}
    public record Event(long revision, long actorId, UUID operationId, String action, UUID previousProfileId,
                        UUID profileId, UUID requestUnitId, UUID allocationId, String reason, OffsetDateTime at) {}
    public record Allocation(UUID allocationId, long orderId, long lineId, long actorId, OffsetDateTime assignedAt,
                             OffsetDateTime releasedAt) {}
    public record Trace(Entry entry, List<MerchantRequests.Unit> requests, List<Event> events,
                        List<Allocation> allocations) {}

    public record Protection(boolean reviewed, boolean delivered, boolean billed, boolean frozen) {
        boolean mutable() { return !reviewed && !delivered && !billed && !frozen; }
    }

    /** Implement only with order, review, delivery, billing and repricing protections in the same transaction. */
    public interface OrderPort extends RequestLineBridge.Writer {
        default void removeUnbought(UUID key, RequestLineBridge.Withdraw input) { removeUnbought(input); }
        Target createDeliveryLine(UUID key, Move move);
        Protection protection(Stock stock, Target target, Action action);
        void refresh(Move move, Decision decision);
    }

    private static final Operation<Intake,Receipt> RECEIVE = new Operation<>("stock-receive",Receipt.class);
    private static final Operation<Assign,Receipt> ASSIGN = new Operation<>("stock-assign",Receipt.class);
    private static final Operation<Move,Receipt> MOVE = new Operation<>("stock-move",Receipt.class);
    private final MerchantWorkScope scope;
    private final MerchantPurchases purchases;
    private final MerchantRequests requests;
    private final MerchantOperations operations;
    private final RequestLineBridge bridge;
    private final Optional<OrderPort> port;
    private final JdbcClient db;

    public MerchantStock(MerchantWorkScope scope, MerchantPurchases purchases, MerchantRequests requests,
            MerchantOperations operations, RequestLineBridge bridge, Optional<OrderPort> port, JdbcClient db) {
        this.scope=scope;
        this.purchases=purchases;
        this.requests=requests;
        this.operations=operations;
        this.bridge=bridge;
        this.port=port;
        this.db=db;
    }

    private static void require(boolean ok, Object id) {
        if (!ok) throw new Conflict("STOCK_CONFLICT " + id);
    }

    private static void reason(String reason) {
        require(reason != null && !reason.isBlank() && reason.length() <= 500,"REASON");
    }

    private void authorize(Receipt receipt) {
        long owner=scope.merchant().merchantId();
        var ids=receipt.units().stream().map(Selection::stockUnitId).toList();
        require(db.sql("""
            select count(*) from bb_stock_unit u join bb_purchase_line l on l.id=u.purchase_line_id
            join bb_purchase_batch b on b.id=l.batch_id where b.merchant_id=:owner and u.id in (:ids)
            """).param("owner",owner).param("ids",ids).query(Integer.class).single()==ids.size(),"RECEIPT");
        if (receipt.decision()!=null) scope.order(receipt.decision().target().orderId());
    }

    public Receipt result(String action, UUID key) {
        Operation<?,Receipt> op=switch(action) {
            case "receive" -> RECEIVE;
            case "assign" -> ASSIGN;
            case "move" -> MOVE;
            default -> throw new Conflict("STOCK_ACTION");
        };
        return operations.result(op,key,this::authorize);
    }

    @Transactional
    public Receipt receive(UUID key, Intake input) {
        scope.merchant();
        return operations.execute(RECEIVE,key,input,() -> {
            boolean buy=input.purchase()!=null;
            require(buy == input.existing().isEmpty() && input.requests().size()<=500,"SOURCE");
            if (buy) {
                require(input.purchase().lines().size()==1 && input.purchase().purchasedAt()!=null
                        && !input.purchase().purchasedAt().isAfter(java.time.Instant.now()),
                        "PURCHASE");
            }
            require(input.requests().stream().map(MerchantRequests.Selection::requestUnitId)
                    .filter(Objects::nonNull).distinct().count()==input.requests().size(),"DUPLICATE_REQUEST");
            var units=buy ? purchases.registerCustody(key,input.purchase()).units() : input.existing();
            require(!units.isEmpty() && units.size()<=500 && (buy || units.size()<=input.requests().size()),"COUNT");
            var matched=new ArrayList<MerchantRequests.Match>();
            for (int i=0;i<Math.min(units.size(),input.requests().size());i++) {
                var s=units.get(i);
                matched.add(new MerchantRequests.Match(input.requests().get(i),s.stockUnitId(),s.revision()));
            }
            var result=new ArrayList<>(units);
            MerchantRequests.Receipt receipt=null;
            if (!matched.isEmpty()) {
                receipt=requests.allocate(key,new MerchantRequests.Allocation(matched,false,"STOCK_RECEIVE"),
                    (owner,locked,allocation) -> {
                        var byRequest=new HashMap<UUID,MerchantRequests.Unit>();
                        locked.forEach(u -> byRequest.put(u.requestUnitId(),u));
                        var stocks=new HashMap<UUID,Stock>();
                        purchases.lockStock(units.subList(0,matched.size())).forEach(s -> stocks.put(s.unit().stockUnitId(),s));
                        for (int i=0;i<matched.size();i++) {
                            var m=matched.get(i);
                            var request=byRequest.get(m.unit().requestUnitId());
                            var stock=stocks.get(m.stockUnitId());
                            require("AVAILABLE".equals(stock.state()) && stock.allocationId()==null
                                    && linked(m.stockUnitId())==null
                                    && stock.item().productId().equals(request.productId())
                                    && stock.item().unit().equals(request.saleUnit()),m.stockUnitId());
                            result.set(i,hold(key,stock,null,request.profileId(),request.requestUnitId(),"FULFILL","STOCK_RECEIVE"));
                        }
                    });
            }
            return new Receipt(List.copyOf(result),receipt,null);
        },this::authorize);
    }

    private MerchantRequests.Unit linked(UUID stock) {
        return db.sql("select id from bb_request_unit where merchant_id=? and stock_unit_id=?")
                .params(scope.merchant().merchantId(),stock).query(UUID.class).optional().map(requests::get).orElse(null);
    }

    @Transactional
    public Receipt assign(UUID key, Assign change) {
        scope.merchant();
        return operations.execute(ASSIGN,key,change,() -> {
            reason(change.reason());
            require(change.unit()!=null && change.unit().stockUnitId()!=null,"UNIT");
            if (change.profileId()!=null) scope.profile(change.profileId());
            var request=linked(change.unit().stockUnitId());
            var result=new ArrayList<Selection>();
            MerchantRequests.Receipt receipt=null;
            if (request!=null && request.profileId()!=null && !request.profileId().equals(change.profileId())) {
                var match=new MerchantRequests.Match(new MerchantRequests.Selection(request.requestUnitId(),request.revision()),
                        change.unit().stockUnitId(),change.unit().revision());
                receipt=requests.allocate(key,new MerchantRequests.Allocation(List.of(match),true,change.reason()),
                        (owner,locked,input) -> result.add(reassign(key,change,request)));
            } else result.add(reassign(key,change,request));
            return new Receipt(List.copyOf(result),receipt,null);
        },this::authorize);
    }

    private Selection reassign(UUID key, Assign change, MerchantRequests.Unit request) {
        var stock=purchases.lockStock(List.of(change.unit())).get(0);
        var previous=profile(stock);
        require(("AVAILABLE".equals(stock.state()) || "RESERVED".equals(stock.state()))
                && stock.allocationId()==null && !Objects.equals(previous,change.profileId()),stock.unit().stockUnitId());
        return hold(key,stock,previous,change.profileId(),request==null ? null : request.requestUnitId(),"ASSIGN",change.reason());
    }

    private UUID profile(Stock stock) {
        return db.sql("select reserved_profile_id from bb_stock_unit where id=?").param(stock.unit().stockUnitId())
                .query(UUID.class).optional().orElse(null);
    }

    private Selection hold(UUID key, Stock stock, UUID previous, UUID next, UUID request, String action, String reason) {
        var s=stock.unit();
        require(db.sql("""
            update bb_stock_unit set state=?,reserved_profile_id=?,revision=revision+1 where id=? and revision=?
            """).params(next==null?"AVAILABLE":"RESERVED",next,s.stockUnitId(),s.revision()).update()==1,s.stockUnitId());
        return record(key,s,previous,next,request,stock.allocationId(),action,reason);
    }

    private Selection record(UUID key, Selection s, UUID previous, UUID next, UUID request, UUID allocation,
                             String action, String reason) {
        db.sql("""
            insert into bb_stock_event(stock_unit_id,revision,actor_id,operation_id,action,previous_profile_id,
                profile_id,request_unit_id,allocation_id,reason) values (?,?,?,?,?,?,?,?,?,?)
            """).params(s.stockUnitId(),s.revision()+1,scope.merchant().merchantId(),key,action,previous,next,
                request,allocation,reason).update();
        return new Selection(s.stockUnitId(),s.revision()+1);
    }

    private void member(long trip, UUID profile) {
        require(profile!=null && db.sql("""
            select profile_id from bb_trip_customer where merchant_id=? and trip_id=? and profile_id=?
            """).params(scope.merchant().merchantId(),trip,profile).query(UUID.class).optional().isPresent(),"MEMBER");
    }

    private OrderPort writer() {
        return port.orElseThrow(() -> new Conflict("STOCK_ORDER_DISABLED"));
    }

    @Transactional
    public Receipt move(UUID key, Move move) {
        return move(key,move,false);
    }

    // The disposition transaction performs its own V88 reduction using the outer operation ID.
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    Receipt releaseForDisposition(UUID key, Move move) {
        return move(key,move,true);
    }

    private Receipt move(UUID key, Move move, boolean disposition) {
        scope.merchant();
        return operations.execute(MOVE,key,move,() -> {
            reason(move.reason());
            var writer=writer();
            boolean add=move.action()==Action.ADD;
            require(move.action()!=null && !move.units().isEmpty() && move.units().size()<=500,"MOVE");
            Target target=move.target();
            require((target==null)!=(move.deliveryLine()==null),"EXPLICIT_TARGET");
            if (target==null) {
                require(add,"TARGET");
                scope.lockForPlacement(move.tripId());
                member(move.tripId(),move.profileId());
                target=writer.createDeliveryLine(key,move);
            }
            var order=scope.lockForEdit(target.orderId());
            require(Objects.equals(order.tripId(),move.tripId()) && Objects.equals(order.profileId(),move.profileId()),"ORDER");
            member(move.tripId(),move.profileId());
            var locked=purchases.lockStock(move.units());
            var previous=new HashMap<UUID,UUID>();
            for (var stock : locked) {
                UUID id=stock.unit().stockUnitId();
                UUID owner=profile(stock);
                previous.put(id,owner);
                require(owner==null || owner.equals(move.profileId()),id);
                if (add) {
                    require(stock.allocationId()==null && (owner==null ? "AVAILABLE" : "RESERVED").equals(stock.state()),id);
                } else {
                    require("ALLOCATED".equals(stock.state()) && stock.allocationId()!=null
                            && Objects.equals(stock.orderId(),target.orderId()) && Objects.equals(stock.lineId(),target.lineId())
                            && (move.action()!=Action.RETURN_PUBLIC || owner==null),id);
                }
                var protection=writer.protection(stock,target,move.action());
                require(protection!=null && protection.mutable(),id);
            }
            Decision decision;
            try {
                decision=purchases.moveStock(key,new Change(target,move.units(),0,move.reason()),!add);
            } catch (org.springframework.dao.DuplicateKeyException duplicate) {
                throw new Conflict("STOCK_DUPLICATE " + key);
            }
            var result=new ArrayList<Selection>();
            for (var stock : locked) {
                UUID id=stock.unit().stockUnitId();
                var link=linked(id);
                UUID request=link==null ? null : link.requestUnitId();
                if (add) result.add(record(key,stock.unit(),previous.get(id),previous.get(id),request,
                        decision.allocations().get(id),"ADD",move.reason()));
                else result.add(hold(key,stock,previous.get(id),move.action()==Action.RETURN_PUBLIC ? null : move.profileId(),
                        request,move.action().name(),move.reason()));
            }
            writer.refresh(move,decision);
            if (!disposition && move.action()==Action.KEEP_FOR_CUSTOMER) {
                var t=decision.target();
                writer.removeUnbought(key,new RequestLineBridge.Withdraw(new Key(t.orderId(),t.lineId()),
                        t.orderRevision(),result.size(),move.reason(),null));
                long revision=db.sql("select order_revision from bb_order_header where id=?")
                        .param(t.orderId()).query(Long.class).single();
                var b=decision.balance();
                decision=new Decision(decision.decisionId(),new Target(t.orderId(),t.lineId(),revision,t.revision()),
                        new Balance(b.requested()-result.size(),b.allocated(),b.shortage()),decision.allocations());
            }
            return new Receipt(List.copyOf(result),null,decision);
        },this::authorize);
    }

    @Transactional
    public MerchantRequests.Receipt withdraw(UUID key, RequestLineBridge.Withdraw input) {
        require(input.source()!=null,"SOURCE");
        var writer=writer();
        return bridge.withdraw(key,input,new RequestLineBridge.Writer() {
            public int additionalReserved(Key source) {
                int other=writer.additionalReserved(source);
                require(other>=0,source);
                return Math.addExact(purchases.committed(source),other);
            }
            public void removeUnbought(RequestLineBridge.Withdraw value) { writer.removeUnbought(key,value); }
        });
    }

    private static final String AVAILABLE = """
         from bb_stock_unit u join bb_purchase_line l on l.id=u.purchase_line_id
         join bb_purchase_batch b on b.id=l.batch_id where b.merchant_id=:owner
         and ((u.state='AVAILABLE' and u.reserved_profile_id is null)
              or (u.state='RESERVED' and u.reserved_profile_id is not null))
         and not exists (select 1 from bb_purchase_allocation a where a.stock_unit_id=u.id)
        """;

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Counts counts(long trip) {
        long owner=scope.legacyTrip(trip).merchantId();
        var members=new LinkedHashMap<UUID,Long>();
        db.sql("select profile_id from bb_trip_customer where merchant_id=? and trip_id=?")
                .params(owner,trip).query(UUID.class).list().forEach(id -> members.put(id,0L));
        long shared=0;
        var rows=db.sql("select u.reserved_profile_id,count(*) "+AVAILABLE+" group by u.reserved_profile_id")
                .param("owner",owner).query((r,n) -> new Count(r.getObject(1,UUID.class),r.getLong(2))).list();
        for (var row : rows) {
            if (row.profile()==null) shared=row.quantity();
            else members.replace(row.profile(),row.quantity());
        }
        return new Counts(shared,members);
    }
    private record Count(UUID profile,long quantity) {}

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<Entry> list(Long trip, UUID profile, int offset) {
        long owner=scope.merchant().merchantId();
        require(offset>=0,"OFFSET");
        if (trip!=null) scope.legacyTrip(trip);
        if (profile!=null) {
            scope.profile(profile);
            if (trip!=null) member(trip,profile);
        }
        String filter=profile==null ? " and u.reserved_profile_id is null" : " and u.reserved_profile_id=:profile";
        return db.sql("select u.id "+AVAILABLE+filter+" order by b.purchased_at,u.id limit 100 offset :offset")
                .param("owner",owner).param("profile",profile).param("offset",offset).query(UUID.class).list()
                .stream().map(id -> new Entry(purchases.stock(id),profile)).toList();
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Trace trace(UUID id) {
        Stock stock=purchases.stock(id);
        var events=db.sql("select * from bb_stock_event where stock_unit_id=? order by revision").param(id)
                .query((r,n) -> new Event(r.getLong("revision"),r.getLong("actor_id"),r.getObject("operation_id",UUID.class),
                    r.getString("action"),r.getObject("previous_profile_id",UUID.class),r.getObject("profile_id",UUID.class),
                    r.getObject("request_unit_id",UUID.class),r.getObject("allocation_id",UUID.class),r.getString("reason"),
                    r.getObject("occurred_at",OffsetDateTime.class))).list();
        var sources=events.stream().map(Event::requestUnitId).filter(Objects::nonNull).distinct().map(requests::get).toList();
        var history=db.sql("""
            select a.id,d.order_id,d.line_id,d.merchant_id,d.recorded_at,r.recorded_at as released_at
            from (select id,decision_id,cast(null as uuid) as released from bb_purchase_allocation where stock_unit_id=?
                  union all select allocation_id,decision_id,release_decision_id from bb_stock_release where stock_unit_id=?) a
            join bb_purchase_decision d on d.id=a.decision_id left join bb_purchase_decision r on r.id=a.released
            where d.merchant_id=? order by d.recorded_at,d.revision
            """).params(id,id,scope.merchant().merchantId()).query((r,n) -> new Allocation(r.getObject(1,UUID.class),
                r.getLong(2),r.getLong(3),r.getLong(4),r.getObject(5,OffsetDateTime.class),r.getObject(6,OffsetDateTime.class))).list();
        return new Trace(new Entry(stock,profile(stock)),sources,events,history);
    }
}

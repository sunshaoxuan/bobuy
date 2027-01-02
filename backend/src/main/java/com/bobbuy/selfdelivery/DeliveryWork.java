package com.bobbuy.selfdelivery;

import com.bobbuy.model.*;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.selfdelivery.DeliveryLedger.Event;
import com.bobbuy.selfdelivery.DeliveryLedger.Outcome;
import com.bobbuy.service.*;
import com.bobbuy.service.MerchantOperations.Operation;
import com.bobbuy.service.MerchantPicking.Portion;
import com.bobbuy.service.MerchantPicking.Token;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeliveryWork {
    public record Unit(Token token, long attempt, UUID supplementId) {}
    public record Package(Portion portion, long attempt, Outcome outcome, String failure) {
        boolean finished() { return outcome==Outcome.DELIVERED || outcome==Outcome.PICKUP; }
    }
    public record Stop(long orderId, UUID profileId, String window, OrderDeliverySnapshot address,
                       UUID supplementId, boolean missing, PaymentStatus payment, int remaining, DeliveryStatus status, List<Package> packages) {}
    public record Route(long tripId, long revision, int remainingStops, List<Stop> stops) {}
    public record Sort(long tripId, long revision, List<Long> orderIds) {}
    public record Attempt(long tripId, List<Unit> units, Outcome outcome, String reason) {}
    public record Receipt(long tripId, UUID operationId, UUID visitId) {}
    public static class Conflict extends RuntimeException {
        Conflict(String message) { super(message); }
    }
    private static final Operation<Attempt,Receipt> ATTEMPT = new Operation<>("delivery-attempt",Receipt.class);
    private static final Operation<Sort,Receipt> SORT = new Operation<>("delivery-sort",Receipt.class);
    private final TripAdmission admission;
    private final MerchantWorkScope scope;
    private final MerchantOperations operations;
    private final MerchantPicking picking;
    private final OrderWriteCoordinator writers;
    private final OrderHeaderRepository orders;
    private final DeliveryLedger ledger;
    private final JdbcClient db;
    private final ObjectMapper json;

    public DeliveryWork(MerchantWorkScope scope, MerchantOperations operations, MerchantPicking picking,
            OrderWriteCoordinator writers, OrderHeaderRepository orders, DeliveryLedger ledger,
            JdbcClient db, ObjectMapper json, TripAdmission admission) {
        this.admission = admission;
        this.scope = scope;
        this.operations = operations;
        this.picking = picking;
        this.writers = writers;
        this.orders = orders;
        this.ledger = ledger;
        this.db = db;
        this.json = json;
    }

    private static void require(boolean ok, String error) {
        if (!ok) throw new Conflict(error);
    }

    private static boolean missing(OrderDeliverySnapshot a) {
        return a == null || blank(a.countryRegion()) || blank(a.city()) || blank(a.addressLine());
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }

    private static String location(OrderDeliverySnapshot a) {
        return a == null ? "" : String.join("\n",a.countryRegion(),a.city(),a.addressLine(),a.postalCode());
    }

    private Sort sort(long owner, long trip) {
        return db.sql("select revision,order_ids from bb_delivery_route where merchant_id=? and trip_id=?")
                .params(owner,trip).query((r,n) -> new Sort(trip,r.getLong(1),
                        Arrays.stream(r.getString(2).split(",")).map(Long::valueOf).toList()))
                .optional().orElse(new Sort(trip,0,List.of()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Route route(long trip) {
        long owner = scope.legacyTrip(trip).merchantId();
        var sort = sort(owner,trip);
        var latest = latest(ledger.trip(trip));
        var byOrder = picking.board(trip).rows().stream().flatMap(r -> r.portions().stream())
                .collect(Collectors.groupingBy(p -> p.token().target().orderId()));
        var stops = new ArrayList<Stop>();
        for (var o : orders.findByTripIdOrderByCreatedAtAscIdAsc(trip)) {
            var portions = byOrder.get(o.getId());
            if (portions == null) continue;
            var packages = portions.stream().map(p -> {
                var e = latest.get(p.token().allocationId());
                if (e == null) return new Package(p,0,null,null);
                var current = e.outcome()==Outcome.FAILED ? p : new Portion(p.token(),p.purchaseLineId(),
                        p.packageId(),p.grams(),p.receipt(),MerchantPicking.State.FROZEN,p.priceConfirmed(),false);
                return new Package(current,e.attempt(),e.outcome(),e.reason());
            }).toList();
            var address = o.getDeliverySnapshot();
            var extra = address == null ? ledger.address(trip,o.getId(),o.getMerchantProfileId()) : null;
            if (extra!=null) address = extra.address();
            int remaining = (int) packages.stream().filter(p -> !p.finished()).count();
            var status = remaining==0 ? DeliveryStatus.DELIVERED
                    : remaining<packages.size() ? DeliveryStatus.DELIVERING
                    : packages.stream().allMatch(p -> p.portion().deliverable()) && !missing(address)
                        ? DeliveryStatus.READY_FOR_DELIVERY : DeliveryStatus.PENDING_DELIVERY;
            stops.add(new Stop(o.getId(),o.getMerchantProfileId(),o.getDesiredDeliveryWindow(),address,
                    extra==null ? null : extra.operation(),missing(address),o.getPaymentStatus(),remaining,status,packages));
        }
        var rank = new HashMap<Long,Integer>();
        sort.orderIds().forEach(id -> rank.put(id,rank.size()));
        stops.sort(Comparator.comparing(Stop::missing)
                .thenComparingInt(s -> rank.getOrDefault(s.orderId(),Integer.MAX_VALUE))
                .thenComparing(s -> s.address() == null ? "" : Objects.toString(s.address().areaCode(),""))
                .thenComparing(s -> Objects.toString(s.window(),""))
                .thenComparing(s -> location(s.address())).thenComparing(Stop::profileId).thenComparingLong(Stop::orderId));
        return new Route(trip,sort.revision(),(int) stops.stream().filter(s -> s.remaining()>0).count(),List.copyOf(stops));
    }

    private static Map<UUID,Event> latest(List<Event> events) {
        return events.stream().collect(Collectors.toMap(Event::allocationId,e -> e,
                (a,b) -> a.attempt() > b.attempt() ? a : b));
    }

    private long lockTrip(long trip) {
        admission.requireActive(trip);
        return scope.merchant().merchantId();
    }

    @Transactional
    public Receipt reorder(UUID operation, Sort input) {
        return operations.execute(SORT,operation,input,() -> {
            long owner = lockTrip(input.tripId());
            var route = route(input.tripId());
            var expected = route.stops().stream().filter(s -> !s.missing()).map(Stop::orderId).collect(Collectors.toSet());
            require(route.revision()==input.revision() && !expected.isEmpty() && input.orderIds()!=null
                    && expected.size()==input.orderIds().size() && expected.equals(new HashSet<>(input.orderIds())),
                    "DELIVERY_ROUTE_STALE");
            String ids = input.orderIds().stream().map(String::valueOf).collect(Collectors.joining(","));
            if (input.revision()==0) {
                db.sql("insert into bb_delivery_route(merchant_id,trip_id,revision,order_ids) values (?,?,1,?)")
                        .params(owner,input.tripId(),ids).update();
            } else {
                db.sql("update bb_delivery_route set revision=revision+1,order_ids=? where merchant_id=? and trip_id=?")
                        .params(ids,owner,input.tripId()).update();
            }
            return new Receipt(input.tripId(),operation,null);
        },this::authorize);
    }

    public record Fill(Token token, OrderDeliverySnapshot address) {}
    private static final Operation<Fill,Receipt> FILL = new Operation<>("delivery-address",Receipt.class);

    @Transactional
    public Receipt fill(UUID operation, Fill input) {
        return operations.execute(FILL,operation,input,() -> {
            var t = input.token();
            var a = input.address();
            require(t!=null && t.target()!=null && !missing(a) && a.version()==1 && !blank(a.contactName()),
                    "DELIVERY_ADDRESS");
            long id = t.target().orderId();
            var anchor = scope.order(id);
            require(Objects.equals(anchor.tripId(),t.tripId()),"DELIVERY_TARGET");
            writers.trips(Arrays.asList(anchor.heldFromTripId(),t.tripId()));
            lockTrip(t.tripId());
            var s = scope.lockForEdit(id);
            var order = writers.order(id);
            require(Objects.equals(s.tripId(),t.tripId()) && t.profileId()!=null && t.profileId().equals(s.profileId())
                    && order.getDeliverySnapshot()==null && ledger.address(t.tripId(),id,s.profileId())==null
                    && picking.board(t.tripId()).rows().stream().flatMap(r -> r.portions().stream())
                        .anyMatch(p -> p.token().equals(t) && p.state()!=MerchantPicking.State.FROZEN)
                    && ledger.trip(t.tripId()).stream().noneMatch(e -> e.orderId()==id),"DELIVERY_ADDRESS_STALE");
            try {
                db.sql("""
                    insert into bb_delivery_address(merchant_id,trip_id,order_id,profile_id,operation_id,address_json)
                    values (?,?,?,?,?,?)
                    """).params(s.merchantId(),t.tripId(),id,s.profileId(),operation,json.writeValueAsString(a)).update();
            } catch (JsonProcessingException ex) { throw new IllegalStateException(ex); }
            return new Receipt(t.tripId(),operation,null);
        },this::authorize);
    }

    private void authorize(Receipt r) { scope.legacyTrip(r.tripId()); }

    @Transactional(readOnly = true)
    public Receipt result(UUID operation, boolean sort) {
        return operations.result(sort ? SORT : ATTEMPT,operation,this::authorize);
    }

    @Transactional
    public Receipt record(UUID operation, Attempt input) {
        return operations.execute(ATTEMPT,operation,input,() -> append(operation,input),this::authorize);
    }

    private Receipt append(UUID operation, Attempt input) {
        require(input.outcome()!=null && input.units()!=null && !input.units().isEmpty(),"DELIVERY_INPUT");
        require(input.outcome()==Outcome.FAILED ? !blank(input.reason()) && input.reason().length()<=500
                : input.reason()==null,"DELIVERY_REASON");
        var targets = new TreeSet<Long>();
        var allocations = new HashSet<UUID>();
        var trips = new TreeSet<Long>();
        trips.add(input.tripId());
        UUID profile = null;
        for (var u : input.units()) {
            require(u!=null && u.token()!=null && u.token().target()!=null && u.token().unit()!=null
                    && u.token().unit().stockUnitId()!=null && u.token().allocationId()!=null,"DELIVERY_INPUT");
            var t = u.token();
            if (profile==null) profile = t.profileId();
            require(profile!=null && profile.equals(t.profileId()) && t.tripId()==input.tripId()
                    && allocations.add(t.allocationId()),"DELIVERY_GROUP");
            targets.add(t.target().orderId());
        }
        scope.profile(profile);
        for (long id : targets) {
            var s = scope.order(id);
            require(Objects.equals(input.tripId(),s.tripId()) && profile.equals(s.profileId()),"DELIVERY_TARGET");
            if (s.heldFromTripId()!=null) trips.add(s.heldFromTripId());
        }
        writers.trips(trips);
        long owner = lockTrip(input.tripId());
        Map<Long,OrderDeliverySnapshot> addresses = new HashMap<>();
        for (long id : targets) {
            var order = writers.order(id);
            require(Objects.equals(order.getTripId(),input.tripId()) && profile.equals(order.getMerchantProfileId())
                    && !order.isHeld(),"DELIVERY_TARGET");
            var address = order.getDeliverySnapshot();
            var extra = address == null ? ledger.address(input.tripId(),id,profile) : null;
            if (extra!=null) address = extra.address();
            for (var u : input.units()) if (u.token().target().orderId()==id)
                require(Objects.equals(u.supplementId(),extra==null ? null : extra.operation()),"DELIVERY_ADDRESS_STALE");
            if (input.outcome()!=Outcome.PICKUP) require(!missing(address),"DELIVERY_ADDRESS");
            addresses.put(id,address);
        }
        if (input.outcome()!=Outcome.PICKUP)
            require(addresses.values().stream().map(DeliveryWork::location).distinct().count()==1,"DELIVERY_ADDRESS");
        var events = ledger.trip(input.tripId());
        var last = latest(events);
        for (var e : events) {
            if (targets.contains(e.orderId()) && e.outcome()!=Outcome.FAILED)
                require((input.outcome()==Outcome.PICKUP)==(e.outcome()==Outcome.PICKUP),"DELIVERY_MODE");
        }
        var units = input.units().stream().sorted(Comparator.comparing(u -> u.token().unit().stockUnitId())).toList();
        for (var u : units) {
            var t = u.token();
            var prior = last.get(t.allocationId());
            require(prior==null ? u.attempt()==0 : prior.attempt()==u.attempt() && prior.outcome()==Outcome.FAILED,
                    "DELIVERY_STALE");
            picking.requireDeliverable(t);
            require(!ledger.frozen(t.unit().stockUnitId()),"DELIVERY_FINAL");
        }
        UUID visit = input.outcome()==Outcome.DELIVERED ? UUID.randomUUID() : null;
        for (var u : units) {
            var t = u.token();
            var target = t.target();
            String snapshot;
            try { snapshot = json.writeValueAsString(addresses.get(target.orderId())); }
            catch (JsonProcessingException ex) { throw new IllegalStateException(ex); }
            db.sql("""
                insert into bb_delivery_attempt(merchant_id,operation_id,actor_id,trip_id,profile_id,order_id,
                line_id,allocation_id,stock_id,stock_revision,review_revision,attempt,outcome,visit_id,reason,address_json)
                values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """).params(owner,operation,owner,input.tripId(),profile,target.orderId(),target.lineId(),
                    t.allocationId(),t.unit().stockUnitId(),t.unit().revision(),t.reviewRevision(),u.attempt()+1,
                    input.outcome().name(),visit,input.reason(),snapshot).update();
            if (input.outcome()!=Outcome.FAILED)
                db.sql("insert into bb_delivery_final(merchant_id,allocation_id,attempt,stock_id) values (?,?,?,?)")
                        .params(owner,t.allocationId(),u.attempt()+1,t.unit().stockUnitId()).update();
        }
        return new Receipt(input.tripId(),operation,visit);
    }
}

package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.OrderLineRef.Key;
import com.bobbuy.repository.ChatMessageRepository;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.service.MerchantOperations.Operation;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantRequests {
    public enum State { PENDING, ACTIVE, CANCELLED, FULFILLED }
    public enum Action { START, SHORTAGE, RETURN, CANCEL }
    public record Create(UUID profileId, String productId, String saleUnit, int quantity,
                         String evidence, LocalDateTime requestedAt, Long messageId) {}
    public record Selection(UUID requestUnitId, long revision) {}
    public record Change(Action action, List<Selection> units, String reason) {}
    public record Unit(UUID requestUnitId, long revision, State state, UUID profileId, String productId,
                       String saleUnit, String evidence, LocalDateTime requestedAt, OffsetDateTime recordedAt,
                       Long messageId, Key source, UUID executionId, UUID stockUnitId) {}
    public record Event(long revision, long actorId, UUID operationId, String action, String reason,
                        UUID executionId, UUID stockUnitId, OffsetDateTime occurredAt) {}
    public record Receipt(List<Selection> units, State state) {}
    public static class Conflict extends RuntimeException {
        Conflict(Object id) { super(String.valueOf(id)); }
    }

    // D4 owns the actual inventory locks, validation, write and its reverse in this transaction.
    public record Match(Selection unit, UUID stockUnitId, long stockRevision) {}
    public record Allocation(List<Match> matches, boolean reverse, String reason) {}
    public interface Inventory {
        void apply(long merchant, List<Unit> locked, Allocation input);
    }

    private static final Operation<Create, Receipt> CREATE = new Operation<>("request-create", Receipt.class);
    private static final Operation<Change, Receipt> CHANGE = new Operation<>("request-change", Receipt.class);
    private static final Operation<Allocation, Receipt> ALLOCATE = new Operation<>("request-allocate", Receipt.class);
    static final Operation<RequestLineBridge.Withdraw, Receipt> WITHDRAW =
        new Operation<>("request-withdraw", Receipt.class);

    private final JdbcClient db;
    private final MerchantWorkScope scopes;
    private final MerchantOperations operations;
    private final ProductRepository products;
    private final ChatMessageRepository messages;
    private final ChatAuthorizationService chat;

    public MerchantRequests(JdbcClient db, MerchantWorkScope scopes, MerchantOperations operations,
                            ProductRepository products, ChatMessageRepository messages, ChatAuthorizationService chat) {
        this.db = db;
        this.scopes = scopes;
        this.operations = operations;
        this.products = products;
        this.messages = messages;
        this.chat = chat;
    }

    @Transactional
    public Receipt create(UUID key, Create input) {
        long owner = scopes.merchant().merchantId();
        return operations.execute(CREATE, key, input, () -> {
            if (input.profileId() != null) scopes.profile(input.profileId());
            if (!valid(input.productId(),255)) throw invalid();
            var product = products.findAllByMerchantIdAndIdIn(owner, Set.of(input.productId()));
            if (product.size() != 1 || product.get(0).isDeleted()) throw invalid();
            LocalDateTime time = input.requestedAt();
            if (input.messageId() != null) {
                if (time != null) throw invalid();
                var message = messages.findById(input.messageId()).orElseThrow(this::missing);
                var auth = SecurityContextHolder.getContext().getAuthentication();
                if (message.getOrderId() != null) {
                    var order = scopes.order(message.getOrderId());
                    if (order.tripId() == null || message.getTripId() != null && !message.getTripId().equals(order.tripId())
                            || order.profileId() != null && !order.profileId().equals(input.profileId())) throw invalid();
                    chat.authorizeOrderAccess(auth, message.getOrderId());
                }
                else if (message.getTripId() != null) chat.authorizeTripAccess(auth, message.getTripId());
                else chat.authorizePrivateAccess(auth, message.getSenderId(), message.getRecipientId());
                time = message.getCreatedAt();
            }
            return insert(owner, key, input, time, null);
        }, this::authorize);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    Receipt insert(long owner, UUID key, Create input, LocalDateTime time, Key source) {
        if (!valid(input.saleUnit(),64) || !valid(input.evidence(),500)
                || input.quantity() < 1 || input.quantity() > 500) throw invalid();
        List<Selection> created = new ArrayList<>();
        for (int i = 1; i <= input.quantity(); i++) {
            UUID id = UUID.randomUUID();
            int rows = db.sql("""
                insert into bb_request_unit(id,merchant_id,profile_id,product_id,sale_unit,evidence,
                    message_id,ordinal_no,requested_at,source_order_id,source_line_id)
                values (?,?,?,?,?,?,?,?,?,?,?) on conflict do nothing
                """).params(id,owner,input.profileId(),input.productId(),input.saleUnit(),input.evidence(),
                    input.messageId(),i,time,source == null ? null : source.orderId(),
                    source == null ? null : source.lineId()).update();
            if (rows != 1) throw new Conflict(input.messageId());
            event(id,1,owner,key,source == null ? "CREATE" : "WITHDRAW",null,null,null);
            created.add(new Selection(id,1));
        }
        return new Receipt(created,State.PENDING);
    }

    @Transactional
    public Receipt change(UUID key, Change input) {
        long owner = scopes.merchant().merchantId();
        return operations.execute(CHANGE,key,input,() -> {
            if (input.action() == null || (input.action() != Action.START || input.reason() != null)
                    && !valid(input.reason(),500)) throw invalid();
            var locked = lock(owner,input.units());
            State target = switch (input.action()) {
                case START -> State.ACTIVE;
                case SHORTAGE, RETURN -> State.PENDING;
                case CANCEL -> State.CANCELLED;
            };
            for (Unit unit : locked) {
                boolean allowed = switch (input.action()) {
                    case START -> unit.state() == State.PENDING;
                    case SHORTAGE, RETURN -> unit.state() == State.ACTIVE;
                    case CANCEL -> unit.state() == State.ACTIVE || unit.state() == State.PENDING;
                };
                if (!allowed) throw new Conflict(unit.requestUnitId());
            }
            return move(owner,key,locked,target,input.action().name(),input.reason(),Map.of());
        },this::authorize);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Receipt allocate(UUID key, Allocation input, Inventory inventory) {
        long owner = scopes.merchant().merchantId();
        return operations.execute(ALLOCATE,key,input,() -> {
            if (input.matches() == null || !valid(input.reason(),500)) throw invalid();
            Map<UUID,UUID> stocks = new HashMap<>();
            Set<UUID> distinct = new HashSet<>();
            for (Match match : input.matches()) {
                if (match == null || match.unit() == null || match.stockUnitId() == null
                        || match.stockRevision() < 0 || !distinct.add(match.stockUnitId())) throw invalid();
                stocks.put(match.unit().requestUnitId(),match.stockUnitId());
            }
            var locked = lock(owner,input.matches().stream().map(Match::unit).toList());
            for (Unit unit : locked) {
                if (input.reverse() ? !stocks.get(unit.requestUnitId()).equals(unit.stockUnitId())
                        : unit.state() != State.PENDING && unit.state() != State.ACTIVE)
                    throw new Conflict(unit.requestUnitId());
            }
            inventory.apply(owner,List.copyOf(locked),input);
            return move(owner,key,locked,input.reverse() ? State.PENDING : State.FULFILLED,
                input.reverse() ? "RELEASE" : "FULFILL",input.reason(),stocks);
        },this::authorize);
    }

    private List<Unit> lock(long owner, List<Selection> units) {
        if (units == null || units.isEmpty() || units.size() > 500) throw invalid();
        var sorted = new TreeMap<UUID,Long>();
        for (Selection s : units) {
            if (s == null || s.requestUnitId() == null || sorted.put(s.requestUnitId(),s.revision()) != null)
                throw invalid();
        }
        List<Unit> locked = new ArrayList<>();
        sorted.forEach((id,revision) -> {
            Unit unit = read(owner,id,true);
            if (unit.revision() != revision) throw new Conflict(id);
            locked.add(unit);
        });
        return locked;
    }

    private Receipt move(long owner, UUID key, List<Unit> units, State target, String action, String reason,
                         Map<UUID,UUID> stocks) {
        List<Selection> result = new ArrayList<>();
        for (Unit unit : units) {
            UUID id = unit.requestUnitId();
            UUID execution = target == State.ACTIVE ? key : null;
            UUID stock = stocks.get(id);
            int count = db.sql("""
                update bb_request_unit set revision=revision+1,state=?,execution_id=?,stock_unit_id=?
                where id=? and merchant_id=? and revision=?
                """).params(target.name(),execution,target == State.FULFILLED ? stock : null,
                    id,owner,unit.revision()).update();
            if (count != 1) throw new Conflict(id);
            event(id,unit.revision()+1,owner,key,action,reason,execution == null ? unit.executionId() : execution,stock);
            result.add(new Selection(id,unit.revision()+1));
        }
        return new Receipt(result,target);
    }

    private void event(UUID id, long revision, long owner, UUID key, String action, String reason,
                       UUID execution, UUID stock) {
        db.sql("""
            insert into bb_request_event(unit_id,revision,actor_id,operation_id,action,reason,execution_id,stock_unit_id)
            values (?,?,?,?,?,?,?,?)
            """).params(id,revision,owner,key,action,reason,execution,stock).update();
    }

    public Receipt result(String action, UUID key) {
        scopes.merchant();
        Operation<?,Receipt> type = switch (action) {
            case "create" -> CREATE;
            case "change" -> CHANGE;
            case "allocate" -> ALLOCATE;
            case "withdraw" -> WITHDRAW;
            default -> throw invalid();
        };
        return operations.result(type,key,this::authorize);
    }

    void authorize(Receipt receipt) {
        long owner = scopes.merchant().merchantId();
        var ids = receipt.units().stream().map(Selection::requestUnitId).toList();
        if (db.sql("select count(*) from bb_request_unit where merchant_id=:owner and id in (:ids)")
                .param("owner",owner).param("ids",ids).query(Integer.class).single() != ids.size()) throw missing();
    }

    public Unit get(UUID id) { return read(scopes.merchant().merchantId(),id,false); }

    private Unit read(long owner, UUID id, boolean lock) {
        return db.sql("select * from bb_request_unit where merchant_id=? and id=?" + (lock ? " for update" : ""))
            .params(owner,id).query(this::unit).optional().orElseThrow(this::missing);
    }

    public List<Unit> list(State state, UUID profile, int offset) {
        long owner = (profile == null ? scopes.merchant() : scopes.profile(profile)).merchantId();
        if (offset < 0) throw invalid();
        return db.sql("select * from bb_request_unit where merchant_id=:owner and state=:state"
                + (profile == null ? "" : " and profile_id=:profile") + " order by recorded_at,id limit 100 offset :offset")
            .param("owner",owner).param("state",state.name()).param("profile",profile).param("offset",offset)
            .query(this::unit).list();
    }

    public List<Event> history(UUID id) {
        get(id);
        return db.sql("select * from bb_request_event where unit_id=? order by revision").param(id)
            .query((r,n) -> new Event(r.getLong("revision"),r.getLong("actor_id"),r.getObject("operation_id",UUID.class),
                r.getString("action"),r.getString("reason"),r.getObject("execution_id",UUID.class),
                r.getObject("stock_unit_id",UUID.class),r.getObject("occurred_at",OffsetDateTime.class))).list();
    }

    private Unit unit(ResultSet r, int n) throws SQLException {
        Key source = r.getObject("source_order_id") == null ? null
            : new Key(r.getLong("source_order_id"),r.getLong("source_line_id"));
        return new Unit(r.getObject("id",UUID.class),r.getLong("revision"),State.valueOf(r.getString("state")),
            r.getObject("profile_id",UUID.class),r.getString("product_id"),r.getString("sale_unit"),
            r.getString("evidence"),r.getObject("requested_at",LocalDateTime.class),
            r.getObject("recorded_at",OffsetDateTime.class),r.getObject("message_id",Long.class),source,
            r.getObject("execution_id",UUID.class),r.getObject("stock_unit_id",UUID.class));
    }

    private boolean valid(String s, int max) { return s != null && !s.isBlank() && s.length() <= max; }
    private ApiException invalid() { return new ApiException(ErrorCode.INVALID_REQUEST,"error.merchant.draft_invalid"); }
    private ApiException missing() { return new ApiException(ErrorCode.RESOURCE_NOT_FOUND,"error.common.not_found"); }
}

package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.*;
import com.bobbuy.model.OrderLineRef.Key;
import com.bobbuy.repository.ProductRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

@Service
public class MerchantAmendments {
    // V74 is immutable. D1, C2 and E2 use this expression with the same placement alias.
    public static final String QUANTITY = """
        coalesce((select a.after_qty from bb_order_amendment a
                  where a.order_id=s.order_id and a.line_id=s.line_id
                  order by a.after_revision desc limit 1),s.quantity)
        """;
    public record Row(long lineId, String productId, String spec, String unit, String mode, int quantity,
                      int allocated, int shortage, long purchaseRevision, long priceCount) {
        public int pending() { return quantity - allocated - shortage; }
    }
    public record State(long orderId, UUID profileId, Long tripId, long revision, List<Row> rows) {}
    public record Edit(Long lineId, int quantity, String productId, String spec, BigDecimal price) {}
    public record Input(State expected, List<Edit> edits, String reason) {}
    public record Receipt(long orderId, long revision) {}
    public static class Conflict extends RuntimeException {
        public Conflict(String reason) { super(reason); }
    }
    private static final MerchantOperations.Operation<Input,Receipt> MANUAL =
        new MerchantOperations.Operation<>("merchant-amend",Receipt.class);
    private final MerchantWorkScope scope;
    private final OrderWriteCoordinator writers;
    private final MerchantOperations operations;
    private final Optional<MerchantPurchases.Admission> gate;
    private final OrderLineReferences refs;
    private final ProductRepository products;
    private final ProductSaleService sales;
    private final LocalizedJsonbReaderService localized;
    private final EntityManager em;
    private final JdbcClient db;

    public MerchantAmendments(MerchantWorkScope scope, OrderWriteCoordinator writers, MerchantOperations operations,
        Optional<MerchantPurchases.Admission> gate, OrderLineReferences refs, ProductRepository products,
        ProductSaleService sales, LocalizedJsonbReaderService localized, EntityManager em, JdbcClient db) {
        this.localized=localized;
        this.scope=scope;
        this.writers=writers;
        this.operations=operations;
        this.gate=gate;
        this.refs=refs;
        this.products=products;
        this.sales=sales;
        this.em=em;
        this.db=db;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new Conflict(reason);
    }

    @Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public State state(long orderId) {
        var owner = scope.order(orderId);
        var order = em.find(OrderHeader.class,orderId);
        var result = snapshot(order,owner.merchantId());
        require(result != null,"NO_PLACEMENT");
        return result;
    }

    State snapshot(OrderHeader order, long merchant) {
        if (order.getId() == null || db.sql("select 1 from bb_draft_order_snapshot where order_id=? limit 1")
                .param(order.getId()).query(Integer.class).optional().isEmpty()) return null;
        var rows = db.sql("""
            select s.line_id,s.product_id,s.spec,s.sale_unit,s.price_mode,%s as requested,
                (select count(*) from bb_purchase_decision x join bb_purchase_allocation a on a.decision_id=x.id
                 where x.order_id=s.order_id and x.line_id=s.line_id) as allocated,
                (select coalesce(sum(shortage),0) from bb_purchase_decision x
                 where x.order_id=s.order_id and x.line_id=s.line_id) as missing,
                (select coalesce(max(revision),0) from bb_purchase_decision x
                 where x.order_id=s.order_id and x.line_id=s.line_id) as purchase_rev,
                (select count(*) from bb_merchant_price_revision p
                 where p.order_id=s.order_id and p.line_id=s.line_id) as price_count
            from bb_draft_order_snapshot s join bb_order_line_ref r on r.order_id=s.order_id and r.line_id=s.line_id
              and r.draft_id=s.draft_id and r.draft_line_id=cast(s.draft_line_id as varchar(128))
            join bb_merchant_multi_draft d on d.id=s.draft_id and d.order_id=s.order_id and d.merchant_id=r.merchant_id
            where not r.inactive and s.order_id=? and d.merchant_id=? and d.profile_id=? and d.trip_id=?
              and d.state='SUBMITTED' and s.currency=? order by s.line_id
            """.formatted(QUANTITY)).params(order.getId(),merchant,order.getMerchantProfileId(),order.getTripId(),
                order.getCurrency()).query((r,i) -> new Row(r.getLong(1),r.getString(2),r.getString(3),r.getString(4),
                r.getString(5),r.getInt(6),r.getInt(7),r.getInt(8),r.getLong(9),r.getLong(10))).list();
        require(rows.size()==order.getLines().size() && !rows.isEmpty(),"PLACEMENT_MISMATCH");
        for (var row : rows) {
            var line = find(order,row.lineId());
            require(row.quantity()==line.getQuantity() && row.productId().equals(line.getSkuId())
                && row.unit().equals(line.getSaleUnit()) && row.pending()>=0,"PLACEMENT_MISMATCH");
        }
        return new State(order.getId(),order.getMerchantProfileId(),order.getTripId(),order.getOrderRevision(),rows);
    }

    private OrderLine find(OrderHeader order,long id) {
        return order.getLines().stream().filter(l -> Objects.equals(l.getId(),id)).findFirst()
            .orElseThrow(() -> new Conflict("LINE_CHANGED"));
    }

    @Transactional
    public Receipt amend(UUID key, Input input) {
        return operations.execute(MANUAL,key,input,() -> write(key,input,"MANUAL"),r -> scope.order(r.orderId()));
    }

    public Receipt result(UUID key) {
        return operations.result(MANUAL,key,r -> scope.order(r.orderId()));
    }

    @Transactional(propagation=Propagation.MANDATORY)
    Receipt fromPreview(UUID key, MerchantPreview.Result result, Collection<MerchantPreview.Change> changes,
                        Map<String,MerchantProductLookup.Choice> labels) {
        var edits = new ArrayList<Edit>();
        for (var c : changes) {
            if (c.after()==c.original()) continue;
            if (c.lineId()!=null) edits.add(new Edit(c.lineId(),c.after(),null,null,null));
            else {
                var label = labels.get(c.productId());
                require(label!=null && label.specification()!=null,"SPEC_REQUIRED");
                // One resolved SKU has a map of translations, not a list of variants.
                var translations = new TreeMap<>(label.specification());
                translations.values().removeIf(value -> value==null || value.isBlank());
                String spec = localized.read(translations);
                require(spec!=null,"SPEC_REQUIRED");
                edits.add(new Edit(null,c.after(),c.productId(),spec,label.price()));
            }
        }
        return write(key,new Input(result.amendment(),edits,"商家确认对话差异"),"PREVIEW");
    }

    /** D4 supplies the outer A3 operation ID. Never register this as a physical stock writer. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void removeUnbought(UUID operationId, RequestLineBridge.Withdraw input) {
        var source = input.source();
        refs.requireActive(source.orderId(),source.lineId());
        var expected = state(source.orderId());
        require(expected.revision()==input.orderRevision() && input.quantity()>0,"AMENDMENT_CHANGED");
        var row = expected.rows().stream().filter(r -> r.lineId()==source.lineId()).findFirst()
            .orElseThrow(() -> new Conflict("LINE_CHANGED"));
        require(input.quantity()<=row.pending(),"D4_DISPOSITION_REQUIRED");
        var edit = new Edit(source.lineId(),row.quantity()-input.quantity(),null,null,null);
        write(operationId,new Input(expected,List.of(edit),input.evidence()),"WITHDRAW");
    }

    // Advisory only. The writer repeats these checks under its normal locks.
    @Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public boolean available(long orderId) {
        var owner = scope.order(orderId);
        if (owner.tripId()==null || owner.profileId()==null || gate.isEmpty()
                || !gate.get().allowed(owner.merchantId(),owner.tripId())) return false;
        var order = em.find(OrderHeader.class,orderId);
        try {
            var current = snapshot(order,owner.merchantId());
            if (current==null) return false;
            requireEditable(order,current,false);
            return order.getLines().stream().allMatch(line -> {
                Double price = line.getUnitPrice();
                return price!=null && Double.isFinite(price) && price>0;
            });
        } catch (Conflict unavailable) {
            return false;
        }
    }

    private void requireEditable(OrderHeader order, State expected, boolean withdrawal) {
        require((order.getStatus()==OrderStatus.NEW || order.getStatus()==OrderStatus.CONFIRMED)
            && !order.isHeld() && order.getPaymentStatus()==PaymentStatus.UNPAID
            && order.getReceiptConfirmedAt()==null && order.getBillingConfirmedAt()==null
            && order.getDeliveryStatus()==DeliveryStatus.PENDING_DELIVERY
            && order.getLines().stream().noneMatch(l -> l.isPickingConfirmed() || l.getPurchasedQuantity()!=0),
            "ORDER_LOCKED");
        require(withdrawal || expected.rows().stream().allMatch(r -> "PIECE".equals(r.mode())), "PRICE_REVIEW");
    }

    private Receipt write(UUID key, Input input, String channel) {
        require(key!=null && input!=null && input.expected()!=null && input.reason()!=null
            && !input.reason().isBlank() && input.reason().length()<=500 && input.edits()!=null
            && !input.edits().isEmpty() && input.edits().size()<=50,"INVALID_EDIT");
        var expected = input.expected();
        var owner = scope.lockForEdit(expected.orderId());
        if (owner.profileId()==null || !owner.profileId().equals(expected.profileId())
                || !Objects.equals(owner.tripId(),expected.tripId()))
            throw new ApiException(ErrorCode.FORBIDDEN,"error.merchant.customer_scope");
        require(owner.tripId()!=null && gate.isPresent() && gate.get().allowed(owner.merchantId(),owner.tripId()),
            "AMENDMENT_DISABLED");
        var order = writers.order(expected.orderId());
        require(expected.equals(snapshot(order,owner.merchantId())),"AMENDMENT_CHANGED");
        boolean withdrawal="WITHDRAW".equals(channel);
        requireEditable(order,expected,withdrawal);
        boolean cancel=withdrawal && expected.rows().size()==1 && input.edits().size()==1
                && input.edits().get(0).quantity()==0;
        var draft = refs.requireActive(order.getId(),expected.rows().get(0).lineId()).draftId();
        var gifts = db.sql("select line_id from bb_draft_order_gift where order_id=?")
                .param(order.getId()).query(Long.class).set();
        var seen = new HashSet<Long>();
        var audit = new ArrayList<OrderAmendment>();
        var additions = new ArrayList<Edit>();
        for (var edit : input.edits()) {
            require(edit!=null && edit.quantity()>=0 && edit.quantity()<=99,"INVALID_EDIT");
            if (edit.lineId()==null) {
                require(edit.productId()!=null && edit.quantity()>0 && edit.spec()!=null && !edit.spec().isBlank()
                    && edit.price()!=null,"ADDITION_REQUIRED");
                additions.add(edit);
                continue;
            }
            require(seen.add(edit.lineId()) && edit.productId()==null && edit.spec()==null && edit.price()==null,"INVALID_EDIT");
            var row = expected.rows().stream().filter(r -> r.lineId()==edit.lineId()).findFirst()
                .orElseThrow(() -> new Conflict("LINE_CHANGED"));
            require(edit.quantity()!=row.quantity(),"NO_CHANGE");
            require(!gifts.contains(row.lineId()) || edit.quantity()<row.quantity(),"GIFT_INCREASE_FORBIDDEN");
            require(edit.quantity()>=row.allocated(),"D4_DISPOSITION_REQUIRED");
            require(edit.quantity()>=row.allocated()+row.shortage(),"SHORTAGE_PROTECTED");
            var line = find(order,row.lineId());
            if (edit.quantity()==0) {
                if (!cancel) order.getLines().removeIf(l -> Objects.equals(l.getId(),edit.lineId()));
                em.find(OrderLineRef.class,new Key(order.getId(),row.lineId())).deactivate();
            } else line.setQuantity(edit.quantity());
            audit.add(event(row,edit.quantity()));
        }
        additions.sort(Comparator.comparing(Edit::productId));
        for (var edit : additions) audit.add(add(order,owner.merchantId(),draft,edit));
        require(!order.getLines().isEmpty(),"USE_ORDER_CANCELLATION");
        order.retainProductIdentities();
        if (cancel) {
            // Keep the original JSON and amount for audit. V72 is inactive and V88 records zero remaining.
            order.setStatus(OrderStatus.CANCELLED);
            order.setStatusUpdatedAt(java.time.LocalDateTime.now());
        } else {
            BigDecimal total = BigDecimal.ZERO;
            boolean incomplete=false;
            for (var line : order.getLines()) {
                Double price = line.getUnitPrice();
                if (gifts.contains(line.getId())) {
                    require(price != null && price == 0d,"PRICE_REVIEW");
                    continue;
                }
                if (withdrawal && price==null && expected.rows().stream()
                        .anyMatch(r -> r.lineId()==line.getId() && "PER_100G".equals(r.mode()))) {
                    incomplete=true;
                    continue;
                }
                require(price!=null && Double.isFinite(price) && price>0,"PRICE_REVIEW");
                total = total.add(BigDecimal.valueOf(price).multiply(BigDecimal.valueOf(line.getQuantity())));
            }
            if (incomplete) order.markAmountIncomplete();
            else order.setTotalAmount(total.doubleValue());
        }
        em.flush();
        require(order.getOrderRevision()>expected.revision(),"REVISION_REQUIRED");
        for (var event : audit) {
            event.actorId=event.merchantId=owner.merchantId();
            event.orderId=order.getId();
            event.beforeRevision=expected.revision();
            event.afterRevision=order.getOrderRevision();
            event.operationId=key;
            event.reason=input.reason();
            event.channel=channel;
            em.persist(event);
        }
        em.flush();
        if (!cancel) snapshot(order,owner.merchantId());
        return new Receipt(order.getId(),order.getOrderRevision());
    }

    private OrderAmendment event(Row row,int after) {
        var event = new OrderAmendment();
        event.lineId=row.lineId();
        event.beforeQty=row.quantity();
        event.afterQty=after;
        event.allocated=row.allocated();
        event.shortage=row.shortage();
        event.purchaseRevision=row.purchaseRevision();
        event.priceCount=row.priceCount();
        return event;
    }

    private OrderAmendment add(OrderHeader order,long merchant,UUID draft,Edit edit) {
        var product = products.lockById(edit.productId()).orElseThrow(() -> new Conflict("PRODUCT_UNAVAILABLE"));
        em.refresh(product,LockModeType.PESSIMISTIC_WRITE);
        var data = product.getCatalogData();
        var sale = product.getSale();
        require(Objects.equals(product.getMerchantId(),merchant) && !product.isDeleted() && MerchantProductLookup.enabled(product)
            && "JPY".equals(order.getCurrency()) && order.getCurrency().equals(product.getCurrency())
            && sale!=null && order.getCurrency().equals(sale.currency()) && sale.unit()!=null && !sale.unit().isBlank()
            && data!=null && data.specification()!=null && data.specification().containsValue(edit.spec()),"PRODUCT_CHANGED");
        var quote = sales.quote(product).orElseThrow(() -> new Conflict("PRICE_REVIEW"));
        require(quote.currency().equals(order.getCurrency()) && sale.unit().equals(quote.unit())
            && quote.amount().compareTo(edit.price())==0 && quote.amount().signum()>0
            && quote.amount().compareTo(BigDecimal.valueOf(1_000_000_000))<=0
            && quote.amount().stripTrailingZeros().scale()<=0 && quote.priceToken()!=null,"PRICE_CHANGED");
        var identity = new CheckoutIdentity();
        em.persist(identity);
        var id = new Key(order.getId(),identity.id);
        var source = UUID.randomUUID();
        String name = product.getName().values().stream().filter(Objects::nonNull).findFirst().orElse(product.getId());
        var line = new OrderLine(product.getId(),name,sale.unit(),
            edit.quantity(),quote.amount().doubleValue());
        line.setId(identity.id);
        line.setCurrency(order.getCurrency());
        OrderProductSnapshot.capture(line,product);
        order.addLine(line);
        em.persist(new OrderLineRef(id,merchant,id,draft,source.toString()));
        em.flush();
        db.sql("""
            insert into bb_draft_order_snapshot(order_id,line_id,draft_id,draft_line_id,product_id,quantity,
                currency,spec,sale_unit,price_mode,snapshot_rate,quote_ref,actor_id)
            values(?,?,?,?,?,?,?,?,?,'PIECE',?,?,?)
            """).params(order.getId(),identity.id,draft,source,product.getId(),edit.quantity(),order.getCurrency(),
                edit.spec(),sale.unit(),quote.amount(),quote.priceToken(),merchant).update();
        return event(new Row(identity.id,product.getId(),edit.spec(),sale.unit(),"PIECE",0,0,0,0,0),edit.quantity());
    }
}

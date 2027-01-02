package com.bobbuy.service;

import com.bobbuy.model.OrderStatus;
import com.bobbuy.model.OrderLineRef.Key;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.service.MerchantPurchases.*;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantStockEntry {
    public record SelectionInput(long tripId, UUID profileId, List<Selection> units) {
        public SelectionInput { units=List.copyOf(units); }
    }
    public record Row(Selection unit, String productId, String spec, String saleUnit, BigDecimal grams,
                      Target target, BigDecimal price) {
        public Row {
            if (grams!=null) grams=grams.stripTrailingZeros();
            if (price!=null) price=price.stripTrailingZeros();
        }
    }
    public record Preview(SelectionInput selection,int matchedCount,int addedCount,boolean createOrder,List<Row> rows) {
        public Preview { rows=List.copyOf(rows); }
    }
    public record Result(List<Long> orderIds,List<Selection> units,int matchedCount,int addedCount) {}
    private static final MerchantOperations.Operation<Preview,Result> ENTRY =
            new MerchantOperations.Operation<>("stock-entry",Result.class);

    private final MerchantOperations operations;
    private final MerchantWorkScope scope;
    private final MerchantPurchases purchases;
    private final MerchantStock stock;
    private final StockOrderAdapters adapters;
    private final MerchantMultiDrafts drafts;
    private final MerchantDraftSubmission submit;
    private final BobbuyStore store;
    private final OrderWriteCoordinator writers;
    private final ProductRepository products;
    private final ProductSaleService sales;
    private final Optional<MerchantPurchases.Admission> admission;
    private final JdbcClient db;
    private final TripAdmission trips;

    public MerchantStockEntry(MerchantOperations operations, MerchantWorkScope scope, MerchantPurchases purchases,
            MerchantStock stock, StockOrderAdapters adapters, MerchantMultiDrafts drafts,
            MerchantDraftSubmission submit, BobbuyStore store, OrderWriteCoordinator writers,
            ProductRepository products, ProductSaleService sales, Optional<MerchantPurchases.Admission> admission,
            JdbcClient db, TripAdmission trips) {
        this.trips=trips;
        this.operations=operations;
        this.scope=scope;
        this.purchases=purchases;
        this.stock=stock;
        this.adapters=adapters;
        this.drafts=drafts;
        this.submit=submit;
        this.store=store;
        this.writers=writers;
        this.products=products;
        this.sales=sales;
        this.admission=admission;
        this.db=db;
    }

    private static void require(boolean valid,String reason) {
        if (!valid) throw new Conflict(reason);
    }

    private List<UUID> ids(SelectionInput input) {
        require(input!=null && input.profileId()!=null && !input.units().isEmpty()
                && input.units().size()<=99,"ENTRY_SELECTION");
        var ids=input.units().stream().map(Selection::stockUnitId).toList();
        require(!ids.contains(null) && new HashSet<>(ids).size()==ids.size(),"ENTRY_DUPLICATE");
        return ids;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Preview preview(SelectionInput input) {
        return plan(input,false);
    }

    private Preview plan(SelectionInput input, boolean locked) {
        var ids=ids(input);
        long merchant=scope.readPlacement(input.tripId()).merchantId();
        require(locked ? admission.isPresent() && admission.get().allowed(merchant,input.tripId())
                : trips.stockAccessAllowed(merchant,input.tripId()),"STOCK_ORDER_DISABLED");
        require(db.sql("select 1 from bb_trip_customer where trip_id=? and merchant_id=? and profile_id=?")
                .params(input.tripId(),merchant,input.profileId()).query(Integer.class).optional().isPresent(),"ENTRY_MEMBER");
        var available=purchases.availableFor(input.profileId(),ids);
        var needs=new HashMap<Item,Deque<Target>>();
        var special=new HashSet<Item>();
        for (var need:purchases.needs(input.tripId(),input.profileId())) {
            if (!need.priced()) { special.add(need.item()); continue; }
            var t=need.target();
            var queue=needs.computeIfAbsent(need.item(),ignored -> new ArrayDeque<>());
            if (queue.size()>=ids.size()) continue;
            int open=need.pending()-adapters.additionalReserved(new Key(t.orderId(),t.lineId()));
            for (int i=0;i<open && queue.size()<ids.size();i++) queue.add(t);
        }
        var prices=new HashMap<Item,BigDecimal>();
        var rows=new ArrayList<Row>();
        int added=0;
        for (var selection:input.units()) {
            var unit=available.get(selection.stockUnitId());
            require(unit!=null && unit.unit().equals(selection),"ENTRY_STALE " + selection.stockUnitId());
            var item=unit.item();
            var queue=needs.get(item);
            Target target=queue==null?null:queue.poll();
            require(target!=null || !special.contains(item),"STOCK_PRICE_REVIEW");
            if (target==null) added++;
            rows.add(new Row(selection,item.productId(),item.spec(),item.unit(),unit.piece().grams(),target,
                    target==null ? prices.computeIfAbsent(item,i -> quote(merchant,i)) : null));
        }
        return new Preview(input,rows.size()-added,added,added>0,rows);
    }

    private BigDecimal quote(long owner, Item item) {
        var product=products.findById(item.productId()).orElseThrow(() -> new Conflict("ENTRY_PRODUCT"));
        require(Objects.equals(product.getMerchantId(),owner) && MerchantProductLookup.enabled(product)
                && "JPY".equals(item.currency()) && product.getCatalogData()!=null
                && product.getCatalogData().specification()!=null
                && product.getCatalogData().specification().containsValue(item.spec()),"ENTRY_PRODUCT");
        return sales.quote(product).filter(q -> item.currency().equals(q.currency()) && item.unit().equals(q.unit()))
                .orElseThrow(() -> new Conflict("ENTRY_PRICE")).amount();
    }

    @Transactional
    public Result confirm(UUID key,Preview expected) {
        return operations.execute(ENTRY,key,expected,() -> apply(expected),this::authorize);
    }

    @Transactional(readOnly=true)
    public Result result(UUID key) { return operations.result(ENTRY,key,this::authorize); }

    private void authorize(Result result) { result.orderIds().forEach(scope::order); }

    private Result apply(Preview expected) {
        var input=expected.selection();
        var sources=purchases.availableFor(input.profileId(),ids(input));
        var trips=new TreeSet<Long>();
        trips.add(input.tripId());
        for (var unit:sources.values()) if (unit.sourceTripId()!=null) trips.add(unit.sourceTripId());
        writers.trips(trips);
        trips.forEach(writers::requireWritableFlow);
        scope.lockForPlacement(input.tripId());
        var plan=plan(input,true);
        require(plan.equals(expected),"ENTRY_CHANGED");
        var groups=new LinkedHashMap<Target,List<Selection>>();
        var additions=new LinkedHashMap<Item,List<Row>>();
        for (var row:plan.rows()) {
            if (row.target()!=null) groups.computeIfAbsent(row.target(),k -> new ArrayList<>()).add(row.unit());
            else additions.computeIfAbsent(sources.get(row.unit().stockUnitId()).item(),k -> new ArrayList<>()).add(row);
        }
        var orders=new TreeSet<Long>();
        groups.keySet().forEach(t -> orders.add(t.orderId()));
        orders.forEach(scope::lockForEdit);
        if (!additions.isEmpty()) orders.add(create(input,additions,groups));
        purchases.lockStock(input.units());
        var updated=new HashMap<UUID,Selection>();
        groups.forEach((target,units) -> {
            var move=new MerchantStock.Move(input.tripId(),input.profileId(),target,units,MerchantStock.Action.ADD,"Stock entry");
            stock.move(UUID.randomUUID(),move).units().forEach(s -> updated.put(s.stockUnitId(),s));
        });
        return new Result(List.copyOf(orders),input.units().stream().map(s -> updated.get(s.stockUnitId())).toList(),
                plan.matchedCount(),plan.addedCount());
    }

    private long create(SelectionInput input, Map<Item,List<Row>> additions, Map<Target,List<Selection>> groups) {
        var lines=new ArrayList<MerchantMultiDrafts.Line>();
        var byLine=new LinkedHashMap<UUID,List<Row>>();
        additions.forEach((item,rows) -> {
            UUID id=UUID.randomUUID();
            byLine.put(id,rows);
            lines.add(new MerchantMultiDrafts.Line(id,List.of(),item.productId(),item.spec(),rows.size(),item.unit(),
                    MerchantMultiDrafts.Pricing.DEFAULT,null,MerchantMultiDrafts.Match.MATCHED,
                    MerchantMultiDrafts.PriceMode.valueOf(item.mode().name()),null));
        });
        var content=new MerchantMultiDrafts.Content(MerchantMultiDrafts.Source.MANUAL,"JPY",List.of(),lines);
        var draft=drafts.create(UUID.randomUUID(),new MerchantMultiDrafts.Create(input.profileId(),input.tripId(),content));
        var placed=submit.submit(UUID.randomUUID(),draft.draftId(),new MerchantDraftSubmission.Input(draft.revision(),Map.of()));
        var order=store.updateOrderStatus(placed.orderId(),OrderStatus.CONFIRMED);
        byLine.forEach((source,rows) -> {
            long line=placed.lineIds().get(source);
            var rate=db.sql("select snapshot_rate from bb_draft_order_snapshot where order_id=? and line_id=?")
                    .params(order.getId(),line).query(BigDecimal.class).single();
            require(rate!=null && rate.compareTo(rows.get(0).price())==0,"ENTRY_PRICE_CHANGED");
            groups.put(new Target(order.getId(),line,order.getOrderRevision(),0),rows.stream().map(Row::unit).toList());
        });
        return order.getId();
    }
}

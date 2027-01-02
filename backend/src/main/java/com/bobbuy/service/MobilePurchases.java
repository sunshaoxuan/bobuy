package com.bobbuy.service;

import com.bobbuy.model.*;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.service.MerchantPurchases.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MobilePurchases {
    public record Row(Summary summary, Map<String,String> name, String number, String supplier,
                      Long version, ProductSaleService.Quote quote, int prepared) {}
    public record Board(long trip, boolean legacy, boolean writable, boolean photos, List<Row> rows, List<MobileDemand.Source> sources) {}
    public record Split(Target target, List<Piece> pieces, int shortage, String reason) {}
    public record Input(long trip, Item item, Instant purchasedAt, String priceToken, List<Split> splits) {}
    public record Receipt(long trip, Batch batch, List<Decision> decisions) {}

    private static final MerchantOperations.Operation<Input,Receipt> SAVE =
            new MerchantOperations.Operation<>("mobile-purchase", Receipt.class);
    private final MerchantWorkScope scope;
    private final MerchantOperations operations;
    private final MerchantPurchases purchases;
    private final Optional<MerchantPurchases.Admission> admission;
    private final OrderWriteCoordinator locks;
    private final MobileDemand demand;
    private final TripAdmission flow;
    private final ProductRepository products;
    private final ProductSaleService sales;
    private final FieldLabelListing listings;
    private final CostcoPinnedStageReviewer reviewer;
    private final EntityManager entities;
    private final boolean enabled;
    private final FieldLabelPilot photos;

    public MobilePurchases(MerchantWorkScope scope, MerchantOperations operations, MerchantPurchases purchases,
            Optional<MerchantPurchases.Admission> admission, OrderWriteCoordinator locks, TripAdmission flow, MobileDemand demand,
            ProductRepository products, ProductSaleService sales, EntityManager entities,
            FieldLabelListing listings, CostcoPinnedStageReviewer reviewer,
            @Value("${bobbuy.mobile-purchase.enabled:false}") boolean enabled,
            FieldLabelPilot photos) {
        this.scope = scope;
        this.operations = operations;
        this.purchases = purchases;
        this.admission = admission;
        this.locks = locks;
        this.flow = flow;
        this.demand = demand;
        this.products = products;
        this.sales = sales;
        this.listings = listings;
        this.reviewer = reviewer;
        this.entities = entities;
        this.enabled = enabled;
        this.photos = photos;
    }

    private static void require(boolean valid) {
        if (!valid) throw new MerchantPurchases.Conflict("MOBILE_PURCHASE_CONFLICT");
    }

    private boolean active(Trip trip) {
        return !trip.isDeleted() && !trip.isSettlementFrozen()
                && (trip.getStatus() == TripStatus.PUBLISHED || trip.getStatus() == TripStatus.IN_PROGRESS);
    }

    @Transactional(readOnly=true)
    public Map<String,String> listingCategories(long trip) {
        long owner = scope.legacyTrip(trip).merchantId();
        require(enabled && photos.allowed(owner) && flow.effectiveMode(trip) == TripAdmission.Mode.ACTIVE);
        return reviewer.archiveCategoryOptions();
    }

    private Optional<ProductSaleService.Quote> quote(Product product, Item item) {
        if (product.getVisibilityStatus()==ProductVisibility.DRAFTER_ONLY && !product.isDeleted()) {
            var origin = listings.origin(product.getMerchantId(),product.getId());
            if (origin!=null && origin.unit().equals(item.unit()))
                return sales.effectiveAt(product,sales.now());
        }
        return sales.quote(product);
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Board board(long trip) {
        long owner = scope.legacyTrip(trip).merchantId();
        var mode = flow.effectiveMode(trip);
        if (mode == TripAdmission.Mode.LEGACY) return new Board(trip,true,false,false,List.of(),List.of());
        boolean writable = enabled && mode == TripAdmission.Mode.ACTIVE;
        var added = demand.added(owner,trip);
        var rows = purchases.demand(trip).stream().map(summary -> {
            var item = summary.item();
            var product = products.findById(item.productId()).filter(p -> Objects.equals(p.getMerchantId(),owner))
                    .orElseThrow(() -> new MerchantPurchases.Conflict("PURCHASE_PRODUCT"));
            var catalog = product.getCatalogData();
            int prepared = Math.toIntExact(summary.households().stream().filter(h -> h.balance().allocated()>0)
                    .flatMap(h -> purchases.allocations(h.target().orderId(),h.target().lineId()).stream())
                    .filter(s -> !Objects.equals(s.sourceTripId(),trip) || added.contains(s.allocationId())).count());
            return new Row(summary, product.getName(), product.getItemNumber(),
                    catalog == null ? null : catalog.supplierId(),product.getRecordVersion(),
                    quote(product,item).filter(q -> item.currency().equals(q.currency())
                            && item.unit().equals(q.unit())).orElse(null),prepared);
        }).toList();
        return new Board(trip,false,writable,writable && photos.allowed(owner),rows,demand.pending(owner,trip));
    }

    @Transactional
    public MerchantMultiDrafts.Receipt link(long trip, UUID key, MobileDemand.Link input) {
        long owner=scope.legacyTrip(trip).merchantId();
        require(enabled && flow.effectiveMode(trip)==TripAdmission.Mode.ACTIVE);
        var receipt=demand.link(owner,trip,key,input);
        // B2 edit holds the draft and placement locks. Recheck before committing either write.
        flow.requireActive(trip);
        return receipt;
    }

    private void authorize(long trip, Receipt receipt) {
        require(receipt.trip()==trip);
        scope.legacyTrip(trip);
        receipt.decisions().forEach(d -> scope.order(d.target().orderId()));
    }

    @Transactional(readOnly=true)
    public Receipt result(long trip, UUID operation) {
        return operations.result(SAVE,operation,r -> authorize(trip,r));
    }

    @Transactional
    public Receipt save(long trip, UUID operation, Input input) {
        long owner = scope.legacyTrip(trip).merchantId();
        require(input.trip()==trip);
        return operations.execute(SAVE,operation,input,() -> {
            Trip locked = locks.trip(trip);
            require(enabled && active(locked) && Objects.equals(locked.getAgentId(),owner)
                    && admission.isPresent() && admission.get().allowed(owner,trip));
            return commit(owner,input);
        },r -> authorize(trip,r));
    }

    private Receipt commit(long owner, Input input) {
        require(input.item()!=null && input.splits()!=null && !input.splits().isEmpty()
                && input.splits().size()<=500 && input.purchasedAt()!=null);
        var summary = purchases.demand(input.trip()).stream().filter(s -> s.item().equals(input.item()))
                .findFirst().orElseThrow(() -> new MerchantPurchases.Conflict("PURCHASE_CHANGED"));
        var remaining = new HashMap<Target,Integer>();
        summary.households().forEach(h -> remaining.put(h.target(),h.balance().pending()));
        var orders = new TreeSet<Long>();
        var pieces = new ArrayList<Piece>();
        for (var split : input.splits()) {
            require(split!=null && split.target()!=null && split.pieces()!=null && split.shortage()>=0);
            var pending = remaining.remove(split.target());
            long count = (long)split.pieces().size()+split.shortage();
            require(pending!=null && count>0 && count<=pending && pieces.size()+split.pieces().size()<=500);
            require(split.pieces().stream().allMatch(p -> p!=null && p.originalCost()!=null));
            orders.add(split.target().orderId());
            pieces.addAll(split.pieces());
        }
        for (long order : orders) require(Objects.equals(scope.lockForEdit(order).tripId(),input.trip()));
        Batch batch = null;
        if (!pieces.isEmpty()) {
            var product = products.lockById(input.item().productId()).orElseThrow();
            entities.refresh(product,LockModeType.PESSIMISTIC_WRITE);
            require(Objects.equals(product.getMerchantId(),owner) && !product.isDeleted());
            var quote = quote(product,input.item()).filter(q -> input.item().currency().equals(q.currency())
                    && input.item().unit().equals(q.unit()));
            require(Objects.equals(input.priceToken(),quote.map(ProductSaleService.Quote::priceToken).orElse(null)));
            batch = purchases.buy(UUID.randomUUID(),new Purchase(input.trip(),input.purchasedAt(),
                    List.of(new PurchaseLine(input.item(),pieces))));
        }
        var decisions = new ArrayList<Decision>();
        int start = 0;
        for (var split : input.splits()) {
            int end = start+split.pieces().size();
            List<Selection> units = batch==null ? List.of() : batch.units().subList(start,end);
            decisions.add(purchases.apply(UUID.randomUUID(),new Change(split.target(),units,split.shortage(),split.reason())));
            start = end;
        }
        return new Receipt(input.trip(),batch,decisions);
    }
}

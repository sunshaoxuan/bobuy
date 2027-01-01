package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.service.MerchantPurchases.Conflict;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.service.MerchantDraftSubmission.Input;
import com.bobbuy.service.MerchantMultiDrafts.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.jdbc.Sql;

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:d1_purchase;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V77__merchant_purchase.sql"})
class MerchantPurchasesTest {
    @Autowired MerchantDraftSubmission submit;
    @Autowired MerchantMultiDrafts drafts;
    @Autowired BobbuyStore store;
    @Autowired ProductRepository products;
    @Autowired OrderHeaderRepository orders;
    @Autowired JdbcClient db;
    @MockBean MerchantDraftSubmission.PieceAdmission admission;

    private final UUID profile = UUID.randomUUID();
    private final UUID fragment = UUID.randomUUID();
    private final UUID extra = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();
    private final Input input = new Input(1, Map.of(extra,"greeting"));
    private Product product;
    private Long trip;

    @BeforeEach void seed() {
        store.seed();
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Synthetic')")
            .param(profile).update();
        trip = store.createTrip(new Trip(null,1000L,"B2",LocalDate.now().plusDays(2),TripStatus.PUBLISHED,null)).getId();
        product = products.findByMerchantId(1000L).get(0);
        product.setCartEnabled(true);
        product.setVisibilityStatus(ProductVisibility.PUBLIC);
        product.setOrderMethod(OrderMethod.PRE_ORDER);
        product.setCurrency("JPY");
        product.setCatalogData(new ProductCatalogData(Map.of("ja-JP","large"),null,"box",List.of(),null,null,null,null));
        product.setSale(new ProductSale(BigDecimal.valueOf(980),"JPY","box",null,null,1L,1000L,Instant.now(),true));
        products.saveAndFlush(product);
        login(1000);
        when(admission.allowed(eq(1000L),argThat(d -> d != null && profile.equals(d.profileId())
            && trip.equals(d.tripId()) && d.content().lines().stream().allMatch(l -> product.getId().equals(l.productId())))))
            .thenReturn(true);
    }

    private void login(long id) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Long.toString(id), null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private Line line(int quantity, Pricing pricing, String spec) {
        return new Line(UUID.randomUUID(),List.of(fragment),product.getId(),spec,quantity,"box",pricing,
            pricing == Pricing.MANUAL ? BigDecimal.valueOf(1200) : null,Match.MATCHED);
    }

    @Autowired MerchantPurchases purchases;
    @MockBean MerchantPurchases.Admission gate;

    private Item item(Mode mode) {
        return new Item(product.getId(),"large","box","JPY",mode);
    }
    private Purchase purchase(Long tripId, int count) {
        return new Purchase(tripId,Instant.parse("2027-01-01T03:00:00Z"),List.of(
            new PurchaseLine(item(Mode.PIECE), Collections.nCopies(count,new Piece(BigDecimal.valueOf(400),null)))));
    }
    private long submitOrder() {
        var content = new Content(Source.PASTE,"JPY",
            List.of(new Fragment(fragment,"four boxes"),new Fragment(extra,"hi")),
            List.of(line(4,Pricing.DEFAULT,"large"),line(2,Pricing.DEFAULT,"large")));
        var id = drafts.create(UUID.randomUUID(),new Create(profile,trip,content)).draftId();
        return submit.submit(UUID.randomUUID(),id,input).orderId();
    }
    private List<Demand> confirm(long id) {
        var order = orders.findById(id).orElseThrow();
        order.setStatus(OrderStatus.CONFIRMED);
        orders.saveAndFlush(order);
        when(gate.allowed(1000,trip)).thenReturn(true);
        return purchases.demand(trip).get(0).households();
    }
    private Change give(Target t, Selection unit) {
        return new Change(t,List.of(unit),0,null);
    }
    private Decision apply(Change c) {
        return purchases.apply(UUID.randomUUID(),c);
    }

    @Test void purchaseTimeAcrossZones() {
        when(gate.allowed(1000,null)).thenReturn(true);
        Instant at = OffsetDateTime.parse("2027-01-02T00:15:30.123456+09:00").toInstant();
        var batch = purchases.buy(key,new Purchase(null,at,purchase(null,1).lines()));
        var stored = db.sql("select purchased_at from bb_purchase_batch where id=?")
                .param(batch.batchId()).query((r,n) -> r.getObject(1,OffsetDateTime.class)).single();
        assertThat(stored.getOffset()).isEqualTo(ZoneOffset.UTC);
        assertThat(stored.toInstant()).isEqualTo(at);
        var read = purchases.stock(batch.units().get(0).stockUnitId()).purchasedAt();
        assertThat(read.atOffset(ZoneOffset.ofHours(-8)))
                .isEqualTo(OffsetDateTime.parse("2027-01-01T07:15:30.123456-08:00"));
    }

    @Test void partialMultipleAndShortage() {
        long id = submitOrder();
        assertThat(purchases.demand(trip)).isEmpty();
        var rows = confirm(id);
        assertThat(rows).hasSize(2);
        var row = rows.stream().filter(r -> r.balance().requested()==4).findFirst().orElseThrow();
        assertThat(row.descriptions()).containsExactly(new Fragment(fragment,"four boxes"));
        assertThat(row.profileId()).isEqualTo(profile);
        var input = purchase(trip,5);
        var batch = purchases.buy(key,input);
        assertThat(purchases.buy(key,input)).isEqualTo(batch);
        assertThat(purchases.batchResult(key)).isEqualTo(batch);
        assertThatThrownBy(() -> purchases.buy(key,purchase(trip,4))).isInstanceOf(MerchantOperations.Conflict.class);
        var units = batch.units();
        var change = new Change(row.target(),units.subList(0,2),0,null);
        var first = purchases.apply(key,change);
        assertThat(first.balance().pending()).isEqualTo(2);
        assertThat(purchases.apply(key,change)).isEqualTo(first);
        assertThat(purchases.decisionResult(key)).isEqualTo(first);
        assertThatThrownBy(() -> apply(give(row.target(),units.get(2)))).hasMessage("PURCHASE_REVISION");
        assertThatThrownBy(() -> apply(new Change(first.target(),units.subList(2,5),0,null))).hasMessage("PURCHASE_EXCESS");
        var second = apply(give(first.target(),units.get(2)));
        assertThat(second.balance().pending()).isOne();
        assertThatThrownBy(() -> apply(new Change(second.target(),List.of(),1," "))).hasMessage("PURCHASE_REASON");
        assertThat(apply(new Change(second.target(),List.of(),1,"sold out")).balance()).isEqualTo(new Balance(4,3,1));
        var summary = purchases.demand(trip).get(0);
        assertThat(summary.total()).isEqualTo(new Balance(6,3,1));
        assertThat(summary.total().pending()).isEqualTo(2);
        var other = rows.stream().filter(r -> r.balance().requested()==2).findFirst().orElseThrow();
        assertThat(apply(new Change(other.target(),List.of(),2,"sold out")).balance().pending()).isZero();
        assertThat(purchases.stock(units.get(3).stockUnitId()).state()).isEqualTo("AVAILABLE");
        var stock = purchases.stock(units.get(1).stockUnitId());
        assertThat(stock.ordinal()).isEqualTo(2);
        assertThat(stock.lineId()).isEqualTo(row.target().lineId());
        assertThat(stock.allocationId()).isEqualTo(first.allocations().get(stock.unit().stockUnitId()));
        assertThat(stock.piece().originalCost()).isEqualByComparingTo("400");
        assertThat(stock.purchasedAt()).isEqualTo(input.purchasedAt());
    }

    @Test void noTripPackagesAndIsolation() {
        var weighted = new Purchase(null,Instant.now(),List.of(new PurchaseLine(item(Mode.PER_100G),
                List.of(new Piece(null,BigDecimal.valueOf(318)),new Piece(null,BigDecimal.valueOf(407))))));
        assertThatThrownBy(() -> purchases.buy(key,weighted)).hasMessage("PURCHASE_DISABLED");
        when(gate.allowed(1000,null)).thenReturn(true);
        assertThatThrownBy(() -> purchases.buy(key,new Purchase(null,Instant.now(),List.of(
                new PurchaseLine(item(Mode.PER_100G),List.of(new Piece(null,null))))))).hasMessage("PURCHASE_WEIGHT");
        var units = purchases.buy(key,weighted).units();
        var a = purchases.stock(units.get(0).stockUnitId());
        var b = purchases.stock(units.get(1).stockUnitId());
        assertThat(a.packageId()).isNotNull().isNotEqualTo(b.packageId());
        assertThat(a.sourceTripId()).isNull();
        assertThat(a.piece().grams()).isEqualByComparingTo("318");
        assertThat(b.piece().grams()).isEqualByComparingTo("407");
        assertThat(a.piece().originalCost()).isNull();
        var target = confirm(submitOrder()).get(0).target();
        var loose = purchases.buy(UUID.randomUUID(),purchase(null,1)).units().get(0);
        assertThatThrownBy(() -> apply(new Change(target,List.of(loose,units.get(0)),0,null)))
                .hasMessageStartingWith("PURCHASE_UNAVAILABLE");
        assertThat(purchases.stock(loose.stockUnitId()).state()).isEqualTo("AVAILABLE");
        assertThat(apply(give(target,loose)).balance().allocated()).isOne();
        login(2000);
        when(gate.allowed(2000,null)).thenReturn(true);
        assertThatThrownBy(() -> purchases.stock(a.packageId())).hasMessage("PURCHASE_STOCK");
        assertThatThrownBy(() -> purchases.buy(key,weighted)).hasMessage("PURCHASE_PRODUCT");
        assertThatThrownBy(() -> purchases.batchResult(key)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> purchases.demand(trip)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> apply(give(target,units.get(1)))).isInstanceOf(ApiException.class);
    }

    @Test void frozenAndInvalidBasis() {
        var id = submitOrder();
        var t = confirm(id).get(0).target();
        var wrong = new Item(product.getId(),"large","bag","JPY",Mode.PIECE);
        assertThatThrownBy(() -> purchases.buy(key,new Purchase(trip,Instant.now(),List.of(
            new PurchaseLine(wrong,List.of(new Piece(null,null))))))).hasMessage("PURCHASE_BASIS");
        var unit = purchases.buy(key,purchase(trip,1)).units().get(0);
        assertThatThrownBy(() -> apply(new Change(t,List.of(unit,unit),0,null))).hasMessage("PURCHASE_DUPLICATE");
        assertThatThrownBy(() -> apply(give(new Target(id,t.lineId(),t.orderRevision()+1,0),unit)))
                .hasMessage("PURCHASE_ORDER");
        var order = orders.findById(id).orElseThrow();
        order.setBillingConfirmedAt(LocalDateTime.now());
        var frozen = orders.saveAndFlush(order);
        assertThat(purchases.demand(trip)).isEmpty();
        assertThatThrownBy(() -> apply(give(new Target(id,t.lineId(),frozen.getOrderRevision(),0),unit)))
                .hasMessage("PURCHASE_ORDER");
    }

    @Test void oneUnitTwoLines() throws Exception {
        var rows = confirm(submitOrder());
        var unit = purchases.buy(key,purchase(trip,1)).units().get(0);
        var pool = Executors.newFixedThreadPool(2);
        var start = new CyclicBarrier(2);
        try {
            var calls = rows.stream().map(row -> pool.submit(() -> {
                login(1000);
                try {
                    start.await(5,TimeUnit.SECONDS);
                    apply(give(row.target(),unit));
                    return true;
                } catch (Conflict conflict) {
                    assertThat(conflict).hasMessageStartingWith("PURCHASE_STALE");
                    return false;
                } finally { clear(); }
            })).toList();
            assertThat(List.of(calls.get(0).get(10,TimeUnit.SECONDS),calls.get(1).get(10,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true,false);
            assertThat(purchases.demand(trip).get(0).total().allocated()).isOne();
        } finally { pool.shutdownNow(); }
    }

    @Test void lookupByBatchAndLine() {
        long id = submitOrder();
        // B2 currently only submits piece orders. Simulate the weighted V74 basis before confirmation.
        db.sql("update bb_draft_order_snapshot set price_mode='PER_100G' where order_id=?").param(id).update();
        var rows = confirm(id);
        var t = rows.get(0).target();
        var batch = purchases.buy(key,new Purchase(trip,Instant.now(),List.of(new PurchaseLine(item(Mode.PER_100G),
                List.of(new Piece(null,BigDecimal.valueOf(318)),new Piece(null,BigDecimal.valueOf(407)))))));
        var decision = apply(new Change(t,batch.units(),0,null));
        var units = purchases.batchUnits(batch.batchId());
        assertThat(units).extracting(Stock::ordinal).containsExactly(1,2);
        assertThat(units).extracting(Stock::allocationId).containsExactlyInAnyOrderElementsOf(decision.allocations().values());
        assertThat(purchases.allocations(id,t.lineId())).containsExactlyInAnyOrderElementsOf(units);
        assertThat(purchases.allocations(id,rows.get(1).target().lineId())).isEmpty();
        login(2000);
        assertThat(purchases.batchUnits(batch.batchId())).isEmpty();
        assertThatThrownBy(() -> purchases.allocations(id,t.lineId())).isInstanceOf(ApiException.class);
    }
}

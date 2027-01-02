package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.service.MerchantDraftSubmission.Input;
import com.bobbuy.service.MerchantMultiDrafts.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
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
    "spring.datasource.url=jdbc:h2:mem:trip_admission;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V77__merchant_purchase.sql", "/db/migration/V82__merchant_receipts.sql",
      "/db/migration/V85__merchant_trip_admission.sql", "/db/migration/V85__merchant_trip_admission.sql"})
class TripAdmissionTest {
    @Autowired MerchantDraftSubmission submit;
    @Autowired MerchantMultiDrafts drafts;
    @Autowired BobbuyStore store;
    @Autowired ProductRepository products;
    @Autowired TripAdmission flow;
    @Autowired TripCustomers customers;
    @Autowired ProcurementHudService hud;
    @Autowired com.bobbuy.repository.ProcurementReceiptRepository receipts;
    @Autowired JdbcClient db;
    @MockBean TripAdmission.SyntheticPermit permit;

    private final UUID profile = UUID.randomUUID();
    private final UUID fragment = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();
    private final Input input = new Input(1, Map.of());
    private Product product;
    private Long trip;

    @BeforeAll static void useMigration(@Autowired JdbcClient db, @Autowired javax.sql.DataSource source) throws Exception {
        try (var connection = source.getConnection()) {
            assertThat(connection.getMetaData().getURL()).isEqualTo("jdbc:h2:mem:trip_admission");
        }
        // Replace Hibernate's empty test table with the actual V85 DDL before @Sql.
        db.sql("drop table bb_merchant_trip_admission").update();
    }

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
    }

    private void login(long id) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Long.toString(id), null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private Line line() {
        return new Line(UUID.randomUUID(),List.of(fragment),product.getId(),"large",2,"box",Pricing.DEFAULT,
            null,Match.MATCHED);
    }

    @Autowired MerchantPurchases purchases;


    private Item item(Mode mode) {
        return new Item(product.getId(),"large","box","JPY",mode);
    }
    private Purchase purchase(Long tripId, int count) {
        return new Purchase(tripId,Instant.parse("2027-01-01T03:00:00Z"),List.of(
            new PurchaseLine(item(Mode.PIECE), Collections.nCopies(count,new Piece(BigDecimal.valueOf(400),null)))));
    }

    private UUID draft() {
        var content = new Content(Source.PASTE,"JPY",List.of(new Fragment(fragment,"two")),List.of(line()));
        return drafts.create(UUID.randomUUID(),new Create(profile,trip,content)).draftId();
    }

    private void activate(long id) {
        when(permit.includes(1000,id)).thenReturn(true);
        flow.activate(id);
    }

    private OrderHeader legacy(long id) {
        var order = new OrderHeader(UUID.randomUUID().toString(),1001L,id);
        order.addLine(new OrderLine(product.getId(),"Item",null,2,10));
        return store.upsertOrder(order);
    }

    private void denied(Runnable write) {
        assertThatThrownBy(write::run).isInstanceOf(ApiException.class).hasMessage("error.order.versioned_pricing");
    }

    @Test void offUntilExplicitlyAdmitted() {
        var id = draft();
        assertThat(submit.capability(id,1).allowed()).isFalse();
        denied(() -> flow.activate(trip));
        assertThatThrownBy(() -> purchases.buy(key,purchase(trip,1))).hasMessage("PURCHASE_DISABLED");
        when(permit.includes(1000,trip)).thenReturn(true);
        assertThatThrownBy(() -> submit.submit(key,id,input)).hasMessage("DRAFT_SUBMISSION_DISABLED");
        assertThatThrownBy(() -> purchases.buy(key,purchase(null,1))).hasMessage("PURCHASE_DISABLED");
        login(2000);
        assertThatThrownBy(() -> flow.activate(trip)).hasMessage("error.merchant.trip_scope");
        login(1000);
        activate(trip);
        flow.activate(trip);
        assertThat(submit.capability(id,1).allowed()).isTrue();
        when(permit.includes(1000,trip)).thenReturn(false);
        assertThat(submit.capability(id,1).allowed()).isFalse();
        denied(() -> legacy(trip));
        denied(() -> drafts.edit(key,id,new Edit(1,drafts.get(id).content())));
    }

    @Test void oldDraftAndStoppedEmptyTripCannotConvert() {
        db.sql("insert into bb_merchant_order_draft(id,merchant_id,trip_id,profile_id) values (?,1000,?,?)")
                .params(UUID.randomUUID(),trip,profile).update();
        assertThat(flow.review(trip).legacyDrafts()).isOne();
        denied(() -> activate(trip));
        var empty = store.createTrip(new Trip(null,1000L,"empty",LocalDate.now().plusDays(2),
                TripStatus.PUBLISHED,null)).getId();
        activate(empty);
        flow.stop(empty);
        var review = flow.review(empty);
        assertThat(review.mode()).isEqualTo(TripAdmission.Mode.READ_ONLY);
        assertThat(review.eligible()).isFalse();
        denied(() -> flow.activate(empty));
    }

    @Test void mixedHistoryIsReadOnlyAndNeverSummed() {
        var order = legacy(trip);
        var line = order.getLines().get(0);
        line.setPurchasedQuantity(1);
        order.setExpectedOrderRevision(order.getOrderRevision());
        store.updateOrder(order.getId(),order);
        var receipt = new ProcurementReceipt();
        receipt.setTripId(trip);
        receipt.setReconciliationResult(Map.of("reviewStatus","REVIEWED","quantity",1));
        receipts.saveAndFlush(receipt);
        var review = flow.review(trip);
        assertThat(review.orders()).isOne();
        assertThat(review.purchased()).isOne();
        assertThat(review.reviewed()).isOne();
        assertThat(review.eligible()).isFalse();
        denied(() -> activate(trip));
        assertThat(flow.review(trip)).isEqualTo(review);
        assertThat(legacy(trip).getId()).isPositive();
    }

    @Test void expiredPublishedTripStillConfirmsExistingOrder() {
        activate(trip);
        var placed = submit.submit(key,draft(),input);
        db.sql("update bb_trip set delivery_date=? where id=?")
                .params(LocalDate.now().minusDays(1),trip).update();
        var view = customers.view(trip);
        assertThat(view.orderMode()).isEqualTo(TripAdmission.Mode.ACTIVE);
        assertThat(view.bookable()).isFalse();
        assertThatThrownBy(this::draft).isInstanceOf(ApiException.class).hasMessage("error.merchant.draft_invalid");
        var order = view.entries().get(0).order();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.NEW);
        customers.change(trip,placed.orderId(),new TripCustomers.Change(profile,order.getCustomerId(),
                order.getOrderRevision(),null,null,null,OrderStatus.CONFIRMED));
        assertThat(customers.view(trip).entries().get(0).order().getStatus()).isEqualTo(OrderStatus.CONFIRMED);
    }

    @Test void realSubmissionAllocationStopAndReplay() {
        assertThat(flow.review(trip).eligible()).isTrue();
        assertThat(customers.view(trip).orderMode()).isEqualTo(TripAdmission.Mode.LEGACY);
        activate(trip);
        assertThat(customers.view(trip).orderMode()).isEqualTo(TripAdmission.Mode.ACTIVE);
        denied(() -> legacy(trip));
        denied(() -> hud.saveProcurementReceiptReconciliation(trip,1L,null,null));
        var id = draft();
        var placed = submit.submit(key,id,input);
        store.updateOrderStatus(placed.orderId(),OrderStatus.CONFIRMED);
        var row = purchases.demand(trip).get(0).households().get(0);
        var batch = purchases.buy(key,purchase(trip,2));
        var change = new Change(row.target(),batch.units().subList(0,1),0,null);
        var result = purchases.apply(key,change);
        assertThat(result.balance().allocated()).isOne();
        denied(() -> hud.manualReconcile(trip,product.getId(),placed.businessId(),"another",1));
        var second = submit.submit(UUID.randomUUID(),draft(),input);
        flow.stop(trip);
        assertThat(customers.view(trip).orderMode()).isEqualTo(TripAdmission.Mode.READ_ONLY);
        flow.stop(trip);
        denied(() -> flow.activate(trip));
        denied(() -> store.updateOrderStatus(second.orderId(),OrderStatus.CONFIRMED));
        denied(() -> legacy(trip));
        assertThatThrownBy(() -> purchases.buy(UUID.randomUUID(),purchase(trip,1))).hasMessage("PURCHASE_DISABLED");
        denied(() -> purchases.apply(UUID.randomUUID(),new Change(result.target(),batch.units().subList(1,2),0,null)));
        assertThat(purchases.apply(key,change)).isEqualTo(result);
        assertThat(submit.result(key)).isEqualTo(placed);
        assertThat(purchases.batchResult(key)).isEqualTo(batch);
    }

    @Test void stoppedSourceCannotFeedDifferentActiveTrip() {
        var source = store.createTrip(new Trip(null,1000L,"source",LocalDate.now().plusDays(1),TripStatus.PUBLISHED,null)).getId();
        activate(source);
        var batch = purchases.buy(key,purchase(source,1));
        activate(trip);
        var placed = submit.submit(key,draft(),input);
        store.updateOrderStatus(placed.orderId(),OrderStatus.CONFIRMED);
        var target = purchases.demand(trip).get(0).households().get(0).target();
        flow.stop(source);
        denied(() -> purchases.apply(key,new Change(target,batch.units(),0,null)));
        assertThat(purchases.stock(batch.units().get(0).stockUnitId()).state()).isEqualTo("AVAILABLE");
    }
}

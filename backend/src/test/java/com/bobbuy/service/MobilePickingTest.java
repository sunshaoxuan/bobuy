package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.service.MerchantPicking.*;
import com.bobbuy.api.MobilePickingController.Request;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.bobbuy.service.MerchantPicking.State;
import com.bobbuy.service.MerchantPicking.Receipt;
import org.springframework.transaction.support.TransactionTemplate;
import com.bobbuy.repository.OrderHeaderRepository;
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
    "spring.datasource.url=jdbc:h2:mem:d3_mobile;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V77__merchant_purchase.sql", "/db/migration/V79__merchant_price_revision.sql",
      "/db/migration/V82__merchant_receipts.sql", "/db/migration/V83__merchant_pick_review.sql"})
class MobilePickingTest {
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
        product.setCategoryId("fruit");
        product.setCartEnabled(true);
        product.setVisibilityStatus(ProductVisibility.PUBLIC);
        product.setOrderMethod(OrderMethod.PRE_ORDER);
        product.setCurrency("JPY");
        product.setCatalogData(new ProductCatalogData(Map.of("ja-JP","large"),null,"box",List.of(),null,null,null,null));
        product.setSale(new ProductSale(BigDecimal.valueOf(980),"JPY","box",null,null,1L,1000L,Instant.now(),true));
        products.saveAndFlush(product);
        login(1000);
        when(enabled.allowed(1000,trip)).thenReturn(true);

        when(admission.allowed(eq(1000L),argThat(d -> d != null && d.profileId() != null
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

    @Autowired MerchantPicking picking;
    @Autowired TransactionTemplate tx;
    @MockBean MerchantPicking.Admission enabled;
    @MockBean PickingEvidence.DeliveryFacts delivery;
    @MockBean MerchantPriceRevisions.EvidenceProvider supply;
    @MockBean MerchantReceipts.Admission receiptsGate;
    @Autowired MerchantPriceRevisions prices;
    @Autowired MerchantReceipts receipts;
    @Autowired com.bobbuy.api.MobilePickingController controller;

    private Demand four(long order) {
        return confirm(order).stream().filter(d -> d.target().orderId()==order && d.balance().requested()==4)
                .findFirst().orElseThrow();
    }
    @Test void priceReceiptAndDelivery() throws Exception {
        var http = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
        String path = "/api/merchant/picking";
        http.perform(get(path+"/trips/"+trip)).andExpect(status().isOk()).andExpect(jsonPath("$.data.rows").isEmpty());
        var t = four(submitOrder()).target();
        var units = purchases.buy(key,purchase(trip,1)).units();
        purchases.apply(key,new MerchantPurchases.Change(t,units,1,"sold out"));
        var row = controller.view(trip).getData().rows().stream().filter(r -> r.requested()==4).findFirst().orElseThrow();
        assertThat(row.pending()).isEqualTo(2);
        assertThat(row.shortage()).isOne();
        assertThat(row.customer()).startsWith("Synthetic #");
        var a = row.portions().get(0);
        assertThat(a.priceConfirmed()).isFalse();
        assertThat(a.receipt()).isEqualTo(Receipt.MISSING);
        var op = UUID.randomUUID();
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        http.perform(post(path+"/review").contentType("application/json").header("X-Operation-Id",op)
                .content(json.writeValueAsString(new Request(a.token(),true)))).andExpect(status().isOk());
        var picked = controller.result(op).getData().token();
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> picking.requireDeliverable(picked)))
                .hasMessageStartingWith("PICK_NOT_DELIVERABLE");
        var stock = purchases.stock(picked.unit().stockUnitId());
        var unit = new MerchantPriceRevisions.Unit(stock.allocationId(),stock.unit().stockUnitId(),7,null,null);
        when(supply.current(eq(1000L),any())).thenAnswer(call ->
                ((MerchantPriceRevisions.Line)call.getArgument(1)).lineId()==t.lineId()
                 ? new MerchantPriceRevisions.Supply(List.of(unit),1,null)
                 : new MerchantPriceRevisions.Supply(List.of(),0,null));
        var target = new MerchantPriceRevisions.Target(t.orderId(),t.lineId(),stock.allocationId(),0,7);
        prices.revise(UUID.randomUUID(),new MerchantPriceRevisions.Edit(target,null,false,"default"));
        prices.confirm(UUID.randomUUID(),new MerchantPriceRevisions.Target(t.orderId(),t.lineId(),stock.allocationId(),1,7),"ok");
        tx.executeWithoutResult(s -> picking.requireDeliverable(picked));
        when(receiptsGate.allowed(1000,trip)).thenReturn(true);
        var ticket = new MerchantReceipts.Ticket(trip,"T","Shop",Instant.now(),"JPY",BigDecimal.TEN);
        var upload = new MerchantReceipts.Upload(ticket,"test.jpg","YWJj");
        var id = receipts.upload(UUID.randomUUID(),upload).receiptId();
        var share = new MerchantReceipts.Share(stock.purchaseLineId(),stock.unit(),BigDecimal.TEN,BigDecimal.ZERO);
        var line = new MerchantReceipts.Line(UUID.randomUUID(),"box",stock.item(),1,null,BigDecimal.TEN,BigDecimal.ZERO,false,List.of(share));
        receipts.confirm(UUID.randomUUID(),new MerchantReceipts.Review(id,0,List.of(line),Set.of()));
        assertThat(controller.view(trip).getData().rows()).flatExtracting(MobilePicking.Row::portions)
                .extracting(Portion::receipt).containsExactly(Receipt.MATCHED);
        when(delivery.delivered(t.orderId(),t.lineId(),stock.allocationId())).thenReturn(true);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> picking.requireRemovable(picked))).hasMessageStartingWith("PICK_FROZEN");
        when(delivery.delivered(t.orderId(),t.lineId(),stock.allocationId())).thenReturn(false);
        assertThat(controller.review(UUID.randomUUID(),new Request(picked,false)).getData().picked()).isFalse();
        when(enabled.allowed(1000,trip)).thenReturn(false);
        var disabled = controller.view(trip).getData();
        assertThat(disabled.legacy()).isFalse();
        assertThat(disabled.writable()).isFalse();
        login(2000);
        assertThatThrownBy(() -> controller.view(trip)).isInstanceOf(ApiException.class);
    }
}

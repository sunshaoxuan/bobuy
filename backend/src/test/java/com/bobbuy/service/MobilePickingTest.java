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
import com.bobbuy.selfdelivery.DeliveryWork;
import com.bobbuy.selfdelivery.DeliveryLedger.Outcome;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
    "bobbuy.product-basis.enabled=true","bobbuy.product-basis.merchants=1000", "bobbuy.product-basis.gift-merchants=1000",
    "bobbuy.seed.force-reset-on-invoke=false"})
@org.springframework.test.context.jdbc.SqlConfig(commentPrefixes={"--","SET LOCAL lock_timeout ="})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V77__merchant_purchase.sql", "/db/migration/V79__merchant_price_revision.sql",
      "/db/migration/V82__merchant_receipts.sql", "/db/migration/V83__merchant_pick_review.sql",
      "/db/migration/V85__merchant_trip_admission.sql", "/db/migration/V87__draft_pricing.sql",
      "/db/migration/V89__merchant_self_delivery.sql"})
class MobilePickingTest {
    @Autowired MerchantDraftSubmission submit;
    @Autowired MerchantMultiDrafts drafts;
    @Autowired BobbuyStore store;
    @Autowired ProductRepository products;
    @Autowired OrderHeaderRepository orders;
    @Autowired JdbcClient db;
    @MockBean TripAdmission.SyntheticPermit permit;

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
        product = products.saveAndFlush(product);
        login(1000);
        assertThat(controller.view(trip).getData().legacy()).isTrue();
        when(permit.includes(1000,trip)).thenReturn(true);
        flow.activate(trip);
        assertThat(controller.view(trip).getData().writable()).isTrue();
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

    private Item item(Mode mode) {
        return new Item(product.getId(),"large","box","JPY",mode);
    }
    private Purchase purchase(Long tripId, int count) {
        return new Purchase(tripId,Instant.parse("2027-01-01T03:00:00Z"),List.of(
            new PurchaseLine(item(Mode.PIECE), Collections.nCopies(count,new Piece(BigDecimal.valueOf(400),null)))));
    }
    private long submitOrder() { return submitOrder(profile); }
    private long submitOrder(UUID customer) {
        var content = new Content(Source.PASTE,"JPY",
            List.of(new Fragment(fragment,"four boxes"),new Fragment(extra,"hi")),
            List.of(line(4,Pricing.DEFAULT,"large"),line(2,Pricing.DEFAULT,"large")));
        var id = drafts.create(UUID.randomUUID(),new Create(customer,trip,content)).draftId();
        return submit.submit(UUID.randomUUID(),id,input).orderId();
    }
    private List<Demand> confirm(long id) {
        var order = orders.findById(id).orElseThrow();
        order.setStatus(OrderStatus.CONFIRMED);
        orders.saveAndFlush(order);
        return purchases.demand(trip).get(0).households();
    }

    @Autowired MerchantPicking picking;
    @Autowired TransactionTemplate tx;
    @Autowired TripAdmission flow;
    @Autowired DeliveryWork delivery;
    @MockBean MerchantPriceRevisions.EvidenceProvider supply;
    @MockBean MerchantReceipts.Admission receiptsGate;
    @Autowired MerchantPriceRevisions prices;
    @Autowired MerchantReceipts receipts;
    @Autowired com.bobbuy.api.MobilePickingController controller;

    private Demand four(long order) {
        return confirm(order).stream().filter(d -> d.target().orderId()==order && d.balance().requested()==4)
                .findFirst().orElseThrow();
    }
    @Test void pickingNames() {
        var second = UUID.randomUUID();
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Synthetic')")
                .param(second).update();
        int minute = 0;
        for (UUID customer : List.of(profile,second,profile)) {
            long id = submitOrder(customer);
            var order = orders.findById(id).orElseThrow();
            order.setCreatedAt(LocalDateTime.of(2027,1,2,10,minute++));
            orders.saveAndFlush(order);
            confirm(id);
        }
        var rows = controller.view(trip).getData().rows();
        assertThat(rows).hasSize(6);
        assertThat(rows).filteredOn(r -> profile.equals(r.profileId())).hasSize(4)
                .extracting(MobilePicking.Row::customer).containsOnly("Synthetic · 01/02 10:00:00");
        assertThat(rows).filteredOn(r -> second.equals(r.profileId())).hasSize(2)
                .extracting(MobilePicking.Row::customer).containsOnly("Synthetic · 01/02 10:01:00");
        assertThat(MobilePicking.displayName(" 陳女士 ")).isEqualTo("陳女士");
        for (String unsafe : List.of("C000123","090-1234-5678","a@example.org","deadbeefdeadbeef",
                "profile_123",profile.toString(),"  ")) assertThat(MobilePicking.displayName(unsafe)).isEmpty();
    }

    @Test void giftDelivery() {
        product.setMerchantBasis(new MerchantProductBasis(MerchantProductBasis.Mode.PIECE,"box",null,"JPY",1));
        products.saveAndFlush(product);
        var gift = new Line(UUID.randomUUID(),List.of(),product.getId(),"large",1,"box",Pricing.GIFT,
                null,Match.MATCHED,PriceMode.PIECE,"sample");
        var content = new Content(Source.MANUAL,"JPY",List.of(new Fragment(fragment,"ordinary")),
                List.of(gift,line(2,Pricing.DEFAULT,"large")));
        var draft = drafts.create(UUID.randomUUID(),new Create(profile,trip,content)).draftId();
        long order = submit.submit(UUID.randomUUID(),draft,new Input(1,Map.of())).orderId();
        var demands = confirm(order);
        var units = purchases.buy(key,purchase(trip,2)).units();
        for (var d : demands) {
            var selection = units.get(d.balance().requested()-1);
            purchases.apply(UUID.randomUUID(),new MerchantPurchases.Change(d.target(),List.of(selection),0,null));
        }
        var rows = controller.view(trip).getData().rows();
        var free = rows.stream().filter(r -> r.requested()==1).findFirst().orElseThrow().portions().get(0);
        var ordinary = rows.stream().filter(r -> r.requested()==2).findFirst().orElseThrow().portions().get(0);
        assertThat(free.priceConfirmed()).isTrue();
        assertThat(free.deliverable()).isFalse();
        assertThat(ordinary.priceConfirmed()).isFalse();
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> picking.requireDeliverable(free.token())))
                .hasMessageStartingWith("PICK_NOT_DELIVERABLE");
        var ready = controller.review(UUID.randomUUID(),new Request(free.token(),true)).getData().token();
        var address = UUID.randomUUID();
        delivery.fill(address,new DeliveryWork.Fill(ready,
                new OrderDeliverySnapshot(1,"Synthetic",null,"Japan","Tokyo","A",null,"JP-13101")));
        delivery.record(UUID.randomUUID(),new DeliveryWork.Attempt(trip,
                List.of(new DeliveryWork.Unit(ready,0,address)),Outcome.DELIVERED,null));
        assertThatThrownBy(() -> controller.review(UUID.randomUUID(),new Request(ready,false)))
                .hasMessageStartingWith("PICK_FROZEN");
        flow.stop(trip);
        var stopped = controller.view(trip).getData();
        assertThat(stopped.writable()).isFalse();
        assertThat(stopped.legacy()).isFalse();
        assertThatThrownBy(() -> controller.review(UUID.randomUUID(),new Request(ordinary.token(),true)))
                .isInstanceOf(ApiException.class);
    }

    @ParameterizedTest
    @EnumSource(value=Outcome.class, names={"DELIVERED","PICKUP"})
    void priceReceiptAndDelivery(Outcome outcome) throws Exception {
        var http = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
        String path = "/api/merchant/picking";
        http.perform(get(path+"/trips/"+trip)).andExpect(status().isOk()).andExpect(jsonPath("$.data.rows").isEmpty());
        var t = four(submitOrder()).target();
        var units = purchases.buy(key,purchase(trip,1)).units();
        purchases.apply(key,new MerchantPurchases.Change(t,units,1,"sold out"));
        var row = controller.view(trip).getData().rows().stream().filter(r -> r.requested()==4).findFirst().orElseThrow();
        assertThat(row.pending()).isEqualTo(2);
        assertThat(row.shortage()).isOne();
        assertThat(row.customer()).isEqualTo("Synthetic");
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
        var ticket = new MerchantReceipts.Ticket(trip,"T"+trip,"Shop",Instant.now(),"JPY",BigDecimal.TEN);
        var upload = new MerchantReceipts.Upload(ticket,"test.jpg",
                Base64.getEncoder().encodeToString(key.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var id = receipts.upload(UUID.randomUUID(),upload).receiptId();
        var share = new MerchantReceipts.Share(stock.purchaseLineId(),stock.unit(),BigDecimal.TEN,BigDecimal.ZERO);
        var line = new MerchantReceipts.Line(UUID.randomUUID(),"box",stock.item(),1,null,BigDecimal.TEN,BigDecimal.ZERO,false,List.of(share));
        receipts.confirm(UUID.randomUUID(),new MerchantReceipts.Review(id,0,List.of(line),Set.of()));
        assertThat(controller.view(trip).getData().rows()).flatExtracting(MobilePicking.Row::portions)
                .extracting(Portion::receipt).containsExactly(Receipt.MATCHED);
        when(permit.includes(1000,trip)).thenReturn(false);
        assertThat(controller.view(trip).getData().writable()).isFalse();
        assertThatThrownBy(() -> controller.review(UUID.randomUUID(),new Request(picked,false)))
                .isInstanceOf(ApiException.class);
        when(permit.includes(1000,trip)).thenReturn(true);
        var undone = controller.review(UUID.randomUUID(),new Request(picked,false)).getData().token();
        tx.executeWithoutResult(s -> picking.requireRemovable(undone));
        var ready = controller.review(UUID.randomUUID(),new Request(undone,true)).getData().token();
        UUID supplement = null;
        if (outcome == Outcome.DELIVERED) {
            supplement = UUID.randomUUID();
            delivery.fill(supplement,new DeliveryWork.Fill(ready,
                    new OrderDeliverySnapshot(1,"Synthetic",null,"Japan","Tokyo","A",null,"JP-13101")));
        }
        delivery.record(UUID.randomUUID(),new DeliveryWork.Attempt(trip,
                List.of(new DeliveryWork.Unit(ready,0,supplement)),outcome,null));
        var done = delivery.route(trip).stops().get(0).packages().get(0).portion();
        assertThat(done.state()).isEqualTo(MerchantPicking.State.FROZEN);
        assertThat(done.priceConfirmed()).isTrue();
        assertThat(done.deliverable()).isFalse();
        for (boolean value : List.of(true,false)) {
            assertThatThrownBy(() -> controller.review(UUID.randomUUID(),new Request(ready,value)))
                    .hasMessageStartingWith("PICK_FROZEN");
        }
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> picking.requireRemovable(ready)))
                .hasMessageStartingWith("PICK_FROZEN");
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> picking.requireDeliverable(ready)))
                .hasMessageStartingWith("PICK_FROZEN");
        flow.stop(trip);
        var disabled = controller.view(trip).getData();
        assertThat(disabled.legacy()).isFalse();
        assertThat(disabled.writable()).isFalse();
        login(2000);
        assertThatThrownBy(() -> controller.view(trip)).isInstanceOf(ApiException.class);
    }
}

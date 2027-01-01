package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.service.MerchantStock.*;
import com.bobbuy.service.MerchantStock.Receipt;
import com.bobbuy.security.RoleInjectionFilter;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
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
    "spring.datasource.url=jdbc:h2:mem:d4_stock;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.rollout.stock-merchants=1000",
    "bobbuy.seed.force-reset-on-invoke=false"})
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V75__merchant_request_units.sql","/db/migration/V77__merchant_purchase.sql",
      "/db/migration/V84__stock_custody.sql"})
class MerchantStockTest {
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
        return new Purchase(tripId,Instant.parse("2025-01-01T03:00:00Z"),List.of(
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

    @Autowired MerchantStock stock;
    @Autowired MerchantRequests requests;
    @Autowired TripCustomers customers;
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @MockBean OrderPort writer;
    private final LocalDateTime monday=LocalDateTime.of(2024,12,30,9,15);

    private List<MerchantRequests.Selection> ask(int n) {
        return requests.create(UUID.randomUUID(),new MerchantRequests.Create(profile,product.getId(),"box",n,
            "Monday",monday,null)).units();
    }

    private UUID join() {
        UUID other=UUID.randomUUID();
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Second')")
                .param(other).update();
        customers.join(trip,profile);
        customers.join(trip,other);
        return other;
    }

    private Move move(Target target,List<Selection> units,Action action) {
        return new Move(trip,profile,target,units,action,"confirmed");
    }

    @Test void receiveHttpRecoverAndReassign() throws Exception {
        var other=join();
        long before=stock.counts(trip).shared();
        var requested=ask(1);
        var intake=new Intake(purchase(null,3),List.of(),requested);
        var response=mvc.perform(post("/api/merchant/stock/receive").header(RoleInjectionFilter.ROLE_HEADER,"AGENT")
                .header(RoleInjectionFilter.USER_HEADER,"1000").header("X-Operation-Id",key)
                .contentType("application/json").content(json.writeValueAsBytes(intake)))
                .andExpect(status().isOk()).andReturn().getResponse();
        login(1000);
        var result=stock.result("receive",key);
        assertThat(json.treeToValue(json.readTree(response.getContentAsByteArray()).get("data"),Receipt.class)).isEqualTo(result);
        assertThat(stock.receive(key,intake)).isEqualTo(result);
        assertThat(stock.counts(trip)).isEqualTo(new Counts(before+2,Map.of(profile,1L,other,0L)));
        assertThat(stock.list(trip,null,0)).hasSize((int)before+2);
        assertThat(stock.list(trip,profile,0)).hasSize(1);
        stock.assign(UUID.randomUUID(),new Assign(result.units().get(1),other,"reserve"));
        assertThat(stock.counts(trip)).isEqualTo(new Counts(before+1,Map.of(profile,1L,other,1L)));
        var unit=result.units().get(0);
        var changed=stock.assign(UUID.randomUUID(),new Assign(unit,other,"transfer"));
        assertThat(changed.requests().state()).isEqualTo(MerchantRequests.State.PENDING);
        var trace=stock.trace(unit.stockUnitId());
        assertThat(trace.requests().get(0).requestedAt()).isEqualTo(monday);
        assertThat(trace.requests().get(0).profileId()).isEqualTo(profile);
        assertThat(trace.entry().profileId()).isEqualTo(other);
        assertThat(trace.events()).extracting(Event::action).containsExactly("FULFILL","ASSIGN");
        assertThat(trace.entry().stock().purchasedAt()).isEqualTo(intake.purchase().purchasedAt());
        assertThat(trace.entry().stock().sourceTripId()).isNull();
        assertThatThrownBy(() -> stock.assign(UUID.randomUUID(),new Assign(unit,null,"stale"))).isInstanceOf(Conflict.class);
        login(2000);
        assertThatThrownBy(() -> stock.trace(unit.stockUnitId())).isInstanceOf(Conflict.class);
        assertThatThrownBy(() -> stock.result("receive",key)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> stock.counts(trip)).isInstanceOf(ApiException.class);
    }

    @Test void partialAndExistingStockRollback() {
        var selected=ask(3);
        var intake=new Intake(purchase(null,2),null,selected);
        var result=stock.receive(key,intake);
        assertThat(result.requests().units()).hasSize(2);
        var third=selected.get(2);
        assertThat(requests.get(third.requestUnitId()).state()).isEqualTo(MerchantRequests.State.PENDING);
        var free=stock.receive(UUID.randomUUID(),new Intake(purchase(null,1),null,null));
        var id=free.units().get(0).stockUnitId();
        assertThat(stock.trace(id).requests()).isEmpty();
        stock.receive(UUID.randomUUID(),new Intake(null,free.units(),List.of(third)));
        assertThat(requests.get(third.requestUnitId()).stockUnitId()).isEqualTo(id);
        long count=stock.counts(trip).shared();
        assertThatThrownBy(() -> stock.receive(UUID.randomUUID(),intake)).isInstanceOf(MerchantRequests.Conflict.class);
        assertThat(stock.counts(trip).shared()).isEqualTo(count);
        assertThatThrownBy(() -> stock.receive(UUID.randomUUID(),new Intake(purchase(trip,1),null,null)))
                .hasMessage("STOCK_TRIP");
    }

    @Test void repeatedAllocationAndProtectedRelease() {
        join();
        var target=confirm(submitOrder()).get(0).target();
        var batch=stock.receive(key,new Intake(purchase(null,2),null,ask(1)));
        var id=batch.units().get(0).stockUnitId();
        var original=purchases.stock(id);
        var add=move(target,batch.units(),Action.ADD);
        when(writer.protection(any(),any(),eq(Action.ADD))).thenReturn(new Protection(false,false,false,false));
        var first=stock.move(key,add);
        assertThat(stock.move(key,add)).isEqualTo(first);
        assertThat(purchases.allocations(target.orderId(),target.lineId())).hasSize(2);
        var release=move(first.decision().target(),first.units(),Action.KEEP_FOR_CUSTOMER);
        for (var block : List.of(new Protection(true,false,false,false),new Protection(false,true,false,false),
                new Protection(false,false,true,false))) {
            when(writer.protection(any(),any(),eq(Action.KEEP_FOR_CUSTOMER))).thenReturn(block);
            assertThatThrownBy(() -> stock.move(UUID.randomUUID(),release)).isInstanceOf(Conflict.class);
        }
        when(writer.protection(any(),any(),any())).thenReturn(new Protection(false,false,false,false));
        assertThatThrownBy(() -> stock.move(UUID.randomUUID(),move(first.decision().target(),first.units(),Action.RETURN_PUBLIC)))
                .isInstanceOf(Conflict.class);
        var returned=stock.move(UUID.randomUUID(),release);
        assertThat(purchases.allocations(target.orderId(),target.lineId())).isEmpty();
        assertThat(returned.decision().balance().allocated()).isZero();
        assertThat(purchases.stock(id).allocationId()).isNull();
        assertThat(stock.list(trip,profile,0)).hasSize(2);
        var again=stock.move(UUID.randomUUID(),move(returned.decision().target(),returned.units(),Action.ADD));
        var history=stock.trace(id);
        assertThat(history.allocations()).hasSize(2);
        assertThat(history.allocations().get(0).allocationId()).isEqualTo(first.decision().allocations().get(id));
        assertThat(history.allocations().get(0).releasedAt()).isNotNull();
        assertThat(history.allocations().get(1).allocationId()).isEqualTo(again.decision().allocations().get(id));
        assertThat(history.entry().stock().batchId()).isEqualTo(original.batchId());
        assertThat(history.requests().get(0).requestedAt()).isEqualTo(monday);
        assertThat(purchases.demand(trip).get(0).total().allocated()).isEqualTo(2);
    }

    @Test void legacyAllocationCanReturnWithoutLosingIdentity() {
        join();
        var t=confirm(submitOrder()).get(0).target();
        var batch=purchases.buy(key,purchase(trip,1));
        var old=purchases.apply(key,new Change(t,batch.units(),0,null));
        UUID id=batch.units().get(0).stockUnitId();
        var release=move(old.target(),List.of(purchases.stock(id).unit()),Action.RETURN_PUBLIC);
        when(writer.protection(any(),any(),any())).thenReturn(new Protection(false,false,false,false));
        org.mockito.Mockito.doThrow(new IllegalStateException("billing")).doNothing().when(writer).refresh(any(),any());
        assertThatThrownBy(() -> stock.move(key,release)).hasMessageStartingWith("STOCK_DUPLICATE");
        UUID releaseKey=UUID.randomUUID();
        assertThatThrownBy(() -> stock.move(releaseKey,release)).hasMessage("billing");
        assertThat(purchases.stock(id).allocationId()).isEqualTo(old.allocations().get(id));
        var result=stock.move(releaseKey,release);
        assertThat(stock.trace(id).allocations().get(0).allocationId()).isEqualTo(old.allocations().get(id));
        assertThat(purchases.stock(id).state()).isEqualTo("AVAILABLE");
        assertThat(result.decision().balance().pending()).isEqualTo(old.balance().pending()+1);
    }

    @Test void withdrawExcludesAllocatedAndShortage() {
        var row=confirm(submitOrder()).stream().filter(r -> r.balance().requested()==4).findFirst().orElseThrow();
        var t=row.target();
        var batch=purchases.buy(key,purchase(trip,2));
        purchases.apply(key,new Change(t,batch.units(),1,"missing"));
        var source=new OrderLineRef.Key(t.orderId(),t.lineId());
        var withdraw=new RequestLineBridge.Withdraw(source,t.orderRevision(),2,"remaining",monday);
        assertThatThrownBy(() -> stock.withdraw(UUID.randomUUID(),withdraw)).isInstanceOf(MerchantRequests.Conflict.class);
        org.mockito.Mockito.verify(writer,org.mockito.Mockito.never()).removeUnbought(any());
    }

    @Test void twoOperatorsOneUnit() throws Exception {
        var other=join();
        var unit=stock.receive(key,new Intake(purchase(null,1),null,null)).units().get(0);
        var pool=Executors.newFixedThreadPool(2);
        var start=new CyclicBarrier(2);
        try {
            var attempts=List.of(profile,other).stream().map(customer -> pool.submit(() -> {
                login(1000);
                try {
                    start.await(5,TimeUnit.SECONDS);
                    stock.assign(UUID.randomUUID(),new Assign(unit,customer,"reserve"));
                    return true;
                } catch (Conflict conflict) {
                    assertThat(conflict).hasMessageStartingWith("PURCHASE_STALE");
                    return false;
                } finally { clear(); }
            })).toList();
            assertThat(List.of(attempts.get(0).get(10,TimeUnit.SECONDS),attempts.get(1).get(10,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true,false);
            assertThat(stock.trace(unit.stockUnitId()).events()).hasSize(1);
        } finally { pool.shutdownNow(); }
    }
}

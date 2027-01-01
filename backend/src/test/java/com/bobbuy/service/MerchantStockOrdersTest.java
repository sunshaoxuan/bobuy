package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

import com.bobbuy.model.*;
import com.bobbuy.service.MerchantStock.*;
import com.bobbuy.service.MerchantStock.Receipt;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.service.MerchantPurchases.Conflict;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.service.MerchantDraftSubmission.Input;
import com.bobbuy.service.MerchantMultiDrafts.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import com.bobbuy.service.StockDispositions.Kind;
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
    "spring.datasource.url=jdbc:h2:mem:d4_orders;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V75__merchant_request_units.sql","/db/migration/V77__merchant_purchase.sql",
      "/db/migration/V79__merchant_price_revision.sql","/db/migration/V82__merchant_receipts.sql",
      "/db/migration/V83__merchant_pick_review.sql","/db/migration/V84__stock_custody.sql",
      "/db/migration/V90__stock_dispositions.sql"})
class MerchantStockOrdersTest {
    @Autowired MerchantDraftSubmission submit;
    @Autowired MerchantMultiDrafts drafts;
    @Autowired BobbuyStore store;
    @Autowired ProductRepository products;
    @Autowired OrderHeaderRepository orders;
    @Autowired JdbcClient db;
    @MockBean MerchantDraftSubmission.PieceAdmission admission;

    private UUID profile = UUID.randomUUID();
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
        when(reviewGate.allowed(1000,trip)).thenReturn(true);
        when(evidence.current(eq(1000L),any())).thenAnswer(call -> {
            MerchantPriceRevisions.Line l=call.getArgument(1);
            return new MerchantPriceRevisions.Supply(purchases.allocations(l.orderId(),l.lineId()).stream()
                .map(s -> new MerchantPriceRevisions.Unit(s.allocationId(),s.unit().stockUnitId(),
                    s.unit().revision(),s.piece().grams(),null)).toList(),0,null);
        });
        org.mockito.Mockito.doAnswer(call -> {
            RequestLineBridge.Withdraw w=call.getArgument(1);
            var order=em.find(OrderHeader.class,w.source().orderId());
            var line=order.getLines().stream().filter(l -> l.getId()==w.source().lineId()).findFirst().orElseThrow();
            line.setQuantity(line.getQuantity()-w.quantity());
            em.flush();
            return null;
        }).when(changes).removeUnbought(any(),any());
        when(admission.allowed(eq(1000L),argThat(d -> d != null && d.profileId()!=null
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


    @Autowired MerchantPicking picking;
    @Autowired MerchantPriceRevisions prices;
    @Autowired StockDispositions dispositions;
    @Autowired jakarta.persistence.EntityManager em;
    @MockBean MerchantStockOrders.Amendments changes;
    @MockBean MerchantStockOrders.Delivery delivery;
    @MockBean MerchantStockOrders.Statements statements;
    @MockBean MerchantPicking.Admission reviewGate;
    @MockBean MerchantPriceRevisions.EvidenceProvider evidence;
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

    private Target target() {
        long id=submitOrder();
        return confirm(id).stream().map(Demand::target).filter(t -> t.orderId()==id).findFirst().orElseThrow();
    }

    private Receipt add(Target t) {
        var received=stock.receive(UUID.randomUUID(),new Intake(purchase(null,1),null,ask(1)));
        return stock.move(UUID.randomUUID(),move(t,received.units(),Action.ADD));
    }

    private StockDispositions.Input disposition(Receipt added,Kind kind,Target destination) {
        var unit=added.units().get(0);
        return new StockDispositions.Input(added.decision().target(),unit,
                added.decision().allocations().get(unit.stockUnitId()),kind,destination,"cancel");
    }

    @Test void pickUndoReleaseAndPricing() {
        join();
        var added=add(target());
        var t=added.decision().target();
        var allocation=added.decision().allocations().values().iterator().next();
        assertThat(prices.history(t.orderId(),t.lineId(),allocation)).hasSize(1);
        var token=picking.board(trip).rows().stream().flatMap(row -> row.portions().stream())
                .findFirst().orElseThrow().token();
        var picked=picking.review(UUID.randomUUID(),new MerchantPicking.Change(token,true));
        var release=move(t,added.units(),Action.KEEP_FOR_CUSTOMER);
        assertThatThrownBy(() -> stock.move(key,release)).hasMessageStartingWith("PICK_UNDO_REQUIRED");
        picking.review(UUID.randomUUID(),new MerchantPicking.Change(picked.token(),false));
        var result=stock.move(key,release);
        assertThat(stock.move(key,release)).isEqualTo(result);
        assertThat(prices.history(t.orderId(),t.lineId(),allocation)).hasSize(1);
        assertThat(prices.prices(t.orderId()).items()).allMatch(i -> i.target()==null);
        assertThat(dispositions.origin(result.units().get(0).stockUnitId()).trace().requests().get(0).requestedAt())
                .isEqualTo(monday);
    }

    @Test void withdrawPassesOuterKey() {
        join();
        var t=target();
        var input=new RequestLineBridge.Withdraw(new OrderLineRef.Key(t.orderId(),t.lineId()),t.orderRevision(),1,"source",monday);
        var result=stock.withdraw(key,input);
        assertThat(stock.withdraw(key,input)).isEqualTo(result);
        org.mockito.Mockito.verify(changes).removeUnbought(key,input);
        assertThat(requests.get(result.units().get(0).requestUnitId()).source()).isEqualTo(input.source());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value=Kind.class,names={"RETURN_STORE","PUBLIC","TRANSFER"})
    void cancellation(Kind kind) {
        var other=join();
        var added=add(target());
        Target destination=null;
        if (kind==Kind.TRANSFER) {
            profile=other;
            destination=target();
        }
        var input=disposition(added,kind,destination);
        var result=dispositions.dispose(key,input);
        assertThat(dispositions.dispose(key,input)).isEqualTo(result);
        assertThat(dispositions.result(key)).isEqualTo(result);
        var origin=dispositions.origin(result.unit().stockUnitId());
        assertThat(origin.events()).hasSize(1);
        assertThat(origin.trace().requests().get(0).state()).isEqualTo(MerchantRequests.State.CANCELLED);
        var current=origin.trace().entry().stock();
        assertThat(current.state()).isEqualTo(kind==Kind.PUBLIC?"AVAILABLE":kind==Kind.TRANSFER?"ALLOCATED":"FROZEN");
        if (destination!=null) assertThat(current.orderId()).isEqualTo(destination.orderId());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={true,false})
    void frozenCorrectionOnly(boolean delivered) {
        join();
        var added=add(target());
        var id=added.units().get(0).stockUnitId();
        when(delivery.frozen(id)).thenReturn(delivered);
        when(statements.billed(id)).thenReturn(!delivered);
        assertThatThrownBy(() -> dispositions.dispose(key,disposition(added,Kind.PUBLIC,null)))
                .hasMessageStartingWith("STOCK_CORRECTION_REQUIRED");
        var result=dispositions.dispose(key,disposition(added,Kind.CORRECTION,null));
        assertThat(purchases.stock(id).allocationId()).isEqualTo(result.allocationId());
        assertThat(dispositions.origin(id).events()).hasSize(1);
    }

    @Test void transferConflictRollsBackRequestAndAllocation() {
        var other=join();
        var added=add(target());
        profile=other;
        var t=target();
        var stale=new Target(t.orderId(),t.lineId(),t.orderRevision(),t.revision()+1);
        var input=disposition(added,Kind.TRANSFER,stale);
        assertThatThrownBy(() -> dispositions.dispose(key,input)).hasMessage("PURCHASE_REVISION");
        var origin=dispositions.origin(input.unit().stockUnitId());
        assertThat(origin.trace().entry().stock().allocationId()).isEqualTo(input.allocationId());
        assertThat(origin.trace().requests().get(0).state()).isEqualTo(MerchantRequests.State.FULFILLED);
        assertThat(origin.events()).isEmpty();
        assertThat(orders.findById(input.source().orderId()).orElseThrow().getOrderRevision())
                .isEqualTo(input.source().orderRevision());
    }

    @Autowired org.springframework.transaction.support.TransactionTemplate tx;

    @Test void billedRevisionBlocksRelease() {
        join();
        var added=add(target());
        var t=added.decision().target();
        var price=prices.prices(t.orderId()).items().stream().filter(i -> i.target()!=null).findFirst().orElseThrow();
        prices.confirm(UUID.randomUUID(),price.target(),"checked");
        var confirmed=prices.prices(t.orderId()).items().stream().filter(i -> i.target()!=null).findFirst().orElseThrow();
        tx.executeWithoutResult(status -> prices.bill(UUID.randomUUID(),confirmed.target(),"synthetic-statement"));
        assertThatThrownBy(() -> stock.move(key,move(t,added.units(),Action.RETURN_PUBLIC)))
                .isInstanceOf(Conflict.class);
        assertThatThrownBy(() -> stock.move(UUID.randomUUID(),move(t,added.units(),Action.KEEP_FOR_CUSTOMER)))
                .hasMessageStartingWith("STOCK_CORRECTION_REQUIRED");
    }
}

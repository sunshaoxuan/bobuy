package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

import com.bobbuy.model.*;
import com.bobbuy.selfdelivery.DeliveryLedger;
import com.bobbuy.selfdelivery.DeliveryLedger.Outcome;
import com.bobbuy.selfdelivery.DeliveryWork;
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
    "bobbuy.rollout.stock-merchants=1000",
    "bobbuy.seed.force-reset-on-invoke=false"})
@org.springframework.test.context.jdbc.SqlConfig(commentPrefixes={"--","SET LOCAL lock_timeout ="})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V75__merchant_request_units.sql","/db/migration/V77__merchant_purchase.sql",
      "/db/migration/V79__merchant_price_revision.sql","/db/migration/V82__merchant_receipts.sql",
      "/db/migration/V83__merchant_pick_review.sql","/db/migration/V84__stock_custody.sql",
      "/db/migration/V86__customer_statements.sql","/db/migration/V87__draft_pricing.sql",
      "/db/migration/V88__order_amendment.sql","/db/migration/V89__merchant_self_delivery.sql",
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
        when(admission.allowed(eq(1000L),argThat(d -> d != null && d.profileId()!=null
            && trip.equals(d.tripId()) && d.content().lines().stream().allMatch(l -> product.getId().equals(l.productId())))))
            .thenReturn(true);
        when(reviewFacts.current(any())).thenReturn(new MerchantPicking.Facts(MerchantPicking.Receipt.MISSING,true,false));
        when(reviewGate.allowed(1000,trip)).thenReturn(true);
        when(evidence.current(eq(1000L),any())).thenAnswer(call -> {
            MerchantPriceRevisions.Line l=call.getArgument(1);
            return new MerchantPriceRevisions.Supply(purchases.allocations(l.orderId(),l.lineId()).stream()
                .map(s -> new MerchantPriceRevisions.Unit(s.allocationId(),s.unit().stockUnitId(),
                    s.unit().revision(),s.piece().grams(),null)).toList(),0,null);
        });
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
    @Autowired MerchantAmendments changes;
    @Autowired StockOrderAdapters adapters;
    @MockBean MerchantDraftSubmission.PricingPermission pricing;
    @Autowired DeliveryLedger delivery;
    @Autowired DeliveryWork work;
    @Autowired TripAdmission flow;
    @MockBean TripAdmission.SyntheticPermit permit;
    @MockBean MerchantPicking.Evidence reviewFacts;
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
        assertThat(db.sql("select count(*) from bb_order_amendment where operation_id=? and channel='WITHDRAW'")
                .param(key).query(Integer.class).single()).isOne();
        assertThat(tx.execute(status -> adapters.additionalReserved(input.source())).intValue()).isZero();
        assertThat(purchases.demand(trip).get(0).total().requested()).isEqualTo(5);
        assertThat(prices.prices(t.orderId()).items()).hasSize(5);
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

    @Test void frozenCorrectionOnly() {
        join();
        var added=add(target());
        var id=added.units().get(0).stockUnitId();
        {
            var statement=UUID.randomUUID();
            var t=added.decision().target();
            db.sql("insert into bb_statement(id,merchant_id,profile_id,currency,total_yen,due_yen,snapshot_json) values (?,1000,?,'JPY',980,980,'{}')")
                    .params(statement,profile).update();
            db.sql("insert into bb_statement_share(statement_id,order_id,line_id,allocation_id,stock_id,billed_revision,final_yen) values (?,?,?,?,?,1,980)")
                    .params(statement,t.orderId(),t.lineId(),added.decision().allocations().get(id),id).update();
        }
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

    @BeforeAll static void migration(@Autowired JdbcClient db) {
        assertThat(db.sql("select count(*) from bb_order_amendment").query(Integer.class).single()).isZero();
        db.sql("drop table bb_order_amendment").update();
    }

    private Target single(Pricing type) {
        when(pricing.allows(eq(1000L),any(),any())).thenReturn(true);
        var item=new Line(UUID.randomUUID(),List.of(fragment),product.getId(),"large",1,"box",type,
                null,Match.MATCHED,PriceMode.PIECE,type==Pricing.GIFT?"sample":null);
        var content=new Content(Source.MANUAL,"JPY",List.of(new Fragment(fragment,"request")),List.of(item));
        var draft=drafts.create(UUID.randomUUID(),new Create(profile,trip,content)).draftId();
        long id=submit.submit(UUID.randomUUID(),draft,new Input(1,Map.of())).orderId();
        return confirm(id).get(0).target();
    }

    @Test void explicitlyAddExistingStockOnce() {
        join();
        var t=single(Pricing.DEFAULT);
        var batch=stock.receive(UUID.randomUUID(),new Intake(purchase(null,2),null,null));
        var choice=new DeliveryLine(t.orderId(),t.orderRevision(),BigDecimal.valueOf(980));
        var selected=List.of(batch.units().get(1));
        var input=new Move(trip,profile,null,selected,Action.ADD,"selected",choice);
        assertThatThrownBy(() -> stock.move(key,move(null,selected,Action.ADD))).hasMessageContaining("EXPLICIT_TARGET");
        assertThatThrownBy(() -> stock.move(key,input)).hasMessage("STOCK_SELECT_EXISTING_LINE");
        stock.move(UUID.randomUUID(),move(t,List.of(batch.units().get(0)),Action.ADD));
        var result=stock.move(key,input);
        assertThat(stock.move(key,input)).isEqualTo(result);
        var added=result.decision().target();
        assertThat(added.lineId()).isNotEqualTo(t.lineId());
        assertThat(purchases.demand(trip).get(0).total()).isEqualTo(new Balance(2,2,0));
        assertThat(prices.prices(t.orderId()).items()).hasSize(2);
        assertThat(changes.state(t.orderId()).rows()).hasSize(2);
        assertThat(db.sql("select count(*) from bb_order_amendment where order_id=?").param(t.orderId())
                .query(Integer.class).single()).isOne();
        assertThat(purchases.stock(selected.get(0).stockUnitId()).batchId())
                .isEqualTo(purchases.stock(batch.units().get(0).stockUnitId()).batchId());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value=Pricing.class,names={"DEFAULT","GIFT","PENDING"})
    void protectLastAndSpecial(Pricing type) {
        join();
        var t=single(type);
        var input=new RequestLineBridge.Withdraw(new OrderLineRef.Key(t.orderId(),t.lineId()),t.orderRevision(),1,"source",monday);
        assertThatThrownBy(() -> stock.withdraw(key,input)).hasMessage(type==Pricing.DEFAULT?"USE_ORDER_CANCELLATION":"STOCK_PRICE_REVIEW");
        if (type!=Pricing.DEFAULT) assertThatThrownBy(() -> add(t)).hasMessage("STOCK_PRICE_REVIEW");
        assertThat(changes.state(t.orderId()).rows()).hasSize(1);
        assertThat(db.sql("select count(*) from bb_order_amendment where order_id=?").param(t.orderId())
                .query(Integer.class).single()).isZero();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(Outcome.class)
    void deliveryOutcome(Outcome outcome) {
        when(permit.includes(1000,trip)).thenReturn(true);
        flow.activate(trip);
        join();
        var added=add(target());
        var t=added.decision().target();
        var id=added.units().get(0).stockUnitId();
        var token=picking.board(trip).rows().stream().flatMap(row -> row.portions().stream())
                .filter(p -> p.token().unit().stockUnitId().equals(id)).findFirst().orElseThrow().token();
        var picked=picking.review(UUID.randomUUID(),new MerchantPicking.Change(token,true)).token();
        UUID supplement=null;
        if (outcome!=Outcome.PICKUP) {
            supplement=UUID.randomUUID();
            var address=new OrderDeliverySnapshot(1,"Synthetic",null,"Japan","千代田区","A",null,"JP-13101");
            work.fill(supplement,new DeliveryWork.Fill(picked,address));
        }
        var unit=new DeliveryWork.Unit(picked,0,supplement);
        work.record(UUID.randomUUID(),new DeliveryWork.Attempt(trip,List.of(unit),outcome,
                outcome==Outcome.FAILED?"absent":null));
        var release=move(t,added.units(),Action.KEEP_FOR_CUSTOMER);
        if (outcome==Outcome.FAILED) {
            assertThat(delivery.frozen(id)).isFalse();
            assertThatThrownBy(() -> stock.move(key,release)).hasMessageStartingWith("PICK_UNDO_REQUIRED");
            picking.review(UUID.randomUUID(),new MerchantPicking.Change(picked,false));
            dispositions.dispose(key,disposition(added,Kind.PUBLIC,null));
            assertThat(purchases.stock(id).state()).isEqualTo("AVAILABLE");
            assertThat(changes.state(t.orderId()).rows().stream().mapToInt(MerchantAmendments.Row::quantity).sum()).isEqualTo(5);
        } else {
            assertThat(delivery.frozen(id)).isTrue();
            assertThatThrownBy(() -> stock.move(key,release)).hasMessageStartingWith("STOCK_CORRECTION_REQUIRED");
            assertThatThrownBy(() -> dispositions.dispose(key,disposition(added,Kind.PUBLIC,null)))
                    .hasMessageStartingWith("STOCK_CORRECTION_REQUIRED");
            var correction=disposition(added,Kind.CORRECTION,null);
            assertThat(dispositions.dispose(key,correction)).isEqualTo(dispositions.dispose(key,correction));
            assertThat(dispositions.origin(id).events()).hasSize(1);
            assertThat(purchases.stock(id).allocationId()).isEqualTo(token.allocationId());
        }
        assertThat(delivery.history(profile)).extracting(DeliveryLedger.Event::outcome).containsExactly(outcome);
    }

    @Test void unmatchedReservation() {
        join();
        var t=target();
        var source=new OrderLineRef.Key(t.orderId(),t.lineId());
        int quantity=changes.state(t.orderId()).rows().stream().filter(r -> r.lineId()==t.lineId())
                .findFirst().orElseThrow().quantity();
        tx.executeWithoutResult(status -> requests.insert(1000,UUID.randomUUID(),
                new MerchantRequests.Create(profile,product.getId(),"box",1,"prior",monday,null),monday,source));
        assertThat(tx.execute(status -> adapters.additionalReserved(source)).intValue()).isOne();
        var input=new RequestLineBridge.Withdraw(source,t.orderRevision(),quantity,"overlap",monday);
        assertThatThrownBy(() -> stock.withdraw(key,input)).isInstanceOf(MerchantRequests.Conflict.class);
        assertThat(changes.state(t.orderId()).revision()).isEqualTo(t.orderRevision());
    }

    @Test void reservationBlocksStockAndRollsBack() {
        join();
        var t=single(Pricing.DEFAULT);
        var source=new OrderLineRef.Key(t.orderId(),t.lineId());
        tx.executeWithoutResult(status -> requests.insert(1000,UUID.randomUUID(),
                new MerchantRequests.Create(profile,product.getId(),"box",1,"prior",monday,null),monday,source));
        var units=stock.receive(UUID.randomUUID(),new Intake(purchase(null,1),null,null)).units();
        assertThatThrownBy(() -> stock.move(key,move(t,units,Action.ADD))).hasMessage("STOCK_RESERVED");
        assertThat(purchases.stock(units.get(0).stockUnitId()).unit()).isEqualTo(units.get(0));
        assertThat(purchases.allocations(t.orderId(),t.lineId())).isEmpty();
        assertThat(changes.state(t.orderId()).rows().get(0).purchaseRevision()).isEqualTo(t.revision());
    }
}

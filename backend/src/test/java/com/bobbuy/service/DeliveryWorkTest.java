package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.selfdelivery.*;
import com.bobbuy.selfdelivery.DeliveryLedger.Outcome;
import com.bobbuy.selfdelivery.DeliveryWork.Unit;
import com.bobbuy.selfdelivery.DeliveryWork.Attempt;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.service.MerchantPicking.*;
import com.bobbuy.service.MerchantPicking.Change;
import com.bobbuy.service.MerchantPicking.Receipt;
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

@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:f2_delivery;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.delivery.enabled=true", "bobbuy.seed.force-reset-on-invoke=false"})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V77__merchant_purchase.sql", "/db/migration/V82__merchant_receipts.sql",
      "/db/migration/V83__merchant_pick_review.sql", "/db/migration/V85__merchant_trip_admission.sql",
      "/db/migration/V89__merchant_self_delivery.sql", "/db/migration/V89__merchant_self_delivery.sql"})
class DeliveryWorkTest {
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
        when(evidence.current(any())).thenReturn(new Facts(Receipt.MISSING,true,false));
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
    @MockBean MerchantPicking.Admission enabled;
    @MockBean MerchantPicking.Evidence evidence;

    private Demand four(long order) {
        return confirm(order).stream().filter(d -> d.target().orderId()==order && d.balance().requested()==4)
                .findFirst().orElseThrow();
    }
    private List<Portion> portions() {
        return picking.board(trip).rows().stream().flatMap(r -> r.portions().stream()).toList();
    }
    @Autowired TripAdmission flow;
    @MockBean TripAdmission.SyntheticPermit permit;
    @Autowired DeliveryWork work;
    @Autowired DeliveryLedger ledger;
    @Autowired SelfDeliveryService overview;

    private List<Unit> prepare(int count, String address) {
        var id = submitOrder();
        var target = four(id).target();
        var units = purchases.buy(UUID.randomUUID(),purchase(trip,count)).units();
        purchases.apply(UUID.randomUUID(),new MerchantPurchases.Change(target,units,0,null));
        var tokens = portions().stream().map(Portion::token).filter(t -> t.target().orderId()==id)
                .map(t -> picking.review(UUID.randomUUID(),new Change(t,true)).token()).toList();
        UUID key = address==null ? null : fill(tokens.get(0),address);
        return tokens.stream().map(t -> new Unit(t,0,key)).toList();
    }

    private UUID fill(Token token, String address) {
        UUID op = UUID.randomUUID();
        var snapshot = new OrderDeliverySnapshot(1,"Synthetic",null,"Japan","千代田区",address,null,"JP-13101");
        var input = new DeliveryWork.Fill(token,snapshot);
        assertThat(work.fill(op,input)).isEqualTo(work.fill(op,input));
        return op;
    }

    private Attempt send(Unit... units) { return new Attempt(trip,List.of(units),Outcome.DELIVERED,null); }

    @Test void splitCombineFailureRetryAndHistory() {
        activate();
        var pair = prepare(2,"A");
        var a = pair.get(0);
        var b = pair.get(1);
        var c = prepare(1,"A").get(0);
        var fail = new Attempt(trip,List.of(a),Outcome.FAILED,"absent");
        work.record(UUID.randomUUID(),fail);
        assertThat(ledger.frozen(a.token().unit().stockUnitId())).isFalse();
        assertThat(ledger.read(1000,trip,Set.of(a.token().target().orderId()))).isEmpty();
        assertThatThrownBy(() -> work.record(UUID.randomUUID(),send(a))).hasMessage("DELIVERY_STALE");
        assertThat(work.route(trip).stops().stream().flatMap(s -> s.packages().stream()))
                .anyMatch(p -> p.attempt()==1 && "absent".equals(p.failure()));
        var retry = new Unit(a.token(),1,a.supplementId());
        var combined = send(retry,c);
        var first = work.record(key,combined);
        assertThat(work.record(key,combined)).isEqualTo(first);
        assertThat(work.result(key,false)).isEqualTo(first);
        assertThatThrownBy(() -> work.record(key,send(b))).isInstanceOf(MerchantOperations.Conflict.class);
        assertThatThrownBy(() -> work.record(UUID.randomUUID(),combined)).hasMessage("DELIVERY_STALE");
        assertThat(ledger.frozen(a.token().unit().stockUnitId())).isTrue();
        assertThat(ledger.frozen(b.token().unit().stockUnitId())).isFalse();
        var t = a.token();
        assertThat(ledger.completed(profile,t.target().orderId(),t.target().lineId(),t.allocationId(),t.unit().stockUnitId()))
                .get().extracting(DeliveryLedger.Event::visitId).isEqualTo(first.visitId());
        assertThat(ledger.completed(profile,t.target().orderId(),t.target().lineId(),b.token().allocationId(),t.unit().stockUnitId())).isEmpty();
        var partial = work.route(trip);
        assertThat(partial.remainingStops()).isOne();
        assertThat(partial.stops()).anyMatch(s -> s.remaining()==1 && s.status()==DeliveryStatus.DELIVERING);
        assertThat(partial.stops().stream().flatMap(s -> s.packages().stream()))
                .filteredOn(p -> p.outcome()==Outcome.DELIVERED).hasSize(2).noneMatch(p -> p.portion().deliverable());
        var second = work.record(UUID.randomUUID(),send(b));
        assertThat(second.visitId()).isNotEqualTo(first.visitId());
        assertThat(work.route(trip).remainingStops()).isZero();
        var facts = overview.overview(trip);
        assertThat(facts.deliveryIds()).hasSize(2);
        assertThat(facts.orders()).allMatch(row -> row.address().addressLine().equals("A"));
        assertThat(orders.findById(t.target().orderId()).orElseThrow().getDeliverySnapshot()).isNull();
        long original = trip;
        trip = store.createTrip(new Trip(null,1000L,"next",LocalDate.now().plusDays(3),TripStatus.PUBLISHED,null)).getId();
        when(enabled.allowed(1000,trip)).thenReturn(true);
        activate();
        var next = prepare(1,null);
        work.record(UUID.randomUUID(),new Attempt(trip,next,Outcome.PICKUP,null));
        assertThat(overview.overview(trip).orders().get(0).mode()).isEqualTo(DeliveryFacts.Mode.PICKUP);
        var history = ledger.history(profile);
        assertThat(history).hasSize(5).filteredOn(e -> e.tripId()==original)
                .allMatch(e -> e.address().addressLine().equals("A"));
        login(1001);
        assertThatThrownBy(() -> ledger.history(profile)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> work.record(key,combined)).isInstanceOf(ApiException.class);
        assertThat(ledger.frozen(t.unit().stockUnitId())).isFalse();
    }

    @Test void eighteenHomesAndStaleSelection() {
        activate();
        var homes = new ArrayList<Unit>();
        for (int i=0;i<18;i++) {
            profile=UUID.randomUUID();
            db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,?)")
                    .params(profile,"Home"+i).update();
            homes.add(prepare(1,i==17 ? null : "Block"+(i/2)).get(0));
        }
        var route = work.route(trip);
        assertThat(route.stops()).hasSize(18).filteredOn(DeliveryWork.Stop::missing).hasSize(1);
        assertThat(route.stops()).extracting(DeliveryWork.Stop::profileId).doesNotHaveDuplicates();
        var ids = new ArrayList<>(route.stops().stream().filter(s -> !s.missing()).map(DeliveryWork.Stop::orderId).toList());
        Collections.reverse(ids);
        var sort = new DeliveryWork.Sort(trip,0,ids);
        work.reorder(key,sort);
        assertThat(work.route(trip).stops().subList(0,17)).extracting(DeliveryWork.Stop::orderId).containsExactlyElementsOf(ids);
        assertThatThrownBy(() -> work.reorder(UUID.randomUUID(),sort)).hasMessage("DELIVERY_ROUTE_STALE");
        assertThatThrownBy(() -> work.record(UUID.randomUUID(),send(homes.get(0),homes.get(1)))).hasMessage("DELIVERY_GROUP");
        var missing = homes.get(17);
        assertThatThrownBy(() -> work.record(UUID.randomUUID(),send(missing))).hasMessage("DELIVERY_ADDRESS");
        fill(missing.token(),"New");
        assertThatThrownBy(() -> work.record(UUID.randomUUID(),send(missing))).hasMessage("DELIVERY_ADDRESS_STALE");
        assertThatThrownBy(() -> fill(missing.token(),"Replace")).hasMessage("DELIVERY_ADDRESS_STALE");
    }

    @Test void revokedReviewRejectsWholeVisit() {
        activate();
        var pair = prepare(2,"A");
        picking.review(UUID.randomUUID(),new Change(pair.get(1).token(),false));
        assertThatThrownBy(() -> work.record(key,send(pair.get(0),pair.get(1)))).isInstanceOf(MerchantPicking.Conflict.class);
        assertThat(ledger.history(profile)).isEmpty();
        assertThat(ledger.frozen(pair.get(0).token().unit().stockUnitId())).isFalse();
        work.record(key,send(pair.get(0)));
    }

    private void activate() {
        when(permit.includes(1000,trip)).thenReturn(true);
        flow.activate(trip);
    }

    private void rejected(Unit unit, DeliveryWork.Sort sort) {
        var address = new OrderDeliverySnapshot(1,"Synthetic",null,"Japan","千代田区","B",null);
        var input = new DeliveryWork.Fill(unit.token(),address);
        assertThatThrownBy(() -> work.fill(UUID.randomUUID(),input))
                .isInstanceOf(ApiException.class).hasMessage("error.order.versioned_pricing");
        assertThatThrownBy(() -> work.reorder(UUID.randomUUID(),sort))
                .isInstanceOf(ApiException.class).hasMessage("error.order.versioned_pricing");
        for (var outcome : Outcome.values()) {
            var attempt = new Attempt(trip,List.of(unit),outcome,outcome==Outcome.FAILED ? "absent" : null);
            assertThatThrownBy(() -> work.record(UUID.randomUUID(),attempt))
                    .isInstanceOf(ApiException.class).hasMessage("error.order.versioned_pricing");
        }
    }

    @Test void legacyEvenWithPermitCannotStartDelivery() {
        var unit = prepare(1,null).get(0);
        when(permit.includes(1000,trip)).thenReturn(true);
        assertThat(flow.effectiveMode(trip)).isEqualTo(TripAdmission.Mode.LEGACY);
        rejected(unit,new DeliveryWork.Sort(trip,0,List.of(unit.token().target().orderId())));
        assertThat(work.route(trip).stops().get(0).missing()).isTrue();
        assertThat(ledger.history(profile)).isEmpty();
    }

    @Test void revokedAndStoppedRejectNewWritesButKeepReceipts() {
        activate();
        var first = prepare(1,null).get(0);
        var other = prepare(1,null).get(0);
        var address = new OrderDeliverySnapshot(1,"Synthetic",null,"Japan","千代田区","A",null);
        var input = new DeliveryWork.Fill(first.token(),address);
        var filled = work.fill(key,input);
        var sorted = new DeliveryWork.Sort(trip,0,List.of(first.token().target().orderId()));
        var receipt = work.reorder(key,sorted);
        var attempt = send(new Unit(first.token(),0,key));
        var delivered = work.record(key,attempt);
        var next = new DeliveryWork.Sort(trip,1,sorted.orderIds());
        when(permit.includes(1000,trip)).thenReturn(false);
        rejected(other,next);
        when(permit.includes(1000,trip)).thenReturn(true);
        flow.stop(trip);
        rejected(other,next);
        assertThat(work.fill(key,input)).isEqualTo(filled);
        assertThat(work.reorder(key,sorted)).isEqualTo(receipt);
        assertThat(work.record(key,attempt)).isEqualTo(delivered);
        assertThat(work.result(key,false)).isEqualTo(delivered);
        assertThat(work.result(key,true)).isEqualTo(receipt);
        assertThat(work.route(trip).revision()).isOne();
        assertThat(ledger.history(profile)).extracting(DeliveryLedger.Event::visitId)
                .containsExactly(delivered.visitId());
    }

    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @Autowired com.bobbuy.security.JwtTokenService jwt;
    @Autowired com.bobbuy.repository.UserRepository users;
    @Autowired StatementEvidence statements;

    private Unit nextTrip(String address) {
        trip = store.createTrip(new Trip(null,1000L,"next",LocalDate.now().plusDays(3),TripStatus.PUBLISHED,null)).getId();
        when(enabled.allowed(1000,trip)).thenReturn(true);
        activate();
        return prepare(1,address).get(0);
    }

    @Test void threeOriginalTripsOneVisit() throws Exception {
        activate();
        var first = prepare(1,"QA").get(0);
        var second = nextTrip("QA");
        var anchor = nextTrip("QA");
        var auth = "Bearer "+jwt.createAccessToken(users.findById(1000L).orElseThrow());
        var result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/merchant/delivery/trips/{trip}/orders/{order}/companions",trip,anchor.token().target().orderId())
                .header("Authorization",auth)).andReturn().getResponse();
        assertThat(result.getStatus()).isEqualTo(200);
        var candidates = json.treeToValue(json.readTree(result.getContentAsByteArray()).get("data"),DeliveryWork.Companion[].class);
        assertThat(candidates).flatExtracting(DeliveryWork.Companion::units).containsExactlyInAnyOrder(first,second);
        login(1000);
        assertThat(ledger.history(profile)).isEmpty();

        var request = send(first,second,anchor);
        var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/merchant/delivery/attempts/{operation}",key).contentType("application/json")
                .header("Authorization",auth).content(json.writeValueAsBytes(request))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        var receipt = json.treeToValue(json.readTree(response.getContentAsByteArray()).get("data"),DeliveryWork.Receipt.class);
        login(1000);
        assertThat(receipt.visitId()).isNotNull();
        assertThat(work.record(key,request)).isEqualTo(receipt);
        assertThat(work.result(key,false)).isEqualTo(receipt);
        assertThat(ledger.history(profile)).hasSize(3);
        for (var u : request.units()) {
            var t = u.token();
            var target = t.target();
            var event = ledger.completed(profile,target.orderId(),target.lineId(),t.allocationId(),t.unit().stockUnitId())
                    .orElseThrow();
            assertThat(event.tripId()).isEqualTo(t.tripId());
            assertThat(event.visitId()).isEqualTo(receipt.visitId());
            assertThat(event.stockRevision()).isEqualTo(t.unit().revision());
            assertThat(event.reviewRevision()).isEqualTo(t.reviewRevision());
            assertThat(event.address().addressLine()).isEqualTo("QA");
            assertThat(orders.findById(target.orderId()).orElseThrow().getTripId()).isEqualTo(t.tripId());
            assertThat(overview.overview(t.tripId()).deliveryIds()).containsExactly("1000:profile:"+profile+":"+receipt.visitId());
            assertThat(statements.delivered(1000,profile,purchases.stock(t.unit().stockUnitId()))).contains(true);
            assertThat(work.route(t.tripId()).remainingStops()).isZero();
        }
        assertThatThrownBy(() -> work.record(UUID.randomUUID(),send(anchor,first))).hasMessage("DELIVERY_STALE");
        flow.stop(first.token().tripId());
        assertThat(work.record(key,request)).isEqualTo(receipt);
        login(1001);
        assertThatThrownBy(() -> work.result(key,false)).isInstanceOf(ApiException.class);
    }

    @Test void crossTripFailureRetryUsesEachOriginalAttempt() {
        activate();
        var a = prepare(1,"QA").get(0);
        var b = nextTrip("QA");
        var failed = new Attempt(trip,List.of(a,b),Outcome.FAILED,"absent");
        assertThat(work.record(key,failed).visitId()).isNull();
        assertThat(work.record(key,failed).visitId()).isNull();
        assertThat(ledger.history(profile)).hasSize(2).allMatch(e -> e.visitId()==null && "absent".equals(e.reason()));
        var retryA = work.companions(trip,b.token().target().orderId()).get(0).units().get(0);
        assertThat(retryA.attempt()).isOne();
        var retryB = new Unit(b.token(),1,b.supplementId());
        assertThatThrownBy(() -> work.record(UUID.randomUUID(),send(a,retryB))).hasMessage("DELIVERY_STALE");
        var done = work.record(UUID.randomUUID(),send(retryB,retryA));
        assertThat(done.visitId()).isNotNull();
        assertThat(ledger.history(profile)).hasSize(4).filteredOn(e -> done.visitId().equals(e.visitId())).hasSize(2);
    }

    @Test void crossTripRejectsWrongSourceCustomerAddressAndRevokedTrip() {
        activate();
        var a = prepare(1,"QA").get(0);
        var otherAddress = nextTrip("other");
        var customer = profile;
        profile = UUID.randomUUID();
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Other')")
                .param(profile).update();
        var otherCustomer = nextTrip("QA");
        profile = customer;
        var b = nextTrip("QA");
        long order = b.token().target().orderId();
        assertThat(work.companions(trip,order)).flatExtracting(DeliveryWork.Companion::units).containsExactly(a);
        assertThatThrownBy(() -> work.record(key,send(a))).hasMessage("DELIVERY_GROUP");
        assertThatThrownBy(() -> work.record(key,send(b,otherAddress))).hasMessage("DELIVERY_ADDRESS");
        assertThatThrownBy(() -> work.record(key,send(b,otherCustomer))).hasMessage("DELIVERY_GROUP");
        assertThatThrownBy(() -> work.record(key,send(b,a,a))).hasMessage("DELIVERY_GROUP");
        var t = a.token();
        var forged = new Token(trip,profile,t.target(),t.allocationId(),t.unit(),t.reviewRevision());
        assertThatThrownBy(() -> work.record(key,send(b,new Unit(forged,0,a.supplementId())))).hasMessage("DELIVERY_TARGET");
        login(1001);
        assertThatThrownBy(() -> work.companions(trip,order)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> work.record(key,send(a,b))).isInstanceOf(ApiException.class);
        login(1000);
        flow.stop(t.tripId());
        assertThat(work.companions(trip,order)).isEmpty();
        assertThatThrownBy(() -> work.record(key,send(a,b))).isInstanceOf(ApiException.class);
        assertThat(ledger.history(profile)).isEmpty();
        assertThat(ledger.frozen(b.token().unit().stockUnitId())).isFalse();
    }
}

package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.security.RoleInjectionFilter;
import com.bobbuy.service.MerchantDraftSubmission.Input;
import com.bobbuy.service.MerchantMultiDrafts.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:b2_submit;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@AutoConfigureMockMvc
// H2 has no transaction-local PostgreSQL settings. Execute every schema statement.
@SqlConfig(commentPrefixes = {"--", "SET LOCAL lock_timeout ="})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V77__merchant_purchase.sql", "/db/migration/V79__merchant_price_revision.sql",
      "/db/migration/V87__draft_pricing.sql"})
class MerchantDraftSubmissionIntegrationTest {
    @Autowired MerchantDraftSubmission submit;
    @Autowired MerchantMultiDrafts drafts;
    @Autowired BobbuyStore store;
    @Autowired ProductRepository products;
    @Autowired OrderHeaderRepository orders;
    @Autowired JdbcClient db;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockBean MerchantDraftSubmission.PieceAdmission admission;

    private static final String BASE = "/api/merchant/multi-drafts/";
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

    private UUID create(Long tripId, Line first) {
        var content = new Content(Source.PASTE,"JPY",
            List.of(new Fragment(fragment,"three items"),new Fragment(extra,"hi")),
            List.of(first,line(2,Pricing.DEFAULT,"large"),line(3,Pricing.DEFAULT,"large")));
        return drafts.create(UUID.randomUUID(),new Create(profile,tripId,content)).draftId();
    }

    private UUID create() { return create(trip,line(1,Pricing.MANUAL,"large")); }

    @Test void readOnlyCapability() throws Exception {
        UUID id = create();
        var before = drafts.get(id);
        clear();
        var response = mvc.perform(get(BASE+id+"/submission-capability").param("revision","1")
            .header(RoleInjectionFilter.ROLE_HEADER,"AGENT").header(RoleInjectionFilter.USER_HEADER,"1000"))
            .andExpect(status().isOk()).andReturn().getResponse();
        var data = json.readTree(response.getContentAsByteArray()).get("data");
        assertThat(data.get("allowed").asBoolean()).isTrue();
        assertThat(data.get("draftId").asText()).isEqualTo(id.toString());
        assertThat(data.get("revision").asLong()).isOne();
        login(1000);
        assertThat(drafts.get(id)).isEqualTo(before);
        assertThatThrownBy(() -> submit.capability(id,2)).isInstanceOf(Conflict.class).hasMessage("DRAFT_REVISION");
        assertThat(submit.capability(create(null,line(1,Pricing.DEFAULT,"large")),1).allowed()).isFalse();
        assertThat(submit.capability(create(trip,line(1,Pricing.DEFAULT,"box")),1).reason())
            .isEqualTo("DRAFT_BASIS_MISMATCH");
        assertThat(submit.capability(create(trip,line(1,Pricing.PENDING,"large")),1).reason())
            .isEqualTo("DRAFT_PRICE_PENDING");
        login(1002);
        assertThatThrownBy(() -> submit.capability(id,1)).isInstanceOf(ApiException.class);
        login(1000);
        when(admission.allowed(anyLong(),any())).thenReturn(false);
        assertThat(submit.capability(id,1).allowed()).isFalse();
        db.sql("update bb_trip set status='COMPLETED' where id=?").param(trip).update();
        assertThatThrownBy(() -> submit.capability(id,1)).hasMessage("error.trip.settlement_frozen");
    }

    @MockBean MerchantDraftSubmission.PricingPermission permission;
    @MockBean MerchantPurchases.Admission purchaseGate;
    @MockBean MerchantPriceRevisions.EvidenceProvider supply;
    @Autowired MerchantPurchases purchases;
    @Autowired MerchantPriceRevisions prices;

    private UUID special(Pricing pricing, PriceMode mode, int count, String reason) {
        var line = new Line(UUID.randomUUID(),List.of(),product.getId(),"large",count,"box",pricing,
            pricing == Pricing.MANUAL ? BigDecimal.valueOf(500) : null,Match.MATCHED,mode,reason);
        var content = new Content(Source.MANUAL,"JPY",List.of(),List.of(line));
        return drafts.create(UUID.randomUUID(),new Create(profile,trip,content)).draftId();
    }

    private long place(UUID id) {
        when(permission.allows(eq(1000L),any(),any())).thenReturn(true);
        var request = new Input(1,Map.of());
        assertThat(submit.capability(id,1).allowed()).isTrue();
        var result = submit.submit(key,id,request);
        assertThat(submit.submit(key,id,request)).isEqualTo(result);
        return result.orderId();
    }

    private void purchase(long id, List<MerchantPurchases.Piece> pieces) {
        store.updateOrderStatus(id,OrderStatus.CONFIRMED);
        when(purchaseGate.allowed(1000L,trip)).thenReturn(true);
        var demand = purchases.demand(trip).get(0);
        var line = new MerchantPurchases.PurchaseLine(demand.item(),pieces);
        var batch = purchases.buy(UUID.randomUUID(),new MerchantPurchases.Purchase(trip,Instant.now(),List.of(line)));
        var target = demand.households().get(0).target();
        purchases.apply(UUID.randomUUID(),new MerchantPurchases.Change(target,batch.units(),0,null));
        when(supply.current(eq(1000L),any())).thenAnswer(call -> {
            MerchantPriceRevisions.Line source = call.getArgument(1);
            var units = purchases.allocations(source.orderId(),source.lineId()).stream()
                .map(u -> new MerchantPriceRevisions.Unit(u.allocationId(),u.unit().stockUnitId(),
                    u.unit().revision(),u.piece().grams(),null)).toList();
            return new MerchantPriceRevisions.Supply(units,0,null);
        });
    }

    @Test void v87H2Schema() {
        assertThat(db.sql("select is_nullable from information_schema.columns where table_name='BB_ORDER_HEADER' and column_name='TOTAL_AMOUNT'")
                .query(String.class).single()).isEqualTo("YES");
        assertThat(db.sql("select count(*) from information_schema.tables where table_name='BB_DRAFT_ORDER_GIFT'")
                .query(Integer.class).single()).isOne();
    }

    @Test void tripPricing() throws Exception {
        when(supply.current(eq(1000L),any())).thenReturn(new MerchantPriceRevisions.Supply(List.of(),0,null));
        var lines = List.of(line(2,Pricing.PENDING,"large"),
            new Line(UUID.randomUUID(),List.of(),product.getId(),"large",1,"box",Pricing.GIFT,
                null,Match.MATCHED,PriceMode.PIECE,"sample"),
            new Line(UUID.randomUUID(),List.of(),product.getId(),"large",3,"box",Pricing.MANUAL,
                BigDecimal.valueOf(500),Match.MATCHED,PriceMode.PER_100G,null));
        var content = new Content(Source.MANUAL,"JPY",List.of(new Fragment(fragment,"request")),lines);
        long id = place(drafts.create(UUID.randomUUID(),new Create(profile,trip,content)).draftId());
        clear();
        String path = BASE+"trips/"+trip+"/pricing";
        var response = mvc.perform(get(path).header(RoleInjectionFilter.ROLE_HEADER,"AGENT")
            .header(RoleInjectionFilter.USER_HEADER,"1000")).andExpect(status().isOk()).andReturn().getResponse();
        var result = json.readTree(response.getContentAsByteArray()).get("data");
        assertThat(result.at("/orders/0/orderId").asLong()).isEqualTo(id);
        assertThat(result.get("pendingCount").asInt()).isEqualTo(2);
        assertThat(result.at("/orders/0/pendingCount").asInt()).isEqualTo(2);
        assertThat((Iterable<com.fasterxml.jackson.databind.JsonNode>) result.at("/orders/0/shares")).filteredOn(share -> "PENDING".equals(share.path("state").asText()))
                .hasSize(5).allSatisfy(share -> assertThat(share.path("amount").isNull()).isTrue());
        assertThat(result.get("giftCount").asInt()).isOne();
        assertThat(result.get("missingWeightCount").asInt()).isEqualTo(3);
        mvc.perform(get(path).header(RoleInjectionFilter.ROLE_HEADER,"AGENT")
            .header(RoleInjectionFilter.USER_HEADER,"1002")).andExpect(status().isForbidden());
    }

    @Test void pendingToRevision() {
        long id = place(special(Pricing.PENDING,PriceMode.PIECE,1,null));
        var order = orders.findById(id).orElseThrow();
        assertThat(order.getTotalAmount()).isNull();
        assertThat(order.getLines().get(0).getUnitPrice()).isNull();
        purchase(id,List.of(new MerchantPurchases.Piece(null,null)));
        var pending = prices.prices(id);
        assertThat(pending.pendingCount()).isOne();
        assertThat(pending.knownAmount()).isNull();
        var target = pending.items().get(0).target();
        assertThatThrownBy(() -> prices.confirm(UUID.randomUUID(),target,"no price"))
            .isInstanceOf(MerchantPriceRevisions.Conflict.class);
        assertThatThrownBy(() -> store.updateOrderStatus(id,OrderStatus.PURCHASED))
            .isInstanceOf(ApiException.class).hasMessage("error.order.versioned_pricing");
        prices.revise(UUID.randomUUID(),new MerchantPriceRevisions.Edit(target,BigDecimal.valueOf(850),false,"agreed"));
        assertThat(prices.prices(id).knownAmount()).isEqualByComparingTo("850");
        assertThat(prices.history(id,target.lineId(),target.allocationId())).hasSize(1);
        assertThat(db.sql("select count(*) from bb_draft_order_snapshot where order_id=? and snapshot_rate is null and manual_rate is null")
            .param(id).query(Integer.class).single()).isOne();
    }

    @Test void weightedPackages() {
        long id = place(special(Pricing.MANUAL,PriceMode.PER_100G,2,null));
        assertThat(orders.findById(id).orElseThrow().getTotalAmount()).isNull();
        purchase(id,List.of(new MerchantPurchases.Piece(BigDecimal.valueOf(1400),BigDecimal.valueOf(318)),
            new MerchantPurchases.Piece(BigDecimal.valueOf(1500),BigDecimal.valueOf(407))));
        var result = prices.prices(id);
        assertThat(result.knownAmount()).isEqualByComparingTo("3625");
        assertThat(result.items()).extracting(i -> i.evidence().detail().finalPrice().amount().intValueExact())
            .containsExactlyInAnyOrder(1590,2035);
        assertThat(result.items()).extracting(i -> i.target().allocationId()).doesNotHaveDuplicates();
    }

    @Test void packageRounding() {
        long id = place(special(Pricing.MANUAL,PriceMode.PER_100G,2,null));
        var piece = new MerchantPurchases.Piece(null,new BigDecimal("100.1"));
        purchase(id,List.of(piece,piece));
        assertThat(prices.prices(id).knownAmount()).isEqualByComparingTo("1002");
    }

    @Autowired MerchantGiftEvidence gifts;

    @Test void weightedGiftIsNotAPriceOrDeliveryApproval() {
        long id = place(special(Pricing.GIFT,PriceMode.PER_100G,2,"sample"));
        purchase(id,List.of(new MerchantPurchases.Piece(BigDecimal.valueOf(700),BigDecimal.valueOf(318))));
        long line = orders.findById(id).orElseThrow().getLines().get(0).getId();
        var stock = purchases.allocations(id,line).get(0);
        assertThat(gifts.current(id,line,stock.allocationId(),stock.unit())).isTrue();
        assertThat(gifts.current(id,line,UUID.randomUUID(),stock.unit())).isFalse();
        assertThat(gifts.current(id,line,stock.allocationId(),new MerchantPurchases.Selection(
                stock.unit().stockUnitId(),stock.unit().revision()+1))).isFalse();
        var result = prices.prices(id);
        assertThat(result.items()).hasSize(2).allMatch(MerchantPriceRevisions.Item::gift)
                .noneMatch(MerchantPriceRevisions.Item::billable);
        assertThat(result.pendingCount()).isZero();
        assertThat(result.estimatedCount()).isZero();
        assertThat(result.knownAmount()).isZero();
        login(1002);
        assertThatThrownBy(() -> gifts.current(id,line,stock.allocationId(),stock.unit()))
                .isInstanceOf(ApiException.class);
    }

    @Test void explicitGift() {
        assertThatThrownBy(() -> special(Pricing.GIFT,PriceMode.PIECE,1," ")).isInstanceOf(ApiException.class);
        UUID draft = special(Pricing.GIFT,PriceMode.PIECE,1,"sample");
        conflict(draft,new Input(1,Map.of()),"DRAFT_PRICING_DISABLED");
        long id = place(draft);
        assertThat(orders.findById(id).orElseThrow().getLines().get(0).getUnitPrice()).isZero();
        assertThat(db.sql("select reason from bb_draft_order_gift where order_id=? and actor_id=1000")
            .param(id).query(String.class).single()).isEqualTo("sample");
        var old = new OrderLine("old","old",null,1,0);
        assertThat(old.getUnitPrice()).isZero();
        assertThat(json.valueToTree(line(1,Pricing.DEFAULT,"large")).has("priceMode")).isFalse();
    }

    @Test void threeLinesAndLostResponse() throws Exception {
        UUID id = create();
        String body = json.writeValueAsString(input);
        clear();
        String response = mvc.perform(post(BASE+id+"/submit").header(RoleInjectionFilter.ROLE_HEADER,"AGENT")
            .header(RoleInjectionFilter.USER_HEADER,"1000").header("X-Operation-Id",key)
            .contentType("application/json").content(body)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        var lookup = mvc.perform(get(BASE+"operations/submit/"+key).header(RoleInjectionFilter.ROLE_HEADER,"AGENT")
            .header(RoleInjectionFilter.USER_HEADER,"1000")).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(json.readTree(lookup.getContentAsByteArray())).isEqualTo(json.readTree(response));
        login(1000);
        var receipt = submit.result(key);
        assertThat(receipt.revision()).isEqualTo(2);
        var saved = orders.findById(receipt.orderId()).orElseThrow();
        assertThat(saved.getMerchantProfileId()).isEqualTo(profile);
        assertThat(saved.getStatus()).isEqualTo(OrderStatus.NEW);
        assertThat(saved.getLines()).extracting(OrderLine::getUnitPrice).containsExactly(1200d,980d,980d);
        assertThat(saved.getTotalAmount()).isEqualTo(6100d);
        assertThat(receipt.lineIds()).hasSize(3);
        assertThat(new HashSet<>(receipt.lineIds().values())).hasSize(3);
        receipt.lineIds().forEach((source,line) -> assertThat(db.sql("""
            select count(*) from bb_order_line_ref r join bb_draft_order_snapshot s
            on r.order_id=s.order_id and r.line_id=s.line_id
            where r.order_id=? and r.line_id=? and r.draft_id=? and r.draft_line_id=?
            and s.draft_line_id=? and s.snapshot_rate=980 and s.spec='large' and s.sale_unit='box'
            and s.quote_ref is not null and s.price_mode='PIECE'
            """).params(saved.getId(),line,id,source.toString(),source).query(Integer.class).single()).isOne());
        assertThat(db.sql("select count(*) from bb_draft_order_snapshot where draft_id=? and manual_rate=1200")
            .param(id).query(Integer.class).single()).isOne();
        db.sql("update bb_trip set status='SETTLED' where id=?").param(trip).update();
        assertThat(submit.submit(key,id,input)).isEqualTo(receipt);
        assertThat(submit.submit(UUID.randomUUID(),id,input)).isEqualTo(receipt);
        assertThatThrownBy(() -> submit.submit(key,id,new Input(2,Map.of()))).isInstanceOf(MerchantOperations.Conflict.class);
        assertThatThrownBy(() -> submit.submit(UUID.randomUUID(),id,new Input(1,Map.of())))
            .isInstanceOf(MerchantOperations.Conflict.class);
        login(1002);
        assertThatThrownBy(() -> submit.result(key)).isInstanceOf(ApiException.class);
    }

    @Test void scopeGateAndFreeze() {
        UUID id = create();
        login(1002);
        assertThatThrownBy(() -> submit.submit(key,id,input)).isInstanceOf(ApiException.class);
        login(1000);
        UUID detached = create(null,line(1,Pricing.DEFAULT,"large"));
        conflict(detached,input,"DRAFT_TRIP_REQUIRED");
        when(admission.allowed(anyLong(),any())).thenReturn(false);
        conflict(id,input,"DRAFT_SUBMISSION_DISABLED");
        db.sql("update bb_trip set status='COMPLETED' where id=?").param(trip).update();
        assertThatThrownBy(() -> submit.submit(key,id,input)).isInstanceOf(ApiException.class)
            .hasMessage("error.trip.settlement_frozen");
        assertThat(drafts.get(id).state()).isEqualTo(State.DRAFT);
    }

    @Test void missingEvidenceAndProductChanges() {
        UUID id = create();
        conflict(id,new Input(2,Map.of()),"DRAFT_REVISION");
        conflict(id,new Input(1,Map.of()),"DRAFT_FRAGMENT_REQUIRED");
        conflict(id,new Input(1,Map.of(extra," ")),"DRAFT_FRAGMENT_REQUIRED");
        conflict(create(trip,line(1,Pricing.PENDING,"large")),input,"DRAFT_PRICE_PENDING");
        conflict(create(trip,line(1,Pricing.DEFAULT,"small")),input,"DRAFT_BASIS_MISMATCH");
        product = products.findById(product.getId()).orElseThrow();
        product.setCartEnabled(false);
        products.saveAndFlush(product);
        assertThatThrownBy(() -> submit.submit(key,id,input)).isInstanceOf(ApiException.class);
        assertThat(orders.findByBusinessId("multi-"+id)).isEmpty();
    }

    private void conflict(UUID id, Input request, String code) {
        assertThatThrownBy(() -> submit.submit(key,id,request)).isInstanceOf(Conflict.class).hasMessage(code);
        assertThat(drafts.get(id).state()).isEqualTo(State.DRAFT);
    }

    @Test void snapshotFailureRollsBackEverything() {
        UUID id = create();
        db.sql("alter table bb_draft_order_snapshot add constraint synthetic_failure check (draft_id <> '"+id+"')").update();
        try {
            assertThatThrownBy(() -> submit.submit(key,id,input)).isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.sql("alter table bb_draft_order_snapshot drop constraint synthetic_failure").update();
        }
        assertThat(orders.findByBusinessId("multi-"+id)).isEmpty();
        assertThat(db.sql("select count(*) from bb_order_line_ref where draft_id=?").param(id).query(Integer.class).single()).isZero();
        assertThatThrownBy(() -> submit.result(key)).isInstanceOf(ApiException.class);
        assertThat(drafts.get(id).state()).isEqualTo(State.DRAFT);
        assertThat(submit.submit(key,id,input).lineIds()).hasSize(3);
    }

    @Test void linkedAccountMustRemainApproved() {
        UUID id = create();
        db.sql("update bb_merchant_customer_profile set account_id=1001 where id=?").param(profile).update();
        assertThatThrownBy(() -> submit.submit(key,id,input)).isInstanceOf(ApiException.class);
        assertThat(drafts.get(id).state()).isEqualTo(State.DRAFT);
        assertThat(orders.findByBusinessId("multi-"+id)).isEmpty();
    }

    @Test void differentKeysRace() throws Exception {
        UUID id = create();
        var start = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<MerchantDraftSubmission.Result> attempt = () -> {
                login(1000);
                start.await(5,TimeUnit.SECONDS);
                return submit.submit(UUID.randomUUID(),id,input);
            };
            var first = pool.submit(attempt);
            var second = pool.submit(attempt);
            assertThat(first.get(10,TimeUnit.SECONDS)).isEqualTo(second.get(10,TimeUnit.SECONDS));
            assertThat(db.sql("select count(*) from bb_draft_order_snapshot where draft_id=?")
                .param(id).query(Integer.class).single()).isEqualTo(3);
        } finally { pool.shutdownNow(); }
    }

    @Test void voidAndSubmitRace() throws Exception {
        UUID id = create();
        var start = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var submitter = pool.submit(() -> {
                login(1000);
                start.await(5,TimeUnit.SECONDS);
                try { submit.submit(key,id,input); return true; }
                catch (Conflict ex) { assertThat(ex.getMessage()).isEqualTo("DRAFT_VOIDED"); return false; }
            });
            var cancel = pool.submit(() -> {
                login(1000);
                start.await(5,TimeUnit.SECONDS);
                try { drafts.voidDraft(UUID.randomUUID(),id,new VoidInput(1,"duplicate")); return true; }
                catch (Conflict ex) { assertThat(ex.getMessage()).isEqualTo("DRAFT_SUBMITTED"); return false; }
            });
            boolean submitted = submitter.get(10,TimeUnit.SECONDS);
            assertThat(cancel.get(10,TimeUnit.SECONDS)).isNotEqualTo(submitted);
            assertThat(orders.findByBusinessId("multi-"+id).isPresent()).isEqualTo(submitted);
            assertThat(drafts.get(id).state()).isEqualTo(submitted ? State.SUBMITTED : State.VOIDED);
        } finally { pool.shutdownNow(); }
    }
}

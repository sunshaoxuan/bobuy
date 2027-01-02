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
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.jdbc.Sql;

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:b3_amend;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@org.springframework.test.context.jdbc.SqlConfig(commentPrefixes={"--","SET LOCAL lock_timeout ="})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V75__merchant_request_units.sql", "/db/migration/V77__merchant_purchase.sql","/db/migration/V79__merchant_price_revision.sql",
      "/db/migration/V80__merchant_preview_confirmation.sql","/db/migration/V87__draft_pricing.sql",
      "/db/migration/V88__order_amendment.sql"})
class MerchantAmendmentsTest {
    @BeforeAll static void migration(@Autowired JdbcClient client) {
        // Only the dedicated in-memory database, before seeding or applying @Sql.
        assertThat(client.sql("select count(*) from bb_order_amendment").query(Integer.class).single()).isZero();
        client.sql("drop table bb_order_amendment").update();
    }

    @Autowired RequestLineBridge bridge;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;
    @Autowired MerchantAmendments amendments;
    @Autowired MerchantPreview preview;
    @Autowired MerchantPreviewConfirmation confirmation;
    @Autowired MerchantPriceRevisions prices;
    @MockBean LlmGateway model;
    @MockBean MerchantPriceRevisions.EvidenceProvider supply;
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
        product.setName(Map.of("zh","合成草莓"));
        product.setCartEnabled(true);
        product.setVisibilityStatus(ProductVisibility.PUBLIC);
        product.setOrderMethod(OrderMethod.PRE_ORDER);
        product.setCurrency("JPY");
        product.setCatalogData(new ProductCatalogData(Map.of("ja-JP","large"),null,"盒",List.of(),null,null,null,null));
        product.setSale(new ProductSale(BigDecimal.valueOf(980),"JPY","盒",null,null,1L,1000L,Instant.now(),true));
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
        return new Line(UUID.randomUUID(),List.of(fragment),product.getId(),spec,quantity,"盒",pricing,
            pricing == Pricing.MANUAL ? BigDecimal.valueOf(1200) : null,Match.MATCHED);
    }

    @Autowired MerchantPurchases purchases;
    @MockBean MerchantPurchases.Admission gate;

    private Item item(Mode mode) {
        return new Item(product.getId(),"large","盒","JPY",mode);
    }
    private Purchase purchase(Long tripId, int count) {
        return new Purchase(tripId,Instant.parse("2027-01-01T03:00:00Z"),List.of(
            new PurchaseLine(item(Mode.PIECE), Collections.nCopies(count,new Piece(BigDecimal.valueOf(400),null)))));
    }
    private long submitOrder() {
        var content = new Content(Source.PASTE,"JPY",
            List.of(new Fragment(fragment,"four boxes"),new Fragment(extra,"hi")),
            List.of(line(2,Pricing.DEFAULT,"large")));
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

    private MerchantAmendments.Input quantity(MerchantAmendments.State state,int quantity) {
        return new MerchantAmendments.Input(state,List.of(new MerchantAmendments.Edit(
            state.rows().get(0).lineId(),quantity,null,null,null)),"customer change");
    }

    @Test void purchasedTwoToOne() {
        long id = submitOrder();
        var demand = confirm(id).get(0);
        var stale = amendments.state(id);
        var unit = purchases.buy(key,purchase(trip,1)).units().get(0);
        var decision = apply(give(demand.target(),unit));
        var allocation = decision.allocations().get(unit.stockUnitId());
        var evidence = new MerchantPriceRevisions.Unit(allocation,unit.stockUnitId(),1,null,null);
        when(supply.current(eq(1000L),any())).thenReturn(new MerchantPriceRevisions.Supply(List.of(evidence),0,null));
        var target = prices.prices(id).items().get(0).target();
        prices.revise(UUID.randomUUID(),new MerchantPriceRevisions.Edit(target,null,false,"initial"));
        prices.confirm(UUID.randomUUID(),prices.prices(id).items().get(0).target(),"confirm");
        var history = prices.history(id,target.lineId(),allocation);
        db.sql("update bb_stock_unit set state='FROZEN' where id=?").param(unit.stockUnitId()).update();
        assertThatThrownBy(() -> amendments.amend(key,quantity(stale,1))).hasMessage("AMENDMENT_CHANGED");
        var request = new MerchantPreview.Request(profile,trip,id,"合成草莓一共一盒",null);
        UUID paste = preview.registerPaste(UUID.randomUUID(),request);
        var parsed = preview.preview(new MerchantPreview.Request(profile,trip,id,request.text(),null,paste));
        assertThat(parsed.fragments().get(0).changes().get(0).remaining()).isZero();
        var approval = new MerchantPreviewConfirmation.Input(true,parsed);
        var receipt = confirmation.confirm(key,approval);
        assertThat(confirmation.confirm(key,approval)).isEqualTo(receipt);
        assertThat(confirmation.history(key).evidence().amendment()).isEqualTo(parsed.amendment());
        var row = purchases.demand(trip).get(0).households().get(0);
        assertThat(row.balance()).isEqualTo(new Balance(1,1,0));
        assertThat(row.target().lineId()).isEqualTo(target.lineId());
        assertThat(row.descriptions()).isEqualTo(demand.descriptions());
        assertThat(prices.history(id,target.lineId(),allocation)).isEqualTo(history);
        assertThat(prices.prices(id).items()).hasSize(1);
        assertThat(db.sql("select state from bb_stock_unit where id=?").param(unit.stockUnitId())
            .query(String.class).single()).isEqualTo("FROZEN");
        assertThat(purchases.stock(unit.stockUnitId()).allocationId()).isEqualTo(allocation);
        assertThat(db.sql("select quantity from bb_draft_order_snapshot where order_id=?").param(id)
            .query(Integer.class).single()).isEqualTo(2);
        assertThatThrownBy(() -> amendments.amend(UUID.randomUUID(),quantity(amendments.state(id),0)))
            .hasMessage("D4_DISPOSITION_REQUIRED");
    }

    private void confirmText(long id, String text) {
        var request = new MerchantPreview.Request(profile,trip,id,text,null);
        UUID event = preview.registerPaste(UUID.randomUUID(),request);
        var result = preview.preview(new MerchantPreview.Request(profile,trip,id,text,null,event));
        confirmation.confirm(UUID.randomUUID(),new MerchantPreviewConfirmation.Input(true,result));
    }

    @Test void localizedConversationProducts() {
        long first = submitOrder();
        confirm(first);
        long second = submitOrder();
        confirm(second);
        var other = products.findByMerchantId(1000L).stream().filter(p -> !p.getId().equals(product.getId()))
            .findFirst().orElseThrow();
        other.setName(Map.of("zh-CN","合成蓝莓"));
        other.setCartEnabled(true);
        other.setVisibilityStatus(ProductVisibility.PUBLIC);
        other.setOrderMethod(OrderMethod.PRE_ORDER);
        other.setCurrency("JPY");
        other.setSale(product.getSale());
        other.setCatalogData(new ProductCatalogData(Map.of("ja-JP","2個","zh-CN","2件","en-US","2 pieces"),
            null,"盒",List.of(),null,null,null,null));
        products.saveAndFlush(other);
        var original = LocaleContextHolder.getLocaleContext();
        try {
            LocaleContextHolder.setLocale(Locale.JAPAN);
            confirmText(first,"合成蓝莓两盒");
            assertThat(amendments.state(first).rows()).filteredOn(r -> r.productId().equals(other.getId()))
                .extracting(MerchantAmendments.Row::spec).containsExactly("2個");
            LocaleContextHolder.setLocale(Locale.FRANCE);
            confirmText(second,"合成草莓换成合成蓝莓一盒");
            assertThat(amendments.state(second).rows()).extracting(MerchantAmendments.Row::spec)
                .containsExactly("2件");
            var before = amendments.state(second);
            product = products.findById(product.getId()).orElseThrow();
            product.setCatalogData(new ProductCatalogData(Map.of("zh-CN"," "),null,"盒",List.of(),null,null,null,null));
            product = products.saveAndFlush(product);
            assertThatThrownBy(() -> confirmText(second,"合成草莓一盒")).hasMessage("SPEC_REQUIRED");
            product.setName(other.getName());
            product.setCatalogData(new ProductCatalogData(Map.of("zh-CN","4件"),null,"盒",List.of(),null,null,null,null));
            products.saveAndFlush(product);
            assertThatThrownBy(() -> confirmText(second,"合成蓝莓两盒")).hasMessage("FRAGMENT_REVIEW");
            assertThat(amendments.state(second)).isEqualTo(before);
        } finally {
            LocaleContextHolder.setLocaleContext(original);
        }
    }

    @Test void manualSwapAndReplay() {
        long id = submitOrder();
        confirm(id);
        var before = amendments.state(id);
        var more = quantity(before,4);
        var receipt = amendments.amend(key,more);
        assertThat(amendments.result(key)).isEqualTo(receipt);
        assertThat(amendments.amend(key,more)).isEqualTo(receipt);
        assertThatThrownBy(() -> amendments.amend(key,quantity(before,3))).isInstanceOf(MerchantOperations.Conflict.class);
        assertThat(purchases.demand(trip).get(0).total().pending()).isEqualTo(4);
        var other = products.findByMerchantId(1000L).stream().filter(p -> !p.getId().equals(product.getId())).findFirst().orElseThrow();
        other.setCartEnabled(true);
        other.setVisibilityStatus(ProductVisibility.PUBLIC);
        other.setOrderMethod(OrderMethod.PRE_ORDER);
        other.setCurrency("JPY");
        other.setCatalogData(product.getCatalogData());
        other.setSale(product.getSale());
        products.saveAndFlush(other);
        var state = amendments.state(id);
        var addition = new MerchantAmendments.Edit(null,3,other.getId(),"large",BigDecimal.valueOf(980));
        amendments.amend(UUID.randomUUID(),new MerchantAmendments.Input(state,
            List.of(quantity(state,0).edits().get(0),addition),"swap"));
        var after = amendments.state(id);
        assertThat(after.rows().get(0).productId()).isEqualTo(other.getId());
        assertThat(after.rows().get(0).lineId()).isNotEqualTo(before.rows().get(0).lineId());
        assertThat(purchases.demand(trip).get(0).total().pending()).isEqualTo(3);
        assertThat(db.sql("select count(*) from bb_order_amendment where order_id=?").param(id)
            .query(Integer.class).single()).isEqualTo(3);
        var draft = db.sql("select id from bb_merchant_multi_draft where order_id=?").param(id).query(UUID.class).single();
        assertThat(submit.submit(UUID.randomUUID(),draft,input).lineIds()).hasSize(1);
    }

    @Test void withdrawAndFreeze() {
        long id = submitOrder();
        var row = confirm(id).get(0);
        var target = row.target();
        var source = new OrderLineRef.Key(id,target.lineId());
        var input = new RequestLineBridge.Withdraw(source,target.orderRevision(),1,"keep request",LocalDateTime.now());
        RequestLineBridge.Writer port = new RequestLineBridge.Writer() {
            public int additionalReserved(OrderLineRef.Key line) {
                var current = amendments.state(line.orderId()).rows().get(0);
                return current.allocated()+current.shortage();
            }
            public void removeUnbought(RequestLineBridge.Withdraw value) {
                amendments.removeUnbought(key,value);
            }
        };
        var result = tx.execute(t -> bridge.withdraw(key,input,port));
        assertThat(result.units()).hasSize(1);
        assertThat(amendments.state(id).rows().get(0).pending()).isOne();
        var before = amendments.state(id);
        db.sql("update bb_trip set status='SETTLED' where id=?").param(trip).update();
        assertThatThrownBy(() -> amendments.amend(UUID.randomUUID(),quantity(before,2))).isInstanceOf(ApiException.class);
        assertThat(amendments.state(id)).isEqualTo(before);
    }

    @Test void mobileCapability() {
        long id = submitOrder();
        assertThat(amendments.available(id)).isFalse();
        confirm(id);
        assertThat(amendments.available(id)).isTrue();
        login(999);
        assertThatThrownBy(() -> amendments.available(id)).isInstanceOf(ApiException.class);
        login(1000);
        when(gate.allowed(1000,trip)).thenReturn(false);
        assertThat(amendments.available(id)).isFalse();
        assertThat(amendments.state(id).rows()).hasSize(1);
    }

    @Test void scopeAndConcurrentEdits() throws Exception {
        long id = submitOrder();
        var state = amendments.state(id);
        assertThatThrownBy(() -> amendments.amend(key,quantity(state,1))).hasMessage("AMENDMENT_DISABLED");
        login(999);
        assertThatThrownBy(() -> amendments.amend(key,quantity(state,1))).isInstanceOf(ApiException.class);
        login(1000);
        when(gate.allowed(1000,trip)).thenReturn(true);
        var wrong = new MerchantAmendments.State(id,UUID.randomUUID(),trip,state.revision(),state.rows());
        assertThatThrownBy(() -> amendments.amend(key,quantity(wrong,1))).isInstanceOf(ApiException.class);
        var pool = Executors.newFixedThreadPool(2);
        var start = new CyclicBarrier(2);
        Callable<String> work = () -> {
            login(1000);
            try {
                start.await(10,TimeUnit.SECONDS);
                amendments.amend(UUID.randomUUID(),quantity(state,3));
                return "OK";
            } catch (MerchantAmendments.Conflict conflict) { return conflict.getMessage(); }
            finally { clear(); }
        };
        try {
            var a = pool.submit(work);
            var b = pool.submit(work);
            assertThat(List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder("OK","AMENDMENT_CHANGED");
        } finally { pool.shutdownNow(); }
    }
}

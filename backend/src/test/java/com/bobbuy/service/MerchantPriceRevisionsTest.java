package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.service.MerchantPriceRevisions.*;
import com.bobbuy.service.MerchantSharePricing.*;
import java.math.BigDecimal;
import java.time.LocalDate;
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
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:c2_revision;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@SqlConfig(commentPrefixes = {"--", "SET LOCAL lock_timeout ="})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V79__merchant_price_revision.sql", "/db/migration/V79__merchant_price_revision.sql",
      "/db/migration/V87__draft_pricing.sql"})
class MerchantPriceRevisionsTest {
    @Autowired MerchantPriceRevisions prices;
    @Autowired BobbuyStore store;
    @Autowired OrderLineReferences refs;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient db;
    @MockBean EvidenceProvider provider;
    private long order;
    private long line;
    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();
    private final UUID stock = UUID.randomUUID();
    private final Basis basis = new Basis(Currency.getInstance("JPY"), "large", "box", Mode.PIECE);

    private void login(long merchant) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Long.toString(merchant), null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @BeforeEach void setup() {
        store.seed();
        login(1000);
        var trip = store.createTrip(new Trip(null,1000L,"Price",LocalDate.now().plusDays(1),TripStatus.PUBLISHED,null));
        var header = new OrderHeader(UUID.randomUUID().toString(), 1001L, trip.getId());
        header.addLine(new OrderLine("first","First",null,2,10));
        var saved = store.upsertOrder(header);
        order = saved.getId();
        line = saved.getLines().get(0).getId();
    }

    private void place(Mode mode, Integer rate) {
        UUID profile = UUID.randomUUID(), draft = UUID.randomUUID(), source = UUID.randomUUID();
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Test')")
                .param(profile).update();
        db.sql("""
            insert into bb_merchant_multi_draft(id,merchant_id,profile_id,state,content_json,order_id)
            values (?,1000,?,'SUBMITTED','{}',?)
            """).params(draft, profile, order).update();
        tx.executeWithoutResult(t -> refs.registerDraft(order, draft, Map.of(line, source.toString())));
        db.sql("""
            insert into bb_draft_order_snapshot(order_id,line_id,draft_id,draft_line_id,product_id,quantity,
            currency,spec,sale_unit,price_mode,snapshot_rate,quote_ref,actor_id)
            values (?,?,?,?,'first',2,'JPY','large','box',?,?,?,1000)
            """).params(order,line,draft,source,mode.name(),rate,rate == null ? null : "B").update();
    }

    private void supply(Unit... units) {
        when(provider.current(eq(1000L),any())).thenReturn(new Supply(List.of(units),0,null));
    }
    private Unit unit(long version, Integer paid) {
        return new Unit(a,stock,version,null,paid == null ? null :
            new Allocation(new Key(order,line,a.toString()),basis,BigDecimal.valueOf(paid),"receipt"));
    }
    private Item first() { return prices.prices(order).items().get(0); }
    private Edit edit(Target target, Integer amount) {
        return new Edit(target,amount == null ? null : BigDecimal.valueOf(amount),false,"review");
    }
    private Receipt refresh() { return prices.revise(UUID.randomUUID(), edit(first().target(),null)); }

    @Test void legacyZeroIsNotGift(@Autowired com.bobbuy.repository.OrderHeaderRepository orders) {
        var legacy = orders.findById(order).orElseThrow();
        legacy.getLines().get(0).setUnitPrice(0);
        legacy.setTotalAmount(0);
        orders.saveAndFlush(legacy);
        assertThat(orders.findById(order).orElseThrow().getLines().get(0).getUnitPrice()).isZero();
        assertThatThrownBy(() -> prices.prices(order)).isInstanceOf(Conflict.class).hasMessage("No active placement");
        place(Mode.PIECE,null);
        supply(unit(1,null));
        var result = prices.prices(order);
        assertThat(result.items()).noneMatch(Item::gift);
        assertThat(result.pendingCount()).isEqualTo(2);
        assertThat(result.knownAmount()).isNull();
    }

    @Test void giftNeverAcceptsAutomaticOrManualPricing() {
        place(Mode.PIECE,null);
        db.sql("insert into bb_draft_order_gift(order_id,line_id,actor_id,reason) values (?,?,1000,'sample')")
                .params(order,line).update();
        when(provider.current(eq(1000L),any())).thenReturn(new Supply(List.of(unit(1,700)),0,
                new Rate(basis,BigDecimal.valueOf(900),"catalog")));
        var item = first();
        assertThat(item.gift()).isTrue();
        assertThat(item.evidence().detail().finalPrice()).isNull();
        assertThat(item.evidence().detail().defaultPrice()).isNull();
        assertThat(item.needsRefresh()).isFalse();
        var target = item.target();
        for (Runnable action : List.<Runnable>of(
                () -> prices.revise(UUID.randomUUID(),edit(target,null)),
                () -> prices.revise(UUID.randomUUID(),edit(target,500)),
                () -> prices.confirm(UUID.randomUUID(),target,"confirm"),
                () -> tx.executeWithoutResult(t -> prices.bill(UUID.randomUUID(),target,"bill")))) {
            assertThatThrownBy(action::run).isInstanceOf(Conflict.class).hasMessage("GIFT_NOT_CHARGEABLE");
        }
        assertThat(prices.history(order,line,a)).isEmpty();
    }

    @Test void pendingReplayAndScope() {
        assertThatThrownBy(() -> prices.prices(order)).isInstanceOf(Conflict.class);
        place(Mode.PIECE,null);
        supply(unit(1,null));
        UUID id = UUID.randomUUID();
        Edit input = edit(first().target(),null);
        var receipt = prices.revise(id,input);
        assertThat(prices.revise(id,input)).isEqualTo(receipt);
        assertThatThrownBy(() -> prices.revise(id,edit(input.target(),100))).isInstanceOf(MerchantOperations.Conflict.class);
        assertThat(prices.prices(order).knownAmount()).isNull();
        assertThat(prices.prices(order).pendingCount()).isEqualTo(2);
        assertThatThrownBy(() -> prices.confirm(UUID.randomUUID(),first().target(),"confirm")).isInstanceOf(Conflict.class);
        prices.revise(UUID.randomUUID(),edit(first().target(),1200));
        supply(unit(2,980));
        refresh();
        assertThat(first().evidence().detail().difference()).isEqualByComparingTo("-220");
        assertThat(prices.prices(order).knownAmount()).isEqualByComparingTo("1200");
        assertThat(prices.prices(order).amountComplete()).isFalse();
        assertThat(prices.history(order,line,a)).hasSize(3).allMatch(r -> r.actor()==1000 && r.at()!=null);
        login(2000);
        assertThatThrownBy(() -> prices.prices(order)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> prices.revise(id,input)).isInstanceOf(ApiException.class);
    }

    @Test void weightedPackages() {
        place(Mode.PER_100G,null);
        supply(new Unit(a,stock,1,new BigDecimal("318"),null),
                new Unit(b,UUID.randomUUID(),1,new BigDecimal("407"),null));
        for (int i=0;i<2;i++) {
            var item = prices.prices(order).items().get(i);
            prices.revise(UUID.randomUUID(),new Edit(item.target(),new BigDecimal("500.00000001"),false,"weight"));
            prices.confirm(UUID.randomUUID(),prices.prices(order).items().get(i).target(),"checked");
        }
        var result = prices.prices(order);
        assertThat(result.amountComplete()).isTrue();
        assertThat(result.knownAmount()).isEqualByComparingTo("3625");
        assertThat(result.items()).allMatch(Item::billable);
        assertThat(result.items().get(0).evidence().override().rate().unitPrice()).isEqualByComparingTo("500.00000001");
        assertThat(result.legacySettlementAllowed()).isFalse();
    }

    @Test void latePaymentAndStatementRollback() {
        place(Mode.PIECE,1280);
        supply(unit(1,null));
        refresh();
        supply(unit(2,980));
        assertThatThrownBy(() -> prices.confirm(UUID.randomUUID(),first().target(),"changed")).isInstanceOf(Conflict.class);
        refresh();
        assertThat(first().evidence().detail().difference()).isEqualByComparingTo("-300");
        prices.confirm(UUID.randomUUID(),first().target(),"checked");
        Target confirmed = first().target();
        assertThatThrownBy(() -> prices.revise(UUID.randomUUID(),edit(confirmed,500))).isInstanceOf(Conflict.class);
        UUID op = UUID.randomUUID();
        tx.executeWithoutResult(t -> { prices.bill(op,confirmed,"E1"); t.setRollbackOnly(); });
        assertThat(first().billable()).isTrue();
        tx.executeWithoutResult(t -> prices.bill(op,confirmed,"E1"));
        supply(unit(3,800));
        refresh();
        assertThat(first().billable()).isFalse();
        var d = first().evidence().detail();
        assertThat(d.statementRef()).isEqualTo("E1");
        assertThat(d.difference()).isEqualByComparingTo("-180");
        assertThat(d.finalPrice().amount()).isEqualByComparingTo("980");
    }

    @Test void competingRevisions() throws Exception {
        place(Mode.PIECE,1280);
        supply(unit(1,null));
        Edit input = edit(first().target(),900);
        var start = new CyclicBarrier(2);
        Callable<Boolean> writer = () -> {
            login(1000);
            try {
                start.await(5,TimeUnit.SECONDS);
                prices.revise(UUID.randomUUID(),input);
                return true;
            } catch (Conflict stale) { return false; }
            finally { clear(); }
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var left = pool.submit(writer);
            var right = pool.submit(writer);
            assertThat(List.of(left.get(15,TimeUnit.SECONDS),right.get(15,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true,false);
            assertThat(prices.history(order,line,a)).hasSize(1);
        } finally { pool.shutdownNow(); }
    }
}

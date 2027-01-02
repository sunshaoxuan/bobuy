package com.bobbuy.statements;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static java.util.UUID.randomUUID;

import com.bobbuy.fees.FeeRules;
import com.bobbuy.model.*;
import com.bobbuy.repository.CustomerPaymentLedgerRepository;
import com.bobbuy.security.BobbuyAuthenticatedUser;
import com.bobbuy.selfdelivery.DeliveryFacts;
import com.bobbuy.selfdelivery.DeliveryLedger;
import com.bobbuy.service.*;
import com.bobbuy.service.MerchantPriceRevisions.*;
import com.bobbuy.statements.StatementPayments.*;
import com.bobbuy.statements.Statements.*;
import com.bobbuy.api.response.ApiException;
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
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:e_statements;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@SqlConfig(commentPrefixes = {"--", "SET LOCAL lock_timeout ="})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V78__merchant_fee_rules.sql", "/db/migration/V79__merchant_price_revision.sql",
      "/db/migration/V86__customer_statements.sql", "/db/migration/V86__customer_statements.sql",
      "/db/migration/V87__draft_pricing.sql"})
class StatementsTest {
    @Autowired Statements service;
    @Autowired MerchantPriceRevisions prices;
    @Autowired BobbuyStore store;
    @Autowired OrderLineReferences refs;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient db;
    @Autowired FeeRules fees;
    @Autowired CustomerPaymentLedgerRepository ledger;
    @MockBean EvidenceProvider provider;
    @MockBean StatementEligibility eligibility;
    @MockBean DeliveryLedger delivery;
    private final UUID profile = randomUUID(), visit = randomUUID();
    private final Map<Long,Supply> supplies = new HashMap<>();
    private final Map<Long,DeliveryFacts.Evidence> facts = new HashMap<>();
    private final String area = "JP-13101";
    private final UUID otherVisit = randomUUID();

    private void login() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new BobbuyAuthenticatedUser(1000L,"agent","agent",Set.of(Role.AGENT)), null,
                List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @BeforeEach void setup() {
        store.seed();
        login();
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Test')")
                .param(profile).update();
        db.sql("insert into bb_geographic_area(code,level,name) values (?,3,'千代田区') on conflict do nothing")
                .param(area).update();
        when(provider.current(eq(1000L),any())).thenAnswer(i -> supplies.get(i.<Line>getArgument(1).orderId()));
        when(delivery.read(eq(1000L),anyLong(),anySet())).thenReturn(facts);
        when(eligibility.lock(eq(1000L),eq(profile),any(),any())).thenReturn(
                Optional.of(new StatementEligibility.Proof(1,false,visit)));
        fees.save(profile,area,new FeeRules.Change(0L,new FeeRules.Rate(FeeRules.Mode.FREIGHT,100L,null)));
        fees.save(profile,null,new FeeRules.Change(0L,new FeeRules.Rate(FeeRules.Mode.FREE,null,null)));
    }

    private List<Ref> purchase(int count, int yen) {
        return purchase(count, yen, null);
    }
    private List<Ref> purchase(int count, int yen, UUID giftAllocation) {
        var trip = store.createTrip(new Trip(null,1000L,"E",LocalDate.now().plusDays(1),TripStatus.PUBLISHED,null));
        var header = new OrderHeader(randomUUID().toString(),1001L,trip.getId());
        header.setMerchantProfileId(profile);
        header.setStatus(OrderStatus.PURCHASED);
        header.setDeliverySnapshot(new OrderDeliverySnapshot(1,"Test",null,"Japan","千代田区","1",null,area));
        header.addLine(new OrderLine("first","First",null,count,400));
        if (giftAllocation != null) header.addLine(new OrderLine("sample","Sample",null,1,0));
        var saved = store.upsertOrder(header);
        long order = saved.getId(), line = saved.getLines().get(0).getId();
        UUID draft = randomUUID(), source = randomUUID();
        db.sql("""
            insert into bb_merchant_multi_draft(id,merchant_id,profile_id,state,content_json,order_id)
            values (?,1000,?,'SUBMITTED','{}',?)
            """).params(draft,profile,order).update();
        var mapping = new HashMap<Long,String>();
        mapping.put(line,source.toString());
        if (giftAllocation != null) mapping.put(saved.getLines().get(1).getId(),randomUUID().toString());
        tx.executeWithoutResult(t -> refs.registerDraft(order,draft,mapping));
        if (giftAllocation != null) {
            long giftLine = saved.getLines().get(1).getId();
            db.sql("""
                insert into bb_draft_order_snapshot(order_id,line_id,draft_id,draft_line_id,product_id,
                  quantity,currency,spec,sale_unit,price_mode,actor_id)
                values (?,?,?,?,'sample',1,'JPY','large','box','PIECE',1000)
                """).params(order,giftLine,draft,UUID.fromString(mapping.get(giftLine))).update();
            markGift(order,giftLine);
            var gift = new Unit(giftAllocation,randomUUID(),1,null,null);
            when(provider.current(eq(1000L),argThat(l -> l != null && l.orderId()==order && l.lineId()==giftLine)))
                    .thenReturn(new Supply(List.of(gift),0,null));
        }
        db.sql("""
            insert into bb_draft_order_snapshot(order_id,line_id,draft_id,draft_line_id,product_id,quantity,
            currency,spec,sale_unit,price_mode,snapshot_rate,quote_ref,actor_id)
            values (?,?,?,?,'first',?,'JPY','large','box','PIECE',?,'B',1000)
            """).params(order,line,draft,source,count,yen).update();
        List<Unit> units = new ArrayList<>();
        for (int i=0;i<count;i++) units.add(new Unit(randomUUID(),randomUUID(),1,null,null));
        supplies.put(order,new Supply(units,0,null));
        facts.put(order,new DeliveryFacts.Evidence(DeliveryFacts.Mode.DELIVERY,List.of(visit,otherVisit)));
        for (int i=0;i<count;i++) {
            var target = prices.prices(order).items().get(i).target();
            prices.revise(randomUUID(),new Edit(target,null,false,"prepare"));
            prices.confirm(randomUUID(),prices.prices(order).items().get(i).target(),"verify");
        }
        return units.stream().map(u -> new Ref(order,u.allocationId())).toList();
    }
    private Payment cash(long value) {
        return new Payment(randomUUID(),Kind.RECEIVE,OfflinePaymentMethod.CASH,value,0L,null,null);
    }
    private Issue quote(List<Ref> items, Payment payment) {
        var input = new Draft(items,Map.of(),null,null,payment);
        return new Issue(profile,input,service.preview(profile,input).token());
    }

    private void markGift(long order,long line) {
        db.sql("insert into bb_draft_order_gift(order_id,line_id,actor_id,reason) values (?,?,1000,'sample')")
                .params(order,line).update();
    }

    @Test void onlyNonGiftSharesCanBeChargedOnMixedOrder() {
        UUID allocation = randomUUID();
        var ordinary = purchase(1,500,allocation);
        var gift = new Ref(ordinary.get(0).orderId(),allocation);
        var mixed = new Draft(List.of(gift,ordinary.get(0)),Map.of(),null,null,cash(500));
        assertThatThrownBy(() -> service.issue(randomUUID(),new Issue(profile,mixed,"unused")))
                .isInstanceOf(Statements.Conflict.class).hasMessage("GIFT_NOT_CHARGEABLE");
        assertThat(service.list(profile)).isEmpty();
        var receipt = service.issue(randomUUID(),quote(ordinary,null));
        var detail = service.detail(profile,receipt.statementId());
        assertThat(detail.snapshot().shares()).hasSize(1);
        assertThat(detail.snapshot().goodsYen()).isEqualTo(500);
        var post = new Post(profile,receipt.statementId(),receipt.balance().version(),cash(detail.outstanding()));
        assertThat(service.post(randomUUID(),post).balance().yen()).isZero();
    }

    @Test void historicalGiftLinkBlocksFurtherCollection() {
        var rows = purchase(1,500);
        var receipt = service.issue(randomUUID(),quote(rows,null));
        var detail = service.detail(profile,receipt.statementId());
        var target = detail.snapshot().shares().get(0).target();
        markGift(target.orderId(),target.lineId());
        var post = new Post(profile,receipt.statementId(),receipt.balance().version(),cash(1));
        assertThatThrownBy(() -> service.post(randomUUID(),post))
                .isInstanceOf(Statements.Conflict.class).hasMessage("GIFT_NOT_CHARGEABLE");
        assertThat(service.detail(profile,receipt.statementId()).payments()).isEmpty();
    }

    @Test void combinedTripsAndPaymentReversal() {
        var all = new ArrayList<>(purchase(3,500));
        all.addAll(purchase(4,500));
        var request = quote(all,cash(1000));
        UUID op = randomUUID();
        var issued = service.issue(op,request);
        assertThat(service.issue(op,request)).isEqualTo(issued);
        assertThat(service.result(op,false)).isEqualTo(issued);
        var id = issued.statementId();
        var detail = service.detail(profile,id);
        assertThat(detail.snapshot().goodsYen()).isEqualTo(3500);
        assertThat(detail.snapshot().freight()).hasSize(1);
        assertThat(detail.snapshot().amounts().total()).isEqualTo(3600);
        assertThat(detail.outstanding()).isEqualTo(2600);
        assertThat(detail.state()).isEqualTo("PARTIAL");
        assertThat(service.list(profile)).containsExactly(id);
        assertThatThrownBy(() -> service.post(randomUUID(),new Post(profile,id,0L,cash(2600))))
                .isInstanceOf(Statements.Conflict.class);
        var rest = new Post(profile,id,1L,cash(2600));
        UUID payOp = randomUUID();
        assertThat(service.post(payOp,rest).balance().yen()).isZero();
        assertThat(service.post(payOp,rest).balance().version()).isEqualTo(2);
        assertThat(service.detail(profile,id).payments()).hasSize(2);
        var original = detail.payments().get(0).ledgerId();
        var refund = new Payment(randomUUID(),Kind.REFUND,OfflinePaymentMethod.CASH,400L,0L,original,"return");
        service.post(randomUUID(),new Post(profile,id,2L,refund));
        assertThatThrownBy(() -> service.post(randomUUID(),new Post(profile,id,3L,refund)))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
        var reverse = new Payment(randomUUID(),Kind.REVERSAL,OfflinePaymentMethod.CASH,600L,0L,original,"void");
        assertThat(service.post(randomUUID(),new Post(profile,id,3L,reverse)).balance().yen()).isEqualTo(-1000);
        assertThatThrownBy(() -> service.post(randomUUID(),new Post(profile,id,4L,reverse)))
                .isInstanceOf(Statements.Conflict.class);
        assertThat(service.detail(profile,id).payments()).hasSize(4);
        assertThatThrownBy(() -> quote(all,null)).isInstanceOf(Statements.Conflict.class);
    }

    @Test void splitVisitExistingLedgerAndStalePreview() {
        var rows = purchase(2,500);
        var row = rows.get(0);
        var order = db.sql("select trip_id,business_id from bb_order_header where id=?").param(row.orderId())
                .query((rs,n) -> new CustomerPaymentLedger(rs.getLong(1),rs.getString(2),1001L,200,
                        "CASH",null,LocalDateTime.now(),"1000")).single();
        ledger.saveAndFlush(order);
        var first = quote(rows.subList(0,1),null);
        fees.save(profile,area,new FeeRules.Change(1L,new FeeRules.Rate(FeeRules.Mode.FREIGHT,100L,null)));
        assertThatThrownBy(() -> service.issue(randomUUID(),first)).isInstanceOf(Statements.Conflict.class);
        var renewed = service.issue(randomUUID(),quote(rows.subList(0,1),null));
        assertThat(renewed.balance().yen()).isEqualTo(-400);
        var next = service.issue(randomUUID(),quote(rows.subList(1,2),
                new Payment(randomUUID(),Kind.RECEIVE,OfflinePaymentMethod.CASH,1000L,100L,null,null)));
        var bill = service.detail(profile,next.statementId());
        assertThat(bill.snapshot().freight()).isEmpty();
        assertThat(bill.snapshot().existing()).isEmpty();
        assertThat(bill.snapshot().amounts().due()).isEqualTo(900);
        assertThat(next.balance().yen()).isZero();
        var historical = service.detail(profile,renewed.statementId());
        assertThat(historical.carriedForward()).isTrue();
        assertThat(historical.outstanding()).isZero();
        assertThat(historical.snapshot().amounts().closing()).isEqualTo(-400);
        assertThatThrownBy(() -> service.post(randomUUID(),new Post(profile,renewed.statementId(),2L,cash(1))))
                .isInstanceOf(Statements.Conflict.class);
    }

    @Test void missingProofAndConcurrentSelection() throws Exception {
        var rows = purchase(1,500);
        var target = rows.get(0);
        when(eligibility.lock(eq(1000L),eq(profile),any(),any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> quote(rows,null)).isInstanceOf(Statements.Conflict.class)
                .hasMessageContaining(target.allocationId().toString());
        when(eligibility.lock(eq(1000L),eq(profile),any(),any())).thenReturn(
                Optional.of(new StatementEligibility.Proof(1,false,visit)));
        facts.clear();
        assertThatThrownBy(() -> quote(rows,null)).isInstanceOf(ApiException.class);
        facts.put(rows.get(0).orderId(),new DeliveryFacts.Evidence(DeliveryFacts.Mode.DELIVERY,List.of(visit)));
        var request = quote(rows,null);
        var pool = Executors.newFixedThreadPool(2);
        var gate = new CyclicBarrier(2);
        Callable<Boolean> run = () -> {
            login();
            try { gate.await(); service.issue(randomUUID(),request); return true; }
            catch (Statements.Conflict expected) { return false; }
            finally { clear(); }
        };
        try {
            var a = pool.submit(run);
            var b = pool.submit(run);
            assertThat(List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
            assertThat(service.list(profile)).hasSize(1);
        } finally { pool.shutdownNow(); }
    }

    @Test void duplicateSourceRollsBackFreezeAndCannotCrossProfiles() {
        var source = cash(600);
        var first = service.issue(randomUUID(),quote(purchase(1,500),source));
        var rows = purchase(1,500);
        var duplicate = quote(rows,source);
        assertThatThrownBy(() -> service.issue(randomUUID(),duplicate))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
        assertThat(service.list(profile)).containsExactly(first.statementId());
        assertThat(prices.prices(rows.get(0).orderId()).items().get(0).billable()).isTrue();
        UUID other = randomUUID();
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Test')")
                .param(other).update();
        assertThatThrownBy(() -> service.preview(other,duplicate.draft()))
                .isInstanceOf(Statements.Conflict.class).hasMessage("WRONG_PROFILE_OR_TRIP");
        assertThatThrownBy(() -> service.detail(other,first.statementId())).isInstanceOf(Statements.Conflict.class);
        assertThat(service.issue(randomUUID(),quote(rows,cash(500))).balance().yen()).isZero();
    }

    @Test void finalPackageAmountsAndPartialPaymentReplay() {
        var rows = new ArrayList<>(purchase(1,1590));
        rows.addAll(purchase(1,2035));
        for (var ref : rows) facts.put(ref.orderId(),new DeliveryFacts.Evidence(DeliveryFacts.Mode.PICKUP,List.of()));
        when(eligibility.lock(eq(1000L),eq(profile),any(),any())).thenReturn(
                Optional.of(new StatementEligibility.Proof(1,true,null)));
        var bill = service.issue(randomUUID(),quote(rows,null));
        assertThat(bill.balance().yen()).isEqualTo(-3625);
        var payment = new Post(profile,bill.statementId(),1L,cash(2000));
        UUID op = randomUUID();
        var partial = service.post(op,payment);
        assertThat(partial.balance().yen()).isEqualTo(-1625);
        assertThat(service.post(op,payment)).isEqualTo(partial);
        var done = service.post(randomUUID(),new Post(profile,bill.statementId(),2L,cash(1625)));
        assertThat(done.balance().yen()).isZero();
        assertThat(service.detail(profile,bill.statementId()).payments()).hasSize(2);
    }
}

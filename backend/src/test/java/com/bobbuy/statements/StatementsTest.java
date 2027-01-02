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
      "/db/migration/V87__draft_pricing.sql", "/db/migration/V88__order_amendment.sql"})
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
    @Autowired ProcurementSummary summary;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper mapper;

    private long attach(Ref ref) {
        long order = ref.orderId();
        long trip = db.sql("select trip_id from bb_order_header where id=?").param(order).query(Long.class).single();
        long line = db.sql("select line_id from bb_draft_order_snapshot where order_id=?").param(order).query(Long.class).single();
        UUID batch=randomUUID(), item=randomUUID(), decision=randomUUID();
        UUID stock=supplies.get(order).units().get(0).stockUnitId();
        db.sql("insert into bb_purchase_batch values (?,1000,?,?,?)")
                .params(batch,trip,OffsetDateTime.parse("2026-12-31T16:00:00Z"),randomUUID()).update();
        db.sql("insert into bb_purchase_line values (?,?,'first','large','box','JPY','PIECE')").params(item,batch).update();
        db.sql("insert into bb_stock_unit values (?,?,1,'PIECE',400,null,1,'ALLOCATED',null)").params(stock,item).update();
        db.sql("""
            insert into bb_purchase_decision(id,merchant_id,operation_id,order_id,line_id,order_revision,revision,shortage)
            values (?,1000,?,?,?,1,1,0)
            """).params(decision,randomUUID(),order,line).update();
        db.sql("insert into bb_purchase_allocation values (?,?,?)").params(ref.allocationId(),decision,stock).update();
        return trip;
    }

    private void confirmShortage(long order, long revision) {
        db.sql("""
            insert into bb_purchase_decision(id,merchant_id,operation_id,order_id,line_id,order_revision,revision,shortage,reason)
            select ?,1000,?,order_id,line_id,1,?,1,'Unavailable' from bb_draft_order_snapshot where order_id=?
            """).params(randomUUID(),randomUUID(),revision,order).update();
    }

    @Autowired com.bobbuy.repository.OrderHeaderRepository headers;

    private void reduceToOne(long order, int allocated, int shortage) {
        db.sql("""
            insert into bb_order_amendment(id,merchant_id,actor_id,operation_id,channel,order_id,line_id,
                before_revision,after_revision,before_qty,after_qty,allocated,shortage,purchase_revision,price_count,reason,recorded_at)
            select ?,1000,1000,?,'MANUAL',order_id,line_id,1,2,quantity,1,?,?,1,0,'reduce',current_timestamp
            from bb_draft_order_snapshot where order_id=?
            """).params(randomUUID(),randomUUID(),allocated,shortage,order).update();
        tx.executeWithoutResult(t -> headers.findById(order).orElseThrow().getLines().get(0).setQuantity(1));
    }

    @org.springframework.test.context.jdbc.SqlMergeMode(org.springframework.test.context.jdbc.SqlMergeMode.MergeMode.MERGE)
    @Sql({"/db/migration/V75__merchant_request_units.sql","/db/migration/V77__merchant_purchase.sql","/db/migration/V82__merchant_receipts.sql",
          "/db/migration/V83__merchant_pick_review.sql","/db/migration/V84__stock_custody.sql"})
    @Test void summaryCandidateEvidence(@Autowired MerchantWorkScope scope,
            @Autowired MerchantPurchases purchases, @Autowired MerchantReceipts receipts,
            @Autowired StatementSummary statements) {
        var ref = purchase(1,500).get(0);
        long trip = attach(ref);
        var stockId = supplies.get(ref.orderId()).units().get(0).stockUnitId();
        long line = headers.findById(ref.orderId()).orElseThrow().getLines().get(0).getId();
        var stock = purchases.allocations(ref.orderId(),line).get(0);
        long revision = db.sql("select max(revision) from bb_merchant_price_revision where allocation_id=?")
                .param(ref.allocationId()).query(Long.class).single();
        var target = new Target(ref.orderId(),line,ref.allocationId(),revision,stock.unit().revision());
        var proof = org.mockito.Mockito.mock(StatementCandidateEvidence.class);
        var reader = new ProcurementSummary(scope,headers,purchases,receipts,db,statements,Optional.of(proof));
        when(proof.verified(1000L,profile,target,stockId)).thenReturn(true,false);
        when(proof.delivered(1000L,profile,stock)).thenReturn(Optional.of(true))
                .thenReturn(Optional.of(false)).thenReturn(Optional.empty());
        tx.executeWithoutResult(status -> {
            assertThat(reader.candidates(profile).rows().get(0).eligible()).isTrue();
            assertThat(reader.candidates(profile).rows().get(0).eligible()).isFalse();
            assertThat(reader.summary(Set.of(trip),profile).lines().get(0).delivered()).isOne();
            assertThat(reader.summary(Set.of(trip),profile).lines().get(0).delivered()).isZero();
            assertThat(reader.summary(Set.of(trip),profile).lines().get(0).delivered()).isNull();
        });
    }

    @org.springframework.test.context.jdbc.SqlMergeMode(org.springframework.test.context.jdbc.SqlMergeMode.MergeMode.MERGE)
    @Sql({"/db/migration/V75__merchant_request_units.sql","/db/migration/V77__merchant_purchase.sql","/db/migration/V82__merchant_receipts.sql",
          "/db/migration/V83__merchant_pick_review.sql","/db/migration/V84__stock_custody.sql"})
    @Test void summaryAmendedQuantity() {
        var ref = purchase(2,500).get(0);
        long trip = attach(ref);
        reduceToOne(ref.orderId(),1,0);
        var bought = summary.summary(Set.of(trip),profile);
        assertThat(bought.quantities().get("box").ordered()).isOne();
        assertThat(bought.lines().get(0).allocated()).containsExactly(ref.allocationId());
        assertThat(bought.lines().get(0).recorded()).isEqualByComparingTo("500");
        assertThat(summary.candidates(profile).rows().get(0).finalYen()).isEqualTo(500);

        long missing = purchase(2,500).get(0).orderId();
        confirmShortage(missing,1);
        reduceToOne(missing,0,1);
        var all = summary.summary(Set.of(),profile);
        assertThat(all.lines().stream().filter(l -> l.orderId()==missing).findFirst().orElseThrow().recorded())
                .isEqualByComparingTo("0");
        assertThat(all.recordings().get(0).pendingLines()).isZero();
    }

    @org.springframework.test.context.jdbc.SqlMergeMode(org.springframework.test.context.jdbc.SqlMergeMode.MergeMode.MERGE)
    @Sql({"/db/migration/V75__merchant_request_units.sql","/db/migration/V77__merchant_purchase.sql","/db/migration/V82__merchant_receipts.sql",
          "/db/migration/V83__merchant_pick_review.sql","/db/migration/V84__stock_custody.sql"})
    @Test void summaryGiftAndUnknownPrice() {
        var ref = purchase(1,500).get(0);
        long trip = attach(ref);
        db.sql("""
            insert into bb_draft_order_gift(order_id,line_id,actor_id,reason)
            select order_id,line_id,1000,'gift' from bb_draft_order_snapshot where order_id=?
            """).param(ref.orderId()).update();
        var gift = summary.summary(Set.of(trip),profile).lines().get(0);
        assertThat(gift.gift()).isTrue();
        assertThat(gift.recorded()).isEqualByComparingTo("0");
        var candidate = summary.candidates(profile).rows().get(0);
        assertThat(candidate.eligible()).isFalse();
        assertThat(candidate.finalYen()).isNull();

        var header = new OrderHeader(randomUUID().toString(),1001L,trip);
        header.setMerchantProfileId(profile);
        header.addLine(new OrderLine("unknown","Unknown",null,1,400));
        long id = store.upsertOrder(header).getId();
        tx.executeWithoutResult(t -> headers.findById(id).orElseThrow().getLines().get(0).setStoredUnitPrice(null));
        var unknown = summary.summary(Set.of(trip),profile).lines().stream()
                .filter(l -> l.orderId()==id).findFirst().orElseThrow();
        assertThat(unknown.gift()).isFalse();
        assertThat(unknown.recorded()).isNull();
    }

    @org.springframework.test.context.jdbc.SqlMergeMode(org.springframework.test.context.jdbc.SqlMergeMode.MergeMode.MERGE)
    @Sql({"/db/migration/V75__merchant_request_units.sql","/db/migration/V77__merchant_purchase.sql","/db/migration/V82__merchant_receipts.sql",
          "/db/migration/V83__merchant_pick_review.sql","/db/migration/V84__stock_custody.sql"})
    @Test void summaryConfirmedShortages() {
        long order = purchase(2,500).get(0).orderId();
        assertThat(summary.summary(Set.of(),profile).lines().get(0).recorded()).isNull();
        confirmShortage(order,1);
        var partial = summary.summary(Set.of(),profile);
        assertThat(partial.lines().get(0).recorded()).isNull();
        assertThat(partial.recordings().get(0).pendingLines()).isOne();
        confirmShortage(order,2);
        var resolved = summary.summary(Set.of(),profile);
        assertThat(resolved.lines().get(0).recorded()).isEqualByComparingTo("0");
        assertThat(resolved.recordings().get(0).known()).isEqualByComparingTo("0");
        assertThat(resolved.recordings().get(0).pendingLines()).isZero();
    }

    @org.springframework.test.context.jdbc.SqlMergeMode(org.springframework.test.context.jdbc.SqlMergeMode.MergeMode.MERGE)
    @Sql({"/db/migration/V75__merchant_request_units.sql","/db/migration/V77__merchant_purchase.sql","/db/migration/V82__merchant_receipts.sql",
          "/db/migration/V83__merchant_pick_review.sql","/db/migration/V84__stock_custody.sql"})
    @Test void summaryMixedShortageRequiresConfirmedPrice() {
        var ref = purchase(2,500).get(0);
        long trip = attach(ref);
        assertThat(summary.summary(Set.of(trip),profile).lines().get(0).recorded()).isNull();
        confirmShortage(ref.orderId(),2);
        var resolved = summary.summary(Set.of(trip),profile);
        assertThat(resolved.recordings().get(0).known()).isEqualByComparingTo("500");
        assertThat(resolved.recordings().get(0).pendingLines()).isZero();
        db.sql("delete from bb_merchant_price_revision where allocation_id=? and state='CONFIRMED'")
                .param(ref.allocationId()).update();
        var estimated = summary.summary(Set.of(trip),profile);
        assertThat(estimated.lines().get(0).recorded()).isNull();
        assertThat(estimated.recordings().get(0).pendingLines()).isOne();
    }

    @org.springframework.test.context.jdbc.SqlMergeMode(org.springframework.test.context.jdbc.SqlMergeMode.MergeMode.MERGE)
    @Sql({"/db/migration/V75__merchant_request_units.sql","/db/migration/V77__merchant_purchase.sql","/db/migration/V82__merchant_receipts.sql",
          "/db/migration/V83__merchant_pick_review.sql","/db/migration/V84__stock_custody.sql"})
    @Test void summaryCandidatesAndUnknownEvidence() {
        var ref = purchase(1,500).get(0);
        long trip = attach(ref);
        var response = new ProcurementSummaryController(summary).candidates(profile);
        var data = mapper.valueToTree(response.getBody()).path("data");
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(data.path("profileId").asText()).isEqualTo(profile.toString());
        assertThat(data.path("merchantId").asLong()).isEqualTo(1000);
        assertThat(data.path("currency").asText()).isEqualTo("JPY");
        var row = data.path("rows").get(0);
        assertThat(row.path("orderId").asLong()).isEqualTo(ref.orderId());
        assertThat(row.path("allocationId").asText()).isEqualTo(ref.allocationId().toString());
        assertThat(row.path("name").asText()).isEqualTo("First");
        assertThat(row.path("purchaseDate").asText()).isEqualTo("2027-01-01");
        assertThat(row.path("finalYen").asLong()).isEqualTo(500);
        assertThat(row.path("eligible").asBoolean(true)).isFalse();
        var one = summary.summary(Set.of(trip),null);
        assertThat(one.storePaid().get(0).known()).isNull();
        assertThat(one.quantities().get("box").bought()).isOne();
        assertThat(one.recordings().get(0).known()).isEqualByComparingTo("500");
        assertThat(one.statements().outstanding()).isNull();
        assertThat(one.statements().ordersWithoutStatement()).containsExactly(ref.orderId());
        assertThatThrownBy(() -> summary.candidates(randomUUID())).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> summary.summary(Set.of(-1L),null)).isInstanceOf(ApiException.class);
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> summary.candidates(profile)).isInstanceOf(ApiException.class);
    }

    @org.springframework.test.context.jdbc.SqlMergeMode(org.springframework.test.context.jdbc.SqlMergeMode.MergeMode.MERGE)
    @Sql({"/db/migration/V75__merchant_request_units.sql","/db/migration/V77__merchant_purchase.sql","/db/migration/V82__merchant_receipts.sql",
          "/db/migration/V83__merchant_pick_review.sql","/db/migration/V84__stock_custody.sql"})
    @Test void summaryCarryAndNet() {
        var first = purchase(1,500);
        var second = purchase(1,500);
        long trip = attach(first.get(0));
        attach(second.get(0));
        var older = service.issue(randomUUID(),quote(first,cash(200)));
        var partial = summary.summary(Set.of(trip),profile).statements();
        assertThat(partial.outstanding()).isEqualTo(400);
        assertThat(partial.unsettled()).containsExactly(older.statementId());
        var newer = service.issue(randomUUID(),quote(second,cash(900)));
        var both = summary.summary(Set.of(),profile).statements();
        assertThat(both.goods()).isEqualTo(1000);
        assertThat(both.fees()).isEqualTo(100);
        assertThat(both.bills().stream().filter(b -> b.statementId().equals(newer.statementId())).findFirst().orElseThrow().debtAdded()).isEqualTo(400);
        assertThat(both.outstanding()).isZero();
        assertThat(both.received()).isEqualTo(1100);
        assertThat(both.bills().stream().flatMap(b -> b.payments().stream())
                .mapToLong(StatementSummary.Payment::netYen).sum()).isEqualTo(both.received());
        assertThat(both.balances()).hasSize(1);
        assertThat(both.unsettled()).isEmpty();
        assertThat(summary.summary(Set.of(trip),null).statements().outstanding()).isZero();
        long ledgerId = service.detail(profile,newer.statementId()).payments().get(0).ledgerId();
        var refund = new Payment(randomUUID(),Kind.REFUND,OfflinePaymentMethod.CASH,50L,0L,ledgerId,"test");
        service.post(randomUUID(),new Post(profile,newer.statementId(),newer.balance().version(),refund));
        var corrected = summary.summary(Set.of(),profile).statements();
        assertThat(corrected.received()).isEqualTo(1050);
        assertThat(corrected.debt()).isEqualTo(-50);
        assertThat(corrected.outstanding()).isEqualTo(50);
    }

    @org.springframework.test.context.jdbc.SqlMergeMode(org.springframework.test.context.jdbc.SqlMergeMode.MergeMode.MERGE)
    @Sql({"/db/migration/V75__merchant_request_units.sql","/db/migration/V77__merchant_purchase.sql","/db/migration/V82__merchant_receipts.sql",
          "/db/migration/V83__merchant_pick_review.sql","/db/migration/V84__stock_custody.sql"})
    @Test void summaryCrossTripDoesNotAssignWholePayment() {
        var all = new ArrayList<>(purchase(1,500));
        all.addAll(purchase(1,500));
        long left = attach(all.get(0)), right = attach(all.get(1));
        service.issue(randomUUID(),quote(all,cash(1000)));
        var part = summary.summary(Set.of(left),null).statements();
        assertThat(part.goods()).isEqualTo(500);
        assertThat(part.received()).isNull();
        assertThat(part.fees()).isNull();
        var combined = summary.summary(Set.of(left,right),null).statements();
        assertThat(combined.goods()).isEqualTo(1000);
        assertThat(combined.received()).isEqualTo(1000);
        assertThat(combined.outstanding()).isEqualTo(100);
    }
    @org.springframework.test.context.jdbc.SqlMergeMode(org.springframework.test.context.jdbc.SqlMergeMode.MergeMode.MERGE)
    @Sql({"/db/migration/V75__merchant_request_units.sql","/db/migration/V77__merchant_purchase.sql","/db/migration/V82__merchant_receipts.sql",
          "/db/migration/V83__merchant_pick_review.sql","/db/migration/V84__stock_custody.sql"})
    @Test void summaryTicketAndPending() throws Exception {
        var ref = purchase(1,500).get(0);
        long trip = attach(ref);
        var stock = supplies.get(ref.orderId()).units().get(0).stockUnitId();
        var item = db.sql("select purchase_line_id from bb_stock_unit where id=?").param(stock).query(UUID.class).single();
        UUID ticket=randomUUID(), line=randomUUID();
        var net = java.math.BigDecimal.valueOf(380);
        var discount = java.math.BigDecimal.valueOf(20);
        var share = new MerchantReceipts.Share(item,new MerchantPurchases.Selection(stock,1),net,discount);
        var review = new MerchantReceipts.Review(ticket,0,List.of(
            new MerchantReceipts.Line(line,"test",null,1,null,net.add(discount),discount,false,List.of(share)),
            new MerchantReceipts.Line(randomUUID(),"private",null,1,null,discount,java.math.BigDecimal.ZERO,true,List.of())
        ),Set.of());
        db.sql("""
            insert into bb_shop_receipt(id,merchant_id,trip_id,image_digest,image_base64,file_name,currency,paid,revision)
            values (?,1000,?,?,'test','test','JPY',400,1)
            """).params(ticket,trip,ticket.toString()).update();
        db.sql("insert into bb_shop_review(receipt_id,revision,operation_id,actor_id,snapshot) values (?,1,?,1000,?)")
            .params(ticket,randomUUID(),mapper.writeValueAsString(review)).update();
        db.sql("insert into bb_shop_line values (?,?)").params(ticket,line).update();
        db.sql("insert into bb_shop_share values (?,?,?,?,1,380,20)").params(stock,item,ticket,line).update();
        db.sql("""
            insert into bb_request_unit(id,merchant_id,profile_id,product_id,sale_unit,evidence,ordinal_no)
            values (?,1000,?,'other','box','test',1)
            """).params(randomUUID(),profile).update();
        var all = summary.summary(Set.of(trip),null);
        assertThat(all.tickets().get(0).personal()).isEqualByComparingTo("20");
        assertThat(all.storePaid().get(0).known()).isEqualByComparingTo("400");
        var customer = summary.summary(Set.of(),profile);
        assertThat(customer.storePaid().get(0).known()).isEqualByComparingTo("380");
        assertThat(customer.pendingRequests()).hasSize(1);
        assertThat(customer.quantities().get("box").delivered()).isNull();
        assertThat(customer.statements().unbilledAllocations()).containsExactly(ref.allocationId());
        assertThat(customer.tickets()).isEmpty();
    }
}

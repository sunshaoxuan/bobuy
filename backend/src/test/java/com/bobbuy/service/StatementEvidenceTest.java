package com.bobbuy.service;

import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;

import com.bobbuy.fees.FeeRules;
import com.bobbuy.model.*;
import com.bobbuy.security.BobbuyAuthenticatedUser;
import com.bobbuy.selfdelivery.DeliveryLedger;
import com.bobbuy.service.MerchantPriceRevisions.*;
import com.bobbuy.service.MerchantPurchases.Stock;
import com.bobbuy.statements.*;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:e_eligibility;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@org.springframework.test.context.jdbc.SqlConfig(commentPrefixes={"--","SET LOCAL lock_timeout ="})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V77__merchant_purchase.sql", "/db/migration/V78__merchant_fee_rules.sql",
      "/db/migration/V79__merchant_price_revision.sql", "/db/migration/V82__merchant_receipts.sql",
      "/db/migration/V83__merchant_pick_review.sql", "/db/migration/V85__merchant_trip_admission.sql",
      "/db/migration/V86__customer_statements.sql", "/db/migration/V87__draft_pricing.sql",
      "/db/migration/V88__order_amendment.sql",
      "/db/migration/V89__merchant_self_delivery.sql"})
class StatementEvidenceTest {
    @Autowired Statements statements;
    @Autowired TripAdmission admission;
    @Autowired StatementCandidateEvidence candidates;
    @Autowired MerchantPriceRevisions prices;
    @Autowired BobbuyStore store;
    @Autowired OrderLineReferences refs;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient db;
    @Autowired FeeRules fees;
    @Autowired MerchantPurchases purchases;
    @Autowired MerchantReceipts receipts;
    @Autowired DeliveryLedger ledger;
    @Autowired ObjectMapper json;
    @MockBean TripAdmission.SyntheticPermit permit;
    @MockBean MerchantReceipts.Admission receiptAdmission;

    private final UUID profile = randomUUID(), visit = randomUUID();
    private final OrderDeliverySnapshot address = new OrderDeliverySnapshot(1,"Test",null,"Japan","千代田区","1",null,"JP-13101");
    private long trip, order, line;
    private List<Stock> stocks;

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @BeforeEach void setup() {
        store.seed();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new BobbuyAuthenticatedUser(1000L,"agent","agent",Set.of(Role.AGENT)),null,
                List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Test')").param(profile).update();
        db.sql("insert into bb_geographic_area(code,level,name) values ('JP-13101',3,'千代田区') on conflict do nothing").update();
        prepareTrip();
        fees.save(profile,"JP-13101",new FeeRules.Change(0L,new FeeRules.Rate(FeeRules.Mode.FREIGHT,100L,null)));
        fees.save(profile,null,new FeeRules.Change(0L,new FeeRules.Rate(FeeRules.Mode.FREE,null,null)));
    }

    private void prepareTrip() {
        trip = store.createTrip(new Trip(null,1000L,"E",LocalDate.now().plusDays(1),TripStatus.PUBLISHED,null)).getId();
        when(permit.includes(1000,trip)).thenReturn(true);
        when(receiptAdmission.allowed(1000,trip)).thenReturn(true);
        admission.activate(trip);
        var header = new OrderHeader(randomUUID().toString(),1001L,trip);
        header.setMerchantProfileId(profile);
        header.setStatus(OrderStatus.CONFIRMED);
        header.setDeliverySnapshot(address);
        header.addLine(new OrderLine("sku","Product",null,2,500));
        var saved = tx.execute(t -> store.insertDraftOrder(header));
        order = saved.getId();
        line = saved.getLines().get(0).getId();
        UUID draft = randomUUID(), source = randomUUID(), batch = randomUUID(), buy = randomUUID(), decision = randomUUID();
        db.sql("""
            insert into bb_merchant_multi_draft(id,merchant_id,profile_id,trip_id,state,content_json,order_id)
            values (?,1000,?,?,'SUBMITTED','{}',?)
            """).params(draft,profile,trip,order).update();
        tx.executeWithoutResult(t -> refs.registerDraft(order,draft,Map.of(line,source.toString())));
        db.sql("""
            insert into bb_draft_order_snapshot(order_id,line_id,draft_id,draft_line_id,product_id,quantity,
            currency,spec,sale_unit,price_mode,snapshot_rate,quote_ref,actor_id)
            values (?,?,?,?,'sku',2,'JPY','large','box','PIECE',500,'B',1000)
            """).params(order,line,draft,source).update();
        db.sql("insert into bb_purchase_batch values(?,1000,?,current_timestamp,?)").params(batch,trip,randomUUID()).update();
        db.sql("insert into bb_purchase_line values(?,?,'sku','large','box','JPY','PIECE')").params(buy,batch).update();
        db.sql("""
            insert into bb_purchase_decision(id,merchant_id,operation_id,order_id,line_id,order_revision,revision,shortage)
            values(?,1000,?,?,?,?,1,0)
            """).params(decision,randomUUID(),order,line,saved.getOrderRevision()).update();
        for (int i=1;i<=2;i++) {
            UUID stock = randomUUID(), allocation = randomUUID();
            db.sql("insert into bb_stock_unit values(?,?,?,'PIECE',400,null,2,'ALLOCATED')").params(stock,buy,i).update();
            db.sql("insert into bb_purchase_allocation values(?,?,?)").params(allocation,decision,stock).update();
            db.sql("""
                insert into bb_pick_review(merchant_id,allocation_id,revision,operation_id,trip_id,profile_id,order_id,
                    line_id,order_revision,decision_revision,stock_unit_id,stock_revision,picked)
                values(1000,?,1,?,?,?,?,?,?,1,?,2,true)
                """).params(allocation,randomUUID(),trip,profile,order,line,saved.getOrderRevision(),stock).update();
        }
        stocks = purchases.allocations(order,line);
        for (var stock : stocks) {
            var ticket = new MerchantReceipts.Ticket(trip,null,null,null,"JPY",BigDecimal.valueOf(400));
            String image = Base64.getEncoder().encodeToString(randomUUID().toString().getBytes());
            UUID id = receipts.upload(randomUUID(),new MerchantReceipts.Upload(ticket,"test",image)).receiptId();
            var share = new MerchantReceipts.Share(buy,stock.unit(),BigDecimal.valueOf(400),BigDecimal.ZERO);
            UUID row = randomUUID();
            var receiptLine = new MerchantReceipts.Line(row,"Product",stock.item(),1,null,share.net(),BigDecimal.ZERO,
                    false,List.of(share));
            receipts.confirm(randomUUID(),new MerchantReceipts.Review(id,0,List.of(receiptLine),Set.of()));
        }
        for (int i=0;i<2;i++) {
            var current = prices.prices(order).items().get(i);
            prices.revise(randomUUID(),new Edit(current.target(),BigDecimal.valueOf(500),false,"price"));
            prices.confirm(randomUUID(),prices.prices(order).items().get(i).target(),"confirm");
        }
    }

    @Test void candidateReadDoesNotLockTrip() throws Exception {
        var a = stocks.get(0);
        handoff(a,true);
        db.sql("set query_statistics true").update();
        try {
            assertThat(eligible(a)).isTrue();
            when(permit.includes(1000,trip)).thenReturn(false);
            assertThat(eligible(a)).isFalse();
            var queries = db.sql("""
                select sql_statement from information_schema.query_statistics
                where lower(sql_statement) like '%from bb_trip %'
                """).query(String.class).list();
            assertThat(queries).isNotEmpty().noneMatch(q -> q.toLowerCase(Locale.ROOT).contains("for update"));
        } finally {
            db.sql("set query_statistics false").update();
        }
    }

    private StatementPayments.Payment receive() {
        return new StatementPayments.Payment(randomUUID(),StatementPayments.Kind.RECEIVE,
                OfflinePaymentMethod.CASH,100L,0L,null,null);
    }

    @Test void stoppedTripsBlockNewCollectionOnly() throws Exception {
        long first = trip;
        handoff(stocks.get(0),true);
        var one = draft(stocks.get(0)).items().get(0);
        prepareTrip();
        handoff(stocks.get(0),true);
        var two = draft(stocks.get(0)).items().get(0);
        var combined = new Statements.Draft(List.of(two,one),Map.of(),null,null,null);
        var issue = new Statements.Issue(profile,combined,statements.preview(profile,combined).token());
        var bill = statements.issue(randomUUID(),issue);
        var id = bill.statementId();
        var payment = new Statements.Post(profile,id,1L,receive());
        var op = randomUUID();
        var paid = statements.post(op,payment);
        var next = new Statements.Post(profile,id,2L,receive());
        when(permit.includes(1000,trip)).thenReturn(false);
        assertThatThrownBy(() -> statements.post(randomUUID(),next))
                .isInstanceOf(com.bobbuy.api.response.ApiException.class).hasMessage("error.order.versioned_pricing");
        when(permit.includes(1000,trip)).thenReturn(true);
        admission.stop(first);
        assertThatThrownBy(() -> statements.post(randomUUID(),next))
                .isInstanceOf(com.bobbuy.api.response.ApiException.class).hasMessage("error.order.versioned_pricing");
        assertThat(statements.post(op,payment)).isEqualTo(paid);
        assertThat(statements.result(op,true)).isEqualTo(paid);
        var detail = statements.detail(profile,id);
        assertThat(detail.current()).isEqualTo(paid.balance());
        assertThat(detail.payments()).hasSize(1);
        var undo = new StatementPayments.Payment(randomUUID(),StatementPayments.Kind.REVERSAL,
                OfflinePaymentMethod.CASH,100L,0L,detail.payments().get(0).ledgerId(),"correction");
        statements.post(randomUUID(),new Statements.Post(profile,id,2L,undo));
        assertThat(statements.detail(profile,id).received()).isZero();
    }

    private void handoff(Stock s, boolean pickup) throws Exception {
        db.sql("""
            insert into bb_delivery_attempt(merchant_id,operation_id,actor_id,trip_id,profile_id,order_id,line_id,
                allocation_id,stock_id,stock_revision,review_revision,attempt,outcome,reason,address_json)
            values(1000,?,1000,?,?,?,?,?,?,2,1,1,'FAILED','absent',?)
            """).params(randomUUID(),trip,profile,order,line,s.allocationId(),s.unit().stockUnitId(),json.writeValueAsString(address)).update();
        assertThat(eligible(s)).isFalse();
        db.sql("""
            insert into bb_delivery_attempt(merchant_id,operation_id,actor_id,trip_id,profile_id,order_id,line_id,
                allocation_id,stock_id,stock_revision,review_revision,attempt,outcome,visit_id,address_json)
            values(1000,?,1000,?,?,?,?,?,?,2,1,2,?,?,?)
            """).params(randomUUID(),trip,profile,order,line,s.allocationId(),s.unit().stockUnitId(),
                    pickup?"PICKUP":"DELIVERED",pickup?null:visit,json.writeValueAsString(address)).update();
        db.sql("insert into bb_delivery_final values(1000,?,2,?)").params(s.allocationId(),s.unit().stockUnitId()).update();
    }

    private Target candidate(Stock s) { return new Target(order,line,s.allocationId(),2,2); }
    private boolean eligible(Stock s) { return candidates.verified(1000,profile,candidate(s),s.unit().stockUnitId()); }
    private Statements.Draft draft(Stock s) {
        return new Statements.Draft(List.of(new Statements.Ref(order,s.allocationId())),Map.of(),null,null,null);
    }

    @Test void incrementalAllocationKeepsEarlierPick() throws Exception {
        var a = stocks.get(0);
        var b = stocks.get(1);
        var second = randomUUID();
        db.sql("""
            insert into bb_purchase_decision(id,merchant_id,operation_id,order_id,line_id,order_revision,revision,shortage)
            select ?,merchant_id,?,order_id,line_id,order_revision,2,0 from bb_purchase_decision
            where order_id=? and line_id=? and revision=1
            """).params(second,randomUUID(),order,line).update();
        db.sql("update bb_purchase_allocation set decision_id=? where id=?").params(second,b.allocationId()).update();
        handoff(a,false);
        handoff(b,false);
        assertThat(eligible(a)).isTrue();
        assertThat(statements.preview(profile,draft(a)).snapshot().amounts().total()).isEqualTo(600);
        // B's synthetic review predates its own allocation.
        assertThat(eligible(b)).isFalse();
        assertThatThrownBy(() -> statements.preview(profile,draft(b))).isInstanceOf(Statements.Conflict.class);
        // A could also have been reviewed after B was allocated.
        db.sql("update bb_pick_review set decision_revision=2 where allocation_id=?").param(a.allocationId()).update();
        assertThat(eligible(a)).isTrue();
        db.sql("update bb_pick_review set decision_revision=3 where allocation_id=?").param(a.allocationId()).update();
        assertThat(eligible(a)).isFalse();
    }

    @Test void summaryCandidateBeforeAndAfterIssue(@Autowired ProcurementSummary summary) throws Exception {
        var a = stocks.get(0);
        var b = stocks.get(1);
        handoff(a,false);
        handoff(b,false);
        assertThat(summary.candidates(profile).rows())
                .extracting(ProcurementSummary.Candidate::allocationId, ProcurementSummary.Candidate::eligible)
                .containsExactlyInAnyOrder(tuple(a.allocationId(),true), tuple(b.allocationId(),true));

        var preview = statements.preview(profile,draft(a));
        statements.issue(randomUUID(),new Statements.Issue(profile,draft(a),preview.token()));

        assertThat(summary.candidates(profile).rows())
                .extracting(ProcurementSummary.Candidate::allocationId, ProcurementSummary.Candidate::eligible)
                .containsExactlyInAnyOrder(tuple(a.allocationId(),false), tuple(b.allocationId(),true));
    }

    @Test void frozenDeliveryStillBillsExactlyOnce() throws Exception {
        var a = stocks.get(0);
        var b = stocks.get(1);
        handoff(a,false);
        handoff(b,false);
        assertThat(ledger.frozen(a.unit().stockUnitId())).isTrue();
        assertThat(eligible(a)).isTrue();
        var billedTarget = new Target(order,line,a.allocationId(),2,5);
        assertThat(candidates.verified(1000,profile,billedTarget,a.unit().stockUnitId())).isFalse();
        var preview = statements.preview(profile,draft(a));
        assertThat(preview.snapshot().shares().get(0).target()).isEqualTo(billedTarget);
        assertThat(preview.snapshot().shares().get(0).proof().revision()).isEqualTo(2);
        assertThat(preview.snapshot().shares().get(0).proof().visitId()).isEqualTo(visit);
        assertThat(preview.snapshot().amounts().total()).isEqualTo(600);
        var issue = new Statements.Issue(profile,draft(a),preview.token());
        UUID op = randomUUID();
        var receipt = statements.issue(op,issue);
        assertThat(statements.issue(op,issue)).isEqualTo(receipt);
        assertThat(eligible(a)).isFalse();
        assertThat(candidates.delivered(1000,profile,a)).contains(true);
        assertThatThrownBy(() -> statements.preview(profile,draft(a))).isInstanceOf(Statements.Conflict.class);
        assertThat(eligible(b)).isTrue();
        assertThat(statements.preview(profile,draft(b)).snapshot().freight()).isEmpty();
    }

    @Test void pickupScopeAndAdmission() throws Exception {
        var a = stocks.get(0);
        assertThat(eligible(a)).isFalse();
        assertThat(candidates.delivered(1000,profile,a)).contains(false);
        handoff(a,true);
        assertThat(statements.preview(profile,draft(a)).snapshot().freight()).isEmpty();
        assertThat(eligible(a)).isTrue();
        assertThat(candidates.verified(1000,randomUUID(),candidate(a),a.unit().stockUnitId())).isFalse();
        assertThat(candidates.verified(2000,profile,candidate(a),a.unit().stockUnitId())).isFalse();
        assertThat(candidates.verified(1000,profile,new Target(order,line,a.allocationId(),1,2),a.unit().stockUnitId())).isFalse();
        when(permit.includes(1000,trip)).thenReturn(false);
        assertThat(eligible(a)).isFalse();
        when(permit.includes(1000,trip)).thenReturn(true);
        admission.stop(trip);
        assertThat(eligible(a)).isFalse();
        assertThatThrownBy(() -> statements.preview(profile,draft(a))).isInstanceOf(com.bobbuy.api.response.ApiException.class)
                .hasMessage("error.order.versioned_pricing");
    }

    @Test void discrepancyAndStalePickOnlyBlockAffectedPiece() throws Exception {
        var a = stocks.get(0);
        var b = stocks.get(1);
        handoff(a,false);
        handoff(b,false);
        UUID ticket = receipts.verified(a.unit().stockUnitId()).orElseThrow().receiptId();
        db.sql("update bb_shop_receipt set paid=401 where id=?").param(ticket).update();
        assertThat(eligible(a)).isFalse();
        assertThatThrownBy(() -> statements.preview(profile,draft(a))).isInstanceOf(Statements.Conflict.class);
        db.sql("update bb_pick_review set picked=false where allocation_id=?").param(a.allocationId()).update();
        db.sql("update bb_shop_receipt set paid=400 where id=?").param(ticket).update();
        assertThat(eligible(a)).isFalse();
        assertThat(eligible(b)).isTrue();
        assertThat(statements.preview(profile,draft(b)).snapshot().amounts().total()).isEqualTo(600);
    }
}

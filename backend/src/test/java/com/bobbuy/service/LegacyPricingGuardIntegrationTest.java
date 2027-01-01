package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;

import com.bobbuy.api.*;
import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.repository.OrderHeaderRepository;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(classes=BobbuyApplication.class, properties={"bobbuy.seed.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:c3_guard;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql"})
class LegacyPricingGuardIntegrationTest {
    @Autowired BobbuyStore store;
    @Autowired OrderHeaderRepository orders;
    @Autowired OrderWriteCoordinator writers;
    @Autowired OrderLineReferences refs;
    @Autowired OrderReassignment moves;
    @Autowired TripCustomers customers;
    @Autowired MerchantTripCancellation cancellations;
    @Autowired ProcurementHudService hud;
    @Autowired TripWorkflowService workflow;
    @Autowired JdbcClient db;
    @Autowired TransactionTemplate tx;
    final UUID draft = UUID.randomUUID();
    final UUID profile = UUID.randomUUID();
    final String sku = UUID.randomUUID().toString();
    Long trip, id, line;
    OrderHeader old, current;

    OrderHeader create(String product) {
        var order = new OrderHeader(UUID.randomUUID().toString(), 1001L, trip);
        order.addLine(new OrderLine(product,"Item",null,2,10));
        return store.upsertOrder(order);
    }

    @BeforeEach void setup() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "agent-1000",null,List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
        trip = store.createTrip(new Trip(null,1000L,"C3",LocalDate.now().plusDays(1),TripStatus.PUBLISHED,null)).getId();
        old = create("legacy");
        current = create(sku);
        id = current.getId();
        line = current.getLines().get(0).getId();
        UUID source = UUID.randomUUID();
        tx.executeWithoutResult(t -> refs.registerDraft(id,draft,Map.of(line,source.toString())));
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'C3')").param(profile).update();
        db.sql("""
                insert into bb_merchant_multi_draft(id,merchant_id,profile_id,trip_id,content_json,state,order_id)
                values (?,1000,?,?,'{}','SUBMITTED',?)
                """).params(draft,profile,trip,id).update();
        db.sql("""
                insert into bb_draft_order_snapshot(order_id,line_id,draft_id,draft_line_id,product_id,quantity,
                    currency,spec,sale_unit,price_mode,actor_id) values (?,?,?,?,?,2,'JPY','large','box','PIECE',1000)
                """).params(id,line,draft,source,sku).update();
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    void blocked(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(ApiException.class).hasMessage("error.order.versioned_pricing");
    }

    @Test
    @Sql(value="/db/migration/V79__merchant_price_revision.sql", executionPhase=Sql.ExecutionPhase.BEFORE_TEST_METHOD)
    @org.springframework.test.context.jdbc.SqlMergeMode(org.springframework.test.context.jdbc.SqlMergeMode.MergeMode.MERGE)
    void pendingRevisionWithoutTripConversionStillBlocksLegacyPayment() {
        db.sql("""
                insert into bb_merchant_price_revision(order_id,line_id,allocation_id,revision,merchant_id,
                    operation_id,actor_id,action,reason,currency,minor_digits,state,evidence_json)
                values (?,?,?,1,1000,?,1000,'REFRESH','fixture','JPY',0,'PENDING','{}')
                """).params(id,line,UUID.randomUUID(),UUID.randomUUID()).update();
        store.updateOrderStatus(id,OrderStatus.CONFIRMED);
        var payment = new CustomerPaymentRecordRequest();
        payment.setBusinessId(current.getBusinessId());
        payment.setAmount(20);
        payment.setPaymentMethod("CASH");
        blocked(() -> hud.recordOfflinePayment(trip,payment,null));
        blocked(() -> hud.finalizeTripSettlement(trip));
    }

    @Test void replacementMergeSplitAndQuantityCannotChangeStoredOrder() {
        current.setPaymentStatus(PaymentStatus.PAID);
        current.getLines().get(0).setUnitPrice(1);
        current.getLines().get(0).setQuantity(5);
        blocked(() -> store.updateOrder(id,current));
        blocked(() -> store.upsertOrder(current));
        blocked(() -> store.quickOrder(trip,new OrderPlacementRequest(store.listProducts().get(0).getId(),1,current.getBusinessId())));
        blocked(() -> customers.change(trip,id,new TripCustomers.Change(null,1001L,current.getOrderRevision(),line,4,null,null)));
        blocked(() -> moves.move(id,null,List.of(new OrderReassignment.LineMove(line,1)),false));
        blocked(() -> moves.move(id,null,List.of(),true));
        blocked(() -> store.deleteOrder(id));
        blocked(() -> cancellations.cancel(trip,"test",MerchantTripCancellation.Action.CANCEL_ELIGIBLE));
        var saved = orders.findById(id).orElseThrow();
        assertThat(saved.getTotalAmount()).isEqualTo(20);
        assertThat(saved.getPaymentStatus()).isEqualTo(PaymentStatus.UNPAID);
        assertThat(saved.getLines().get(0).getQuantity()).isEqualTo(2);
        assertThat(saved.getTripId()).isEqualTo(trip);
    }

    @Test void confirmationAllowedButLaterBulkTransitionRollsBack() {
        blocked(() -> hud.reconcileInventory(sku,1));
        blocked(() -> hud.manualReconcile(trip,sku,old.getBusinessId(),current.getBusinessId(),1));
        assertThat(store.bulkUpdateOrderStatus(trip,OrderStatus.CONFIRMED)).hasSize(2);
        blocked(() -> store.bulkUpdateOrderStatus(trip,OrderStatus.PURCHASED));
        assertThat(orders.findByTripId(trip)).allMatch(o -> o.getStatus()==OrderStatus.CONFIRMED);
        assertThat(store.updateOrderStatus(old.getId(),OrderStatus.PURCHASED).getStatus()).isEqualTo(OrderStatus.PURCHASED);
        blocked(() -> store.updateOrderStatus(id,OrderStatus.CANCELLED));
        var pick = new PickingChecklistUpdateRequest();
        pick.setSkuId(sku);
        blocked(() -> hud.updatePickingChecklistItem(trip,current.getBusinessId(),pick));
    }

    @Test void billingPaymentPayoutAndFreezeCannotUseLegacyTotals() {
        store.updateOrderStatus(id,OrderStatus.CONFIRMED);
        var payment = new CustomerPaymentRecordRequest();
        payment.setBusinessId(current.getBusinessId());
        payment.setAmount(20);
        payment.setPaymentMethod("CASH");
        blocked(() -> hud.recordOfflinePayment(trip,payment,null));
        var confirmation = new LedgerConfirmationRequest();
        confirmation.setAction("RECEIPT");
        blocked(() -> hud.confirmCustomerLedger(trip,current.getBusinessId(),confirmation,
                SecurityContextHolder.getContext().getAuthentication()));
        assertThat(db.sql("select count(*) from bb_customer_payment_ledger where trip_id=?")
                .param(trip).query(Integer.class).single()).isZero();
        db.sql("update bb_order_header set status='DELIVERED' where trip_id=?").param(trip).update();
        blocked(() -> store.updateOrderStatus(id,OrderStatus.SETTLED));
        blocked(() -> workflow.refresh(trip));
        db.sql("update bb_trip set status='COMPLETED' where id=?").param(trip).update();
        blocked(() -> hud.updateProfitSharingConfig(trip,new ProfitSharingConfigRequest()));
        blocked(() -> hud.finalizeTripSettlement(trip));
        assertThat(store.getTrip(trip).orElseThrow().getStatus()).isEqualTo(TripStatus.COMPLETED);
    }

    @Autowired CustomerOrderAmendmentService amendments;

    @Test void submittedDraftBlocksCustomerAmendmentEvenWithoutSnapshot() {
        db.sql("delete from bb_draft_order_snapshot where order_id=?").param(id).update();
        var customer = new UsernamePasswordAuthenticationToken("1001",null,
                List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
        SecurityContextHolder.getContext().setAuthentication(customer);
        var request = new CustomerOrderAmendmentRequest(UUID.randomUUID().toString(),"0".repeat(64),
                List.of(new CustomerOrderAmendmentRequest.Line(sku,3)),null);
        blocked(() -> amendments.amend(customer,id,request));
        assertThat(orders.findById(id).orElseThrow().getOrderRevision()).isEqualTo(current.getOrderRevision());
    }

    @Test void snapshotProtectsUnassignedAndSplitOriginsWithoutDraftBacklink() {
        db.sql("update bb_merchant_multi_draft set state='DRAFT',order_id=null where id=?").param(draft).update();
        db.sql("update bb_order_header set trip_id=null where id=?").param(id).update();
        db.sql("""
                insert into bb_order_line_ref(order_id,line_id,merchant_id,origin_order_id,origin_line_id,inactive)
                values (?,?,1000,?,?,false)
                """).params(old.getId(),old.getLines().get(0).getId(),id,line).update();
        blocked(() -> tx.executeWithoutResult(t -> writers.requireLegacyOrder(writers.existing(id))));
        blocked(() -> store.deleteOrder(old.getId()));
    }
}

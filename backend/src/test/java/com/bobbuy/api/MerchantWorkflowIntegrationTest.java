package com.bobbuy.api;

import com.bobbuy.model.*;
import com.bobbuy.security.RoleInjectionFilter;
import com.bobbuy.service.BobbuyStore;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:merchant_workflow;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@Sql(scripts={"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
    "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql", "/db/migration/V94__legacy_order_draft_content.sql"})
class MerchantWorkflowIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired BobbuyStore store;
    @Autowired org.springframework.jdbc.core.simple.JdbcClient db;
    @Autowired com.bobbuy.repository.UserRepository users;
    @Autowired com.bobbuy.repository.MerchantCustomerRepository relations;
    @Autowired com.bobbuy.repository.CustomerPaymentLedgerRepository payments;
    @Autowired com.bobbuy.repository.OrderReassignmentLogRepository history;
    @Autowired com.bobbuy.repository.OrderHeaderRepository headers;

    @BeforeEach void seed() {
        db.sql("delete from bb_merchant_order_draft").update();
        db.sql("delete from bb_trip_customer").update();
        db.sql("delete from bb_merchant_customer_profile").update();
        store.seed();
    }

    @Test void cancellationPreservesCommitmentsAndBlocksOrdinaryWrites() throws Exception {
        Trip source=trip("Original");
        Trip target=trip("Replacement");
        OrderHeader fresh=order(source,"workflow-new",OrderStatus.NEW);
        OrderHeader bought=order(source,"workflow-purchased",OrderStatus.PURCHASED);
        OrderHeader settled=order(source,"workflow-settled",OrderStatus.SETTLED);
        String endpoint="/api/merchant/trip-cancellations/"+source.getId();
        mvc.perform(auth(get(endpoint),"CUSTOMER","1001")).andExpect(status().isForbidden());
        mvc.perform(auth(get(endpoint),"AGENT","1002")).andExpect(status().isForbidden());
        mvc.perform(merchant(post(endpoint)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Synthetic closure\",\"action\":\"CANCEL_ELIGIBLE\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CANCELLED"))
            .andExpect(jsonPath("$.data.cancelledBy").value(1000));
        assertThat(store.getOrder(fresh.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.CANCELLED);
        mvc.perform(merchant(delete("/api/trips/"+source.getId()))).andExpect(status().isBadRequest());
        assertThat(store.getOrder(bought.getId()).orElseThrow().isHeld()).isTrue();
        assertThat(store.getOrder(bought.getId()).orElseThrow().getTotalAmount()).isEqualTo(10);
        assertThat(store.getOrder(settled.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.SETTLED);
        assertThat(store.getTrip(source.getId()).orElseThrow().bookableOn(LocalDate.now())).isFalse();
        assertThat(store.getTrip(target.getId()).orElseThrow().bookableOn(LocalDate.now())).isTrue();
        mvc.perform(merchant(post(endpoint)).contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Retry\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.reason").value("Synthetic closure"));
        mvc.perform(merchant(patch("/api/orders/"+bought.getId()+"/status")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"DELIVERED\"}")).andExpect(status().isBadRequest());
        mvc.perform(merchant(post(endpoint+"/orders/"+bought.getId())).contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetTripId\":"+target.getId()+"}")).andExpect(status().isOk());
        OrderHeader moved=store.getOrder(bought.getId()).orElseThrow();
        assertThat(moved.getTripId()).isEqualTo(target.getId());
        assertThat(moved.isHeld()).isFalse();
        assertThat(moved.getStatus()).isEqualTo(OrderStatus.PURCHASED);
    }

    @Test void merchantCanMoveOrSplitAPaidOrderWithoutChangingPrices() throws Exception {
        Trip source=trip("Paid source");
        Trip target=trip("Paid target");
        Trip closed=store.createTrip(new Trip(null,1000L,"Closed",LocalDate.now().minusDays(1),TripStatus.PUBLISHED,null));
        OrderHeader paid=new OrderHeader("workflow-paid",1001L,source.getId());
        paid.setStatus(OrderStatus.CONFIRMED);
        paid.setPaymentStatus(PaymentStatus.PAID);
        paid.addLine(new OrderLine("synthetic","Synthetic",null,1,10));
        paid=store.upsertOrder(paid);
        payments.saveAndFlush(new CustomerPaymentLedger(source.getId(),paid.getBusinessId(),1001L,10,"CASH","synthetic",
            java.time.LocalDateTime.now(),"1000"));
        String move="/api/merchant/orders/"+paid.getId()+"/reassignment";
        mvc.perform(auth(post(move),"CUSTOMER","1001").contentType(MediaType.APPLICATION_JSON).content("{\"targetTripId\":"+target.getId()+"}"))
            .andExpect(status().isForbidden());
        mvc.perform(auth(post(move),"AGENT","1002").contentType(MediaType.APPLICATION_JSON).content("{\"targetTripId\":"+target.getId()+"}"))
            .andExpect(status().isForbidden());
        mvc.perform(merchant(post(move)).contentType(MediaType.APPLICATION_JSON).content("{\"targetTripId\":"+closed.getId()+"}"))
            .andExpect(status().isBadRequest());
        assertThat(store.getOrder(paid.getId()).orElseThrow().getTripId()).isEqualTo(source.getId());
        mvc.perform(merchant(post(move)).contentType(MediaType.APPLICATION_JSON).content("{\"targetTripId\":"+target.getId()+"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.toTripId").value(target.getId()));
        OrderHeader moved=store.getOrder(paid.getId()).orElseThrow();
        assertThat(moved.getTripId()).isEqualTo(target.getId());
        assertThat(moved.getLines().get(0).getUnitPrice()).isEqualTo(10);
        assertThat(moved.getTotalAmount()).isEqualTo(10);
        assertThat(moved.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        var ledger=payments.findByTripIdAndBusinessIdOrderByCreatedAtAscIdAsc(target.getId(),paid.getBusinessId());
        assertThat(ledger).hasSize(1);
        assertThat(ledger.get(0).getAmount()).isEqualTo(10);
        assertThat(payments.findByTripIdAndBusinessIdOrderByCreatedAtAscIdAsc(source.getId(),paid.getBusinessId())).isEmpty();
        assertThat(history.findAll()).anySatisfy(row->{
            assertThat(row.getActorId()).isEqualTo(1000L);
            assertThat(row.getFromTripId()).isEqualTo(source.getId());
            assertThat(row.getToTripId()).isEqualTo(target.getId());
            assertThat(row.getLinesMoved()).isEqualTo("all");
            assertThat(row.getNewOrderId()).isNull();
        });

        OrderHeader split=new OrderHeader("workflow-split",1001L,target.getId());
        split.setStatus(OrderStatus.CONFIRMED);
        split.setPaymentStatus(PaymentStatus.PAID);
        split.addLine(new OrderLine("left","Left",null,2,5));
        split.addLine(new OrderLine("right","Right",null,1,4));
        split=store.upsertOrder(split);
        Long line=split.getLines().get(0).getId();
        String body="{\"targetTripId\":null,\"lines\":[{\"lineId\":"+line+",\"quantity\":1}]}";
        mvc.perform(merchant(post("/api/merchant/orders/"+split.getId()+"/reassignment")).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest());
        assertThat(store.getOrder(split.getId()).orElseThrow().getTotalAmount()).isEqualTo(14);
        mvc.perform(merchant(post("/api/merchant/orders/"+split.getId()+"/reassignment")).contentType(MediaType.APPLICATION_JSON)
            .content(body.substring(0,body.length()-1)+",\"confirmBound\":true}")).andExpect(status().isOk());
        OrderHeader kept=store.getOrder(split.getId()).orElseThrow();
        assertThat(kept.getTripId()).isEqualTo(target.getId());
        assertThat(kept.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(kept.getTotalAmount()).isEqualTo(9);
        assertThat(kept.getLines()).extracting(OrderLine::getUnitPrice).containsExactlyInAnyOrder(5d,4d);
        OrderHeader created=headers.findAll().stream().filter(item->item.getBusinessId().startsWith("workflow-split-split-")).findFirst().orElseThrow();
        assertThat(created.getTripId()).isNull();
        assertThat(created.getPaymentStatus()).isEqualTo(PaymentStatus.UNPAID);
        assertThat(created.getTotalAmount()).isEqualTo(5);
        assertThat(created.getLines().get(0).getUnitPrice()).isEqualTo(5);
        assertThat(created.getHeldFromTripId()).isEqualTo(target.getId());
        mvc.perform(merchant(get("/api/orders?unassigned=true"))).andExpect(status().isOk())
            .andExpect(jsonPath("$.data[?(@.id=="+created.getId().intValue()+")].businessId").isNotEmpty());
        mvc.perform(auth(get("/api/orders?unassigned=true"),"AGENT","1002")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data[?(@.id=="+created.getId().intValue()+")]").isEmpty());
        mvc.perform(auth(get("/api/customer/orders?unassigned=true"),"CUSTOMER","1001")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].id").value(created.getId().intValue()))
            .andExpect(jsonPath("$.data[0].paymentStatus").value("UNPAID"));
        assertThat(history.findAll().stream().filter(row->row.getNewOrderId()!=null)).anySatisfy(row->{
            assertThat(row.getToTripId()).isNull();
            assertThat(row.getLinesMoved()).contains("\"quantity\":1");
        });
    }

    @Test void unassignedOrderReturnsToAnotherTripAndLedgerOnlyBindingIsReported() throws Exception {
        Trip first=trip("Round first");
        Trip second=trip("Round second");
        OrderHeader order=new OrderHeader("round-trip",1001L,first.getId());
        order.setStatus(OrderStatus.CONFIRMED);
        order.setPaymentStatus(PaymentStatus.PAID);
        order.addLine(new OrderLine("synthetic","Synthetic",null,1,10));
        order=store.upsertOrder(order);
        payments.saveAndFlush(new CustomerPaymentLedger(first.getId(),order.getBusinessId(),1001L,10,"CASH","synthetic",
            java.time.LocalDateTime.now(),"1000"));
        String path="/api/merchant/orders/"+order.getId()+"/reassignment";
        mvc.perform(merchant(post(path)).contentType(MediaType.APPLICATION_JSON).content("{\"targetTripId\":null}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.toTripId").value(org.hamcrest.Matchers.nullValue()));
        OrderHeader parked=headers.findById(order.getId()).orElseThrow();
        assertThat(parked.getTripId()).isNull();
        assertThat(parked.getHeldFromTripId()).isEqualTo(first.getId());
        assertThat(payments.findUnassignedByBusinessId(order.getBusinessId())).hasSize(1);
        mvc.perform(merchant(post(path)).contentType(MediaType.APPLICATION_JSON).content("{\"targetTripId\":"+second.getId()+"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.toTripId").value(second.getId()));
        OrderHeader returned=headers.findById(order.getId()).orElseThrow();
        assertThat(returned.getTripId()).isEqualTo(second.getId());
        assertThat(returned.getLines().get(0).getUnitPrice()).isEqualTo(10);
        assertThat(payments.findByTripIdAndBusinessIdOrderByCreatedAtAscIdAsc(second.getId(),order.getBusinessId()))
            .singleElement().extracting(CustomerPaymentLedger::getAmount).isEqualTo(10d);
        assertThat(payments.findUnassignedByBusinessId(order.getBusinessId())).isEmpty();

        OrderHeader quiet=new OrderHeader("ledger-only",1001L,second.getId());
        quiet.setStatus(OrderStatus.CONFIRMED);
        quiet.setPaymentStatus(PaymentStatus.UNPAID);
        quiet.addLine(new OrderLine("quiet","Quiet",null,1,3));
        quiet=store.upsertOrder(quiet);
        payments.saveAndFlush(new CustomerPaymentLedger(second.getId(),quiet.getBusinessId(),1001L,3,"CASH","ledger",
            java.time.LocalDateTime.now(),"1000"));
        mvc.perform(merchant(get("/api/orders?tripId="+second.getId()))).andExpect(status().isOk())
            .andExpect(jsonPath("$.data[?(@.businessId=='ledger-only')].bound").value(org.hamcrest.Matchers.contains(true)));
        mvc.perform(merchant(get("/api/orders/"+quiet.getId()))).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.bound").value(true))
            .andExpect(jsonPath("$.data.paymentStatus").value("UNPAID"));

        OrderHeader parkedLedger=new OrderHeader("parked-ledger",1001L,first.getId());
        parkedLedger.setStatus(OrderStatus.CONFIRMED);
        parkedLedger.setPaymentStatus(PaymentStatus.UNPAID);
        parkedLedger.addLine(new OrderLine("left","Left",null,2,4));
        parkedLedger.addLine(new OrderLine("right","Right",null,1,1));
        parkedLedger=store.upsertOrder(parkedLedger);
        payments.saveAndFlush(new CustomerPaymentLedger(first.getId(),parkedLedger.getBusinessId(),1001L,4,"CASH","parked",
            java.time.LocalDateTime.now(),"1000"));
        mvc.perform(merchant(post("/api/merchant/orders/"+parkedLedger.getId()+"/reassignment")).contentType(MediaType.APPLICATION_JSON)
            .content("{\"targetTripId\":null}")).andExpect(status().isOk());
        mvc.perform(merchant(get("/api/orders/"+parkedLedger.getId()))).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.bound").value(true));
        Long parkedLine=headers.findById(parkedLedger.getId()).orElseThrow().getLines().get(0).getId();
        mvc.perform(merchant(post("/api/merchant/orders/"+parkedLedger.getId()+"/reassignment")).contentType(MediaType.APPLICATION_JSON)
            .content("{\"targetTripId\":"+second.getId()+",\"lines\":[{\"lineId\":"+parkedLine+",\"quantity\":1}]}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("error.order.reassignment_confirm"));
    }

    private static final String PROFILES = "/api/merchant/customer-profiles";
    private static final String CONTACTS = """
        {"alias":"Sam","phone":"+81 000-1234","addresses":["North","South"],
         "socials":[{"platform":"LINE","handle":"blue"},{"platform":"WeChat","handle":"Sam Lee"}]}
        """;

    @Test void profileLifecycleIsPrivateAndIdempotent() throws Exception {
        UUID id = UUID.randomUUID();
        String create = "{\"id\":\"" + id + "\",\"alias\":\" Sam \",\"phone\":\" \"}";
        long userCount = users.count();
        for (int i = 0; i < 2; i++) {
            mvc.perform(merchant(post(PROFILES)).contentType(MediaType.APPLICATION_JSON).content(create))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.phone").doesNotExist())
                .andExpect(jsonPath("$.data.accountId").doesNotExist());
        }
        mvc.perform(merchant(post(PROFILES)).contentType(MediaType.APPLICATION_JSON)
            .content(create.replace(id.toString(), UUID.randomUUID().toString()))).andExpect(status().isOk());
        assertThat(users.count()).isEqualTo(userCount);
        var numbers = db.sql("select profile_number from bb_merchant_customer_profile").query(Long.class).list();
        assertThat(numbers).hasSize(2).doesNotHaveDuplicates();
        String number = "C%06d".formatted(db.sql("select profile_number from bb_merchant_customer_profile where id=?")
            .param(id).query(Long.class).single());
        String url = PROFILES + "/" + id;
        mvc.perform(merchant(put(url)).contentType(MediaType.APPLICATION_JSON).content(CONTACTS))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.profileNumber").value(number));
        mvc.perform(merchant(get(PROFILES))).andExpect(jsonPath("$.data[1].phone").value("+81 000-1234"))
            .andExpect(jsonPath("$.data[1].addresses[1]").value("South"))
            .andExpect(jsonPath("$.data[1].socials[0].platform").value("LINE"))
            .andExpect(jsonPath("$.data[1].socials[1].handle").value("Sam Lee"));
        for (String bad : new String[]{"{\"alias\":\" \"}", CONTACTS.replace("North"," "),
                CONTACTS.replace("blue",""), CONTACTS.replace("LINE"," "), CONTACTS.replace("+81","abc")}) {
            mvc.perform(merchant(put(url)).contentType(MediaType.APPLICATION_JSON).content(bad)).andExpect(status().isBadRequest());
        }
        users.saveAndFlush(new User(1002L, "Other merchant", Role.AGENT, 4.0));
        mvc.perform(auth(get(PROFILES),"AGENT","1002")).andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(auth(put(url),"AGENT","1002").contentType(MediaType.APPLICATION_JSON).content(CONTACTS))
            .andExpect(status().isForbidden());
        mvc.perform(auth(post(PROFILES),"AGENT","1002").contentType(MediaType.APPLICATION_JSON).content(create))
            .andExpect(status().isForbidden());
        mvc.perform(merchant(put(url)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"alias\":\"Renamed\",\"phone\":null,\"addresses\":[],\"socials\":[]}"))
            .andExpect(status().isOk());
        mvc.perform(merchant(get(PROFILES))).andExpect(jsonPath("$.data[1].profileNumber").value(number))
            .andExpect(jsonPath("$.data[1].alias").value("Renamed")).andExpect(jsonPath("$.data[1].phone").doesNotExist())
            .andExpect(jsonPath("$.data[1].addresses").isEmpty()).andExpect(jsonPath("$.data[1].socials").isEmpty());
    }

    @Test
    @Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
        "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql", "/db/migration/V94__legacy_order_draft_content.sql",
        "/db/migration/V71__merchant_operation_receipt.sql"})
    void operationOuterRollback(@Autowired org.springframework.transaction.PlatformTransactionManager manager) {
        Trip trip = trip("Rollback");
        UUID id = UUID.randomUUID();
        String body = """
            {"id":"%s","tripId":%d,"newAlias":"Rollback"}
            """.formatted(id, trip.getId());
        var receipt = db.sql("select count(*) from bb_merchant_operation_receipt where operation_id=?").param(id);
        var draft = db.sql("select count(*) from bb_merchant_order_draft where id=?").param(id);
        new org.springframework.transaction.support.TransactionTemplate(manager).executeWithoutResult(tx -> {
            try {
                mvc.perform(merchant(post("/api/merchant/order-drafts")).header("X-Operation-Id", id)
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
            assertThat(receipt.query(Integer.class).single()).isOne();
            assertThat(draft.query(Integer.class).single()).isOne();
            tx.setRollbackOnly();
        });
        assertThat(receipt.query(Integer.class).single()).isZero();
        assertThat(draft.query(Integer.class).single()).isZero();
        assertThat(db.sql("select count(*) from bb_merchant_customer_profile where id=?")
            .param(id).query(Integer.class).single()).isZero();
    }

    @Test
    @Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
        "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql", "/db/migration/V94__legacy_order_draft_content.sql",
        "/db/migration/V71__merchant_operation_receipt.sql"})
    void operationReceipts() throws Exception {
        Trip trip = trip("Receipt");
        UUID id = UUID.randomUUID(), key = UUID.randomUUID();
        String endpoint = "/api/merchant/order-drafts";
        String query = "/api/merchant/operations/save-draft/" + key;
        String body = """
            {"id":"%s","tripId":%d,"newAlias":"Synthetic"}
            """.formatted(id, trip.getId());
        java.util.function.Function<String,MockHttpServletRequestBuilder> save = value ->
            merchant(post(endpoint)).header("X-Operation-Id", key).contentType(MediaType.APPLICATION_JSON).content(value);
        mvc.perform(save.apply(body.replace("Synthetic"," "))).andExpect(status().isBadRequest());
        assertThat(db.sql("select count(*) from bb_merchant_operation_receipt where operation_id=?")
            .param(key).query(Integer.class).single()).isZero();
        mvc.perform(merchant(get(query))).andExpect(status().isNotFound());
        var executor = Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<String> attempt = () -> mvc.perform(save.apply(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            var left = executor.submit(attempt);
            var right = executor.submit(attempt);
            String result = left.get();
            assertThat(right.get()).isEqualTo(result);
            mvc.perform(merchant(get(query))).andExpect(status().isOk()).andExpect(content().string(result));
        } finally { executor.shutdownNow(); }
        mvc.perform(save.apply(body.replace("Synthetic","Changed"))).andExpect(status().isConflict());
        mvc.perform(auth(get(query),"CUSTOMER","1001")).andExpect(status().isForbidden());
        mvc.perform(auth(get(query),"AGENT","1002")).andExpect(status().isNotFound());
        assertThat(db.sql("select result_json from bb_merchant_operation_receipt where operation_id=?")
            .param(key).query(String.class).single()).doesNotContain("Synthetic");
        db.sql("update bb_merchant_operation_receipt set actor_id=1002 where operation_id=?").param(key).update();
        mvc.perform(merchant(get(query))).andExpect(status().isForbidden());
        mvc.perform(save.apply(body)).andExpect(status().isForbidden());
    }

    @Test void draftRetriesSerializeAndNeverCreatePublicOrdersOrAccounts() throws Exception {
        Trip trip=trip("Draft");
        UUID id=UUID.randomUUID();
        String payload="{\"id\":\""+id+"\",\"tripId\":"+trip.getId()+",\"newAlias\":\"Private synthetic alias\"}";
        String endpoint="/api/merchant/order-drafts";
        var executor=Executors.newFixedThreadPool(2);
        try {
            var left=executor.submit(()->mvc.perform(merchant(post(endpoint)).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk()).andReturn());
            var right=executor.submit(()->mvc.perform(merchant(post(endpoint)).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk()).andReturn());
            assertThat(left.get().getResponse().getContentAsString()).isEqualTo(right.get().getResponse().getContentAsString());
        } finally {executor.shutdownNow();}
        assertThat(store.listOrders(trip.getId())).isEmpty();
        mvc.perform(merchant(get(endpoint))).andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1));
        mvc.perform(merchant(get("/api/merchant/customer-profiles")))
            .andExpect(jsonPath("$.data[0].alias").value("Private synthetic alias"))
            .andExpect(jsonPath("$.data[0].profileNumber").isNotEmpty());
        mvc.perform(auth(get("/api/merchant/customer-profiles"),"CUSTOMER","1001")).andExpect(status().isForbidden());
        mvc.perform(auth(get("/api/orders"),"CUSTOMER","1001")).andExpect(status().isOk())
            .andExpect(result->assertThat(result.getResponse().getContentAsString()).doesNotContain("Private synthetic alias"));
        mvc.perform(merchant(post("/api/merchant/customer-profiles/"+id+"/link")).contentType(MediaType.APPLICATION_JSON)
            .content("{\"accountId\":1001}")).andExpect(status().isForbidden());
    }

    @Test void cancelledTripRejectsNewDraftAndRetainsItself() throws Exception {
        Trip trip=store.createTrip(new Trip(null,1000L,"Empty",LocalDate.now().minusDays(7),TripStatus.PUBLISHED,null));
        String url="/api/trips/"+trip.getId();
        mvc.perform(merchant(delete(url))).andExpect(status().isBadRequest());
        mvc.perform(merchant(get("/api/merchant/trip-cancellations/"+trip.getId())))
            .andExpect(jsonPath("$.data.orders").isEmpty());
        assertThat(store.getTrip(trip.getId()).orElseThrow().getStatus()).isEqualTo(TripStatus.PUBLISHED);
        mvc.perform(merchant(post("/api/merchant/trip-cancellations/"+trip.getId()))
            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Cancelled\"}")).andExpect(status().isOk());
        mvc.perform(auth(delete(url),"CUSTOMER","1001")).andExpect(status().isForbidden());
        mvc.perform(auth(delete(url),"AGENT","1002")).andExpect(status().isForbidden());
        mvc.perform(merchant(delete(url))).andExpect(status().isOk());
        mvc.perform(merchant(get("/api/trips"))).andExpect(jsonPath("$.data[*].id",
            org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem(trip.getId().intValue()))));
        mvc.perform(merchant(get("/api/trips/deleted"))).andExpect(jsonPath("$.data[0].id").value(trip.getId()));
        mvc.perform(auth(get("/api/trips/deleted"),"AGENT","1002")).andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(auth(get("/api/trips/deleted"),"CUSTOMER","1001")).andExpect(status().isForbidden());
        mvc.perform(auth(post(url+"/restore"),"AGENT","1002")).andExpect(status().isForbidden());
        mvc.perform(merchant(get(url))).andExpect(jsonPath("$.data.status").value("CANCELLED"));
        mvc.perform(merchant(post("/api/merchant/order-drafts")).contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":\""+UUID.randomUUID()+"\",\"tripId\":"+trip.getId()+",\"newAlias\":\"Blocked\"}"))
            .andExpect(status().isBadRequest());
        mvc.perform(merchant(post(url+"/restore"))).andExpect(status().isOk());
        mvc.perform(merchant(get("/api/trips/deleted"))).andExpect(jsonPath("$.data").isEmpty());
        assertThat(store.listTrips()).anyMatch(t -> t.getId().equals(trip.getId()) && t.getStatus()==TripStatus.CANCELLED);
    }

    @Test void customerChatKeepsOwnDeletedTripAlongsideVisibleTrip() throws Exception {
        // The seed supplies visible trip 2000 and order 3000 for customer 1001.
        Trip history = trip("Chat history");
        var settled = order(history, "chat-history", OrderStatus.SETTLED);
        db.sql("update bb_trip set status='SETTLED' where id=?").param(history.getId()).update();
        mvc.perform(merchant(delete("/api/trips/"+history.getId()))).andExpect(status().isOk());

        int hiddenId = history.getId().intValue();
        mvc.perform(merchant(get("/api/trips"))).andExpect(status().isOk())
            .andExpect(jsonPath("$.data[*].id", org.hamcrest.Matchers.hasItem(2000)))
            .andExpect(jsonPath("$.data[*].id", org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem(hiddenId))));
        mvc.perform(auth(get("/api/customer/trips"),"CUSTOMER","1001")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data[*].id", org.hamcrest.Matchers.hasItems(2000, hiddenId)));
        mvc.perform(auth(get("/api/customer/orders"),"CUSTOMER","1001")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data[*].id", org.hamcrest.Matchers.hasItems(3000, settled.getId().intValue())));
        for (String path : new String[]{"/api/customer/trips", "/api/customer/orders"}) {
            mvc.perform(auth(get(path),"CUSTOMER","1002")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
            mvc.perform(merchant(get(path))).andExpect(status().isForbidden());
        }
    }

    @Test void deletionPreservesTerminalHistoryAndBlocksPendingOrders() throws Exception {
        for (String state : new String[]{"COMPLETED","SETTLED"}) {
            Trip trip=trip(state);
            var settled=order(trip,"history-"+state,OrderStatus.SETTLED);
            db.sql("update bb_trip set status=? where id=?").params(state,trip.getId()).update();
            mvc.perform(merchant(delete("/api/trips/"+trip.getId()))).andExpect(status().isOk());
            var saved=store.getOrder(settled.getId()).orElseThrow();
            assertThat(saved.getTripId()).isEqualTo(trip.getId());
            assertThat(saved.getCustomerId()).isEqualTo(1001L);
            assertThat(saved.getStatus()).isEqualTo(OrderStatus.SETTLED);
            assertThat(saved.getTotalAmount()).isEqualTo(10);
            assertThat(store.getTrip(trip.getId()).orElseThrow().getStatus().name()).isEqualTo(state);
        }
        Trip pending=trip("Outstanding");
        order(pending,"unsettled",OrderStatus.DELIVERED);
        db.sql("update bb_trip set status='COMPLETED' where id=?").param(pending.getId()).update();
        mvc.perform(merchant(delete("/api/trips/"+pending.getId()))).andExpect(status().isBadRequest());
        assertThat(store.getTrip(pending.getId()).orElseThrow().isDeleted()).isFalse();
    }

    @Test void accountOnlyMultiLineAndTripEntry() throws Exception {
        var source = trip("Account lines");
        order(source,"account-history",OrderStatus.NEW);
        var id = UUID.randomUUID();
        String base = "/api/merchant/order-drafts";
        write(base,Map.of("id",id,"tripId",source.getId(),"accountId",1001),200);
        String path = base+"/"+id+"/submit";
        var skus = store.listProducts().stream().filter(p -> Long.valueOf(1000).equals(p.getMerchantId())
                && com.bobbuy.service.MerchantProductLookup.enabled(p)).limit(2).toList();
        var a = piece(skus.get(0),2,700);
        var b = piece(skus.get(1),1,650);
        String content = base+"/"+id+"/content";
        var incomplete = new java.util.HashMap<>(a);
        incomplete.remove("unitPrice");
        incomplete.put("unit","");
        save(content,0,java.util.List.of(incomplete,b),200);
        write(path,Map.of("revision",1),400);
        write(path,Map.of("productId",skus.get(0).getId(),"quantity",1,"unitPrice",1),409);
        var lines = java.util.List.of(a,b);
        save(content,0,lines,409);
        save(content,1,lines,200);
        save(content,1,lines,200);
        mvc.perform(merchant(get(base))).andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].revision").value(2))
            .andExpect(jsonPath("$.data[0].content.lines[1].productId").value(skus.get(1).getId()));
        write(path,Map.of("revision",1),409);
        assertThat(headers.findByTripId(source.getId())).hasSize(1);
        for (int i=0;i<2;i++) write(path,Map.of("revision",2),200);
        assertThat(headers.findByTripId(source.getId())).hasSize(2).filteredOn(o->o.getLines().size()==2)
                .singleElement().satisfies(o->{
                    assertThat(o.getCustomerId()).isEqualTo(1001L);
                    assertThat(o.getMerchantProfileId()).isNull();
                    assertThat(o.getTotalAmount()).isEqualTo(2050);
                });
        db.sql("update bb_trip set status='IN_PROGRESS' where id=?").param(source.getId()).update();
        var mobile = UUID.randomUUID();
        var body = Map.of("accountId",1001,"requestId",mobile);
        String mobilePath = "/api/merchant/trips/"+source.getId()+"/customers/order-drafts";
        write(mobilePath,Map.of("accountId",1003,"requestId",UUID.randomUUID()),403);
        for (int i=0;i<2;i++) write(mobilePath,body,200);
        save(base+"/"+mobile+"/content",0,lines,200);
        write(base+"/"+mobile+"/submit",Map.of("revision",1),200);
        assertThat(headers.findByTripId(source.getId())).hasSize(3);
    }

    private Map<String,Object> piece(Product p,int quantity,int price) {
        return Map.of("draftLineId",UUID.randomUUID(),"fragmentIds",java.util.List.of(),"productId",p.getId(),
            "quantity",quantity,"unit",p.getSale()==null?"box":p.getSale().unit(),"unitPrice",price,
            "pricing","MANUAL","match","MATCHED");
    }

    private void save(String path,int revision,java.util.List<?> lines,int code) throws Exception {
        var body=Map.of("revision",revision,"content",Map.of("source","MANUAL","currency","JPY",
                "fragments",java.util.List.of(),"lines",lines));
        mvc.perform(merchant(put(path)).contentType(MediaType.APPLICATION_JSON)
            .content(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(body))).andExpect(status().is(code));
    }

    @Test void oldEmptyProfileDraftResumesAfterMigration(@Autowired javax.sql.DataSource source) throws Exception {
        var trip = trip("Previous");
        var id = UUID.randomUUID();
        String base = "/api/merchant/order-drafts";
        write(base,Map.of("id",id,"tripId",trip.getId(),"newAlias","Saved"),200);
        new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
            new org.springframework.core.io.ClassPathResource("db/migration/V94__legacy_order_draft_content.sql")).execute(source);
        var product=store.listProducts().stream().filter(p -> Long.valueOf(1000).equals(p.getMerchantId())
                && com.bobbuy.service.MerchantProductLookup.enabled(p)).findFirst().orElseThrow();
        save(base+"/"+id+"/content",0,java.util.List.of(piece(product,1,810)),200);
        write(base+"/"+id+"/submit",Map.of("revision",1),200);
        assertThat(headers.findByTripId(trip.getId())).singleElement().satisfies(order -> {
            assertThat(order.getCustomerId()).isNull();
            assertThat(order.getMerchantProfileId()).isEqualTo(id);
            assertThat(order.getTotalAmount()).isEqualTo(810);
        });
    }

    @Test void offlineDraftCanBecomeAFormalOrderWithoutAUserOrPublicAlias() throws Exception {
        Trip trip=trip("Offline");
        UUID id=UUID.randomUUID();
        String endpoint="/api/merchant/order-drafts";
        mvc.perform(merchant(post(endpoint)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":\""+id+"\",\"tripId\":"+trip.getId()+",\"newAlias\":\"Private offline buyer\"}"))
            .andExpect(status().isOk());
        mvc.perform(merchant(put(PROFILES+"/"+id)).contentType(MediaType.APPLICATION_JSON)
            .content(CONTACTS.replace("\"Sam\"", "\"Private offline buyer\""))).andExpect(status().isOk());
        String product=store.listProducts().stream().filter(p->Long.valueOf(1000).equals(p.getMerchantId())).findFirst().orElseThrow().getId();
        String payload="{\"productId\":\""+product+"\",\"quantity\":2,\"unitPrice\":9}";
        for (int attempt=0;attempt<2;attempt++) {
            mvc.perform(merchant(post(endpoint+"/"+id+"/submit")).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalAmount").value(18))
                .andExpect(jsonPath("$.data.merchantProfileId").doesNotExist())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString()).doesNotContain("000-1234","North","Sam Lee"));
        }
        assertThat(store.listOrders(trip.getId())).singleElement().satisfies(order->{
            assertThat(order.getCustomerId()).isNull();
            assertThat(order.getMerchantProfileId()).isEqualTo(id);
        });
        mvc.perform(auth(get("/api/orders").param("tripId",Long.toString(trip.getId())),"CUSTOMER","1001"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
        store.updateOrderStatus(store.listOrders(trip.getId()).get(0).getId(),OrderStatus.CONFIRMED);
        String ledger="/api/procurement/"+trip.getId()+"/ledger";
        mvc.perform(merchant(get(ledger))).andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
            .andExpect(jsonPath("$.data[0].customerName").value("Private offline buyer"));
        mvc.perform(merchant(get("/api/orders").param("tripId", Long.toString(trip.getId()))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].merchantCustomerAlias").value("Private offline buyer"))
            .andExpect(jsonPath("$.data[0].merchantProfileId").doesNotExist());
        Long orderId = store.listOrders(trip.getId()).get(0).getId();
        mvc.perform(merchant(delete("/api/orders/"+orderId))).andExpect(status().isOk());
        mvc.perform(merchant(delete("/api/orders/"+orderId))).andExpect(status().isNotFound());
        assertThat(db.sql("select count(*) from bb_merchant_order_draft where id=? and order_id is null").param(id).query(Integer.class).single()).isEqualTo(1);
        mvc.perform(auth(get(ledger),"AGENT","1002")).andExpect(status().isForbidden());
        mvc.perform(auth(get(ledger),"CUSTOMER","1001")).andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test void linkingRequiresVerifiedAccountWithCurrentMerchantApproval() throws Exception {
        UUID id=UUID.randomUUID();
        String endpoint="/api/merchant/customer-profiles";
        mvc.perform(merchant(post(endpoint)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":\""+id+"\",\"alias\":\"Link fixture\"}")).andExpect(status().isOk());
        mvc.perform(merchant(put(endpoint+"/"+id)).contentType(MediaType.APPLICATION_JSON).content(CONTACTS))
            .andExpect(status().isOk());
        var user=users.findById(1001L).orElseThrow();
        user.setEmailVerifiedAt(java.time.Instant.now());
        users.saveAndFlush(user);
        String link=endpoint+"/"+id+"/link";
        mvc.perform(merchant(post(link)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"accountId\":1001}")).andExpect(status().isForbidden());
        MerchantCustomer approved=new MerchantCustomer();
        approved.id="1000:1001"; approved.merchantId=1000L; approved.customerId=1001L;
        approved.approvedAt=java.time.Instant.now(); approved.approvedBy=1000L;
        relations.saveAndFlush(approved);
        user.setEmailVerifiedAt(null);
        users.saveAndFlush(user);
        mvc.perform(merchant(post(link)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"accountId\":1001}")).andExpect(status().isForbidden());
        user.setEmailVerifiedAt(java.time.Instant.now());
        users.saveAndFlush(user);
        mvc.perform(merchant(post(link)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"accountId\":1001}")).andExpect(status().isOk()).andExpect(jsonPath("$.data.accountId").value(1001))
            .andExpect(jsonPath("$.data.addresses[0]").value("North"))
            .andExpect(jsonPath("$.data.socials[1].handle").value("Sam Lee"))
            .andExpect(jsonPath("$.data.phone").value("+81 000-1234"));
        var outsider = new User(1003L, "No orders", Role.CUSTOMER, 4.0);
        outsider.setEmailVerifiedAt(java.time.Instant.now());
        users.saveAndFlush(outsider);
        MerchantCustomer stale = new MerchantCustomer();
        stale.id="1000:1003"; stale.merchantId=1000L; stale.customerId=1003L;
        stale.approvedAt=java.time.Instant.now(); stale.approvedBy=1000L;
        relations.saveAndFlush(stale);
        UUID other = UUID.randomUUID();
        mvc.perform(merchant(post(endpoint)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":\""+other+"\",\"alias\":\"Sam\"}")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.accountId").doesNotExist());
        mvc.perform(merchant(post(endpoint+"/"+other+"/link")).contentType(MediaType.APPLICATION_JSON)
            .content("{\"accountId\":1001}")).andExpect(status().isBadRequest());
        mvc.perform(merchant(post(endpoint+"/"+other+"/link")).contentType(MediaType.APPLICATION_JSON)
            .content("{\"accountId\":1003}")).andExpect(status().isForbidden());
        mvc.perform(auth(post(link),"AGENT","1002").contentType(MediaType.APPLICATION_JSON)
            .content("{\"accountId\":1001}")).andExpect(status().isForbidden());
        assertThat(users.findById(1001L).orElseThrow().getName()).isEqualTo(user.getName());
    }

    @Test void competingDraftCreationAndTripCancellationShareTheTripLock() throws Exception {
        Trip trip=trip("Concurrent");
        String draft="/api/merchant/order-drafts";
        String cancel="/api/merchant/trip-cancellations/"+trip.getId();
        var gate=new java.util.concurrent.CountDownLatch(1);
        var executor=Executors.newFixedThreadPool(2);
        try {
            var create=executor.submit(()->{
                gate.await();
                return mvc.perform(merchant(post(draft)).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"id\":\""+UUID.randomUUID()+"\",\"tripId\":"+trip.getId()+",\"newAlias\":\"Concurrent fixture\"}"))
                    .andReturn().getResponse().getStatus();
            });
            var close=executor.submit(()->{
                gate.await();
                return mvc.perform(merchant(post(cancel)).contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Concurrent\"}"))
                    .andReturn().getResponse().getStatus();
            });
            gate.countDown();
            int created=create.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(created).isIn(200,400);
            assertThat(close.get(10,java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(db.sql("select count(*) from bb_merchant_order_draft where trip_id=?").param(trip.getId())
                .query(Integer.class).single()).isEqualTo(created==200?1:0);
            assertThat(store.getTrip(trip.getId()).orElseThrow().bookableOn(LocalDate.now())).isFalse();
        } finally {executor.shutdownNow();}
    }

    @Test
    void tripCustomers() throws Exception {
        Trip trip = trip("Mobile");
        String base = "/api/merchant/trips/"+trip.getId()+"/customers";
        String other = "/api/merchant/trips/"+trip("Other").getId()+"/customers";
        UUID profile = UUID.randomUUID();
        write(PROFILES, Map.of("id",profile,"alias","A"),200);
        mvc.perform(auth(get(base),"CUSTOMER","1001")).andExpect(status().isForbidden());
        mvc.perform(auth(get(base),"AGENT","1002")).andExpect(status().isForbidden());
        write(base+"/join/"+UUID.randomUUID(), Map.of(),403);
        for (int i=0;i<2;i++) write(base+"/join/"+profile, Map.of(),200);
        mvc.perform(merchant(get(base))).andExpect(status().isOk()).andExpect(jsonPath("$.data.members.length()").value(1))
            .andExpect(jsonPath("$.data.entries.length()").value(0));
        String product = store.listProducts().stream().filter(p -> Long.valueOf(1000).equals(p.getMerchantId())).findFirst().orElseThrow().getId();
        mvc.perform(auth(get(base+"/product-lookup"),"AGENT","1002")).andExpect(status().isForbidden());
        mvc.perform(merchant(get(base+"/product-lookup").param("productId",product)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value(product));
        mvc.perform(merchant(get(base+"/products"))).andExpect(status().isOk())
            .andExpect(jsonPath("$.data[*].id").value(org.hamcrest.Matchers.hasItem(product)));
        var item = Map.of("productId",product,"quantity",2,"unitPrice",10);
        var create = Map.of("requestId",UUID.randomUUID(),"profileId",profile,"item",item);
        for (int i=0;i<2;i++) write(base+"/orders",create,200);
        var placed = headers.findByTripId(trip.getId());
        assertThat(placed).hasSize(1);
        var order = placed.get(0);
        String suffix = "/orders/"+order.getId();
        var add = Map.of("profileId",profile,"revision",order.getOrderRevision(),"addition",item);
        write(other+suffix,add,403);
        write(base+suffix,Map.of("profileId",UUID.randomUUID(),"revision",order.getOrderRevision(),"addition",item),403);
        write(base+suffix,add,200);
        write(base+suffix,add,409);
        order = headers.findById(order.getId()).orElseThrow();
        assertThat(order.getLines()).hasSize(2);
        write(base+suffix,Map.of("profileId",profile,"revision",order.getOrderRevision(),"lineId",order.getLines().get(0).getId(),"quantity",1),200);
        order = headers.findById(order.getId()).orElseThrow();
        assertThat(order.getTotalAmount()).isEqualTo(30);
        write(base+suffix,Map.of("profileId",profile,"revision",order.getOrderRevision(),"lineId",order.getLines().get(1).getId(),"quantity",0),200);
        order = headers.findById(order.getId()).orElseThrow();
        assertThat(order.getTotalAmount()).isEqualTo(10);
        write(base+suffix,Map.of("profileId",profile,"revision",order.getOrderRevision(),"status","DELIVERED"),400);
        write(base+suffix,Map.of("profileId",profile,"revision",order.getOrderRevision(),"status","CANCELLED"),200);
        order = headers.findById(order.getId()).orElseThrow();
        write(base+suffix,Map.of("profileId",profile,"revision",order.getOrderRevision(),"addition",item),400);
    }

    @Test
    void tripInputAndAccountScope() throws Exception {
        Trip source = trip("Account");
        var order = order(source,"mobile-account",OrderStatus.NEW);
        String base = "/api/merchant/trips/"+source.getId()+"/customers";
        mvc.perform(merchant(get(base))).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.accounts['1001']").value(users.findById(1001L).orElseThrow().getName()))
            .andExpect(jsonPath("$.data.accounts['1002']").doesNotExist());
        write(base+"/orders/"+order.getId(), Map.of("customerId",1001,
            "revision",order.getOrderRevision(),"lineId",order.getLines().get(0).getId()),400);
        write(base+"/orders",Map.of("accountId",1001,"requestId",UUID.randomUUID(),
            "item",Map.of("productId","synthetic","quantity",2)),400);
        assertThat(headers.findByTripId(source.getId())).hasSize(1);
    }

    @Test
    void activeTripOrder() throws Exception {
        Trip trip = trip("Active");
        String base = "/api/merchant/trips/"+trip.getId()+"/customers";
        UUID profile = UUID.randomUUID();
        write(PROFILES, Map.of("id",profile,"alias","Active client"),200);
        UUID draft = UUID.randomUUID();
        String generic = "/api/merchant/order-drafts";
        write(generic, Map.of("id",draft,"tripId",trip.getId(),"profileId",profile),200);
        order(trip,"already-buying",OrderStatus.PURCHASED);
        assertThat(store.getTrip(trip.getId()).orElseThrow().bookableOn(LocalDate.now())).isFalse();
        mvc.perform(merchant(get(base))).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.trip.status").value("IN_PROGRESS"))
            .andExpect(jsonPath("$.data.bookable").value(true));
        String product = store.listProducts().stream().filter(p -> Long.valueOf(1000).equals(p.getMerchantId()))
            .findFirst().orElseThrow().getId();
        var item = Map.of("productId",product,"quantity",2,"unitPrice",10);
        var create = Map.of("requestId",UUID.randomUUID(),"profileId",profile,"item",item);
        write(generic, Map.of("id",UUID.randomUUID(),"tripId",trip.getId(),"profileId",profile),400);
        write(generic+"/"+draft+"/submit",item,400);
        write(base+"/orders",create,403);
        write(base+"/join/"+profile,Map.of(),200);
        for (String role : new String[]{"CUSTOMER","AGENT"}) {
            mvc.perform(auth(post(base+"/orders"),role,role.equals("CUSTOMER")?"1001":"1002")
                .contentType(MediaType.APPLICATION_JSON)
                .content(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(create)))
                .andExpect(status().isForbidden());
        }
        write(base+"/orders",Map.of("requestId",draft,"profileId",profile,"item",item),400);
        write(base+"/orders",Map.of("requestId",UUID.randomUUID(),"profileId",profile,
            "item",Map.of("productId","missing","quantity",1,"unitPrice",10)),403);
        assertThat(headers.findByTripId(trip.getId())).hasSize(1);
        for (int i=0;i<2;i++) write(base+"/orders",create,200);
        assertThat(headers.findByTripId(trip.getId())).hasSize(2)
            .filteredOn(o -> profile.equals(o.getMerchantProfileId())).singleElement().satisfies(o -> {
                assertThat(o.getLines().get(0).getSkuId()).isEqualTo(product);
                assertThat(o.getTotalAmount()).isEqualTo(20);
            });
        Trip expired = store.createTrip(new Trip(null,1000L,"Expired",LocalDate.now().minusDays(1),TripStatus.PUBLISHED,null));
        String old = "/api/merchant/trips/"+expired.getId()+"/customers";
        write(old+"/join/"+profile,Map.of(),200);
        write(old+"/orders",Map.of("requestId",UUID.randomUUID(),"profileId",profile,"item",item),400);
    }

    @Test
    void terminalTrips() throws Exception {
        UUID profile = UUID.randomUUID();
        write(PROFILES,Map.of("id",profile,"alias","Closed"),200);
        String product = store.listProducts().stream().filter(p -> Long.valueOf(1000).equals(p.getMerchantId()))
            .findFirst().orElseThrow().getId();
        var item = Map.of("productId",product,"quantity",1,"unitPrice",10);
        for (TripStatus state : new TripStatus[]{TripStatus.CANCELLED,TripStatus.COMPLETED,TripStatus.SETTLED}) {
            Trip trip = trip(state.name());
            String base = "/api/merchant/trips/"+trip.getId()+"/customers";
            write(base+"/join/"+profile,Map.of(),200);
            var fresh = order(trip,"new-"+state,OrderStatus.NEW);
            var delivered = order(trip,"delivered-"+state,OrderStatus.DELIVERED);
            db.sql("update bb_trip set status=? where id=?").params(state.name(),trip.getId()).update();
            mvc.perform(merchant(get(base))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bookable").value(false))
                .andExpect(jsonPath("$.data.entries[*].editable").value(org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is(false))));
            write(base+"/join/"+profile,Map.of(),400);
            write(base+"/orders",Map.of("requestId",UUID.randomUUID(),"profileId",profile,"item",item),400);
            write(base+"/orders/"+fresh.getId(),Map.of("customerId",1001,"revision",fresh.getOrderRevision(),"addition",item),400);
            if (state==TripStatus.COMPLETED) {
                write(base+"/orders/"+delivered.getId(),Map.of("customerId",1001,
                    "revision",delivered.getOrderRevision(),"status","SETTLED"),200);
            }
        }
    }

    private void write(String path, Object body, int code) throws Exception {
        mvc.perform(merchant(post(path)).contentType(MediaType.APPLICATION_JSON)
            .content(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(body))).andExpect(status().is(code));
    }

    private Trip trip(String name) {
        return store.createTrip(new Trip(null,1000L,name,LocalDate.now().plusDays(1),TripStatus.PUBLISHED,null));
    }

    private OrderHeader order(Trip trip,String id,OrderStatus status) {
        OrderHeader order=new OrderHeader(id,1001L,trip.getId());
        order.setStatus(status);
        order.addLine(new OrderLine("synthetic", "Synthetic",null,1,10));
        return store.upsertOrder(order);
    }

    private MockHttpServletRequestBuilder merchant(MockHttpServletRequestBuilder request) {
        return auth(request,"AGENT","1000");
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request,String role,String user) {
        return request.header(RoleInjectionFilter.ROLE_HEADER,role).header(RoleInjectionFilter.USER_HEADER,user);
    }
}

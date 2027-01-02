package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.*;
import com.bobbuy.repository.*;
import com.bobbuy.security.RoleInjectionFilter;
import com.bobbuy.service.TripPickup.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
        "spring.datasource.url=jdbc:h2:mem:trip_pickup;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "bobbuy.seed.force-reset-on-invoke=false"})
class TripPickupTest {
    @Autowired TripPickup pickup;
    @Autowired TripRepository trips;
    @Autowired OrderHeaderRepository orders;
    @Autowired ProcurementReceiptRepository receipts;
    @Autowired FinancialAuditLogRepository logs;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    private static final AtomicLong ids = new AtomicLong(920000);
    private long trip;

    private void login(long id) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Long.toString(id), null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }

    @BeforeEach void setup() {
        login(1000);
        trip = createTrip();
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private long createTrip() {
        return trips.saveAndFlush(new Trip(ids.incrementAndGet(),1000L,"Synthetic",LocalDate.now(),
                TripStatus.PUBLISHED,LocalDateTime.now())).getId();
    }

    private OrderHeader order(long id, int count, int minute) {
        return order(id,count,minute,"large","box");
    }

    private OrderHeader order(long id, int count, int minute, String spec, String unit) {
        var order = new OrderHeader(UUID.randomUUID().toString(),1001L,id);
        order.setId(ids.incrementAndGet());
        order.setCreatedAt(LocalDateTime.of(2027,1,1,10,minute));
        var line = new OrderLine("fruit","Cherry",spec,count,580);
        line.setId(ids.incrementAndGet());
        line.setSaleUnit(unit);
        order.addLine(line);
        return order;
    }

    private int taken(OrderHeader order) {
        return orders.findById(order.getId()).orElseThrow().getLines().get(0).getPurchasedQuantity();
    }

    private Input target(Row row, long quantity) { return new Input(row.key(),row.version(),quantity); }

    private void conflict(long id, Input input) {
        assertThatThrownBy(() -> pickup.save(id,input)).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_STATUS));
    }

    @Test void partialAndCompleteUseOriginalOrderAndReturnLatestVersions() throws Exception {
        var later = order(trip, 17, 2,"box","box");
        var earlier = order(trip, 6, 1,"box","box");
        earlier.setStatus(OrderStatus.CONFIRMED);
        var other = order(createTrip(), 23, 0);
        orders.saveAllAndFlush(List.of(later,earlier,other));
        var row = pickup.read(trip).rows().get(0);
        assertThat(row.required()).isEqualTo(23);
        var input = target(row,8);
        conflict(other.getTripId(),input);
        conflict(trip,target(row,24));
        var first = pickup.save(trip,input).rows().get(0);
        assertThat(first.purchased()).isEqualTo(8);
        assertThat(first.remaining()).isEqualTo(15);
        assertThat(taken(earlier)).isEqualTo(6);
        assertThat(taken(later)).isEqualTo(2);
        assertThat(first).isEqualTo(pickup.read(trip).rows().get(0));
        conflict(trip,input);
        conflict(trip,target(row,23));
        conflict(trip,target(first,7));
        var done = pickup.save(trip,target(first,23)).rows().get(0);
        assertThat(done.remaining()).isZero();
        assertThat(done.purchased()).isEqualTo(23);
        assertThat(taken(other)).isZero();
        var saved = orders.findById(later.getId()).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(OrderStatus.NEW);
        assertThat(saved.getLines().get(0).getUnitPrice()).isEqualTo(580);
        assertThat(trips.findById(trip).orElseThrow().getStatus()).isEqualTo(TripStatus.IN_PROGRESS);
        assertThat(logs.findByTripIdOrderByCreatedAtAscIdAsc(trip)).hasSize(2)
                .allMatch(l -> l.getActionType().equals("TRIP_PICKUP") && l.getOperatorName().equals("1000"));
        assertThat(json.writeValueAsString(pickup.read(trip))).contains("\"isTemporary\":false", "\"remaining\":0");
    }

    @Test void separatesSpecificationsUnitsAndSkusAndExcludesInactiveOrders() {
        var a = order(trip,23,0,"box","box");
        var b = order(trip,2,1,"small",null);
        var c = order(trip,1,2,"bag","bag");
        var d = order(trip,3,3,"box","box");
        d.getLines().get(0).setSkuId("other");
        var e = order(trip,4,4,"box","box");
        e.getLines().get(0).setSpecifications(Map.of("size","XL"));
        var held = order(trip,20,5);
        held.hold(LocalDateTime.now());
        var cancelled = order(trip,20,6);
        cancelled.setStatus(OrderStatus.CANCELLED);
        var delivered = order(trip,20,7);
        delivered.setDeliveryStatus(DeliveryStatus.DELIVERED);
        orders.saveAllAndFlush(List.of(a,b,c,d,e,held,cancelled,delivered));
        var rows = pickup.read(trip).rows();
        assertThat(rows).extracting(Row::required).containsExactly(23L,4L,3L,2L,1L);
        assertThat(rows.get(1).snapshots().get(0).specifications()).containsEntry("size","XL");
        assertThat(rows.get(4).snapshots().get(0).saleUnit()).isEqualTo("bag");
        assertThat(rows).extracting(Row::key).doesNotHaveDuplicates();
        pickup.save(trip,target(rows.get(0),8));
        assertThat(taken(a)).isEqualTo(8);
        assertThat(taken(b)).isZero();
    }

    @Test void ownerOnlyOpenLegacyAndWholeNumbers() throws Exception {
        orders.saveAndFlush(order(trip,2,0));
        var input = target(pickup.read(trip).rows().get(0),1);
        login(1002);
        assertThatThrownBy(() -> pickup.read(trip)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> pickup.save(trip,input)).isInstanceOf(ApiException.class);
        clear();
        String path = "/api/procurement/"+trip+"/pickup";
        mvc.perform(get(path).header(RoleInjectionFilter.ROLE_HEADER,"CUSTOMER")).andExpect(status().isForbidden());
        mvc.perform(get(path).header(RoleInjectionFilter.ROLE_HEADER,"AGENT").header(RoleInjectionFilter.USER_HEADER,"1000"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.rows[0].required").value(2));
        mvc.perform(put(path).header(RoleInjectionFilter.ROLE_HEADER,"AGENT").header(RoleInjectionFilter.USER_HEADER,"1000")
                .contentType("application/json").content("{\"key\":\"x\",\"version\":\"y\",\"purchased\":1.5}"))
                .andExpect(status().isBadRequest());
        login(1000);
        var closed = trips.findById(trip).orElseThrow();
        closed.setStatus(TripStatus.COMPLETED);
        trips.saveAndFlush(closed);
        assertThat(pickup.read(trip).writable()).isFalse();
        conflict(trip,input);
        long modern = createTrip();
        orders.saveAndFlush(order(modern,5,1));
        var old = target(pickup.read(modern).rows().get(0),1);
        db.update("insert into bb_merchant_trip_admission(trip_id,merchant_id,mode,activated_at) values(?,1000,'ACTIVE',current_timestamp)",modern);
        assertThat(pickup.read(modern)).isEqualTo(new Board(modern,false,false,List.of()));
        conflict(modern,old);
    }

    @Test void reviewedReceiptOrPaymentBlocksEntireAllocation() {
        var first = order(trip,2,0);
        var last = order(trip,3,1);
        orders.saveAllAndFlush(List.of(first,last));
        var token = target(pickup.read(trip).rows().get(0),4);
        var receipt = new ProcurementReceipt();
        receipt.setTripId(trip);
        receipt.setReconciliationResult(Map.of("reviewStatus","REVIEWED","matchedOrderLines",
                List.of(Map.of("businessId",last.getBusinessId()))));
        receipts.saveAndFlush(receipt);
        conflict(trip,token);
        assertThat(taken(first)).isZero();
        first.setPaymentStatus(PaymentStatus.PAID);
        orders.saveAndFlush(first);
        conflict(trip,target(pickup.read(trip).rows().get(0),1));
        assertThat(taken(first)).isZero();
    }

    @Test void simultaneousTargetsUseOneLockedSnapshot() throws Exception {
        var order = order(trip,23,0);
        orders.saveAndFlush(order);
        var row = pickup.read(trip).rows().get(0);
        var barrier = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var jobs = List.of(8,15).stream().map(count -> pool.submit(() -> {
                login(1000);
                try {
                    barrier.await(10,TimeUnit.SECONDS);
                    pickup.save(trip,target(row,count));
                    return "saved";
                } catch (ApiException ex) { return ex.getErrorCode().name(); }
                finally { clear(); }
            })).toList();
            assertThat(List.of(jobs.get(0).get(20,TimeUnit.SECONDS),jobs.get(1).get(20,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("saved","INVALID_STATUS");
            assertThat(taken(order)).isIn(8,15);
        } finally { pool.shutdownNow(); }
    }
}

package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.model.OrderLineRef.Key;
import com.bobbuy.repository.ChatMessageRepository;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.security.RoleInjectionFilter;
import com.bobbuy.service.MerchantRequests.*;
import com.bobbuy.service.RequestLineBridge.Withdraw;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:b4_requests;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@AutoConfigureMockMvc
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql","/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V71__merchant_operation_receipt.sql","/db/migration/V75__merchant_request_units.sql"})
class MerchantRequestsTest {
    @Autowired MerchantRequests service;
    @Autowired RequestLineBridge bridge;
    @Autowired OrderLineReferences refs;
    @Autowired ChatMessageRepository messages;
    @Autowired OrderHeaderRepository orders;
    @Autowired BobbuyStore store;
    @Autowired JdbcClient db;
    @Autowired TransactionTemplate tx;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    private final UUID profile = UUID.randomUUID();
    private String product;

    private void login(long merchant) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            String.valueOf(merchant),null,List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }

    @BeforeEach void seed() {
        store.seed();
        login(1000);
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'B4')")
            .param(profile).update();
        product = store.listProducts().stream().filter(p -> Long.valueOf(1000).equals(p.getMerchantId()))
            .findFirst().orElseThrow().getId();
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private Create manual(int quantity) { return new Create(profile,product,"box",quantity,"counter",null,null); }
    private Receipt change(Action action, Selection... units) {
        return service.change(UUID.randomUUID(),new Change(action,List.of(units),"synthetic"));
    }

    @Test void noTripPartialContinuationAndIsolation() {
        UUID key = UUID.randomUUID();
        var original = service.create(key,manual(3));
        assertThat(service.create(key,manual(3))).isEqualTo(original);
        assertThatThrownBy(() -> service.create(key,manual(2))).isInstanceOf(MerchantOperations.Conflict.class);
        var first = original.units().get(0);
        var second = original.units().get(1);
        var active = change(Action.START,first,second);
        var one = active.units().get(0);
        var two = active.units().get(1);
        UUID id = one.requestUnitId();
        var before = service.get(id);
        assertThat(before.requestedAt()).isNull();
        assertThat(before.recordedAt()).isNotNull();
        assertThatThrownBy(() -> change(Action.CANCEL,one,one)).isInstanceOf(ApiException.class);
        var shortage = change(Action.SHORTAGE,one).units().get(0);
        assertThatThrownBy(() -> change(Action.CANCEL,two,one)).isInstanceOf(Conflict.class);
        assertThat(service.get(two.requestUnitId()).state()).isEqualTo(State.ACTIVE);
        change(Action.CANCEL,two);
        var next = change(Action.START,shortage).units().get(0);
        assertThat(service.get(id).executionId()).isNotEqualTo(before.executionId());
        change(Action.RETURN,next);
        assertThat(service.get(id).recordedAt()).isEqualTo(before.recordedAt());
        assertThat(service.history(id)).extracting(Event::action)
            .containsExactly("CREATE","START","SHORTAGE","START","RETURN");
        assertThat(service.list(State.PENDING,profile,0)).hasSize(2);
        assertThat(service.list(State.CANCELLED,profile,0)).hasSize(1);
        login(1002);
        assertThatThrownBy(() -> service.get(id)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.history(id)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.result("create",key)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.create(UUID.randomUUID(),manual(1))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> change(Action.START,original.units().get(2))).isInstanceOf(ApiException.class);
        assertThat(service.list(State.PENDING,null,0)).isEmpty();
        clear();
        assertThatThrownBy(() -> service.list(State.PENDING,null,0)).isInstanceOf(ApiException.class);
    }

    @Test void noCustomerHttpAndOperationRecovery() throws Exception {
        String base = "/api/merchant/requests";
        UUID key = UUID.randomUUID();
        var body = new Create(null,product,"box",1,"note",LocalDateTime.of(2026,12,21,9,15),null);
        var response = mvc.perform(post(base).header(RoleInjectionFilter.ROLE_HEADER,"AGENT")
            .header(RoleInjectionFilter.USER_HEADER,"1000").header("X-Operation-Id",key)
            .contentType("application/json").content(json.writeValueAsBytes(body)))
            .andExpect(status().isOk()).andReturn().getResponse();
        login(1000);
        var receipt = service.result("create",key);
        assertThat(json.treeToValue(json.readTree(response.getContentAsByteArray()).get("data"),Receipt.class))
            .isEqualTo(receipt);
        var unit = service.get(receipt.units().get(0).requestUnitId());
        assertThat(unit.profileId()).isNull();
        assertThat(unit.requestedAt()).isEqualTo(body.requestedAt());
        assertThat(unit.source()).isNull();
    }

    private Trip trip() {
        return store.createTrip(new Trip(null,1000L,"B4",LocalDate.now().plusDays(1),TripStatus.PUBLISHED,null));
    }

    @Test void messageTimePartialFulfillmentRetryAndReverse() {
        var m = new ChatMessage(null,"1001","1000","synthetic","TEXT",null);
        m.setCreatedAt(LocalDateTime.of(2026,12,21,9,15));
        m.setTripId(trip().getId());
        long message = messages.saveAndFlush(m).getId();
        var input = new Create(profile,product,"box",3,"fragment",null,message);
        var units = service.create(UUID.randomUUID(),input).units();
        assertThatThrownBy(() -> service.create(UUID.randomUUID(),input)).isInstanceOf(Conflict.class);
        var matches = units.stream().limit(2).map(u -> new Match(u,UUID.randomUUID(),1)).toList();
        var allocate = new Allocation(matches,false,"purchase");
        AtomicInteger calls = new AtomicInteger();
        Inventory inventory = (merchant,locked,request) -> {
            assertThat(merchant).isEqualTo(1000);
            assertThat(locked).allSatisfy(u -> {
                assertThat(u.profileId()).isEqualTo(profile);
                assertThat(u.requestedAt()).isEqualTo(m.getCreatedAt());
                assertThat(u.messageId()).isEqualTo(message);
            });
            calls.incrementAndGet();
        };
        UUID key = UUID.randomUUID();
        tx.executeWithoutResult(t -> {
            service.allocate(key,allocate,inventory);
            t.setRollbackOnly();
        });
        assertThat(service.list(State.PENDING,profile,0)).hasSize(3);
        assertThatThrownBy(() -> service.result("allocate",key)).isInstanceOf(ApiException.class);
        var done = tx.execute(t -> service.allocate(key,allocate,inventory));
        tx.executeWithoutResult(t -> assertThat(service.allocate(key,allocate,inventory)).isEqualTo(done));
        assertThat(calls).hasValue(2);
        assertThat(service.list(State.PENDING,profile,0)).hasSize(1);
        assertThat(service.list(State.FULFILLED,profile,0)).hasSize(2);
        assertThatThrownBy(() -> change(Action.CANCEL,done.units().get(0))).isInstanceOf(Conflict.class);
        var restored = new Match(new Selection(units.get(0).requestUnitId(),2),matches.get(0).stockUnitId(),2);
        tx.executeWithoutResult(t -> service.allocate(UUID.randomUUID(),
            new Allocation(List.of(restored),true,"reassign"),inventory));
        assertThat(service.list(State.PENDING,profile,0)).hasSize(2);
        assertThat(service.history(restored.unit().requestUnitId())).extracting(Event::stockUnitId)
            .containsExactly(null,restored.stockUnitId(),restored.stockUnitId());
    }

    @Test void competingStartsHaveOneWinner() throws Exception {
        var unit = service.create(UUID.randomUUID(),manual(1)).units().get(0);
        var pool = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        Callable<Boolean> attempt = () -> {
            login(1000);
            try {
                barrier.await(5,TimeUnit.SECONDS);
                change(Action.START,unit);
                return true;
            } catch (Conflict stale) { return false; }
            finally { clear(); }
        };
        try {
            var left = pool.submit(attempt);
            var right = pool.submit(attempt);
            assertThat(List.of(left.get(10,TimeUnit.SECONDS),right.get(10,TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(true,false);
            assertThat(service.history(unit.requestUnitId())).hasSize(2);
        } finally { pool.shutdownNow(); }
    }

    @Test void existingLineExcludesPurchasedAndOtherReservations() {
        var order = new OrderHeader(UUID.randomUUID().toString(),1001L,trip().getId());
        order.setMerchantProfileId(profile);
        var line = new OrderLine(product,"B4","box",5,10);
        line.setSaleUnit("box");
        line.setPurchasedQuantity(3);
        order.addLine(line);
        var saved = store.upsertOrder(order);
        Key source = new Key(saved.getId(),saved.getLines().get(0).getId());
        tx.executeWithoutResult(t -> refs.registerDraft(source.orderId(),UUID.randomUUID(),Map.of(source.lineId(),"a")));
        var writer = new RequestLineBridge.Writer() {
            public int additionalReserved(Key id) { return 1; }
            public void removeUnbought(Withdraw input) {
                var locked = orders.findById(source.orderId()).orElseThrow();
                locked.getLines().get(0).setQuantity(4);
                orders.saveAndFlush(locked);
            }
        };
        var excess = new Withdraw(source,saved.getOrderRevision(),2,"shortage",null);
        assertThatThrownBy(() -> tx.execute(t -> bridge.withdraw(UUID.randomUUID(),excess,writer)))
            .isInstanceOf(Conflict.class);
        var input = new Withdraw(source,saved.getOrderRevision(),1,"shortage",null);
        UUID key = UUID.randomUUID();
        Receipt receipt = tx.execute(t -> bridge.withdraw(key,input,writer));
        tx.executeWithoutResult(t -> assertThat(bridge.withdraw(key,input,writer)).isEqualTo(receipt));
        assertThatThrownBy(() -> tx.execute(t -> bridge.withdraw(UUID.randomUUID(),input,writer)))
            .isInstanceOf(Conflict.class);
        assertThat(service.get(receipt.units().get(0).requestUnitId()).source()).isEqualTo(source);
        assertThat(service.list(State.PENDING,profile,0)).hasSize(1);
        var after = orders.findById(source.orderId()).orElseThrow().getLines().get(0);
        assertThat(after.getQuantity()).isEqualTo(4);
        assertThat(after.getPurchasedQuantity()).isEqualTo(3);
    }
}

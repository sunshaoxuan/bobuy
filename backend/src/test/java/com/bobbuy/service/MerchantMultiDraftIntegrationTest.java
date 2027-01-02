package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.security.RoleInjectionFilter;
import com.bobbuy.service.MerchantMultiDrafts.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:multi_drafts;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@AutoConfigureMockMvc
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql", "/db/migration/V94__legacy_order_draft_content.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V73__merchant_multi_draft.sql"})
class MerchantMultiDraftIntegrationTest {
    private static final String BASE = "/api/merchant/multi-drafts";
    @Autowired JdbcClient db;
    @Autowired MerchantMultiDrafts drafts;
    @Autowired BobbuyStore store;
    @Autowired TransactionTemplate tx;
    @Autowired OrderHeaderRepository orders;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    private final UUID profile = UUID.randomUUID();
    private final UUID fragment = UUID.randomUUID();
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final UUID third = UUID.randomUUID();
    private String product;
    private String currency;

    @BeforeEach void seed() {
        store.seed();
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Synthetic')")
            .param(profile).update();
        var p = store.listProducts().stream().filter(it -> Long.valueOf(1000).equals(it.getMerchantId()))
            .findFirst().orElseThrow();
        product = p.getId();
        currency = p.getCurrency();
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private void login() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "1000", null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }

    private Content content(int quantity) {
        return new Content(Source.PASTE, currency, List.of(new Fragment(fragment, "synthetic original")), List.of(
            new Line(first, List.of(fragment), product, "large", quantity, "box", Pricing.MANUAL,
                new BigDecimal("1280"), Match.MATCHED),
            new Line(second, List.of(fragment), null, "small", 2, "bag", Pricing.PENDING, null, Match.UNMATCHED),
            new Line(third, List.of(), product, null, 3, "box", Pricing.DEFAULT, null, Match.REVIEW)));
    }

    private JsonNode call(MockHttpServletRequestBuilder request, int merchant, int code) throws Exception {
        var response = mvc.perform(request.header(RoleInjectionFilter.ROLE_HEADER,"AGENT")
            .header(RoleInjectionFilter.USER_HEADER,String.valueOf(merchant))).andExpect(status().is(code))
            .andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
    }

    private JsonNode write(MockHttpServletRequestBuilder request, UUID key, Object input, int code) throws Exception {
        return call(request.header("X-Operation-Id",key).contentType("application/json")
            .content(json.writeValueAsBytes(input)), 1000, code);
    }

    @Test void restoreEditVoidAndReplay() throws Exception {
        UUID key = UUID.randomUUID();
        Create create = new Create(profile, null, content(1));
        call(post(BASE).contentType("application/json").content(json.writeValueAsBytes(create)),1000,400);
        write(post(BASE),UUID.randomUUID(),new Create(profile,null,content(0)),400);
        var receipt = write(post(BASE), key, create, 200).get("data");
        String path = BASE + "/" + receipt.get("draftId").asText();
        assertThat(write(post(BASE), key, create, 200).get("data")).isEqualTo(receipt);
        write(post(BASE), key, new Create(profile, null, content(4)), 409);
        assertThat(call(get(BASE+"?profileId="+profile),1000,200).get("data").size()).isOne();
        assertThat(call(get("/api/merchant/order-drafts"),1000,200).get("data").size()).isZero();
        var saved = call(get(path),1000,200).get("data");
        assertThat(saved.path("tripId").asText("")).isEmpty();
        assertThat(json.treeToValue(saved.get("content"),Content.class)).isEqualTo(content(1));
        UUID edit = UUID.randomUUID();
        var change = new Edit(1,content(4));
        write(put(path),edit,change,200);
        write(put(path),edit,change,200);
        assertThat(write(put(path),UUID.randomUUID(),change,409).get("errorCode").asText()).isEqualTo("DRAFT_REVISION");
        assertThat(json.treeToValue(call(get(path),1000,200).at("/data/content"),Content.class)).isEqualTo(content(4));
        UUID cancel = UUID.randomUUID();
        write(post(path+"/void"),cancel,new VoidInput(2," "),400);
        write(post(path+"/void"),cancel,new VoidInput(2,"duplicate"),200);
        write(post(path+"/void"),cancel,new VoidInput(2,"duplicate"),200);
        write(put(path),UUID.randomUUID(),new Edit(3,content(5)),409);
        var closed = call(get(path),1000,200).get("data");
        assertThat(closed.path("voidReason").asText()).isEqualTo("duplicate");
        assertThat(closed.path("voidBy").asLong()).isEqualTo(1000);
        assertThat(closed.path("voidAt").asText()).isNotEmpty();
        assertThat(call(get(BASE+"?state=VOIDED&profileId="+profile),1000,200).get("data").size()).isOne();
        assertThat(call(get(BASE+"/operations/create/"+key),1000,200).get("data")).isEqualTo(receipt);
        assertThat(db.sql("select result_json from bb_merchant_operation_receipt where operation_id=?")
            .param(key).query(String.class).single()).doesNotContain("synthetic original");
        call(get(path),1002,403);
        call(get(BASE+"/operations/create/"+key),1002,404);
        call(post(BASE).header("X-Operation-Id",UUID.randomUUID()).contentType("application/json")
            .content(json.writeValueAsBytes(create)),1002,403);
    }

    @Test void invalidLinesAndFrozenTrip() throws Exception {
        var trip = store.createTrip(new Trip(null,1000L,"test",LocalDate.now().plusDays(1),TripStatus.PUBLISHED,null));
        UUID key = UUID.randomUUID();
        var input = new Create(profile,trip.getId(),content(1));
        String path = BASE+"/"+write(post(BASE),key,input,200).at("/data/draftId").asText();
        write(put(path),UUID.randomUUID(),new Edit(1,content(0)),400);
        var lines = content(1).lines();
        write(put(path),UUID.randomUUID(),new Edit(1,new Content(Source.PASTE,currency,List.of(),lines)),400);
        write(put(path),UUID.randomUUID(),new Edit(1,new Content(Source.PASTE,currency,List.of(),
            List.of(lines.get(2),lines.get(2)))),400);
        currency = "XXX";
        write(put(path),UUID.randomUUID(),new Edit(1,content(1)),400);
        product = "outside-authorized-catalog";
        write(put(path),UUID.randomUUID(),new Edit(1,content(1)),403);
        db.sql("update bb_trip set status='SETTLED' where id=?").param(trip.getId()).update();
        write(post(BASE),key,input,200);
        write(post(BASE),UUID.randomUUID(),input,400);
        write(put(path),UUID.randomUUID(),new Edit(1,input.content()),400);
        write(post(path+"/void"),UUID.randomUUID(),new VoidInput(1,"closed"),400);
        assertThat(call(get(path),1000,200).at("/data/revision").asInt()).isOne();
    }

    @Test void rollbackAndEmptyDraft() {
        login();
        UUID key = UUID.randomUUID();
        var input = new Create(profile,null,new Content(Source.MANUAL,currency,List.of(),List.of()));
        tx.executeWithoutResult(t -> {
            drafts.create(key,input);
            t.setRollbackOnly();
        });
        assertThat(drafts.list(State.DRAFT,profile)).isEmpty();
        assertThatThrownBy(() -> drafts.result("create",key)).isInstanceOf(ApiException.class);
        UUID id = drafts.create(key,input).draftId();
        assertThatThrownBy(() -> tx.executeWithoutResult(t -> drafts.lockForSubmission(id,1)))
            .isInstanceOf(ApiException.class);
        drafts.voidDraft(UUID.randomUUID(),id,new VoidInput(1,"empty"));
        assertThatThrownBy(() -> tx.executeWithoutResult(t -> drafts.lockForSubmission(id,2)))
            .isInstanceOf(Conflict.class);
    }

    @Test void concurrentVoidCannotOverwriteLockedSubmission() throws Exception {
        login();
        UUID id = drafts.create(UUID.randomUUID(),new Create(profile,null,content(1))).draftId();
        var order = new OrderHeader("synthetic-"+id,null,null);
        order.setId(870073L);
        order.setMerchantProfileId(profile);
        order.setStatus(OrderStatus.NEW);
        long orderId = orders.saveAndFlush(order).getId();
        var locked = new CountDownLatch(1);
        var attempting = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var submit = pool.submit(() -> {
                login();
                return tx.execute(t -> {
                    drafts.lockForSubmission(id,1);
                    locked.countDown();
                    await(attempting);
                    return drafts.markSubmitted(id,1,orderId);
                });
            });
            var cancel = pool.submit(() -> {
                login();
                await(locked);
                attempting.countDown();
                return drafts.voidDraft(UUID.randomUUID(),id,new VoidInput(1,"competing"));
            });
            assertThat(submit.get(10,TimeUnit.SECONDS).state()).isEqualTo(State.SUBMITTED);
            assertThatThrownBy(() -> cancel.get(10,TimeUnit.SECONDS)).hasRootCauseInstanceOf(Conflict.class);
        } finally {
            pool.shutdownNow();
        }
        assertThat(drafts.get(id).orderId()).isEqualTo(orderId);
        assertThat(drafts.get(id).voidReason()).isNull();
    }

    private void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(5,TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}

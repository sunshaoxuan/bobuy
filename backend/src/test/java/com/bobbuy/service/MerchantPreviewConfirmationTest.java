package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.security.RoleInjectionFilter;
import com.bobbuy.service.MerchantPreviewConfirmation.*;
import com.bobbuy.service.MerchantMultiDrafts.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:b3_confirm;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@AutoConfigureMockMvc
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V75__merchant_request_units.sql","/db/migration/V80__merchant_preview_confirmation.sql"})
class MerchantPreviewConfirmationTest {
    @Autowired MerchantPreview previews;
    @Autowired MerchantPreviewConfirmation service;
    @Autowired MerchantMultiDrafts drafts;
    @Autowired BobbuyStore store;
    @Autowired ProductRepository products;
    @Autowired OrderHeaderRepository orders;
    @Autowired JdbcClient db;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockBean LlmGateway model;
    final UUID profile = UUID.randomUUID();
    final UUID key = UUID.randomUUID();
    Product product;
    Long trip;

    @BeforeEach void seed() {
        store.seed();
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Synthetic')")
            .param(profile).update();
        trip = store.createTrip(new Trip(null,1000L,"B3",LocalDate.now().plusDays(2),TripStatus.PUBLISHED,null)).getId();
        product = products.findByMerchantId(1000L).get(0);
        product.setCartEnabled(true);
        product.setVisibilityStatus(ProductVisibility.PUBLIC);
        product.setOrderMethod(OrderMethod.PRE_ORDER);
        product.setCurrency("JPY");
        product.setName(Map.of("zh","合成草莓"));
        product.setCatalogData(new ProductCatalogData(Map.of("ja-JP","large"),null,"盒",List.of(),null,null,null,null));
        product.setSale(new ProductSale(BigDecimal.valueOf(980),"JPY","盒",null,null,1L,1000L,Instant.now(),true));
        products.saveAndFlush(product);
        login();
    }

    private void login() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "1000", null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private Input preview(Long id, String text) {
        var request = new MerchantPreview.Request(profile,id == null ? null : trip,id,text,null);
        return reparse(request,previews.registerPaste(UUID.randomUUID(),request));
    }

    private Input reparse(MerchantPreview.Request request, UUID event) {
        return new Input(true,previews.preview(new MerchantPreview.Request(request.profileId(),request.tripId(),
            request.orderId(),request.text(),null,event)));
    }

    private Long order(int bought) {
        var order = new OrderHeader(key.toString(),null,trip);
        order.setId(trip+880000L);
        order.setMerchantProfileId(profile);
        var line = new OrderLine(product.getId(),"合成草莓","盒",2,980);
        line.setId(trip+990000L);
        line.setPurchasedQuantity(bought);
        order.addLine(line);
        return orders.saveAndFlush(order).getId();
    }

    @Test void sameTextSeparateEvents() throws Exception {
        var request = new MerchantPreview.Request(profile,null,null,"合成草莓两盒",null);
        var registration = UUID.randomUUID();
        var response = mvc.perform(post("/api/merchant/order-preview/paste-events")
            .header(RoleInjectionFilter.ROLE_HEADER,"AGENT").header(RoleInjectionFilter.USER_HEADER,"1000")
            .header("X-Operation-Id",registration).contentType("application/json")
            .content(json.writeValueAsBytes(request))).andExpect(status().isOk()).andReturn().getResponse();
        login();
        UUID event = UUID.fromString(json.readTree(response.getContentAsByteArray()).at("/data/pasteEventId").asText());
        assertThat(previews.registerPaste(registration,request)).isEqualTo(event);
        var first = reparse(request,event);
        var next = preview(null,request.text());
        assertThat(reparse(request,event)).isEqualTo(first);
        assertThat(next.expected().originals()).isNotEqualTo(first.expected().originals());
        var receipt = service.confirm(key,first);
        assertThat(service.confirm(key,first)).isEqualTo(receipt);
        assertThatThrownBy(() -> service.confirm(UUID.randomUUID(),reparse(request,event))).hasMessage("SOURCE_USED");
        assertThat(service.confirm(UUID.randomUUID(),next).draftId()).isNotEqualTo(receipt.draftId());
        assertThat(drafts.list(State.DRAFT,profile)).hasSize(2);
    }

    @Test void eventCannotBeInventedOrRetargeted() throws Exception {
        var request = new MerchantPreview.Request(profile,null,null,"合成草莓两盒",null);
        var changed = new MerchantPreview.Request(profile,null,null,"合成草莓三盒",null);
        UUID event = previews.registerPaste(UUID.randomUUID(),request);
        assertThatThrownBy(() -> previews.registerPaste(event,changed)).isInstanceOf(MerchantOperations.Conflict.class);
        assertThatThrownBy(() -> reparse(changed,event)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> reparse(new MerchantPreview.Request(profile,trip,null,request.text(),null),event))
            .isInstanceOf(ApiException.class);
        var legacy = new Input(true,previews.preview(request));
        assertThatThrownBy(() -> service.confirm(key,legacy)).isInstanceOf(ApiException.class);
        String payload = json.writeValueAsString(reparse(request,event));
        assertThatThrownBy(() -> service.confirm(key,json.readValue(payload.replace(event.toString(),
            UUID.randomUUID().toString()),Input.class))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.confirm(key,json.readValue(payload.replace(request.text(),changed.text()),
            Input.class))).isInstanceOf(ApiException.class);
        assertThat(drafts.list(State.DRAFT,profile)).isEmpty();
    }

    @Test void draftReplayAndManualEdit() throws Exception {
        var input = preview(null,"合成草莓两盒，再加一盒");
        var res = mvc.perform(post("/api/merchant/order-preview/confirm").header(RoleInjectionFilter.ROLE_HEADER,"AGENT")
            .header(RoleInjectionFilter.USER_HEADER,"1000").header("X-Operation-Id",key)
            .contentType("application/json").content(json.writeValueAsBytes(input))).andExpect(status().isOk())
            .andReturn().getResponse();
        login();
        var receipt = json.treeToValue(json.readTree(res.getContentAsByteArray()).get("data"),
            MerchantPreviewConfirmation.Receipt.class);
        var draft = drafts.get(receipt.draftId());
        var line = draft.content().lines().get(0);
        assertThat(line.quantity()).isEqualTo(3);
        assertThat(line.fragmentIds()).containsExactlyElementsOf(input.expected().fragments().stream()
            .map(MerchantPreview.Fragment::fragmentId).toList());
        assertThat(service.history(key).evidence()).isEqualTo(input.expected());
        drafts.edit(UUID.randomUUID(),receipt.draftId(),new Edit(1,new Content(Source.MANUAL,"JPY",List.of(),List.of())));
        assertThat(service.confirm(key,input)).isEqualTo(receipt);
        assertThat(drafts.get(receipt.draftId()).content().lines()).isEmpty();
        assertThatThrownBy(() -> service.confirm(UUID.randomUUID(),input)).hasMessage("SOURCE_USED");
        assertThat(drafts.list(State.DRAFT,profile)).hasSize(1);
    }

    @Test void concurrentDistinctOperations() throws Exception {
        var input = preview(null,"合成草莓两盒");
        var pool = Executors.newFixedThreadPool(2);
        var start = new CyclicBarrier(2);
        Callable<String> call = () -> {
            login();
            try {
                start.await(10,TimeUnit.SECONDS);
                service.confirm(UUID.randomUUID(),input);
                return "OK";
            } catch (Review r) { return r.getMessage(); }
            finally { clear(); }
        };
        try {
            var a = pool.submit(call);
            var b = pool.submit(call);
            assertThat(List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder("OK","SOURCE_USED");
            assertThat(drafts.list(State.DRAFT,profile)).hasSize(1);
        } finally { pool.shutdownNow(); }
    }

    @Test void legacyAmendAndStale() {
        Long id = order(0);
        var input = preview(id,"合成草莓再加一盒");
        var receipt = service.confirm(key,input);
        assertThat(receipt.revision()).isGreaterThan(input.expected().orderRevision());
        assertThat(service.confirm(key,input)).isEqualTo(receipt);
        assertThatThrownBy(() -> service.confirm(UUID.randomUUID(),input)).hasMessage("PREVIEW_CHANGED");
        assertThat(orders.findById(id).orElseThrow().getLines().get(0).getQuantity()).isEqualTo(3);
        assertThatThrownBy(() -> service.confirm(UUID.randomUUID(),
            reparse(new MerchantPreview.Request(profile,trip,id,"合成草莓再加一盒",null),input.expected().pasteEventId())))
            .hasMessage("SOURCE_USED");
        assertThat(orders.findById(id).orElseThrow().getLines().get(0).getQuantity()).isEqualTo(3);
    }

    @Test void preservePurchase() {
        Long id = order(1);
        var input = preview(id,"合成草莓一共一盒");
        assertThat(input.expected().fragments().get(0).changes().get(0).remaining()).isZero();
        assertThatThrownBy(() -> service.confirm(key,input)).hasMessage("PURCHASE_OR_PRICING_REVIEW");
        var line = orders.findById(id).orElseThrow().getLines().get(0);
        assertThat(line.getQuantity()).isEqualTo(2);
        assertThat(line.getPurchasedQuantity()).isOne();
        assertThatThrownBy(() -> service.history(key)).isInstanceOf(ApiException.class);
    }

    @Test void wrongCustomerCandidateAndFrozen() throws Exception {
        Long id = order(0);
        var input = preview(id,"合成草莓一共一盒");
        var other = UUID.randomUUID();
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Synthetic')")
            .param(other).update();
        var node = json.valueToTree(input);
        ((com.fasterxml.jackson.databind.node.ObjectNode) node.get("expected")).put("profileId",other.toString());
        assertThatThrownBy(() -> service.confirm(key,json.treeToValue(node,Input.class))).isInstanceOf(ApiException.class);
        var tampered = json.readValue(json.writeValueAsString(input).replace(product.getId(),"foreign-sku"),Input.class);
        assertThatThrownBy(() -> service.confirm(key,tampered)).hasMessage("PREVIEW_CHANGED");
        assertThatThrownBy(() -> service.confirm(key,new Input(false,input.expected()))).isInstanceOf(ApiException.class);
        db.sql("update bb_trip set status='COMPLETED' where id=?").param(trip).update();
        assertThatThrownBy(() -> service.confirm(key,input)).isInstanceOf(ApiException.class);
    }

    @Test void messageReplay() {
        Long account = db.sql("select min(id) from bb_user where id<>1000").query(Long.class).single();
        db.sql("update bb_merchant_customer_profile set account_id=? where id=?").params(account,profile).update();
        db.sql("insert into bb_chat_message(id,trip_id,sender_id,type,content) values (880080,?,?,'TEXT','合成草莓两盒')")
            .params(trip,account.toString()).update();
        var request = new MerchantPreview.Request(profile,trip,null,null,List.of(880080L,880080L));
        var input = new Input(true,previews.preview(request));
        var receipt = service.confirm(key,input);
        assertThat(drafts.get(receipt.draftId()).content().lines().get(0).quantity()).isEqualTo(2);
        assertThat(service.history(key).evidence().originals().get(0).messageId()).isEqualTo(880080L);
        assertThatThrownBy(() -> service.confirm(UUID.randomUUID(),input)).hasMessage("SOURCE_USED");
        db.sql("update bb_merchant_customer_profile set account_id=null where id=?").param(profile).update();
        assertThatThrownBy(() -> service.history(key)).isInstanceOf(ApiException.class);
    }

    @Test void missingPriceAndSubmittedDraft() {
        Long id = order(0);
        var saved = orders.findById(id).orElseThrow();
        saved.getLines().get(0).setUnitPrice(0);
        orders.saveAndFlush(saved);
        var input = preview(id,"合成草莓一共一盒");
        assertThatThrownBy(() -> service.confirm(key,input)).hasMessage("PRICE_REVIEW");
        db.sql("""
            insert into bb_merchant_multi_draft(id,merchant_id,profile_id,trip_id,state,content_json,order_id)
            values(?,1000,?,?,'SUBMITTED','{}',?)
            """).params(UUID.randomUUID(),profile,trip,id).update();
        assertThatThrownBy(() -> service.confirm(key,input)).hasMessage("PURCHASE_OR_PRICING_REVIEW");
    }

    @Test void billedOrder() {
        Long id = order(0);
        var saved = orders.findById(id).orElseThrow();
        saved.setBillingConfirmedAt(LocalDateTime.now());
        orders.saveAndFlush(saved);
        assertThatThrownBy(() -> service.confirm(key,preview(id,"合成草莓一共一盒")))
            .hasMessage("PURCHASE_OR_PRICING_REVIEW");
    }
}

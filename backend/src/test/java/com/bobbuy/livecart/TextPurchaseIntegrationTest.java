package com.bobbuy.livecart;

import com.bobbuy.api.BobbuyApplication;
import com.bobbuy.model.OrderHeader;
import com.bobbuy.model.OrderStatus;
import com.bobbuy.model.Product;
import com.bobbuy.model.ProductVisibility;
import com.bobbuy.model.Role;
import com.bobbuy.model.Trip;
import com.bobbuy.model.TripStatus;
import com.bobbuy.model.User;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.repository.TripRepository;
import com.bobbuy.repository.UserRepository;
import com.bobbuy.security.JwtTokenService;
import com.bobbuy.service.LlmGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BobbuyApplication.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:live_cart_text;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
    "bobbuy.security.header-auth.enabled=false",
    "bobbuy.seed.enabled=false",
    "bobbuy.seed.force-reset-on-invoke=false"
})
@AutoConfigureMockMvc
class TextPurchaseIntegrationTest {
    private static final long AGENT = 91021101L;
    private static final long CUSTOMER = 91021102L;
    private static boolean schemaReady;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired ProductRepository products;
    @Autowired TripRepository trips;
    @Autowired OrderHeaderRepository orders;
    @Autowired JwtTokenService tokens;
    @MockBean LlmGateway llm;

    private String customerToken;
    private String agentToken;
    private String greenId;
    private String milkId;

    @BeforeEach
    void fixtures() {
        if (!schemaReady) {
            createSchema();
            schemaReady = true;
        }
        jdbc.update("delete from bb_live_cart_line_candidate");
        jdbc.update("delete from bb_live_cart_event");
        jdbc.update("delete from bb_live_cart_line");
        jdbc.update("delete from bb_live_cart_request_batch");
        jdbc.update("delete from bb_live_cart_settlement");
        jdbc.update("delete from bb_live_cart");
        saveUser(AGENT, Role.AGENT);
        saveUser(CUSTOMER, Role.CUSTOMER);
        customerToken = tokens.createAccessToken(users.findById(CUSTOMER).orElseThrow());
        agentToken = tokens.createAccessToken(users.findById(AGENT).orElseThrow());
        greenId = saveProduct("green", "绿心猕猴桃");
        milkId = saveProduct("milk", "牛奶");
        when(llm.generate(any(), isNull(), isNull())).thenReturn(Optional.empty());
    }

    @Test
    void splitsVagueTextMatchesTheCatalogAndSkipsItemsAlreadyInTheCart() throws Exception {
        when(llm.generate(any(), isNull(), isNull())).thenReturn(Optional.of("""
            [{"fragment":"黄心猕猴桃两箱","name":"黄心猕猴桃","quantity":2,"unit":"箱","quantityConfirmed":true,"hints":["猕猴桃"]},
             {"fragment":"草莓一盒","name":"草莓","quantity":1,"unit":"盒","hints":[]}]
            """));
        JsonNode first = postCustomer("黄心猕猴桃两箱，草莓一盒", true, 0);
        assertThat(first.get("alreadyPresent")).isEmpty();
        JsonNode lines = first.get("cart").get("openLines");
        assertThat(lines).hasSize(2);
        JsonNode kiwi = lineNamed(lines, "黄心猕猴桃");
        assertThat(kiwi.get("productId").asText()).isEqualTo(greenId);
        assertThat(kiwi.get("quantity").asInt()).isEqualTo(2);
        JsonNode berry = lineNamed(lines, "草莓");
        assertThat(berry.get("productId").isNull()).isTrue();
        assertThat(berry.path("candidates").size()).isZero();

        saveProduct("red", "红心猕猴桃");
        when(llm.generate(any(), isNull(), isNull())).thenReturn(Optional.of("""
            [{"fragment":"猕猴桃","name":"猕猴桃","quantity":1,"hints":[]},{"fragment":"牛奶","name":"牛奶","quantity":1,"hints":[]},{"fragment":"黄心猕猴桃","name":"黄心猕猴桃","quantity":1,"hints":[]}]
            """));
        JsonNode second = postCustomer("猕猴桃，牛奶，黄心猕猴桃", true, first.get("cart").get("version").asLong());
        assertThat(second.get("alreadyPresent")).hasSize(1);
        assertThat(second.get("alreadyPresent").get(0).get("requestedName").asText()).isEqualTo("黄心猕猴桃");
        JsonNode open = second.get("cart").get("openLines");
        assertThat(open).hasSize(4);
        assertThat(lineNamed(open, "猕猴桃").get("candidates")).hasSize(2);
        assertThat(lineNamed(open, "牛奶").get("productId").asText()).isEqualTo(milkId);
        assertThat(jdbc.queryForObject("select count(*) from bb_live_cart where customer_id=?", Integer.class, CUSTOMER)).isEqualTo(1);
    }

    @Test
    void failedRecognitionWritesNothingAndTheBuyerCanTargetACartOrOrder() throws Exception {
        UUID failed = UUID.randomUUID();
        mvc.perform(post("/api/cart/text-requests").header("Authorization", "Bearer " + customerToken)
                .contentType(MediaType.APPLICATION_JSON).content(body(failed, "草莓", true, 0L, AGENT, null)))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CART_REQUEST_RECOGNITION_FAILED"));
        assertThat(jdbc.queryForObject("select count(*) from bb_live_cart", Integer.class)).isZero();

        when(llm.generate(any(), isNull(), isNull())).thenReturn(Optional.of("[{\"fragment\":\"牛奶\",\"name\":\"牛奶\",\"quantity\":1,\"hints\":[]}]"));
        JsonNode seeded = postCustomer("牛奶", true, 0);
        long cartId = seeded.get("cart").get("id").asLong();
        when(llm.generate(any(), isNull(), isNull())).thenReturn(Optional.of("[{\"fragment\":\"绿心猕猴桃\",\"name\":\"绿心猕猴桃\",\"quantity\":1,\"hints\":[]}]"));
        JsonNode byCart = json.readTree(mvc.perform(post("/api/merchant/live-carts/" + cartId + "/text-requests")
                .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
                .content(body(UUID.randomUUID(), "绿心猕猴桃", true, seeded.get("cart").get("version").asLong(), null, null)))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(byCart.get("cart").get("customerName").asText()).isEqualTo("Text customer");
        assertThat(lineNamed(byCart.get("cart").get("openLines"), "绿心猕猴桃").get("productId").asText()).isEqualTo(greenId);

        Trip trip = trips.saveAndFlush(new Trip(91021110L, AGENT, "Tokyo", LocalDate.parse("2026-11-21"), TripStatus.PUBLISHED, LocalDateTime.now()));
        OrderHeader order = new OrderHeader("TEXT-91021110", CUSTOMER, trip.getId());
        order.setId(91021110L);
        order.setStatus(OrderStatus.NEW);
        orders.saveAndFlush(order);
        when(llm.generate(any(), isNull(), isNull())).thenReturn(Optional.of("[{\"fragment\":\"草莓\",\"name\":\"草莓\",\"quantity\":1,\"hints\":[]}]"));
        mvc.perform(post("/api/merchant/live-carts/text-requests")
                .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
                .content(body(UUID.randomUUID(), "草莓", true, 0L, null, 91021110L)))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_VERSION_CONFLICT"));
        JsonNode byOrder = json.readTree(mvc.perform(post("/api/merchant/live-carts/text-requests")
                .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
                .content(body(UUID.randomUUID(), "草莓", true, null, null, 91021110L)))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode placeholder = lineNamed(byOrder.get("cart").get("openLines"), "草莓");
        assertThat(placeholder.get("productId").isNull()).isTrue();
        long lineId = placeholder.get("id").asLong();
        long version = byOrder.get("cart").get("version").asLong();
        JsonNode temporary = json.readTree(mvc.perform(post("/api/merchant/live-carts/" + cartId + "/lines/" + lineId + "/temporary")
                .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":" + version + "}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(lineNamed(temporary.get("openLines"), "草莓").get("temporary").asBoolean()).isTrue();
        JsonNode linked = json.readTree(mvc.perform(post("/api/cart/" + cartId + "/lines/" + lineId + "/link")
                .header("Authorization", "Bearer " + customerToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"productId\":\"" + milkId + "\",\"expectedVersion\":" + temporary.get("version").asLong() + "}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(lineNamed(linked.get("openLines"), "草莓").get("productId").asText()).isEqualTo(milkId);
    }

    @Test
    void merchantLookupAndLinkRespectScopeCurrencyAndRevision() throws Exception {
        String lookup = "/api/merchant/product-lookup";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(lookup)
            .header("Authorization","Bearer " + customerToken)).andExpect(status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(lookup)
            .param("productId",milkId).header("Authorization","Bearer " + agentToken))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value(milkId));
        var cart = postCustomer("草莓",false,0).get("cart");
        var line = cart.get("openLines").get(0);
        String path = "/api/merchant/live-carts/" + cart.get("id") + "/lines/" + line.get("id") + "/link";
        String payload = json.writeValueAsString(Map.of("expectedVersion",cart.get("version"),"productId",milkId));
        jdbc.update("update bb_live_cart_line set currency='USD' where id=?",line.get("id").asLong());
        mvc.perform(post(path).header("Authorization","Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
            .content(payload)).andExpect(status().is4xxClientError()).andExpect(jsonPath("$.code").value("CART_PRODUCT_UNAVAILABLE"));
        jdbc.update("update bb_live_cart_line set currency='JPY' where id=?",line.get("id").asLong());
        mvc.perform(post(path).header("Authorization","Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
            .content(payload)).andExpect(status().isOk()).andExpect(jsonPath("$.openLines[0].productId").value(milkId))
            .andExpect(jsonPath("$.openLines[0].originalRequest").value("草莓"))
            .andExpect(jsonPath("$.openLines[0].quantity").value(line.get("quantity").asInt()));
        mvc.perform(post(path).header("Authorization","Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
            .content(payload)).andExpect(status().isConflict());
    }

    private JsonNode postCustomer(String text, boolean recognize, long version) throws Exception {
        return json.readTree(mvc.perform(post("/api/cart/text-requests").header("Authorization", "Bearer " + customerToken)
                .contentType(MediaType.APPLICATION_JSON).content(body(UUID.randomUUID(), text, recognize, version, AGENT, null)))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static String body(UUID operationId, String text, boolean recognize, Long version, Long merchantId, Long orderId) {
        return "{\"operationId\":\"" + operationId + "\",\"text\":\"" + text + "\",\"recognize\":" + recognize
            + (version == null ? "" : ",\"expectedVersion\":" + version)
            + (merchantId == null ? "" : ",\"merchantId\":" + merchantId) + (orderId == null ? "" : ",\"orderId\":" + orderId) + "}";
    }

    private static JsonNode lineNamed(JsonNode lines, String name) {
        for (JsonNode line : lines) if (name.equals(line.path("requestedName").asText())) return line;
        throw new AssertionError(name + " not in " + lines);
    }

    private void saveUser(long id, Role role) {
        User user = users.findById(id).orElseGet(() -> new User(id, role == Role.AGENT ? "Text agent" : "Text customer", role, 0));
        user.setUsername("text-" + id);
        user.setEmail(id + "@text.test");
        users.saveAndFlush(user);
    }

    private String saveProduct(String key, String name) {
        String id = "text-" + key;
        Product product = products.findById(id).orElseGet(Product::new);
        product.setId(id);
        product.setMerchantId(AGENT);
        product.setName(Map.of("zh-CN", name));
        product.setBasePrice(100);
        product.setCurrency("JPY");
        product.setCartEnabled(true);
        product.setVisibilityStatus(ProductVisibility.PUBLIC);
        product.setDeletedAt(null);
        return products.saveAndFlush(product).getId();
    }

    private void createSchema() {
        jdbc.execute("create table if not exists bb_live_cart (id bigint generated by default as identity primary key, customer_id bigint not null, merchant_id bigint not null, version bigint not null default 0, created_at timestamp not null default current_timestamp, updated_at timestamp not null default current_timestamp, last_activity_at timestamp not null default current_timestamp, constraint uq_text_cart unique(customer_id, merchant_id))");
        jdbc.execute("create table if not exists bb_live_cart_settlement (id bigint generated by default as identity primary key, cart_id bigint not null, settled_by bigint not null, settled_at timestamp not null default current_timestamp, line_count integer not null, item_count integer not null, amount numeric(19,4) not null, unpriced_item_count integer not null default 0, currency varchar(3), reopened_by bigint, reopened_at timestamp, reopen_note varchar(1000))");
        jdbc.execute("""
            create table if not exists bb_live_cart_line (
              id bigint generated by default as identity primary key, cart_id bigint not null, product_id varchar(255), quantity integer not null,
              unit_price numeric(19,4), currency varchar(3) not null default 'JPY', price_source varchar(30) not null, ready_by bigint, ready_at timestamp,
              ready_quantity integer, settlement_id bigint, visible_to_customer boolean not null default true, added_by varchar(20) not null,
              open_key bigint not null default 0, added_at timestamp not null default current_timestamp, updated_at timestamp not null default current_timestamp,
              version bigint not null default 0, request_batch_id varchar(36), original_request varchar(4000), original_submission varchar(12000),
              requested_name varchar(500), requested_unit varchar(100), request_constraints varchar(1000), quantity_confirmed boolean not null default true,
              resolution varchar(20))
            """);
        jdbc.execute("create table if not exists bb_live_cart_event (id bigint generated by default as identity primary key, cart_id bigint not null, line_id bigint, actor_id bigint not null, actor_role varchar(20) not null, action varchar(40) not null, before_quantity integer, after_quantity integer, before_unit_price numeric(19,4), after_unit_price numeric(19,4), note varchar(1000), created_at timestamp not null default current_timestamp)");
        jdbc.execute("create table if not exists bb_live_cart_request_batch (id varchar(36) primary key, cart_id bigint not null, customer_id bigint not null, merchant_id bigint not null, operation_id varchar(36) not null, input_hash varchar(64) not null, created_at timestamp not null default current_timestamp, undone_at timestamp, constraint uq_text_op unique(customer_id, merchant_id, operation_id))");
        jdbc.execute("create table if not exists bb_live_cart_line_candidate (line_id bigint not null, product_id varchar(255) not null, score integer not null, position integer not null, primary key(line_id, product_id))");
    }
}

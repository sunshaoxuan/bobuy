package com.bobbuy.livecart;

import com.bobbuy.api.BobbuyApplication;
import com.bobbuy.model.CurrencyDefinition;
import com.bobbuy.model.MediaGalleryItem;
import com.bobbuy.model.Product;
import com.bobbuy.model.ProductCatalogData;
import com.bobbuy.model.ProductVisibility;
import com.bobbuy.model.Role;
import com.bobbuy.model.Trip;
import com.bobbuy.model.TripStatus;
import com.bobbuy.model.User;
import com.bobbuy.repository.CurrencyRepository;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.repository.TripRepository;
import com.bobbuy.repository.UserRepository;
import com.bobbuy.security.JwtTokenService;
import com.bobbuy.service.AccountMailProperties;
import com.bobbuy.service.RegionalShelfService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = BobbuyApplication.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:live_cart_b;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
    "bobbuy.security.header-auth.enabled=false",
    "bobbuy.seed.enabled=false",
    "bobbuy.seed.force-reset-on-invoke=false"
})
@AutoConfigureMockMvc
class LiveCartIntegrationTest {
    private static final long AGENT = 91018501L;
    private static final long CUSTOMER = 91018502L;
    private static final long OTHER = 91018503L;
    private static final long OTHER_AGENT = 91018504L;
    private static boolean schemaReady;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired ProductRepository products;
    @Autowired TripRepository trips;
    @Autowired CurrencyRepository currencies;
    @Autowired JwtTokenService tokens;
    @Autowired LiveCartService service;
    @Autowired PlatformTransactionManager transactions;
    @Autowired RegionalShelfService regions;
    @Autowired LiveCartClock cartClock;
    @Autowired AccountMailProperties accountMail;

    private String agentToken;
    private String customerToken;
    private String otherToken;
    private String pricedId;
    private String plainId;

    @BeforeEach
    void fixtures() {
        if (!schemaReady) {
            createSchema();
            schemaReady = true;
        }
        jdbc.update("delete from bb_live_cart_event");
        jdbc.update("delete from bb_live_cart_line");
        jdbc.update("delete from bb_live_cart_settlement");
        jdbc.update("delete from bb_live_cart");
        cartClock.use(Clock.systemUTC());
        saveUser(AGENT, "Cart agent", Role.AGENT, "agent@cart.test", Instant.parse("2026-01-01T00:00:00Z"));
        saveUser(CUSTOMER, "Cart customer", Role.CUSTOMER, "customer@cart.test", null);
        saveUser(OTHER, "Other customer", Role.CUSTOMER, "other@cart.test", Instant.parse("2026-01-02T00:00:00Z"));
        saveUser(OTHER_AGENT, "Other agent", Role.AGENT, "other-agent@cart.test", Instant.parse("2026-01-03T00:00:00Z"));
        currencies.findById("USD").ifPresent(currency -> {
            currency.saleEnabled = true;
            currencies.save(currency);
        });
        agentToken = tokens.createAccessToken(users.findById(AGENT).orElseThrow());
        customerToken = tokens.createAccessToken(users.findById(CUSTOMER).orElseThrow());
        otherToken = tokens.createAccessToken(users.findById(OTHER).orElseThrow());
        pricedId = saveProduct(AGENT, "priced", 250, "JPY", true, ProductVisibility.PUBLIC, "SKU-250").getId();
        plainId = saveProduct(AGENT, "plain", 0, "JPY", true, ProductVisibility.PUBLIC, "SKU-PLAIN").getId();
    }

    @AfterEach
    void resetClock() {
        cartClock.use(Clock.systemUTC());
    }

    @Test
    void customerAddsReferencePriceAndKeepsOneCartAcrossMidnight() throws Exception {
        var clock = new MutableClock(Instant.parse("2026-11-21T14:30:00Z"));
        cartClock.use(clock);
        accountMail.setRequireVerifiedEmailForCheckout(true);
        JsonNode first = add(customerToken, pricedId, 1);
        accountMail.setRequireVerifiedEmailForCheckout(false);
        clock.set(Instant.parse("2026-11-21T15:30:00Z"));
        JsonNode second = add(customerToken, pricedId, 2);
        assertThat(second.get("id").asLong()).isEqualTo(first.get("id").asLong());
        assertThat(jdbc.queryForObject("select count(*) from bb_live_cart", Integer.class)).isEqualTo(1);
        assertThat(second.get("openLines").get(0).get("quantity").asInt()).isEqualTo(3);
        assertThat(second.get("openTotal").get("itemCount").asInt()).isEqualTo(3);
        assertThat(second.get("openTotal").get("amount").decimalValue()).isEqualByComparingTo("750");
        assertThat(second.get("openLines").get(0).get("productName").get("zh-CN").asText()).isEqualTo("priced");
        assertThat(second.get("openLines").get(0).get("imageUrl").asText()).isEqualTo("https://example.test/priced.png");
        assertThat(second.get("emailVerified").asBoolean()).isFalse();
        assertThat(products.findById(pricedId).orElseThrow().getBasePrice()).isEqualTo(250);
        assertThat(jdbc.queryForList("select action from bb_live_cart_event where cart_id=? order by id", String.class, first.get("id").asLong()))
            .containsExactly("ADDED", "QUANTITY_CHANGED");
    }

    @Test
    void importsAnExpiredDraftOnlyIntoABookableTripFromItsOriginalMerchant() throws Exception {
        long source = 91018601L, target = 91018602L, foreign = 91018603L;
        saveTrip(source, AGENT, -1);
        saveTrip(target, AGENT, 1);
        saveTrip(foreign, OTHER_AGENT, 1);
        importDraft(AGENT, source, source, 0, Map.of(pricedId, 3))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CART_DRAFT_TRIP_INVALID"));
        importDraft(OTHER_AGENT, source, foreign, 0, Map.of(pricedId, 3))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CART_DRAFT_TRIP_INVALID"));
        importDraft(AGENT, 999999L, target, 0, Map.of(pricedId, 3))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CART_DRAFT_TRIP_INVALID"));
        assertThat(jdbc.queryForObject("select count(*) from bb_live_cart", Integer.class)).isZero();
        var imported = json.readTree(importDraft(AGENT, source, target, 0, Map.of(pricedId, 3))
            .andExpect(status().isOk()).andExpect(jsonPath("$.openLines[0].quantity").value(3))
            .andReturn().getResponse().getContentAsString());
        long version = imported.get("version").asLong();
        importDraft(AGENT, source, target, version, Map.of(pricedId, 3))
            .andExpect(status().isOk()).andExpect(jsonPath("$.openLines[0].quantity").value(3))
            .andExpect(jsonPath("$.version").value(version));
    }

    @Test
    void blocksMixedCurrencyAddsAndAtomicImportsButAllowsRemovingExistingMixedLines() throws Exception {
        var usd = saveProduct(AGENT, "dollars", 10, "USD", true, ProductVisibility.PUBLIC, "SKU-USD");
        long target = 91018604L;
        saveTrip(target, AGENT, 1);
        var cart = add(customerToken, pricedId, 1);
        long version = cart.get("version").asLong(), cartId = cart.get("id").asLong();
        mvc.perform(post("/api/cart/lines").header("Authorization", "Bearer " + customerToken)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
                    Map.of("productId", usd.getId(), "quantity", 2, "expectedVersion", version))))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CART_MIXED_CURRENCY"));
        var mixed = new java.util.LinkedHashMap<String, Integer>();
        mixed.put(pricedId, 3);
        mixed.put(usd.getId(), 2);
        importDraft(AGENT, target, target, version, mixed)
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CART_MIXED_CURRENCY"));
        assertThat(version(cartId)).isEqualTo(version);
        assertThat(jdbc.queryForList("select quantity from bb_live_cart_line", Integer.class)).containsExactly(1);
        assertThat(jdbc.queryForObject("select count(*) from bb_live_cart_event", Integer.class)).isEqualTo(1);
        var same = add(customerToken, plainId, 1);
        assertThat(same.get("openLines").size()).isEqualTo(2);
        jdbc.update("update bb_live_cart_line set currency='USD' where product_id=?", plainId);
        long removeId = jdbc.queryForObject("select id from bb_live_cart_line where product_id=?", Long.class, plainId);
        mvc.perform(delete("/api/cart/lines/" + removeId + "?expectedVersion=" + same.get("version").asLong())
                .header("Authorization", "Bearer " + customerToken))
            .andExpect(status().isOk()).andExpect(jsonPath("$.openLines.length()").value(1));
        assertThat(add(customerToken, pricedId, 1).get("openLines").get(0).get("quantity").asInt()).isEqualTo(2);
    }

    private void saveTrip(long id, long merchant, int days) {
        trips.saveAndFlush(new Trip(id, merchant, "Fixture", LocalDate.now().plusDays(days),
            TripStatus.PUBLISHED, LocalDateTime.now()));
    }

    private org.springframework.test.web.servlet.ResultActions importDraft(long merchant, long source, long target,
            long version, Map<String, Integer> items) throws Exception {
        return mvc.perform(post("/api/cart/import-draft").header("Authorization", "Bearer " + customerToken)
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                "merchantId", merchant, "sourceTripId", source, "targetTripId", target,
                "expectedVersion", version, "items", items))));
    }

    @Test
    void rejectsUnavailableProductsAndCustomerPriceEdits() throws Exception {
        Product disabled = saveProduct(AGENT, "disabled", 10, "JPY", false, ProductVisibility.PUBLIC, "SKU-OFF");
        Product draft = saveProduct(AGENT, "draft", 10, "JPY", true, ProductVisibility.DRAFTER_ONLY, "SKU-DRAFT");
        Product removed = saveProduct(AGENT, "removed", 10, "JPY", true, ProductVisibility.PUBLIC, "SKU-GONE");
        removed.setDeletedAt(Instant.now());
        products.saveAndFlush(removed);
        for (String id : List.of(disabled.getId(), draft.getId(), removed.getId(), "missing")) {
            mvc.perform(post("/api/cart/lines").header("Authorization", "Bearer " + customerToken)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"productId\":\"" + id + "\",\"quantity\":1}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CART_PRODUCT_UNAVAILABLE"));
        }
        JsonNode cart = add(customerToken, plainId, 1);
        assertThat(cart.get("openTotal").get("unpricedItemCount").asInt()).isEqualTo(1);
        assertThat(cart.get("openLines").get(0).get("unitPrice").isNull()).isTrue();
        long cartId = cart.get("id").asLong();
        long lineId = cart.get("openLines").get(0).get("id").asLong();
        long version = cart.get("version").asLong();
        JsonNode changed = json.readTree(mvc.perform(patch("/api/cart/" + cartId + "/lines/" + lineId)
                .header("Authorization", "Bearer " + customerToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":4,\"unitPrice\":9,\"expectedVersion\":" + version + "}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(changed.get("openLines").get(0).get("quantity").asInt()).isEqualTo(4);
        assertThat(changed.get("openLines").get(0).get("unitPrice").isNull()).isTrue();
        mvc.perform(patch("/api/cart/lines/" + lineId).header("Authorization", "Bearer " + customerToken)
                .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":100,\"expectedVersion\":" + changed.get("version").asLong() + "}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CART_QUANTITY_INVALID"));
    }

    @Test
    void readyDoesNotLockTheCustomerAndSettlementIsSelective() throws Exception {
        JsonNode cart = add(customerToken, pricedId, 1);
        JsonNode plain = add(customerToken, plainId, 2);
        long cartId = cart.get("id").asLong();
        long pricedLine = lineId(plain, pricedId);
        long plainLine = lineId(plain, plainId);
        mvc.perform(post("/api/merchant/live-carts/" + cartId + "/lines/" + pricedLine + "/ready").header("Authorization", "Bearer " + agentToken))
            .andExpect(status().isOk()).andExpect(jsonPath("$.readyLineCount").value(1));
        mvc.perform(post("/api/merchant/live-carts/" + cartId + "/lines/" + pricedLine + "/ready").header("Authorization", "Bearer " + agentToken))
            .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from bb_live_cart_event where action='READY'", Integer.class)).isEqualTo(1);
        JsonNode afterCustomer = json.readTree(mvc.perform(patch("/api/cart/lines/" + pricedLine)
                .header("Authorization", "Bearer " + customerToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":5,\"expectedVersion\":" + version(cartId) + "}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(afterCustomer.get("openLines").get(0).get("changedAfterReady").asBoolean()).isTrue();
        long version = afterCustomer.get("version").asLong();
        JsonNode preview = json.readTree(mvc.perform(post("/api/merchant/live-carts/" + cartId + "/settlement-preview")
                .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"lineIds\":[" + pricedLine + "]}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(preview.get("selected").get("itemCount").asInt()).isEqualTo(5);
        assertThat(preview.get("remaining").get("itemCount").asInt()).isEqualTo(2);
        assertThat(preview.get("remaining").get("unpricedItemCount").asInt()).isEqualTo(2);
        mvc.perform(post("/api/merchant/live-carts/" + cartId + "/settlements").header("Authorization", "Bearer " + agentToken)
                .contentType(MediaType.APPLICATION_JSON).content("{\"lineIds\":[" + pricedLine + "],\"expectedVersion\":" + version + "}"))
            .andExpect(status().isOk());
        mvc.perform(post("/api/merchant/live-carts/" + cartId + "/settlements").header("Authorization", "Bearer " + agentToken)
                .contentType(MediaType.APPLICATION_JSON).content("{\"lineIds\":[" + pricedLine + "],\"expectedVersion\":" + version + "}"))
            .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from bb_live_cart_settlement", Integer.class)).isEqualTo(1);
        mvc.perform(delete("/api/cart/lines/" + pricedLine + "?expectedVersion=" + version(cartId)).header("Authorization", "Bearer " + customerToken))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_LINE_SETTLED"));
        JsonNode stillOpen = json.readTree(mvc.perform(patch("/api/cart/lines/" + plainLine)
                .header("Authorization", "Bearer " + customerToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":3,\"expectedVersion\":" + version(cartId) + "}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(stillOpen.get("openLines")).hasSize(1);
        assertThat(stillOpen.get("settlements")).hasSize(1);
        JsonNode again = add(customerToken, pricedId, 1);
        assertThat(again.get("openLines")).hasSize(2);
        long reopenedVersion = again.get("version").asLong();
        long settlementId = again.get("settlements").get(0).get("id").asLong();
        mvc.perform(post("/api/merchant/live-carts/" + cartId + "/settlements/" + settlementId + "/reopen")
                .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"\"}"))
            .andExpect(status().isBadRequest());
        JsonNode reopened = json.readTree(mvc.perform(post("/api/merchant/live-carts/" + cartId + "/settlements/" + settlementId + "/reopen")
                .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"same day correction\"}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(reopened.get("openLines")).hasSize(3);
        assertThat(reopened.get("openLines").findValuesAsText("productId")).contains(pricedId, pricedId);
        assertThat(reopened.get("openLines")).anyMatch(line -> line.get("productId").asText().equals(pricedId) && line.get("duplicateOpenProduct").asBoolean());
        mvc.perform(patch("/api/cart/lines/" + pricedLine).header("Authorization", "Bearer " + customerToken)
                .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":6,\"expectedVersion\":" + reopened.get("version").asLong() + "}"))
            .andExpect(status().isOk());
        assertThat(reopenedVersion).isPositive();
    }

    @Test
    void hiddenLinesStayOutOfTheCustomerViewUntilSettlement() throws Exception {
        JsonNode cart = add(customerToken, pricedId, 1);
        long cartId = cart.get("id").asLong();
        JsonNode hidden = json.readTree(mvc.perform(post("/api/merchant/live-carts/" + cartId + "/lines")
                .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"productId\":\"" + plainId + "\",\"quantity\":4,\"hiddenFromCustomer\":true}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(hidden.get("openLines")).hasSize(2);
        JsonNode customer = json.readTree(mvc.perform(get("/api/cart").header("Authorization", "Bearer " + customerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(customer.get(0).get("openLines")).hasSize(1);
        assertThat(customer.get(0).get("openTotal").get("itemCount").asInt()).isEqualTo(1);
        long hiddenLine = lineId(hidden, plainId);
        long version = version(cartId);
        JsonNode settled = json.readTree(mvc.perform(post("/api/merchant/live-carts/" + cartId + "/settlements")
                .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"lineIds\":[" + hiddenLine + "],\"expectedVersion\":" + version + "}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(settled.get("settlements").get(0).get("lines").get(0).get("visibleToCustomer").asBoolean()).isTrue();
        JsonNode seen = json.readTree(mvc.perform(get("/api/cart/" + cartId).header("Authorization", "Bearer " + customerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(seen.get("settlements").get(0).get("lines")).hasSize(1);
        mvc.perform(patch("/api/merchant/live-carts/" + cartId + "/lines/" + hiddenLine)
                .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"hiddenFromCustomer\":true,\"expectedVersion\":" + version(cartId) + "}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_SETTLED_CANNOT_HIDE"));
        mvc.perform(post("/api/merchant/live-carts/" + cartId + "/settlements/" + settled.get("settlements").get(0).get("id").asLong() + "/reopen")
                .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"keep visible\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.openLines[?(@.id==" + hiddenLine + ")].visibleToCustomer").value(true));
    }

    @Test
    void merchantEditsPriceOnASettledLineAndPollingIsIncremental() throws Exception {
        JsonNode cart = add(customerToken, pricedId, 2);
        long cartId = cart.get("id").asLong();
        long lineId = cart.get("openLines").get(0).get("id").asLong();
        JsonNode priced = json.readTree(mvc.perform(patch("/api/merchant/live-carts/" + cartId + "/lines/" + lineId)
                .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"unitPrice\":240,\"expectedVersion\":" + cart.get("version").asLong() + "}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(priced.get("openTotal").get("amount").decimalValue()).isEqualByComparingTo("480");
        mvc.perform(patch("/api/merchant/live-carts/" + cartId + "/lines/" + lineId)
                .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"unitPrice\":1.5,\"expectedVersion\":" + priced.get("version").asLong() + "}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CART_PRICE_INVALID"));
        long version = priced.get("version").asLong();
        mvc.perform(post("/api/merchant/live-carts/" + cartId + "/settlements").header("Authorization", "Bearer " + agentToken)
                .contentType(MediaType.APPLICATION_JSON).content("{\"lineIds\":[" + lineId + "],\"expectedVersion\":" + version + "}"))
            .andExpect(status().isOk());
        JsonNode edited = json.readTree(mvc.perform(patch("/api/merchant/live-carts/" + cartId + "/lines/" + lineId)
                .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":3,\"unitPrice\":200,\"expectedVersion\":" + version(cartId) + "}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(edited.get("settlements").get(0).get("lines").get(0).get("quantity").asInt()).isEqualTo(3);
        assertThat(edited.get("emailVerified").asBoolean()).isFalse();
        long current = edited.get("version").asLong();
        mvc.perform(get("/api/merchant/live-carts?since=" + current).header("Authorization", "Bearer " + agentToken))
            .andExpect(status().isOk()).andExpect(jsonPath("$.changes").isEmpty()).andExpect(jsonPath("$.version").value(current));
        mvc.perform(get("/api/merchant/live-carts?status=OPEN").header("Authorization", "Bearer " + agentToken))
            .andExpect(status().isOk()).andExpect(jsonPath("$.changes").isEmpty());
        mvc.perform(get("/api/merchant/live-carts?status=SETTLED&activeFrom=2000-01-01T00:00:00Z").header("Authorization", "Bearer " + agentToken))
            .andExpect(status().isOk()).andExpect(jsonPath("$.changes.length()").value(1));
        var events = jdbc.queryForList("select actor_role, action, before_quantity, after_quantity from bb_live_cart_event where line_id=? order by id", lineId);
        assertThat(events).isNotEmpty();
        assertThat(events.get(0).get("ACTOR_ROLE")).isEqualTo("CUSTOMER");
    }

    @Test
    void checkoutConsumesOnlyLinesVisibleInTheCurrentRegion() throws Exception {
        JsonNode cart = add(customerToken, pricedId, 1);
        cart = add(customerToken, plainId, 2);
        long cartId = cart.get("id").asLong();
        long version = cart.get("version").asLong();
        RegionalShelfService scoped = mock(RegionalShelfService.class);
        when(scoped.visibleProducts()).thenReturn(id -> !plainId.equals(id));
        ReflectionTestUtils.setField(service, "regions", scoped);
        try {
            new TransactionTemplate(transactions).executeWithoutResult(status ->
                service.consumeStorefrontOrder(cartId, version, CUSTOMER, AGENT, Map.of(pricedId, 1)));
            assertThat(jdbc.queryForList("select product_id from bb_live_cart_line where cart_id=? order by id", String.class, cartId))
                .containsExactly(plainId);
            long next = version(cartId);
            assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status ->
                service.consumeStorefrontOrder(cartId, next, CUSTOMER, AGENT, Map.of(pricedId, 1, plainId, 2))))
                .isInstanceOf(LiveCartException.class);
            assertThat(jdbc.queryForList("select product_id from bb_live_cart_line where cart_id=?", String.class, cartId))
                .containsExactly(plainId);
        } finally {
            ReflectionTestUtils.setField(service, "regions", regions);
        }
    }

    @Test
    void permissionsVersionsAndForeignLinesAreRejected() throws Exception {
        JsonNode cart = add(customerToken, pricedId, 1);
        long cartId = cart.get("id").asLong();
        long lineId = cart.get("openLines").get(0).get("id").asLong();
        mvc.perform(get("/api/cart")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/cart/" + cartId).header("Authorization", "Bearer " + otherToken)).andExpect(status().isForbidden());
        mvc.perform(get("/api/merchant/live-carts").header("Authorization", "Bearer " + customerToken)).andExpect(status().isForbidden());
        mvc.perform(get("/api/cart").header("Authorization", "Bearer " + agentToken)).andExpect(status().isForbidden());
        mvc.perform(patch("/api/cart/lines/" + lineId).header("Authorization", "Bearer " + customerToken)
                .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":2,\"expectedVersion\":0}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_VERSION_CONFLICT"));
        mvc.perform(post("/api/merchant/live-carts/" + cartId + "/settlements").header("Authorization", "Bearer " + agentToken)
                .contentType(MediaType.APPLICATION_JSON).content("{\"lineIds\":[],\"expectedVersion\":" + cart.get("version").asLong() + "}"))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/merchant/live-carts/" + cartId + "/settlements").header("Authorization", "Bearer " + agentToken)
                .contentType(MediaType.APPLICATION_JSON).content("{\"lineIds\":[999999],\"expectedVersion\":" + cart.get("version").asLong() + "}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CART_SETTLEMENT_LINES_INVALID"));
    }

    @Test
    void concurrentFirstAddKeepsOneCartAndDeleteRacesSettlement() throws Exception {
        var auth = new UsernamePasswordAuthenticationToken(
            new com.bobbuy.security.BobbuyAuthenticatedUser(CUSTOMER, "customer", "Cart customer", java.util.Set.of(Role.CUSTOMER)),
            null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
        var start = new CountDownLatch(1);
        var done = new CountDownLatch(2);
        var failures = new AtomicReference<Throwable>();
        Runnable add = () -> {
            try {
                start.await();
                service.addCustomer(new LiveCartModels.AddLine(pricedId, 1, null, null), auth);
            } catch (Throwable error) {
                failures.compareAndSet(null, error);
            } finally {
                done.countDown();
            }
        };
        new Thread(add).start();
        new Thread(add).start();
        start.countDown();
        assertThat(done.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(failures.get()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from bb_live_cart", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select quantity from bb_live_cart_line", Integer.class)).isEqualTo(2);

        jdbc.update("delete from bb_live_cart_event");
        jdbc.update("delete from bb_live_cart_line");
        jdbc.update("delete from bb_live_cart");
        JsonNode cart = add(customerToken, pricedId, 1);
        long cartId = cart.get("id").asLong();
        long lineId = cart.get("openLines").get(0).get("id").asLong();
        long version = cart.get("version").asLong();
        var gate = new CountDownLatch(1);
        var finished = new CountDownLatch(2);
        var deleteStatus = new AtomicReference<Integer>();
        var settleStatus = new AtomicReference<Integer>();
        new Thread(() -> {
            try {
                gate.await();
                deleteStatus.set(mvc.perform(delete("/api/cart/lines/" + lineId + "?expectedVersion=" + version)
                    .header("Authorization", "Bearer " + customerToken)).andReturn().getResponse().getStatus());
            } catch (Exception error) {
                deleteStatus.set(500);
            } finally {
                finished.countDown();
            }
        }).start();
        new Thread(() -> {
            try {
                gate.await();
                settleStatus.set(mvc.perform(post("/api/merchant/live-carts/" + cartId + "/settlements")
                    .header("Authorization", "Bearer " + agentToken).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"lineIds\":[" + lineId + "],\"expectedVersion\":" + version + "}")).andReturn().getResponse().getStatus());
            } catch (Exception error) {
                settleStatus.set(500);
            } finally {
                finished.countDown();
            }
        }).start();
        gate.countDown();
        assertThat(finished.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(List.of(deleteStatus.get(), settleStatus.get())).contains(200);
        assertThat(List.of(deleteStatus.get(), settleStatus.get())).doesNotContain(500);
        Integer lines = jdbc.queryForObject("select count(*) from bb_live_cart_line", Integer.class);
        Integer settlements = jdbc.queryForObject("select count(*) from bb_live_cart_settlement", Integer.class);
        if (lines == 0) assertThat(settlements).isZero();
        else assertThat(settlements).isEqualTo(1);
    }

    private JsonNode add(String token, String productId, int quantity) throws Exception {
        MvcResult result = mvc.perform(post("/api/cart/lines").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"productId\":\"" + productId + "\",\"quantity\":" + quantity + "}"))
            .andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    private long version(long cartId) {
        return jdbc.queryForObject("select version from bb_live_cart where id=?", Long.class, cartId);
    }

    private static long lineId(JsonNode cart, String productId) {
        for (JsonNode line : cart.get("openLines")) {
            if (productId.equals(line.get("productId").asText())) return line.get("id").asLong();
        }
        throw new AssertionError(productId);
    }

    private void saveUser(long id, String name, Role role, String email, Instant verified) {
        User user = users.findById(id).orElseGet(() -> new User(id, name, role, 0));
        user.setUsername("cart-" + id);
        user.setEmail(email);
        user.setPhone("09000000000");
        user.setEmailVerifiedAt(verified);
        users.saveAndFlush(user);
    }

    private Product saveProduct(long merchantId, String name, double price, String currency, boolean cartEnabled, ProductVisibility visibility, String itemNumber) {
        String id = "live-cart-" + name + "-" + merchantId;
        Product product = products.findById(id).orElseGet(Product::new);
        product.setId(id);
        product.setDeletedAt(null);
        product.setMerchantId(merchantId);
        product.setName(Map.of("zh-CN", name, "en-US", name));
        product.setBasePrice(price);
        product.setCurrency(currency);
        product.setCartEnabled(cartEnabled);
        product.setVisibilityStatus(visibility);
        product.setItemNumber(itemNumber);
        product.setCatalogData(new ProductCatalogData(Map.of("zh-CN", "500 g"), null, null, List.of(), null, null, null, null));
        product.setMediaGallery(List.of(new MediaGalleryItem("https://example.test/" + name + ".png", com.bobbuy.model.MediaType.IMAGE, Map.of("zh-CN", name))));
        return products.saveAndFlush(product);
    }

    private void createSchema() {
        jdbc.execute("""
            create table if not exists bb_live_cart (
              id bigint generated by default as identity primary key,
              customer_id bigint not null,
              merchant_id bigint not null,
              version bigint not null default 0,
              created_at timestamp not null default current_timestamp,
              updated_at timestamp not null default current_timestamp,
              last_activity_at timestamp not null default current_timestamp,
              constraint uq_live_cart_customer_merchant unique(customer_id, merchant_id)
            )
            """);
        jdbc.execute("""
            create table if not exists bb_live_cart_settlement (
              id bigint generated by default as identity primary key,
              cart_id bigint not null,
              settled_by bigint not null,
              settled_at timestamp not null default current_timestamp,
              line_count integer not null,
              item_count integer not null,
              amount numeric(19,4) not null,
              unpriced_item_count integer not null default 0,
              currency varchar(3),
              reopened_by bigint,
              reopened_at timestamp,
              reopen_note varchar(1000)
            )
            """);
        jdbc.execute("""
            create table if not exists bb_live_cart_line (
              id bigint generated by default as identity primary key,
              cart_id bigint not null,
              product_id varchar(255) not null,
              quantity integer not null,
              unit_price numeric(19,4),
              currency varchar(3) not null default 'JPY',
              price_source varchar(30) not null,
              ready_by bigint,
              ready_at timestamp,
              ready_quantity integer,
              settlement_id bigint,
              visible_to_customer boolean not null default true,
              added_by varchar(20) not null,
              open_key bigint not null default 0,
              added_at timestamp not null default current_timestamp,
              updated_at timestamp not null default current_timestamp,
              version bigint not null default 0
            )
            """);
        jdbc.execute("""
            create table if not exists bb_live_cart_event (
              id bigint generated by default as identity primary key,
              cart_id bigint not null,
              line_id bigint,
              actor_id bigint not null,
              actor_role varchar(20) not null,
              action varchar(40) not null,
              before_quantity integer,
              after_quantity integer,
              before_unit_price numeric(19,4),
              after_unit_price numeric(19,4),
              note varchar(1000),
              created_at timestamp not null default current_timestamp
            )
            """);
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void set(Instant instant) {
            this.instant = instant;
        }

        @Override public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override public Instant instant() {
            return instant;
        }
    }
}

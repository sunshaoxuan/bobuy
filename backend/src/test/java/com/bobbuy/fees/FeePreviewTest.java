package com.bobbuy.fees;

import static com.bobbuy.fees.FeePreview.*;
import static com.bobbuy.fees.FeeRules.*;
import static com.bobbuy.selfdelivery.DeliveryFacts.Mode.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.security.BobbuyAuthenticatedUser;
import com.bobbuy.selfdelivery.DeliveryFacts;
import com.bobbuy.selfdelivery.SelfDeliveryService;
import com.bobbuy.selfdelivery.SelfDeliveryService.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class FeePreviewTest {
    private static final UUID A = UUID.randomUUID(), B = UUID.randomUUID();
    private static final String EAST = "JP-13101", WEST = "JP-13102";
    private static final Rate TEN = new Rate(Mode.PERCENT, null, BigDecimal.TEN);
    private static final Rate RESET = new Rate(Mode.INHERIT, null, null);
    private static final Charged NONE = new Charged(Set.of(), Set.of());
    private static final List<Item> GOODS = List.of(new Item("a", 1000L), new Item("b", 1000L), new Item("c", 2000L));
    private final SelfDeliveryService delivery = mock(SelfDeliveryService.class);
    private FeeRules rules;
    private FeePreview preview;

    @BeforeEach void setup() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(ds);
        db.execute("create table bb_user(id bigint primary key)");
        db.execute("insert into bb_user values (1),(2)");
        db.execute("create table bb_geographic_area(code varchar(8) primary key, level int)");
        db.update("insert into bb_geographic_area values (?,3),(?,3)", EAST, WEST);
        db.execute("create table bb_merchant_customer_profile(merchant_id bigint,id uuid,account_id bigint,primary key(merchant_id,id))");
        db.update("insert into bb_merchant_customer_profile values(1,?,null),(1,?,9)", A, B);
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/migration/V78__merchant_fee_rules.sql"));
        migration.execute(ds);
        migration.execute(ds);
        rules = new FeeRules(db);
        preview = new FeePreview(rules, delivery);
        login(1, "AGENT", "PLATFORM_ADMIN");
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private void login(long id, String... roles) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new BobbuyAuthenticatedUser(id, "staff", "", Set.of()), null,
                Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList()));
    }

    private static Rate freight(long amount) { return new Rate(Mode.FREIGHT, amount, null); }
    private void defaults() {
        rules.save(null, EAST, new Change(0L, freight(500)));
        rules.save(null, null, new Change(0L, new Rate(Mode.PER_PACKAGE, 100L, null)));
    }

    private OrderRef order(long trip, String customer, String area, DeliveryFacts.Mode mode, String... visits) {
        String business = "o" + trip;
        var row = new Row(business, customer, null, null, area == null ? Check.CHECK_AREA : Check.MATCHED,
                area, List.of(), mode, Arrays.stream(visits).map(v -> "1:" + customer + ":" + v).toList());
        when(delivery.overview(trip)).thenReturn(new Overview("" + trip, List.of(row), row.deliveryIds()));
        return new OrderRef(trip, business);
    }

    private Result sample(UUID id) {
        var ref = order(1, "profile:" + id, EAST, DELIVERY, "first");
        return preview.calculate(id, new Input(GOODS, List.of(ref), Map.of(), null), NONE);
    }

    @Test void independentDefaultsVersionsAndZero() {
        defaults();
        assertEquals(4800L, sample(A).totalYen());
        rules.save(B, EAST, new Change(0L, freight(300)));
        login(1, "AGENT");
        rules.save(B, null, new Change(0L, TEN));
        var old = sample(B);
        assertEquals(4700L, old.totalYen());
        rules.save(B, EAST, new Change(1L, RESET));
        assertEquals(4900L, sample(B).totalYen());
        assertEquals(4800L, sample(A).totalYen());
        rules.save(B, EAST, new Change(2L, freight(0)));
        assertEquals(4400L, sample(B).totalYen());
        login(1, "PLATFORM_ADMIN");
        rules.save(null, EAST, new Change(1L, freight(600)));
        assertEquals(4900L, sample(A).totalYen());
        assertEquals(4400L, sample(B).totalYen());
        rules.save(B, null, new Change(1L, RESET));
        assertEquals(4300L, sample(B).totalYen());
        assertEquals(300L, rules.select(1, B, EAST, old.calculatedAt()).effective().rate().yen());
        assertEquals(4700L, old.totalYen());
        assertThrows(ApiException.class, () -> rules.save(B, null, new Change(1L, TEN)));
    }

    @Test void packageAndPercentageAreExclusiveAndOnlySelectedSharesCount() {
        defaults();
        var ref = order(1, "profile:" + B, null, PICKUP);
        var items = List.of(new Item("p", 4004L), new Item("q", 4001L), new Item("q", 4001L));
        var input = new Input(items, List.of(ref), null, null);
        assertEquals(200L, preview.calculate(B, input, NONE).service().finalYen());
        rules.save(B, null, new Change(0L, TEN));
        for (long amount : new long[]{500, 0}) {
            var quote = preview.calculate(B, new Input(items, List.of(ref), null, amount), NONE);
            assertEquals(801L, quote.service().originalYen());
            assertEquals(8005 + amount, quote.totalYen());
        }
        assertEquals(8806L, preview.calculate(B, input, NONE).totalYen());
        assertEquals(0L, preview.calculate(B, input, new Charged(Set.of("p", "q"), Set.of())).totalYen());
        rules.save(B, null, new Change(1L, new Rate(Mode.FREE, null, null)));
        assertEquals(8005L, preview.calculate(B, input, NONE).totalYen());
    }

    @Test void combinedSplitAndPreviouslyChargedVisits() {
        defaults();
        rules.save(B, EAST, new Change(0L, freight(500)));
        String key = "profile:" + B;
        var refs = List.of(order(1, key, EAST, DELIVERY, "v"), order(2, "account:9", EAST, DELIVERY, "v"),
                order(3, key, EAST, DELIVERY, "v", "w"), order(4, key, null, HELD), order(5, key, null, PICKUP));
        String visit = "1:" + key + ":v";
        var both = preview.calculate(B, new Input(GOODS, refs, Map.of(visit, 300L), null), NONE);
        assertEquals(2, both.freight().size());
        assertEquals(5100L, both.totalYen());
        assertEquals(4800L, preview.calculate(B, new Input(GOODS, refs, Map.of(visit, 0L), null), NONE).totalYen());
        var original = new Input(GOODS, refs, null, null);
        assertEquals(5300L, preview.calculate(B, original, NONE).totalYen());
        assertEquals(500L, preview.calculate(B, original, new Charged(Set.of("a","b","c"), Set.of(visit))).totalYen());
    }

    @Test void noInventedDefaultsOrVisits() {
        assertNull(sample(A).totalYen());
        assertEquals(2, sample(A).pending().size());
        defaults();
        rules.save(A, EAST, new Change(0L, freight(0)));
        String key = "profile:" + A;
        var east = order(1, key, EAST, DELIVERY, "v");
        var west = order(2, key, WEST, DELIVERY, "v");
        var missing = order(3, key, null, DELIVERY, "v");
        var unknown = order(4, key, EAST, UNKNOWN);
        for (var refs : List.of(List.of(west), List.of(east, west), List.of(missing), List.of(unknown), List.<OrderRef>of())) {
            assertNull(preview.calculate(A, new Input(GOODS, refs, null, null), NONE).totalYen());
        }
        rules.save(null, WEST, new Change(0L, freight(700)));
        assertEquals(5000L, preview.calculate(A, new Input(GOODS, List.of(west), null, null), NONE).totalYen());
    }

    @Test void permissionsAndInvalidInputs() {
        defaults();
        var ref = order(1, "profile:" + A, EAST, DELIVERY, "v");
        assertThrows(ApiException.class, () -> preview.calculate(B, new Input(GOODS, List.of(ref), null, null), NONE));
        assertThrows(ApiException.class, () -> rules.save(A, "Tokyo", new Change(0L, freight(10))));
        assertThrows(ApiException.class, () -> rules.save(A, null, new Change(0L, new Rate(Mode.PERCENT, 5L, BigDecimal.ONE))));
        assertThrows(ApiException.class, () -> rules.save(A, EAST, new Change(0L, freight(-1))));
        assertThrows(java.io.IOException.class, () -> new ObjectMapper().readValue(
                "{\"mode\":\"FREIGHT\",\"yen\":0.5}", Rate.class));
        login(2, "PLATFORM_ADMIN");
        assertNull(rules.read(null, EAST).effective());
        assertThrows(ApiException.class, () -> rules.save(A, null, new Change(0L, TEN)));
        login(1, "AGENT");
        assertThrows(ApiException.class, () -> rules.save(null, null, new Change(1L, TEN)));
        login(1, "CUSTOMER");
        assertThrows(ApiException.class, () -> rules.read(A, EAST));
        assertThrows(ApiException.class, () -> rules.save(A, null, new Change(0L, TEN)));
    }
}

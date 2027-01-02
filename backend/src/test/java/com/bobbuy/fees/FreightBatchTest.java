package com.bobbuy.fees;

import static com.bobbuy.fees.FeeRules.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.bobbuy.api.response.GlobalExceptionHandler;
import com.bobbuy.security.BobbuyAuthenticatedUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

class FreightBatchTest {
    private static final String URL = "/api/fees/freight";
    private final ObjectMapper json = new ObjectMapper();
    private final String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
    private final DriverManagerDataSource ds = new DriverManagerDataSource(url);
    private Runnable beforeInsert = () -> {};
    private int batches;
    private final JdbcTemplate db = new JdbcTemplate(ds) {
        @Override public int[] batchUpdate(String sql, List<Object[]> args) {
            batches++;
            beforeInsert.run();
            return super.batchUpdate(sql, args);
        }
    };
    private MockMvc mvc;

    @BeforeEach void setup() {
        db.execute("create table bb_user(id bigint primary key)");
        db.execute("insert into bb_user values (1),(2)");
        db.execute("create table bb_geographic_area(code varchar(8) primary key,parent_code varchar(8),level int)");
        db.execute("insert into bb_geographic_area values ('JP-13','JP',2),('JP-14101','JP-14',3)");
        db.execute("insert into bb_geographic_area select concat('JP-',13100+x),'JP-13',3 from system_range(1,62)");
        db.execute("create table bb_merchant_customer_profile(merchant_id bigint,id uuid,primary key(merchant_id,id))");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V78__merchant_fee_rules.sql")).execute(ds);
        var tx = new TransactionInterceptor();
        tx.setTransactionManager(new DataSourceTransactionManager(ds));
        tx.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var factory = new ProxyFactory(new FeeRules(db));
        factory.addAdvice(tx);
        mvc = MockMvcBuilders.standaloneSetup(new FeeController((FeeRules) factory.getProxy(), null))
                .setControllerAdvice(new GlobalExceptionHandler(new StaticMessageSource())).build();
        login(1, "PLATFORM_ADMIN");
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private void login(long id, String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new BobbuyAuthenticatedUser(id, "staff", "", Set.of()), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private ResultActions save(FreightRow... rows) throws Exception {
        return mvc.perform(put(URL).contentType("application/json")
                .content(json.writeValueAsString(new FreightSheet("JP-13", List.of(rows)))));
    }

    private ResultActions read() throws Exception {
        return mvc.perform(get(URL).param("prefecture", "JP-13"));
    }

    @Test void oneBatchReturnsTheWholePrefectureAndOnlyMerchantDefaults() throws Exception {
        var profile = UUID.randomUUID();
        db.update("insert into bb_merchant_customer_profile values(1,?)", profile);
        db.update("insert into bb_fee_freight(merchant_id,profile_id,target_key,area_code,version,effective_at,actor_id,amount)"
                + " values(1,?,?,'JP-13101',9,current_timestamp,1,999)", profile, profile.toString());
        var rows = IntStream.rangeClosed(1, 60).mapToObj(i ->
                new FreightRow("JP-" + (13100+i), 0L, i == 1 ? 0L : 500L)).toArray(FreightRow[]::new);
        save(rows).andExpect(status().isOk()).andExpect(jsonPath("$.data.prefecture").value("JP-13"))
                .andExpect(jsonPath("$.data.rows.length()").value(62))
                .andExpect(jsonPath("$.data.rows[0].yen").value(0))
                .andExpect(jsonPath("$.data.rows[59].version").value(1))
                .andExpect(jsonPath("$.data.rows[60].version").value(0))
                .andExpect(jsonPath("$.data.rows[60].yen").value(org.hamcrest.Matchers.nullValue()));
        assertEquals(1, batches);
        save(new FreightRow("JP-13102", 1L, 300L)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[1].version").value(2))
                .andExpect(jsonPath("$.data.rows[59].yen").value(500));
        login(1, "AGENT");
        read().andExpect(status().isOk()).andExpect(jsonPath("$.data.rows[1].yen").value(300));
        save(rows).andExpect(status().isForbidden());
        login(2, "PLATFORM_ADMIN");
        read().andExpect(jsonPath("$.data.rows[1].version").value(0));
        login(1, "CUSTOMER");
        read().andExpect(status().isForbidden());
        save(rows).andExpect(status().isForbidden());
    }

    @Test void invalidRowsCannotWriteEvenOneArea() throws Exception {
        var valid = new FreightRow("JP-13101", 0L, 100L);
        for (var invalid : List.of(valid, new FreightRow("JP-14101", 0L, 100L),
                new FreightRow("JP-13999", 0L, 100L), new FreightRow("JP-13", 0L, 100L),
                new FreightRow("JP-13102", -1L, 100L), new FreightRow("JP-13102", 0L, -1L),
                new FreightRow("JP-13102", 0L, null))) {
            save(valid, invalid).andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));
        }
        save().andExpect(status().isBadRequest());
        for (String prefecture : List.of("JP-13101", "JP-99", "US-13")) {
            mvc.perform(get(URL).param("prefecture", prefecture)).andExpect(status().isBadRequest());
        }
        for (String pair : List.of("0,1.5", "0.5,1", "0,\"500\"", "0,9223372036854775808")) {
            var fields = pair.split(",");
            mvc.perform(put(URL).contentType("application/json").content("""
                    {"prefecture":"JP-13","rows":[{"areaCode":"JP-13101","version":%s,"yen":%s}]}
                    """.formatted(fields[0], fields[1]))).andExpect(status().isBadRequest());
        }
        assertEquals(0, batches);
    }

    @Test void concurrentSingleAreaWriteRollsBackOtherRowsAndStaleRetryIsRejected() throws Exception {
        // Commit a competing edit on a separate connection after validation but before the batch insert.
        beforeInsert = () -> new FeeRules(new JdbcTemplate(new DriverManagerDataSource(url))).save(
                null, "JP-13102", new Change(0L, new Rate(Mode.FREIGHT, 700L, null)));
        var first = new FreightRow("JP-13101", 0L, 100L);
        var second = new FreightRow("JP-13102", 0L, 200L);
        save(second, first).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("INVALID_STATUS"));
        save(first, second).andExpect(jsonPath("$.errorCode").value("INVALID_STATUS"));
        assertEquals(1, batches);
        read().andExpect(jsonPath("$.data.rows[0].version").value(0))
                .andExpect(jsonPath("$.data.rows[1].yen").value(700));
    }
}

package com.bobbuy.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bobbuy.api.PublicProductBrowseController;
import com.bobbuy.api.PublicProductCatalogController;
import com.bobbuy.api.PublicRecommendationBrowseController;
import com.bobbuy.api.RegionalStorefrontPolicy;
import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.Product;
import com.bobbuy.model.RecommendationItem;
import com.bobbuy.model.RecommendationPost;
import com.bobbuy.repository.CategoryRepository;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.repository.RecommendationItemRepository;
import com.bobbuy.repository.RecommendationPostRepository;
import com.bobbuy.model.GeographicArea;
import com.bobbuy.repository.GeographicAreaRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.regex.Pattern;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@EnabledIfEnvironmentVariable(named = "BOBUY_REGIONAL_TEST_PORT", matches = "[0-9]{4,5}")
class RegionalShelfPostgresTest {
    private static JdbcTemplate jdbc;
    private static StorefrontRegion location;
    private static RegionalShelfService shelves;

    @BeforeAll
    static void migrateDedicatedLocalFixture() {
        String port = System.getenv("BOBUY_REGIONAL_TEST_PORT");
        assertThat(Pattern.matches("[0-9]{4,5}", port)).isTrue();
        var datasource = new PGSimpleDataSource();
        datasource.setURL("jdbc:postgresql://127.0.0.1:" + port + "/bobuy_region");
        datasource.setUser("postgres");
        jdbc = new JdbcTemplate(datasource);
        assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema='public'", Long.class))
            .isZero();
        Flyway.configure().dataSource(datasource).target("62").load().migrate();
        jdbc.update("insert into bb_user(id,name,username,roles) values (100,'Synthetic JP supplier owner','regional-one','[\"AGENT\"]'::jsonb), (200,'Synthetic other owner','regional-two','[\"AGENT\"]'::jsonb)");
        jdbc.update("insert into bb_supplier(id,merchant_id) values ('jp-fixture',100),('other-fixture',200)");
        jdbc.update("insert into bb_product(id,merchant_id) values ('synthetic-costco',100),('synthetic-legacy',100)");
        jdbc.update("insert into bb_trip(id,agent_id,delivery_area,delivery_date,status) values (101,100,'fixture',current_date+2,'IN_PROGRESS'),(201,200,'fixture',current_date+2,'PUBLISHED')");
        var flyway = Flyway.configure().dataSource(datasource).load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(2);
        assertThat(jdbc.queryForList("select script from flyway_schema_history where version in ('62','63','64') order by installed_rank", String.class))
            .containsExactly("V62__ai_system_settings.sql", "V63__customer_address_book.sql", "V64__regional_shelves.sql");
        assertThat(jdbc.queryForObject("select count(*) from bb_product where id in ('synthetic-costco','synthetic-legacy')", Long.class)).isEqualTo(2L);
        flyway.validate();
        assertThat(flyway.migrate().migrationsExecuted).isZero();

        var reference = mock(GeographicAreaRepository.class);
        when(reference.findById(org.mockito.ArgumentMatchers.anyString())).thenAnswer(answer -> {
            String id = answer.getArgument(0);
            var result = jdbc.query("select code,parent_code from bb_geographic_area where code=?", (row,n) -> {
                var record = mock(GeographicArea.class);
                when(record.getCode()).thenReturn(row.getString(1));
                when(record.getParentCode()).thenReturn(row.getString(2));
                return record;
            },id);
            return result.stream().findFirst();
        });
        location = new StorefrontRegion(reference);
        shelves = new RegionalShelfService(new NamedParameterJdbcTemplate(datasource),location,true);
    }

    @AfterEach void clearContext() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }

    private void device(String code, Instant observedAt) {
        var request = new MockHttpServletRequest();
        if (code!=null) request.addHeader(StorefrontRegion.HEADER,code);
        request.addHeader(StorefrontRegion.OBSERVED_AT_HEADER,observedAt.toString());
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @Test
    void browseAndShippingAreIndependentAndFailClosed() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken("agent-100",null,List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
        var product = "synthetic-costco";
        var legacy = "synthetic-legacy";
        var trip = 101L;
        assertThat(shelves.productConfig(legacy).supplierId()).isNull();
        shelves.saveTrip(trip,new RegionalShelfService.TripConfig(List.of("JP"),List.of("TW","JP-13")));
        assertThatThrownBy(() -> shelves.saveProduct(product,new RegionalShelfService.ProductConfig("other-fixture",null,List.of(trip),List.of())))
            .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> shelves.saveProduct(product,new RegionalShelfService.ProductConfig("jp-fixture",null,List.of(201L),List.of())))
            .isInstanceOf(ApiException.class);
        shelves.saveProduct(product,new RegionalShelfService.ProductConfig("jp-fixture",null,List.of(trip),List.of()));
        device("JP",Instant.now());
        assertThat(shelves.visibleProducts().test(product)).isFalse();
        jdbc.update("update bb_trip set status='PUBLISHED' where id=?",trip);
        assertThat(shelves.visibleProducts().test(product)).isTrue();
        assertThat(shelves.visibleProducts().test(legacy)).isFalse();
        verifyPublicHttp(product);
        for (String code : java.util.Arrays.asList("TW","US",null,"JP-99")) {
            device(code,Instant.now());
            assertThat(shelves.visibleProducts().test(product)).isFalse();
        }
        device("JP",Instant.now().minusSeconds(601));
        assertThat(shelves.visibleProducts().test(product)).isFalse();

        device("JP",Instant.now());
        assertThat(shelves.checkoutAllowed(product,trip,"TW")).isFalse();
        shelves.saveSupplier("jp-fixture",List.of("TW"));
        assertThat(shelves.checkoutAllowed(product,trip,"TW")).isTrue();
        assertThat(shelves.checkoutAllowed(product,trip,"US")).isFalse();
        assertThat(shelves.checkoutAllowed(product,trip,null)).isFalse();
        shelves.saveProduct(product,new RegionalShelfService.ProductConfig("jp-fixture",List.of(),List.of(trip),List.of()));
        assertThat(shelves.productConfig(product).shippingOverride()).isEmpty();
        assertThat(shelves.checkoutAllowed(product,trip,"TW")).isFalse();
        shelves.saveProduct(product,new RegionalShelfService.ProductConfig("jp-fixture",List.of("JP-13101"),List.of(trip),List.of()));
        assertThat(shelves.checkoutAllowed(product,trip,"JP-13101")).isTrue();
        assertThat(shelves.checkoutAllowed(product,trip,"JP-13102")).isFalse();
        assertThat(shelves.checkoutAllowed(product,trip,"JP-13")).isFalse();
        shelves.saveProduct(product,new RegionalShelfService.ProductConfig("jp-fixture",null,List.of(trip),List.of()));
        assertThat(shelves.productConfig(product).shippingOverride()).isNull();
        assertThat(shelves.checkoutAllowed(product,trip,"TW")).isTrue();
        shelves.saveSupplier("jp-fixture",List.of("JP-13"));
        assertThat(shelves.checkoutAllowed(product,trip,"TW")).isFalse();
        assertThat(shelves.checkoutAllowed(product,trip,"JP-13101")).isTrue();

        jdbc.update("update bb_trip set delivery_date=current_date-1 where id=?",trip);
        assertThat(shelves.visibleProducts().test(product)).isFalse();
        shelves.saveProduct(product,new RegionalShelfService.ProductConfig("jp-fixture",null,List.of(trip),List.of("JP-13206")));
        // Both records are named 府中市, in different prefectures.
        device("JP-34208",Instant.now());
        assertThat(shelves.visibleProducts().test(product)).isFalse();
        device("JP-13206",Instant.now());
        assertThat(shelves.visibleProducts().test(product)).isTrue();
        assertThat(shelves.checkoutAllowed(product,trip,"JP-13101")).isFalse();
    }

    private void verifyPublicHttp(String id) throws Exception {
        var product = new Product();
        product.setId(id);
        product.setMerchantId(100L);
        product.setName(Map.of("en-US","Synthetic Costco item"));
        var products = mock(ProductRepository.class);
        when(products.findAll()).thenReturn(List.of(product));
        when(products.findAllById(Set.of(id))).thenReturn(List.of(product));
        var posts = mock(RecommendationPostRepository.class);
        var items = mock(RecommendationItemRepository.class);
        var taxonomy = mock(RecommendationTaxonomyService.class);
        var quotes = mock(ReferenceQuoteService.class);
        var catalog = new PublicProductCatalogService(products,posts,items,taxonomy,quotes,mock(CategoryRepository.class));
        ReflectionTestUtils.setField(catalog,"regions",shelves);
        var browse = new PublicProductBrowseService(catalog,mock(ProductMarkerService.class));

        var post = new RecommendationPost();
        post.id=50L;
        post.merchantId=100L;
        post.published=true;
        post.title="Synthetic issue";
        post.body="Synthetic source";
        var item = new RecommendationItem();
        item.id=51L;
        item.postId=post.id;
        item.productId=id;
        item.name="Synthetic Costco item";
        when(posts.findByPublishedTrue()).thenReturn(List.of(post));
        when(posts.findByIdAndPublishedTrue(post.id)).thenReturn(Optional.of(post));
        when(items.findByPostIdInOrderById(List.of(post.id))).thenReturn(List.of(item));
        when(taxonomy.display(List.of(item),true)).thenReturn(List.of(item));
        var recommendations = new RecommendationService(posts,items,null,products,null,null,taxonomy,null,null,null,
            quotes,mock(RecommendationArticleService.class));
        ReflectionTestUtils.setField(recommendations,"regions",shelves);

        var mvc = MockMvcBuilders.standaloneSetup(new PublicProductCatalogController(catalog),
            new PublicProductBrowseController(browse),new PublicRecommendationBrowseController(new PublicRecommendationBrowseService(recommendations)))
            .addFilters(new RegionalStorefrontPolicy()).build();
        for (String area : List.of("JP","TW","US","")) {
            boolean japanese=area.equals("JP");
            var testedAt=Instant.now().toString();
            var catalogPath=get("/api/storefront/product-catalog")
                .header(StorefrontRegion.HEADER,area).header(StorefrontRegion.OBSERVED_AT_HEADER,testedAt);
            mvc.perform(catalogPath).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control","private, no-store"))
                .andExpect(jsonPath("$.data.total").value(japanese?1:0));
            mvc.perform(get("/api/storefront/product-browse").param("query","Costco")
                .header(StorefrontRegion.HEADER,area).header(StorefrontRegion.OBSERVED_AT_HEADER,testedAt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.matchedTotal").value(japanese?1:0));
            mvc.perform(get("/api/storefront/product-browse/{id}",id)
                .header(StorefrontRegion.HEADER,area).header(StorefrontRegion.OBSERVED_AT_HEADER,testedAt))
                .andExpect(status().is(japanese?200:404));
            mvc.perform(get("/api/storefront/recommendation-browse/items").param("query","Costco")
                .header(StorefrontRegion.HEADER,area).header(StorefrontRegion.OBSERVED_AT_HEADER,testedAt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.matchedTotal").value(japanese?1:0));
        }
    }

}

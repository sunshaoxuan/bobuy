package com.bobbuy.livecart;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;

class LiveCartMigrationContractTest {
    @Test
    void migrationAddsCartTablesWithoutRewritingProductPrices() throws Exception {
        String sql = new ClassPathResource("db/migration/V56__live_cart.sql").getContentAsString(StandardCharsets.UTF_8).toLowerCase();
        assertThat(sql).contains("bb_live_cart", "uq_live_cart_customer_merchant", "uq_live_cart_visible_open_product", "bb_live_cart_event");
        assertThat(sql).doesNotContain("update bb_product", "delete from bb_product", "drop table bb_product", "base_price");
        assertThat(sql.indexOf("v56")).isNegative();
    }
}

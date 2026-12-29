package com.bobbuy.api;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static org.assertj.core.api.Assertions.assertThat;

class MerchantProfileMigrationTest {
    @Test void upgradesExistingRowsAndSupportsOldWriters() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:profile_upgrade;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(source);
        db.execute("create table bb_user(id bigint primary key)");
        db.execute("create table bb_trip(id bigint primary key, status varchar(20))");
        db.execute("create table bb_order_header(id bigint primary key)");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V66__merchant_trip_order_workflows.sql")).execute(source);
        db.update("insert into bb_user values (1),(2)");
        UUID id = UUID.randomUUID();
        String insert = "insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1,'Sam')";
        db.update(insert, id);
        db.update(insert, UUID.randomUUID());
        db.update("update bb_merchant_customer_profile set account_id=2 where id=?", id);
        db.update("insert into bb_order_header(id,merchant_profile_id) values (1,?)", id);
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V68__merchant_customer_profiles.sql")).execute(source);
        db.update(insert, UUID.randomUUID());
        assertThat(db.queryForList("select profile_number from bb_merchant_customer_profile", Long.class))
            .hasSize(3).doesNotContainNull().doesNotHaveDuplicates();
        assertThat(db.queryForObject("""
            select p.id from bb_merchant_customer_profile p join bb_order_header o on o.merchant_profile_id=p.id
            where p.account_id=2 and p.alias='Sam' and p.contact_json is null
            """, UUID.class)).isEqualTo(id);
    }
}

package com.bobbuy.service;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.h2.tools.RunScript;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class CustomerSsoMigrationTest {
    @Test
    void addsIdentityConstraintsAndPreservesOldAccountsAndSessionsWhenAppliedTwice() throws Exception {
        try (var db = DriverManager.getConnection("jdbc:h2:mem:sso-migration;MODE=PostgreSQL", "sa", "");
                var sql = db.createStatement()) {
            sql.execute("CREATE TABLE bb_user (id BIGINT PRIMARY KEY)");
            sql.execute("CREATE TABLE bb_refresh_token_session (id BIGINT PRIMARY KEY)");
            sql.execute("INSERT INTO bb_user VALUES (1),(2)");
            sql.execute("INSERT INTO bb_refresh_token_session (id) VALUES (1)");
            for (int run = 0; run < 2; run++) {
                try (var script = new InputStreamReader(getClass().getResourceAsStream(
                        "/db/migration/V62__customer_login_identity.sql"), StandardCharsets.UTF_8)) {
                    RunScript.execute(db, script);
                }
            }
            try (var session = sql.executeQuery("SELECT customer_sso FROM bb_refresh_token_session WHERE id=1")) {
                assertThat(session.next()).isTrue();
                assertThat(session.getBoolean(1)).isFalse();
                assertThat(session.wasNull()).isFalse();
            }
            sql.execute("INSERT INTO bb_customer_login_identity VALUES ('a','google.com','stable',1)");
            assertThatThrownBy(() -> sql.execute(
                    "INSERT INTO bb_customer_login_identity VALUES ('b','google.com','stable',2)"))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> sql.execute(
                    "INSERT INTO bb_customer_login_identity VALUES ('c','google.com','different',1)"))
                    .isInstanceOf(SQLException.class);
            sql.execute("INSERT INTO bb_customer_login_identity VALUES ('d','apple.com','stable',1)");
            sql.execute("DELETE FROM bb_user WHERE id=1");
            try (var identities = sql.executeQuery("SELECT COUNT(*) FROM bb_customer_login_identity")) {
                assertThat(identities.next()).isTrue();
                assertThat(identities.getLong(1)).isZero();
            }
        }
    }
}

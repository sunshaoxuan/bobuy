package com.bobbuy.test;

import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;

/** A cached context keeps its database. Evicting another context must not drop its tables. */
public final class ContextTestDatabase implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    private static final String NAME = "bobbuy.test.database-name";

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        // Generate once, not on each placeholder lookup. Explicit datasource URLs remain untouched.
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource(
            "contextTestDatabase", Map.of(NAME, "bobbuy_" + UUID.randomUUID())));
    }

    public static boolean isTestMemoryUrl(String url, Environment environment) {
        String database = url.split(";", 2)[0];
        return database.equals("jdbc:h2:mem:bobbuy")
            || database.equals("jdbc:h2:mem:" + environment.getRequiredProperty(NAME));
    }
}

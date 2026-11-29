package com.bobbuy.gateway;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.gateway.config.GatewayProperties;
import org.springframework.cloud.gateway.handler.predicate.PathRoutePredicateFactory;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import static org.assertj.core.api.Assertions.assertThat;

class ProductionProfileRouteTest {
  private GatewayProperties productionRoutes() throws Exception {
    Path root = Path.of("").toAbsolutePath();
    while (!root.resolve("infra/nacos/config/gateway-service.yaml").toFile().isFile()) {
      root = root.getParent();
      if (root == null) throw new IllegalStateException("Production route config missing");
    }
    var env = new StandardEnvironment();
    for (var source : new YamlPropertySourceLoader().load("production-gateway",
        new FileSystemResource(root.resolve("infra/nacos/config/gateway-service.yaml")))) {
      env.getPropertySources().addFirst(source);
    }
    return Binder.get(env).bind("spring.cloud.gateway", GatewayProperties.class).get();
  }

  private String destination(GatewayProperties properties, String method, String path) {
    var exchange = MockServerWebExchange.from(MockServerHttpRequest.method(org.springframework.http.HttpMethod.valueOf(method), path));
    var paths = new PathRoutePredicateFactory();
    return properties.getRoutes().stream().filter(route -> route.getPredicates().stream().allMatch(predicate -> {
      assertThat(predicate.getName()).isEqualTo("Path");
      var config = new PathRoutePredicateFactory.Config();
      config.setPatterns(List.copyOf(predicate.getArgs().values()));
      return paths.apply(config).test(exchange);
    })).findFirst().orElseThrow().getUri().toString();
  }

  @Test void profileReadsAndWritesReachCoreBeforeTheBroadAuthRoute() throws Exception {
    var properties = productionRoutes();
    for (String method : List.of("GET", "PATCH")) {
      assertThat(destination(properties, method, "/api/auth/profile")).isEqualTo("lb://core-service");
    }
    // Reverting the exact route must reproduce the original wrong destination.
    properties.getRoutes().removeIf(route -> route.getId().equals("self-profile-route"));
    assertThat(destination(properties, "GET", "/api/auth/profile")).isEqualTo("lb://auth-service");
  }

  @Test void durableCostcoIntakeReachesCoreBeforeTheBroadAiRoute() throws Exception {
    var properties = productionRoutes();
    for (String path : List.of("/api/ai/costco-onboarding", "/api/ai/costco-onboarding/status",
        "/api/ai/costco-onboarding/job-id", "/api/ai/costco-onboarding/photo")) {
      for (String method : List.of("GET", "POST")) {
        assertThat(destination(properties, method, path)).isEqualTo("lb://core-service");
      }
    }
    properties.getRoutes().removeIf(route -> route.getId().equals("costco-onboarding-route"));
    assertThat(destination(properties, "GET", "/api/ai/costco-onboarding")).isEqualTo("lb://ai-service");
    assertThat(destination(properties, "GET", "/api/ai/costco-onboarding/status")).isEqualTo("lb://ai-service");
  }

  @Test void capabilitiesAndPasswordRecoveryReachCoreBeforeTheBroadAuthRoute() throws Exception {
    var properties = productionRoutes();
    assertThat(destination(properties, "GET", "/api/auth/capabilities")).isEqualTo("lb://core-service");
    for (String path : List.of("/api/auth/forgot-password", "/api/auth/reset-password")) {
      assertThat(destination(properties, "POST", path)).isEqualTo("lb://core-service");
    }
    assertThat(properties.getRoutes().stream().map(route -> route.getId()).toList())
        .containsSubsequence("account-capabilities-route", "password-reset-route", "auth-route");
    properties.getRoutes().removeIf(route -> route.getId().equals("password-reset-route") || route.getId().equals("account-capabilities-route"));
    assertThat(destination(properties, "POST", "/api/auth/forgot-password")).isEqualTo("lb://auth-service");
    assertThat(destination(properties, "GET", "/api/auth/login")).isEqualTo("lb://auth-service");
  }

  @Test void signupAndVerificationUseTheCoreMailConfiguration() throws Exception {
    var properties = productionRoutes();
    for (String path : List.of("/api/auth/register", "/api/auth/register-account",
        "/api/auth/email/resend", "/api/auth/email/verify")) {
      assertThat(destination(properties, "POST", path)).isEqualTo("lb://core-service");
    }
    assertThat(destination(properties, "DELETE", "/api/admin/users/42/registration-test"))
        .isEqualTo("lb://core-service");
  }

  @Test void merchantArchiveUsesCoreExplicitly() throws Exception {
    var properties = productionRoutes();
    for (String path : List.of("/api/merchant/product-archive", "/api/merchant/product-archive/export-selection")) {
      assertThat(destination(properties, "GET", path)).isEqualTo("lb://core-service");
    }
    assertThat(properties.getRoutes()).anyMatch(route -> route.getId().equals("merchant-product-archive-route"));
  }

  @Test void existingServiceBoundariesStayIntact() throws Exception {
    var properties = productionRoutes();
    for (String path : List.of("/api/auth/login", "/api/auth/refresh", "/api/auth/me", "/api/auth/profile-other")) {
      assertThat(destination(properties, "POST", path)).isEqualTo("lb://auth-service");
    }
    assertThat(destination(properties, "GET", "/api/storefront/products")).isEqualTo("lb://core-service");
    assertThat(destination(properties, "POST", "/api/ai/chat")).isEqualTo("lb://ai-service");
    assertThat(destination(properties, "GET", "/api/ai/costco-onboarding-other")).isEqualTo("lb://ai-service");
    assertThat(destination(properties, "GET", "/api/chat/messages")).isEqualTo("lb://im-service");
  }
}

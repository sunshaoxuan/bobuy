package com.bobbuy.gateway;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AccountEdgeGateTest {
  @Test void registrationAndPasswordResetMarkersFailClosedIndependently() throws Exception {
    String config = readFromParents();
    String registration = block(config, "location ~ ^/api/auth/(register(-account)?|email/(resend|verify))$");
    String recovery = block(config, "location ~ ^/api/auth/(forgot-password|reset-password)$");
    String maintenance = block(config, "location @api_maintenance");

    assertThat(registration).contains("/var/www/acme/.customer-registration-open");
    assertThat(registration).contains("ACCOUNT_UNAVAILABLE");
    assertThat(registration).doesNotContain("RELEASE_MAINTENANCE");
    assertThat(registration).doesNotContain(".password-reset-open");
    assertThat(registration).doesNotContain("capabilities");

    assertThat(recovery).contains("/var/www/acme/.password-reset-open");
    assertThat(recovery).contains("ACCOUNT_UNAVAILABLE");
    assertThat(recovery).doesNotContain("RELEASE_MAINTENANCE");
    assertThat(recovery).doesNotContain(".customer-registration-open");

    assertThat(maintenance).contains("RELEASE_MAINTENANCE");
    assertThat(maintenance).contains("Release maintenance in progress");
    assertThat(maintenance).doesNotContain("ACCOUNT_UNAVAILABLE");
  }

  private static String readFromParents() throws Exception {
    Path root = Path.of("").toAbsolutePath();
    while (root != null && !root.resolve("infra/nginx/bobuy.conf").toFile().isFile()) root = root.getParent();
    if (root == null) throw new IllegalStateException("nginx config missing");
    return java.nio.file.Files.readString(root.resolve("infra/nginx/bobuy.conf"));
  }

  private static String block(String config, String header) {
    int start = config.indexOf(header);
    assertThat(start).isGreaterThanOrEqualTo(0);
    int open = config.indexOf('{', start);
    int depth = 0;
    for (int index = open; index < config.length(); index++) {
      char current = config.charAt(index);
      if (current == '{') depth++;
      if (current == '}') {
        depth--;
        if (depth == 0) return config.substring(start, index + 1);
      }
    }
    throw new IllegalStateException("Unclosed nginx block: " + header);
  }

  @Test void markerFilesAreNotSharedAcrossGates() throws Exception {
    String config = readFromParents();
    List<String> registrationHits = new ArrayList<>();
    List<String> recoveryHits = new ArrayList<>();
    for (String line : config.split("\n")) {
      if (line.contains(".customer-registration-open")) registrationHits.add(line);
      if (line.contains(".password-reset-open")) recoveryHits.add(line);
    }
    assertThat(registrationHits).hasSize(1);
    assertThat(recoveryHits).hasSize(1);
  }
}

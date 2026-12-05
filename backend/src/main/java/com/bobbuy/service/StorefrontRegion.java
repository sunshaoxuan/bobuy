package com.bobbuy.service;

import com.bobbuy.model.GeographicArea;
import com.bobbuy.repository.GeographicAreaRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class StorefrontRegion {
    public static final String HEADER = "X-Bobuy-Region";
    public static final String OBSERVED_AT_HEADER = "X-Bobuy-Region-Observed-At";
    private static final Duration MAX_AGE = Duration.ofMinutes(10);
    private final GeographicAreaRepository areas;

    public StorefrontRegion(GeographicAreaRepository areas) {
        this.areas = areas;
    }

    public List<String> currentHierarchy(String code, String observedAt, Instant now) {
        if (observedAt == null) return List.of();
        try {
            var timestamp = Instant.parse(observedAt);
            if (timestamp.isAfter(now.plusSeconds(30)) || !timestamp.isAfter(now.minus(MAX_AGE))) return List.of();
        } catch (java.time.format.DateTimeParseException invalid) {
            return List.of();
        }
        return hierarchy(code);
    }

    public List<String> hierarchy(String code) {
        if (code == null || !code.matches("[A-Z]{2}(?:-[0-9]{2}|-[0-9]{5})?")) return List.of();
        List<String> result = new ArrayList<>(3);
        GeographicArea area = areas.findById(code).orElse(null);
        while (area != null) {
            result.add(area.getCode());
            if (area.getParentCode() == null) break;
            area = areas.findById(area.getParentCode()).orElse(null);
        }
        return result.isEmpty() || area == null ? List.of() : List.copyOf(result);
    }
}

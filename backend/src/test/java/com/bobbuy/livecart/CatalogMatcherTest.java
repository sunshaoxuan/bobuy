package com.bobbuy.livecart;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CatalogMatcherTest {
    private static CatalogMatcher.ProductView product(String id, String name) {
        return new CatalogMatcher.ProductView(id, null, Map.of("zh-CN", name), Map.of());
    }

    @Test
    void yellowHeartKiwiMatchesTheClosestListedKiwiWhenTheLiteralNameIsAbsent() {
        var decision = CatalogMatcher.match("黄心猕猴桃", List.of(), List.of(product("green", "绿心猕猴桃"), product("gold", "黄金奇异果"), product("milk", "牛奶")));
        assertThat(decision.kind()).isEqualTo(CatalogMatcher.Kind.MATCHED);
        assertThat(decision.productId()).isEqualTo("green");
    }

    @Test
    void severalCloseKiwisStayAsChoices() {
        var decision = CatalogMatcher.match("猕猴桃", List.of(), List.of(product("gold", "黄心猕猴桃"), product("green", "绿心猕猴桃"), product("milk", "牛奶")));
        assertThat(decision.kind()).isEqualTo(CatalogMatcher.Kind.CANDIDATES);
        assertThat(decision.candidates()).extracting(CatalogMatcher.Candidate::productId).containsExactly("gold", "green");
    }

    @Test
    void semanticHintCanSurfaceASynonymWithoutOutrankingALiteralHit() {
        var decision = CatalogMatcher.match("黄心猕猴桃", List.of("奇异果"), List.of(product("kiwi", "猕猴桃"), product("synonym", "奇异果")));
        assertThat(decision.kind()).isEqualTo(CatalogMatcher.Kind.CANDIDATES);
        assertThat(decision.candidates()).extracting(CatalogMatcher.Candidate::productId).containsExactlyInAnyOrder("kiwi", "synonym");
    }

    @Test
    void unrelatedTextStaysUnmatchable() {
        var decision = CatalogMatcher.match("草莓", List.of(), List.of(product("milk", "牛奶")));
        assertThat(decision.kind()).isEqualTo(CatalogMatcher.Kind.UNMATCHABLE);
        assertThat(decision.productId()).isNull();
        assertThat(decision.candidates()).isEmpty();
    }
}

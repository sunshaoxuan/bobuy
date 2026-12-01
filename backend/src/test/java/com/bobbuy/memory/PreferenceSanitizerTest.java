package com.bobbuy.memory;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class PreferenceSanitizerTest {
    private final PreferenceSanitizer sanitizer = new PreferenceSanitizer();
    @Test void keepsOnlyExplicitShoppingPreferences() {
        assertThat(sanitizer.sanitize(List.of("我喜欢无糖饮料。请避免推荐含花生商品。今天天气好。")))
            .containsExactly("偏好无糖饮料", "避免推荐含花生商品");
    }
    @Test void dropsWholeSentenceWhenItContainsSensitiveOrUncertainData() {
        assertThat(sanitizer.sanitize(List.of(
            "我喜欢红色，电话 13800138000。", "也许我喜欢大号。", "订单 123456 请不要花生。",
            "I prefer blue; email me at buyer@example.com."))).isEmpty();
    }
    @Test void isFailClosedForIdentityHealthAndAddresses() {
        assertThat(sanitizer.sanitize(List.of("我的地址是东京，喜欢咖啡。", "普通聊天", "李女士喜欢红色商品"))).isEmpty();
    }
    @Test void extractsPeanutExclusionWithoutForwardingHealthNarrative() {
        assertThat(sanitizer.sanitize(List.of("我家宝宝对花生过敏，以后别推荐含花生的。")))
            .containsExactly("避免推荐含花生商品");
    }
    @Test void normalizesFiniteHabitsAndSpecificationsAndRejectsIdentifiers() {
        assertThat(sanitizer.sanitize(List.of("我通常买有机牛奶。尺寸偏好大号。I prefer blue shoes.")))
            .containsExactly("偏好有机牛奶", "偏好大号商品", "Prefer blue shoes");
        assertThat(sanitizer.sanitize(List.of("送到青山路松苑三栋。", "单号 ABC12。", "尾款已付。", "证件沪A短号。")))
            .isEmpty();
    }
}

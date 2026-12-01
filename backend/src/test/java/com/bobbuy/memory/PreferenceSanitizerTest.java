package com.bobbuy.memory;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class PreferenceSanitizerTest {
    private final PreferenceSanitizer sanitizer = new PreferenceSanitizer();
    @Test void keepsOnlyExplicitShoppingPreferences() {
        assertThat(sanitizer.sanitize(List.of("我喜欢无糖饮料。请避免推荐含花生商品。今天天气好。")))
            .containsExactly("我喜欢无糖饮料。", "请避免推荐含花生商品。");
    }
    @Test void dropsWholeSentenceWhenItContainsSensitiveOrUncertainData() {
        assertThat(sanitizer.sanitize(List.of(
            "我喜欢红色，电话 13800138000。", "也许我喜欢大号。", "订单 123456 请不要花生。",
            "I prefer blue; email me at buyer@example.com."))).isEmpty();
    }
    @Test void isFailClosedForIdentityHealthAndAddresses() {
        assertThat(sanitizer.sanitize(List.of("我过敏所以避免花生。", "我的地址是东京，喜欢咖啡。", "普通聊天"))).isEmpty();
    }
}

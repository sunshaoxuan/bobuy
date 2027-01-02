package com.bobbuy.service;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.List;
import org.junit.jupiter.api.Test;

class MobilePickingNameTest {
    @Test void readableNicknames() {
        assertThat(MobilePicking.displayName("林小姐（请放门口）")).isEqualTo("林小姐");
        assertThat(MobilePicking.displayName("小林🍓")).isEqualTo("小林🍓");
        assertThat(MobilePicking.displayName("小王2")).isEqualTo("小王2");
    }

    @Test void privateAndInternalNames() {
        for (String value : List.of("C000123","profile-42","user_123","UID123","123456",
                "090-1234-5678","09012345678","林小姐 090 1234 5678","a@example.org",
                "98e8de5e-2122-451b-89c8-693439d90b60","abcdefabcdefabcdef")) {
            assertThat(MobilePicking.displayName(value)).as(value).isEmpty();
        }
    }
}

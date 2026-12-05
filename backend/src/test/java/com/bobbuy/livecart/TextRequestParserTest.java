package com.bobbuy.livecart;

import com.bobbuy.service.LlmGateway;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TextRequestParserTest {
    private final LlmGateway llm = mock(LlmGateway.class);
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void asWrittenDoesNotCallTheModel() {
        var items = TextRequestParser.parse("黄心猕猴桃两箱", false, llm, json);
        assertThat(items).singleElement().satisfies(item -> assertThat(item.fragment()).isEqualTo("黄心猕猴桃两箱"));
        verifyNoInteractions(llm);
    }

    @Test
    void incompleteCoverageIsRejected() {
        when(llm.generate(any(), any(), any())).thenReturn(Optional.of("[{\"fragment\":\"牛奶\",\"name\":\"牛奶\",\"quantity\":1}]"));
        assertThatThrownBy(() -> TextRequestParser.parse("牛奶，草莓", true, llm, json))
            .isInstanceOf(LiveCartException.class).hasMessage("CART_REQUEST_RECOGNITION_FAILED");
    }

    @Test
    void englishListConnectorsAreAllowedOnlyBetweenVerbatimItems() {
        when(llm.generate(any(), any(), any())).thenReturn(Optional.of("""
            [{"fragment":"two bags of apples","name":"apples","quantity":2},
             {"fragment":"yellow kiwis","name":"kiwis","quantity":1},
             {"fragment":"one case of milk","name":"milk","quantity":1},
             {"fragment":"some snacks","name":"snacks","quantity":1}]
            """));
        String list = "two bags of apples, yellow kiwis, one case of milk";
        assertThat(TextRequestParser.parse(list + ", AND some snacks", true, llm, json))
            .extracting(TextRequestParser.Item::fragment)
            .containsExactly("two bags of apples", "yellow kiwis", "one case of milk", "some snacks");
        for (String invalid : new String[]{list + " and not some snacks", list + " or some snacks",
                list + "and some snacks", list + ", some snacks and", "and " + list + ", some snacks"}) {
            assertThatThrownBy(() -> TextRequestParser.parse(invalid, true, llm, json))
                .isInstanceOf(LiveCartException.class).hasMessage("CART_REQUEST_RECOGNITION_FAILED");
        }
    }

    @Test
    void exactFragmentsAndSemanticHintsAreKept() {
        when(llm.generate(any(), any(), any())).thenReturn(Optional.of("""
            [{"fragment":"黄心猕猴桃两箱","name":"黄心猕猴桃","quantity":2,"unit":"箱","quantityConfirmed":true,"hints":["猕猴桃","kiwi"]},
             {"fragment":"草莓","name":"草莓","quantity":1,"hints":[]}]
            """));
        var items = TextRequestParser.parse("黄心猕猴桃两箱，草莓", true, llm, json);
        assertThat(items).hasSize(2);
        assertThat(items.get(0).hints()).contains("kiwi");
        assertThat(items.get(1).name()).isEqualTo("草莓");
    }

    @Test
    void mergedItemNumberKeepsOnlyTheNumberCertainAndDoesNotCloneModelMetadata() {
        when(llm.generate(any(), any(), any())).thenReturn(Optional.of("""
            [{"fragment":"苹果，59363，雪糕","name":"苹果","quantity":4,"unit":"箱","constraints":"红色","quantityConfirmed":true,"hints":["fruit"]}]
            """));

        var items = TextRequestParser.parse("苹果，59363，雪糕", true, llm, json);

        assertThat(items).extracting(TextRequestParser.Item::fragment).containsExactly("苹果", "59363", "雪糕");
        assertThat(items).extracting(TextRequestParser.Item::name).containsExactly("苹果", "59363", "雪糕");
        assertThat(items).allSatisfy(item -> {
            assertThat(item.quantity()).isOne();
            assertThat(item.quantityConfirmed()).isFalse();
            assertThat(item.unit()).isNull();
            assertThat(item.constraints()).isNull();
            assertThat(item.hints()).isEmpty();
        });
    }

    @Test
    void naturalCommaTextIsKeptTogetherAroundAnIndependentItemNumber() {
        when(llm.generate(any(), any(), any())).thenReturn(Optional.of("""
            [{"fragment":"苹果，香甜，59363","name":"苹果","quantity":2,"constraints":"香甜","quantityConfirmed":true}]
            """));

        assertThat(TextRequestParser.parse("苹果，香甜，59363", true, llm, json))
            .extracting(TextRequestParser.Item::fragment).containsExactly("苹果，香甜", "59363");
    }

    @Test
    void numbersInsideWordsAreNotTreatedAsIndependentItemNumbers() {
        when(llm.generate(any(), any(), any())).thenReturn(Optional.of("""
            [{"fragment":"苹果A59363款，雪糕","name":"组合","quantity":1}]
            """));

        assertThat(TextRequestParser.parse("苹果A59363款，雪糕", true, llm, json))
            .singleElement().extracting(TextRequestParser.Item::fragment).isEqualTo("苹果A59363款，雪糕");
    }

    @Test
    void attachedSpecificationNumberIsKeptWhileDelimitedItemNumberIsSplit() {
        when(llm.generate(any(), any(), any())).thenReturn(Optional.of("""
            [{"fragment":"59363克苹果，48271","name":"苹果","quantity":1}]
            """));

        assertThat(TextRequestParser.parse("59363克苹果，48271", true, llm, json))
            .extracting(TextRequestParser.Item::fragment).containsExactly("59363克苹果", "48271");

        when(llm.generate(any(), any(), any())).thenReturn(Optional.of("""
            [{"fragment":"苹果Code59363，48271","name":"苹果","quantity":1}]
            """));

        assertThat(TextRequestParser.parse("苹果Code59363，48271", true, llm, json))
            .extracting(TextRequestParser.Item::fragment).containsExactly("苹果Code59363", "48271");
    }

    @Test
    void itemNumbersAtBothEndsRemainCompleteTokens() {
        when(llm.generate(any(), any(), any())).thenReturn(Optional.of("""
            [{"fragment":"59363，苹果，48271","name":"苹果","quantity":1}]
            """));

        assertThat(TextRequestParser.parse("59363，苹果，48271", true, llm, json))
            .extracting(TextRequestParser.Item::fragment).containsExactly("59363", "苹果", "48271");
    }

    @Test
    void englishSpecificationSeparatedOnlyBySpacesIsNotAnItemNumber() {
        when(llm.generate(any(), any(), any())).thenReturn(Optional.of("""
            [{"fragment":"apples Code 59363, 48271","name":"apples","quantity":1}]
            """));

        assertThat(TextRequestParser.parse("apples Code 59363, 48271", true, llm, json))
            .extracting(TextRequestParser.Item::fragment).containsExactly("apples Code 59363", "48271");
    }
}

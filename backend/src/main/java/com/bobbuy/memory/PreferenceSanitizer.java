package com.bobbuy.memory;

import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** A fail-closed minimizer: only explicit shopping preferences survive. */
@Component
public final class PreferenceSanitizer {
    private static final Pattern SENSITIVE = Pattern.compile(
        "(?iu)(?:\\b[\\w.%+-]+@[\\w.-]+\\.[a-z]{2,}\\b|(?:\\+?\\d[\\d ()-]{6,}\\d)|(?:订单|下单|支付|付款|交易|身份证|护照|地址|住址|收货|phone|email|address|order|payment|passport|health|病|过敏))");
    private static final Pattern PREFERENCE = Pattern.compile(
        "(?iu)(?:喜欢|偏好|不要|避免|不买|只买|推荐|口味|尺寸|颜色|材质|预算|含花生|花生|prefer|avoid|do not|don't|only|allerg)");
    private static final Pattern UNCERTAIN = Pattern.compile("(?iu)(?:可能|也许|大概|不确定|maybe|perhaps|not sure)");

    public List<String> sanitize(List<String> sentences) {
        List<String> result = new ArrayList<>();
        if (sentences == null) return result;
        for (String input : sentences) {
            if (input == null) continue;
            for (String sentence : input.split("(?<=[。！？.!?])\\s*|[\\r\\n]+")) {
                String value = sentence.strip();
                if (!value.isEmpty() && value.length() <= 240 && PREFERENCE.matcher(value).find()
                    && !SENSITIVE.matcher(value).find() && !UNCERTAIN.matcher(value).find()) result.add(value);
            }
        }
        return List.copyOf(result);
    }
}

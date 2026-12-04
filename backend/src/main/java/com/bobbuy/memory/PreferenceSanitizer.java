package com.bobbuy.memory;

import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A fail-closed minimizer: only explicit shopping preferences survive. */
@Component
public final class PreferenceSanitizer {
    private static final Pattern SENSITIVE = Pattern.compile(
        "(?iu)(?:\\b[\\w.%+-]+@[\\w.-]+\\.[a-z]{2,}\\b|\\d|(?:订单|下单|支付|付款|交易|身份证|护照|地址|住址|收货|电话|手机|联系人|姓名|先生|女士|phone|email|address|order|payment|passport))");
    private static final Pattern UNCERTAIN = Pattern.compile("(?iu)(?:可能|也许|大概|不确定|maybe|perhaps|not sure)");
    private static final Pattern PEANUT_EXCLUSION = Pattern.compile("(?iu)(?:花生过敏|避免|不要|别|不买|不推荐)[^。！？.!?]{0,18}(?:花生)|花生[^。！？.!?]{0,12}(?:过敏)");
    private static final Pattern ZH_PREFERENCE = Pattern.compile(
        "(?iu)(?:喜欢|偏好|只买|通常买|习惯买)\\s*(无糖|低糖|低盐|有机|素食|纯素|清真|原味|大号|中号|小号|红色|蓝色|黑色|白色|棉质|不锈钢)(饮料|咖啡|茶|牛奶|零食|食品|商品|衣服|鞋|包装)?");
    private static final Pattern ZH_SPEC = Pattern.compile(
        "(?iu)(?:口味|尺寸|颜色|材质)\\s*(?:偏好|喜欢|要|选)?\\s*(原味|无糖|低糖|低盐|大号|中号|小号|红色|蓝色|黑色|白色|棉质|不锈钢)");
    private static final Pattern EN_PREFERENCE = Pattern.compile(
        "(?iu)\\b(?:prefer|only buy|usually buy)\\s+(sugar[- ]free|low[- ]sugar|low[- ]salt|organic|vegan|plain|large|medium|small|red|blue|black|white|cotton|stainless steel)(?:\\s+(drinks?|coffee|tea|milk|snacks?|food|products?|clothes|shoes))?\\b");

    public List<String> sanitize(List<String> sentences) {
        List<String> result = new ArrayList<>();
        if (sentences == null) return result;
        for (String input : sentences) {
            if (input == null) continue;
            for (String sentence : input.split("(?<=[。！？.!?])\\s*|[\\r\\n]+")) {
                String value = sentence.strip();
                if (value.isEmpty() || value.length() > 240 || UNCERTAIN.matcher(value).find()
                    || SENSITIVE.matcher(value).find()) continue;
                if (PEANUT_EXCLUSION.matcher(value).find()) {
                    result.add("避免推荐含花生商品");
                    continue;
                }
                Matcher preference = ZH_PREFERENCE.matcher(value);
                if (preference.find()) {
                    result.add("偏好" + preference.group(1) + (preference.group(2) == null ? "商品" : preference.group(2)));
                    continue;
                }
                Matcher specification = ZH_SPEC.matcher(value);
                if (specification.find()) {
                    result.add("偏好" + specification.group(1) + "商品");
                    continue;
                }
                Matcher english = EN_PREFERENCE.matcher(value);
                if (english.find()) result.add("Prefer " + english.group(1).toLowerCase()
                    + (english.group(2) == null ? " products" : " " + english.group(2).toLowerCase()));
            }
        }
        return List.copyOf(result);
    }
}

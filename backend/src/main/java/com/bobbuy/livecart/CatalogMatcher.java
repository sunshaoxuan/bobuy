package com.bobbuy.livecart;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Scores a requested name against the merchant's real listed products. */
public final class CatalogMatcher {
    public enum Kind { MATCHED, CANDIDATES, UNMATCHABLE }

    public record ProductView(String id, String itemNumber, Map<String, String> name, Map<String, String> specification) {}

    public record Candidate(String productId, int score) {}

    public record Decision(Kind kind, String productId, List<Candidate> candidates) {}

    private CatalogMatcher() {}

    public static Decision match(String requestedName, List<String> hints, List<ProductView> catalog) {
        if (catalog == null || catalog.isEmpty()) return new Decision(Kind.UNMATCHABLE, null, List.of());
        List<Scored> ranked = new ArrayList<>();
        for (ProductView product : catalog) {
            int literal = best(normalize(requestedName), fields(product));
            int hinted = 0;
            if (hints != null) {
                for (String hint : hints) hinted = Math.max(hinted, best(normalize(hint), fields(product)));
            }
            int score = Math.max(literal, (int) Math.round(hinted * 0.9));
            if (score >= 42) ranked.add(new Scored(product.id(), score));
        }
        ranked.sort(Comparator.comparingInt(Scored::score).reversed().thenComparing(Scored::productId));
        if (ranked.isEmpty()) return new Decision(Kind.UNMATCHABLE, null, List.of());
        Scored top = ranked.get(0);
        Scored second = ranked.size() > 1 ? ranked.get(1) : null;
        if (top.score >= 70 && (second == null || top.score - second.score >= 12)) {
            return new Decision(Kind.MATCHED, top.productId, List.of(new Candidate(top.productId, top.score)));
        }
        return new Decision(Kind.CANDIDATES, null, ranked.stream().limit(5).map(item -> new Candidate(item.productId, item.score)).toList());
    }

    private static int best(String query, List<String> fields) {
        int best = 0;
        for (String field : fields) best = Math.max(best, score(query, normalize(field)));
        return best;
    }

    static int score(String query, String field) {
        if (query.isBlank() || field.isBlank()) return 0;
        if (query.equals(field)) return 100;
        String shorter = query.length() <= field.length() ? query : field;
        String longer = query.length() <= field.length() ? field : query;
        int contained = 0;
        if (shorter.length() >= 2 && longer.contains(shorter)) {
            double ratio = (double) shorter.length() / longer.length();
            contained = ratio >= 0.6 ? 86 : ratio >= 0.4 ? 64 : 50;
        }
        int shared = lcsLength(query, field);
        int overlap = shared >= 2 ? (int) Math.round(90.0 * shared / Math.max(query.length(), field.length())) : 0;
        return Math.max(contained, overlap);
    }

    private static int lcsLength(String left, String right) {
        int[] previous = new int[right.length() + 1];
        int best = 0;
        for (int i = 1; i <= left.length(); i++) {
            int[] current = new int[right.length() + 1];
            for (int j = 1; j <= right.length(); j++) {
                if (left.charAt(i - 1) == right.charAt(j - 1)) {
                    current[j] = previous[j - 1] + 1;
                    best = Math.max(best, current[j]);
                }
            }
            previous = current;
        }
        return best;
    }

    static String normalize(String value) {
        if (value == null) return "";
        String decomposed = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return decomposed.replaceAll("[\\s\\p{Punct}，。、；：！？]+", "");
    }

    private static List<String> fields(ProductView product) {
        List<String> values = new ArrayList<>();
        if (product.itemNumber() != null) values.add(product.itemNumber());
        if (product.name() != null) values.addAll(product.name().values());
        if (product.specification() != null) values.addAll(product.specification().values());
        return values;
    }

    private record Scored(String productId, int score) {}
}

// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.api.pipeline.filter;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * NR-209: finds a catalog brand mentioned in the query ("columbia rain jacket"
 * -> "Columbia"). Only exact, whole-word matches against brand values that
 * actually exist in the engine — so the result is safe to apply as a hard
 * filter: it can never name a brand the catalog doesn't carry.
 *
 * Lookup is by query n-grams (1..MAX_WORDS words) against a prebuilt map,
 * so it's O(query length), not O(17K brands), per request. Longest match
 * wins ("the north face" over "north").
 */
public final class BrandMatcher {

    static final int MAX_WORDS = 4;

    /** Placeholder brands that mean "no brand", never worth filtering on. */
    private static final Set<String> IGNORED = Set.of(
            "generic", "unknown", "unbranded", "no brand", "none", "n/a", "na", "other",
            "others", "various", "misc", "null", "amazon", "brand");

    /** Values must appear on at least this many products to be trusted as a brand. */
    static final long MIN_COUNT = 2;

    private final Map<String, String> byNormalized;

    private BrandMatcher(Map<String, String> byNormalized) {
        this.byNormalized = byNormalized;
    }

    public static BrandMatcher index(List<FacetValueCatalog.FacetValue> values) {
        Map<String, String> map = new HashMap<>();
        for (FacetValueCatalog.FacetValue v : values) {
            if (v.count() < MIN_COUNT || v.value() == null) continue;
            String norm = normalize(v.value());
            // 2-char values only when the catalog writes them as an initialism (LG, HP, 3M),
            // so ordinary words like "in"/"go"/"on" can't collide with a brand.
            boolean initialism = norm.length() == 2 && v.value().trim().matches("[A-Z0-9]{2}");
            if ((norm.length() < 3 && !initialism) || IGNORED.contains(norm)) continue;
            if (norm.split(" ").length > MAX_WORDS) continue;
            // Values are most-frequent-first: keep the commonest spelling on collisions.
            map.putIfAbsent(norm, v.value());
        }
        return new BrandMatcher(map);
    }

    public Optional<String> match(String query) {
        if (query == null || query.isBlank() || byNormalized.isEmpty()) return Optional.empty();
        String[] words = normalize(query).split(" ");
        for (int n = Math.min(MAX_WORDS, words.length); n >= 1; n--) {
            for (int i = 0; i + n <= words.length; i++) {
                String gram = String.join(" ", java.util.Arrays.copyOfRange(words, i, i + n));
                String brand = byNormalized.get(gram);
                if (brand != null) return Optional.of(brand);
            }
        }
        return Optional.empty();
    }

    int size() { return byNormalized.size(); }

    private static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}&' ]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }
}

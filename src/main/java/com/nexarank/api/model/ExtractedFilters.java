// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.api.model;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * NR-TBD: structured filters pulled out of a natural-language query by
 * FILTER_EXTRACTION (rule-based), e.g. "waterproof hiking boots under 100"
 * -> ranges {price: {max: 100}}, searchText "waterproof hiking boots".
 *
 * Returned on EnrichedQuery.extractedFilters. These are HARD filters the
 * client is expected to apply (only ever produced from deterministic
 * patterns or exact catalog-value matches, never from an LLM guess).
 * LLM-inferred signals (LLM_CATEGORY_INFERENCE) are deliberately NOT put
 * here — they're emitted as ordinary soft BoostInstructions instead, so a
 * wrong guess can only reorder results, never hide them.
 *
 * Field names are the tenant's real engine field names, resolved from
 * facet_config (e.g. "price", "brand.keyword"), so any client can apply
 * them directly without knowing SearchX's schema.
 */
public class ExtractedFilters {

    public record Range(Double min, Double max) {}

    /** Engine field -> numeric range, e.g. "price" -> (null, 100.0). */
    private Map<String, Range> ranges = new LinkedHashMap<>();

    /** Engine field -> exact value, e.g. "brand.keyword" -> "Columbia". */
    private Map<String, String> terms = new LinkedHashMap<>();

    /**
     * The query with the filter phrases removed ("under 100", "4 stars and up"),
     * suitable as the text part of the search. Null when nothing was stripped.
     */
    private String searchText;

    public boolean isEmpty() {
        return ranges.isEmpty() && terms.isEmpty();
    }

    public Map<String, Range> getRanges() { return ranges; }
    public void setRanges(Map<String, Range> ranges) { this.ranges = ranges; }

    public Map<String, String> getTerms() { return terms; }
    public void setTerms(Map<String, String> terms) { this.terms = terms; }

    public String getSearchText() { return searchText; }
    public void setSearchText(String searchText) { this.searchText = searchText; }
}

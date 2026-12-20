// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.api.pipeline.filter;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BrandMatcherTest {

    private static FacetValueCatalog.FacetValue v(String value, long count) {
        return new FacetValueCatalog.FacetValue(value, count);
    }

    private final BrandMatcher matcher = BrandMatcher.index(List.of(
            v("Generic", 2878), v("Columbia", 23), v("Nike", 10), v("The North Face", 8),
            v("North", 3), v("Amazon", 1), v("Unknown", 58), v("Tiny", 1), v("LG", 40),
            v("Levi's", 5)));

    @Test
    void matchesWholeWordBrandCaseInsensitively() {
        assertThat(matcher.match("columbia rain jacket")).contains("Columbia");
        assertThat(matcher.match("Mens NIKE running shoes")).contains("Nike");
        assertThat(matcher.match("levi's jeans")).contains("Levi's");
    }

    @Test
    void longestMatchWins() {
        assertThat(matcher.match("the north face jacket")).contains("The North Face");
        assertThat(matcher.match("north jacket")).contains("North");
    }

    @Test
    void ignoresPlaceholderRareAndShortValues() {
        assertThat(matcher.match("generic phone case")).isEmpty();   // placeholder brand
        assertThat(matcher.match("unknown battery")).isEmpty();
        assertThat(matcher.match("tiny house")).isEmpty();          // only 1 product
    }

    @Test
    void twoLetterBrandsOnlyAsInitialisms() {
        assertThat(matcher.match("lg monitor")).contains("LG");
        BrandMatcher m = BrandMatcher.index(List.of(v("Go", 9), v("in", 9)));
        assertThat(m.match("go kart")).isEmpty();
        assertThat(m.match("plug in charger")).isEmpty();
    }

    @Test
    void noPartialWordMatches() {
        assertThat(matcher.match("columbiana coffee")).isEmpty();
        assertThat(matcher.match("nikes")).isEmpty();
    }

    @Test
    void emptyIndexIsSafe() {
        assertThat(BrandMatcher.index(List.of()).match("nike shoes")).isEmpty();
        assertThat(matcher.match(null)).isEmpty();
    }
}

// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.api.pipeline.filter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * NR-TBD: QueryFilterParser is applied as a HARD filter, so false positives
 * (hiding valid products) matter more than misses. Several cases below are
 * the exact queries gemma3:1b got wrong when this was prototyped as an LLM
 * prompt — "below $15" read as a minimum, invented ratings, etc.
 */
class QueryFilterParserTest {

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', nullValues = "null", value = {
        // query                                  | min   | max    | rating | remaining text
        "waterproof hiking boots under 100        | null  | 100.0  | null   | waterproof hiking boots",
        "cheap phone case below $15               | null  | 15.0   | null   | cheap phone case",
        "dog bed between 20 and 40 dollars        | 20.0  | 40.0   | null   | dog bed",
        "dog bed from $40 to $20                  | 20.0  | 40.0   | null   | dog bed",
        "guitar strings rated 4 stars and up      | null  | null   | 4.0    | guitar strings",
        "kitchen knife set over $50               | 50.0  | null   | null   | kitchen knife set",
        "car battery less than a hundred bucks    | null  | 100.0  | null   | car battery",
        "headphones $50-$100                      | 50.0  | 100.0  | null   | headphones",
        "headphones 50 - 100 dollars              | 50.0  | 100.0  | null   | headphones",
        "blender under $1,000 with 4.5+ stars     | null  | 1000.0 | 4.5    | blender",
        "running shoes priced under twenty five dollars | null | 25.0 | null | running shoes",
        "desk lamp at least 3 stars under 40      | null  | 40.0   | 3.0    | desk lamp",
        "tent no more than 200 usd                | null  | 200.0  | null   | tent",
    })
    void extracts(String query, Double min, Double max, Double rating, String remaining) {
        QueryFilterParser.Result r = QueryFilterParser.parse(query.trim());
        assertThat(r.minPrice()).isEqualTo(min);
        assertThat(r.maxPrice()).isEqualTo(max);
        assertThat(r.minRating()).isEqualTo(rating);
        assertThat(r.remainingText()).isEqualTo(remaining.trim());
    }

    @ParameterizedTest(name = "no filter: {0}")
    @CsvSource(delimiter = '|', value = {
        "running shoes for men",
        "best rated cordless drill",
        "tv over 55 inches",
        "toys for kids under 5",
        "power bank over 10000 mah",
        "under armour hoodie",
        "baby stroller",
        "4k monitor",
        "6 pack of socks",
    })
    void leavesNonPriceNumbersAlone(String query) {
        QueryFilterParser.Result r = QueryFilterParser.parse(query.trim());
        assertThat(r.hasAny()).as("should not extract a filter from '%s'", query).isFalse();
        assertThat(r.remainingText()).isEqualTo(query.trim());
    }

    @Test
    void ratingIsNotMistakenForPrice() {
        QueryFilterParser.Result r = QueryFilterParser.parse("blender over 4 stars");
        assertThat(r.minRating()).isEqualTo(4.0);
        assertThat(r.minPrice()).isNull();
        assertThat(r.remainingText()).isEqualTo("blender");
    }

    @Test
    void contradictoryBoundsAreDropped() {
        QueryFilterParser.Result r = QueryFilterParser.parse("shoes over 100 under 50");
        assertThat(r.minPrice()).isNull();
        assertThat(r.maxPrice()).isNull();
        assertThat(r.remainingText()).isEqualTo("shoes over 100 under 50");
    }

    @Test
    void neverStripsTheWholeQuery() {
        QueryFilterParser.Result r = QueryFilterParser.parse("under $20");
        assertThat(r.maxPrice()).isEqualTo(20.0);
        assertThat(r.remainingText()).isEqualTo("under $20");
    }

    @Test
    void blankAndNullAreSafe() {
        assertThat(QueryFilterParser.parse(null).hasAny()).isFalse();
        assertThat(QueryFilterParser.parse("  ").hasAny()).isFalse();
    }
}

// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.api.pipeline.stage;

import com.nexarank.api.pipeline.filter.FacetValueCatalog.FacetValue;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** NR-TBD: the model's answer is only used when it names a real catalog category. */
class LlmCategoryInferenceStageTest {

    private static final List<String> CATS =
            List.of("Sports & Outdoors", "Home & Kitchen", "Home", "Cell Phones & Accessories");

    @Test
    void picksExactAndDecoratedAnswers() {
        assertThat(LlmCategoryInferenceStage.pick("Sports & Outdoors", CATS)).isEqualTo("Sports & Outdoors");
        assertThat(LlmCategoryInferenceStage.pick("**Sports & Outdoors**\nbecause boots", CATS)).isEqualTo("Sports & Outdoors");
        assertThat(LlmCategoryInferenceStage.pick("- Category: home & kitchen", CATS)).isEqualTo("Home & Kitchen");
    }

    @Test
    void longestCandidateWins() {
        assertThat(LlmCategoryInferenceStage.pick("Home & Kitchen", CATS)).isEqualTo("Home & Kitchen");
    }

    @Test
    void rejectsNoneAndInventedCategories() {
        assertThat(LlmCategoryInferenceStage.pick("NONE", CATS)).isNull();
        assertThat(LlmCategoryInferenceStage.pick("Phones & Accessories", CATS)).isNull(); // gemma3:1b's actual answer
        assertThat(LlmCategoryInferenceStage.pick("", CATS)).isNull();
        assertThat(LlmCategoryInferenceStage.pick(null, CATS)).isNull();
    }

    @Test
    void candidatesSkipMalformedValuesAndCapByCount() {
        List<String> c = LlmCategoryInferenceStage.candidates(List.of(
                new FacetValue("Amazon Home", 11266),
                new FacetValue("{\"element\": \"Home & Kitchen\"}", 5232),
                new FacetValue("Sports & Outdoors", 2451),
                new FacetValue(" ", 9)));
        assertThat(c).containsExactly("Amazon Home", "Sports & Outdoors");
    }
}

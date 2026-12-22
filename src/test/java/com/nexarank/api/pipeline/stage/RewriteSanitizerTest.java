// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.api.pipeline.stage;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Inputs are real gemma3:1b outputs captured from the live pipeline. */
class RewriteSanitizerTest {

    @Test
    void rejectsChatPreambles() {
        assertNull(RewriteSanitizer.clean("Okay, here are 5 keywords for eCommerce search terms related to waterproof hiking boots, aiming for a mix of specificity and appeal:"));
        assertNull(RewriteSanitizer.clean("Here are some keywords for Columbia Rain Jacket (5 words max):"));
        assertNull(RewriteSanitizer.clean("Okay, here are some search suggestions based on your initial searches"));
        assertNull(RewriteSanitizer.clean("Sure! Bluetooth speaker"));
    }

    @Test
    void rejectsBlankOverlongOrKeywordTalk() {
        assertNull(RewriteSanitizer.clean(null));
        assertNull(RewriteSanitizer.clean("   \n  "));
        assertNull(RewriteSanitizer.clean("one two three four five six seven eight nine"));
        assertNull(RewriteSanitizer.clean("Top keywords dog bed"));
    }

    @Test
    void keepsCleanKeywordQueries() {
        assertEquals("dad fishing gift", RewriteSanitizer.clean("Dad fishing gift"));
        assertEquals("waterproof hiking boots", RewriteSanitizer.clean("Waterproof hiking boots"));
    }

    @Test
    void stripsLabelsFillerAndDecoration() {
        assertEquals("bluetooth speaker", RewriteSanitizer.clean("Bluetooth speaker search"));
        assertEquals("hiking boots waterproof", RewriteSanitizer.clean("Search: hiking boots waterproof"));
        assertEquals("kids tablet", RewriteSanitizer.clean("Keywords: **kids tablet**\n\nExplanation follows"));
        assertEquals("rain jacket waterproof coat", RewriteSanitizer.clean("1. \"rain jacket, waterproof coat\"."));
    }
}

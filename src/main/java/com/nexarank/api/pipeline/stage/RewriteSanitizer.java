// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.api.pipeline.stage;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Provider-agnostic guard for LLM_QUERY_REWRITE output. Small models answer a
 * "give me keywords" prompt with chat preambles ("Okay, here are 5 keywords
 * for ...:") which, once the rewrite is actually sent to the search engine,
 * would replace the shopper's query with prose. Anything that does not look
 * like a short keyword query is rejected, and the stage keeps the original.
 */
final class RewriteSanitizer {

    static final int MAX_WORDS = 8;

    private static final Pattern LABEL = Pattern.compile(
        "^(keywords?|search|query|rewritten( query)?|expanded( query)?)\\s*:\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern LIST_MARKER = Pattern.compile("^(\\d+[.)]|[-*\u2022])\\s*");
    private static final Pattern TRAILING_FILLER = Pattern.compile(
        "(\\s+(search|keywords?|query))+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern CHATTY = Pattern.compile(
        "^(okay|ok|here|sure|certainly|of course|i |i'm|as an|sorry|unfortunately|based on|this )",
        Pattern.CASE_INSENSITIVE);

    private RewriteSanitizer() {}

    /** Cleaned rewrite, or {@code null} when the output is unusable. */
    static String clean(String llmOutput) {
        if (llmOutput == null) return null;
        String line = null;
        for (String l : llmOutput.split("\\R")) {
            if (!l.isBlank()) { line = l.trim(); break; }
        }
        if (line == null) return null;
        if (CHATTY.matcher(line).find() || line.endsWith(":")) return null;

        line = LABEL.matcher(line.replace("**", "")).replaceFirst("");
        line = LIST_MARKER.matcher(line).replaceFirst("");
        line = line.replaceAll("[\"'`]", "")
                   .replaceAll("[,;]+", " ").replaceAll("\\s+", " ").trim();
        line = TRAILING_FILLER.matcher(line).replaceFirst("").trim();
        if (line.endsWith(".")) line = line.substring(0, line.length() - 1).trim();

        if (line.length() < 2 || line.toLowerCase(Locale.ROOT).contains("keyword")) return null;
        if (line.split(" ").length > MAX_WORDS) return null;
        return line.toLowerCase(Locale.ROOT);
    }
}

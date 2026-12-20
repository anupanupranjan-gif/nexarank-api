// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.api.pipeline.filter;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * NR-TBD: deterministic extraction of price and rating constraints from a
 * natural-language query ("boots under $100", "drill rated 4 stars and up").
 *
 * Deliberately pattern-based, not LLM-based: tested against gemma3:1b, the
 * model inverted "below $15" into a minimum price and invented star ratings
 * that weren't in the query — unacceptable for something applied as a HARD
 * filter. Patterns are boring but never hallucinate.
 *
 * Pure function, no Spring dependencies, so it's trivially unit-testable.
 */
public final class QueryFilterParser {

    public record Result(Double minPrice, Double maxPrice, Double minRating, String remainingText) {
        public boolean hasAny() {
            return minPrice != null || maxPrice != null || minRating != null;
        }
    }

    // A number, either digits ("100", "19.99", "1,000") or a small set of number words.
    private static final String NUM_WORDS =
            // multi-word alternatives first, so "twenty five" isn't matched as just "twenty"
            "a hundred|one hundred|a thousand|twenty five|hundred|thousand|fifteen|twenty|" +
            "thirty|forty|fifty|sixty|seventy|eighty|ninety|ten";
    private static final String NUM = "(\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?|" + NUM_WORDS + ")";
    private static final String CUR_PRE = "(?:\\$|usd\\s*)?";
    private static final String CUR_POST = "(?:\\s*(?:dollars?|bucks|usd))?";

    private static final Map<String, Double> WORD_VALUES = Map.ofEntries(
            Map.entry("a hundred", 100.0), Map.entry("one hundred", 100.0), Map.entry("hundred", 100.0),
            Map.entry("a thousand", 1000.0), Map.entry("thousand", 1000.0),
            Map.entry("ten", 10.0), Map.entry("fifteen", 15.0), Map.entry("twenty", 20.0),
            Map.entry("twenty five", 25.0), Map.entry("thirty", 30.0), Map.entry("forty", 40.0),
            Map.entry("fifty", 50.0), Map.entry("sixty", 60.0), Map.entry("seventy", 70.0),
            Map.entry("eighty", 80.0), Map.entry("ninety", 90.0));

    // ── Rating (checked FIRST so "over 4 stars" is never read as a price) ──────
    private static final Pattern RATING = Pattern.compile(
            "\\b(?:(?:rated|rating|with)\\s+)?(?:at\\s+least\\s+|over\\s+|above\\s+|min(?:imum)?\\s+)?" +
            "([1-5](?:\\.\\d)?)\\s*\\+?\\s*stars?" +
            "(?:\\s+(?:and\\s+up|and\\s+above|or\\s+more|or\\s+higher|or\\s+better|plus|\\+))?\\b",
            Pattern.CASE_INSENSITIVE);

    // ── Price ──────────────────────────────────────────────────────────────────
    private static final Pattern BETWEEN = Pattern.compile(
            "\\b(?:between|from)\\s+" + CUR_PRE + NUM + CUR_POST + "\\s+(?:and|to|-)\\s+" + CUR_PRE + NUM + CUR_POST,
            Pattern.CASE_INSENSITIVE);

    private static final Pattern DASH_RANGE = Pattern.compile(
            "(?<![\\w$])\\$" + NUM + "\\s*-\\s*\\$?" + NUM + CUR_POST + "|\\b" + NUM + "\\s*-\\s*" + NUM + "\\s*(?:dollars?|bucks|usd)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern MAX = Pattern.compile(
            "\\b(under|below|less\\s+than|cheaper\\s+than|up\\s+to|no\\s+more\\s+than|at\\s+most|max(?:imum)?|within)\\s+" +
            CUR_PRE + NUM + CUR_POST + "(?![\\w.])",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern MIN = Pattern.compile(
            "\\b(over|above|more\\s+than|at\\s+least|min(?:imum)?|starting\\s+at)\\s+" +
            CUR_PRE + NUM + CUR_POST + "(?![\\w.])",
            Pattern.CASE_INSENSITIVE);

    // "55 inch", "5 years" — a number followed by a unit is not a price.
    private static final Pattern UNIT_AFTER = Pattern.compile(
            "^\\s*(?:\"|'|inch(?:es)?|in\\b|ft\\b|feet|foot|cm\\b|mm\\b|m\\b|gb\\b|tb\\b|mb\\b|mah\\b|w\\b|watts?|" +
            "v\\b|volts?|amps?|lbs?\\b|pounds?|oz\\b|ounces?|kg\\b|g\\b|grams?|pack|pcs|pieces?|count|ct\\b|" +
            "years?|yrs?|months?|days?|hours?|hrs?|minutes?|mins?|hp\\b|mph\\b|l\\b|liters?|litres?|ml\\b|" +
            "qt\\b|quarts?|gal\\b|gallons?|degrees?|people|persons?|seats?|players?|stars?)",
            Pattern.CASE_INSENSITIVE);

    // "toys for kids under 5" is an age, not a price.
    private static final Set<String> AGE_WORDS = Set.of(
            "kids", "kid", "children", "child", "toddlers", "toddler", "babies", "baby",
            "ages", "age", "boys", "girls", "teens", "infants");

    // Connector words left dangling at either end once a filter phrase is cut out.
    private static final Set<String> DANGLING = Set.of(
            "for", "with", "and", "that", "are", "is", "priced", "price", "prices", "costing",
            "cost", "costs", "rated", "rating", "which", "at", "of", "a", "an", "around", "about");

    private QueryFilterParser() {}

    public static Result parse(String query) {
        if (query == null || query.isBlank()) return new Result(null, null, null, query);

        String text = query;
        Double minRating = null;
        Double minPrice = null;
        Double maxPrice = null;

        Matcher r = RATING.matcher(text);
        if (r.find()) {
            double v = Double.parseDouble(r.group(1));
            if (v >= 1 && v <= 5) {
                minRating = v;
                text = cut(text, r.start(), r.end());
            }
        }

        Matcher b = BETWEEN.matcher(text);
        if (b.find()) {
            Double lo = value(b.group(1)), hi = value(b.group(2));
            if (lo != null && hi != null) {
                minPrice = Math.min(lo, hi);
                maxPrice = Math.max(lo, hi);
                text = cut(text, b.start(), b.end());
            }
        }

        if (minPrice == null && maxPrice == null) {
            Matcher d = DASH_RANGE.matcher(text);
            if (d.find()) {
                Double lo = value(d.group(1) != null ? d.group(1) : d.group(3));
                Double hi = value(d.group(2) != null ? d.group(2) : d.group(4));
                if (lo != null && hi != null) {
                    minPrice = Math.min(lo, hi);
                    maxPrice = Math.max(lo, hi);
                    text = cut(text, d.start(), d.end());
                }
            }
        }

        if (maxPrice == null) {
            Match m = findPrice(MAX, text);
            if (m != null) { maxPrice = m.value; text = cut(text, m.start, m.end); }
        }
        if (minPrice == null) {
            Match m = findPrice(MIN, text);
            if (m != null) { minPrice = m.value; text = cut(text, m.start, m.end); }
        }

        // Reversed bounds ("over 100 under 50") — the query contradicts itself; trust neither.
        if (minPrice != null && maxPrice != null && minPrice > maxPrice) {
            minPrice = null;
            maxPrice = null;
            text = query;
            if (minRating != null) {
                Matcher r2 = RATING.matcher(text);
                if (r2.find()) text = cut(text, r2.start(), r2.end());
            }
        }

        String remaining = tidy(text);
        if (remaining.isBlank()) remaining = query.trim();
        return new Result(minPrice, maxPrice, minRating, remaining);
    }

    // ── internals ──────────────────────────────────────────────────────────────

    private record Match(double value, int start, int end) {}

    private static Match findPrice(Pattern p, String text) {
        Matcher m = p.matcher(text);
        while (m.find()) {
            String rest = text.substring(m.end());
            if (UNIT_AFTER.matcher(rest).find()) continue;
            if (precededByAgeWord(text, m.start())) continue;
            Double v = value(m.group(2));
            if (v == null || v <= 0) continue;
            return new Match(v, m.start(), m.end());
        }
        return null;
    }

    private static boolean precededByAgeWord(String text, int start) {
        String before = text.substring(0, start).trim().toLowerCase(Locale.ROOT);
        if (before.isEmpty()) return false;
        String[] words = before.split("\\s+");
        return AGE_WORDS.contains(words[words.length - 1]);
    }

    private static Double value(String token) {
        if (token == null) return null;
        String t = token.trim().toLowerCase(Locale.ROOT);
        Double w = WORD_VALUES.get(t.replaceAll("\\s+", " "));
        if (w != null) return w;
        try {
            return Double.parseDouble(t.replace(",", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String cut(String text, int start, int end) {
        return text.substring(0, start) + " " + text.substring(end);
    }

    private static String tidy(String text) {
        List<String> words = new ArrayList<>(List.of(text.trim().split("\\s+")));
        words.removeIf(String::isBlank);
        while (!words.isEmpty() && DANGLING.contains(words.get(words.size() - 1).toLowerCase(Locale.ROOT))) {
            words.remove(words.size() - 1);
        }
        while (!words.isEmpty() && DANGLING.contains(words.get(0).toLowerCase(Locale.ROOT))) {
            words.remove(0);
        }
        return String.join(" ", words).trim();
    }
}

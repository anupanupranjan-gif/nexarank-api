// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.api.pipeline.stage;

import com.nexarank.api.model.ExtractedFilters;
import com.nexarank.api.pipeline.PipelineContext;
import com.nexarank.api.pipeline.PipelineStage;
import com.nexarank.api.pipeline.filter.BrandMatcher;
import com.nexarank.api.pipeline.filter.FacetValueCatalog;
import com.nexarank.api.pipeline.filter.QueryFilterParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * NR-209: turns constraints written into the query text into structured,
 * HARD filters the search engine can apply:
 *
 *   "columbia waterproof boots under $100 rated 4 stars and up"
 *     -> ranges {price: max 100, rating: min 4}, terms {brand.keyword: Columbia}
 *     -> currentQuery "columbia waterproof boots"
 *
 * Without this, "under 100" is just two more words in the BM25/vector query —
 * the engine happily returns $150 boots, and Ask AI's RAG step has to notice
 * that from 8 products.
 *
 * Runs FIRST in PRE_QUERY (order=5), on the raw query, before STOPWORD_REMOVAL
 * can delete "under"/"between" or SPELL_CORRECTION can touch "$100". The
 * filter phrase is then stripped from currentQuery, so every later stage —
 * including RULE_APPLICATION's trigger matching (via preRewriteQuery) — sees
 * "waterproof boots", not "waterproof boots under 100".
 *
 * Deterministic only (QueryFilterParser patterns + exact brand-value match).
 * The LLM never produces a hard filter: see LlmCategoryInferenceStage.
 *
 * Skips any field the shopper already filtered explicitly (selectedFacets),
 * and any filter whose field isn't configured as a facet for this project.
 */
@Component
public class FilterExtractionStage implements PipelineStage {

    private static final Logger log = LoggerFactory.getLogger(FilterExtractionStage.class);

    private final FacetValueCatalog catalog;

    public FilterExtractionStage(FacetValueCatalog catalog) {
        this.catalog = catalog;
    }

    @Override public String name()       { return "FILTER_EXTRACTION"; }
    @Override public StageGroup group()  { return StageGroup.PRE_QUERY; }
    @Override public int defaultOrder()  { return 5; }

    @Override
    public void execute(PipelineContext context) {
        long start = System.currentTimeMillis();
        String input = context.getCurrentQuery();

        if (context.isMatchAll()) {
            context.addTrace(name(), input, "skipped (match-all)", 0, true);
            return;
        }

        try {
            FacetValueCatalog.FacetFields fields = catalog.fields();
            ExtractedFilters filters = new ExtractedFilters();
            List<String> found = new ArrayList<>();

            QueryFilterParser.Result parsed = QueryFilterParser.parse(input);
            boolean hasPrice = parsed.minPrice() != null || parsed.maxPrice() != null;
            boolean priceUsable = hasPrice && usable(fields.price(), context);
            boolean ratingUsable = parsed.minRating() != null && usable(fields.rating(), context);

            if (priceUsable) {
                filters.getRanges().put(fields.price(),
                        new ExtractedFilters.Range(parsed.minPrice(), parsed.maxPrice()));
                found.add(fields.price() + "=" + range(parsed.minPrice(), parsed.maxPrice()));
            }
            if (ratingUsable) {
                filters.getRanges().put(fields.rating(), new ExtractedFilters.Range(parsed.minRating(), null));
                found.add(fields.rating() + ">=" + parsed.minRating());
            }

            // Strip the filter phrases from the query text only when EVERY parsed constraint
            // became a filter — otherwise e.g. "4 stars and up" would vanish from the query
            // on a project with no rating facet, with nothing applied in its place.
            boolean allUsable = (!hasPrice || priceUsable) && (parsed.minRating() == null || ratingUsable);
            String remaining = parsed.hasAny() && allUsable ? parsed.remainingText() : input;

            if (usable(fields.brand(), context)) {
                BrandMatcher matcher = catalog.derived(fields.brand(), "brandMatcher", BrandMatcher::index);
                Optional<String> brand = matcher.match(remaining);
                // Brand words stay in the query text — they're also relevance signal.
                brand.ifPresent(b -> {
                    filters.getTerms().put(fields.brand(), b);
                    found.add(fields.brand() + "=" + b);
                });
            }

            long took = System.currentTimeMillis() - start;
            if (filters.isEmpty()) {
                context.addTrace(name(), input, "no price, rating or brand in the query", took, true);
                return;
            }

            if (!remaining.equals(input)) {
                filters.setSearchText(remaining);
                context.setCurrentQuery(remaining);
            }
            context.setExtractedFilters(filters);

            String summary = String.join(", ", found)
                    + (filters.getSearchText() != null ? " | text='" + remaining + "'" : "");
            log.info("FILTER_EXTRACTION '{}' -> {} took={}ms", input, summary, took);
            context.addTrace(name(), input, summary, took, false);

        } catch (Exception e) {
            long took = System.currentTimeMillis() - start;
            log.warn("FILTER_EXTRACTION failed for '{}': {} — passthrough", input, e.getMessage());
            context.addTrace(name(), input, "error: " + e.getMessage(), took, false);
        }
    }

    /** Field is configured for this project and the shopper hasn't already filtered on it. */
    private static boolean usable(String field, PipelineContext context) {
        if (field == null) return false;
        var selected = context.getSelectedFacets();
        String bare = field.endsWith(".keyword") ? field.substring(0, field.length() - 8) : field;
        return !selected.containsKey(field) && !selected.containsKey(bare);
    }

    private static String range(Double min, Double max) {
        return "[" + (min != null ? min : "") + ".." + (max != null ? max : "") + "]";
    }
}

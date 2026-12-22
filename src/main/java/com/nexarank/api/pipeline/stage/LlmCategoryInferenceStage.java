// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.api.pipeline.stage;

import com.nexarank.api.adapter.LlmAdapterFactory;
import com.nexarank.api.model.EnrichedQuery;
import com.nexarank.api.model.LlmConfig;
import com.nexarank.api.pipeline.PipelineContext;
import com.nexarank.api.pipeline.PipelineStage;
import com.nexarank.api.pipeline.filter.FacetValueCatalog;
import com.nexarank.api.service.LlmConfigService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * NR-TBD: asks the tenant's LLM which catalog category a query belongs to
 * ("waterproof hiking boots" -> "Sports & Outdoors") and emits it as a SOFT
 * boost on the category field — never a filter.
 *
 * Why a boost: with gemma3:1b this guess was right ~5 times in 11 when
 * prototyped (it labels most things "Tools & Home Improvement"). As a filter
 * a wrong guess would hide every relevant product; as a boost it can only
 * reorder. Accuracy improves with the tenant's model choice (LlmConfig),
 * with no code change.
 *
 * The answer is only used if it exactly names one of the candidate values
 * fetched live from the engine (ADR-007) — the model can't invent a category.
 *
 * Runs after classification (order=32). Skipped for NAVIGATIONAL queries
 * (user named a specific product), when the shopper already picked a
 * category, when there's no category facet, or when no LLM is configured.
 * Costs one LLM round trip (~2-3s on gemma3:1b on this VM) whenever enabled.
 */
@Component
public class LlmCategoryInferenceStage implements PipelineStage {

    private static final Logger log = LoggerFactory.getLogger(LlmCategoryInferenceStage.class);

    /** How many of the most frequent category values are offered to the model. */
    static final int MAX_CANDIDATES = 25;
    static final float BOOST_FACTOR = 1.5f;

    private final LlmConfigService llmConfigService;
    private final LlmAdapterFactory adapterFactory;
    private final FacetValueCatalog catalog;

    public LlmCategoryInferenceStage(LlmConfigService llmConfigService, LlmAdapterFactory adapterFactory,
                                     FacetValueCatalog catalog) {
        this.llmConfigService = llmConfigService;
        this.adapterFactory   = adapterFactory;
        this.catalog          = catalog;
    }

    @Override public String name()       { return "LLM_CATEGORY_INFERENCE"; }
    @Override public StageGroup group()  { return StageGroup.PRE_QUERY; }
    @Override public int defaultOrder()  { return 32; }

    @Override
    public void execute(PipelineContext context) {
        long start = System.currentTimeMillis();
        String query = context.getCurrentQuery();

        if (context.isMatchAll()) {
            context.addTrace(name(), query, "skipped (match-all)", 0, true);
            return;
        }
        if ("NAVIGATIONAL".equals(context.getQueryClass())) {
            context.addTrace(name(), query, "skipped (navigational query)", 0, true);
            return;
        }

        try {
            String field = catalog.fields().category();
            if (field == null) {
                context.addTrace(name(), query, "skipped (no category facet configured)", 0, true);
                return;
            }
            String bare = field.endsWith(".keyword") ? field.substring(0, field.length() - 8) : field;
            if (context.getSelectedFacets().containsKey(field) || context.getSelectedFacets().containsKey(bare)) {
                context.addTrace(name(), query, "skipped (category already selected)", 0, true);
                return;
            }

            LlmConfig config = llmConfigService.getConfig().orElse(null);
            if (config == null) {
                context.addTrace(name(), query, "skipped (no LLM config)", 0, true);
                return;
            }

            List<String> candidates = candidates(catalog.values(field));
            if (candidates.isEmpty()) {
                context.addTrace(name(), query, "skipped (no category values from engine)",
                        System.currentTimeMillis() - start, true);
                return;
            }

            String prompt = config.getEffectivePromptTemplate(LlmConfig.PROMPT_KEY_CATEGORY_INFERENCE)
                    .replace("{{CATEGORIES}}", candidates.stream().map(c -> "- " + c).collect(Collectors.joining("\n")));
            prompt = prompt.contains("%s") ? String.format(prompt, query) : prompt + "\n" + query;

            String raw = adapterFactory.getAdapter(config).complete(prompt, config, 0.0, 16);
            long took = System.currentTimeMillis() - start;

            String chosen = pick(raw, candidates);
            if (chosen == null) {
                log.info("LLM_CATEGORY_INFERENCE '{}' -> no confident category took={}ms", query, took);
                context.addTrace(name(), query, "no confident category ('" + raw + "')", took, false);
                return;
            }

            context.addInferredBoost(new EnrichedQuery.BoostInstruction(field, chosen, BOOST_FACTOR));
            log.info("LLM_CATEGORY_INFERENCE '{}' -> {}={} (boost x{}) took={}ms provider={}",
                    query, field, chosen, BOOST_FACTOR, took, config.getProvider());
            context.addTrace(name(), query, "boost " + field + "=" + chosen + " x" + BOOST_FACTOR, took, false);

        } catch (Exception e) {
            long took = System.currentTimeMillis() - start;
            log.warn("LLM_CATEGORY_INFERENCE failed for '{}': {} — no boost", query, e.getMessage());
            context.addTrace(name(), query, "error: " + e.getMessage(), took, false);
        }
    }

    /**
     * Top category values by product count, skipping malformed values (catalog
     * ingestion artifacts like {"element": "Home & Kitchen"} exist in SearchX's
     * index) that would only confuse the model.
     */
    static List<String> candidates(List<FacetValueCatalog.FacetValue> values) {
        return values.stream()
                .filter(v -> v.value() != null && !v.value().isBlank())
                .filter(v -> !v.value().contains("{") && !v.value().contains("\""))
                .sorted(Comparator.comparingLong(FacetValueCatalog.FacetValue::count).reversed())
                .limit(MAX_CANDIDATES)
                .map(FacetValueCatalog.FacetValue::value)
                .toList();
    }

    /**
     * Maps the model's free text to exactly one candidate, or null. Longest
     * candidate first so "Home & Kitchen" wins over "Home" if both exist.
     */
    static String pick(String raw, List<String> candidates) {
        if (raw == null || raw.isBlank()) return null;
        String first = raw.strip().split("\\R", 2)[0]
                .replaceAll("[*\"`]", "")
                .replaceFirst("^[-\\s]+", "")
                .replaceFirst("(?i)^category\\s*:\\s*", "")
                .trim()
                .toLowerCase(Locale.ROOT);
        if (first.isEmpty() || first.startsWith("none")) return null;
        return candidates.stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .filter(c -> first.equals(c.toLowerCase(Locale.ROOT)) || first.contains(c.toLowerCase(Locale.ROOT)))
                .findFirst()
                .orElse(null);
    }
}

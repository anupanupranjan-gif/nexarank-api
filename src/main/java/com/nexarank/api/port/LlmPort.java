// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.api.port;

import com.nexarank.api.model.LlmConfig;

/**
 * Engine-agnostic port for LLM interactions.
 *
 * Implementations: OllamaLlmAdapter, OpenAiLlmAdapter (future), etc.
 * Selected at runtime by LlmAdapterFactory based on LlmConfig.provider.
 *
 * To add a new provider: implement this interface, annotate @Component. Done.
 */
public interface LlmPort {

    /** Provider this adapter handles. */
    LlmConfig.LlmProvider supportedProvider();

    /**
     * Test connectivity to the configured LLM provider.
     * Returns true if reachable and responding.
     */
    boolean testConnection(LlmConfig config);

    /**
     * Rewrite/expand a search query using the configured LLM.
     * Returns the rewritten query, or the original if rewrite fails.
     * Must never throw — always returns a usable string.
     *
     * @param query          the current search query
     * @param promptTemplate the prompt template with %s placeholder for the query
     * @param config         LLM connection config
     */
    String rewrite(String query, String promptTemplate, LlmConfig config);

    /**
     * Classify eCommerce search intent using the configured LLM.
     * Returns the model's best-effort cleaned response text — the caller is
     * responsible for validating it against the known intent labels, since
     * small models can wrap the label in extra words the adapter can't
     * confidently strip. Returns null (not the label) if the call fails or
     * the response is empty. Must never throw.
     *
     * @param query          the current search query
     * @param promptTemplate the prompt template with %s placeholder for the query
     * @param config         LLM connection config
     */
    String classify(String query, String promptTemplate, LlmConfig config);

    /**
     * NR-209: run an already-fully-built prompt and return the model's raw text
     * (trimmed), or null on failure/empty response. Unlike rewrite()/classify()
     * this does no template substitution and no response cleanup — the caller
     * owns both, because the expected output shape is caller-specific (e.g.
     * LLM_CATEGORY_INFERENCE validates against a list of catalog values).
     * Must never throw.
     */
    String complete(String prompt, LlmConfig config, double temperature, int maxTokens);
}

// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.api.pipeline;

import com.nexarank.api.model.EnrichedQuery;

import java.util.List;

/**
 * NR-209: Pipeline Editor preview — the normal enrich result plus one report
 * per enabled stage, in execution order, including stages that did not need
 * to run, so a merchandiser can see what every active stage did for a query.
 */
public record PipelinePreview(EnrichedQuery result, long totalMs, List<StageReport> stages) {

    public enum Status {
        /** Ran and did something (or tried to). */
        RAN,
        /** Enabled, but nothing to do for this query (reason in message). */
        NOT_NEEDED,
        /** Not part of enrich() at all (e.g. ZERO_RESULT_RECOVERY). */
        NOT_APPLICABLE,
        /** Ran and failed; search continued without it. */
        ERROR
    }

    public record StageReport(String stageName, String group, int order,
                              Status status, String message, String input, long durationMs) {}
}

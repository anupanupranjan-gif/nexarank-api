// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.api.pipeline;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** NR-209: the Pipeline Editor preview reports every enabled stage, in order, with a status. */
class QueryPipelineOrchestratorPreviewTest {

    private static PipelineStage stage(String name, PipelineStage.StageGroup group, int order,
                                       Consumer<PipelineContext> body) {
        return new PipelineStage() {
            @Override public String name() { return name; }
            @Override public StageGroup group() { return group; }
            @Override public int defaultOrder() { return order; }
            @Override public void execute(PipelineContext c) { body.accept(c); }
        };
    }

    private static Map<String, Object> row(String name, boolean enabled, int order) {
        return Map.of("stage_name", name, "enabled", enabled, "stage_order", order);
    }

    @Test
    void reportsEnabledStagesInOrderWithStatusAndSkipsDisabledOnes() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), (Object) any(), (Object) any())).thenReturn(List.of(
            row("STOPWORDS", true, 20),          // config order puts it AFTER FILTER
            row("FILTER", true, 5),
            row("OFF_STAGE", false, 30),
            row("ZERO_RESULT_RECOVERY", true, 30)));

        var pre = PipelineStage.StageGroup.PRE_QUERY;
        var post = PipelineStage.StageGroup.POST_QUERY;
        List<PipelineStage> stages = List.of(
            stage("STOPWORDS", pre, 1, c -> c.addTrace("STOPWORDS", "the boots", "skipped (no stopwords found)", 0, true)),
            stage("FILTER", pre, 2, c -> c.addTrace("FILTER", "boots under 100", "price=[..100]", 3, false)),
            stage("OFF_STAGE", pre, 3, c -> { throw new AssertionError("disabled stage must not run"); }),
            stage("SILENT", pre, 40, c -> { }),
            stage("POST_FAIL", post, 10, c -> c.addTrace("POST_FAIL", "q", "error: boom", 7, false)));

        var orchestrator = new QueryPipelineOrchestrator(stages, new PipelineStageConfigService(jdbc), new SimpleMeterRegistry());
        PipelinePreview preview = orchestrator.preview("boots under 100", null, "search-results", null, null);

        assertNotNull(preview.result());
        List<String> names = preview.stages().stream().map(PipelinePreview.StageReport::stageName).toList();
        assertEquals(List.of("FILTER", "STOPWORDS", "SILENT", "POST_FAIL", "ZERO_RESULT_RECOVERY"), names);

        Map<String, PipelinePreview.StageReport> byName = new java.util.HashMap<>();
        preview.stages().forEach(r -> byName.put(r.stageName(), r));
        assertEquals(PipelinePreview.Status.RAN, byName.get("FILTER").status());
        assertEquals("price=[..100]", byName.get("FILTER").message());
        assertEquals(3, byName.get("FILTER").durationMs());
        assertEquals(PipelinePreview.Status.NOT_NEEDED, byName.get("STOPWORDS").status());
        assertEquals("skipped (no stopwords found)", byName.get("STOPWORDS").message());
        assertEquals(PipelinePreview.Status.RAN, byName.get("SILENT").status());
        assertEquals(PipelinePreview.Status.ERROR, byName.get("POST_FAIL").status());
        assertEquals(PipelinePreview.Status.NOT_APPLICABLE, byName.get("ZERO_RESULT_RECOVERY").status());
    }

    @Test
    void zeroResultRecoveryOmittedWhenDisabled() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), (Object) any(), (Object) any())).thenReturn(List.of(row("ZERO_RESULT_RECOVERY", false, 30)));
        var orchestrator = new QueryPipelineOrchestrator(List.of(), new PipelineStageConfigService(jdbc), new SimpleMeterRegistry());
        assertEquals(List.of(), orchestrator.preview("boots", null, "search-results", null, null).stages());
    }
}

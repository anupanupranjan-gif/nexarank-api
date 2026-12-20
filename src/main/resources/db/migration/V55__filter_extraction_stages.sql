-- Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
-- V55 (NR-TBD): seed the two query-understanding stages into pipeline_stage_config.
--
-- FILTER_EXTRACTION (order 5): rule-based price/rating/brand extraction from the
--   query text into EnrichedQuery.extractedFilters, and strips the filter phrase
--   from the query used for rule matching.
-- LLM_CATEGORY_INFERENCE (order 32): LLM guess at the catalog category, emitted
--   as a soft boost. One LLM round trip per enrich() call when enabled.
--
-- Both seeded DISABLED for every existing project, same opt-in convention as
-- LLM_QUERY_CLASSIFICATION (V44): enabling FILTER_EXTRACTION changes which text
-- rule triggers match against, and LLM_CATEGORY_INFERENCE adds latency, so
-- neither should switch on silently for tenants that didn't ask for it.
-- Enable per project from the Pipeline Editor.

INSERT INTO pipeline_stage_config
    (tenant_id, project_id, stage_name, stage_group, stage_order, enabled)
SELECT p.tenant_id, p.id, 'FILTER_EXTRACTION', 'PRE_QUERY', 5, FALSE
FROM projects p
ON CONFLICT (tenant_id, project_id, stage_name) DO NOTHING;

INSERT INTO pipeline_stage_config
    (tenant_id, project_id, stage_name, stage_group, stage_order, enabled)
SELECT p.tenant_id, p.id, 'LLM_CATEGORY_INFERENCE', 'PRE_QUERY', 32, FALSE
FROM projects p
ON CONFLICT (tenant_id, project_id, stage_name) DO NOTHING;

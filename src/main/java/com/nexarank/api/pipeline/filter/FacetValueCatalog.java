// Copyright (c) 2026 Anup Ranjan. Licensed under Apache 2.0 (https://www.apache.org/licenses/LICENSE-2.0)
package com.nexarank.api.pipeline.filter;

import com.nexarank.api.model.FacetConfig;
import com.nexarank.api.security.TenantContext;
import com.nexarank.api.service.FacetConfigService;
import com.nexarank.api.service.FacetValuesService;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * NR-TBD: cached view of the tenant's facet fields and their live values, for
 * the FILTER_EXTRACTION and LLM_CATEGORY_INFERENCE stages.
 *
 * Both stages run on every enrich() call, which has a <20ms p99 budget for the
 * non-LLM path — so neither the facet_config lookup nor the (potentially
 * 17K-bucket) terms aggregation can happen per request. Facet fields are
 * cached 30s (same as PipelineStageConfigService); facet values 10 minutes,
 * since catalog brands/categories change on indexing timescales, not
 * per-request. A failed/empty value fetch is cached for only 60s so a
 * transient engine outage doesn't disable extraction for 10 minutes.
 *
 * Fields are resolved by naming convention against the tenant's real
 * facet_config (an enabled RANGE facet whose field contains "price", a TERMS
 * facet containing "brand", ...) so the emitted filters use the tenant's own
 * engine field names, e.g. "brand.keyword" for SearchX.
 */
@Component
public class FacetValueCatalog {

    private static final long FIELDS_TTL_MS = 30_000;
    private static final long VALUES_TTL_MS = 600_000;
    private static final long EMPTY_VALUES_TTL_MS = 60_000;

    /** Terms-aggregation size cap when loading values (SearchX has ~17K brands). */
    static final int MAX_VALUES = 20_000;

    public record FacetFields(String price, String rating, String brand, String category) {}

    public record FacetValue(String value, long count) {}

    private record Cached<T>(T value, long expiresAt) {}

    private final FacetConfigService facetConfigService;
    private final FacetValuesService facetValuesService;

    private final Map<String, Cached<FacetFields>> fieldsCache = new ConcurrentHashMap<>();
    private final Map<String, Cached<List<FacetValue>>> valuesCache = new ConcurrentHashMap<>();

    public FacetValueCatalog(FacetConfigService facetConfigService, FacetValuesService facetValuesService) {
        this.facetConfigService = facetConfigService;
        this.facetValuesService = facetValuesService;
    }

    public FacetFields fields() {
        String key = TenantContext.getTenantId() + "::" + TenantContext.getProjectId();
        return cached(fieldsCache, key, FIELDS_TTL_MS, this::loadFields, f -> false);
    }

    /** Values for one field, most frequent first. Empty if the engine is unreachable. */
    public List<FacetValue> values(String field) {
        if (field == null) return List.of();
        String key = TenantContext.getTenantId() + "::" + TenantContext.getProjectId() + "::" + field;
        return cached(valuesCache, key, VALUES_TTL_MS, () -> loadValues(field), List::isEmpty);
    }

    /**
     * A structure derived from a field's values (e.g. a brand lookup index),
     * built once per values refresh instead of on every request. The derived
     * entry is rebuilt whenever the underlying values list is reloaded.
     */
    @SuppressWarnings("unchecked")
    public <T> T derived(String field, String name, java.util.function.Function<List<FacetValue>, T> builder) {
        List<FacetValue> vals = values(field);
        String key = TenantContext.getTenantId() + "::" + TenantContext.getProjectId() + "::" + field + "::" + name;
        Derived<?> d = derivedCache.get(key);
        if (d != null && d.source() == vals) return (T) d.value();
        T built = builder.apply(vals);
        derivedCache.put(key, new Derived<>(vals, built));
        return built;
    }

    private record Derived<T>(List<FacetValue> source, T value) {}

    private final Map<String, Derived<?>> derivedCache = new ConcurrentHashMap<>();

    private <T> T cached(Map<String, Cached<T>> cache, String key, long ttl,
                         Supplier<T> loader, java.util.function.Predicate<T> isEmpty) {
        long now = System.currentTimeMillis();
        Cached<T> entry = cache.get(key);
        if (entry != null && now < entry.expiresAt()) return entry.value();
        T value = loader.get();
        cache.put(key, new Cached<>(value, now + (isEmpty.test(value) ? EMPTY_VALUES_TTL_MS : ttl)));
        return value;
    }

    private FacetFields loadFields() {
        List<FacetConfig> facets = facetConfigService.getEnabledFacets();
        return new FacetFields(
                find(facets, FacetConfig.FacetType.RANGE, "price").orElse(null),
                find(facets, FacetConfig.FacetType.RANGE, "rating").orElse(null),
                find(facets, FacetConfig.FacetType.TERMS, "brand").orElse(null),
                find(facets, FacetConfig.FacetType.TERMS, "categor").orElse(null));
    }

    private static Optional<String> find(List<FacetConfig> facets, FacetConfig.FacetType type, String nameFragment) {
        return facets.stream()
                .filter(f -> f.getFacetType() == type)
                .map(FacetConfig::getFieldName)
                .filter(n -> n != null && n.toLowerCase(Locale.ROOT).contains(nameFragment))
                .findFirst();
    }

    private List<FacetValue> loadValues(String field) {
        return facetValuesService.getFacetValues(field, null, MAX_VALUES).stream()
                .map(m -> new FacetValue(String.valueOf(m.get("value")),
                        m.get("count") instanceof Number n ? n.longValue() : 0L))
                .toList();
    }
}

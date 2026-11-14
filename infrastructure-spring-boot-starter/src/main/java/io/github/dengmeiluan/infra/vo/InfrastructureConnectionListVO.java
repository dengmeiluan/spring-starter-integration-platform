package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 服务端分页新契约（2.0.0，破坏性）：records 为当前页（非全量），
 * total 为筛选命中总数（分页前 count），facets 为投影表五维 GROUP BY 计数。
 */
@Value
public class InfrastructureConnectionListVO {
    List<InfrastructureConnectionVO> records;
    InfrastructureConnectionOptionsVO options;
    List<String> warnings;
    Instant cacheExpiresAt;
    boolean fromCache;
    String snapshotVersion;
    Instant lastAttemptAt;
    Instant lastSuccessfulRefreshAt;
    List<InfrastructureConnectionSourceStatusVO> sourceStatuses;
    /** 筛选命中总数（服务端 count，分页前口径）。 */
    long total;
    /** 投影五维 facets（environments/products/parseStatuses/credentialStatuses/architectures）。 */
    ConnectionFacets facets;
    /** 2.0.32 筛选范围 KPI 聚合（分页前口径）；超阈值或异常路径为 null，前端回退本页口径。 */
    InfrastructureConnectionScopeSummaryVO scopeSummary;

    public InfrastructureConnectionListVO(List<InfrastructureConnectionVO> records,
                                          InfrastructureConnectionOptionsVO options,
                                          List<String> warnings,
                                          Instant cacheExpiresAt,
                                          boolean fromCache) {
        this(records, options, warnings, cacheExpiresAt, fromCache,
                null, null, null, Collections.emptyList());
    }

    public InfrastructureConnectionListVO(List<InfrastructureConnectionVO> records,
                                          InfrastructureConnectionOptionsVO options,
                                          List<String> warnings,
                                          Instant cacheExpiresAt,
                                          boolean fromCache,
                                          String snapshotVersion,
                                          Instant lastAttemptAt,
                                          Instant lastSuccessfulRefreshAt,
                                          List<InfrastructureConnectionSourceStatusVO> sourceStatuses) {
        this(records, options, warnings, cacheExpiresAt, fromCache, snapshotVersion,
                lastAttemptAt, lastSuccessfulRefreshAt, sourceStatuses,
                records == null ? 0L : records.size(), ConnectionFacets.empty());
    }

    public InfrastructureConnectionListVO(List<InfrastructureConnectionVO> records,
                                          InfrastructureConnectionOptionsVO options,
                                          List<String> warnings,
                                          Instant cacheExpiresAt,
                                          boolean fromCache,
                                          String snapshotVersion,
                                          Instant lastAttemptAt,
                                          Instant lastSuccessfulRefreshAt,
                                          List<InfrastructureConnectionSourceStatusVO> sourceStatuses,
                                          long total,
                                          ConnectionFacets facets) {
        this(records, options, warnings, cacheExpiresAt, fromCache, snapshotVersion,
                lastAttemptAt, lastSuccessfulRefreshAt, sourceStatuses, total, facets, null);
    }

    /** 2.0.32：分页装配主构造（scopeSummary 可为 null=降级本页口径）。 */
    public InfrastructureConnectionListVO(List<InfrastructureConnectionVO> records,
                                          InfrastructureConnectionOptionsVO options,
                                          List<String> warnings,
                                          Instant cacheExpiresAt,
                                          boolean fromCache,
                                          String snapshotVersion,
                                          Instant lastAttemptAt,
                                          Instant lastSuccessfulRefreshAt,
                                          List<InfrastructureConnectionSourceStatusVO> sourceStatuses,
                                          long total,
                                          ConnectionFacets facets,
                                          InfrastructureConnectionScopeSummaryVO scopeSummary) {
        this.records = Collections.unmodifiableList(new ArrayList<>(
                records == null ? Collections.emptyList() : records));
        this.options = options;
        this.warnings = Collections.unmodifiableList(new ArrayList<>(
                warnings == null ? Collections.emptyList() : warnings));
        this.cacheExpiresAt = cacheExpiresAt;
        this.fromCache = fromCache;
        this.snapshotVersion = snapshotVersion;
        this.lastAttemptAt = lastAttemptAt;
        this.lastSuccessfulRefreshAt = lastSuccessfulRefreshAt;
        this.sourceStatuses = Collections.unmodifiableList(new ArrayList<>(
                sourceStatuses == null ? Collections.emptyList() : sourceStatuses));
        this.total = total;
        this.facets = facets == null ? ConnectionFacets.empty() : facets;
        this.scopeSummary = scopeSummary;
    }

    /**
     * 连接检索投影五维 facets（Task 8）：GROUP BY 一次产出的「维度值 + 计数」聚合。
     * 键为投影列原值（如 MYSQL/uat/SUCCESS），值非小写归一——前端展示与筛选回传
     * 与 facets 值同源；计数为该快照版本下的全量口径（不受当前筛选影响）。
     */
    @Value
    public static class ConnectionFacets {
        Map<String, Long> environments;
        Map<String, Long> products;
        Map<String, Long> parseStatuses;
        Map<String, Long> credentialStatuses;
        Map<String, Long> architectures;

        public ConnectionFacets(Map<String, Long> environments,
                                Map<String, Long> products,
                                Map<String, Long> parseStatuses,
                                Map<String, Long> credentialStatuses,
                                Map<String, Long> architectures) {
            this.environments = immutable(environments);
            this.products = immutable(products);
            this.parseStatuses = immutable(parseStatuses);
            this.credentialStatuses = immutable(credentialStatuses);
            this.architectures = immutable(architectures);
        }

        public static ConnectionFacets empty() {
            return new ConnectionFacets(Collections.emptyMap(), Collections.emptyMap(),
                    Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap());
        }

        private static Map<String, Long> immutable(Map<String, Long> values) {
            return Collections.unmodifiableMap(new LinkedHashMap<>(
                    values == null ? Collections.emptyMap() : values));
        }
    }
}

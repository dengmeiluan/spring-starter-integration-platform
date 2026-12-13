package io.github.dengmeiluan.infra.core;

import java.util.List;

/**
 * Milvus REST API read-only enumerator.
 *
 * <p>Queries {@code POST /v2/vectordb/collections/list} with HTTP basic auth.
 * Every failure path returns an empty list (fail closed); no write endpoint
 * is ever called.</p>
 */
public interface MilvusCatalogDataPlane {

    /**
     * Lists collection names on the Milvus endpoint.
     *
     * @param baseUri               management endpoint, e.g. http://host:19530
     * @param username              Milvus account (e.g. root)
     * @param password              credential (caller owns and clears it)
     * @param timeoutSeconds        per-request timeout cap
     * @return collection names, empty on any failure (never null)
     */
    List<String> listCollections(
            String baseUri,
            String username,
            char[] password,
            int timeoutSeconds);

    /**
     * Collection 详列（2026-09-02 行数/维度回填）：每行 {@code name} +
     * {@code rowCount}（get_stats）+ {@code dimension}（describe 向量字段参数）。
     * 单 collection 的 stats/describe 不可得时仅缺对应属性，行不丢；
     * 枚举失败返回空列表（fail closed）。
     */
    List<java.util.Map<String, String>> listCollectionsDetailed(
            String baseUri,
            String username,
            char[] password,
            int timeoutSeconds);

    /**
     * 2026-09-04 元信息面板：单 collection schema 字段行（describe 的 data.fields：
     * field/type/dimension）。fail-closed：失败返回空列表。
     */
    default java.util.List<java.util.Map<String, String>> describeCollectionFields(
            String baseUri,
            String username,
            char[] password,
            int timeoutSeconds,
            String collectionName) {
        return java.util.Collections.emptyList();
    }

    /**
     * 2026-09-04 元信息面板：加载状态（get_load_state 的 data.state，
     * 如 Loaded/Unloaded/Loading）。fail-closed：失败返回 null。
     */
    default String getLoadState(
            String baseUri,
            String username,
            char[] password,
            int timeoutSeconds,
            String collectionName) {
        return null;
    }

    /**
     * 是否支持单 collection 直查（避免为单表详情调用全库 {@link #listCollectionsDetailed} 触发 N+1 HTTP 风暴）。
     * 旧单测 stub 未覆写时返回 false，自动走既有全量回退路径。
     */
    default boolean supportsSingleCollectionLookup() {
        return false;
    }

    /** 单 collection 行数估算（{@code POST /v2/vectordb/collections/get_stats}）；失败返回 null。 */
    default String getCollectionRowCount(
            String baseUri,
            String username,
            char[] password,
            int timeoutSeconds,
            String collectionName) {
        return null;
    }

    /**
     * 单 collection 向量索引元信息（{@code indexes/list} + {@code indexes/describe}）：
     * 每行含 {@code indexName} / {@code fieldName} / {@code indexType} / {@code metricType}。
     * fail-closed：失败或无索引返回空列表。
     */
    default java.util.List<java.util.Map<String, String>> describeCollectionIndexes(
            String baseUri,
            String username,
            char[] password,
            int timeoutSeconds,
            String collectionName) {
        return java.util.Collections.emptyList();
    }

    /**
     * 单 collection 分区名列表（{@code POST /v2/vectordb/partitions/list}）。
     * fail-closed：失败返回空列表。
     */
    default java.util.List<String> listPartitions(
            String baseUri,
            String username,
            char[] password,
            int timeoutSeconds,
            String collectionName) {
        return java.util.Collections.emptyList();
    }
}
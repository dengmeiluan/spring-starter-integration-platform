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
}
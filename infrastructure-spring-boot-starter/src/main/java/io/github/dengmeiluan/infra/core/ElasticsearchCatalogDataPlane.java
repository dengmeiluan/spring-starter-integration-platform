package io.github.dengmeiluan.infra.core;

import java.util.List;

/**
 * Read-only Elasticsearch catalog enumeration (indices/aliases/data streams).
 *
 * <p>Uses only list-style {@code _cat} endpoints of the REST API
 * ({@code _cat/indices}, {@code _cat/aliases}, {@code _cat/data_streams}).
 * Implementations must fail closed: any non-2xx response, timeout or malformed payload
 * yields an empty result so the catalog never records speculative rows.</p>
 */
public interface ElasticsearchCatalogDataPlane {

    /**
     * Lists index names (read-only {@code _cat/indices}).
     *
     * @param baseUri the ES REST base, e.g. {@code https://es.example.invalid:9200}
     * @param username optional basic-auth user
     * @param password optional basic-auth password
     * @param timeoutSeconds request timeout
     * @return non-null index name list, empty on failure
     */
    List<String> listIndices(
            String baseUri, String username, char[] password, int timeoutSeconds);

    /**
     * 2026-09-01 元信息增强：_cat/indices 详列（index/health/pri/rep/docs.count/
     * store.size/uuid）。返回 Map 键=前端展示白名单名（health/primaryShards/
     * replicaShards/docsCount/storeSize/uuid + index）。fail-closed：失败返回空列表。
     */
    java.util.List<java.util.Map<String, String>> listIndicesDetailed(
            String baseUri, String username, char[] password, int timeoutSeconds);

    /** 2026-09-01 元信息增强：别名→所属索引计数（_cat/aliases h=alias,index 聚合）。 */
    java.util.List<java.util.Map<String, String>> listAliasesDetailed(
            String baseUri, String username, char[] password, int timeoutSeconds);

    /** 2026-09-01 元信息增强：数据流代际/后备索引数（_cat/data_streams h 扩展）。 */
    java.util.List<java.util.Map<String, String>> listDataStreamsDetailed(
            String baseUri, String username, char[] password, int timeoutSeconds);

    /**
     * Lists alias names (read-only {@code _cat/aliases}).
     *
     * @return non-null alias name list, empty on failure
     */
    List<String> listAliases(
            String baseUri, String username, char[] password, int timeoutSeconds);

    /**
     * Lists data stream names (read-only {@code _cat/data_streams}).
     *
     * @return non-null data stream name list, empty on failure
     */
    List<String> listDataStreams(
            String baseUri, String username, char[] password, int timeoutSeconds);

    /**
     * 1.0.5 定义区：单索引 mapping 原文（read-only {@code GET /{index}/_mapping}）。
     * fail-closed：任何非 2xx/超时/超限返回 null（调用方以空定义文本呈现）。
     *
     * @param index 索引名（实现方须按 ES 命名字符集校验，防路径注入）
     * @return mapping JSON 原文，或 null（失败）
     */
    default String getMapping(
            String baseUri, String username, char[] password, int timeoutSeconds, String index) {
        return null;
    }

    /**
     * 1.0.19 定义区升级：单索引完整定义（mappings + settings）服务端 pretty-print JSON，
     * 单一 read-only {@code GET /{index}} 请求提取双子树（用户实测：mapping 要格式化、settings 缺失）。
     * fail-closed 同 getMapping。
     *
     * @param index 索引名（实现方须按 ES 命名字符集校验，防路径注入）
     * @return pretty JSON 文本（{"mappings":..., "settings":...}），或 null（失败）
     */
    default String getIndexDefinition(
            String baseUri, String username, char[] password, int timeoutSeconds, String index) {
        return null;
    }

    /**
     * 2026-09-04 元信息面板：单索引分片路由表（{@code _cat/shards/{index}}，行键
     * shard/prirep/state/docs/store/node/ip）。索引名须按 ES 命名字符集校验（防路径注入）。
     * fail-closed：失败返回空列表。
     */
    default java.util.List<java.util.Map<String, String>> listShardsForIndex(
            String baseUri, String username, char[] password, int timeoutSeconds, String index) {
        return java.util.Collections.emptyList();
    }

    /**
     * 2026-09-04 元信息面板：指向该索引的别名行（{@code _cat/aliases/{index}}，行键
     * alias/index）。fail-closed 同上。
     */
    default java.util.List<java.util.Map<String, String>> listAliasesForIndex(
            String baseUri, String username, char[] password, int timeoutSeconds, String index) {
        return java.util.Collections.emptyList();
    }

    /**
     * 2026-09-05 元信息面板：单索引 segment 明细（{@code _cat/segments/{index}?bytes=b}，
     * 行键 shard/prirep/segment/docs.count/size/size.memory/version——size 系列以原始
     * 字节数返回，供服务端聚合）。fail-closed 同上。
     */
    default java.util.List<java.util.Map<String, String>> listSegmentsForIndex(
            String baseUri, String username, char[] password, int timeoutSeconds, String index) {
        return java.util.Collections.emptyList();
    }

    /**
     * 2026-11-21 波8 R166 B4 元信息面板：单别名的目标索引行（read-only
     * {@code _cat/aliases/{alias}}，行键 alias/index/filter）。别名指向的索引列表是
     * 别名唯一有意义的「结构面」。名字须按 ES 命名字符集校验（防路径注入）。
     * fail-closed：失败返回空列表。
     */
    default java.util.List<java.util.Map<String, String>> listIndicesForAlias(
            String baseUri, String username, char[] password, int timeoutSeconds, String alias) {
        return java.util.Collections.emptyList();
    }

    /**
     * 2026-11-21 波8 R166 B4 元信息面板：单数据流详情（read-only
     * {@code _cat/data_streams/{name}}，行键 name/generation/timestamp_field/
     * backing_indices——backing_indices 为逗号连接的后备索引名）。后备索引 + 时间字段
     * 是数据流唯一有意义的「结构面」。fail-closed：失败/未命中返回空 Map。
     */
    default java.util.Map<String, String> getDataStreamDetail(
            String baseUri, String username, char[] password, int timeoutSeconds, String dataStream) {
        return java.util.Collections.emptyMap();
    }

    /**
     * 2026-11-21 波10 R183 ES 集群健康：read-only {@code GET /_cluster/health}
     * （status/number_of_nodes/active_shards/cluster_name 四键）+ {@code GET /}
     * （version.number 一键）两次轻量 GET。行键白名单收窄为
     * status/numberOfNodes/activeShards/cluster_name/version 五键，不透传整个 JSON。
     * fail-closed（2026-11-21 波10 P2-2 校准为实现的真实现行为）：
     * _cluster/health 失败返回空 Map（status/节点数/分片数全部来自该请求——失败即
     * 无集群级判定，调用方退回索引面汇聚或如实标注，不编造）；根端点（GET /）失败
     * 只缺 version 键，其余四键照给——版本不是集群级判定的前提。
     */
    default java.util.Map<String, String> getClusterHealth(
            String baseUri, String username, char[] password, int timeoutSeconds) {
        return java.util.Collections.emptyMap();
    }

    /**
     * 单索引 _cat 行直查（{@code GET /_cat/indices/{index}?format=json&bytes=b}），
     * 避免为了单个索引拉取全集群几千个索引。默认回退 {@link #listIndicesDetailed} 兼容测试 stub。
     */
    default java.util.Map<String, String> getIndexRow(
            String baseUri, String username, char[] password, int timeoutSeconds, String index) {
        java.util.List<java.util.Map<String, String>> rows =
                listIndicesDetailed(baseUri, username, password, timeoutSeconds);
        if (rows != null && index != null) {
            for (java.util.Map<String, String> row : rows) {
                if (index.equals(row.get("index"))) {
                    return row;
                }
            }
        }
        return java.util.Collections.emptyMap();
    }

    /**
     * 单索引只读设置（{@code GET /{index}/_settings}），提取 {@code number_of_shards}
     * 与 {@code number_of_replicas}。fail-closed：失败返回空 Map。
     */
    default java.util.Map<String, String> getIndexSettings(
            String baseUri, String username, char[] password, int timeoutSeconds, String index) {
        return java.util.Collections.emptyMap();
    }
}

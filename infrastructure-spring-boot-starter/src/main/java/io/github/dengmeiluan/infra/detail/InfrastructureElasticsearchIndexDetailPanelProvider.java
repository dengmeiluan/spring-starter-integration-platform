package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.ElasticsearchCatalogDataPlane;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ES 索引元信息面板（2026-09-04）：与官方控制台对齐的概览健康/分片路由/别名。
 * 数据面全部只读 {@code _cat} 端点，fail-closed：某一路取不到只少一节，不编造。
 *
 * <p>2026-11-21 波8 R166 B4 扩列：ALIAS（目标索引列表——别名的结构面就是它指向谁）
 * 与 DATA_STREAM（后备索引 + 时间字段——数据流的结构面就是滚动到哪一代、按哪个
 * 时间字段路由）两个资源类型收编进本 provider（每产品一个 provider 的 SPI 约定），
 * 数据面复用同一 ES 客户端（listIndicesForAlias / getDataStreamDetail，均只读 _cat）。</p>
 *
 * <p>2026-11-21 波9 W-J3 面板覆盖矩阵补缺：INSTANCE（集群级 KV）收编——索引总数/
 * 别名总数/数据流总数来自既有 list 型 _cat 详列通道。波10 R183：集群健康/节点数/
 * 活跃分片/集群名/版本改由数据面 {@code getClusterHealth}（/_cluster/health + GET /
 * 白名单五键）给出——集群级判定替换原「最差索引冒充」，取不到时才退回索引面汇聚
 * 降级（hint 如实标注口径，不冒充）。</p>
 *
 * <p><b>面板 VO 护栏（2026-11-21 波9）</b>：当前面板条目=结构事实（名称/状态/分片/
 * 别名指向），<b>无凭据字段是契约</b>——host/endpoint/账号/凭据的可见性由 MCP 侧按
 * {@code McpCredentialPolicy} 口径裁剪（对齐 McpToolInvoker 统一搜索投影处的同类注释），
 * 面板不经手那道裁剪；往本 provider 的面板 Entry 加 host/endpoint/账号/凭据类字段前
 * 必须同步评估 MCP 口径裁剪，否则面板就是绕过口径的旁路。
 */
@Component
public class InfrastructureElasticsearchIndexDetailPanelProvider implements ResourceDetailPanelProvider {

    /** 分片子表行数上限（大索引可上千分片；超限截断并出 note）。 */
    private static final int MAX_SHARD_ROWS = 100;
    /** 别名目标索引/数据流后备索引子表行数上限（正常个位数；防病态多指向）。 */
    private static final int MAX_TARGET_ROWS = 50;

    private final ElasticsearchCatalogDataPlane dataPlane;
    private final InfrastructureConnectionResolver resolver;
    private final InfrastructureModuleProperties properties;

    public InfrastructureElasticsearchIndexDetailPanelProvider(
            ElasticsearchCatalogDataPlane dataPlane,
            InfrastructureConnectionResolver resolver,
            InfrastructureModuleProperties properties) {
        if (dataPlane == null || resolver == null || properties == null) {
            throw new IllegalArgumentException("ES panel provider dependencies are required");
        }
        this.dataPlane = dataPlane;
        this.resolver = resolver;
        this.properties = properties;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.ELASTICSEARCH);
    }

    @Override
    public Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType) {
        return Collections.unmodifiableSet(java.util.EnumSet.of(
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.INDEX,
                InfrastructureResourceType.ALIAS,
                InfrastructureResourceType.DATA_STREAM));
    }

    @Override
    public InfrastructureResourcePanelVO buildPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (source == null || target == null) {
            throw new UnsupportedOperationException("ES panels require a target");
        }
        if (target.getResourceType() != InfrastructureResourceType.INDEX
                && target.getResourceType() != InfrastructureResourceType.ALIAS
                && target.getResourceType() != InfrastructureResourceType.DATA_STREAM
                && target.getResourceType() != InfrastructureResourceType.INSTANCE) {
            throw new UnsupportedOperationException(
                    "ES panels support INSTANCE, INDEX, ALIAS and DATA_STREAM only");
        }
        if (source.getConnectionLocator() == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        String resourceName = target.getResourceName();
        final InfrastructureResourceType resourceType = target.getResourceType();
        int timeout = properties.getVerification().getOperationTimeoutSeconds();
        return resolver.withResolvedConnection(source.getConnectionLocator(), connection -> {
            if (connection == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            Map<String, String> fields = connection.getSafeFields();
            String baseUri = esBaseUri(fields);
            if (baseUri == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            char[] password = connection.supportsReveal("password")
                    ? connection.reveal("password").toCharArray()
                    : new char[0];
            try {
                if (resourceType == InfrastructureResourceType.INSTANCE) {
                    return buildInstance(baseUri, fields.get("username"), password, timeout,
                            resourceName);
                }
                if (resourceType == InfrastructureResourceType.ALIAS) {
                    return buildAlias(baseUri, fields.get("username"), password, timeout,
                            resourceName);
                }
                if (resourceType == InfrastructureResourceType.DATA_STREAM) {
                    return buildDataStream(baseUri, fields.get("username"), password,
                            timeout, resourceName);
                }
                return build(baseUri, fields.get("username"), password, timeout,
                        resourceName);
            } finally {
                Arrays.fill(password, '\0');
            }
        });
    }

    /**
     * 2026-11-21 波9 W-J3：ES INSTANCE 面板——集群级 KV。索引/别名/数据流计数来自
     * 既有 list 型 _cat 详列通道；集群健康/节点数/活跃分片/集群名/版本来自
     * getClusterHealth（波10 R183：/_cluster/health + GET / 白名单五键，集群级判定
     * 替换「最差索引冒充」——取不到时才退回索引面汇聚降级，hint 如实标注口径）。
     * fail-closed：详列空列表无法区分「不可达」与「真空集群」，出 WARN 如实标注。
     */
    static final long PANEL_BUDGET_MS = 1500L;
    private static final java.util.concurrent.ExecutorService PANEL_POOL =
            java.util.concurrent.Executors.newFixedThreadPool(6, runnable -> {
                Thread thread = new Thread(runnable, "infra-es-panel");
                thread.setDaemon(true);
                return thread;
            });

    private InfrastructureResourcePanelVO buildInstance(
            String baseUri, String username, char[] password, int timeout, String instance) {
        long deadline = Math.min(
                System.currentTimeMillis() + PANEL_BUDGET_MS,
                InfrastructureCancelContext.deadlineMillis());
        java.util.concurrent.Future<Map<String, String>> healthFuture = submitWithPassword(
                password, pwd -> dataPlane.getClusterHealth(baseUri, username, pwd, timeout));
        java.util.concurrent.Future<List<Map<String, String>>> indicesFuture = submitWithPassword(
                password, pwd -> dataPlane.listIndicesDetailed(baseUri, username, pwd, timeout));
        java.util.concurrent.Future<List<Map<String, String>>> aliasesFuture = submitWithPassword(
                password, pwd -> dataPlane.listAliasesDetailed(baseUri, username, pwd, timeout));
        java.util.concurrent.Future<List<Map<String, String>>> streamsFuture = submitWithPassword(
                password, pwd -> dataPlane.listDataStreamsDetailed(baseUri, username, pwd, timeout));
        Map<String, String> clusterHealth;
        List<Map<String, String>> indexRows;
        List<Map<String, String>> aliasRows;
        List<Map<String, String>> dataStreamRows;
        try {
            clusterHealth = awaitOrDefault(healthFuture, deadline, Collections.<String, String>emptyMap());
            indexRows = awaitOrDefault(indicesFuture, deadline, Collections.<Map<String, String>>emptyList());
            aliasRows = awaitOrDefault(aliasesFuture, deadline, Collections.<Map<String, String>>emptyList());
            dataStreamRows = awaitOrDefault(streamsFuture, deadline, Collections.<Map<String, String>>emptyList());
        } finally {
            cancelIfPending(healthFuture);
            cancelIfPending(indicesFuture);
            cancelIfPending(aliasesFuture);
            cancelIfPending(streamsFuture);
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "实例", instance, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        // 集群级健康（/_cluster/health）：拿到就按集群级判定出条目
        if (clusterHealth != null && !clusterHealth.isEmpty()) {
            String status = clusterHealth.get("status");
            if (status != null) {
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "集群健康", healthText(status), "GET /_cluster/health 的集群级判定",
                        healthState(status)));
            }
            addPair(entries, "节点数", clusterHealth.get("numberOfNodes"), null);
            addPair(entries, "活跃分片", clusterHealth.get("activeShards"), null);
            addPair(entries, "集群名", clusterHealth.get("cluster_name"), null);
            addPair(entries, "版本", clusterHealth.get("version"), null);
        }
        if (indexRows == null || indexRows.isEmpty()) {
            if (clusterHealth == null || clusterHealth.isEmpty()) {
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "实时面", "暂无详列数据（集群不可达或无索引）", null,
                        InfrastructureResourcePanelVO.EntryState.WARN));
            } else {
                // 集群级健康已到手：详列空是「空集群」而非「不可达」——计数 0 如实下发
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "索引总数", "0", null,
                        InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            }
        } else {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "索引总数", String.valueOf(indexRows.size()), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            if (clusterHealth == null || clusterHealth.isEmpty()) {
                // 集群级健康不可得（_cluster/health 无权限/被关）：退回索引面汇聚，
                // hint 标明口径是汇聚而非集群级判定（不再冒充）
                String worst = worstHealth(indexRows);
                if (worst != null) {
                    entries.add(new InfrastructureResourcePanelVO.Entry(
                            "集群健康（最差索引）", healthText(worst),
                            "_cluster/health 不可得，按全部索引 health 汇聚取最差（RED>YELLOW>GREEN）",
                            healthState(worst)));
                }
            }
        }
        if (aliasRows != null && !aliasRows.isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "别名总数", String.valueOf(aliasRows.size()), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        if (dataStreamRows != null && !dataStreamRows.isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "数据流总数", String.valueOf(dataStreamRows.size()), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "overview", "集群概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        return new InfrastructureResourcePanelVO(
                "ELASTICSEARCH_INSTANCE", System.currentTimeMillis(), 60,
                Collections.unmodifiableList(sections));
    }

    /** 索引详列行 health 汇聚：RED 有任一→红；YELLOW 有任一→黄；否则绿；无值返回 null。 */
    private static String worstHealth(List<Map<String, String>> indexRows) {
        boolean yellow = false;
        boolean green = false;
        for (Map<String, String> row : indexRows) {
            String health = row.get("health");
            if ("RED".equals(health)) {
                return "RED";
            }
            if ("YELLOW".equals(health)) {
                yellow = true;
            } else if ("GREEN".equals(health)) {
                green = true;
            }
        }
        if (yellow) {
            return "YELLOW";
        }
        return green ? "GREEN" : null;
    }

    /** 2026-11-21 波8 R166 B4：别名面板——概览（指向索引数/过滤条件）+ 目标索引列表。 */
    private InfrastructureResourcePanelVO buildAlias(
            String baseUri, String username, char[] password, int timeout, String alias) {
        List<Map<String, String>> targetRows =
                dataPlane.listIndicesForAlias(baseUri, username, password, timeout, alias);
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "别名", alias, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        if (targetRows == null || targetRows.isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "指向", "暂无目标索引（别名可能已删除、无指向或 _cat 不可达）", null,
                    InfrastructureResourcePanelVO.EntryState.WARN));
        } else {
            String filter = null;
            for (Map<String, String> row : targetRows) {
                if (row.get("filter") != null) {
                    filter = row.get("filter");
                    break;
                }
            }
            addPair(entries, "指向索引数", String.valueOf(targetRows.size()), null);
            addPair(entries, "过滤条件（filter）", filter, "带过滤条件的别名是写定向别名（index routing）");
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "alias", "别名概览",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        sections.add(targetIndexSection("目标索引", targetRows));
        return new InfrastructureResourcePanelVO(
                "ELASTICSEARCH_ALIAS", System.currentTimeMillis(), 60,
                Collections.unmodifiableList(sections));
    }

    /** 2026-11-21 波8 R166 B4：数据流面板——概览（代际/时间字段）+ 后备索引列表。 */
    private InfrastructureResourcePanelVO buildDataStream(
            String baseUri, String username, char[] password, int timeout, String dataStream) {
        Map<String, String> detail = dataPlane.getDataStreamDetail(
                baseUri, username, password, timeout, dataStream);
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "数据流", dataStream, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        List<Map<String, String>> backingRows = new ArrayList<Map<String, String>>();
        if (detail == null || detail.isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "状态", "暂无数据流详情（数据流可能已删除或 _cat/data_streams 不可达）",
                    null, InfrastructureResourcePanelVO.EntryState.WARN));
        } else {
            addPair(entries, "代际（generation）", detail.get("generation"), null);
            addPair(entries, "时间字段（timestamp_field）", detail.get("timestamp_field"),
                    "写入按该字段路由到当前代后备索引");
            String backing = detail.get("backing_indices");
            if (backing != null && !backing.isEmpty()) {
                for (String indexName : backing.split(",")) {
                    String trimmed = indexName.trim();
                    if (!trimmed.isEmpty()) {
                        Map<String, String> row = new LinkedHashMap<String, String>();
                        row.put("index", trimmed);
                        backingRows.add(row);
                    }
                }
                addPair(entries, "后备索引数", String.valueOf(backingRows.size()), null);
            }
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "data_stream", "数据流概览",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        sections.add(targetIndexSection("后备索引", backingRows));
        return new InfrastructureResourcePanelVO(
                "ELASTICSEARCH_DATA_STREAM", System.currentTimeMillis(), 60,
                Collections.unmodifiableList(sections));
    }

    /** 目标/后备索引子表：第 0 列=索引名（前端 PANEL_NAV_TARGETS 据此跳转 INDEX）。 */
    private InfrastructureResourcePanelVO.Section targetIndexSection(
            String title, List<Map<String, String>> rows) {
        List<List<String>> table = new ArrayList<>();
        String note = null;
        if (rows != null) {
            int limit = Math.min(rows.size(), MAX_TARGET_ROWS);
            for (int index = 0; index < limit; index++) {
                table.add(Collections.singletonList(
                        rows.get(index).get("index") == null
                                ? "—" : rows.get(index).get("index")));
            }
            if (rows.size() > MAX_TARGET_ROWS) {
                note = "共 " + rows.size() + " 个索引，仅展示前 " + MAX_TARGET_ROWS + " 个";
            }
        }
        return new InfrastructureResourcePanelVO.Section(
                "targets", title,
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, Collections.singletonList("索引"), table, note);
    }

    private InfrastructureResourcePanelVO build(
            String baseUri, String username, char[] password, int timeout, String index) {
        long deadline = Math.min(
                System.currentTimeMillis() + PANEL_BUDGET_MS,
                InfrastructureCancelContext.deadlineMillis());
        // 每个异步任务独占一份 char[] 密码副本并在各自 finally 内清零，彻底消除并发清零竞态（偶发 401）
        java.util.concurrent.Future<Map<String, String>> rowFuture = submitWithPassword(
                password, pwd -> dataPlane.getIndexRow(baseUri, username, pwd, timeout, index));
        java.util.concurrent.Future<Map<String, String>> settingsFuture = submitWithPassword(
                password, pwd -> dataPlane.getIndexSettings(baseUri, username, pwd, timeout, index));
        java.util.concurrent.Future<List<Map<String, String>>> segmentsFuture = submitWithPassword(
                password, pwd -> dataPlane.listSegmentsForIndex(baseUri, username, pwd, timeout, index));
        java.util.concurrent.Future<List<Map<String, String>>> shardsFuture = submitWithPassword(
                password, pwd -> dataPlane.listShardsForIndex(baseUri, username, pwd, timeout, index));
        java.util.concurrent.Future<List<Map<String, String>>> aliasesFuture = submitWithPassword(
                password, pwd -> dataPlane.listAliasesForIndex(baseUri, username, pwd, timeout, index));
        Map<String, String> row;
        Map<String, String> settings;
        List<Map<String, String>> segmentRows;
        List<Map<String, String>> shardRows;
        List<Map<String, String>> aliasRows;
        try {
            row = awaitOrDefault(rowFuture, deadline, Collections.<String, String>emptyMap());
            settings = awaitOrDefault(settingsFuture, deadline, Collections.<String, String>emptyMap());
            segmentRows = awaitOrDefault(segmentsFuture, deadline, Collections.<Map<String, String>>emptyList());
            shardRows = awaitOrDefault(shardsFuture, deadline, Collections.<Map<String, String>>emptyList());
            aliasRows = awaitOrDefault(aliasesFuture, deadline, Collections.<Map<String, String>>emptyList());
        } finally {
            cancelIfPending(rowFuture);
            cancelIfPending(settingsFuture);
            cancelIfPending(segmentsFuture);
            cancelIfPending(shardsFuture);
            cancelIfPending(aliasesFuture);
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(overviewSection(index, row, settings, segmentRows));
        boolean zeroDocs = "0".equals(row.get("docsCount"));
        sections.add(childSection("shards", "分片路由",
                Arrays.asList("分片", "主/副", "状态", "文档数", "存储", "节点"),
                shardRows,
                MAX_SHARD_ROWS));
        sections.add(segmentSection(segmentRows, zeroDocs));
        sections.add(childSection("aliases", "别名",
                Collections.singletonList("别名"),
                aliasRows,
                MAX_SHARD_ROWS));
        return new InfrastructureResourcePanelVO(
                "ELASTICSEARCH_INDEX", System.currentTimeMillis(), 60, sections);
    }

    private static <T> java.util.concurrent.Future<T> submitWithPassword(
            char[] password, java.util.function.Function<char[], T> action) {
        final char[] isolated = password == null ? new char[0] : password.clone();
        return PANEL_POOL.submit(InfrastructureCancelContext.wrapCallable(() -> {
            try {
                return action.apply(isolated);
            } finally {
                java.util.Arrays.fill(isolated, '\0');
            }
        }));
    }

    private static <T> T awaitOrDefault(
            java.util.concurrent.Future<T> future, long deadline, T fallback) {
        if (future == null) {
            return fallback;
        }
        long remaining = Math.max(1L, deadline - System.currentTimeMillis());
        try {
            T result = future.get(remaining, java.util.concurrent.TimeUnit.MILLISECONDS);
            return result == null ? fallback : result;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static void cancelIfPending(java.util.concurrent.Future<?> future) {
        if (future != null && !future.isDone()) {
            future.cancel(true);
        }
    }

    /** 支持逗号分隔多节点 URI（逐节点补全 scheme，由数据面按序 fail-over）。 */
    static String esBaseUri(Map<String, String> fields) {
        String uris = fields.get("uris");
        if (uris == null || uris.trim().isEmpty()) {
            return null;
        }
        String scheme = fields.get("scheme");
        boolean hasScheme = scheme != null && !scheme.trim().isEmpty();
        String normalizedScheme = hasScheme ? scheme.trim() : null;
        StringBuilder joined = new StringBuilder();
        for (String raw : uris.split(",", -1)) {
            String item = raw.trim();
            if (item.isEmpty()) {
                continue;
            }
            if (hasScheme && !item.contains("://")) {
                item = normalizedScheme + "://" + item;
            }
            if (joined.length() > 0) {
                joined.append(',');
            }
            joined.append(item);
        }
        return joined.length() == 0 ? null : joined.toString();
    }

    private InfrastructureResourcePanelVO.Section overviewSection(
            String index,
            Map<String, String> row,
            Map<String, String> settings,
            List<Map<String, String>> segmentRows) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "索引名", index, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        String configuredShards = settings == null ? null : settings.get("number_of_shards");
        String configuredReplicas = settings == null ? null : settings.get("number_of_replicas");
        if (row.isEmpty()) {
            // 概览行取不到（详列失败/索引已消失）如实标注，不编造其余键
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "概览", "暂无详列数据（索引可能已删除或来源暂不可达）", null,
                    InfrastructureResourcePanelVO.EntryState.WARN));
            addPair(entries, "主分片", configuredShards, "来自 /_settings (number_of_shards)");
            addPair(entries, "副本分片", configuredReplicas, "来自 /_settings (number_of_replicas)");
        } else {
            String health = row.get("health");
            if (health != null) {
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "健康", healthText(health), null, healthState(health)));
            }
            String status = row.get("status");
            if (status != null) {
                boolean open = "OPEN".equals(status);
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "状态", open ? "开启" : "关闭", null,
                        open ? InfrastructureResourcePanelVO.EntryState.OK
                                : InfrastructureResourcePanelVO.EntryState.WARN));
            }
            addPair(entries, "主分片",
                    row.get("primaryShards") != null ? row.get("primaryShards") : configuredShards,
                    configuredShards != null ? "number_of_shards=" + configuredShards : null);
            addPair(entries, "副本分片",
                    row.get("replicaShards") != null ? row.get("replicaShards") : configuredReplicas,
                    configuredReplicas != null ? "number_of_replicas=" + configuredReplicas : null);
            addPair(entries, "文档数",
                    PanelTextFormats.formatCount(row.get("docsCount")), null);
            addPair(entries, "存储", PanelTextFormats.formatBytes(row.get("storeSize")), null);
            addPair(entries, "UUID", row.get("uuid"), null);
        }
        if (settings != null && settings.get("refresh_interval") != null) {
            addPair(entries, "刷新间隔", settings.get("refresh_interval"),
                    "来自 /_settings (refresh_interval)");
        }
        // Segment 聚合（2026-09-05）：明细见下节；空列表=segments 面不可得，键不发
        if (segmentRows != null && !segmentRows.isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "Segment 数", String.valueOf(segmentRows.size()), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "Segment 存储", PanelTextFormats.formatBytes(
                            sumBytes(segmentRows, "size")), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "Segment 内存", PanelTextFormats.formatBytes(
                            sumBytes(segmentRows, "size.memory")), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        return new InfrastructureResourcePanelVO.Section(
                "overview", "索引概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null);
    }

    /** Segment 明细子表：上限 100 行+截断 note；0 文档索引无 segment 是 ES 事实语义（与故障区分）。 */
    private InfrastructureResourcePanelVO.Section segmentSection(
            List<Map<String, String>> segmentRows, boolean zeroDocs) {
        List<Map<String, String>> rows =
                segmentRows == null ? Collections.<Map<String, String>>emptyList()
                        : segmentRows;
        List<List<String>> table = new ArrayList<>();
        int limit = Math.min(rows.size(), MAX_SHARD_ROWS);
        for (int i = 0; i < limit; i++) {
            Map<String, String> row = rows.get(i);
            String store = PanelTextFormats.formatBytes(row.get("size"));
            String memory = PanelTextFormats.formatBytes(row.get("size.memory"));
            String docs = PanelTextFormats.formatCount(row.get("docs.count"));
            table.add(Arrays.asList(
                    row.get("shard") == null ? "—" : row.get("shard"),
                    "p".equals(row.get("prirep")) ? "主" : "副",
                    row.get("segment") == null ? "—" : row.get("segment"),
                    docs == null ? "—" : docs,
                    store == null ? "—" : store,
                    memory == null ? "—" : memory,
                    row.get("version") == null ? "—" : row.get("version")));
        }
        String note = null;
        if (rows.isEmpty()) {
            note = zeroDocs
                    ? "索引无文档，无 segment（0 文档索引的正常形态）"
                    : "未取得 segment 明细（索引无 segment 或 _cat/segments 不可达）";
        } else if (rows.size() > MAX_SHARD_ROWS) {
            note = "共 " + rows.size() + " 个 segment，仅展示前 " + MAX_SHARD_ROWS + " 个";
        }
        return new InfrastructureResourcePanelVO.Section(
                "segments", "Segment 明细", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("分片", "主/副", "Segment", "文档数", "大小", "内存", "版本"),
                table, note);
    }

    /** 列字节求和（非数字行跳过——部分行缺列时给部分和，与「键不发」纪律独立）。 */
    private static String sumBytes(
            List<Map<String, String>> rows, String key) {
        long total = 0;
        for (Map<String, String> row : rows) {
            String value = row.get(key);
            if (value != null && value.matches("\\d+")) {
                total += Long.parseLong(value);
            }
        }
        return String.valueOf(total);
    }

    private InfrastructureResourcePanelVO.Section childSection(
            String key, String title, List<String> columns,
            List<Map<String, String>> rows, int maxRows) {
        List<List<String>> table = new ArrayList<>();
        String note = null;
        int limit = Math.min(rows.size(), maxRows);
        for (int i = 0; i < limit; i++) {
            Map<String, String> row = rows.get(i);
            List<String> values = new ArrayList<>(columns.size());
            for (String column : columns) {
                String raw = row.get(rawKey(column));
                if ("存储".equals(column)) {
                    raw = PanelTextFormats.formatBytes(row.get("store"));
                    values.add(raw == null ? "—" : raw);
                } else if ("文档数".equals(column)) {
                    String docs = PanelTextFormats.formatCount(row.get("docs"));
                    values.add(docs == null ? "—" : docs);
                } else if ("主/副".equals(column)) {
                    values.add("p".equals(raw) ? "主" : "副");
                } else {
                    values.add(raw == null ? "—" : raw);
                }
            }
            table.add(values);
        }
        if (rows.size() > maxRows) {
            note = "共 " + rows.size() + " 行，仅展示前 " + maxRows + " 行";
        }
        return new InfrastructureResourcePanelVO.Section(
                key, title, InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, columns, table, note);
    }

    /** 中文列名 → _cat 原始列键（存储/文档数列在渲染层单独换算）。 */
    private static String rawKey(String column) {
        switch (column) {
            case "分片": return "shard";
            case "主/副": return "prirep";
            case "状态": return "state";
            case "节点": return "node";
            case "别名": return "alias";
            default: return column;
        }
    }

    private static void addPair(
            List<InfrastructureResourcePanelVO.Entry> entries,
            String label, String value, String hint) {
        if (value == null) {
            return;
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                label, value, hint, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
    }

    private static String healthText(String health) {
        switch (health) {
            case "GREEN": return "绿色（全部主副分片已分配）";
            case "YELLOW": return "黄色（副本分片未分配）";
            case "RED": return "红色（主分片未分配）";
            default: return health;
        }
    }

    private static InfrastructureResourcePanelVO.EntryState healthState(String health) {
        switch (health) {
            case "GREEN": return InfrastructureResourcePanelVO.EntryState.OK;
            case "YELLOW": return InfrastructureResourcePanelVO.EntryState.WARN;
            case "RED": return InfrastructureResourcePanelVO.EntryState.ERROR;
            default: return InfrastructureResourcePanelVO.EntryState.NEUTRAL;
        }
    }

}

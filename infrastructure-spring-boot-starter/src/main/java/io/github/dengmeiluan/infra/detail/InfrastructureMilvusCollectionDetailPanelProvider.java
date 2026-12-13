package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.EnvironmentDomains;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.MilvusCatalogDataPlane;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Milvus collection 元信息面板（2026-09-04 第十六轮）：加载状态/行数/维度 +
 * schema 字段子表，与 Attu（官方控制台）的 collection 总览对齐。
 * 数据面全部只读端点（describe/get_stats/get_load_state），fail-closed 缺块不编造。
 *
 * <p>2026-11-21 波10 R183 W-J3：INSTANCE（集群级 KV）收编——collection 数/ΣrowCount
 * /加载态分布三指标全部来自既有通道聚合（v2 REST 无集群级 overview 端点，
 * 不新造端点，Kafka INSTANCE 同款既有通道聚合判例）。</p>
 *
 * <p><b>面板 VO 护栏（2026-11-21 波9）</b>：当前面板条目=结构事实（名称/状态/计数/
 * schema），<b>无凭据字段是契约</b>——host/endpoint/账号/凭据的可见性由 MCP 侧按
 * {@code McpCredentialPolicy} 口径裁剪（对齐 McpToolInvoker 统一搜索投影处的同类注释），
 * 面板不经手那道裁剪；往本 provider 的面板 Entry 加 host/endpoint/账号/凭据类字段前
 * 必须同步评估 MCP 口径裁剪，否则面板就是绕过口径的旁路。
 */
@Component
public class InfrastructureMilvusCollectionDetailPanelProvider implements ResourceDetailPanelProvider {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureMilvusCollectionDetailPanelProvider.class);

    private static final long TTL_SECONDS = 60;

    private final MilvusCatalogDataPlane dataPlane;
    private final InfrastructureConnectionResolver resolver;
    private final InfrastructureModuleProperties properties;

    public InfrastructureMilvusCollectionDetailPanelProvider(
            MilvusCatalogDataPlane dataPlane,
            InfrastructureConnectionResolver resolver,
            InfrastructureModuleProperties properties) {
        if (dataPlane == null || resolver == null || properties == null) {
            throw new IllegalArgumentException("Milvus panel provider dependencies are required");
        }
        this.dataPlane = dataPlane;
        this.resolver = resolver;
        this.properties = properties;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.MILVUS);
    }

    @Override
    public Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType) {
        return Collections.unmodifiableSet(java.util.EnumSet.of(
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.COLLECTION));
    }

    @Override
    public InfrastructureResourcePanelVO buildPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (source == null || target == null
                || (target.getResourceType() != InfrastructureResourceType.COLLECTION
                && target.getResourceType() != InfrastructureResourceType.INSTANCE)) {
            throw new UnsupportedOperationException(
                    "Milvus panels support INSTANCE and COLLECTION only");
        }
        if (source.getConnectionLocator() == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        InfrastructureCancelContext.checkCancelled();
        return resolver.withResolvedConnection(source.getConnectionLocator(), connection -> {
            InfrastructureCancelContext.checkCancelled();
            if (connection == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            Map<String, String> fields = connection.getSafeFields();
            String baseUri = baseUri(fields);
            if (baseUri == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            // 红线收口：一律优先只读账号 roUser/ro_passwd；生产及保护域（fail-closed）绝不回退 rwUser/rw_passwd
            boolean productionDomain = EnvironmentDomains.isProductionDomain(source.getEnvironment());
            String username = trimToNull(fields.get("roUser"));
            String passwordField = "ro_passwd";
            if (username == null) {
                if (productionDomain) {
                    throw new InfrastructureCatalogException(
                            InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED);
                }
                username = trimToNull(fields.get("rwUser"));
                passwordField = "rw_passwd";
            }
            if (username == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            String revealed = connection.supportsReveal(passwordField)
                    ? connection.reveal(passwordField) : null;
            char[] password = revealed == null ? new char[0] : revealed.toCharArray();
            try {
                int timeout = properties.getVerification().getOperationTimeoutSeconds();
                if (target.getResourceType() == InfrastructureResourceType.INSTANCE) {
                    return buildInstance(baseUri, username, password, timeout,
                            target.getResourceName());
                }
                return build(baseUri, username, password, timeout,
                        target.getResourceName());
            } finally {
                java.util.Arrays.fill(password, '\0');
            }
        });
    }

    /** 加载态分布扫描上限（v2 REST 无 overview 端点，分布靠并发 get_load_state + 1.75s 总预算封顶）。 */
    private static final int MAX_LOAD_STATE_SCAN = 50;
    static final long PANEL_BUDGET_MS = 1500L;
    static final long INSTANCE_PANEL_BUDGET_MS = 1750L;
    private static final java.util.concurrent.ExecutorService PANEL_POOL =
            java.util.concurrent.Executors.newFixedThreadPool(6, runnable -> {
                Thread thread = new Thread(runnable, "infra-milvus-panel");
                thread.setDaemon(true);
                return thread;
            });

    /**
     * 独立任务口令副本：避免主线程在 finally 中覆盖仍在运行工作线程共享的 char[]，
     * 同时保证尚未启动就被取消的任务也能安全归零。
     */
    private static final class TaskSecret {
        private final char[] value;
        private boolean inFlight;
        private boolean wiped;

        private TaskSecret(char[] source) {
            this.value = source == null ? new char[0] : source.clone();
        }

        private synchronized char[] begin() {
            if (wiped) {
                return null;
            }
            inFlight = true;
            return value;
        }

        private synchronized void end() {
            inFlight = false;
            wipeNow();
        }

        private synchronized void releaseFromCaller() {
            if (!inFlight) {
                wipeNow();
            } else {
                wiped = true;
            }
        }

        private void wipeNow() {
            wiped = true;
            Arrays.fill(value, '\0');
        }
    }

    private static <T> java.util.concurrent.Callable<T> secretTask(
            final TaskSecret secret,
            final java.util.function.Function<char[], T> action,
            final T abortedFallback) {
        return InfrastructureCancelContext.wrapCallable(() -> {
            InfrastructureCancelContext.checkCancelled();
            char[] pwd = secret.begin();
            if (pwd == null) {
                return abortedFallback;
            }
            try {
                return action.apply(pwd);
            } finally {
                secret.end();
            }
        });
    }

    /**
     * 2026-11-21 波10 R183 Milvus INSTANCE 面板：三指标全部来自既有通道聚合
     * （不新造端点——Milvus v2 REST 无集群级 overview）：collection 数与 ΣrowCount
     * 来自 {@code listCollectionsDetailed}（list+describe+get_stats 既有链路），
     * 加载态分布来自逐 collection {@code getLoadState}（上限 {@link #MAX_LOAD_STATE_SCAN}
     * 截断，超限 hint 如实标注）。listCollectionsDetailed + getLoadState 合计受 1,750ms
     * 与 {@link InfrastructureCancelContext} 双重截止时间约束。
     */
    private InfrastructureResourcePanelVO buildInstance(
            String baseUri, String username, char[] password, int timeout,
            String instance) {
        InfrastructureCancelContext.checkCancelled();
        long deadline = Math.min(
                System.currentTimeMillis() + INSTANCE_PANEL_BUDGET_MS,
                InfrastructureCancelContext.deadlineMillis());
        int boundedTimeout = boundedTimeoutSeconds(timeout, deadline);
        TaskSecret listSecret = new TaskSecret(password);
        java.util.concurrent.Future<List<Map<String, String>>> detailFuture =
                PANEL_POOL.submit(secretTask(listSecret,
                        pwd -> dataPlane.listCollectionsDetailed(baseUri, username, pwd, boundedTimeout),
                        Collections.<Map<String, String>>emptyList()));
        List<Map<String, String>> detailRows;
        try {
            detailRows = awaitOrDefault(detailFuture, deadline, Collections.<Map<String, String>>emptyList());
        } finally {
            cancelIfPending(detailFuture);
            listSecret.releaseFromCaller();
        }
        InfrastructureCancelContext.checkCancelled();
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "实例", instance, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        if (detailRows == null || detailRows.isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "实时面", "暂无详列数据（实例不可达或无 collection）", null,
                    InfrastructureResourcePanelVO.EntryState.WARN));
        } else {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "Collection 总数", String.valueOf(detailRows.size()), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            long rowCountTotal = 0;
            int rowCountKnown = 0;
            for (Map<String, String> row : detailRows) {
                String rowCount = row.get("rowCount");
                if (rowCount != null && rowCount.matches("\\d+")) {
                    rowCountTotal += Long.parseLong(rowCount);
                    rowCountKnown++;
                }
            }
            if (rowCountKnown > 0) {
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "总行数", PanelTextFormats.formatCount(
                                String.valueOf(rowCountTotal)),
                        rowCountKnown < detailRows.size()
                                ? "仅统计行数可得的 " + rowCountKnown + " 个 collection"
                                : "Σ 各 collection 行数（get_stats）",
                        InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            }
            // 加载态分布：前 MAX_LOAD_STATE_SCAN 个 collection 在共享 1,750ms 总预算剩余窗口内并发 getLoadState
            Map<String, Integer> distribution = new LinkedHashMap<String, Integer>();
            int scanLimit = Math.min(detailRows.size(), MAX_LOAD_STATE_SCAN);
            List<java.util.concurrent.Future<String>> stateFutures = new ArrayList<>(scanLimit);
            List<TaskSecret> stateSecrets = new ArrayList<>(scanLimit);
            try {
                if (deadline - System.currentTimeMillis() > 0L && !InfrastructureCancelContext.isCancelled()) {
                    int stateTimeout = boundedTimeoutSeconds(timeout, deadline);
                    for (int index = 0; index < scanLimit; index++) {
                        final String collectionName = detailRows.get(index).get("name");
                        if (collectionName == null) {
                            continue;
                        }
                        TaskSecret taskSecret = new TaskSecret(password);
                        stateSecrets.add(taskSecret);
                        stateFutures.add(PANEL_POOL.submit(secretTask(taskSecret,
                                pwd -> dataPlane.getLoadState(
                                        baseUri, username, pwd, stateTimeout, collectionName),
                                null)));
                    }
                    for (java.util.concurrent.Future<String> future : stateFutures) {
                        InfrastructureCancelContext.checkCancelled();
                        long remaining = deadline - System.currentTimeMillis();
                        if (remaining <= 0L) {
                            break;
                        }
                        try {
                            String state = future.get(remaining, java.util.concurrent.TimeUnit.MILLISECONDS);
                            if (state != null) {
                                Integer count = distribution.get(state);
                                distribution.put(state, count == null ? 1 : count + 1);
                            }
                        } catch (java.util.concurrent.CancellationException cancelled) {
                            if (InfrastructureCancelContext.isCancelled()) {
                                throw cancelled;
                            }
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            InfrastructureCancelContext.checkCancelled();
                            break;
                        } catch (Exception ignored) {
                            // 单 collection 超时/失败仅缺该项分布，不拖垮实例面板
                        }
                    }
                }
            } finally {
                for (java.util.concurrent.Future<String> future : stateFutures) {
                    if (!future.isDone()) {
                        future.cancel(true);
                    }
                }
                for (TaskSecret taskSecret : stateSecrets) {
                    taskSecret.releaseFromCaller();
                }
            }
            if (!distribution.isEmpty()) {
                StringBuilder text = new StringBuilder();
                List<String> states = new ArrayList<String>(distribution.keySet());
                Collections.sort(states);
                for (String state : states) {
                    if (text.length() > 0) {
                        text.append("、");
                    }
                    text.append(loadStateText(state)).append(" ")
                            .append(distribution.get(state));
                }
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "加载态分布", text.toString(),
                        detailRows.size() > scanLimit
                                ? "仅统计前 " + scanLimit + " 个 collection 的加载态"
                                : "逐 collection get_load_state 聚合",
                        InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            }
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "overview", "集群概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        return new InfrastructureResourcePanelVO(
                "MILVUS_INSTANCE", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
    }

    private InfrastructureResourcePanelVO build(
            String baseUri, String username, char[] password, int timeout,
            String collectionName) {
        InfrastructureCancelContext.checkCancelled();
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        long deadline = Math.min(
                System.currentTimeMillis() + PANEL_BUDGET_MS,
                InfrastructureCancelContext.deadlineMillis());
        int boundedTimeout = boundedTimeoutSeconds(timeout, deadline);
        final boolean singleLookup = dataPlane.supportsSingleCollectionLookup();

        TaskSecret fieldsSecret = new TaskSecret(password);
        TaskSecret loadStateSecret = new TaskSecret(password);
        TaskSecret rowCountSecret = singleLookup ? new TaskSecret(password) : null;
        TaskSecret legacySecret = singleLookup ? null : new TaskSecret(password);
        TaskSecret indexesSecret = new TaskSecret(password);
        TaskSecret partitionsSecret = new TaskSecret(password);

        java.util.concurrent.Future<List<Map<String, String>>> fieldsFuture =
                PANEL_POOL.submit(secretTask(fieldsSecret,
                        pwd -> dataPlane.describeCollectionFields(
                                baseUri, username, pwd, boundedTimeout, collectionName),
                        Collections.<Map<String, String>>emptyList()));
        java.util.concurrent.Future<String> loadStateFuture =
                PANEL_POOL.submit(secretTask(loadStateSecret,
                        pwd -> dataPlane.getLoadState(
                                baseUri, username, pwd, boundedTimeout, collectionName),
                        null));
        java.util.concurrent.Future<String> rowCountFuture = singleLookup
                ? PANEL_POOL.submit(secretTask(rowCountSecret,
                        pwd -> dataPlane.getCollectionRowCount(
                                baseUri, username, pwd, boundedTimeout, collectionName),
                        null))
                : null;
        java.util.concurrent.Future<List<Map<String, String>>> legacyDetailedFuture = singleLookup
                ? null
                : PANEL_POOL.submit(secretTask(legacySecret,
                        pwd -> dataPlane.listCollectionsDetailed(
                                baseUri, username, pwd, boundedTimeout),
                        Collections.<Map<String, String>>emptyList()));
        java.util.concurrent.Future<List<Map<String, String>>> indexesFuture =
                PANEL_POOL.submit(secretTask(indexesSecret,
                        pwd -> dataPlane.describeCollectionIndexes(
                                baseUri, username, pwd, boundedTimeout, collectionName),
                        Collections.<Map<String, String>>emptyList()));
        java.util.concurrent.Future<List<String>> partitionsFuture =
                PANEL_POOL.submit(secretTask(partitionsSecret,
                        pwd -> dataPlane.listPartitions(
                                baseUri, username, pwd, boundedTimeout, collectionName),
                        Collections.<String>emptyList()));

        List<Map<String, String>> fieldRows;
        String loadState;
        String rowCount;
        String dimension = null;
        Map<String, String> legacyRow = null;
        List<Map<String, String>> indexRows;
        List<String> partitions;
        try {
            fieldRows = awaitOrDefault(fieldsFuture, deadline, Collections.<Map<String, String>>emptyList());
            loadState = awaitOrDefault(loadStateFuture, deadline, null);
            if (singleLookup) {
                rowCount = awaitOrDefault(rowCountFuture, deadline, null);
                dimension = extractVectorDimension(fieldRows);
            } else {
                List<Map<String, String>> detailRows = awaitOrDefault(
                        legacyDetailedFuture, deadline, Collections.<Map<String, String>>emptyList());
                legacyRow = findRow(detailRows, collectionName);
                rowCount = legacyRow == null ? null : legacyRow.get("rowCount");
                dimension = legacyRow == null ? null : legacyRow.get("dimension");
            }
            indexRows = awaitOrDefault(indexesFuture, deadline, Collections.<Map<String, String>>emptyList());
            partitions = awaitOrDefault(partitionsFuture, deadline, Collections.<String>emptyList());
        } finally {
            cancelIfPending(fieldsFuture);
            cancelIfPending(loadStateFuture);
            cancelIfPending(rowCountFuture);
            cancelIfPending(legacyDetailedFuture);
            cancelIfPending(indexesFuture);
            cancelIfPending(partitionsFuture);
            fieldsSecret.releaseFromCaller();
            loadStateSecret.releaseFromCaller();
            if (rowCountSecret != null) {
                rowCountSecret.releaseFromCaller();
            }
            if (legacySecret != null) {
                legacySecret.releaseFromCaller();
            }
            indexesSecret.releaseFromCaller();
            partitionsSecret.releaseFromCaller();
        }

        boolean hasRowSignal = rowCount != null || dimension != null || legacyRow != null;
        log.debug("[MILVUS-PANEL] inputs collection={} singleLookup={} hasRow={} loadState={} indexes={} partitions={}",
                collectionName, Boolean.valueOf(singleLookup), Boolean.valueOf(hasRowSignal),
                loadState, Integer.valueOf(indexRows.size()), Integer.valueOf(partitions.size()));

        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "Collection", collectionName, null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        if (loadState != null) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "加载状态", loadStateText(loadState), null, loadStateState(loadState)));
        }
        if (rowCount != null) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "行数", PanelTextFormats.formatCount(rowCount), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        if (dimension != null) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "向量维度", dimension, null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        if (!indexRows.isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "向量索引", summarizeIndexes(indexRows),
                    "来自 /v2/vectordb/indexes/describe（index_type / metric_type / field）",
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        if (!partitions.isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "分区数", String.valueOf(partitions.size()), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "分区列表", summarizePartitions(partitions),
                    partitions.size() > 20 ? "仅展示前 20 个分区" : null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        if (loadState == null && !hasRowSignal) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "实时面", "暂无数据（collection 可能已删除或来源暂不可达）", null,
                    InfrastructureResourcePanelVO.EntryState.WARN));
        }
        sections.add(new InfrastructureResourcePanelVO.Section(
                "collection", "Collection 元信息",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        // schema 字段子表
        List<List<String>> table = new ArrayList<>();
        if (fieldRows != null) {
            for (Map<String, String> fieldRow : fieldRows) {
                table.add(Arrays.asList(
                        valueOrDash(fieldRow.get("field")),
                        valueOrDash(fieldRow.get("type")),
                        valueOrDash(fieldRow.get("dimension")),
                        "是".equals(fieldRow.get("primary")) ? "是" : "—"));
            }
        }
        sections.add(new InfrastructureResourcePanelVO.Section(
                "schema", "Schema 字段",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("字段", "类型", "维度", "主键"),
                table, table.isEmpty() ? "未取得 schema（describe 不可达或字段为空）" : null));
        if (!indexRows.isEmpty()) {
            List<List<String>> indexTable = new ArrayList<>();
            for (Map<String, String> idx : indexRows) {
                indexTable.add(Arrays.asList(
                        valueOrDash(idx.get("indexName")),
                        valueOrDash(idx.get("fieldName")),
                        valueOrDash(idx.get("indexType")),
                        valueOrDash(idx.get("metricType"))));
            }
            sections.add(new InfrastructureResourcePanelVO.Section(
                    "indexes", "向量索引",
                    InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                    null, null,
                    Arrays.asList("索引名", "字段", "索引类型 (index_type)", "度量类型 (metric_type)"),
                    indexTable, null));
        }
        return new InfrastructureResourcePanelVO(
                "MILVUS_COLLECTION", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
    }

    private static <T> T awaitOrDefault(
            java.util.concurrent.Future<T> future, long deadline, T fallback) {
        if (future == null) {
            return fallback;
        }
        InfrastructureCancelContext.checkCancelled();
        long remaining = deadline - System.currentTimeMillis();
        if (remaining <= 0L) {
            return fallback;
        }
        try {
            T result = future.get(remaining, java.util.concurrent.TimeUnit.MILLISECONDS);
            return result == null ? fallback : result;
        } catch (java.util.concurrent.CancellationException cancelled) {
            if (InfrastructureCancelContext.isCancelled()) {
                throw cancelled;
            }
            return fallback;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            InfrastructureCancelContext.checkCancelled();
            return fallback;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static int boundedTimeoutSeconds(int configuredTimeout, long deadline) {
        long remMs = Math.max(1L, deadline - System.currentTimeMillis());
        int remSeconds = (int) Math.max(1L, (remMs + 999L) / 1000L);
        return configuredTimeout > 0 ? Math.min(configuredTimeout, remSeconds) : remSeconds;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static void cancelIfPending(java.util.concurrent.Future<?> future) {
        if (future != null && !future.isDone()) {
            future.cancel(true);
        }
    }

    private static String extractVectorDimension(List<Map<String, String>> fieldRows) {
        if (fieldRows == null) {
            return null;
        }
        for (Map<String, String> field : fieldRows) {
            String dim = field.get("dimension");
            if (dim != null && !dim.isEmpty() && !"—".equals(dim)) {
                return dim;
            }
        }
        return null;
    }

    private static String summarizeIndexes(List<Map<String, String>> indexRows) {
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(indexRows.size(), 5);
        for (int i = 0; i < limit; i++) {
            Map<String, String> idx = indexRows.get(i);
            if (sb.length() > 0) {
                sb.append("；");
            }
            String field = idx.get("fieldName");
            String type = idx.get("indexType");
            String metric = idx.get("metricType");
            if (field != null && !field.isEmpty()) {
                sb.append(field).append(':');
            }
            sb.append(type != null && !type.isEmpty() ? type : valueOrDash(idx.get("indexName")));
            if (metric != null && !metric.isEmpty()) {
                sb.append('(').append(metric).append(')');
            }
        }
        if (indexRows.size() > limit) {
            sb.append(" 等共 ").append(indexRows.size()).append(" 个");
        }
        return sb.toString();
    }

    private static String summarizePartitions(List<String> partitions) {
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(partitions.size(), 20);
        for (int i = 0; i < limit; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(partitions.get(i));
        }
        if (partitions.size() > limit) {
            sb.append(" ...");
        }
        return sb.toString();
    }

    private static Map<String, String> findRow(
            List<Map<String, String>> rows, String collectionName) {
        if (rows == null) {
            return null;
        }
        for (Map<String, String> row : rows) {
            if (collectionName.equals(row.get("name"))) {
                return row;
            }
        }
        return null;
    }

    private static String loadStateText(String state) {
        switch (state) {
            case "Loaded":
            case "LoadStateLoaded":
                return "已加载（可检索）";
            case "Loading":
            case "LoadStateLoading":
                return "加载中";
            case "Unloaded":
            case "LoadStateNotLoaded":
                return "未加载";
            default:
                return state;
        }
    }

    private static InfrastructureResourcePanelVO.EntryState loadStateState(String state) {
        if ("Loaded".equals(state) || "LoadStateLoaded".equals(state)) {
            return InfrastructureResourcePanelVO.EntryState.OK;
        }
        if ("Unloaded".equals(state) || "LoadStateNotLoaded".equals(state)) {
            return InfrastructureResourcePanelVO.EntryState.WARN;
        }
        return InfrastructureResourcePanelVO.EntryState.NEUTRAL;
    }

    private static String valueOrDash(String raw) {
        return raw == null || raw.isEmpty() ? "—" : raw;
    }

    /** 与 InfrastructureMilvusResourceScanner.baseUri 同源（endpointHost/proxyPort 优先，host:port 回退）。 */
    private static String baseUri(Map<String, String> fields) {
        String host = fields.get("endpointHost");
        String port = fields.get("proxyPort");
        if (host == null || host.trim().isEmpty()
                || port == null || !port.trim().matches("\\d+")) {
            String combined = fields.get("host");
            if (combined == null || combined.indexOf(':') < 0) {
                return null;
            }
            int split = combined.lastIndexOf(':');
            host = combined.substring(0, split);
            port = combined.substring(split + 1);
        }
        try {
            int portValue = Integer.parseInt(port.trim());
            if (portValue < 1 || portValue > 65_535) {
                return null;
            }
            return "http://" + host + ":" + portValue;
        } catch (NumberFormatException exception) {
            return null;
        }
    }
}

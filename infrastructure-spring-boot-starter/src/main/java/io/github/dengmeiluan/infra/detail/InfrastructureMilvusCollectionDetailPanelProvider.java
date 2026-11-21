package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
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
        return resolver.withResolvedConnection(source.getConnectionLocator(), connection -> {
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
            // 凭据取法与 InfrastructureMilvusResourceScanner.verify 同源：rw 优先，ro 回退
            String username = fields.get("rwUser");
            String passwordField = "rw_passwd";
            if (username == null || username.trim().isEmpty()) {
                username = fields.get("roUser");
                passwordField = "ro_passwd";
            }
            if (username == null || username.trim().isEmpty()) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            char[] password = connection.supportsReveal(passwordField)
                    ? connection.reveal(passwordField).toCharArray() : new char[0];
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

    /** 加载态分布扫描上限（v2 REST 无 overview 端点，分布靠逐 collection get_load_state——上限防病态大库拖垮面板；Kafka MAX_GROUP_ROWS 同值判例）。 */
    private static final int MAX_LOAD_STATE_SCAN = 50;

    /**
     * 2026-11-21 波10 R183 Milvus INSTANCE 面板：三指标全部来自既有通道聚合
     * （不新造端点——Milvus v2 REST 无集群级 overview）：collection 数与 ΣrowCount
     * 来自 {@code listCollectionsDetailed}（list+describe+get_stats 既有链路），
     * 加载态分布来自逐 collection {@code getLoadState}（上限 {@link #MAX_LOAD_STATE_SCAN}
     * 截断，超限 hint 如实标注）。fail-closed：详列空列表无法区分「不可达」与
     * 「空库」，出 WARN 如实标注；加载态逐个失败只缺分布维度，不编造。
     */
    private InfrastructureResourcePanelVO buildInstance(
            String baseUri, String username, char[] password, int timeout,
            String instance) {
        List<Map<String, String>> detailRows = dataPlane.listCollectionsDetailed(
                baseUri, username, password, timeout);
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
            // 加载态分布：前 MAX_LOAD_STATE_SCAN 个 collection 逐个 getLoadState
            Map<String, Integer> distribution = new LinkedHashMap<String, Integer>();
            int scanLimit = Math.min(detailRows.size(), MAX_LOAD_STATE_SCAN);
            for (int index = 0; index < scanLimit; index++) {
                String collectionName = detailRows.get(index).get("name");
                if (collectionName == null) {
                    continue;
                }
                String state = dataPlane.getLoadState(
                        baseUri, username, password, timeout, collectionName);
                if (state != null) {
                    Integer count = distribution.get(state);
                    distribution.put(state, count == null ? 1 : count + 1);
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
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        // 加载状态 + 行数 + 维度（详列行内取本 collection，同一 describe/stats 调用）
        List<Map<String, String>> detailRows = dataPlane.listCollectionsDetailed(
                baseUri, username, password, timeout);
        Map<String, String> row = findRow(detailRows, collectionName);
        String loadState = dataPlane.getLoadState(
                baseUri, username, password, timeout, collectionName);
        // 一次看清面板三个输入（loaded/rowCount 归因观测点，哑剧防线）。
        // 2026-11-21 波9：baseUri 从本行移除——WARN 每次构建都落 endpoint 坐标，
        // 日志外流即坐标外流；排障归因只需要 collection 名与三个输入的取值形态，
        // 连不上时看 baseUri 也不解决（凭据/网络排查走连接中心详情）。
        log.warn("[MILVUS-PANEL] inputs collection={} detailRowCount={} "
                        + "matchedRow={} loadState={}",
                collectionName, detailRows == null ? -1 : detailRows.size(),
                row != null, loadState);
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "Collection", collectionName, null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        if (loadState != null) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "加载状态", loadStateText(loadState), null, loadStateState(loadState)));
        }
        String rowCount = row == null ? null : row.get("rowCount");
        if (rowCount != null) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "行数", PanelTextFormats.formatCount(rowCount), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        String dimension = row == null ? null : row.get("dimension");
        if (dimension != null) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "向量维度", dimension, null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        if (loadState == null && row == null) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "实时面", "暂无数据（collection 可能已删除或来源暂不可达）", null,
                    InfrastructureResourcePanelVO.EntryState.WARN));
        }
        sections.add(new InfrastructureResourcePanelVO.Section(
                "collection", "Collection 元信息",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        // schema 字段子表
        List<Map<String, String>> fieldRows = dataPlane.describeCollectionFields(
                baseUri, username, password, timeout, collectionName);
        List<List<String>> table = new ArrayList<>();
        for (Map<String, String> fieldRow : fieldRows) {
            table.add(Arrays.asList(
                    valueOrDash(fieldRow.get("field")),
                    valueOrDash(fieldRow.get("type")),
                    valueOrDash(fieldRow.get("dimension")),
                    "是".equals(fieldRow.get("primary")) ? "是" : "—"));
        }
        sections.add(new InfrastructureResourcePanelVO.Section(
                "schema", "Schema 字段",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("字段", "类型", "维度", "主键"),
                table, table.isEmpty() ? "未取得 schema（describe 不可达或字段为空）" : null));
        return new InfrastructureResourcePanelVO(
                "MILVUS_COLLECTION", System.currentTimeMillis(), TTL_SECONDS,
                Collections.unmodifiableList(sections));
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

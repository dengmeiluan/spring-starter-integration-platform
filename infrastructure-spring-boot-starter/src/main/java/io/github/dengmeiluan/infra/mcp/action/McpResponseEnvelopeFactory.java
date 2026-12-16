package io.github.dengmeiluan.infra.mcp.action;


import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.catalog.InfrastructureConsolePageType;
import io.github.dengmeiluan.infra.catalog.InfrastructureMatchMode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.configcenter.ConfigContentSearchResult;
import io.github.dengmeiluan.infra.configcenter.ConfigContentSearcher;
import io.github.dengmeiluan.infra.configcenter.ConfigSecretMasker;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigDeleteResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigPublishResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigRollbackResult;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureDbxConfigExporter;
import io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService;
import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchService;
import io.github.dengmeiluan.infra.core.UnifiedSearchQueryPlanner;
import io.github.dengmeiluan.infra.core.JdbcConfigPublishAuditStore;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureConsoleLinkRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigRollbackRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceLiveSearchRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceVerifyRequest;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.mcp.key.McpKeyException;
import io.github.dengmeiluan.infra.mcp.key.McpKeyPermissions;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRole;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpListCursor;

/** Shared response envelopes, cursor pagination, sorting, and normalized list helpers. */
public final class McpResponseEnvelopeFactory {
    private McpResponseEnvelopeFactory() { }

    public interface TotalSupplier { long total(); }
    public interface TotalReliableSupplier { boolean reliable(); }
    public interface EnvelopeSupplier<T> { Object envelope(List<T> records, String nextCursor); }


/**
     * 2026-11-27 修订：`providerType=NACOS` 的语义是「连接定义登记在配置中心」，**不等于资源没有直连**——
     * MYSQL/PG 连接本身可以注册在 Nacos 上（instanceId=mse-*），扫描仍是 JDBC。所以可访问性判据用
     * detail.relatedConnections（由哪条连接解析出来）：有连接 = CONNECTED（按连接端点回答），
     * 无连接且无直连位置 = CONFIG_ONLY（只有配置文本引用）。
     */

    public static Map<String, Object> hostingView(String resourceKey, String resourceType, String resourceName,
                                           List<io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO> locations,
                                           List<io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO> connections) {
        List<Map<String, Object>> direct = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> derived = new ArrayList<Map<String, Object>>();
        Set<String> seen = new LinkedHashSet<String>();
        for (io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO location : locations == null
                ? Collections.<io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO>emptyList() : locations) {
            String provider = location.getProviderType() == null ? "" : location.getProviderType().name();
            boolean configDerived = "NACOS".equals(provider) || "CONFIG_FILE".equals(provider);
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("environment", location.getEnvironment());
            row.put("providerType", provider);
            row.put("productType", location.getProductType() == null ? null : location.getProductType().name());
            row.put("instanceId", location.getInstanceId());
            row.put("instanceName", location.getInstanceName());
            row.put("regionId", location.getRegionId());
            row.put("namespaceId", location.getNamespaceId());
            row.put("group", location.getGroup());
            row.put("dataId", location.getDataId());
            row.put("parentPath", location.getParentPath());
            String key = provider + "|" + row.get("productType") + "|" + location.getInstanceId() + "|"
                    + location.getNamespaceId() + "|" + location.getGroup() + "|" + location.getDataId()
                    + "|" + location.getParentPath() + "|" + location.getEnvironment();
            if (!seen.add(key)) {
                continue;
            }
            (configDerived ? derived : direct).add(row);
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("resourceKey", resourceKey);
        out.put("resourceType", resourceType);
        out.put("resourceName", resourceName);
        out.put("direct", direct);
        out.put("configDerived", derived);
        List<Map<String, Object>> connectionRows = new ArrayList<Map<String, Object>>();
        if (connections != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO connection : connections) {
                Map<String, Object> row = new LinkedHashMap<String, Object>();
                row.put("connectionId", connection.getId());
                row.put("name", connection.getName());
                row.put("providerType", connection.getProvider());
                connectionRows.add(row);
            }
        }
        out.put("connections", connectionRows);
        String verdict = !direct.isEmpty() ? "DIRECT"
                : (!connectionRows.isEmpty() ? "CONNECTED"
                : (derived.isEmpty() ? "UNKNOWN" : "CONFIG_ONLY"));
        out.put("verdict", verdict);
        if ("DIRECT".equals(verdict)) {
            out.put("hint", "可直接在 direct[0] 的实例上查询该资源（detail-panels/table-metadata/cloud-detail 以此为坐标）");
        } else if ("CONNECTED".equals(verdict)) {
            out.put("hint", "该资源由 connections 中的连接解析/可达（位置坐标的 providerType=NACOS 表示"
                    + "「连接定义登记在配置中心」，实际端点在连接上；回答实例时用连接名/连接详情端点，"
                    + "不要把 mse-* 配置实例说成数据库实例）");
        } else if ("CONFIG_ONLY".equals(verdict)) {
            String tip = ("TOPIC".equals(resourceType) || "CONSUMER_GROUP".equals(resourceType))
                    ? "可再用 cloud-detail 按名称反查承载它的云 MQ 实例（只读、有界 2.2s）"
                    : "先刷新对应数据库连接，使其以真实实例坐标入库后再查";
            out.put("hint", "该资源仅由配置文本（Nacos）识别，尚未在任何直连实例入库——不要回答成配置实例；"
                    + tip);
        } else {
            out.put("hint", "目录里没有位置记录（未扫描或权限裁剪）");
        }
        return out;
    }


    public static <T> Object pageModeResult(String tool, McpListCursor.Decoded cursor,
                                      McpListCursor.PageSource<T> source, McpListCursor.KeyOf<T> keyOf,
                                      String sortOrder, int pageNum, int pageSize, TotalSupplier total,
                                      EnvelopeSupplier<T> envelope) {
        return pageModeResult(tool, cursor, source, keyOf, sortOrder, pageNum, pageSize, total, envelope,
                new TotalReliableSupplier() {
                    @Override
                    public boolean reliable() {
                        return true;
                    }
                });
    }


    public static <T> Object pageModeResult(String tool, McpListCursor.Decoded cursor,
                                      McpListCursor.PageSource<T> source, McpListCursor.KeyOf<T> keyOf,
                                      String sortOrder, int pageNum, int pageSize, TotalSupplier total,
                                      EnvelopeSupplier<T> envelope, TotalReliableSupplier totalReliable) {
        if (cursor == null) {
            List<T> rows = source.fetch(pageNum);
            if (rows == null) {
                // 数据面缺席（服务未装配/测试替身）：保留旧「原样返回 null」的行为
                return null;
            }
            List<T> records = new ArrayList<T>(rows);
            return envelope.envelope(records,
                    nextPageCursor(tool, records, sortOrder, pageNum + 1, pageSize, keyOf,
                            total.total(), totalReliable.reliable()));
        }
        McpListCursor.Served<T> served = McpListCursor.servePage(tool, cursor, source, keyOf);
        if (served.absent) {
            return null;
        }
        String next = served.nextCursor;
        if (next != null && totalReliable.reliable()
                && (long) cursor.pageNum * pageSize >= total.total()) {
            // total 可靠时提前判翻完，省掉一轮「拿到空页才知道结束」的空调用
            next = null;
        }
        return envelope.envelope(served.records, next);
    }

/** page 模式的 nextCursor：空页/可靠 total 判定翻完 → null；否则编码下一页页码 + 末行稳定键。 */

    public static <T> String nextPageCursor(String tool, List<T> records, String sortOrder,
                                             int nextPageNum, int pageSize, McpListCursor.KeyOf<T> keyOf,
                                             long total, boolean totalReliable) {
        if (records.isEmpty()) {
            return null;
        }
        if (totalReliable && (long) (nextPageNum - 1) * pageSize >= total) {
            return null;
        }
        T last = records.get(records.size() - 1);
        if (last == null || keyOf.key(last) == null) {
            return null;
        }
        return McpListCursor.encode(tool, "page", null, sortOrder, nextPageNum, pageSize,
                null, keyOf.key(last));
    }

/** key 模式统一收口（显式排序）：首页单取编游标 + 续页键分页扫描。 */

    public static <T> Object keyModeResult(String tool, McpListCursor.Decoded cursor,
                                     McpListCursor.PageSource<T> source, McpListCursor.ValueOf<T> valueOf,
                                     McpListCursor.KeyOf<T> keyOf, String sortBy, String sortOrder,
                                     int pageNum, int pageSize, boolean numeric,
                                     EnvelopeSupplier<T> envelope) {
        if (cursor == null) {
            List<T> rows = source.fetch(pageNum);
            if (rows == null) {
                return null;
            }
            List<T> records = new ArrayList<T>(rows);
            String next = null;
            if (records.size() >= pageSize) {
                // 满页才可能还有下一页；不满页=最后一页（不预取下一页探测，边界处
                // 客户端可能多打一轮空续页——换来首页零额外查询，取舍见 McpListCursor 注记）
                T last = records.get(records.size() - 1);
                if (last != null && keyOf.key(last) != null) {
                    next = McpListCursor.encode(tool, "key", sortBy, sortOrder, pageNum, pageSize,
                            valueOf.value(last), keyOf.key(last));
                }
            }
            return envelope.envelope(records, next);
        }
        McpListCursor.Served<T> served = McpListCursor.serveKeyset(tool, cursor, numeric, source, valueOf, keyOf);
        if (served.absent) {
            return null;
        }
        return envelope.envelope(served.records, served.nextCursor);
    }

/**
     * 参数与游标的排序上下文对齐：续页缺省继承游标值（不必重抄 sortBy/sortOrder）；
     * 给了但与游标不同→-32602（翻页途中换序，前后的页不在一个序列里，续下去必然漏/重）。
     * 返回 [生效 sortBy（null=默认序）, 生效 sortOrder]。
     */

    public static String[] alignSortContext(McpListCursor.Decoded cursor, String argSortBy, String argSortOrder) {
        String sortBy = argSortBy;
        String sortOrder = argSortOrder == null ? "asc" : argSortOrder;
        if (cursor != null) {
            if (sortBy == null) {
                sortBy = cursor.sortBy;
            } else if (!sortBy.equals(cursor.sortBy)) {
                throw McpException.invalidParams("续页的 sortBy 不得与首页不同（游标内=" + cursor.sortBy
                        + "，本次=" + sortBy + "）：翻页途中换序会漏行/重行，请从头翻新序列");
            }
            if (argSortOrder == null) {
                sortOrder = cursor.sortOrder;
            } else if (!argSortOrder.equals(cursor.sortOrder)) {
                throw McpException.invalidParams("续页的 sortOrder 不得与首页不同（游标内=" + cursor.sortOrder
                        + "，本次=" + argSortOrder + "）：翻页途中换序会漏行/重行，请从头翻新序列");
            }
        }
        return new String[]{sortBy, sortOrder};
    }

/**
     * 连接信封：逐字段搬 VO（与 @Value 序列化字段同集）+ nextCursor + credentialScope。
     * 两处加字段必须同步（契约测试钉住：VO 字段 + nextCursor + credentialScope = 信封键集）。
     *
     * <p>2026-11-20：records 逐行按调用方 key 的口径裁剪（构造副本，目录元信息不动），
     * 信封回显 credentialScope 让调用方知道本轮行经过哪档——不回显的话，
     * endpointSummary=null 会被读成「这条连接没有连接串」，而事实是「本 key 无权看」，
     * 两个事实对下一步动作的指引完全不同。
     * 2026-11-21 策略化：裁剪入口从 {@link McpCredentialScope#applyTo}（仅档位）升级为
     * {@link McpCredentialPolicy#applyTo}（档位 ∩ allowlist 交集 + 摘要按族归零）——
     * 信封键集不变（credentialScope 回显保持最小，allowlist/namespaces 摘要不进信封：
     * 键集有契约测试，扩展面走 infra_mcp_admin.keys-get）。
     */

    public static Map<String, Object> connectionEnvelope(InfrastructureConnectionListVO vo,
                                                          List<InfrastructureConnectionVO> records,
                                                          String nextCursor,
                                                          McpCredentialPolicy credentialPolicy,
                                                          String tool, String action) {
        List<InfrastructureConnectionVO> trimmed = new ArrayList<InfrastructureConnectionVO>();
        for (InfrastructureConnectionVO row : records) {
            // 2026-11-22 波11 R192：applyTo 带当前调用上下文（本信封只服务 list 分支，
            // tool/action 由 connectionsListResult 的两处调用点字面量传入）——带
            // tool/action 键的 scopeOverride 只在等值上下文命中，list/get/refresh
            // 各自独立判定，互不串口径。
            trimmed.add(credentialPolicy.applyTo(row, tool, action));
        }
        Map<String, Object> envelope = new LinkedHashMap<String, Object>();
        envelope.put("records", trimmed);
        envelope.put("options", vo.getOptions());
        envelope.put("warnings", vo.getWarnings());
        envelope.put("cacheExpiresAt", vo.getCacheExpiresAt());
        envelope.put("fromCache", Boolean.valueOf(vo.isFromCache()));
        envelope.put("snapshotVersion", vo.getSnapshotVersion());
        envelope.put("lastAttemptAt", vo.getLastAttemptAt());
        envelope.put("lastSuccessfulRefreshAt", vo.getLastSuccessfulRefreshAt());
        envelope.put("sourceStatuses", vo.getSourceStatuses());
        envelope.put("total", Long.valueOf(vo.getTotal()));
        envelope.put("facets", vo.getFacets());
        envelope.put("scopeSummary", vo.getScopeSummary());
        envelope.put("credentialScope", credentialPolicy.getCredentialScope().wireName());
        envelope.put("nextCursor", nextCursor);
        return envelope;
    }

/** 资源信封：PageResult 三字段 + nextCursor（字段名与 PageResult 序列化同集）。 */

    public static Map<String, Object> resourceEnvelope(PageResult<InfrastructureResourceGroupVO> page,
                                                        List<InfrastructureResourceGroupVO> records,
                                                        String nextCursor) {
        Map<String, Object> envelope = new LinkedHashMap<String, Object>();
        envelope.put("total", Long.valueOf(page.getTotal()));
        envelope.put("records", records);
        envelope.put("totalReliable", Boolean.valueOf(page.isTotalReliable()));
        envelope.put("nextCursor", nextCursor);
        return envelope;
    }

/**
     * 连接排序键 → 行取值（规范形）。name 走 displayName（与 SQL
     * detail_json->>'displayName' 同源，orderByOf 2.0.50 口径）；verifiedAt/latency
     * 转 long 十进制（时间截到毫秒，与 SQL 全精度 timestamptz 的差异只在同毫秒并列，
     * 由稳定键决胜兜底）。
     */

    public static String connectionSortValue(InfrastructureConnectionVO row, String sortBy) {
        if ("verifiedAt".equals(sortBy)) {
            Instant at = row.getLastVerifiedAt();
            return at == null ? null : String.valueOf(at.toEpochMilli());
        }
        if ("latency".equals(sortBy)) {
            Long latency = row.getLatencyMs();
            return latency == null ? null : String.valueOf(latency.longValue());
        }
        return row.getDisplayName();
    }

/**
     * 资源排序键 → 行取值（规范形）。displayName 走 logicalResourceName——投影列
     * display_name = logicalResourceName ?: resourceName（InfraSearchDocMaintainer#
     * displayOf），VO 的 logicalResourceName 已做同一合并。lastSeenAt 同连接侧截毫秒。
     */

    public static String resourceSortValue(InfrastructureResourceGroupVO row, String sortBy) {
        if ("instanceCount".equals(sortBy)) {
            return String.valueOf(row.getInstanceCount());
        }
        if ("lastSeenAt".equals(sortBy)) {
            Instant at = row.getLastSeenAt();
            return at == null ? null : String.valueOf(at.toEpochMilli());
        }
        return row.getLogicalResourceName();
    }

/** 连接排序键的值类型：verifiedAt/latency 数值比，name 文本比。 */

    public static boolean connectionSortNumeric(String sortBy) {
        return "verifiedAt".equals(sortBy) || "latency".equals(sortBy);
    }

/** 资源排序键的值类型：instanceCount/lastSeenAt 数值比，displayName 文本比。 */

    public static boolean resourceSortNumeric(String sortBy) {
        return "instanceCount".equals(sortBy) || "lastSeenAt".equals(sortBy);
    }

/**
     * 统一搜索取数窗口内的 offset 切片（2026-11-19）：docs 是 mapper 按 LIMIT window
     * 取回的头部（≤window 条），返回其中 [offset, window) 段。offset 超过实际命中数
     * （翻完了）返回空列表而非报错——「没有更多」是正常结果不是错误。subList 视图
     * 即可：调用方只读遍历，不保留引用。2026-11-21 泛型化：CONFIG 活桥的 VO 列表
     * 与 doc 列表共用同一窗口切片语义（跳过前 offset 条）。
     */

    public static <T> List<T> slice(List<T> docs, int offset, int window) {
        if (docs == null || offset >= docs.size()) {
            return Collections.emptyList();
        }
        return docs.subList(offset, Math.min(window, docs.size()));
    }

/**
     * entity → VO（统一搜索 doc 侧）。与 {@code InfrastructureUnifiedSearchQueryService#toVos}
     * 同款（它是 private static，无法直接复用；只搬 VO 声明的 7 个字段，searchText
     * 与投影表自增 id 刻意不出参——理由见那边的 javadoc，两处若加字段必须同步）。
     * 2026-11-21 从 unifiedSearchGroups 拆出：CONFIG 活桥产出的就是 VO（不是 doc），
     * 两路命中要合流进同一分组器——拆成「doc→VO」与「VO→分组」两步，活桥只接第二步。
     */

    public static List<InfrastructureUnifiedSearchVO> unifiedSearchItems(
            List<InfrastructureUnifiedSearchDoc> docs) {
        List<InfrastructureUnifiedSearchVO> vos = new ArrayList<InfrastructureUnifiedSearchVO>();
        if (docs != null) {
            for (InfrastructureUnifiedSearchDoc doc : docs) {
                if (doc == null) {
                    continue;
                }
                InfrastructureUnifiedSearchVO vo = new InfrastructureUnifiedSearchVO();
                vo.setObjectType(doc.getObjectType());
                vo.setObjectKey(doc.getObjectKey());
                vo.setTitle(doc.getTitle());
                vo.setSubtitle(doc.getSubtitle());
                vo.setEnvironment(doc.getEnvironment());
                vo.setProductType(doc.getProductType());
                vo.setHealthState(doc.getHealthState());
                vos.add(vo);
            }
        }
        return vos;
    }

/**
     * VO → 分组（doc 侧与 CONFIG 活桥侧的合流点）：分组序/展示名全部来自
     * {@link InfrastructureUnifiedSearchService}（GROUP_ORDER 固定序，CONFIG 紧跟
     * CONNECTION——与命令面板同一份口径，MCP 不自造第二套分组序）。
     */

    public static List<InfrastructureUnifiedSearchGroupVO> unifiedSearchGroupsOf(
            List<InfrastructureUnifiedSearchVO> vos) {
        List<InfrastructureUnifiedSearchGroupVO> groups = new ArrayList<InfrastructureUnifiedSearchGroupVO>();
        for (Map.Entry<String, List<InfrastructureUnifiedSearchVO>> entry
                : InfrastructureUnifiedSearchService.groupByObjectType(vos).entrySet()) {
            InfrastructureUnifiedSearchGroupVO group = new InfrastructureUnifiedSearchGroupVO();
            group.setObjectType(entry.getKey());
            group.setLabel(InfrastructureUnifiedSearchService.objectTypeLabel(entry.getKey()));
            group.setItems(entry.getValue());
            groups.add(group);
        }
        return groups;
    }

/**
     * 统一搜索的返回信封（2026-11-20 协议合规）：{groups:[...], count:N}。
     *
     * <p>为什么从裸分组数组改成对象信封：MCP 规范 2025-03-26+ 要求工具的结构化返回
     * 落进 type:"object" 的 outputSchema，官方 SDK 的 zod 严格校验——2026-11-20
     * zcode 真机 E2E 实测：outputSchema 顶层非 object 即断连，裸数组因此声明不了
     * 合法 schema。该工具 2026-11-19 才面世、MCP 面消费方可控，直接改形（REST 命令
     * 面板 /api/infrastructure/search 不走这条链，形状未动）。count=groups 内条目
     * 总数（各分组 items 数之和），不是分组数——空态是 {groups:[],count:0}。</p>
     */

    public static Map<String, Object> unifiedSearchEnvelope(
            List<InfrastructureUnifiedSearchGroupVO> groups) {
        int count = 0;
        for (InfrastructureUnifiedSearchGroupVO group : groups) {
            if (group.getItems() != null) {
                count += group.getItems().size();
            }
        }
        Map<String, Object> envelope = new LinkedHashMap<String, Object>();
        envelope.put("groups", groups);
        envelope.put("count", Integer.valueOf(count));
        return envelope;
    }

/**
     * 清单类返回的通用信封（2026-11-21 判例）：{items:[...], count:N}。
     *
     * <p>为什么：zcode（官方 MCP SDK）真机 E2E 实测断连——「Tool 声明了 outputSchema，
     * 则 tools/call 响应必须带 structuredContent」，裸 List 挂不出对象本体，也无法
     * 在 type:"object" 的 outputSchema 下声明。适用分支：infra_resources.sources、
     * infra_config_center.list-namespaces / list-groups（统一搜索用语义化的
     * {@link #unifiedSearchEnvelope}，同一条判例）。count=items 条目数；service 返回
     * null 归一为空列表（structuredContent 要对得上自身 schema，items 不容 null）。</p>
     */

    public static Map<String, Object> listEnvelope(List<?> items) {
        List<?> safe = items == null ? Collections.<Object>emptyList() : items;
        Map<String, Object> envelope = new LinkedHashMap<String, Object>();
        envelope.put("items", safe);
        envelope.put("count", Integer.valueOf(safe.size()));
        return envelope;
    }
}

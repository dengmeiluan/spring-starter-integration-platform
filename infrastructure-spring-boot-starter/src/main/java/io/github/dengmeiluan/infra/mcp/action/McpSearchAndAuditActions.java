package io.github.dengmeiluan.infra.mcp.action;

import io.github.dengmeiluan.infra.catalog.*;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.*;
import io.github.dengmeiluan.infra.core.*;
import io.github.dengmeiluan.infra.dto.*;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.mcp.*;
import io.github.dengmeiluan.infra.mcp.key.*;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.vo.*;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import static io.github.dengmeiluan.infra.mcp.action.McpActionArguments.*;
import static io.github.dengmeiluan.infra.mcp.action.McpActionCache.scopeFingerprint;
import static io.github.dengmeiluan.infra.mcp.action.McpActionCache.sorted;
import static io.github.dengmeiluan.infra.mcp.action.McpResponseEnvelopeFactory.*;
import static io.github.dengmeiluan.infra.mcp.action.McpWriteActionGuard.*;

/** Unified search, session identity, security audit & admin key ledger actions. */
public final class McpSearchAndAuditActions {

    private final McpActionServices services;
    private final McpResourceActions resourceActions;

    public McpSearchAndAuditActions(McpActionServices services, McpResourceActions resourceActions) {
        this.services = services;
        this.resourceActions = resourceActions;
    }

    public Object invokeUnifiedSearch(McpPrincipal principal, String action, Map<String, Object> args) {
        final String tool = "infra_unified_search";
            /*
             * 2026-11-19 P0：REST /api/infrastructure/search 的 MCP 暴露（复用同一张
             * V11 投影表与同一套静态编排）。权限与 REST 同构：门禁是「两权之一」，
             * 裁剪按 key 权限下推 object_type——这里刻意不走 InfrastructureUnifiedSearchQueryService：
             * 它内部用宿主会话（securityContext.currentUser()）裁剪，而 MCP 调用是
             * API-key 认证、无宿主会话，直接复用会把所有 key 都裁成空结果
             * （与资源 search 显式构造 AccessScope 而不吃宿主会话是同一条判例）。
             */
            if (services.unifiedSearchMapper == null) {
                // 与 infra_config_center 的 null 检查同理：不能把「投影面未装配」
                // 报成「工具没实现」，排查方向会跑偏。
                throw McpException.forbidden(
                        "统一搜索未装配：依赖 PG 投影表 infra_unified_search_doc（宿主未提供"
                                + "对应数据源或 MyBatis 装配）；如需使用请检查基础设施核心装配");
            }
            if ("search".equals(action)) {
                requireAnyViewPermission(principal);
                String keyword = McpArgumentValidator.keyword(args);
                int limit = integer(args, "limit", 8);
                /*
                 * 2026-11-19：补 offset 翻页（此前只有 limit≤20，命中多于 20 条时模型
                 * 拿到第一页就停，「翻不了页」是审计缺口）。语义=先按既有全序（title
                 * 精确置顶 → pdb.score → title asc，见 mapper XML）取满 offset+limit 的
                 * 取数窗口，再在窗口内切片——排序/置顶逻辑零改动，offset 只是后移起点。
                 * offset<0 是格式错误 -32602（integer() 已对非整数 fail-fast）；offset
                 * 超过实际命中数返回空分组而非报错（「翻完了」不是「出错了」）。
                 * 取数窗口 offset+limit 有硬上限 UNIFIED_SEARCH_MAX_WINDOW=200：统一搜索
                 * 是命令面板语义（单页 ≤20），窗口越界报 -32602 而非静默收敛——对齐
                 * 连接侧「超界 pageNum 拒绝」判例：收敛 offset 等于静默把模型翻到的页
                 * 换成另一页，比报错更误导。mapper 不改（LIMIT 参数本就是自由整数，
                 * 收敛责任在调用侧；SQL 无 OFFSET 子句，切片在 Java 侧做）。
                 * 不加 nextOffset 提示字段：「还有更多」只能按取数窗口满载**推断**
                 * （窗口满≠一定还有，边界处会误导模型多打一轮空调用）。判断「翻完」用
                 * 「本页条目数 < limit」即可（窗口语义下该推断精确成立）。
                 * （2026-11-20 协议合规随记：返回形状当日已按 zcode 判例包成 {groups,count}
                 * 对象信封——见下方 envelope 注释；仍不加 nextOffset，理由如上与信封化无关。）
                 */
                int offset = integer(args, "offset", 0);
                if (offset < 0) {
                    throw McpException.invalidParams("参数 \"offset\" 必须 ≥ 0，实际收到:" + offset);
                }
                String normalized = InfrastructureUnifiedSearchService.normalizeKeyword(keyword);
                List<String> objectTypes = InfrastructureUnifiedSearchService.searchableObjectTypes(
                        principal.getPermissions());
                List<String> requestedTypes = McpArgumentValidator.strings(args, "types");
                if (!requestedTypes.isEmpty() && !objectTypes.isEmpty()) {
                    Set<String> wanted = new LinkedHashSet<String>();
                    for (String reqType : requestedTypes) {
                        wanted.add(reqType.trim().toUpperCase(Locale.ROOT));
                    }
                    List<String> narrowed = new ArrayList<String>();
                    for (String allowedType : objectTypes) {
                        if (wanted.contains(allowedType.toUpperCase(Locale.ROOT))) {
                            narrowed.add(allowedType);
                        }
                    }
                    objectTypes = narrowed;
                }
                // 与 QueryService 同款短路：无关键词（空白/超长/控制字符按命令面板语义
                // 降级为空而非报错）或无可检索类型都不触 SQL——空 objectTypes 会拼出
                // in () 的非法 SQL，且「无权 → 空结果」本就是 fail-closed 的正确语义。
                if (normalized.isEmpty() || objectTypes.isEmpty()) {
                    return unifiedSearchEnvelope(Collections.<InfrastructureUnifiedSearchGroupVO>emptyList());
                }
                int clampedLimit = InfrastructureUnifiedSearchService.clampLimit(limit);
                int window = offset + clampedLimit;
                if (window > UNIFIED_SEARCH_MAX_WINDOW) {
                    throw McpException.invalidParams("offset+limit 超出单次可翻页窗口上限 "
                            + UNIFIED_SEARCH_MAX_WINDOW + "（limit 已收敛到 [1,20]）：请缩小 offset 或收窄检索词");
                }
                /*
                 * 2026-11-22 RESOURCE/SOURCE 行级判据接线（补 2026-11-21 波8 R166 B4 在
                 * MCP 面遗留的「一次独立接线」）：判据链与 REST 面
                 * InfrastructureUnifiedSearchQueryService#resolveResourceAuthz 逐件同源——
                 * key 权限串经 {@link #resourceScope}（与 infra_resources.search 同一
                 * AccessScope 构造：viewAllowed 恒真已过门禁、configAllowed 取 key 权限）
                 * 走 allowedCatalogScope(SEARCH, 全类型) → selectAuthorizedSourceKeys
                 * （V7 毫秒级预解析），授权 source_key 集随检索下推：mapper 侧 RESOURCE 行
                 * 按 V19 物化 source_keys 数组求交、SOURCE 行按 object_key IN（行级过滤
                 * 全在 SQL，本层不做后滤）。fail-closed 红线不变：判据不可得（三件套未
                 * 装配/解析异常/无授权位置/授权集为空）时**继续传 null 并从下推白名单移除
                 * 这两类**——mapper 对 null 的语义是两类行整段丢弃，这正是要的形态；
                 * 不许把「判据拿不到」放大成放行（searchableObjectTypes javadoc 记载的
                 * 「开后门」失效模式）。降级语义与 REST 面 QueryService#search 的同位置
                 * 分支同款：只影响 RESOURCE/SOURCE 两组，CONNECTION/CONFIG/PLATFORM_LINK
                 * 照常，不被资源域判据链故障连坐。
                 */
                List<String> authzSourceKeys = resourceActions.resolveResourceAuthz(principal, objectTypes);
                List<String> pushdownTypes = new ArrayList<String>(objectTypes);
                if (authzSourceKeys == null) {
                    // 与 REST 面同款：留在下推列表里只会拼进被 fail-closed 谓词全数丢弃
                    // 的类型，白占 in (...) 名额还误导排障读日志的人。
                    pushdownTypes.remove("RESOURCE");
                    pushdownTypes.remove("SOURCE");
                }
                if (pushdownTypes.isEmpty()) {
                    return unifiedSearchEnvelope(Collections.<InfrastructureUnifiedSearchGroupVO>emptyList());
                }
                List<String> searchEnvironments = McpScopeEnforcer.intersectEnvironments(
                        principal, McpArgumentValidator.strings(args, "environments"));
                List<String> searchNamespaces = McpScopeEnforcer.intersectNamespaces(
                        principal, McpArgumentValidator.strings(args, "namespaces"));
                boolean configRequested = pushdownTypes.contains("CONFIG");
                boolean metaCredentialScope = McpScopeEnforcer.policyOf(principal).getCredentialScope()
                        == io.github.dengmeiluan.infra.mcp.key.McpCredentialScope.META;
                boolean hasConfigSnapshots = services.unifiedSearchQueryService != null
                        && services.unifiedSearchQueryService.hasConfigSnapshotData();
                // META scope must not search referenced_hosts inside SQL CONFIG search_text;
                // route META CONFIG hits through coordinate-only live bridge instead.
                boolean useConfigSnapshotSql = configRequested && hasConfigSnapshots && !metaCredentialScope;
                InfrastructureUnifiedSearchQueryService.ConfigSearchScope configScope = null;
                if (useConfigSnapshotSql) {
                    configScope = services.unifiedSearchQueryService.resolveConfigSearchScope(
                            searchEnvironments, searchNamespaces);
                    if (configScope == null || configScope.namespaceIds().isEmpty()
                            || (configScope.environments() != null
                            && configScope.environments().isEmpty())) {
                        pushdownTypes.remove("CONFIG");
                        configScope = null;
                    }
                }
                // Note: when !useConfigSnapshotSql (live bridge or META scope), namespaceIds
                // is passed as null so the SQL SearchAuthorizationFilter fail-closed predicate
                // drops all SQL CONFIG rows (zero host-probing side-channel or duplicate hits).
                boolean sqlIncludesConfig = useConfigSnapshotSql && pushdownTypes.contains("CONFIG") && configScope != null;
                List<InfrastructureUnifiedSearchDoc> docs = pushdownTypes.isEmpty()
                        ? Collections.<InfrastructureUnifiedSearchDoc>emptyList()
                        : UnifiedSearchQueryPlanner.search(
                                services.unifiedSearchMapper,
                                normalized,
                                InfrastructureUnifiedSearchService.phrasePrefixTokens(normalized),
                                pushdownTypes,
                                window,
                                authzSourceKeys,
                                searchEnvironments,
                                sqlIncludesConfig ? configScope.namespaceIds() : null,
                                sqlIncludesConfig ? configScope.environments() : null);
                // 2026-11-20 口径审计结论：CONNECTION 分区投影（InfraUnifiedSearchDocMaintainer#
                // toConnectionDoc）只落 title/subtitle/environment/productType/healthState 等
                // 目录元信息，结构性不含 endpointSummary/principalSummary/detailFields——
                // credentialScope 在此无需逐行裁剪；往投影加凭据字段的人必须同步在本分支裁。
                List<InfrastructureUnifiedSearchVO> items =
                        unifiedSearchItems(slice(docs, offset, window));
                /*
                 * 2026-11-21 CONFIG 活桥（波7 K9）：CONFIG 不进 doc 表或 META 档禁止主机反查时，
                 * 经 QueryService#searchConfigObjects 仅按配置坐标检索并组进同一信封。
                 */
                if (configRequested && services.unifiedSearchQueryService != null && !useConfigSnapshotSql) {
                    List<String> cfgEnvs = searchEnvironments;
                    List<String> cfgNs = searchNamespaces;
                    List<InfrastructureUnifiedSearchVO> cfgHits = (cfgEnvs == null && cfgNs == null)
                            ? services.unifiedSearchQueryService.searchConfigObjects(
                                    normalized, principal.getPermissions(), offset + clampedLimit)
                            : services.unifiedSearchQueryService.searchConfigObjects(
                                    normalized, principal.getPermissions(), cfgEnvs, cfgNs, offset + clampedLimit);
                    items.addAll(slice(cfgHits, offset, offset + clampedLimit));
                }
                /*
                 * SOURCE 活桥（2026-11-22 与 RESOURCE 判据接线同批）：来源不进 doc 表
                 * （CONFIG 活桥同款 Lead 裁决——来源坐标在源注册表实时存在且行级可见性
                 * 与调用者授权强绑定），经 QueryService#searchSourceObjects 直查注册表。
                 * 刻意调 **public 入口**（searchConfigObjects 同纪律）：它显式收授权集、
                 * 不吃宿主会话，REST 与 MCP 两条入口同一份字节；行级收窄与 /sources
                 * 端点同一道判据（授权集即过滤器），桥内对判据缺席/注册表读失败均
                 * fail-closed 返回空组。桥缺席（QueryService 未装配）时 SOURCE 组静默空
                 * ——与 CONFIG 活桥缺席同语义，doc 侧结果照常。条件用 pushdownTypes
                 * （判据缺席时 SOURCE 已被移除，活桥不会被无判据触达）。offset 同语义
                 * 作用于活桥：取数 offset+clampedLimit 条再切片，前几页连续翻页。
                 */
                if (pushdownTypes.contains("SOURCE") && services.unifiedSearchQueryService != null) {
                    items.addAll(slice(services.unifiedSearchQueryService.searchSourceObjects(
                            normalized, authzSourceKeys, offset + clampedLimit),
                            offset, offset + clampedLimit));
                }
                return unifiedSearchEnvelope(unifiedSearchGroupsOf(items));
            }
            throw McpException.actionUnsupported(tool, action);
    }

    public Object invokeSession(McpPrincipal principal, String action, Map<String, Object> args) {
        final String tool = "infra_session";
            if ("session".equals(action)) {
                Map<String, Object> session = new LinkedHashMap<String, Object>();
                session.put("name", principal.getName());
                session.put("permissions", new ArrayList<String>(principal.getPermissions()));
                session.put("allowWrite", principal.isAllowWrite());
                // P1：标注 key 来源（store=面板签发 / config=宿主 yml bootstrap）。
                // 两者配额语义不同（yml key 不受配额、不可撤销），混成一个数字会让接入方
                // 以为「面板里没有这把 key」；allowedTools 空表示不限制。
                session.put("source", principal.getSource());
                session.put("allowedTools", new ArrayList<String>(principal.getAllowedTools()));
                session.put("keyId", principal.getKeyId());
                // 2026-11-19 P0：补三档配额余量。只回身份不回配额时，模型只能靠
                // 撞 429 才知道额度紧张——那一次失败调用本身就消耗了配额外的重试轮次。
                session.put("quota", quotaView(principal));
                // 2026-11-20 G6：回显凭据口径——受限档下各工具返回的凭据坐标字段是 null，
                // agent 不回显口径就无法区分「无权看」与「没有」；infra_session 是外部接入
                // 自检的入口，口径必须在这里可查。
                session.put("credentialScope", principal.getCredentialScope().wireName());
                // 2026-11-22 波14 W-J1：细粒度口径摘要三键（整数计数，无=0）。只回**计数**
                // 不回清单（清单本体与逐 key 口径走密钥台账 keys-get，session 是自检面不是
                // 管理面）：agent 据此知道「这把 key 还有字段白名单/命名空间圈/覆盖条目在
                // 生效」，再决定要不要找签发人查明细。
                McpCredentialPolicy policy = principal.getCredentialPolicy();
                session.put("fieldAllowlistCount", Integer.valueOf(policy.getFieldAllowlist() == null
                        ? 0 : policy.getFieldAllowlist().size()));
                session.put("namespacesCount", Integer.valueOf(policy.getNamespaces() == null
                        ? 0 : policy.getNamespaces().size()));
                session.put("scopeOverrideCount", Integer.valueOf(policy.getScopeOverrideCount()));
                return session;
            }
            if ("security-audit".equals(action)) {
                requirePermission(principal, McpKeyPermissions.OVERVIEW);
                if (services.securityAuditService == null) {
                    Map<String, Object> unavailable = new LinkedHashMap<String, Object>();
                    unavailable.put("available", Boolean.FALSE);
                    unavailable.put("summary", new LinkedHashMap<String, Object>());
                    unavailable.put("records", Collections.emptyList());
                    unavailable.put("total", Long.valueOf(0L));
                    unavailable.put("pageNum", Integer.valueOf(1));
                    unavailable.put("pageSize", Integer.valueOf(20));
                    return unavailable;
                }
                io.github.dengmeiluan.infra.audit.InfraSecurityAuditFilter filter =
                        new io.github.dengmeiluan.infra.audit.InfraSecurityAuditFilter();
                filter.setChannel(str(args, "channel"));
                filter.setDomain(str(args, "domain"));
                filter.setOutcome(str(args, "outcome"));
                filter.setRiskLevel(str(args, "riskLevel"));
                filter.setEnvironment(str(args, "environment"));
                filter.setActor(str(args, "actor"));
                filter.setKeyword(McpArgumentValidator.keyword(args));
                filter.setGuardOnly(bool(args, "guardOnly", false));
                int pageNum = integer(args, "pageNum", 1);
                if (pageNum < 1) {
                    throw McpException.invalidParams("参数 \"pageNum\" 必须 >= 1，实际收到:" + pageNum);
                }
                Integer explicitLimit = optionalInteger(args, "limit");
                Integer explicitPageSize = optionalInteger(args, "pageSize");
                int effectiveSize = explicitPageSize != null ? explicitPageSize.intValue()
                        : (explicitLimit != null ? explicitLimit.intValue() : 20);
                if (effectiveSize < 1 || effectiveSize > io.github.dengmeiluan.infra.audit.InfraSecurityAuditFilter.MAX_PAGE_SIZE) {
                    throw McpException.invalidParams("参数 \"limit\"/\"pageSize\" 必须在 [1,"
                            + io.github.dengmeiluan.infra.audit.InfraSecurityAuditFilter.MAX_PAGE_SIZE
                            + "]，实际收到:" + effectiveSize);
                }
                filter.setPageNum(pageNum);
                filter.setPageSize(effectiveSize);

                List<io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord> matched =
                        services.securityAuditService.query(filter);
                long total = services.securityAuditService.count(filter);
                io.github.dengmeiluan.infra.audit.InfraSecurityAuditSummary sum =
                        services.securityAuditService.summary(null, null);
                List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>(matched.size());
                for (io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord rec : matched) {
                    rows.add(rec.toMap());
                }
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("available", Boolean.TRUE);
                result.put("summary", sum.toMap(
                        services.securityAuditService.isHmacEnabled(),
                        services.securityAuditService.isDurable(),
                        services.securityAuditService.source(),
                        services.securityAuditService.retentionDays()));
                result.put("records", rows);
                result.put("total", Long.valueOf(total));
                result.put("pageNum", Integer.valueOf(filter.normalizedPageNum()));
                result.put("pageSize", Integer.valueOf(filter.normalizedPageSize()));
                return result;
            }
            throw McpException.actionUnsupported(tool, action);
    }

    public Object invokeAdmin(McpPrincipal principal, String action, Map<String, Object> args) {
        final String tool = "infra_mcp_admin";
            // 2026-11-19 刀3：ADMIN 审计查询（只读）。与 REST /keys/calls 同源同语义——
            // 筛选/越权/分页判定全部复用 McpKeyService#calls（其内部就是 McpCallFilter），
            // 本分支只做角色门 + 参数严格化 + 形状裁剪，绝不复制第二套筛选口径。
            if ("calls".equals(action)) {
                requireAdminRole(principal);
                if (services.keyService == null) {
                    // 与 infra_config_center 的 null 检查同判例：不能把「宿主未装配密钥面」
                    // 报成「工具没实现」——排查方向会跑偏
                    throw McpException.forbidden(
                            "MCP 密钥面未装配（infrastructure.mcp.enabled=true 时自动装配；"
                                    + "自定义 McpToolDispatcher 接入方需传入 McpKeyService）："
                                    + "infra_mcp_admin.calls 不可用");
                }
                String keyId = str(args, "keyId");
                String window = requireChoiceOrNull(args, "window", ADMIN_WINDOW_VALUES);
                String status = requireChoiceOrNull(args, "status", ADMIN_STATUS_VALUES);
                String keyword = McpArgumentValidator.keyword(args);
                Integer minMs = optionalInteger(args, "minMs");
                if (minMs != null && minMs.intValue() < 0) {
                    throw McpException.invalidParams(
                            "参数 \"minMs\" 必须 ≥ 0，实际收到:" + minMs);
                }
                int limit = integer(args, "limit", ADMIN_DEFAULT_LIMIT);
                if (limit < 1 || limit > ADMIN_MAX_LIMIT) {
                    throw McpException.invalidParams("参数 \"limit\" 必须在 [1," + ADMIN_MAX_LIMIT
                            + "]（默认 " + ADMIN_DEFAULT_LIMIT + "，比 REST 面板的 2000 收紧："
                            + "超限直接报错而不是静默收敛，审计导出是典型滥用面）");
                }
                int offset = integer(args, "offset", 0);
                if (offset < 0) {
                    throw McpException.invalidParams("参数 \"offset\" 必须 ≥ 0，实际收到:" + offset);
                }
                Map<String, Object> view;
                try {
                    // Caller 由 key 的权限串推导角色（McpKeyRole.of 是唯一角色来源）：
                    // ADMIN（含 infra:mcp:key:manage-all）走全量账本分支。非 ADMIN 在
                    // requireAdminRole 已被拦，ownCalls（按 owner 收窄）分支到不了——
                    // MCP key 的 name 是 key 名不是 owner 用户名，靠 owner 过滤本来就是
                    // 错语义（那是「登录的人」的概念，不是「持有 key」的概念）。
                    view = services.keyService.calls(new McpKeyService.Caller(
                            principal.getName(), principal.getPermissions()),
                            keyId, Integer.valueOf(limit), Integer.valueOf(offset),
                            keyword, window, status, minMs);
                } catch (McpKeyException ex) {
                    // 密钥面异常（keyId 不存在/越权）是调用方的参数或权限问题，
                    // 翻译成 MCP 错误而不是让它以 -32603 内部错误出账
                    throw ex.getStatus().value() == 404
                            ? McpException.invalidParams(ex.getMessage())
                            : McpException.forbidden(ex.getMessage());
                }
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("records", view.get("calls"));
                // total 用「本页条数」（REST 的 count 同款口径）：存储 SPI 不支持全量计数，
                // 编一个「账本总数」就是说谎；「还有没有更多」由 truncated 表达
                result.put("total", view.get("count"));
                result.put("truncated", view.get("truncated"));
                result.put("limit", Integer.valueOf(limit));
                result.put("offset", Integer.valueOf(offset));
                result.put("source", view.get("source"));
                result.put("durable", view.get("durable"));
                return result;
            }
            if ("call-stats".equals(action)) {
                /*
                 * 2026-11-20：三份聚合（byKey/byTool/byHour）。零新口径——聚合行就是
                 * McpKeyService#calls 返回 view 里已有的三个键（summarizeBy* 的输出），
                 * 筛选/越权/角色门全部复用 calls 同一条链，本分支只做形状裁剪。
                 *
                 * 取数窗口刻意取最宽（ADMIN_STATS_WINDOW，与 REST 面板同一个上限）：
                 * 聚合在服务端按「取回的窗口行」计算，窗口窄（如 calls 默认 20）时
                 * 聚合只是最近 20 条的统计——对「统计」语义是静默说谎。call-stats
                 * 不返回留档行，宽窗口没有 records 的输出量代价。
                 */
                requireAdminRole(principal);
                if (services.keyService == null) {
                    throw McpException.forbidden(
                            "MCP 密钥面未装配（infrastructure.mcp.enabled=true 时自动装配；"
                                    + "自定义 McpToolDispatcher 接入方需传入 McpKeyService）："
                                    + "infra_mcp_admin.call-stats 不可用");
                }
                String keyId = str(args, "keyId");
                String window = requireChoiceOrNull(args, "window", ADMIN_WINDOW_VALUES);
                String status = requireChoiceOrNull(args, "status", ADMIN_STATUS_VALUES);
                String keyword = McpArgumentValidator.keyword(args);
                Integer minMs = optionalInteger(args, "minMs");
                if (minMs != null && minMs.intValue() < 0) {
                    throw McpException.invalidParams(
                            "参数 \"minMs\" 必须 ≥ 0，实际收到:" + minMs);
                }
                Map<String, Object> view;
                try {
                    view = services.keyService.calls(new McpKeyService.Caller(
                            principal.getName(), principal.getPermissions()),
                            keyId, Integer.valueOf(ADMIN_STATS_WINDOW), Integer.valueOf(0),
                            keyword, window, status, minMs);
                } catch (McpKeyException ex) {
                    throw ex.getStatus().value() == 404
                            ? McpException.invalidParams(ex.getMessage())
                            : McpException.forbidden(ex.getMessage());
                }
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("byKey", view.get("byKey"));
                result.put("byTool", view.get("byTool"));
                result.put("byHour", view.get("byHour"));
                // 诚实位：聚合是窗口内口径（byKeyScope=window），覆盖行数与是否截断
                // 必须随聚合一起给出，否则模型会把窗口统计当全量账本。
                result.put("scope", view.get("byKeyScope"));
                result.put("rows", view.get("count"));
                result.put("truncated", view.get("truncated"));
                result.put("source", view.get("source"));
                result.put("durable", view.get("durable"));
                return result;
            }
            /*
             * 2026-11-20：密钥台账的四动作（keys-list / keys-get / keys-rotate / keys-revoke）。
             * 与 REST /api/infrastructure/mcp/keys 同一条 McpKeyService 链（redacted 视图、
             * 越权判定、轮换语义零复制）；门禁与 calls 同一道双保险：ADMIN 角色
             * （requireAdminRole）+ 工具注册 adminOnly 位。rotate/revoke 是**写动作**：
             * 加 requireConfirm，且 rotate 的新明文只随本次响应出现一次（REST 侧
             * no-store 纪律在 MCP 面的对应物是「不落任何中间层」——JSON-RPC 无缓存语义，
             * 这里靠响应形状结构性只出现一次）。
             */
            if ("keys-list".equals(action)) {
                requireAdminRole(principal);
                requireKeyServiceFor(tool, action);
                return adminKeysList(principal, args);
            }
            if ("keys-get".equals(action)) {
                requireAdminRole(principal);
                requireKeyServiceFor(tool, action);
                String keyId = requireKeyId(args);
                McpKeyRecord record = services.keyService.findById(keyId);
                if (record == null) {
                    throw McpException.invalidParams("key id=\"" + keyId + "\" 不存在（已删除或从未签发）");
                }
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("key", record.redacted());
                return result;
            }
            if ("keys-rotate".equals(action)) {
                requireAdminRole(principal);
                requireKeyServiceFor(tool, action);
                requireConfirm(args);
                McpKeyService.Issued issued;
                try {
                    issued = services.keyService.rotate(adminCaller(principal), requireKeyId(args));
                } catch (McpKeyException ex) {
                    throw translateKeyException(ex);
                }
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("secret", issued.getSecret());
                result.put("key", issued.getRecord().redacted());
                return result;
            }
            if ("keys-revoke".equals(action)) {
                requireAdminRole(principal);
                requireKeyServiceFor(tool, action);
                requireConfirm(args);
                McpKeyRecord revoked;
                try {
                    revoked = services.keyService.revoke(adminCaller(principal), requireKeyId(args));
                } catch (McpKeyException ex) {
                    throw translateKeyException(ex);
                }
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("key", revoked.redacted());
                return result;
            }
            throw McpException.actionUnsupported(tool, action);
    }

    // ═══ 2026-11-19 刀3：infra_mcp_admin 的角色门与参数白名单 ═══

    /** 时间窗合法值：与 REST 面板下拉框逐字一致（McpCallFilter 的取值域）。 */
    private static final Set<String> ADMIN_WINDOW_VALUES =
            new LinkedHashSet<String>(Arrays.asList("all", "1h", "24h", "7d"));
    /** 状态合法值：与 McpCallFilter 同源（all 是缺省「不过滤」）。 */
    private static final Set<String> ADMIN_STATUS_VALUES =
            new LinkedHashSet<String>(Arrays.asList("ok", "fail", "all"));
    /** 本页条数默认/上限：比 REST 的 2000 收紧（模型一页消费不了更多）。 */
    private static final int ADMIN_DEFAULT_LIMIT = 20;
    private static final int ADMIN_MAX_LIMIT = 200;
    /**
     * call-stats 的取数窗口：与 REST 面板同一个服务端上限（McpKeyService#calls 内部
     * Math.min(2000, limit) 收敛）。聚合按窗口行计算，窄窗口的「统计」是误导——
     * 这里取最宽，覆盖范围如实用 rows/truncated 标出。
     */
    private static final int ADMIN_STATS_WINDOW = 2000;

    /**
     * 执行层角色门（列表层收窄之外的**第二道**保险）：非 ADMIN 角色 key 调
     * infra_mcp_admin → -32003。
     *
     * <p>为什么列表层已收窄还要再判：白名单可以显式把工具名加进某把 key
     * （normalizeAllowedTools 只校验工具存在，不懂角色）；列表层判定若被宿主自定义
     * 装配绕过（如自定义 visibleTools），这里仍是硬门。「签发的范围 = 执行的边界」
     * 的另一半就是：执行层的判定独立存在，不信任列表层。
     */
    private static void requireAdminRole(McpPrincipal principal) {
        if (McpKeyRole.of(principal == null ? null : principal.getPermissions()) != McpKeyRole.ADMIN) {
            throw McpException.forbidden("infra_mcp_admin 仅对 ADMIN 角色 key 开放"
                    + "（判定口径：权限串含 " + McpKeyPermissions.KEY_MANAGE_ALL
                    + "，McpKeyRole.of 是本仓唯一角色来源）；当前 key 不满足。"
                    + "审计请走 REST 面板 /api/infrastructure/mcp/keys/calls（宿主会话权限门）");
        }
    }

    /** 密钥面未装配时如实报「未装配」而不是「工具没实现」（与 calls/call-stats 同判例）。 */
    private void requireKeyServiceFor(String tool, String action) {
        if (services.keyService == null) {
            throw McpException.forbidden(
                    "MCP 密钥面未装配（infrastructure.mcp.enabled=true 时自动装配；"
                            + "自定义 McpToolDispatcher 接入方需传入 McpKeyService）："
                            + tool + "." + action + " 不可用");
        }
    }

    /** 密钥面 Caller：角色由 key 权限串推导（与 calls 分支同一口径，McpKeyRole.of 唯一来源）。 */
    private static McpKeyService.Caller adminCaller(McpPrincipal principal) {
        return new McpKeyService.Caller(principal.getName(), principal.getPermissions());
    }

    /** 密钥面异常 → MCP 错误：404 参数问题（-32602），其余按权限问题（-32003）。 */
    private static McpException translateKeyException(McpKeyException ex) {
        return ex.getStatus().value() == 404
                ? McpException.invalidParams(ex.getMessage())
                : McpException.forbidden(ex.getMessage());
    }

    /** keys-get / keys-rotate / keys-revoke 的 keyId 必填校验。 */
    private static String requireKeyId(Map<String, Object> args) {
        String keyId = str(args, "keyId");
        if (keyId == null || keyId.isEmpty()) {
            throw McpException.invalidParams("keyId 必填（keys-get / keys-rotate / keys-revoke 都按记录 id 定位）");
        }
        return keyId;
    }

    /**
     * keys-list：分页 redacted 台账 + keyword（name/owner/prefix 三路子串、大小写不敏感）。
     * 台账是内存全量（store SPI 无下推查询），total 是过滤后真值；分页越界返回空页而非报错
     * （与平台链接 list 同判例：翻过头是正常结果）。页大小沿用 calls 的默认 20 / 上限 200。
     */
    private Object adminKeysList(McpPrincipal principal, Map<String, Object> args) {
        String keyword = McpArgumentValidator.keyword(args);
        int pageNum = integer(args, "pageNum", 1);
        if (pageNum < 1) {
            throw McpException.invalidParams("参数 \"pageNum\" 必须 ≥ 1，实际收到:" + pageNum);
        }
        int pageSize = integer(args, "pageSize", ADMIN_DEFAULT_LIMIT);
        if (pageSize < 1 || pageSize > ADMIN_MAX_LIMIT) {
            throw McpException.invalidParams("参数 \"pageSize\" 必须在 [1," + ADMIN_MAX_LIMIT
                    + "]（默认 " + ADMIN_DEFAULT_LIMIT + "，与 calls 同一副默认/上限）");
        }
        List<McpKeyRecord> visible;
        try {
            visible = services.keyService.list(adminCaller(principal));
        } catch (McpKeyException ex) {
            throw translateKeyException(ex);
        }
        List<McpKeyRecord> matched = new ArrayList<McpKeyRecord>();
        String needle = keyword == null || keyword.trim().isEmpty()
                ? null : keyword.trim().toLowerCase(Locale.ROOT);
        for (McpKeyRecord record : visible) {
            if (needle == null || containsIgnoreCase(record.getName(), needle)
                    || containsIgnoreCase(record.getOwner(), needle)
                    || containsIgnoreCase(record.getPrefix(), needle)) {
                matched.add(record);
            }
        }
        long from = (long) (pageNum - 1) * pageSize;
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        if (from < matched.size()) {
            int end = (int) Math.min(from + pageSize, matched.size());
            for (int index = (int) from; index < end; index++) {
                rows.add(matched.get(index).redacted());
            }
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("records", rows);
        result.put("total", Integer.valueOf(matched.size()));
        result.put("pageNum", Integer.valueOf(pageNum));
        result.put("pageSize", Integer.valueOf(pageSize));
        return result;
    }


    private Map<String, Object> quotaView(McpPrincipal principal) {
        Map<String, Object> quota = new LinkedHashMap<String, Object>();
        if (services.keyService == null) {
            quota.put("enforced", Boolean.FALSE);
            quota.put("note", "宿主未装配 MCP 密钥面，配额信息不可用");
            return quota;
        }
        if (!principal.isStoreKey() || principal.getKeyId() == null) {
            quota.put("enforced", Boolean.FALSE);
            quota.put("note", "config（宿主 yml bootstrap）key 不受配额约束");
            return quota;
        }
        McpKeyRecord record = services.keyService.findById(principal.getKeyId());
        if (record == null) {
            quota.put("enforced", Boolean.FALSE);
            quota.put("note", "key 记录不存在（可能刚被删除或轮换）");
            return quota;
        }
        long now = System.currentTimeMillis();
        quota.put("enforced", Boolean.TRUE);
        quota.put("minute", quotaUsage(record.getRequestsPerMinute(), windowUsed(record, now)));
        quota.put("day", quotaUsage(record.getDailyQuota(), record.countToday(now)));
        quota.put("month", quotaUsage(record.getMonthlyQuota(), record.countThisMonth(now)));
        return quota;
    }

    /**
     * 当前 60s 窗口已用。与 McpKeyService#reserveQuota 同一重置判据（窗口过期即视为 0）：
     * 过期窗口里的旧计数直接回显会虚报「已用满」，模型看到 remaining=0 会不必要地节流。
     * 60_000L 与 McpKeyService.WINDOW_MILLIS 同值（那是 private 常量，此处只能复制字面量）。
     */
    private static long windowUsed(McpKeyRecord record, long now) {
        return now - record.getWindowStart() < 60_000L ? record.getWindowCount() : 0L;
    }

    private static Map<String, Object> quotaUsage(long limit, long used) {
        Map<String, Object> usage = new LinkedHashMap<String, Object>();
        usage.put("limit", Long.valueOf(limit));
        usage.put("used", Long.valueOf(used));
        usage.put("remaining", Long.valueOf(Math.max(0L, limit - used)));
        return usage;
    }

    private static boolean containsIgnoreCase(String value, String loweredNeedle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(loweredNeedle);
    }

}

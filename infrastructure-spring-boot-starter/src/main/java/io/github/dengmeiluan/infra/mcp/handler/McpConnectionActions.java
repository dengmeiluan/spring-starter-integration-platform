package io.github.dengmeiluan.infra.mcp.handler;

import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpListCursor;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpProductionGuard;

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

import io.github.dengmeiluan.infra.mcp.McpToolInvoker;

import static io.github.dengmeiluan.infra.mcp.action.McpActionArguments.integer;
import static io.github.dengmeiluan.infra.mcp.McpToolInvoker.RESOURCE_VIEW;

/**
 * Connection catalog actions. Authorization-sensitive transformations and service operations remain
 * grouped here so the compatibility dispatcher only selects the owning domain.
 */
public final class McpConnectionActions {
    private final McpToolInvoker invoker;
    private final InfrastructureConnectionService connectionService;

    public McpConnectionActions(McpToolInvoker invoker, InfrastructureConnectionService connectionService) {
        this.invoker = invoker;
        this.connectionService = connectionService;
    }

    public Object handle(McpPrincipal principal, String action, Map<String, Object> args) {
        final String tool = "infra_connections";

            if ("list".equals(action)) {
                invoker.requirePermission(principal, McpToolInvoker.CONNECTION_VIEW);
                // 2026-11-19 刀1：响应从裸 VO 升级为 VO + nextCursor 的信封 Map
                //（漂移抗性见 McpListCursor 类注释；refresh 刻意不包——它是重写动作，
                // 刷完的数据从头翻才有意义，游标续页反而误导）。
                // 2026-11-20：信封内逐行按调用方 key 的 credentialScope 裁剪凭据坐标
                //（四档见 McpCredentialScope）——裁的是「凭据坐标」，目录可见性不动。
                // v3.3：域异常翻译出可行动错误（此前落 handler 兜底只剩 INTERNAL_ERROR）。
                return invoker.translateCatalogException(null, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return invoker.connectionsListResult(principal, args);
                    }
                });
            }
            /*
             * 实例视图（2026-11-25，只读）：与 infra_connections.list 同一份快照，按
             * (productType, instanceId) 去重成物理实例，行内带该实例下全部配置条目。
             * per-key 命名空间/环境作用域走**下推**（实例组数与条目数都是作用域内口径）；
             * 每行仍过 credentialPolicy.applyTo（带本动作字面量上下文）——凭据坐标不因
             * 换个视图就放宽。未标注 instanceId 的行各自成组并标 unassigned（不造假实例）。
             */
            if ("instances".equals(action)) {
                invoker.requirePermission(principal, McpToolInvoker.CONNECTION_VIEW);
                io.github.dengmeiluan.infra.dto.InfrastructureConnectionInstanceQuery iq =
                        new io.github.dengmeiluan.infra.dto.InfrastructureConnectionInstanceQuery();
                String ikw = invoker.str(args, "keyword");
                if (ikw != null) {
                    iq.setKeyword(ikw);
                }
                // 上限必须在「显式传值」时也生效：pageSize 500 直接下传会被 service 按 200
                // 钳，调用方看到 pageSize=500 却只回 200 条——同一类静默偏差。
                iq.setPageNum(integer(args, "pageNum", 1));
                iq.setPageSize(Math.min(integer(args, "pageSize", 100), 100));
                iq.setEnvironments(invoker.strings(args, "environments"));
                iq.setProductTypes(invoker.strings(args, "productTypes"));
                java.util.Set<String> allowNs = principal.getCredentialPolicy().getNamespaces();
                java.util.Set<String> allowEnv = principal.getCredentialPolicy().getEnvironments();
                io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceListVO result =
                        connectionService.listInstances(iq,
                                allowNs == null ? null : new ArrayList<String>(allowNs),
                                allowEnv == null ? null : new ArrayList<String>(allowEnv));
                if (result != null && result.getInstances() != null) {
                    McpCredentialPolicy policy = principal.getCredentialPolicy();
                    java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceVO> scopedInstances =
                            new ArrayList<io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceVO>();
                    for (io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceVO group : result.getInstances()) {
                        java.util.List<InfrastructureConnectionVO> scopedRows = new ArrayList<InfrastructureConnectionVO>();
                        if (group.getRecords() != null) {
                            for (InfrastructureConnectionVO row : group.getRecords()) {
                                scopedRows.add(policy.applyTo(
                                        row, "infra_connections", "instances"));
                            }
                        }
                        String safeEndpointSummary = invoker.redactInstanceEndpointSummary(
                                policy, group, "infra_connections", "instances");
                        scopedInstances.add(io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceVO.builder()
                                .instanceKey(group.getInstanceKey())
                                .instanceId(group.getInstanceId())
                                .productType(group.getProductType())
                                .instanceName(group.getInstanceName())
                                .endpointSummary(safeEndpointSummary)
                                .environments(group.getEnvironments())
                                .connectionCount(group.getConnectionCount())
                                .healthyCount(group.getHealthyCount())
                                .unassigned(group.isUnassigned())
                                .records(scopedRows)
                                .build());
                    }
                    java.util.Map<String, Object> payload = new java.util.LinkedHashMap<String, Object>();
                    payload.put("instances", scopedInstances);
                    payload.put("total", result.getTotal());
                    payload.put("totalConnections", result.getTotalConnections());
                    payload.put("snapshotVersion", result.getSnapshotVersion());
                    payload.put("fromCache", result.isFromCache());
                    payload.put("cacheExpiresAt", result.getCacheExpiresAt());
                    payload.put("warnings", result.getWarnings());
                    payload.put("credentialScope", principal.getCredentialScope().wireName());
                    return payload;
                }
                return result;
            }
            /*
             * 单连接只读校验（2026-11-25）：连接 + 读元数据，不写任何中间件，结论回写
             * 记录表与投影（与页面「校验」同源）。**生产/未知环境 fail-closed**：用户口径
             * 「验证只能拿测试环境连接」，未知环境名按生产处理（与生产写护栏同判例）。
             */
            if ("verify".equals(action)) {
                invoker.requirePermission(principal, McpToolInvoker.CONNECTION_VIEW);
                invoker.requirePermission(principal, McpToolInvoker.CONNECTION_CONFIG);
                if (invoker.getConnectionCoordinator() == null) {
                    throw McpException.invalidParams("VERIFY_NOT_AVAILABLE：宿主未装配连接校验能力");
                }
                String connectionId = invoker.str(args, "connectionId");
                if (connectionId == null || connectionId.trim().isEmpty()) {
                    throw McpException.invalidParams("参数 \"connectionId\" 必填（来自 list/get 回执）");
                }
                InfrastructureConnectionListVO page = invoker.findConnectionPage(principal, connectionId);
                InfrastructureConnectionVO row = null;
                for (InfrastructureConnectionVO record : page.getRecords()) {
                    if (connectionId.equals(record.getConnectionId())) {
                        row = record;
                        break;
                    }
                }
                if (row == null) {
                    throw McpException.invalidParams("connectionId 不存在");
                }
                if (McpProductionGuard.isProduction(row.getEnvironment())) {
                    throw McpException.invalidParams(
                            "生产连接不执行连通性校验（环境=" + row.getEnvironment()
                                    + "）：验证只允许测试域连接。生产可达性请用只读目录信息判断");
                }
                io.github.dengmeiluan.infra.core.ConnectionVerificationResult result;
                try {
                    result = invoker.getConnectionCoordinator().verifySingle(
                            "mcp-" + connectionId, connectionId, page.getSnapshotVersion());
                } catch (io.github.dengmeiluan.infra.common.BizException biz) {
                    throw McpException.invalidParams("VERIFY_REJECTED: " + biz.getMessage());
                }
                java.util.Map<String, Object> payload = new java.util.LinkedHashMap<String, Object>();
                payload.put("connectionId", connectionId);
                payload.put("environment", row.getEnvironment());
                payload.put("connectivityStatus", result.getConnectivityStatus());
                payload.put("reasonCode", result.getReasonCode());
                payload.put("message", result.getMessage());
                payload.put("latencyMs", Long.valueOf(result.getLatencyMs()));
                payload.put("verifiedAt", result.getVerifiedAt());
                String status = result.getConnectivityStatus() == null
                        ? "" : result.getConnectivityStatus().trim().toUpperCase(java.util.Locale.ROOT);
                payload.put("reachable",
                        "AVAILABLE".equals(status) || "REACHABLE".equals(status) ? Boolean.TRUE
                                : ("UNREACHABLE".equals(status) || "FAILED".equals(status)
                                        || "BLOCKED".equals(status) ? Boolean.FALSE : null));
                payload.put("note", "只读校验：仅连接并读取元数据，不写任何中间件；结论已回写目录");
                return payload;
            }
            /*
             * 连接→资源/配置反查（2026-11-25，只读）：回答「这条连接到底生成了哪些资源、
             * 由哪份配置定义」——用户要的「逐连接核对资源是否正常生成」就靠它。
             * 两个反查各有一处「不可得」语义，绝不能折成 0 条：
             *   - key 没有资源读权限 → resourceAccessible=false（看不见 ≠ 没有）
             *   - 查询异常 → resources/configs 为 null 且对应 *Available=false
             */
            if ("related".equals(action)) {
                invoker.requirePermission(principal, McpToolInvoker.CONNECTION_VIEW);
                String connectionId = invoker.str(args, "connectionId");
                if (connectionId == null || connectionId.trim().isEmpty()) {
                    throw McpException.invalidParams("参数 \"connectionId\" 必填（来自 list/get 回执）");
                }
                // P0 作用域前置校验：受限 key 在触达反查服务前必须先确认该连接处于可见域内
                if (principal.getCredentialPolicy().hasConnectionScopeRestriction()) {
                    invoker.findConnectionRow(principal, connectionId);
                }
                int limit = Math.min(Math.max(integer(args, "limit", 200), 1), 500);
                java.util.Map<String, Object> payload = new java.util.LinkedHashMap<String, Object>();
                payload.put("connectionId", connectionId);
                boolean maySeeResources = principal.hasPermission(RESOURCE_VIEW);
                payload.put("resourceAccessible", Boolean.valueOf(maySeeResources));
                java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO> relatedResources = null;
                java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedConfigVO> relatedConfigs = null;
                int resourceTotal = -1;
                boolean resourcesTruncated = false;
                if (invoker.getRelationService() == null) {
                    payload.put("relationAvailable", Boolean.FALSE);
                    payload.put("note", "连接→资源反查未装配（宿主未提供 invoker.getRelationService()）：不是「没有资源」");
                } else {
                    try {
                        if (maySeeResources) {
                            // 优先走 SQL LIMIT 下推分页（避免单库数万资源 OOM）；未 stub 分页方法时回落列表。
                            io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourcesVO pageVo =
                                    invoker.getRelationService().relatedResourcesPage(connectionId, limit, true);
                            if (pageVo != null) {
                                relatedResources = pageVo.getRows();
                                resourceTotal = pageVo.getTotal();
                                resourcesTruncated = pageVo.isTruncated();
                            }
                        }
                        relatedConfigs = invoker.getRelationService().relatedConfigs(connectionId);
                        payload.put("relationAvailable", Boolean.TRUE);
                    } catch (io.github.dengmeiluan.infra.common.BizException biz) {
                        if (io.github.dengmeiluan.infra.core.InfrastructureConnectionServiceImpl
                                .isStoreFailure(biz)) {
                            throw McpException.internal("DATA_STORE_UNAVAILABLE "
                                    + "连接反查依赖的快照存储暂不可用（超时/中断），"
                                    + "本次未执行；请按 data.reasonCode 的节奏重试同一请求");
                        }
                        throw McpException.invalidParams("connectionId 不存在或已过期：" + connectionId);
                    }
                }
                java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO> page =
                        relatedResources == null ? null
                                : (relatedResources.size() > limit
                                        ? new ArrayList<io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO>(
                                                relatedResources.subList(0, limit))
                                        : relatedResources);
                payload.put("resources", page);
                payload.put("configs", relatedConfigs);
                payload.put("resourceCount", Integer.valueOf(page == null ? -1 : page.size()));
                payload.put("resourcesTotal", Integer.valueOf(resourceTotal));
                payload.put("resourcesTruncated", Boolean.valueOf(resourcesTruncated));
                payload.put("limit", Integer.valueOf(limit));
                payload.put("configCount", Integer.valueOf(relatedConfigs == null ? -1 : relatedConfigs.size()));
                InfrastructureConnectionVO row = invoker.findConnectionRow(principal, connectionId);
                String connectivity = row.getConnectivityStatus();
                boolean verified = row.getLastVerifiedAt() != null;
                Boolean reachable = invoker.reachableOf(row);
                payload.put("connectivityStatus", connectivity);
                payload.put("lastVerifiedAt", row.getLastVerifiedAt());
                payload.put("healthState", row.getHealthState());
                payload.put("reachable", reachable);
                payload.put("reachabilityNote", verified
                        ? "reachable 来自最近一次连通校验（lastVerifiedAt）"
                        : "从未执行连通性校验：connectivityStatus=NOT_VERIFIED、reachable=null；"
                                + "healthState 是目录健康（解析/凭据/证明派生），不代表连接可达");
                payload.put("resourcesComplete", Boolean.valueOf(relatedResources != null && !resourcesTruncated));
                payload.put("configsComplete", Boolean.valueOf(relatedConfigs != null));
                return payload;
            }
            /*
             * 连接×资源清册（2026-11-25，只读）：一次调用回答「每条连接生成了多少资源、
             * 目录健康与最近校验如何」，取代逐条 related 的 N 次往返。计数走物化表
             * 按页批量取（一次 in(...)），行数与汇总都有界。
             */
            if ("census".equals(action)) {
                invoker.requirePermission(principal, McpToolInvoker.CONNECTION_VIEW);
                return invoker.connectionCensusCached(principal, args);
            }
            if ("refresh".equals(action)) {
                invoker.requireWrite(principal);
                invoker.requirePermission(principal, McpToolInvoker.CONNECTION_VIEW);
                invoker.requirePermission(principal, McpToolInvoker.CONNECTION_REFRESH);
                invoker.requireConfirm(args);
                InfrastructureConnectionQuery query = invoker.connectionQuery(args);
                // per-key ns 作用域（同 list 的下推判例：进 query 不后滤）。
                invoker.applyConnectionNamespaceScope(principal, query);
                // 生产写禁令（硬不变量）：environments 为空=全环境含生产，一律拒绝。
                McpProductionGuard.requireNonProductionConnectionRefresh(query);
                // refresh 返回的目录行与 list 同源：受限 key 刷完看到的行必须同款裁剪，
                // 否则「刷新」就是绕过 list 口径的后门。2026-11-22 波11 R192：带本分支
                // 字面量上下文（infra_connections/refresh）——scopeOverride 的 tool/action
                // 键据此命中（如只对 refresh 收窄、或 refresh 走基线而 get 收窄）。
                Object refreshed = invoker.trimmedRefreshResult(principal, connectionService.refresh(query),
                        "infra_connections", "refresh");
                invoker.invalidateCensusCache();
                return refreshed;
            }
            /*
             * 2026-11-20：单连接单查（只读）。与资源面 infra://connections/{connectionId}
             * 同一条「先搜后精确匹配」链（service 没有按 id 取单条的方法；keyword 检索
             * 一页 100 条再逐行比对 connectionId——命中不了就是不存在，绝不猜，猜错会把
             * A 连接的详情当 B 返回）。行必须过 McpCredentialScope.applyTo 同款裁剪：
             * 单查若绕过口径，它就是 list 之外的后门（生产红线）。回包带 credentialScope
             * 回显——受限档行内的 null 是「本 key 无权看」，不是「该连接没有」。
             */
            if ("get".equals(action)) {
                invoker.requirePermission(principal, McpToolInvoker.CONNECTION_VIEW);
                String connectionId = invoker.str(args, "connectionId");
                if (connectionId == null || connectionId.isEmpty()) {
                    throw McpException.invalidParams("connectionId 必填");
                }
                return invoker.connectionGetResult(principal, connectionId);
            }
            /*
             * 2026-11-20：单连接校验历史（只读）。与 REST GET /{connectionId}/verification-history
             * 同一条链（service 直通），权限同 list 分支的 McpToolInvoker.CONNECTION_VIEW。VO 的 status
             * 语义（AVAILABLE/NOT_CONFIGURED/…）由服务层如实给出，MCP 层不翻译——
             * 「留档面不可用」与「没校验过」是两个事实，翻译就丢信息。
             */
            if ("verification-history".equals(action)) {
                invoker.requirePermission(principal, McpToolInvoker.CONNECTION_VIEW);
                String connectionId = invoker.str(args, "connectionId");
                if (connectionId == null || connectionId.isEmpty()) {
                    throw McpException.invalidParams("connectionId 必填");
                }
                if (principal.getCredentialPolicy().hasConnectionScopeRestriction()) {
                    invoker.findConnectionRow(principal, connectionId);
                }
                return connectionService.verificationHistory(connectionId);
            }
            /*
             * 2026-11-21 波9 W-J2：Redis 单 key 探活（只读）。与 REST POST
             * /connections/{connectionId}/redis-key/probe 同一条链（service 直通），
             * 权限同 list 的 McpToolInvoker.CONNECTION_VIEW。EXISTS/TYPE/TTL 三个 O(1) 只读命令，
             * 不发 KEYS/SCAN 等枚举命令（service 侧安全守卫钉住）；测试环境限定
             * （dev/qa/uat）也在 service 侧承担——prod 连接如实返回 outcome=
             * POLICY_BLOCKED，MCP 层不绕过也不重复第二套判定。
             */
            /*
             * 2026-11-27 云 OpenAPI 只读兜底（infra_connections.cloud-api）：
             * 控制台不可达时用厂商 OpenAPI 拿实例/Topic/消费组/队列元数据。
             * 只读动作族：operation ∈ availability|instances|topics|consumer-groups|queues|virtual-hosts|consumers
             * |deployments|jobs|deployment-detail|job-detail（后四个为 Ververica/Flink）；
             * 凭据按 environment 取域（prod/prd → prod，其余 test），未配置结构化 available:false。
             * 无任何写路径，也不吃 allow-write/confirm（与 redis-key-probe 同判例）。
             */
            if ("cloud-api".equals(action)) {
                invoker.requirePermission(principal, McpToolInvoker.CONNECTION_VIEW);
                if (invoker.getCloudMetadataService() == null) {
                    throw McpException.forbidden(
                            "云 OpenAPI 兜底服务未装配：infrastructure.enabled=false 时不装配"
                                    + "（InfrastructureCloudMetadataService），该动作不可用");
                }
                String operation = invoker.str(args, "operation");
                if ("availability".equalsIgnoreCase(operation)) {
                    return invoker.getCloudMetadataService().availability();
                }
                try {
                    return invoker.getCloudMetadataService().query(
                            invoker.str(args, "provider"), invoker.str(args, "product"), operation, args);
                } catch (IllegalArgumentException e) {
                    throw McpException.invalidParams(e.getMessage());
                }
            }
            if ("redis-key-probe".equals(action)) {
                invoker.requirePermission(principal, McpToolInvoker.CONNECTION_VIEW);
                if (invoker.getRedisKeyProbeService() == null) {
                    throw McpException.forbidden(
                            "Redis 单 key 探活未装配：infrastructure.enabled=false 时核心组件"
                                    + "（InfrastructureRedisKeyProbeService）不装配，该动作不可用；"
                                    + "如需使用请开启基础设施核心装配");
                }
                final String key = invoker.requireText(args, "key");
                String connectionId = invoker.str(args, "connectionId");
                if (connectionId != null && !connectionId.trim().isEmpty()) {
                    connectionId = connectionId.trim();
                    // P0 作用域硬校验：先过可见域判定，再触达探活服务，绝不探查圈外连接
                    if (principal.getCredentialPolicy().hasConnectionScopeRestriction()) {
                        invoker.findConnectionRow(principal, connectionId);
                    } else {
                        InfrastructureConnectionVO direct = connectionService.findById(connectionId);
                        if (direct != null && !principal.getCredentialPolicy().connectionVisible(direct)) {
                            throw McpException.invalidParams("connectionId=\"" + connectionId
                                    + "\" 不存在（已下线、尚未发现，或 connectionId 拼写有误）；"
                                    + "可先用 infra_connections.list 按 keyword 检索拿到正确的 connectionId");
                        }
                    }
                    return invoker.getRedisKeyProbeService().probe(connectionId, key).toVO();
                }
                // 便捷查找：省略 connectionId 时允许按可选 (environment, keyword) 在可见 REDIS 连接中定位
                String env = invoker.str(args, "environment");
                String keyword = invoker.str(args, "keyword");
                if ((env == null || env.trim().isEmpty()) && (keyword == null || keyword.trim().isEmpty())) {
                    throw McpException.invalidParams(
                            "connectionId 必填（或提供 environment/keyword 定位可见 Redis 连接）");
                }
                return invoker.probeRedisByLookup(principal, key, env, keyword);
            }
            /*
             * 2026-11-24 + P0 生产导出安全加固：DBX 一键导入配置（只读）。
             * 生产行放行必须同时满足：
             *   1. superAdmin 权限（infra:connection:export-production）；
             *   2. ProductionExportGuard 已装配且 enabled=true；
             *   3. 具备 clientIp 时必须命中 allowedCidrs（allowMcpProductionExport 无有效 IP 一律 fail-closed）；
             *   4. OAuth 一次性 exportToken 或 allowMcpProductionExport=true；
             *   5. 可选 encryptForKeyId 用授权机器 RSA 公钥做 RSA-OAEP-256 + AES-256-GCM 混合加密；
             *   6. 生产导出尝试（成败均）落 InfrastructureAuditLogger 审计。
             */
            if ("dbx-config".equals(action)) {
                invoker.requirePermission(principal, McpToolInvoker.CONNECTION_VIEW);
                return invoker.invokeDbxConfig(principal, tool, action, args);
            }
            if ("connection-impact".equals(action)) {
                invoker.requirePermission(principal, McpToolInvoker.CONNECTION_VIEW);
                return invoker.invokeConnectionImpact(principal, args);
            }
            throw McpException.actionUnsupported(tool, action);
        
    }
}

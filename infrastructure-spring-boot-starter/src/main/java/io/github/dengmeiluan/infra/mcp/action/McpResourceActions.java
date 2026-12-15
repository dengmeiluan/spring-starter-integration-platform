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

/** Resource catalog search, detail panels, definitions, probes & write refresh actions. */
public final class McpResourceActions {

    private static final Pattern SOURCE_KEY_SHAPE = Pattern.compile("^[0-9a-f]{64}$");

    private final McpActionServices services;
    private final McpTopicAndConsumerInspectActions topicActions;
    private final McpTableAndIndexInspectActions tableActions;

    public McpResourceActions(McpActionServices services, McpConnectionSupportActions connectionSupport) {
        this.services = services;
        this.topicActions = new McpTopicAndConsumerInspectActions(services, this, connectionSupport);
        this.tableActions = new McpTableAndIndexInspectActions(services, this, this.topicActions);
    }

    public McpTopicAndConsumerInspectActions topicActions() {
        return topicActions;
    }

    public McpTableAndIndexInspectActions tableActions() {
        return tableActions;
    }

    public Object invoke(final McpPrincipal principal, String action, final Map<String, Object> args) {
        final String tool = "infra_resources";
            if ("search".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                // 2026-11-19 刀1：同 connections.list，PageResult + nextCursor 信封。
                // v3.3：域异常必须翻成可行动错误——此前未捕获会落到 handler 的
                // catch(RuntimeException)，agent 只看到无信息的 INTERNAL_ERROR。
                return translateCatalogException(null, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return resourcesSearchCached(principal, args);
                    }
                });
            }
            if ("refresh-single".equals(action)) {
                requireWrite(principal);
                requirePermission(principal, RESOURCE_CONFIG);
                requireConfirm(args);
                String resourceKey = str(args, "resourceKey");
                if (resourceKey == null || resourceKey.isEmpty()) {
                    throw McpException.invalidParams("resourceKey 必填");
                }
                // 生产写禁令：以资源实际位置判定（不信调用方自报环境），查不到也拒绝。
                McpProductionGuard.requireNonProductionResourceRefresh(
                        services.resourceLocatorService, resourceKey, resourceScope(principal));
                /*
                 * 2026-11-21 判例：结构化返回一律对象——回执字符串包 {message}。
                 * zcode 官方 SDK 严格校验「声明 outputSchema 的工具，tools/call 必须
                 * 带 structuredContent」（真机 E2E 断连），裸字符串挂不出对象本体；
                 * {message} 对 agent 也更可解析（不用猜 text 是回执还是错误文案）。
                 */
                Map<String, Object> receipt = new LinkedHashMap<String, Object>();
                receipt.put("message", services.resourceLocatorService.refreshSingleResource(
                        resourceKey, resourceScope(principal)));
                services.cache.invalidateAll();
                return receipt;
            }
            /*
             * 陈旧来源定向刷新（2026-11-25，2.0.159）。回答「哪些连接/来源的元数据旧了、
             * 只刷那些、别全量重扫」：按扫描状态判新旧（无状态行 = 从未扫描也算旧），
             * 最旧优先限量重扫，退避中的失败源跳过。dryRun=true 只给计划不扫中间件。
             *
             * 生产写禁令（硬不变量）：environments 只允许 dev/qa/uat——prod 或未知环境
             * 在 MCP 层先拒（-32003，报文点明允许集），scheduler 侧再兜一道；生产元数据
             * 由只读观测节奏负责，绝不从这里触发任何生产数据面动作。
             */
            if ("refresh-stale".equals(action)) {
                boolean dryRun = bool(args, "dryRun", false);
                if (dryRun) {
                    requirePermission(principal, RESOURCE_VIEW);
                    requirePermission(principal, RESOURCE_CONFIG);
                } else {
                    requireWrite(principal);
                    requirePermission(principal, RESOURCE_CONFIG);
                    requireConfirm(args);
                }
                Set<String> environments = new LinkedHashSet<String>(strings(args, "environments"));
                if (environments.isEmpty()) {
                    throw McpException.forbidden(
                            "infra_resources.refresh-stale 必须显式提供非空 environments，拒绝默认展开到全环境");
                }
                for (String environment : environments) {
                    if (!io.github.dengmeiluan.infra.core.EnvironmentDomains
                            .isTestEnvironment(environment)) {
                        throw McpException.forbidden("生产写禁令：refresh-stale 只接受 dev/qa/uat，"
                                + "收到 environment=\"" + environment + "\"。生产元数据由只读观测"
                                + "节奏负责，本动作不会对生产数据面发起任何操作。");
                    }
                }
                if (services.scanScheduler == null) {
                    throw new McpException(-32003, "扫描调度器未装配（refresh-stale 不可用）："
                            + "这是宿主装配问题，不是「没有陈旧来源」；请宿主确认 resource-catalog"
                            + " 已启用并重启。");
                }
                final Set<String> onlySourceKeys =
                        new LinkedHashSet<String>(strings(args, "sourceIds"));
                final int olderThanSeconds = integer(args, "olderThanSeconds", 1800);
                final int maxSources = integer(args, "maxSources", 5);
                final boolean planOnly = dryRun;
                try {
                    Object refreshed = services.scanScheduler.refreshStaleSources(
                            environments,
                            olderThanSeconds, maxSources,
                            onlySourceKeys.isEmpty() ? null : onlySourceKeys, planOnly);
                    if (!planOnly) {
                        services.cache.invalidateAll();
                    }
                    return refreshed;
                } catch (InfrastructureCatalogException ex) {
                    throw catalogToRpc(ex, null);
                }
            }
            /*
             * 2026-11-20：来源声明（只读）。与 REST GET /resource-locator/sources 同一条链
             * （service 直通 + 同款 accessScope 派生）；sourceId 是 MCP 侧补的精确过滤
             * （REST 面无此参数）——来源表是小表，内存过滤即可，与 platform_links.list
             * 的 keyword 内存过滤同判例。无命中返回空数组而非报错（「没有这个来源」
             * 是正常结果不是错误）。
             */
            if ("sources".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                /*
                 * 2026-11-21 判例：清单类返回包 {items,count}（结构化返回一律对象）。
                 * service 返回 null（数据面缺席的旧透传语义）在信封层归一为空列表：
                 * structuredContent 必须对得上自身 outputSchema（items 声明为 array，
                 * 不容 null）；REST /resource-locator/sources 不走这条链，形状未动。
                 */
                return listEnvelope(resourceSources(args, resourceScope(principal)));
            }
            /*
             * 2026-11-28：刷新策略只读快照（与 REST /resource-locator/sources 的 refreshPolicy
             * 同一组件）。AI 调用方同样会问「为什么 QUEUE/连接 没更新」——答案在配置
             * （stale-refresh 默认关），MCP 必须能答，不能只让 REST 有。
             */
            if ("refresh-policy".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                if (services.refreshPolicyView == null) {
                    Map<String, Object> unknown = new LinkedHashMap<String, Object>();
                    unknown.put("known", Boolean.FALSE);
                    return unknown;
                }
                return services.refreshPolicyView.snapshot();
            }
            /*
             * 2026-11-20：单资源单查（只读）。与资源面 infra://resources/{resourceKey} 同一条
             * service.detail 链（access scope 由 key 权限派生，与 refresh-single 同款派生），
             * 返回 detail VO 本体（resource 分组行 + locations 所在位置 + 结构变体/扫描态）。
             * 查不到（detail/resource 为 null）按 keys-get 判例报 -32602：参数指向的对象
             * 不存在是参数问题。资源面同款 null 判定（resourceDetail 的 -32002 分支）。
             */
            if ("get".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                String resourceKey = str(args, "resourceKey");
                if (resourceKey == null || resourceKey.isEmpty()) {
                    throw McpException.invalidParams("resourceKey 必填");
                }
                // 2026-11-24：service 对「查无此键」是**抛域异常**而不是返回 null——此前
                // 这里直通调用，RESOURCE_NOT_FOUND 落到 handler 兜底成 -32603 BIZ_ERROR，
                // 与工具描述（-32602）和面板族五个动作的口径不一致（真实宿主实测）。
                // 接同一翻译层：404→-32602，403→-32003，底座未就绪→-32603 带可行动文案。
                InfrastructureResourceDetailVO detail = (InfrastructureResourceDetailVO)
                        translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                            @Override
                            public Object get() {
                                return resourceDetail(principal, resourceKey, str(args, "environment"));
                            }
                        });
                if (detail == null || detail.getResource() == null) {
                    throw McpException.invalidParams("resourceKey=\"" + resourceKey
                            + "\" 不存在（已删除、尚未扫描，或 resourceKey 拼写有误）；"
                            + "可先用 infra_resources.search 按 keyword 检索拿到正确的 resourceKey");
                }
                return detail;
            }
            /*
             * 2026-11-27：`hosting` 专门回答「这个资源在哪个实例」。
             * 目录里的 TABLE/TOPIC 常从 Nacos 配置文本里识别，locations 只记配置实例（mse-*），
             * 直接读 locations[0] 会答成「在 qa2-config-nacos」——这是错答案。本动作把位置
             * 分成 direct（真实直连实例）与 configDerived（配置文本派生）两类，并给 verdict/hint：
             * DIRECT = 可直接在该实例查；CONFIG_ONLY = 仅配置文本识别，尚未在任何直连实例入库。
             */
            if ("hosting".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                String resourceKey = requireResourceKeyArg(args);
                InfrastructureResourceDetailVO detail = (InfrastructureResourceDetailVO)
                        translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                            @Override
                            public Object get() {
                                return resourceDetail(principal, resourceKey, str(args, "environment"));
                            }
                        });
                if (detail == null || detail.getResource() == null) {
                    throw McpException.invalidParams("resourceKey=\"" + resourceKey
                            + "\" 不存在（已删除、尚未扫描，或 resourceKey 拼写有误）");
                }
                return hostingView(resourceKey,
                        detail.getResource().getResourceType() == null
                                ? "" : detail.getResource().getResourceType().name(),
                        detail.getResource().getLogicalResourceName(),
                        detail.getLocations(), detail.getRelatedConnections());
            }
            /*
             * 2026-11-21：资源详情面板族五个只读 action（REST /resource-locator/{resourceKey}/
             * 下的 table-metadata / topic-config / consumer-group-detail / index-mapping /
             * detail-panels 此前零 MCP 暴露——agent 查不到「这张表什么结构」「这个 topic
             * 什么配置」）。复用同一条 service 链与同款 resourceScope 派生（与 get 分支
             * 同判例），权限同 search/get 的 RESOURCE_VIEW。服务层按资源类型前置校验
             * （table-metadata→TABLE、topic-config→TOPIC、consumer-group-detail→
             * CONSUMER_GROUP、index-mapping→INDEX、detail-panels→面板注册表 supports），
             * 域异常经 translateCatalogException 按 REST 的 400/403/404 语义就近翻译。
             */
            if ("table-metadata".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                String resourceKey = requireResourceKeyArg(args);
                String rawVariant = str(args, "structureVariantId");
                final String variant = (rawVariant == null || rawVariant.trim().isEmpty())
                        ? null : rawVariant.trim();
                final String key = resourceKey;
                final String environment = str(args, "environment");
                return translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return services.resourceLocatorService.tableMetadata(
                                key, variant, environment, resourceScope(principal));
                    }
                });
            }
            if ("table-inspect".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return tableActions.invokeTableInspect(principal, args);
            }
            if ("topic-health".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return topicActions.invokeTopicHealth(principal, args);
            }
            if ("consumer-group-inspect".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return topicActions.invokeConsumerGroupInspect(principal, args);
            }
            if ("table-schema-diff".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return tableActions.invokeTableSchemaDiff(principal, args);
            }
            if ("database-inspect".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return tableActions.invokeDatabaseInspect(principal, args);
            }
            if ("index-inspect".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return tableActions.invokeIndexInspect(principal, args);
            }
            if ("topic-config".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                final String resourceKey = requireResourceKeyArg(args);
                return translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        // 2026-11-27：定义端点同样真实读中间件（Kafka describe）——纳入
                        // 15s 复用，把「超 2s 转异步」的常态调用拉回同步。
                        return definitionCached(principal, "TOPIC_CONFIG", resourceKey,
                                new java.util.function.Supplier<Object>() {
                                    @Override
                                    public Object get() {
                                        return services.resourceLocatorService.topicConfigs(
                                                resourceKey, resourceScope(principal));
                                    }
                                });
                    }
                });
            }
            if ("consumer-group-detail".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                final String resourceKey = requireResourceKeyArg(args);
                return translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return definitionCached(principal, "CONSUMER_GROUP_DETAIL", resourceKey,
                                new java.util.function.Supplier<Object>() {
                                    @Override
                                    public Object get() {
                                        return services.resourceLocatorService.consumerGroupDetails(
                                                resourceKey, resourceScope(principal));
                                    }
                                });
                    }
                });
            }
            if ("index-mapping".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                final String resourceKey = requireResourceKeyArg(args);
                final String environment = str(args, "environment");
                final String normalizedEnv = environment == null ? "" : environment.trim().toLowerCase(java.util.Locale.ROOT);
                return translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        String kind = normalizedEnv.isEmpty() ? "INDEX_MAPPING" : "INDEX_MAPPING|env=" + normalizedEnv;
                        Object raw = definitionCached(principal, kind, resourceKey,
                                new java.util.function.Supplier<Object>() {
                                    @Override
                                    public Object get() {
                                        if (normalizedEnv.isEmpty()) {
                                            return services.resourceLocatorService.indexMapping(
                                                    resourceKey, resourceScope(principal));
                                        }
                                        return services.resourceLocatorService.indexMapping(
                                                resourceKey, environment.trim(), resourceScope(principal));
                                    }
                                });
                        return tableActions.enrichIndexMappingWithSettings(raw, normalizedEnv.isEmpty() ? null : environment.trim());
                    }
                });
            }
            /*
             * 2026-11-27 资源级实时数据（infra_resources.cloud-detail）：resourceKey → 资源目录里的
             * 云坐标（regionId/instanceId/环境）→ 厂商 OpenAPI 实时 Topic/消费组/位点。
             * 厂商/产品未指定时按候选表逐个试（attempts 留证）；无云坐标不发起云调用。只读。
             */
            if ("cloud-detail".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                if (services.resourceCloudDetailService == null) {
                    throw McpException.forbidden(
                            "资源级云实时数据未装配：infrastructure.enabled=false 时该动作不可用");
                }
                final String resourceKey = requireResourceKeyArg(args);
                try {
                    return services.resourceCloudDetailService.detail(
                            resourceKey, str(args, "operation"), str(args, "topic"), str(args, "groupId"),
                            str(args, "provider"), str(args, "product"), str(args, "environment"),
                            resourceScope(principal));
                } catch (IllegalArgumentException e) {
                    throw McpException.invalidParams(e.getMessage());
                }
            }
            if ("detail-panels".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                final String resourceKey = requireResourceKeyArg(args);
                final String environment = str(args, "environment");
                final boolean refresh = bool(args, "refresh", false);
                return translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return detailPanelsCached(principal, resourceKey, environment, refresh);
                    }
                });
            }
            /*
             * 2026-11-21 波9 W-J2（registry 欠账回收）：资源只读探针族三支——
             * REST POST /resource-locator/{verify,live-search,console-link} 的
             * MCP 直通。权限与 REST @PreAuthorize 同构：verify/live-search 双权
             * （view + config），console-link 仅 view。只读探针不是写动作：不吃
             * allow-write 总闸、不收 confirm（只读 action 收 confirm 说明调用端
             * 拼错了动作，白名单层已拦）。域异常经 translateCatalogException 按
             * REST 的 400/403/404 语义就近翻译（与详情面板族同判例）。
             */
            if ("verify".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                requirePermission(principal, RESOURCE_CONFIG);
                final String resourceKey = requireResourceKeyArg(args);
                String scope = str(args, "scope");
                if (scope == null || scope.isEmpty()) {
                    throw McpException.invalidParams(
                            "scope 必填（RESOURCE_ONLY=只探资源本身 / "
                                    + "ALL_LOCATIONS=探全部所在位置，与 REST verify 的 scope 同枚举）");
                }
                final InfrastructureVerifyScope verifyScope =
                        enumValue(InfrastructureVerifyScope.class, "scope", scope);
                final InfrastructureResourceVerifyRequest request =
                        new InfrastructureResourceVerifyRequest();
                request.setResourceKey(resourceKey);
                request.setScope(verifyScope);
                return translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return services.resourceLocatorService.verify(request, resourceScope(principal));
                    }
                });
            }
            if ("live-search".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                requirePermission(principal, RESOURCE_CONFIG);
                final String keyword = requireText(args, "keyword");
                final String environment = requireText(args, "environment");
                /*
                 * 非 prod 限定是 REST 侧语义（DTO @Pattern dev|qa|uat），MCP 面同样保：
                 * prod 在本层按参数问题 -32602 拒下（对齐 REST 的 400），service 层
                 * requireLiveSearchEnvironment → SCOPE_FORBIDDEN 仍是兜底——两层都
                 * 不放行生产，不存在「MCP 绕过 REST 守卫」的路径。
                 */
                requireChoice("environment", environment, LIVE_SEARCH_ENVIRONMENTS);
                final InfrastructureProductType productType = enumValue(
                        InfrastructureProductType.class, "productType",
                        requireText(args, "productType"));
                final InfrastructureResourceType resourceType = enumValue(
                        InfrastructureResourceType.class, "resourceType",
                        requireText(args, "resourceType"));
                final InfrastructureResourceLiveSearchRequest request =
                        new InfrastructureResourceLiveSearchRequest();
                request.setKeyword(keyword);
                request.setEnvironment(environment);
                request.setProductType(productType);
                request.setResourceType(resourceType);
                /*
                 * 域异常翻译：live-search 不按 resourceKey 定位（catalogToRpc 的
                 * 「resourceKey=… 不存在」措辞在这里会说谎），按错误码就近翻译——
                 * INVALID_REQUEST → -32602（参数/组合不合法）、SCOPE_FORBIDDEN →
                 * -32003（环境/位置超范围，含服务层 prod 兜底拒）、其余数据面错误
                 * → -32603 带域码名（稍后重试或换来源）。
                 */
                try {
                    return services.resourceLocatorService.liveSearch(request, resourceScope(principal));
                } catch (InfrastructureCatalogException ex) {
                    if (ex.getErrorCode() == InfrastructureCatalogErrorCode.INVALID_REQUEST) {
                        throw McpException.invalidParams(
                                "INVALID_REQUEST：live-search 的参数组合不合法"
                                        + "（keyword 长度/形态、environment∈dev|qa|uat、"
                                        + "productType/resourceType 组合；可先用 infra_resources.search 确认坐标）");
                    }
                    if (ex.getErrorCode() == InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN) {
                        throw McpException.forbidden(
                                "范围被拒（SCOPE_FORBIDDEN）：live-search 仅限非生产环境"
                                        + "（dev|qa|uat），且该环境/产品组合须在本 key 的可见范围内");
                    }
                    throw McpException.internal(
                            "数据面错误 " + ex.getErrorCode().name() + "："
                                    + ex.getErrorCode().getSafeMessage());
                }
            }
            if ("console-link".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                final String resourceKey = requireResourceKeyArg(args);
                final InfrastructureConsolePageType pageType = enumValue(
                        InfrastructureConsolePageType.class, "pageType",
                        requireText(args, "pageType"));
                final InfrastructureConsoleLinkRequest request =
                        new InfrastructureConsoleLinkRequest();
                request.setResourceKey(resourceKey);
                request.setPageType(pageType);
                return translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return services.resourceLocatorService.consoleLink(request, resourceScope(principal));
                    }
                });
            }
            throw McpException.actionUnsupported(tool, action);
    }

    private InfrastructureResourceQuery resourceQuery(Map<String, Object> args) {
        InfrastructureResourceQuery query = new InfrastructureResourceQuery();
        String keyword = str(args, "keyword");
        if (keyword != null) {
            query.setKeyword(keyword);
        }
        String parentPath = str(args, "parentPath");
        if (parentPath != null) {
            query.setParentPath(parentPath);
        }
        String matchMode = str(args, "matchMode");
        if (matchMode != null && !matchMode.isEmpty()) {
            query.setMatchMode(enumValue(InfrastructureMatchMode.class, "matchMode", matchMode));
        }
        query.setEnvironments(strings(args, "environments"));
        query.setProductTypes(enums(InfrastructureProductType.class, args, "productTypes"));
        query.setResourceTypes(enums(InfrastructureResourceType.class, args, "resourceTypes"));
        query.setStructureStatuses(enums(InfrastructureStructureStatus.class, args, "structureStatuses"));
        query.setPageNum(integer(args, "pageNum", 1));
        query.setPageSize(integer(args, "pageSize", 20));
        /*
         * 2026-11-19：资源搜索补排序（此前工具面完全没有排序参数，REST 侧早有——
         * InfrastructureResourceQuery.sortBy + 服务端 resourceOrderByOf 白名单）。
         * 白名单与 resourceOrderByOf 的 switch 分支**同集**（instanceCount/lastSeenAt/
         * displayName），不引入服务端不认识的值。服务端对未知键是「静默回退既有排序」
         * ——对人是宽容，对模型是陷阱（它以为排了，实际还是 BM25 序），MCP 层照
         * sortBy 判例 -32602 带合法值全集。sortOrder 服务端大小写不敏感收敛，MCP 层
         * 沿用既有 SORT_ORDER_VALUES 严格 asc/desc（与连接/平台链接两个工具同款，
         * 跨工具同参数同口径）。不传时 sortBy=null → 服务端回退既有 BM25 序，默认序
         * 完全不变。显式排序会覆盖 BM25 打分序——用户点列头的意图优先，这是服务端
         * resourceOrderByOf 注释里的既定取舍，MCP 只是暴露同一能力。
         */
        String sortBy = str(args, "sortBy");
        if (sortBy != null) {
            requireChoice("sortBy", sortBy, RESOURCE_SORT_BY_VALUES);
            query.setSortBy(sortBy);
        }
        String sortOrder = str(args, "sortOrder");
        if (sortOrder != null) {
            requireChoice("sortOrder", sortOrder, SORT_ORDER_VALUES);
            query.setSortOrder(sortOrder);
        }
        /*
         * 2026-11-21 波9 W-J3：位置健康过滤（仅 search）——值域/收参形态/大写归一与
         * 连接侧 healthState 同款（healthStates 收 string 或 array 双形态，四态封闭
         * 枚举归一无歧义），但语义不同：这是「资源组任一位置的连接健康态」（detail
         * locationHealth 的列表级下推），不是连接目录自身的健康。服务端
         * normalizeLocationHealthStates 是同口径第二道防线（REST/MCP 同值域）。
         */
        List<String> locationHealth = healthStates(args.get("locationHealth"), "locationHealth");
        if (!locationHealth.isEmpty()) {
            query.setLocationHealth(locationHealth);
        }
        return query;
    }

    public InfrastructureAccessScope resourceScope(McpPrincipal principal) {
        return new InfrastructureAccessScope(true, principal.hasPermission(RESOURCE_CONFIG));
    }

    public InfrastructureResourceDetailVO resourceDetail(
            McpPrincipal principal, String resourceKey, String requestedEnvironment) {
        List<String> environments = McpResourceEnvironmentScope.queryEnvironments(
                principal, requestedEnvironment);
        if (environments == null) {
            return services.resourceLocatorService.detail(resourceKey, resourceScope(principal));
        }
        return services.resourceLocatorService.detail(
                resourceKey, resourceScope(principal), environments);
    }

    /**
     * 「这个资源在哪个实例」的显式判据（2026-11-27，MCP infra_resources.hosting）。
     *
     * <p>目录里的 TABLE/TOPIC 常从 Nacos 配置文本识别，locations 只记配置实例（providerType=NACOS，
     * 如 mse-*），把 locations[0] 直接当「所在实例」会答成 qa2-config-nacos——假答案。本方法把位置
     * 分成 direct（真实直连实例，可直接查询）与 configDerived（配置文本派生），并给 verdict/hint。</p>
     */

    public List<String> resolveResourceAuthz(
            McpPrincipal principal, List<String> objectTypes) {
        if (!objectTypes.contains("RESOURCE") && !objectTypes.contains("SOURCE")) {
            return null;
        }
        if (services.resourcePolicy == null || services.resourceCatalogMapper == null || services.catalogRuntime == null) {
            // 判据链不完整（核心未装配/切片装配/测试替身）：不带判据就不放行——
            // mapper 侧对 null 的语义是 RESOURCE/SOURCE 行整段丢弃，fail-closed。
            return null;
        }
        try {
            List<InfrastructureAllowedLocation> allowed = services.resourcePolicy.allowedCatalogScope(
                    resourceScope(principal),
                    InfrastructureCatalogAction.SEARCH,
                    EnumSet.allOf(InfrastructureResourceType.class));
            if (allowed == null || allowed.isEmpty()) {
                return null;
            }
            io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin origin =
                    services.catalogRuntime.origin();
            List<String> keys = services.resourceReadCache.authorizedSourceKeys(
                    origin, allowed,
                    () -> services.resourceCatalogMapper.selectAuthorizedSourceKeys(origin, allowed));
            if (keys == null || keys.isEmpty()) {
                return null;
            }
            List<String> safe = new ArrayList<String>(keys.size());
            for (String key : keys) {
                String trimmed = key == null ? null : key.trim();
                if (trimmed != null && SOURCE_KEY_SHAPE.matcher(trimmed).matches()) {
                    safe.add(trimmed);
                }
            }
            return safe.isEmpty() ? null : Collections.unmodifiableList(safe);
        } catch (RuntimeException ex) {
            // 目录被禁用（requireCatalogEnabled 抛出）或解析链任何一步失败：判据缺席
            // 即不可见（fail-closed），不放大成整次搜索失败。
            return null;
        }
    }

    /**
     * 连接目录的 per-key ns 作用域下推（2026-11-21）：policy 圈了 namespaces 时把它写进
     * query.namespaces（服务端 WHERE 过滤）。**下推不后滤**（S2 判例）：拿到结果再在
     * invoker 层滤行，total（服务端 count）仍是未过滤口径——「命中 100 条、看到 3 条」
     * 的谎报比空结果更误导翻页。调用方显式 namespaces 与 policy 求交；**空交集报
     * -32602 而不是下推空集**（2026-11-25 实测修正）：服务端把空列表当「不过滤」，
     * 下推空集等于把圈外的行全部放出来（同一判例在环境作用域上实测过 214→329）。
     * policy 未圈（null）零变化。
     */

    private static String requireResourceKeyArg(Map<String, Object> args) {
        String resourceKey = str(args, "resourceKey");
        if (resourceKey == null || resourceKey.isEmpty()) {
            throw McpException.invalidParams("resourceKey 必填");
        }
        return resourceKey;
    }

    /**
     * 详情面板族的域异常翻译入口（2026-11-21）：service 链抛出的
     * {@link InfrastructureCatalogException} 按 {@code catalogToRpc} 就近翻译成
     * JSON-RPC 错误；service 方法要么返回 VO 要么抛域异常，返回 null 不在此链语义内。
     */
    public Object translateCatalogException(String resourceKey,
                                             java.util.function.Supplier<Object> fetch) {
        try {
            return fetch.get();
        } catch (InfrastructureCatalogException ex) {
            throw catalogToRpc(ex, resourceKey);
        }
    }

    /**
     * REST 400/403/404 语义 → JSON-RPC 错误码的就近翻译（与 REST 面的
     * {@code InfrastructureExceptionHandler#statusFor} 同一张对照表的 MCP 版）。
     *
     * <p>为什么必须翻：放任域异常上抛会被 handler 的 catch(RuntimeException) 原样
     * 甩出（只记账不改形），agent 统一看到 -32603 级别的失败——无从分辨「resourceKey
     * 拼错（改参数再试）」「类型不符（换 action）」「数据面暂不可用（稍后重试）」。
     * 对照关系：RESOURCE_NOT_FOUND（REST 404）与类型/参数前置校验 INVALID_REQUEST、
     * UNSUPPORTED_RESOURCE_TYPE（REST 400）→ -32602（参数问题，与 get 的「查无此键
     * 按参数问题报」同判例）；SCOPE_FORBIDDEN（REST 403，生产位置策略门）→ -32003；
     * 其余 SOURCE_x / DATA_STORE_x 等数据面错误（REST 503/500）→ -32603 带域码名——
     * 对 agent 的含义是「稍后重试或换来源」，不是参数问题。
     */
    private static McpException catalogToRpc(InfrastructureCatalogException ex, String resourceKey) {
        InfrastructureCatalogErrorCode code = ex.getErrorCode();
        if (code == InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND) {
            if (resourceKey == null) {
                return McpException.invalidParams("检索无此资源（RESOURCE_NOT_FOUND）："
                        + "换关键词，或先用 infra_resources.sources 确认来源已登记");
            }
            return McpException.invalidParams("resourceKey=\"" + resourceKey
                    + "\" 不存在（已删除、尚未扫描，或 resourceKey 拼写有误）；"
                    + "可先用 infra_resources.search 按 keyword 检索拿到正确的 resourceKey");
        }
        // v3.3：底座未就绪（空库/迁移未跑/投影表缺失）必须可行动——不是「内部错误」。
        // 此前该码落到 handler 兜底，agent 只能看到 INTERNAL_ERROR，无法判断该等还是该改。
        if (code == InfrastructureCatalogErrorCode.CATALOG_NOT_READY) {
            return new McpException(-32603, "CATALOG_NOT_READY：资源目录尚未就绪"
                    + "（宿主的 infra 迁移/投影表还没建好，或数据面暂不可用）。"
                    + "这是「环境未完成初始化」而不是参数错误：稍后重试，"
                    + "或让宿主确认 infra flyway 迁移已执行。");
        }
        if (code == InfrastructureCatalogErrorCode.INVALID_REQUEST) {
            return McpException.invalidParams("INVALID_REQUEST：resourceKey=\"" + resourceKey
                    + "\" 的参数或资源类型不符合该动作（table-metadata 仅 TABLE 资源且 "
                    + "structureVariantId 须为 12 位指纹前缀或 unfingerprinted；topic-config "
                    + "仅 TOPIC；consumer-group-detail 仅 CONSUMER_GROUP；index-mapping 仅 INDEX）；"
                    + "可先用 infra_resources.get 确认 resourceType");
        }
        if (code == InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE) {
            return McpException.invalidParams("该资源类型/产品未实现此面（UNSUPPORTED_RESOURCE_TYPE，"
                    + "resourceKey=\"" + resourceKey + "\"：如 detail-panels 未覆盖该产品，"
                    + "或该产品的 scanner 未实现这个定义端点）");
        }
        if (code == InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN) {
            return McpException.forbidden("范围被拒（SCOPE_FORBIDDEN，resourceKey="
                    + resourceKey + "）：该资源所在位置超出本 key 的可见/生产策略范围");
        }
        /*
         * 2026-11-24：来源未启用是环境边界，不是参数错误也不是「资源不存在」。此前
         * 只回域码 + 安全短语（The infrastructure source is disabled），agent 会误判
         * 成 resourceKey 错了或资源没扫到。必须同时说清「哪些问题仍然答得了」和
         * 「宿主侧怎么开」，否则 AI 问句（表结构/索引/消费者）在这个宿主上会走死。
         */
        if (code == InfrastructureCatalogErrorCode.SOURCE_DISABLED) {
            return new McpException(-32603, "SOURCE_DISABLED：该资源所在来源当前未启用"
                    + "（宿主未登记该来源凭据/数据面，或来源开关关闭）。这不是参数错误："
                    + "resourceKey=\"" + resourceKey + "\" 仍可 get——locations[] 回答在哪实例，"
                    + "consoleLink 回答去哪看；需要表结构/索引/消费者明细时，"
                    + "让宿主启用对应来源（infrastructure.nacos-sources / credential-domains）后重试。");
        }
        return McpException.internal("数据面错误 " + code.name() + "：" + code.getSafeMessage());
    }

    /**
     * 来源声明取数 + 可选 sourceId 精确过滤（2026-11-20，仅 infra_resources.sources）。
     *
     * <p>为什么在 invoker 层内存过滤而不是下沉 service：REST 侧 /sources 没有查询参数形态
     * （控制台整页消费全量），来源表是小表（与 platform_links.list 的 keyword 过滤同判例），
     * 为 MCP 单独扩接口会让两条读路径分叉。无命中返回空数组（「没有这个来源」是正常结果）；
     * 未过滤时原样透传 service 返回（含 null——数据面缺席保留旧「原样返回 null」行为）。
     */
    public List<InfrastructureSourceDescriptorVO> resourceSources(
            Map<String, Object> args, InfrastructureAccessScope scope) {
        List<InfrastructureSourceDescriptorVO> sources = services.resourceLocatorService.sources(scope);
        String sourceId = str(args, "sourceId");
        if (sourceId == null || sourceId.isEmpty()) {
            return sources;
        }
        List<InfrastructureSourceDescriptorVO> matched = new ArrayList<InfrastructureSourceDescriptorVO>();
        if (sources != null) {
            for (InfrastructureSourceDescriptorVO row : sources) {
                if (row != null && sourceId.equals(row.getSourceId())) {
                    matched.add(row);
                }
            }
        }
        return matched;
    }

    // ═══ 2026-11-19 刀1：connections.list / resources.search 的游标续页 ═══

    /**
     * 连接目录的取数 + nextCursor 装配。为什么在 invoker 层做信封而不是下沉 VO：
     * VO 是三中心共用契约（REST 同一形状），为 MCP 单独加字段会让 REST 面跟着变；
     * MCP 面的翻页语义（游标）本来就是 MCP 调用方的诉求，收在 MCP 层。
     *
     * <p>模式判定按「调用方是否显式带 sortBy」：带了=服务端有确定排序（SQL 带
     * 决胜列），走 key 模式真键分页；没带=默认序对 MCP 是未承诺的服务端实现细节
     * （资源侧带关键词时是 BM25 打分序，VO 里取不出可比较的键），只能 page 模式
     * 尽力防重——取舍与已知边界见 {@link McpListCursor} 类注释。</p>
     */

    public Object detailPanelsCached(McpPrincipal principal, String resourceKey,
                                      String environment, boolean refresh) {
        final String key = scopeFingerprint(principal) + "|rk=" + resourceKey
                + "|env=" + (environment == null ? "" : environment.trim().toLowerCase(java.util.Locale.ROOT));
        java.util.function.Supplier<Object> loader = refresh
                ? () -> services.resourceLocatorService.detailPanels(
                        resourceKey, environment, true, resourceScope(principal))
                : () -> services.resourceLocatorService.detailPanels(
                        resourceKey, environment, resourceScope(principal));
        if (refresh) {
            Object fresh = loader.get();
            if (McpToolInvoker.detailPanelCacheTtlMs() > 0L && fresh != null) {
                services.cache.put(
                        McpActionCache.Region.DETAIL,
                        key, fresh, McpToolInvoker.detailPanelCacheTtlMs());
            }
            return fresh;
        }
        return cachedByKey(key, loader);
    }


    /**
     * 定义端点的短 TTL 复用（2026-11-27，与 {@link #detailPanelsCached} 同一窗口与单飞）。
     * 三类定义（TOPIC_CONFIG / CONSUMER_GROUP_DETAIL / INDEX_MAPPING）都真实读中间件，
     * 生产实测 topic-config 可到 2086ms 触发 -32004 异步；复用窗口让重复问询回到毫秒级。
     *
     * <p>键含**定义类型**：同一 resourceKey 不可能既是 TOPIC_CONFIG 又是 INDEX_MAPPING，
     * 但把类型写进键是廉价的自证（与 2.0.232「键必须覆盖全部区分维」同一纪律）。</p>
     */
    public Object definitionCached(McpPrincipal principal, String definitionKind,
                                    String resourceKey,
                                    java.util.function.Supplier<Object> loader) {
        // 键含定义类型 + 资源：同 key 不跨类型串用（2.0.232 纪律），值仍由调用方给 loader。
        final String key = scopeFingerprint(principal) + "|def=" + definitionKind
                + "|rk=" + resourceKey;
        return cachedByKey(key, loader);
    }

    /**
     * 通用短 TTL 复用（2026-11-27 收敛）：detail-panels / 定义三端点 / 内容搜索共用同一套
     * 窗口、单飞与上界。**键由调用方构造**并必须覆盖全部区分维（2.0.232 教训：漏一维就串）。
     * 只缓存成功——loader 抛异常直接上抛，下一次立刻重试。
     */
    public Object cachedByKey(final String key, java.util.function.Supplier<Object> loader) {
        long ttlMs = McpToolInvoker.detailPanelCacheTtlMs();
        if (ttlMs <= 0L) {
            return loader.get();
        }
        return services.cache.getOrLoad(
                McpActionCache.Region.DETAIL,
                key, ttlMs, loader).payload;
    }

    /**
     * 资源检索短缓存（2.0.183）：扫描写窗口内 search 偶发被拖到语句超时（闭包门禁 2027ms）。
     * 键 = 生效权限 + 作用域 + 取数参数（**不含 keyId**：同权限的多把 key 共享结果，
     * 也不跨权限泄漏）；15s 新鲜 + 5min 旧值先回、后台单飞刷新。
     */
    private Object resourcesSearchCached(McpPrincipal principal, Map<String, Object> args) {
        final String key = searchCacheKey(principal, args);
        long now = System.currentTimeMillis();
        McpActionCache.Value cached =
                services.cache.get(McpActionCache.Region.SEARCH, key);
        if (cached != null && cached.expiresAt > now) {
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = (Map<String, Object>) cached.payload;
            return McpConnectionSupportActions.withCacheMeta(payload, true, false, now - cached.createdAt);
        }
        if (cached != null && now - cached.createdAt <= McpToolInvoker.censusCacheStaleMs()) {
            scheduleSearchRefresh(key, principal, args);
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = (Map<String, Object>) cached.payload;
            return McpConnectionSupportActions.withCacheMeta(payload, true, true, now - cached.createdAt);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) services.cache.getOrLoad(
                McpActionCache.Region.SEARCH,
                key, McpToolInvoker.censusCacheTtlMs(), () -> resourcesSearchResult(principal, args)).payload;
        if (payload == null) {
            services.cache.invalidate(
                    McpActionCache.Region.SEARCH, key);
            return null;
        }
        return McpConnectionSupportActions.withCacheMeta(payload, false, false, 0L);
    }
    private Map<String, Object> storeSearchResult(String key, McpPrincipal principal,
                                                  Map<String, Object> args) {
        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) resourcesSearchResult(principal, args);
        if (payload != null) {
            services.cache.put(
                    McpActionCache.Region.SEARCH,
                    key, payload, McpToolInvoker.censusCacheTtlMs());
        }
        return payload;
    }
    private void scheduleSearchRefresh(final String key, final McpPrincipal principal,
                                       final Map<String, Object> args) {
        final String refreshKey = "search|" + key;
        if (!services.cache.beginRefresh(refreshKey)) {
            return;
        }
        services.cache.submitRefresh(() -> {
            try {
                storeSearchResult(key, principal, args);
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(McpResourceActions.class).warn(
                        "search 后台刷新失败，继续保留旧值：key={} type={}", key,
                        failure.getClass().getSimpleName());
            } finally {
                services.cache.endRefresh(refreshKey);
            }
        });
    }

    private static String searchCacheKey(McpPrincipal principal, Map<String, Object> args) {
        StringBuilder builder = new StringBuilder(192);
        builder.append(scopeFingerprint(principal));
        /*
         * 2.0.231 缺陷修复：键必须覆盖**全部**落入查询的过滤维。此前漏了
         * resourceTypes/structureStatuses/parentPath/matchMode/locationHealth——
         * 同 keyword/env/product/page 但不同资源类型的两问会串用同一缓存
         * （生产实测：TOPIC 查询后紧随的 CONSUMER_GROUP 查询命中 TOPIC 载荷，
         * 直接导致 agent 拿到错类型资源再被 fail-closed 拒绝）。
         */
        String[] keys = {"keyword", "matchMode", "parentPath", "environments", "productTypes",
                "resourceTypes", "structureStatuses", "locationHealth",
                "pageSize", "pageNum", "sortBy", "sortOrder", "cursor"};
        for (String argKey : keys) {
            Object value = args.get(argKey);
            builder.append('|').append(argKey).append('=')
                    .append(value instanceof java.util.Collection
                            ? sorted((java.util.Collection<?>) value) : String.valueOf(value));
        }
        return builder.toString();
    }


    private Object resourcesSearchResult(McpPrincipal principal, Map<String, Object> args) {
        McpListCursor.Decoded cursor = McpListCursor.take(args, "infra_resources");
        String argSortBy = str(args, "sortBy");
        if (argSortBy != null) {
            requireChoice("sortBy", argSortBy, RESOURCE_SORT_BY_VALUES);
        }
        String argSortOrder = str(args, "sortOrder");
        if (argSortOrder != null) {
            requireChoice("sortOrder", argSortOrder, SORT_ORDER_VALUES);
        }
        int pageSize = integer(args, "pageSize", 20);
        int pageNum = integer(args, "pageNum", 1);
        String[] sort = alignSortContext(cursor, argSortBy, argSortOrder);
        String sortBy = sort[0];
        String sortOrder = sort[1];
        if (cursor != null && cursor.pageSize != pageSize) {
            throw McpException.invalidParams("续页 pageSize 必须与首页一致（游标内=" + cursor.pageSize
                    + "，本次=" + pageSize + "）：改窗口会让页码算术失去意义，请翻完本轮或从头翻");
        }
        final InfrastructureAccessScope scope = resourceScope(principal);
        InfrastructureResourceQuery query = resourceQuery(args);
        query.setSortBy(sortBy);
        // 同 connectionsListResult：page 模式首页不替调用方选默认序（测试钉住 sortBy/
        // sortOrder 双 null），续页沿用游标记录的生效方向保证两页同序。
        query.setSortOrder(sortBy == null && cursor == null ? argSortOrder : sortOrder);
        @SuppressWarnings("unchecked")
        final PageResult<InfrastructureResourceGroupVO>[] lastPage =
                (PageResult<InfrastructureResourceGroupVO>[]) new PageResult<?>[1];
        final String effectiveSortBy = sortBy;
        McpListCursor.PageSource<InfrastructureResourceGroupVO> source =
                new McpListCursor.PageSource<InfrastructureResourceGroupVO>() {
                    @Override
                    public List<InfrastructureResourceGroupVO> fetch(int page) {
                        query.setPageNum(page);
                        lastPage[0] = services.resourceLocatorService.search(query, scope);
                        return lastPage[0] == null ? null : lastPage[0].getRecords();
                    }
                };
        McpListCursor.ValueOf<InfrastructureResourceGroupVO> valueOf =
                new McpListCursor.ValueOf<InfrastructureResourceGroupVO>() {
                    @Override
                    public String value(InfrastructureResourceGroupVO row) {
                        return resourceSortValue(row, effectiveSortBy);
                    }
                };
        McpListCursor.KeyOf<InfrastructureResourceGroupVO> keyOf =
                new McpListCursor.KeyOf<InfrastructureResourceGroupVO>() {
                    @Override
                    public String key(InfrastructureResourceGroupVO row) {
                        return row.getResourceKey();
                    }
                };
        if (sortBy == null) {
            return pageModeResult("infra_resources", cursor, source, keyOf, sortOrder, pageNum, pageSize,
                    new TotalSupplier() {
                        @Override
                        public long total() {
                            return lastPage[0] == null ? 0L : lastPage[0].getTotal();
                        }
                    },
                    new EnvelopeSupplier<InfrastructureResourceGroupVO>() {
                        @Override
                        public Object envelope(List<InfrastructureResourceGroupVO> records, String nextCursor) {
                            return resourceEnvelope(lastPage[0], records, nextCursor);
                        }
                    },
                    new TotalReliableSupplier() {
                        @Override
                        public boolean reliable() {
                            return lastPage[0] != null && lastPage[0].isTotalReliable();
                        }
                    });
        }
        return keyModeResult("infra_resources", cursor, source, valueOf, keyOf, sortBy, sortOrder,
                pageNum, pageSize, resourceSortNumeric(sortBy),
                new EnvelopeSupplier<InfrastructureResourceGroupVO>() {
                    @Override
                    public Object envelope(List<InfrastructureResourceGroupVO> records, String nextCursor) {
                        return resourceEnvelope(lastPage[0], records, nextCursor);
                    }
                });
    }

    /** page 模式统一收口（默认序）：首页单取 + 续页掐头防重 + total 口径的翻完判定。 */

}

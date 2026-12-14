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

/** Topic health, consumer-group inspect & shared resource-location redaction helpers. */
public final class McpTopicAndConsumerInspectActions {

    public static final int MAX_TOP_LAGGING_PARTITIONS = 20;

    private final McpActionServices services;
    private final McpResourceActions resourceActions;
    private final McpConnectionSupportActions connectionSupport;

    public McpTopicAndConsumerInspectActions(McpActionServices services,
                                             McpResourceActions resourceActions,
                                             McpConnectionSupportActions connectionSupport) {
        this.services = services;
        this.resourceActions = resourceActions;
        this.connectionSupport = connectionSupport;
    }

    public Object invokeTopicHealth(McpPrincipal principal, Map<String, Object> args) {
        String resourceKey = str(args, "resourceKey");
        String topicName = str(args, "topicName");
        String environment = str(args, "environment");
        final boolean refresh = bool(args, "refresh", false);
        final String envFilter = (environment == null || environment.trim().isEmpty())
                ? null : environment.trim();
        final InfrastructureAccessScope scope = resourceActions.resourceScope(principal);

        if ((resourceKey == null || resourceKey.trim().isEmpty())
                && (topicName == null || topicName.trim().isEmpty())) {
            throw McpException.invalidParams("请至少提供 resourceKey 或 topicName");
        }
        String resolvedKey = resourceKey == null ? null : resourceKey.trim();
        if (resolvedKey == null || resolvedKey.isEmpty()) {
            Object resolution = resolveResourceByName(
                    topicName.trim(), InfrastructureResourceType.TOPIC, envFilter, null, scope);
            if (resolution instanceof Map) {
                return resolution;
            }
            resolvedKey = String.valueOf(resolution);
        }
        final String finalKey = resolvedKey;
        return resourceActions.translateCatalogException(finalKey, new java.util.function.Supplier<Object>() {
            @Override
            public Object get() {
                InfrastructureResourceDetailVO detail = services.resourceLocatorService.detail(finalKey, scope);
                String resolvedTopic = detail != null && detail.getResource() != null
                        ? detail.getResource().getResourceName()
                        : (topicName == null ? null : topicName.trim());
                String productType = detail != null && detail.getResource() != null
                        && detail.getResource().getProductType() != null
                        ? detail.getResource().getProductType().name() : null;
                String resolvedEnv = envFilter != null ? envFilter : firstEnvironmentOf(detail);

                List<String> notes = new ArrayList<String>();
                io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel = null;
                try {
                    Object panelObj = resourceActions.detailPanelsCached(principal, finalKey, envFilter, refresh);
                    if (panelObj instanceof io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) {
                        panel = (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) panelObj;
                    }
                } catch (RuntimeException ex) {
                    notes.add("实时面板暂不可用（" + ex.getClass().getSimpleName() + "），已尝试降级汇总");
                }

                Integer primaryPartitionCount = null;
                Integer fallbackPartitionCount = null;
                Integer partitionCount = null;
                Integer consumerGroupCount = null;
                Integer onlineConsumerCount = null;
                Long totalLag = null;
                String healthDetail = null;
                List<Map<String, Object>> consumerGroups = new ArrayList<Map<String, Object>>();

                if (panel != null && panel.getSections() != null) {
                    for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section
                            : panel.getSections()) {
                        if (section == null) {
                            continue;
                        }
                        if (section.getEntries() != null) {
                            for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Entry entry
                                    : section.getEntries()) {
                                if (entry == null || entry.getLabel() == null) {
                                    continue;
                                }
                                String lbl = entry.getLabel().trim();
                                String val = entry.getValue();
                                if (primaryPartitionCount == null
                                        && ("分区/队列总数".equals(lbl) || "分区/队列数".equals(lbl)
                                                || "分区数".equals(lbl))) {
                                    primaryPartitionCount = parseFirstInteger(val);
                                } else if (fallbackPartitionCount == null
                                        && ("写队列数".equals(lbl) || "队列数".equals(lbl) || "读队列数".equals(lbl))) {
                                    fallbackPartitionCount = parseFirstInteger(val);
                                } else if (consumerGroupCount == null
                                        && ("关联消费组数".equals(lbl) || "消费组数".equals(lbl))) {
                                    consumerGroupCount = parseFirstInteger(val);
                                } else if (onlineConsumerCount == null
                                        && ("在线消费组数".equals(lbl) || "在线消费者数".equals(lbl))) {
                                    onlineConsumerCount = parseFirstInteger(val);
                                } else if (totalLag == null
                                        && ("消费总堆积".equals(lbl) || "总堆积".equals(lbl))) {
                                    totalLag = parseCountLong(val);
                                } else if ("消费健康状态".equals(lbl) || "健康状态".equals(lbl)) {
                                    healthDetail = val;
                                }
                            }
                        }
                        if ("partitions".equals(section.getKey()) && primaryPartitionCount == null
                                && section.getRows() != null && !section.getRows().isEmpty()) {
                            primaryPartitionCount = Integer.valueOf(section.getRows().size());
                        }
                        if (("groups".equals(section.getKey()) || "subscriptions".equals(section.getKey())
                                || "consumerGroups".equals(section.getKey()))
                                && section.getRows() != null && !section.getRows().isEmpty()) {
                            consumerGroups.addAll(parseConsumerGroupTable(section));
                        }
                    }
                }
                partitionCount = primaryPartitionCount != null ? primaryPartitionCount : fallbackPartitionCount;
                if (partitionCount == null && detail != null && detail.getLocations() != null) {
                    for (io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO loc : detail.getLocations()) {
                        if (loc == null || loc.getSafeAttributes() == null) {
                            continue;
                        }
                        if (envFilter != null && (loc.getEnvironment() == null
                                || !envFilter.equalsIgnoreCase(loc.getEnvironment().trim()))) {
                            continue;
                        }
                        String attrPart = firstNonBlankString(
                                loc.getSafeAttributes().get("partitionCount"),
                                loc.getSafeAttributes().get("queueCount"),
                                loc.getSafeAttributes().get("writeQueueNums"));
                        if (attrPart != null) {
                            partitionCount = parseFirstInteger(attrPart);
                            if (partitionCount != null) {
                                break;
                            }
                        }
                    }
                }

                // 若面板未给出消费组明细且云实时服务已装配，安全尝试云 OpenAPI 补全消费组
                if (consumerGroups.isEmpty() && services.resourceCloudDetailService != null && resolvedTopic != null) {
                    try {
                        Object cloudObj = services.resourceCloudDetailService.detail(
                                finalKey, "consumer-groups", resolvedTopic, null, null, null, envFilter, scope);
                        if (cloudObj instanceof Map) {
                            Map<?, ?> cloudMap = (Map<?, ?>) cloudObj;
                            Map<?, ?> viewMap = cloudMap.get("view") instanceof Map
                                    ? (Map<?, ?>) cloudMap.get("view") : null;
                            if (partitionCount == null && viewMap != null
                                    && viewMap.get("topicInfo") instanceof Map) {
                                Map<?, ?> topicInfo = (Map<?, ?>) viewMap.get("topicInfo");
                                partitionCount = firstIntegerFromMap(topicInfo,
                                        "PartitionNum", "QueueNum", "PartitionCount", "partitionCount");
                            }
                            List<?> rawGroups = extractCloudConsumerGroupsList(cloudMap, viewMap);
                            if (rawGroups != null && !rawGroups.isEmpty()) {
                                for (Object item : rawGroups) {
                                    if (item instanceof Map) {
                                        consumerGroups.add(normalizeCloudConsumerGroup((Map<?, ?>) item));
                                    }
                                }
                                if (!consumerGroups.isEmpty()) {
                                    notes.add("消费组明细补充自云 OpenAPI 实时探测");
                                }
                            }
                            if (viewMap != null && viewMap.get("groupSummary") instanceof Map) {
                                Map<?, ?> summary = (Map<?, ?>) viewMap.get("groupSummary");
                                if (consumerGroupCount == null) {
                                    consumerGroupCount = firstIntegerFromMap(summary, "TotalCount", "totalCount");
                                }
                                if (onlineConsumerCount == null) {
                                    onlineConsumerCount = firstIntegerFromMap(summary, "OnlineCount", "onlineCount");
                                }
                                if (totalLag == null) {
                                    totalLag = firstLongFromMap(summary, "TotalLag", "totalLag");
                                }
                            }
                        }
                    } catch (RuntimeException ignored) {
                        // 云探测失败不阻断健康摘要
                    }
                }

                if (consumerGroupCount == null && !consumerGroups.isEmpty()) {
                    consumerGroupCount = Integer.valueOf(consumerGroups.size());
                }
                if (onlineConsumerCount == null && !consumerGroups.isEmpty()) {
                    int online = 0;
                    for (Map<String, Object> grp : consumerGroups) {
                        if (Boolean.TRUE.equals(grp.get("online"))) {
                            online++;
                        }
                    }
                    onlineConsumerCount = Integer.valueOf(online);
                }
                if (totalLag == null && !consumerGroups.isEmpty()) {
                    long sum = 0L;
                    boolean anyLag = false;
                    for (Map<String, Object> grp : consumerGroups) {
                        Object lagObj = grp.get("lag");
                        if (lagObj instanceof Number) {
                            sum += Math.max(0L, ((Number) lagObj).longValue());
                            anyLag = true;
                        }
                    }
                    if (anyLag) {
                        totalLag = Long.valueOf(sum);
                    }
                }

                String healthStatus = deriveTopicHealthStatus(
                        panel, consumerGroupCount, onlineConsumerCount, totalLag, healthDetail);

                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("resourceKey", finalKey);
                out.put("topicName", resolvedTopic);
                out.put("productType", productType);
                out.put("environment", resolvedEnv);
                out.put("partitionCount", partitionCount);
                out.put("consumerGroupCount", consumerGroupCount);
                out.put("onlineConsumerCount", onlineConsumerCount);
                out.put("totalLag", totalLag);
                out.put("healthStatus", healthStatus);
                if (healthDetail != null) {
                    out.put("healthDetail", healthDetail);
                }
                out.put("hosting", safeHostingSummary(detail, envFilter));
                out.put("connections", safeRelatedConnections(principal, detail, "topic-health"));
                out.put("consumerGroups", consumerGroups);
                out.put("panelSource", panel == null ? null : panel.getPanelKind());
                if (!notes.isEmpty()) {
                    out.put("notes", notes);
                }
                return out;
            }
        });
    }

    /** 按名称解析 TABLE / TOPIC 资源 key：精确优先，0 命中报错，多命中返回结构化候选清单。 */
    public Object resolveResourceByName(String name, InfrastructureResourceType type,
                                         String environment, String parentPath,
                                         InfrastructureAccessScope scope) {
        InfrastructureResourceQuery query = new InfrastructureResourceQuery();
        query.setKeyword(name);
        query.setResourceTypes(Collections.singletonList(type));
        if (environment != null && !environment.isEmpty()) {
            query.setEnvironments(Collections.singletonList(environment));
        }
        if (parentPath != null && !parentPath.trim().isEmpty()) {
            query.setParentPath(parentPath.trim());
        }
        query.setPageNum(1);
        query.setPageSize(20);
        io.github.dengmeiluan.infra.common.PageResult<InfrastructureResourceGroupVO> page =
                services.resourceLocatorService.search(query, scope);
        List<InfrastructureResourceGroupVO> records = page == null || page.getRecords() == null
                ? Collections.<InfrastructureResourceGroupVO>emptyList() : page.getRecords();
        List<InfrastructureResourceGroupVO> exact = new ArrayList<InfrastructureResourceGroupVO>();
        for (InfrastructureResourceGroupVO item : records) {
            if (item == null) {
                continue;
            }
            if (name.equalsIgnoreCase(item.getResourceName())
                    || name.equalsIgnoreCase(item.getLogicalResourceName())) {
                exact.add(item);
            }
        }
        List<InfrastructureResourceGroupVO> matched = exact.isEmpty() ? records : exact;
        if (matched.isEmpty()) {
            throw McpException.invalidParams("未找到类型为 " + type.name() + " 的资源 \"" + name
                    + "\"（environment=" + environment + "）；请检查名称或先调用 infra_resources.search");
        }
        if (matched.size() == 1) {
            return matched.get(0).getResourceKey();
        }
        List<Map<String, Object>> candidates = new ArrayList<Map<String, Object>>(matched.size());
        for (InfrastructureResourceGroupVO item : matched) {
            Map<String, Object> c = new LinkedHashMap<String, Object>();
            c.put("resourceKey", item.getResourceKey());
            c.put("resourceName", item.getResourceName());
            c.put("productType", item.getProductType() == null ? null : item.getProductType().name());
            c.put("environments", item.getEnvironments());
            c.put("parentPaths", item.getParentPaths());
            candidates.add(c);
        }
        Map<String, Object> ambiguous = new LinkedHashMap<String, Object>();
        ambiguous.put("outcome", "AMBIGUOUS_RESOURCE");
        ambiguous.put("resourceType", type.name());
        ambiguous.put("name", name);
        ambiguous.put("candidateCount", Integer.valueOf(candidates.size()));
        ambiguous.put("candidates", candidates);
        ambiguous.put("message", "匹配到 " + candidates.size() + " 个同名资源，请传入精确 resourceKey 或补充 environment/database");
        return ambiguous;
    }

    public static String firstEnvironmentOf(InfrastructureResourceDetailVO detail) {
        if (detail == null) {
            return null;
        }
        if (detail.getLocations() != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO loc : detail.getLocations()) {
                if (loc != null && loc.getEnvironment() != null && !loc.getEnvironment().trim().isEmpty()) {
                    return loc.getEnvironment();
                }
            }
        }
        if (detail.getResource() != null && detail.getResource().getEnvironments() != null
                && !detail.getResource().getEnvironments().isEmpty()) {
            return detail.getResource().getEnvironments().get(0);
        }
        return null;
    }

    public static String firstParentPathOf(InfrastructureResourceDetailVO detail, String envFilter) {
        if (detail == null) {
            return null;
        }
        if (detail.getLocations() != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO loc : detail.getLocations()) {
                if (loc == null || loc.getParentPath() == null || loc.getParentPath().trim().isEmpty()) {
                    continue;
                }
                if (envFilter == null || envFilter.equalsIgnoreCase(loc.getEnvironment())) {
                    return loc.getParentPath();
                }
            }
        }
        if (detail.getResource() != null && detail.getResource().getParentPaths() != null
                && !detail.getResource().getParentPaths().isEmpty()) {
            return detail.getResource().getParentPaths().get(0);
        }
        return null;
    }

    public static List<Map<String, Object>> safeHostingSummary(
            InfrastructureResourceDetailVO detail, String envFilter) {
        List<Map<String, Object>> hosting = new ArrayList<Map<String, Object>>();
        if (detail == null || detail.getLocations() == null) {
            return hosting;
        }
        for (io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO loc : detail.getLocations()) {
            if (loc == null) {
                continue;
            }
            if (envFilter != null && (loc.getEnvironment() == null
                    || !envFilter.equalsIgnoreCase(loc.getEnvironment().trim()))) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("environment", loc.getEnvironment());
            item.put("productType", loc.getProductType() == null ? null : loc.getProductType().name());
            item.put("providerType", loc.getProviderType() == null ? null : loc.getProviderType().name());
            item.put("instanceName", loc.getInstanceName());
            item.put("instanceId", loc.getInstanceId());
            item.put("regionId", loc.getRegionId());
            item.put("parentPath", loc.getParentPath());
            item.put("physicalResourceName", loc.getPhysicalResourceName());
            item.put("namespace", loc.getNamespace());
            hosting.add(item);
        }
        return hosting;
    }

    /**
     * 安全脱敏连接摘要：严格经由 principal.getCredentialPolicy().connectionVisible + applyTo 裁剪，
     * 绝不外泄密码/密钥或生产写凭据（仅展示脱敏后的只读摘要坐标）。
     */
    public List<Map<String, Object>> safeRelatedConnections(
            McpPrincipal principal, InfrastructureResourceDetailVO detail, String actionName) {
        List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
        if (detail == null || detail.getRelatedConnections() == null) {
            return list;
        }
        boolean maySeeConnections = principal != null && principal.hasPermission(CONNECTION_VIEW);
        for (io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO ref
                : detail.getRelatedConnections()) {
            if (ref == null) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("connectionId", ref.getId());
            item.put("displayName", ref.getName());
            item.put("provider", ref.getProvider());
            if (maySeeConnections && ref.getId() != null && services.connectionService != null) {
                try {
                    InfrastructureConnectionVO raw = services.connectionService.findById(ref.getId());
                    if (raw != null && principal.getCredentialPolicy().connectionVisible(raw)) {
                        InfrastructureConnectionVO redacted = principal.getCredentialPolicy()
                                .applyTo(raw, "infra_resources", actionName);
                        item.put("environment", redacted.getEnvironment());
                        item.put("productType", redacted.getProductType());
                        item.put("endpointSummary", redacted.getEndpointSummary());
                        // 绝对红线：生产连接绝不通过一站式摘要暴露写账号/写模式，只回只读安全口径
                        boolean isProd = McpProductionGuard.isProduction(redacted.getEnvironment());
                        item.put("readOnly", Boolean.valueOf(isProd || "READ_ONLY".equalsIgnoreCase(redacted.getAccessMode())));
                        if (!isProd) {
                            item.put("principalSummary", redacted.getPrincipalSummary());
                        }
                        item.put("healthState", redacted.getHealthState());
                    }
                } catch (RuntimeException ignored) {
                    // 单条连接查询失败不阻断整体诊断
                }
            }
            list.add(item);
        }
        return list;
    }

    /**
     * 按 McpCredentialPolicy 裁剪实例聚合组顶层的 endpointSummary（P0-4 旁路封堵）：
     * meta 档、不含任何坐标族字段的 fieldAllowlist、或命中该实例任一连接行的收窄 scopeOverride
     * 都必须将组级 endpointSummary 置 null，避免逐行裁剪后又由组级字段旁路泄露端点。
     */
    public static String redactInstanceEndpointSummary(
            McpCredentialPolicy policy,
            io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceVO group,
            String tool, String action) {
        if (group == null || group.getEndpointSummary() == null || policy == null) {
            return group == null ? null : group.getEndpointSummary();
        }
        if (!policy.getCredentialScope().revealsEndpoint()) {
            return null;
        }
        Set<String> baseAllowlist = policy.getFieldAllowlist();
        if (baseAllowlist != null && !containsAnyEndpointField(baseAllowlist)) {
            return null;
        }
        String rawEndpoint = group.getEndpointSummary();
        List<InfrastructureConnectionVO> rows = group.getRecords();
        if (rows != null && !rows.isEmpty()) {
            for (InfrastructureConnectionVO row : rows) {
                if (row == null) {
                    continue;
                }
                InfrastructureConnectionVO probe = row.toBuilder()
                        .endpointSummary(rawEndpoint)
                        .build();
                if (policy.applyTo(probe, tool, action).getEndpointSummary() == null) {
                    return null;
                }
            }
            return rawEndpoint;
        }
        String firstEnv = group.getEnvironments() != null && !group.getEnvironments().isEmpty()
                ? group.getEnvironments().get(0) : null;
        InfrastructureConnectionVO probe = InfrastructureConnectionVO.builder()
                .productType(group.getProductType())
                .environment(firstEnv)
                .endpointSummary(rawEndpoint)
                .build();
        return policy.applyTo(probe, tool, action).getEndpointSummary();
    }

    private static boolean containsAnyEndpointField(Set<String> allowlist) {
        for (String field : allowlist) {
            if (io.github.dengmeiluan.infra.mcp.key.McpKeyFieldCatalog.ENDPOINT_FIELDS.contains(field)) {
                return true;
            }
        }
        return false;
    }

    private static List<?> extractCloudConsumerGroupsList(Map<?, ?> cloudMap, Map<?, ?> viewMap) {
        if (viewMap != null) {
            Object groups = viewMap.get("groups");
            if (groups instanceof List && !((List<?>) groups).isEmpty()) {
                return (List<?>) groups;
            }
            Object subs = viewMap.get("subscriptions");
            if (subs instanceof List && !((List<?>) subs).isEmpty()) {
                return (List<?>) subs;
            }
        }
        if (cloudMap != null) {
            Object groups = cloudMap.get("groups");
            if (groups instanceof List && !((List<?>) groups).isEmpty()) {
                return (List<?>) groups;
            }
            Object subs = cloudMap.get("subscriptions");
            if (subs instanceof List && !((List<?>) subs).isEmpty()) {
                return (List<?>) subs;
            }
            Object items = cloudMap.get("items");
            if (items instanceof List && !((List<?>) items).isEmpty()) {
                return (List<?>) items;
            }
        }
        return null;
    }

    private static Map<String, Object> normalizeCloudConsumerGroup(Map<?, ?> raw) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        String groupId = firstStringFromMap(raw,
                "ConsumerGroup", "groupId", "consumerGroupId", "ConsumerGroupName",
                "Group", "GroupId", "consumerId");
        String state = firstStringFromMap(raw, "State", "state", "Status", "status", "OnlineStatus");
        Integer memberCount = firstIntegerFromMap(raw,
                "ConsumerNum", "consumerNum", "memberCount", "MemberCount");
        Long lag = firstLongFromMap(raw,
                "ConsumerLag", "consumerLag", "lag", "totalLag", "readyCount", "totalDiff");
        List<String> onlineClients = extractClientIps(raw);
        if (memberCount == null && !onlineClients.isEmpty()) {
            memberCount = Integer.valueOf(onlineClients.size());
        }
        Boolean online = parseBooleanFromMap(raw, "IsOnline", "isOnline", "online", "Online");
        if (online == null) {
            if ("ONLINE".equalsIgnoreCase(state) || (state != null
                    && (state.contains("Stable") || state.contains("在线") || state.contains("正常")))) {
                online = Boolean.TRUE;
            } else if ("OFFLINE".equalsIgnoreCase(state) || "Empty".equalsIgnoreCase(state)
                    || "Dead".equalsIgnoreCase(state)) {
                online = Boolean.FALSE;
            } else if (memberCount != null) {
                online = Boolean.valueOf(memberCount.intValue() > 0);
            } else {
                online = Boolean.valueOf(!onlineClients.isEmpty());
            }
        }
        if (state == null) {
            state = Boolean.TRUE.equals(online) ? "ONLINE" : "OFFLINE";
        }
        item.put("groupId", groupId);
        item.put("state", state);
        item.put("online", online);
        if (memberCount != null) {
            item.put("memberCount", memberCount);
        }
        item.put("lag", lag);
        item.put("onlineClients", onlineClients);
        String consumeType = firstStringFromMap(raw, "ConsumeType", "consumeType");
        if (consumeType != null) {
            item.put("consumeType", consumeType);
        }
        String consumeModel = firstStringFromMap(raw, "ConsumeModel", "consumeModel", "MessageModel");
        if (consumeModel != null) {
            item.put("consumeModel", consumeModel);
        }
        String subString = firstStringFromMap(raw, "SubString", "subString");
        if (subString != null) {
            item.put("subString", subString);
        }
        String tps = firstStringFromMap(raw, "Tps", "tps", "consumeTps");
        if (tps != null) {
            item.put("consumeTps", tps);
        }
        return item;
    }

    private static List<String> extractClientIps(Map<?, ?> raw) {
        Set<String> ips = new LinkedHashSet<String>();
        if (raw == null) {
            return new ArrayList<String>();
        }
        String[] listKeys = {
                "onlineClients", "OnlineClients",
                "clientIps", "ClientIps",
                "clients", "Clients",
                "members", "Members",
                "connections", "Connections"
        };
        for (String key : listKeys) {
            Object val = raw.get(key);
            if (val instanceof List) {
                for (Object elem : (List<?>) val) {
                    if (elem instanceof Map) {
                        String addr = firstStringFromMap((Map<?, ?>) elem,
                                "ClientIp", "clientIp", "ClientAddr", "clientAddr",
                                "ClientHost", "clientHost", "hostname", "ip", "address");
                        addNormalizedClientIp(ips, addr);
                    } else if (elem != null) {
                        addNormalizedClientIp(ips, String.valueOf(elem));
                    }
                }
            } else if (val instanceof String) {
                parseClientIpsFromCell((String) val, ips);
            }
        }
        String directIp = firstStringFromMap(raw, "ClientIp", "clientIp", "ClientAddr", "ClientHost");
        addNormalizedClientIp(ips, directIp);
        return new ArrayList<String>(ips);
    }

    private static void parseClientIpsFromCell(String cell, Set<String> target) {
        if (cell == null) {
            return;
        }
        String trimmed = cell.trim();
        if (trimmed.isEmpty() || "—".equals(trimmed) || "-".equals(trimmed) || "无".equals(trimmed)) {
            return;
        }
        String[] parts = trimmed.split("[,;\\s]+");
        for (String part : parts) {
            addNormalizedClientIp(target, part);
        }
    }

    private static void addNormalizedClientIp(Set<String> target, String raw) {
        if (raw == null) {
            return;
        }
        String s = raw.trim();
        if (s.startsWith("/")) {
            s = s.substring(1).trim();
        }
        if (!s.isEmpty() && !"—".equals(s) && !"-".equals(s) && !"null".equalsIgnoreCase(s)) {
            target.add(s);
        }
    }

    public static String firstNonBlankString(String... values) {
        if (values == null) {
            return null;
        }
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) {
                return v.trim();
            }
        }
        return null;
    }

    public static String firstStringFromMap(Map<?, ?> map, String... keys) {
        if (map == null || keys == null) {
            return null;
        }
        for (String key : keys) {
            Object val = map.get(key);
            if (val != null) {
                String text = String.valueOf(val).trim();
                if (!text.isEmpty() && !"null".equalsIgnoreCase(text)) {
                    return text;
                }
            }
        }
        return null;
    }

    public static Integer firstIntegerFromMap(Map<?, ?> map, String... keys) {
        Long val = firstLongFromMap(map, keys);
        if (val == null) {
            return null;
        }
        return val.longValue() > Integer.MAX_VALUE
                ? Integer.valueOf(Integer.MAX_VALUE) : Integer.valueOf(val.intValue());
    }

    public static Long firstLongFromMap(Map<?, ?> map, String... keys) {
        if (map == null || keys == null) {
            return null;
        }
        for (String key : keys) {
            Object val = map.get(key);
            if (val instanceof Number) {
                return Long.valueOf(((Number) val).longValue());
            }
            if (val != null) {
                Long parsed = parseCountLong(String.valueOf(val));
                if (parsed != null) {
                    return parsed;
                }
            }
        }
        return null;
    }

    public static Boolean parseBooleanFromMap(Map<?, ?> map, String... keys) {
        if (map == null || keys == null) {
            return null;
        }
        for (String key : keys) {
            Object val = map.get(key);
            if (val instanceof Boolean) {
                return (Boolean) val;
            }
            if (val instanceof String) {
                String s = ((String) val).trim();
                if ("true".equalsIgnoreCase(s)) {
                    return Boolean.TRUE;
                }
                if ("false".equalsIgnoreCase(s)) {
                    return Boolean.FALSE;
                }
            }
        }
        return null;
    }

    private static List<Map<String, Object>> parseConsumerGroupTable(
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section) {
        List<Map<String, Object>> groups = new ArrayList<Map<String, Object>>();
        List<String> cols = section.getColumns();
        List<List<String>> rows = section.getRows();
        if (rows == null) {
            return groups;
        }
        for (List<String> row : rows) {
            if (row == null || row.isEmpty()) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            String groupId = row.get(0);
            item.put("groupId", groupId);
            String state = null;
            Integer memberCount = null;
            Long lag = null;
            String consumeTps = null;
            String lastTime = null;
            Set<String> onlineClients = new LinkedHashSet<String>();
            for (int i = 0; i < row.size(); i++) {
                String col = cols != null && i < cols.size() ? cols.get(i) : null;
                String cell = row.get(i);
                if (col == null) {
                    continue;
                }
                String lowerCol = col.toLowerCase(java.util.Locale.ROOT);
                if (col.contains("状态")) {
                    state = cell;
                } else if (col.contains("客户端") || col.contains("实例地址")
                        || lowerCol.contains("client") || lowerCol.contains("ip")
                        || lowerCol.contains("host")) {
                    parseClientIpsFromCell(cell, onlineClients);
                } else if (col.contains("成员") || col.contains("在线")) {
                    memberCount = parseFirstInteger(cell);
                } else if (col.contains("堆积") || lowerCol.contains("lag")) {
                    lag = parseCountLong(cell);
                } else if (col.contains("分区") || col.contains("队列")) {
                    item.put("committedPartitions", parseFirstInteger(cell));
                } else if (lowerCol.contains("tps")) {
                    consumeTps = cell;
                    item.put("consumeTps", cell);
                } else if (col.contains("时间")) {
                    lastTime = cell;
                }
            }
            if (memberCount == null && !onlineClients.isEmpty()) {
                memberCount = Integer.valueOf(onlineClients.size());
            }
            boolean activeTps = false;
            if (consumeTps != null && !consumeTps.trim().isEmpty()) {
                try {
                    String num = consumeTps.replaceAll("[^0-9.]", "");
                    activeTps = !num.isEmpty() && Double.parseDouble(num) > 0.0;
                } catch (NumberFormatException ignored) {
                    activeTps = false;
                }
            }
            boolean online;
            if (memberCount != null) {
                online = memberCount.intValue() > 0;
            } else if (state != null) {
                online = state.contains("Stable") || state.contains("在线")
                        || state.contains("正常") || "ONLINE".equalsIgnoreCase(state.trim());
            } else if (!onlineClients.isEmpty() || activeTps) {
                online = true;
            } else {
                online = lastTime != null && !lastTime.trim().isEmpty()
                        && !"—".equals(lastTime.trim()) && !"-".equals(lastTime.trim());
            }
            if (state == null) {
                state = online ? "ONLINE" : "OFFLINE";
            }
            item.put("state", state);
            if (memberCount != null) {
                item.put("memberCount", memberCount);
            }
            item.put("lag", lag);
            item.put("online", Boolean.valueOf(online));
            item.put("onlineClients", new ArrayList<String>(onlineClients));
            groups.add(item);
        }
        return groups;
    }

    private static String deriveTopicHealthStatus(
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel,
            Integer groupCount, Integer onlineCount, Long totalLag, String healthDetail) {
        if (panel == null && groupCount == null && onlineCount == null
                && totalLag == null && healthDetail == null) {
            return "UNKNOWN";
        }
        if (healthDetail != null && healthDetail.contains("不可达")) {
            return "DEGRADED";
        }
        if (groupCount != null && groupCount.intValue() == 0) {
            return "NO_CONSUMERS";
        }
        if (onlineCount != null && groupCount != null && groupCount.intValue() > 0 && onlineCount.intValue() == 0) {
            return "NO_ONLINE_CONSUMERS";
        }
        if (totalLag != null && totalLag.longValue() > 0L) {
            return "LAGGING";
        }
        if (groupCount != null && groupCount.intValue() > 0) {
            return "HEALTHY";
        }
        return "UNKNOWN";
    }

    public static Integer parseFirstInteger(String text) {
        Long val = parseCountLong(text);
        if (val == null) {
            return null;
        }
        return val.longValue() > Integer.MAX_VALUE ? Integer.valueOf(Integer.MAX_VALUE)
                : Integer.valueOf(val.intValue());
    }

    public static Long parseCountLong(String text) {
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        String cleaned = text.trim().replace(",", "");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(cleaned);
        if (!m.find()) {
            return null;
        }
        try {
            return Long.valueOf(Long.parseLong(m.group(1)));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }


    /**
     * 1) 一站式消费组健康诊断（infra_resources.consumer-group-inspect）：
     * 统一自建 Kafka/RocketMQ 实时面板、消费组定义与云 OpenAPI 视图，返回消费组健康状态、
     * 在线客户端 IP、订阅 Topic 清单、总堆积、Top 堆积分区/队列与安全脱敏托管连接。
     */
    public Object invokeConsumerGroupInspect(final McpPrincipal principal, Map<String, Object> args) {
        String resourceKey = trimToNullText(str(args, "resourceKey"));
        final String groupIdArg = trimToNullText(str(args, "groupId"));
        final String envFilter = trimToNullText(str(args, "environment"));
        final boolean refresh = bool(args, "refresh", false);
        final InfrastructureAccessScope scope = resourceActions.resourceScope(principal);

        if (resourceKey == null && groupIdArg == null) {
            throw McpException.invalidParams("请至少提供 resourceKey 或 groupId");
        }
        String resolvedKey = resourceKey;
        if (resolvedKey == null) {
            Object resolution = resolveResourceByName(
                    groupIdArg, InfrastructureResourceType.CONSUMER_GROUP, envFilter, null, scope);
            if (resolution instanceof Map) {
                return resolution;
            }
            resolvedKey = String.valueOf(resolution);
        }
        final String finalKey = resolvedKey;
        return resourceActions.translateCatalogException(finalKey, new java.util.function.Supplier<Object>() {
            @Override
            public Object get() {
                InfrastructureResourceDetailVO detail = services.resourceLocatorService.detail(finalKey, scope);
                String resolvedGroupId = detail != null && detail.getResource() != null
                        && detail.getResource().getResourceName() != null
                        ? detail.getResource().getResourceName() : groupIdArg;
                String productType = detail != null && detail.getResource() != null
                        && detail.getResource().getProductType() != null
                        ? detail.getResource().getProductType().name() : null;
                String resolvedEnv = envFilter != null ? envFilter : firstEnvironmentOf(detail);

                List<String> notes = new ArrayList<String>();
                io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel = null;
                try {
                    Object panelObj = resourceActions.detailPanelsCached(principal, finalKey, envFilter, refresh);
                    if (panelObj instanceof io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) {
                        panel = (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) panelObj;
                    }
                } catch (RuntimeException ex) {
                    notes.add("实时面板暂不可用（" + ex.getClass().getSimpleName() + "），已尝试定义与云视图补全");
                }

                String state = null;
                Integer memberCount = null;
                Long totalLag = null;
                String healthDetail = null;
                String consumeTps = null;
                Boolean onlineExplicit = null;
                Set<String> onlineClients = new LinkedHashSet<String>();
                Set<String> subscribedTopics = new LinkedHashSet<String>();
                List<Map<String, Object>> partitionLags = new ArrayList<Map<String, Object>>();

                if (panel != null && panel.getSections() != null) {
                    for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section
                            : panel.getSections()) {
                        if (section == null) {
                            continue;
                        }
                        if (section.getEntries() != null) {
                            for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Entry entry
                                    : section.getEntries()) {
                                if (entry == null || entry.getLabel() == null) {
                                    continue;
                                }
                                String lbl = entry.getLabel().trim();
                                String val = entry.getValue();
                                if (state == null && ("状态".equals(lbl) || "消费组状态".equals(lbl)
                                        || "在线状态".equals(lbl))) {
                                    state = trimToNullText(val);
                                } else if (memberCount == null && ("成员数".equals(lbl) || "在线成员".equals(lbl)
                                        || "在线成员数".equals(lbl) || "在线客户端数".equals(lbl)
                                        || "在线实例数".equals(lbl))) {
                                    memberCount = parseFirstInteger(val);
                                } else if (totalLag == null && ("总堆积".equals(lbl) || "消费总堆积".equals(lbl)
                                        || "堆积总数".equals(lbl) || "总延迟".equals(lbl))) {
                                    totalLag = parseCountLong(val);
                                } else if (consumeTps == null && (lbl.toLowerCase(Locale.ROOT).contains("tps"))) {
                                    consumeTps = trimToNullText(val);
                                } else if ("健康状态".equals(lbl) || "消费健康状态".equals(lbl)) {
                                    healthDetail = trimToNullText(val);
                                } else if ("在线客户端".equals(lbl) || "客户端 IP".equals(lbl)) {
                                    parseClientIpsFromCell(val, onlineClients);
                                } else if ("订阅 Topic".equals(lbl) || "订阅主题".equals(lbl)) {
                                    parseCommaTokens(val, subscribedTopics);
                                }
                            }
                        }
                        String secKey = section.getKey() == null ? "" : section.getKey().toLowerCase(Locale.ROOT);
                        if (section.getRows() != null && !section.getRows().isEmpty()) {
                            if ("members".equals(secKey) || "connections".equals(secKey) || "clients".equals(secKey)) {
                                parseConsumerMembersTable(section, onlineClients);
                            } else if ("topics".equals(secKey) || "subscriptions".equals(secKey)) {
                                parseConsumerTopicsTable(section, subscribedTopics);
                            } else if ("partitions".equals(secKey) || "queues".equals(secKey)
                                    || "offsets".equals(secKey)) {
                                parsePartitionLagTable(section, partitionLags, subscribedTopics, onlineClients);
                            }
                        }
                    }
                }

                // 消费组定义兜底（Kafka describeConsumerGroups 文本）
                boolean hasDefinition = false;
                if (panel == null || (state == null && totalLag == null && onlineClients.isEmpty())) {
                    try {
                        Object defObj = resourceActions.definitionCached(principal, "CONSUMER_GROUP_DETAIL", finalKey,
                                new java.util.function.Supplier<Object>() {
                                    @Override
                                    public Object get() {
                                        return services.resourceLocatorService.consumerGroupDetails(finalKey, scope);
                                    }
                                });
                        if (defObj instanceof io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO) {
                            String text = ((io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO) defObj)
                                    .getDefinitionText();
                            if (text != null && !text.trim().isEmpty()) {
                                hasDefinition = true;
                                for (String rawLine : text.split("\\r?\\n")) {
                                    int sep = rawLine.indexOf('=');
                                    if (sep < 0) {
                                        sep = rawLine.indexOf(':');
                                    }
                                    if (sep <= 0) {
                                        continue;
                                    }
                                    String k = rawLine.substring(0, sep).trim().toLowerCase(Locale.ROOT);
                                    String v = rawLine.substring(sep + 1).trim();
                                    if (v.isEmpty()) {
                                        continue;
                                    }
                                    if (state == null && (k.equals("state") || k.contains("状态"))) {
                                        state = v;
                                    } else if (memberCount == null && (k.contains("member") || k.contains("成员"))) {
                                        memberCount = parseFirstInteger(v);
                                    } else if (totalLag == null && (k.contains("lag") || k.contains("堆积"))) {
                                        totalLag = parseCountLong(v);
                                    } else if (k.contains("client") || k.contains("host") || k.contains("ip")) {
                                        parseClientIpsFromCell(v, onlineClients);
                                    } else if (k.contains("topic")) {
                                        parseCommaTokens(v, subscribedTopics);
                                    }
                                }
                            }
                        }
                    } catch (RuntimeException ignored) {
                        // 定义端点非必填，静默降级
                    }
                }

                // 云 OpenAPI 消费组实时视图补全
                boolean cloudAvailable = false;
                if (services.resourceCloudDetailService != null && resolvedGroupId != null
                        && (panel == null || onlineClients.isEmpty() || subscribedTopics.isEmpty()
                                || partitionLags.isEmpty() || totalLag == null)) {
                    try {
                        Object cloudObj = services.resourceCloudDetailService.detail(
                                finalKey, "consumer-detail", null, resolvedGroupId, null, null, envFilter, scope);
                        if (cloudObj instanceof Map) {
                            Map<?, ?> cloudMap = (Map<?, ?>) cloudObj;
                            Object avail = cloudMap.get("available");
                            Map<?, ?> viewMap = cloudMap.get("view") instanceof Map
                                    ? (Map<?, ?>) cloudMap.get("view") : null;
                            if (Boolean.TRUE.equals(avail) || viewMap != null) {
                                cloudAvailable = true;
                            }
                            if (viewMap != null) {
                                if (viewMap.get("groupInfo") instanceof Map) {
                                    Map<?, ?> gi = (Map<?, ?>) viewMap.get("groupInfo");
                                    if (state == null) {
                                        state = firstStringFromMap(gi, "State", "state", "Status", "status", "OnlineStatus");
                                    }
                                    if (onlineExplicit == null) {
                                        onlineExplicit = parseBooleanFromMap(gi, "Online", "online", "IsOnline");
                                    }
                                    if (memberCount == null) {
                                        memberCount = firstIntegerFromMap(gi, "MemberCount", "memberCount",
                                                "ConsumerNum", "OnlineCount", "onlineCount", "ClientCount");
                                    }
                                    if (totalLag == null) {
                                        totalLag = firstLongFromMap(gi, "TotalLag", "totalLag", "ConsumerLag",
                                                "TotalReadyCount", "DiffTotal", "lag");
                                    }
                                    if (consumeTps == null) {
                                        consumeTps = firstStringFromMap(gi, "ConsumeTps", "Tps", "tps");
                                    }
                                }
                                extractCloudMembersIps(viewMap.get("members"), onlineClients);
                                extractCloudMembersIps(viewMap.get("clients"), onlineClients);
                                extractCloudMembersIps(viewMap.get("connections"), onlineClients);
                                extractCloudSubscribedTopics(viewMap.get("subscribedTopics"), subscribedTopics);
                                extractCloudSubscribedTopics(viewMap.get("topics"), subscribedTopics);
                                extractCloudSubscribedTopics(viewMap.get("topicLag"), subscribedTopics);
                                extractCloudSubscribedTopics(viewMap.get("subscriptions"), subscribedTopics);
                                if (partitionLags.isEmpty()) {
                                    extractCloudPartitionLags(viewMap.get("partitionLag"), partitionLags,
                                            subscribedTopics, onlineClients);
                                    extractCloudPartitionLags(viewMap.get("queueLag"), partitionLags,
                                            subscribedTopics, onlineClients);
                                    extractCloudPartitionLags(viewMap.get("offsets"), partitionLags,
                                            subscribedTopics, onlineClients);
                                }
                                if (cloudAvailable) {
                                    notes.add("部分消费组指标补充自云 OpenAPI 实时视图");
                                }
                            }
                        }
                    } catch (RuntimeException ignored) {
                        // 云视图失败不阻断诊断
                    }
                }

                // 汇总 Top 堆积分区/队列
                Collections.sort(partitionLags, new Comparator<Map<String, Object>>() {
                    @Override
                    public int compare(Map<String, Object> a, Map<String, Object> b) {
                        long la = a.get("lag") instanceof Number ? ((Number) a.get("lag")).longValue() : -1L;
                        long lb = b.get("lag") instanceof Number ? ((Number) b.get("lag")).longValue() : -1L;
                        if (lb != la) {
                            return lb > la ? 1 : -1;
                        }
                        String ta = a.get("topic") == null ? "" : String.valueOf(a.get("topic"));
                        String tb = b.get("topic") == null ? "" : String.valueOf(b.get("topic"));
                        return ta.compareTo(tb);
                    }
                });
                List<Map<String, Object>> topLagging = partitionLags.size() > MAX_TOP_LAGGING_PARTITIONS
                        ? new ArrayList<Map<String, Object>>(partitionLags.subList(0, MAX_TOP_LAGGING_PARTITIONS))
                        : partitionLags;

                if (totalLag == null && !partitionLags.isEmpty()) {
                    long sum = 0L;
                    boolean any = false;
                    for (Map<String, Object> row : partitionLags) {
                        if (row.get("lag") instanceof Number) {
                            sum += Math.max(0L, ((Number) row.get("lag")).longValue());
                            any = true;
                        }
                    }
                    if (any) {
                        totalLag = Long.valueOf(sum);
                    }
                }
                if (memberCount == null && !onlineClients.isEmpty()) {
                    memberCount = Integer.valueOf(onlineClients.size());
                }
                boolean online;
                if (onlineExplicit != null) {
                    online = onlineExplicit.booleanValue();
                } else if (memberCount != null) {
                    online = memberCount.intValue() > 0;
                } else if (!onlineClients.isEmpty()) {
                    online = true;
                } else if (state != null) {
                    String upper = state.toUpperCase(Locale.ROOT);
                    online = upper.contains("STABLE") || upper.contains("ONLINE")
                            || state.contains("在线") || state.contains("正常");
                } else {
                    online = false;
                }
                if (state == null && (panel != null || cloudAvailable || hasDefinition)) {
                    state = online ? "ONLINE" : "OFFLINE";
                }
                String healthStatus;
                if (panel == null && !cloudAvailable && !hasDefinition && state == null && totalLag == null) {
                    healthStatus = "UNKNOWN";
                } else if (healthDetail != null && healthDetail.contains("不可达")) {
                    healthStatus = "DEGRADED";
                } else if (!online) {
                    healthStatus = "OFFLINE";
                } else if (totalLag != null && totalLag.longValue() > 0L) {
                    healthStatus = "LAGGING";
                } else {
                    healthStatus = "HEALTHY";
                }

                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("resourceKey", finalKey);
                out.put("groupId", resolvedGroupId);
                out.put("productType", productType);
                out.put("environment", resolvedEnv);
                out.put("healthStatus", healthStatus);
                out.put("state", state);
                out.put("online", Boolean.valueOf(online));
                out.put("memberCount", memberCount);
                out.put("onlineClients", new ArrayList<String>(onlineClients));
                List<String> topicList = new ArrayList<String>(subscribedTopics);
                out.put("subscribedTopics", topicList);
                out.put("subscribedTopicCount", Integer.valueOf(topicList.size()));
                out.put("totalLag", totalLag);
                out.put("topLaggingPartitions", topLagging);
                out.put("totalPartitionCount", Integer.valueOf(partitionLags.size()));
                out.put("hosting", safeHostingSummary(detail, envFilter));
                out.put("connections", safeRelatedConnections(principal, detail, "consumer-group-inspect"));
                out.put("panelSource", panel == null ? null : panel.getPanelKind());
                out.put("cloudAvailable", Boolean.valueOf(cloudAvailable));
                if (healthDetail != null) {
                    out.put("healthDetail", healthDetail);
                }
                if (consumeTps != null) {
                    out.put("consumeTps", consumeTps);
                }
                if (!notes.isEmpty()) {
                    out.put("notes", notes);
                }
                return out;
            }
        });
    }

    /**
     * 2) 跨环境 / 跨结构变体表结构并行 Diff（infra_resources.table-schema-diff）：
     * 严格只读，透传 InfrastructureCancelContext 并行拉取左右两侧 tableMetadata，
     * 返回 columnDiff/indexDiff/rowCountDiff/storageBytesDiff/identical 与有界 ddlDiff。
     */

    public static void parseCommaTokens(String text, Set<String> target) {
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        String[] parts = text.split("[,;、\\s]+");
        for (String p : parts) {
            String t = trimToNullText(p);
            if (t != null && !"—".equals(t) && !"-".equals(t)) {
                target.add(t);
            }
        }
    }

    private static void parseConsumerMembersTable(
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section,
            Set<String> onlineClients) {
        List<String> cols = section.getColumns();
        for (List<String> row : section.getRows()) {
            if (row == null || row.isEmpty()) {
                continue;
            }
            boolean foundIp = false;
            for (int i = 0; i < row.size(); i++) {
                String col = cols != null && i < cols.size() ? cols.get(i) : "";
                String lc = col == null ? "" : col.toLowerCase(Locale.ROOT);
                String cell = row.get(i);
                if (col != null && (col.contains("地址") || col.contains("客户端") || col.contains("主机")
                        || lc.contains("ip") || lc.contains("host") || lc.contains("addr"))) {
                    int before = onlineClients.size();
                    parseClientIpsFromCell(cell, onlineClients);
                    if (onlineClients.size() > before) {
                        foundIp = true;
                    }
                }
            }
            if (!foundIp && row.size() == 1) {
                parseClientIpsFromCell(row.get(0), onlineClients);
            }
        }
    }

    private static void parseConsumerTopicsTable(
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section,
            Set<String> subscribedTopics) {
        List<String> cols = section.getColumns();
        for (List<String> row : section.getRows()) {
            if (row == null || row.isEmpty()) {
                continue;
            }
            String topic = null;
            for (int i = 0; i < row.size(); i++) {
                String col = cols != null && i < cols.size() ? cols.get(i) : "";
                String lc = col == null ? "" : col.toLowerCase(Locale.ROOT);
                if (col != null && (col.contains("主题") || lc.contains("topic"))) {
                    topic = trimToNullText(row.get(i));
                    break;
                }
            }
            if (topic == null) {
                topic = trimToNullText(row.get(0));
            }
            if (topic != null && !"—".equals(topic) && !"-".equals(topic)) {
                subscribedTopics.add(topic);
            }
        }
    }

    private static void parsePartitionLagTable(
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section,
            List<Map<String, Object>> partitionLags,
            Set<String> subscribedTopics,
            Set<String> onlineClients) {
        List<String> cols = section.getColumns();
        for (List<String> row : section.getRows()) {
            if (row == null || row.isEmpty()) {
                continue;
            }
            String topic = null;
            String partition = null;
            Long brokerOffset = null;
            Long consumerOffset = null;
            Long lag = null;
            String clientIp = null;
            for (int i = 0; i < row.size(); i++) {
                String col = cols != null && i < cols.size() ? cols.get(i) : "";
                String lc = col == null ? "" : col.toLowerCase(Locale.ROOT);
                String cell = trimToNullText(row.get(i));
                if (cell == null) {
                    continue;
                }
                if (topic == null && (col.contains("主题") || lc.contains("topic"))) {
                    topic = cell;
                } else if (partition == null && (col.contains("分区") || col.contains("队列")
                        || lc.contains("partition") || lc.contains("queue"))) {
                    partition = cell;
                } else if (lag == null && (col.contains("堆积") || lc.contains("lag") || lc.contains("diff"))) {
                    lag = parseCountLong(cell);
                } else if (brokerOffset == null && (col.contains("最新") || col.contains("最大")
                        || lc.contains("broker") || lc.contains("end") || lc.contains("log"))) {
                    brokerOffset = parseCountLong(cell);
                } else if (consumerOffset == null && (col.contains("消费位点") || col.contains("提交")
                        || lc.contains("consumer") || lc.contains("current") || lc.contains("commit"))) {
                    consumerOffset = parseCountLong(cell);
                } else if (clientIp == null && (col.contains("客户端") || col.contains("地址")
                        || lc.contains("client") || lc.contains("ip") || lc.contains("host"))) {
                    clientIp = cell.startsWith("/") ? cell.substring(1).trim() : cell;
                }
            }
            if (topic != null) {
                subscribedTopics.add(topic);
            }
            if (clientIp != null) {
                parseClientIpsFromCell(clientIp, onlineClients);
            }
            if (topic != null || partition != null || lag != null) {
                Map<String, Object> item = new LinkedHashMap<String, Object>();
                if (topic != null) {
                    item.put("topic", topic);
                }
                if (partition != null) {
                    item.put("partition", partition);
                }
                if (consumerOffset != null) {
                    item.put("consumerOffset", consumerOffset);
                }
                if (brokerOffset != null) {
                    item.put("brokerOffset", brokerOffset);
                }
                item.put("lag", lag);
                if (clientIp != null) {
                    item.put("clientIp", clientIp);
                }
                partitionLags.add(item);
            }
        }
    }

    private static void extractCloudMembersIps(Object rawMembers, Set<String> target) {
        if (!(rawMembers instanceof List)) {
            return;
        }
        for (Object item : (List<?>) rawMembers) {
            if (item instanceof Map) {
                Map<?, ?> m = (Map<?, ?>) item;
                String ip = firstStringFromMap(m, "ClientIp", "clientIp", "ClientAddr", "clientAddr",
                        "ClientHost", "clientHost", "Host", "host", "Ip", "ip", "Address", "address");
                if (ip != null) {
                    addNormalizedClientIp(target, ip);
                }
            } else if (item != null) {
                addNormalizedClientIp(target, String.valueOf(item));
            }
        }
    }

    private static void extractCloudSubscribedTopics(Object rawTopics, Set<String> target) {
        if (!(rawTopics instanceof List)) {
            return;
        }
        for (Object item : (List<?>) rawTopics) {
            if (item instanceof Map) {
                Map<?, ?> m = (Map<?, ?>) item;
                String topic = firstStringFromMap(m, "TopicName", "topicName", "Topic", "topic");
                if (topic != null) {
                    target.add(topic);
                }
            } else if (item != null) {
                String t = trimToNullText(String.valueOf(item));
                if (t != null) {
                    target.add(t);
                }
            }
        }
    }

    private static void extractCloudPartitionLags(
            Object rawList,
            List<Map<String, Object>> partitionLags,
            Set<String> subscribedTopics,
            Set<String> onlineClients) {
        if (!(rawList instanceof List)) {
            return;
        }
        for (Object item : (List<?>) rawList) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) item;
            String topic = firstStringFromMap(m, "TopicName", "topicName", "Topic", "topic");
            String partition = firstStringFromMap(m, "Partition", "partition", "QueueId", "queueId", "BrokerQueue");
            Long lag = firstLongFromMap(m, "ConsumerLag", "lag", "Lag", "Diff", "ReadyCount", "InflightCount");
            Long brokerOffset = firstLongFromMap(m, "BrokerOffset", "brokerOffset", "LogEndOffset", "MaxOffset");
            Long consumerOffset = firstLongFromMap(m, "ConsumerOffset", "consumerOffset", "CommittedOffset");
            String clientIp = firstStringFromMap(m, "ClientIp", "clientIp", "ClientHost", "Host");
            if (topic != null) {
                subscribedTopics.add(topic);
            }
            if (clientIp != null) {
                addNormalizedClientIp(onlineClients, clientIp);
            }
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            if (topic != null) {
                row.put("topic", topic);
            }
            if (partition != null) {
                row.put("partition", partition);
            }
            if (consumerOffset != null) {
                row.put("consumerOffset", consumerOffset);
            }
            if (brokerOffset != null) {
                row.put("brokerOffset", brokerOffset);
            }
            row.put("lag", lag);
            if (clientIp != null) {
                row.put("clientIp", clientIp.startsWith("/") ? clientIp.substring(1).trim() : clientIp);
            }
            partitionLags.add(row);
        }
    }

}

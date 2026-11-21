package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * {@code resources/read} 的实现：把 {@code infra://…} 映射到三中心的**只读**查询；
 * 2026-11-19 刀2 起 {@code infra://configs/<namespaceId>/<dataId>} 模板另走配置中心
 * 原文读取（见 {@link #configContent}——守卫全部复用工具面 get-config 的链，零旁路）。
 *
 * <h3>为什么读全放行、却仍要权限串</h3>
 * §4.1 的一句话是「读全部放行（含生产只读观测），写永不出生产」——它说的是
 * **生产写禁令不约束读**，不是「MCP key 无需权限」。所以这里照旧校验
 * {@code infra:connection:view} / {@code infra:resource-locator:view}：
 * 放松权限串就是给外部客户端开一个绕过宿主授权的后门（P3 明确不许放松）。
 *
 * <h3>秘钥明文永远不进资源（结构性保证）</h3>
 * 所有出参都是**白名单式组装的 Map**，不是把 VO 整体序列化。理由：
 * {@code InfrastructureConnectionVO} 里的 {@code detailFields} 是解析产物的自由 Map，
 * 今天不含凭据不代表明天不含——整体序列化意味着「有人往 VO 加了个字段」就等于
 * 「它自动出现在 MCP 资源面」，那是一类没人会 review 到的泄漏。
 * 白名单之外还叠了一道 {@link #sanitize} 兜底（去掉 password/secret/token 之类的键），
 * 因为白名单里也包含自由 Map（{@code safeAttributes}）。
 *
 * <h3>单连接为什么是「先搜后精确匹配」</h3>
 * {@code InfrastructureConnectionService} 没有按 id 取单条的方法（只有 list/refresh/
 * verificationHistory/reveal/copy）。这里用 {@code keyword=connectionId} 搜一页再
 * 精确比对：命中不了就报「资源不存在」，**绝不猜**——猜错会把 A 连接的详情当成 B 返回，
 * 那是比 404 严重得多的错误。分页大小固定 100，够覆盖正常连接规模。
 */
public class McpResourceReader {

    /** 单次读取的行数上限：资源面是排障入口，不是导出通道。 */
    static final int MAX_PAGE_SIZE = 200;
    static final int DEFAULT_PAGE_SIZE = 50;
    /** 单连接精确查找时取多少条候选（见类注释）。 */
    static final int LOOKUP_PAGE_SIZE = 100;

    /** 敏感键名片段：白名单之外的最后一道筛（大小写与分隔符均不敏感，见 isSensitiveKey）。 */
    private static final Set<String> SECRET_KEY_PARTS = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList(
                    "password", "passwd", "pwd", "secret", "token", "apikey",
                    "accesskey", "privatekey", "credential",
                    "authorization", "cookie")));

    private final InfrastructureConnectionService connectionService;
    private final InfrastructureResourceLocatorService resourceLocatorService;
    private final InfrastructurePlatformLinkService platformLinkService;
    /**
     * 服务配置中心（2026-11-19 刀2：{@code infra://configs/*} 模板读取）。
     * 可为 null（未装配/沿用旧构造器）——此时该模板读分支明确报「未装配」
     * 而不是空内容：空内容会被模型当成「配置真的不存在」。
     */
    private final InfrastructureConfigCenterService configCenterService;
    private final ObjectMapper objectMapper;

    public McpResourceReader(InfrastructureConnectionService connectionService,
                             InfrastructureResourceLocatorService resourceLocatorService,
                             InfrastructurePlatformLinkService platformLinkService,
                             ObjectMapper objectMapper) {
        this(connectionService, resourceLocatorService, platformLinkService, null, objectMapper);
    }

    public McpResourceReader(InfrastructureConnectionService connectionService,
                             InfrastructureResourceLocatorService resourceLocatorService,
                             InfrastructurePlatformLinkService platformLinkService,
                             InfrastructureConfigCenterService configCenterService,
                             ObjectMapper objectMapper) {
        this.connectionService = connectionService;
        this.resourceLocatorService = resourceLocatorService;
        this.platformLinkService = platformLinkService;
        this.configCenterService = configCenterService;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
    }

    /**
     * 读一个资源 URI。
     *
     * @return MCP 形状的 {@code contents} 包装（{@code resultType} 已随 2026-11-21 协议净化移除）
     * @throws McpException 未知 URI（-32002）、缺权限（-32003）、模块未装配（-32003）
     */
    public Map<String, Object> read(McpPrincipal principal, String uri) {
        // 权限与路由判定一律用**去掉查询串**的 path：
        // infra://connections?keyword=x 仍然是 infra://connections 这个资源，
        // 拿带 ? 的原串去比对会把它判成「未知 URI」（-32002），而那是个假故障。
        String path = stripQuery(uri);
        String permission = McpResourceRegistry.requiredPermission(path);
        if (permission == null) {
            throw McpException.resourceNotFound(uri);
        }
        if (principal == null || !principal.hasPermission(permission)) {
            throw McpException.forbidden("读取资源 " + path + " 需要权限 " + permission);
        }

        Object payload;
        if (McpResourceRegistry.CONNECTIONS.equals(path)) {
            payload = connections(principal, query(uri));
        } else if (McpResourceRegistry.PLATFORM_LINKS.equals(path)) {
            payload = platformLinks();
        } else if (McpResourceRegistry.RESOURCES.equals(path)) {
            payload = resourceSearch(query(uri));
        } else if (McpResourceRegistry.connectionId(path) != null) {
            payload = connection(principal, McpResourceRegistry.connectionId(path));
        } else if (McpResourceRegistry.resourceKey(path) != null) {
            payload = resourceDetail(principal, McpResourceRegistry.resourceKey(path));
        } else if (McpResourceRegistry.configRef(path) != null) {
            // 配置原文的 contents 形态与其它资源不同（text=原文本身、mimeType 按 format），
            // 不能套进下面的 JSON 包装——直接构好 result 返回
            return configContent(principal, uri, path);
        } else {
            throw McpException.resourceNotFound(uri);
        }

        Map<String, Object> content = new LinkedHashMap<String, Object>();
        content.put("uri", uri);
        content.put("mimeType", "application/json");
        content.put("text", serialize(payload));
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("contents", Collections.singletonList(content));
        return result;
    }

    // ───────────────────────── 三中心 ─────────────────────────

    private Map<String, Object> connections(McpPrincipal principal, Map<String, String> query) {
        if (connectionService == null) {
            throw McpException.forbidden("连接中心模块未装配（infrastructure.enabled=false 时不装配）："
                    + "资源 infra://connections 不可用");
        }
        InfrastructureConnectionQuery request = new InfrastructureConnectionQuery();
        request.setKeyword(query.get("keyword"));
        request.setPageNum(intParam(query, "pageNum", 1));
        request.setPageSize(intParam(query, "pageSize", DEFAULT_PAGE_SIZE));
        InfrastructureConnectionListVO list = connectionService.list(request);
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        if (list != null && list.getRecords() != null) {
            for (InfrastructureConnectionVO record : list.getRecords()) {
                rows.add(connectionRow(record, credentialPolicy(principal)));
            }
        }
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("center", "connections");
        payload.put("total", Long.valueOf(list == null ? rows.size() : list.getTotal()));
        payload.put("returned", Integer.valueOf(rows.size()));
        payload.put("items", rows);
        // 2026-11-20 G6：回显凭据口径——受限档行内 endpointSummary/principalSummary 为 null，
        // agent 不回显口径就无法区分「无权看」与「没有」（工具面信封 2026-11-20 起已带，此处补齐）。
        // 2026-11-21 策略化：口径从 policy 读出（单一事实源）；allowlist/namespaces 摘要
        // 不进资源面信封（键集保持最小，台账查询走 infra_mcp_admin.keys-get）。
        payload.put("credentialScope", credentialPolicy(principal).getCredentialScope().wireName());
        return payload;
    }

    private Map<String, Object> connection(McpPrincipal principal, String connectionId) {
        if (connectionService == null) {
            throw McpException.forbidden("连接中心模块未装配：资源 " + McpResourceRegistry.CONNECTIONS
                    + "/{connectionId} 不可用");
        }
        InfrastructureConnectionQuery request = new InfrastructureConnectionQuery();
        request.setKeyword(connectionId);
        request.setPageNum(1);
        request.setPageSize(LOOKUP_PAGE_SIZE);
        InfrastructureConnectionListVO list = connectionService.list(request);
        InfrastructureConnectionVO matched = null;
        if (list != null && list.getRecords() != null) {
            for (InfrastructureConnectionVO record : list.getRecords()) {
                if (connectionId.equals(record.getConnectionId())) {
                    matched = record;
                    break;
                }
            }
        }
        if (matched == null) {
            throw McpException.resourceNotFound(McpResourceRegistry.CONNECTIONS + "/" + connectionId);
        }
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("center", "connections");
        payload.put("item", connectionRow(matched, credentialPolicy(principal)));
        // 2026-11-20 G6：单连接资源同款口径回显（理由同 connections 列表资源）。
        payload.put("credentialScope", credentialPolicy(principal).getCredentialScope().wireName());
        return payload;
    }

    private Map<String, Object> resourceSearch(Map<String, String> query) {
        if (resourceLocatorService == null) {
            throw McpException.forbidden("资源目录模块未装配：资源 " + McpResourceRegistry.RESOURCES
                    + " 不可用");
        }
        InfrastructureResourceQuery request = new InfrastructureResourceQuery();
        request.setKeyword(query.get("keyword"));
        request.setPageNum(intParam(query, "pageNum", 1));
        request.setPageSize(intParam(query, "pageSize", DEFAULT_PAGE_SIZE));
        PageResult<InfrastructureResourceGroupVO> page =
                resourceLocatorService.search(request, scope(null));
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        if (page != null && page.getRecords() != null) {
            for (InfrastructureResourceGroupVO group : page.getRecords()) {
                rows.add(resourceRow(group));
            }
        }
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("center", "resources");
        payload.put("total", Long.valueOf(page == null ? rows.size() : page.getTotal()));
        payload.put("returned", Integer.valueOf(rows.size()));
        payload.put("items", rows);
        return payload;
    }

    private Map<String, Object> resourceDetail(McpPrincipal principal, String resourceKey) {
        if (resourceLocatorService == null) {
            throw McpException.forbidden("资源目录模块未装配：资源 " + McpResourceRegistry.RESOURCES
                    + "/{resourceKey} 不可用");
        }
        InfrastructureResourceDetailVO detail = resourceLocatorService.detail(resourceKey, scope(principal));
        if (detail == null || detail.getResource() == null) {
            throw McpException.resourceNotFound(McpResourceRegistry.RESOURCES + "/" + resourceKey);
        }
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("center", "resources");
        payload.put("item", resourceRow(detail.getResource()));
        List<Map<String, Object>> locations = new ArrayList<Map<String, Object>>();
        if (detail.getLocations() != null) {
            for (InfrastructureResourceLocationVO location : detail.getLocations()) {
                locations.add(locationRow(location));
            }
        }
        payload.put("locations", locations);
        return payload;
    }

    private Map<String, Object> platformLinks() {
        if (platformLinkService == null) {
            throw McpException.forbidden("平台链接模块未装配：资源 " + McpResourceRegistry.PLATFORM_LINKS
                    + " 不可用");
        }
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        for (InfrastructurePlatformLinkVO link : platformLinkService.list()) {
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("id", link.getId());
            row.put("platformGroup", link.getPlatformGroup());
            row.put("linkName", link.getLinkName());
            row.put("environment", link.getEnvironment());
            row.put("url", link.getUrl());
            row.put("account", link.getAccount());
            // VO 结构上就没有 secret 字段（只有 hasSecret 布尔位），此处照抄该口径
            row.put("hasSecret", Boolean.valueOf(link.isHasSecret()));
            row.put("remark", link.getRemark());
            row.put("sortNo", link.getSortNo());
            row.put("updatedBy", link.getUpdatedBy());
            row.put("updatedAt", link.getUpdatedAt() == null ? null : link.getUpdatedAt().toString());
            rows.add(row);
        }
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("center", "platform-links");
        payload.put("returned", Integer.valueOf(rows.size()));
        payload.put("items", rows);
        return payload;
    }

    // ───────────────────────── 配置原文（刀2：模板面） ─────────────────────────

    /**
     * {@code infra://configs/<namespaceId>/<dataId>?group=…}：取单份配置原文。
     *
     * <p><b>守卫零旁路</b>：可见命名空间、group 白名单、原文脱敏（生产命名空间默认打码）、
     * 超长截断全部发生在 {@link InfrastructureConfigCenterService#getConfig} 内部——
     * 这里只做模板变量解析与形态转换，绝不自己绕到数据面。权限门（infra:config:view）
     * 已由 {@link #read} 的通用 {@code requiredPermission} 分支把住，与工具面
     * {@code infra_config_center.get-config} 同一权限串、同一条链。
     *
     * <p><b>2026-11-20 G1</b>：服务层只对生产命名空间脱敏，非生产原文的 {@code passwd=}
     * 明文会原样出参——受限凭据档（非 full）在本层再叠一道口径脱敏（复用
     * {@link McpToolInvoker#maskedConfigContent}，工具面与资源面同一实现，防止两处口径漂移）。
     *
     * <p>服务侧守卫拒绝（不可见命名空间 / 白名单外分组 / 读不到）一律翻译成
     * {@code -32002 资源不存在}：服务侧刻意用「不存在」口径不泄露「存在但无权」，
     * 资源面翻译时保留这个纪律（多透露一个字就是旁路）。
     */
    private Map<String, Object> configContent(McpPrincipal principal, String uri, String path) {
        if (configCenterService == null) {
            throw McpException.forbidden("服务配置中心未装配（infrastructure.config-center.enabled=false"
                    + " 时不装配，或宿主未在 McpResourceReader 构造时传入该服务）：资源 "
                    + McpResourceRegistry.CONFIG_TEMPLATE + " 不可用");
        }
        String[] ref = McpResourceRegistry.configRef(path);
        String namespaceId = ref[0];
        String dataId = ref[1];
        // {?group} 是 RFC 6570 查询参数形态：实例化后挂在 URI 查询串上（?group=xxx）
        String group = query(uri).get("group");
        InfrastructureConfigContentVO vo;
        try {
            vo = McpToolInvoker.maskedConfigContent(principal,
                    configCenterService.getConfig(namespaceId, group, dataId));
        } catch (InfrastructureConfigCenterException ex) {
            throw McpException.resourceNotFound(uri + "（" + ex.getCode() + "）");
        }
        Map<String, Object> content = new LinkedHashMap<String, Object>();
        content.put("uri", uri);
        content.put("mimeType", configMimeType(vo.getFormat()));
        // text 是配置原文本身（不是 JSON 包装）：资源面的语义就是「读文件原文」，
        // 客户端拿到的是可以直接 diff/落盘的文本
        content.put("text", vo.getContent());
        // truncated/masked 是 VO 契约里的两个「必须显式说明」位（见 VO 类注释），
        // 丢了它们读者会把截断当全文、把打码当原文——比缺字段严重得多的误导
        content.put("truncated", Boolean.valueOf(vo.isTruncated()));
        content.put("masked", Boolean.valueOf(vo.isMasked()));
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("contents", Collections.singletonList(content));
        return result;
    }

    /**
     * format（dataId 扩展名大写：YAML/PROPERTIES/JSON/UNKNOWN）→ MIME 类型。
     *
     * <p>properties 没有广为实现的专有 MIME（text/x-java-properties 只是惯例），
     * 用 text/plain 如实表达「文本」；UNKNOWN（无扩展名）同理。宁可粗一档，
     * 也不报一个客户端不会按它解析的类型。
     */
    static String configMimeType(String format) {
        if ("JSON".equals(format)) {
            return "application/json";
        }
        if ("YAML".equals(format)) {
            return "application/yaml";
        }
        return "text/plain";
    }

    // ───────────────────────── 白名单组装 ─────────────────────────

    /**
     * 连接行（白名单组装）。2026-11-20 起凭据坐标两键按调用方 key 的凭据口径裁剪
     * ——resources/read（infra://connections[/{id}]）与工具面 infra_connections.list
     * 是同一份连接数据，只裁工具面会让资源面变成绕过口径的后门。
     * 2026-11-21 策略化：裁剪入口升级为 {@link McpCredentialPolicy#applyTo}
     * （档位粗裁 ∩ allowlist 交集 + 摘要按族归零，与工具面同一实现——choke point，
     * 资源面不自拼第二套判定）；行组装读裁剪后副本的两摘要键。
     * detailFields 本就不在该白名单里，无需处理。
     *
     * <p><b>ns 作用域边界（诚实说明）</b>：policy.namespaces 只约束连接/配置两面的
     * **下钻动作**（工具面 infra_config_center 按 namespaceId 分派前判定、连接目录
     * query 下推）；资源面的连接列表/单连接是目录读取，不按 ns 过滤——与
     * McpCredentialPolicy 类注释的「资源面数据模型无 ns 列，不适用」同一条诚实边界。
     */
    private Map<String, Object> connectionRow(InfrastructureConnectionVO record,
                                              McpCredentialPolicy policy) {
        // 先过 policy 裁剪（副本）：endpointSummary/principalSummary 在受限档或
        // allowlist 族归零时已是 null，行组装照抄即得——两摘要的可见性判定只有 policy 一处。
        InfrastructureConnectionVO scoped = policy.applyTo(record);
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("connectionId", scoped.getConnectionId());
        row.put("displayName", scoped.getDisplayName());
        row.put("environment", scoped.getEnvironment());
        row.put("productType", scoped.getProductType());
        row.put("regionId", scoped.getRegionId());
        row.put("instanceName", scoped.getInstanceName());
        row.put("namespace", scoped.getNamespace());
        row.put("group", scoped.getGroup());
        row.put("dataId", scoped.getDataId());
        row.put("endpointSummary", scoped.getEndpointSummary());
        row.put("principalSummary", scoped.getPrincipalSummary());
        row.put("secretState", scoped.getSecretState() == null ? null : scoped.getSecretState().name());
        row.put("parseStatus", scoped.getParseStatus());
        row.put("connectivityStatus", scoped.getConnectivityStatus());
        row.put("healthState", scoped.getHealthState());
        row.put("architectureType", scoped.getArchitectureType());
        row.put("accessMode", scoped.getAccessMode());
        row.put("lastVerifiedAt",
                scoped.getLastVerifiedAt() == null ? null : scoped.getLastVerifiedAt().toString());
        row.put("latencyMs", scoped.getLatencyMs() == null ? null : scoped.getLatencyMs());
        row.put("stale", Boolean.valueOf(scoped.isStale()));
        return row;
    }

    private Map<String, Object> resourceRow(InfrastructureResourceGroupVO group) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("resourceKey", group.getResourceKey());
        row.put("resourceName", group.getResourceName());
        row.put("logicalResourceName", group.getLogicalResourceName());
        row.put("productType", name(group.getProductType()));
        row.put("resourceType", name(group.getResourceType()));
        row.put("environments", group.getEnvironments() == null
                ? new ArrayList<String>() : new ArrayList<String>(group.getEnvironments()));
        row.put("instanceCount", Integer.valueOf(group.getInstanceCount()));
        row.put("physicalResourceCount", Integer.valueOf(group.getPhysicalResourceCount()));
        row.put("structureStatus", name(group.getStructureStatus()));
        row.put("catalogStatus", group.getCatalogStatus());
        row.put("lastSeenAt", group.getLastSeenAt() == null ? null : group.getLastSeenAt().toString());
        return row;
    }

    private Map<String, Object> locationRow(InfrastructureResourceLocationVO location) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("resourceKey", location.getResourceKey());
        row.put("environment", location.getEnvironment());
        row.put("providerType", name(location.getProviderType()));
        row.put("productType", name(location.getProductType()));
        row.put("regionId", location.getRegionId());
        row.put("instanceName", location.getInstanceName());
        row.put("parentPath", location.getParentPath());
        row.put("namespace", location.getNamespace());
        row.put("group", location.getGroup());
        row.put("dataId", location.getDataId());
        // safeAttributes 上游已按产品白名单校验过，这里再叠一道键名兜底（见类注释）
        row.put("safeAttributes", sanitize(location.getSafeAttributes()));
        row.put("lastVerifiedAt",
                location.getLastVerifiedAt() == null ? null : location.getLastVerifiedAt().toString());
        return row;
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }

    /**
     * 自由 Map 的兜底脱敏：键名命中敏感片段的整条丢弃。
     *
     * <p>为什么丢弃而不是打码：资源面是给外部 AI 客户端读的，一个能看出「这里有密码」的
     * 掩码串仍然会诱导模型去追问它；而「键不存在」不会。
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> sanitize(Map<String, ?> source) {
        Map<String, Object> clean = new LinkedHashMap<String, Object>();
        if (source == null) {
            return clean;
        }
        for (Map.Entry<String, ?> entry : source.entrySet()) {
            if (isSensitiveKey(entry.getKey())) {
                continue;
            }
            Object value = entry.getValue();
            if (value instanceof Map) {
                clean.put(entry.getKey(), sanitize((Map<String, ?>) value));
            } else {
                clean.put(entry.getKey(), value);
            }
        }
        return clean;
    }

    /**
     * 敏感键判定。
     *
     * <p>归一化时**去掉分隔符**（{@code - _ . 空格}）：真实世界的键名同时存在
     * {@code api_key} / {@code apiKey} / {@code Api-Key} / {@code API KEY} 四种写法，
     * 只按一种形态匹配等于漏掉其余三种——而漏掉的那一种正是「没人注意到的泄漏」。
     */
    static boolean isSensitiveKey(String key) {
        if (key == null) {
            return false;
        }
        String normalized = key.toLowerCase(Locale.ROOT)
                .replace("-", "").replace("_", "").replace(".", "").replace(" ", "");
        for (String part : SECRET_KEY_PARTS) {
            if (normalized.contains(part)) {
                return true;
            }
        }
        return false;
    }

    // ───────────────────────── 小工具 ─────────────────────────

    /**
     * 调用方凭据策略（principal 为 null 的防御路径按 FULL_POLICY——与 McpPrincipal
     * 默认策略一致）。2026-11-21 从 scope 升级为整份 policy：出口只需持有一个对象
     * 就能完成连接行裁剪与口径回显（choke point，理由同 McpCredentialPolicy 类注释）。
     */
    private static McpCredentialPolicy credentialPolicy(McpPrincipal principal) {
        return principal == null ? McpCredentialPolicy.FULL_POLICY : principal.getCredentialPolicy();
    }

    private InfrastructureAccessScope scope(McpPrincipal principal) {
        boolean viewAllowed = principal == null || principal.hasPermission(McpResourceRegistry.RESOURCE_VIEW)
                || principal.hasPermission(McpResourceRegistry.CONNECTION_VIEW);
        boolean configAllowed = principal != null
                && principal.hasPermission("infra:resource-locator:config");
        return new InfrastructureAccessScope(viewAllowed, configAllowed);
    }

    private String serialize(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception ex) {
            throw McpException.internal("资源序列化失败：" + ex.getMessage());
        }
    }

    private static String stripQuery(String uri) {
        int index = uri.indexOf('?');
        return index < 0 ? uri : uri.substring(0, index);
    }

    /** 解析 {@code ?a=1&b=2}（只取白名单里的键，其余忽略）。 */
    static Map<String, String> query(String uri) {
        Map<String, String> query = new LinkedHashMap<String, String>();
        int index = uri == null ? -1 : uri.indexOf('?');
        if (index < 0 || index == uri.length() - 1) {
            return query;
        }
        String[] pairs = uri.substring(index + 1).split("&");
        for (String pair : pairs) {
            int equals = pair.indexOf('=');
            if (equals <= 0) {
                continue;
            }
            String key = pair.substring(0, equals);
            String value = decode(pair.substring(equals + 1));
            // group 是 infra://configs/* 模板的 {?group} 可选参数（刀2）；列表类资源
            // 不读它，出现在那里会被各自分支忽略——白名单收的是「资源面认识的键」
            if ("keyword".equals(key) || "pageNum".equals(key) || "pageSize".equals(key)
                    || "group".equals(key)) {
                query.put(key, value);
            }
        }
        return query;
    }

    private static String decode(String value) {
        try {
            return java.net.URLDecoder.decode(value, "UTF-8");
        } catch (Exception ex) {
            return value;
        }
    }

    private static int intParam(Map<String, String> query, String key, int fallback) {
        String raw = query.get(key);
        if (raw == null) {
            return fallback;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value < 1) {
                return fallback;
            }
            return Math.min(value, MAX_PAGE_SIZE);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}

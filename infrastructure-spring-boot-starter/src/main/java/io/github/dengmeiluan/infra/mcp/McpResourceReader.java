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
        // 2026-11-22 波14 W-J1：工具白名单同样辖 resources/read——「白名单只给
        // infra_connections 的 key」不得经 infra://configs/* 读到配置面。资源与工具是
        // 同一份数据的两个协议面，白名单按数据面判定而不是按调用动词（判例同
        // McpPrincipal.allowsTool 的工具门：工具级条目可见即可读，动作级条目在
        // 资源面按「至少有一个动作可调」放行——资源协议面没有 action 概念）。
        String tool = toolForUri(path);
        if (tool != null && !principal.allowsTool(tool)) {
            throw McpException.forbidden("该 key 的工具白名单不包含 " + tool
                    + "（资源 " + path + " 与工具面是同一份数据）：请让签发人把 " + tool
                    + " 加进 allowedTools，或换一把具备该工具的 key");
        }

        Object payload;
        if (McpResourceRegistry.CONNECTIONS.equals(path)) {
            payload = connections(principal, query(uri));
        } else if (McpResourceRegistry.PLATFORM_LINKS.equals(path)) {
            payload = platformLinks(principal);
        } else if (McpResourceRegistry.RESOURCES.equals(path)) {
            payload = resourceSearch(principal, query(uri));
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
        List<String> reqEnvs = query.get("environment") != null
                ? Collections.singletonList(query.get("environment")) : null;
        List<String> effectiveEnvs = McpScopeEnforcer.intersectEnvironments(principal, reqEnvs);
        if (effectiveEnvs != null) {
            request.setEnvironments(effectiveEnvs);
        }
        List<String> effectiveNamespaces = McpScopeEnforcer.intersectNamespaces(principal, null);
        if (effectiveNamespaces != null) {
            request.setNamespaces(effectiveNamespaces);
        }
        request.setPageNum(intParam(query, "pageNum", 1));
        request.setPageSize(intParam(query, "pageSize", DEFAULT_PAGE_SIZE));
        InfrastructureConnectionListVO list = connectionService.list(request);
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        if (list != null && list.getRecords() != null) {
            for (InfrastructureConnectionVO record : list.getRecords()) {
                if (!McpScopeEnforcer.isEnvironmentAllowed(principal, record.getEnvironment())) {
                    continue;
                }
                rows.add(connectionRow(record, credentialPolicy(principal), "infra_connections"));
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
        InfrastructureConnectionVO matched = connectionService.findById(connectionId);
        if (matched == null) {
            InfrastructureConnectionQuery request = new InfrastructureConnectionQuery();
            request.setKeyword(connectionId);
            request.setPageNum(1);
            request.setPageSize(LOOKUP_PAGE_SIZE);
            InfrastructureConnectionListVO list = connectionService.list(request);
            if (list != null && list.getRecords() != null) {
                for (InfrastructureConnectionVO record : list.getRecords()) {
                    if (connectionId.equals(record.getConnectionId())) {
                        matched = record;
                        break;
                    }
                }
            }
        }
        if (matched == null) {
            throw McpException.resourceNotFound(McpResourceRegistry.CONNECTIONS + "/" + connectionId);
        }
        // 2026-11-22 波14 W-J1b：单连接 ns 镜像（判据唯一源 McpCredentialPolicy.namespaceAllowed，
        // 与工具面连接目录 query.namespaces 下推同一列——ns 从快照行的 namespace 字段取）。
        // 单连接是「下钻动作」（与工具面 get 同判例），圈了 namespaces 的 key 下钻圈外
        // 连接必须挡住；拒绝形态与上方「连接不存在」同款 -32002——not-found 防枚举，
        // 不泄露「存在但无权」（configContent 模板对不可见 ns 的翻译纪律同源）。
        // namespace 为 null 的行（非 nacos 类连接）对圈了 ns 的 key 同样 not-found：
        // namespaceAllowed 的 fail-closed 语义（不属于任何所列命名空间）。
        if (!credentialPolicy(principal).namespaceAllowed(matched.getNamespace())
                || !McpScopeEnforcer.isEnvironmentAllowed(principal, matched.getEnvironment())) {
            throw McpScopeEnforcer.scopeForbidden("连接 " + connectionId + " 不在当前 Key 作用域内");
        }
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("center", "connections");
        payload.put("item", connectionRow(matched, credentialPolicy(principal), "infra_connections"));
        // 2026-11-20 G6：单连接资源同款口径回显（理由同 connections 列表资源）。
        payload.put("credentialScope", credentialPolicy(principal).getCredentialScope().wireName());
        return payload;
    }

    private Map<String, Object> resourceSearch(McpPrincipal principal, Map<String, String> query) {
        if (resourceLocatorService == null) {
            throw McpException.forbidden("资源目录模块未装配：资源 " + McpResourceRegistry.RESOURCES
                    + " 不可用");
        }
        List<String> reqEnvs = query.get("environment") != null
                ? Collections.singletonList(query.get("environment")) : null;
        List<String> effectiveEnvs = McpScopeEnforcer.intersectEnvironments(principal, reqEnvs);
        InfrastructureResourceQuery request = new InfrastructureResourceQuery();
        request.setKeyword(query.get("keyword"));
        if (effectiveEnvs != null) {
            request.setEnvironments(effectiveEnvs);
        }
        request.setPageNum(intParam(query, "pageNum", 1));
        request.setPageSize(intParam(query, "pageSize", DEFAULT_PAGE_SIZE));
        PageResult<InfrastructureResourceGroupVO> page =
                resourceLocatorService.search(request, scope(principal));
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
        List<String> environments = McpResourceEnvironmentScope.queryEnvironments(principal, null);
        InfrastructureResourceDetailVO detail = environments == null
                ? resourceLocatorService.detail(resourceKey, scope(principal))
                : resourceLocatorService.detail(resourceKey, scope(principal), environments);
        if (detail == null || detail.getResource() == null) {
            throw McpException.resourceNotFound(McpResourceRegistry.RESOURCES + "/" + resourceKey);
        }
        detail = McpResourceEnvironmentScope.filter(
                principal, detail, connectionService, null);
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("center", "resources");
        payload.put("item", resourceRow(detail.getResource()));
        List<Map<String, Object>> locations = new ArrayList<Map<String, Object>>();
        int rawLocations = detail.getLocations() == null ? 0 : detail.getLocations().size();
        if (detail.getLocations() != null) {
            for (InfrastructureResourceLocationVO location : detail.getLocations()) {
                if (!McpScopeEnforcer.isEnvironmentAllowed(principal, location.getEnvironment())) {
                    continue;
                }
                locations.add(locationRow(location));
            }
        }
        if (rawLocations > 0 && locations.isEmpty()) {
            throw McpScopeEnforcer.scopeForbidden("资源 " + resourceKey + " 的所有位置均不在当前 Key 允许的环境作用域内");
        }
        payload.put("locations", locations);
        return payload;
    }

    private Map<String, Object> platformLinks(McpPrincipal principal) {
        if (platformLinkService == null) {
            throw McpException.forbidden("平台链接模块未装配：资源 " + McpResourceRegistry.PLATFORM_LINKS
                    + " 不可用");
        }
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        for (InfrastructurePlatformLinkVO link : platformLinkService.list()) {
            if (!McpScopeEnforcer.isEnvironmentAllowed(principal, link.getEnvironment())) {
                continue;
            }
            InfrastructurePlatformLinkVO scoped = McpToolInvoker.scopedPlatformLink(principal, link);
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("id", scoped.getId());
            row.put("platformGroup", scoped.getPlatformGroup());
            row.put("linkName", scoped.getLinkName());
            row.put("environment", scoped.getEnvironment());
            row.put("url", scoped.getUrl());
            row.put("account", scoped.getAccount());
            // VO 结构上就没有 secret 字段（只有 hasSecret 布尔位），此处照抄该口径
            row.put("hasSecret", Boolean.valueOf(scoped.isHasSecret()));
            row.put("remark", scoped.getRemark());
            row.put("sortNo", scoped.getSortNo());
            row.put("updatedBy", scoped.getUpdatedBy());
            row.put("updatedAt", scoped.getUpdatedAt() == null ? null : scoped.getUpdatedAt().toString());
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
        McpScopeEnforcer.requireNamespaceAllowed(principal, namespaceId, null);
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
     * <p><b>ns 作用域边界（诚实说明）</b>：policy.namespaces 约束连接/配置两面的
     * **下钻动作**（工具面 infra_config_center 按 namespaceId 分派前判定、连接目录
     * query 下推）；资源面的镜像见 {@link #connection}——单连接下钻按快照行 namespace
     * 判定（2026-11-22 波14 W-J1b），连接<b>列表</b>仍是目录读取不按 ns 过滤（行内
     * 凭据坐标已按口径裁剪）。资源目录（infra://resources*）数据模型无 ns 列，
     * 不适用——与 McpCredentialPolicy 类注释同一条诚实边界。
     */
    private Map<String, Object> connectionRow(InfrastructureConnectionVO record,
                                              McpCredentialPolicy policy, String tool) {
        // 先过 policy 裁剪（副本）：endpointSummary/principalSummary 在受限档或
        // allowlist 族归零时已是 null，行组装照抄即得——两摘要的可见性判定只有 policy 一处。
        // 2026-11-22 波14 W-J1：applyTo 带当前工具上下文（本资源面对应工具面
        // infra_connections）——scopeOverride 的 match 带 tool 键时在资源面同样命中
        // （与工具面 list/get 传字面量上下文同判例）。action 传 null：资源协议面没有
        // action 概念，带 action 键的 override 条目在资源面永不命中（签发人圈定了
        // 动作级范围，资源面读取不在圈内——fail-closed，与 ScopeOverride.matches 的
        // 语义一致）。
        InfrastructureConnectionVO scoped = policy.applyTo(record, tool, null);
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

    /**
     * 资源 path（去查询串）→ 对应工具面工具名（2026-11-22 波14 W-J1，纯函数可单测）。
     *
     * <p>两个用途共用一份映射：① {@link #read} 的 allowedTools 工具门（资源与工具是
     * 同一份数据的两个协议面，白名单按数据面判定）；② 连接行的 scopeOverride
     * 上下文（match 带 tool 键的 override 在资源面按同名工具命中）。覆盖
     * {@link McpResourceRegistry#requiredPermission} 认得的全部 URI 形态
     * （connections 列表/单条、resources 列表/单条、platform-links、configs 模板）；
     * 其余返回 null（调用方按「非本映射管辖」处理，requiredPermission 已先行把住）。
     */
    static String toolForUri(String path) {
        if (path == null) {
            return null;
        }
        if (path.equals(McpResourceRegistry.CONNECTIONS)
                || path.startsWith(McpResourceRegistry.CONNECTIONS + "/")) {
            return "infra_connections";
        }
        if (path.equals(McpResourceRegistry.RESOURCES)
                || path.startsWith(McpResourceRegistry.RESOURCES + "/")) {
            return "infra_resources";
        }
        if (path.equals(McpResourceRegistry.PLATFORM_LINKS)) {
            return "infra_platform_links";
        }
        if (path.startsWith(McpResourceRegistry.CONFIGS_PREFIX)) {
            return McpToolRegistry.TOOL_CONFIGS;
        }
        return null;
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
                    || "group".equals(key) || "environment".equals(key)) {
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

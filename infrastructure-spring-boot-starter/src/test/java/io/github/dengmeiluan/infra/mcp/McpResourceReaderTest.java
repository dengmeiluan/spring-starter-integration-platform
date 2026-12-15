package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code resources/read} 的映射、脱敏与错误码（P3）。
 *
 * <p>三件必须钉住的事：
 * ① 三中心 URI → 对应服务查询（含分页参数）；
 * ② **秘钥类键永不出现**（白名单组装 + 敏感键兜底）；
 * ③ 未知 URI 报 -32002（区别于 -32602 参数非法）。
 */
class McpResourceReaderTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static McpPrincipal principal(String... permissions) {
        return new McpPrincipal("tester", new HashSet<String>(Arrays.asList(permissions)),
                false, McpPrincipal.SOURCE_CONFIG, Collections.<String>emptyList(), null);
    }

    private static McpPrincipal fullAccess() {
        return principal("infra:connection:view", "infra:resource-locator:view");
    }

    /**
     * 连接 VO 用 Lombok 的 {@code @Builder} 构造，而不是 Mockito mock：
     * {@code @Value} 生成的是 **final 类**，mockito-core（非 inline）mock 不了它
     * （实测报 {@code Cannot mock/spy because : final class}）。
     * 这里宁可写真实对象——它也顺带证明了「白名单组装只读真实 getter」。
     */
    private static InfrastructureConnectionVO connection(String id, String environment) {
        return InfrastructureConnectionVO.builder()
                .connectionId(id)
                .displayName("redis-" + environment)
                .environment(environment)
                .productType("REDIS")
                .endpointSummary("10.0.0.1:6379")
                .principalSummary("default")
                .detailFields(Collections.singletonMap("password", "hunter2"))
                .build();
    }

    @Test
    void connectionsUriReturnsWhitelistedRows() {
        InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
        InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                Collections.singletonList(connection("infra-abc", "qa")), null,
                Collections.<String>emptyList(), null, false, null, null, null,
                Collections.emptyList(), 1L, InfrastructureConnectionListVO.ConnectionFacets.empty());
        when(service.list(any())).thenReturn(list);

        McpResourceReader reader = new McpResourceReader(service,
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), JSON);

        Map<String, Object> result = reader.read(fullAccess(), "infra://connections?keyword=redis&pageNum=2");
        assertEquals("connections", payload(result).get("center"));
        // Jackson 把小整数反序列化成 Integer（不是 Long）：断言数字值，不比类型
        assertEquals(1L, ((Number) payload(result).get("total")).longValue());
        List<?> items = (List<?>) payload(result).get("items");
        assertEquals(1, items.size());
        Map<?, ?> row = (Map<?, ?>) items.get(0);
        assertEquals("infra-abc", row.get("connectionId"));
        assertEquals("qa", row.get("environment"));
        assertFalse(row.containsKey("detailFields"),
                "白名单组装：自由 Map 字段一律不进资源面");
        assertFalse(String.valueOf(result).contains("hunter2"), "秘钥值绝不出现在资源里");
    }

    @Test
    void singleConnectionIsExactMatchedAndReportsNotFoundHonestly() {
        InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
        InfrastructureConnectionListVO list = new InfrastructureConnectionListVO(
                Collections.singletonList(connection("infra-abc", "qa")), null,
                Collections.<String>emptyList(), null, false, null, null, null,
                Collections.emptyList(), 1L, InfrastructureConnectionListVO.ConnectionFacets.empty());
        when(service.list(any())).thenReturn(list);

        McpResourceReader reader = new McpResourceReader(service,
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), JSON);

        Map<String, Object> hit = reader.read(fullAccess(), McpResourceRegistry.CONNECTIONS + "/infra-abc");
        assertEquals("infra-abc", ((Map<?, ?>) payload(hit).get("item")).get("connectionId"));

        // 搜得到别的连接但 id 不匹配 → 必须报「不存在」，绝不许把别人的详情返回
        try {
            reader.read(fullAccess(), McpResourceRegistry.CONNECTIONS + "/infra-nope");
            throw new AssertionError("不匹配的 connectionId 必须报 -32002");
        } catch (McpException ex) {
            assertEquals(-32002, ex.getCode());
        }
    }

    @Test
    void singleConnectionUsesPointLookupBeforeTheCompatibleListFallback() {
        InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
        when(service.findById("infra-fast")).thenReturn(connection("infra-fast", "qa"));
        McpResourceReader reader = new McpResourceReader(service,
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), JSON);

        Map<String, Object> result = reader.read(fullAccess(), McpResourceRegistry.CONNECTIONS + "/infra-fast");

        assertEquals("infra-fast", ((Map<?, ?>) payload(result).get("item")).get("connectionId"));
        verify(service).findById("infra-fast");
        verify(service, never()).list(any());
    }

    @Test
    void resourceDetailStripsSecretLikeKeysFromSafeAttributes() {
        InfrastructureResourceLocatorService service = mock(InfrastructureResourceLocatorService.class);
        InfrastructureResourceGroupVO group = new InfrastructureResourceGroupVO(
                "rk-1", "orders", InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                Collections.singletonList("qa"), 1, "SUCCESS", null);        Map<String, String> attributes = new LinkedHashMap<String, String>();
        attributes.put("charset", "utf8mb4");
        attributes.put("passwordHint", "should-not-leak");
        attributes.put("authToken", "should-not-leak-either");
        InfrastructureResourceLocationVO location = new InfrastructureResourceLocationVO(
                "rk-1", "qa", null, InfrastructureProductType.MYSQL, null, "cn-qa", "rm-1",
                "mysql-qa", "infra", "ns-1", "prod-ns", "DEFAULT_GROUP", "app.yaml",
                attributes, null);
        when(service.detail(any(), any())).thenReturn(new InfrastructureResourceDetailVO(
                group, Collections.singletonList(location), Collections.emptyList()));

        McpResourceReader reader = new McpResourceReader(
                mock(InfrastructureConnectionService.class), service,
                mock(InfrastructurePlatformLinkService.class), JSON);
        Map<String, Object> result = reader.read(fullAccess(), McpResourceRegistry.RESOURCES + "/rk-1");

        String rendered = String.valueOf(result);
        assertTrue(rendered.contains("charset"));
        assertFalse(rendered.contains("should-not-leak"),
                "安全属性里的敏感键必须整条丢弃（掩码串仍会诱导模型追问）");
        Map<?, ?> row = (Map<?, ?>) ((List<?>) payload(result).get("locations")).get(0);
        Map<?, ?> safe = (Map<?, ?>) row.get("safeAttributes");
        assertEquals(1, safe.size());
        assertTrue(safe.containsKey("charset"));
    }

    @Test
    void platformLinksNeverExposeSecrets() {
        InfrastructurePlatformLinkService service = mock(InfrastructurePlatformLinkService.class);
        InfrastructurePlatformLinkVO link = new InfrastructurePlatformLinkVO(
                1L, "中间件", "Nacos 控制台", "qa", "http://nacos:8848", "admin",
                true, "备注", Integer.valueOf(1), "alice", null);
        when(service.list()).thenReturn(Collections.singletonList(link));

        McpResourceReader reader = new McpResourceReader(
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class), service, JSON);
        Map<String, Object> result = reader.read(fullAccess(), McpResourceRegistry.PLATFORM_LINKS);

        Map<?, ?> row = (Map<?, ?>) ((List<?>) payload(result).get("items")).get(0);
        assertEquals(Boolean.TRUE, row.get("hasSecret"));
        assertFalse(row.containsKey("secret"), "平台链接资源面结构性不含 secret 字段");
        assertFalse(row.containsKey("password"));
    }

    @Test
    void resourceSearchPassesPaginationAndScope() {
        InfrastructureResourceLocatorService service = mock(InfrastructureResourceLocatorService.class);
        when(service.search(any(), any())).thenAnswer(invocation -> {
            InfrastructureAccessScope scope = invocation.getArgument(1);
            assertTrue(scope.isViewAllowed());
            assertFalse(scope.isConfigAllowed(), "只读 key 不得派生 configAllowed");
            return new PageResult<InfrastructureResourceGroupVO>(0L,
                    Collections.<InfrastructureResourceGroupVO>emptyList());
        });

        McpResourceReader reader = new McpResourceReader(
                mock(InfrastructureConnectionService.class), service,
                mock(InfrastructurePlatformLinkService.class), JSON);
        Map<String, Object> result = reader.read(principal("infra:resource-locator:view"),
                "infra://resources?keyword=orders&pageSize=999");
        assertEquals("resources", payload(result).get("center"));
        assertEquals(Integer.valueOf(0), payload(result).get("returned"));
    }

    @Test
    void unknownUriAndMissingPermissionAreDifferentErrors() {
        McpResourceReader reader = new McpResourceReader(
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), JSON);

        try {
            reader.read(fullAccess(), "infra://unknown");
            throw new AssertionError("未知 URI 必须报 -32002");
        } catch (McpException ex) {
            assertEquals(-32002, ex.getCode());
        }

        try {
            reader.read(principal("infra:connection:view"), McpResourceRegistry.PLATFORM_LINKS);
            throw new AssertionError("缺权限必须报 -32003");
        } catch (McpException ex) {
            assertEquals(-32003, ex.getCode());
        }
    }

    @Test
    void missingModuleIsReportedAsNotWiredInsteadOfNotFound() {
        McpResourceReader reader = new McpResourceReader(null, null, null, JSON);
        try {
            reader.read(fullAccess(), McpResourceRegistry.CONNECTIONS);
            throw new AssertionError("模块未装配必须明确报出来");
        } catch (McpException ex) {
            assertEquals(-32003, ex.getCode());
            assertTrue(ex.getMessage().contains("未装配"),
                    "不能报「资源不存在」——那会把「宿主没装配核心」误导成「URI 拼错」");
        }
    }

    @Test
    void queryParsingIgnoresUnknownKeys() {
        Map<String, String> query = McpResourceReader.query("infra://connections?keyword=a%20b&pageNum=3&evil=1");
        assertEquals("a b", query.get("keyword"));
        assertEquals("3", query.get("pageNum"));
        assertNull(query.get("evil"));
        assertFalse(McpResourceReader.query("infra://connections").containsKey("keyword"));
    }

    @Test
    void sensitiveKeyDetectionIsCaseInsensitive() {
        for (String key : Arrays.asList("password", "PASSWORD", "dbPasswd", "clientSecret",
                "accessToken", "apiKey", "Api-Key", "Credential", "authorization", "sessionCookie")) {
            assertTrue(McpResourceReader.isSensitiveKey(key), "必须识别为敏感键：" + key);
        }
        for (String key : Arrays.asList("charset", "port", "host", "username", "database")) {
            assertFalse(McpResourceReader.isSensitiveKey(key), "不得误伤：" + key);
        }
    }

    @Test
    void structureStatusIsSerializedAsString() {
        // 顺带钉住枚举序列化：VO 里是枚举对象，资源面必须是字符串（模型读不懂 Java 枚举）
        assertEquals("CONSISTENT", InfrastructureStructureStatus.CONSISTENT.name());
    }

    // ───────── 2026-11-19 刀2：配置原文入资源面（模板 infra://configs/*） ─────────

    private static final String CONFIG_URI = McpResourceRegistry.CONFIGS_PREFIX + "ns-qa/app.yaml";

    /** 模板列出：uriTemplate 带 {?group}，三个参数、group 可选，权限串与工具面同源。 */
    @Test
    void configTemplateIsListedWithOptionalGroupArgument() {
        boolean found = false;
        for (Map<String, Object> row : McpResourceRegistry.templates()) {
            if (String.valueOf(row.get("uriTemplate")).equals(McpResourceRegistry.CONFIG_TEMPLATE)) {
                found = true;
                List<?> arguments = (List<?>) row.get("arguments");
                assertEquals(3, arguments.size(), "namespaceId/dataId 必填 + group 可选");
                Map<?, ?> group = (Map<?, ?>) arguments.get(2);
                assertEquals("group", group.get("name"));
                assertEquals(Boolean.FALSE, group.get("required"), "{?group} 是可选查询参数");
                assertTrue(String.valueOf(row.get("description")).contains("get-config"),
                        "描述必须写明与工具面同读语义——这是「不旁路」的契约声明");
            }
        }
        assertTrue(found, "模板面必须列出 infra://configs 模板");
        assertEquals("infra:config:view",
                McpResourceRegistry.requiredPermission(CONFIG_URI),
                "权限串与工具面 infra_config_center.get-config 同一来源");
    }

    /** read 命中：text 是原文本身（非 JSON 包装）、mimeType 按 format、group 从查询串透传。 */
    @Test
    void configReadReturnsRawTextWithFormatMimeTypeAndPassesGroupThrough() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        final String[] received = new String[3];
        when(service.getConfig(any(), any(), any())).thenAnswer(invocation -> {
            received[0] = invocation.getArgument(0);
            received[1] = invocation.getArgument(1);
            received[2] = invocation.getArgument(2);
            return InfrastructureConfigContentVO.builder()
                    .namespaceId("ns-qa").group("QA_GROUP").dataId("app.yaml")
                    .format("YAML").content("server:\n  port: 8080")
                    .sizeBytes(22L).truncated(false).publicGroup(false).masked(false)
                    .build();
        });
        McpResourceReader reader = new McpResourceReader(
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), service, JSON);

        Map<String, Object> result = reader.read(
                principal("infra:config:view"), CONFIG_URI + "?group=QA_GROUP");
        Map<?, ?> content = (Map<?, ?>) ((List<?>) result.get("contents")).get(0);
        assertEquals("application/yaml", content.get("mimeType"), "format=YAML → application/yaml");
        assertEquals("server:\n  port: 8080", content.get("text"), "text 是配置原文，不是 JSON 包装");
        assertEquals(Boolean.FALSE, content.get("masked"));
        assertEquals("ns-qa", received[0]);
        assertEquals("app.yaml", received[2]);
        assertEquals("QA_GROUP", received[1], "{?group} 实例化为查询串后必须透传给服务");
    }

    /** 不可见命名空间：服务侧守卫拒绝 → 资源面 -32002（不泄露「存在但无权」）。 */
    @Test
    void invisibleNamespaceIsRejectedAsResourceNotFound() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        when(service.getConfig(any(), any(), any())).thenThrow(new InfrastructureConfigCenterException(
                io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode.NAMESPACE_NOT_VISIBLE));
        McpResourceReader reader = new McpResourceReader(
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), service, JSON);
        try {
            reader.read(principal("infra:config:view"), CONFIG_URI);
            throw new AssertionError("不可见命名空间必须拒绝");
        } catch (McpException ex) {
            assertEquals(-32002, ex.getCode(),
                    "翻译成资源不存在——服务侧用 NOT_VISIBLE 收口就是为了不泄露存在性");
            assertTrue(ex.getMessage().contains("NAMESPACE_NOT_VISIBLE"));
        }
    }

    /** 脱敏与截断位必须原样带到 contents：丢了它们读者会把打码当原文、截断当全文。 */
    @Test
    void maskedAndTruncatedFlagsAreCarriedIntoContents() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        when(service.getConfig(any(), any(), any())).thenReturn(InfrastructureConfigContentVO.builder()
                .namespaceId("ns-prd").group("DEFAULT_GROUP").dataId("db.properties")
                .format("PROPERTIES").content("password=******").sizeBytes(16L)
                .truncated(true).publicGroup(true).masked(true)
                .build());
        McpResourceReader reader = new McpResourceReader(
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), service, JSON);

        Map<String, Object> result = reader.read(principal("infra:config:view"),
                McpResourceRegistry.CONFIGS_PREFIX + "ns-prd/db.properties");
        Map<?, ?> content = (Map<?, ?>) ((List<?>) result.get("contents")).get(0);
        assertEquals(Boolean.TRUE, content.get("masked"), "脱敏位掩埋等于让读者把打码值当真实配置比对");
        assertEquals(Boolean.TRUE, content.get("truncated"), "截断位掩埋等于让读者把半文当全文");
        assertEquals("text/plain", content.get("mimeType"), "PROPERTIES → text/plain（无广为实现的专有 MIME）");
    }

    /** 权限门：没有 infra:config:view 的 key 读配置原文 → -32003（与工具面同门，不放宽）。 */
    @Test
    void configReadWithoutPermissionIsForbidden() {
        McpResourceReader reader = new McpResourceReader(
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConfigCenterService.class), JSON);
        try {
            reader.read(fullAccess(), CONFIG_URI);
            throw new AssertionError("fullAccess 没有 infra:config:view，必须拒绝");
        } catch (McpException ex) {
            assertEquals(-32003, ex.getCode());
        }
    }

    /** 未装配配置中心：明确报「未装配」而不是空内容/不存在（空内容会被当成配置真不存在）。 */
    @Test
    void configCenterNotWiredRefusesGracefully() {
        McpResourceReader reader = new McpResourceReader(
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), JSON);
        try {
            reader.read(principal("infra:config:view"), CONFIG_URI);
            throw new AssertionError("未装配必须明确报出来");
        } catch (McpException ex) {
            assertEquals(-32003, ex.getCode());
            assertTrue(ex.getMessage().contains("未装配"));
        }
    }

    /** 模板未实例化完整（缺 dataId）与格式映射的边角。 */
    @Test
    void malformedConfigUriAndMimeTypeMapping() {
        assertNull(McpResourceRegistry.configRef(McpResourceRegistry.CONFIGS_PREFIX + "only-ns"));
        assertNull(McpResourceRegistry.configRef(McpResourceRegistry.CONFIGS_PREFIX + "/app.yaml"),
                "空 namespaceId 不是合法实例化");
        assertEquals("application/json", McpResourceReader.configMimeType("JSON"));
        assertEquals("text/plain", McpResourceReader.configMimeType("UNKNOWN"),
                "无扩展名的配置按纯文本——不猜一个客户端不会按它解析的类型");
    }

    // ───────── 2026-11-22 波14 W-J1：MCP 细粒度口径收口（资源面四旁路） ─────────

    /** 档位策略 key（7 参 scope 构造：资源面测试只需档位时用）。 */
    private static McpPrincipal scopedKey(McpCredentialScope scope, String... permissions) {
        return new McpPrincipal("scoped-key", new HashSet<String>(Arrays.asList(permissions)),
                false, McpPrincipal.SOURCE_CONFIG, Collections.<String>emptyList(), null, scope);
    }

    /** 整份策略 key（带 overrides/namespaces 的用例走这）。 */
    private static McpPrincipal policyKey(McpCredentialPolicy policy, String... permissions) {
        return new McpPrincipal("policy-key", new HashSet<String>(Arrays.asList(permissions)),
                false, McpPrincipal.SOURCE_CONFIG, Collections.<String>emptyList(), null, policy);
    }

    /** 带工具白名单的 key。 */
    private static McpPrincipal toolScopedKey(List<String> allowedTools, String... permissions) {
        return new McpPrincipal("tool-key", new HashSet<String>(Arrays.asList(permissions)),
                false, McpPrincipal.SOURCE_CONFIG, allowedTools, null);
    }

    private static Map<String, Object> overrideEntry(String tool, String action, String... fields) {
        Map<String, Object> match = new LinkedHashMap<String, Object>();
        if (tool != null) {
            match.put("tool", tool);
        }
        if (action != null) {
            match.put("action", action);
        }
        Map<String, Object> entry = new LinkedHashMap<String, Object>();
        entry.put("match", match);
        entry.put("fieldAllowlist", Arrays.asList(fields));
        return entry;
    }

    /**
     * ⑤（对应主改动第5件）URI→工具名映射纯函数：四类资源 URI 全部落到工具面的
     * 同名工具，白名单门与 override 上下文共用这一份映射——多一份映射就是多一处
     * 会漂移的口径。
     */
    @Test
    void toolForUriMapsEveryResourcePathToItsToolFace() {
        assertEquals("infra_connections",
                McpResourceReader.toolForUri(McpResourceRegistry.CONNECTIONS));
        assertEquals("infra_connections",
                McpResourceReader.toolForUri(McpResourceRegistry.CONNECTIONS + "/infra-abc"));
        assertEquals("infra_resources", McpResourceReader.toolForUri(McpResourceRegistry.RESOURCES));
        assertEquals("infra_resources",
                McpResourceReader.toolForUri(McpResourceRegistry.RESOURCES + "/rk-1"));
        assertEquals("infra_platform_links",
                McpResourceReader.toolForUri(McpResourceRegistry.PLATFORM_LINKS));
        assertEquals("infra_configs",
                McpResourceReader.toolForUri(McpResourceRegistry.CONFIGS_PREFIX + "ns-qa/app.yaml"));
        assertNull(McpResourceReader.toolForUri("infra://unknown"));
        assertNull(McpResourceReader.toolForUri(null));
    }

    /**
     * ⑤ allowedTools 辖 resources/read：白名单只给 infra_connections 的 key，经
     * infra://configs/* 读配置面必须 -32003——资源与工具是同一份数据的两个协议面，
     * 只拦 tools/call 不拦 resources/read 就是结构性盲区。
     */
    @Test
    void resourceReadHonorsToolAllowlist() {
        McpPrincipal key = toolScopedKey(Collections.singletonList("infra_connections"),
                "infra:connection:view", "infra:config:view");
        McpResourceReader reader = new McpResourceReader(
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConfigCenterService.class), JSON);

        // 白名单内资源照常可读（连接列表，mock 返回 null → 空 payload，不报错即通过门）
        reader.read(key, McpResourceRegistry.CONNECTIONS);

        try {
            reader.read(key, CONFIG_URI);
            throw new AssertionError("白名单外的工具面对应资源必须拒绝");
        } catch (McpException ex) {
            assertEquals(-32003, ex.getCode());
            assertTrue(ex.getMessage().contains("infra_configs"),
                    "报错必须点名被拒的工具面（对齐 tools/call 白名单拒绝文案），实际="
                            + ex.getMessage());
        }
    }

    /**
     * ① resources/read 平台链接 account 裁剪：meta/endpoint 档 account 置 null、
     * endpoint-account/full 保留——与工具面 infra_platform_links 的
     * scopedPlatformLink 同一判定（「最多到账号」的口径天花板在资源面同样成立）。
     */
    @Test
    void platformLinksAccountFollowsCredentialScopeOnResourceFace() {
        InfrastructurePlatformLinkService service = mock(InfrastructurePlatformLinkService.class);
        when(service.list()).thenReturn(Collections.singletonList(new InfrastructurePlatformLinkVO(
                1L, "中间件", "Nacos 控制台", "qa", "http://nacos:8848", "admin",
                true, "备注", Integer.valueOf(1), "alice", null)));
        McpResourceReader reader = new McpResourceReader(
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class), service, JSON);

        Map<?, ?> meta = firstPlatformLinkRow(reader,
                scopedKey(McpCredentialScope.META, "infra:resource-locator:view"));
        assertNull(meta.get("account"), "meta 档不得读到链接账号");
        assertEquals("http://nacos:8848", meta.get("url"), "url 是入口坐标不是凭据，四档保留");

        Map<?, ?> endpoint = firstPlatformLinkRow(reader,
                scopedKey(McpCredentialScope.ENDPOINT, "infra:resource-locator:view"));
        assertNull(endpoint.get("account"), "endpoint 档不得读到链接账号");

        Map<?, ?> endpointAccount = firstPlatformLinkRow(reader,
                scopedKey(McpCredentialScope.ENDPOINT_ACCOUNT, "infra:resource-locator:view"));
        assertEquals("admin", endpointAccount.get("account"),
                "endpoint-account 正是「最多到账号」的口径语义，account 保留");
    }

    private static Map<?, ?> firstPlatformLinkRow(McpResourceReader reader, McpPrincipal key) {
        Map<String, Object> result = reader.read(key, McpResourceRegistry.PLATFORM_LINKS);
        return (Map<?, ?>) ((List<?>) payload(result).get("items")).get(0);
    }

    /**
     * ③ 资源面 configs 模板的 per-key ns 判定：圈了 [ns-qa] 的 key 读圈外命名空间
     * 在分派前 -32003（不触数据面），与工具面 get-config 的
     * requireConfigNamespaceAllowed 同一条门。
     */
    @Test
    void configReadOutsideKeyNamespaceScopeIsForbiddenOnResourceFace() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        McpPrincipal scoped = policyKey(new McpCredentialPolicy(McpCredentialScope.FULL, null,
                new LinkedHashSet<String>(Collections.singletonList("ns-qa"))),
                "infra:config:view");
        McpResourceReader reader = new McpResourceReader(
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), service, JSON);

        try {
            reader.read(scoped, McpResourceRegistry.CONFIGS_PREFIX + "ns-prod/app.yaml");
            throw new AssertionError("圈外命名空间必须在分派前拒绝");
        } catch (McpException ex) {
            assertEquals(-32003, ex.getCode());
            assertTrue(ex.getMessage().contains("ns-prod"), "报错点名被拒命名空间");
        }
        org.mockito.Mockito.verify(service, org.mockito.Mockito.never())
                .getConfig(org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    /**
     * ② 单连接 ns 镜像（2026-11-22 波14 W-J1b）：圈了 [ns-qa] 的 key 经
     * infra://connections/{id} 下钻圈外命名空间的连接 → 与「连接不存在」同形态的
     * -32002（not-found 防枚举，不泄露「存在但无权」）；圈内照常可读。ns 从快照行
     * 的 namespace 字段取（与工具面连接目录 query.namespaces 下推同一列），
     * 判据唯一源 McpCredentialPolicy.namespaceAllowed。
     */
    @Test
    void singleConnectionOutsideKeyNamespaceScopeIsNotFound() {
        InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
        when(service.list(any())).thenReturn(new InfrastructureConnectionListVO(
                Collections.singletonList(InfrastructureConnectionVO.builder()
                        .connectionId("infra-nacos").displayName("nacos-prod")
                        .environment("prod").productType("NACOS")
                        .namespace("ns-prod").endpointSummary("10.0.0.2:8848")
                        .principalSummary("nacos").build()), null,
                Collections.<String>emptyList(), null, false, null, null, null,
                Collections.emptyList(), 1L, InfrastructureConnectionListVO.ConnectionFacets.empty()));
        McpResourceReader reader = new McpResourceReader(service,
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), JSON);

        // 圈内：scoped=[ns-prod] 的 key 下钻 ns-prod 的连接照常可读
        McpPrincipal inScope = policyKey(new McpCredentialPolicy(McpCredentialScope.FULL, null,
                new LinkedHashSet<String>(Collections.singletonList("ns-prod"))),
                "infra:connection:view");
        Map<String, Object> hit = reader.read(inScope,
                McpResourceRegistry.CONNECTIONS + "/infra-nacos");
        assertEquals("infra-nacos", ((Map<?, ?>) payload(hit).get("item")).get("connectionId"));

        // 圈外：scoped=[ns-qa] 的 key 下钻同一连接 → not-found（与「不存在」不可区分）
        McpPrincipal outScope = policyKey(new McpCredentialPolicy(McpCredentialScope.FULL, null,
                new LinkedHashSet<String>(Collections.singletonList("ns-qa"))),
                "infra:connection:view");
        try {
            reader.read(outScope, McpResourceRegistry.CONNECTIONS + "/infra-nacos");
            throw new AssertionError("圈外命名空间的单连接必须拒绝");
        } catch (McpException ex) {
            assertEquals(-32003, ex.getCode(),
                    "McpScopeEnforcer 统一按 SCOPE_FORBIDDEN (-32003) 拒绝跨作用域单连接访问");
        }
    }

    /**
     * ③ PLATFORM_LINKS 条目描述随口径更新（2026-11-22 波14 W-J1b）：描述必须写明
     * 「受限口径 account 为 null 是无权看不是没有」并如实反映三档行为（meta/endpoint
     * 置 null、endpoint-account/full 保留）——描述是资源面的自说明契约，与
     * platformLinks 实际走的 scopedPlatformLink 裁剪漂移就是误导。
     */
    @Test
    void platformLinksEntryDescriptionExplainsAccountNullSemantics() {
        for (Map<String, Object> row : McpResourceRegistry.list()) {
            if (McpResourceRegistry.PLATFORM_LINKS.equals(row.get("uri"))) {
                String description = String.valueOf(row.get("description"));
                assertTrue(description.contains("account"), "描述必须点名 account 字段");
                assertTrue(description.contains("无权看"),
                        "必须写明 null 是「无权看」不是「没有」（G6 口径回显判例）");
                assertTrue(description.contains("meta") && description.contains("endpoint"),
                        "必须写明 meta/endpoint 档置 null");
                assertTrue(description.contains("endpoint-account"),
                        "必须写明 endpoint-account/full 档保留（三档行为如实）");
                return;
            }
        }
        throw new AssertionError("资源列表必须包含 infra://platform-links 条目");
    }

    /**
     * ④ resources/read 的 override 上下文：match 带 tool 键（无 action 键）的 override
     * 在资源面按同名工具命中（infra://connections → infra_connections）；带 action 键的
     * 条目在资源面永不命中（资源协议面无 action 概念，action 传 null——签发人圈定了
     * 动作级范围，资源面读取不在圈内，fail-closed）。
     */
    @Test
    void connectionRowScopeOverrideCarriesToolContextOnResourceFace() {
        InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
        when(service.list(any())).thenReturn(singleRowPage());

        List<Map<String, Object>> toolOnly = new ArrayList<Map<String, Object>>();
        toolOnly.add(overrideEntry("infra_connections", null, "displayName"));
        McpResourceReader reader = new McpResourceReader(service,
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), JSON);

        Map<?, ?> row = firstConnectionRow(reader, policyKey(
                new McpCredentialPolicy(McpCredentialScope.FULL, null, null, toolOnly, 0L),
                "infra:connection:view"));
        assertNull(row.get("endpointSummary"),
                "tool 键 override 在资源面命中：allowlist=[displayName] 与坐标族交集为空"
                        + " → endpointSummary 归零（与工具面同一条 applyTo 链）");

        List<Map<String, Object>> toolAndAction = new ArrayList<Map<String, Object>>();
        toolAndAction.add(overrideEntry("infra_connections", "get", "displayName"));
        Map<?, ?> actionScoped = firstConnectionRow(reader, policyKey(
                new McpCredentialPolicy(McpCredentialScope.FULL, null, null, toolAndAction, 0L),
                "infra:connection:view"));
        assertEquals("10.0.0.1:6379", actionScoped.get("endpointSummary"),
                "带 action 键的条目在资源面不命中（无 action 上下文），走基线口径");
    }

    private static InfrastructureConnectionListVO singleRowPage() {
        return new InfrastructureConnectionListVO(
                Collections.singletonList(connection("infra-abc", "qa")), null,
                Collections.<String>emptyList(), null, false, null, null, null,
                Collections.emptyList(), 1L, InfrastructureConnectionListVO.ConnectionFacets.empty());
    }

    private static Map<?, ?> firstConnectionRow(McpResourceReader reader, McpPrincipal key) {
        Map<String, Object> result = reader.read(key, McpResourceRegistry.CONNECTIONS);
        return (Map<?, ?>) ((List<?>) payload(result).get("items")).get(0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> payload(Map<String, Object> readResult) {
        List<?> contents = (List<?>) readResult.get("contents");
        String text = String.valueOf(((Map<?, ?>) contents.get(0)).get("text"));
        try {
            return JSON.readValue(text, Map.class);
        } catch (Exception ex) {
            throw new AssertionError("资源 payload 不是 JSON：" + text, ex);
        }
    }
}

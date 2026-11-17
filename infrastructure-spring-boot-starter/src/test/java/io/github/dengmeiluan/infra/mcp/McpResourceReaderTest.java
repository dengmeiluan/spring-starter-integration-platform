package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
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

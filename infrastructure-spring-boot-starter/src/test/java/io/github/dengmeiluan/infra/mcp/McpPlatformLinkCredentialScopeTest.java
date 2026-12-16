package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 2026-11-21 波10 R181：platform_links 的 account 四档裁剪（MCP 出参专用）。
 *
 * <p>背景：连接面（infra_connections）的凭据坐标早已按 credentialScope 四档裁剪
 * （{@link McpCredentialScopeTest}），但 platform_links 的 list/get 原样出参——
 * meta/endpoint 档的 key 也能读到链接账号，用户口径天花板被绕过。本测试钉三件事：
 * <ol>
 *   <li><b>四档矩阵</b>（list 与 get 两出口同款）：full/endpoint-account 保留 account
 *       （endpoint-account 正是用户口径「最多能查到连接串/账号」），endpoint/meta 置 null；
 *       url 四档保留（类比 console-link 仅 view 可见，url 是入口坐标不是凭据）；
 *       hasSecret 布尔位四档恒在（布尔非凭据，「有没有配密钥」是运维事实）；</li>
 *   <li><b>get 是旁路</b>：单查若不裁，它就是 list 之外的后门（判例同 infra_connections.get）；</li>
 *   <li><b>full 档零变化</b>：无 scope 的存量 key 与 full 档返回同一实例（不复制）。</li>
 * </ol>
 */
class McpPlatformLinkCredentialScopeTest {

    private final InfrastructurePlatformLinkService platform =
            mock(InfrastructurePlatformLinkService.class);
    private final McpToolInvoker invoker = new McpToolInvoker(platform,
            mock(InfrastructureConnectionService.class),
            mock(InfrastructureResourceLocatorService.class));

    // ───────────────────────── 夹具 ─────────────────────────

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }

    private static McpPrincipal scoped(McpCredentialScope scope) {
        return new McpPrincipal("scoped-key",
                new HashSet<String>(Arrays.asList("infra:resource-locator:view")), false,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "key-1", scope);
    }

    /** 老 6 参构造器：存量 key 无口径字段，必须按 full 解释（行为零变化）。 */
    private static McpPrincipal legacyPrincipal() {
        return new McpPrincipal("legacy-key",
                new HashSet<String>(Arrays.asList("infra:resource-locator:view")), false,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "key-legacy");
    }

    /** 带账号/密钥位/入口坐标的链接行。 */
    private static InfrastructurePlatformLinkVO fullLink() {
        return new InfrastructurePlatformLinkVO(1L, "middleware", "kafka-console", "qa",
                "https://kafka-qa.internal:8080", "ops@corp", true,
                "排障入口", Integer.valueOf(3), "alice", Instant.parse("2026-11-01T00:00:00Z"));
    }

    private void mockList() {
        when(platform.list()).thenReturn(Collections.singletonList(fullLink()));
    }

    private static InfrastructurePlatformLinkVO listRow(Object result) {
        @SuppressWarnings("unchecked")
        List<InfrastructurePlatformLinkVO> records =
                ((PageResult<InfrastructurePlatformLinkVO>) result).getRecords();
        return records.get(0);
    }

    // ───────────────────────── ① 四档矩阵：list ─────────────────────────

    @Test
    void fullScopeKeepsAccountAndUrl() {
        mockList();
        InfrastructurePlatformLinkVO row = listRow(invoker.invoke(scoped(McpCredentialScope.FULL),
                "infra_platform_links", "list", args()));
        assertEquals("ops@corp", row.getAccount(), "full 档账号原样");
        assertEquals("https://kafka-qa.internal:8080", row.getUrl(), "full 档 url 原样");
        assertTrue(row.isHasSecret(), "hasSecret 布尔位恒在（布尔非凭据）");
    }

    @Test
    void endpointAccountScopeKeepsAccountAsCeilingSemantics() {
        mockList();
        InfrastructurePlatformLinkVO row = listRow(invoker.invoke(
                scoped(McpCredentialScope.ENDPOINT_ACCOUNT),
                "infra_platform_links", "list", args()));
        assertEquals("ops@corp", row.getAccount(),
                "endpoint-account 档保留账号——正是用户口径「最多能查到连接串/账号」");
        assertEquals("https://kafka-qa.internal:8080", row.getUrl());
        assertTrue(row.isHasSecret());
    }

    @Test
    void endpointScopeNullsAccountButKeepsUrl() {
        mockList();
        InfrastructurePlatformLinkVO row = listRow(invoker.invoke(
                scoped(McpCredentialScope.ENDPOINT),
                "infra_platform_links", "list", args()));
        assertNull(row.getAccount(), "endpoint 档账号置 null（口径天花板：看不到账号）");
        assertEquals("https://kafka-qa.internal:8080", row.getUrl(),
                "url 保留（类比 console-link 仅 view 可见：入口坐标不是凭据）");
        assertTrue(row.isHasSecret(), "布尔位任何档都在");
    }

    @Test
    void metaScopeNullsAccountButKeepsUrl() {
        mockList();
        InfrastructurePlatformLinkVO row = listRow(invoker.invoke(scoped(McpCredentialScope.META),
                "infra_platform_links", "list", args()));
        assertNull(row.getAccount(), "meta 档账号置 null");
        assertEquals("https://kafka-qa.internal:8080", row.getUrl());
        assertTrue(row.isHasSecret());
        assertEquals("kafka-console", row.getLinkName(), "目录元信息不动（口径裁的是凭据坐标）");
    }

    // ───────────────────────── ② 四档矩阵：get（单查旁路同裁） ─────────────────────────

    @ParameterizedTest
    @EnumSource(McpCredentialScope.class)
    void getHonorsSameScopeTrimmingAsList(McpCredentialScope scope) {
        mockList();
        InfrastructurePlatformLinkVO row = (InfrastructurePlatformLinkVO) invoker.invoke(
                scoped(scope), "infra_platform_links", "get", args("id", 1L));
        boolean accountVisible = scope.revealsPrincipal();
        assertEquals(accountVisible ? "ops@corp" : null, row.getAccount(),
                "get 单查与 list 同款裁剪（scope=" + scope.wireName() + "）——否则单查就是后门");
        assertEquals("https://kafka-qa.internal:8080", row.getUrl(),
                "url 任何档保留（scope=" + scope.wireName() + "）");
        assertTrue(row.isHasSecret(), "布尔位任何档都在（scope=" + scope.wireName() + "）");
    }

    // ───────────────────────── ③ 存量 key 零变化 ─────────────────────────

    @Test
    void legacyAndFullPrincipalsGetTheSameInstanceUntouched() {
        InfrastructurePlatformLinkVO link = fullLink();
        when(platform.list()).thenReturn(Collections.singletonList(link));
        assertSame(link, listRow(invoker.invoke(legacyPrincipal(),
                "infra_platform_links", "list", args())),
                "存量 key（full 档）返回同一实例——默认档零复制零变化");
        assertSame(link, invoker.invoke(scoped(McpCredentialScope.FULL),
                "infra_platform_links", "get", args("id", 1L)),
                "full 档 get 同样不复制");
        assertEquals("ops@corp", link.getAccount(), "裁剪绝不能改 service 返回的原行");
    }

    // ───────────────────────── ④ list 过滤/分页与裁剪正交 ─────────────────────────

    @Test
    void paginationAndKeywordStillWorkUnderRestrictedScope() {
        when(platform.list()).thenReturn(Arrays.asList(fullLink(), new InfrastructurePlatformLinkVO(
                2L, "middleware", "redis-console", "qa",
                "https://redis-qa.internal:8001", "ops2@corp", false,
                null, Integer.valueOf(1), "bob", Instant.parse("2026-11-02T00:00:00Z"))));
        Object result = invoker.invoke(scoped(McpCredentialScope.META),
                "infra_platform_links", "list",
                args("keyword", "redis", "pageSize", 10));
        @SuppressWarnings("unchecked")
        PageResult<InfrastructurePlatformLinkVO> page = (PageResult<InfrastructurePlatformLinkVO>) result;
        assertEquals(1, page.getTotal(), "total 仍按未裁剪口径计数（裁剪只动出参字段）");
        assertNull(page.getRecords().get(0).getAccount(), "meta 档命中行账号置 null");
        assertEquals("redis-console", page.getRecords().get(0).getLinkName());
    }
}

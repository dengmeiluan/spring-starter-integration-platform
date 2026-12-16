package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 2026-11-20 凭据口径（credentialScope 四档）在 MCP 连接面的行为锁。
 *
 * <p>口径是「同一份连接数据，不同 key 看到不同深度的凭据坐标」：full=现状全量、
 * endpoint-account=连接串+账号（揭示位清空）、endpoint=仅连接串、meta=只剩目录元信息。
 * 本测试钉四件事：
 * <ol>
 *   <li><b>四档逐档裁剪</b>：connectionEnvelope 逐行按调用方口径构造副本，
 *       目录元信息（名称/环境/健康位）任何档都不动；</li>
 *   <li><b>信封回显</b>：envelope.credentialScope 告诉调用方 null 是「无权看」不是「没有」；</li>
 *   <li><b>旁路同裁</b>：refresh 结果与 resources/read 的连接行同款裁剪——只裁 list
 *       的话这两条就是绕过口径的后门；统一搜索 CONNECTION 分区结构性不含凭据坐标
 *       （投影只有目录元信息），用测试钉住「任何档都不出现」；</li>
 *   <li><b>存量 key 零变化</b>：无 scope 的 principal 一律按 full 解释（默认档钉死）。</li>
 * </ol>
 */
class McpCredentialScopeTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final InfrastructurePlatformLinkService platform = mock(InfrastructurePlatformLinkService.class);
    private final InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
    private final InfrastructureResourceLocatorService resources =
            mock(InfrastructureResourceLocatorService.class);
    private final McpToolInvoker invoker = new McpToolInvoker(platform, connections, resources);

    // ───────────────────────── 夹具 ─────────────────────────

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }

    /** 四档 principal：store key 语义（SOURCE_KEY_STORE），除口径外完全同参。 */
    private static McpPrincipal scoped(McpCredentialScope scope) {
        return new McpPrincipal("scoped-key",
                new HashSet<String>(Arrays.asList("infra:connection:view")), false,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "key-1", scope);
    }

    /** 老 6 参构造器（2026-11-20 之前的全部调用形态）：必须落 full 默认档。 */
    private static McpPrincipal legacyPrincipal() {
        return new McpPrincipal("legacy-key",
                new HashSet<String>(Arrays.asList("infra:connection:view")), false,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "key-legacy");
    }

    /** 带全套凭据坐标与目录元信息的连接行。 */
    private static InfrastructureConnectionVO fullConnection() {
        Map<String, String> detail = new LinkedHashMap<String, String>();
        detail.put("endpoint", "mysql-qa.internal:3306");
        detail.put("username", "app_rw");
        return InfrastructureConnectionVO.builder()
                .connectionId("c-1")
                .displayName("orders-db")
                .environment("qa")
                .productType("MYSQL")
                .endpointSummary("mysql-qa.internal:3306")
                .principalSummary("app_rw")
                .detailFields(detail)
                .allowedRevealFields(Arrays.asList("password"))
                .allowedCopyFormats(Arrays.asList("jdbc-url"))
                .healthState("HEALTHY")
                .build();
    }

    private void mockListPage(final List<InfrastructureConnectionVO> data) {
        when(connections.list(any())).thenAnswer(invocation -> {
            InfrastructureConnectionQuery query =
                    (InfrastructureConnectionQuery) invocation.getArgument(0);
            int from = Math.min((query.getPageNum() - 1) * query.getPageSize(), data.size());
            int to = Math.min(from + query.getPageSize(), data.size());
            return new InfrastructureConnectionListVO(
                    new ArrayList<InfrastructureConnectionVO>(data.subList(from, to)),
                    null, Collections.<String>emptyList(), null, false,
                    null, null, null, Collections.emptyList(),
                    data.size(), InfrastructureConnectionListVO.ConnectionFacets.empty());
        });
    }

    private static InfrastructureConnectionVO rowAt(Object result, int index) {
        @SuppressWarnings("unchecked")
        List<InfrastructureConnectionVO> records =
                (List<InfrastructureConnectionVO>) ((Map<String, Object>) result).get("records");
        return records.get(index);
    }

    // ───────────────────────── ① 四档逐档裁剪 ─────────────────────────

    @Test
    void fullScopeKeepsEverythingAndEchoesFull() {
        mockListPage(Collections.singletonList(fullConnection()));
        Object result = invoker.invoke(scoped(McpCredentialScope.FULL),
                "infra_connections", "list", args("pageSize", 20));
        InfrastructureConnectionVO row = rowAt(result, 0);
        assertEquals("mysql-qa.internal:3306", row.getEndpointSummary(), "full 档连接串原样");
        assertEquals("app_rw", row.getPrincipalSummary(), "full 档账号摘要原样");
        assertEquals(2, row.getDetailFields().size(), "full 档细节 Map 原样");
        assertEquals(1, row.getAllowedRevealFields().size(), "full 档揭示位原样");
        assertEquals(1, row.getAllowedCopyFormats().size(), "full 档复制位原样");
        assertEquals("full", ((Map<String, Object>) result).get("credentialScope"),
                "信封回显调用方口径");
    }

    @Test
    void endpointAccountScopeKeepsSummariesButTrimsDetailToTierFamily() {
        mockListPage(Collections.singletonList(fullConnection()));
        Object result = invoker.invoke(scoped(McpCredentialScope.ENDPOINT_ACCOUNT),
                "infra_connections", "list", args("pageSize", 20));
        InfrastructureConnectionVO row = rowAt(result, 0);
        assertEquals("mysql-qa.internal:3306", row.getEndpointSummary(),
                "endpoint-account 档保留连接串摘要（用户点名诉求：最多查到连接串/账号）");
        assertEquals("app_rw", row.getPrincipalSummary(), "endpoint-account 档保留账号摘要");
        // 档内明细（2026-11-22）：detailFields 按档允许族（坐标∪账号）裁剪而非整档清空
        // ——夹具 endpoint ∈ 坐标族（本波目录补收真实键）、username ∈ 账号族，均保留
        assertEquals(new LinkedHashSet<String>(Arrays.asList("endpoint", "username")),
                row.getDetailFields().keySet(),
                "endpoint-account 档明细 = 原始 ∩ 档允许族");
        assertTrue(row.getAllowedRevealFields().isEmpty(), "endpoint-account 档揭示位清空（受限 key 不得揭示）");
        assertTrue(row.getAllowedCopyFormats().isEmpty(), "endpoint-account 档复制位清空");
        assertEquals("orders-db", row.getDisplayName(), "目录元信息任何档都不动");
        assertEquals("HEALTHY", row.getHealthState(), "健康位任何档都不动");
        assertEquals("endpoint-account", ((Map<String, Object>) result).get("credentialScope"));
    }

    @Test
    void endpointScopeKeepsOnlyEndpointSummary() {
        mockListPage(Collections.singletonList(fullConnection()));
        Object result = invoker.invoke(scoped(McpCredentialScope.ENDPOINT),
                "infra_connections", "list", args("pageSize", 20));
        InfrastructureConnectionVO row = rowAt(result, 0);
        assertEquals("mysql-qa.internal:3306", row.getEndpointSummary(), "endpoint 档连接串保留");
        assertNull(row.getPrincipalSummary(), "endpoint 档账号摘要置 null");
        assertEquals(Collections.singleton("endpoint"), row.getDetailFields().keySet(),
                "endpoint 档明细 = 原始 ∩ 坐标族（endpoint 真实键本波入目录）");
        assertTrue(row.getAllowedRevealFields().isEmpty(), "endpoint 档揭示位清空");
        assertTrue(row.getAllowedCopyFormats().isEmpty(), "endpoint 档复制位清空");
        assertEquals("endpoint", ((Map<String, Object>) result).get("credentialScope"));
    }

    @Test
    void metaScopeStripsBothSummaries() {
        mockListPage(Collections.singletonList(fullConnection()));
        Object result = invoker.invoke(scoped(McpCredentialScope.META),
                "infra_connections", "list", args("pageSize", 20));
        InfrastructureConnectionVO row = rowAt(result, 0);
        assertNull(row.getEndpointSummary(), "meta 档连接串置 null");
        assertNull(row.getPrincipalSummary(), "meta 档账号摘要置 null");
        assertTrue(row.getDetailFields().isEmpty(), "meta 档细节 Map 置空");
        assertTrue(row.getAllowedRevealFields().isEmpty(), "meta 档揭示位清空");
        assertTrue(row.getAllowedCopyFormats().isEmpty(), "meta 档复制位清空");
        assertEquals("c-1", row.getConnectionId(), "meta 档仍是目录（只是没有凭据坐标）");
        assertEquals("orders-db", row.getDisplayName());
        assertEquals("meta", ((Map<String, Object>) result).get("credentialScope"));
    }

    // ───────────────────────── ② 存量 key 零变化 ─────────────────────────

    @Test
    void legacyPrincipalWithoutScopeBehavesExactlyAsFull() {
        mockListPage(Collections.singletonList(fullConnection()));
        Object result = invoker.invoke(legacyPrincipal(),
                "infra_connections", "list", args("pageSize", 20));
        InfrastructureConnectionVO row = rowAt(result, 0);
        // 默认档=现状：所有凭据坐标原样，信封如实回显 full——存量 key（无该字段的
        // 落库记录）与老构造器装配的 principal 都走这条路径，行为必须逐字段不变
        assertEquals("mysql-qa.internal:3306", row.getEndpointSummary());
        assertEquals("app_rw", row.getPrincipalSummary());
        assertEquals(2, row.getDetailFields().size());
        assertEquals(1, row.getAllowedRevealFields().size());
        assertEquals(1, row.getAllowedCopyFormats().size());
        assertEquals("full", ((Map<String, Object>) result).get("credentialScope"));
    }

    // ───────────────────────── ③ 旁路同裁：refresh ─────────────────────────

    @Test
    void refreshResultRowsAreTrimmedWithCallerScope() {
        // refresh 是写动作：allow-write + 双权限 + confirm
        McpPrincipal writer = new McpPrincipal("scoped-writer",
                new HashSet<String>(Arrays.asList("infra:connection:view",
                        "infra:connection:refresh")), true,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "key-2",
                McpCredentialScope.ENDPOINT);
        InfrastructureConnectionListVO refreshed = new InfrastructureConnectionListVO(
                Collections.singletonList(fullConnection()),
                null, Collections.<String>emptyList(), null, false,
                null, null, null, Collections.emptyList(),
                1L, InfrastructureConnectionListVO.ConnectionFacets.empty());
        when(connections.refresh(any())).thenReturn(refreshed);

        Object result = invoker.invoke(writer, McpToolRegistry.TOOL_OPS_WRITE, "connection-refresh",
                args("confirm", Boolean.TRUE, "environments",
                        Arrays.asList("qa")));
        @SuppressWarnings("unchecked")
        List<InfrastructureConnectionVO> records =
                ((InfrastructureConnectionListVO) result).getRecords();
        // 刷出来的新目录与 list 同源同裁：否则「刷新」就是绕过口径的后门
        assertEquals("mysql-qa.internal:3306", records.get(0).getEndpointSummary());
        assertNull(records.get(0).getPrincipalSummary());
        assertEquals(Collections.singleton("endpoint"), records.get(0).getDetailFields().keySet(),
                "endpoint 档明细 = 原始 ∩ 坐标族");
        assertTrue(records.get(0).getAllowedRevealFields().isEmpty());
        assertTrue(records.get(0).getAllowedCopyFormats().isEmpty());
    }

    @Test
    void refreshResultRowsAreTrimmedWhenFullScopeWithScopeOverrides() {
        // 2026-11-21 波9：full 档 + 无基线 allowlist + 启用 override——「无裁剪力」短路
        // 若只看档位与 allowlist，refresh 回的就是未收窄全量行（list/get 按 override
        // 收窄、refresh 全量，同一把 key 两条路两个口径），短路必须把 override 计入
        Map<String, Object> match = new LinkedHashMap<String, Object>();
        match.put("productType", "MYSQL");
        Map<String, Object> entry = new LinkedHashMap<String, Object>();
        entry.put("match", match);
        entry.put("fieldAllowlist", Arrays.asList("username"));
        McpPrincipal writer = new McpPrincipal("override-writer",
                new HashSet<String>(Arrays.asList("infra:connection:view",
                        "infra:connection:refresh")), true,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "key-3",
                new McpCredentialPolicy(McpCredentialScope.FULL, null, null,
                        Collections.singletonList(entry), 0L));
        InfrastructureConnectionListVO refreshed = new InfrastructureConnectionListVO(
                Collections.singletonList(fullConnection()),
                null, Collections.<String>emptyList(), null, false,
                null, null, null, Collections.emptyList(),
                1L, InfrastructureConnectionListVO.ConnectionFacets.empty());
        when(connections.refresh(any())).thenReturn(refreshed);

        Object result = invoker.invoke(writer, McpToolRegistry.TOOL_OPS_WRITE, "connection-refresh",
                args("confirm", Boolean.TRUE, "environments",
                        Arrays.asList("qa")));
        @SuppressWarnings("unchecked")
        List<InfrastructureConnectionVO> records =
                ((InfrastructureConnectionListVO) result).getRecords();
        InfrastructureConnectionVO row = records.get(0);
        assertNull(row.getEndpointSummary(),
                "endpoint 族不在 override 有效清单内：连接串摘要归零（未收窄则此处泄露）");
        assertEquals("app_rw", row.getPrincipalSummary(),
                "username ∈ 账号族：账号摘要按 override 有效口径保留");
        assertEquals(Collections.singleton("username"), row.getDetailFields().keySet(),
                "detailFields 按 override 有效清单收窄到仅 username（未收窄则是 endpoint+username 两键）");
    }

    // ───────────────────────── ③ 旁路同裁：resources/read ─────────────────────────

    @Test
    void resourceReadConnectionRowHonorsCallerScope() throws Exception {
        InfrastructureConnectionListVO page = new InfrastructureConnectionListVO(
                Collections.singletonList(fullConnection()),
                null, Collections.<String>emptyList(), null, false,
                null, null, null, Collections.emptyList(),
                1L, InfrastructureConnectionListVO.ConnectionFacets.empty());
        when(connections.list(any())).thenReturn(page);
        McpResourceReader reader = new McpResourceReader(connections, null, null, JSON);

        String fullJson = itemJsonOf(reader, scoped(McpCredentialScope.FULL));
        assertTrue(fullJson.contains("mysql-qa.internal:3306"), "full 档资源面连接串可见");
        assertTrue(fullJson.contains("app_rw"), "full 档资源面账号可见");

        String metaJson = itemJsonOf(reader, scoped(McpCredentialScope.META));
        assertFalse(metaJson.contains("mysql-qa.internal:3306"),
                "meta 档资源面不得透出连接串（工具面裁了、资源面不裁=后门）");
        assertFalse(metaJson.contains("app_rw"), "meta 档资源面不得透出账号摘要");
        assertTrue(metaJson.contains("orders-db"), "目录元信息仍然可见");
    }

    /** resources/read 单连接：取 contents[0].text（payload JSON）里的 item。 */
    private static String itemJsonOf(McpResourceReader reader, McpPrincipal principal) throws Exception {
        Map<String, Object> result = reader.read(principal, "infra://connections/c-1");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> contents =
                (List<Map<String, Object>>) result.get("contents");
        return String.valueOf(contents.get(0).get("text"));
    }

    // ───────────────────────── ③ 统一搜索：结构性无凭据坐标（任何档） ─────────────────────────

    @Test
    void unifiedSearchConnectionPartitionCarriesNoCredentialCoordinatesUnderAnyScope() throws Exception {
        InfrastructureUnifiedSearchDocMapper mapper = mock(InfrastructureUnifiedSearchDocMapper.class);
        InfrastructureUnifiedSearchDoc doc = new InfrastructureUnifiedSearchDoc();
        doc.setObjectType("CONNECTION");
        doc.setObjectKey("c-1");
        doc.setTitle("orders-db");
        doc.setSubtitle("MYSQL · mysql-qa");
        doc.setEnvironment("qa");
        doc.setProductType("MYSQL");
        doc.setHealthState("HEALTHY");
        when(mapper.search(any(), any(), any(), anyInt(), any(), any()))
                .thenReturn(Collections.singletonList(doc));
        McpToolInvoker unified = new McpToolInvoker(platform, connections, resources,
                mock(InfrastructureConfigCenterService.class), mapper, null);

        // 最严档（meta）下跑一次：命中行里不得出现凭据坐标键——CONNECTION 分区投影
        // （InfraUnifiedSearchDocMaintainer#toConnectionDoc）只落目录元信息，此测试
        // 把这个结构性事实钉住：往投影/VO 加凭据字段的人会在这里被拦下
        for (McpCredentialScope scope : McpCredentialScope.values()) {
            Object result = unified.invoke(scoped(scope), "infra_unified_search", "search",
                    args("q", "orders"));
            String json = JSON.writeValueAsString(result);
            assertNotNull(result, "scope=" + scope.wireName());
            for (String banned : Arrays.asList("endpointSummary", "principalSummary",
                    "detailFields", "allowedRevealFields", "allowedCopyFormats")) {
                assertFalse(json.contains(banned),
                        "统一搜索 CONNECTION 分区不得出现 " + banned + "（scope=" + scope.wireName() + "）");
            }
            assertTrue(json.contains("orders-db"), "目录元信息照常返回（scope=" + scope.wireName() + "）");
        }
        // VO 侧结构性对账：条目字段就是 7 个目录元信息键，与 credentialScope 无交集
        Set<String> voFields = new LinkedHashSet<String>();
        for (java.lang.reflect.Field field
                : io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO.class.getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                voFields.add(field.getName());
            }
        }
        assertEquals(new LinkedHashSet<String>(Arrays.asList(
                        "objectType", "objectKey", "title", "subtitle",
                        "environment", "productType", "healthState")),
                voFields, "统一搜索 VO 字段集=目录元信息七键（加凭据字段必须先过口径测试）");
    }
}

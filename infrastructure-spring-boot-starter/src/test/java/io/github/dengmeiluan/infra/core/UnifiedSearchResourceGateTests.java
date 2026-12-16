package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.mcp.McpToolDefinition;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 统一搜索 RESOURCE/SOURCE 行级放行 + MCP_TOOL/MCP_KEY 权限门（2026-11-21 波8 R166 B4）
 * 的行为面与文本契约。
 *
 * <p>判例背景（详见 {@code InfrastructureUnifiedSearchService#searchableObjectTypes}
 * javadoc）：RESOURCE 曾经因行级授权缺口 fail-closed；本次以 V19 的 source_keys 列 +
 * 与资源主查询同链路的授权 source_key 集下放（数组求交）补齐判据后放行。判据不满足时
 * **单行丢弃而非组放行**——不同资源行挂不同来源，一行判据失败只丢那一行，组级全放/
 * 全禁都会把「部分来源可见」的用户推向两个错极端之一。</p>
 */
public final class UnifiedSearchResourceGateTests {

    private UnifiedSearchResourceGateTests() {
    }

    private static final String CONNECTION_VIEW = "infra:connection:view";
    private static final String LOCATOR_VIEW = "infra:resource-locator:view";
    private static final String MCP_OVERVIEW = "infra:mcp:overview";
    /** 64 位 hex 的合法 source_key 形状（sha256 输出）。 */
    private static final String KEY_A = repeat('a', 64);
    private static final String KEY_B = repeat('b', 64);

    private static String repeat(char c, int len) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) {
            sb.append(c);
        }
        return sb.toString();
    }

    private static InfraUser userWith(String... permissions) {
        Set<String> perms = new HashSet<String>(Arrays.asList(permissions));
        return new InfraUser(1L, "tester", perms);
    }

    // ──── 白名单：RESOURCE/SOURCE/MCP_TOOL/MCP_KEY 扩列 ────

    /** 资源定位权 → RESOURCE/PLATFORM_LINK/SOURCE 同域放行，且序与 GROUP_ORDER 一致。 */
    @Test
    public void locatorViewGrantsResourcePlatformLinkAndSourceInGroupOrder() {
        List<String> types = InfrastructureUnifiedSearchService.searchableObjectTypes(
                new HashSet<String>(Arrays.asList(LOCATOR_VIEW)));
        assertEquals(Arrays.asList("RESOURCE", "PLATFORM_LINK", "SOURCE"), types,
                "资源定位域三组按 GROUP_ORDER 同序放行（RESOURCE 判据在 QueryService 侧解析）");
    }

    /** MCP 管理权 → MCP_TOOL/MCP_KEY 两 group 放行；不给资源定位权就不能见资源域对象。 */
    @Test
    public void mcpOverviewGrantsOnlyMcpGroups() {
        List<String> types = InfrastructureUnifiedSearchService.searchableObjectTypes(
                new HashSet<String>(Arrays.asList(MCP_OVERVIEW)));
        assertEquals(Arrays.asList("MCP_TOOL", "MCP_KEY"), types,
                "infra:mcp:overview 只放行 MCP 两组，不得夹带任何其它域");
    }

    /** 全权 → 七类白名单的完整固定序（GROUP_ORDER 的单一真相）。 */
    @Test
    public void fullPermissionsProduceTheSevenTypeWhitelistInGroupOrder() {
        List<String> types = InfrastructureUnifiedSearchService.searchableObjectTypes(
                new HashSet<String>(Arrays.asList(
                        CONNECTION_VIEW, "infra:config:view", LOCATOR_VIEW, MCP_OVERVIEW)));
        assertEquals(Arrays.asList(
                "CONNECTION", "CONFIG", "RESOURCE", "PLATFORM_LINK",
                "SOURCE", "MCP_TOOL", "MCP_KEY"), types);
    }

    /** 新组的中文标签（前端分组头直接消费，缺标签会渲染裸枚举值）。 */
    @Test
    public void newGroupsHaveChineseLabels() {
        assertEquals("来源", InfrastructureUnifiedSearchService.objectTypeLabel("SOURCE"));
        assertEquals("MCP 工具", InfrastructureUnifiedSearchService.objectTypeLabel("MCP_TOOL"));
        assertEquals("MCP 密钥", InfrastructureUnifiedSearchService.objectTypeLabel("MCP_KEY"));
    }

    // ──── 行级判据：下推与 fail-closed 降级 ────

    /** 记录 mapper 实际收到参数的替身。 */
    private static final class RecordingMapper implements InfrastructureUnifiedSearchDocMapper {
        List<String> objectTypes;
        List<String> authzSourceKeys;
        int searchCalls;
        List<InfrastructureUnifiedSearchDoc> result = new ArrayList<InfrastructureUnifiedSearchDoc>();

        @Override
        public List<InfrastructureUnifiedSearchDoc> search(String keyword,
                List<String> prefixTokens, List<String> objectTypes, int limit,
                List<String> authzSourceKeys, List<String> configEnvironments) {
            this.searchCalls++;
            this.objectTypes = objectTypes;
            this.authzSourceKeys = authzSourceKeys;
            return result;
        }

        @Override
        public List<InfrastructureUnifiedSearchDoc> searchExact(String keyword,
                List<String> objectTypes, int limit, List<String> authzSourceKeys,
                List<String> environments, List<String> namespaceIds,
                List<String> configEnvironments) {
            return Collections.emptyList();
        }

        @Override
        public List<InfrastructureUnifiedSearchDoc> searchPrefix(String keywordPrefix,
                List<String> objectTypes, int limit, List<String> authzSourceKeys,
                List<String> environments, List<String> namespaceIds,
                List<String> configEnvironments) {
            return Collections.emptyList();
        }

        @Override
        public List<InfrastructureUnifiedSearchDoc> searchScoped(String keyword,
                List<String> prefixTokens, List<String> objectTypes, int limit,
                List<String> authzSourceKeys, List<String> environments,
                List<String> namespaceIds, List<String> configEnvironments) {
            return search(keyword, prefixTokens, objectTypes, limit, authzSourceKeys,
                    configEnvironments);
        }

        @Override
        public int upsertBatch(List<InfrastructureUnifiedSearchDoc> docs) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<String> findObjectKeysByType(String objectType) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int deleteByObjectKeys(String objectType, List<String> objectKeys) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int deleteByObjectType(String objectType) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long countByObjectType(String objectType) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int rebuildConfigDocsFromSnapshots() {
            throw new UnsupportedOperationException();
        }

        @Override
        public int rebuildResourceDocs(
                io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin origin) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int upsertResourceDocsByIdentities(
                io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin origin,
                List<String> identities) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int deleteResourceDocsByIdentities(List<String> identities) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int rebuildPlatformLinkDocs() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void setMaintenanceStatementTimeout() {
            throw new UnsupportedOperationException();
        }
    }

    private static InfrastructureSecurityContext sessionOf(final InfraUser user) {
        return new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return user;
            }

            @Override
            public InfraUser authenticateToken(String token) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static InfrastructureCatalogRuntime runtimeOfRealOrigin() {
        Environment environment = mock(Environment.class);
        when(environment.getActiveProfiles()).thenReturn(new String[0]);
        return new InfrastructureCatalogRuntime(environment);
    }

    /**
     * 判据链缺席（依赖未装配）→ RESOURCE/SOURCE 从下推白名单移除，其余分组照常——
     * fail-closed 是「该两组本次不可见」，不是「整个搜索失败」，也不是「无判据放行」。
     */
    @Test
    public void missingAuthzChainDropsResourceAndSourceButKeepsOtherGroups() {
        RecordingMapper mapper = new RecordingMapper();
        InfrastructureUnifiedSearchQueryService service =
                new InfrastructureUnifiedSearchQueryService(mapper, sessionOf(
                        userWith(CONNECTION_VIEW, LOCATOR_VIEW, MCP_OVERVIEW)));
        List<io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO> groups =
                service.search("orders", 8);
        assertFalse(groups.isEmpty() && mapper.searchCalls == 0, "其余分组照常触发 SQL");
        assertEquals(Arrays.asList("CONNECTION", "PLATFORM_LINK", "MCP_TOOL", "MCP_KEY"),
                mapper.objectTypes,
                "判据链缺席时 RESOURCE/SOURCE 必须从下推列表移除（fail-closed 单组降级）");
        assertEquals(null, mapper.authzSourceKeys, "判据链缺席时不得把 null 判据当成全开放行");
    }

    /** 判据链完整 → 授权 source_key 集（形状过滤后）随检索下推，RESOURCE/SOURCE 留在白名单。 */
    @Test
    public void resolvedAuthzKeysAreSanitizedAndPushedDownWithResourceAndSource() {
        RecordingMapper mapper = new RecordingMapper();
        InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
        InfrastructureResourceCatalogMapper catalogMapper =
                mock(InfrastructureResourceCatalogMapper.class);
        when(policy.allowedCatalogScope(any(InfrastructureAccessScope.class),
                any(InfrastructureCatalogAction.class), anySet()))
                .thenReturn(Collections.singletonList(InfrastructureAllowedLocation.builder()
                        .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS)
                        .environment("qa")
                        .build()));
        when(catalogMapper.selectAuthorizedSourceKeys(any(), any()))
                .thenReturn(Arrays.asList(KEY_A, "NOT-A-SHA256", null, KEY_B));
        InfrastructureUnifiedSearchQueryService service =
                new InfrastructureUnifiedSearchQueryService(mapper, sessionOf(userWith(
                        CONNECTION_VIEW, LOCATOR_VIEW)));
        service.setResourceAuthzDeps(policy, catalogMapper, runtimeOfRealOrigin());
        service.search("orders", 8);
        assertTrue(mapper.objectTypes.contains("RESOURCE")
                        && mapper.objectTypes.contains("SOURCE"),
                "判据解析成功时 RESOURCE/SOURCE 必须保留下推（放行的前提就是判据在场）");
        assertEquals(Arrays.asList(KEY_A, KEY_B), mapper.authzSourceKeys,
                "授权集按 sha256 hex 形状过滤后原序下推");
    }

    /** 判据链解析失败（目录禁用抛出/无授权位置）→ RESOURCE/SOURCE 降级，不连坐其它组。 */
    @Test
    public void authzResolutionFailureDegradesResourceGroupsOnly() {
        RecordingMapper mapper = new RecordingMapper();
        InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
        when(policy.allowedCatalogScope(any(InfrastructureAccessScope.class),
                any(InfrastructureCatalogAction.class), anySet()))
                .thenThrow(new RuntimeException("catalog disabled"));
        InfrastructureUnifiedSearchQueryService service =
                new InfrastructureUnifiedSearchQueryService(mapper, sessionOf(userWith(
                        CONNECTION_VIEW, LOCATOR_VIEW)));
        service.setResourceAuthzDeps(policy,
                mock(InfrastructureResourceCatalogMapper.class), runtimeOfRealOrigin());
        service.search("orders", 8);
        assertFalse(mapper.objectTypes.contains("RESOURCE"));
        assertFalse(mapper.objectTypes.contains("SOURCE"),
                "SOURCE 与 RESOURCE 同源同弃——判据链故障不能只废一半");
        assertTrue(mapper.objectTypes.contains("CONNECTION"), "连接组不得被资源域判据连坐");
    }

    // ──── SOURCE 活桥 ────

    private static InfrastructureSourceRegistryRow registryRow(String alias, String dataId) {
        InfrastructureSourceRegistryRow row = new InfrastructureSourceRegistryRow();
        row.setSourceKey(KEY_A);
        row.setProviderType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS);
        row.setEnvironment("qa");
        row.setProductType(io.github.dengmeiluan.infra.catalog.InfrastructureProductType.MYSQL);
        row.setRegistrationAlias(alias);
        row.setConfigGroup("DEFAULT_GROUP");
        row.setDataId(dataId);
        row.setResourceType(InfrastructureResourceType.DATABASE);
        return row;
    }

    private static InfrastructureUnifiedSearchQueryService sourceBridgeService(
            InfrastructureResourceCatalogMapper catalogMapper, InfrastructureCatalogRuntime runtime) {
        InfrastructureUnifiedSearchQueryService service = new InfrastructureUnifiedSearchQueryService(
                new RecordingMapper(), sessionOf(userWith(LOCATOR_VIEW)));
        InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
        service.setResourceAuthzDeps(policy, catalogMapper, runtime);
        return service;
    }

    /** 判据缺席（null/空授权集）→ SOURCE 活桥不触注册表（fail-closed，不放大可见性）。 */
    @Test
    public void sourceBridgeStaysClosedWithoutAuthzKeys() {
        InfrastructureResourceCatalogMapper catalogMapper =
                mock(InfrastructureResourceCatalogMapper.class);
        InfrastructureUnifiedSearchQueryService service = sourceBridgeService(catalogMapper,
                runtimeOfRealOrigin());
        assertTrue(service.searchSourceObjects("quote", null, 8).isEmpty());
        assertTrue(service.searchSourceObjects("quote", Collections.<String>emptyList(), 8).isEmpty());
    }

    /** 命中形态：label=product · env · alias（sourceLabel 同口径）、objectKey=source_key。 */
    @Test
    public void sourceBridgeBuildsHitsFromAuthorizedRegistryRows() {
        InfrastructureResourceCatalogMapper catalogMapper =
                mock(InfrastructureResourceCatalogMapper.class);
        when(catalogMapper.selectSourceRegistryRows(any(), any()))
                .thenReturn(Arrays.asList(registryRow("quote-conn", "quote_conn.properties")));
        InfrastructureUnifiedSearchQueryService service = sourceBridgeService(catalogMapper,
                runtimeOfRealOrigin());
        List<InfrastructureUnifiedSearchVO> hits = service.searchSourceObjects(
                "quote-conn", Collections.singletonList(KEY_A), 8);
        assertEquals(1, hits.size());
        assertEquals("SOURCE", hits.get(0).getObjectType());
        assertEquals(KEY_A, hits.get(0).getObjectKey(),
                "objectKey=source_key——前端 /sources?source= 深链的定位键");
        assertEquals("MYSQL · qa · quote-conn", hits.get(0).getTitle());
        assertTrue(hits.get(0).getSubtitle().contains("qa"));
        // 关键词命不中 alias/dataId → 空组（子串语义，不切 token）
        assertTrue(service.searchSourceObjects("kafka", Collections.singletonList(KEY_A), 8)
                .isEmpty());
    }

    /** 注册表读失败 → SOURCE 组本次缺席（诚实降级，不炸其它分组）。 */
    @Test
    public void sourceBridgeDegradesToEmptyWhenRegistryReadFails() {
        InfrastructureResourceCatalogMapper catalogMapper =
                mock(InfrastructureResourceCatalogMapper.class);
        when(catalogMapper.selectSourceRegistryRows(any(), any()))
                .thenThrow(new RuntimeException("registry down"));
        InfrastructureUnifiedSearchQueryService service = sourceBridgeService(catalogMapper,
                runtimeOfRealOrigin());
        assertTrue(service.searchSourceObjects("quote", Collections.singletonList(KEY_A), 8)
                .isEmpty());
    }

    // ──── MCP_TOOL / MCP_KEY 活桥：权限门内 ────

    /** 工具册替身：McpToolRegistry.register 是私有的（只登记已实现 action），mock 只打 listDefinitions。 */
    private static McpToolRegistry registryOf(String... toolNames) {
        McpToolRegistry registry = mock(McpToolRegistry.class);
        List<McpToolDefinition> definitions = new ArrayList<McpToolDefinition>();
        for (String name : toolNames) {
            definitions.add(new McpToolDefinition(
                    name, "desc", new HashSet<String>(Arrays.asList("list")),
                    true, null, null));
        }
        when(registry.listDefinitions()).thenReturn(definitions);
        return registry;
    }

    /** 无 infra:mcp:overview → 两组都不出，连工具册（纯内存）都不碰。 */
    @Test
    public void mcpBridgeStaysClosedWithoutOverviewPermission() {
        McpToolRegistry registry = registryOf("infra_connections");
        McpKeyService keyService = mock(McpKeyService.class);
        InfrastructureUnifiedSearchQueryService service =
                new InfrastructureUnifiedSearchQueryService(new RecordingMapper(),
                        sessionOf(userWith(CONNECTION_VIEW)));
        service.setMcpBridges(registry, keyService);
        assertTrue(service.searchMcpObjects("infra", userWith(CONNECTION_VIEW), 8).isEmpty());
    }

    /** MCP_TOOL 命中：title/objectKey=工具名（/mcp?mcp-tool= 深链的定位键）。 */
    @Test
    public void mcpBridgeReturnsToolHitsByName() {
        McpKeyService keyService = mock(McpKeyService.class);
        InfrastructureUnifiedSearchQueryService service =
                new InfrastructureUnifiedSearchQueryService(new RecordingMapper(),
                        sessionOf(userWith(MCP_OVERVIEW)));
        service.setMcpBridges(registryOf("infra_connections", "infra_resources"), keyService);
        List<InfrastructureUnifiedSearchVO> hits = service.searchMcpObjects(
                "infra_conn", userWith(MCP_OVERVIEW), 8);
        assertEquals(1, hits.size());
        assertEquals("MCP_TOOL", hits.get(0).getObjectType());
        assertEquals("infra_connections", hits.get(0).getObjectKey());
        assertTrue(hits.get(0).getSubtitle().contains("动作"));
    }

    /** MCP_KEY 命中：title=key 名、objectKey=key id（/mcp?mcp-key= 深链的定位键）。 */
    @Test
    public void mcpBridgeReturnsKeyHitsById() {
        McpKeyService keyService = mock(McpKeyService.class);
        McpKeyRecord record = new McpKeyRecord();
        record.setId("key-42");
        record.setName("ops-readonly");
        record.setOwner("alice");
        when(keyService.list(any(McpKeyService.Caller.class)))
                .thenReturn(Collections.singletonList(record));
        InfrastructureUnifiedSearchQueryService service =
                new InfrastructureUnifiedSearchQueryService(new RecordingMapper(),
                        sessionOf(userWith(MCP_OVERVIEW)));
        service.setMcpBridges(registryOf(), keyService);
        List<InfrastructureUnifiedSearchVO> hits = service.searchMcpObjects(
                "ops", userWith(MCP_OVERVIEW), 8);
        assertEquals(1, hits.size());
        assertEquals("MCP_KEY", hits.get(0).getObjectType());
        assertEquals("key-42", hits.get(0).getObjectKey());
        assertEquals("ops-readonly", hits.get(0).getTitle());
        assertTrue(hits.get(0).getSubtitle().contains("alice"));
    }

    // ──── V19 迁移与 mapper XML 的文本契约 ────

    /**
     * V19 是 RESOURCE 放行的先决条件本身——列缺失会让所有旧行保持 NULL 判据、
     * RESOURCE 分区对所有人不可见（fail-closed 方向的静默失效），迁移无法在单测里
     * 真连 PG，文本契约是这一层唯一可自动化的守卫（判例同 UnifiedSearchDocMigrationTest）。
     *
     * <p>2.0.109 首发事故后定稿 DDL-only（2026-11-21）：存量回填对百万行 catalog 做
     * 不分区段的 UPDATE...GROUP BY，空闲库实测 &gt;30s 必撞连接级 statement_timeout=5000
     * （连接 options 对 Flyway 同样生效）→ 启动失败。此测试反向钉住「回填禁入启动迁移」，
     * 存量判据交由既有分区重算路径补齐（见 {@link #recalcSqlCarriesTheSourceKeysBackfill}）。
     */
    @Test
    public void v19MigrationIsDdlOnlyAndKeepsBackfillOutOfStartupPath() throws Exception {
        Path file = Paths.get("src", "main", "resources", "infra-schema-pg",
                "V19__unified_search_resource_source_keys.sql");
        assertTrue(Files.isRegularFile(file), "缺少 V19 迁移文件");
        String sql = new String(Files.readAllBytes(file), StandardCharsets.UTF_8)
                .toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        assertTrue(sql.contains("add column if not exists source_keys text[]"),
                "V19 必须幂等补 source_keys TEXT[] 列（数组：逻辑组可横跨多来源）");
        assertFalse(sql.contains("update infra_unified_search_doc"),
                "V19 禁止携带存量回填 UPDATE——2.0.109 首发事故判例："
                        + "百万行 catalog 全表 GROUP BY >30s 撞 5s statement_timeout 炸启动；"
                        + "回填由分区重算路径承担（索引友好相关子查询 + 维护路径超时豁免）");
        assertFalse(sql.contains("from infra_resource_catalog"),
                "启动迁移不得读 catalog 大表（判例同上，防回填以其他 SQL 形态回流）");
    }

    /**
     * 回填职责的下落：V19 摘掉存量回填后，分区重算 SQL 必须按 logical_identity
     * 关联子查询聚合活跃位置写 source_keys——漏这一侧=旧行 NULL 判据永不补齐。
     */
    @Test
    public void recalcSqlCarriesTheSourceKeysBackfill() throws Exception {
        Path file = Paths.get("src", "main", "resources", "mapper", "infrastructure",
                "InfrastructureUnifiedSearchDocMapper.xml");
        String xml = new String(Files.readAllBytes(file), StandardCharsets.UTF_8)
                .toLowerCase(Locale.ROOT).replace("&amp;", "&").replaceAll("\\s+", " ");
        assertTrue(xml.contains("from infra_resource_catalog") && xml.contains("active = true"),
                "重算路径必须含活跃位置聚合（V19 DDL-only 化后存量判据的唯一补齐通道）");
    }

    /**
     * 检索 SQL 的 fail-closed 谓词形态：不带判据（authzSourceKeys null）时
     * RESOURCE/SOURCE 行整段丢弃；带判据时 RESOURCE 走数组求交（&&）、SOURCE 走
     * object_key IN。这三个形态写死在 XML 文本里，改形态即红。
     */
    @Test
    public void searchSqlKeepsTheRowLevelFailClosedPredicates() throws Exception {
        Path file = Paths.get("src", "main", "resources", "mapper", "infrastructure",
                "InfrastructureUnifiedSearchDocMapper.xml");
        String xml = new String(Files.readAllBytes(file), StandardCharsets.UTF_8)
                .toLowerCase(Locale.ROOT).replace("&amp;", "&").replaceAll("\\s+", " ");
        assertTrue(xml.contains("object_type not in ('resource', 'source')"),
                "不带判据时 RESOURCE/SOURCE 行必须整段丢弃（fail-closed，不是全开）");
        assertTrue(xml.contains("source_keys && array"),
                "RESOURCE 行级判据=source_keys 与授权集数组求交（TrustedLocationExists 等价）");
        // 2.0.222：参数经 pgjdbc setString 推送为 varchar，ARRAY[...] 因此被推断为
        // varchar[]，而列是 text[]——`text[] && varchar[]` 没有运算符，带判据时整条
        // 检索必报 "operator does not exist"（克隆库 20:55 实测；仅无资源权的 key
        // 走过 null 判据分支才看起来正常）。数组字面量必须显式 ::text[]。
        assertTrue(xml.contains("]::text[]"),
                "授权集数组缺 ::text[] 强转——varchar[] 与 text[] 求交在 PG 上无运算符，带判据检索必炸");
        assertTrue(xml.contains("object_key in"), "SOURCE 行 object_key=source_key 直接 IN 授权集");
        // 物化链：重算与 upsert 都必须写 source_keys（漏一侧=分区新旧行口径分叉）
        assertTrue(xml.replaceAll("\\s+", " ").contains(
                "source_keys = excluded.source_keys"),
                "set-based 重算/upsert 的 ON CONFLICT 分支必须重写 source_keys");
    }
}

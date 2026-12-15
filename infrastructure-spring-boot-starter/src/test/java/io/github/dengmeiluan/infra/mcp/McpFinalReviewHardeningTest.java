package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureDependencyEdgeStore;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.core.InfrastructureTopologyQueryService;
import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.mcp.handler.McpConfigHandler;
import io.github.dengmeiluan.infra.mcp.handler.McpPlatformLinkHandler;
import io.github.dengmeiluan.infra.mcp.handler.McpResourceHandler;
import io.github.dengmeiluan.infra.mcp.handler.McpSearchHandler;
import io.github.dengmeiluan.infra.mcp.handler.McpTopologyHandler;
import io.github.dengmeiluan.infra.mcp.key.InMemoryMcpKeyStore;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.mcp.key.McpKeyLiveProbeService;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.mcp.key.McpKeySpec;
import io.github.dengmeiluan.infra.mcp.key.McpSecretCipher;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 全分支最终评审 Critical-1/2 与 Important-1/2/7 回归守卫（TDD）。
 */
class McpFinalReviewHardeningTest {

    private static DataSource h2(String prefix) {
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setDriverClassName("org.h2.Driver");
        ds.setUrl("jdbc:h2:mem:" + prefix + "_" + UUID.randomUUID().toString().replace("-", "") + ";DB_CLOSE_DELAY=-1");
        ds.setUsername("sa");
        ds.setPassword("");
        return ds;
    }

    @Test
    void critical1_qaOnlyKeyCannotReadOrRefreshProdResourceKeyEvenWhenOmittingEnvironmentParam() {
        InfrastructureResourceLocatorService locator = mock(InfrastructureResourceLocatorService.class);
        InfrastructureResourceLocationVO prodLoc = new InfrastructureResourceLocationVO(
                "rk-prod-orders", "prod", InfrastructureProviderType.NACOS, InfrastructureProductType.MYSQL,
                "prod-alias", "cn-shanghai", "inst-prod", "prod-mysql", "orders_db",
                "ns-prod", "prod", "DEFAULT_GROUP", "mysql_conn.properties",
                Collections.<String, String>emptyMap(), null);
        InfrastructureResourceDetailVO prodDetail = new InfrastructureResourceDetailVO(
                null, Collections.singletonList(prodLoc), Collections.emptyList());
        when(locator.detail(eq("rk-prod-orders"), any(InfrastructureAccessScope.class))).thenReturn(prodDetail);
        when(locator.detail(eq("rk-prod-orders"), any(InfrastructureAccessScope.class),
                eq(Collections.singletonList("qa")))).thenReturn(prodDetail);

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                locator,
                mock(InfrastructureConfigCenterService.class));
        McpResourceHandler handler = new McpResourceHandler(invoker);

        McpCredentialPolicy qaOnlyPolicy = new McpCredentialPolicy(
                McpCredentialScope.ENDPOINT, null, null, Collections.singleton("qa"), null, System.currentTimeMillis());
        McpPrincipal qaPrincipal = new McpPrincipal(
                "qa-agent",
                new HashSet<String>(Arrays.asList("infra:resource-locator:view", "infra:resource-locator:refresh")),
                true, "key",
                Arrays.asList("infra_resources", "infra_ops_write"),
                "k-qa", qaOnlyPolicy);

        Map<String, Object> readArgs = new LinkedHashMap<String, Object>();
        readArgs.put("resourceKey", "rk-prod-orders");
        McpException readEx = assertThrows(McpException.class,
                () -> handler.handleRead(qaPrincipal, "get", readArgs),
                "qa 专用 Key 省略 environment 参数读 prod resourceKey 必须被 SCOPE_FORBIDDEN 拦截");
        assertEquals(-32003, readEx.getCode());

        Map<String, Object> refreshArgs = new LinkedHashMap<String, Object>();
        refreshArgs.put("resourceKey", "rk-prod-orders");
        refreshArgs.put("confirm", Boolean.TRUE);
        McpException refreshEx = assertThrows(McpException.class,
                () -> handler.handleRefreshWrite(qaPrincipal, "resource-refresh-single", refreshArgs),
                "qa 专用 Key 省略 environment 刷新 prod resourceKey 必须被拦截");
        assertEquals(-32003, refreshEx.getCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    void critical2_configSnapshotSearchFindsByDataIdAndEnforcesNamespaceAndEnvScopeInUnifiedSearch() {
        DataSource ds = h2("cfg_search_c2");
        InfrastructureConfigSnapshotStore store = new InfrastructureConfigSnapshotStore(ds, new ObjectMapper());
        long now = System.currentTimeMillis();
        store.upsertBatch(Arrays.asList(
                new InfrastructureConfigSnapshotStore.SnapshotRow(
                        "ns-qa", "qa", "DEFAULT_GROUP", "quotehub-order-qa.yaml", "yaml",
                        "md5-qa", 24, 1, false, "server:\n  port: 8080",
                        Collections.<Integer>emptyList(), "", "quotehub-order-qa.yaml DEFAULT_GROUP server port 8080", now),
                new InfrastructureConfigSnapshotStore.SnapshotRow(
                        "ns-prod", "prod", "DEFAULT_GROUP", "quotehub-order-prod.yaml", "yaml",
                        "md5-prod", 24, 1, false, "server:\n  port: 8080",
                        Collections.<Integer>emptyList(), "", "quotehub-order-prod.yaml DEFAULT_GROUP server port 8080", now)
        ));

        InfrastructureUnifiedSearchQueryService queryService = new InfrastructureUnifiedSearchQueryService(
                mock(InfrastructureUnifiedSearchDocMapper.class),
                mock(InfrastructureSecurityContext.class));
        queryService.setConfigSnapshotStore(store);
        InfrastructureConfigCenterService configCenter = mock(InfrastructureConfigCenterService.class);
        when(configCenter.listNamespaces()).thenReturn(Arrays.asList(
                InfrastructureConfigNamespaceVO.builder()
                        .namespaceId("ns-qa").namespaceName("ns-qa").environment("qa").build(),
                InfrastructureConfigNamespaceVO.builder()
                        .namespaceId("ns-prod").namespaceName("ns-prod").environment("prod").build()));
        queryService.setConfigCenterService(configCenter);

        Set<String> perms = Collections.singleton("infra:config:view");
        List<InfrastructureUnifiedSearchVO> qaOnly = queryService.searchConfigObjects(
                "quotehub-order", perms, Collections.singletonList("qa"), Collections.singletonList("ns-qa"), 10);
        assertEquals(1, qaOnly.size(), "按 dataId 检索必须命中且仅返回授权环境/命名空间配置");
        assertEquals("quotehub-order-qa.yaml", qaOnly.get(0).getTitle());
        assertEquals("qa", qaOnly.get(0).getEnvironment(), "VO 必须回填 environment 供统一作用域过滤");

        McpToolInvoker invoker = mock(McpToolInvoker.class);
        Map<String, Object> prodItem = new LinkedHashMap<String, Object>();
        prodItem.put("objectType", "CONFIG");
        prodItem.put("objectKey", "ns-prod|DEFAULT_GROUP|quotehub-order-prod.yaml");
        prodItem.put("title", "quotehub-order-prod.yaml");
        Map<String, Object> qaItem = new LinkedHashMap<String, Object>();
        qaItem.put("objectType", "CONFIG");
        qaItem.put("objectKey", "ns-qa|DEFAULT_GROUP|quotehub-order-qa.yaml");
        qaItem.put("title", "quotehub-order-qa.yaml");
        qaItem.put("environment", "qa");
        Map<String, Object> group = new LinkedHashMap<String, Object>();
        group.put("objectType", "CONFIG");
        group.put("items", Arrays.asList(prodItem, qaItem));
        Map<String, Object> rawResp = new LinkedHashMap<String, Object>();
        rawResp.put("groups", Collections.singletonList(group));
        when(invoker.invokeDomainAction(eq("infra_unified_search"), eq("search"), any(), any())).thenReturn(rawResp);

        McpPrincipal nsRestricted = new McpPrincipal(
                "ns-qa-agent", perms, false, "key",
                Collections.singletonList("infra_search"), "k-ns",
                new McpCredentialPolicy(McpCredentialScope.FULL, null, Collections.singleton("ns-qa"), null, null, now));
        McpSearchHandler searchHandler = new McpSearchHandler(invoker);
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("keyword", "quotehub-order");
        Map<String, Object> filtered = (Map<String, Object>) searchHandler.handle(nsRestricted, "search", args);
        assertEquals(Integer.valueOf(1), filtered.get("returned"), "仅限 ns-qa 的 Key 不得返回 ns-prod CONFIG");
    }

    @Test
    void important1_preQuotaValidationRejectsPermissionAndScopeViolationsWithoutConsumingQuota() {
        McpAccessService accessService = mock(McpAccessService.class);
        McpPrincipal qaViewerNoConfigPerm = new McpPrincipal(
                "qa-viewer",
                Collections.singleton("infra:connection:view"),
                false, "key",
                Arrays.asList("infra_configs", "infra_connections"),
                "k-no-cfg",
                new McpCredentialPolicy(McpCredentialScope.META, null, null, Collections.singleton("qa"), null, System.currentTimeMillis()));
        when(accessService.authenticate(any())).thenReturn(qaViewerNoConfigPerm);

        McpJsonRpcHandler handler = new McpJsonRpcHandler(
                new McpToolRegistry(),
                accessService,
                (p, t, a, args) -> Collections.singletonMap("ok", Boolean.TRUE),
                new ObjectMapper());

        handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":"
                        + "{\"name\":\"infra_configs\",\"arguments\":{\"action\":\"list-configs\",\"environment\":\"qa\"}}}",
                "Bearer dummy", new McpCallContext());
        handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":"
                        + "{\"name\":\"infra_connections\",\"arguments\":{\"action\":\"list\",\"environments\":[\"prod\"]}}}",
                "Bearer dummy", new McpCallContext());
        handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":"
                        + "{\"name\":\"infra_connections\",\"arguments\":{\"action\":\"get\"}}}",
                "Bearer dummy", new McpCallContext());

        verify(accessService, never()).reserveQuota(any());
    }

    @Test
    void important2_snapshotAndEdgeStoresRouteWritesToMaintenancePoolAndReadsToReadPool() {
        DataSource readDs = h2("rw_read");
        DataSource writeDs = h2("rw_write");
        InfrastructureConfigSnapshotStore snapStore =
                new InfrastructureConfigSnapshotStore(readDs, writeDs, new ObjectMapper());
        InfrastructureDependencyEdgeStore edgeStore =
                new InfrastructureDependencyEdgeStore(readDs, writeDs);

        snapStore.upsertBatch(Collections.singletonList(
                new InfrastructureConfigSnapshotStore.SnapshotRow(
                        "ns-qa", "qa", "DEFAULT_GROUP", "app.yaml", "yaml",
                        "m1", 10, 1, false, "a: 1", Collections.<Integer>emptyList(), "", "app.yaml",
                        System.currentTimeMillis())));
        edgeStore.replaceEdgesForConfig("ns-qa|DEFAULT_GROUP|app.yaml", Collections.singletonList(
                new InfrastructureDependencyEdgeStore.DependencyEdge(
                        "APP", "app", "APP_USES_CONFIG", "CONFIG", "ns-qa|DEFAULT_GROUP|app.yaml",
                        "qa", null, "app", "app.yaml", 100, "test")));

        assertEquals(0L, snapStore.countAll());
        assertEquals(1L, new InfrastructureConfigSnapshotStore(writeDs, new ObjectMapper()).countAll());
        assertEquals(0L, edgeStore.countAll());
        assertEquals(1L, new InfrastructureDependencyEdgeStore(writeDs).countAll());
    }

    @Test
    @SuppressWarnings("unchecked")
    void important7_ambiguousNamespaceLiveProbeRestrictedKeyAndTopologyCredentialPolicy() {
        // 7a) 多命名空间环境（qa -> qa, intl-qa）在写操作时返回 AMBIGUOUS_NAMESPACE 而非盲选第一个
        InfrastructureConfigCenterService cc = mock(InfrastructureConfigCenterService.class);
        InfrastructureConfigNamespaceVO ns1 = InfrastructureConfigNamespaceVO.builder()
                .namespaceId("ns-qa").namespaceName("qa").environment("qa").configCount(10).build();
        InfrastructureConfigNamespaceVO ns2 = InfrastructureConfigNamespaceVO.builder()
                .namespaceId("ns-intl-qa").namespaceName("intl-qa").environment("qa").configCount(5).build();
        when(cc.listNamespaces()).thenReturn(Arrays.asList(ns1, ns2));
        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                cc);
        McpConfigHandler cfgHandler = new McpConfigHandler(invoker);
        McpPrincipal writer = new McpPrincipal(
                "writer",
                new HashSet<String>(Arrays.asList("infra:config:view", "infra:config:write")),
                true, "key",
                Arrays.asList("infra_configs", "infra_config_write"),
                "k-w", McpCredentialPolicy.FULL_POLICY);
        Map<String, Object> writeArgs = new LinkedHashMap<String, Object>();
        writeArgs.put("environment", "qa");
        writeArgs.put("group", "DEFAULT_GROUP");
        writeArgs.put("dataId", "a.yaml");
        writeArgs.put("content", "k: v");
        writeArgs.put("baseMd5", "m1");
        writeArgs.put("confirm", Boolean.TRUE);
        McpException ambig = assertThrows(McpException.class,
                () -> cfgHandler.handleWrite(writer, "publish-config", writeArgs),
                "一对多命名空间环境写操作不得盲选首个命名空间");
        assertEquals(-32602, ambig.getCode());
        assertTrue(String.valueOf(ambig.getMessage()).contains("AMBIGUOUS_NAMESPACE"));

        // 7b) LiveProbe 对仅授权 infra_connections:get 的 Key 应将第 4 步标为 skipped 且整体 ok=true
        McpProperties mcpProps = new McpProperties();
        McpKeyService keyService = new McpKeyService(
                mcpProps, new InMemoryMcpKeyStore(), new McpSecretCipher(null),
                new McpToolRegistry(), new NoOpInfrastructureAuditLogger());
        McpKeySpec spec = new McpKeySpec();
        spec.setName("conn-get-only");
        spec.setRole("VIEWER");
        spec.setAllowedTools(Arrays.asList("infra_session", "infra_connections:get"));
        spec.setPermissions(Collections.singletonList("infra:connection:view"));
        McpKeyService.Caller admin = new McpKeyService.Caller("admin", Collections.singleton("infra:mcp:key:manage-all"));
        McpKeyService.Issued issued = keyService.issue(admin, spec);
        McpAccessService accessService = new McpAccessService(mcpProps, new NoOpInfrastructureAuditLogger(), keyService);
        McpJsonRpcHandler rpcHandler = new McpJsonRpcHandler(
                new McpToolRegistry(), accessService, invoker::invoke, new ObjectMapper());
        McpKeyLiveProbeService probeService = new McpKeyLiveProbeService(keyService, rpcHandler, new ObjectMapper());
        Map<String, Object> report = probeService.liveProbe(admin, issued.getRecord().getId());
        assertEquals(Boolean.TRUE, report.get("ok"), "动作白名单仅含 infra_connections:get 时试调不应误报失败: " + report);
        List<Map<String, Object>> steps = (List<Map<String, Object>>) report.get("steps");
        Map<String, Object> step4 = steps.get(3);
        assertEquals(Boolean.TRUE, step4.get("skipped"));

        // 7c) TopologyHandler 遵守 scopeOverrides（prod 覆盖为仅 database 字段应剥离 endpointSummary）且无 config:view 时折叠配置引用
        InfrastructureTopologyQueryService topoSvc = mock(InfrastructureTopologyQueryService.class);
        Map<String, Object> connRow = new LinkedHashMap<String, Object>();
        connRow.put("connectionId", "c-prod-1");
        connRow.put("environment", "prod");
        connRow.put("productType", "MYSQL");
        connRow.put("endpointSummary", "prod-db.internal:3306");
        Map<String, Object> rawTopo = new LinkedHashMap<String, Object>();
        rawTopo.put("appName", "order-svc");
        rawTopo.put("connections", Collections.singletonList(connRow));
        when(topoSvc.appDependencies(eq("order-svc"), any(), any())).thenReturn(rawTopo);

        Map<String, Object> impactRaw = new LinkedHashMap<String, Object>();
        impactRaw.put("connectionId", "c-prod-1");
        impactRaw.put("definingConfigs", Collections.singletonList(Collections.singletonMap("dataId", "secret.yaml")));
        impactRaw.put("referencingConfigs", Collections.singletonList(Collections.singletonMap("dataId", "app.yaml")));
        when(topoSvc.connectionReverseImpact(eq("c-prod-1"), any(), any())).thenReturn(impactRaw);

        invoker.setTopologyQueryService(topoSvc);
        McpTopologyHandler topoHandler = new McpTopologyHandler(invoker);

        Map<String, Object> overrideEntry = new LinkedHashMap<String, Object>();
        overrideEntry.put("match", Collections.singletonMap("environment", "prod"));
        overrideEntry.put("fieldAllowlist", Collections.singletonList("database"));
        McpCredentialPolicy overridePolicy = new McpCredentialPolicy(
                McpCredentialScope.FULL, null, null, null,
                Collections.singletonList(overrideEntry), System.currentTimeMillis());
        McpPrincipal noConfigViewPrincipal = new McpPrincipal(
                "topo-agent",
                Collections.singleton("infra:connection:view"),
                false, "key",
                Collections.singletonList("infra_topology"),
                "k-topo", overridePolicy);

        Map<String, Object> appArgs = new LinkedHashMap<String, Object>();
        appArgs.put("appName", "order-svc");
        Map<String, Object> appOut = (Map<String, Object>) topoHandler.handle(noConfigViewPrincipal, "app-dependencies", appArgs);
        List<Map<String, Object>> conns = (List<Map<String, Object>>) appOut.get("connections");
        assertNull(conns.get(0).get("endpointSummary"),
                "prod scopeOverride 仅允许 database 字段时必须剥离 endpointSummary");

        Map<String, Object> impactArgs = new LinkedHashMap<String, Object>();
        impactArgs.put("connectionId", "c-prod-1");
        Map<String, Object> impactOut = (Map<String, Object>) topoHandler.handle(noConfigViewPrincipal, "connection-impact", impactArgs);
        assertEquals(Boolean.TRUE, impactOut.get("configRefsRedacted"),
                "无 infra:config:view 权限时 connection-impact 不得裸露配置坐标");
        assertTrue(((List<?>) impactOut.get("definingConfigs")).isEmpty());
        assertTrue(((List<?>) impactOut.get("referencingConfigs")).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void pojoUnifiedSearchGroupsPreservedAndTypesPushedDown() {
        McpToolInvoker invoker = mock(McpToolInvoker.class);
        InfrastructureUnifiedSearchVO cfgQa = new InfrastructureUnifiedSearchVO();
        cfgQa.setObjectType("CONFIG");
        cfgQa.setObjectKey("ns-qa|DEFAULT_GROUP|redis.yaml");
        cfgQa.setTitle("redis.yaml");
        cfgQa.setEnvironment("qa");
        InfrastructureUnifiedSearchVO cfgProd = new InfrastructureUnifiedSearchVO();
        cfgProd.setObjectType("CONFIG");
        cfgProd.setObjectKey("ns-prod|DEFAULT_GROUP|redis.yaml");
        cfgProd.setTitle("redis.yaml");
        cfgProd.setEnvironment("prod");
        InfrastructureUnifiedSearchGroupVO cfgGroup = new InfrastructureUnifiedSearchGroupVO();
        cfgGroup.setObjectType("CONFIG");
        cfgGroup.setLabel("配置");
        cfgGroup.setItems(Arrays.asList(cfgQa, cfgProd));

        Map<String, Object> rawResp = new LinkedHashMap<String, Object>();
        rawResp.put("groups", Collections.singletonList(cfgGroup));
        rawResp.put("count", Integer.valueOf(2));
        org.mockito.ArgumentCaptor<Map<String, Object>> argsCaptor = org.mockito.ArgumentCaptor.forClass(Map.class);
        when(invoker.invokeDomainAction(eq("infra_unified_search"), eq("search"), any(), argsCaptor.capture()))
                .thenReturn(rawResp);

        Set<String> perms = new HashSet<String>(Arrays.asList("infra:config:view", "infra:connection:view"));
        McpPrincipal fullPrincipal = new McpPrincipal(
                "full-agent", perms, false, "key",
                Collections.singletonList("infra_search"), "k-full",
                new McpCredentialPolicy(McpCredentialScope.ENDPOINT, null, null, null, null, System.currentTimeMillis()));
        McpSearchHandler handler = new McpSearchHandler(invoker);

        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("keyword", "redis");
        req.put("types", Collections.singletonList("CONFIG"));
        Map<String, Object> out = (Map<String, Object>) handler.handle(fullPrincipal, "search", req);
        assertEquals(Integer.valueOf(2), out.get("returned"), "真实 InfrastructureUnifiedSearchGroupVO POJO 不得被静默丢弃");
        assertEquals(Integer.valueOf(2), out.get("count"));
        assertEquals(Collections.singletonList("CONFIG"), argsCaptor.getValue().get("types"),
                "types 过滤必须下推到 infra_unified_search.search 以便 SQL 在 LIMIT 前按对象类型过滤");
        List<Map<String, Object>> groups = (List<Map<String, Object>>) out.get("groups");
        assertEquals(1, groups.size());
        assertEquals("CONFIG", groups.get(0).get("objectType"));

        // 环境受限 Key 同样在 POJO 分组上生效
        McpPrincipal qaPrincipal = new McpPrincipal(
                "qa-agent", perms, false, "key",
                Collections.singletonList("infra_search"), "k-qa",
                new McpCredentialPolicy(McpCredentialScope.ENDPOINT, null, null, Collections.singleton("qa"), null, System.currentTimeMillis()));
        Map<String, Object> qaOut = (Map<String, Object>) handler.handle(qaPrincipal, "search", req);
        assertEquals(Integer.valueOf(1), qaOut.get("returned"));
        assertEquals(Integer.valueOf(1), qaOut.get("count"));
    }

    @Test
    void pojoPlatformLinksEnforceEnvironmentScope() {
        McpToolInvoker invoker = mock(McpToolInvoker.class);
        InfrastructurePlatformLinkVO qaLink = new InfrastructurePlatformLinkVO(
                1L, "监控", "QA Grafana", "qa", "https://grafana-qa.internal",
                "ops", false, "", 1, "tester", java.time.Instant.now());
        InfrastructurePlatformLinkVO prodLink = new InfrastructurePlatformLinkVO(
                2L, "监控", "Prod Grafana", "prod", "https://grafana-prod.internal",
                "ops", false, "", 2, "tester", java.time.Instant.now());

        when(invoker.invokeDomainAction(eq("infra_platform_links"), eq("list"), any(), any()))
                .thenReturn(new PageResult<InfrastructurePlatformLinkVO>(2L, Arrays.asList(qaLink, prodLink)));
        when(invoker.invokeDomainAction(eq("infra_platform_links"), eq("get"), any(), any()))
                .thenReturn(prodLink);

        McpPrincipal qaPrincipal = new McpPrincipal(
                "qa-agent", Collections.singleton("infra:resource-locator:view"), false, "key",
                Collections.singletonList("infra_platform_links"), "k-qa-pl",
                new McpCredentialPolicy(McpCredentialScope.ENDPOINT, null, null, Collections.singleton("qa"), null, System.currentTimeMillis()));
        McpPlatformLinkHandler handler = new McpPlatformLinkHandler(invoker);

        PageResult<?> filteredPage = (PageResult<?>) handler.handleRead(
                qaPrincipal, "list", Collections.<String, Object>emptyMap());
        assertEquals(1, filteredPage.getRecords().size(), "环境受限 Key 查询 PageResult<InfrastructurePlatformLinkVO> 时必须过滤掉 prod 链接");
        assertEquals(1L, filteredPage.getTotal());

        McpException ex = assertThrows(McpException.class, () ->
                handler.handleRead(qaPrincipal, "get", Collections.<String, Object>singletonMap("id", Long.valueOf(2L))));
        assertEquals(-32003, ex.getCode());
    }
}

package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.ConfigContentSearchResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.core.InfrastructureTopologyQueryService;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Task 8 RED/GREEN 契约单测：验证 8 领域 Handler 拆分后的高 ROI AI 能力：
 * 1) infra_topology.app-dependencies & connection-impact（走 PG 依赖图 + 凭据口径裁剪）；
 * 2) infra_resources.database-schema-diff（跨环境对比表结构差异）；
 * 3) infra_resources.topic-health（includeClients=true + 多位置 locationCandidates / nextCall）；
 * 4) infra_configs 自动按 environment / leftEnvironment / rightEnvironment 解析 namespaceId + PG 快照检索；
 * 5) infra_tasks(get|list|cancel) 标准工具；
 * 6) table-metadata 默认 includeDdl=false；写工具强制 allowWrite + confirm=true + 禁写 prod。
 */
class McpV2AiWorkflowActionsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final JsonSchemaFactory SCHEMA_FACTORY =
            JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);

    private static InfrastructureResourceGroupVO newGroup(String key, String name,
                                                          InfrastructureProductType productType,
                                                          InfrastructureResourceType resourceType,
                                                          List<String> envs) {
        return new InfrastructureResourceGroupVO(key, name, productType, resourceType, envs,
                envs == null ? 0 : envs.size(), "ACTIVE", null);
    }

    private static McpPrincipal fullReadOnlyPrincipal() {
        Set<String> perms = new LinkedHashSet<String>(Arrays.asList(
                "infra:connection:view", "infra:resource-locator:view", "infra:config:view"));
        return new McpPrincipal("ai-reader", perms, false, McpPrincipal.SOURCE_KEY_STORE,
                Collections.<String>emptyList(), "key-read", McpCredentialPolicy.FULL_POLICY);
    }

    private static McpPrincipal fullWritePrincipal() {
        Set<String> perms = new LinkedHashSet<String>(Arrays.asList(
                "infra:connection:view", "infra:connection:config",
                "infra:resource-locator:view", "infra:resource-locator:config",
                "infra:config:view", "infra:config:write"));
        return new McpPrincipal("ai-writer", perms, true, McpPrincipal.SOURCE_KEY_STORE,
                Collections.<String>emptyList(), "key-write", McpCredentialPolicy.FULL_POLICY);
    }

    @Test
    @SuppressWarnings("unchecked")
    void topologyAppDependenciesAndConnectionImpactUsePgGraphAndRespectCredentialScope() {
        InfrastructureConnectionService connSvc = mock(InfrastructureConnectionService.class);
        InfrastructureResourceLocatorService resSvc = mock(InfrastructureResourceLocatorService.class);
        InfrastructureTopologyQueryService topoSvc = mock(InfrastructureTopologyQueryService.class);

        Map<String, Object> connItem = new LinkedHashMap<String, Object>();
        connItem.put("connectionId", "pg-uat-1");
        connItem.put("productType", "POSTGRESQL");
        connItem.put("environment", "uat");
        connItem.put("endpointSummary", "pc-uat.rds.aliyuncs.com:5432/uat");

        Map<String, Object> graphResult = new LinkedHashMap<String, Object>();
        graphResult.put("appName", "quotehub-backend");
        graphResult.put("configs", Collections.singletonList(Collections.singletonMap("dataId", "quotehub-backend.yaml")));
        graphResult.put("connections", Collections.singletonList(connItem));
        graphResult.put("summary", Collections.singletonMap("connectionCount", Integer.valueOf(1)));

        when(topoSvc.appDependencies(eq("quotehub-backend"), any(), any())).thenReturn(graphResult);

        McpToolInvoker invoker = new McpToolInvoker(null, connSvc, resSvc, null, null, null);
        invoker.setTopologyQueryService(topoSvc);

        // META scope principal must NOT receive endpointSummary
        Set<String> perms = new LinkedHashSet<String>(Arrays.asList("infra:connection:view", "infra:config:view"));
        McpPrincipal metaPrincipal = new McpPrincipal("meta-agent", perms, false,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "key-meta",
                new McpCredentialPolicy(McpCredentialScope.META, null, null, Collections.singleton("uat"), null, System.currentTimeMillis()));

        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("appName", "quotehub-backend");
        Map<String, Object> result = (Map<String, Object>) invoker.invoke(
                metaPrincipal, McpToolRegistry.TOOL_TOPOLOGY, "app-dependencies", args);
        assertEquals("quotehub-backend", result.get("appName"));
        List<Map<String, Object>> conns = (List<Map<String, Object>>) result.get("connections");
        assertEquals(1, conns.size());
        assertNull(conns.get(0).get("endpointSummary"), "META scope must redact endpointSummary in topology result");

        // Verify Draft 2020-12 envelope passes schema
        McpToolRegistry registry = new McpToolRegistry();
        JsonSchema topoSchema = SCHEMA_FACTORY.getSchema(
                MAPPER.valueToTree(registry.find(McpToolRegistry.TOOL_TOPOLOGY).getOutputSchema()));
        Map<String, Object> env = McpStructuredContentNormalizer.wrapSuccess("app-dependencies", result, null);
        assertTrue(topoSchema.validate(MAPPER.valueToTree(env)).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void configsAutoResolvesEnvironmentToNamespaceIdAndUsesPgSnapshotStore() {
        InfrastructureConnectionService connSvc = mock(InfrastructureConnectionService.class);
        InfrastructureResourceLocatorService resSvc = mock(InfrastructureResourceLocatorService.class);
        InfrastructureConfigCenterService cfgSvc = mock(InfrastructureConfigCenterService.class);
        InfrastructureConfigSnapshotStore snapStore = mock(InfrastructureConfigSnapshotStore.class);

        InfrastructureConfigNamespaceVO qaNs = InfrastructureConfigNamespaceVO.builder()
                .namespaceId("ns-qa-001").namespaceName("qa").environment("qa").build();
        InfrastructureConfigNamespaceVO uatNs = InfrastructureConfigNamespaceVO.builder()
                .namespaceId("ns-uat-002").namespaceName("uat").environment("uat").build();
        when(cfgSvc.listNamespaces()).thenReturn(Arrays.asList(qaNs, uatNs));

        Map<String, Object> driftMap = new LinkedHashMap<String, Object>();
        driftMap.put("leftNamespaceId", "ns-qa-001");
        driftMap.put("rightNamespaceId", "ns-uat-002");
        driftMap.put("identicalCount", Integer.valueOf(12));
        driftMap.put("onlyInLeft", Collections.emptyList());
        driftMap.put("onlyInRight", Collections.emptyList());
        driftMap.put("contentChanged", Collections.singletonList(Collections.singletonMap("dataId", "app.yaml")));
        driftMap.put("truncated", Boolean.FALSE);
        when(snapStore.computeNamespaceDrift(eq("ns-qa-001"), eq("ns-uat-002"), any(), any(), anyInt()))
                .thenReturn(driftMap);

        when(snapStore.searchContent(eq("polarpg"), any(), any(), any(), anyBoolean(), any(), anyInt()))
                .thenReturn(ConfigContentSearchResult.empty(5, 3L));

        McpToolInvoker invoker = new McpToolInvoker(null, connSvc, resSvc, cfgSvc, null, null);
        invoker.setConfigSnapshotStore(snapStore);

        // 1. namespace-drift using leftEnvironment/rightEnvironment without raw UUIDs
        Map<String, Object> driftArgs = new LinkedHashMap<String, Object>();
        driftArgs.put("leftEnvironment", "qa");
        driftArgs.put("rightEnvironment", "uat");
        Map<String, Object> driftOut = (Map<String, Object>) invoker.invoke(
                fullReadOnlyPrincipal(), McpToolRegistry.TOOL_CONFIGS, "namespace-drift", driftArgs);
        assertEquals("ns-qa-001", driftOut.get("leftNamespaceId"));
        assertEquals("ns-uat-002", driftOut.get("rightNamespaceId"));
        assertEquals(Integer.valueOf(12), driftOut.get("identicalCount"));

        // 2. search-content using q alias + environment=qa hits PG snapshot store
        Map<String, Object> searchArgs = new LinkedHashMap<String, Object>();
        searchArgs.put("q", "polarpg");
        searchArgs.put("environment", "qa");
        Object searchOut = invoker.invoke(
                fullReadOnlyPrincipal(), McpToolRegistry.TOOL_CONFIGS, "search-content", searchArgs);
        assertNotNull(searchOut);
        verify(snapStore).searchContent(eq("polarpg"), eq(Collections.singletonList("qa")), org.mockito.ArgumentMatchers.isNull(),
                any(), eq(true), eq(McpCredentialScope.FULL), anyInt());
    }

    @Test
    @SuppressWarnings("unchecked")
    void resourcesDatabaseSchemaDiffTopicHealthCandidatesAndDefaultNoDdl() {
        InfrastructureConnectionService connSvc = mock(InfrastructureConnectionService.class);
        InfrastructureResourceLocatorService resSvc = mock(InfrastructureResourceLocatorService.class);

        InfrastructureResourceGroupVO leftTable1 = newGroup("rk-t1", "orders", InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, Collections.singletonList("qa"));
        InfrastructureResourceGroupVO leftTable2 = newGroup("rk-t2", "qa_only_tmp", InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, Collections.singletonList("qa"));
        InfrastructureResourceGroupVO rightTable1 = newGroup("rk-t1", "orders", InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, Collections.singletonList("uat"));
        InfrastructureResourceGroupVO rightTable3 = newGroup("rk-t3", "uat_audit_log", InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, Collections.singletonList("uat"));

        when(resSvc.search(any(InfrastructureResourceQuery.class), any(InfrastructureAccessScope.class)))
                .thenAnswer(inv -> {
                    InfrastructureResourceQuery q = inv.getArgument(0);
                    if (q.getEnvironments() != null && q.getEnvironments().contains("qa")) {
                        return new PageResult<InfrastructureResourceGroupVO>(2L, Arrays.asList(leftTable1, leftTable2));
                    }
                    if (q.getEnvironments() != null && q.getEnvironments().contains("uat")) {
                        return new PageResult<InfrastructureResourceGroupVO>(2L, Arrays.asList(rightTable1, rightTable3));
                    }
                    return new PageResult<InfrastructureResourceGroupVO>(0L, Collections.<InfrastructureResourceGroupVO>emptyList());
                });

        // table-metadata with huge DDL -> default includeDdl=false strips ddl
        InfrastructureTableMetadataVO tableMeta = new InfrastructureTableMetadataVO(
                "orders", "qa", null, "inst-1", "mysql-qa", "quotehub",
                null, "orders table", Collections.emptyList(), Collections.emptyList(),
                "CREATE TABLE orders (id BIGINT PRIMARY KEY, payload TEXT);", null, false);
        when(resSvc.tableMetadata(eq("rk-t1"), any(), any(), any(InfrastructureAccessScope.class)))
                .thenReturn(tableMeta);

        // topic-health with 2 locations -> populates locationCandidates + nextCall
        InfrastructureResourceGroupVO topicGroup = newGroup("rk-topic-1", "bond.quote.events",
                InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC, Arrays.asList("qa", "uat"));
        InfrastructureResourceLocationVO locQa = new InfrastructureResourceLocationVO(
                "rk-topic-1", "qa", null, InfrastructureProductType.KAFKA, null,
                "cn-shanghai", "inst-qa", "kafka-qa", null, null, null, null, null,
                Collections.<String, String>emptyMap(), null);
        InfrastructureResourceLocationVO locUat = new InfrastructureResourceLocationVO(
                "rk-topic-1", "uat", null, InfrastructureProductType.KAFKA, null,
                "cn-shanghai", "inst-uat", "kafka-uat", null, null, null, null, null,
                Collections.<String, String>emptyMap(), null);
        InfrastructureResourceDetailVO topicDetail = new InfrastructureResourceDetailVO(
                topicGroup, Arrays.asList(locQa, locUat), Collections.emptyList());
        when(resSvc.detail(eq("rk-topic-1"), any(InfrastructureAccessScope.class))).thenReturn(topicDetail);

        McpToolInvoker invoker = new McpToolInvoker(null, connSvc, resSvc, null, null, null);

        // 1. database-schema-diff
        Map<String, Object> dbDiffArgs = new LinkedHashMap<String, Object>();
        dbDiffArgs.put("databaseName", "quotehub");
        dbDiffArgs.put("leftEnvironment", "qa");
        dbDiffArgs.put("rightEnvironment", "uat");
        Map<String, Object> dbDiff = (Map<String, Object>) invoker.invoke(
                fullReadOnlyPrincipal(), McpToolRegistry.TOOL_RESOURCES, "database-schema-diff", dbDiffArgs);
        assertEquals("quotehub", dbDiff.get("databaseName"));
        assertEquals(Collections.singletonList("qa_only_tmp"), dbDiff.get("onlyInLeft"));
        assertEquals(Collections.singletonList("uat_audit_log"), dbDiff.get("onlyInRight"));
        assertEquals(Integer.valueOf(1), dbDiff.get("commonTableCount"));

        // 2. table-metadata default includeDdl=false omits DDL text
        Map<String, Object> metaArgs = new LinkedHashMap<String, Object>();
        metaArgs.put("resourceKey", "rk-t1");
        Map<String, Object> metaOut = (Map<String, Object>) invoker.invoke(
                fullReadOnlyPrincipal(), McpToolRegistry.TOOL_RESOURCES, "table-metadata", metaArgs);
        assertNull(metaOut.get("ddl"), "Default includeDdl=false must omit bulky DDL");
        assertEquals(Boolean.TRUE, metaOut.get("ddlOmitted"));

        // 3. topic-health with multi-location returns locationCandidates + nextCall
        Map<String, Object> topicArgs = new LinkedHashMap<String, Object>();
        topicArgs.put("resourceKey", "rk-topic-1");
        topicArgs.put("includeClients", Boolean.TRUE);
        Map<String, Object> topicOut = (Map<String, Object>) invoker.invoke(
                fullReadOnlyPrincipal(), McpToolRegistry.TOOL_RESOURCES, "topic-health", topicArgs);
        List<?> candidates = (List<?>) topicOut.get("locationCandidates");
        assertNotNull(candidates);
        assertEquals(2, candidates.size());
        assertNotNull(topicOut.get("nextCall"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void tasksToolAndWriteSplitToolsEnforceProdGuardAndConfirm() {
        InfrastructureConnectionService connSvc = mock(InfrastructureConnectionService.class);
        InfrastructureResourceLocatorService resSvc = mock(InfrastructureResourceLocatorService.class);
        InfrastructureConfigCenterService cfgSvc = mock(InfrastructureConfigCenterService.class);
        InfrastructurePlatformLinkService linkSvc = mock(InfrastructurePlatformLinkService.class);

        McpToolInvoker invoker = new McpToolInvoker(linkSvc, connSvc, resSvc, cfgSvc, null, null);
        invoker.setTaskCoordinator(new McpToolInvoker.TaskCoordinator() {
            @Override
            public Map<String, Object> getTask(McpPrincipal p, String taskId, boolean consume) {
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                m.put("taskId", taskId);
                m.put("status", "SUCCEEDED");
                return m;
            }

            @Override
            public Map<String, Object> listTasks(McpPrincipal p, int limit) {
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                m.put("tasks", Collections.emptyList());
                m.put("total", Integer.valueOf(0));
                return m;
            }

            @Override
            public Map<String, Object> cancelTask(McpPrincipal p, String taskId, String reason) {
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                m.put("taskId", taskId);
                m.put("status", "CANCELLED");
                return m;
            }
        });

        // 1. infra_tasks.get / list / cancel
        Map<String, Object> tGet = (Map<String, Object>) invoker.invoke(
                fullReadOnlyPrincipal(), McpToolRegistry.TOOL_TASKS, "get",
                Collections.<String, Object>singletonMap("taskId", "t-1"));
        assertEquals("SUCCEEDED", tGet.get("status"));

        Map<String, Object> tCancel = (Map<String, Object>) invoker.invoke(
                fullReadOnlyPrincipal(), McpToolRegistry.TOOL_TASKS, "cancel",
                Collections.<String, Object>singletonMap("taskId", "t-1"));
        assertEquals("CANCELLED", tCancel.get("status"));

        // 2. infra_config_write forbids prod/public writes even with allowWrite + confirm=true
        Map<String, Object> prodPublish = new LinkedHashMap<String, Object>();
        prodPublish.put("namespaceId", "prd");
        prodPublish.put("group", "DEFAULT_GROUP");
        prodPublish.put("dataId", "app.yaml");
        prodPublish.put("content", "a: 1");
        prodPublish.put("baseMd5", "abc");
        prodPublish.put("confirm", Boolean.TRUE);
        McpException prodEx = assertThrows(McpException.class,
                () -> invoker.invoke(fullWritePrincipal(), McpToolRegistry.TOOL_CONFIG_WRITE, "publish-config", prodPublish));
        assertTrue(prodEx.getMessage().contains("PROD_WRITE_FORBIDDEN"), "Actual: " + prodEx.getMessage());

        // 3. infra_ops_write forbids prod connection-refresh
        Map<String, Object> prodRefresh = new LinkedHashMap<String, Object>();
        prodRefresh.put("environments", Collections.singletonList("prod"));
        prodRefresh.put("confirm", Boolean.TRUE);
        McpException opsEx = assertThrows(McpException.class,
                () -> invoker.invoke(fullWritePrincipal(), McpToolRegistry.TOOL_OPS_WRITE, "connection-refresh", prodRefresh));
        assertTrue(opsEx.getMessage().contains("PROD_WRITE_FORBIDDEN"), "Actual: " + opsEx.getMessage());
    }
}

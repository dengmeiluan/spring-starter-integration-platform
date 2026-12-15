package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.core.InfrastructureTopologyQueryService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.mcp.action.McpActionArguments;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class McpStrictOutputSchemaContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    @Test
    void allOutputSchemasAreDraft202012WithoutOneOf() {
        McpToolRegistry registry = new McpToolRegistry();
        for (McpToolDefinition tool : registry.listDefinitions()) {
            assertEquals(McpSchemaContracts.DRAFT_2020_12, tool.getOutputSchema().get("$schema"));
            assertNoOneOf(McpSchemaContracts.jsonNode(tool.getOutputSchema()));
        }
        assertEquals(Set.of("service", "resource", "connection", "triage", "env-diff", "blast-radius"),
                registry.find("infra_diagnose").getActions());
    }

    @Test
    void projectionArgumentsAreRegisteredAtTheDomainBoundary() {
        assertDoesNotThrow(() -> McpActionArguments.requireKnownArguments("infra_connections", "list",
                Map.of("compact", true, "fields", List.of("connectionId"), "healthStates", List.of("DEGRADED"))));
        assertDoesNotThrow(() -> McpActionArguments.requireKnownArguments("infra_resources", "search",
                Map.of("compact", true, "fields", List.of("resourceKey"))));

        McpException err = assertThrows(McpException.class,
                () -> McpActionArguments.requireKnownArguments("infra_connections", "list",
                        Map.of("compac", true)));
        assertTrue(err.getMessage().contains("compact"), err.getMessage());
    }

    @Test
    @SuppressWarnings("unchecked")
    void queryAliasIsAcceptedByEveryKeywordSearchSurface() {
        assertEquals("redis", McpArgumentValidator.keyword(Map.of("query", "redis")));
        assertEquals("redis", McpArgumentValidator.keyword(Map.of("q", "redis")));
        assertEquals("redis", McpArgumentValidator.keyword(Map.of("keyword", "redis")));
        assertEquals("keyword", McpArgumentValidator.keyword(Map.of("q", "fallback", "keyword", "keyword")));

        McpToolRegistry registry = new McpToolRegistry();
        for (String tool : List.of("infra_search", "infra_connections", "infra_resources",
                "infra_configs", "infra_platform_links")) {
            Map<String, Object> properties = (Map<String, Object>) registry.find(tool)
                    .getInputSchema().get("properties");
            assertTrue(properties.containsKey("query"), tool + " inputSchema must declare query");
        }

        assertDoesNotThrow(() -> McpActionArguments.requireKnownArguments(
                "infra_search", "search", Map.of("query", "redis")));
        assertDoesNotThrow(() -> McpActionArguments.requireKnownArguments(
                "infra_unified_search", "search", Map.of("query", "redis")));
        assertDoesNotThrow(() -> McpActionArguments.requireKnownArguments(
                "infra_connections", "list", Map.of("query", "redis")));
        assertDoesNotThrow(() -> McpActionArguments.requireKnownArguments(
                "infra_resources", "search", Map.of("query", "redis")));
        assertDoesNotThrow(() -> McpActionArguments.requireKnownArguments(
                "infra_config_center", "search-content", Map.of("query", "redis")));
        assertDoesNotThrow(() -> McpActionArguments.requireKnownArguments(
                "infra_platform_links", "list", Map.of("query", "redis")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void defaultCensusIsBoundedForTwoHundredConnectionsAndStrictValid() throws Exception {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        List<InfrastructureConnectionVO> rows = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            rows.add(InfrastructureConnectionVO.builder().connectionId("conn-" + i)
                    .displayName("connection-" + i).environment("qa").productType("MYSQL")
                    .healthState("DEGRADED").connectivityStatus("NOT_VERIFIED").build());
        }
        when(connections.list(any())).thenAnswer(call -> {
            InfrastructureConnectionQuery query = call.getArgument(0);
            return new InfrastructureConnectionListVO(query.getPageNum() == 1 ? rows : List.of(),
                    null, List.of(), null, true);
        });
        McpToolInvoker invoker = new McpToolInvoker(mock(InfrastructurePlatformLinkService.class), connections,
                mock(InfrastructureResourceLocatorService.class));
        McpToolRegistry registry = new McpToolRegistry();
        McpJsonRpcHandler handler = buildHandler(registry, invoker,
                key("ro-full", "tok-full", List.of("infra:connection:view"), null));

        Map<String, Object> rpc = callTool(handler, "tok-full", "infra_connections", Map.of("action", "census"));
        Map<String, Object> structured = assertStrictSuccess(registry, "infra_connections", rpc);
        Map<String, Object> data = (Map<String, Object>) structured.get("data");
        assertFalse(data.containsKey("rows"));
        assertTrue(((List<?>) data.get("topIssues")).size() <= 15);
        assertTrue(((List<?>) data.get("unknownResourceConnectionIds")).size() <= 15);
        Map<String, Object> nextCall = (Map<String, Object>) data.get("nextCall");
        assertEquals("census", ((Map<String, Object>) nextCall.get("arguments")).get("action"));
        int bytes = McpSchemaContracts.jsonNode(structured).toString().getBytes(StandardCharsets.UTF_8).length;
        assertTrue(bytes < 15_000, "summary census bytes should stay under 15KB, actual=" + bytes);

        // Verify infra_diagnose async=true receipt passes strict Draft 2020-12 without oneOf
        Map<String, Object> asyncReceipt = McpStructuredContentNormalizer.wrapSuccess(
                "triage", Map.of("taskId", "task-123", "status", "RUNNING", "label", "triage"),
                Map.of("nextHint", "poll infra_tasks"), true);
        assertDoesNotThrow(() -> registry.validateOutput(McpToolRegistry.TOOL_DIAGNOSE, asyncReceipt));

        Map<String, Object> listRpc = callTool(handler, "tok-full", "infra_connections",
                Map.of("action", "list", "compact", true, "pageSize", 5));
        assertStrictSuccess(registry, "infra_connections", listRpc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void diagnoseAllSixActionsAndSecurityBoundariesPassStrictSchemaAndZeroNulls() throws Exception {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
        InfrastructureTopologyQueryService topology = mock(InfrastructureTopologyQueryService.class);
        InfrastructureConfigSnapshotStore snapshots = mock(InfrastructureConfigSnapshotStore.class);

        InfrastructureConnectionVO qaConn = InfrastructureConnectionVO.builder()
                .connectionId("conn-qa-mysql")
                .displayName("bond-mysql")
                .environment("qa")
                .productType("MYSQL")
                .healthState("UNHEALTHY")
                .connectivityStatus("UNREACHABLE")
                .endpointSummary("10.0.0.10:3306")
                .lastVerifiedAt(Instant.now().minusSeconds(3600))
                .build();
        InfrastructureConnectionVO uatConn = InfrastructureConnectionVO.builder()
                .connectionId("conn-uat-mysql")
                .displayName("bond-mysql")
                .environment("uat")
                .productType("MYSQL")
                .healthState("HEALTHY")
                .connectivityStatus("REACHABLE")
                .endpointSummary("10.0.1.10:3306")
                .lastVerifiedAt(Instant.now().minusSeconds(60))
                .build();
        InfrastructureConnectionVO prodConn = InfrastructureConnectionVO.builder()
                .connectionId("conn-prod-mysql")
                .displayName("bond-mysql-prod")
                .environment("prod")
                .productType("MYSQL")
                .healthState("HEALTHY")
                .connectivityStatus("REACHABLE")
                .endpointSummary("10.9.0.10:3306")
                .build();

        when(connections.findById("conn-qa-mysql")).thenReturn(qaConn);
        when(connections.findById("conn-prod-mysql")).thenReturn(prodConn);
        when(connections.list(any())).thenAnswer(call -> {
            InfrastructureConnectionQuery q = call.getArgument(0);
            List<String> envs = q.getEnvironments();
            String kw = q.getKeyword() == null ? "" : q.getKeyword().toLowerCase(java.util.Locale.ROOT);
            List<InfrastructureConnectionVO> out = new ArrayList<>();
            for (InfrastructureConnectionVO cand : List.of(qaConn, uatConn, prodConn)) {
                if (envs != null && !envs.contains(cand.getEnvironment())) {
                    continue;
                }
                if (!kw.isEmpty()
                        && !cand.getConnectionId().toLowerCase(java.util.Locale.ROOT).contains(kw)
                        && !cand.getDisplayName().toLowerCase(java.util.Locale.ROOT).contains(kw)) {
                    continue;
                }
                out.add(cand);
            }
            return new InfrastructureConnectionListVO(out, null, List.of(), null, true);
        });

        InfrastructureResourceGroupVO tableGroup = new InfrastructureResourceGroupVO(
                "a".repeat(64), "bond_info", "bond_info",
                InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                List.of("qa", "uat"), 2, 2, 1,
                InfrastructureStructureStatus.CONSISTENT,
                List.of(), 1, List.of("bond_db"), "ACTIVE", Instant.now());
        when(resources.search(any(InfrastructureResourceQuery.class), any())).thenAnswer(call -> {
            InfrastructureResourceQuery q = call.getArgument(0);
            if (q.getKeyword() != null && q.getKeyword().contains("bond")) {
                return new PageResult<>(1L, List.of(tableGroup));
            }
            return new PageResult<>(0L, List.of());
        });
        InfrastructureResourceLocationVO qaLoc = new InfrastructureResourceLocationVO(
                "a".repeat(64), "qa", InfrastructureProviderType.SELF_HOSTED,
                InfrastructureProductType.MYSQL, "alias-qa", "cn-shanghai", "inst-qa",
                "bond-mysql-qa", "bond_db", "ns-qa", "qa",
                "DEFAULT_GROUP", "bond.yml", Map.of("connectionId", "conn-qa-mysql"),
                Instant.now());
        InfrastructureResourceDetailVO detail = new InfrastructureResourceDetailVO(
                tableGroup, List.of(qaLoc), List.of());
        when(resources.detail(eq("a".repeat(64)), any())).thenReturn(detail);
        when(resources.detail(eq("a".repeat(64)), any(), anyList())).thenReturn(detail);

        when(snapshots.searchConfigCoordinates(anyString(), eq(List.of("qa")), any(), anyInt()))
                .thenReturn(List.of(new InfrastructureConfigSnapshotStore.SnapshotHit(
                        "ns-qa", "qa", "DEFAULT_GROUP", "bond-service.yml")));
        when(snapshots.searchConfigCoordinates(anyString(), eq(List.of("uat")), any(), anyInt()))
                .thenReturn(List.of(new InfrastructureConfigSnapshotStore.SnapshotHit(
                        "ns-uat", "uat", "DEFAULT_GROUP", "bond-service.yml")));
        when(snapshots.findMetadataByCoordinates(anyList())).thenReturn(List.of(
                new InfrastructureConfigSnapshotStore.SnapshotMetadata(
                        "ns-qa", "qa", "DEFAULT_GROUP", "bond-service.yml", "md5-qa-1", true, 50, Instant.now()),
                new InfrastructureConfigSnapshotStore.SnapshotMetadata(
                        "ns-uat", "uat", "DEFAULT_GROUP", "bond-service.yml", "md5-uat-2", true, 52, Instant.now())));

        Map<String, Object> reverseImpact = new LinkedHashMap<>();
        reverseImpact.put("affectedApps", List.of("quote-service", "bond-gateway"));
        reverseImpact.put("definingConfigs", List.of());
        reverseImpact.put("referencingConfigs", List.of());
        when(topology.connectionReverseImpact(anyString(), any(), any())).thenReturn(reverseImpact);
        when(topology.appDependencies(anyString(), any(), any())).thenReturn(Map.of(
                "configs", List.of(), "connections", List.of(), "resources", List.of()));

        McpToolInvoker invoker = new McpToolInvoker(mock(InfrastructurePlatformLinkService.class), connections, resources);
        invoker.setTopologyQueryService(topology);
        invoker.setConfigSnapshotStore(snapshots);
        McpToolRegistry registry = new McpToolRegistry();
        McpAccessService access = mock(McpAccessService.class);
        McpPrincipal srePrincipal = new McpPrincipal("sre-agent",
                Set.of("infra:connection:view", "infra:resource-locator:view", "infra:config:view"), false);
        McpPrincipal qaPrincipal = new McpPrincipal("qa-agent",
                Set.of("infra:connection:view", "infra:resource-locator:view", "infra:config:view"),
                false, McpPrincipal.SOURCE_KEY_STORE, List.of(), "key-qa",
                new McpCredentialPolicy(McpCredentialScope.ENDPOINT, null, null, Set.of("qa"), null, 0L));
        when(access.authenticate("Bearer tok-sre")).thenReturn(srePrincipal);
        when(access.authenticate("Bearer tok-qa")).thenReturn(qaPrincipal);
        McpJsonRpcHandler handler = new McpJsonRpcHandler(registry, access, invoker, MAPPER);

        // 1. triage with natural clue (accepts clue alias!)
        Map<String, Object> triageRpc = callTool(handler, "tok-sre", "infra_diagnose",
                Map.of("action", "triage", "clue", "conn-qa-mysql", "environment", "qa"));
        Map<String, Object> triageStructured = assertStrictSuccess(registry, "infra_diagnose", triageRpc);
        Map<String, Object> triageData = (Map<String, Object>) triageStructured.get("data");
        assertEquals("RESOLVED", triageData.get("status"));
        assertFalse(((List<?>) triageData.get("hypotheses")).isEmpty());

        // 2. env-diff detects real connection health drift + config MD5 drift (zero plaintext)
        Map<String, Object> diffRpc = callTool(handler, "tok-sre", "infra_diagnose",
                Map.of("action", "env-diff", "target", "bond-mysql",
                        "leftEnvironment", "qa", "rightEnvironment", "uat"));
        Map<String, Object> diffStructured = assertStrictSuccess(registry, "infra_diagnose", diffRpc);
        Map<String, Object> diffData = (Map<String, Object>) diffStructured.get("data");
        assertEquals("DRIFT_DETECTED", diffData.get("status"));
        List<Map<String, Object>> diffFindings = (List<Map<String, Object>>) diffData.get("findings");
        assertTrue(diffFindings.stream().anyMatch(f -> "CONNECTION_HEALTH_DRIFT".equals(f.get("code"))));
        assertTrue(diffFindings.stream().anyMatch(f -> "CONFIG_MD5_DRIFT".equals(f.get("code"))));

        // 3. blast-radius on prod connection computes CRITICAL risk and populates impacted services
        Map<String, Object> blastRpc = callTool(handler, "tok-sre", "infra_diagnose",
                Map.of("action", "blast-radius", "target", "conn-prod-mysql"));
        Map<String, Object> blastStructured = assertStrictSuccess(registry, "infra_diagnose", blastRpc);
        Map<String, Object> blastData = (Map<String, Object>) blastStructured.get("data");
        assertEquals("CRITICAL", blastData.get("riskLevel"));
        Map<String, Object> blastDeps = (Map<String, Object>) blastData.get("dependencies");
        assertEquals(List.of("quote-service", "bond-gateway"), blastDeps.get("services"));

        // 4. natural-name resource resolution passes strict schema & zero nulls
        Map<String, Object> resRpc = callTool(handler, "tok-sre", "infra_diagnose",
                Map.of("action", "resource", "resourceKey", "bond_info", "environment", "qa"));
        Map<String, Object> resStructured = assertStrictSuccess(registry, "infra_diagnose", resRpc);
        assertEquals("RESOLVED", ((Map<String, Object>) resStructured.get("data")).get("status"));

        // 5. Security fail-closed: qa-only principal CANNOT resolve prod connection or diff against prod
        Map<String, Object> prodConnAttempt = callTool(handler, "tok-qa", "infra_diagnose",
                Map.of("action", "connection", "connectionId", "conn-prod-mysql"));
        Map<String, Object> prodConnStructured = assertStrictSuccess(registry, "infra_diagnose", prodConnAttempt);
        assertEquals("NOT_FOUND", ((Map<String, Object>) prodConnStructured.get("data")).get("status"));

        Map<String, Object> prodDiffAttempt = callTool(handler, "tok-qa", "infra_diagnose",
                Map.of("action", "env-diff", "target", "bond-mysql",
                        "leftEnvironment", "qa", "rightEnvironment", "prod"));
        Map<String, Object> prodDiffResult = (Map<String, Object>) prodDiffAttempt.get("result");
        assertTrue((prodDiffResult != null && Boolean.TRUE.equals(prodDiffResult.get("isError")))
                        || prodDiffAttempt.containsKey("error"),
                "qa-only principal must be denied env-diff against prod");
    }

    @Test
    void srePromptsAreRegisteredAndRenderable() {
        List<Map<String, Object>> prompts = McpPromptRegistry.list();
        Set<String> names = new LinkedHashSet<>();
        for (Map<String, Object> p : prompts) {
            names.add(String.valueOf(p.get("name")));
        }
        assertTrue(names.containsAll(List.of(
                "sre-incident-triage", "env-drift-audit", "change-blast-radius", "connection-health-check")));
        assertNotNull(McpPromptRegistry.get("sre-incident-triage", Map.of("clue", "bond_info", "environment", "qa")));
        assertNotNull(McpPromptRegistry.get("env-drift-audit", Map.of("target", "bond-service")));
        assertNotNull(McpPromptRegistry.get("change-blast-radius", Map.of("target", "conn-1")));
        assertNotNull(McpPromptRegistry.get("connection-health-check", Map.of("environment", "uat")));
    }

    private static McpProperties.Key key(String name, String token, List<String> perms, List<String> envs) {
        McpProperties.Key k = new McpProperties.Key();
        k.setName(name);
        k.setToken(token);
        k.setPermissions(perms);
        return k;
    }

    private static McpJsonRpcHandler buildHandler(McpToolRegistry registry, McpToolInvoker invoker,
                                                  McpProperties.Key... keys) {
        McpProperties properties = new McpProperties();
        properties.setKeys(List.of(keys));
        McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());
        return new McpJsonRpcHandler(registry, access, invoker, MAPPER);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> callTool(McpJsonRpcHandler handler, String token,
                                                String toolName, Map<String, Object> arguments) throws Exception {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", toolName);
        params.put("arguments", arguments);
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("jsonrpc", "2.0");
        req.put("id", 1);
        req.put("method", "tools/call");
        req.put("params", params);
        return (Map<String, Object>) handler.handle(MAPPER.writeValueAsString(req), "Bearer " + token);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> assertStrictSuccess(McpToolRegistry registry, String toolName,
                                                           Map<String, Object> rpcResponse) {
        assertNull(rpcResponse.get("error"), () -> "Unexpected JSON-RPC error: " + rpcResponse);
        Map<String, Object> result = (Map<String, Object>) rpcResponse.get("result");
        assertNotNull(result);
        assertFalse(Boolean.TRUE.equals(result.get("isError")), () -> "Unexpected tool error: " + result);
        Map<String, Object> structured = (Map<String, Object>) result.get("structuredContent");
        assertNotNull(structured, "structuredContent must be present");
        JsonNode node = McpSchemaContracts.jsonNode(structured);
        assertNoNulls(node, "$");
        assertDoesNotThrow(() -> registry.validateOutput(toolName, structured));
        return structured;
    }

    private static void assertNoNulls(JsonNode node, String path) {
        assertFalse(node.isNull(), "Found forbidden null at " + path);
        if (node.isObject()) {
            node.fields().forEachRemaining(e -> assertNoNulls(e.getValue(), path + "." + e.getKey()));
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                assertNoNulls(node.get(i), path + "[" + i + "]");
            }
        }
    }

    private static void assertNoOneOf(JsonNode node) {
        assertFalse(node.isObject() && node.has("oneOf"), node::toString);
        node.elements().forEachRemaining(McpStrictOutputSchemaContractTest::assertNoOneOf);
    }
}

package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.ValidationMessage;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.core.InfrastructureTopologyQueryService;
import io.github.dengmeiluan.infra.mcp.action.McpDiagnoseResponse;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class McpDiagnoseActionsTest {

    private static final McpToolRegistry REGISTRY = new McpToolRegistry();
    private static final JsonSchema DIAGNOSE_OUTPUT_SCHEMA =
            McpSchemaContracts.compile(REGISTRY.find(McpToolRegistry.TOOL_DIAGNOSE).getOutputSchema());

    private static void assertValidDiagnoseEnvelope(String action, Object data) {
        Map<String, Object> envelope = McpStructuredContentNormalizer.wrapSuccess(action, data, null);
        JsonNode node = McpSchemaContracts.jsonNode(envelope);
        Set<ValidationMessage> errors = DIAGNOSE_OUTPUT_SCHEMA.validate(node);
        assertTrue(errors.isEmpty(), "Draft 2020-12 diagnose outputSchema failed: " + errors + " payload=" + node);
        assertFalse(node.toString().contains(":null"), "Diagnose payload must never emit null values: " + node);
    }

    @Test
    void serviceDiagnosisAggregatesTopologyRedactsMetaScopeAndPassesDraft202012() {
        InfrastructurePlatformLinkService linkSvc = mock(InfrastructurePlatformLinkService.class);
        InfrastructureConnectionService connSvc = mock(InfrastructureConnectionService.class);
        InfrastructureResourceLocatorService resSvc = mock(InfrastructureResourceLocatorService.class);
        InfrastructureTopologyQueryService topoSvc = mock(InfrastructureTopologyQueryService.class);

        Map<String, Object> cfg = new LinkedHashMap<String, Object>();
        cfg.put("namespaceId", "ns-qa");
        cfg.put("group", "DEFAULT_GROUP");
        cfg.put("dataId", "order-api.yaml");
        cfg.put("environment", "qa");
        cfg.put("md5", "abc123");
        cfg.put("lastSyncedAt", Instant.now().minusSeconds(60).toString());

        Map<String, Object> conn = new LinkedHashMap<String, Object>();
        conn.put("connectionId", "conn-pg-qa");
        conn.put("productType", "POSTGRESQL");
        conn.put("environment", "qa");
        conn.put("healthState", "UNHEALTHY");
        conn.put("connectivityStatus", "UNREACHABLE");
        conn.put("endpointSummary", "10.0.0.1:5432/uat");

        Map<String, Object> topoResp = new LinkedHashMap<String, Object>();
        topoResp.put("configs", Collections.singletonList(cfg));
        topoResp.put("connections", Collections.singletonList(conn));
        topoResp.put("resources", Collections.emptyList());
        when(topoSvc.appDependencies(eq("order-api"), any(), any())).thenReturn(topoResp);

        McpToolInvoker invoker = new McpToolInvoker(linkSvc, connSvc, resSvc);
        invoker.setTopologyQueryService(topoSvc);

        McpPrincipal metaViewer = new McpPrincipal(
                "meta-agent",
                new LinkedHashSet<String>(Arrays.asList("infra:connection:view", "infra:config:view")),
                false, "key", Collections.singletonList("infra_diagnose"), "k-1",
                new McpCredentialPolicy(McpCredentialScope.META, null, null, null, null, System.currentTimeMillis()));

        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("serviceId", "order-api");
        args.put("environment", "qa");
        args.put("depth", "standard");

        McpDiagnoseResponse.Data result = (McpDiagnoseResponse.Data)
                invoker.invoke(metaViewer, McpToolRegistry.TOOL_DIAGNOSE, "service", args);

        assertEquals("UNHEALTHY", result.health().state());
        assertEquals(1, result.dependencies().configurations().size());
        assertEquals(1, result.dependencies().connections().size());
        assertNull(result.dependencies().connections().get(0).endpointSummary(),
                "META credential scope must redact endpointSummary in diagnose output");
        assertNotNull(result.nextCall());
        assertEquals(McpToolRegistry.TOOL_CONNECTIONS, result.nextCall().tool());
        assertValidDiagnoseEnvelope("service", result);
    }

    @Test
    void connectionDiagnosisOmitsConfigsWhenConfigViewPermissionMissing() {
        InfrastructurePlatformLinkService linkSvc = mock(InfrastructurePlatformLinkService.class);
        InfrastructureConnectionService connSvc = mock(InfrastructureConnectionService.class);
        InfrastructureResourceLocatorService resSvc = mock(InfrastructureResourceLocatorService.class);
        InfrastructureTopologyQueryService topoSvc = mock(InfrastructureTopologyQueryService.class);

        InfrastructureConnectionVO row = InfrastructureConnectionVO.builder()
                .connectionId("conn-redis-qa")
                .productType("REDIS")
                .environment("qa")
                .healthState("HEALTHY")
                .connectivityStatus("REACHABLE")
                .endpointSummary("10.0.0.8:6379")
                .lastVerifiedAt(Instant.now())
                .build();
        InfrastructureConnectionListVO page = new InfrastructureConnectionListVO(
                Collections.singletonList(row), null, Collections.emptyList(), null, false);
        when(connSvc.list(any())).thenReturn(page);

        Map<String, Object> cfg = new LinkedHashMap<String, Object>();
        cfg.put("namespaceId", "ns-qa");
        cfg.put("group", "DEFAULT_GROUP");
        cfg.put("dataId", "secret-conn.properties");
        Map<String, Object> impact = new LinkedHashMap<String, Object>();
        impact.put("definingConfigs", Collections.singletonList(cfg));
        impact.put("impactedApps", Collections.singletonList("quotehub-backend"));
        when(topoSvc.connectionReverseImpact(eq("conn-redis-qa"), any(), any())).thenReturn(impact);

        McpToolInvoker invoker = new McpToolInvoker(linkSvc, connSvc, resSvc);
        invoker.setTopologyQueryService(topoSvc);

        McpPrincipal connOnly = new McpPrincipal("conn-only",
                Collections.singleton("infra:connection:view"), false);
        McpDiagnoseResponse.Data result = (McpDiagnoseResponse.Data) invoker.invoke(
                connOnly, McpToolRegistry.TOOL_DIAGNOSE, "connection",
                Collections.<String, Object>singletonMap("connectionId", "conn-redis-qa"));

        assertEquals("HEALTHY", result.health().state());
        assertFalse(result.health().complete());
        assertTrue(result.dependencies().configurations().isEmpty(),
                "Key without infra:config:view must not receive configs");
        assertTrue(result.findings().stream().anyMatch(f -> "CONFIG_PERMISSION_OMITTED".equals(f.code())));
        assertValidDiagnoseEnvelope("connection", result);
    }

    @Test
    void resourceDiagnosisReturnsLocationsUpstreamConnectionsAndRejectsUnknownArgs() {
        InfrastructurePlatformLinkService linkSvc = mock(InfrastructurePlatformLinkService.class);
        InfrastructureConnectionService connSvc = mock(InfrastructureConnectionService.class);
        InfrastructureResourceLocatorService resSvc = mock(InfrastructureResourceLocatorService.class);

        InfrastructureResourceGroupVO group = new InfrastructureResourceGroupVO(
                "rk-orders", "orders", InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, Collections.singletonList("qa"),
                1, "trade_db", Instant.now());
        InfrastructureResourceLocationVO loc = new InfrastructureResourceLocationVO(
                "rk-orders", "qa", InfrastructureProviderType.SELF_HOSTED,
                InfrastructureProductType.MYSQL, "qa-mysql", "cn-shanghai", "inst-1",
                "qa-mysql-01", "trade_db", "ns-qa", "qa", "DEFAULT_GROUP", "db.yaml",
                Collections.singletonMap("connectionId", "conn-mysql-qa"), Instant.now());
        InfrastructureResourceDetailVO detail = new InfrastructureResourceDetailVO(
                group, Collections.emptyList(), Collections.singletonList(loc),
                Collections.emptyList(), null, Collections.emptyList(),
                Collections.singletonList(new InfrastructureRelatedConnectionVO(
                        "conn-mysql-qa", "QA MySQL", "SELF_HOSTED")));
        when(resSvc.detail(eq("rk-orders"), any(InfrastructureAccessScope.class))).thenReturn(detail);

        McpToolInvoker invoker = new McpToolInvoker(linkSvc, connSvc, resSvc);
        McpPrincipal resOnly = new McpPrincipal("res-only",
                Collections.singleton("infra:resource-locator:view"), false);

        McpDiagnoseResponse.Data result = (McpDiagnoseResponse.Data) invoker.invoke(
                resOnly, McpToolRegistry.TOOL_DIAGNOSE, "resource",
                Collections.<String, Object>singletonMap("resourceKey", "rk-orders"));

        assertEquals("rk-orders", result.subject().id());
        assertEquals(1, result.dependencies().resources().size());
        assertEquals(1, result.dependencies().resources().get(0).locations().size());
        assertValidDiagnoseEnvelope("resource", result);

        Map<String, Object> badArgs = new LinkedHashMap<String, Object>();
        badArgs.put("resourceKey", "rk-orders");
        badArgs.put("bogus", true);
        assertThrows(McpException.class, () ->
                invoker.invoke(resOnly, McpToolRegistry.TOOL_DIAGNOSE, "resource", badArgs));

        McpPrincipal noPerms = new McpPrincipal("none", Collections.<String>emptySet(), false);
        assertThrows(McpException.class, () ->
                invoker.invoke(noPerms, McpToolRegistry.TOOL_DIAGNOSE, "resource",
                        Collections.<String, Object>singletonMap("resourceKey", "rk-orders")));
    }
}

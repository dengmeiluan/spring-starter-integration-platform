package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.mcp.handler.McpResourceHandler;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class McpResourceEnvironmentScopeTest {

    @Test
    void resourceGetWithoutEnvironmentFiltersPositionsConnectionsAndSummariesFailClosed() {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
        InfrastructureResourceDetailVO detail = detail();
        when(resources.detail(eq("rk-scoped"), any(InfrastructureAccessScope.class),
                eq(Collections.singletonList("qa")))).thenReturn(detail);
        when(connections.findById("conn-qa")).thenReturn(connectionAt("conn-qa", "qa"));
        when(connections.findById("conn-prod")).thenReturn(connectionAt("conn-prod", "prod"));
        when(connections.findById("conn-uat")).thenReturn(connectionAt("conn-uat", "uat"));
        when(connections.findById("conn-unknown")).thenReturn(connectionAt("conn-unknown", "staging"));
        when(connections.findById("conn-missing")).thenReturn(connectionAt("conn-missing", null));

        McpResourceHandler handler = new McpResourceHandler(new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class), connections, resources));
        Object response = handler.handleRead(qaResourceKey(), "get",
                Collections.<String, Object>singletonMap("resourceKey", "rk-scoped"));

        assertTrue(response instanceof InfrastructureResourceDetailVO);
        InfrastructureResourceDetailVO filtered = (InfrastructureResourceDetailVO) response;
        assertEquals(Collections.singletonList("qa"), filtered.getResource().getEnvironments());
        assertEquals(Collections.singletonList("qa"),
                filtered.getLocations().stream().map(InfrastructureResourceLocationVO::getEnvironment).toList());
        assertEquals(Collections.singletonList("conn-qa"),
                filtered.getRelatedConnections().stream().map(InfrastructureRelatedConnectionVO::getId).toList());
        assertTrue(filtered.getLocationHealth().isEmpty(),
                "环境受限时，不带环境的健康汇总不能携带未知坐标的健康信息");
        assertFalse(String.valueOf(filtered).contains("conn-prod"));
        assertFalse(String.valueOf(filtered).contains("conn-uat"));
        assertFalse(String.valueOf(filtered).contains("conn-unknown"));
        assertFalse(String.valueOf(filtered).contains("conn-missing"));
    }

    @Test
    void resourceUriWithoutEnvironmentFiltersGroupEnvironmentAndUnknownPositions() throws Exception {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
        when(resources.detail(eq("rk-scoped"), any(InfrastructureAccessScope.class),
                eq(Collections.singletonList("qa")))).thenReturn(detail());
        when(connections.findById("conn-qa")).thenReturn(connectionAt("conn-qa", "qa"));
        McpResourceReader reader = new McpResourceReader(connections, resources,
                mock(InfrastructurePlatformLinkService.class), new ObjectMapper());

        Map<String, Object> response = reader.read(qaResourceKey(), "infra://resources/rk-scoped");
        @SuppressWarnings("unchecked")
        Map<String, Object> payload = new ObjectMapper().readValue(
                String.valueOf(((Map<?, ?>) ((List<?>) response.get("contents")).get(0)).get("text")), Map.class);
        Map<?, ?> item = (Map<?, ?>) payload.get("item");
        assertEquals(Collections.singletonList("qa"), item.get("environments"));
        List<?> locations = (List<?>) payload.get("locations");
        assertEquals(1, locations.size());
        Map<?, ?> safeAttributes = (Map<?, ?>) ((Map<?, ?>) locations.get(0)).get("safeAttributes");
        assertEquals("conn-qa", safeAttributes.get("connectionId"));
        assertFalse(safeAttributes.containsValue("conn-prod"));
        assertFalse(safeAttributes.containsValue("conn-uat"));
        assertFalse(safeAttributes.containsValue("conn-unknown"));
        assertFalse(safeAttributes.containsValue("conn-missing"));
    }

    private static McpPrincipal qaResourceKey() {
        McpCredentialPolicy policy = new McpCredentialPolicy(
                McpCredentialScope.FULL, null, null, Collections.singleton("qa"), null, 0L);
        return new McpPrincipal("qa-key", Collections.singleton("infra:resource-locator:view"),
                false, "key", Collections.singletonList("infra_resources"), "key-qa", policy);
    }

    private static InfrastructureResourceDetailVO detail() {
        InfrastructureResourceGroupVO group = new InfrastructureResourceGroupVO(
                "rk-scoped", "orders", InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE,
                Arrays.asList("qa", "prod", "uat", "staging"), 5, "SUCCESS", Instant.now());
        List<InfrastructureResourceLocationVO> locations = Arrays.asList(
                location("qa", "conn-qa"), location("prod", "conn-prod"),
                location("uat", "conn-uat"), location("staging", "conn-unknown"),
                location(null, "conn-missing"));
        List<InfrastructureRelatedConnectionVO> related = Arrays.asList(
                related("conn-qa"), related("conn-prod"), related("conn-uat"),
                related("conn-unknown"), related("conn-missing"));
        return new InfrastructureResourceDetailVO(group, Collections.emptyList(), locations,
                Collections.emptyList(), null, Collections.emptyList(), related);
    }

    private static InfrastructureResourceLocationVO location(String environment, String connectionId) {
        Map<String, String> attributes = new LinkedHashMap<String, String>();
        attributes.put("connectionId", connectionId);
        attributes.put("sourceKey", "source-" + connectionId);
        return new InfrastructureResourceLocationVO("rk-scoped", environment,
                io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.SELF_HOSTED,
                InfrastructureProductType.MYSQL, "alias-" + connectionId, "cn-east", "instance-1",
                "instance-" + connectionId, "trade_db", "namespace-" + connectionId, environment,
                "DEFAULT_GROUP", "orders.yaml", attributes, Instant.now());
    }

    private static InfrastructureRelatedConnectionVO related(String id) {
        return new InfrastructureRelatedConnectionVO(id, "name-" + id, "SELF_HOSTED");
    }

    private static InfrastructureConnectionVO connectionAt(String id, String environment) {
        return InfrastructureConnectionVO.builder().connectionId(id).environment(environment)
                .productType("MYSQL").build();
    }
}

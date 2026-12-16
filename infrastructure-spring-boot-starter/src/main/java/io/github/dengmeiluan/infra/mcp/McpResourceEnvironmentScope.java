package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceScanStateVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceStructureVariantVO;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Environment-bound projection for resource detail responses returned to MCP credentials. */
public final class McpResourceEnvironmentScope {

    private McpResourceEnvironmentScope() {
    }

    public static InfrastructureResourceDetailVO filter(
            McpPrincipal principal,
            InfrastructureResourceDetailVO detail,
            InfrastructureConnectionService connections,
            String requestedEnvironment) {
        return filter(principal, detail, connections, requestedEnvironment, null);
    }

    public static InfrastructureResourceDetailVO filter(
            McpPrincipal principal,
            InfrastructureResourceDetailVO detail,
            InfrastructureConnectionService connections,
            String requestedEnvironment,
            Map<String, InfrastructureConnectionVO> resolvedConnections) {
        if (detail == null || detail.getResource() == null || !isScoped(principal, requestedEnvironment)) {
            return detail;
        }

        Map<String, Boolean> connectionEnvironmentAllowed = new HashMap<String, Boolean>();
        List<InfrastructureResourceLocationVO> locations = new ArrayList<InfrastructureResourceLocationVO>();
        Set<String> sourceKeys = new LinkedHashSet<String>();
        for (InfrastructureResourceLocationVO location : detail.getLocations()) {
            InfrastructureResourceLocationVO projected = filterLocation(
                    principal, location, connections, requestedEnvironment, connectionEnvironmentAllowed,
                    resolvedConnections);
            if (projected == null) {
                continue;
            }
            locations.add(projected);
            String sourceKey = projected.getSafeAttributes().get("sourceKey");
            if (sourceKey != null) {
                sourceKeys.add(sourceKey);
            }
        }

        List<InfrastructureRelatedConnectionVO> related = new ArrayList<InfrastructureRelatedConnectionVO>();
        if (detail.getRelatedConnections() != null) {
            for (InfrastructureRelatedConnectionVO connection : detail.getRelatedConnections()) {
                if (connection != null && connection.getId() != null
                        && connectionAllowed(principal, requestedEnvironment, connections,
                                connectionEnvironmentAllowed, connection.getId(), resolvedConnections)) {
                    related.add(connection);
                }
            }
        }

        List<InfrastructureResourceScanStateVO> scans = new ArrayList<InfrastructureResourceScanStateVO>();
        for (InfrastructureResourceScanStateVO scan : detail.getScanStates()) {
            if (scan != null && sourceKeys.contains(scan.getSourceKey())) {
                scans.add(scan);
            }
        }
        // Location health has no environment/source key in its response type, so it cannot be
        // safely intersected with a key scope or a caller's explicit environment.
        InfrastructureResourceGroupVO group = projectGroup(detail.getResource(), locations);
        List<InfrastructureResourceStructureVariantVO> variants = projectVariants(locations);
        return new InfrastructureResourceDetailVO(group, variants, locations, scans,
                detail.getCapabilities(), Collections.emptyList(), related,
                detail.getOwnerName(), detail.getNote());
    }

    public static List<String> queryEnvironments(McpPrincipal principal, String requestedEnvironment) {
        return McpScopeEnforcer.intersectEnvironments(principal,
                requestedEnvironment == null || requestedEnvironment.trim().isEmpty()
                        ? null : Arrays.asList(requestedEnvironment));
    }

    public static InfrastructureResourceLocationVO filterLocation(
            McpPrincipal principal,
            InfrastructureResourceLocationVO location,
            InfrastructureConnectionService connections,
            String requestedEnvironment) {
        return filterLocation(principal, location, connections, requestedEnvironment,
                new HashMap<String, Boolean>(), null);
    }

    private static InfrastructureResourceLocationVO filterLocation(
            McpPrincipal principal,
            InfrastructureResourceLocationVO location,
            InfrastructureConnectionService connections,
            String requestedEnvironment,
            Map<String, Boolean> connectionEnvironmentAllowed,
            Map<String, InfrastructureConnectionVO> resolvedConnections) {
        if (location == null || !locationAllowed(principal, location, requestedEnvironment)) {
            return null;
        }
        if (!isScoped(principal, requestedEnvironment)) {
            return location;
        }
        Map<String, String> attributes = new LinkedHashMap<String, String>(location.getSafeAttributes());
        String connectionId = attributes.get("connectionId");
        if (connectionId != null && !connectionAllowed(principal, requestedEnvironment,
                connections, connectionEnvironmentAllowed, connectionId, resolvedConnections)) {
            attributes.remove("connectionId");
        }
        return new InfrastructureResourceLocationVO(
                location.getResourceKey(), location.getPhysicalResourceName(), location.getLogicalResourceName(),
                location.getStructureVariantId(), location.getShardPattern(), location.getEnvironment(),
                location.getEffectiveEnvironment(), location.getProviderType(), location.getProductType(),
                location.getRegistrationAlias(), location.getRegionId(), location.getInstanceId(),
                location.getInstanceName(), location.getParentPath(), location.getNamespaceId(),
                location.getNamespace(), location.getGroup(), location.getDataId(), attributes,
                location.getLastVerifiedAt());
    }

    public static boolean isConnectionEnvironmentAllowed(
            McpPrincipal principal,
            InfrastructureConnectionService connections,
            String connectionId,
            String requestedEnvironment) {
        return connectionAllowed(principal, requestedEnvironment, connections,
                new HashMap<String, Boolean>(), connectionId, null);
    }

    private static boolean isScoped(McpPrincipal principal, String requestedEnvironment) {
        Set<String> environments = McpScopeEnforcer.policyOf(principal).getEnvironments();
        return (environments != null && !environments.isEmpty())
                || (requestedEnvironment != null && !requestedEnvironment.trim().isEmpty());
    }

    private static boolean locationAllowed(
            McpPrincipal principal, InfrastructureResourceLocationVO location, String requestedEnvironment) {
        if (!McpScopeEnforcer.isEnvironmentAllowed(principal, location.getEnvironment())) {
            return false;
        }
        return requestedEnvironment == null || requestedEnvironment.trim().isEmpty()
                || Objects.equals(McpScopeEnforcer.normalizeEnv(location.getEnvironment()),
                        McpScopeEnforcer.normalizeEnv(requestedEnvironment));
    }

    private static boolean connectionAllowed(
            McpPrincipal principal,
            String requestedEnvironment,
            InfrastructureConnectionService connections,
            Map<String, Boolean> cache,
            String connectionId,
            Map<String, InfrastructureConnectionVO> resolvedConnections) {
        if (!isScoped(principal, requestedEnvironment)) {
            return true;
        }
        Boolean allowed = cache.get(connectionId);
        if (allowed != null) {
            return allowed.booleanValue();
        }
        boolean visible = false;
        if (resolvedConnections != null) {
            InfrastructureConnectionVO resolved = resolvedConnections.get(connectionId);
            visible = resolved != null
                    && McpScopeEnforcer.isEnvironmentAllowed(principal, resolved.getEnvironment())
                    && (requestedEnvironment == null || requestedEnvironment.trim().isEmpty()
                            || Objects.equals(McpScopeEnforcer.normalizeEnv(resolved.getEnvironment()),
                                    McpScopeEnforcer.normalizeEnv(requestedEnvironment)));
        } else if (connections != null) {
            try {
                InfrastructureConnectionVO connection = connections.findById(connectionId);
                visible = connection != null
                        && McpScopeEnforcer.isEnvironmentAllowed(principal, connection.getEnvironment())
                        && (requestedEnvironment == null || requestedEnvironment.trim().isEmpty()
                                || Objects.equals(McpScopeEnforcer.normalizeEnv(connection.getEnvironment()),
                                        McpScopeEnforcer.normalizeEnv(requestedEnvironment)));
            } catch (RuntimeException ignored) {
                // An unverified connection environment is outside a constrained credential scope.
            }
        }
        cache.put(connectionId, Boolean.valueOf(visible));
        return visible;
    }

    private static InfrastructureResourceGroupVO projectGroup(
            InfrastructureResourceGroupVO original, List<InfrastructureResourceLocationVO> locations) {
        Set<String> environments = new LinkedHashSet<String>();
        Set<String> instances = new LinkedHashSet<String>();
        Set<String> parents = new LinkedHashSet<String>();
        Set<io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern> shardPatterns =
                new LinkedHashSet<io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern>();
        for (InfrastructureResourceLocationVO location : locations) {
            environments.add(location.getEnvironment());
            String instance = location.getInstanceId() == null
                    ? location.getInstanceName() : location.getInstanceId();
            if (instance != null) {
                instances.add(instance);
            }
            if (location.getParentPath() != null) {
                parents.add(location.getParentPath());
            }
            if (location.getShardPattern() != null) {
                shardPatterns.add(location.getShardPattern());
            }
        }
        List<String> parentPaths = new ArrayList<String>(parents);
        return new InfrastructureResourceGroupVO(
                original.getResourceKey(), original.getResourceName(), original.getLogicalResourceName(),
                original.getProductType(), original.getResourceType(), new ArrayList<String>(environments),
                instances.size(), locations.size(), projectVariants(locations).size(), null,
                new ArrayList<io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern>(shardPatterns),
                original.getResourceType() == io.github.dengmeiluan.infra.catalog.InfrastructureResourceType.TABLE
                        ? parents.size() : 0,
                parentPaths, original.getCatalogStatus(), null, null, original.getOwnerName());
    }

    private static List<InfrastructureResourceStructureVariantVO> projectVariants(
            List<InfrastructureResourceLocationVO> locations) {
        Map<String, Set<String>> environments = new LinkedHashMap<String, Set<String>>();
        Map<String, Integer> counts = new LinkedHashMap<String, Integer>();
        for (InfrastructureResourceLocationVO location : locations) {
            String variantId = location.getStructureVariantId();
            if (variantId == null) {
                continue;
            }
            environments.computeIfAbsent(variantId, ignored -> new LinkedHashSet<String>())
                    .add(location.getEnvironment());
            counts.put(variantId, Integer.valueOf(counts.getOrDefault(variantId, Integer.valueOf(0)).intValue() + 1));
        }
        List<InfrastructureResourceStructureVariantVO> result =
                new ArrayList<InfrastructureResourceStructureVariantVO>();
        for (Map.Entry<String, Set<String>> entry : environments.entrySet()) {
            result.add(new InfrastructureResourceStructureVariantVO(
                    entry.getKey(), counts.get(entry.getKey()).intValue(),
                    new ArrayList<String>(entry.getValue())));
        }
        return result;
    }
}

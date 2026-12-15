package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore;
import io.github.dengmeiluan.infra.core.InfrastructureDependencyEdgeStore.DependencyEdge;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 基于 PG 覆盖索引依赖图（{@code infra_dependency_edge}）的一站式拓扑查询服务。
 *
 * <p>将 AI Agent 原先需要 4-8 轮的「查某业务应用依赖的全部配置 + DB/Redis/MQ + 托管资源」
 * 与「查某连接被哪些业务配置/应用引用」压缩为单次 PG 毫秒级图查询。</p>
 */
public class InfrastructureTopologyQueryService {

    private static final int CONNECTION_POINT_LOOKUP_LIMIT = 32;

    private final InfrastructureDependencyEdgeStore edgeStore;
    private final InfrastructureConfigSnapshotStore snapshotStore;
    private final Supplier<List<InfrastructureConnectionVO>> connectionSupplier;
    private final Function<String, InfrastructureConnectionVO> connectionLookup;

    public InfrastructureTopologyQueryService(
            InfrastructureDependencyEdgeStore edgeStore,
            InfrastructureConfigSnapshotStore snapshotStore,
            Supplier<List<InfrastructureConnectionVO>> connectionSupplier) {
        this(edgeStore, snapshotStore, connectionSupplier, null);
    }

    public InfrastructureTopologyQueryService(
            InfrastructureDependencyEdgeStore edgeStore,
            InfrastructureConfigSnapshotStore snapshotStore,
            Supplier<List<InfrastructureConnectionVO>> connectionSupplier,
            Function<String, InfrastructureConnectionVO> connectionLookup) {
        this.edgeStore = edgeStore;
        this.snapshotStore = snapshotStore;
        this.connectionSupplier = connectionSupplier;
        this.connectionLookup = connectionLookup;
    }

    /**
     * 一跳查询应用全部配置与托管连接依赖。
     */
    public Map<String, Object> appDependencies(String appName,
                                               List<String> environments,
                                               List<String> namespaces) {
        String normalizedApp = appName == null ? "" : appName.trim().toLowerCase(Locale.ROOT);
        List<DependencyEdge> appEdges = edgeStore.findBySource(
                InfrastructureDependencyEdgeStore.TYPE_APP, normalizedApp, environments);

        List<String> matchedAppCandidates = Collections.emptyList();
        if (appEdges.isEmpty() && !normalizedApp.isEmpty()) {
            matchedAppCandidates = edgeStore.findMatchingApps(normalizedApp, environments, 10);
            if (matchedAppCandidates.size() == 1) {
                normalizedApp = matchedAppCandidates.get(0);
                appEdges = edgeStore.findBySource(
                        InfrastructureDependencyEdgeStore.TYPE_APP, normalizedApp, environments);
            }
        }

        Set<String> allowedNamespaces = null;
        if (namespaces != null && !namespaces.isEmpty()) {
            allowedNamespaces = new LinkedHashSet<String>();
            for (String ns : namespaces) {
                if (ns != null && !ns.trim().isEmpty()) {
                    allowedNamespaces.add(ns.trim());
                }
            }
        }

        List<String> configCoordKeys = new ArrayList<String>();
        List<DependencyEdge> configEdges = new ArrayList<DependencyEdge>();
        for (DependencyEdge edge : appEdges) {
            String coordKey = edge.getTargetKey();
            String[] parts = coordKey.split("\\|", 3);
            String nsId = parts.length > 0 ? parts[0] : "";
            String group = parts.length > 1 ? parts[1] : "";
            String dataId = parts.length > 2 ? parts[2] : edge.getTargetLabel();
            if (allowedNamespaces != null && !allowedNamespaces.contains(nsId)) {
                continue;
            }
            configCoordKeys.add(coordKey);
            configEdges.add(edge);
        }

        Map<String, InfrastructureConfigSnapshotStore.SnapshotMetadata> metadataByCoordinate =
                new HashMap<String, InfrastructureConfigSnapshotStore.SnapshotMetadata>();
        if (snapshotStore != null && !configCoordKeys.isEmpty()) {
            for (InfrastructureConfigSnapshotStore.SnapshotMetadata metadata
                    : snapshotStore.findMetadataByCoordinates(configCoordKeys)) {
                metadataByCoordinate.put(metadata.coordinateKey(), metadata);
            }
        }
        List<Map<String, Object>> configs = new ArrayList<Map<String, Object>>();
        for (int edgeIndex = 0; edgeIndex < configEdges.size(); edgeIndex++) {
            DependencyEdge edge = configEdges.get(edgeIndex);
            String coordKey = edge.getTargetKey();
            String[] parts = coordKey.split("\\|", 3);
            String nsId = parts.length > 0 ? parts[0] : "";
            String group = parts.length > 1 ? parts[1] : "";
            String dataId = parts.length > 2 ? parts[2] : edge.getTargetLabel();
            Map<String, Object> cfg = new LinkedHashMap<String, Object>();
            cfg.put("namespaceId", nsId);
            cfg.put("group", group);
            cfg.put("dataId", dataId);
            if (edge.getEnvironment() != null) {
                cfg.put("environment", edge.getEnvironment());
            }
            InfrastructureConfigSnapshotStore.SnapshotMetadata metadata = metadataByCoordinate.get(coordKey);
            if (metadata != null) {
                cfg.put("md5", metadata.getNacosMd5());
                cfg.put("hasSecrets", Boolean.valueOf(metadata.isHasSecrets()));
                cfg.put("lineCount", Integer.valueOf(metadata.getLineCount()));
                if (metadata.getLastSyncedAt() != null) {
                    cfg.put("lastSyncedAt", metadata.getLastSyncedAt());
                }
            }
            configs.add(cfg);
        }

        List<DependencyEdge> connEdges = edgeStore.findBySources(
                InfrastructureDependencyEdgeStore.TYPE_CONFIG, configCoordKeys, environments);
        Map<String, InfrastructureConnectionVO> connById =
                new HashMap<String, InfrastructureConnectionVO>();
        for (InfrastructureConnectionVO connection : connectionDefinitions(
                connEdges.stream().map(DependencyEdge::getTargetKey).toList())) {
            connById.put(connection.getConnectionId(), connection);
        }

        Map<String, Map<String, Object>> connMap = new LinkedHashMap<String, Map<String, Object>>();
        Map<String, Integer> byProduct = new LinkedHashMap<String, Integer>();
        for (DependencyEdge edge : connEdges) {
            String connId = edge.getTargetKey();
            if (connMap.containsKey(connId)) {
                continue;
            }
            InfrastructureConnectionVO vo = connById.get(connId);
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("connectionId", connId);
            item.put("edgeType", edge.getEdgeType());
            item.put("confidence", Integer.valueOf(edge.getConfidence()));
            if (edge.getEvidence() != null) item.put("evidence", edge.getEvidence());
            if (edge.getSourceLabel() != null) item.put("referencedByDataId", edge.getSourceLabel());
            String product = vo != null && vo.getProductType() != null ? vo.getProductType() : edge.getProductType();
            if (product != null) {
                item.put("productType", product);
                Integer prev = byProduct.get(product);
                byProduct.put(product, Integer.valueOf(prev == null ? 1 : prev.intValue() + 1));
            }
            String env = vo != null && vo.getEnvironment() != null ? vo.getEnvironment() : edge.getEnvironment();
            if (env != null) item.put("environment", env);
            if (vo != null) {
                if (vo.getNamespaceId() != null) item.put("namespaceId", vo.getNamespaceId());
                if (vo.getInstanceName() != null) item.put("instanceName", vo.getInstanceName());
                if (vo.getEndpointSummary() != null) item.put("endpointSummary", vo.getEndpointSummary());
                if (vo.getConnectivityStatus() != null) item.put("connectivityStatus", vo.getConnectivityStatus());
                if (vo.getHealthState() != null) item.put("healthState", vo.getHealthState());
                if (vo.getHealthReasonCode() != null) item.put("healthReasonCode", vo.getHealthReasonCode());
                if (vo.getHealthReasonText() != null) item.put("healthReasonText", vo.getHealthReasonText());
                if (vo.getParseStatus() != null) item.put("parseStatus", vo.getParseStatus());
                if (vo.getLatencyMs() != null) item.put("latencyMs", vo.getLatencyMs());
                if (vo.isStale()) item.put("stale", Boolean.TRUE);
                if (vo.getResourceCount() != null) item.put("resourceCount", vo.getResourceCount());
            } else if (edge.getTargetLabel() != null) {
                item.put("label", edge.getTargetLabel());
            }
            connMap.put(connId, item);
        }

        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("appName", normalizedApp);
        result.put("configs", configs);
        result.put("connections", new ArrayList<Map<String, Object>>(connMap.values()));
        result.put("summary", buildSummary(configs.size(), connMap.size(), byProduct));
        if (!matchedAppCandidates.isEmpty() && configs.isEmpty()) {
            result.put("appCandidates", matchedAppCandidates);
        }
        return result;
    }

    /** 逆向影响面查询：某条连接由哪些配置定义、被哪些业务配置/应用引用。 */
    public Map<String, Object> connectionReverseImpact(String connectionId,
                                                       List<String> environments,
                                                       List<String> namespaces) {
        List<DependencyEdge> incoming = edgeStore.findByTarget(
                InfrastructureDependencyEdgeStore.TYPE_CONNECTION, connectionId, environments);
        Set<String> allowedNamespaces = null;
        if (namespaces != null && !namespaces.isEmpty()) {
            allowedNamespaces = new LinkedHashSet<String>(namespaces);
        }
        List<Map<String, Object>> definingConfigs = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> referencingConfigs = new ArrayList<Map<String, Object>>();
        List<String> configKeys = new ArrayList<String>();

        for (DependencyEdge edge : incoming) {
            String coordKey = edge.getSourceKey();
            String[] parts = coordKey.split("\\|", 3);
            String nsId = parts.length > 0 ? parts[0] : "";
            String group = parts.length > 1 ? parts[1] : "";
            String dataId = parts.length > 2 ? parts[2] : edge.getSourceLabel();
            if (allowedNamespaces != null && !allowedNamespaces.contains(nsId)) {
                continue;
            }
            configKeys.add(coordKey);
            Map<String, Object> ref = new LinkedHashMap<String, Object>();
            ref.put("namespaceId", nsId);
            ref.put("group", group);
            ref.put("dataId", dataId);
            if (edge.getEnvironment() != null) ref.put("environment", edge.getEnvironment());
            ref.put("confidence", Integer.valueOf(edge.getConfidence()));
            if (edge.getEvidence() != null) ref.put("evidence", edge.getEvidence());
            if (InfrastructureDependencyEdgeStore.EDGE_CONFIG_DEFINES_CONN.equals(edge.getEdgeType())) {
                definingConfigs.add(ref);
            } else {
                referencingConfigs.add(ref);
            }
        }

        Set<String> affectedApps = new LinkedHashSet<String>();
        List<DependencyEdge> appEdges = edgeStore.findByTargets(
                InfrastructureDependencyEdgeStore.TYPE_CONFIG, configKeys, environments);
        for (DependencyEdge appEdge : appEdges) {
            if (InfrastructureDependencyEdgeStore.TYPE_APP.equals(appEdge.getSourceType())) {
                affectedApps.add(appEdge.getSourceKey());
            }
        }

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("connectionId", connectionId);
        out.put("definingConfigs", definingConfigs);
        out.put("referencingConfigs", referencingConfigs);
        out.put("affectedApps", new ArrayList<String>(affectedApps));
        return out;
    }

    private Map<String, InfrastructureConnectionVO> indexConnections() {
        Map<String, InfrastructureConnectionVO> map = new HashMap<String, InfrastructureConnectionVO>();
        if (connectionSupplier == null) {
            return map;
        }
        List<InfrastructureConnectionVO> list = connectionSupplier.get();
        if (list == null) {
            return map;
        }
        for (InfrastructureConnectionVO vo : list) {
            if (vo != null && vo.getConnectionId() != null) {
                map.put(vo.getConnectionId(), vo);
            }
        }
        return map;
    }

    /** Small ID sets use point reads. Callers still apply their own scope. */
    public List<InfrastructureConnectionVO> connectionDefinitions(List<String> connectionIds) {
        if (connectionIds == null || connectionIds.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> requested = new LinkedHashSet<String>(connectionIds);
        requested.remove(null);
        List<InfrastructureConnectionVO> rows = new ArrayList<InfrastructureConnectionVO>();
        if (connectionLookup != null && requested.size() <= CONNECTION_POINT_LOOKUP_LIMIT) {
            try {
                for (String id : requested) {
                    InfrastructureConnectionVO connection = connectionLookup.apply(id);
                    if (connection != null) {
                        rows.add(connection);
                    }
                }
                return rows;
            } catch (CancellationException cancelled) {
                throw cancelled;
            } catch (RuntimeException lookupFailure) {
                rows.clear();
            }
        }
        Map<String, InfrastructureConnectionVO> byId = indexConnections();
        for (String id : requested) {
            InfrastructureConnectionVO connection = byId.get(id);
            if (connection != null) {
                rows.add(connection);
            }
        }
        if (connectionLookup == null) {
            rows.sort(java.util.Comparator.comparing(InfrastructureConnectionVO::getConnectionId));
        }
        return rows;
    }

    /** Set-based reverse impact for a resource backed by several physical connections. */
    public Map<String, Object> connectionsReverseImpact(List<String> connectionIds,
                                                       List<String> environments,
                                                       List<String> namespaces) {
        List<DependencyEdge> incoming = edgeStore.findByTargets(
                InfrastructureDependencyEdgeStore.TYPE_CONNECTION, connectionIds, environments);
        Set<String> allowedNamespaces = namespaces == null || namespaces.isEmpty()
                ? null : new LinkedHashSet<String>(namespaces);
        Map<String, Map<String, Object>> definingConfigs = new LinkedHashMap<String, Map<String, Object>>();
        Map<String, Map<String, Object>> referencingConfigs = new LinkedHashMap<String, Map<String, Object>>();
        for (DependencyEdge edge : incoming) {
            String[] coordinate = edge.getSourceKey().split("\\|", 3);
            if (coordinate.length != 3
                    || (allowedNamespaces != null && !allowedNamespaces.contains(coordinate[0]))) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("namespaceId", coordinate[0]);
            row.put("group", coordinate[1]);
            row.put("dataId", coordinate[2]);
            if (edge.getEnvironment() != null) {
                row.put("environment", edge.getEnvironment());
            }
            row.put("confidence", Integer.valueOf(edge.getConfidence()));
            if (edge.getEvidence() != null) {
                row.put("evidence", edge.getEvidence());
            }
            if (InfrastructureDependencyEdgeStore.EDGE_CONFIG_DEFINES_CONN.equals(edge.getEdgeType())) {
                definingConfigs.putIfAbsent(edge.getSourceKey(), row);
            } else {
                referencingConfigs.putIfAbsent(edge.getSourceKey(), row);
            }
        }
        Set<String> configKeys = new LinkedHashSet<String>(definingConfigs.keySet());
        configKeys.addAll(referencingConfigs.keySet());
        List<DependencyEdge> appEdges = edgeStore.findByTargets(
                InfrastructureDependencyEdgeStore.TYPE_CONFIG,
                new ArrayList<String>(configKeys), environments);
        Set<String> apps = new LinkedHashSet<String>();
        for (DependencyEdge edge : appEdges) {
            if (InfrastructureDependencyEdgeStore.TYPE_APP.equals(edge.getSourceType())) {
                apps.add(edge.getSourceKey());
            }
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("definingConfigs", new ArrayList<Map<String, Object>>(definingConfigs.values()));
        result.put("referencingConfigs", new ArrayList<Map<String, Object>>(referencingConfigs.values()));
        result.put("affectedApps", new ArrayList<String>(apps));
        return result;
    }

    private static Map<String, Object> buildSummary(int configCount, int connCount, Map<String, Integer> byProduct) {
        Map<String, Object> s = new LinkedHashMap<String, Object>();
        s.put("configCount", Integer.valueOf(configCount));
        s.put("connectionCount", Integer.valueOf(connCount));
        s.put("byProduct", byProduct);
        return s;
    }
}

package io.github.dengmeiluan.infra.mcp.action;


import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Strongly typed, null-free diagnostic data returned inside the normal MCP response envelope. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record McpDiagnoseResponse(
        @NotNull String action,
        @NotNull boolean ok,
        @NotNull Data data) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Data(
            @NotNull Subject subject,
            @NotNull Health health,
            @NotNull List<Finding> findings,
            @NotNull Dependencies dependencies,
            @NotNull List<String> recommendations,
            NextCall nextCall,
            String status,
            String resolvedFrom,
            String resolvedTarget,
            List<Map<String, Object>> candidates,
            List<Map<String, Object>> hypotheses,
            List<Map<String, Object>> nextCalls,
            String riskLevel,
            String impactSummary) {
        public Data(Subject subject, Health health, List<Finding> findings,
                    Dependencies dependencies, List<String> recommendations, NextCall nextCall) {
            this(subject, health, findings, dependencies, recommendations, nextCall,
                    null, null, null, List.of(), List.of(), List.of(), null, null);
        }
        public Data {
            findings = findings == null ? List.of() : List.copyOf(findings);
            recommendations = recommendations == null ? List.of() : List.copyOf(recommendations);
            candidates = candidates == null ? List.of() : List.copyOf(candidates);
            hypotheses = hypotheses == null ? List.of() : List.copyOf(hypotheses);
            nextCalls = nextCalls == null ? List.of() : List.copyOf(nextCalls);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Subject(
            @NotNull String type,
            @NotNull String id,
            String environment) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Health(
            @NotNull String state,
            @NotNull boolean complete,
            @NotNull boolean truncated,
            @NotNull String depth,
            @NotNull int configurationCount,
            @NotNull int connectionCount,
            Integer resourceCount) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Finding(
            @NotNull String code,
            @NotNull String severity,
            @NotNull String summary) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Dependencies(
            @NotNull List<Configuration> configurations,
            @NotNull List<Connection> connections,
            @NotNull List<Resource> resources,
            @NotNull List<String> services,
            @NotNull List<ScanState> scans) {
        public Dependencies {
            configurations = configurations == null ? List.of() : List.copyOf(configurations);
            connections = connections == null ? List.of() : List.copyOf(connections);
            resources = resources == null ? List.of() : List.copyOf(resources);
            services = services == null ? List.of() : List.copyOf(services);
            scans = scans == null ? List.of() : List.copyOf(scans);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Configuration(
            @NotNull String namespaceId,
            @NotNull String group,
            @NotNull String dataId,
            String environment,
            Boolean hasSecrets,
            String md5,
            Instant lastSyncedAt,
            Long syncAgeSeconds) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Connection(
            @NotNull String connectionId,
            String productType,
            String environment,
            String health,
            String connectivityStatus,
            String parseStatus,
            Long latencyMs,
            Instant lastVerifiedAt,
            @NotNull boolean stale,
            String endpointSummary,
            String warning) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Resource(
            @NotNull String resourceKey,
            String name,
            String environment,
            String status,
            String structureStatus,
            Integer physicalMemberCount,
            @NotNull List<Location> locations,
            @NotNull List<String> upstreamConnections) {
        public Resource {
            locations = locations == null ? List.of() : List.copyOf(locations);
            upstreamConnections = upstreamConnections == null ? List.of() : List.copyOf(upstreamConnections);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Location(
            String providerType,
            String productType,
            String environment,
            String instanceName,
            String parentPath,
            String connectionId) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ScanState(
            @NotNull String sourceKey,
            @NotNull String status,
            Instant lastAttemptAt,
            Instant lastSuccessAt,
            String errorCode,
            @NotNull int resourceCount) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record NextCall(
            @NotNull String tool,
            @NotNull Map<String, Object> arguments,
            @NotNull String reason) {
        public NextCall {
            arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        }
    }
}

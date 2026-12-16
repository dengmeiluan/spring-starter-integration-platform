package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore;
import io.github.dengmeiluan.infra.core.InfrastructureDependencyEdgeStore.DependencyEdge;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class InfrastructureTopologyBatchQueryTest {

    @Test
    void applicationMetadataAndReverseAppsUseConstantNumberOfBatchQueries() {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:topology_batch_" + UUID.randomUUID()
                + ";DB_CLOSE_DELAY=-1", "sa", "");
        var snapshots = spy(new InfrastructureConfigSnapshotStore(dataSource, new ObjectMapper()));
        var edges = spy(new InfrastructureDependencyEdgeStore(dataSource));
        var keys = new java.util.ArrayList<String>();
        for (int index = 0; index < 20; index++) {
            var row = InfrastructureConfigSnapshotStore.SnapshotRow.of("qa", "qa", "DEFAULT_GROUP",
                    "orders-" + index + ".yml", "yaml", "m" + index, "enabled: true", List.of(), "", 1L);
            keys.add(row.coordinateKey());
            snapshots.upsertBatch(List.of(row));
            edges.replaceEdgesForConfig(row.coordinateKey(), List.of(
                    new DependencyEdge("APP", "orders", "APP_USES_CONFIG", "CONFIG", row.coordinateKey(),
                            "qa", null, "orders", row.getDataId(), 100, "dataId"),
                    new DependencyEdge("CONFIG", row.coordinateKey(), "CONFIG_REFERENCES_CONNECTION", "CONNECTION", "redis",
                            "qa", "REDIS", row.getDataId(), "redis", 100, "host")));
        }
        // A topology lookup must continue to work when all large snapshot columns are absent.
        // This makes accidental SELECT * / full SnapshotRow mapping fail in the database.
        var jdbc = new JdbcTemplate(dataSource);
        for (String column : List.of("content_masked", "secret_line_numbers_json", "referenced_hosts", "search_text")) {
            jdbc.execute("ALTER TABLE infra_config_snapshot DROP COLUMN " + column);
        }
        var topology = new InfrastructureTopologyQueryService(edges, snapshots, List::of);

        var dependencies = topology.appDependencies("orders", List.of("qa"), null);
        assertEquals(20, ((List<?>) dependencies.get("configs")).size());
        assertEquals(1, ((List<?>) dependencies.get("connections")).size());
        verify(snapshots, times(1)).findMetadataByCoordinates(
                org.mockito.ArgumentMatchers.argThat(actual -> actual.size() == keys.size()
                        && actual.containsAll(keys)));
        verify(snapshots, never()).findByCoordinate(any(), any(), any());

        var reverse = topology.connectionReverseImpact("redis", List.of("qa"), null);
        assertEquals(List.of("orders"), reverse.get("affectedApps"));
        verify(edges, times(1)).findByTargets("CONFIG", keys, List.of("qa"));
        verify(edges, never()).findByTarget(org.mockito.ArgumentMatchers.eq("CONFIG"), any(), any());
        assertTrue(snapshots.findMetadataByCoordinates(List.of()).isEmpty());
        assertTrue(edges.findByTargets("CONFIG", List.of(), null).isEmpty());
    }
}

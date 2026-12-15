package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

class InfrastructureTopologyConnectionLookupTest {

    @Test
    void smallConnectionIdSetsUsePointLookupInRequestedOrder() {
        InfrastructureConnectionVO alpha = connection("alpha");
        InfrastructureConnectionVO beta = connection("beta");
        Map<String, InfrastructureConnectionVO> byId = new LinkedHashMap<>();
        byId.put(alpha.getConnectionId(), alpha);
        byId.put(beta.getConnectionId(), beta);
        AtomicInteger fullSnapshotReads = new AtomicInteger();
        List<String> lookedUp = new ArrayList<>();
        InfrastructureTopologyQueryService topology = topology(
                () -> {
                    fullSnapshotReads.incrementAndGet();
                    return Arrays.asList(alpha, beta);
                },
                id -> {
                    lookedUp.add(id);
                    return byId.get(id);
                });

        List<InfrastructureConnectionVO> result = topology.connectionDefinitions(
                Arrays.asList("beta", "alpha", "missing", "beta", null, " alpha "));

        assertEquals(Arrays.asList("beta", "alpha"), ids(result));
        assertEquals(Arrays.asList("beta", "alpha", "missing", " alpha "), lookedUp);
        assertEquals(0, fullSnapshotReads.get());
    }

    @Test
    void pointLookupFailureFallsBackToTheExistingFullSnapshotSupplier() {
        InfrastructureConnectionVO alpha = connection("alpha");
        InfrastructureConnectionVO beta = connection("beta");
        AtomicInteger fullSnapshotReads = new AtomicInteger();
        InfrastructureTopologyQueryService topology = topology(
                () -> {
                    fullSnapshotReads.incrementAndGet();
                    return Arrays.asList(alpha, beta);
                },
                ignored -> {
                    throw new IllegalStateException("point lookup unavailable");
                });

        List<InfrastructureConnectionVO> result = topology.connectionDefinitions(
                Arrays.asList("beta", "alpha"));

        assertEquals(Arrays.asList("beta", "alpha"), ids(result));
        assertEquals(1, fullSnapshotReads.get());
    }

    @Test
    void cancelledPointLookupPropagatesWithoutFallingBackToTheFullSnapshot() {
        AtomicInteger fullSnapshotReads = new AtomicInteger();
        InfrastructureTopologyQueryService topology = topology(
                () -> {
                    fullSnapshotReads.incrementAndGet();
                    return Collections.emptyList();
                },
                ignored -> {
                    throw new CancellationException("request cancelled");
                });

        assertThrows(CancellationException.class,
                () -> topology.connectionDefinitions(Collections.singletonList("alpha")));
        assertEquals(0, fullSnapshotReads.get());
    }

    @Test
    void largeConnectionIdSetsKeepUsingTheFullSnapshotSupplier() {
        List<String> requested = new ArrayList<>();
        List<InfrastructureConnectionVO> snapshot = new ArrayList<>();
        for (int index = 0; index < 64; index++) {
            String id = "connection-" + index;
            requested.add(id);
            snapshot.add(connection(id));
        }
        AtomicInteger lookups = new AtomicInteger();
        AtomicInteger fullSnapshotReads = new AtomicInteger();
        InfrastructureTopologyQueryService topology = topology(
                () -> {
                    fullSnapshotReads.incrementAndGet();
                    return snapshot;
                },
                ignored -> {
                    lookups.incrementAndGet();
                    return null;
                });

        List<InfrastructureConnectionVO> result = topology.connectionDefinitions(requested);

        assertEquals(requested, ids(result));
        assertEquals(0, lookups.get());
        assertEquals(1, fullSnapshotReads.get());
    }

    @Test
    void threeArgumentConstructorKeepsSnapshotSortedConnectionDefinitions() {
        InfrastructureConnectionVO alpha = connection("alpha");
        InfrastructureConnectionVO beta = connection("beta");
        InfrastructureTopologyQueryService topology = new InfrastructureTopologyQueryService(
                mock(InfrastructureDependencyEdgeStore.class),
                mock(InfrastructureConfigSnapshotStore.class),
                () -> Arrays.asList(beta, alpha));

        List<InfrastructureConnectionVO> result = topology.connectionDefinitions(
                Arrays.asList("beta", "alpha"));

        assertEquals(Arrays.asList("alpha", "beta"), ids(result));
    }

    private static InfrastructureTopologyQueryService topology(
            java.util.function.Supplier<List<InfrastructureConnectionVO>> fullSnapshot,
            java.util.function.Function<String, InfrastructureConnectionVO> lookup) {
        return new InfrastructureTopologyQueryService(
                mock(InfrastructureDependencyEdgeStore.class),
                mock(InfrastructureConfigSnapshotStore.class),
                fullSnapshot,
                lookup);
    }

    private static InfrastructureConnectionVO connection(String id) {
        return InfrastructureConnectionVO.builder().connectionId(id).build();
    }

    private static List<String> ids(List<InfrastructureConnectionVO> connections) {
        return connections.stream().map(InfrastructureConnectionVO::getConnectionId).toList();
    }
}

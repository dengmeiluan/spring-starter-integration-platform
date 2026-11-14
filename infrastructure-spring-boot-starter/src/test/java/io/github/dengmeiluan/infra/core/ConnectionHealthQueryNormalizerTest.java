package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectionHealthQueryNormalizerTest {

    @Test
    void healthStatesAreUppercasedAndDeduplicated() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setHealthStates(Arrays.asList("blocked", "BLOCKED", "degraded"));

        InfrastructureConnectionQuery normalized = InfrastructureConnectionQueryNormalizer.normalize(query);

        assertEquals(2, normalized.getHealthStates().size());
        assertTrue(normalized.getHealthStates().contains("BLOCKED"));
        assertTrue(normalized.getHealthStates().contains("DEGRADED"));
    }

    @Test
    void unknownHealthStateIsRejectedRatherThanSilentlyDropped() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setHealthStates(Collections.singletonList("NOT_A_STATE"));

        assertThrows(IllegalArgumentException.class,
                () -> InfrastructureConnectionQueryNormalizer.normalize(query));
    }

    @Test
    void emptyHealthStatesMeansNoHealthFilter() {
        InfrastructureConnectionQuery normalized =
                InfrastructureConnectionQueryNormalizer.normalize(new InfrastructureConnectionQuery());

        assertTrue(normalized.getHealthStates().isEmpty());
    }

    /**
     * null 元素与空串降级跳过而非抛异常——与既有 normalize(List) 的宽松语义一致。
     * 白名单用 HashSet 而非 Set.of，contains(null) 不会 NPE。
     */
    @Test
    void nullAndBlankEntriesAreSkippedNotRejected() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setHealthStates(Arrays.asList(null, "  ", "healthy"));

        InfrastructureConnectionQuery normalized = InfrastructureConnectionQueryNormalizer.normalize(query);

        assertEquals(Collections.singletonList("HEALTHY"), normalized.getHealthStates());
    }
}

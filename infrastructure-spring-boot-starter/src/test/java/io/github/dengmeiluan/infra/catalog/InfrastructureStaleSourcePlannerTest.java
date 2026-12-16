package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 陈旧来源选源（2.0.159）。
 *
 * <p>钉住语义：无状态行=从未扫描（算旧）；lastSuccessAt 为空=从未成功（算旧）；
 * 退避未到期跳过且单独计数；最旧优先截断；onlySourceKeys 之外不参与计数。</p>
 */
class InfrastructureStaleSourcePlannerTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 25, 12, 0, 0);

    private static InfrastructureSource source(String key, String environment,
                                               InfrastructureProductType productType) {
        return InfrastructureSource.builder()
                .sourceKey(key)
                .providerType(InfrastructureProviderType.NACOS)
                .environment(environment)
                .productType(productType)
                .build();
    }

    private static InfrastructureResourceScanState state(String key,
                                                         LocalDateTime lastSuccess,
                                                         LocalDateTime lastAttempt,
                                                         LocalDateTime nextAttemptAfter) {
        InfrastructureResourceScanState state = new InfrastructureResourceScanState();
        state.setSourceKey(key);
        state.setLastSuccessAt(lastSuccess);
        state.setLastAttemptAt(lastAttempt);
        state.setNextAttemptAfter(nextAttemptAfter);
        state.setStatus(InfrastructureScanStatus.SUCCESS);
        return state;
    }

    @Test
    void neverScannedAndNeverSucceededAreStale() {
        InfrastructureSource absent = source("absent", "qa", InfrastructureProductType.MYSQL);
        InfrastructureSource failed = source("failed", "qa", InfrastructureProductType.MYSQL);
        Map<String, InfrastructureResourceScanState> states =
                new LinkedHashMap<String, InfrastructureResourceScanState>();
        states.put("failed", state("failed", null, NOW.minusMinutes(10), null));

        InfrastructureStaleSourcePlanner.Plan plan = InfrastructureStaleSourcePlanner.plan(
                Arrays.asList(absent, failed), states, NOW, 1800, 5, null);

        assertEquals(2, plan.getCandidateCount());
        assertEquals(2, plan.getSelected().size());
        assertTrue(plan.getSelected().get(0).isNeverScanned(), "从未扫描排最前");
        assertNull(plan.getSelected().get(0).getAgeSeconds());
        assertFalse(plan.getSelected().get(1).isNeverScanned());
        assertEquals(600L, plan.getSelected().get(1).getAgeSeconds().longValue());
        assertEquals(0, plan.getSkippedFresh());
    }

    @Test
    void freshSourceIsSkippedOldSourceIsSelected() {
        InfrastructureSource fresh = source("fresh", "qa", InfrastructureProductType.MYSQL);
        InfrastructureSource old = source("old", "qa", InfrastructureProductType.MYSQL);
        Map<String, InfrastructureResourceScanState> states =
                new LinkedHashMap<String, InfrastructureResourceScanState>();
        states.put("fresh", state("fresh", NOW.minusMinutes(5), NOW.minusMinutes(5), null));
        states.put("old", state("old", NOW.minusHours(3), NOW.minusHours(3), null));

        InfrastructureStaleSourcePlanner.Plan plan = InfrastructureStaleSourcePlanner.plan(
                Arrays.asList(fresh, old), states, NOW, 1800, 5, null);

        assertEquals(1, plan.getCandidateCount());
        assertEquals(1, plan.getSkippedFresh());
        assertEquals("old", plan.getSelected().get(0).getSource().getSourceKey());
        assertEquals(10800L, plan.getSelected().get(0).getAgeSeconds().longValue());
    }

    @Test
    void backoffBlockedIsSkippedAndCountedSeparately() {
        InfrastructureSource blocked = source("blocked", "qa", InfrastructureProductType.MYSQL);
        Map<String, InfrastructureResourceScanState> states =
                new LinkedHashMap<String, InfrastructureResourceScanState>();
        states.put("blocked", state("blocked", null, NOW.minusHours(2), NOW.plusMinutes(5)));

        InfrastructureStaleSourcePlanner.Plan plan = InfrastructureStaleSourcePlanner.plan(
                Collections.singletonList(blocked), states, NOW, 1800, 5, null);

        assertEquals(0, plan.getCandidateCount());
        assertEquals(1, plan.getSkippedBackoff());
        assertEquals(0, plan.getSkippedFresh());
        assertTrue(plan.getSelected().isEmpty());
    }

    @Test
    void oldestFirstTruncatedByMaxSources() {
        List<InfrastructureSource> sources = Arrays.asList(
                source("a", "qa", InfrastructureProductType.MYSQL),
                source("b", "qa", InfrastructureProductType.MYSQL),
                source("c", "qa", InfrastructureProductType.MYSQL));
        Map<String, InfrastructureResourceScanState> states =
                new LinkedHashMap<String, InfrastructureResourceScanState>();
        states.put("a", state("a", NOW.minusHours(1), NOW.minusHours(1), null));
        states.put("b", state("b", NOW.minusHours(5), NOW.minusHours(5), null));
        states.put("c", state("c", NOW.minusHours(3), NOW.minusHours(3), null));

        InfrastructureStaleSourcePlanner.Plan plan = InfrastructureStaleSourcePlanner.plan(
                sources, states, NOW, 1800, 2, null);

        assertEquals(3, plan.getCandidateCount());
        assertTrue(plan.isTruncated());
        assertEquals(2, plan.getSelected().size());
        assertEquals("b", plan.getSelected().get(0).getSource().getSourceKey(), "最旧优先");
        assertEquals("c", plan.getSelected().get(1).getSource().getSourceKey());
    }

    @Test
    void onlySourceKeysFiltersWithoutCountingOthersAsFresh() {
        InfrastructureSource inside = source("inside", "qa", InfrastructureProductType.MYSQL);
        InfrastructureSource outside = source("outside", "qa", InfrastructureProductType.MYSQL);

        InfrastructureStaleSourcePlanner.Plan plan = InfrastructureStaleSourcePlanner.plan(
                Arrays.asList(inside, outside),
                Collections.<String, InfrastructureResourceScanState>emptyMap(),
                NOW, 1800, 5, Collections.singleton("inside"));

        assertEquals(1, plan.getCandidateCount());
        assertEquals(1, plan.getSelected().size());
        assertEquals("inside", plan.getSelected().get(0).getSource().getSourceKey());
        assertEquals(0, plan.getSkippedFresh(), "白名单之外不是「本来就新」");
    }
}

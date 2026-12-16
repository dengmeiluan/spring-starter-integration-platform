package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 2026-12-07：扫描结果缓存预算工具（复用缓存过期滞留 OOM 修复）的边界用例。 */
class InfrastructureScanCacheBudgetTest {

    private static final Instant T0 = Instant.parse("2026-12-07T00:00:00Z");

    private static final class Entry {
        final Instant at;
        final int weight;

        Entry(Instant at, int weight) {
            this.at = at;
            this.weight = weight;
        }
    }

    @Test
    void purgeExpiredRemovesOnlyExpiredEntries() {
        ConcurrentHashMap<String, Entry> cache = new ConcurrentHashMap<>();
        cache.put("old", new Entry(T0, 1));
        cache.put("new", new Entry(T0.plusSeconds(100), 1));

        int removed = InfrastructureScanCacheBudget.purgeExpired(
                cache, e -> e.at.isBefore(T0.plusSeconds(50)));

        assertEquals(1, removed);
        assertFalse(cache.containsKey("old"));
        assertTrue(cache.containsKey("new"));
    }

    @Test
    void evictsOldestFirstUntilWithinTotalBudget() {
        ConcurrentHashMap<String, Entry> cache = new ConcurrentHashMap<>();
        cache.put("a", new Entry(T0, 5));
        cache.put("b", new Entry(T0.plusSeconds(1), 5));
        cache.put("c", new Entry(T0.plusSeconds(2), 5));

        int evicted = InfrastructureScanCacheBudget.evictOldestOverBudget(
                cache, e -> e.at, e -> e.weight, 0, 10L, "c");

        assertEquals(1, evicted);
        assertFalse(cache.containsKey("a"));
        assertEquals(10L, InfrastructureScanCacheBudget.totalWeight(cache, e -> e.weight));
    }

    @Test
    void justWrittenKeySurvivesEvenWhenCachedAtTies() {
        ConcurrentHashMap<String, Entry> cache = new ConcurrentHashMap<>();
        for (int i = 0; i < 10; i++) {
            cache.put("k" + i, new Entry(T0, 3));
        }

        InfrastructureScanCacheBudget.evictOldestOverBudget(
                cache, e -> e.at, e -> e.weight, 0, 3L, "k7");

        assertEquals(1, cache.size());
        assertTrue(cache.containsKey("k7"));
    }

    @Test
    void zeroBudgetsMeanUnlimited() {
        ConcurrentHashMap<String, Entry> cache = new ConcurrentHashMap<>();
        for (int i = 0; i < 300; i++) {
            cache.put("k" + i, new Entry(T0.plusSeconds(i), 1_000));
        }

        assertEquals(0, InfrastructureScanCacheBudget.evictOldestOverBudget(
                cache, e -> e.at, e -> e.weight, 0, 0L, null));
        assertEquals(300, cache.size());
    }

    @Test
    void entryCapEvictsOldest() {
        ConcurrentHashMap<String, Entry> cache = new ConcurrentHashMap<>();
        for (int i = 0; i < 5; i++) {
            cache.put("k" + i, new Entry(T0.plusSeconds(i), 1));
        }

        assertEquals(2, InfrastructureScanCacheBudget.evictOldestOverBudget(
                cache, e -> e.at, e -> e.weight, 3, 0L, "k4"));
        assertFalse(cache.containsKey("k0"));
        assertFalse(cache.containsKey("k1"));
        assertTrue(cache.containsKey("k4"));
    }
}

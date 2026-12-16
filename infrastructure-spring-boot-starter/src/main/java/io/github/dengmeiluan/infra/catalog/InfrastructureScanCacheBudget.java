package io.github.dengmeiluan.infra.catalog;

import java.time.Instant;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * 扫描结果缓存的预算工具（2026-12-07）。
 *
 * <p>生产证据（infra 宿主 Xmx1024m，2026-12-03 → 12-07）：深度扫描期间反复
 * {@code OutOfMemoryError: Java heap space}，OOM 打死 Tomcat NIO Poller 后服务僵死 4 天。
 * full GC 后 class_histogram：约 1.9 万个 {@code ScannedInfrastructureResource}、
 * 114 万个 {@code LinkedHashMap$Entry}、229 万个 String/char[]（≈400MB 存活）——
 * 是批次复用缓存把过期批次长期钉在堆里：过期条目只在「同一来源再次扫描」时惰性移除，
 * 轮转扫描下一个来源要数小时后才轮回，期间过期批次一直滞留；且没有跨条目的总量上限。</p>
 *
 * <p>本类只提供两个无状态动作：主动清理过期条目、按 cachedAt 从旧到新淘汰到预算内。
 * 调用方负责把「写入 + 淘汰」串行化（各缓存自持一把锁）。</p>
 */
public final class InfrastructureScanCacheBudget {

    private InfrastructureScanCacheBudget() {
    }

    /**
     * 主动移除所有过期条目（不依赖「同 key 再读」），返回移除条数。
     * 用 {@code remove(key, value)}：并发下已被新值替换的条目不会误删。
     */
    public static <K, V> int purgeExpired(ConcurrentMap<K, V> cache, Predicate<V> expired) {
        int removed = 0;
        for (Map.Entry<K, V> entry : cache.entrySet()) {
            V value = entry.getValue();
            if (value != null && expired.test(value) && cache.remove(entry.getKey(), value)) {
                removed++;
            }
        }
        return removed;
    }

    /** 缓存内资源总数（逐条求和；条目数有上限，O(条目数) 足够便宜）。 */
    public static <K, V> long totalWeight(ConcurrentMap<K, V> cache, ToIntFunction<V> weight) {
        long total = 0L;
        for (V value : cache.values()) {
            if (value != null) {
                total += Math.max(0, weight.applyAsInt(value));
            }
        }
        return total;
    }

    /**
     * 条目数超过 {@code maxEntries} 或资源总数超过 {@code maxTotalWeight} 时，按 cachedAt
     * 从旧到新淘汰，直到两项都回到预算内；返回淘汰条数。
     *
     * @param maxEntries     条目数上限，&lt;=0 不限制
     * @param maxTotalWeight 资源总数上限，&lt;=0 不限制
     * @param keepKey        刚写入的 key：不参与淘汰（同一时刻写入的条目 cachedAt 可能并列，
     *                       保证「新的那条」不会被自己挤掉）；可为 null
     */
    public static <K, V> int evictOldestOverBudget(
            ConcurrentMap<K, V> cache,
            Function<V, Instant> cachedAt,
            ToIntFunction<V> weight,
            int maxEntries,
            long maxTotalWeight,
            K keepKey) {
        List<Map.Entry<K, V>> entries = new ArrayList<>(cache.size());
        long total = 0L;
        for (Map.Entry<K, V> entry : cache.entrySet()) {
            V value = entry.getValue();
            if (value == null) {
                continue;
            }
            entries.add(new AbstractMap.SimpleImmutableEntry<>(entry.getKey(), value));
            total += Math.max(0, weight.applyAsInt(value));
        }
        int size = entries.size();
        if (!overBudget(size, total, maxEntries, maxTotalWeight)) {
            return 0;
        }
        entries.sort(Comparator.comparing(
                (Map.Entry<K, V> entry) -> cachedAt.apply(entry.getValue()),
                Comparator.nullsFirst(Comparator.naturalOrder())));
        int evicted = 0;
        for (Map.Entry<K, V> entry : entries) {
            if (!overBudget(size, total, maxEntries, maxTotalWeight)) {
                break;
            }
            if (Objects.equals(keepKey, entry.getKey())) {
                continue;
            }
            if (cache.remove(entry.getKey(), entry.getValue())) {
                evicted++;
            }
            // remove 失败 = 该条目已被并发读路径按过期移除，同样不再占预算。
            size--;
            total -= Math.max(0, weight.applyAsInt(entry.getValue()));
        }
        return evicted;
    }

    private static boolean overBudget(int size, long total, int maxEntries, long maxTotalWeight) {
        return (maxEntries > 0 && size > maxEntries)
                || (maxTotalWeight > 0 && total > maxTotalWeight);
    }
}

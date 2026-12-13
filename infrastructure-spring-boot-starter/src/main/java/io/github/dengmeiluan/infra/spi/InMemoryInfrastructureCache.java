package io.github.dengmeiluan.infra.spi;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内默认实现：读即删 + 惰性过期（读取时判定，过期即移除并返回 null）。
 * 仅适用于单实例宿主；多实例部署应由宿主提供共享存储实现。
 */
public class InMemoryInfrastructureCache implements InfrastructureCache {

    /** 无界堆积防线：set 后条目数超过该阈值时顺带清扫全部过期项。 */
    private static final int SWEEP_THRESHOLD = 10000;

    private static final class Entry {
        private final String value;
        private final long expireAtMillis;

        private Entry(String value, long expireAtMillis) {
            this.value = value;
            this.expireAtMillis = expireAtMillis;
        }
    }

    private final ConcurrentHashMap<String, Entry> store = new ConcurrentHashMap<>();

    @Override
    public void set(String key, String value, long ttlSeconds) {
        long now = System.currentTimeMillis();
        store.put(key, new Entry(value, now + ttlSeconds * 1000L));
        if (store.size() > SWEEP_THRESHOLD) {
            // 惰性过期只清读到的 key，纯写场景会无界堆积；越过阈值顺带清扫全部过期项
            store.entrySet().removeIf(entry -> now >= entry.getValue().expireAtMillis);
        }
    }

    @Override
    public String get(String key) {
        // 非破坏读：只判过期不删除（续传轮询需要反复读同一任务）
        Entry entry = store.get(key);
        if (entry == null) {
            return null;
        }
        if (System.currentTimeMillis() >= entry.expireAtMillis) {
            store.remove(key, entry);
            return null;
        }
        return entry.value;
    }

    @Override
    public boolean putIfAbsent(String key, String value, long ttlSeconds) {
        final long now = System.currentTimeMillis();
        final long expireAt = now + ttlSeconds * 1000L;
        final boolean[] inserted = new boolean[]{false};
        store.compute(key, (k, existing) -> {
            if (existing != null && now < existing.expireAtMillis) {
                return existing;
            }
            inserted[0] = true;
            return new Entry(value, expireAt);
        });
        if (inserted[0] && store.size() > SWEEP_THRESHOLD) {
            store.entrySet().removeIf(entry -> now >= entry.getValue().expireAtMillis);
        }
        return inserted[0];
    }

    @Override
    public String getAndDelete(String key) {
        // 原子 remove 保证「读即删」语义；取出后惰性判过期，过期视同不存在
        Entry entry = store.remove(key);
        if (entry == null) {
            return null;
        }
        if (System.currentTimeMillis() >= entry.expireAtMillis) {
            return null;
        }
        return entry.value;
    }
}

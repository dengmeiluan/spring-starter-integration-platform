package io.github.dengmeiluan.infra.spi;

import org.junit.Test;

import java.lang.reflect.Field;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * 读即删语义 + TTL 过期（ttl<=0 立即过期，秒级粒度，无 sleep，不引入 flaky）。
 * 无界堆积防线：条目数超过 10000 时，set 顺带清扫全部过期项。
 */
public class InMemoryInfrastructureCacheTest {

    @Test
    public void setThenGetAndDeleteReturnsValue() {
        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        cache.set("k1", "v1", 60);
        assertEquals("v1", cache.getAndDelete("k1"));
    }

    @Test
    public void secondGetAndDeleteReturnsNull() {
        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        cache.set("k1", "v1", 60);
        assertEquals("v1", cache.getAndDelete("k1"));
        assertNull("同 key 二次读取应返回 null（读即删）", cache.getAndDelete("k1"));
    }

    @Test
    public void missingKeyReturnsNull() {
        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        assertNull(cache.getAndDelete("never-set"));
    }

    @Test
    public void zeroTtlExpiresImmediately() {
        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        cache.set("z", "v", 0);
        assertNull("TTL=0 应立即过期", cache.getAndDelete("z"));
    }

    @Test
    public void negativeTtlExpiresImmediately() {
        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        cache.set("n", "v", -1);
        assertNull("TTL 为负数应立即过期", cache.getAndDelete("n"));
    }

    @Test
    public void sweepExpiredEntriesWhenStoreExceedsThreshold() throws Exception {
        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        // TTL=0 立即过期：惰性过期只在读取时清理，纯写场景下过期项会堆积
        for (int i = 0; i < 10000; i++) {
            cache.set("k" + i, "v", 0);
        }
        assertEquals(10000, storeSize(cache));
        // 第 10001 条写入越过阈值，应顺带清扫全部过期项
        cache.set("trigger", "v", 0);
        assertEquals("条目数超过 10000 后 set 应顺带清扫全部过期项", 0, storeSize(cache));
    }

    private static int storeSize(InMemoryInfrastructureCache cache) throws Exception {
        Field field = InMemoryInfrastructureCache.class.getDeclaredField("store");
        field.setAccessible(true);
        return ((Map<?, ?>) field.get(cache)).size();
    }
}

package io.github.dengmeiluan.infra.spi;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import java.lang.reflect.Field;
import java.util.Map;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import java.util.concurrent.TimeUnit;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SpiDefaultsTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfraAuditEventTest
 * @see InMemoryInfrastructureCacheTest
 * @see RedisInfrastructureCacheTest
 */
@Suite
@SelectClasses({SpiDefaultsTests.InfraAuditEventTest.class, SpiDefaultsTests.InMemoryInfrastructureCacheTest.class, SpiDefaultsTests.RedisInfrastructureCacheTest.class})
public final class SpiDefaultsTests {
    private SpiDefaultsTests() {
    }

    // ──── InfraAuditEventTest ────

    /**
     * 审计事件值对象契约：builder 全字段直达 getter；事件构建后不可变
     * （Builder 复用/再改不回写已构建事件）；未设置字段缺省 null/false；
     * toString 输出全字段摘要（F2 no-op DEBUG 痕迹依赖）。
     */
    public static class InfraAuditEventTest {

        @Test
        public void builderSetsAllNineFields() {
            InfraAuditEvent event = InfraAuditEvent.builder()
                    .module("基础设施")
                    .action("EXPORT")
                    .userId(42L)
                    .username("alice")
                    .method("INTERNAL")
                    .url("/api/infrastructure/connections/export")
                    .success(true)
                    .errorMsg("ERR_CODE")
                    .resource("receipt=r1;count=5")
                    .build();

            assertEquals("基础设施", event.getModule());
            assertEquals("EXPORT", event.getAction());
            assertEquals(Long.valueOf(42L), event.getUserId());
            assertEquals("alice", event.getUsername());
            assertEquals("INTERNAL", event.getMethod());
            assertEquals("/api/infrastructure/connections/export", event.getUrl());
            assertTrue(event.isSuccess());
            assertEquals("ERR_CODE", event.getErrorMsg());
            assertEquals("receipt=r1;count=5", event.getResource());
        }

        @Test
        public void builderReuseDoesNotMutateBuiltEvent() {
            InfraAuditEvent.Builder builder = InfraAuditEvent.builder()
                    .module("基础设施")
                    .action("ACTION_A")
                    .success(true);
            InfraAuditEvent first = builder.build();

            builder.action("ACTION_B").success(false);
            InfraAuditEvent second = builder.build();

            assertEquals("已构建事件不回写：action 保持 ACTION_A", "ACTION_A", first.getAction());
            assertTrue("已构建事件不回写：success 保持 true", first.isSuccess());
            assertEquals("ACTION_B", second.getAction());
            assertFalse(second.isSuccess());
        }

        @Test
        public void unsetFieldsDefaultToNullOrFalse() {
            InfraAuditEvent event = InfraAuditEvent.builder().build();

            assertNull(event.getModule());
            assertNull(event.getAction());
            assertNull(event.getUserId());
            assertNull(event.getUsername());
            assertNull(event.getMethod());
            assertNull(event.getUrl());
            assertFalse(event.isSuccess());
            assertNull(event.getErrorMsg());
            assertNull(event.getResource());
        }

        @Test
        public void toStringContainsAllAuditFields() {
            InfraAuditEvent event = InfraAuditEvent.builder()
                    .module("基础设施")
                    .action("EXPORT")
                    .userId(42L)
                    .username("alice")
                    .method("INTERNAL")
                    .url("/api/infrastructure/connections/export")
                    .success(true)
                    .errorMsg("ERR_CODE")
                    .resource("receipt=r1;count=5")
                    .build();

            // resource 已是 SAFE-12 摘要、其余字段无秘钥材质，全字段入 toString 无敏感顾虑。
            String text = event.toString();
            assertTrue(text, text.contains("基础设施"));
            assertTrue(text, text.contains("EXPORT"));
            assertTrue(text, text.contains("42"));
            assertTrue(text, text.contains("alice"));
            assertTrue(text, text.contains("INTERNAL"));
            assertTrue(text, text.contains("/api/infrastructure/connections/export"));
            assertTrue(text, text.contains("true"));
            assertTrue(text, text.contains("ERR_CODE"));
            assertTrue(text, text.contains("receipt=r1;count=5"));
        }
    }


    // ──── InMemoryInfrastructureCacheTest ────

    /**
     * 读即删语义 + TTL 过期（ttl<=0 立即过期，秒级粒度，无 sleep，不引入 flaky）。
     * 无界堆积防线：条目数超过 10000 时，set 顺带清扫全部过期项。
     */
    public static class InMemoryInfrastructureCacheTest {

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


    // ──── RedisInfrastructureCacheTest ────

    public static class RedisInfrastructureCacheTest {

        @SuppressWarnings("unchecked")
        private final RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
        @SuppressWarnings("unchecked")
        private final ValueOperations<String, Object> valueOperations = mock(ValueOperations.class);
        private final RedisInfrastructureCache cache = new RedisInfrastructureCache(redisTemplate);

        @Test
        public void setDelegatesWithSecondsTtl() {
            when(redisTemplate.opsForValue()).thenReturn(valueOperations);
            cache.set("infra:export:token", "digest-value", 60L);
            verify(valueOperations).set("infra:export:token", "digest-value", 60L, TimeUnit.SECONDS);
        }

        @Test
        public void getAndDeleteReturnsStoredString() {
            when(redisTemplate.opsForValue()).thenReturn(valueOperations);
            when(valueOperations.get("k1")).thenReturn("v1");
            assertEquals("v1", cache.getAndDelete("k1"));
            verify(redisTemplate).delete("k1");
        }

        @Test
        public void getAndDeleteReturnsNullWhenAbsent() {
            when(redisTemplate.opsForValue()).thenReturn(valueOperations);
            when(valueOperations.get("missing")).thenReturn(null);
            assertNull(cache.getAndDelete("missing"));
            verify(redisTemplate, never()).delete("missing");
        }

        @Test
        public void getAndDeleteReturnsNullForNonStringValue() {
            when(redisTemplate.opsForValue()).thenReturn(valueOperations);
            when(valueOperations.get("k2")).thenReturn(123);
            assertNull(cache.getAndDelete("k2"));
            verify(redisTemplate).delete("k2");
        }
    }

}

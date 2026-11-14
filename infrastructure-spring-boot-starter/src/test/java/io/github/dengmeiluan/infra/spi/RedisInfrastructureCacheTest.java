package io.github.dengmeiluan.infra.spi;

import org.junit.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class RedisInfrastructureCacheTest {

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

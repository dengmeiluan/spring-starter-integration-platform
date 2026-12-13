package io.github.dengmeiluan.infra.spi;

import org.springframework.data.redis.core.RedisTemplate;

import java.util.concurrent.TimeUnit;

/**
 * Redis 版默认实现：宿主 classpath 有 spring-data-redis 且容器存在 RedisTemplate Bean 时
 * 由自动配置装配（优先级低于宿主自定义 Bean，高于内存实现）。
 *
 * <p>getAndDelete 用 get + delete 两步：ValueOperations.getAndDelete 为
 * Spring Data Redis 2.6+ API，兼容基线 Spring Boot 2.3/2.7 不得调用；
 * 一次性确认 token（TTL 60s）场景下并发重读风险可接受。
 */
public class RedisInfrastructureCache implements InfrastructureCache {

    private final RedisTemplate<String, Object> redisTemplate;

    public RedisInfrastructureCache(RedisTemplate<String, Object> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void set(String key, String value, long ttlSeconds) {
        redisTemplate.opsForValue().set(key, value, ttlSeconds, TimeUnit.SECONDS);
    }

    @Override
    public String get(String key) {
        // 非破坏读：Redis GET 本身不删；TTL 由 SETEX 保证（到期自动消失）
        Object value = redisTemplate.opsForValue().get(key);
        return value instanceof String ? (String) value : null;
    }

    @Override
    public boolean putIfAbsent(String key, String value, long ttlSeconds) {
        Boolean inserted = redisTemplate.opsForValue().setIfAbsent(key, value, ttlSeconds, TimeUnit.SECONDS);
        return Boolean.TRUE.equals(inserted);
    }

    @Override
    public String getAndDelete(String key) {
        Object value = redisTemplate.opsForValue().get(key);
        if (value != null) {
            redisTemplate.delete(key);
        }
        return value instanceof String ? (String) value : null;
    }
}

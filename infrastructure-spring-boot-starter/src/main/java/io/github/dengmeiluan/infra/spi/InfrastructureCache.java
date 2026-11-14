package io.github.dengmeiluan.infra.spi;

/** 短时 KV 缓存适配点（当前唯一用途：导出确认 token，TTL 60s，读即删）。 */
public interface InfrastructureCache {
    void set(String key, String value, long ttlSeconds);
    /** 读即删；不存在或已过期返回 null。 */
    String getAndDelete(String key);
}

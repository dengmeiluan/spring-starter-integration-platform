package io.github.dengmeiluan.infra.core;

/**
 * Read-only O(1) Redis key inspector.
 *
 * <p>Implementations must only ever issue single-key read-only commands
 * (EXISTS/TYPE/TTL). Enumeration commands and value reads are forbidden by
 * the security guard test on the probe surface.</p>
 */
public interface RedisKeyInspector {

    /**
     * Inspects a single key without reading its value.
     *
     * @param host                     redis host
     * @param port                     redis port
     * @param database                 logical database index
     * @param ssl                      whether the connection uses TLS
     * @param username                 optional ACL username (may be null)
     * @param password                 credential (caller owns and clears it)
     * @param key                      key to inspect (must not be null/blank)
     * @param connectTimeoutSeconds    connect timeout cap
     * @param operationTimeoutSeconds  per-command timeout cap
     * @return the inspection outcome, never null
     */
    RedisKeyInspection inspect(
            String host,
            int port,
            int database,
            boolean ssl,
            String username,
            char[] password,
            String key,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds);
}

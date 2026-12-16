package io.github.dengmeiluan.infra.core;

import java.util.Map;

/**
 * Redis INFO-only read-only data plane（2026-09-02 keyspace 回填）。
 *
 * <p>Implementations must fail closed: any connect/auth/protocol failure yields an
 * empty map so the catalog never records speculative values. Only {@code INFO}
 * section reads are issued — enumeration/value commands stay structurally
 * unavailable.</p>
 */
public interface RedisCatalogDataPlane {

    /**
     * Fetches instance-level INFO metadata.
     *
     * @return rows among {@code version}/{@code keyCount}/{@code dbCount}; empty on failure
     */
    Map<String, String> fetchInstanceInfo(
            String host,
            int port,
            boolean ssl,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds);

    /**
     * 2026-09-04 元信息面板：完整 INFO 分节（server/clients/memory/stats/keyspace…），
     * 返回 键=节名（INFO 输出原样小写），值=节内 field→value。仍是「仅 INFO 读」契约；
     * fail-closed：任何失败返回空 map。
     */
    default java.util.Map<String, java.util.Map<String, String>> fetchInfoSections(
            String host,
            int port,
            boolean ssl,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        return java.util.Collections.emptyMap();
    }
}

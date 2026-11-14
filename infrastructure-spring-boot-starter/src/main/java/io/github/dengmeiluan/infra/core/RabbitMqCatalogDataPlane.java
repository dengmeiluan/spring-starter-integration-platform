package io.github.dengmeiluan.infra.core;

import java.util.List;

/**
 * Read-only RabbitMQ management API enumeration (queues/exchanges).
 *
 * <p>Only list-style GET endpoints of the management HTTP API are used. Implementations
 * must fail closed: any non-200 response, timeout, authentication failure or malformed
 * payload yields an empty result so the catalog never records speculative rows.</p>
 */
public interface RabbitMqCatalogDataPlane {

    /**
     * Lists queue names of the virtual host via the management API (read-only).
     *
     * @param managementBaseUri the management HTTP base, e.g. {@code http://host:15672}
     * @param virtualHost the virtual host to scope the query, may be null for the default {@code /}
     * @param username management API user
     * @param password management API password
     * @param timeoutSeconds request timeout
     * @return non-null queue name list, empty on failure
     */
    List<String> listQueues(
            String managementBaseUri,
            String virtualHost,
            String username,
            char[] password,
            int timeoutSeconds);

    /**
     * Lists exchange names of the virtual host via the management API (read-only).
     *
     * @return non-null exchange name list, empty on failure
     */
    List<String> listExchanges(
            String managementBaseUri,
            String virtualHost,
            String username,
            char[] password,
            int timeoutSeconds);
}

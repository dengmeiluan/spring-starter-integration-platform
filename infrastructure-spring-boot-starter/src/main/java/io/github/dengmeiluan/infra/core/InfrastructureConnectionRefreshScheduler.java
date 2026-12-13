package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.web.sse.InfrastructureStatusSseHub;
import io.github.dengmeiluan.infra.web.ws.InfraEventMessage;
import io.github.dengmeiluan.infra.web.ws.InfraEventType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Requirements: EXEC-03, PARSE-11, SNAP-06, SNAP-07, SNAP-08.
 *
 * Hourly refresh keeps the published snapshot the current fact source without
 * manual triggers. The scheduler stays inert unless both the infrastructure
 * feature and the durable snapshot persistence are enabled, skips overlapping
 * runs within one JVM, and never lets a refresh failure escape the scheduled
 * invocation. Only fixed status codes and elapsed milliseconds are logged;
 * query results, locators, endpoints and exception messages never reach the
 * log because they may contain source values.
 */
@Component
public class InfrastructureConnectionRefreshScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureConnectionRefreshScheduler.class);

    private final InfrastructureConnectionService service;
    private final InfrastructureModuleProperties properties;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private InfrastructureStatusSseHub statusSseHub;

    public InfrastructureConnectionRefreshScheduler(
            InfrastructureConnectionService service,
            InfrastructureModuleProperties properties) {
        if (service == null || properties == null) {
            throw new IllegalArgumentException(
                    "Infrastructure connection refresh scheduler dependencies are required");
        }
        properties.getConnectionSnapshot().validate();
        this.service = service;
        this.properties = properties;
    }

    @Autowired(required = false)
    public void setStatusSseHub(InfrastructureStatusSseHub statusSseHub) {
        this.statusSseHub = statusSseHub;
    }

    @Scheduled(
            initialDelayString =
                    "${infrastructure.connection-snapshot.refresh-initial-delay-millis:60000}",
            fixedDelayString =
                    "${infrastructure.connection-snapshot.refresh-fixed-delay-millis:3600000}")
    public void refreshSnapshot() {
        if (!properties.isEnabled() || !properties.getConnectionSnapshot().isEnabled()) {
            return;
        }
        if (!running.compareAndSet(false, true)) {
            log.info("INFRA_SCHEDULED_REFRESH_SKIPPED_OVERLAP");
            return;
        }
        long startedAt = System.currentTimeMillis();
        try {
            // The full unfiltered query refreshes every source so the
            // published snapshot always covers the whole connection center.
            service.refresh(new InfrastructureConnectionQuery());
            long elapsed = System.currentTimeMillis() - startedAt;
            log.info("INFRA_SCHEDULED_REFRESH_COMPLETED elapsedMillis={}", elapsed);
            if (statusSseHub != null) {
                Map<String, Object> data = new LinkedHashMap<String, Object>();
                data.put("trigger", "SCHEDULED_REFRESH");
                data.put("status", "COMPLETED");
                data.put("elapsedMs", Long.valueOf(elapsed));
                data.put("updatedAtEpochMs", Long.valueOf(System.currentTimeMillis()));
                statusSseHub.publish(
                        InfraEventType.INFRA_CONNECTION_UPDATED,
                        new InfraEventMessage(InfraEventType.INFRA_CONNECTION_UPDATED, null, null, data));
            }
        } catch (RuntimeException exception) {
            log.error("INFRA_SCHEDULED_REFRESH_FAILED elapsedMillis={}",
                    System.currentTimeMillis() - startedAt);
        } finally {
            running.set(false);
        }
    }
}

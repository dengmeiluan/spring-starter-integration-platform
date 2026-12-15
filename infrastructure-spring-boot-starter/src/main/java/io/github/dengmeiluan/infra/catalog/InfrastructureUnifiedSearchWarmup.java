package io.github.dengmeiluan.infra.catalog;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

/** Repairs lightweight unified-search partitions after the application becomes ready. */
@Component
public class InfrastructureUnifiedSearchWarmup
        implements ApplicationListener<ApplicationReadyEvent> {

    private static final long STARTUP_DELAY_MILLIS = 2_000L;

    private final InfraUnifiedSearchDocMaintainer maintainer;

    public InfrastructureUnifiedSearchWarmup(InfraUnifiedSearchDocMaintainer maintainer) {
        this.maintainer = maintainer;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        Thread warmup = new Thread(this::warm, "infra-unified-search-warmup");
        warmup.setDaemon(true);
        warmup.start();
    }

    private void warm() {
        try {
            Thread.sleep(STARTUP_DELAY_MILLIS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return;
        }
        maintainer.backfillConfigDocsIfEmptyQuietly();
    }
}

package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Requirements: EXEC-03, PARSE-11, SNAP-06, SNAP-07, SNAP-08.
 *
 * The hourly scheduler keeps the published snapshot fresh without any manual
 * trigger. It must stay inert while the infrastructure feature or the durable
 * snapshot persistence is disabled, must never let a refresh failure escape
 * the scheduled invocation, and must skip overlapping runs within one JVM.
 */
class InfrastructureConnectionRefreshSchedulerTest {

    @Test
    void disabledInfrastructureSkipsRefresh() {
        InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
        InfrastructureModuleProperties properties = schedulerProperties(false, true);

        new InfrastructureConnectionRefreshScheduler(service, properties).refreshSnapshot();

        verify(service, never()).refresh(any(InfrastructureConnectionQuery.class));
    }

    @Test
    void disabledPersistenceSkipsRefresh() {
        InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
        InfrastructureModuleProperties properties = schedulerProperties(true, false);

        new InfrastructureConnectionRefreshScheduler(service, properties).refreshSnapshot();

        verify(service, never()).refresh(any(InfrastructureConnectionQuery.class));
    }

    @Test
    void enabledSchedulerRefreshesTheFullUnfilteredSnapshot() throws Exception {
        InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
        InfrastructureModuleProperties properties = schedulerProperties(true, true);

        new InfrastructureConnectionRefreshScheduler(service, properties).refreshSnapshot();

        ArgumentCaptor<InfrastructureConnectionQuery> captor =
                ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
        verify(service).refresh(captor.capture());
        InfrastructureConnectionQuery query = captor.getValue();
        assertTrue(query.getRegions().isEmpty());
        assertTrue(query.getEnvironments().isEmpty());
        assertTrue(query.getProductTypes().isEmpty());
        assertNull(query.getKeyword());

        Method method = InfrastructureConnectionRefreshScheduler.class
                .getMethod("refreshSnapshot");
        Scheduled scheduled = method.getAnnotation(Scheduled.class);
        assertEquals(
                "${infrastructure.connection-snapshot.refresh-initial-delay-millis:60000}",
                scheduled.initialDelayString());
        assertEquals(
                "${infrastructure.connection-snapshot.refresh-fixed-delay-millis:3600000}",
                scheduled.fixedDelayString());
    }

    @Test
    void refreshFailureIsLoggedAndDoesNotEscapeScheduledInvocation() {
        InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
        doThrow(new RuntimeException("synthetic refresh failure"))
                .when(service).refresh(any(InfrastructureConnectionQuery.class));
        InfrastructureConnectionRefreshScheduler scheduler =
                new InfrastructureConnectionRefreshScheduler(
                        service, schedulerProperties(true, true));

        assertDoesNotThrow(scheduler::refreshSnapshot);

        // The guard is released after a failure so the next tick can retry.
        assertDoesNotThrow(scheduler::refreshSnapshot);
        verify(service, times(2)).refresh(any(InfrastructureConnectionQuery.class));
    }

    @Test
    void overlappingInvocationIsSkippedBySingleNodeGuard() {
        InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
        InfrastructureConnectionRefreshScheduler[] holder =
                new InfrastructureConnectionRefreshScheduler[1];
        doAnswer(invocation -> {
            // A reentrant tick while the first refresh is still running must
            // be skipped instead of starting a second discovery.
            holder[0].refreshSnapshot();
            return null;
        }).when(service).refresh(any(InfrastructureConnectionQuery.class));
        holder[0] = new InfrastructureConnectionRefreshScheduler(
                service, schedulerProperties(true, true));

        holder[0].refreshSnapshot();

        verify(service, times(1)).refresh(any(InfrastructureConnectionQuery.class));
    }

    @Test
    void outOfRangeSchedulingDelaysAreRejected() {
        InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);

        InfrastructureModuleProperties tooShortInitial = schedulerProperties(true, true);
        tooShortInitial.getConnectionSnapshot().setRefreshInitialDelayMillis(9_999L);
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureConnectionRefreshScheduler(service, tooShortInitial));

        InfrastructureModuleProperties tooLongInitial = schedulerProperties(true, true);
        tooLongInitial.getConnectionSnapshot().setRefreshInitialDelayMillis(1_800_001L);
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureConnectionRefreshScheduler(service, tooLongInitial));

        InfrastructureModuleProperties tooShortFixed = schedulerProperties(true, true);
        tooShortFixed.getConnectionSnapshot().setRefreshFixedDelayMillis(299_999L);
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureConnectionRefreshScheduler(service, tooShortFixed));

        InfrastructureModuleProperties tooLongFixed = schedulerProperties(true, true);
        tooLongFixed.getConnectionSnapshot().setRefreshFixedDelayMillis(86_400_001L);
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureConnectionRefreshScheduler(service, tooLongFixed));
    }

    private static InfrastructureModuleProperties schedulerProperties(
            boolean infrastructureEnabled, boolean persistenceEnabled) {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(infrastructureEnabled);
        properties.getConnectionSnapshot().setEnabled(persistenceEnabled);
        return properties;
    }
}

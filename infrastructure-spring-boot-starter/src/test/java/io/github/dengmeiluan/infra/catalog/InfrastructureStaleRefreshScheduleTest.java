package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.vo.InfrastructureStaleRefreshVO;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 周期陈旧刷新（2.0.162）：
 * 默认关；目录总闸关时静默；开启后按配置窗口/上限调用；单轮失败不影响后续节拍。
 */
class InfrastructureStaleRefreshScheduleTest {

    private final InfrastructureModuleProperties properties = mock(InfrastructureModuleProperties.class);
    private final InfrastructureResourceScanScheduler scanScheduler =
            mock(InfrastructureResourceScanScheduler.class);
    private final InfrastructureStaleRefreshSchedule schedule =
            new InfrastructureStaleRefreshSchedule(properties, scanScheduler);

    private InfrastructureModuleProperties.ResourceCatalog catalog(boolean enabled,
                                                                  boolean staleRefresh,
                                                                  int olderThan, int maxSources) {
        InfrastructureModuleProperties.ResourceCatalog catalog =
                new InfrastructureModuleProperties.ResourceCatalog();
        catalog.setEnabled(enabled);
        catalog.setStaleRefreshEnabled(staleRefresh);
        catalog.setStaleRefreshOlderThanSeconds(olderThan);
        catalog.setStaleRefreshMaxSources(maxSources);
        when(properties.getResourceCatalog()).thenReturn(catalog);
        return catalog;
    }

    private static InfrastructureStaleRefreshVO result() {
        return new InfrastructureStaleRefreshVO(1800, Collections.<String>emptyList(), false,
                3, 2, false, 1, 1, 0, 1, 0,
                Collections.<InfrastructureStaleRefreshVO.Row>emptyList());
    }

    @Test
    void disabledByDefaultDoesNotScan() {
        catalog(true, false, 1800, 5);
        schedule.refreshStaleOnSchedule();
        verifyNoInteractions(scanScheduler);
    }

    @Test
    void catalogOffIsSilent() {
        catalog(false, true, 1800, 5);
        schedule.refreshStaleOnSchedule();
        verifyNoInteractions(scanScheduler);
    }

    @Test
    void enabledUsesConfiguredWindowAndCap() {
        catalog(true, true, 900, 7);
        when(scanScheduler.refreshStaleSources(isNull(), eq(900), eq(7), isNull(), eq(false)))
                .thenReturn(result());
        schedule.refreshStaleOnSchedule();
        verify(scanScheduler).refreshStaleSources(isNull(), eq(900), eq(7), isNull(), eq(false));
    }

    @Test
    void oneFailedRoundDoesNotThrow() {
        catalog(true, true, 1800, 5);
        when(scanScheduler.refreshStaleSources(isNull(), eq(1800), eq(5), isNull(), eq(false)))
                .thenThrow(new IllegalStateException("middleware down"));
        assertDoesNotThrow(new org.junit.jupiter.api.function.Executable() {
            @Override
            public void execute() {
                schedule.refreshStaleOnSchedule();
            }
        });
        verify(scanScheduler).refreshStaleSources(isNull(), eq(1800), eq(5), isNull(), eq(false));
        verify(scanScheduler, never()).scanConfiguredSources();
    }
}
package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InfrastructureStaleCatalogRowMaintainerTest {

    private InfrastructureResourceCatalogMapper catalogMapper;
    private InfrastructureLogicalGroupMaintenanceService logicalGroupMaintenance;
    private InfraSearchDocMaintainer searchDocMaintainer;
    private InfrastructureCatalogRuntime runtime;
    private InfrastructureModuleProperties properties;
    private InfrastructureStaleCatalogRowMaintainer maintainer;

    @BeforeEach
    void setUp() {
        catalogMapper = mock(InfrastructureResourceCatalogMapper.class);
        logicalGroupMaintenance = mock(InfrastructureLogicalGroupMaintenanceService.class);
        searchDocMaintainer = mock(InfraSearchDocMaintainer.class);
        runtime = mock(InfrastructureCatalogRuntime.class);
        properties = new InfrastructureModuleProperties();
        properties.getResourceCatalog().setEnabled(true);
        properties.getResourceCatalog().setStaleRowDeactivationDays(14);

        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

        maintainer = new InfrastructureStaleCatalogRowMaintainer(
                catalogMapper, logicalGroupMaintenance, searchDocMaintainer,
                properties, runtime, transactionTemplate);
    }

    @Test
    void skipsWhenStaleDeactivationDisabled() {
        properties.getResourceCatalog().setStaleRowDeactivationDays(0);

        assertEquals(0, maintainer.deactivateStaleRows());

        verifyNoInteractions(catalogMapper, logicalGroupMaintenance, searchDocMaintainer);
    }

    @Test
    void skipsWhenCatalogDisabled() {
        properties.getResourceCatalog().setEnabled(false);

        assertEquals(0, maintainer.deactivateStaleRows());

        verifyNoInteractions(catalogMapper, logicalGroupMaintenance, searchDocMaintainer);
    }

    @Test
    void noOpWhenNothingDeactivated() {
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        when(catalogMapper.deactivateStaleRows(any(), any(), any())).thenReturn(0);

        assertEquals(0, maintainer.deactivateStaleRows());

        verify(catalogMapper).deactivateStaleRows(
                eq(InfrastructureCatalogOrigin.REAL), any(), any());
        verifyNoInteractions(logicalGroupMaintenance, searchDocMaintainer);
    }

    @Test
    void deactivatesThenRebuildsBothProjectionsAtomically() {
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        when(catalogMapper.deactivateStaleRows(any(), any(), any())).thenReturn(3867);

        long deactivated = maintainer.deactivateStaleRows();

        assertEquals(3867, deactivated);
        verify(logicalGroupMaintenance).rebuildAll(InfrastructureCatalogOrigin.REAL);
        verify(searchDocMaintainer).rebuildProjection(InfrastructureCatalogOrigin.REAL);
    }

    @Test
    void scheduledEntrySwallowsFailuresSoTheSchedulerKeepsFiring() {
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        when(catalogMapper.deactivateStaleRows(any(), any(), any()))
                .thenThrow(new IllegalStateException("db down"));

        assertDoesNotThrow(() -> maintainer.scheduledDeactivation());

        verify(catalogMapper).deactivateStaleRows(any(), any(), any());
    }

    @Test
    void staleBeforeIsNowMinusConfiguredDays() {
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        when(catalogMapper.deactivateStaleRows(any(), any(), any())).thenReturn(1);

        maintainer.deactivateStaleRows();

        org.mockito.ArgumentCaptor<LocalDateTime> staleBefore =
                org.mockito.ArgumentCaptor.forClass(LocalDateTime.class);
        verify(catalogMapper).deactivateStaleRows(
                eq(InfrastructureCatalogOrigin.REAL), staleBefore.capture(), any());
        LocalDateTime expectedFloor = LocalDateTime.now().minusDays(14).minusMinutes(5);
        LocalDateTime expectedCeiling = LocalDateTime.now().minusDays(14).plusMinutes(5);
        org.junit.jupiter.api.Assertions.assertTrue(
                staleBefore.getValue().isAfter(expectedFloor)
                        && staleBefore.getValue().isBefore(expectedCeiling),
                "staleBefore should be now-14d, got " + staleBefore.getValue());
    }
}

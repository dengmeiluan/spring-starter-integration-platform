package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceStructureSnapshotMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructureSnapshotRetentionServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-07T00:00:00Z");

    private InfrastructureConnectionSnapshotMapper connectionSnapshotMapper;
    private InfrastructureResourceStructureSnapshotMapper structureSnapshotMapper;
    private InfrastructureModuleProperties infrastructureProperties;
    private InfrastructureSnapshotRetentionService service;

    @BeforeEach
    void setUp() {
        connectionSnapshotMapper = mock(InfrastructureConnectionSnapshotMapper.class);
        structureSnapshotMapper = mock(InfrastructureResourceStructureSnapshotMapper.class);
        infrastructureProperties = new InfrastructureModuleProperties();
        service = new InfrastructureSnapshotRetentionService(
                connectionSnapshotMapper, structureSnapshotMapper, infrastructureProperties);
    }

    @Test
    void constructorRequiresMappersAndSnapshotConfiguration() {
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureSnapshotRetentionService(
                        null, structureSnapshotMapper, infrastructureProperties));
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureSnapshotRetentionService(
                        connectionSnapshotMapper, null, infrastructureProperties));
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureSnapshotRetentionService(
                        connectionSnapshotMapper, structureSnapshotMapper, null));
    }

    @Test
    void constructorValidatesSnapshotRetentionConfiguration() {
        infrastructureProperties.getSnapshots().setKeepLatestSnapshots(0);

        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureSnapshotRetentionService(
                        connectionSnapshotMapper, structureSnapshotMapper,
                        infrastructureProperties));
    }

    @Test
    void keepsEveryRecordWhenNoSnapshotExceedsTheRetentionWindow() {
        when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                .thenReturn(Collections.emptyList());
        when(structureSnapshotMapper.selectObsoleteStructureIds(2, 500))
                .thenReturn(Collections.emptyList());

        service.cleanup(NOW);

        verify(connectionSnapshotMapper).selectExpiredSnapshotIds(50);
        verify(connectionSnapshotMapper, never()).deleteRecordsBySnapshotIds(any());
        verify(structureSnapshotMapper).selectObsoleteStructureIds(2, 500);
        verify(structureSnapshotMapper, never()).deleteStructureByIds(any());
    }

    @Test
    void deletesOnlyRecordsBeyondTheLatestKeptSnapshots() {
        when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                .thenReturn(Arrays.asList(11L, 12L));
        when(structureSnapshotMapper.selectObsoleteStructureIds(2, 500))
                .thenReturn(Collections.emptyList());

        service.cleanup(NOW);

        verify(connectionSnapshotMapper).deleteRecordsBySnapshotIds(Arrays.asList(11L, 12L));
    }

    @Test
    void splitsOversizedRecordDeletionIntoConfiguredBatches() {
        infrastructureProperties.getSnapshots().setCleanupBatchSize(2);
        InfrastructureSnapshotRetentionService batched = new InfrastructureSnapshotRetentionService(
                connectionSnapshotMapper, structureSnapshotMapper, infrastructureProperties);
        when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                .thenReturn(Arrays.asList(11L, 12L, 13L, 14L, 15L));
        when(structureSnapshotMapper.selectObsoleteStructureIds(2, 2))
                .thenReturn(Collections.emptyList());

        batched.cleanup(NOW);

        verify(connectionSnapshotMapper).deleteRecordsBySnapshotIds(Arrays.asList(11L, 12L));
        verify(connectionSnapshotMapper).deleteRecordsBySnapshotIds(Arrays.asList(13L, 14L));
        verify(connectionSnapshotMapper).deleteRecordsBySnapshotIds(
                Collections.singletonList(15L));
        verify(connectionSnapshotMapper, times(3)).deleteRecordsBySnapshotIds(any());
    }

    @Test
    void deletesObsoleteStructureVersionsUntilNoneRemain() {
        infrastructureProperties.getSnapshots().setCleanupBatchSize(3);
        InfrastructureSnapshotRetentionService batched = new InfrastructureSnapshotRetentionService(
                connectionSnapshotMapper, structureSnapshotMapper, infrastructureProperties);
        when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                .thenReturn(Collections.emptyList());
        when(structureSnapshotMapper.selectObsoleteStructureIds(2, 3))
                .thenReturn(Arrays.asList(1L, 2L, 3L))
                .thenReturn(Arrays.asList(4L, 5L));

        batched.cleanup(NOW);

        verify(structureSnapshotMapper, times(2)).selectObsoleteStructureIds(2, 3);
        verify(structureSnapshotMapper).deleteStructureByIds(Arrays.asList(1L, 2L, 3L));
        verify(structureSnapshotMapper).deleteStructureByIds(Arrays.asList(4L, 5L));
        verify(structureSnapshotMapper, times(2)).deleteStructureByIds(any());
    }

    @Test
    void failedRecordBatchNeverInterruptsTheRemainingBatches() {
        infrastructureProperties.getSnapshots().setCleanupBatchSize(2);
        InfrastructureSnapshotRetentionService batched = new InfrastructureSnapshotRetentionService(
                connectionSnapshotMapper, structureSnapshotMapper, infrastructureProperties);
        when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                .thenReturn(Arrays.asList(11L, 12L, 13L));
        when(structureSnapshotMapper.selectObsoleteStructureIds(2, 2))
                .thenReturn(Collections.emptyList());
        doThrow(new RuntimeException("synthetic database failure"))
                .when(connectionSnapshotMapper)
                .deleteRecordsBySnapshotIds(Arrays.asList(11L, 12L));

        assertDoesNotThrow(() -> batched.cleanup(NOW));

        verify(connectionSnapshotMapper).deleteRecordsBySnapshotIds(
                Collections.singletonList(13L));
    }

    @Test
    void snapshotSelectionFailureStillCleansStructureSnapshots() {
        when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                .thenThrow(new RuntimeException("synthetic database failure"));
        when(structureSnapshotMapper.selectObsoleteStructureIds(2, 500))
                .thenReturn(Collections.singletonList(9L));

        assertDoesNotThrow(() -> service.cleanup(NOW));

        verify(connectionSnapshotMapper, never()).deleteRecordsBySnapshotIds(any());
        verify(structureSnapshotMapper).deleteStructureByIds(Collections.singletonList(9L));
    }

    @Test
    void structureDeleteFailureStopsTheStructureLoopWithoutThrowing() {
        when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                .thenReturn(Collections.emptyList());
        when(structureSnapshotMapper.selectObsoleteStructureIds(2, 500))
                .thenReturn(Arrays.asList(1L, 2L));
        doThrow(new RuntimeException("synthetic database failure"))
                .when(structureSnapshotMapper).deleteStructureByIds(any());

        assertDoesNotThrow(() -> service.cleanup(NOW));

        verify(structureSnapshotMapper, times(1)).selectObsoleteStructureIds(2, 500);
    }

    @Test
    void nullRunInstantSkipsTheWholeCleanup() {
        service.cleanup(null);

        verify(connectionSnapshotMapper, never()).selectExpiredSnapshotIds(anyInt());
        verify(structureSnapshotMapper, never())
                .selectObsoleteStructureIds(anyInt(), anyInt());
    }

    @Test
    void snapshotRetentionConfigurationRejectsOutOfRangeValues() {
        InfrastructureModuleProperties.Snapshots snapshots = new InfrastructureModuleProperties.Snapshots();
        assertDoesNotThrow(snapshots::validate);

        snapshots.setKeepLatestSnapshots(0);
        assertThrows(IllegalArgumentException.class, snapshots::validate);
        snapshots.setKeepLatestSnapshots(1001);
        assertThrows(IllegalArgumentException.class, snapshots::validate);
        snapshots.setKeepLatestSnapshots(50);

        snapshots.setKeepStructureVersions(0);
        assertThrows(IllegalArgumentException.class, snapshots::validate);
        snapshots.setKeepStructureVersions(11);
        assertThrows(IllegalArgumentException.class, snapshots::validate);
        snapshots.setKeepStructureVersions(2);

        snapshots.setCleanupBatchSize(0);
        assertThrows(IllegalArgumentException.class, snapshots::validate);
        snapshots.setCleanupBatchSize(5001);
        assertThrows(IllegalArgumentException.class, snapshots::validate);
        snapshots.setCleanupBatchSize(500);
        assertDoesNotThrow(snapshots::validate);
    }

    @Test
    void cleanupToleratesNullMapperResults() {
        when(connectionSnapshotMapper.selectExpiredSnapshotIds(50)).thenReturn(null);
        when(structureSnapshotMapper.selectObsoleteStructureIds(2, 500)).thenReturn(null);

        assertDoesNotThrow(() -> service.cleanup(NOW));

        verify(connectionSnapshotMapper, never()).deleteRecordsBySnapshotIds(any());
        verify(structureSnapshotMapper, never()).deleteStructureByIds(any());
    }

    @Test
    void everyRecordDeletionBatchRespectsTheConfiguredSize() {
        infrastructureProperties.getSnapshots().setCleanupBatchSize(2);
        InfrastructureSnapshotRetentionService batched = new InfrastructureSnapshotRetentionService(
                connectionSnapshotMapper, structureSnapshotMapper, infrastructureProperties);
        List<Long> ids = Arrays.asList(1L, 2L, 3L, 4L, 5L, 6L, 7L);
        when(connectionSnapshotMapper.selectExpiredSnapshotIds(50)).thenReturn(ids);
        when(structureSnapshotMapper.selectObsoleteStructureIds(2, 2))
                .thenReturn(Collections.emptyList());

        batched.cleanup(NOW);

        org.mockito.ArgumentCaptor<List<Long>> captor =
                org.mockito.ArgumentCaptor.forClass(List.class);
        verify(connectionSnapshotMapper, times(4)).deleteRecordsBySnapshotIds(captor.capture());
        for (List<Long> batch : captor.getAllValues()) {
            org.junit.jupiter.api.Assertions.assertTrue(batch.size() <= 2);
        }
    }
}

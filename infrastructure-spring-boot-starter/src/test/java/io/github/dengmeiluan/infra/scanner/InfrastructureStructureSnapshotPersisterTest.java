package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceStructureSnapshot;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceStructureSnapshotMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructureStructureSnapshotPersisterTest {

    private static InfrastructureSource source(String environment) {
        return InfrastructureSource.builder()
                .sourceKey("source-key")
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment(environment)
                .regionId("cn-shanghai")
                .productType(InfrastructureProductType.MYSQL)
                .registrationAlias("alias")
                .instanceId("instance-a")
                .instanceName("Instance A")
                .build();
    }

    private static DatabaseTableStructureFingerprint fingerprint() {
        return DatabaseTableStructureFingerprint.create()
                .column(1, "id", "bigint", null, 19, 0, false, false, true)
                .indexColumn("PRIMARY", true, true, 1, "id", null);
    }

    @Test
    void flushPersistsCollectedSnapshotsWithSerializedJsonAndOrigin() {
        InfrastructureResourceStructureSnapshotMapper mapper = mock(
                InfrastructureResourceStructureSnapshotMapper.class);
        List<InfrastructureResourceStructureSnapshot> captured = new ArrayList<>();
        when(mapper.upsertBatch(anyList())).thenAnswer(invocation -> {
            captured.addAll(invocation.getArgument(0));
            return captured.size();
        });
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.E2E);
        InfrastructureStructureSnapshotPersister persister =
                new InfrastructureStructureSnapshotPersister(runtime, mapper, new ObjectMapper());

        persister.collect(source("uat"), "key-1", fingerprint(), Instant.parse("2026-08-03T10:00:00Z"));
        persister.flush();

        verify(mapper).upsertBatch(captured);
        assertEquals(1, captured.size());
        InfrastructureResourceStructureSnapshot row = captured.get(0);
        assertEquals("E2E", row.getCatalogOrigin());
        assertEquals("key-1", row.getResourceKey());
        assertEquals("uat", row.getEnvironment());
        assertEquals(Integer.valueOf(1), row.getSchemaVersion());
        assertTrue(row.getColumnsJson().contains("\"name\":\"id\""));
        assertTrue(row.getIndexesJson().contains("\"name\":\"PRIMARY\""));
        // captured_at 用 UTC 时间转 LocalDateTime（10:00Z -> 当天）
        assertTrue(row.getCapturedAt() != null);
        // 指纹摘要已落库，供归并使用
        assertTrue(row.getStructureFingerprint().matches("[0-9a-f]{64}"));
    }

    @Test
    void collectFlushesIncrementallyAtThreshold() {
        // 2.0.7 内存防护回归锁：大库（3.6 万表级）深扫若「攒完再 flush」会把全量结构
        // 堆在内存——稳定窗口下百余源齐扫实测 1G 堆 GC 死亡螺旋（应用无响应）。
        // 达 FLUSH_THRESHOLD 即增量刷盘；结束时 flush() 只余尾量。
        InfrastructureResourceStructureSnapshotMapper mapper = mock(
                InfrastructureResourceStructureSnapshotMapper.class);
        List<InfrastructureResourceStructureSnapshot> captured = new ArrayList<>();
        when(mapper.upsertBatch(anyList())).thenAnswer(invocation -> {
            captured.addAll(invocation.getArgument(0));
            return captured.size();
        });
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.E2E);
        InfrastructureStructureSnapshotPersister persister =
                new InfrastructureStructureSnapshotPersister(runtime, mapper, new ObjectMapper());

        int total = InfrastructureStructureSnapshotPersister.FLUSH_THRESHOLD + 37;
        for (int i = 0; i < total; i++) {
            persister.collect(source("uat"), "key-" + i, fingerprint(),
                    Instant.parse("2026-08-03T10:00:00Z"));
        }
        // 阈值触发的一次增量刷盘
        verify(mapper, times(1)).upsertBatch(anyList());
        assertEquals(InfrastructureStructureSnapshotPersister.FLUSH_THRESHOLD, captured.size());

        persister.flush();
        // 尾量 37 在结束 flush 落库
        verify(mapper, times(2)).upsertBatch(anyList());
        assertEquals(total, captured.size());
    }

    @Test
    void flushRetriesOnceOnTransientConnectionFailure() {
        // 2.0.6 连接韧性回归锁：结构快照 upsert 幂等（ON CONFLICT）——共享 PG 杀长连接
        // 打断深扫的结构落库（2026-08-21 实测 390/400 深扫中断源于此，曾被误标
        // READONLY_VERIFICATION_FAILED，而源库凭据实测可用）——一次重试即恢复；
        // 二次失败照常冒泡（不掩盖真实故障）。
        InfrastructureResourceStructureSnapshotMapper mapper = mock(
                InfrastructureResourceStructureSnapshotMapper.class);
        when(mapper.upsertBatch(anyList()))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException(
                        "An I/O error occurred while sending to the backend."))
                .thenReturn(1);
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.E2E);
        InfrastructureStructureSnapshotPersister persister =
                new InfrastructureStructureSnapshotPersister(runtime, mapper, new ObjectMapper());

        persister.collect(source("uat"), "key-1", fingerprint(),
                Instant.parse("2026-08-03T10:00:00Z"));
        persister.flush();

        verify(mapper, times(2)).upsertBatch(anyList());
    }

    @Test
    void flushWithNoCollectedDataDoesNothing() {
        InfrastructureResourceStructureSnapshotMapper mapper = mock(
                InfrastructureResourceStructureSnapshotMapper.class);
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.E2E);
        InfrastructureStructureSnapshotPersister persister =
                new InfrastructureStructureSnapshotPersister(runtime, mapper, new ObjectMapper());

        persister.flush();

        verify(mapper, never()).upsertBatch(anyList());
    }

    @Test
    void collectSkipsNullFingerprintOrResourceKey() {
        InfrastructureResourceStructureSnapshotMapper mapper = mock(
                InfrastructureResourceStructureSnapshotMapper.class);
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        InfrastructureStructureSnapshotPersister persister =
                new InfrastructureStructureSnapshotPersister(runtime, mapper, new ObjectMapper());

        persister.collect(source("qa"), "key-1", null, Instant.now());
        persister.collect(source("qa"), "", fingerprint(), Instant.now());
        persister.flush();

        verify(mapper, never()).upsertBatch(anyList());
    }
}

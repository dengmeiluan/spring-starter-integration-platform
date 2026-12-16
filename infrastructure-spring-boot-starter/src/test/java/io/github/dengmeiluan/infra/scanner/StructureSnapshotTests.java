package io.github.dengmeiluan.infra.scanner;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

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
import org.junit.jupiter.api.BeforeEach;

/**
 * StructureSnapshotTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureStructureSnapshotPersisterTest
 * @see StructureSnapshotJsonCodecTest
 */
@Suite
@SelectClasses({StructureSnapshotTests.InfrastructureStructureSnapshotPersisterTest.class, StructureSnapshotTests.StructureSnapshotJsonCodecTest.class})
public final class StructureSnapshotTests {
    private StructureSnapshotTests() {
    }

    // ──── InfrastructureStructureSnapshotPersisterTest ────

    static class InfrastructureStructureSnapshotPersisterTest {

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
        void flushSplitsBatchAndRetriesWhenStatementTimesOut() {
            // 2026-11-18 线上回归锁：生产每天 2,159 次 statement timeout，其中最多的一类就是
            // 这条结构快照批量 upsert（254 次/日）。SQLState 57014 在 Spring 里映射为
            // QueryTimeoutException，此前只 catch 连接级故障 → 一条语句超时就让整轮扫描中断，
            // 投影表长期不完整、页面数据陈旧。现在应「对半拆批重试」，把能写的行写进去。
            InfrastructureResourceStructureSnapshotMapper mapper = mock(
                    InfrastructureResourceStructureSnapshotMapper.class);
            List<Integer> batchSizes = new ArrayList<>();
            java.util.concurrent.atomic.AtomicBoolean firstAttempt =
                    new java.util.concurrent.atomic.AtomicBoolean(true);
            when(mapper.upsertBatch(anyList())).thenAnswer(invocation -> {
                List<InfrastructureResourceStructureSnapshot> rows = invocation.getArgument(0);
                if (firstAttempt.getAndSet(false)) {
                    throw new org.springframework.dao.QueryTimeoutException("statement timeout");
                }
                batchSizes.add(rows.size());
                return rows.size();
            });
            InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
            when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.E2E);
            InfrastructureStructureSnapshotPersister persister =
                    new InfrastructureStructureSnapshotPersister(runtime, mapper, new ObjectMapper());

            persister.collect(source("uat"), "key-1", fingerprint(), Instant.parse("2026-08-03T10:00:00Z"));
            persister.collect(source("uat"), "key-2", fingerprint(), Instant.parse("2026-08-03T10:00:00Z"));
            persister.flush();

            // 首次超时后应拆成 1+1 两次写入——既不整批丢弃，也不让异常冒泡中断整轮扫描
            assertEquals(2, batchSizes.size(), "超时后应拆批重试，写入次数应为 2");
            assertEquals(1, batchSizes.get(0));
            assertEquals(1, batchSizes.get(1));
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


    // ──── StructureSnapshotJsonCodecTest ────

    static class StructureSnapshotJsonCodecTest {

        private StructureSnapshotJsonCodec codec;

        @BeforeEach
        void setUp() {
            codec = new StructureSnapshotJsonCodec(new ObjectMapper());
        }

        @Test
        void serializesColumnsInPositionOrderWithAllFields() {
            DatabaseStructureMetadataView view = DatabaseTableStructureFingerprint.create()
                    .column(1, "id", "bigint", null, 19, 0, false, false, true)
                    .column(2, "amount", "decimal", null, 18, 4, true, false, false)
                    .asView();

            String json = codec.serializeColumns(view);
            assertTrue(json.startsWith("["));
            assertTrue(json.contains("\"name\":\"id\""));
            assertTrue(json.contains("\"type\":\"bigint\""));
            assertTrue(json.contains("\"precision\":19"));
            assertTrue(json.contains("\"scale\":0"));
            assertTrue(json.contains("\"nullable\":false"));
            assertTrue(json.contains("\"autoIncrement\":true"));
            assertTrue(json.contains("\"amount\""));
            assertTrue(json.contains("\"nullable\":true"));
            // position 升序：id(position1) 在 amount(position2) 前
            assertTrue(json.indexOf("\"id\"") < json.indexOf("\"amount\""));
        }

        @Test
        void serializesIndexesWithColumnsAndPrefixLength() {
            DatabaseStructureMetadataView view = DatabaseTableStructureFingerprint.create()
                    .indexColumn("PRIMARY", true, true, 1, "id", null)
                    .indexColumn("idx_amount", false, false, 1, "amount", 16)
                    .asView();

            String json = codec.serializeIndexes(view);
            assertTrue(json.contains("\"name\":\"PRIMARY\""));
            assertTrue(json.contains("\"primary\":true"));
            assertTrue(json.contains("\"unique\":true"));
            assertTrue(json.contains("\"name\":\"idx_amount\""));
            assertTrue(json.contains("\"primary\":false"));
            assertTrue(json.contains("\"prefixLength\":16"));
            assertTrue(json.contains("\"identity\":\"id\""));
            assertTrue(json.contains("\"identity\":\"amount\""));
        }

        @Test
        void emptyViewSerializesToEmptyJsonArrays() {
            DatabaseStructureMetadataView view = DatabaseTableStructureFingerprint.create().asView();
            assertEquals("[]", codec.serializeColumns(view));
            assertEquals("[]", codec.serializeIndexes(view));
        }
    }

}

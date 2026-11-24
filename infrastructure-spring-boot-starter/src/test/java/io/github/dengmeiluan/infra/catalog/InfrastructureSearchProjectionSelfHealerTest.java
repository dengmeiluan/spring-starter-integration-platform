package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 2026-11-24「资源检索报错」自愈判据（线上实测 PG XX000 存储损坏）：
 * 只认存储层特征（XX000/58P01/58P02、could not open file、previous segment、
 * assertion left == right、invalid page/index），连接抖动/语句超时/权限错误一律不触发；
 * 健康探针零动作；E2E origin 零动作；同一实例冷却窗口内不重复重建。
 */
class InfrastructureSearchProjectionSelfHealerTest {

    private static SQLException sql(String message, String state) {
        return new SQLException(message, state);
    }

    @Test
    void storageCorruptionSignaturesAreRecognized() {
        assertTrue(InfrastructureSearchProjectionSelfHealer.isStorageCorruption(
                sql("assertion `left == right` failed\n left: 984\n right: 1430", "XX000")));
        assertTrue(InfrastructureSearchProjectionSelfHealer.isStorageCorruption(
                sql("could not open file \"/43183161-1/data/base/17574/265646514.1\""
                        + " (target block 4227073965): previous segment is only 211847", "XX000")));
        assertTrue(InfrastructureSearchProjectionSelfHealer.isStorageCorruption(
                new DataAccessResourceFailureException("### Error querying database.",
                        sql("invalid page in block 12 of relation base/17574/265646514", "XX000"))));
        assertTrue(InfrastructureSearchProjectionSelfHealer.isStorageCorruption(
                sql("index \"idx_search\" contains unexpected zero page at block 42", "XX002")));
        assertTrue(InfrastructureSearchProjectionSelfHealer.isStorageCorruption(
                sql("could not open file \"base/1/2.3\"", "58P01")));
    }

    @Test
    void transientFailuresDoNotTriggerSelfHeal() {
        assertFalse(InfrastructureSearchProjectionSelfHealer.isStorageCorruption(
                sql("canceling statement due to statement timeout", "57014")));
        assertFalse(InfrastructureSearchProjectionSelfHealer.isStorageCorruption(
                new java.net.SocketException("Connection reset")));
        assertFalse(InfrastructureSearchProjectionSelfHealer.isStorageCorruption(
                new IllegalStateException("whitelist rejected identifier")));
        assertFalse(InfrastructureSearchProjectionSelfHealer.isStorageCorruption(null));
    }

    @Test
    void healthyProbeDoesNothing() {
        InfrastructureResourceSearchDocMapper mapper =
                mock(InfrastructureResourceSearchDocMapper.class);
        InfraSearchDocMaintainer maintainer = mock(InfraSearchDocMaintainer.class);
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        when(mapper.selectPage(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(java.util.Collections.emptyList());
        when(mapper.count(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any())).thenReturn(7L);
        InfrastructureSearchProjectionSelfHealer healer =
                new InfrastructureSearchProjectionSelfHealer(mapper, maintainer, runtime,
                        System::currentTimeMillis);

        assertFalse(healer.probeAndHeal("test"));
        verify(mapper, never()).truncateProjection();
        verify(maintainer, never()).rebuildProjection(
                org.mockito.ArgumentMatchers.any());

        // 线上 23502 教训：哨兵必须填齐全部 NOT NULL 列，否则写探针永远走不到 BM25 索引。
        org.mockito.ArgumentCaptor<java.util.List<io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc>> captor =
                org.mockito.ArgumentCaptor.forClass(java.util.List.class);
        verify(mapper, atLeastOnce()).upsertBatch(captor.capture());
        io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc sentinel =
                captor.getValue().get(0);
        assertTrue(sentinel.getPhysicalShardCount() != null && sentinel.getPhysicalShardCount() == 0,
                "physical_shard_count 必须显式给 0（NOT NULL 列）");
        assertTrue(sentinel.getMemberCount() != null && sentinel.getInstanceCount() != null
                && sentinel.getStructureStatus() != null && sentinel.getEnvironments() != null
                && Boolean.TRUE.equals(sentinel.getActive()));
    }

    @Test
    void probeUsesRetrievalShapedReadsNotJustOriginCount() {
        // 2026-11-24 线上实测教训：初版只跑 countByOrigin（另一条索引仍绿）→ 自愈永不触发。
        // 探针必须打到检索同形态的 selectPage/count。
        InfrastructureResourceSearchDocMapper mapper =
                mock(InfrastructureResourceSearchDocMapper.class);
        InfraSearchDocMaintainer maintainer = mock(InfraSearchDocMaintainer.class);
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        when(mapper.selectPage(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenThrow(new DataAccessResourceFailureException("### Error querying database.",
                        sql("could not open file \"base/17574/265646514.1\": previous segment"
                                + " is only 211847", "XX000")));
        InfrastructureSearchProjectionSelfHealer healer =
                new InfrastructureSearchProjectionSelfHealer(mapper, maintainer, runtime,
                        System::currentTimeMillis);

        assertTrue(healer.probeAndHeal("test"));
        // 至少一次而不是恰好一次：REINDEX 成功后还有一次自愈后复核读（reprobeReadWrite），
        // 本夹具让 selectPage 恒抛损坏，复核必然再读一次——断言「用的是检索形态读」即可。
        verify(mapper, atLeastOnce()).selectPage(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(mapper).truncateProjection();
        verify(maintainer).rebuildProjection(InfrastructureCatalogOrigin.REAL);
        // 探针不得再依赖「另一条索引」的 countByOrigin（线上它仍返回 → 自愈永不触发）。
        verify(mapper, never()).countByOrigin(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void corruptProjectionIsTruncatedAndRebuiltOncePerCooldown() {
        InfrastructureResourceSearchDocMapper mapper =
                mock(InfrastructureResourceSearchDocMapper.class);
        InfraSearchDocMaintainer maintainer = mock(InfraSearchDocMaintainer.class);
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        org.mockito.Mockito.doThrow(
                new DataAccessResourceFailureException("### Error querying database.",
                        sql("could not open file \"base/17574/265646514.1\": previous segment"
                                + " is only 211847", "XX000")))
                .when(mapper).selectPage(org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyInt(),
                        org.mockito.ArgumentMatchers.anyInt(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());
        AtomicLong clock = new AtomicLong(1_000_000L);
        InfrastructureSearchProjectionSelfHealer healer =
                new InfrastructureSearchProjectionSelfHealer(mapper, maintainer, runtime,
                        clock::get);

        assertTrue(healer.probeAndHeal("test-1"));
        verify(mapper, times(1)).truncateProjection();
        verify(maintainer, times(1)).rebuildProjection(InfrastructureCatalogOrigin.REAL);

        // 冷却窗口内：仍报损坏也不重复 TRUNCATE（防抖动循环）。
        clock.addAndGet(60_000L);
        assertFalse(healer.probeAndHeal("test-2"));
        verify(mapper, times(1)).truncateProjection();

        // 超过冷却：再坏再修（doThrow 重打桩——when(...) 会先真实调用已配置抛错的 mock）。
        clock.addAndGet(InfrastructureSearchProjectionSelfHealer.HEAL_COOLDOWN_MILLIS + 1);
        org.mockito.Mockito.doThrow(
                new DataAccessResourceFailureException("### Error querying database.",
                        sql("assertion `left == right` failed", "XX000")))
                .when(mapper).selectPage(org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyInt(),
                        org.mockito.ArgumentMatchers.anyInt(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());
        assertTrue(healer.probeAndHeal("test-3"));
        verify(mapper, times(2)).truncateProjection();
        verify(maintainer, times(2)).rebuildProjection(InfrastructureCatalogOrigin.REAL);
    }

    @Test
    void connectionFailureNeverRebuilds() {
        InfrastructureResourceSearchDocMapper mapper =
                mock(InfrastructureResourceSearchDocMapper.class);
        InfraSearchDocMaintainer maintainer = mock(InfraSearchDocMaintainer.class);
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        org.mockito.Mockito.doThrow(
                new DataAccessResourceFailureException("I/O error while sending",
                        new java.net.SocketException("broken pipe")))
                .when(mapper).selectPage(org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyInt(),
                        org.mockito.ArgumentMatchers.anyInt(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());
        InfrastructureSearchProjectionSelfHealer healer =
                new InfrastructureSearchProjectionSelfHealer(mapper, maintainer, runtime,
                        System::currentTimeMillis);

        assertFalse(healer.probeAndHeal("test"));
        verify(mapper, never()).truncateProjection();
        verify(maintainer, never()).rebuildProjection(
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void propertyFieldIsDeclaredOnResourceCatalog() throws Exception {
        // 2026-11-24 线上实测负控：@ConditionalOnProperty 读的键若未在属性类声明，
        // 绑定不到值 → 条件恒 false → 自愈 bean 永不注册（表现是零日志、检索继续 500）。
        java.lang.reflect.Field field = io.github.dengmeiluan.infra.config
                .InfrastructureModuleProperties.ResourceCatalog.class
                .getDeclaredField("selfHealSearchProjection");
        assertEquals(boolean.class, field.getType());
        // 键名必须与 @ConditionalOnProperty 的字面量同源（kebab-case 属性名）。
        String source = new String(
                java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(
                        "src/main/java/io/github/dengmeiluan/infra/catalog/"
                                + "InfrastructureSearchProjectionSelfHealer.java")),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(source.contains("name = \"self-heal-search-projection\""));
        assertTrue(source.contains("prefix = \"infrastructure.resource-catalog\""));
    }

    @Test
    void writeProbeCatchesCorruptionThatReadsMiss() {
        // 2026-11-24 线上实测：读全绿、写(upsert)才报 assertion——只读探针会永远漏判。
        InfrastructureResourceSearchDocMapper mapper =
                mock(InfrastructureResourceSearchDocMapper.class);
        InfraSearchDocMaintainer maintainer = mock(InfraSearchDocMaintainer.class);
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        when(mapper.selectPage(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(java.util.Collections.emptyList());
        when(mapper.count(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any())).thenReturn(0L);
        org.mockito.Mockito.doThrow(
                new DataAccessResourceFailureException("### Error updating database.",
                        sql("assertion `left == right` failed", "XX000")))
                .when(mapper).upsertBatch(org.mockito.ArgumentMatchers.anyList());
        InfrastructureSearchProjectionSelfHealer healer =
                new InfrastructureSearchProjectionSelfHealer(mapper, maintainer, runtime,
                        System::currentTimeMillis);

        assertTrue(healer.probeAndHeal("test"),
                "写探针必须能发现只读看不见的损坏");
        verify(mapper).truncateProjection();
        verify(maintainer).rebuildProjection(InfrastructureCatalogOrigin.REAL);
    }

    @Test
    void writeProbeCleansUpSentinelAndIsNotCorruptionWhenHealthy() {
        InfrastructureResourceSearchDocMapper mapper =
                mock(InfrastructureResourceSearchDocMapper.class);
        InfraSearchDocMaintainer maintainer = mock(InfraSearchDocMaintainer.class);
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        when(mapper.selectPage(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(java.util.Collections.emptyList());
        when(mapper.count(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any())).thenReturn(0L);
        InfrastructureSearchProjectionSelfHealer healer =
                new InfrastructureSearchProjectionSelfHealer(mapper, maintainer, runtime,
                        System::currentTimeMillis);

        assertFalse(healer.probeAndHeal("test"));
        // 哨兵必须被删掉（不得在投影表里留痕）
        verify(mapper).deleteByIdentities(InfrastructureCatalogOrigin.REAL,
                java.util.Collections.singletonList(
                        InfrastructureSearchProjectionSelfHealer.PROBE_IDENTITY));
        verify(mapper, never()).truncateProjection();
    }

    @Test
    void nonRealOriginIsNeverTouched() {
        InfrastructureResourceSearchDocMapper mapper =
                mock(InfrastructureResourceSearchDocMapper.class);
        InfraSearchDocMaintainer maintainer = mock(InfraSearchDocMaintainer.class);
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.E2E);
        InfrastructureSearchProjectionSelfHealer healer =
                new InfrastructureSearchProjectionSelfHealer(mapper, maintainer, runtime,
                        System::currentTimeMillis);

        assertFalse(healer.probeAndHeal("test"));
        verify(mapper, never()).selectPage(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }
}

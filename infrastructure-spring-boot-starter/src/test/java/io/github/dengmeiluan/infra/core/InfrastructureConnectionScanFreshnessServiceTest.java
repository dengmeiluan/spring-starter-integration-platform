package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionScanFreshnessProjection;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 连接元数据新鲜度读侧（2.0.158）。
 *
 * <p>钉住三件事：无权/缺代际不查库；状态行缺失 = 从未扫描（不是刚扫过）；
 * 查询失败降级为空 map（= 不知道）而不是让清册 500。</p>
 */
class InfrastructureConnectionScanFreshnessServiceTest {

    private final InfrastructureConnectionSnapshotMapper mapper =
            mock(InfrastructureConnectionSnapshotMapper.class);
    private final InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);

    private InfrastructureConnectionScanFreshnessService service() {
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        return new InfrastructureConnectionScanFreshnessService(mapper, runtime);
    }

    private static InfrastructureConnectionScanFreshnessProjection projection(
            String connectionId, InfrastructureScanStatus status,
            LocalDateTime attempt, LocalDateTime success, LocalDateTime nextAttempt,
            Long durationMillis, Integer failures, String errorCode, Long signatureMillis) {
        InfrastructureConnectionScanFreshnessProjection row =
                new InfrastructureConnectionScanFreshnessProjection();
        row.setConnectionId(connectionId);
        row.setScanStatus(status);
        row.setLastAttemptAt(attempt);
        row.setLastSuccessAt(success);
        row.setNextAttemptAfter(nextAttempt);
        row.setDurationMillis(durationMillis);
        row.setConsecutiveFailures(failures);
        row.setErrorCode(errorCode);
        row.setStructureSignatureMillis(signatureMillis);
        return row;
    }

    @Test
    void withoutPermissionDoesNotTouchTheDatabase() {
        Map<String, Map<String, Object>> result = service().freshnessByConnectionId(
                "snap-1", Arrays.asList("c1"), false);
        assertNull(result, "无权 = 不知道");
        verify(mapper, never()).selectScanFreshnessByConnectionIds(anyString(), anyString(), any());
    }

    @Test
    void blankSnapshotVersionIsUnknownNotFresh() {
        Map<String, Map<String, Object>> result = service().freshnessByConnectionId(
                "  ", Arrays.asList("c1"), true);
        assertNull(result, "缺代际 = 不知道");
        verify(mapper, never()).selectScanFreshnessByConnectionIds(anyString(), anyString(), any());
    }

    @Test
    void mapsStatusAgesAndNextAttempt() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(mapper.selectScanFreshnessByConnectionIds(anyString(), anyString(), any()))
                .thenReturn(Collections.singletonList(projection("c1", InfrastructureScanStatus.SUCCESS,
                        now.minusSeconds(180), now.minusSeconds(120), now.plusSeconds(60),
                        Long.valueOf(5000L), Integer.valueOf(0), null,
                        Long.valueOf(System.currentTimeMillis() - 300_000L))));

        Map<String, Map<String, Object>> result = service().freshnessByConnectionId(
                "snap-1", Arrays.asList("c1"), true);

        Map<String, Object> row = result.get("c1");
        assertEquals("SUCCESS", row.get("scanStatus"));
        long age = ((Long) row.get("scanAgeSeconds")).longValue();
        assertTrue(age >= 119 && age <= 122, "年龄按 lastSuccessAt 算，实际=" + age);
        long retry = ((Long) row.get("retryDueInSeconds")).longValue();
        assertTrue(retry > 0 && retry <= 60, "下次重试应为未来 60s 内，实际=" + retry);
        long structureAge = ((Long) row.get("structureAgeSeconds")).longValue();
        assertTrue(structureAge >= 299, "结构枚举年龄应 ≥299s，实际=" + structureAge);
    }

    @Test
    void neverSucceededFallsBackToAttemptAgeAndNullSuccess() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(mapper.selectScanFreshnessByConnectionIds(anyString(), anyString(), any()))
                .thenReturn(Collections.singletonList(projection("c2", InfrastructureScanStatus.FAILED,
                        now.minusSeconds(600), null, null,
                        Long.valueOf(200L), Integer.valueOf(3), "SOURCE_UNREACHABLE", null)));

        Map<String, Object> row = service().freshnessByConnectionId(
                "snap-1", Arrays.asList("c2"), true).get("c2");

        assertNull(row.get("lastSuccessAt"), "从未成功必须如实为 null");
        assertTrue(((Long) row.get("scanAgeSeconds")).longValue() >= 599);
        assertEquals(Integer.valueOf(3), row.get("consecutiveFailures"));
        assertEquals("SOURCE_UNREACHABLE", row.get("errorCode"));
        assertNull(row.get("structureInspectedAt"));
        assertNull(row.get("structureAgeSeconds"));
    }

    /**
     * 2.0.169：PARTIAL 的年龄按最近尝试算——否则长期 PARTIAL 源会显示成几个月前，
     * 即便它刚刚被尝试过（生产 mysql_sell_conn / polar_coze_conn 实测）。
     */
    @Test
    void partialUsesLastAttemptNotStaleSuccess() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(mapper.selectScanFreshnessByConnectionIds(anyString(), anyString(), any()))
                .thenReturn(Collections.singletonList(projection("c3", InfrastructureScanStatus.PARTIAL,
                        now.minusSeconds(90), now.minusSeconds(7_900_000L), null,
                        Long.valueOf(800L), Integer.valueOf(5), "SOURCE_UNREACHABLE", null)));

        Map<String, Object> row = service().freshnessByConnectionId(
                "snap-1", Arrays.asList("c3"), true).get("c3");

        long age = ((Long) row.get("scanAgeSeconds")).longValue();
        assertTrue(age >= 89 && age <= 92, "PARTIAL 年龄应按最近尝试（90s），实际=" + age);
        assertEquals("PARTIAL", row.get("scanStatus"));
    }

    @Test
    void mapperFailureDegradesToUnknown() {
        when(mapper.selectScanFreshnessByConnectionIds(anyString(), anyString(), any()))
                .thenThrow(new IllegalStateException("db down"));
        Map<String, Map<String, Object>> result = service().freshnessByConnectionId(
                "snap-1", Arrays.asList("c1"), true);
        assertNull(result, "查询失败 = 不知道，不上抛");
    }

    @Test
    void sanitizesBlankIdsAndReturnsAbsentForUnscanned() {
        when(mapper.selectScanFreshnessByConnectionIds(anyString(), anyString(), any()))
                .thenReturn(Collections.<InfrastructureConnectionScanFreshnessProjection>emptyList());
        Map<String, Map<String, Object>> result = service().freshnessByConnectionId(
                "snap-1", Arrays.asList("c1", " ", null), true);
        assertTrue(result.isEmpty(), "无状态行 = 缺席（调用侧标 neverScanned）");
        verify(mapper).selectScanFreshnessByConnectionIds(
                eq("REAL"), eq("snap-1"), eq(Collections.singletonList("c1")));
    }
}
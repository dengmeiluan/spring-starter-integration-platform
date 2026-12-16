package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionScanFreshnessProjection;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 连接元数据<strong>新鲜度</strong>的读侧（2026-11-25，census 第二层）。
 *
 * <p>用户口径：「每个可达的连接，都要能拿到最新最全的元数据，同时尽量少给中间件压力」。
 * 新鲜度是这两件事的交汇点——先能看见「哪条连接的元数据旧了」，才谈得上按需只刷旧的，
 * 而不是无脑全量重扫。数据来自 {@code infra_resource_scan_state}（扫描器每轮写的那张表），
 * <b>本类只读目录、不触达任何中间件</b>：看新鲜度这件事本身不产生数据面压力。</p>
 *
 * <p>语义纪律（与 census 三态同判例）：
 * <ul>
 *   <li>没有扫描状态行 = <b>NEVER_SCANNED</b>，不是「刚扫过」；</li>
 *   <li>{@code lastSuccessAt} 为空 = 从未成功，年龄按 {@code lastAttemptAt} 算并标注；</li>
 *   <li>查询失败降级为空 map（= 不知道），绝不上抛——清册不该因为新鲜度查询挂掉。</li>
 * </ul>
 *
 * <p>权限：扫描状态属于资源发现面，调用方必须已持 {@code infra:resource-locator:view}
 * （MCP 侧由调用方显式判过传 {@code allowed}，与计数的三参重载同判例）。</p>
 */
@Service
public class InfrastructureConnectionScanFreshnessService {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureConnectionScanFreshnessService.class);

    private final InfrastructureConnectionSnapshotMapper mapper;
    private final InfrastructureCatalogRuntime runtime;

    public InfrastructureConnectionScanFreshnessService(
            InfrastructureConnectionSnapshotMapper mapper,
            InfrastructureCatalogRuntime runtime) {
        if (mapper == null) {
            throw new IllegalArgumentException("Snapshot mapper is required");
        }
        if (runtime == null) {
            throw new IllegalArgumentException("Catalog runtime is required");
        }
        this.mapper = mapper;
        this.runtime = runtime;
    }

    /**
     * @return connectionId → 新鲜度事实（status/lastAttemptAt/lastSuccessAt/scanAgeSeconds/
     *         nextAttemptAfter/retryDueInSeconds/durationMillis/consecutiveFailures/errorCode/
     *         structureInspectedAt/structureAgeSeconds）。<b>缺席 = 查询成功但没有状态行
     *         = 从未扫描</b>；<b>null = 查询不可用/失败 = 不知道</b>——两者绝不能混：
     *         把查询失败折成「空 map」，调用侧会把整页都标成 neverScanned。
     */
    public Map<String, Map<String, Object>> freshnessByConnectionId(
            String snapshotVersion, Collection<String> connectionIds, boolean allowed) {
        if (!allowed || snapshotVersion == null || snapshotVersion.trim().isEmpty()) {
            return null;
        }
        List<String> ids = sanitize(connectionIds);
        if (ids.isEmpty()) {
            return Collections.emptyMap();
        }
        List<InfrastructureConnectionScanFreshnessProjection> rows;
        try {
            rows = mapper.selectScanFreshnessByConnectionIds(
                    runtime.origin().name(), snapshotVersion, ids);
        } catch (RuntimeException failure) {
            // 降级判例同计数/关联反查：清册主干不因一个附属事实 500。
            log.warn("连接扫描新鲜度读取失败，已降级为不显示扫码状态 snapshotVersion={} size={}",
                    snapshotVersion, ids.size(), failure);
            return null;
        }
        if (rows == null) {
            return Collections.emptyMap();
        }
        Instant now = Instant.now();
        Map<String, Map<String, Object>> result = new LinkedHashMap<String, Map<String, Object>>();
        for (InfrastructureConnectionScanFreshnessProjection row : rows) {
            if (row == null || row.getConnectionId() == null) {
                continue;
            }
            Instant lastAttemptAt = toInstant(row.getLastAttemptAt());
            Instant lastSuccessAt = toInstant(row.getLastSuccessAt());
            /*
             * 2.0.169：PARTIAL 的「新鲜度参照点」必须是**最近尝试**，不是 last_success_at。
             * 写入侧只在 SUCCESS 更新 last_success_at；一个长期 PARTIAL（权限受限/部分不可达）的源
             * 每次都在尝试、数据部分刷新，但 last_success_at 可能停在几个月前——按它算年龄会把
             * 「刚刚尝试过」显示成「92 天前」（生产实测 mysql_sell_conn / polar_coze_conn）。
             * FAILED 不走这条：失败尝试不代表数据刷新，仍按上次成功（或首次尝试）算。
             */
            Instant reference = row.getScanStatus() == InfrastructureScanStatus.PARTIAL
                    && lastAttemptAt != null
                    ? lastAttemptAt
                    : (lastSuccessAt != null ? lastSuccessAt : lastAttemptAt);
            Long scanAgeSeconds = reference == null
                    ? null : Long.valueOf(Math.max(0L, Duration.between(reference, now).getSeconds()));
            Instant nextAttemptAfter = toInstant(row.getNextAttemptAfter());
            Long retryDueInSeconds = nextAttemptAfter == null
                    ? null : Long.valueOf(Duration.between(now, nextAttemptAfter).getSeconds());
            Instant structureInspectedAt = row.getStructureSignatureMillis() == null
                    ? null : Instant.ofEpochMilli(row.getStructureSignatureMillis().longValue());
            Long structureAgeSeconds = structureInspectedAt == null
                    ? null : Long.valueOf(Math.max(0L,
                            Duration.between(structureInspectedAt, now).getSeconds()));

            Map<String, Object> freshness = new LinkedHashMap<String, Object>();
            freshness.put("scanStatus", row.getScanStatus() == null
                    ? null : row.getScanStatus().name());
            freshness.put("lastAttemptAt", lastAttemptAt);
            freshness.put("lastSuccessAt", lastSuccessAt);
            freshness.put("scanAgeSeconds", scanAgeSeconds);
            freshness.put("nextAttemptAfter", nextAttemptAfter);
            freshness.put("retryDueInSeconds", retryDueInSeconds);
            freshness.put("durationMillis", row.getDurationMillis());
            freshness.put("consecutiveFailures", row.getConsecutiveFailures());
            freshness.put("errorCode", row.getErrorCode());
            freshness.put("structureInspectedAt", structureInspectedAt);
            freshness.put("structureAgeSeconds", structureAgeSeconds);
            result.put(row.getConnectionId(), freshness);
        }
        return result;
    }

    /**
     * 扫描状态表的 TIMESTAMP 列存的是 <b>UTC wall-clock</b>
     * （写入侧 {@code InfrastructureResourceCatalogServiceImpl#toLocalDateTime} 用
     * {@link ZoneOffset#UTC} 转换），读取必须同口径换算。用系统时区会整体偏移服务器时区
     * （本宿主实测 +8h：刚刷完仍显示 8 小时前），年龄与 fresh 判定全部失真。
     */
    private static Instant toInstant(LocalDateTime time) {
        return time == null ? null : time.atZone(ZoneOffset.UTC).toInstant();
    }

    /** 剔除 null / 空白并保序去重（同计数服务的清洗判例）。 */
    private static List<String> sanitize(Collection<String> connectionIds) {
        LinkedHashSet<String> unique = new LinkedHashSet<String>();
        if (connectionIds != null) {
            for (String id : connectionIds) {
                if (id != null && !id.trim().isEmpty()) {
                    unique.add(id);
                }
            }
        }
        return new ArrayList<String>(unique);
    }
}
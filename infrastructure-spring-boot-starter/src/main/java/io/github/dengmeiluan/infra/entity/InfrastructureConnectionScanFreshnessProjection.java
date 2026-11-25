package io.github.dengmeiluan.infra.entity;

import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 连接元数据<strong>新鲜度</strong>投影行（2026-11-25，census 第二层）。
 *
 * <p>回答清册此前答不了的问题：「这条连接的元数据是什么时候扫的、还新不新、
 * 下次什么时候重试」。数据源是 {@code infra_resource_scan_state}——
 * 扫描器每轮写的那张表，<b>读它不触达任何中间件</b>，因此对生产零压力。</p>
 *
 * <p>为什么按 {@code connection_source_key} 而不是 {@code locator_connection_id} join：
 * 前者是 V14 计数物化表的同域键，快照记录行必有；{@code locator_connection_id} 可空
 * （老状态行由 upsert 的 COALESCE 保留），拿它做 join 键会静默漏行。</p>
 *
 * <p>显式 resultMap（Task 3 C1 判例：未开 {@code mapUnderscoreToCamelCase}，
 * snake_case 列会静默落 null）。</p>
 */
@Data
public class InfrastructureConnectionScanFreshnessProjection {
    private String connectionId;
    private InfrastructureScanStatus scanStatus;
    private LocalDateTime lastAttemptAt;
    private LocalDateTime lastSuccessAt;
    private LocalDateTime nextAttemptAfter;
    private Long durationMillis;
    private Integer consecutiveFailures;
    private String errorCode;
    /** 结构签名时刻（epoch millis，UTC）：列/索引/DDL 最近一次真重枚举的时间。 */
    private Long structureSignatureMillis;
}
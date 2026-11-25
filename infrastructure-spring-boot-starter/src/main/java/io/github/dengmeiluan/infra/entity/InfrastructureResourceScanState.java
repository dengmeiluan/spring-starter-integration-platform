package io.github.dengmeiluan.infra.entity;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import lombok.Data;
import lombok.ToString;

import java.time.LocalDateTime;

@Data
public class InfrastructureResourceScanState {

    private Long id;
    private InfrastructureCatalogOrigin catalogOrigin;
    private String sourceKey;
    @ToString.Exclude
    private String locatorConnectionId;
    @ToString.Exclude
    private String locatorSourceKey;
    @ToString.Exclude
    private String locatorConfigFormat;
    @ToString.Exclude
    private String locatorCategory;
    private InfrastructureScanStatus status;
    private InfrastructureCatalogErrorCode errorCode;
    private String errorSummary;
    private LocalDateTime lastAttemptAt;
    private LocalDateTime lastSuccessAt;
    private Long durationMillis;
    private Integer resourceCount;
    /** T14 连续失败次数（指数退避依据；成功复位 0）。 */
    private Integer consecutiveFailures;
    /** T14 退避期：早于此时间不调度（null=未退避）。 */
    private LocalDateTime nextAttemptAfter;
    /** GC 治理（2026-09-14）：最近一次全量深扫的结构签名 sha256（重启恢复用，null=未采集）。 */
    private String structureSignature;
    /** 结构签名对应的全量扫描完成时刻（epoch millis，UTC；null=未采集）。 */
    private Long structureSignatureMillis;

    /** 2.0.180：最近一次 reconcile 的资源内容摘要（SHA-256）；相同则跳过整批重写。 */
    private String reconcileDigest;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

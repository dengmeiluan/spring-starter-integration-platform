package io.github.dengmeiluan.infra.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * infra_connection_search_doc 行：连接检索投影（V5，一行=一条最新连接事实）。
 * 由 InfrastructureConnectionSnapshotStoreImpl 在快照 publish 状态翻转事务内整行重写
 * （清旧投影 + 全量 upsert，与发布原子）；列口径与 V5 存量初始化逐字一致（规格 D2）。
 * catalogOrigin 为 String 而非枚举：连接快照体系无 origin 概念，恒 'DEFAULT' 字面量
 * （资源投影用 InfrastructureCatalogOrigin，连接侧与 V5 初始化字面量对齐）。
 * 派生投影无行级增量，故不设 create_time、仅保留 update_time——V5 有意偏离事实表惯例。
 */
@Data
public class InfrastructureConnectionSearchDoc {
    private Long id;
    /** 恒 'DEFAULT'（连接投影 uk 第二列连接体系的 origin 占位）。 */
    private String catalogOrigin;
    private String connectionId;
    private String snapshotVersion;
    /** connection_id + 实例/命名空间/分组/dataId/地域坐标空格拼接（口径锁：V5 concat_ws + connection_id 前缀）。 */
    private String searchText;
    /** 精确匹配键=connection_id（V5 初始化 r.connection_id）。 */
    private String nameExact;
    /** V5 初始化取 r.connection_id（payload displayName 可空，NOT NULL 列不可依赖）。 */
    private String displayName;
    /**
     * 命名空间（V21，2026-11-25）：lower(coalesce(namespace_id, namespace_name))。
     * 存在理由只有一个——per-key 命名空间作用域必须能下推到分页 SQL；此前该维度
     * 在投影里缺席，作用域被 list 静默旁路（生产实测 329 全量照返）。
     */
    private String namespace;
    private String environment;
    private String providerType;
    private String productType;
    private String category;
    private String parseStatus;
    /** 安全验证列：取快照记录表列（含 carryOver 继承值），非 record_json。 */
    private String connectivityStatus;
    /** 自 record_json ->> 'permissionProofStatus' 提升。 */
    private String credentialStatus;
    /** 自 record_json ->> 'architectureType' 提升。 */
    private String architecture;
    private LocalDateTime lastVerifiedAt;
    private Long latencyMs;
    /** JSONB 以字符串载体：写入由 XML #{detailJson}::jsonb 转型（Task 7 真库验证点）。 */
    private String detailJson;
    /**
     * 健康派生列（V15）：自 infra_connection_snapshot_record 的同名列<b>原样搬运</b>，
     * 不在投影侧重算——重算等于第二个健康口径，两个口径必然漂移。
     * record_json（= detail_json）里没有健康数据，所以这四列不能省。
     */
    private String healthState;
    private String healthReasonCode;
    private String healthReasonText;
    private String healthNextAction;
    /** Plan2-C0：以下六列自 record_json 提升（V16），让 scopeSummary 聚合可下推 SQL——
     *  谓词镜像纪律与端到端一致性见 InfrastructureConnectionScopeSummaryPushdownTest。 */
    private Boolean stale;
    private String accessMode;
    private String permissionProofStatus;
    private String allowedActionsCsv;
    private Boolean hasCopyable;
    private Boolean hasRevealable;
    private LocalDateTime updateTime;
}

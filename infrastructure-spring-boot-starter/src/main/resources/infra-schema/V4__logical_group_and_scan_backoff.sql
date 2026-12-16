-- ============================================================================
-- V4__logical_group_and_scan_backoff.sql
-- ① infra_resource_logical_group：逻辑资源组汇总表（一组一行），归组/派生状态在
--    reconcile 入库时算好，检索侧全量加载进内存投影，替代每次搜索的全表扫+GROUP BY。
-- ② infra_resource_scan_state 增 consecutive_failures/next_attempt_after：失败来源
--    指数退避（调度器跳过未到期来源）。
-- 幂等设计：CREATE TABLE IF NOT EXISTS；增列用存储过程判存（MySQL 8.0 无
-- ADD COLUMN IF NOT EXISTS），与 V2/V3 同一幂等惯例。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_resource_logical_group (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    catalog_origin VARCHAR(16) NOT NULL COMMENT '目录来源标识（REAL/E2E）',
    logical_identity CHAR(64) NOT NULL COMMENT '逻辑身份键（= catalog.logical_identity）',
    resource_name VARCHAR(512) NOT NULL COMMENT '代表物理资源名（组内 min）',
    logical_resource_name VARCHAR(512) NULL COMMENT '逻辑资源名（组内 min，可空）',
    product_type VARCHAR(64) NOT NULL COMMENT '产品类型',
    resource_type VARCHAR(64) NOT NULL COMMENT '资源类型',
    provider_type VARCHAR(32) NOT NULL COMMENT '提供商类型',
    environments VARCHAR(128) NOT NULL DEFAULT '' COMMENT '组内环境集合（dev/qa/uat/prod 固定序去重 CSV）',
    member_count INT NOT NULL DEFAULT 0 COMMENT '活跃物理成员数',
    instance_count INT NOT NULL DEFAULT 0 COMMENT '涉及实例数（distinct instance_id）',
    database_count INT NOT NULL DEFAULT 0 COMMENT '涉及库/命名空间数（distinct parent_path）',
    structure_status VARCHAR(32) NOT NULL DEFAULT 'NOT_APPLICABLE'
        COMMENT '派生结构状态（NOT_APPLICABLE/UNFINGERPRINTED/STRUCTURE_DRIFT/CONSISTENT）',
    shard_pattern VARCHAR(32) NULL COMMENT '聚合分片模式（组内 min）',
    physical_shard_count INT NOT NULL DEFAULT 0 COMMENT '分片成员数（shard_pattern 非空计数）',
    parent_path_sample VARCHAR(1024) NULL COMMENT '代表父路径（组内 min）',
    first_seen_at DATETIME NULL COMMENT '组内最早发现',
    last_seen_at DATETIME NULL COMMENT '组内最近发现',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_infra_logical_group_origin_identity (catalog_origin, logical_identity),
    KEY idx_infra_logical_group_load (catalog_origin, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='Infrastructure logical resource group rollup (memory-search snapshot source)';

-- 退避列：8.0.18 实测不支持 ADD COLUMN IF NOT EXISTS；starter runner 按行尾分号切语句
-- （不支持多行存储过程），故过程压为单行——行中分号不触发切分，行尾分号收尾一条。
DROP PROCEDURE IF EXISTS infra_v4_add_column;
CREATE PROCEDURE infra_v4_add_column() BEGIN IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'infra_resource_scan_state' AND COLUMN_NAME = 'consecutive_failures') THEN ALTER TABLE infra_resource_scan_state ADD COLUMN consecutive_failures INT NOT NULL DEFAULT 0 COMMENT '连续失败次数（退避依据）', ADD COLUMN next_attempt_after DATETIME NULL COMMENT '退避期：早于此时间不调度'; END IF; END;
CALL infra_v4_add_column();
DROP PROCEDURE infra_v4_add_column;

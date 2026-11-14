-- ============================================================================
-- V6__facet_value.sql （MySQL 8.0）
-- 与 PG 侧 infra-schema-pg/V9__facet_value.sql 语义同批：facet 值域物化表，
-- 支撑命令面板「敲值不敲 key」——用户直接敲「生产」或「prod」即可反查出
-- environment=prod，不必先知道维度名。完整动机与生命周期见 PG 文件头。
-- 幂等：CREATE TABLE IF NOT EXISTS（本文件只建新表，无需 information_schema 列判存，
--   也不含存储过程 / DO 块，故无「行尾分号切分器」相关风险）。
-- 列名说明：value / count 在 MySQL 8.0 为非保留关键字（保留的是 VALUES 而非 VALUE），
--   可直接作列名，双方言 Mapper 静态 SQL 因此可共用。
--
-- 双方言差异（非静默降级）：
--   1) 前缀检索索引：PG 侧需显式 varchar_pattern_ops 操作符类才能让 LIKE 'x%'
--      走索引；MySQL 的 B-Tree 索引原生支持前缀 LIKE，无对应语法，直接建普通索引。
--      检索结果一致。
--   2) update_time 自动刷新：本侧写 ON UPDATE CURRENT_TIMESTAMP(3)，PG 无列级等价
--      语法。本表只做整表 DELETE + INSERT、从不 UPDATE 单行，差异不可观测。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_facet_value (
    id BIGINT NOT NULL AUTO_INCREMENT,
    snapshot_version VARCHAR(80) NOT NULL,
    dimension VARCHAR(32) NOT NULL COMMENT '筛选维度，与 InfrastructureFacetValueRebuilder.DIMENSIONS 一一对应',
    value VARCHAR(256) NOT NULL COMMENT '维度原值，如 prod',
    label VARCHAR(256) NOT NULL COMMENT '中文显示名；无标签表的自由值回落原值',
    count BIGINT NOT NULL DEFAULT 0 COMMENT '该快照下命中该值的连接数，供候选项计数与占比横条',
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_infra_facet_value (snapshot_version, dimension, value),
    KEY idx_infra_facet_value_label (snapshot_version, label),
    KEY idx_infra_facet_value_value (snapshot_version, value)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
  COMMENT = 'facet 值域物化（命令面板敲值不敲 key 的底座；随快照轮转整表重算）';

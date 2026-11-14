-- ============================================================================
-- V9__facet_value.sql （PostgreSQL / PolarDB pg_search 方言）
-- facet 值域物化表：dimension × value → 中文 label + 计数。
-- 动机：命令面板「敲值不敲 key」需要用中文（如「生产」）或原值（prod）直接反查
--   出维度与值，用户不必先知道「环境」这个维度名。若每次都对 12 个维度做
--   COUNT(DISTINCT) 扫全表，达不到 80ms 的交互预算，故把值域物化下来。
-- label 为中文显示名，是中文输入能命中的前提；无标签表的自由值（namespace/
--   group/productType 等）回落原值——回落 NULL 会让 suggest 出现空白候选项。
-- 生命周期：随快照轮转整表重算（DELETE + 批量 INSERT，单快照量级百行内），
--   与快照 publish 状态翻转同事务——否则命令面板会在窗口期内搜到旧快照的候选值。
-- 幂等：CREATE TABLE IF NOT EXISTS + CREATE INDEX IF NOT EXISTS；
--   唯一键保证同快照内 dimension × value 不重复。
-- 列名说明：value / count 在 PG 与 MySQL 8.0 均为「非保留关键字」，可作列名不加引号
--   （MySQL 保留的是 VALUES 而非 VALUE）。为双方言 Mapper 静态 SQL 可共用，不加引号。
-- 对应 MySQL 侧 infra-schema/V6__facet_value.sql。
--
-- 双方言差异（非静默降级）：
--   1) 前缀检索索引：PG 侧显式指定 varchar_pattern_ops 操作符类，否则在非 C
--      collation 下 LIKE 'x%' 用不上索引；MySQL 的 B-Tree 索引原生支持前缀 LIKE，
--      无对应语法。检索结果一致，仅索引声明不同。
--   2) update_time 自动刷新：MySQL 侧写了 ON UPDATE CURRENT_TIMESTAMP(3)，PG 无此
--      列级语法（需触发器）。本表只做整表 DELETE + INSERT、从不 UPDATE 单行，
--      故该差异在本表的生命周期内不可观测，不额外引入触发器。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_facet_value (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    snapshot_version VARCHAR(80) NOT NULL,
    dimension VARCHAR(32) NOT NULL,
    value VARCHAR(256) NOT NULL,
    label VARCHAR(256) NOT NULL,
    count BIGINT NOT NULL DEFAULT 0,
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_facet_value UNIQUE (snapshot_version, dimension, value)
);
COMMENT ON TABLE infra_facet_value IS 'facet 值域物化（命令面板敲值不敲 key 的底座；随快照轮转整表重算）';
COMMENT ON COLUMN infra_facet_value.dimension IS '筛选维度，与 InfrastructureFacetValueRebuilder.DIMENSIONS 一一对应';
COMMENT ON COLUMN infra_facet_value.value IS '维度原值，如 prod';
COMMENT ON COLUMN infra_facet_value.label IS '中文显示名；无标签表的自由值回落原值';
COMMENT ON COLUMN infra_facet_value.count IS '该快照下命中该值的连接数，供候选项计数与占比横条';

-- suggest 的主查询路径：按 label / value 前缀匹配。两列都建索引，
-- 因为用户既可能敲中文（生产）也可能敲原值（prod）。
CREATE INDEX IF NOT EXISTS idx_infra_facet_value_label
    ON infra_facet_value (snapshot_version, label varchar_pattern_ops);
CREATE INDEX IF NOT EXISTS idx_infra_facet_value_value
    ON infra_facet_value (snapshot_version, value varchar_pattern_ops);

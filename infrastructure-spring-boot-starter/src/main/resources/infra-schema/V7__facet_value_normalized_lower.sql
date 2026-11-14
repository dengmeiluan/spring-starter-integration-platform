-- ============================================================================
-- V7__facet_value_normalized_lower.sql （MySQL 8.0）
-- 与 PG 侧 infra-schema-pg/V10__facet_value_normalized_lower.sql 语义同批：
-- 给 infra_facet_value 加 label_lower / value_lower 两个大小写规范化列 + 索引。
-- 完整动机、方案取舍（为何不用 LOWER() 包裹、为何不用 citext）见 PG 文件头。
--
-- 简述：suggest 的 LIKE 检索的大小写敏感性取决于宿主库 collation（本侧默认
-- utf8mb4 的 _ci 排序规则不敏感，PG 默认敏感），而本模块是被多宿主依赖的
-- starter。把小写化落成显式数据，行为就不再随部署环境漂移。**本侧原本是
-- 「碰巧正确」的那一侧**——加列后本侧行为不变，改的是「为什么正确」：
-- 从依赖 collation 变为依赖数据，因此宿主换成 _bin / _cs 排序规则也不会退化。
--
-- 列名、列宽、可空性与 PG 侧逐字一致。
-- 幂等：MySQL 8.0 无 ADD COLUMN IF NOT EXISTS（V4/V5 已实证），沿用 V4 的
--   information_schema 判存惯例，逐列 / 逐索引判存后再 ALTER。
-- 切分约束：InfrastructureSchemaScriptRunner 按「行尾分号」切语句，不支持
--   DELIMITER（那是 mysql 客户端指令，JDBC 不识别），故存储过程压为单行——
--   行中分号不触发切分，行尾分号收尾一条。与 V4 / V5 同一写法。
-- 一次性回填：见 PG 文件头。放在过程之外单独一条 UPDATE，带 IS NULL 判存，
--   重复执行无副作用。
--
-- 与 PG 侧唯一的非等价：PG 索引需显式 varchar_pattern_ops 操作符类才能让
--   LIKE 'x%' 走索引，本侧 B-Tree 原生支持前缀 LIKE，无对应语法。检索结果一致。
-- ============================================================================

DROP PROCEDURE IF EXISTS infra_v7_facet_value_lower;
CREATE PROCEDURE infra_v7_facet_value_lower() BEGIN IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'infra_facet_value' AND COLUMN_NAME = 'label_lower') THEN ALTER TABLE infra_facet_value ADD COLUMN label_lower VARCHAR(256) NULL COMMENT 'label 的小写规范化形式（写入侧 toLowerCase(Locale.ROOT) 落库）；suggest 只比这一列，使检索的大小写语义不再取决于宿主 collation'; END IF; IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'infra_facet_value' AND COLUMN_NAME = 'value_lower') THEN ALTER TABLE infra_facet_value ADD COLUMN value_lower VARCHAR(256) NULL COMMENT 'value 的小写规范化形式，用途同 label_lower'; END IF; IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'infra_facet_value' AND INDEX_NAME = 'idx_infra_facet_value_label_lower') THEN ALTER TABLE infra_facet_value ADD INDEX idx_infra_facet_value_label_lower (snapshot_version, label_lower); END IF; IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'infra_facet_value' AND INDEX_NAME = 'idx_infra_facet_value_value_lower') THEN ALTER TABLE infra_facet_value ADD INDEX idx_infra_facet_value_value_lower (snapshot_version, value_lower); END IF; END;
CALL infra_v7_facet_value_lower();
DROP PROCEDURE infra_v7_facet_value_lower;

UPDATE infra_facet_value SET label_lower = LOWER(label), value_lower = LOWER(value) WHERE label_lower IS NULL OR value_lower IS NULL;

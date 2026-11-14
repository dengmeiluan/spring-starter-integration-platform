-- ============================================================================
-- V10__facet_value_normalized_lower.sql （PostgreSQL / PolarDB pg_search 方言）
-- facet 值域的大小写规范化列：label_lower / value_lower。
--
-- 动机不是「修 PG」，而是「让行为不再取决于宿主」。suggest 的检索是
--   label LIKE CONCAT(?, '%') OR value LIKE CONCAT(?, '%')
-- 而 LIKE 的大小写敏感性由宿主库的 collation 决定：MySQL 默认
-- utf8mb4_0900_ai_ci 不敏感（敲 PROD 命中 prod），PG 默认 collation 敏感
-- （敲 PROD 命中不了 prod）。本模块是被多个宿主应用依赖的 starter，宿主用
-- 什么 collation 我们控制不了——靠它决定用户体验，等于同一份代码在两个宿主
-- 上表现不同，是最难排查的一类问题。且 Java 侧 InfrastructureSuggestService
-- .rankAndTrim 的精确档判定早已是 toLowerCase 后比对，两侧口径本就不一致。
-- 故把「小写化」这一步从数据库 collation 手里拿回来，落成显式的数据。
--
-- 为什么加列而不是 LOWER(label) LIKE LOWER(?)：函数包裹会让既有 B-Tree 索引
--   失效，要保住索引就得建函数索引，而函数索引在两个方言的语法与操作符类
--   写法不同——那是又造一处分歧，与本迁移的目的相反。
-- 为什么不用 PG 的 citext：引入扩展依赖（部分托管实例不允许 CREATE EXTENSION），
--   且 MySQL 侧无对应物，分歧照旧。
--
-- 可空性：两列 NULL 允许。存量表可能已有行，NOT NULL 无默认值会直接让 ALTER
--   失败。写入侧（InfrastructureFacetValueRebuildService）对每行都填值，
--   稳态下不会出现 NULL。
-- 一次性回填：本表每次快照发布整表 DELETE+INSERT，长期不需要回填。但迁移落地
--   与「下一次快照发布」之间存在一个窗口，窗口内存量行两列全为 NULL，suggest
--   将一条也搜不到——那是把「大写搜不到」放大成「什么都搜不到」，失效放大方向
--   错了。故补一条一次性 UPDATE（本表百行量级，一次性 LOWER() 无索引顾虑），
--   并用 IS NULL 判存保证重复执行无副作用。
--   注：回填用的是数据库 LOWER()，与 Java 侧 toLowerCase(Locale.ROOT) 在极少数
--   语言特例字符上可能不逐字一致；这些行在下一次快照发布时会被整表替换成
--   Java 口径，故该差异存活期不超过一个快照周期。
-- 对应 MySQL 侧 infra-schema/V7__facet_value_normalized_lower.sql。
--
-- 双方言差异（非静默降级）：仅索引声明——PG 侧显式 varchar_pattern_ops 操作符类，
--   否则非 C collation 下 LIKE 'x%' 用不上索引；MySQL 的 B-Tree 原生支持前缀
--   LIKE，无对应语法。检索结果一致。与 V9/V6 的既有差异同源。
-- 幂等：ADD COLUMN IF NOT EXISTS + CREATE INDEX IF NOT EXISTS + 回填带 IS NULL 判存。
-- ============================================================================

ALTER TABLE infra_facet_value
    ADD COLUMN IF NOT EXISTS label_lower VARCHAR(256) NULL;
ALTER TABLE infra_facet_value
    ADD COLUMN IF NOT EXISTS value_lower VARCHAR(256) NULL;

COMMENT ON COLUMN infra_facet_value.label_lower IS 'label 的小写规范化形式（写入侧 toLowerCase(Locale.ROOT) 落库）；suggest 只比这一列，使检索的大小写语义不再取决于宿主 collation';
COMMENT ON COLUMN infra_facet_value.value_lower IS 'value 的小写规范化形式，用途同 label_lower';

UPDATE infra_facet_value SET label_lower = LOWER(label), value_lower = LOWER(value) WHERE label_lower IS NULL OR value_lower IS NULL;

-- suggest 的新主查询路径。V9 建的 label / value 两个索引保留不删：它们仍服务
-- 唯一键之外的等值/前缀访问，且删索引不可回滚，收益（省一点写入开销）远小于风险。
CREATE INDEX IF NOT EXISTS idx_infra_facet_value_label_lower
    ON infra_facet_value (snapshot_version, label_lower varchar_pattern_ops);
CREATE INDEX IF NOT EXISTS idx_infra_facet_value_value_lower
    ON infra_facet_value (snapshot_version, value_lower varchar_pattern_ops);

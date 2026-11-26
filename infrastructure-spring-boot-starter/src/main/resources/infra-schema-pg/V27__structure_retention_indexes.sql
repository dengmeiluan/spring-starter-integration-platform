-- 2026-11-26（2.0.219）：结构快照保留清理的两条支撑索引。
--
-- 判例：克隆库 1.09M 行 / 5.7GB，全部 schema_version=1（零过期版本）。旧清理每轮
-- 全表 `row_number()` 窗口（work_mem=8MB 外排 + 共享存储随机 IO）实测 >120s 被语句
-- 超时掐断，连接也被中间层 60s 上限断开（08006）。
--   1) idx_infra_structure_window：窗口键序 + INCLUDE(id)，使「每 key 保留 N 版」的
--      选择走 index-only（免排序、免回表；V25 点读索引不含 id，无法覆盖）；
--   2) idx_infra_structure_schema_version：保留清理闸门 `max(schema_version)` 走
--      B-tree 右端极值 O(1)——max ≤ keep 时整轮跳过窗口（当前数据即此形态）。
-- 线上已用 CONCURRENTLY 建同名索引；本迁移保证新库/重建库同形
-- （迁移内不用 CONCURRENTLY：Flyway 事务里不支持，与 V25/V26 同判例）。
CREATE INDEX IF NOT EXISTS idx_infra_structure_window
    ON infra_resource_structure_snapshot (catalog_origin, resource_key, schema_version DESC)
    INCLUDE (id);

CREATE INDEX IF NOT EXISTS idx_infra_structure_schema_version
    ON infra_resource_structure_snapshot (schema_version);

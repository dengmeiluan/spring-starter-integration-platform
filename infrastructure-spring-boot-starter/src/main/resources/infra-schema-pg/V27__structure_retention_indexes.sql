-- 2026-11-26（2.0.220）：结构快照保留清理的窗口覆盖索引。
--
-- 判例：克隆库 1.09M 行 / 5.7GB，保留清理的 `row_number()` 窗口（每 key 保留 N 版）
-- 在 V25 点读索引上仍要逐行回表 + work_mem=8MB 外排：实测 >120s 被语句超时掐断，
-- 中间层 60s 上限还会直接断连（08006）。
-- 本索引以窗口键序覆盖 id，使清理选择走 index-only（免排序、免回表），
-- 克隆库实测 **1.4s**（原 >120s）。
-- 注：2.0.219 曾一并引入 `(schema_version)` 闸门索引，但共享 PolarDB 上
-- CREATE INDEX CONCURRENTLY 两次异常中止/等待老事务 279s，无法可靠在线构建；
-- 窗口索引单独已把清理降到秒级，故 2.0.220 撤回闸门，只保留本索引。
-- 线上已用 CONCURRENTLY 建同名索引；迁移保证新库/重建库同形
-- （迁移内不用 CONCURRENTLY：Flyway 事务里不支持，与 V25/V26 同判例）。
CREATE INDEX IF NOT EXISTS idx_infra_structure_window
    ON infra_resource_structure_snapshot (catalog_origin, resource_key, schema_version DESC)
    INCLUDE (id);

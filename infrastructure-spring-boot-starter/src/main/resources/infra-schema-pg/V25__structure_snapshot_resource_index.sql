-- 2026-11-26：结构快照按 (catalog_origin, resource_key, schema_version) 点读/版本窗口的索引。
-- 判例：克隆库（1.08M 行 / 9.5GB）上 selectByResourceKey 与保留清理的 row_number() 窗口
-- 都退化为全表扫（count 实测 14s、按 key 读 1.2s 且 0 命中）；get/table-metadata 在 5s
-- 语句超时下被翻成 DATA_STORE_UNAVAILABLE。线上已用 CONCURRENTLY 建同名索引，本迁移
-- 保证新库/重建库同形（迁移内不用 CONCURRENTLY：Flyway 事务里不支持）。
CREATE INDEX IF NOT EXISTS idx_infra_structure_origin_resource
    ON infra_resource_structure_snapshot (catalog_origin, resource_key, schema_version DESC);

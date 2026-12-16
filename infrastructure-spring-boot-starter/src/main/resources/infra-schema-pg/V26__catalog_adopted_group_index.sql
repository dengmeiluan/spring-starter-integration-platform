-- 2026-11-26（2.0.218）：多源组全量计数（catalog-stats 的 adoptedGroupTotal）覆盖索引。
-- 判例：克隆库 1.3M 活跃行上 `group by logical_identity having count(distinct source_key) > 1`
-- 走 (catalog_origin, active, logical_identity) 索引后仍逐行回表取 source_key——
-- 热缓存 1.97s、冷缓存 4.3s，启动预热期撞并行预算/语句超时被降级 null。
-- 线上已用 CONCURRENTLY 建同名索引；本迁移保证新库/重建库同形
-- （迁移内不用 CONCURRENTLY：Flyway 事务里不支持，与 V25 同判例）。
CREATE INDEX IF NOT EXISTS idx_infra_catalog_origin_active_identity_source
    ON infra_resource_catalog (catalog_origin, active, logical_identity, source_key);

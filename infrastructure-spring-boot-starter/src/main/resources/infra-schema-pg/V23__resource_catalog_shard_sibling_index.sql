-- 2026-11-26（2.0.172）：跨源收养查询的部分索引。
--
-- 背景：reconcile 对每个「孤悬分表」行执行
--   count(*) from infra_resource_catalog
--   where catalog_origin=? and active=true and resource_type='TABLE'
--     and shard_pattern <> 'PHYSICAL_ONLY' and logical_resource_name=?
--     and source_key <> ? and product_type=? and parent_path 相等
-- 目录 1.3M 行上无匹配索引，扫描并发时实测 statement timeout
-- （DataAccessResourceResourceFailureException → 该源本轮 reconcile 整批失败）。
-- 部分索引精确覆盖该查询的等值列与谓词；另一条覆盖 tier-b 的 LIKE 前缀探测。

CREATE INDEX IF NOT EXISTS idx_infra_resource_catalog_shard_sibling
    ON infra_resource_catalog
        (catalog_origin, product_type, logical_resource_name, parent_path)
    WHERE active = true
      AND resource_type = 'TABLE'
      AND shard_pattern <> 'PHYSICAL_ONLY';

COMMENT ON INDEX idx_infra_resource_catalog_shard_sibling IS
    '跨源收养 tier-a 计数（logical 同名、非 PHYSICAL_ONLY）的等值查找';

CREATE INDEX IF NOT EXISTS idx_infra_resource_catalog_shard_peer_prefix
    ON infra_resource_catalog
        (catalog_origin, product_type, resource_name text_pattern_ops)
    WHERE active = true
      AND resource_type = 'TABLE'
      AND shard_pattern = 'PHYSICAL_ONLY';

COMMENT ON INDEX idx_infra_resource_catalog_shard_peer_prefix IS
    '跨源收养 tier-b：PHYSICAL_ONLY 分表的 resource_name 前缀探测';

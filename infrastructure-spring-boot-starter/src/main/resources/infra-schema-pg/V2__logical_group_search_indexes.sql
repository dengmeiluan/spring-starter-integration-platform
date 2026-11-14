-- 1.0.22：聚合表检索排序索引（替代全表 sort 25ms→0.07ms），与 selectGroupPageFromGroups ORDER BY 对齐
-- 2.0.0：idx_infra_logical_group_search_sort 已于 V6 退役（消费语句已随物理表检索退役删除，排序由投影表 idx_res_doc_sort 承接）
CREATE INDEX IF NOT EXISTS idx_infra_logical_group_search_sort
    ON infra_resource_logical_group (catalog_origin,
        COALESCE(logical_resource_name, resource_name),
        product_type, resource_type, parent_path_sample, logical_identity);

-- 1.0.22：聚合表目录更新时间索引（替代全表 seq scan 12ms→0.13ms），max(last_seen_at) 走索引
CREATE INDEX IF NOT EXISTS idx_infra_logical_group_last_seen
    ON infra_resource_logical_group (catalog_origin, last_seen_at DESC);

-- ============================================================================
-- V6__drop_dead_logical_group_search_index.sql
-- 退役 idx_infra_logical_group_search_sort：专为已删除的 selectGroupPageFromGroups
-- ORDER BY 建立（2.0.0 内存检索退役），聚合表现存语句无任何消费；排序已由投影表
-- infra_resource_search_doc 的 idx_res_doc_sort（V5）承接。仅保留写放大无读收益。
-- 幂等：DROP INDEX IF EXISTS。
-- ============================================================================
DROP INDEX IF EXISTS idx_infra_logical_group_search_sort;

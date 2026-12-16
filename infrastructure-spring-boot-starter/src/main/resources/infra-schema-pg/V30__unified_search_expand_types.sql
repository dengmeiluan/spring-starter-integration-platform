-- ============================================================================
-- V30__unified_search_expand_types.sql （PostgreSQL 16 + pg_search）
-- 统一搜索文档表全 PG 化：
--   1) 放宽 object_type CHECK 约束，原生纳入 CONFIG 与 MCP_KEY（退役实时 Nacos 活桥与跨库 MCP_KEY 活桥）；
--   2) 新增 namespace_id 列并重建 BM25 索引，让 environments 与 namespaces 过滤全部下推到 PG SQL 层。
-- ============================================================================

ALTER TABLE infra_unified_search_doc
    DROP CONSTRAINT IF EXISTS chk_infra_unified_search_doc_type;

ALTER TABLE infra_unified_search_doc
    ADD CONSTRAINT chk_infra_unified_search_doc_type
        CHECK (object_type IN ('CONNECTION', 'RESOURCE', 'PLATFORM_LINK', 'CONFIG', 'MCP_KEY'));

ALTER TABLE infra_unified_search_doc
    ADD COLUMN IF NOT EXISTS namespace_id VARCHAR(128) NULL;

CREATE INDEX IF NOT EXISTS idx_infra_unified_search_ns_env
    ON infra_unified_search_doc (object_type, environment, namespace_id)
    WHERE environment IS NOT NULL OR namespace_id IS NOT NULL;

DROP INDEX IF EXISTS idx_infra_unified_search_bm25;

CREATE INDEX IF NOT EXISTS idx_infra_unified_search_bm25
    ON infra_unified_search_doc
    USING bm25 (
        id,
        (search_text::pdb.jieba),
        (title::pdb.literal),
        object_type,
        environment,
        namespace_id,
        product_type,
        health_state
    )
    WITH (key_field = 'id');

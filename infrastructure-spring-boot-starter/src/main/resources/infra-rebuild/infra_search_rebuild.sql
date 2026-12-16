-- BM25 索引重建标准作业（膨胀/损坏时执行；不删表不丢数据，锁窗口选低峰）
DROP INDEX IF EXISTS idx_res_search_bm25;
DROP INDEX IF EXISTS idx_conn_search_bm25;
CREATE INDEX idx_res_search_bm25 ON infra_resource_search_doc
    USING bm25 (id,
        (search_text::pdb.source_code),
        (name_exact::pdb.literal),
        (alias_text::pdb.jieba),
        product_type, resource_type, environments, structure_status, active)
    WITH (key_field = 'id');
CREATE INDEX idx_conn_search_bm25 ON infra_connection_search_doc
    USING bm25 (id,
        (search_text::pdb.source_code),
        (name_exact::pdb.literal),
        environment, provider_type, product_type, category,
        parse_status, connectivity_status, credential_status, architecture)
    WITH (key_field = 'id');
ANALYZE infra_resource_search_doc;
ANALYZE infra_connection_search_doc;

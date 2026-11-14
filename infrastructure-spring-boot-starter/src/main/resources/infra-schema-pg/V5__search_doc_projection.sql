-- ============================================================================
-- V5__search_doc_projection.sql  （PostgreSQL / PolarDB pg_search 方言）
-- 检索投影宽表 ×2（规格 D2）：事实表范式保留，检索字段集中于单表。
-- 硬约束（阿里云 PolarDB pg_search）：key 列必须 UNIQUE 且为索引第一列；
-- 每表仅一个 BM25 索引。幂等：CREATE TABLE/INDEX IF NOT EXISTS + 初始化带 NOT EXISTS 守卫。
-- ============================================================================

-- ---------------------------------------------------------------- 资源检索文档
-- 派生投影表：由 Maintainer 整行重写维护（无行级增量），故不设 create_time、仅保留
-- update_time——这是对 V1 事实表 create_time+update_time 成对惯例的有意偏离。
CREATE TABLE IF NOT EXISTS infra_resource_search_doc (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    catalog_origin VARCHAR(16) NOT NULL,
    logical_identity CHAR(64) NOT NULL,
    search_text TEXT NOT NULL,
    name_exact VARCHAR(512) NOT NULL,
    alias_text TEXT,
    product_type VARCHAR(64) NOT NULL,
    resource_type VARCHAR(64) NOT NULL,
    environments TEXT[] NOT NULL,
    structure_status VARCHAR(32) NOT NULL,
    parent_path VARCHAR(1024),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    display_name VARCHAR(512) NOT NULL,
    member_count INT NOT NULL DEFAULT 0,
    instance_count INT NOT NULL DEFAULT 0,
    physical_shard_count INT NOT NULL DEFAULT 0,
    shard_pattern VARCHAR(32),
    last_seen_at TIMESTAMP,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_res_search_doc UNIQUE (catalog_origin, logical_identity)
);
COMMENT ON TABLE infra_resource_search_doc IS '资源检索投影（一行=一个逻辑资源组，BM25 唯一入口）';

CREATE INDEX IF NOT EXISTS idx_res_search_bm25 ON infra_resource_search_doc
    USING bm25 (id,
        (search_text::pdb.source_code),
        (name_exact::pdb.literal),
        (alias_text::pdb.jieba),
        product_type, resource_type, environments, structure_status, active)
    WITH (key_field = 'id');

CREATE INDEX IF NOT EXISTS idx_res_doc_sort
    ON infra_resource_search_doc (catalog_origin, active, product_type, resource_type, display_name, id);
CREATE INDEX IF NOT EXISTS idx_res_doc_exact
    ON infra_resource_search_doc (catalog_origin, name_exact);

-- ---------------------------------------------------------------- 连接检索文档
-- 派生投影表：由 Maintainer 整行重写维护（无行级增量），故不设 create_time、仅保留
-- update_time——这是对 V1 事实表 create_time+update_time 成对惯例的有意偏离。
CREATE TABLE IF NOT EXISTS infra_connection_search_doc (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    catalog_origin VARCHAR(16) NOT NULL,
    connection_id VARCHAR(80) NOT NULL,
    snapshot_version VARCHAR(80) NOT NULL,
    search_text TEXT NOT NULL,
    name_exact VARCHAR(512) NOT NULL,
    display_name VARCHAR(512) NOT NULL,
    environment VARCHAR(32),
    provider_type VARCHAR(32),
    product_type VARCHAR(64) NOT NULL,
    category VARCHAR(32) NOT NULL,
    parse_status VARCHAR(32) NOT NULL,
    connectivity_status VARCHAR(32),
    credential_status VARCHAR(32),
    architecture VARCHAR(32),
    last_verified_at TIMESTAMP(3),
    latency_ms BIGINT,
    detail_json JSONB NOT NULL,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_conn_search_doc UNIQUE (catalog_origin, connection_id)
);
COMMENT ON TABLE infra_connection_search_doc IS '连接检索投影（一行=一条最新连接事实；状态列自 record_json 提升）';

CREATE INDEX IF NOT EXISTS idx_conn_search_bm25 ON infra_connection_search_doc
    USING bm25 (id,
        (search_text::pdb.source_code),
        (name_exact::pdb.literal),
        environment, provider_type, product_type, category,
        parse_status, connectivity_status, credential_status, architecture)
    WITH (key_field = 'id');

CREATE INDEX IF NOT EXISTS idx_conn_doc_filter
    ON infra_connection_search_doc (catalog_origin, environment, provider_type, product_type,
        parse_status, connectivity_status, credential_status, display_name, id);
CREATE INDEX IF NOT EXISTS idx_conn_doc_exact
    ON infra_connection_search_doc (catalog_origin, name_exact);

-- ---------------------------------------------------------------- 存量初始化（幂等）
-- 资源：从逻辑组聚合表回填；search_text 拼接口径 = resource_name + logical_resource_name + parent_path_sample
INSERT INTO infra_resource_search_doc
    (catalog_origin, logical_identity, search_text, name_exact, alias_text,
     product_type, resource_type, environments, structure_status, parent_path, active,
     display_name, member_count, instance_count, physical_shard_count, shard_pattern, last_seen_at)
SELECT g.catalog_origin, g.logical_identity,
       concat_ws(' ', g.resource_name, g.logical_resource_name, g.parent_path_sample),
       coalesce(g.logical_resource_name, g.resource_name),
       NULL,
       g.product_type, g.resource_type,
       string_to_array(replace(g.environments, ' ', ''), ','),
       g.structure_status, g.parent_path_sample, TRUE,
       coalesce(g.logical_resource_name, g.resource_name),
       g.member_count, g.instance_count, g.physical_shard_count, g.shard_pattern, g.last_seen_at
FROM infra_resource_logical_group g
WHERE NOT EXISTS (
    SELECT 1 FROM infra_resource_search_doc d
    WHERE d.catalog_origin = g.catalog_origin AND d.logical_identity = g.logical_identity);

-- 连接：从最新 PUBLISHED 快照回填（record_json 状态字段用 ->> 提升）
-- 连接投影 origin 固定 'DEFAULT'：连接快照体系无 origin 概念，Task 4 Maintainer 必须使用同一字面量
-- DISTINCT ON 保证「一行=一条最新连接事实」：同一连接存在多条 PUBLISHED 快照记录时取最新一条
-- （排序对齐 mapper selectPublishedSnapshot 的 ORDER BY published_at DESC, id DESC 先例）。
INSERT INTO infra_connection_search_doc
    (catalog_origin, connection_id, snapshot_version, search_text, name_exact, display_name,
     environment, provider_type, product_type, category, parse_status, connectivity_status,
     credential_status, architecture, last_verified_at, latency_ms, detail_json)
SELECT DISTINCT ON (r.connection_id) 'DEFAULT', r.connection_id, s.snapshot_version,
       concat_ws(' ', r.instance_name, r.namespace_name, r.config_group, r.data_id, r.region_id),
       r.connection_id, r.connection_id,
       r.environment, r.provider_type, r.product_type, r.category, r.parse_status,
       r.connectivity_status,
       r.record_json ->> 'permissionProofStatus',
       r.record_json ->> 'architectureType',
       r.last_verified_at, r.latency_ms, r.record_json
FROM infra_connection_snapshot_record r
JOIN infra_connection_snapshot s ON s.id = r.snapshot_id AND s.status = 'PUBLISHED'
WHERE NOT EXISTS (
    SELECT 1 FROM infra_connection_search_doc d
    WHERE d.connection_id = r.connection_id)
ORDER BY r.connection_id, s.published_at DESC, s.id DESC;

-- ============================================================================
-- V7__source_registry.sql  （PostgreSQL / PolarDB pg_search 方言）
-- 源注册表：source_key → 源坐标（provider/environment/region/alias/instance/
-- namespace/group/data_id/product/resource_type）映射，行数 = 源 × resource_type
-- 粒度（实测 95 万行 catalog → 478 行）。2.0.0 性能终局架构：
--   检索侧授权过滤 = 先在本表按 TrustedLocation 坐标谓词解析授权 source_key
--   集合（O(478 行 × 分支) 毫秒级），再以 source_key IN (...) 数组下推
--   EXISTS 半连接——替代旧 TrustedLocationExists 的 O(location 分支) ×
--   95 万行行级谓词评估（实测 600-900ms → 143ms）。
-- 等价性：source_key = sha256(源坐标)（InfrastructureResourceKeyFactory 单射），
--   同一 source_key 恒对应同一坐标组；registry 行由扫描写入路径与 catalog 同批
--   upsert（坐标同源），V7 存量回填兜底。registry 为坐标映射的超集（多余 key
--   不影响正确性——EXISTS 内 catalog.active 过滤兜底）。
-- 幂等：CREATE TABLE IF NOT EXISTS + 回填 ON CONFLICT DO NOTHING。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_resource_source_registry (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    catalog_origin VARCHAR(16) NOT NULL,
    source_key CHAR(64) NOT NULL,
    provider_type VARCHAR(32) NOT NULL,
    environment VARCHAR(32),
    region_id VARCHAR(64),
    registration_alias VARCHAR(128),
    product_type VARCHAR(64) NOT NULL,
    instance_id VARCHAR(128),
    namespace_id VARCHAR(128),
    namespace_name VARCHAR(255),
    config_group VARCHAR(255),
    data_id VARCHAR(255),
    resource_type VARCHAR(64) NOT NULL,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_source_registry UNIQUE (catalog_origin, source_key, resource_type)
);
COMMENT ON TABLE infra_resource_source_registry IS '源注册表（source_key→源坐标映射，授权 source_key 预解析用；坐标超集语义）';
COMMENT ON COLUMN infra_resource_source_registry.update_time IS '坐标信息刷新时间（ON CONFLICT DO UPDATE 刷新）';

-- 存量回填（幂等）：从 catalog 全量 distinct 源粒度坐标。列名与 catalog 逐字对齐，
-- TrustedLocationMatch 谓词片段两表共用。
INSERT INTO infra_resource_source_registry
    (catalog_origin, source_key, provider_type, environment, region_id, registration_alias,
     product_type, instance_id, namespace_id, namespace_name, config_group, data_id,
     resource_type)
SELECT DISTINCT catalog_origin, source_key, provider_type, environment, region_id,
                registration_alias, product_type, instance_id, namespace_id, namespace_name,
                config_group, data_id, resource_type
FROM infra_resource_catalog
ON CONFLICT (catalog_origin, source_key, resource_type) DO NOTHING;

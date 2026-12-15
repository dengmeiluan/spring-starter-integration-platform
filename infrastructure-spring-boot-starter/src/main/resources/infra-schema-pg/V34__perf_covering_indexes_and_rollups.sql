-- Targeted covering indexes for the catalog aggregation, authorization lookup and unified search paths.
-- Keep all catalog facts authoritative. These indexes are maintained by the existing write paths.
-- All B-tree keys stay deliberately narrow so UTF-8 rows never approach PostgreSQL's 2,704-byte index tuple ceiling.

-- Config coordinates combine the Nacos namespace, group and dataId. Widen object_key BEFORE
-- creating new indexes that reference it so PostgreSQL performs a fast metadata-only update.
ALTER TABLE IF EXISTS infra_unified_search_doc
    ALTER COLUMN object_key TYPE VARCHAR(768);

CREATE INDEX IF NOT EXISTS idx_infra_resource_catalog_active_product_identity
    ON infra_resource_catalog (catalog_origin, active, product_type, logical_identity);

CREATE INDEX IF NOT EXISTS idx_infra_resource_catalog_active_source_identity
    ON infra_resource_catalog (catalog_origin, active, source_key, logical_identity);

CREATE INDEX IF NOT EXISTS idx_infra_source_registry_authz
    ON infra_resource_source_registry
        (catalog_origin, provider_type, environment, product_type, resource_type, source_key);

CREATE INDEX IF NOT EXISTS idx_infra_logical_group_product_identity
    ON infra_resource_logical_group (catalog_origin, product_type, logical_identity, member_count);

CREATE INDEX IF NOT EXISTS idx_infra_resource_search_doc_stats_cover
    ON infra_resource_search_doc
        (catalog_origin, active, product_type, structure_status, resource_type, member_count);

CREATE INDEX IF NOT EXISTS idx_infra_unified_search_config_scope
    ON infra_unified_search_doc (object_type, environment, namespace_id, object_key);

CREATE INDEX IF NOT EXISTS idx_infra_unified_search_link_type
    ON infra_unified_search_doc (object_type, environment, object_key);

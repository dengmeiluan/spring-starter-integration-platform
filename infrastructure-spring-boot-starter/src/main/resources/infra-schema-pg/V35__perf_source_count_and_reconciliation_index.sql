-- Store the distinct active-source rollup used by catalog statistics. The migration is
-- repeatable so an interrupted deployment can safely resume.
ALTER TABLE IF EXISTS infra_resource_logical_group
    ADD COLUMN IF NOT EXISTS source_count INTEGER NOT NULL DEFAULT 1;

ALTER TABLE IF EXISTS infra_resource_search_doc
    ADD COLUMN IF NOT EXISTS source_count INTEGER NOT NULL DEFAULT 1;

UPDATE infra_resource_logical_group g
SET source_count = active_sources.source_count
FROM (
    SELECT catalog_origin, logical_identity, COUNT(DISTINCT source_key) AS source_count
    FROM infra_resource_catalog
    WHERE active = TRUE
    GROUP BY catalog_origin, logical_identity
) active_sources
WHERE g.catalog_origin = active_sources.catalog_origin
  AND g.logical_identity = active_sources.logical_identity
  AND g.source_count IS DISTINCT FROM active_sources.source_count;

UPDATE infra_resource_search_doc d
SET source_count = g.source_count
FROM infra_resource_logical_group g
WHERE d.catalog_origin = g.catalog_origin
  AND d.logical_identity = g.logical_identity
  AND d.source_count IS DISTINCT FROM g.source_count;

CREATE INDEX IF NOT EXISTS idx_infra_resource_search_doc_stats_v35
    ON infra_resource_search_doc (catalog_origin, product_type, source_count)
    INCLUDE (logical_identity, member_count, structure_status);

CREATE INDEX IF NOT EXISTS idx_infra_resource_catalog_active_missing
    ON infra_resource_catalog (source_key)
    WHERE active = TRUE AND consecutive_missing_count > 0;

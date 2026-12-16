-- Unified search exact/prefix B-tree access paths and config snapshot trigram fallback.
-- Every index is independently safe to replay on PostgreSQL/PolarDB.

DO $$
DECLARE
    trgm_schema text;
    cur_path text;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_trgm') THEN
        BEGIN
            CREATE EXTENSION IF NOT EXISTS pg_trgm;
        EXCEPTION WHEN insufficient_privilege THEN
            RAISE EXCEPTION 'Flyway V31 requires PostgreSQL extension pg_trgm (please ask DBA to run: CREATE EXTENSION pg_trgm;)';
        END;
    END IF;
    SELECT n.nspname INTO trgm_schema
    FROM pg_extension e
    JOIN pg_namespace n ON n.oid = e.extnamespace
    WHERE e.extname = 'pg_trgm';
    IF trgm_schema IS NOT NULL THEN
        cur_path := current_setting('search_path', true);
        PERFORM set_config(
            'search_path',
            CASE WHEN cur_path IS NULL OR btrim(cur_path) = '' THEN quote_ident(trgm_schema)
                 ELSE cur_path || ', ' || quote_ident(trgm_schema) END,
            true
        );
    END IF;
END
$$;

CREATE INDEX IF NOT EXISTS idx_infra_unified_search_exact
    ON infra_unified_search_doc (object_type, lower(object_key));

CREATE INDEX IF NOT EXISTS idx_infra_unified_search_title_exact
    ON infra_unified_search_doc (object_type, lower(title));

CREATE INDEX IF NOT EXISTS idx_infra_unified_search_key_prefix
    ON infra_unified_search_doc (lower(object_key) text_pattern_ops);

CREATE INDEX IF NOT EXISTS idx_infra_unified_search_title_prefix
    ON infra_unified_search_doc (lower(title) text_pattern_ops);

CREATE INDEX IF NOT EXISTS idx_infra_cfg_snap_data_id_lower
    ON infra_config_snapshot (lower(data_id) text_pattern_ops);

CREATE INDEX IF NOT EXISTS idx_infra_cfg_snap_data_id_trgm
    ON infra_config_snapshot USING gin (lower(data_id) gin_trgm_ops);

CREATE INDEX IF NOT EXISTS idx_infra_cfg_snap_content_trgm
    ON infra_config_snapshot USING gin (lower(content_masked) gin_trgm_ops);

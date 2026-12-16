-- === V32__shedlock_and_audit_indexes.sql ===
-- PostgreSQL/PolarDB maintenance and retrieval indexes.
-- Every statement is idempotent so a partially applied rollout can be replayed safely.

CREATE TABLE IF NOT EXISTS shedlock (
    name VARCHAR(64) PRIMARY KEY,
    lock_until TIMESTAMP NOT NULL,
    locked_at TIMESTAMP NOT NULL,
    locked_by VARCHAR(255) NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_infra_sec_audit_request_at
    ON infra_security_audit (request_id, occurred_at DESC)
    INCLUDE (channel, outcome, risk_level, action, actor_name);

CREATE INDEX IF NOT EXISTS idx_infra_sec_audit_guard_at
    ON infra_security_audit (guard_triggered, occurred_at DESC)
    INCLUDE (channel, outcome, risk_level, action, actor_name);

CREATE INDEX IF NOT EXISTS idx_infra_sec_audit_owner_at
    ON infra_security_audit (actor_owner, occurred_at DESC)
    INCLUDE (actor_name, channel, outcome, risk_level, action);

-- ParadeDB pg_search 0.24+ allows at most one USING bm25 index per relation;
-- replace V28's narrower idx_infra_sec_audit_bm25 with the full superset index
-- preserving every V28 filter/text field plus the extended request/ip/guard/args columns.
DROP INDEX IF EXISTS idx_infra_sec_audit_bm25;

CREATE INDEX IF NOT EXISTS idx_infra_sec_audit_bm25_all
    ON infra_security_audit
    USING bm25 (
        seq_id,
        (action::pdb.jieba),
        (resource::pdb.jieba),
        (path::pdb.literal),
        (actor_name::pdb.literal),
        (actor_owner::pdb.literal),
        (request_id::pdb.literal),
        (client_ip::pdb.literal),
        (guard_triggered::pdb.literal),
        (error_code::pdb.literal),
        (error_summary::pdb.jieba),
        (args_digest::pdb.jieba),
        channel,
        outcome,
        domain,
        environment,
        risk_level
    )
    WITH (key_field = 'seq_id');

-- Metadata-only synchronization and topology reads stay index-only and never touch
-- the content_masked TOAST value.
CREATE INDEX IF NOT EXISTS idx_infra_cfg_snap_coordinate_metadata
    ON infra_config_snapshot (namespace_id, group_name, data_id)
    INCLUDE (nacos_md5, has_secrets, line_count);

-- ============================================================================
-- V1__infrastructure_pg_base.sql  （PostgreSQL 方言）
-- 基础设施连接中心 / 资源目录全部表结构（10 表），自 MySQL 版 V2+V3+V4 终态合并迁移。
--
-- 1.0.17 存储底座强制 PG：资源目录检索迁 PG（任意子串 LIKE 实测 130-200ms，
-- 内存检索退役）。PG 库为全新库，版本序自 V1 起；宿主 MySQL 侧旧表废弃保留不删。
--
-- 方言转换口径：
--   AUTO_INCREMENT → GENERATED ALWAYS AS IDENTITY
--   DATETIME(3)/DATETIME → TIMESTAMP(3)/TIMESTAMP
--   JSON → JSONB；MEDIUMTEXT → TEXT；TINYINT → SMALLINT；int(11)/bigint(20) → INT/BIGINT
--   ON UPDATE CURRENT_TIMESTAMP 删除（应用层 mapper 全部显式写 update_time）
--   MySQL 前缀索引 resource_name(191) → 全列 B-tree（512 varchar ≤ PG 索引行上限）
--   KEY idx_* → 独立 CREATE INDEX IF NOT EXISTS；表/列注释 → COMMENT ON
-- 幂等设计：CREATE TABLE/INDEX IF NOT EXISTS；历史表独立 infrastructure_schema_history。
-- ============================================================================

-- ---------------------------------------------------------------- 连接中心快照
CREATE TABLE IF NOT EXISTS infra_connection_snapshot (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    snapshot_version VARCHAR(80) NOT NULL,
    status VARCHAR(16) NOT NULL,
    record_count INT NOT NULL DEFAULT 0,
    warnings_json JSONB NOT NULL,
    options_json JSONB NOT NULL,
    last_attempt_at TIMESTAMP(3) NOT NULL,
    last_success_at TIMESTAMP(3) NOT NULL,
    published_at TIMESTAMP(3) NULL,
    superseded_at TIMESTAMP(3) NULL,
    create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_connection_snapshot_version UNIQUE (snapshot_version),
    CONSTRAINT chk_infra_connection_snapshot_status
        CHECK (status IN ('BUILDING', 'PUBLISHED', 'SUPERSEDED'))
);
CREATE INDEX IF NOT EXISTS idx_infra_connection_snapshot_status
    ON infra_connection_snapshot (status, published_at);
COMMENT ON TABLE infra_connection_snapshot IS 'Infrastructure masked connection snapshot publication';

CREATE TABLE IF NOT EXISTS infra_connection_snapshot_record (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    snapshot_id BIGINT NOT NULL,
    connection_id VARCHAR(80) NOT NULL,
    connection_source_key CHAR(64) NOT NULL,
    environment VARCHAR(32) NULL,
    provider_type VARCHAR(32) NULL,
    product_type VARCHAR(64) NOT NULL,
    category VARCHAR(32) NOT NULL,
    parse_status VARCHAR(32) NOT NULL,
    connectivity_status VARCHAR(32) NULL,
    reason_code VARCHAR(64) NULL,
    last_verified_at TIMESTAMP(3) NULL,
    latency_ms BIGINT NULL,
    verification_origin VARCHAR(32) NULL,
    verification_reusable_until TIMESTAMP(3) NULL,
    region_id VARCHAR(128) NULL,
    instance_id VARCHAR(256) NULL,
    instance_name VARCHAR(256) NULL,
    namespace_id VARCHAR(128) NULL,
    namespace_name VARCHAR(256) NULL,
    config_group VARCHAR(128) NULL,
    data_id VARCHAR(256) NULL,
    config_format VARCHAR(16) NULL,
    record_json JSONB NOT NULL,
    create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_connection_snapshot_record UNIQUE (snapshot_id, connection_id),
    CONSTRAINT fk_infra_connection_record_snapshot
        FOREIGN KEY (snapshot_id) REFERENCES infra_connection_snapshot (id)
        ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_infra_connection_record_source
    ON infra_connection_snapshot_record (connection_source_key);
CREATE INDEX IF NOT EXISTS idx_infra_connection_record_filter
    ON infra_connection_snapshot_record (snapshot_id, environment, provider_type, product_type);
CREATE INDEX IF NOT EXISTS idx_infra_connection_record_state
    ON infra_connection_snapshot_record (snapshot_id, parse_status, connectivity_status);
COMMENT ON TABLE infra_connection_snapshot_record IS 'One masked connection fact and safe source coordinates';

CREATE TABLE IF NOT EXISTS infra_connection_source_state (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    connection_source_key CHAR(64) NOT NULL,
    connection_id VARCHAR(80) NOT NULL,
    environment VARCHAR(32) NULL,
    provider_type VARCHAR(32) NULL,
    product_type VARCHAR(64) NOT NULL,
    instance_name VARCHAR(256) NULL,
    namespace_name VARCHAR(256) NULL,
    config_group VARCHAR(128) NULL,
    data_id VARCHAR(256) NULL,
    status VARCHAR(16) NOT NULL,
    reason_code VARCHAR(64) NULL,
    last_attempt_at TIMESTAMP(3) NOT NULL,
    last_success_at TIMESTAMP(3) NULL,
    duration_millis BIGINT NULL,
    create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_connection_source_state UNIQUE (connection_source_key)
);
CREATE INDEX IF NOT EXISTS idx_infra_connection_source_status
    ON infra_connection_source_state (status, last_attempt_at);
CREATE INDEX IF NOT EXISTS idx_infra_connection_source_filter
    ON infra_connection_source_state (environment, provider_type, product_type);
COMMENT ON TABLE infra_connection_source_state IS 'Latest safe connection source refresh state';

-- 权限证明：仅存状态码，不含凭据材料/授权原文/连接载荷
CREATE TABLE IF NOT EXISTS infra_connection_permission_proof (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    connection_id VARCHAR(128) NOT NULL,
    credential_domain VARCHAR(16) NOT NULL,
    product_type VARCHAR(32) NOT NULL,
    proof_status VARCHAR(32) NOT NULL,
    evidence_codes VARCHAR(512) NULL,
    reason_code VARCHAR(64) NULL,
    proof_source VARCHAR(32) NOT NULL DEFAULT 'SQL_CATALOG',
    proved_at TIMESTAMP NULL,
    expires_at TIMESTAMP NULL,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_proof_connection_domain UNIQUE (connection_id, credential_domain)
);
CREATE INDEX IF NOT EXISTS idx_proof_expires ON infra_connection_permission_proof (expires_at);
COMMENT ON TABLE infra_connection_permission_proof IS '基础设施连接权限证明事实';

CREATE TABLE IF NOT EXISTS infra_connection_verification_audit (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    source_key CHAR(64) NOT NULL,
    target_fingerprint CHAR(64) NOT NULL,
    environment VARCHAR(32) DEFAULT NULL,
    provider_type VARCHAR(32) DEFAULT NULL,
    product_type VARCHAR(64) NOT NULL,
    connectivity_status VARCHAR(32) NOT NULL,
    reason_code VARCHAR(64) DEFAULT NULL,
    latency_ms BIGINT DEFAULT NULL,
    verified_at TIMESTAMP(3) NOT NULL,
    reuse_expires_at TIMESTAMP(3) NOT NULL,
    job_id VARCHAR(64) DEFAULT NULL,
    initiated_by BIGINT DEFAULT NULL,
    create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_infra_verification_lookup
    ON infra_connection_verification_audit (source_key, target_fingerprint, reuse_expires_at, verified_at);
CREATE INDEX IF NOT EXISTS idx_infra_verification_trend
    ON infra_connection_verification_audit (environment, product_type, verified_at);
CREATE INDEX IF NOT EXISTS idx_infra_verification_cleanup
    ON infra_connection_verification_audit (create_time);

-- ---------------------------------------------------------------- 资源目录
CREATE TABLE IF NOT EXISTS infra_resource_catalog (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    catalog_origin VARCHAR(16) NOT NULL,
    resource_key CHAR(64) NOT NULL,
    source_key CHAR(64) NOT NULL,
    provider_type VARCHAR(32) NOT NULL,
    environment VARCHAR(32) NOT NULL,
    region_id VARCHAR(128) DEFAULT NULL,
    product_type VARCHAR(64) NOT NULL,
    resource_type VARCHAR(64) NOT NULL,
    resource_name VARCHAR(512) NOT NULL,
    logical_resource_name VARCHAR(512) DEFAULT NULL,
    logical_family_key CHAR(64) DEFAULT NULL,
    logical_identity CHAR(64) GENERATED ALWAYS AS (coalesce(logical_family_key, resource_key)) STORED,
    structure_fingerprint CHAR(64) DEFAULT NULL,
    shard_pattern VARCHAR(32) DEFAULT NULL,
    parent_path VARCHAR(1024) DEFAULT NULL,
    registration_alias VARCHAR(128) DEFAULT NULL,
    instance_id VARCHAR(256) DEFAULT NULL,
    instance_name VARCHAR(256) DEFAULT NULL,
    namespace_id VARCHAR(128) DEFAULT NULL,
    namespace_name VARCHAR(256) DEFAULT NULL,
    config_group VARCHAR(128) DEFAULT NULL,
    data_id VARCHAR(256) DEFAULT NULL,
    safe_attributes JSONB NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    consecutive_missing_count INT NOT NULL DEFAULT 0,
    first_seen_at TIMESTAMP NOT NULL,
    last_seen_at TIMESTAMP NOT NULL,
    last_verified_at TIMESTAMP DEFAULT NULL,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_resource_catalog_origin_resource UNIQUE (catalog_origin, resource_key)
);
CREATE INDEX IF NOT EXISTS idx_infra_resource_catalog_origin_source
    ON infra_resource_catalog (catalog_origin, source_key);
CREATE INDEX IF NOT EXISTS idx_infra_resource_catalog_origin_group
    ON infra_resource_catalog (catalog_origin, product_type, resource_type, resource_name, parent_path);
CREATE INDEX IF NOT EXISTS idx_infra_resource_catalog_origin_environment
    ON infra_resource_catalog (catalog_origin, environment, product_type, resource_type);
CREATE INDEX IF NOT EXISTS idx_infra_resource_logical_family
    ON infra_resource_catalog (catalog_origin, active, product_type, resource_type, logical_family_key);
CREATE INDEX IF NOT EXISTS idx_infra_resource_logical_name
    ON infra_resource_catalog (catalog_origin, active, logical_resource_name);
CREATE INDEX IF NOT EXISTS idx_infra_resource_logical_identity
    ON infra_resource_catalog (catalog_origin, active, logical_identity);

CREATE TABLE IF NOT EXISTS infra_resource_scan_state (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    catalog_origin VARCHAR(16) NOT NULL,
    source_key CHAR(64) NOT NULL,
    locator_connection_id VARCHAR(80) NULL,
    locator_source_key CHAR(64) NULL,
    locator_config_format VARCHAR(16) NULL,
    locator_category VARCHAR(32) NULL,
    status VARCHAR(16) NOT NULL,
    error_code VARCHAR(64) NULL,
    error_summary VARCHAR(512) NULL,
    last_attempt_at TIMESTAMP NULL,
    last_success_at TIMESTAMP NULL,
    duration_millis BIGINT NULL,
    resource_count INT NULL,
    consecutive_failures INT NOT NULL DEFAULT 0,
    next_attempt_after TIMESTAMP NULL,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_resource_scan_state_origin_source UNIQUE (catalog_origin, source_key)
);
COMMENT ON TABLE infra_resource_scan_state IS '基础设施资源目录扫描状态（含失败指数退避列）';

CREATE TABLE IF NOT EXISTS infra_resource_structure_snapshot (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    catalog_origin VARCHAR(16) NOT NULL,
    resource_key CHAR(64) NOT NULL,
    environment VARCHAR(32) NOT NULL,
    structure_fingerprint CHAR(64) NULL,
    schema_version INT NOT NULL DEFAULT 1,
    ddl TEXT NULL,
    columns_json JSONB NULL,
    indexes_json JSONB NULL,
    table_comment TEXT NULL,
    materialized_view_text TEXT NULL,
    captured_at TIMESTAMP NOT NULL,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_resource_structure_version UNIQUE (catalog_origin, resource_key, schema_version)
);
COMMENT ON TABLE infra_resource_structure_snapshot IS '基础设施资源结构快照';

-- ---------------------------------------------------------------- 平台链接
CREATE TABLE IF NOT EXISTS infra_platform_link (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    platform_group VARCHAR(64) NOT NULL,
    link_name VARCHAR(128) NOT NULL,
    environment VARCHAR(32) NOT NULL DEFAULT '',
    url VARCHAR(512) NOT NULL,
    account VARCHAR(128) NULL,
    secret_cipher VARCHAR(1024) NULL,
    remark VARCHAR(512) NULL,
    sort_no INT NOT NULL DEFAULT 0,
    created_by VARCHAR(64) NULL,
    updated_by VARCHAR(64) NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    deleted BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_infra_platform_link_group_env
    ON infra_platform_link (platform_group, environment, deleted);
COMMENT ON TABLE infra_platform_link IS 'Infrastructure manually maintained platform links';

-- ---------------------------------------------------------------- 逻辑资源组汇总
CREATE TABLE IF NOT EXISTS infra_resource_logical_group (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    catalog_origin VARCHAR(16) NOT NULL,
    logical_identity CHAR(64) NOT NULL,
    resource_name VARCHAR(512) NOT NULL,
    logical_resource_name VARCHAR(512) NULL,
    product_type VARCHAR(64) NOT NULL,
    resource_type VARCHAR(64) NOT NULL,
    provider_type VARCHAR(32) NOT NULL,
    environments VARCHAR(128) NOT NULL DEFAULT '',
    member_count INT NOT NULL DEFAULT 0,
    instance_count INT NOT NULL DEFAULT 0,
    database_count INT NOT NULL DEFAULT 0,
    structure_status VARCHAR(32) NOT NULL DEFAULT 'NOT_APPLICABLE',
    shard_pattern VARCHAR(32) NULL,
    physical_shard_count INT NOT NULL DEFAULT 0,
    parent_path_sample VARCHAR(1024) NULL,
    first_seen_at TIMESTAMP NULL,
    last_seen_at TIMESTAMP NULL,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_logical_group_origin_identity UNIQUE (catalog_origin, logical_identity)
);
CREATE INDEX IF NOT EXISTS idx_infra_logical_group_load
    ON infra_resource_logical_group (catalog_origin, id);
COMMENT ON TABLE infra_resource_logical_group IS 'Infrastructure logical resource group rollup';

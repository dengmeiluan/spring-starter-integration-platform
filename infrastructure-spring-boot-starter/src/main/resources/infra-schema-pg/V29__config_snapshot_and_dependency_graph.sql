-- ============================================================================
-- V29__config_snapshot_and_dependency_graph.sql （PostgreSQL 16 + pg_search）
-- 新增两张核心 PG 聚合表：
--   1) infra_config_snapshot：全环境脱敏 Nacos 配置镜像（仅约 1,351 条，~5-8MB）
--        - 绝不存明文密码/Token/私钥（入库前经 ConfigSecretMasker.mask(..., FULL) 强制打码）；
--        - referenced_hosts 仅存凭证剥离后的纯 host / host:port 索引词（供 FULL/ENDPOINT 检索，
--          META 档位查询不匹配该列，涉密行号由 secret_line_numbers_json 精确屏蔽片段）；
--        - 覆盖索引 INCLUDE (data_id, nacos_md5, content_size_bytes, has_secrets) 让增量 MD5 比对
--          与 namespace-drift 100% 走 Index-Only Scan，零读取 content_masked TOAST 大字段。
--   2) infra_dependency_edge：APP <-> CONFIG <-> CONNECTION 物化依赖图（~3k-10k 边）
--        - 双向覆盖索引 INCLUDE (...) 支撑 app-dependencies 与 connection-impact 双向 Index-Only Scan；
--        - CONNECTION -> RESOURCE 在查询期通过同库 PG JOIN infra_resource_catalog 完成，避免 47k 行写放大。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_config_snapshot (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    namespace_id VARCHAR(128) NOT NULL,
    environment VARCHAR(32) NULL,
    group_name VARCHAR(128) NOT NULL,
    data_id VARCHAR(256) NOT NULL,
    config_format VARCHAR(32) NULL,
    nacos_md5 VARCHAR(64) NOT NULL,
    content_size_bytes INT NOT NULL DEFAULT 0,
    line_count INT NOT NULL DEFAULT 0,
    has_secrets BOOLEAN NOT NULL DEFAULT FALSE,
    content_masked TEXT NOT NULL,
    secret_line_numbers_json JSONB NULL,
    referenced_hosts TEXT NULL,
    search_text TEXT NOT NULL,
    last_synced_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT uk_infra_config_snapshot UNIQUE (namespace_id, group_name, data_id)
);

CREATE INDEX IF NOT EXISTS idx_infra_cfg_snap_env_ns
    ON infra_config_snapshot (environment, namespace_id, group_name)
    INCLUDE (data_id, nacos_md5, content_size_bytes, has_secrets);

CREATE INDEX IF NOT EXISTS idx_infra_cfg_snap_ns_group
    ON infra_config_snapshot (namespace_id, group_name)
    INCLUDE (data_id, nacos_md5, environment, has_secrets);

CREATE INDEX IF NOT EXISTS idx_infra_config_snapshot_bm25
    ON infra_config_snapshot
    USING bm25 (
        id,
        (content_masked::pdb.jieba),
        (referenced_hosts::pdb.jieba),
        (search_text::pdb.jieba),
        (data_id::pdb.literal),
        namespace_id,
        environment,
        group_name
    )
    WITH (key_field = 'id');

COMMENT ON TABLE infra_config_snapshot IS '全环境脱敏配置快照（零明文凭据；覆盖索引支撑 MD5 增量同步与漂移比对零读 TOAST；BM25 全文检索）';

-- ---------------------------------------------------------------- 依赖图边表
CREATE TABLE IF NOT EXISTS infra_dependency_edge (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_type VARCHAR(24) NOT NULL,
    source_key VARCHAR(256) NOT NULL,
    edge_type VARCHAR(32) NOT NULL,
    target_type VARCHAR(24) NOT NULL,
    target_key VARCHAR(256) NOT NULL,
    environment VARCHAR(32) NULL,
    product_type VARCHAR(64) NULL,
    source_label VARCHAR(256) NULL,
    target_label VARCHAR(256) NULL,
    confidence SMALLINT NOT NULL DEFAULT 100,
    evidence VARCHAR(256) NULL,
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    CONSTRAINT uk_infra_dependency_edge UNIQUE (source_type, source_key, edge_type, target_type, target_key),
    CONSTRAINT chk_infra_dep_source_type CHECK (source_type IN ('APP', 'CONFIG', 'CONNECTION')),
    CONSTRAINT chk_infra_dep_target_type CHECK (target_type IN ('CONFIG', 'CONNECTION')),
    CONSTRAINT chk_infra_dep_edge_type CHECK (edge_type IN ('APP_USES_CONFIG', 'CONFIG_DEFINES_CONN', 'CONFIG_REFS_CONN'))
);

CREATE INDEX IF NOT EXISTS idx_infra_dep_edge_src
    ON infra_dependency_edge (source_type, source_key, environment)
    INCLUDE (edge_type, target_type, target_key, product_type, target_label, confidence, evidence);

CREATE INDEX IF NOT EXISTS idx_infra_dep_edge_tgt
    ON infra_dependency_edge (target_type, target_key, environment)
    INCLUDE (edge_type, source_type, source_key, source_label, confidence, evidence);

CREATE INDEX IF NOT EXISTS idx_infra_dep_edge_type_env
    ON infra_dependency_edge (edge_type, environment);

COMMENT ON TABLE infra_dependency_edge IS 'APP <-> CONFIG <-> CONNECTION 物化依赖图（双向覆盖索引 Index-Only Scan）';

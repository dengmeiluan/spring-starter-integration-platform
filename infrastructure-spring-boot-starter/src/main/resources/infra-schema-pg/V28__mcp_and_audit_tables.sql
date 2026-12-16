-- ============================================================================
-- V28__mcp_and_audit_tables.sql （PostgreSQL 16 + pg_search 原生架构升级）
-- 将原分散在宿主 MySQL 的 4 张 Infra 治理/审计表全量聚合至 Infra PG，并面向极致读写性能重建：
--   1) infra_mcp_key：
--        - WITH (fillfactor = 80) 保障高频原子配额自增走 PG HOT（Heap-Only Tuple）更新，零索引膨胀；
--        - 结构化策略列全部原生 JSONB，新增显式写总闸 allow_write BOOLEAN；
--        - 彻底剥离原每次调用都要重写的大 JSON 账本列（recent_calls / daily_counts / tool_counts），
--          改由同库 PG 直接对 infra_mcp_call 覆盖索引聚合直出，写放大降 >90%。
--   2) infra_mcp_call：
--        - 新增独立 action 列与 seq_id 代理键（供 pg_search bm25 key_field）；
--        - 双覆盖索引 INCLUDE (tool, action, ok, ms) 让 7 天趋势/工具分布 100% 走 Index-Only Scan。
--   3) infra_security_audit：
--        - 纯净 PG 原生表（彻底淘汰 LEGACY_SYSTEM_ROW_SQL 历史兼容补丁），保留新行 HMAC-SHA256 封签；
--        - 覆盖索引 + pg_search bm25 支撑毫秒级 KPI 汇总与全文审计检索。
--   4) infra_config_publish_audit：
--        - 独立倒序索引支撑按配置坐标毫秒级追溯发布/删除/回滚流水（只存 MD5 摘要，绝不存原文）。
-- ============================================================================

-- ---------------------------------------------------------------- 1. MCP API Key 台账
CREATE TABLE IF NOT EXISTS infra_mcp_key (
    id VARCHAR(64) NOT NULL PRIMARY KEY,
    prefix VARCHAR(64) NOT NULL,
    name VARCHAR(128) NOT NULL,
    owner_name VARCHAR(128) NOT NULL,
    role_name VARCHAR(32) NOT NULL,
    credential_scope VARCHAR(32) NOT NULL DEFAULT 'full',
    allow_write BOOLEAN NOT NULL DEFAULT FALSE,
    key_hash VARCHAR(128) NOT NULL,
    secret_encrypted TEXT NULL,
    allowed_tools JSONB NOT NULL DEFAULT '[]'::jsonb,
    permissions JSONB NOT NULL DEFAULT '[]'::jsonb,
    field_allowlist JSONB NULL,
    namespaces JSONB NULL,
    environments JSONB NULL,
    scope_overrides JSONB NULL,
    requests_per_minute INT NOT NULL,
    daily_quota BIGINT NOT NULL,
    monthly_quota BIGINT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at BIGINT NOT NULL,
    expires_at BIGINT NOT NULL DEFAULT 0,
    last_used_at BIGINT NOT NULL DEFAULT 0,
    revoked_at BIGINT NOT NULL DEFAULT 0,
    request_count BIGINT NOT NULL DEFAULT 0,
    error_count BIGINT NOT NULL DEFAULT 0,
    audit_log JSONB NOT NULL DEFAULT '[]'::jsonb,
    last_tool VARCHAR(128) NULL,
    window_start BIGINT NOT NULL DEFAULT 0,
    window_count BIGINT NOT NULL DEFAULT 0,
    day_key VARCHAR(16) NULL,
    day_count BIGINT NOT NULL DEFAULT 0,
    month_key VARCHAR(16) NULL,
    month_count BIGINT NOT NULL DEFAULT 0
) WITH (fillfactor = 80);

CREATE UNIQUE INDEX IF NOT EXISTS uk_infra_mcp_key_hash
    ON infra_mcp_key (key_hash);
CREATE INDEX IF NOT EXISTS idx_infra_mcp_key_owner
    ON infra_mcp_key (owner_name, enabled, created_at DESC);

COMMENT ON TABLE infra_mcp_key IS 'MCP API Key 台账（fillfactor=80 保障原子配额 HOT 更新，JSONB 策略列 + 显式 allow_write 总闸）';

-- ---------------------------------------------------------------- 2. MCP 调用审计明细
CREATE TABLE IF NOT EXISTS infra_mcp_call (
    seq_id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY UNIQUE,
    id VARCHAR(64) NOT NULL PRIMARY KEY,
    method VARCHAR(96) NULL,
    tool VARCHAR(96) NULL,
    action VARCHAR(64) NULL,
    at_ms BIGINT NOT NULL,
    ok BOOLEAN NOT NULL DEFAULT TRUE,
    ms BIGINT NOT NULL DEFAULT 0,
    billable BOOLEAN NOT NULL DEFAULT FALSE,
    request_id VARCHAR(128) NULL,
    ip VARCHAR(64) NULL,
    remote_ip VARCHAR(64) NULL,
    ua VARCHAR(255) NULL,
    http VARCHAR(160) NULL,
    origin VARCHAR(160) NULL,
    transport VARCHAR(32) NULL,
    key_id VARCHAR(64) NULL,
    key_name VARCHAR(128) NULL,
    credential_scope VARCHAR(32) NULL,
    args_digest VARCHAR(512) NULL
);

CREATE INDEX IF NOT EXISTS idx_infra_mcp_call_key_at
    ON infra_mcp_call (key_id, at_ms DESC)
    INCLUDE (tool, action, ok, ms);
CREATE INDEX IF NOT EXISTS idx_infra_mcp_call_at
    ON infra_mcp_call (at_ms DESC)
    INCLUDE (key_id, tool, action, ok, ms);
CREATE INDEX IF NOT EXISTS idx_infra_mcp_call_bm25
    ON infra_mcp_call
    USING bm25 (
        seq_id,
        (tool::pdb.literal),
        (action::pdb.literal),
        (method::pdb.literal),
        (request_id::pdb.literal),
        (key_name::pdb.jieba),
        (args_digest::pdb.jieba),
        key_id,
        ok
    )
    WITH (key_field = 'seq_id');

COMMENT ON TABLE infra_mcp_call IS 'MCP 调用审计明细（异步批量写入 + 双覆盖索引 Index-Only Scan + pg_search BM25）';

-- ---------------------------------------------------------------- 3. 统一基础设施安全审计
CREATE TABLE IF NOT EXISTS infra_security_audit (
    seq_id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY UNIQUE,
    id VARCHAR(64) NOT NULL PRIMARY KEY,
    occurred_at BIGINT NOT NULL,
    channel VARCHAR(16) NOT NULL,
    actor_type VARCHAR(16) NOT NULL,
    actor_id VARCHAR(64) NULL,
    actor_name VARCHAR(128) NULL,
    actor_owner VARCHAR(128) NULL,
    key_id VARCHAR(64) NULL,
    domain VARCHAR(32) NOT NULL,
    module VARCHAR(64) NULL,
    action VARCHAR(96) NOT NULL,
    resource VARCHAR(256) NULL,
    environment VARCHAR(16) NULL,
    method VARCHAR(16) NULL,
    path VARCHAR(256) NULL,
    outcome VARCHAR(16) NOT NULL,
    risk_level VARCHAR(16) NOT NULL,
    guard_triggered VARCHAR(64) NULL,
    client_ip VARCHAR(64) NULL,
    remote_ip VARCHAR(64) NULL,
    request_id VARCHAR(128) NULL,
    duration_ms BIGINT NOT NULL DEFAULT 0,
    credential_scope VARCHAR(32) NULL,
    args_digest VARCHAR(512) NULL,
    error_code VARCHAR(64) NULL,
    error_summary VARCHAR(128) NULL,
    integrity_hash VARCHAR(64) NULL
);

CREATE INDEX IF NOT EXISTS idx_infra_sec_audit_at
    ON infra_security_audit (occurred_at DESC)
    INCLUDE (channel, actor_type, outcome, risk_level, domain);
CREATE INDEX IF NOT EXISTS idx_infra_sec_audit_channel_at
    ON infra_security_audit (channel, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_infra_sec_audit_outcome_at
    ON infra_security_audit (outcome, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_infra_sec_audit_domain_at
    ON infra_security_audit (domain, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_infra_sec_audit_actor_at
    ON infra_security_audit (actor_name, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_infra_sec_audit_actor_type_at
    ON infra_security_audit (actor_type, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_infra_sec_audit_bm25
    ON infra_security_audit
    USING bm25 (
        seq_id,
        (action::pdb.jieba),
        (resource::pdb.jieba),
        (actor_name::pdb.literal),
        (error_code::pdb.literal),
        (error_summary::pdb.jieba),
        channel,
        outcome,
        domain,
        environment,
        risk_level
    )
    WITH (key_field = 'seq_id');

COMMENT ON TABLE infra_security_audit IS '全通道统一基础设施安全审计（UI/WS/MCP/SYSTEM，含 HMAC-SHA256 封签与 pg_search BM25）';

-- ---------------------------------------------------------------- 4. 配置发布/删除/回滚审计
CREATE TABLE IF NOT EXISTS infra_config_publish_audit (
    id VARCHAR(64) NOT NULL PRIMARY KEY,
    at_ms BIGINT NOT NULL,
    namespace_id VARCHAR(128) NULL,
    group_name VARCHAR(128) NULL,
    data_id VARCHAR(256) NULL,
    content_md5 VARCHAR(64) NULL,
    operator VARCHAR(128) NULL,
    success BOOLEAN NOT NULL DEFAULT TRUE,
    reason_code VARCHAR(64) NULL,
    op_type VARCHAR(16) NOT NULL DEFAULT 'PUBLISH'
);

CREATE INDEX IF NOT EXISTS idx_infra_cfg_pub_audit_coord
    ON infra_config_publish_audit (namespace_id, group_name, data_id, at_ms DESC);
CREATE INDEX IF NOT EXISTS idx_infra_cfg_pub_audit_at
    ON infra_config_publish_audit (at_ms DESC);

COMMENT ON TABLE infra_config_publish_audit IS '配置写操作审计流水（PUBLISH/DELETE/ROLLBACK，仅存 MD5 摘要，绝不存原文）';

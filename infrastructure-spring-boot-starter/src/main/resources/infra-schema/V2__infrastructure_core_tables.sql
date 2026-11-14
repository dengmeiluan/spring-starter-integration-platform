-- ============================================================================
-- V2__infrastructure_core_tables.sql
-- 基础设施连接中心 / 资源目录核心表结构（8 表）。
--
-- 来源：quotehub scripts/sql 七个迁移文件的终态合并——
--   20260725_infrastructure_catalog_origin.sql（catalog_origin 分区键 + 来源作用域唯一键）
--   20260728_infrastructure_connection_verification_audit.sql（连通性验证审计）
--   20260729_infrastructure_logical_resource_catalog.sql（逻辑归组列，已被 20260803 重建吸收）
--   20260731_infrastructure_connection_snapshot.sql（快照 3 表）
--   20260731_infrastructure_permission_proof.sql（权限证明）
--   20260803_infra_resource_catalog_logical_identity_index.sql（catalog DROP+重建终态，本文件去除反引号）
--   20260807_infra_column_comments.sql（7 表列注释，已并入对应列定义）
-- infra_resource_scan_state / infra_resource_structure_snapshot 两表 quotehub 仓无
-- CREATE 事实源：按 20260807 列注释文件的完整列定义 + 20260725 唯一键约束
-- + Mapper XML upsert 语义（ON DUPLICATE KEY UPDATE 落键）重建。
--
-- 幂等设计：全部 CREATE TABLE IF NOT EXISTS——存量宿主（已执行过 quotehub 各迁移）
-- 逐表跳过、新宿主全量建表；迁移历史落独立表 infrastructure_schema_history，
-- 与宿主自身 Flyway history 互不干扰。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_connection_snapshot (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    snapshot_version VARCHAR(80) NOT NULL COMMENT '快照版本号',
    status VARCHAR(16) NOT NULL COMMENT '快照状态（BUILDING/PUBLISHED/SUPERSEDED）',
    record_count INT NOT NULL DEFAULT 0 COMMENT '快照记录数',
    warnings_json JSON NOT NULL COMMENT '刷新告警列表（JSON）',
    options_json JSON NOT NULL COMMENT '可筛选项集合（JSON）',
    last_attempt_at DATETIME(3) NOT NULL COMMENT '最近刷新尝试时间',
    last_success_at DATETIME(3) NOT NULL COMMENT '最近成功刷新时间',
    published_at DATETIME(3) NULL COMMENT '快照发布时间',
    superseded_at DATETIME(3) NULL COMMENT '被新快照取代时间',
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_infra_connection_snapshot_version (snapshot_version),
    KEY idx_infra_connection_snapshot_status (status, published_at),
    CONSTRAINT chk_infra_connection_snapshot_status
        CHECK (status IN ('BUILDING', 'PUBLISHED', 'SUPERSEDED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='Infrastructure masked connection snapshot publication';

CREATE TABLE IF NOT EXISTS infra_connection_snapshot_record (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    snapshot_id BIGINT NOT NULL COMMENT '所属快照 ID',
    connection_id VARCHAR(80) NOT NULL COMMENT '连接 ID（本地哈希，不暴露 prod 坐标）',
    connection_source_key CHAR(64) NOT NULL COMMENT '连接来源键（哈希）',
    environment VARCHAR(32) NULL COMMENT '环境（dev/qa/uat/prod）',
    provider_type VARCHAR(32) NULL COMMENT '提供商类型',
    product_type VARCHAR(64) NOT NULL COMMENT '产品类型（MYSQL/REDIS/KAFKA 等）',
    category VARCHAR(32) NOT NULL COMMENT '连接分类（DATABASE/CACHE/SEARCH 等）',
    parse_status VARCHAR(32) NOT NULL COMMENT '解析状态',
    connectivity_status VARCHAR(32) NULL COMMENT '连通状态',
    reason_code VARCHAR(64) NULL COMMENT '状态原因码（解析/连通性验证）',
    last_verified_at DATETIME(3) NULL COMMENT '最近验证时间',
    latency_ms BIGINT NULL COMMENT '连通性验证耗时（毫秒）',
    verification_origin VARCHAR(32) NULL COMMENT '验证来源（LIVE/RECENT_AUDIT/NONE）',
    verification_reusable_until DATETIME(3) NULL COMMENT '验证结果可复用截止时间',
    region_id VARCHAR(128) NULL COMMENT '区域 ID',
    instance_id VARCHAR(256) NULL COMMENT '实例 ID',
    instance_name VARCHAR(256) NULL COMMENT '实例名',
    namespace_id VARCHAR(128) NULL COMMENT '命名空间 ID',
    namespace_name VARCHAR(256) NULL COMMENT '命名空间名',
    config_group VARCHAR(128) NULL COMMENT '配置分组',
    data_id VARCHAR(256) NULL COMMENT 'Nacos Data ID',
    config_format VARCHAR(16) NULL COMMENT '配置格式（properties/json/yaml/yml）',
    record_json JSON NOT NULL COMMENT '记录原文（JSON）',
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_infra_connection_snapshot_record (snapshot_id, connection_id),
    KEY idx_infra_connection_record_source (connection_source_key),
    KEY idx_infra_connection_record_filter
        (snapshot_id, environment, provider_type, product_type),
    KEY idx_infra_connection_record_state
        (snapshot_id, parse_status, connectivity_status),
    CONSTRAINT fk_infra_connection_record_snapshot
        FOREIGN KEY (snapshot_id) REFERENCES infra_connection_snapshot (id)
        ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='One masked connection fact and safe source coordinates';

CREATE TABLE IF NOT EXISTS infra_connection_source_state (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    connection_source_key CHAR(64) NOT NULL COMMENT '连接来源键（哈希）',
    connection_id VARCHAR(80) NOT NULL COMMENT '连接 ID（本地哈希，不暴露 prod 坐标）',
    environment VARCHAR(32) NULL COMMENT '环境（dev/qa/uat/prod）',
    provider_type VARCHAR(32) NULL COMMENT '提供商类型',
    product_type VARCHAR(64) NOT NULL COMMENT '产品类型（MYSQL/REDIS/KAFKA 等）',
    instance_name VARCHAR(256) NULL COMMENT '实例名',
    namespace_name VARCHAR(256) NULL COMMENT '命名空间名',
    config_group VARCHAR(128) NULL COMMENT '配置分组',
    data_id VARCHAR(256) NULL COMMENT 'Nacos Data ID',
    status VARCHAR(16) NOT NULL COMMENT '来源状态（NOT_CONFIGURED/SUCCESS/FAILED）',
    reason_code VARCHAR(64) NULL COMMENT '来源刷新失败原因码',
    last_attempt_at DATETIME(3) NOT NULL COMMENT '最近来源刷新尝试时间',
    last_success_at DATETIME(3) NULL COMMENT '最近来源成功刷新时间',
    duration_millis BIGINT NULL COMMENT '扫描耗时（毫秒）',
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_infra_connection_source_state (connection_source_key),
    KEY idx_infra_connection_source_status (status, last_attempt_at),
    KEY idx_infra_connection_source_filter
        (environment, provider_type, product_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='Latest safe connection source refresh state';

-- Durable permission-proof facts: status codes only, no credential material,
-- no raw grant text, no connection payloads.
CREATE TABLE IF NOT EXISTS infra_connection_permission_proof (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    connection_id VARCHAR(128) NOT NULL COMMENT '连接 ID（本地哈希，不暴露 prod 坐标；同快照记录中的 connection_id）',
    credential_domain VARCHAR(16) NOT NULL COMMENT '凭据域：TEST / PROD',
    product_type VARCHAR(32) NOT NULL COMMENT '产品类型（注册表 canonical key，如 MYSQL/REDIS/KAFKA）',
    proof_status VARCHAR(32) NOT NULL COMMENT '证明状态：PROVEN_OBSERVE_ONLY / PROVEN_READ_WRITE / UNPROVEN / UNVERIFIABLE',
    evidence_codes VARCHAR(512) NULL COMMENT '证据码，逗号连接的安全大写下划线代码',
    reason_code VARCHAR(64) NULL COMMENT '未证明/不可证明原因码（PROOF_* 等）',
    proof_source VARCHAR(32) NOT NULL DEFAULT 'SQL_CATALOG' COMMENT '取证方式（如 SQL_CATALOG）',
    proved_at DATETIME NULL COMMENT '取证时间',
    expires_at DATETIME NULL COMMENT '证明过期时间，过期后按 UNPROVEN 处理',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_proof_connection_domain (connection_id, credential_domain),
    KEY idx_proof_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='基础设施连接权限证明事实';

CREATE TABLE IF NOT EXISTS infra_connection_verification_audit (
  id bigint(20) NOT NULL AUTO_INCREMENT,
  source_key char(64) NOT NULL,
  target_fingerprint char(64) NOT NULL,
  environment varchar(32) DEFAULT NULL,
  provider_type varchar(32) DEFAULT NULL,
  product_type varchar(64) NOT NULL,
  connectivity_status varchar(32) NOT NULL,
  reason_code varchar(64) DEFAULT NULL,
  latency_ms bigint(20) DEFAULT NULL,
  verified_at datetime(3) NOT NULL,
  reuse_expires_at datetime(3) NOT NULL,
  job_id varchar(64) DEFAULT NULL,
  initiated_by bigint(20) DEFAULT NULL,
  create_time datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_infra_verification_lookup (
    source_key, target_fingerprint, reuse_expires_at, verified_at
  ),
  KEY idx_infra_verification_trend (environment, product_type, verified_at),
  KEY idx_infra_verification_cleanup (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS infra_resource_catalog (
  id bigint(20) NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  catalog_origin varchar(16) NOT NULL COMMENT '目录来源标识（REAL/E2E，e2e profile 下为 E2E）',
  resource_key char(64) NOT NULL COMMENT '资源唯一键（哈希，不暴露真实坐标）',
  source_key char(64) NOT NULL COMMENT '来源唯一键（哈希）',
  provider_type varchar(32) NOT NULL COMMENT '提供商类型',
  environment varchar(32) NOT NULL COMMENT '环境（dev/qa/uat/prod）',
  region_id varchar(128) DEFAULT NULL COMMENT '区域 ID',
  product_type varchar(64) NOT NULL COMMENT '产品类型（MYSQL/REDIS/KAFKA 等）',
  resource_type varchar(64) NOT NULL COMMENT '资源类型（TABLE/TOPIC 等）',
  resource_name varchar(512) NOT NULL COMMENT '物理资源名',
  logical_resource_name varchar(512) DEFAULT NULL COMMENT '逻辑资源名（分片归组后）',
  logical_family_key char(64) DEFAULT NULL COMMENT '逻辑族键（同族分片归组）',
  logical_identity char(64) GENERATED ALWAYS AS (coalesce(logical_family_key, resource_key)) STORED NOT NULL COMMENT '逻辑身份键（跨环境同逻辑资源归组）',
  structure_fingerprint char(64) DEFAULT NULL COMMENT '结构指纹（哈希）',
  shard_pattern varchar(32) DEFAULT NULL COMMENT '分片模式（NUMERIC_SLOT/MONTH/DAY/PHYSICAL_ONLY）',
  parent_path varchar(1024) DEFAULT NULL COMMENT '父级路径（库/命名空间）',
  registration_alias varchar(128) DEFAULT NULL COMMENT '注册别名',
  instance_id varchar(256) DEFAULT NULL COMMENT '实例 ID',
  instance_name varchar(256) DEFAULT NULL COMMENT '实例名',
  namespace_id varchar(128) DEFAULT NULL COMMENT '命名空间 ID',
  namespace_name varchar(256) DEFAULT NULL COMMENT '命名空间名',
  config_group varchar(128) DEFAULT NULL COMMENT '配置分组',
  data_id varchar(256) DEFAULT NULL COMMENT 'Nacos Data ID',
  safe_attributes json NOT NULL COMMENT '可安全展示属性（JSON）',
  active tinyint(1) NOT NULL DEFAULT 1 COMMENT '是否在目录中生效（软删标记）',
  consecutive_missing_count int(11) NOT NULL DEFAULT 0 COMMENT '连续扫描缺失次数（驱逐依据）',
  first_seen_at datetime NOT NULL COMMENT '首次发现时间',
  last_seen_at datetime NOT NULL COMMENT '最近发现时间',
  last_verified_at datetime DEFAULT NULL COMMENT '最近验证时间',
  create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  update_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_infra_resource_catalog_origin_resource (catalog_origin, resource_key),
  KEY idx_infra_resource_catalog_origin_source (catalog_origin, source_key),
  KEY idx_infra_resource_catalog_origin_group (catalog_origin, product_type, resource_type, resource_name(191), parent_path(191)),
  KEY idx_infra_resource_catalog_origin_environment (catalog_origin, environment, product_type, resource_type),
  KEY idx_infra_resource_logical_family (catalog_origin, active, product_type, resource_type, logical_family_key),
  KEY idx_infra_resource_logical_name (catalog_origin, active, logical_resource_name(191)),
  KEY idx_infra_resource_logical_identity (catalog_origin, active, logical_identity)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS infra_resource_scan_state (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    catalog_origin VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '目录来源标识（REAL/E2E，e2e profile 下为 E2E）',
    source_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '来源唯一键（哈希）',
    locator_connection_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '定位器连接 ID（哈希）',
    locator_source_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '定位器来源键（哈希）',
    locator_config_format VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '定位器配置格式',
    locator_category VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '定位器连接分类',
    status VARCHAR(16) NOT NULL COMMENT '扫描状态（SUCCESS/PARTIAL/FAILED）',
    error_code VARCHAR(64) NULL COMMENT '扫描错误码',
    error_summary VARCHAR(512) NULL COMMENT '扫描错误摘要（脱敏安全信息）',
    last_attempt_at DATETIME NULL COMMENT '最近扫描尝试时间',
    last_success_at DATETIME NULL COMMENT '最近扫描成功时间',
    duration_millis BIGINT NULL COMMENT '扫描耗时（毫秒）',
    resource_count INT NULL COMMENT '扫描产出资源数',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_infra_resource_scan_state_origin_source (catalog_origin, source_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='基础设施资源目录扫描状态';

CREATE TABLE IF NOT EXISTS infra_resource_structure_snapshot (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    catalog_origin VARCHAR(16) NOT NULL COMMENT '目录来源标识（REAL/E2E，e2e profile 下为 E2E）',
    resource_key CHAR(64) NOT NULL COMMENT '资源唯一键（哈希；关联 infra_resource_catalog.resource_key）',
    environment VARCHAR(32) NOT NULL COMMENT '扫描来源环境（dev/qa/uat/prod）',
    structure_fingerprint CHAR(64) NULL COMMENT '结构指纹摘要（哈希）',
    schema_version INT NOT NULL DEFAULT 1 COMMENT '结构快照版本号（递增）',
    ddl MEDIUMTEXT NULL COMMENT '原建表 DDL 文本',
    columns_json JSON NULL COMMENT '字段元数据数组（JSON）',
    indexes_json JSON NULL COMMENT '索引元数据数组（JSON）',
    table_comment TEXT NULL COMMENT '下游表注释',
    materialized_view_text MEDIUMTEXT NULL COMMENT '物化视图定义文本',
    captured_at DATETIME NOT NULL COMMENT '结构采集时间',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_infra_resource_structure_version (catalog_origin, resource_key, schema_version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='基础设施资源结构快照';

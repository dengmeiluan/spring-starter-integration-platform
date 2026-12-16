-- ============================================================================
-- V3__platform_link.sql
-- 平台链接表：团队共享的公司内部平台跳转入口与凭据（手动维护数据域，
-- 与 Provider 扫描数据域无关）。密文列为 AES-GCM Base64，密钥来自宿主配置
-- infrastructure.platform-link.secret-key，永不落明文。
-- 幂等设计：CREATE TABLE IF NOT EXISTS，与 V2 同一惯例。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_platform_link (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    platform_group VARCHAR(64) NOT NULL COMMENT '平台分组（hermes/loki/sonar 等，自由文本）',
    link_name VARCHAR(128) NOT NULL COMMENT '条目名（如 Hermes 大盘-QA）',
    environment VARCHAR(32) NOT NULL DEFAULT '' COMMENT '环境（qa/uat/prd；无环境语义留空）',
    url VARCHAR(512) NOT NULL COMMENT '跳转地址（仅 http/https）',
    account VARCHAR(128) NULL COMMENT '账号（可空：SSO 类平台无独立凭据）',
    secret_cipher VARCHAR(1024) NULL COMMENT '密码密文（AES-GCM Base64；永不直出）',
    remark VARCHAR(512) NULL COMMENT '备注',
    sort_no INT NOT NULL DEFAULT 0 COMMENT '组内排序号',
    created_by VARCHAR(64) NULL COMMENT '创建人（审计上下文用户名）',
    updated_by VARCHAR(64) NULL COMMENT '最近修改人',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
        ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除标记（0=正常 1=已删）',
    PRIMARY KEY (id),
    KEY idx_infra_platform_link_group_env (platform_group, environment, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='Infrastructure manually maintained platform links';

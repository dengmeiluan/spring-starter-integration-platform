-- ============================================================================
-- V19__unified_search_resource_source_keys.sql （PostgreSQL / PolarDB pg_search 方言）
-- 2026-11-21 波8 R166 B4：统一搜索 RESOURCE 分区放行的前置——行级授权判据列。
-- 同日 2.0.109 首发事故后定稿为 **DDL-only**：存量回填不进启动迁移（见下）。
--
-- 背景（沿 V11 文件头与 InfrastructureUnifiedSearchService#searchableObjectTypes
-- javadoc 的「RESOURCE 刻意不放行」判例）：infra_unified_search_doc 的 RESOURCE
-- 分区是 catalog_origin + active 整表投影，没有 source_key 维度——放行它等于让
-- 命令面板绕过资源侧唯一的行级授权（allowedCatalogScope → source_key 半连接）。
-- 本迁移给 RESOURCE 行补上「该逻辑组全部活跃位置所在 source_key 集」，查询侧以
-- source_keys && 授权集（数组求交）做与资源主查询 TrustedLocationExists 等价的
-- 行级过滤，判据不满足的**单行**被丢弃（fail-closed 行级，而非整组放行/丢弃）。
--
-- 为什么是 TEXT[] 数组而不是单列：一个逻辑资源组可横跨多个来源位置（多源接入的
-- 正常形态），行级可见性 = 「任一位置的 source_key 被授权」。单列只能存一个 key，
-- 存哪个都会把「经另一来源可见」的行误判为不可见（fail-closed 方向的假阴性）。
--
-- ⚠ 为什么本迁移不含存量回填（2.0.109 首发事故判例）：对 infra_resource_catalog
-- （百万行级 + 高死元组膨胀）按 logical_identity 做不分区段的 UPDATE...GROUP BY，
-- 空闲库实测 >30s，必撞连接级 statement_timeout=5000（InfrastructureDataSourceConfig
-- 连接 options 对 Flyway 连接同样生效）→ FlywayMigrateException → 应用启动失败。
-- 存量 RESOURCE 行保持 NULL：查询侧对 NULL 行判 false 丢弃（fail-closed），判据
-- 由既有分区重算路径（索引友好相关子查询 + 维护路径超时豁免）自然补齐。
-- 律：带数据回填的迁移上产线前必须真库 EXPLAIN ANALYZE；迁移/维护路径缺
-- SET LOCAL 超时豁免不得进启动链。
--
-- 幂等：ADD COLUMN IF NOT EXISTS 天然幂等；锁等待受连接级 statement_timeout
-- 约束——等锁超时即干净回滚，不留半截 schema。
-- ============================================================================

ALTER TABLE infra_unified_search_doc
    ADD COLUMN IF NOT EXISTS source_keys TEXT[] NULL;

COMMENT ON COLUMN infra_unified_search_doc.source_keys IS 'RESOURCE 行的行级授权判据：该逻辑组全部活跃位置的 source_key 集（仅 RESOURCE 分区有值；查询侧与调用者授权 source_key 集求交，NULL=旧行无判据按 fail-closed 丢弃，由分区重算路径补齐）';

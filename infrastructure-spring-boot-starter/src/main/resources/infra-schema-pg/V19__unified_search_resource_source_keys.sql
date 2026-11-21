-- ============================================================================
-- V19__unified_search_resource_source_keys.sql （PostgreSQL / PolarDB pg_search 方言）
-- 2026-11-21 波8 R166 B4：统一搜索 RESOURCE 分区放行的前置——行级授权判据列。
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
-- 存量回填：按 logical_identity 聚合 infra_resource_catalog 活跃位置的 source_key。
-- 不按 catalog_origin 过滤是刻意的：source_key = sha256(源坐标)（V7 单射），同坐标
-- ⇒ 同 key ⇒ 同授权（allowedCatalogScope 本就按坐标判定，与 origin 无关）；不同
-- origin 的不同坐标哈希天然不相交，不会引入越权可见性。无活跃位置的旧行保持
-- NULL——查询侧对 NULL 行判 false（丢弃），下次分区重算自然补齐。
--
-- 幂等：ADD COLUMN IF NOT EXISTS + 回填 UPDATE 天然幂等（重复执行写同值）。
-- ============================================================================

ALTER TABLE infra_unified_search_doc
    ADD COLUMN IF NOT EXISTS source_keys TEXT[] NULL;

COMMENT ON COLUMN infra_unified_search_doc.source_keys IS 'RESOURCE 行的行级授权判据：该逻辑组全部活跃位置的 source_key 集（仅 RESOURCE 分区有值；查询侧与调用者授权 source_key 集求交，NULL=旧行无判据按 fail-closed 丢弃）';

-- 存量回填（幂等）：RESOURCE 行按 object_key=logical_identity 对齐活跃位置聚合。
UPDATE infra_unified_search_doc u
SET source_keys = s.keys
FROM (
    SELECT c.logical_identity AS identity, array_agg(DISTINCT c.source_key::text) AS keys
    FROM infra_resource_catalog c
    WHERE c.active = true
    GROUP BY c.logical_identity
) s
WHERE u.object_type = 'RESOURCE'
  AND u.object_key = s.identity;

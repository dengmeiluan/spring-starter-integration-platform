-- ============================================================================
-- V16__connection_search_doc_scope_columns.sql  （PostgreSQL / PolarDB pg_search 方言）
-- Plan2-C0：给检索投影表补齐「筛选范围 KPI 聚合」所需的六个提升列，让
-- scopeSummary 从「整范围读回 2000 行逐行解 detail_json」下推为一条条件聚合 SQL。
--
-- 为什么需要这一条（性能可验证边界 §2.3(a)）：scopeSummaryOf 现状是分页取完本页后
-- 再发一条 selectPage(0, total) 把**整个筛选范围**读回来逐行水合 VO，只为算五个数；
-- LRU 缓存键含 where——用户每换一个筛选组合就付一次冷读。Plan 2 的 chips/命令面板
-- 恰恰会拉高筛选组合变化频率，两者直接冲突。四个聚合谓词依赖 detail_json 独有的
-- stale / accessMode / allowedActions / permissionProofStatus（现状投影表没有这些列），
-- 纯 SQL 下推必须先把它们提升为投影列。
--
-- 六列语义（与 toConnectionVO 消费的 record_json 字段一一对应，由 toConnDoc 原样提升）：
--   stale                    旧快照标记（记录行 isStale）
--   access_mode              访问模式（READ_WRITE/READ_ONLY/QUERY_ONLY/METADATA_ONLY/RESTRICTED）
--   permission_proof_status  权限验证结论（PROVEN_OBSERVE_ONLY / PROVEN_READ_WRITE / ...）
--   allowed_actions_csv      动作闭集逗号连接（COPY_CONNECTION,REVEAL_SECRET,VERIFY_CONNECTION,...）
--   has_copyable             复制通道开放：allowedActions 含 COPY_CONNECTION 且 copyFormats 非空
--   has_revealable           显示通道开放：allowedActions 含 REVEAL_SECRET 且 revealFields 非空
--   has_copyable/has_revealable 是「动作 + 非空集合」的合取，单列为的是聚合 SQL 不必
--   对两个 JSON 集合做存在性判断——集合本身仍留在 detail_json，投影只记结论。
--
-- 谓词镜像纪律（沿用 2.0.32）：Java 侧 isScopeDirectlyUsable/scopeSummaryOf 与
-- selectScopeSummary 的聚合谓词互为镜像，改动须双侧同步；端到端一致性由
-- InfrastructureConnectionScopeSummaryPushdownTest 钉死（直查 vs 逐行复算）。
--
-- 幂等：ADD COLUMN IF NOT EXISTS。存量：新列初始 NULL。投影表每次快照发布整表
--   DELETE+INSERT（V15 文件头同款结论），**不需要一次性回填**——迁移落地到下一次
--   快照发布的窗口里，聚合把 NULL 行按「证据不足」计数（stale 为 NULL 按 false、
--   布尔合取列为 NULL 按 false），与列表行内展示的 null 语义一致，不是新失效。
--   聚合 SQL 侧一律 coalesce 包裹，NULL 行为在两条路径上逐字同形。
--
-- 不建新索引：聚合与 selectPage 同 where（catalog_origin + snapshot_version + 下推片段），
--   现有 idx_conn_doc_filter / idx_conn_doc_health 的取舍结论（ConnectionFilterIndexBindingGuardTest）
--   对它原样成立——数百行量级下顺序扫描就是最优，加索引是纯写入税。
-- 无 DO 块 / 无存储过程：六列都是镜像列，取值域由来源字段（record_json 编码闭集）约束，
--   不在投影表重复建 CHECK——两处约束必然漂移，源对了镜子才对。
-- 方言：仅 PG 一侧（V15 文件头同款裁定：infra-schema MySQL 目录废弃保留、不再默认装配，
--   且该目录里连 infra_connection_search_doc 这张表都不存在）。
-- ============================================================================

ALTER TABLE infra_connection_search_doc
    ADD COLUMN IF NOT EXISTS stale BOOLEAN NULL;
ALTER TABLE infra_connection_search_doc
    ADD COLUMN IF NOT EXISTS access_mode VARCHAR(16) NULL;
ALTER TABLE infra_connection_search_doc
    ADD COLUMN IF NOT EXISTS permission_proof_status VARCHAR(32) NULL;
ALTER TABLE infra_connection_search_doc
    ADD COLUMN IF NOT EXISTS allowed_actions_csv VARCHAR(512) NULL;
ALTER TABLE infra_connection_search_doc
    ADD COLUMN IF NOT EXISTS has_copyable BOOLEAN NULL;
ALTER TABLE infra_connection_search_doc
    ADD COLUMN IF NOT EXISTS has_revealable BOOLEAN NULL;

COMMENT ON COLUMN infra_connection_search_doc.stale IS '旧快照标记（自 record_json stale 原样提升）；NULL=旧投影行未携带，聚合按 false 计';
COMMENT ON COLUMN infra_connection_search_doc.access_mode IS '访问模式 READ_WRITE/READ_ONLY/QUERY_ONLY/METADATA_ONLY/RESTRICTED（自 record_json 原样提升）';
COMMENT ON COLUMN infra_connection_search_doc.permission_proof_status IS '权限验证结论（自 record_json 原样提升）；生产行只有 PROVEN_OBSERVE_ONLY 计入可直接复用';
COMMENT ON COLUMN infra_connection_search_doc.allowed_actions_csv IS '后端动作闭集逗号连接（自 record_json allowedActions 提升）；聚合用边界安全 LIKE 判 VERIFY_CONNECTION';
COMMENT ON COLUMN infra_connection_search_doc.has_copyable IS '复制通道开放=COPY_CONNECTION 且 copyFormats 非空（合取结论列，聚合免查 JSON 集合）';
COMMENT ON COLUMN infra_connection_search_doc.has_revealable IS '显示通道开放=REVEAL_SECRET 且 revealFields 非空（合取结论列，聚合免查 JSON 集合）';

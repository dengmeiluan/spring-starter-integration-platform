-- ============================================================================
-- V15__connection_search_doc_health.sql  （PostgreSQL / PolarDB pg_search 方言）
-- 把 V8 加在 infra_connection_snapshot_record 上的四个健康派生列，补到检索投影表
-- infra_connection_search_doc 上。
--
-- 为什么需要这一条：V8 落地时 list/refresh 还是「全量装载快照后内存过滤」，健康列
-- 在记录表上就够了。Task 8 把 list/refresh 改成读投影表之后，records 的唯一产出点
-- 变成 toConnectionVO(doc)——而投影表一个健康列都没有，于是健康五字段在列表接口上
-- **恒为 null**，且「只看异常」拿回的是未过滤的全量。本迁移是修那条断链的第一段。
--
--   health_state       四态结论（HEALTHY/DEGRADED/BLOCKED/UNKNOWN）
--   health_reason_code 机器可读原因（沿用既有 reason_code 词表，健康时 NULL）
--   health_reason_text 人话，直接渲染到行内（健康时 NULL——健康即沉默）
--   health_next_action 结构化下一步动作码，前端据此渲染按钮
--
-- 值不在本表派生：投影是记录表的镜子，四列由发布事务内的 toConnDoc 从记录表
-- **原样搬运**（不重算）。重算会得到第二个健康口径，而两个口径必然漂移。
--
-- 索引形状与 V8 刻意不同，不要照抄 V8：
--   V8 建的是 (snapshot_id, health_state) 上的**部分索引** WHERE health_state <> 'HEALTHY'。
--   投影侧的筛选片段由 InfrastructureConnectionServiceImpl.connectionWhere 生成，形状是
--   `lower(health_state) in ('degraded','blocked')`（全维度统一走 lower(col)，见该方法注释）。
--   `lower(health_state)` 是函数表达式，**用不上建在裸列 health_state 上的索引**——
--   照抄 V8 的形状会得到一个永远不会被这条查询选中的索引。故这里建**函数索引**，
--   表达式与生成的 where 片段逐字同形；也不做部分索引：部分索引要求 PG 能证明查询谓词
--   蕴含索引谓词，而 `lower(col) in (...)` 蕴含 `col <> 'HEALTHY'` 不在 PG 的证明能力内，
--   建了同样选不中。本表单 origin 数百行量级，全量函数索引的体积代价可忽略。
--
-- 与 BM25 索引的关系：健康维度**不进** idx_conn_search_bm25。既有的八个结构化维度
-- （environment/product_type/... ）虽然列在 BM25 索引里，但生成的 where 同样是
-- `lower(col) in (...)`，走的也是普通谓词路径，不是 BM25 的 filter 路径——健康维度
-- 与它们口径一致，没有引入新的不对称。改 BM25 索引需 DROP+CREATE（重建脚本刻意只
-- DROP INDEX 不 DROP TABLE），代价远大于收益。
--
-- 幂等：ADD COLUMN IF NOT EXISTS + CREATE INDEX IF NOT EXISTS + 约束按 pg_constraint 判存。
-- 存量：新列初始 NULL。投影表每次快照发布整表 DELETE+INSERT，故**不需要一次性回填**
--   ——但「迁移落地」到「下一次快照发布」之间的窗口里，列表的健康字段仍是 null。
--   这个窗口是良性的（前端对 null 的表现 = 迁移前的现状，不是新的失效），且触发一次
--   POST /refresh 即消除；相比 V10 那次（回填与否决定 suggest 是否**全空**），此处失效
--   放大方向是收敛的，故不写回填 UPDATE。
-- 切分约束：InfrastructureSchemaScriptRunner 按「行尾分号」切语句，DO 块内部含分号，
--   故整个 DO 块压为单行——行中分号不触发切分，行尾分号收尾一条。
-- 方言：仅 PG 一侧。infra-schema（MySQL 方言）已废弃保留、不再被默认装配执行
--   （InfrastructureProperties 默认 locations = classpath:infra-schema-pg），且该目录里
--   连 infra_connection_search_doc 这张表都不存在，给它写 ALTER 是给不存在的表加列。
-- ============================================================================

ALTER TABLE infra_connection_search_doc
    ADD COLUMN IF NOT EXISTS health_state VARCHAR(16) NULL;
ALTER TABLE infra_connection_search_doc
    ADD COLUMN IF NOT EXISTS health_reason_code VARCHAR(64) NULL;
ALTER TABLE infra_connection_search_doc
    ADD COLUMN IF NOT EXISTS health_reason_text VARCHAR(512) NULL;
ALTER TABLE infra_connection_search_doc
    ADD COLUMN IF NOT EXISTS health_next_action VARCHAR(32) NULL;

COMMENT ON COLUMN infra_connection_search_doc.health_state IS '健康结论四态：HEALTHY 可直接取用 / DEGRADED 有损可用 / BLOCKED 拿不到可用配置 / UNKNOWN 未验证或不适用（自 infra_connection_snapshot_record 原样搬运）';
COMMENT ON COLUMN infra_connection_search_doc.health_reason_code IS '机器可读原因码（沿用 reason_code 词表，健康时为 NULL）';
COMMENT ON COLUMN infra_connection_search_doc.health_reason_text IS '人话说明，直接渲染到行内（健康时为 NULL——健康即沉默）';
COMMENT ON COLUMN infra_connection_search_doc.health_next_action IS '下一步动作码，前端据此渲染单个修复按钮；NONE 表示无可执行动作';

-- 取值域约束：与 V8 在记录表上的同款（列宽、取值域逐字一致）。NOT VALID 避免存量行阻塞。
DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_infra_conn_search_doc_health_state') THEN ALTER TABLE infra_connection_search_doc ADD CONSTRAINT chk_infra_conn_search_doc_health_state CHECK (health_state IS NULL OR health_state IN ('HEALTHY', 'DEGRADED', 'BLOCKED', 'UNKNOWN')) NOT VALID; END IF; END $$;

-- 「只看异常」的支撑索引：表达式与 connectionWhere 生成的 lower(health_state) 逐字同形
-- （理由见文件头「索引形状与 V8 刻意不同」）。前两列锁 selectPage/count 恒带的
-- catalog_origin + snapshot_version，与 idx_conn_doc_filter 的前缀惯例一致。
CREATE INDEX IF NOT EXISTS idx_conn_doc_health
    ON infra_connection_search_doc (catalog_origin, snapshot_version, lower(health_state));

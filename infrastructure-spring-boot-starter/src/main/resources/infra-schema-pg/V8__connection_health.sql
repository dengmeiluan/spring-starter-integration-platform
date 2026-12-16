-- ============================================================================
-- V8__connection_health.sql  （PostgreSQL / PolarDB pg_search 方言）
-- 连接健康结论派生列：把此前散落在前端 connectionsView.ts 的 9 处状态判定
-- 与 connectionCapabilities.ts 的 30+ 条人话文案，收敛为服务端单一结论。
--   health_state       四态结论（HEALTHY/DEGRADED/BLOCKED/UNKNOWN）
--   health_reason_code 机器可读原因（沿用既有 reason_code 词表）
--   health_reason_text 人话，直接渲染到行内
--   health_next_action 结构化下一步动作码，前端据此渲染按钮
-- 值由 InfrastructureConnectionHealth.evaluate 在快照轮转时计算并落库。
-- 性能动机：「只看异常」此前需全量拉回前端过滤，加 (snapshot_id, health_state)
-- 复合索引后变为一次索引扫描。
-- 幂等：ADD COLUMN IF NOT EXISTS + CREATE INDEX IF NOT EXISTS + 约束按
--   pg_constraint 判存后再加。
-- 存量：新列初始为 NULL，触发一次全量刷新（POST /refresh）后回填。
-- 对应 MySQL 侧 infra-schema/V5__connection_health.sql —— 版本号不同（两目录
--   历史进度不一致：MySQL 最高 V4、PG 最高 V7），但语义同批、列名列宽逐字一致。
--   两侧非等价之处仅两点，均因 MySQL 8.0 缺失对应能力，详见 MySQL 文件头。
-- 切分约束：InfrastructureSchemaScriptRunner 按「行尾分号」切语句，DO 块内部
--   含分号，故整个 DO 块压为单行——行中分号不触发切分，行尾分号收尾一条。
-- ============================================================================

ALTER TABLE infra_connection_snapshot_record
    ADD COLUMN IF NOT EXISTS health_state VARCHAR(16) NULL;
ALTER TABLE infra_connection_snapshot_record
    ADD COLUMN IF NOT EXISTS health_reason_code VARCHAR(64) NULL;
ALTER TABLE infra_connection_snapshot_record
    ADD COLUMN IF NOT EXISTS health_reason_text VARCHAR(512) NULL;
ALTER TABLE infra_connection_snapshot_record
    ADD COLUMN IF NOT EXISTS health_next_action VARCHAR(32) NULL;

COMMENT ON COLUMN infra_connection_snapshot_record.health_state IS '健康结论四态：HEALTHY 可直接取用 / DEGRADED 有损可用 / BLOCKED 拿不到可用配置 / UNKNOWN 未验证或不适用';
COMMENT ON COLUMN infra_connection_snapshot_record.health_reason_code IS '机器可读原因码（沿用 reason_code 词表，健康时为 NULL）';
COMMENT ON COLUMN infra_connection_snapshot_record.health_reason_text IS '人话说明，直接渲染到行内（健康时为 NULL——健康即沉默）';
COMMENT ON COLUMN infra_connection_snapshot_record.health_next_action IS '下一步动作码，前端据此渲染单个修复按钮；NONE 表示无可执行动作';

-- 取值域约束：NOT VALID 避免存量行阻塞加约束；新写入立即受约束。
DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_infra_connection_record_health_state') THEN ALTER TABLE infra_connection_snapshot_record ADD CONSTRAINT chk_infra_connection_record_health_state CHECK (health_state IS NULL OR health_state IN ('HEALTHY', 'DEGRADED', 'BLOCKED', 'UNKNOWN')) NOT VALID; END IF; END $$;

-- 「只看异常」的支撑索引：部分索引只收非健康行（248 条里通常仅个位数），
-- 体积远小于全量索引，且恰好命中前端最高频的异常筛选。
CREATE INDEX IF NOT EXISTS idx_infra_connection_record_health
    ON infra_connection_snapshot_record (snapshot_id, health_state)
    WHERE health_state IS NOT NULL AND health_state <> 'HEALTHY';

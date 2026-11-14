-- ============================================================================
-- V5__connection_health.sql  （MySQL 8.0）
-- 连接健康结论派生列，与 PG 侧 infra-schema-pg/V8__connection_health.sql 语义
-- 同批（版本号不同，因两目录历史进度不一致：MySQL 最高 V4、PG 最高 V7）。
--   health_state       四态结论（HEALTHY/DEGRADED/BLOCKED/UNKNOWN）
--   health_reason_code 机器可读原因（沿用既有 reason_code 词表）
--   health_reason_text 人话，直接渲染到行内
--   health_next_action 结构化下一步动作码，前端据此渲染按钮
-- 列名、列宽、可空性、取值域与 PG 侧逐字一致。
-- 幂等：MySQL 8.0 无 ADD COLUMN IF NOT EXISTS（V4 已实证），沿用 V4 的
--   information_schema 判存惯例，逐列 / 索引 / 约束判存后再 ALTER。
-- 切分约束：InfrastructureSchemaScriptRunner 按「行尾分号」切语句，不支持
--   DELIMITER（那是 mysql 客户端指令，JDBC 不识别），故存储过程压为单行——
--   行中分号不触发切分，行尾分号收尾一条。与 V4 同一写法。
-- 与 PG 侧的两处非等价（MySQL 缺失对应能力，非降级遗漏）：
--   ① PG 用部分索引 WHERE health_state <> 'HEALTHY' 只收异常行；MySQL 无部分
--      索引，退为 (snapshot_id, health_state) 全量复合索引。筛选结果完全一致，
--      仅索引体积更大。
--   ② PG 的 CHECK 用 NOT VALID 跳过存量校验；MySQL 无 NOT VALID，CHECK 立即
--      生效。因新列刚加、存量行一律为 NULL，而约束允许 NULL，故不会阻塞。
--      取值域本身两侧严格相同。
-- 存量：新列初始为 NULL，触发一次全量刷新（POST /refresh）后回填。
-- ============================================================================

DROP PROCEDURE IF EXISTS infra_v5_connection_health;
CREATE PROCEDURE infra_v5_connection_health() BEGIN IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'infra_connection_snapshot_record' AND COLUMN_NAME = 'health_state') THEN ALTER TABLE infra_connection_snapshot_record ADD COLUMN health_state VARCHAR(16) NULL COMMENT '健康结论四态：HEALTHY 可直接取用 / DEGRADED 有损可用 / BLOCKED 拿不到可用配置 / UNKNOWN 未验证或不适用', ADD COLUMN health_reason_code VARCHAR(64) NULL COMMENT '机器可读原因码（沿用 reason_code 词表，健康时为 NULL）', ADD COLUMN health_reason_text VARCHAR(512) NULL COMMENT '人话说明，直接渲染到行内（健康时为 NULL——健康即沉默）', ADD COLUMN health_next_action VARCHAR(32) NULL COMMENT '下一步动作码，前端据此渲染单个修复按钮；NONE 表示无可执行动作'; END IF; IF NOT EXISTS (SELECT 1 FROM information_schema.TABLE_CONSTRAINTS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'infra_connection_snapshot_record' AND CONSTRAINT_NAME = 'chk_infra_connection_record_health_state') THEN ALTER TABLE infra_connection_snapshot_record ADD CONSTRAINT chk_infra_connection_record_health_state CHECK (health_state IS NULL OR health_state IN ('HEALTHY', 'DEGRADED', 'BLOCKED', 'UNKNOWN')); END IF; IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'infra_connection_snapshot_record' AND INDEX_NAME = 'idx_infra_connection_record_health') THEN ALTER TABLE infra_connection_snapshot_record ADD INDEX idx_infra_connection_record_health (snapshot_id, health_state); END IF; END;
CALL infra_v5_connection_health();
DROP PROCEDURE infra_v5_connection_health;

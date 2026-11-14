-- 2026-09-14 GC 治理（2.0.59+）：持久化最近一次全量深扫的结构签名。
-- 重启/发版后扫描器从 scan_state 恢复签名缓存，首轮即跳过 columns/indexes 重枚举，
-- 消灭「重启后全源全量枚举」的分配风暴（prd-dm-monitor quotehub 每秒 Full GC 死亡螺旋的触发窗口）。
-- 表级指纹 sha 不落库：命中恢复时从 infra_resource_catalog.structure_fingerprint 读取。

ALTER TABLE infra_resource_scan_state
    ADD COLUMN IF NOT EXISTS structure_signature VARCHAR(64) NULL;
ALTER TABLE infra_resource_scan_state
    ADD COLUMN IF NOT EXISTS structure_signature_millis BIGINT NULL;

COMMENT ON COLUMN infra_resource_scan_state.structure_signature IS '最近一次全量深扫的结构签名 sha256（DDL 信号集，重启恢复用）';
COMMENT ON COLUMN infra_resource_scan_state.structure_signature_millis IS '结构签名对应的全量扫描完成时刻（epoch millis，UTC）';

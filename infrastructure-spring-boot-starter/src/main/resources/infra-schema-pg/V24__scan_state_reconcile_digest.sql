-- 2026-11-26（2.0.180）：目录内容摘要持久化。
--
-- 摘要此前只在内存：每次重启后的首轮扫描会把所有 4 万表库整批重写一遍，
-- 宿主 PG 被压到连 connections.list / resources.search 都 statement timeout。
-- 持久化后重启首轮即可跳过未变目录，只轻量推进 scan_state。
ALTER TABLE infra_resource_scan_state
    ADD COLUMN IF NOT EXISTS reconcile_digest VARCHAR(64) NULL;

COMMENT ON COLUMN infra_resource_scan_state.reconcile_digest IS
    '最近一次 reconcile 的资源内容摘要（SHA-256）；相同则跳过整批重写';

-- ============================================================================
-- V14__connection_resource_count.sql （PostgreSQL / PolarDB pg_search 方言）
-- 连接 → 资源关联计数物化。
--
-- 动机：详情抽屉的「在资源中心查看归属资源 · 38 项」若每次开抽屉都去
-- COUNT infra_resource_catalog（实测 95 万行量级），既拖慢抽屉又违背
-- 「抽屉首屏 0 额外请求」的预算。物化后计数随连接列表接口一并返回。
--
-- 只写 PG 一侧：InfrastructureProperties:93-96 写明默认
-- locations = classpath:infra-schema-pg，旧的 infra-schema（MySQL 方言）
-- 「废弃保留，仅供存量 MySQL 库的历史追溯，不再被默认装配执行」。
-- 简报 Files 段点名的 infra-schema/V11__connection_resource_count.sql 刻意不建
-- ——给一个不再被执行的目录新增迁移，等于为一张不存在的表维护第二套 DDL。
--
-- 主键为什么带 catalog_origin：事实表 infra_resource_catalog 按 catalog_origin
-- （REAL / E2E）分区——唯一键 (catalog_origin, resource_key)、索引
-- (catalog_origin, source_key)。只按 connection_source_key 建主键会让 E2E 夹具
-- 扫出来的资源与 REAL 的资源合并计数，且两个 origin 的重算互相覆盖。
--
-- 行级授权口径（读侧必读）：本表存的是**全量计数**，不含资源侧的行级授权裁剪。
-- 资源侧的可见性判据是 InfrastructureResourceCatalogMapper 的 TrustedLocationFilter
-- ——按每个用户的 allowedCatalogLocations 逐条比对坐标（provider/env/region/
-- instance/namespace/group/dataId/resourceType），每人一份，无法预聚合成一列数。
-- 因此这个数字只能给已经持有资源域查看权的调用者；只有连接查看权的用户拿到它，
-- 等于隔着权限边界读到资源侧的基数（与 Task 8c 把 RESOURCE 挡在统一搜索可读
-- 白名单外、V13 不做共享视图是同一处缺口）。读侧 fail-closed，见
-- InfrastructureConnectionResourceCountService。
--
-- update_time：PG 无 ON UPDATE CURRENT_TIMESTAMP 的列级等价语法，
-- 写侧每次 upsert 必须显式赋值（本文件的回填语句同样显式写）。
--
-- 幂等：CREATE TABLE IF NOT EXISTS + 回填 ON CONFLICT DO UPDATE。
-- 全部语句单行收尾——InfrastructureSchemaScriptRunner.splitStatements() 按行尾
-- 分号切分，且不认 DELIMITER。本文件无过程/DO 块。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_connection_resource_count (
    catalog_origin VARCHAR(16) NOT NULL,
    connection_source_key CHAR(64) NOT NULL,
    resource_count BIGINT NOT NULL DEFAULT 0,
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (catalog_origin, connection_source_key)
);
COMMENT ON TABLE infra_connection_resource_count IS '连接→资源关联计数物化（抽屉首屏 0 额外请求的支撑；全量计数，不含行级授权裁剪）';

-- 存量回填（幂等）。没有它，从迁移落地到「下一次资源扫描」之间整张表是空的，
-- 抽屉一律显示「0 项」——那不是「还没算出来」，是错的数字，比不显示更坏
-- （Task 7c 记过同款窗口：把「数不准」放大成「数是错的」）。
-- 资源扫描是低频重动作，这个窗口可能很长。
INSERT INTO infra_connection_resource_count (catalog_origin, connection_source_key, resource_count, update_time)
SELECT catalog_origin, source_key, COUNT(*), CURRENT_TIMESTAMP(3)
  FROM infra_resource_catalog
 WHERE active = TRUE
 GROUP BY catalog_origin, source_key
ON CONFLICT (catalog_origin, connection_source_key)
DO UPDATE SET resource_count = EXCLUDED.resource_count, update_time = EXCLUDED.update_time;

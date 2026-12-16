-- ============================================================================
-- V21__resource_note.sql （PostgreSQL / PolarDB 方言）
-- 资源 owner/备注标签：RESOURCE 行是 scanner 单向产出，用户「给这个 topic 标
-- 负责人 / 写备注」此前无处落。本表是目录事实之外**唯一的用户侧补充信息**，
-- 按 resource_key（catalog 行主键形态，sha256 hex 64）一资源一行。
--
-- 【只写 PG 一侧，不建 MySQL 对应文件】
--   与 V13__saved_view.sql 同裁定：InfrastructureProperties 默认 locations =
--   classpath:infra-schema-pg，旧 infra-schema（MySQL 方言）废弃保留、不再被
--   默认装配执行。给不再执行的目录新增迁移 = 为不存在的表维护第二套 DDL。
--
-- 【V19 判例红线：DDL-only 纯 CREATE】
--   CREATE TABLE IF NOT EXISTS 幂等，零数据回填、零大表 ALTER。无外键约束
--   （与 infra_saved_view 同款裁定：迁移按文件名字典序执行，"V21__" 排在
--   "V1__" 之前，不能依赖其它迁移建出的对象；resource_key 的存在性由
--   服务层 requirePersisted 把关——写一条孤儿 note 只是死数据，无越权面，
--   不值得为它引入跨表约束与级联裁决）。
--
-- 【一个资源一行，靠主键天然 upsert】
--   resource_key 既是主键也是唯一读形状：getByKey（detail/note 端点）与
--   getByKeys（search 列装配批量）都走主键索引，无需二级索引。读写路径
--   ON CONFLICT (resource_key) DO UPDATE 整行覆盖（owner/note/updated_by/
--   updated_at 一并重写，语义 =「当前提交的就是这份标注」）。
--
-- 【updated_at 无自动刷新，写侧必须显式写】
--   PG 无列级 ON UPDATE CURRENT_TIMESTAMP 语法（V13 同款注意点）；本表会
--   真的 UPDATE 单行，upsert SQL 显式写 CURRENT_TIMESTAMP(3)。
--
-- 幂等：CREATE TABLE IF NOT EXISTS。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_resource_note (
    resource_key VARCHAR(64) NOT NULL,
    owner_name VARCHAR(128) NULL,
    note VARCHAR(1024) NULL,
    updated_by VARCHAR(128) NULL,
    updated_at TIMESTAMP(3) NULL,
    PRIMARY KEY (resource_key)
);
COMMENT ON TABLE infra_resource_note IS '资源 owner/备注标签（用户侧补充信息；一资源一行，按 resource_key upsert 整行重写）';
COMMENT ON COLUMN infra_resource_note.resource_key IS 'infra_resource_catalog.resource_key 同形态（sha256 hex 64）；无外键，存在性由服务层 requirePersisted 把关';
COMMENT ON COLUMN infra_resource_note.owner_name IS '用户标注的资源负责人（自由文本，非身份系统外键——展示语义同平台链接 updated_by）';
COMMENT ON COLUMN infra_resource_note.note IS '用户备注（自由文本，≤1024）';
COMMENT ON COLUMN infra_resource_note.updated_by IS '最后编辑人（宿主 InfraUser#getUsername，服务层从安全上下文取，绝不来自请求参数）';
COMMENT ON COLUMN infra_resource_note.updated_at IS '最后编辑时刻；PG 无自动刷新，写侧 upsert 显式赋值';

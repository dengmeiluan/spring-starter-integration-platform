-- ============================================================================
-- V13__saved_view.sql （PostgreSQL / PolarDB 方言）
-- 常用视图：把一组筛选条件命名保存，供列表 chips 与命令面板 token 共同复用。
-- 「筛选条件可视化」这条设计线的落地——用户收窄到一个有用的视图后，能存住、能再来。
--
-- 【只写 PG 一侧，不建 MySQL 对应文件】
--   依据 InfrastructureProperties:93-96：默认 locations = classpath:infra-schema-pg，
--   旧的 infra-schema（MySQL 方言）「废弃保留，仅供存量 MySQL 库的历史追溯，
--   不再被默认装配执行」。给不再被执行的目录新增迁移 = 为一张不存在的表维护第二套
--   DDL。这是裁定而非遗漏，由
--   SavedViewMigrationTest#deprecatedMysqlDirectoryGetsNoNewMigrationForThisTable 守卫。
--
-- 【filter_json 的稳定性是这张表的全部前提】
--   由 InfrastructureSavedViewCodec 稳定序列化：维度按名升序、维度内的值升序去重、
--   空维度整个省略。不稳定的话，同一组条件编出的字节每次不同——
--   「存为常用视图」两次得到两条记录，分享出去的 URL 每次也不一样。
--   分页与排序刻意不入 filter_json：两者都不收窄结果集。排序尤其不能进——
--   一旦进去，所有存量行的编码都会变，旧行与新编码永远比不相等。
--
-- 【视图归属：私有，没有 shared 列】
--   这是裁定，不是遗漏。filter_json 里装的是环境、实例名、命名空间这些**坐标值本身**；
--   把 B 的视图给 A 看，等于告诉 A「存在一个叫 mysql-prod-core-01 的生产实例」，
--   而 A 可能对该实例的任何连接都没有查看权——与 Task 7 记过的「无连接查看权的用户
--   可枚举连接维度分布」是同一类泄露。要安全地共享，需要对**一袋筛选值**做行级授权
--   判定，本模块没有这样的判据（与 Task 8c / V12 把 RESOURCE 挡在可读白名单外是同
--   一处缺口）。简报原文的「共享给同租户其他用户」还预设了一个租户概念，本模块不存在。
--   故读写一律按 user_id 等值下推，fail-closed。将来要做共享，应在补上可判定的授权
--   判据之后再加列——那时是加列而非改语义，成本低。
--
-- 【用户维度隔离】user_id 存宿主 InfraUser#getId()（不可变数字 id）的十进制串，
--   **不存 username**：用户改名后视图会跟着名字走，名字被复用则等于把上一个人的
--   视图交给下一个人。留 VARCHAR(128) 而非 BIGINT，口径同 V12。
--
-- 【scope 取值域只有 connections，是刻意的】
--   CHECK 必须与 InfrastructureSavedViewCodec.supportedScopes() 逐字一致
--   （由 SavedViewMigrationTest 机械比对）。资源页的视图**没有**编解码器
--   （toUrlFragment 写死 #/connections?）。放宽 CHECK 却没有对应编解码器，结果是
--   能存进去、读不回来的行——用户存了个视图，打开时什么也没有。将来支持资源页视图，
--   加编解码器与放宽 CHECK 应在同一次变更里完成。
--
-- 【只有一个索引，不是漏了】
--   唯一键 (user_id, scope, name) 建出的 B-Tree 已经覆盖唯一的读形状
--   「WHERE user_id = ? AND scope = ?」——那是它的最左前缀；连
--   「ORDER BY name」也由该索引直接给出有序结果，无需额外排序。
--   再建一个 (user_id, scope) 索引是同一前缀的重复索引：零读收益，
--   却让每次写多维护一棵树。由 indexSetIsExactlyTheUniqueKeyBecauseItAlreadyCoversTheReadShape 守卫。
--
-- 【filter_json 上刻意没有唯一约束】
--   两个原因：① 它是 TEXT，PG 的 B-Tree 索引行有大小上限（约 2704 字节），
--   维度多、值长的视图会在**写入时**报错——把「存视图」变成随条件长度概率失败；
--   ② 同一组条件起两个名字是合法用法（改名过渡期）。「同一个视图存两次」这个失效模式
--   由稳定编码 + 应用侧比对 filter_json 解决，不由 DDL 兜。
--
-- 【update_time 无自动刷新，写侧必须显式写】
--   PG 无列级 ON UPDATE CURRENT_TIMESTAMP 等价语法。本表与 infra_facet_value
--   （整表 DELETE+INSERT，差异不可观测）不同：视图会被真的 UPDATE 单行（改名、
--   重新保存条件），**差异在本表是可观测的**。写侧 UPDATE 时须显式
--   SET update_time = CURRENT_TIMESTAMP(3)，否则时间戳永远停在创建时刻。
--
-- 幂等：CREATE TABLE IF NOT EXISTS。本表无外键——迁移按文件名字典序执行
--   （InfrastructureSchemaScriptRunner.resolve 的 Comparator.comparing(getFilename)），
--   "V13__" 排在 "V1__" 之前，不能依赖任何先前迁移建出的对象。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_saved_view (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    user_id VARCHAR(128) NOT NULL,
    scope VARCHAR(32) NOT NULL,
    name VARCHAR(128) NOT NULL,
    filter_json TEXT NOT NULL,
    create_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_saved_view UNIQUE (user_id, scope, name),
    CONSTRAINT chk_infra_saved_view_scope CHECK (scope IN ('connections'))
);
COMMENT ON TABLE infra_saved_view IS '常用视图（筛选条件命名保存；私有，无共享列——理由见迁移文件头）';
COMMENT ON COLUMN infra_saved_view.user_id IS '宿主 InfraUser#getId() 的十进制串；刻意不存 username（可改名可复用）';
COMMENT ON COLUMN infra_saved_view.scope IS '页面域；取值域须与 InfrastructureSavedViewCodec.supportedScopes() 逐字一致';
COMMENT ON COLUMN infra_saved_view.name IS '用户给这组条件起的名字；同用户同页面域内唯一';
COMMENT ON COLUMN infra_saved_view.filter_json IS 'InfrastructureSavedViewCodec 稳定序列化的筛选条件；不含分页与排序';
COMMENT ON COLUMN infra_saved_view.update_time IS '最后修改时刻；PG 无自动刷新，写侧 UPDATE 须显式赋值';

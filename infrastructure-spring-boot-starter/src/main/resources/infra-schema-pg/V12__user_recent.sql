-- ============================================================================
-- V12__user_recent.sql （PostgreSQL / PolarDB 方言）
-- 用户最近使用：命令面板空态的「最近使用」分区数据源。
-- 空态是命令面板最该被设计的一屏——什么都没敲时给出「待处理 / 最近使用 /
--   常用命令」三分区，决定这个面板会不会被第二次打开。本表只负责中间那一段：
--   让用户第二次打开面板时不用重新找上次用过的东西。
-- 写入时机：复制连接串、打开详情、跳转资源等**取用类**动作（不是浏览、不是搜索）。
--
-- 【只写 PG 一侧，不建 MySQL 对应文件】
--   依据 InfrastructureProperties:93-96：默认 locations = classpath:infra-schema-pg，
--   旧的 infra-schema（MySQL 方言）「废弃保留，仅供存量 MySQL 库的历史追溯，
--   不再被默认装配执行」。给不再被执行的目录新增迁移 = 为一张不存在的表维护
--   第二套 DDL。故本表没有 MySQL 侧兄弟文件，这是裁定而非遗漏
--   （由 UserRecentMigrationTest#deprecatedMysqlDirectoryGetsNoNewMigrationForThisTable 守卫）。
--
-- 【三个产品口径，都落在这张表的约束与索引上】
--   1) 同一对象重复访问 → **更新时间戳并累加计数，不追加新行**。
--      靠 uk (user_id, object_type, object_key) + 写侧 ON CONFLICT DO UPDATE。
--      少了唯一键，用户反复复制同一条连接串就会把自己的「最近使用」刷成同一个
--      对象的八行——这张表存在的理由随之消失。
--   2) 「最近」的时间窗 = **30 天**，在读侧以 last_used_at >= now()-30d 下推。
--      不做成 DDL 约束（不删旧行）：控制台的使用节奏常是「发版时碰一次」，
--      30 天≈一个发布周期；7 天会把上个迭代用过的东西全丢掉，90 天则让
--      「最近」这个标题失去意义。窗口只影响展示，不影响 use_count 的历史累计。
--   3) 每用户保留上限 = **50 行**，在写侧随每次 upsert 顺带裁尾（无需调度器）。
--      展示只取 8 条，保留 50 是留出缓冲：若保留量等于展示量，一阵一次性的点击
--      会把每天在用的对象**整行删掉**（而不只是挤出前 8 位），use_count 这个
--      平局判据也随之归零重来。50 也把单用户的行数封了顶，表不会无界增长。
--
-- 【用户维度隔离】user_id 存宿主 InfraUser#getId()（不可变数字 id）的十进制串，
--   **不存 username**：用户改名后历史会跟着名字走，名字被复用则等于把上一个人的
--   历史交给下一个人。留 VARCHAR(128) 而非 BIGINT，是为了不把「宿主用户主键必须是
--   数字」写死进 DDL；写侧仍只写数字 id，无 id 时不写。
--
-- 【读侧权限】本表跨 object_type 混排，读取必须按调用者权限裁 object_type 白名单
--   （口径与 Task 8c 的统一搜索完全一致，复用 searchableObjectTypes）。
--   「用过」不构成今天的读取权限——权限可被回收。RESOURCE 当前不在可读白名单内，
--   理由是资源侧的行级授权缺口，本表同样没有 source_key 可做行级判据。
--   因此 RESOURCE 分区目前是**只写不读**，与统一搜索同款、同一处待补。
--
-- 【写入失败降级】写本表发生在用户主操作（复制连接串、验证连通）之后，
--   失败一律吞掉并降级（见 InfrastructureUserRecentService）。历史没记上是可接受
--   的损失；把已经成功的主操作变成 500 不是。
--
-- 幂等：CREATE TABLE IF NOT EXISTS + CREATE INDEX IF NOT EXISTS。
-- 无 create_time / update_time：本表一行只有「最后一次用」这一个时间语义，
--   再加两个时间列是三个都需要维护的近义词（与 V5 两张 search_doc 的取舍同源）。
-- ============================================================================

CREATE TABLE IF NOT EXISTS infra_user_recent (
    id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY,
    user_id VARCHAR(128) NOT NULL,
    object_type VARCHAR(24) NOT NULL,
    object_key VARCHAR(256) NOT NULL,
    last_used_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    use_count BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    CONSTRAINT uk_infra_user_recent UNIQUE (user_id, object_type, object_key),
    CONSTRAINT chk_infra_user_recent_type
        CHECK (object_type IN ('CONNECTION', 'RESOURCE', 'PLATFORM_LINK'))
);
COMMENT ON TABLE infra_user_recent IS '用户最近使用（命令面板空态数据源；30 天窗口、每用户保留 50 行）';
COMMENT ON COLUMN infra_user_recent.user_id IS '宿主 InfraUser#getId() 的十进制串；刻意不存 username（可改名可复用）';
COMMENT ON COLUMN infra_user_recent.object_type IS 'CONNECTION/RESOURCE/PLATFORM_LINK，与 infra_unified_search_doc 同域';
COMMENT ON COLUMN infra_user_recent.object_key IS '对象在其自身域内的主键（connectionId/logicalIdentity/linkId）';
COMMENT ON COLUMN infra_user_recent.last_used_at IS '最后一次取用时刻；读侧按 now()-30d 下推时间窗';
COMMENT ON COLUMN infra_user_recent.use_count IS '累计取用次数；仅作 last_used_at 相同时的平局判据，不做加权衰减';

-- 读路径只有一个形状：按用户 + 时间倒序取前 N（裁尾 DELETE 的子查询同形）。
-- 只建 user_id 单列索引会让每次打开命令面板都对该用户的全部历史行重新排序。
CREATE INDEX IF NOT EXISTS idx_infra_user_recent_lookup
    ON infra_user_recent (user_id, last_used_at DESC);

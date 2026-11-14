# 资源详情 DDL 展示设计（Navicat 风格，在线拉取）

> 上游：2026-08-13 全链路性能优化（1.0.4 已发 nexus 待命，产线恢复待本波次打包）。
> 用户裁定：DDL 在线拉取（非预采集）；DDL 必须 Navicat 级完整（索引/自增/分区键全可见）；
> PG 拼装追求 pg_dump 级等价；表优先、KAFKA/ES 定义区同波。

## 背景与现状

详情抽屉「表结构」Tab 已有在线只读通道：`GET /{resourceKey}/table-metadata` →
`DatabaseResourceScanner.tableMetadata()`（`withResolvedConnection` → 只读会话 →
生产观察闸门 → `readTableMetadata`），返回字段/索引/表注释。本设计是该通道的同源延伸，
不新增端点、不新增存储、不触碰扫描链（零性能回退风险——T18 实测数字不受本波影响）。

## D1 通道与 VO

- 表 DDL **不新增端点**：`InfrastructureTableMetadataVO` 增 `ddl`（String，可空）与
  `ddlSections`（附加段：触发器/规则/RLS 等 PG 长尾巴，List<NameText>，可空）——
  随 table-metadata 一次返回。KAFKA/ES 定义区为独立懒加载端点（见 D4）。
- `InfrastructureResourceScanner.tableMetadata` 默认方法不变；`DatabaseResourceScanner`
  的 `readTableMetadata` 尾部追加 DDL 拉取：失败仅留白 + WARN（DDL 拿不到不阻断字段/索引返回——
  与现有元信息降级语义一致）。
- 防御上限：DDL 文本超 512KB 截断并置 `ddlTruncated=true`（前端标注「已截断」）。
- 安全复核：DDL 不含凭据（MySQL SHOW CREATE / PG catalog 函数均不输出口令）；审计沿用
  TABLE_METADATA action（不新增 action 类型）。

## D2 MySQL 系：SHOW CREATE TABLE 直通

- 覆盖 MYSQL / POLARDB_MYSQL（RDS 系同协议）。
- 语句：`SHOW CREATE TABLE \`schema\`.\`table\``（反引号包裹防注入/关键字冲突；
  schema/table 名来自 catalog 行，已经身份校验器约束为安全字符）。
- 返回第二列即完整 DDL：列/主键/各级索引/自增计数/外键/分区/引擎/字符集/注释全含
  （Navicat DDL 页同数据源）。
- 视图：`SHOW CREATE VIEW` 同语句兼容（MySQL 对视图同语法）——relationKind=VIEW 的
  行同样可出 DDL。

## D3 PG 系：pg_dump 级拼装器（PgDdlBuilder）

覆盖 POLARDB_POSTGRESQL / POSTGRESQL。数据源全部为系统 catalog 只读查询
（单连接顺序执行，每语句带 5s 语句超时，沿用现有会话护栏）：

| DDL 段 | 数据源 | 输出形态 |
|---|---|---|
| 列定义 | `pg_attribute`+`pg_type`+`pg_get_expr(adbin)` | `name type [DEFAULT x] [GENERATED … AS IDENTITY] [NOT NULL]`——serial 识别（default=nextval 且序列 owned_by）折叠为 `serial`/`bigserial` |
| 主键/唯一/CHECK/外键 | `pg_get_constraintdef(oid)` | `CONSTRAINT name PRIMARY KEY(...)/UNIQUE/FOREIGN KEY ... REFERENCES/ CHECK(...)` 完整文本 |
| 分区键 | `pg_get_partkeydef(relid)` | `PARTITION BY RANGE/LIST/HASH (…)` |
| 继承 | `pg_inherits` | `INHERITS (parent)` |
| 存储参数/表空间 | `reloptions`/`pg_tablespace` | `WITH (...)` / `TABLESPACE x`（非默认才输出） |
| 二级索引 | `pg_get_indexdef`（排除约束自带） | 独立 `CREATE INDEX …;` 段 |
| 注释 | `obj_description`/`col_description` | `COMMENT ON …;` 段 |
| 分区子表挂载 | `pg_partitions` 反查 | 提示段「该表为分区父表，子表 N 个」 |
| 触发器/规则/RLS | `pg_trigger`/`pg_rewrite`/`pg_class.relrowsecurity` | `ddlSections` 附加段（名称+定义文本），不进 DDL 主体 |

拼装顺序对齐 pg_dump 输出习惯：CREATE TABLE（列+表级约束+PARTITION BY+INHERITS+WITH+
TABLESPACE）→ CREATE INDEX 段 → COMMENT ON 段 → 附加段。
近似性承诺：列/约束/索引/分区/外键/注释 **100% 要素可见**；触发器/规则/RLS 以附加段
呈现（pg_dump 也把它们与表 DDL 分离）。验证手段见 D6（本地真实表对拍 pg_dump）。

## D4 KAFKA / ES 定义区（同波，独立懒加载端点）

- **懒加载语义**：点击展开才拉——不进 detail 响应（避免每次开抽屉都打 AdminClient/ES）。
  端点与 table-metadata 同模式同权限链：
  `GET /{resourceKey}/topic-config`（TOPIC）与 `GET /{resourceKey}/index-mapping`（INDEX）。
- **TOPIC 定义**＝AdminClient describeConfigs 精选白名单（retention.ms/cleanup.policy/
  min.insync.replicas/max.message.bytes 等约 10 键）+ 已有分区/副本元信息；返回
  `InfrastructureResourceDefinitionVO { definitionText }`（KV 等宽文本，前端不解析）。
- **ES INDEX 定义**＝`GET /{index}/_mapping` 返回 JSON 原文（definitionText），前端
  JSON 高亮渲染。
- 实现落点：scanner 新增 `topicConfigs(source, target)` / `indexMapping(source, target)`
  默认方法（不支持的产品抛 invalidRequest）；KafkaAdminReadOnlyProbe / ES HTTP 客户端复用。
- 这两处是「详情定义区」而非 DDL 主体，UI 上位于元信息区下方。

## D5 前端展示（Navicat 风格）

「表结构」Tab 字段结构下方新增 **DDL 卡片**：
- 等宽字体块，SQL 语法高亮（关键字/类型/字符串/注释四色——自研轻量 tokenizer，
  不引新依赖；console 已有 DSL 高亮经验但 DDL 场景独立实现，避免耦合 es-rebuild）
- 「复制 DDL」按钮（成功 toast）；`ddlTruncated` 时顶部 warning 条
- 长行换行自适应（white-space: pre-wrap——Navicat 也是软换行），无横向滚动
- PG 附加段（触发器/规则/RLS）折叠子区「附加定义」
- 拉取失败：复用 `errorPresentation` 分档错误位（诚实归因，可重试）
- KAFKA「配置」/ ES「Mapping」区同风格（JSON 走 JSON 高亮）

## D6 测试与验收

- **PgDdlBuilder 纯函数单测**（TDD 核心）：模拟 catalog 行集驱动拼装——serial 折叠、
  identity、复合主键、外键、分区键、reloptions、注释转义（单引号）、空表（仅列）
  各一条锁；变异验证（删分区段必须红）。
- **本地真实表对拍**（验收硬证据）：dev_quotehub 选 3 张 PG 真实表（含 1 张声明式分区表），
  `pg_dump --schema-only -t <table>` 输出 vs 拼装器输出做**要素级比对**（列数/约束数/
  索引数/分区键/注释逐一对等——文本级 diff 因措辞顺序不做强等）。
- MySQL 直通：mock connection 锁语句与第二列读取。
- 前端契约：DDL 卡片渲染/复制/截断标注/错误位；534 基线不回退。
- UI 实测（本地 7788）：MySQL 表 DDL + PG 分区表 DDL + KAFKA 配置区截图各一。

## 风险与对策

- **PG catalog 查询兼容性**：PolarDB 与社区 PG 的 catalog 列差（如 identity 列 10+ 才有）
  ——每段查询独立降级（段失败仅该段留白，标注「该段不可读」），不整页失败；42883 教训：
  函数签名差异走「段级降级」而非全或无。
- **大表 DDL 超长**：512KB 截断 + 标注；真实表 DDL 一般 <20KB。
- **只读语义**：全程 SELECT catalog/系统函数 + SHOW CREATE——无写；会话护栏沿用
  prepareReadOnlySession（PG SET TRANSACTION READ ONLY / MySQL 只读变量）。
- **权限**：与 tableMetadata 同一权限链（DETAIL action + 生产观察闸门）——prod 环境
  默认只读观测策略下 DDL 可见性与字段结构一致。

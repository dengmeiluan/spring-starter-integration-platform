# 基础设施检索架构重写：pg_search BM25 投影宽表 + 服务端分页 + 列表产品化（2.0.0）

- 日期：2026-08-18
- 范围：infrastructure-spring-boot-starter（2.0.0.RELEASE，破坏性）+ 内嵌 console 前端；宿主 quotehub 升级接入
- 状态：设计已与用户逐节确认（7/7 节，布局方向经浏览器 wireframe 选定 B 密度自控）

## 背景

三个交织的问题：

1. **检索慢**：资源中心 `search` 实测 9.76s、`options` 4.62s、`catalog-stats` 7.08s（quotehub 生产环境 network 面板取证）。根因：`LogicalGroupQueryEngine` 内存匹配 + Collator 排序（5.8 万逻辑组 ≈1s 仅排序）+ `authorizedGroupLocations` 逐组鉴权；stats 对 84 万物理行 GROUP BY。
2. **连接中心翻页坏 + 布局难受**：前端全量拉取（`service.list()` 返回全量快照 → 内存 `project()` 过滤 → `paginateConnections` 内存切片分页），用户实测点击页码无反应；9 列表格横向溢出（`scroll.x=2860`）、4 个状态列语义重复、分页器两轮「挤出视口」踩坑（1.0.17/1.0.18 注释）。
3. **内存检索与约束冲突**：用户明确禁止应用内存检索算法；存储底座 PolarDB PostgreSQL 已具备 pg_search 0.22.6 扩展（`pg_available_extensions()` 实测确认，配套 pg_search_etl 1.0）。

版本策略已确认：**单宿主（仅 quotehub）+ 2.0.0 激进重构**，旧表/旧契约不保留兼容层。

## 关键决策

### D1 检索底座 = PolarDB pg_search BM25（pdb.* 语法族）

阿里云 PolarDB pg_search 与社区 ParadeDB 原版 API 不同，采用 `pdb.*` 命名空间与专用操作符（文档：help.aliyun.com zh/polardb/polardb-for-postgresql/use-pg-search-for-bm25-indexes-and-query）：

| 能力 | 语法 |
|---|---|
| OR / AND 匹配 | `col \|\|\| 'a b'` / `col &&& 'a b'` |
| 词项精确（不分词） | `col === 'x'`、`=== ARRAY[...]` |
| 短语 / 短语前缀 | `col ### 'a b'` / `@@@ pdb.phrase_prefix(ARRAY[...])` |
| 正则（token 级） | `@@@ pdb.regex('pa.*')`、`pdb.regex_phrase(ARRAY[...], slop)` |
| 模糊（可带前缀） | `'x'::pdb.fuzzy(1)` / `::pdb.fuzzy(1, t)` |
| 邻近 / 范围 | `'a' ## 2 ## 'b'` / `pdb.range_term(...)` |
| 评分 | `pdb.score(<key_field>)` |
| 分词器 | `pdb.source_code`（驼峰/下划线）、`pdb.jieba`、`pdb.literal`、`pdb.ngram`、`pdb.chinese_compatible` 等 |

硬约束：**key 列必须 UNIQUE 且为索引第一列**；**每表仅一个 BM25 索引** → 检索字段必须集中于单表 → 倒逼表重构（检索投影宽表）。

### D2 架构 = 事实表 + 检索投影宽表（方案一，三选一确认）

- `infra_resource_search_doc`：一行 = 一个逻辑资源组（~5.8 万行），资源中心唯一检索入口
- `infra_connection_search_doc`：一行 = 一条最新连接事实，连接中心服务端分页 + 检索入口
- 写入：事实表写入的**同一事务** upsert 投影表（资源：reconcile 落 `infra_resource_logical_group` 处；连接：快照 BUILDING→PUBLISHED 发布事务内全量重写，288 行量级秒级完成）
- 拒绝的替代：方案二（现有表直接加 BM25——`record_json` JSONB 字段进不了 fast fields，facet 天花板低）；方案三（pg_search_etl 异步同步——检索滞后 + 运维面新增依赖）

**表设计要点**（完整 DDL 归实施计划的 V5 迁移任务）：

`infra_resource_search_doc`（UNIQUE `(catalog_origin, logical_identity)`；BM25 key_field=`id`）：

| 列组 | 列 | 用途 |
|---|---|---|
| 检索文本 | `search_text`（`::pdb.source_code`）、`name_exact`（`::pdb.literal`）、`alias_text`（`::pdb.jieba`） | BM25 三分词器分工：标识符智能切词 / 精确 / 中文 |
| fast fields | `product_type`、`resource_type`、`environments TEXT[]`、`structure_status`、`active` | BM25 索引内过滤（与 @@@ 组合） |
| 排序/展示 | `display_name`、`member_count`、`instance_count`、`parent_path`、`last_seen_at` 等 | 字典序分页与卡片展示，不再回事实表 |
| B-tree 辅助 | `idx_res_doc_sort(catalog_origin, active, product_type, resource_type, display_name, id)`、`idx_res_doc_exact(catalog_origin, name_exact)` | 纯结构化浏览分页 / EXACT / PREFIX 范围 / facets GROUP BY |

`infra_connection_search_doc`（UNIQUE `(catalog_origin, connection_id)`；同构差异列）：
- `snapshot_version`（快照锚点，验证/导出语义依赖）
- **从 `record_json` 提升为实体列**：`parse_status`、`connectivity_status`、`credential_status`、`architecture`（连接表重构关键——筛选/排序/索引不再解析 JSONB）
- `search_text`（连接名+实例+namespace+group+data_id+region 拼接）、`name_exact`、`display_name`、`last_verified_at`、`latency_ms`
- `detail_json`：抽屉展示字段按需取（列表查询不解析）

### D3 查询路由 = 确定性走 B-tree，相关性走 BM25（混合模式）

| 前端行为 | 触发 | 执行 | 排序 |
|---|---|---|---|
| 输入即搜（默认） | 关键词无特殊符号 | `search_text \|\|\| :kw` | score DESC |
| 多词全含 | 含空格 | `search_text &&& :kw` | score DESC |
| 通配符 | 含 `*` / `?` | 转义→`@@@ pdb.regex('^qa_.*bond$')` | score DESC |
| EXACT | matchMode=EXACT | `name_exact = :kw`（B-tree） | display_name ASC |
| PREFIX | matchMode=PREFIX | `name_exact >= :kw AND < :kw||'\uffff'` | display_name ASC |
| 容错 | `~` 前缀 | `\|\|\| :kw::pdb.fuzzy(1)` | score DESC |

- facet 过滤列作为 fast field 进 BM25 索引（`AND product_type=... AND 'qa'=ANY(environments)` 与 @@@ 组合）；纯结构化浏览走 B-tree
- BM25 模式：COUNT + OFFSET/LIMIT；字典序模式：`(display_name,id)` 覆盖索引 OFFSET 深翻页
- 权限：`authorizedIdentities` 白名单缓存保留（按快照版本），命中后以 `logical_identity IN (...)` 或全开不加条件下推 SQL，**不做内存逐组判定**

### D4 连接中心 API = 服务端分页 + facets 一次返回（破坏性契约）

```
GET /api/infrastructure/connections
  ?keyword=&env=&product=&status=&cred=&arch=&sortBy=&sortOrder=&pageNum=&pageSize=
→ { total, records[当前页含抽屉摘要], facets{environments,products,parseStatuses,
    credentialStatuses,architectureTypes}, snapshotVersion, sources }
```

- 一条 SQL 完成检索+筛选+排序+分页；facets 由投影表 GROUP BY 产出（288 行量级 <10ms）
- `snapshotVersion` 语义保留；验证/导出/长任务 WebSocket 通道**零改动**
- 退役：`project()` 内存过滤、前端 `paginateConnections`/`sortConnections`/`aggregateConnectionFamilyBaseline`

### D5 翻页修复 = 整块重写（非补丁）

- 分页器改**独立 antd Pagination 组件**置于表区 flex 末尾（不再作为 Table 内嵌 pagination 属性）——根治两轮「挤出视口」类问题
- 受控值 = 服务端 total + 本地 pageNum；点击→请求→骨架屏在表体（不遮分页器）→数据到后 `scrollIntoView` 回表头
- URL 同步 `page` 参数（复用资源中心 `parseLocatorQuery` 惯例）
- 实施第一步：Playwright 对现网取证复现（DOM/事件证据），根因写入实施计划防回归

### D6 前端产品化 = B 密度自控（浏览器 wireframe 四选一确认，附带探索记录）

- 保留 9 列全信息 + 工具栏：密度切换（紧凑 36px/标准 48px）、列显隐（localStorage 持久化 + 重置）、列设置计数徽章
- 冻结列：环境 + 连接名（sticky-left），横向滚动不丢上下文；底部滚动条恒可见
- 搜索（两页统一）：300ms 防抖输入即搜 + AbortController；建议下拉（`GET .../suggest?q=`，BM25 phrase_prefix，LIMIT 8，<50ms，↑↓/Enter/Esc）；语法识别（`*`→regex、`~`→fuzzy、空格→AND）+ 模式指示器；命中高亮 `<mark>`（前端渲染）；`bindSlashFocus`（按 `/` 聚焦）保留
- 状态反馈：骨架屏加载、空态二分（无结果→松动建议 vs 未配置→引导）、错误条 + 重试（沿用 offline bar 模式）
- 顶部摘要带：总数/已验证/凭据到期/失败计数 + 快照版本与刷新入口

### D7 降级与守卫 = fail-fast，不留双路径

- 启动探针：`SELECT extversion FROM pg_extension WHERE extname='pg_search'`，缺失抛 `IllegalStateException` + `CREATE EXTENSION pg_search;` 指引（沿用 starter 装配哲学）；不建 pg_trgm 兜底路径
- 投影对账：reconcile 启动校验扩展——`count(search_doc)` vs `count(logical_group)` 差异自动重灌；提供 `infra_search_rebuild.sql`（drop+recreate+重灌）
- 超时：Hikari `statement_timeout` search 2s / stats 5s / list 2s；前端超时提示
- facets 请求与列表解耦，facets 失败仅隐藏计数

## 架构

```
console（React）── 服务端分页 + URL 状态 + 输入即搜(防抖) + 密度自控布局
   │ REST：{ total, records, facets, snapshotVersion }
QueryRouter（模式路由：EXACT/PREFIX→B-tree；默认/通配符/模糊→BM25 pdb.*）
   │ 权限白名单缓存（按快照版本，SQL 内 IN 下推）
PG：事实表(范式保留) ──同事务维护──▶ 检索投影宽表 ×2（BM25 + B-tree 混合索引）
```

退役清单（零残留）：`LogicalGroupQueryEngine`、连接 `project()` 内存过滤、`paginateConnections`、`sortConnections`、`aggregateConnectionFamilyBaseline`。

性能预算（对照现状实测）：search P95<200ms（现 9.76s）· options P95<150ms（现 4.62s）· catalog-stats P95<300ms（现 7.08s）· connections 分页 P95<200ms。

## 组件分解

| 组件 | 职责 | 关键接口 |
|---|---|---|
| `InfraSearchDocMaintainer`（新） | 事实表→投影表同事务维护 + 对账重灌 | `upsertResourceDocs(batch)` / `rewriteConnectionDocs(publishedSnapshot)` / `reconcile()` |
| `SearchQueryRouter`（新） | 模式→SQL 片段路由（D3 矩阵） | `route(query) → SqlFragment`（通配符转义、fuzzy 构造、PREFIX 范围） |
| `InfrastructureResourceSearchMapper`（新） | 投影表 CRUD + BM25/B-tree 查询 + facets GROUP BY | `selectPage` / `count` / `suggest` / `groupFacets` |
| `InfrastructureConnectionQueryServiceImpl`（改） | list() 改服务端分页（读 search_doc） | 契约见 D4 |
| `InfrastructureSchemaMigrator`（扩展） | V5 迁移：建投影表 + BM25 索引 + 存量 `INSERT...SELECT` + 启动 pg_search 探针 | Flyway `infra-schema-pg/V5__search_doc_projection.sql` |
| console `useServerPagination`（新 hook） | 分页/URL/请求/AbortController 状态机 | 两页复用 |
| console `SearchBox`（新组件） | 防抖 + 建议下拉 + 语法识别 + 高亮辅助 | 两页复用 |
| console `ConnectionTable`（重写） | 密度/列显隐/冻结列/骨架屏 | localStorage 持久化 |

## 测试

1. **单元（JVM，任意环境）**：QueryRouter 模式→SQL 映射（通配符转义边界、fuzzy 语法、PREFIX 范围）、投影 upsert 幂等、DTO 契约
2. **集成（@Tag("pg-search")，PolarDB 兼容库）**：pdb.* 语法冒烟 + `EXPLAIN ANALYZE` 断言索引命中（非 Seq Scan）；本地社区 PG 不跑（paradedb.* 语法族不同）
3. **性能验收**：`w2-audit.js` 模式复用，P95 实测对照预算表，截图取证入 `docs/ux-audit/`
4. **e2e（Playwright，.e2e 基建）**：翻页（第 2/3/15/末页 + URL 断言 + 零 JS 错误）、搜索语法三形态、建议下拉键盘导航、密度/列设置持久化、冻结列滚动
5. **宿主冒烟**：quotehub 部署 2.0.0 后 `infra-baseline-test` 同款基线（登录→两页→检索→翻页）

DoD：内存检索零残留 + 预算 4/4 达标 + e2e 全绿 + quotehub 冒烟通过。

## 波次

- **W1 表与写入链路**：V5 迁移（投影表×2 + BM25 + B-tree + 存量初始化）、Maintainer 同事务维护、启动探针、对账重灌
- **W2 查询链路后端**：QueryRouter、资源 search/options/stats 切投影表、连接 list 服务端分页、suggest 接口、超时配置、退役清单删除（后端部分）
- **W3 前端产品化**：useServerPagination、SearchBox、ConnectionTable 重写（密度/列/冻结）、独立分页器、翻页 bug 现网取证（先行）与修复验证、资源中心同款组件接入、URL 状态
- **W4 验收与发布**：性能探针取证、e2e 全量、ux-audit baseline 更新、README/AGENTS 文档、2.0.0.RELEASE 发版（自检 4 步：构建/核字节/类在 jar/索引表）、quotehub 升级冒烟

## 风险对策

| 风险 | 对策 |
|---|---|
| BM25 索引不可 CONCURRENTLY 建，V5 迁移窗口锁表 | 投影表为**新表**，首次创建零锁影响；存量初始化 INSERT 后建索引；上线窗口选低峰 |
| `pdb.*` 语法与社区版差异导致本地测试盲区 | 集成测试仅认 PolarDB 兼容库（环境变量开关）；生产只读探针脚本兜底验证 |
| BM25 索引膨胀/损坏 | `infra_search_rebuild.sql` 标准作业 + 对账自动触发 |
| 字典序深翻页 OFFSET 退化 | `(display_name,id)` 覆盖索引；W2 性能探针断言深页（第 100 页）<50ms，超标则升级 keyset |
| facets 与列表数据短暂不一致 | facets 独立请求 + 前端容忍（仅计数展示用途） |
| 翻页旧根因未定 | W3 第一步 Playwright 现网取证，证据写入实施计划，重写后回归断言覆盖 |
| 快照发布事务变重（288 行全量重写） | 实测量级秒级以内；超时预算纳入 W2 探针 |

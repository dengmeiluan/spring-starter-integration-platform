# 交接文档：基础设施检索架构重写 2.0.x（pg_search BM25 投影宽表）【完整版】

> 交接时间：2026-08-20。适用对象：下一个 AI 会话 / 接手工程师。
> 本文档自足且完整——包含全部目标、约束、逐任务经验、数据口径、命令库。不依赖原会话。

---

## 一、用户目标（全部）与达成状态

原始诉求（2026-08-18 提出，逐步追加）：
1. 优化整体架构设计与底层表设计 ✅
2. 禁止内存检索算法，改用 PG 的 pg_search 插件提升检索速度 ✅
3. 配好索引，把表重构设计 ✅
4. 修复连接中心翻页点击失效 ✅
5. 优化整体页面布局交互（列表可视化，尤其连接中心列表） ✅
6. 「每类环境连接资源定位务必在本地验证完整再发布」→ 24/24 矩阵全绿（qa/uat/prod 连接+资源定位） ✅
7. 「本地还是要验证 prod 的」→ 补抓 production observation 键后 prod 资源定位验证通过 ✅
8. 「本地把所有资源都生成，方便验证分片表，确认相关表在正确 nacos 文件中」→ 定向结构迁移 + Nacos 坐标实测 ✅

**用户工作习惯**（重要）：用户会自己跑进程/改 .env（改完不告知）；用户团队并行推进（V7 source registry 是用户同事的工作线）；用户要求硬门禁式验证（验证完整才发布）；用户会授权 SSH 取产线配置。

## 二、关键事实快照

| 项 | 值 |
|---|---|
| starter 仓库 | `d:\idea_project\spring-starter-integration-platform`，分支 `feature/infra-pg-search-2.0.0`（**未合 master，合并需用户确认**） |
| 已发构件 | nexus thirdparty 现行 **2.0.7.RELEASE**（**勿用**：2.0.0/2.0.1、2.0.3；中间代际已被取代）；quotehub master 已升 2.0.7（`0af1f85`）。2.0.7=2.0.5+结构落库连接重试+增量刷盘（大库首扫内存防护） |
| 本地实例 | **7789 = 2.0.5 干净实例**（`SERVER_PORT=7789 python infra-w3-audit/run_quotehub_with_env.py`）：24/24 矩阵 + 四层审计 179/184 + suggest 修复 + **发布事务修正实测（refresh 新快照 157 与投影同事务对齐 289/289）**全过；7788 = 旧提权实例（影子 2.0.1，其连接缓存持旧版本头需过期/重启自愈，仅遗留观察用） |
| quotehub 仓库 | `D:\idea_project\quotehub`，master 已提交 `95e40df`（pom 升 2.0.1） |
| 设计/计划 | `docs/superpowers/specs/2026-08-18-infra-pg-search-rewrite-design.md` + `docs/superpowers/plans/2026-08-18-infra-pg-search-rewrite.md`（19 任务） |
| infra PG | PolarDB 16.13 + pg_search 0.22.6 已装；V1/V2/V5/V6/V7 已执行；**共享 dev 检索库**（产线 quotehub 也连它） |
| 本地实例 | quotehub 7788 运行中（`run_quotehub_with_env.py` 启动，infra 全开） |
| 测试 | starter 后端 2,555 + console 前端 600 全绿 |
| 产线现状 | quotehub.innodealing.com 仍跑 **1.0.22**（2.0.x 未部署）；产线 token 刷新 `py infra-w3-audit/w8-prod-token.py`（30 分钟有效） |

## 三、架构全解（改了什么、为什么）

### 3.1 存储层：两张检索投影宽表（V5 迁移）
- `infra_resource_search_doc`：一行=一个逻辑资源组。检索列 `search_text`（`::pdb.source_code` 分词，驼峰/下划线智能切词）、`name_exact`（`::pdb.literal` 不分词保 EXACT）、`alias_text`（`::pdb.jieba` 中文）；fast fields（product_type/resource_type/environments TEXT[]/structure_status/active）索引内过滤；`display_name` 字典序分页排序列。UNIQUE(catalog_origin, logical_identity)，BM25 key_field=id（**PolarDB 硬约束：key 列必须 UNIQUE 且索引第一列；每表只能一个 BM25 索引**）
- `infra_connection_search_doc`：一行=一条最新连接。**从 record_json 提升的实体列**：parse_status/connectivity_status/credential_status/architecture（筛选/排序/索引不再解析 JSONB）；`snapshot_version` 快照锚点（验证/导出语义依赖）；`detail_json` 抽屉展示按需取
- B-tree 辅助：`idx_res_doc_sort(catalog_origin,active,product_type,resource_type,display_name,id)` 字典序分页；`idx_res_doc_exact`/`idx_conn_doc_exact` EXACT/PREFIX；`idx_conn_doc_filter` 连接筛选
- V6：DROP 退役的 `idx_infra_logical_group_search_sort`（内存引擎遗物）

### 3.2 写入链路（无双写漂移）
- 资源：reconcile 写 `infra_resource_logical_group` 的**同一事务** upsert 投影（`InfraSearchDocMaintainer`，批 500，`@Transactional(REQUIRED)` 禁 REQUIRES_NEW）；空组删除同步 `deleteByIdentities`
- 连接：快照 BUILDING→PUBLISHED 发布事务内 `rewriteConnectionSearchDocs`（deleteByOrigin + 全量 toConnDoc + upsertBatch，288 行量级秒级）；空快照=清空投影（**实测反向实证**：空 discovery 发布 143 清掉了投影）
- 验证写回：`syncVerificationToSearchDocs`（updateVerificationColumns）同步提升列——**修复了「验证完成后列表显示旧结论」的体验回归**；失败 log.warn 不阻断（SNAP-07 失败隔离原则）
- 启动对账自愈：`LogicalGroupBootstrapChecker` 行数判异 → `rebuildProjection`（set-based INSERT…SELECT…ON CONFLICT，口径与 V5 逐字一致）→ **实测闭环**（58,681≠58,710 漂移 → 重灌 → 归一）

### 3.3 查询链路
- `SearchQueryRouter`（catalog 包，纯函数）：EXACT→`name_exact = 'kw'`（B-tree）；PREFIX→`name_exact >= 'kw' AND < 'kw'||chr(0xffff)`；默认/CONTAINS→BM25（`~`前缀→`::pdb.fuzzy(1)`；含`*?`→`pdb.regex('^转义$')`；多词→`&&&` AND；单词→`|||` OR）；Filters 五类 facet 片段（environments 是**数组列 OR 组合** `('qa'=any(environments) or ...)`）。注入面封闭：`validateLiteral` 白名单正则（字母数字/中文/`_.-/ ?*~`）预编译 Pattern；产物 `${whereSql}` 进 mapper（来源仅 Router）
- 连接侧：复用 `Router.keywordWhereOn("search_text", kw)`（BM25 语法单点维护）；结构化维度 `and lower(col) in ('v1','v2')`（**双侧 lower**：Normalizer 小写 + 片段值再 lower 兜底）；连接排序白名单 name/verifiedAt/latency（**关键词命中仍走确定性列排序——连接目录稳定性优先于 BM25 打分，与资源侧差异是有意取舍**）
- 权限：`authorizedIdentities` TTL 缓存（30s）保留；**identities.isEmpty()（无任何有权组）→ 直接返回空页不触查询**（越权修复：否则空过滤会以全库 total 泄露目录规模）；fullOpen（identities ≥ 投影总量）省略 IN 下推
- 慢接口根治：search 9.76s 的根因是逐组 `authorizedGroupLocationsByIdentity` 回表 N+1 → 改**页内 identities 一次 IN 批查**（`selectActiveByLogicalIdentities`）+ 复用 `toGroup` 装配；options（facets GROUP BY + unnest + 60s TTL 缓存**缓存键=origin+identities 排序内容**——纯 origin 键会跨权限档泄露 facets）；stats 5 聚合切投影 + 降级分支删除（投影唯一路径）
- 退役（零残留+守卫测试）：后端 `LogicalGroupQueryEngine`（266 行）+ 14 个死 mapper 方法 + 4 孤儿 XML 片段 + `InfrastructureCatalogQuery` 收敛至 origin+白名单两参数 + `memory-search-enabled` 开关删除（投影维护无条件装配）；前端 `paginateConnections`/`sortConnections`/`aggregateConnectionFamilyBaseline`

### 3.4 API 契约（2.0.x 破坏性）
- `GET /api/infrastructure/connections?pageNum&pageSize&sortBy&sortOrder&keyword&environments&productTypes&parseStatuses&credentialStatuses&architectureTypes&providerTypes&categories&connectivityStatuses` → `{total, records[当前页含抽屉摘要], facets{environments,products,parseStatuses,credentialStatuses,architectures}, snapshotVersion, sources, warnings}`
- **六维不下推**（regions/instances/namespaces/groups/accessModes/exportFormats）：服务端忽略并以 warnings 声明（`unsupportedFilterDimensionsWarning`）；前端已移除 accessModes/exportFormats 筛选 UI（其余四维本无 UI）
- HTTP 参数：`environments=qa`（单值绑 List ✓）；URL round-trip 前端参数名 `env/product/parse/connectivity/credential/architecture`（crossModuleNav 的 CONNECTION_URL_FIELDS 表驱动）
- pageNum 上限 10,000（超出 INVALID_REQUEST，对齐资源侧）；pageSize 上限 100

### 3.5 前端（console，React19+antd6+zustand）
- 连接中心整块重写：`useServerPagination` hook（受控 page+服务端 total+AbortController 取消前序+replaceState URL 同步，page=1 不落参数）+ **独立 `<Pagination>` 组件**（表区 flex 末尾，**绝不作为 Table 内嵌 pagination 属性**——翻页 bug 根因 React onChange 链路断裂的架构级规避）+ 翻页后 scrollIntoView 回表头
- 密度自控：`connectionTablePrefs.ts`（12 列定义 9 默认可见，环境+连接名 fixed left 冻结；密度 36/48px；localStorage `infra.conn.tablePrefs.v1`）；列注册表模式（columnRenderers by key）
- `SearchBox`：300ms 防抖 + 语法指示器 Tag（`parseSearchSyntax`：plain/all/wildcard/fuzzy，**与后端 Router 优先级同序** `~`>`*?`>空格）+ 建议下拉（AutoComplete + `buildSuggestionFetcher` epoch 代际守卫防在途复张）+ **Enter 守卫**（`shouldSubmitKeywordOnEnter`：建议下拉张开未导航时 Enter 按输入词提交而非回显首项——rc-select combobox 回显激活陷阱）+ handleSelect 先 clearTimeout 防选中后旧草稿覆盖 + Escape 仅 preventDefault
- `HighlightText`：分词 `<mark>`（`\s*_?~` 分隔，≥2 字符 token——中文单字不高亮是有意取舍）；两页统一 `.infrastructure-table mark` 样式
- 资源中心接入同款：suggest 真实接（`/resource-locator/suggest` phrase_prefix）+ page 参数单轨收敛（pageFromParams/pageToParams）
- console 是 **hash 路由**：本地直连 `/quotehub/infrastructure-console/index.html#/connections`（生产经宿主 SPA `/infrastructure/connections`）；auth localStorage key `quote-hub-admin-auth` 值为 **zustand persist 格式** `{"state":{"token":"..."},"version":0}`

### 3.6 守卫与降级
- `InfrastructurePgSearchGuard`（SmartInitializingSingleton）：`SELECT extversion FROM pg_extension WHERE extname='pg_search'` 缺失 fail-fast（消息含 CREATE EXTENSION 指引）；flyway/auto-ddl 双关时跳过；H2 测试基座用 pg_extension stub 通过
- `statement_timeout=5000`（Hikari options 连接级）——**风险已声明在代码注释**：波及 rebuildAllBySql/rebuildProjection/V5 回填（实测 rebuildAll 6.4s 未被掐断但大数据量有风险）；follow-up：SET LOCAL 豁免或维护独立数据源
- H2 基座兼容：探针 stub、JUnit 4/5 混存（pom 有 junit 4.13.2 但新测试全 JUnit 5，surefire 两者都能跑）

## 四、逐任务经验全记录（19 任务 × 审查发现 × 修复）

> 每任务经 implementer→spec review→quality review 双阶段审查闭环。以下是**全部审查发现与修复**（下一个迭代避免重蹈）：

**W1-Task1 V5 迁移**：
- C1（Critical）：`record_json ->> 'credentialStatus'` 键名错——codec 实际键是 `permissionProofStatus`/`architectureType`（会静默 NULL 全表凭据/架构筛选）。修复+测试反射锁键名
- origin 字面量 `'DEFAULT'` 锁定（连接体系无 origin 概念；InfrastructureCatalogOrigin 枚举 REAL/E2E 不适用）
- 多 PUBLISHED 快照防御：`DISTINCT ON (r.connection_id) ... ORDER BY published_at DESC, id DESC`
- 测试加了「BM25 索引列 ⊆ 表列」「INSERT 列 ⊆ 表列」「NOT EXISTS 守卫」交叉校验（防拼错列名在真库炸）

**W1-Task2 探针**：H2 基座 4 个现有测试真触发探针（pg_extension 表不存在）——处置：共享 h2() 辅助预建 pg_extension stub（MERGE 幂等），**不是**关 flyway 短路（会丢原测试意图）

**W1-Task3 资源投影维护器**：
- entity 用 Lombok @Data（包惯例）、lastSeenAt 用 LocalDateTime、origin 用枚举（mapper 先例）
- C1（Critical）：**独立 SqlSessionFactory 未开 mapUnderscoreToCamelCase**——`select *` + resultType 会 snake_case 静默 null！全改显式 resultMap（19 列）+ BaseColumns 显式列清单。**此坑对两个 doc mapper 都适用**
- `environments TEXT[]↔String[]` 需自建 `StringArrayTypeHandler`（`io.github.dengmeiluan.infra.typehandler`，getArray/setObject；不注册全局保持宿主隔离）
- 对账重灌从 Java 全量载入改 set-based `rebuildFromGroups`（83 万行级无界载入不可接受）+ `rebuildProjection` 同事务原子化
- 批处理测试发现「ArrayList 复用导致 ArgumentCaptor 捕获同引用」——每批 new 列表

**W1-Task4 连接投影维护器**：
- payload 坐标键是 `group` 不是 `configGroup`（codec toPayload: p.group）——与记录表 config_group 列同源
- 发布事务是两步（records BUILDING 事务 → 状态翻转 PUBLISHED 事务）；投影重写挂第二事务内 markSnapshotPublished 之后，**异常传播=发布整体回滚**（有 InOrder 测试锁）
- codec 新增 `decodeRecordAsMap`（保持唯一序列化边界）
- **范围外关键发现**：`carryOverVerification`/`updatePublishedRecordVerification` 是 **MySQL `UPDATE...INNER JOIN` 方言**（真 PG 必炸且在发布链路上）→ 改 PG `UPDATE...FROM`（唯一键消歧论证成立）+ 方言守卫测试 `updateStatementsNeverUseMysqlUpdateJoinDialect`

**W2-Task5 Router**：23 类攻击载荷注入面审计闭合（单引号/双引号/分号/`--`/`union select`/全角/unicode 转义全拒）；`indexOf("fuzzy")` 探测冗余且误判（PREFIX 模式关键词含 "fuzzy" 会错切 score 排序）→ 删除；仅 `"~"` 跳过关键词；route() 自归一；Mode 枚举 switch；预编译 Pattern

**W2-Task6 search 切投影**：
- parentPath 是旧链路真实过滤维度（骨架遗漏会静默丢「同库全部表」跳转）→ Router Filters 补第 6 维
- 权限内核逐位等价（active 复检+matchesAllowed，sameGroup 由 V1 生成列背书）
- `LogicalGroupMaintenanceService.logicalIdentityOf` 同包复用（勿复制 coalesce 逻辑——生成列变更时静默失配）
- **部署风险发现**：投影维护链受 `memory-search-enabled` 开关控制且**代码默认 false**（README 写 true 矛盾）→ Task 9 删开关
- EXACT/PREFIX 语义收窄：旧三列等值/前缀 → 新仅 name_exact（CONTAINS 三列全在 search_text 覆盖）——规格内决策

**W2-Task7 suggest/options/stats**：
- options 缓存键必须含 identities（纯 origin 键跨权限档泄露 facets）
- 缓存先 get 后 miss 才查（否则命中仍发 countByOrigin）
- suggest 投影直出（SuggestVO 仅名称/类型/计数，无位置字段）
- suggest 无 active 过滤（投影恒 TRUE，加过滤不收窄）
- statement_timeout 部署风险显式注释
- PgIT：`@EnabledIfEnvironmentVariable` 三守卫（URL/USERNAME/PASSWORD）；surefire 默认不含 *IT.java
- 本地社区 PG 测不了 pdb.*（ParadeDB 社区版是 paradedb.* 命名空间）——集成测试只认 PolarDB 兼容库

**W2-Task8 连接分页**：
- **BatchSelectionResolver 风险**：原 `resolveFiltered` 从 list() 拿全量 records——新分页契约会**静默选错集合**！改为 `cache.findSnapshot` 全量 + static matches 内存匹配（批量选择的合法内存过滤，非检索路径）
- 并发修复：pageFromProjection 原在 coordinated 锁外——并发 refresh 整 origin 投影重写会清掉旧 flight 的投影 → 误导空页；修复=投影读取进锁内（每 key 串行 +7 点查 <10ms，P95 探针待产线取证）
- pageNum 无上界 → int 溢出 → 负 OFFSET → PG 500：补 MAX_PAGE_NUM=10,000 拒绝
- 六维静默忽略无信号 → warnings 声明
- toConnectionVO 提升列覆盖（connectivity/latency/lastVerifiedAt）——「restoreRecord 同款」注释曾过度声明，已改精确描述
- QueryNormalizer 分页边界单测；MirroringDocMapper 镜像 stub（从 cache.findSnapshot 动态生成投影 docs 模拟 SQL 语义——78 存量测试零重写通过）

**W2-Task9 退役**：零误删验证（活方法白名单逐一 Grep 确认：selectAuthorizedIdentities/selectMaxLastSeenAt/selectLatestSeenAt/selectDistinctActiveIdentities/selectActiveByLogicalIdentities）；死代码面清理（keywordLike/keyword/matchMode/structureStatuses/offset/pageSize 字段 + 14 mapper 方法）；方言守卫

**W3-Task10 翻页取证**（产线 1.0.22 实测）：**根因=React 合成事件→onChange 链路断裂**——五路证据：①全量模式裸请求（无分页参数）②非 force 点击命中（排除遮挡）③MutationObserver 零记录（排除状态被覆盖）④React fiber props current=1/onChange=function/total=289 绑定完好但 handler 从未执行 ⑤「下一页」对照同样无反应。产出 `.e2e/pagination-evidence.log`（根因档案）+ S1 回归锁断言定制

**W3-Task11+12 hook/SearchBox**：前后端语法优先级严格同序（`~`>`*?`>空格）；悬空 promise 无泄漏；`lastEmittedRef` 防抖提交回环；Enter 守卫决策函数纯化可测

**W3-Task13 ConnectionTable 重写**：列注册表模式；CancelledListLoad 哨兵（aborted 静默 return 不关 loading）；`QUERY_ARRAY_FIELDS` 漏 credentialStatuses 修复（FILTER_ALL 序列化丢维）；摘要带降级为当前页口径+透明化文案（「概览细项基于当前页 N 条统计」）；selectedLoadedRecords 跨页勾选详情降级当前页近似（FILTER_ALL 走服务端兜底重解析——正确性不受影响）；连接侧 suggest V1 降级空建议（`fetchSuggestions={async()=>[]}`，后端无端点）

**W3-Task14 资源中心**：suggest 真实接入；page 参数单轨（删 parsePageNum 双轨）；Enter 语义对齐 SearchBox

**W3-Task15 退役收尾**：identityOf 同包复用；keywordLike 死字段清理；**navigated 重置缺口**（输入→↓导航→改词→Enter 会静默选中回显首项——handleInput 非空分支补重置）；epoch 代际守卫

**W4 发版+验证**：发版自检 4 步（BUILD SUCCESS/BOOT-INF=0/五类在 jar/README 索引）；deploy 成功；baseline 取证（search P95 10,162ms 与规格现状吻合）；探针 deepPage 标记未拷进结果行的 verdict bug 修复

**追加轮（每类环境验证）**：
- **生产 Bug（2.0.1）**：`appendInFilter` 产物缺 `and ` 前缀——纯结构化筛选（无 keyword）首片段裸拼 → `syntax error at or near "lower"`（位置 110=whereSql 开头）。**单测 contains 断言盲区**（keyword 片段来自 Router 自带前缀所以全测过）→ 补 `assertEquals("and lower(environment) in ('qa')", where)` 完整形态断言
- 空快照顶替链：本地无 Nacos 凭证 → list() 触发 discovery → 发布空快照（143/144/146）顶替 289 条 → 对策三层：restore 脚本（141 唯一 PUBLISHED）+ `INFRASTRUCTURE_CACHE_SECONDS=86400`（systemEnvironment 属性源优先于 yml——**环境变量能覆盖 yml 显式值**）+ runner 注入
- .env 键被用户删（NACOS 类键全没了）→「之前好好的突然不行」——排查第一步 `check_infra_flags.py`；产线配置抓取（用户授权 SSH）`fetch_prod_nacos_env.py`（22 键，排除→后含 prod 全部）
- 连接参数 `environments=qa` 曾误测为异常响应（真实原因就是 and 前缀 Bug）
- quotehub 鉴权：自签 JWT 被 tokenId 缓存校验拒（403）——必须真实登录；sys_user **status=1 才启用**（admin=0 禁用）；infra 权限菜单 100/102 绑 role **1/10**（非 admin 的 2/5）
- 性能归因：DB 层 21.97ms 达标 vs 应用层本地 685ms = C1 JIT（mvn TieredStopAtLevel=1）+ identity 白名单链路（58,710 集合构建）+ RTT 10ms×多查询；**V7 source registry（用户团队 untracked 工作线，registry 表已建 478 行）正是 identity 链路优化的正道**
- 结构快照：MySQL 94.7M 全量迁移不可行（pg8000 大载荷编码 28 分钟仅 2,907 行）→ 定向迁移 11 张关键表 341 条（`migrate_targeted_structures.py` KEY_TABLES 可扩）；top N 组陷阱（member_count 排序全是巨分片组，一组 35,211 物理分片 → MySQL IN 子查询爆炸）→ 只按表名定向
- pg8000 `run(sql, params)` 与 DDL 文本中的 `%` 冲突（语法错 near "%"）→ 转义拼值（单引号双写，数据源可信）
- PowerShell：`Set-Content -Encoding UTF8` 坏 BOM/中文（**pom.xml 曾整文件乱码，git revert 救回**）→ 改文件用 SearchReplace 工具或 `[System.IO.File]::WriteAllText` + `UTF8Encoding($false)`；内联 python 多行/含 `%`/`|||` 的字符串必被解析器毁 → 一律写脚本文件；`py` 启动器指向不存在路径（用 `python`）；`-D` 参数必须引号包裹

## 五、数据口径全表（infra PG，截至 2026-08-20）

| 表 | 行数 | 口径说明 |
|---|---|---|
| infra_resource_catalog | 953,673（active：qa 748,139/uat 204,943/prod 97） | 物理资源事实 |
| infra_resource_logical_group | 58,715 | 逻辑组（=search_doc 一一对应，对账基准） |
| infra_resource_search_doc | 58,715（qa 55,838/uat 10,824/prod 10） | BM25 投影 |
| infra_resource_structure_snapshot | 42,415 | 结构快照（MySQL 侧 94.7M 全量，PG 渐进积累中） |
| infra_resource_scan_state | 271（SUCCESS 137/PARTIAL 128/FAILED 6） | 来源扫描状态（PARTIAL=深扫未完——产线渐进补） |
| infra_connection_search_doc | 289（qa 94/uat 92/prod 103） | 连接投影（snapshot_version=`snapshot-20260820-030943-56` 即快照 141） |
| infra_connection_snapshot | 快照 141 = 唯一 PUBLISHED（289 条） | **141 是唯一 PUBLISHED；143/144/146 是本地空 discovery 的误发产物已翻 SUPERSEDED** |
| infra_resource_source_registry | 482（08-20 17:17 仍在增写） | V7 源注册表——**已随 `e7911da` 被 starter 消费**（授权 source_key 预解析 + reconcile 同事务 upsert） |

分片表（DAY 模式 58,715 组）：`send_exchange_bond_price_2021_01_06`（35,211 物理分片）、`sh_fixed_income_quote_2023_03_05`（20,449）等；点名表结构已定向迁移（bond 18/bond_basicinfo 20/bond_option 156/bond_underwriter 48/dm_bond 20/分片表 1-3 条）。
Nacos 坐标实测正确：bond_basicinfo → `qa/cn-shanghai/qa2-config-nacos/public.mysql_innodealing_conn.properties`，表注释「债券基本信息表」。

## 六、验证账本

- **功能矩阵**：`verify_env_matrix.py` **24/24 PASS**（每类环境连接[筛选/facets 一致/翻页页2 无重叠/服务端排序] + 资源定位[环境筛选/翻页] + 跨环境[BM25 mysql=41/wildcard/bond=12,918/suggest 8 条/options prod,qa,uat/stats 58,715·952,939]）
- **性能**：DB 层 EXPLAIN ANALYZE——BM25 top20 **21.97ms**（Pgsearch Base Scan+TopK+并行 2 workers）、regex 3.48ms、phrase_prefix 2.67ms、字典序深页 OFFSET 1980 31.12ms；RTT 基线 10ms；应用层本地探针 search 685ms（归因见上，**产线终验为准**）；产线基线（1.0.22）search P95 **10,162ms**
- **浏览器证据**（`.e2e/local-verify-*.png` + `local-detail-structure.png`）：连接中心翻页 URL `page=2` 同步；资源中心 bond 搜索 37 处 `<mark>` 高亮 + 12,917 结果 + 建议下拉 ×8 + 结构状态彩色标签；详情三 Tab（发现位置/表结构/扫描状态）字段+DDL 渲染；零 pageerror
- **上线序实证**：探针通过日志、V5/V6 自动迁移、对账自愈闭环（漂移→重灌→归一）、空快照清投影（发布挂钩反向实证）、新契约版本自动识别

## 七、剩余工作（按优先级）

> 2026-08-20 晚追加（资源定位准确性审计轮）：
> - **审计工具**：`infra-w3-audit/w10-locate-accuracy.py`（四层：全量不变量 / DB 成员 resource_key 锚定 detail 的位置集合精确比对 / nacos 坐标存在性 / 活库 table-metadata vs 快照列名）+ `w10-resilience-ab.py`（连接韧性 A/B，被并发登录互踢污染待重跑，需加 401 重登）。
> - **审计结论**：位置准确性通过（抽样组位置集合/环境/计数逐位一致；快照列名 vs 活库 40/40；doc≡group 58,820 全量一致）。已知边缘：member_count 存量失配（动态 12~64 组，仅影响 stats physicalCount <0.01% 与 suggest 成员数显示，自愈）；快照 0/42,418 无表注释（迁移缺口，API 端为活库实时注释，正确）。
> - **修复了三项真实缺陷**（2.0.2 的 V7 合流之外）：① suggest 的 phrase_prefix 整串单 token 缺陷（多词/含下划线前缀建议恒空；改服务侧分词传数组，DB 实证命中分片族组）② 共享 PG 杀长连接的读路径韧性（maxLifetime 30→10min + count/selectPage/locations 连接故障一次重试）③ **发版事故复盘**：2.0.3 的 suggest foreach close 属性误写 ')' 致 SQL 非法——2,557 个 mock 单测无一渲染动态 SQL 直接漏到 nexus（已标勿用）；2.0.4 修复并**新增 BoundSql 渲染级契约测试**（先红后绿，正是能拦截此类缺陷的测试层）。教训：改 mapper XML 动态 SQL 必须配渲染级验证。
> - **环境事件档案**：共享 dev PolarDB 自 13:50 起杀应用长连接（匀速 3-14 次/分 I/O error，跨两代实例/所有语句类型；同代码此前 14h 零错误；新建连接正常；多团队同库）——**环境性故障非代码缺陷**；重试对单次瞬时故障有效、对池级连续故障只是部分缓解（实测 55s 双死）；建议与 DBA/同库团队对齐根因（连接数 147+ 来自几十台机器）。产线同连此库,同款暴露。
> - **连接级全量清查（2026-08-21 凌晨，w10-connection-sweep.py，exit 0）**：289 连接逐条可达性普查（本地 TCP 直探 153 可达/101 prod 应用侧 discovery 实证/7 不可达/27 无主机信息/2 解析错）；连接坐标→资源全量 SQL 覆盖（271/289 有资源，24 个增量滞后 identity 已量化 <0.1%，产线 rebuildAll 兜底清零）；**每条有资源的可达连接 API 端到端验证 103/105 全过 0 失败**（余 2 为可达性门槛非数据原因；分片物理名/同名多组等病态名单独分类——DB 侧已证坐标成员关系正确，属 finding A 搜索排名取舍）。生成数据 DB 层性能实测：BM25+权限 EXISTS 计数 206ms、GROUPING SETS 五聚合 40.6ms、页内位置批查 25.5ms（58,837 组/95.6 万资源）；应用层 P95 因共享 PG 杀连接环境（持续 20+ 小时）膨胀至 0.5-2.9s，健康底（min）199-685ms，产线基线（1.0.22）为 P95 10.2s——产线终验为准。
> - **资源发现完整性推进（2026-08-21 终版 v3）**：三层结论——①已修两缺陷发版：**2.0.6** 结构落库连接重试（400/400 深扫中断曾被误标为凭据失败，实为 PG 杀连接）+ **2.0.7** 增量刷盘（稳定窗口百余源齐扫曾把 1G 堆推向 GC 死亡螺旋——**产线首扫大库同款炸弹已拆除**）；②「ro 账号」实测均可认证+SELECT，但多数带写授权（如 ALL ON dev-query-test.*）被只读校验器【按设计】拒绝——**清零动作=各库 owner 换发严格 SELECT-only 账号**；③其余：43 prod 观察模式（产线部署天然放开）、2 VPC、渐进轮次。终版明细：`w10-completeness-report.txt`（ade40e7）+ PG 杀连接 21h 小时级时间线（`w10-pg-killer-timeline.txt`，DBA 排查输入）。nexus 现行 **2.0.7**（quotehub `0af1f85`）。
> - **~~双实例互搏事件~~（已解决 2026-08-21 上午）**：7788（旧提权实例，带 2.0.5 前发布缺陷代码）曾每小时破坏共享库连接快照 PUBLISHED 状态、7789 自动修复——整夜循环。**用户已终止 7788**（端口确认无监听）；终态修复：快照 173 PUBLISHED（289 条）+ 投影对齐 + 服务正常（qa=94），状态现已稳定。
> - **发现 A（设计 follow-up）**：物理分片名搜索（如 send_exchange_bond_price_2021_01_06）经 Router 默认 `|||` OR + display_name 字典序分页,族组虽 BM25 得分第一但排在第 ~100 页——建议评估关键词命中时按 score 排序或加 EXACT 通道。

1. **产线部署 2.0.4.RELEASE**（✅ nexus 已发；✅ quotehub master 已升 2.0.4 `67a8ee5`；✅ 本地 7789 实例 2.0.4 四层审计 179/184 + suggest 修复实测通过——唯一未过项为发现 A 的 5 个物理名可见性,已定性设计取舍。**勿部署 2.0.0/2.0.1/2.0.3**）。产线部署 SOP：`quotehub/docs/handoffs/2026-08-19-infra-2.0.0-upgrade.md`（版本号按 2.0.4 读）→ 一键验收：
   ```
   py infra-w3-audit/w8-prod-token.py   # 刷产线 token
   py infra-w3-audit/w9-perf-budget.py http://quotehub.innodealing.com/quotehub --token-file infra-w3-audit/prod-token.txt
   node infrastructure-spring-boot-starter/.e2e/search-rewrite.spec.cjs http://quotehub.innodealing.com/quotehub <token>
   ```
   （e2e 首跑需校准 S3 suggest/S7 facets 选择器；探针自动判 2.0.x）
2. **分支合并** `feature/infra-pg-search-2.0.0` → master（用户确认后）
3. ~~V7 source registry 合流~~ **已完成并提交 `e7911da`**（08-19 晚实现、08-20 验证、本会话提交）：检索四路径权限改为 registry 预解析 source_key + EXISTS 半连接下推（identity 全集物化退役，实测 600-900ms→143ms）；reconcile 同事务 upsertSourceRegistry；另含 **infrastructureTransactionManager 修正**（历史 @Transactional 落宿主 MySQL 管理器致 PG autocommit、rebuildProjection 曾清空投影表 58328→0）与 **SET LOCAL 120s 维护超时豁免**（债务清单 High 项）。V7__source_registry.sql 随该提交入库（此前误标为用户团队文件——实为本线产物）
4. **债务清单**：连接侧 suggest 端点；selectedLoadedRecords 精确化；V2→V6 死索引新装浪费；prod 资源定位在 prod 开关全开后的全量验证（当前观察模式 10 组是预期）；ResourceSearchPgIT 尚未覆盖 V7 新 SQL（statsAggregate/EXISTS/SET LOCAL——本地实例已实战验证，PgIT 补齐是 nice-to-have）
5. **清理**：临时账号 `infra_local_verify`（SQL 见操作卡）；本地 java 进程（run_quotehub_with_env 启动的）；本地仓影子 2.0.1（发 2.0.2 后可删 2.0.1 目录重新从 nexus 解析，或保留无碍）

## 八、本地验证环境操作卡（命令级）

```powershell
# 启动本地 quotehub（唯一正确方式——勿直接 mvn spring-boot:run，缺 env 会空 discovery 顶替快照）
cd d:\idea_project\spring-starter-integration-platform
python infra-w3-audit/run_quotehub_with_env.py   # 后台运行；注入 infra 开关/产线 Nacos 配置/24h 缓存

# 登录（真实登录——自签 JWT 会被 tokenId 缓存校验 403 拒绝）
# 账号 infra_local_verify / Infra2.0Verify#2026（POST /quotehub/api/auth/login）
# token 落盘 infra-w3-audit/local-token.txt（30 分钟过期，过期重登）

# 每类环境 24 项矩阵
python infra-w3-audit/verify_env_matrix.py

# 性能探针（budget 模式 / --baseline 基线模式）
python infra-w3-audit/w9-perf-budget.py http://localhost:7788/quotehub --token-file infra-w3-audit/local-token.txt

# PG 只读探针 / 单查
python infra-w3-audit/infra_pg_probe.py [--sql "SELECT ..."]

# 快照被空 discovery 顶替时恢复（141=289 条 PUBLISHED 唯一）
python infra-w3-audit/restore_snapshot_141.py
python infra-w3-audit/ensure_single_published.py

# 资源完整度盘点 / MySQL 侧结构核查 / RTT+BM25 基线
python infra-w3-audit/resource_completeness.py
python infra-w3-audit/check_mysql_structures.py
python infra-w3-audit/pg_latency_baseline.py

# 定向结构迁移（KEY_TABLES 清单在脚本头，可扩）
python infra-w3-audit/migrate_targeted_structures.py

# 产线配置抓取（用户已授权 SSH；值落 prod-nacos-env.txt 不打印不入库）
python infra-w3-audit/fetch_prod_nacos_env.py
python infra-w3-audit/fetch_prod_production_keys.py

# UI 取证（console hash 路由直连）
node infrastructure-spring-boot-starter/.e2e/local-verify-shots.cjs http://localhost:7788/quotehub <token>
node infrastructure-spring-boot-starter/.e2e/local-detail-structure.cjs http://localhost:7788/quotehub <token>

# starter 测试（PowerShell -D 参数必须加引号！）
cd infrastructure-spring-boot-starter
mvn -o "-Dconsole.build.skip=true" test          # 快速（跳前端构建）
mvn clean deploy                                  # 发版（完整含 console 构建）
cd console && npm test && npx tsc --noEmit && npm run build
```

## 九、约束与红线（必须遵守）

- **Maven**：仓根无 pom（有意设计，勿建聚合 pom）；必须 `cd infrastructure-spring-boot-starter`；离线 `-o`（父 pom 在 D:\mvn_repository，非 ~/.m2）
- **版本**：`x.y.z.RELEASE`（nexus 拒其他形态）；`spring-boot-maven-plugin` 的 `<skip>true</skip>` 勿删（fat jar 害宿主）；发版自检 4 步
- **Secret**：不读不打印 quotehub `.env` 与 `prod-nacos-env.txt`（gitignored）；DB 只走 `db_tool.py`/`infra_pg_probe.py` 通道；数据库操作例外条款仅限这些工具
- **共享库纪律**：infra PG 是共享 dev 检索库——写操作（快照状态/投影）必须可恢复（restore 脚本）；quotehub MySQL dev 库同谨慎（临时账号可删）
- **PowerShell 地雷**：编码（见经验）；`&&` 不支持（用 `;`）；含 `%`/`|||`/多行引号的内联代码必坏——写脚本文件
- **starter 契约现状**：InfrastructureCatalogQuery 仅 origin+whitelist；连接 list 分页契约；六维不下推+warnings；memory-search 开关已删；`*.ps1` 用 CRLF（.gitattributes 已定）
- **不越界**：V7/用户工作线的 untracked 文件（V7__source_registry.sql、es-rebuild 的 WorkbenchLayout 等）**不要动**——动手前与用户对齐

## 十、文件地图

**Pg-search 集成测试**（唯一无法在本地社区 PG 跑的东西）：`ResourceSearchPgIT` 需环境变量 `INFRA_PG_SEARCH_TEST_URL / INFRA_PG_SEARCH_TEST_USERNAME / INFRA_PG_SEARCH_TEST_PASSWORD`（PolarDB 兼容库、已跑 V1-V7 迁移）；未设时自动 SKIP；surefire 默认不含 `*IT.java`，显式跑：`mvn -o "-Dtest=ResourceSearchPgIT" "-Dconsole.build.skip=true" test`。

**工作区 untracked 文件归属**（勿混淆）：
- 用户/团队工作线，**勿动**：`es-rebuild-spring-boot-starter/console/src/components/{WorkbenchLayout,FocusableSurface}.vue` 及其 `__tests__/workbenchLayout.spec.ts`（该测试有 1 个已知 Escape 焦点用例失败，与本线无关）。（`V7__source_registry.sql` 曾列于此，实为本线产物，已随 `e7911da` 提交入库）
- 本线运行产物，可清理：`infra-w3-audit/{prod-token.txt,local-token.txt,prod-nacos-env.txt,w9-perf-budget.json,w9-perf-budget-baseline.json}`（前三个含敏感值已 gitignore）、`infrastructure-spring-boot-starter/t18-*.log`、`.e2e/*.png`（截图证据，.gitignore 已排除）

```
docs/superpowers/specs|plans/2026-08-18-infra-pg-search-rewrite*.md   设计+计划（19 任务全文）
docs/HANDOFF-infra-2.0-rewrite.md                                     本文档
quotehub/docs/handoffs/2026-08-19-infra-2.0.0-upgrade.md              部署 SOP
infra-w3-audit/                                                        全部验证工具（见操作卡）
infrastructure-spring-boot-starter/.e2e/                               取证与 e2e 脚本
infrastructure-spring-boot-starter/src/main/resources/infra-schema-pg/ V1/V2/V5/V6/V7（V7 随 e7911da 入库，registry 建表+存量回填）
infrastructure-spring-boot-starter/src/main/resources/infra-rebuild/   BM25 重建 SOP SQL
```

## 十一、一句话现状

**代码全链完成：V7 权限下推 + 连接韧性 + suggest 分词修复 + 连接快照发布事务修正（`796bde5`）已发版 **2.0.5.RELEASE**（nexus 现行），quotehub master 已升 2.0.5（`51cb840`）。终局验证：7789(2.0.5) 24/24 矩阵 + 四层审计 179/184（唯一未过项=物理分片名搜索深排，定性设计取舍 + follow-up）+ refresh 发布事务实测对齐。下一步 = 产线部署 2.0.5 + 一键验收 → 分支合并（用户确认）；环境事件（共享 PG 13:50 起杀长连接，跨团队影响）与 DBA 对齐。**

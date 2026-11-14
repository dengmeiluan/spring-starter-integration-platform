# Plan 1 性能验收：能验与不能验的边界

**生成时间**：2026-08-28
**范围**：Plan 1（infra 控制台后端重塑）Task 12
**结论前置**：**本仓库产不出「性能基线」。** 它产得出的是**结构性验收**——索引覆盖、无 N+1、往返定额。
延迟数字、执行计划、pg_search 打分开销**一条都没有实测**，也**原理上无法在此实测**。

---

## 0. 为什么没有 `2026-08-25-plan1-perf-baseline.md`

Task 12 的简报要求落一份基线文档，格式是「预算 | 实测 p95 | 达标/未达标」的表。**本任务刻意不产出它。**

理由不是做不到，是**做出来就是假的**：

- 本仓库**没有生产数据、没有可连的真库**（PolarDB / PG 均不可达）。简报 Step 1 的三段 `curl`
  需要一个「具备真实快照数据」的运行环境，Step 2/3 的 `psql EXPLAIN ANALYZE` 需要 `$INFRA_PG_URL`。
  两者今天都不存在。
- 一份填着「待测」或填着 H2 上跑出来的数字、但长着「达标」表格的文档，**比没有文档更坏**：
  简报自己写着「任一项未达标不得进入 Plan 2」——那意味着这张表会被当作放行凭据。
  一张假的放行凭据会让人以为验过了。

**所以本文替代它**：逐条写清哪些性能属性已经被机械守卫锁住（可复跑、有变异证据），
哪些只能靠真库冒烟（写清验什么、怎么验、判据）。**真库冒烟做完之后**，那份基线文档才该被写出来，
且应引用本文第 3 节的清单作为它的验收项。

---

## 1. 已被机械守卫覆盖的性能属性

下表每一条都**可复跑**，且都做过变异检查（故意改坏实现确认变红，随即恢复）。

| # | 性能属性 | 守卫 | 变异证据 |
|---|---|---|---|
| 1 | **下推谓词与索引表达式逐字同形**——每个下推维度要么有同形索引，要么被显式声明「今天没有」 | `ConnectionFilterIndexBindingGuardTest`（5 例） | 删掉 `idx_conn_doc_health` 整行 → 5 中红 3 |
| 2 | **连接列表整页往返数与页内行数无关**（N+1 的通用探测：逐名计次，1 行页 vs 50 行页两份计数表必须逐字相等） | `ConnectionServerPageTest#theListPathIssuesTheSameRoundTripsForAOneRowPageAndAFiftyRowPage` | 见 §1.1 |
| 3 | **一次 `list` 的往返预算 = 9 条，逐方法写死** | `ConnectionServerPageTest#theListPathRoundTripBudgetIsSpelledOutPerMapperMethod` | 见 §1.1 |
| 4 | **资源计数整页一把 `in (...)`，且带本页全部 id** | `ConnectionServerPageTest#theWholePageIsCountedInOneBatchCallCarryingEveryConnectionId`（Task 11b） | 把批量调用改成逐行 → 红 |
| 5 | **facet 值域重算：写入次数与记录数、与产出行数都无关** | `SidePathRoundTripScalingGuardTest#facetRebuildWritesOnceNoMatterHowManyRecordsAndFacetRowsItProduces` | `batchInsert` 改逐行 → 1 变 9 |
| 6 | **空快照只清不写**（空 `VALUES` 是非法 SQL） | `SidePathRoundTripScalingGuardTest#anEmptySnapshotClearsTheDomainWithoutIssuingAnEmptyInsert` | — |
| 7 | **最近使用读取次数与行数无关** | `SidePathRoundTripScalingGuardTest#theRecentListReadsOnceRegardlessOfHowManyRowsComeBack` | 加按行回查 → 1 变 4 |
| 8 | **常用视图列表读取次数与行数无关** | `SidePathRoundTripScalingGuardTest#theSavedViewListReadsOnceRegardlessOfHowManyViewsTheUserHas` | — |
| 9 | **保存一个视图恒定 3 次往返** | `SidePathRoundTripScalingGuardTest#savingOneViewCostsExactlyThreeRoundTrips` | 顺手多读一次 → 2 变 3 |
| 10 | **统一搜索文档维护按 500 分批**（501 行 = 恰好 2 次 upsert） | `InfraUnifiedSearchDocMaintainerTest#oversizedConnectionSnapshotIsSplitIntoNonEmptyBatches`（Task 8b 既有） | — |
| 11 | **资源计数物化按批重算** | `InfraConnectionResourceCountMaintainerTest`（Task 11 既有，超批量 `times(2)`） | — |
| 12 | **单条验证 = 4 次往返，批量验证按连接逐条付**（数字被声明，不是被批准） | `InfrastructureConnectionSnapshotStoreImplTest#oneVerificationCostsFourRoundTripsAndABatchJobPaysThatOncePerConnection` | 注掉 `reprojectHealth` → 4 变 3，同批 3 红 |

### 1.1 第 2/3 条的变异证据（最值得记的一条）

Task 11b 的 `times(1)` 只盯**一个**协作者（计数读侧），它抓不住「N+1 出现在别处」。两次变异分别证明：

- **M1**：把 `withResourceCounts` 的批量调用改成逐行 → 新旧守卫**都红**（旧的 3 次、新的 50 vs 1）。
- **M2**：在 `pageFromProjection` 里加一句 per-record 的 `docMapper.count(...)`（模拟「有人为了补个字段按行再查一次」）
  → **Task 11b 的 `times(1)` 仍然全绿**，只有新加的两条红（`count` 从 1 变 51）。

**这就是新守卫的全部价值**：它数的是整条路径的总往返，不是某一个方法的调用次数。

### 1.2 这些守卫**验不到**什么（必须一起读）

- **它们数的是往返次数，不是执行代价。** 一次 `in (...)` 带 1000 个 id 与带 1 个 id 在这里记作同一次。
- **「索引表达式同形」是必要条件，不是充分条件。** 表达式不同形是**确定**选不中；同形只是**可能**选中——
  PG 是否真的选它取决于行数、统计信息与代价模型，只有真库 `EXPLAIN ANALYZE` 能回答。
- **缓存命中率是假的。** 第 3 条数出的 9 条里，5 条 facet 与 1 条 scopeSummary 都走进程内 LRU；
  单测里每个用例一个新服务实例，永远是冷缓存。真实命中率取决于访问分布，本仓库测不出。

---

## 2. 主干路径的往返账（Task 12 核实结果）

### 2.1 `list` / `refresh`：一次请求 9 条查询

| 查询 | 次数 | 说明 |
|---|---|---|
| `count` | 1 | 总数 |
| `selectPage` | **2** | 本页 1 条 + **scopeSummary 把整个筛选范围再读一次**（上限 2000 行） |
| 五个 facet `GROUP BY` | 各 1 | 冷缓存 5 条；`facetsCache` LRU 16，键 = 快照代际 |
| `countsByConnectionId` | 1 | 资源计数（V14），整页一把 `in (...)` |

### 2.2 派单方问的两条，逐条回答

**健康字段（V15 投影列）给主干路径增加了几次查询？→ `list`/`refresh` 上是 0 次。**

V15 把 `health_state / health_reason_code / health_reason_text / health_next_action` 加成
`infra_connection_search_doc` 的**四个真实列**，它们随 `selectPage` 那一行一起回来，
在 `toConnectionVO` 里直接 `set` 进 VO；第五个字段 `healthNextActionLabel` 由文案层现算，不落库、不查库。
**§1 第 3 条那个「9」就是这句话的证据**——加健康列前后本数不变，谁哪天改成「按连接再查一次健康」它立刻红。

**资源计数（V14 物化表）增加了几次？→ 1 次，批量。**

`withResourceCounts` 把本页全部 `connectionId` 收集起来发一条 `selectByConnectionIds`（一条 `in (...)`）。
空页或无 `infra:resource-locator:view` 权限时短路，**0 次**。已由 §1 第 4 条锁住。

### 2.3 🔴 核实中发现的三处「额外往返」（**只报告，未重构**）

**(a) `scopeSummaryOf` 是主干路径上一次完整的额外全量读取。**

`pageFromProjection` 在取完本页之后，会再发一条 `selectPage(..., 0, (int) total)` 把**整个筛选范围**
（上限 `SCOPE_SUMMARY_MAX_ROWS = 2000` 行）读回来，逐行 `toConnectionVO`（= 逐行解 `detail_json`）
只为算四个聚合数。它有 LRU 64 缓存挡重复，但**缓存键含 `where`**——
用户每换一个筛选组合就付一次冷读。这不是 Plan 1 引入的（源码注释标 2.0.32/2.0.37），
但它是「列表 p95 < 200ms」这个预算里**最大的单项**，且是唯一一处会随筛选面板的交互密度线性放大的成本。
Plan 2 的「chips 即时收窄」正是把筛选组合的变化频率**拉高**的交互——两者直接冲突，
真库实测时**必须单独量这一条**（见 §3.5）。

**(b) 批量验证按连接付 4 次往返，其中 1 次是 Plan 1 加的。**

`InfrastructureConnectionCoordinator:326` 在 per-connection 循环里调 `updateVerification`，
每次 4 条：`selectPublishedRecordByConnectionId` → `updatePublishedRecordVerification` →
`selectPublishedSnapshot` → `updateVerificationColumns`。验 N 条 = **4N 次**。

其中**第一条读是 Plan 1（`ad81523` 的 `reprojectHealth`）加的**——它要从 `record_json` 取
secretState / permissionProofStatus 重算健康结论。也就是说「健康结论跟着验证前进」这个正确的设计，
代价是批量验证的往返数**涨了 N 次读**。第三条（`selectPublishedSnapshot`）在循环里每条都重取同一个快照头，
也是可以外提的。

**未改的理由**：改法涉及把 payload 从 Coordinator 已加载的 records 带下来、或把快照头提到循环外，
都属于独立任务。已加 §1 第 12 条守卫把这个 4 钉住——**它是被声明的，不是被批准的**。

**(c) 两处批量写不分批，与两个兄弟维护方不一致。**

| 写入点 | 是否分批 | 每行绑定变量 | 算术上界（PgJDBC 65535 参数上限） |
|---|---|---|---|
| `InfraUnifiedSearchDocMaintainer` | ✅ 500 | — | — |
| `InfraSearchDocMaintainer` | ✅ 500 | — | — |
| `InfrastructureConnectionSnapshotStoreImpl#rewriteConnectionSearchDocs` → `upsertBatch` | ❌ 整批一条 | **21** | ≈ **3120 条连接** |
| `InfrastructureFacetValueRebuildService#rebuild` → `batchInsert` | ❌ 整批一条 | **7** | ≈ **9362 行 facet** |

facet 侧 instance 维基数与连接数同阶（该类注释原话），所以两个上界都随**连接总数**逼近。
按 V15 文件头「本表单 origin 数百行量级」，今天两者都远未触顶。

**这两个数字是算术推导，不是实测**：65535 是 PgJDBC 文档化的参数上限，本仓库没跑过。
真触顶的失败模式是发布事务抛异常 → 整次快照发布回滚（facet 侧有 `decodeQuietly` 降级，
但那挡的是坏 JSON，不挡参数超限）。**真库冒烟时值得顺手确认一次连接总数量级**（见 §3.6）。

### 2.4 其余路径的往返账（均为常数，与行数无关）

| 路径 | 往返 |
|---|---|
| facet suggest（`InfrastructureSuggestFacadeImpl`） | 2（`selectPublishedSnapshot` + `searchByLabelPrefix`），限流两趟全在 Java 侧 |
| 跨对象搜索（`InfrastructureUnifiedSearchQueryService#search`） | 1 |
| 最近使用读 | 1；写 = 2（`touch` + `prune`） |
| 常用视图：list / save / delete | 1 / 3 / 1 |

---

## 3. 只能靠真库冒烟的清单（与交接书 C 节合并去重）

本节是交接书 `2026-08-27-plan1-to-plan2-handoff.md` C 节的**超集**，C 节四条全部并入（编号见括号）。
**上线前必须逐条验；本仓库原理上无法自证。**

### 3.1 pg_search DDL 从未被任何引擎执行过（= C1）

`V11__unified_search_doc.sql`（PG）与 `V8`（MySQL 目录，已废弃保留）里的
`USING bm25 (...) WITH (...)`、`pdb.jieba`、`FULLTEXT ... WITH PARSER ngram` 全部**没跑过**。
H2 不认这些语法，**原理上无法用 H2 兜住**，今天只有文本守卫。

- **验什么**：迁移能在 PolarDB 上从零跑通，索引真的建出来。
- **怎么验**：在一个空库上按顺序执行 `infra-schema-pg/V1..V15`，然后
  `\d+ infra_unified_search_doc` 确认 bm25 索引存在。
- **判据**：零报错；索引列表里有 `idx_unified_search_bm25`（或迁移里写的那个名字）。

### 3.2 中文整串 token 在 jieba 索引上是否召回（新增，源自代码注释）

`InfrastructureUnifiedSearchService#phrasePrefixTokens` 只按「非字母数字/非中文」边界切，
一整串中文（如「行情主库」）会作为**单个 token** 送进 `pdb.phrase_prefix`，
而 jieba 在索引侧会把它切成词。**两侧切法不一致时是否仍能召回，从未被验证**（该方法 javadoc 已如实记录）。

- **验什么**：敲「行情主库」能搜到标题含该串的连接。
- **怎么验**：真库上灌几条已知数据，走 `/api/infrastructure/search?q=行情主库`。
- **判据**：命中非空。**空态就是缺陷**，且是今天完全看不见的那种。

### 3.3 MySQL 侧三条语句从未被执行（= C2，优先级低）

V7 的存储过程判存块 + `CALL` + 回填 `UPDATE`。MySQL 目录已废弃保留、不再被默认装配执行。

### 3.4 collation 分歧的前提本身未被实测（= C3）

「MySQL 默认 `_ci` 不敏感、PG 敏感」是文档推断，H2 `MODE=MySQL` 不模拟 `_ci`。
改造理由不受影响（目的正是消除对 collation 的依赖），但**改造前的分歧不是实测**。

### 3.5 🔴 三条路径的真实 p95 + 执行计划（简报 Step 1–3 的原始要求，全部待验）

预算：列表 p95 < 200ms · suggest p95 < 80ms · 跨对象搜索 p95 < 150ms · 抽屉首屏 0 额外请求。

- **抽屉首屏 0 额外请求**：这一条**已经是结构性事实**（计数随列表 VO 返回，§1 第 4 条锁住），
  不需要真库。其余三条全部待验。
- **验列表时必须分开量两件事**（本任务新增的要求，简报没有）：
  1. 命中 `scopeSummaryCache` 的那一次（暖）；
  2. **换一个新筛选组合的那一次（冷）**——它多付一次最多 2000 行的全量域读取 + 2000 次
     `detail_json` 解码。**p95 应该用冷路径量**，因为 Plan 2 的 chips 交互就是在不停造新组合。
- **`EXPLAIN` 的判据要按 §1 第 1 条的结论修正**：简报 Step 2 期望看到
  `Index Scan using idx_infra_connection_record_health`——但今天的 `list` 路径**读的是投影表**
  `infra_connection_search_doc`，不是 `infra_connection_snapshot_record`。
  投影表上「只看异常」对应的索引是 V15 的 `idx_conn_doc_health`（函数索引
  `(catalog_origin, snapshot_version, lower(health_state))`）。**照简报原样跑会验错一张表。**
- **另外八个下推维度今天确定用不上索引**（`idx_conn_doc_filter` 是裸列索引，而谓词全是
  `lower(col) in (...)`），这是已声明的取舍，见 `ConnectionFilterIndexBindingGuardTest`。
  **真库 EXPLAIN 就是重估这个取舍的触发点**：若这八维出现 `Seq Scan` 且行数已上一个量级，
  该补函数索引。

### 3.6 数据规模的两个未知数（= C4 + 本次新增）

- **`instance` 维基数**（= C4）：上界 = 快照内 distinct `instanceName` ≤ 连接总数。
- **连接总数量级**（新增）：直接决定 §2.3(c) 两个不分批写入距离参数上限还有多远。
- **怎么验**：`SELECT count(*) FROM infra_connection_snapshot_record WHERE snapshot_id = <published>;`
  与 `SELECT count(DISTINCT instance_name) ...`。
- **判据**：连接总数 < 3000 则 §2.3(c) 今天安全；≥ 3000 需要立刻给 `upsertBatch` 加分批。

---

## 4. 交接给 Plan 2 的一句话

Plan 2 的交互设计（chips 即时收窄、命令面板输入即搜）建立在延迟预算之上，
而**这批预算今天一个数字都没有实测**。本文第 1 节能给的信心是「结构上没有 N+1、
下推维度与索引的关系是被声明过的」；**它不能替代真库冒烟**。
在 §3.5 跑完之前，任何「性能达标」的说法都没有证据支撑。

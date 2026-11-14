# Plan 2：前端重塑（infrastructure-spring-boot-starter/console）

**上游**：[设计文档](../specs/2026-08-25-infra-console-experience-rebuild-design.md) · [Plan 1 后端](2026-08-25-infra-console-rebuild-plan1-backend.md) · [Plan1→Plan2 交接书](2026-08-27-plan1-to-plan2-handoff.md)
**状态**：A1/A2/B1-B4/C0-C4/D1-D3 已完成；E1/E2 目录落位完成（2026-08-29，
b85428f/1ce3802：连接域 14 模块归 features/connections/、资源域 2 模块归
features/resource-locator/，git rename 保历史）；页面壳 JSX 的继续瘦身待后续任务。
C0 前置决策已定（见下）。**开工前必读交接书**——它记录了 Plan 1 留下的必做项、已知缺口、以及一批用血换来的教训。

---

## 前提：为什么这个计划存在

Plan 1 在后端做完了健康结论、人话文案、facet 值域、suggest 端点、统一搜索、最近使用、常用视图、资源计数——**50 多个提交，但用户界面至今零变化**。前端仍读自己的 `REASON_TEXT`，没调 suggest-facets，没调统一搜索，不渲染健康状态。

**Plan 2 不是锦上添花，它是那批后端工作产生价值的唯一途径。**

---

## 现状（实测，非估计）

| 文件 | 行数 | 性质 |
|---|---|---|
| `src/pages/ConnectionsPage.tsx` | 4227 | 组件外壳 |
| `src/pages/ResourceLocatorPage.tsx` | 2225 | 组件外壳 |
| `src/pages/resourceLocatorView.ts` | 1926 | 纯视图模型 |
| `src/pages/connectionsView.ts` | 1005 | 纯视图模型 |
| `src/pages/infrastructure.css` | 2557 | 全局 CSS |
| `src/pages/connectionCapabilities.ts` | 466 | 文案与能力判定 |
| `src/theme.css` | 130 | 令牌 |

**测试设施**：`node --test tests/*.test.ts`，35 个测试文件，**全部是纯逻辑测试，零组件渲染设施**（无 jsdom、无 testing-library）。

---

## Global Constraints

- **顺着既有纪律走，不引入渲染测试设施。** 本仓库已有的模式是「厚的纯视图模型 + 薄的 JSX 外壳」（`connectionsView.ts` 有测试、`ConnectionsPage.tsx` 是壳）。Plan 2 **把逻辑继续往纯模块推**，JSX 保持薄到不值得测。这既贴合既有惯例，又正好服务于拆解 4227 行组件的目标。
  - 引入 jsdom + testing-library 是一次独立的基建决策，**不在本计划范围内**；若某个任务认为非它不可，停下来报 NEEDS_CONTEXT 说明理由。
- **每个任务必须给出可跑的验证**：`npm test` 通过，且新增逻辑有纯函数测试覆盖。
- **变异检查不是可选项**：核心断言写完后故意改坏实现确认它变红，**做完立刻恢复**。Plan 1 里连续多个任务各自抓出一条「看着饱满、实际没有牙」的断言。
- **凡跨层的数据流，必须有端到端断言**。Plan 1 最严重的缺陷就是「各任务单测全绿、端到端却断了」（健康字段在列表接口恒为 null，因为 Task 8 改了读取路径而无人复验完整链路）。
- **不重写既有中文文案**：用户已熟悉的说法逐字沿用。新写标签前先确认界面现在显示什么——另写一套会亲手制造「看到的搜不到」。
- **`null` 与 `0`／`null` 与「空」不是一回事**：`resourceCount` 为 null 是「不知道」、0 是「确实没有」；`healthReasonText` 为 null 可能是「健康」也可能是「文案查不到」。一视同仁渲染就是把「没查到」伪装成「没有」。
- **动作定义只写一次**（`features/connections/actions.ts`）：行内 `⋯` 菜单、命令面板二级、批量操作三处消费同一份定义。三处各写一遍必然行为不一致。
- **Modal 仅保留给不可逆确认**；凡「展示信息」的 Modal 降级为抽屉折叠区或行内展开。

---

## 任务序列

### 阶段 A：地基（不改任何界面行为）

**A1. 设计令牌单一来源**
- Create: `src/design/tokens.ts`（色阶、字阶、间距、圆角、密度、动效时长）
- Modify: `src/theme.css` 与 antd `ConfigProvider` 均从 `tokens.ts` 取值
- 验证：新增 `tests/designTokens.test.ts`，断言 antd token 与 CSS 变量同源（改一处、两处同变）
- **不改任何视觉**——本任务的成功标准是「界面截图前后一致」，只是来源统一了

**A2. 拆 `infrastructure.css`（2557 行）**
- 按组件切分到各自目录，全局只留真正全局的部分
- 验证：`npm run build` 通过；断言无重复选择器；CSS 总行数不增

### 阶段 B：健康即沉默（交接书 A1/A2/A3）

**B1. 文案切读后端**
- Modify: `connectionsView.ts:982` 改读 `record.healthReasonText`
- 退役 `connectionCapabilities.ts` 的 `REASON_TEXT`——**但 B 族码保留在前端**（`JOB_*` / `SNAPSHOT_CHANGED` / `SESSION_INVALID` / `PERMISSION_DENIED` / `EXPORT_FORMAT_UNSUPPORTED` 说的是「任务怎么了」，不属于连接健康域）
- 验证：断言健康域的码走后端、任务域的码走前端；**变异：把后端字段置空，断言不回落到前端 REASON_TEXT**

**B2. 两种 null 分别渲染**
- `healthReasonText == null && healthState == 'HEALTHY'` → 不渲染任何东西
- `healthReasonText == null && healthState != 'HEALTHY'` → 渲染可执行兜底（这是失效，必须可见）
- 验证：两条路径各有断言；**变异：合并两个分支，断言测试变红**

**B3. 列表主行四槽位 + 异常就地显形**
- 主行：连接名+环境 / 实例坐标 / 健康（仅异常时出现）/ 复制连接串
- 取消「验证」列与「解析」列；「凭据来源」降为连接名下方浅色后缀
- 异常行：留在原位，行体着色 + 左侧 3px 色带 + 一句人话 + `healthNextAction` 渲染的单个修复按钮
- 验证：断言 `HEALTHY` 行**不渲染任何状态元素**（这是「健康即沉默」的机械守卫）

**B4. `resourceCount` 渲染**
- null → 不渲染数字；0 → 「暂无归属资源」
- 横条渲染 clamp 到 1（后端刻意不钳制，钳制是渲染层职责）

### 阶段 C：检索双入口（设计文档 7.2）

### C0（前置决策，2026-08-28 已定）：先做 scopeSummaryOf 聚合下推，chips 即时性不让步

按[性能可验证边界 §2.3(a)](../specs/2026-08-28-plan1-perf-verifiable-boundary.md)：`scopeSummaryOf`
每次筛选组合冷读整范围（≤2000 行逐行解 detail_json），LRU 键含 where。C2/C3 的设计意图
就是拉高筛选组合变化频率——两者直接冲突。**决策：选聚合下推 SQL，不选限制 chips 即时性。**

理由：①即时收窄是检索双入口的存在理由，debounce/显式「应用」是把它降级回 2.0.23 之前的
形态；②2.0.38/2.0.39 两轮已证明这条路径是列表 p95 的最大单项；③聚合可下推后单次成本
从 O(范围水合) 降到 O(索引聚合)，缓存键保留（snapshotVersion+where）。

**2026-08-28 核实修正**：四个聚合谓词并非「只依赖投影列」——`directlyUsable`/`notVerified`
依赖 `detail_json` 独有的 stale、accessMode、allowedActions、permissionProofStatus
（InfrastructureConnectionServiceImpl.isScopeDirectlyUsable/scopeSummaryOf），投影表没有这些列。
纯 SQL 下推必须先补投影列，实施设计如下（**一个独立后端任务，未实施**）：

1. **V16 迁移（双方言）**：`infra_connection_search_doc` 增列
   `stale BOOLEAN`、`access_mode VARCHAR`、`permission_proof_status VARCHAR`、
   `allowed_actions_csv VARCHAR`（逗号连接的动作闭集）、`has_copyable BOOLEAN`
   （COPY_CONNECTION ∧ copyFormats 非空）、`has_revealable BOOLEAN`
   （REVEAL_SECRET ∧ revealFields 非空）。MySQL 全量复合索引 / PG 部分索引沿用 V4/V15 惯例；
   迁移 SQL 单行收尾纪律沿用（Plan 1 简报全局约束）。
2. **写入侧搬运**：toConnDoc（投影维护方）从 record_json 补齐六列；存量数据触发一次全量重刷
   （V15 先例：FacetValueRebuilder 同款回填路径）。
3. **聚合下推**：docMapper 增 `selectScopeSummary(origin, snapshotVersion, where)`——
   条件聚合单条 SQL：
   - total = COUNT(*)；production = `environment 大写化 IN (PRD,PROD,PRODUCTION)`；
   - metadataOnly = `access_mode='METADATA_ONLY'`；
   - notVerified = `connectivity_status='NOT_VERIFIED' ∧ ¬stale ∧ parse_status='SUCCESS'
     ∧ FIND_IN_SET('VERIFY_CONNECTION', allowed_actions_csv)`（PG 用 string_to_array/ANY，
     或改用 has_verify BOOLEAN 列避免双方言——**优先加布尔列**）；
   - directlyUsable = `¬stale ∧ parse_status='SUCCESS' ∧ access_mode IN (RW,RO,QO)
     ∧ connectivity_status NOT IN (AUTH_FAILED,PERMISSION_LIMITED,UNREACHABLE,POLICY_BLOCKED,UNSUPPORTED)
     ∧ (environment 非生产 ∨ permission_proof_status='PROVEN_OBSERVE_ONLY')
     ∧ (has_copyable ∨ has_revealable)`。
   Java 侧 `isScopeDirectlyUsable` 与本 SQL 为镜像谓词，双侧同步注释沿用 2.0.32 纪律。
4. **端到端断言（必须）**：H2 上同库同 where，`selectScopeSummary` 直查结果与
   逐行 toConnectionVO Java 复算完全一致（变异：删掉 SQL 里任一谓词→红）；迁移须纳入
   `proceduralBlocksStayOnSingleLineForLineTerminatedSplitter` 覆盖。
5. **性能守卫**：§1 第 2 条「额外往返」守卫把 scopeSummaryOf 的 selectPage 调用钉住的，
   下推落地后该守卫改为钉 selectScopeSummary 单条聚合。

**C1. 筛选状态机（单一真源）**
- Create: `src/search/filterState.ts` —— chips ↔ palette ↔ URL 三方同构
- **纯函数，完整测试覆盖**：这是整个检索体验的心脏，也是最适合纯逻辑测试的部分
- 验证：三方转换的往返一致性（chips → URL → chips 逐字相同）

**C2. filter chips**
- 工具栏 6 控件收敛为 1 条；条件可单独摘除；facet 计数在「+ 加条件」下拉
- 接 `/api/infrastructure/connections/suggest-facets`

**C3. 命令面板四态**
- 空态（待处理 / 最近使用 / 常用命令）· 输入态 · 筛选流 · 二级
- 接统一搜索端点 `/api/infrastructure/search`、最近使用、suggest-facets
- **底部内联提示 `~容错` / `*通配` / 空格 AND / `>` 只搜命令**——这些能力早就有，今天没有任何地方告诉用户
- ⚠️ **`⌘K` 在 iframe 内可能被门户抢走**，需与门户约定快捷键归属，或退化成点击搜索框触发。**这条要在任务开始前确认，不要做完才发现**
- ⚠️ **统一搜索目前只有两类对象**（连接、平台链接）——**资源搜不到**，被行级授权缺口挡着。UI 不要假设资源可搜，也不要显示一个永远空的「资源」分组

**C4. 常用视图**
- 接 `/api/infrastructure/saved-views`
- ⚠️ 保存端点**挡掉 `application/json`**（`consumes = "!application/json"`）：筛选条件必须走 query string 或 form-urlencoded。发 JSON 会得到 415——这是刻意的，避免静默存下空视图

### 阶段 D：详情抽屉与其余两页

**D1. 抽屉重构**（取消 4 个 tab，畅通态/受阻态）
**D2. 资源中心对齐**（卡片行同构、结构预览、Modal 降级、EmptyState 重写）
**D3. 平台链接对齐**（令牌、卡片 primitive、并入命令面板）

### 阶段 E：拆解

**E1. `ConnectionsPage.tsx` 4227 行按 `features/connections/` 拆分**
**E2. `ResourceLocatorPage.tsx` 2225 行同理**
- 拆解放在最后：**先让行为正确，再让结构好看**。反过来做，拆到一半发现行为要改，两件事会缠在一起

---

## 排期依赖

```
A1 ─┬─> B1 ─> B2 ─> B3 ─> B4
A2 ─┘                      │
                           v
                C1 ─> C2 ─> C3 ─> C4
                           │
                           v
                     D1 ─> D2 ─> D3
                           │
                           v
                     E1 ─> E2
```

**B 阶段可先于 C 阶段独立交付**——「健康即沉默」本身就是可感知的改善，不必等检索做完。

---

## 验收标准

- **健康即沉默**：`HEALTHY` 行不渲染任何状态元素（机械守卫，非人工检查）
- **异常可执行**：每个非 `HEALTHY` 行都有一句人话 + 一个动作按钮；无文案时有可识别的兜底而非空白
- **检索三方同构**：chips ↔ palette ↔ URL 往返逐字一致
- **动作定义单一来源**：三处消费同一份定义（机械守卫）
- **语法可发现**：`~` / `*` / 空格 AND 在输入区有内联提示
- `npm test` 全绿；`npm run build` 通过

---

## 已知风险

0. **🔴 `scopeSummaryOf` 与 C 阶段「chips 即时收窄」直接冲突——设计 C2/C3 前必须先读**
   [性能可验证边界 §2.3(a)](../specs/2026-08-28-plan1-perf-verifiable-boundary.md)：`pageFromProjection` 取完本页后，会**再发一条查询把整个筛选范围读回来**（上限 2000 行），逐行解 `detail_json` 只为算四个聚合数。它有 LRU 64 缓存挡重复，**但缓存键含 `where`**——**用户每换一个筛选组合就付一次冷读**。
   这不是 Plan 1 引入的（源码注释标 2.0.32/2.0.37），但它是「列表 p95 < 200ms」预算里**最大的单项**，且是唯一一处会随筛选交互密度线性放大的成本。
   **而 C2（filter chips）与 C3（命令面板筛选流）的整个设计意图，就是让用户更频繁、更轻量地改筛选组合。** 交互越好用，这一条越贵。
   **C 阶段开工前必须决定**：是先优化 `scopeSummaryOf`（例如聚合下推到 SQL、或缓存键改为不含 where 的可组合形式），还是接受并限制 chips 的即时性（如 debounce / 显式「应用」）。**不要做完才发现越流畅越卡。**

1. **`⌘K` 快捷键归属**（C3）——嵌在门户 iframe 里可能被宿主抢走。**开工前确认**。
2. **统一搜索缺 RESOURCE 一类**——需后端先补行级授权判据。C3 设计时不要假设它存在。
3. **无组件渲染测试设施**——UI 层的正确性靠「逻辑推进纯模块 + 人工验收」保证。若某个交互复杂到必须渲染测试，停下来讨论，不要偷偷引入基建。
4. **待真库冒烟清单**（交接书 C 节）——`V11`/`V15` 等迁移从未被任何引擎执行过，H2 原理上兜不住。**上线前必须在 PolarDB 冒烟一次**，这不是前端的事但会影响前端能否拿到数据。

# ES Console 剩余组轮转（UX 轮 II）Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 沿用 UX 轮 I 方法论，按 cluster → health → rebuild → protect → data → quality → devx 完成剩余 7 组 29 页的静态复扫、清单与修复，MANUAL_WORKBENCH 豁免收缩，真机收官并发布 2.3.1.RELEASE。

**Architecture:** 单轨顺序执行——每组一个 Task（静态复扫+清单 → 按模式库修复 → 行为改动补 vitest → 回归 → commit）；组轮完后 G8 豁免名单收缩批，G9 真机收官（部署 7789 + ux-audit 全量复扫 + bump + 文档收口 + 发布确认）。设计依据：`docs/superpowers/specs/2026-08-09-ux-round-remaining-groups-design.md`（D1-D9）。

**Tech Stack:** Vue3 SFC + Naive UI（按需引入）+ Pinia + vitest（55 文件 917 用例基线）；Playwright ux-audit harness；Maven 发布 nexus thirdparty。

---

## 通用约定（G1-G7 每个 Task 都引用本节，不在组任务里重复）

**工作目录**：除注明外，命令工作目录 = `es-rebuild-spring-boot-starter/console`；git 命令工作目录 = 仓根或 console（commit block 注明）。

**检查单**：DESIGN_SPEC §9 七条 + §9.3 断点（1100 堆叠 / 900 紧凑微调）+ §9.5 省略设计（省略必须 `:title` 全名可达）+ 三态契约（loading 骨架 → error 内联面板含重试 → EmptyState → 正常渲染）。三态范本：AliasesView（四态分明）、BrowserView（失败/真空诚实合一）。

**修复模式库**（沿用轮 I plan C3 Step 1）：

| 模式 | 触发 | 标准动作 |
|------|------|---------|
| S1 间距 token 化 | 散写 padding/margin/gap px | 就近取 `--sp-1..6`（4/8/12/16/24/32），非阶梯值先归阶梯再 token |
| S2 断点归一 | `@media (max-width: N)`，N ∉ {1100, 900} | 双栏堆叠语义 → 1100；紧凑微调语义 → 900；替换后双档截图验证 |
| S3 溢出截断 | 文本重叠/溢出/截断命中 | 容器链补 `min-width:0`；文本省略三件套（`overflow:hidden;text-overflow:ellipsis;white-space:nowrap`）+ `:title`；flex 项补 `min-width:0`（F1 TasksView 教训：flex 项默认 min-width:auto，长文本会溢出重叠相邻列） |
| S4 对齐归一 | 工具条/表单行高不一 | 控件统一 28px 高、`align-items:center`、gap 取 `--sp-2` |
| S5 页头合规 | 无 §7 结构（图标+标题+副标题+操作区） | 按 §7 补足结构，类名沿用该页既有 head 类 |
| S6 四态归位 | 空/错态裸露文本或位置漂移 | 换用既有 `EmptyState.vue`/告警语义色，位置对齐 §1 |

三态修复统一模式：`runErr/loadErr` 状态位 + 内联面板（错误全文 + 重试按钮，面板限高可滚）+ 分支互斥渲染（错误分支与空态/数据分支互斥，`friendlyEsError` 收敛 ES 错误）。禁止「失败仅 toast + 回落空态」（R91b 明令禁止的伪装空态）。

**分级**：A 功能性 bug / B 三态缺失或布局硬伤 / C 体验打磨 / D 无需改动。C 级允许「不修」并注明理由。**清单外问题不顺手修**，转记组清单末尾「下轮登记」。条目 >20 时停下，先与用户过优先级再继续。

**清单模板**（`docs/ux-audit/<group>.md`，参照既有 core.md/search.md/index.md）：

```markdown
# <group> 组布局与三态审计清单（2026-08-09）

> 方式：静态全量复扫（<N> 个视图逐文件通读 + router/SideNav 注册核对 + threeStateContract/audit-three-state 白名单核对）。
> 检查单：DESIGN_SPEC §9 七条 + 三态契约。
> 级别：A 功能性 bug / B 三态缺失或布局硬伤 / C 体验打磨 / D 无需改动。

## 概况
## B 级
| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
## C 级
## 核销与裁定
## 下轮登记
```

**回归门槛**（每组 Step 4 必跑，全绿才允许 commit）：

```
npm test                                  # vitest，基线 55 文件 917 用例
npx vue-tsc --noEmit -p tsconfig.json     # typecheck
npm run build                             # vite build
```

**复核制视图操作**（spec D6）：打开文件确认既有修复仍在（核对记录中的关键代码片段）+ Grep「重试」/空态信号 + 仅当发现新硬伤才修；结果在清单中记 D 级「复核通过」一行。

---

## Task G1: cluster 组（5 页）

**Files:**
- Modify（按清单）: `console/src/views/TasksView.vue`（复核制）、`TaskTreeView.vue`、`ClusterSettingsView.vue`、`PluginsView.vue`、`RemoteClustersView.vue`
- Create（产物）: `docs/ux-audit/cluster.md`

- [ ] **Step 1: 静态复扫 + 清单**

TasksView 复核制（F1 `72a5937`：`.tv-tid`/`.tv-node-node` 省略三件套 + `:title` + `min-width:0`，确认仍在）。
全量通读 4 视图。已知线索：TaskTreeView 与 TasksView 同源任务 API（树形展示，注意同名省略陷阱）；ClusterSettingsView 为表单页（核对 loadErr 失败面板 + 保存失败路径）；PluginsView/RemoteClustersView 为列表页（v-for → 契约测试要求空态文案）。
产出 `docs/ux-audit/cluster.md`（通用约定模板）。

- [ ] **Step 2: 按模式库逐条修复**，每条勾 ☑（备注 commit hash 或跳过原因）
- [ ] **Step 3: 行为改动补 vitest**（`src/__tests__/*.spec.ts`，无 @vue/test-utils 手工 mount 范式；纯样式免）
- [ ] **Step 4: 回归门槛**（通用约定三条命令，全绿）
- [ ] **Step 5: Commit**（工作目录：`console`）

```bash
git add src/views/ ../../docs/ux-audit/cluster.md
git commit -m "refactor(console): ux round II cluster group fixes"
```

---

## Task G2: health 组（5 页 + 断点归一 1 处）

**Files:**
- Modify（按清单）: `console/src/views/DiagView.vue`、`HealthReportView.vue`、`TopologyView.vue`、`ClusterTopologyView.vue`、`WatcherView.vue`
- Create（产物）: `docs/ux-audit/health.md`

- [ ] **Step 1: 静态复扫 + 清单**

已知线索：TopologyView/ClusterTopologyView 为图形拓扑页（核对 loading 骨架 + 空集群/无数据态，图形区百分比高度塌陷风险）；WatcherView 列表页（空态契约）；DiagView 诊断报告页（长文本区溢出风险，S3）。
产出 `docs/ux-audit/health.md`。

- [ ] **Step 2: 修复 + 断点归一**

`HealthReportView.vue` L337 `@media (max-width: 1000px)` → `900px`（紧凑微调语义，spec D3）。改完核对断点内规则在 900 视口下表现符合原意图。

- [ ] **Step 3: 行为改动补 vitest**
- [ ] **Step 4: 回归门槛**
- [ ] **Step 5: Commit**（工作目录：`console`）

```bash
git add src/views/ ../../docs/ux-audit/health.md
git commit -m "refactor(console): ux round II health group fixes + breakpoint 1000->900"
```

---

## Task G3: rebuild 组（4 页，本 starter 产品核心面）

**Files:**
- Modify（按清单）: `console/src/views/XmigrateView.vue`（34KB）、`ReindexAdvancedView.vue`、`ReindexPreviewView.vue`、`AdhocRebuildView.vue`（复核制）
- Create（产物）: `docs/ux-audit/rebuild.md`

- [ ] **Step 1: 静态复扫 + 清单**

AdhocRebuildView 复核制（批 11d 已修 `.ar-diff .tbl th` sticky；保留裁定见 search.md 核销节）。
全量通读 3 视图。已知线索：XmigrateView/ReindexAdvancedView 为多步向导页（核对每步失败路径——跨集群连接失败、校验失败是否有内联面板 + 重试，禁止仅 toast）；ReindexPreviewView 预估页（0 命中/预估失败的空态分档）；三者均在 MANUAL_WORKBENCH 豁免名单（修复达标后 G8 移出）。
产出 `docs/ux-audit/rebuild.md`。

- [ ] **Step 2: 按模式库逐条修复**
- [ ] **Step 3: 行为改动补 vitest**
- [ ] **Step 4: 回归门槛**
- [ ] **Step 5: Commit**（工作目录：`console`）

```bash
git add src/views/ ../../docs/ux-audit/rebuild.md
git commit -m "refactor(console): ux round II rebuild group fixes"
```

---

## Task G4: protect 组（4 页）

**Files:**
- Modify（按清单）: `console/src/views/SlmView.vue`、`LifecycleView.vue`、`SnapshotsView.vue`（复核制）、`IlmView.vue`（复核制）
- Create（产物）: `docs/ux-audit/protect.md`

- [ ] **Step 1: 静态复扫 + 清单**

SnapshotsView 复核制（批 11d 已修 err-bar 与「无快照」空态互斥）；IlmView 复核制（批 11d 已修 explainErr 面板 + explainLoading 防重入 + 过滤致空档）。
全量通读 SlmView/LifecycleView：均为策略列表 + 向导/编辑页（核对列表 loadErr 分档、策略执行历史失败路径）。minVer 徽标（slm 7.4+ / ilm 6.6+）为既有降级设计，不动。
产出 `docs/ux-audit/protect.md`。

- [ ] **Step 2: 按模式库逐条修复**
- [ ] **Step 3: 行为改动补 vitest**
- [ ] **Step 4: 回归门槛**
- [ ] **Step 5: Commit**（工作目录：`console`）

```bash
git add src/views/ ../../docs/ux-audit/protect.md
git commit -m "refactor(console): ux round II protect group fixes"
```

---

## Task G5: data 组（3 页，写链路）

**Files:**
- Modify（按清单）: `console/src/views/UpdateByQueryView.vue`、`DiffEditorView.vue`、`BulkEditorView.vue`（复核制）
- Create（产物）: `docs/ux-audit/data.md`

- [ ] **Step 1: 静态复扫 + 清单**

BulkEditorView 复核制（批 12b 断点已归一）。
全量通读 2 视图。已知线索：写链路错误面板价值全轮最高——UBQ 失败原因（version_conflict、脚本编译错）长且关键，禁止仅 toast；DiffEditorView 双栏 Monaco（断点内 Monaco 百分比塌陷有前例：AnalyzeView 审查修复——断点内放开定高、编辑器容器给定高）。
产出 `docs/ux-audit/data.md`。

- [ ] **Step 2: 按模式库逐条修复**
- [ ] **Step 3: 行为改动补 vitest**
- [ ] **Step 4: 回归门槛**
- [ ] **Step 5: Commit**（工作目录：`console`）

```bash
git add src/views/ ../../docs/ux-audit/data.md
git commit -m "refactor(console): ux round II data group fixes"
```

---

## Task G6: quality 组（5 页 + 断点归一 2 处）

**Files:**
- Modify（按清单）: `console/src/views/TemplatesView.vue`、`TemplateGalleryView.vue`、`ConfigValidatorView.vue`、`ConfigDriftView.vue`、`IndexOptimizerView.vue`
- Create（产物）: `docs/ux-audit/quality.md`

- [ ] **Step 1: 静态复扫 + 清单**

已知线索：ConfigValidatorView/IndexOptimizerView 在 MANUAL_WORKBENCH 豁免名单（修复达标后 G8 移出）；TemplateGalleryView 画廊卡片页（卡片网格断点语义核对）。
产出 `docs/ux-audit/quality.md`。

- [ ] **Step 2: 修复 + 断点归一 2 处**

- `TemplatesView.vue` L315 `@media (max-width: 1000px)`：读断点内规则定语义——堆叠 → 1100，紧凑微调 → 900（spec D3）。
- `ConfigDriftView.vue` L478 同上归一；L477 注释「断点值复用 theme.css 既有的 1000px，不新造断点」已过期（theme.css 现无任何 @media），修正为指向 §9.3 双档标准。

- [ ] **Step 3: 行为改动补 vitest**
- [ ] **Step 4: 回归门槛**
- [ ] **Step 5: Commit**（工作目录：`console`）

```bash
git add src/views/ ../../docs/ux-audit/quality.md
git commit -m "refactor(console): ux round II quality group fixes + breakpoint normalization"
```

---

## Task G7: devx 组（3 页 + 断点归一 1 处）

**Files:**
- Modify（按清单）: `console/src/views/RestView.vue`、`DevToolsView.vue`、`PainlessLabView.vue`
- Create（产物）: `docs/ux-audit/devx.md`

- [ ] **Step 1: 静态复扫 + 清单**

已知线索：三视图均在 MANUAL_WORKBENCH 豁免名单；RestView/DevToolsView 为 Monaco 编辑器页（同 G5 塌陷前例核对断点内表现）；PainlessLabView minVer 6.3 徽标为既有设计，不动。
产出 `docs/ux-audit/devx.md`。

- [ ] **Step 2: 修复 + 断点归一**

`PainlessLabView.vue` L234 `@media (max-width: 1000px)`：按语义归一 1100/900（spec D3）。

- [ ] **Step 3: 行为改动补 vitest**
- [ ] **Step 4: 回归门槛**
- [ ] **Step 5: Commit**（工作目录：`console`）

```bash
git add src/views/ ../../docs/ux-audit/devx.md
git commit -m "refactor(console): ux round II devx group fixes + breakpoint normalization"
```

---

## Task G8: MANUAL_WORKBENCH 豁免名单收缩批

**Files:**
- Modify: `console/src/__tests__/threeStateContract.spec.ts`（L24-32 豁免数组）、`console/scripts/audit-three-state.mjs`（白名单同步核对）

- [ ] **Step 1: 候选清单**

轮 I 已修 search 域 13 个：LuceneQueryView、SqlConsoleView、SqlBridgeView、ScoreExplainView、RankDebugView、BoostTunerView、MatchMatrixView、QueryXrayView、ProfileFlameView、SearchTemplatesView、AnalyzerLabView、SynonymsManagerView、AnalysisSettingsView；
轮 II G1-G7 修复达标的视图（以各组清单 ☑ 为准，预期含 ReindexAdvancedView/ReindexPreviewView/ConfigValidatorView/IndexOptimizerView/RestView/DevToolsView/UpdateByQueryView/DiffEditorView/HealthReportView 等）。

- [ ] **Step 2: 逐个移出 + 契约测试验证**

从 `threeStateContract.spec.ts` MANUAL_WORKBENCH 数组逐个移除候选，每移除一批（建议按组分批）跑：

Run: `npx vitest run src/__tests__/threeStateContract.spec.ts`
Expected: PASS。FAIL 的视图放回名单，在 spec 注释与 G8 产出记录中注明不达标原因（缺「重试」/缺空态文案）。

- [ ] **Step 3: audit-three-state.mjs 白名单同步**

Run: `node scripts/audit-three-state.mjs`
Expected: 输出与 spec 名单一致；若脚本内有独立白名单数组，同步移除同批视图。

- [ ] **Step 4: 回归门槛 + Commit**（工作目录：`console`）

```bash
git add src/__tests__/threeStateContract.spec.ts scripts/audit-three-state.mjs
git commit -m "test(console): shrink MANUAL_WORKBENCH exemption list after round II fixes"
```

---

## Task G9: 轮级收官（真机部署 + 全量复扫 + bump + 文档 + 发布确认）

**Files:**
- Modify: `es-rebuild-spring-boot-starter/pom.xml`（version）、`console/DESIGN_SPEC.md`（批次记录）、`console/HANDOVER.md`（本轮交接）、`docs/ux-audit/baseline.json`（新基线）、7 份组清单（补 G9 实证行）

- [ ] **Step 1: 部署真机 7789**

```
console:  npm run build
starter:  mvn -o clean install          # 工作目录 es-rebuild-spring-boot-starter
qh 宿主:  mvn clean package             # 工作目录 d:\basic-analysis\onshore-bond-basic；PowerShell 传 -D 须整体引号
```

启动（**三条铁律**：必带 `--es.rebuild.mode=console`；日志重定向放工程根别放 `target/`；杀实例认 Get-NetTCPConnection 真实监听 pid，警惕 Kafka 僵尸 JVM）：

```powershell
cd d:\basic-analysis\onshore-bond-basic
Start-Process java -ArgumentList '-jar','target\bond-basic-0.0.1-SNAPSHOT.jar','--server.port=7789','--es.rebuild.mode=console' -RedirectStandardOutput qh-7789.log -RedirectStandardError qh-7789.err.log
# 就绪验证：登录 200
Invoke-RestMethod -Method Post -Uri 'http://localhost:7789/onshore-bond-basic/internal/es/index/auth/login' -ContentType 'application/json' -Body '{"username":"admin","password":"es-console"}'
```

- [ ] **Step 2: ux-audit 全量复扫 + 基线比对**

Run: `node .e2e/ux-audit.js --base http://localhost:7789/onshore-bond-basic`（工作目录 `es-rebuild-spring-boot-starter`；`--base` **只到 context 根**，脚本自拼路径）
Expected: `.e2e/ux-audit/all/report.json` + 53×2 张截图。用 **node** 读 JSON 比对 `docs/ux-audit/baseline.json`（PS5.1 ConvertFrom-Json 按 GBK 读 UTF-8 中文会炸）：本轮 7 组 29 页 errors 0 / overflowX 0；截断增量逐条核对为 §9.5 设计内省略（`:title` 可达）。

- [ ] **Step 3: 截图人工核（不可省）**

逐组目检本轮修过页的 w1440/w900 截图，重点文本重叠类缺陷（机检不产生信号——F1 TasksView 教训）。发现真机独有 bug：修复 → 回归 → 重新部署复扫（回到 Step 1）。

- [ ] **Step 4: 新基线落盘**

复扫终态报告整体覆盖 `docs/ux-audit/baseline.json`。

- [ ] **Step 5: 版本 bump**

`pom.xml` `<version>2.3.0.RELEASE</version>` → `2.3.1.RELEASE`（若本轮产生新功能则 `2.4.0.RELEASE`，与用户定）。
Run: `mvn -o clean install` 确认构建绿。

- [ ] **Step 6: 文档收口**

- 7 份组清单机头补 G9 实证行（格式照轮 I：「> G9 实证（日期，2.3.1 候选包 7789 真机）：53 页全量复扫错误 0 / 横向溢出 0，本组页面全绿；报告已固化为新基线 baseline.json。」）。
- DESIGN_SPEC.md 批次记录表追加一行（UX 轮 II 剩余 7 组轮转 + 豁免收缩，✅ 已完成 + 日期）。
- HANDOVER.md 文末追加本轮交接节（范围/提交清单/G9 实证/新踩坑/版本 2.3.1.RELEASE/遗留项——含 CSS 双轨收口仍登记在册）。

- [ ] **Step 7: Commit 收口**（工作目录：仓根）

```bash
git add docs/ux-audit/ es-rebuild-spring-boot-starter/pom.xml es-rebuild-spring-boot-starter/console/DESIGN_SPEC.md es-rebuild-spring-boot-starter/console/HANDOVER.md
git commit -m "chore(release): ux round II closeout - bump 2.3.1.RELEASE + new baseline + handover"
```

- [ ] **Step 8: 停 7789 + 汇报 + 发布确认**

Get-NetTCPConnection 确认真实监听 pid 后 Stop-Process；向用户汇报全轮；**`mvn clean deploy`（starter 目录）执行前必须用户确认**（nexus thirdparty 拒同版本覆盖，确认后部署并核字节：本地仓 jar `BOOT-INF=0`、类与 console 资产在位）。

---

## Self-Review 记录（计划落盘时已核）

- **Spec 覆盖**：D1 方法论→通用约定节 ✓；D2 组序→G1-G7 顺序 ✓；D3 断点 4 处→G2/G6/G7 各自 Step 2（行号实测）✓；D4 静态复扫→每组 Step 1 ✓；D5 豁免收缩→G8 ✓；D6 复核制→G1/G3/G4/G5 Step 1 注明 ✓；D7 版本→G9 Step 5 ✓；D8 范围纪律→通用约定 + G9 Step 6 遗留登记 ✓；D9 验收发布→每组 Step 4 + G9 全 Task ✓。
- **占位符扫描**：G1-G7 为「输入待定（复扫发现）、动作确定」的流程任务，动作收敛于通用约定模式库 S1-S6 + 三态统一模式——与轮 I D3/E2 同例，非占位符；命令、文件列表、commit block 均为完整实测值 ✓。
- **类型一致性**：组名与 router.ts NAV_ITEMS group id 一致（cluster/health/rebuild/protect/data/quality/devx）；视图文件名与 router.ts component import 逐条核对一致；ux-audit 产物路径 `.e2e/ux-audit/<group|all>/report.json` 与 harness 实现一致 ✓。

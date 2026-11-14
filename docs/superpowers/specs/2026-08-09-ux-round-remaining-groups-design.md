# ES Console 剩余组轮转（UX 轮 II）设计（2026-08-09）

> 配套实施计划：`docs/superpowers/plans/2026-08-09-ux-round-remaining-groups.md`。
> 上轮（UX 轮 I）：spec `2026-08-07-ux-round-productization-design.md` / plan `2026-08-07-ux-round-productization.md`。

## 背景

UX 轮 I 完成 core/search（含 rank/text 域）/index 三组 + 查询工作台 19-Task 重构，F1 真机收官
53 页错误 0 / 横向溢出 0，2.3.0.RELEASE 已发布 nexus thirdparty。

剩余 **7 组 29 页**未轮转（router.ts `NAV_ITEMS` 为准）：

| 组 | 页数 | 路由 → 视图 |
|----|------|------------|
| cluster | 5 | /tasks→TasksView（F1 已修重叠）· /task-tree→TaskTreeView · /cluster-settings→ClusterSettingsView · /plugins→PluginsView · /remote-clusters→RemoteClustersView |
| health | 5 | /diag→DiagView · /health-report→HealthReportView · /topology→TopologyView · /cluster-map→ClusterTopologyView · /watcher→WatcherView |
| rebuild | 4 | /adhoc-rebuild→AdhocRebuildView（57KB，批 11d 专项已修 diff sticky）· /xmigrate→XmigrateView（34KB）· /reindex-advanced→ReindexAdvancedView · /reindex-preview→ReindexPreviewView |
| protect | 4 | /snapshots→SnapshotsView（批 11d 已修 err-bar 互斥）· /slm→SlmView · /ilm→IlmView（批 11d 已修 explainErr）· /lifecycle→LifecycleView |
| data | 3 | /bulk→BulkEditorView（批 12b 断点已归一）· /update-by-query→UpdateByQueryView · /doc-diff→DiffEditorView |
| quality | 5 | /templates→TemplatesView · /templates-gallery→TemplateGalleryView · /config-validator→ConfigValidatorView · /config-drift→ConfigDriftView · /optimizer→IndexOptimizerView |
| devx | 3 | /rest→RestView · /devtools→DevToolsView · /painless-lab→PainlessLabView |

## 决策

### D1 方法论整体继承，不重造

- 检查单：DESIGN_SPEC §9 七条 + §9.3 断点（1100 堆叠 / 900 紧凑微调）+ §9.5 省略设计。
- 三态契约：loading 骨架 → error 内联面板（全文 + 重试）→ EmptyState → 正常渲染；
  范本 AliasesView（四态分明）、BrowserView（失败/真空诚实合一文案）；
  修复模式统一 `runErr/loadErr + 内联面板 + 分支互斥渲染`。
- 修复模式库 S1-S6：上轮 plan Task C3 Step 1（S1 间距 token / S2 断点归一 / S3 溢出截断 /
  S4 对齐归一 / S5 页头合规 / S6 四态归位）。
- 分级：A 功能性 bug / B 三态缺失或布局硬伤 / C 体验打磨 / D 无需改动；条目 >20 先与用户过优先级。
- 机检：`.e2e/ux-audit.js --group <id>` 已覆盖全部 53 路由，组过滤即用。

### D2 组序：cluster → health → rebuild → protect → data → quality → devx

按使用频率（R48 导航组序同逻辑）与风险排序：运维高频面优先——F1 已在 cluster 组 TasksView
抓到真机独有重叠 bug，实证该组是真实使用路径；rebuild/protect 为本 starter 产品核心面居中；
data 写链路页少但错误面板价值高放中段；quality/devx 频率最低殿后。

### D3 断点归一随组进行（search.md 下轮登记 4 处）

| 视图 | 位置 | 归一目标 |
|------|------|---------|
| HealthReportView | L337 `@media (max-width: 1000px)` | 紧凑微调语义 → 900 |
| TemplatesView | L315 同上 | 按语义定 1100/900 |
| ConfigDriftView | L478 同上 | 按语义定；L477 注释「复用 theme.css 既有的 1000px」已过期（theme.css 现无任何 @media），顺手修正 |
| PainlessLabView | L234 同上 | 按语义定 1100/900 |

### D4 组级复扫方式：静态全量复扫为正式做法

上轮 D3/E1 实证：静态逐文件通读比 e2e 机检抓得全（真机跑的是已部署旧前端，机检看不到未部署源码）。
本轮组级复扫直接静态：逐文件通读 + router/SideNav 注册核对 + threeStateContract/audit-three-state
白名单核对；机检留待收官真机统一部署后全量比对（含截图人工核——F1 教训：文本重叠类缺陷不产生
truncated/overflow 信号，截图人工核不可省）。

### D5 MANUAL_WORKBENCH 豁免收缩独立成批

`src/__tests__/threeStateContract.spec.ts` L24-32 现豁免 25 个手动工作台视图。上轮 search 域已修
约 13 个（LuceneQuery/SqlConsole/SqlBridge/ScoreExplain/RankDebug/BoostTuner/MatchMatrix/QueryXray/
ProfileFlame/SearchTemplates/AnalyzerLab/SynonymsManager/AnalysisSettings），本轮 7 组修复后更多达标。
组轮转完成后统一批：逐个移出豁免名单并跑契约测试验证正向守护——判定标准即契约测试本身
（含「重试」路径 + v-for 空态文案）；不达标者留名单并注明原因。audit-three-state.mjs 白名单同步核对。

### D6 已部分修复视图复核制，不重新全量通读

TasksView（F1 `72a5937`）、SnapshotsView/IlmView/AdhocRebuildView（批 11d 专项）、BulkEditorView
（批 12b 断点）在对应组复扫时只做：确认既有修复仍在 + grep「重试」/空态信号 + 仅当发现新硬伤才修。
省 token（AdhocRebuildView 57KB 全量通读成本高，且已有裁定记录：保留在册，非取代对象）。

### D7 版本策略：patch 轮

本轮预期纯修复打磨、无新功能 → bump patch：`2.3.0.RELEASE` → `2.3.1.RELEASE`。
若轮转中出现新功能则升 minor（`2.4.0.RELEASE`），收官时按实际内容定。

### D8 范围纪律沿用

- CSS 双轨变量（--muted 系别名、--border 兜底 hex、--warn 误用）收口仍排除在轮外——独立批次，
  登记在 `docs/ux-audit/search.md` 下轮登记节。
- 清单外问题不顺手修，转记组清单末尾「下轮登记」；C 级允许「不修」并注明理由（收益过低）。

### D9 验收与发布纪律沿用

每组：vitest 全绿 + `vue-tsc --noEmit` + `npm run build` 绿才允许 commit。
收官：真机部署 7789（**必带 `--es.rebuild.mode=console`**，漏了全端点 404 不报错；日志重定向文件
别放 `target/`；杀实例认 Get-NetTCPConnection 真实监听 pid）→ ux-audit 全量复扫对比 baseline.json →
截图人工核 → 停实例 → bump + 文档收口 → commit；`mvn deploy` 发布前问用户。

## Self-Review 记录（spec 落盘时已核）

- 与上轮 spec 无冲突：其 D1-D9 继续有效；本文 D1/D8/D9 为沿用确认，D2/D3/D4/D5/D6/D7 为本轮新决策。
- 7 组 29 页与 router.ts NAV_ITEMS 逐条核对一致；4 处断点行号已用 Grep 实测复核。
- 无占位符：所有组序、视图映射、豁免名单、版本号均为实测值。

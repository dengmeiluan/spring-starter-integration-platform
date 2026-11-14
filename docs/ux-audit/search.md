# search 组布局与三态审计清单（2026-08-08）

> 方式：**静态全量复扫**（query/rank/analyze 三组 25 个真实视图文件逐文件通读 + router/SideNav 注册核对）。
> 与计划 D3 Step1 的偏差：计划原定 `ux-audit --group search` e2e 机检 `/search-templates`、`/browser` 两页；
> 执行时改为覆盖全 search 域的静态复扫（三态契约 + 布局硬伤 + 体验项），机检留待 F1 全量复扫统一比对。
> 检查单：DESIGN_SPEC §9 七条 + 三态契约（loading 骨架 → error 内联面板含重试 → EmptyState → 正常渲染）。
> 级别：A 功能性 bug / B 三态缺失或布局硬伤 / C 体验打磨 / D 无需改动。
> 修复：批 11b `fd96551`、批 11c `1353d9f`、批 11d `b63fa3d`（均过 spec 合规 + 代码质量双审；vitest 55 文件 917 用例全绿、build 绿）。
> F1 实证（2026-08-08，2.3.0 候选包 7789 真机）：53 页全量复扫错误 0 / 横向溢出 0，本组页面全绿；报告固化为新基线 `baseline.json`。

## 概况

- 25 文件分级：**A 0 / B 4 / C 18（29 条）/ D 6**（D：QueryHubView、AliasesView、TemplatesView、BrowserView、FavoritesView、SnapshotsView 向导区）。
- B 级全部同构：「失败仅 toast + 回落空态」；其中 SearchSandbox / SearchTemplates 属 R91b 明令禁止的「失败伪装空态」。
- 范本复用：AliasesView（四态分明）、BrowserView（失败/真空诚实合一文案）；修复模式统一为 `runErr/loadErr + 内联面板（全文+重试）+ 分支互斥渲染`。
- 三处 WHITELIST 同步：SearchSandboxView 修复后从 threeStateContract.spec.ts 与 audit-three-state.mjs 白名单**移除**（转启发式正向命中，防名单腐化）。

## B 级（全部已修，批 11b `fd96551`）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| B1 | SqlConsoleView | 执行失败仅 toast，ES 长错误（verification_exception 含行号）6 秒即逝不可回看 | `runErr` + 结果区顶部内联面板（复用 sq-alert 体系，pre 限高 200px）+ 重试；初始空态加 `!runErr` 互斥 | ☑ |
| B2 | LuceneQueryView | 结果区三态系统性缺失（无 loading/无初始空态/0 命中仅 toast/错误仅 toast/`hits.length \|\| took` 判据取巧） | `searched`+`runErr` 双状态位，常驻卡五分支互斥（busy 骨架→错误面板→初始引导→0 命中空态→数据表）；删 0 命中 toast | ☑ |
| B3 | SearchSandboxView | catch 清 response + 仅 toast，失败回落就绪空态（R91b 同款伪装）；白名单理由与实际行为不符 | `runErr` 承载全文，四分支渲染；两处 WHITELIST 移除 | ☑ |
| B4 | SearchTemplatesView | 列表拉取失败仅 toast，左侧显示「还没有模板」真空态文案（R91b 同款） | `loadErr` 分档：失败面板（原因+重试）/ 真空态「新建第一个」保留 | ☑ |

## C 级（29 条，全部已修）

**批 11c `1353d9f`（query/rank 组 16 条）**：DslQueryView queryErr 补重试；PitScrollView 预览空态行 + typo「开射→开启」+ `_shard_doc` 强制 asc 禁 desc；SqlBridgeView convErr 通栏面板（清空旧结果防误读）+ 三栏 minmax(0,1fr)+1000px 断点；ScoreExplainView runErr 面板 + busy 骨架；RankDebugView whyErr/abErr 双路内联 + 切页签清对侧错误（审查修复）；BoostTunerView 右栏三态 + lastMode 原路径重试 + dropped 独立分支/空态文案分基准（审查修复）；MatchMatrixView 补 `.mm-sticky` 定义（左两列冻结真 bug）+ runErr 面板 + catch 清 hits（审查修复）；QueryXrayView vrErr 面板（与 tvErr 一致）+ qx-tbl 滚动包裹 th sticky（opacity 穿透改 color:--tx2）；ProfileFlameView runErr 面板 + 根 padding 收敛全局 .page。

**批 11d `b63fa3d`（analyze 组 + 专项 13 条）**：AnalyzerLabView lane 空态文案 + lane busy 态（校验路径不置位）+ .al-fields 限高 280px；AnalyzeView running 骨架 + 1000px 断点（断点内 .av 放开定高 + `.av-left` 定高 420px 防 Monaco 百分比塌陷——审查修复）；SynonymsManagerView 删双层 padding + 断点；AnalysisSettingsView loadErr 失败面板分档 + friendlyEsError 收敛（审查修复）；SnapshotsView err-bar 与「无快照」空态互斥；IlmView explainErr 面板 + explainLoading 防重入（审查修复）+ 过滤致空档（「被关键字隐藏」+ 清除过滤，照 AliasesView 范式）+ 真空态 `!loadErr` 互斥；AdhocRebuildView `.ar-diff .tbl th` sticky（bg1 不透明，其他 .tbl 不受影响）；BrowserView .bw-bar flex-wrap。

**审查修复合计**：Lucene 0 命中吞分页器软死锁（from>0 时给「回到第一页」回退）、模板错误文案限高、MatchMatrix stale data、RankDebug 跨页签死白区、BoostTuner dropped 误并 v-else、AnalyzeView Monaco 断点塌陷、IlmView 重试防重入、AnalyzerLab 同 lane 连点 busy 提前消失。

## 核销与裁定

- **AnalyzerLabView「hits 契约 bug」核销**：复扫实证不存在——全文件无 `totalHits`/`reduce` 求和，L235 `hits` 是标准 search 响应数组（用途：逐条抽 _source 文本做分词样本），统计显示直接取 `tokens.length`，不可能 NaN。旧报告描述与当前代码不符，以本次核查为准。
- **AdhocRebuildView 裁定保留**：「已被 AdhocWizard/JobList 取代」前提不成立（后两者全仓零引用）；路由 router.ts L165 + SideNav「托管重建」+ App.vue HOST_ONLY 三处在册；1050 行五步向导成熟度全项目最高一档。r105「待收尾」若指取代删除应核销；实际收尾仅 diff 表 sticky 一条（已修）。
- **AdhocRebuildView 页头收敛**（core.md 下轮登记项）：本地 `.page-head/.hd-ic/.sub` 旧值块（10/14/7px）已删，theme.css 全局 --sp token 版接管。全 src 仅剩 OverviewView 的 `margin-bottom:0` 合理覆盖。

## 下轮登记

- **手动工作台组「失败仅 toast」豁免面**：Rank/Boost/Match/Score 等 8 视图本批已升级内联面板，但 threeStateContract MANUAL_WORKBENCH 名单本身未收缩——下轮评估是否把已达标视图移出豁免，让契约测试正向守护。
- **CSS 变量双轨混用**（C 级风格项，未修）：`var(--border,#333)` 兜底 hex 与 `--line` 并存、`--warn` 被当品牌色用，涉及多文件，建议独立批次统一收口主题 token。
- **机检比对**：F1 全量复扫时对 /search-templates、/browser、/sql、/sandbox 等页跑 ux-audit，核对本清单修复在真机部署后的实证表现（重点：Lucene 五分支、SearchTemplates 失败分档、MatchMatrix 左列冻结）。
- **④-⑫ 组遗留断点 1000px（各组轮转时归一，本轮不修）**：TemplatesView L315（quality）、ConfigDriftView L478（quality）、HealthReportView L337（health，紧凑微调语义归 900）、PainlessLabView L234（devx）。~~BulkEditorView L257~~（勘误：实为 data 组，已随 index 组批 12b 归一，见 index.md）。TopBar 1280/1000 双断点已登记 §9 附 A 豁免（R66 iframe 实测标定）。

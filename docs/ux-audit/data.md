# data 组布局与三态审计清单（2026-08-09）

> 方式：静态复扫（UpdateByQueryView/DiffEditorView 逐文件全量通读 + BulkEditorView 复核制 + router/SideNav 注册核对 + threeStateContract/audit-three-state 白名单核对 + 后端契约核对 InternalEsIndexRebuildController）。
> 检查单：DESIGN_SPEC §9 七条 + §9.3 断点 + §9.5 省略可达 + 三态契约（loading → error 内联面板含重试 → EmptyState → 正常渲染）。
> 级别：A 功能性 bug / B 三态缺失或布局硬伤 / C 体验打磨 / D 无需改动。
> 修复：批 G5 `87b60f2`（refactor(console): ux round II data group fixes——B1：UBQ 写链路失败全文内联面板；B3：Diff 加载失败 err-bar 顶置不再伪装空态；B2/B4：双栏断点归一 1100；vitest 60 文件 999 用例全绿、vue-tsc 绿、build 绿）。
> G9 实证（2026-08-09，2.3.1 候选包 7789 真机）：53 页全量复扫错误 0 / 横向溢出 0，本组页面全绿；报告已固化为新基线 baseline.json。

## 概况

- 3 文件分级：**A 0 / B 4 / C 4 / D 1**（D = BulkEditorView 复核通过）。
- 计划点名最高价值项命中：**UBQ 写链路失败仅 toast**（B1）——version_conflict / 脚本编译错等长文失败原因无任何界面留存，toast 一闪即排障线索全丢；按 Bulk 批 12b B1 同构修复（submitErr 状态位 + err-bar 全文内联面板限高可滚 + 重试 + 与结果卡互斥清旧结果）。
- R91b 同源又一例：**DiffEditorView 加载失败仅 toast 后落回「尚未加载文档」EmptyState 伪装空态**（B3）；err-bar 独立顶置（互斥链外）后，doPush 成功重取失败场景自动获得「err-bar 在 + 旧编辑现场保留」形态（G2/G3 教训 1 的标准出口）。
- 双栏断点缺失两例同构（B2/B4）：`.uq-grid`/`.df-grid` `1fr 1fr` 无媒体查询，R99 实测 iframe 可用宽 ~866px 下两卡挤压（Bulk 批 12b 同款硬伤）；归一 §9.3 标准值 1100 堆叠。**计划线索「DiffEditorView 双栏 Monaco 百分比塌陷」与实际不符**：本页无 Monaco（原始/编辑后为 pre/textarea + 自渲染 diff 行，compare 走 utils/docDiff 字段级），AnalyzeView 的「断点内放开定高 + 编辑器容器给定高」修法无处适用，仅补 grid 堆叠即可。
- 白名单裁定（无错配，不动）：三视图均在 MANUAL_WORKBENCH（audit-three-state.mjs L19-27 与 threeStateContract.spec.ts L25-33 两处一致）。UBQ/Bulk 纯手动触发（无 onMounted 拉取）分类成立；DiffEditorView onMounted 为**条件拉取**（仅 URL 带齐 idx+id 或 compare 模式参数齐才拉，R54 分享直达设计），默认进入仍是手动加载，与 G4 移出的 LifecycleView「onMounted 无条件自动拉取甘特」不同构——在册成立。修复后三页均具「重试」/EmptyState 信号，即使将来移出亦过启发式，无腐化风险；contract `fixed` 数组无需变动。
- 路由核对：router.ts nav L73-75（group: data，/bulk、/update-by-query、/doc-diff）+ component L140-142 三页均在册；SideNav 消费同一份 NAV_GROUPS/NAV_ITEMS，图标 Rows3/Pencil/FileCode2 均在 icons 表（SideNav L87-112），无缺口。
- 后端契约核对（教训 6）：`GET /cluster/doc` 透传 `esIndexAdmin.getDoc` 的 ES `_doc` 原始 Map（含 `_version`/`_seq_no`/`_primary_term`/`_source`，InternalEsIndexRebuildController L695-699 注释即「供 diff editor 拉取原文」）——DiffEditor 元信息消费形态正确，无 A 级；UBQ 结果卡 raw JSON 回显为工作台既定形态（见核销）。

## A 级

无（后端契约核对通过，未发现功能性 bug）。

## B 级（全部已修，批 G5）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| B1 | UpdateByQueryView | **写链路失败仅 toast**（计划点名最高价值）：version_conflict / painless 脚本编译错等长文失败原因无界面留存，且上次成功的结果卡残留伪装 | submitErr 状态位 + err-bar 内联面板（**全文直显**不过 friendlyEsError——排障需完整冲突明细，对齐 Bulk 批 12b B1；`.uq-err-msg` 限高 120px 可滚 + pre-wrap）+ 重试重跑 doSubmit（`:disabled` 防重入）+ 与结果卡互斥（失败清旧 result）+ notify 保留（内建 friendlyEsError 收敛） | ☑ |
| B2 | UpdateByQueryView | `.uq-grid` 双栏 `1fr 1fr` 无断点——iframe ~866px 可用宽下「目标/节流」两卡挤压（Bulk R99 同款硬伤） | `@media (max-width: 1100px)` 堆叠 `minmax(0, 1fr)`（S2 归一标准值） | ☑ |
| B3 | DiffEditorView | doFetch 失败仅 toast + 落回「尚未加载文档」EmptyState（R91b 伪装空态同构）；doPush 后重取失败亦无界面出口 | loadErr 状态位 + err-bar 独立顶置（互斥链外，friendlyEsError 收敛 + 重试 doFetch）+ EmptyState 加 `!loadErr` 守卫 + 成功清 err；重取失败时 err-bar 与 df-grid 旧数据并存（教训 1 标准形态） | ☑ |
| B4 | DiffEditorView | `.df-grid` 双栏无断点（同 B2）；`.df-cmp-bar` 对比条窄屏横向溢出风险 | 1100 堆叠 + 同媒体查询内 cmp-bar `flex-wrap: wrap` / 只读提示归行首 | ☑ |

## C 级（4 条，全部已修）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| C1 | UpdateByQueryView | 区块级容器散写 padding/margin/gap px（12/16/24/10 等，S1） | 落梯 token 化 `--sp-1..5`（10→12，同 G4 C4 映射口径）；控件内 padding（.inp/.uq-mode-b/.uq-badge）与亚阶梯微调不动 | ☑ |
| C2 | DiffEditorView | 同 C1 口径散写（含 6/10 非阶梯值） | 落梯 token 化（6→8、10→12）；控件内 padding（.inp/.df-ta）与行级密排（.df-diff-line/.df-cmp-row）不动 | ☑ |
| C3 | DiffEditorView | scoped `.err-bar` 本地定义与 theme.css 全局 `.err-bar` 双轨且形态不一（§7 同类交互同类形态） | 删本地定义走全局（新 loadErr err-bar 即用全局类） | ☑ |
| C4 | DiffEditorView | URL 带齐自动拉取（R54）期间渲染「尚未加载文档」引导空态，与进行中的加载事实不符；按钮 busy 仅 disabled 无文案反馈 | busy && !original 分支「正在加载文档…」（留白节奏对齐 EmptyState，手动工作台从简不造骨架）；「加载文档」按钮 busy 态文案「加载中…」 | ☑ |

## D 级

| # | 文件 | 复核结论 | 状态 |
|---|------|------|------|
| D1 | BulkEditorView | **复核通过**（复核制，未全量通读式改动）：批 12b B1 修复在码——submitErr 状态位（L141 注释「与 result 互斥（失败即清旧结果）」）、err-bar 全文内联面板 + 重试且 `:disabled="submitting"` 防重入（L79-82 `err-bar rise-in be-err`）、与结果卡 `v-else-if` 互斥（L83）、失败清旧 result + notify 透传（L221-225）、提交防重入（submitting + opsCount 双闸 L19）；页头已收敛全局 `.page-head`（L4）、间距全 `--sp-*` token、断点 `@media (max-width: 1100px)` 归一（L264）；MANUAL_WORKBENCH 在册两处一致且纯手动分类成立。grep 信号：`submitErr` / `err-bar rise-in be-err` / `v-else-if="result"` / `var(--sp-` / `page-head`。无新硬伤，未改动 | ☑ |

## 核销与裁定

- **UBQ loadEstimate 预估失败仅 toast**：辅助读操作（非主写链路），notify 内建 friendlyEsError 透传原因、estimateN 置 null 不残留旧值，重跑即重试——对齐 G4 B5（ilmStart/ilmStop）/G1/G3 手动操作达标裁定，不修；主写链路（doSubmit）已按 B1 升内联面板，价值分层正确。
- **UBQ 结果卡 raw JSON 直显**：工作台原始回显为既定形态（G4 Lifecycle rollover/move 同裁定——原始响应是排障依据；REST/DevTools 同），不修；JsonTree 化属功能增强，见下轮登记。
- **写/读链路 err-bar 文案分野**：UBQ 写链路**全文直显**（对齐 Bulk B1——version_conflict 明细/脚本栈必须完整）；Diff 读链路**过 friendlyEsError**（对齐 SlmView G4 B2——index_not_found 等可读性优先）。分野依据为操作性质，非组内不一致。
- **err-bar 重试直跑 doSubmit/doFetch**：与 Bulk 批 12b 同构（重跑即重试）；UBQ 重试会再过 askConfirm 确认弹层（critical/warn 分级守卫不因重试绕过），符合 §8.1。
- **DiffEditor diffLines 朴素行比对**（无 LCS）：utils/docDiff.ts 头部注释已记名定位（compare 走字段级 diffDocFields），既有设计取舍，不修。
- **DiffEditor compare 模式 cmpErr 既有 err-bar**（L58-61，R41§1「失败要给原因 + 可重试，不伪装无差异」）：W2-3 已达标，C3 删本地样式后走全局 err-bar 形态更统一，语义不变。

## 下轮登记

- **UBQ 结果卡结构化**：raw `<pre>` JSON 可评估 JsonTree 折叠化（功能增强，非硬伤）。
- **UBQ/Diff 页头本地类未收敛全局 `.page-head`**：全站仅 7 视图收敛（批 12b 单点），G1-G4 各组同态保留本地页头类（结构已符合 §7）——待统一批次收口，不单页突进。
- **Diff compare 模式 cmpBusy 无加载指示**（仅按钮文案「对比中…」，结果区保持上一帧）：手动工作台豁免口径内，下轮评估是否补 busy 分支。
- **Diff `.df-topbar` 未设换行**：三字段 + meta 在 <1100 宽度横排挤压为观察项（1100 断点内 grid/cmp-bar 已堆叠，topbar 实测可再评）。
- **Diff 条件自动拉取是 MANUAL_WORKBENCH 边界 case**：若 G8 启发式加固按「凡 onMounted 含 api 调用即移出」口径，本页需复评（当前分类依据：默认进入不拉取、用户点击为主导）。
- **EmptyState 组件 padding 34px 归梯批次**（复审 M1）：`.df-loading` 刻意对齐 EmptyState 既有 `padding: 34px 16px` 而未 token 化——源头在 EmptyState 组件本身（34 非 --sp-1..6 阶梯），下轮统一批次将 EmptyState 与各对齐点一起归梯或立名 token，不单页突进。

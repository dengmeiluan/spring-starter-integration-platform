# quality 组布局与三态审计清单（2026-08-09）

> 方式：静态复扫（TemplatesView/TemplateGalleryView/ConfigValidatorView/ConfigDriftView/IndexOptimizerView 逐文件全量通读 + router/SideNav 注册核对 + threeStateContract/audit-three-state 白名单核对 + 后端契约核对 ConfigLabService/ConfigValidationReport/ConfigIssue/EsIndexAdmin.inspect/InternalEsIndexRebuildController cluster/force-merge）。
> 检查单：DESIGN_SPEC §9 七条 + §9.3 断点 + §9.5 省略可达 + 三态契约（loading → error 内联面板含重试 → EmptyState → 正常渲染）。
> 级别：A 功能性 bug / B 三态缺失或布局硬伤 / C 体验打磨 / D 无需改动。
> 修复：批 G6 `c46c6cc`（refactor(console): ux round II quality group fixes + breakpoint normalization——B1/B4/B7/B8：四例失败态 err-bar 独立顶置不再伪装空态；B2/B5：loading 初值 true 首帧不闪空态；B3/B6：断点归一 1100 两处；vitest 61 文件 1017 用例全绿、vue-tsc 绿、build 绿）。
> G9 实证（2026-08-09，2.3.1 候选包 7789 真机）：53 页全量复扫错误 0 / 横向溢出 0，本组页面全绿；报告已固化为新基线 baseline.json。全量唯一截断增量 /config-drift wide +5 逐条核对为本组 G6-S3 的 §9.5 设计内省略（`:title` 可达），非回归。

## 概况

- 5 文件分级：**A 0 / B 8 / C 7 / D 1**（D = TemplateGalleryView 网格断点核对结论）。
- **失败态「困链/伪装空态」一组四例**（B1/B4/B7/B8），全是 G2/G3 教训 1 与 R91b 的同构变体：
  - TemplatesView/ConfigDriftView 的 loadErr 分支**困在数据互斥链内**——有旧数据刷新失败时 rows/body 分支获胜，loadErr 无渲染出口退化为仅 toast（G2/G3 各抓过一例的同款）；
  - ConfigValidatorView 校验失败仅 toast 且 report 保持 null → 落回「粘贴 settings / mapping」引导空态；IndexOptimizerView 扫描失败仅 toast + `snap=null` → 伪装「尚未扫描任何索引」（R91b 同构）。
  - 统一修复：err-bar 独立于互斥链顶置（读链路 friendlyEsError 收敛 + 重试），EmptyState 系分支加守卫，有旧数据时 err-bar 与旧数据并存；ConfigValidatorView 另记 `lastDryRun` 供重试重跑同模式。
- **计划点名断点 2 处均归一 1100**（B3/B6）：两处断点内规则均为「双栏 grid → 单栏」堆叠语义，§9.3 口径取 1100（非 900 紧凑微调）；TemplatesView 堆叠后 Monaco host `calc(100% - 42px)` 父高链 indefinite 会塌陷，按 AnalyzeView 先例放开页面定高 + 编辑器列定高 480px。ConfigDriftView L477 原注释「复用 theme.css 既有的 1000px」已过期（theme.css 现无任何 1000px @media，R66 已收口 900），已改写指向 §9.3 双档标准。
- **白名单裁定（在册一致、分类成立，本组不移出）**：ConfigValidatorView/IndexOptimizerView 在 MANUAL_WORKBENCH（audit-three-state.mjs L19-27 与 threeStateContract.spec.ts L25-33 两处一致）。ConfigValidatorView 无 onMounted 拉取（纯手动触发）分类成立；IndexOptimizerView onMounted 为**条件拉取**（仅 URL 带 `?idx=` 才 scan，R50 分享直达设计），默认进入仍是手动加载，与 G5 DiffEditorView 先例同构、与 G4 移出的 LifecycleView「无条件 onMounted 拉取」不同构——在册成立。修复后两页均具「重试」err-bar + EmptyState 信号，**达标待 G8 移出**（G6 特殊口径：本组不动名单，G8 统一收缩批处理）；contract `fixed` 数组无需变动。TemplatesView/ConfigDriftView 为自动加载页、不在任何名单，启发式守护通过（重试 + 空态信号在）；TemplateGalleryView 纯静态无 api 调用，不触发启发式。
- 路由核对：router.ts nav L62-66（group: quality，/templates、/templates-gallery、/config-validator、/config-drift、/optimizer）+ component 五页均在册；SideNav 消费同一份 NAV_GROUPS/NAV_ITEMS，图标 FileCode2/BookOpen/ShieldCheck/GitCompareArrows/Wand2 均在 icons 表，无缺口。
- 后端契约核对（教训 6）：`POST /config-lab/validate` → ConfigValidationReport.toMap `{valid,dryRunExecuted,dryRunPassed,elapsedMs,errorCount,warnCount,infoCount,issues[{layer,severity,code,path,message,suggestion?}]}`、`GET /config-lab/drift/keys` → `[{indexKey,alias,hasMapping}]`、`GET /config-lab/drift` → `{settingsDiff{onlyInCode,onlyInLive,different[{key,code,live}],clean},mappingEqual,...}`、`GET /cluster/inspect` → `{settings:{idx:{k:v}},mappings:{idx},settingsError?,mappingsError?}`、`POST /cluster/force-merge` → `{error:true,message}` 或 `{ok:true,...}`——五视图消费形态与后端实际返回一一吻合，无 A 级。

## A 级

无（后端契约核对通过，未发现功能性 bug）。

## B 级（全部已修，批 G6）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| B1 | TemplatesView | loadErr 分支困在互斥链内（`v-else-if="filtered.length"` 之后）——有旧列表刷新失败时 rows 分支获胜，失败无渲染出口退化为仅 toast（G2/G3 教训 1 同构） | err-bar 独立顶置（列表卡 card-t 下、互斥链外，`.tv2-err` 补卡内边距）+ 真空 EmptyState 加 `!loadErr` 守卫 + 读链路 friendlyEsError 收敛 + 重试 `:disabled="loading"` 防重入；有旧 rows 时并存 | ☑ |
| B2 | TemplatesView | `loading = ref(false)`——首帧（onMounted 拉取未完成）闪「集群没有任何模板」真空文案 | 初值 true + 既有骨架守卫 `loading && !filtered.length`；骨架内联 style 收编 `.tv2-skel`/`.tv2-skel-b` | ☑ |
| B3 | TemplatesView | **断点 1000 → 归一 1100（计划点名 1/2）**：断点内规则为 `.tv2-grid` 双栏→单栏堆叠语义；原注释「断点同 theme.css:584 的 R66」已过期；且堆叠后 Monaco host `calc(100% - 42px)` 父高链 indefinite 塌陷 | `@media (max-width: 1100px)`：`.tv2` 放开定高（height:auto; min-height:100%）+ grid 单栏 + `.tv2-editor` 定高 480px（AnalyzeView L294-301 同构先例） | ☑ |
| B4 | ConfigDriftView | loadErr EmptyState 困互斥链内——有旧 keys 刷新失败时 `v-else` body 分支获胜，loadErr 无渲染出口退化为仅 toast（本组核心一例） | err-bar 独立顶置（页头下、互斥链外）+ 真空 EmptyState 加 `!loadErr` 守卫 + body 分支 `v-else` 改 `v-else-if="keys.length"`（否则 keys 空+loadErr 时误渲染空 body）+ 收敛 + 重试；有旧清单时并存 | ☑ |
| B5 | ConfigDriftView | `loadingKeys = ref(false)`——首帧闪「当前宿主没有注册 ManagedEsIndex」假空态 | 初值 true，首帧即「正在拉取对象清单…」 | ☑ |
| B6 | ConfigDriftView | **断点 1000 → 归一 1100（计划点名 2/2）**：断点内规则为 `.cd-body` 双栏→单栏堆叠语义；L477 注释「断点值复用 theme.css 既有的 1000px，不新造断点」已过期 | 1100 堆叠 + 注释改写指向 §9.3 双档标准（theme.css 现无任何 1000px @media，R66 已收口 900） | ☑ |
| B7 | ConfigValidatorView | 校验失败仅 toast 且 report 保持 null → 落回「粘贴 settings / mapping」引导空态（R91b 同构）；无「重试」信号（G8 移出条件不达） | validateErr 状态位 + err-bar 独立顶置（读链路收敛 + 重试）+ `lastDryRun` 记录本次模式供重试重跑同模式 + 引导 EmptyState 加 `!validateErr` 守卫 + applyTemplate/doImport 清 report 处同步清 err；有旧报告再失败并存（不清 report） | ☑ |
| B8 | IndexOptimizerView | 扫描失败仅 toast + `snap=null` → 伪装「尚未扫描任何索引」空态（R91b 同构）；有旧快照重扫失败清旧数据 | scanErr 状态位 + err-bar 独立顶置（收敛 + 重试重跑 scan）+ 引导 EmptyState 加 `!scanErr` 守卫 + **不再 null snap**（有旧快照并存） | ☑ |

## C 级（7 条，全部已修）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| C1 | TemplatesView | 内联 style 三处（骨架 padding:10px/margin-bottom:6px、清除过滤 margin-left:8px、编辑器操作区布局）+ scoped `.empty`（30px）与全局（34px 16px）双轨 + 区块级散写 px | 收编 `.tv2-skel`/`.tv2-skel-b`/`.tv2-clr`（过滤逃生口按钮间距走 scoped，教训 4）/`.tv2-ed-acts`；删 scoped `.empty` 走全局；间距落梯 token 化（10→12、6→8、14→16 等，同 G4/G5 映射口径）；控件内 padding 与亚阶梯不动 | ☑ |
| C2 | TemplatesView | `.tv2-hint` 自造 40px 留白引导块（S6 四态归位） | 归位 EmptyState（`:icon="FileCode2"` + 教学说明走逃生舱插槽），`.tv2-ed-empty` 只补「撑满编辑器列 + 垂直居中」，留白归组件一处所有 | ☑ |
| C3 | ConfigDriftView | `.cd-item` 长键名/别名无省略（S3/§9.5），verdict 徽章 absolute 可能压字；`.cd-tbl td` 长 mono 键值（index.routing.allocation.*）无 overflow 策略，撑爆表格被卡片 overflow:hidden 裁断不可达 | 省略三件套 + `:title` 全名可达 + `.cd-item.hasv` 右 padding 让位徽章；`.cd-tbl td` 补 `overflow-wrap: anywhere` | ☑ |
| C4 | ConfigDriftView | 区块级散写 px（9/10/11/14/20/7 等非阶梯值） | 落梯 token 化（9→8、10→12、11→12、14→16、20→16、7→8）；chip 系行级密排与亚阶梯不动 | ☑ |
| C5 | ConfigValidatorView | 校验/导入/建索引按钮 busy 仅 disabled 无 in-flight 文案（教训 7 组内口径）+ 区块级散写 px | 「校验中…」/「拉取中…」/「创建中…」三处 pending 文案；间距落梯 token 化；控件内 padding 不动 | ☑ |
| C6 | IndexOptimizerView | 页头标题 15px（G4 C3 先例归一 16px）；applyChecked 无 pending 位——确认后可双击重入；区块级散写 px | 页头 16px；applying 防重入（守卫 + `:disabled` + 「下发中…」+ finally 复位，与既有 force_merge「合并中…」组内口径一致）；间距落梯 token 化（14→16、18→16、10→12 等） | ☑ |
| C7 | TemplateGalleryView | 页头标题 15px；区块级散写 px | 页头 16px；间距落梯 token 化；chip/行级密排不动 | ☑ |

## D 级

| # | 文件 | 复核结论 | 状态 |
|---|------|------|------|
| D1 | TemplateGalleryView | **卡片网格断点语义核对（计划线索）结论：无需 @media**——`.tg-grid` 为 `repeat(auto-fill, minmax(340px, 1fr))`，auto-fill 内在承担响应式（容器够宽自动多列、不足自动单列），§9.3 双档标准不适用本页；过滤致空 EmptyState + 清除逃生口（R41 §1）已在码；纯静态无 api 调用不触发三态启发式 | ☑ |

## 核销与裁定

- **ConfigDriftView 详情区 driftErr 既有内联面板**（进行态 `.cd-progress` / 失败态含重试，L47-55）：进行态/失败态语义非空态，保留自有 class 为既有裁定（头部注释已记名），达标不修；本组 B4 只动「对象清单」主链路。
- **ConfigValidatorView 断点本已归一**：`.cv-grid` `@media (max-width: 1100px)` 堆叠 + Monaco 定高 300px 无塌陷风险——计划点名仅 TemplatesView/ConfigDriftView 两处，本页核对通过未动。
- **IndexOptimizerView force_merge 链路本已达标**：critical 确认 + guardText 输入确认 + segMerging pending + finally 复位 +「合并中…」文案 + 后端 `{error,message}` 契约分支处理——核对通过未动；C6 只补齐「应用勾选」写链路的同款防重入。
- **err-bar 重试直跑 load/loadKeys/doValidate/scan**：与 G5 同构（重跑即重试）；doValidate/scan 均为读性质（Dry-run 临时索引建成即删、scan 只读 _settings/_cat），无确认门绕过问题；applyChecked 确认门在 applying 守卫之前，重试/重复点击不绕过（测试锁 askConfirm 次数）。
- **写/读链路 err-bar 文案分野**：本组四处 err-bar 全为读链路（templates/driftKeys/validate/scan），统一过 friendlyEsError（对齐 SlmView G4 B2、Diff G5 B3）；写链路（保存模板/建索引/下发优化/force_merge）维持 notify 透传原文——分野依据为操作性质，与 G5 裁定一致。
- **TemplatesView 骨架保留 SkeletonBox**：列表页骨架为既有形态（R45），手动工作台从简口径不适用本页（自动加载列表页）； err-bar 卡内边距 `.tv2-err` 为全局类卡片语境补丁，非双轨。

## 下轮登记

- **`.rise-in` 类名无 CSS 定义**：theme.css 仅有 `@keyframes rise-in` 与 `.rise` 工具类，`err-bar rise-in` 写法自 G5 起扩散 20+ 处（SlmView/LifecycleView/TasksView/DiffEditorView 等），实际无入场动画效果——全站统一批次裁定（改 `.rise` 或补 `.rise-in` 定义），不单页突进；本组新增 err-bar 沿用 G5 canonical 写法保持组内一致。
- **本组 5 页页头本地类未收敛全局 `.page-head`**（.cd-hd/.cv-hd/.io-hd/.tg-hd 等）：结构已符合 §7，收敛属全站统一批次事项（G5 登记口径），不单页突进。
- **EmptyState 组件 padding 34px 归梯批次**（G5 复审 M1 同源登记）：34 非 --sp-1..6 阶梯，源头在组件本身，下轮统一批次归梯或立名 token；本组 `.tv2-ed-empty`/`.tg-empty` 只补布局契约不含 padding。
- **全站非双档 @media 余量如实清单**（G6 复审修正：原表述「仅剩 AliasesView 一例」失实，实际余 3 处）：
  - AliasesView L497 `@media (max-width: 760px)`：轮 I 遗留（轮 I 已闭环发布），全站 @media 复扫时归一 §9.3 双档。
  - PainlessLabView L234 `@media (max-width: 1000px)`（.pl-body 双栏→单栏堆叠 + 「断点同 theme.css」同款过期注释）：**已在 G7 计划点名**，G7 处理，与本组两处同构。
  - TopBar.vue L186 `1280px` / L192 `1000px`（组件级紧凑微调，G6 审查新发现）：不在任何组计划点名内——下轮评估语义（紧凑微调应归 900？1280 超宽档是否合理保留），不属本组修。
  - AnalyzeView.vue L294 注释仍写「复用 TemplatesView 既有的 1000px」（其断点已是 1100，search 组文件、本组通读范围外）：注释订正随下轮。
- **TemplatesView `.tv2-row-name` 长模板名折行**：280-380px 列宽内长名自然换行不溢出（无 nowrap），观察项——若实际出现超长无断点 name 再补省略三件套。
- **TemplateGalleryView `.tg-grid` minmax(340px) 极窄溢出**：容器 <340px 时轨道最小宽会横向溢出——嵌入 iframe 可用宽 ~866px 不触发，观察项。
- **ConfigValidatorView/IndexOptimizerView 达标待 G8 移出 MANUAL_WORKBENCH**：两页修复后均具「重试」err-bar + EmptyState 信号，过启发式；按 G6 特殊口径本组不动名单，G8 统一收缩批处理（两处名单同步：audit-three-state.mjs + threeStateContract.spec.ts）。

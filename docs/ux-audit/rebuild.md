# rebuild 组布局与三态审计清单（2026-08-09）

> 方式：静态全量复扫（3 视图逐文件通读 + AdhocRebuildView 复核制 + router/SideNav 注册核对 + threeStateContract/audit-three-state 白名单核对）。
> 检查单：DESIGN_SPEC §9 七条 + 三态契约（loading 骨架 → error 内联面板含重试 → EmptyState → 正常渲染）。
> 级别：A 功能性 bug / B 三态缺失或布局硬伤 / C 体验打磨 / D 无需改动。
> 修复：批 G3 `6f1efc2`（refactor(console): ux round II rebuild group fixes）。
> G9 实证（2026-08-09，2.3.1 候选包 7789 真机）：53 页全量复扫错误 0 / 横向溢出 0，本组页面全绿；报告已固化为新基线 baseline.json。

## 概况

- 4 文件分级：**A 2 / B 5 / C 9 / D 1**（D = AdhocRebuildView 复核通过）。
- A 级同出 ReindexAdvancedView 提交链路：① 未展开 body 时提交的是挂载时刻播种的陈旧 rawBody（watch 门控 `showBody`，表单后填的 dest.index 进不了 body）；② query JSON 非法被 `catch{/* leave raw */}` 静默剔除，reindex 退化为全量执行。两者都是「用户意图与实际提交 body 不符」的写操作隐患。
- B 级两类同构：「失败仅 toast」（Xmigrate 连接检查/启动、ReindexPreview 预估——计划点名的三步失败路径）与「缺 loading 分支，首载闪错误空态」（Xmigrate 作业表，G1 B3/G2 B6 同构）。
- 白名单裁定（纠偏计划表述）：**XmigrateView 不在任何名单**——契约测试靠启发式正向命中在守（err-bar「重试」+ `.empty` 空态词），计划「三者均在 MANUAL_WORKBENCH」与名单事实不符，以代码为准；ReindexAdvanced/ReindexPreview 在 MANUAL_WORKBENCH（threeStateContract.spec.ts L29 + audit-three-state.mjs L23），达标后**不动**，记「已达标待 G8 移出」；AdhocRebuildView 在 WHITELIST（L20/L12），复核通过不动。
- 路由核对：router.ts nav L88-92（group: rebuild）+ component L116/128/137/165 四页均在册，SideNav 消费同一份 NAV_GROUPS，无缺口。

## A 级（全部已修，批 G3）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| A1 | ReindexAdvancedView | submit 取 `rawBody.trim() \|\| buildBody()`，而 rawBody 在 onMounted 播种后仅当 showBody=true 才随表单同步——从未展开 body 的用户提交的是挂载时刻快照（dest.index=''、源为进入页时的旧值），确认弹层里 body 与表单意图不符 | bodyTouched 脏标记：watch 去 showBody 门控改 `!bodyTouched` 门控（未手编时 body 恒随表单，含收起态）；手编/carry 注入置 touched；「由表单重建」归位 false；submit 按 `bodyTouched ? rawBody : buildBody()` 取舍 | ☑ |
| A2 | ReindexAdvancedView | query JSON 非法时 `catch { /* leave raw */ }` 静默把 query 剔出 body——意图过滤的 reindex 退化为全量执行，无任何提示 | srcQueryErr computed + JsonArea 下方内联警示（退化为全量的后果前置）+ submit 阻断（notify warning 并 return，不进确认弹层） | ☑ |

## B 级（全部已修，批 G3）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| B1 | XmigrateView | 作业表无 loading 分支：onMounted 自动拉取期间 jobs=[] 且 loadErr='' → 直接渲染「暂无迁移作业」，首载闪错误空态（G1 B3 RemoteClusters/G2 B6 Watcher 同构） | jobsLoading 状态位（初值 true，try/finally 复位）+ `jobsLoading && !jobs.length` 骨架（SkeletonBox×3）前置；互斥链：骨架 → 表 → err-bar → EmptyState；轮询/手动刷新有旧数据不闪骨架 | ☑ |
| B2 | XmigrateView | 连接检查（跨集群连接失败，计划点名）仅 toast + `remoteIndices=[]`——索引 chips 区整区消隐，toast 即逝后失败现场归零，证书/认证/超时原因不可回看 | checkErr 状态位 + 连接区下方内联 err-bar（friendlyEsError 全文 + 重试 check）；check 入口与 onSrcConnChange 清 checkErr | ☑ |
| B3 | XmigrateView | 启动迁移失败（任务提交失败，计划点名）仅 toast，后端校验长错误不可回看 | startErr 状态位 + 表单底部内联 err-bar（全文 + 重试=重开 warn 级确认弹层，写操作重确认不旁路）；doStart 入口清 startErr | ☑ |
| B4 | ReindexAdvancedView | 提交失败面板只显「失败」二字，message 埋在折叠的「原始响应」details 里，无重试按钮、未过 friendlyEsError | err 分支内联全文（friendlyEsError，`.ra-err-full` 限高 160px 可滚）+ 重试按钮（重跑 submit 含再确认）+ 原始响应 details 保留 | ☑ |
| B5 | ReindexPreviewView | 预估失败仅 toast + result=null 回落「选择源索引后点击『运行预估』」初始引导——失败伪装未运行（R91b 同源，计划点名预估失败分档） | runErr 状态位 + 右栏顶部独立 err-bar（friendlyEsError 全文 + 重试 run，err-bar 独立于数据分支——G2 审查教训形态）；run() 入口不再清 result，重跑失败保留旧预估；分支互斥：err-bar 常驻顶部 → busy 且无旧结果「运行中…」→ 引导 → 结果 | ☑ |

## C 级（9 条，全部已修）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| C1 | XmigrateView | 「暂无迁移作业」用旧全局 `.empty` 裸文案（○ 符号），未归位组件（S6） | 换 EmptyState（icon ListTodo + hint「上方新建迁移，或点右上角刷新」） | ☑ |
| C2 | XmigrateView | `.xm-form` / `.xm-cfg-grid` 双栏 1fr 1fr 无响应式断点，窄屏互挤（G1 C6 同构） | §9.3 标准值：`@media (max-width: 1100px)` 堆叠为单栏 | ☑ |
| C3 | XmigrateView | `.xm-conn` 五控件单行 flex 无 wrap，窄屏挤压（resume modal 同款已有 `flex-wrap:wrap` 先例） | 补 `flex-wrap: wrap` | ☑ |
| C4 | 三文件 | 区块级容器散写 padding/margin/gap px（10/14/20/26/6/5 等非阶梯值）+ Xmigrate 3 处内联 margin（err-bar/modal 内） | 落梯 token 化 `--sp-1..6`（10→12、14→16、20→16、26→24、6→8、5→4、32→--sp-6）；亚阶梯（≤3px）微调、控件内 padding、尺寸值与 margin-left:auto 对齐 hack 不动（G1/G2 同口径） | ☑ |
| C5 | ReindexAdvancedView | 页头标题 `.ra-hd-tt` 15px，与 §7 体系不齐（全局 .page-head h2 16，G1 C11/G2 C3 先例） | 归 16px | ☑ |
| C6 | ReindexPreviewView | 0 命中分档（计划点名）仅在建议区多一条 ⚠ li，四张 KPI 卡照常刷 0/—，分档不醒目 | 结果区顶部 warn 语义警示条「过滤后 0 命中——Reindex 无意义：调整查询过滤器或换源索引再估」，原 li 去重 | ☑ |
| C7 | ReindexPreviewView | `.rp-body` 双栏（1fr 1.4fr）无断点窄屏互挤；`.rp-cards` 4 栏紧凑屏互挤 | `1100px` 堆叠单栏（双栏堆叠语义）；`900px` 卡片落 2 栏（紧凑微调语义） | ☑ |
| C8 | ReindexPreviewView | 初始引导为 `.rp-empty` 裸文案，未归位组件（S6） | 换 EmptyState（icon Calculator）；「运行中…」保留文案态（§1 允许 spinner+文案） | ☑ |
| C9 | ReindexPreviewView | `.rp-sel`/`.rp-in` 死样式（模板无对应元素，源/目标均为 IndexPicker 自带样式） | 删除 | ☑ |

## D 级

| # | 文件 | 复核结论 | 状态 |
|---|------|------|------|
| D1 | AdhocRebuildView | **复核通过**（复核制，未全量通读）：批 11d `.ar-diff .tbl th` sticky 修复在码（L1039，bg1 不透明）；「重试」信号在（L725 注释语义）、失败路径全 notify 透传（校验 L403/407、探测 L681、启动 L708、中止 L740、放行 L787）；WHITELIST 理由（五步向导主流程无列表空态问题）仍成立；路由/SideNav/HOST_ONLY 在册（search.md 裁定）。无新硬伤，未改动 | ☑ |

## 核销与裁定

- **XmigrateView fetchCfg（拉取源 mapping/settings 预览）失败仅 toast**：手动按需操作，按钮原位保留重跑即重试——对齐 G1 ClusterSettings 保存/G2 Diag 探测「手动触发写/读操作达标」裁定，不修。
- **XmigrateView abort/resume/parseUrl 失败 toast**：手动写操作与输入解析，notify 内建 friendlyEsError 透传，重跑即重试，达标；doAbort 3s 撤销窗、表格键盘导航、TSV 导出为已验收交互，不动。
- **连接检查成功但旧集群 0 索引**：成功 toast 已记数（「旧集群 0 个索引」），chips 区消隐=无内容可展示，非空态缺口。
- **ReindexPreview busy 态**：「运行中…」文案态符合 §1（骨架屏或 spinner+文案二选一），保留；重跑且有旧结果时给「更新中…」小条防静止误读。
- **ReindexAdvanced `@media (max-width: 900px)`**：标准值（4 栏→2 栏紧凑微调语义），核对断点内 `.ra-f.wide span 2` 在双栏下表现正确，不动。
- **XmigrateView 无 §7 页头 / ReindexPreview 工具条代页头**：对齐 G2 C8 口径不修（无既有 head 类可沿用，新造页头类与跨组统一批次冲突），转下轮登记。
- **ReindexAdvanced 结果面板成功分支**：taskId/took/total 分行 + 原始响应 details + 任务树跳转已齐备，非缺口。

## 下轮登记

- **XmigrateView / ReindexPreviewView 页头缺失**（卡片标题/工具条代页头）：并入 G1/G2 已登记的「跨组页头统一批次」，避免各组各改造成样式漂移。
- **CSS 双轨变量**：ReindexAdvancedView 成规模 `var(--panel,#1a2129)`/`var(--border-subtle,#26303d)`/`var(--text-muted,#8a94a3)`/`var(--brand,#4a9eff)`/`var(--bg-alt,#0e141b)`/`var(--text,#eaeef5)` 兜底 hex 链——theme.css L67-95 有别名兜底非裸奔，独立批次统一收口（纪律约束，本轮未动）。
- **白名单表述纠偏留痕**：G8 收缩名单时，XmigrateView 无需移出（本就不在名单），ReindexAdvanced/ReindexPreview 自 MANUAL_WORKBENCH 移出，AdhocRebuild 自 WHITELIST 移出；Xmigrate 修复后已由启发式正向守护。
- **F1 机检比对**：/adhoc-rebuild、/xmigrate、/reindex-advanced、/reindex-preview 四页跑 ux-audit，重点核对 Xmigrate 骨架/err-bar 互斥与 1100 堆叠、ReindexPreview 失败分档与 0 命中警示、ReindexAdvanced body 同步与 err 面板的真机表现。

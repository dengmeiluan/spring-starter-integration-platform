# protect 组布局与三态审计清单（2026-08-09）

> 方式：静态全量复扫（SlmView/LifecycleView 逐文件通读 + SnapshotsView/IlmView 复核制 + router/SideNav 注册核对 + threeStateContract/audit-three-state 白名单核对 + 后端契约核对 EsIndexAdmin）。
> 检查单：DESIGN_SPEC §9 七条 + §9.3 断点 + §9.5 省略可达 + 三态契约（loading 骨架 → error 内联面板含重试 → EmptyState → 正常渲染）。
> 级别：A 功能性 bug / B 三态缺失或布局硬伤 / C 体验打磨 / D 无需改动。
> 修复：批 G4 `34dd8d5`（fix(console): ux round II protect group fixes——A1：Lifecycle 甘特策略名按后端数组契约渲染；vitest 59 文件 987 用例全绿、vue-tsc 绿、build 绿）。
> G9 实证（2026-08-09，2.3.1 候选包 7789 真机）：53 页全量复扫错误 0 / 横向溢出 0，本组页面全绿；报告已固化为新基线 baseline.json。Lifecycle 甘特策略名真机渲染复核通过（ilm-history-ilm-policy 等真实策略名，A1 修复生效）。

## 概况

- 4 文件分级：**A 1 / B 5 / C 6 / D 2**（D = SnapshotsView / IlmView 复核通过）。
- A1 出自跨视图契约比对：后端 `/cluster/ilm/policies` 返回**数组** `[{name, policy, ...}]`（EsIndexAdmin.listIlmPolicies 把策略名塞进 `row.name`），IlmView 按数组消费（正确），LifecycleView `fmtPolicies` 却按 name→def 映射 `Object.entries`——甘特策略名全部渲染成数组下标 0/1/2…（title 同步错）。
- B 级两类同构：「缺 loading 分支，首载闪错误空态」（Slm/Lifecycle，G1 B3/G2 B6/G3 B1 同构）与「失败伪装/零反馈」——Lifecycle policies `.catch(() => [])` 伪装「无策略」空态（R91b 同源）、status `.catch(() => null)` 静默显 '—'（§8.2 禁静默）、ilmStart/ilmStop 无 catch 零反馈；SlmView 单 try/catch 双源污染——slmStatus HTTP 失败翻 `available=false` 误报「SLM 不可用」并隐藏已加载策略卡（G2 多源各立状态位教训）。
- 后端契约要点（修复依据）：slmPolicies/slmStatus 的 **ES 层失败被后端兜底为 `available=false` + reason**（EsIndexAdmin L1773-1803），前端 catch 只接 console HTTP 层失败——故 err-bar 接 HTTP 层，`available=false` 走既有降级 alert（R92-A2 设计保留），两通道不混。
- 白名单裁定（纠偏在册错误）：**LifecycleView 在 MANUAL_WORKBENCH**（threeStateContract.spec.ts 原 L27 + audit-three-state.mjs 原 L21），但 onMounted 自动拉取甘特——豁免理由「加载由用户点击触发（非 onMounted 自动）」不成立，属错误分类；补齐三态后启发式正向命中（`await api.ilmStart` / 「重试」/ 「暂无 ILM 策略」+ EmptyState），本轮**自两处名单移出**并加入 contract `fixed` 数组锁定（G3「达标待 G8」针对分类成立的手动工作台，本页是分类错误，不等 G8）；SlmView/SnapshotsView/IlmView 不在任何名单，启发式在守，在册与行为一致。
- 路由核对：router.ts nav L94-97（group: protect，slm minVer 7.4 / ilm minVer 6.6 既有降级徽标不动）+ component L123/125/133/149 四页均在册，SideNav 消费同一份 NAV_GROUPS/NAV_ITEMS 且图标 Camera/ShieldCheck/Recycle/Layers 全在 icons 表，无缺口。

## A 级（已修，批 G4）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| A1 | LifecycleView | `fmtPolicies` 把后端数组响应当 name→def 映射遍历：`Object.entries(数组)` 得出键 "0"/"1"/"2"——甘特策略名与 `:title` 全部渲染成数组下标（后端契约：数组 row 自带 name，EsIndexAdmin.listIlmPolicies L1428-1441） | 数组契约分支：`Array.isArray(raw)` → 取 `row.name` 作键（保留旧映射形态兼容）；用例锁 `.lc-gantt-label` 文本 = 真实策略名 | ☑ |

## B 级（全部已修，批 G4）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| B1 | SlmView | 无 loading 分支：首载期间 policyRows=[] 直接渲染「当前无 SLM 策略」EmptyState（G1 B3/G2 B6/G3 B1 同构） | loading 初值 true + `loading && !policyRows.length` 骨架（SkeletonBox×3，72px 对齐卡片节奏）前置；EmptyState 加 `!loadErr` 守卫 | ☑ |
| B2 | SlmView | 单 try/catch 双源：slmStatus HTTP 失败 → catch 翻 `available=false` → 误报「SLM 不可用」+ 已加载策略卡整区隐藏（G2 DiagView 多源教训）；stats 后端兜底 `available=false` 时 status=null 静默消隐 | loadErr/statsErr 各立状态位：策略 HTTP 失败 err-bar 独立顶置（friendlyEsError 全文+重试，旧卡保留）；stats 失败降级提示条（warn 语义+重试）；`available=false` 仅接后端 ES 层兜底；reason 统一过 friendlyEsError | ☑ |
| B3 | LifecycleView | policies `.catch(() => [])` → 失败渲染「无策略或集群不支持 ILM」伪装空态（R91b 同源，计划点名「列表 loadErr 分档」） | loadErr + err-bar 独立顶置（全文+重试 load）+ 空态互斥（`!loadErr`）+ 骨架分支（busy 初值 true）；成功才清 err，失败保留旧甘特 | ☑ |
| B4 | LifecycleView | status `.catch(() => null)` → 页头显 '—'，失败与「未知」不可分（§8.2 静默吞错） | stsErr 状态位 + 页头「状态拉取失败」warn 记名（`:title` 全文可达），点「刷新」即重试 | ☑ |
| B5 | LifecycleView | ilmStart/ilmStop 无 catch → 失败 unhandled rejection 零反馈（写操作） | try/catch + notify error 透传（notify 内建 friendlyEsError）——手动写操作 toast 达标（对齐 G1 ClusterSettings/G3 Xmigrate 裁定），重跑即重试 | ☑ |

## C 级（6 条，全部已修）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| C1 | SlmView | stats 语义错标：「已保留」= retention_runs（保留任务执行次数）、「已删除」= retention_deletion_time_millis（毫秒时长当删除个数直显） | 改标「保留执行 N 次」/「保留清理耗时」+ fmtMs 格式化 + `:title` 原始 ms 可达 | ☑ |
| C2 | SlmView | alert 重试按钮内联 `style="margin-left:auto"`（G2 C7 同构） | 收 scoped `.slm-alert .btn { margin-left: auto; }` | ☑ |
| C3 | SlmView/LifecycleView | 页头标题 15/14px，与 §7 体系不齐（全局 16，G1 C11/G2 C3/G3 C5 先例） | 归 16px | ☑ |
| C4 | SlmView/LifecycleView | 区块级容器散写 padding/margin/gap px（14/26/10/6/20 等非阶梯值） | 落梯 token 化 `--sp-1..6`（14→16、26→24、10→12、6→8、20→16，同 G1-G3 映射口径）；亚阶梯（≤3px）微调、控件内 padding、尺寸值不动 | ☑ |
| C5 | LifecycleView | `.lc-empty-mini` 裸文案空态 + 行内链接（S6 未归位组件） | 归位 EmptyState 三件套（icon Layers + hint + action-text「去 ILM 控制中心确认」@action 跳 /ilm）；死样式 `.lc-empty-mini`/`.lc-empty-link` 删除 | ☑ |
| C6 | LifecycleView | `.lc-inp`/`.lc-body` 死样式（模板无对应元素——输入为 lc-inp-sm、body 编辑为 JsonArea 自带样式，G3 C9 同构） | 删除 | ☑ |

## D 级

| # | 文件 | 复核结论 | 状态 |
|---|------|------|------|
| D1 | SnapshotsView | **复核通过**（复核制，未全量通读）：批 11d 修复在码——err-bar 独立顶置 L28-31（重试 → loadRepos）、「无快照」空态 `v-else-if="!loadErr"` 互斥 L90、无 repo EmptyState `!loadErr` 守卫 L35、骨架 `loading && !snapshots.length` L56；「重试」/EmptyState 信号在；contract `fixed` 数组在册防再豁免；不在 WHITELIST/MANUAL_WORKBENCH，自动加载与启发式守护一致。无新硬伤，未改动 | ☑ |
| D2 | IlmView | **复核通过**（复核制，未全量通读）：批 11d 修复在码——loadErr err-bar 独立顶置 L25-28、explainErr 内联面板 + 重试 `:disabled="explainLoading"` 防重入 L137-140/L196、过滤致空档 + 清除过滤 L60-64、真空态 `v-else-if="!loadErr"` 互斥 L66、骨架 L41；`@media (max-width: 1100px)` 标准断点 L330。无新硬伤，未改动 | ☑ |

## 核销与裁定

- **SlmView execNow（立即执行）失败仅 toast**：askConfirm warn 级确认后的手动写操作，notify 内建 friendlyEsError 透传，重跑即重试——对齐 G1/G3 手动写操作达标裁定，不修；策略执行历史（last_success/last_failure 状态点 + 时间）卡内如实展示（计划点名「策略执行历史失败路径」核对项，达标）。
- **SlmView available/reason 降级 alert**：PluginsView 白名单同款机制 + R92-A2 失败就地重试，属既有降级设计——保留；B2 只把 HTTP 层失败拆到 err-bar，alert 只接后端 ES 层 `available=false` 兜底。
- **LifecycleView rollover/move 失败路径**：内联 result pre 原始回显 + notify error——工作台结果区原始回显为既定形态（REST/DevTools 同，原始响应是排障依据），toast 已过 friendlyEsError，不修；dry-run 预检、critical 级 move 输入守卫为已验收交互，不动。
- **LifecycleView 无过滤器**：策略量级小且无过滤框，无过滤致空场景，不造过滤档。
- **minVer 徽标（slm 7.4+ / ilm 6.6+）**：既有降级设计（计划指定），不动。
- **SlmView/LifecycleView CSS 双轨变量**：`--border-subtle/--text-muted/--panel/--brand/--muted/--fg/--ac` 兜底 hex 链——theme.css L67-95 别名兜底非裸奔，独立批次统一收口（G1-G3 同口径，本轮未动）。

## 下轮登记

- **SnapshotsView loadSnapshots 失败清空旧列表**（复核观测，非硬伤）：err-bar + 重试 + 互斥均在，但刷新失败列表/KPI 归零；repo 切换场景确需清空（旧 repo 数据不能挂新 repo 名下）——下轮评估按场景分野对齐 G2「保留旧数据」裁定。
- **IlmView 骨架守卫用 `filtered.length`**（复核观测，非硬伤）：带关键字刷新会闪骨架（首载/真空/过滤档判定均正确）——下轮评估改 `policies.length`。
- **IlmView L328-329 注释残留**「复用 theme.css 既有的 1000px」与实际 1100px 断点不符（R99 注释未随 §9.3 断点归一更新）——注释订正随下轮。
- **启发式盲区再添一例**：LifecycleView 主链路是 `await Promise.all([api.…])`，本匹配不到 `/await\s+api\./`，靠 ilmStart/ilmStop 的 `await api.x()` 命中正向守护——并入 G2 已登记的启发式加固（G8 评估）。
- **SlmView 旧 stats + 刷新失败时降级条被吞**（复审 M3，裁定不判违规）：`v-if="available && status"` 先于 statsErr 分支命中，有旧 stats 刷新失败仅 toast + 旧数据保留——与 G2 DiagView 辅助源同款既有裁定形态；下轮补「旧 stats + 刷新失败」用例锁死语义，或评估 stale 角标。
- **F1 机检比对**：/snapshots、/slm、/ilm、/lifecycle 四页跑 ux-audit，重点核对 Slm 骨架/err-bar/不可用 alert 三通道分野、Lifecycle 甘特真实策略名与 err-bar 互斥的真机表现。

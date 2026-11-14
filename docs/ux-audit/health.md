# health 组布局与三态审计清单（2026-08-09）

> 方式：静态全量复扫（5 视图逐文件通读 + router/SideNav 注册核对 + threeStateContract/audit-three-state 白名单核对）。
> 检查单：DESIGN_SPEC §9 七条 + 三态契约（loading 骨架 → error 内联面板含重试 → EmptyState → 正常渲染）。
> 级别：A 功能性 bug / B 三态缺失或布局硬伤 / C 体验打磨 / D 无需改动。
> 修复：批 G2 `50d2d9f`。
> G9 实证（2026-08-09，2.3.1 候选包 7789 真机）：53 页全量复扫错误 0 / 横向溢出 0，本组页面全绿；报告已固化为新基线 baseline.json。

## 概况

- 5 文件分级：**A 0 / B 6 / C 8 / D 0**。
- B 级两类同构：「失败仅 toast + 回落空态」伪装（HealthReport/Topology/ClusterTopology，R91b 同源明令禁止）与「加载/失败伪装健康或错误空态」（Diag 卡死作业绿勾、ops 区「无 pending task」绿勾、Watcher 首载闪假 stats+「当前无 watch 定义」）。
- 断点归一（计划指定 1 处）：HealthReportView `@media (max-width: 1000px)` → `900px`（紧凑微调语义）；断点内规则（.hr-check 塌两栏 + .hr-msg 落第 2 栏）在 900 视口下表现符合原意图，900-1000 带恢复三栏（24px+minmax(120,160)+1fr 实测排得下）。
- 白名单裁定：HealthReportView 在 MANUAL_WORKBENCH（threeStateContract.spec.ts L26 + audit-three-state.mjs L20）——达标后**不动**，记「已达标待 G8 移出」；其余 4 视图不在任何名单。
- 路由核对：router.ts nav L77-81 + component L115-145 五页均在册（group: health），SideNav 消费同一份 nav 配置，无缺口。
- 启发式盲区发现：Topology/ClusterTopology 主链路是 `await Promise.all([api.x()...])`，threeStateContract 的 `/await\s+api\.|fetch\(/` 匹配不到而被跳过——两页实际缺失败重试却长期绿灯（B4/B5 坐实）。

## B 级（全部已修，批 G2）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| B1 | DiagView | 首载/失败时 health=null → stuckJobs=[] → 卡死作业卡直接亮「无卡死作业」绿勾——加载中与失败都伪装健康（比伪装空态更误导） | loading 状态位（初值 true）+ 卡内互斥链：骨架（`loading && !health`，SkeletonBox×2）→ 失败占位（`!health && loadErr`，全文+重试在顶部 err-bar 不重复）→ 列表 → 绿勾 | ☑ |
| B2 | DiagView | loadOps 失败仅 toast + 回落：nodes 区「点击刷新加载节点资源快照」（伪装未加载）、pending 区「无 pending task（master 队列空闲）」绿勾（伪装健康） | opsErr 状态位（双源失败记名聚合，同 load() 风格）+ 卡内 err-bar（全文+重试 loadOps）+ nodes/pending 两区占位与提示/绿勾互斥（`!opsErr`） | ☑ |
| B3 | HealthReportView | run() 失败仅 toast；无旧报告时回落「尚未运行体检」EmptyState——失败伪装成从未运行（R91b 同源） | runErr 状态位 + 全局 err-bar（friendlyEsError 全文 + 重试 run，有旧报告时与报告并存）+ EmptyState 互斥（`!runErr`）；MANUAL_WORKBENCH 已达标待 G8 移出 | ☑ |
| B4 | TopologyView | load() 失败仅 toast 且 `shards=[]` → 回落「暂无分片数据」EmptyState 伪装真空 | loadErr 状态位 + canvas 内 err-bar（全文+重试）+ EmptyState 互斥（`!loadErr`）；catch 不再清空 shards，刷新失败保留旧图（对齐 DiagView 保留旧值） | ☑ |
| B5 | ClusterTopologyView | load() 失败仅 toast → busy=false 落「暂无节点数据，点击右上角「刷新」重试」——失败与真空共用一条文案 | loadErr 状态位 + tp-empty 内互斥：busy spinner 文案 → err-bar（全文+重试）→ 真空改 EmptyState 归位（S6）；失败不再借「重试」文案伪装 | ☑ |
| B6 | WatcherView | 无 loading 分支：available 初值 true、raw=null，首载期间渲染全 0 stats + 搜索框 +「当前无 watch 定义」——加载中闪假数据与错误空态（RemoteClusters B3 同源） | loading 初值 true + `loading && !raw` 骨架（SkeletonBox×3，wt-list 纵向节奏）前置，手动刷新（raw 已有）保留旧数据不闪骨架 | ☑ |

## C 级（8 条，7 修 1 不修）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| C1 | HealthReportView | `@media (max-width: 1000px)`（L337）非标准断点 | 归一 `900px`（紧凑微调语义，计划指定）；断点内规则复核见概况 | ☑ |
| C2 | HealthReportView | scoped 自造 `.pill-red/.pill-yellow/.pill-green` 色款，与全局 `.pill.r/.y/.g` 双轨（G1 C8 同构） | 换全局色款（`:class="{ r/y/g }"`），删局部 .pill 定义 | ☑ |
| C3 | HealthReport/ClusterTopology/Watcher | 页头标题 15/14/15px，与 §7 体系不齐（全局 .page-head h2 16，G1 C11 先例） | 归 16px | ☑ |
| C4 | WatcherView | kw 过滤致空与真空共用「当前无 watch 定义」EmptyState，过滤致空无提示无逃生口（G1 C4 同构） | EmptyState 分支化：过滤致空「无匹配 watch（共 N 个，被当前关键字隐藏）」+ 清除过滤按钮（走 EmptyState 逃生舱插槽，间距归组件 .es-extra） | ☑ |
| C5 | WatcherView | watch 卡标题长 id 无省略策略、无 `:title`（§9.5 全名可达） | id 抽 `.wt-card-id`：min-width:0 + 省略三件套 + `:title="w._id"`，图标 flex 不收缩 | ☑ |
| C6 | DiagView | `.dg-ops-grid` 双栏 1fr 1fr 无响应式断点，窄屏左右互挤（G1 C6 同构） | §9.3 标准值：`@media (max-width: 1100px)` 堆叠为单栏 | ☑ |
| C7 | 五文件 | 区块级容器散写 padding/margin/gap px（14/10/20/22/40/26/6 等非阶梯值）+ DiagView 内联 style 间距 6 处 | 落梯 token 化 `--sp-1..6`（14→16、10→12、20→16、22→24、40→32、26→24、6→8）；DiagView 内联间距收 scoped 类（.dg-ops-act/.dg-rej-b/.dg-tip.pad 等）；亚阶梯（≤3px）微调、控件内 padding、尺寸值与 margin-left:auto 对齐 hack 不动（G1 同口径） | ☑ |
| C8 | DiagView/TopologyView | 无 §7 页头四件结构（Diag 首屏直接 KPI；Topology 以工具条代页头） | **不修**：批 1 监控面已 e2e 验收的 shell 形态；两页无既有 head 类可沿用，新造页头类与 G1 登记的「自造页头类跨组统一收敛」批次冲突，一并移交（见下轮登记） | ⊘ |

## 核销与裁定

- **HealthReportView MANUAL_WORKBENCH 裁定**：B3 修复后页面级失败态（err-bar 全文+重试）与空态互斥达标，白名单**不动**，已达标待 G8 统一移出（纪律约束）。
- **DiagView allocation 探测 / hot-threads 采样失败仅 toast**：手动触发的按需操作，失败 toast 透传 + 原位提示文案不丢，重跑即重试——对齐 G1 ClusterSettingsView「手动触发写操作达标」裁定，不修。
- **DiagView KPI 卡加载中显「-」**：R92-A2 既定设计（err-bar 体系防「-」被误读为集群无数据），骨架化 KPI 区会动批 1 已验收布局，不修；卡死作业卡的真误导点已由 B1 覆盖。
- **DiagView 长文本区溢出核对（计划线索 S3）**：`.dg-hot-pre`（white-space:pre + overflow:auto + max-height 340px）与 `.dg-alloc-pre`（pre-wrap + overflow-wrap:anywhere + max-height 200px）均有容器内滚动/换行策略，无溢出缺口。
- **Topology/ClusterTopology 图形区高度塌陷核对（计划线索）**：两页 SVG 均为 `width:100%; height:auto` + viewBox 定比，无百分比高度塌陷；ClusterTopology `.tp-empty` min-height 220px 防容器塌陷，Topology `.tp-canvas` min-height 300px。
- **TopologyView 自动刷新（10s）与 err-bar**：轮询失败 loadErr 常驻、成功自动消隐（load 入口清 loadErr），对齐 TaskTreeView 轮询容错语义；旧图保留（B4）避免闪烁。
- **WatcherView stats 全 0 误读**：available=true 但 stats 字段缺失时显示 0/'unknown'，属后端契约缺省值展示，非三态缺口，不修。

## 下轮登记

- **CSS 双轨变量成规模存在**：ClusterTopologyView（--muted/--dv-blue/--dv-purple/--panel-2/--shadow-m/--accent 系）、WatcherView（--border-subtle/--text-muted/--panel/--brand/--text 兜底 hex 链）——theme.css L67-95 有别名兜底非样式裸奔，独立批次统一收口（纪律约束，本轮未动）。
- **Diag/Topology 页头结构缺失**（C8）：与 G1 登记的「自造页头类收敛」合并为跨组页头统一批次，避免各组各改造成样式漂移。
- **threeStateContract 启发式盲区**：`await Promise.all([api.…])` 形态匹配不到 `/await\s+api\.|fetch\(/`（Topology/ClusterTopology 因此长期绿灯）；且 DiagView 空态词匹配靠注释里「集群无数据」巧合支撑，删注释即红。建议 G8 收缩白名单时一并评估启发式加固。
- **TopologyView KPI 失败时归零**：首载失败时 KPI 条显示 0（err-bar 已明示失败）；若要更诚实可显「-」，属打磨非缺口，下轮评估。
- **F1 机检比对**：/diag、/health-report、/topology、/cluster-map、/watcher 五页跑 ux-audit，重点核对 Diag 骨架/opsErr 互斥、Watcher 首载骨架、HealthReport 900 断点与全局 pill 的真机表现。

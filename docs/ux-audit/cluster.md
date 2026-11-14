# cluster 组布局与三态审计清单（2026-08-09）

> 方式：静态全量复扫（cluster 组 5 视图逐文件通读 + TasksView 复核制 + router/SideNav 注册核对 + threeStateContract/audit-three-state 白名单核对）。
> 检查单：DESIGN_SPEC §9 七条 + 三态契约（loading 骨架 → error 内联面板含重试 → EmptyState → 正常渲染）。
> 级别：A 功能性 bug / B 三态缺失或布局硬伤 / C 体验打磨 / D 无需改动。
> 修复：批 G1 `fdf6597`（vitest 56 文件 931 用例全绿、vue-tsc 绿、build 绿）。
> G9 实证（2026-08-09，2.3.1 候选包 7789 真机）：53 页全量复扫错误 0 / 横向溢出 0，本组页面全绿；报告已固化为新基线 baseline.json。

## 概况

- 5 文件分级：**A 0 / B 3 / C 12 / D 0**（复核制 2 页：TasksView F1 修复确认在码但有新发现；PluginsView 白名单机制达标）。
- B 级两类同构：「失败与空态不互斥」（Tasks/TaskTree，R91b 同源，仓内 SnapshotsView/SecurityView 已有互斥先例）与「缺 loading 分支，加载中闪现错误空态」（RemoteClusters）。
- 副产物发现：pill 色款 `.p-*` 类全仓无 CSS 定义——TasksView action pill 实际渲染无色（C1 已修）；AliasesView 同源问题转下轮登记（不越界改他组）。
- 白名单裁定：PluginsView 维持 WHITELIST 不动（G8 统一收缩），清单记「已达标待 G8 移出」；threeStateContract MANUAL_WORKBENCH 本组无成员。
- 路由核对：router.ts nav L83-87 + component L118-155 五页均在册（group: cluster），SideNav 消费同一份 nav 配置，无缺口。

## B 级（全部已修，批 G1）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| B1 | TasksView | 拉取失败时 err-bar 常驻，但树卡仍显示「当前无运行中任务」——失败≠空（R91b 同源误导） | 树卡四态互斥：骨架 →「任务列表拉取失败」占位（err-bar 有全文+重试，不重复）→ 真空「当前无运行中任务」（加 `!loadErr`）→ 树 | ☑ |
| B2 | TaskTreeView | 同上：左栏「无任务」空态与 loadErr 不互斥，两个 v-if 并列非互斥链 | v-if/v-else-if 互斥链：加载中 → 拉取失败占位 → 无任务（`!loadErr`）→ 过滤致空 → 列表 | ☑ |
| B3 | RemoteClustersView | 无 loading 分支：onMounted 拉取期间 raw=null → rows 空 → 直接渲染「未配置任何远程集群」EmptyState，加载中闪现错误空态 | `loading && !raw` 骨架分支前置（SkeletonBox×3，复用 rc-list 纵向节奏），原 reason/EmptyState/list 三者组合关系原样保留 | ☑ |

## C 级（12 条，全部已修）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| C1 | TasksView | action pill 拼 `p-*` 色款类（`'p-' + actionColor()`），而 `.p-*` 全仓无定义 → reindex/search/bulk/delete 状态色全部丢失 | 改用全局 `.pill.y/.b/.g/.r/.n`（actionColor 返回值即全局后缀），`:class="actionColor(t.action)"` | ☑ |
| C2 | TasksView | 初始 loading 树卡空壳（`loading && !trees.length` 时落进 v-else 空树区） | 骨架分支（SkeletonBox×3 height 30px，对齐树行高） | ☑ |
| C3 | TasksView | 第 4 个 KPI `.tv-kpi-sub`（action 类型 join）有省略三件套但无 `:title`，截断后全名不可达 | 补 `:title="actionKinds.join(' · ')"`（§9.5） | ☑ |
| C4 | TaskTreeView | 过滤致空无提示：filteredRoots 空且 nodes 非空时左栏静默空白 | 「无匹配任务（共 N 个，被当前过滤条件隐藏）」+ 清除过滤按钮（照 AliasesView 范式） | ☑ |
| C5 | TaskTreeView | `.tr-act` 有省略三件套无 `:title`；`.tr-node` 主动 slice(0,8) 截断无 `:title`（§9.5 全名可达） | h() 两处分別补 `title: n.action` / `title: n.node` | ☑ |
| C6 | TaskTreeView | `.tt-body` 双栏 1fr 1fr 无响应式断点，窄屏左右互挤 | §9.3 标准值：`@media (max-width: 1100px)` 堆叠为单栏 | ☑ |
| C7 | ClusterSettingsView | 过滤致空：groups 空时 `.cs-body` 只剩表头 thead，无任何提示 | 表后补空态「无匹配设置项（被关键字隐藏）」+ 清除过滤 | ☑ |
| C8 | ClusterSettingsView | scoped 局部 `.pill`/`.pill.ok` 自造 warn/ok 色款，与全局 `.pill.*` 双轨 | 换全局 `.pill .g/.y`（`:class="countDirty === 0 ? 'g' : 'y'"`），删局部定义 | ☑ |
| C9 | PluginsView | 原始记录表过滤致空无提示行（矩阵卡有空态行、raw 卡没有） | tbody 补空态行：过滤致空「无匹配记录（被当前关键字隐藏）」+ 清除过滤 / 真无「无插件记录」 | ☑ |
| C10 | PluginsView | 副标题残留内部轮次编号「R31 · 」（对用户无意义的开发痕迹） | 删编号，保留功能说明 | ☑ |
| C11 | RemoteClustersView | 页头标题 15px，与 §7 体系不齐（PluginsView 16 / 全局 .page-head h2 16） | 归 16px | ☑ |
| C12 | 五文件 | 区块级容器散写 padding/margin/gap px（14/26/20/10/7/5 等非阶梯值） | 落梯 token 化 `--sp-1..6`（10→12、14→16、26→24、20→16、7→8、6→8、5→4）；亚阶梯（≤3px）微调、控件内 padding、尺寸值与负 margin 对齐 hack 不动 | ☑ |

## 核销与裁定

- **TasksView 复核制结论**：F1 commit `72a5937` 修复确认在码——`.tv-tid`/`.tv-node-node` 省略三件套 + `:title` + `min-width:0`（模板 L81-82 / 样式 L311-312）；「重试」信号在（L29 err-bar 内）、空态信号在（L64）。复核新发现 B1/C1/C2/C3 四条（见上，已修）。复核**通过**。
- **PluginsView 复核制结论**：R45 §1 骨架屏（`busy && !available`）+ pl-empty 空态 +「重新加载」按钮 + available/reason 机制确认达标；WHITELIST（threeStateContract.spec.ts L17 + audit-three-state.mjs L9）**不动**，已达标待 G8 统一移出。
- **ClusterSettingsView 保存失败路径核对**：apply catch → notify 透传（notify 内建 friendlyEsError，§8.2），编辑态（editP/editT）与下发预览不丢，重跑即重试——手动触发写操作达标，不修。
- **ClusterSettingsView 无「真空态」**：GROUPS 白名单静态恒定 4 组，无关键字时 groups 不可能为空，空只会是过滤致空——故 C7 只补一种空态，不造真空分支。
- **TaskTreeView err-bar 重试按钮无 RefreshCw 图标**：纯文案差异，契约（含「重试」路径）已满足，不修。

## 下轮登记

- **AliasesView `pill p-*` 同源问题**：`.p-b/.p-r/.p-n/.p-g` 全仓无定义（write/只读/正常 pill 实际无色）——属 index/search 组已评 D 级文件，本轮不越界，留其所属轮次评估；本组 TasksView 同源已修（C1）。
- **CSS 双轨变量成规模存在**：PluginsView（--muted/--card-bg/--border/--fg/--brand/--dv-blue）、RemoteClustersView（--border-subtle/--text-muted 兜底 hex 链）——search.md 已登记独立批次统一收口（theme.css L67-95 有别名兜底，非样式裸奔），本轮未动。
- **紧凑工具条 vs S4 28px 标准**：TaskTreeView/ClusterSettingsView 工具条控件 20-22px 高（btn xs + 原生 select/input），整页 11.5px 字体紧凑密度语言（树行 22px），强行 28px 撕裂 §9.4 密度层级——本轮不修，下轮评估是否给紧凑档立独立标准值。
- **自造页头类收敛**：PluginsView `.pl-hd-*` / RemoteClustersView `.rc-hd-*`（§7 四件结构已齐，仅类名未收敛全局 `.page-head/.hd-ic/.sub`）——参 index.md Mapping/System 先例，待跨组统一批次，避免各组各改造成样式漂移。
- **F1 机检比对**：/tasks、/task-tree、/cluster-settings、/plugins、/remote-clusters 五页跑 ux-audit，重点核对 RemoteClusters 骨架分支、Tasks/TaskTree 失败互斥、TaskTree 1100 堆叠的真机表现。

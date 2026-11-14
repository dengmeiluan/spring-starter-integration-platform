# core 组布局审计清单（2026-08-08）

> 巡检：`.e2e/ux-audit/core/report.json`（真机 7797 旧前端，B/C 改动未部署）
> 检查单：DESIGN_SPEC §9 七条；级别：P0 运行时错误 / P1 布局崩坏（溢出、截断、结构缺失）/ P2 体验粗糙
> 截图：`.e2e/ux-audit/core/{overview,indices,workspace,live,favorites,security}-w{1440,900}.png`（12 张，已逐张目检）
> F1 实证（2026-08-08，2.3.0 候选包 7789 真机，含全部 B/C 修复部署）：53 页全量复扫错误 0 / 横向溢出 0；本组 6 页 truncated 46（wide 28 + narrow 18），/overview 900 拓扑条重叠目检核销（`all/overview-w900.png`）；报告固化为新基线 `baseline.json`。

## 机检概况（复扫 vs A3 基线）

- 6 页全达：`errors 0` / `overflowX 0 页` / `truncated 42`（wide 25 + narrow 17）。
- 对照 `baseline.json` core 组 40（wide 24 + narrow 16）：**+2 全在 /overview**（16→17、9→10）；/indices 15→15 及其余 4 页完全吻合。
- 差异原因：/overview 的 Top10/最近作业列表为实时数据驱动，长索引名进入 Top10 的数量随集群数据漂移，机检 `scrollWidth > clientWidth` 计数随之波动。且 /overview 截断元素**全部带 `:title` 全名可达**（OverviewView L61/87/100），属设计内省略（§9.5 合规），不计缺陷。
- **P0：无**（6 页 errors 全空）。shell 层（侧栏/顶栏/banner）问题不重复登记，见 `docs/ux-audit/shell.md`。

| # | 级别 | 页 | 视口 | 现象 | 修复模式 | 状态 |
|---|------|----|------|------|---------|------|
| 1 | P1 | /overview | 900 | 拓扑条左块（标题+「点击进入完整视图 →」副文案）与第一个节点 chip 重叠互压。当前源码 `.ov-topo-nodes` 已有 `min-width: 0` 且 900px 档 `.ov-topo-sub { display: none }`，疑似旧部署版缺这两条规则 | S3 溢出截断 | ☑（F1 部署复验核销：`all/overview-w900.png` 目检无重叠） |
| 2 | P1 | /indices | 双档 | 列表行索引名尾省略截断（w1440×8 / w900×7，与基线吻合），如 `bond_management_sentiment_…`（定级理由：索引名为行主键、尾省略掩盖日期/序号后缀区分度，主键列表按 P1；overview 为摘要场景从宽） | S3 溢出截断 | ☑（已修 C1 a56ff1c：midEllipsis 36 + title 全名） |
| 3 | P2 | /overview | — | 无 §7 统一页头（图标+标题+副标题+右侧操作区），首屏直接 KPI 卡起（report heads=0）；core 组其余内容页均有页头 | S5 页头合规 | ☑（已修 C4：.ov 顶部落 §7 页头——Gauge 图标+「集群概览」+副标题+右侧刷新按钮，样式全 --sp token） |
| 4 | P2 | /overview | — | 间距散写孤岛值：`.ov gap:14`、`.ov-kpi padding:14px 16px`、`.ov-loaderr padding:8px 14px;margin-bottom:10`、`.ov-stuck gap:10;padding:10px 14px`、`.ov-alerts padding:10px 14px`、`.ov-alerts-list gap:6px 12px`、`.ov-bar-row gap:10`、`.ov-health gap:18`、`.ov-h-item gap:6;padding:2px 6px`、`.ov-job gap:10;padding:5px 6px`、`.ov-topo gap:14;padding:10px 14px`、`.ov-topo-node gap:6;padding:3px 8px`（14/10/18/6/5/3 非阶梯）等——本条约定为示例语义，修复时对同文件全量扫 px 落梯（阶梯 4/8/12/16/24/32），不限于列出的选择器 | S1 间距 token 化 | ☑（已修 C4：全文件 px 落梯 --sp-1..4（含模板内联 margin-top:18→sp-4、骨架 margin-bottom:8→sp-2、空态 padding:14→sp-4）；<4px 与几何值未动；.ov-h-item 负 margin 同步为 calc(-1 * var(--sp-2))） |
| 5 | P2 | /overview | — | `@media (max-width: 1180px)`（ov-grid 3→2 列）非标准断点，§9.3 只许 1100/900 | S2 断点归一（→1100） | ☑（已修 C4：1180→1100） |
| 6 | P2 | /indices | — | 无 §7 页头（主从工作区形态，索引上下文由顶栏 IndexPicker 承担，report heads=0）；若为设计豁免需显式登记 | S5 页头合规（或豁免登记） | ☑（豁免：双栏主从工作区形态，索引上下文由顶栏全局选择器承担，工作区页无 §7 页头（裁定 2026-08-08）） |
| 7 | P2 | /workspace | — | 间距散写：`.ws-hd-l gap:10`、`.ws-hd-r gap:6`、`.ws-cfg-row padding:6px 8px`、`.ws-cfg-sz padding:2px 5px`（10/6/5 非阶梯；2 亚阶梯发丝不动）等——本条约定为示例语义，修复时对同文件全量扫 px 落梯（阶梯 4/8/12/16/24/32），不限于列出的选择器 | S1 间距 token 化 | ☑（已修 C4：全文件 px 落梯 --sp-1..5；<4px（.ws-cfg-sz/.ws-fav li/.ws-kv 纵向 2px）与几何值未动） |
| 8 | P2 | /workspace | 900 | `.ws-grid { repeat(3, 1fr) }` 固定 3 列、无任何 @media：900px 下组件卡仍 3 列（~250px/列，尚可读），更窄无堆叠兜底；§9.3 双栏→单栏堆叠只许 1100px | S2 断点归一（补 1100 堆叠） | ☑（已修 C4：补 1100px 档 2 列 + 900px 档单列） |
| 9 | P2 | /live | — | 间距散写：`.ld-page padding:8px 10px`、`.ld-hd margin-bottom:10`、`.ld-hd-l gap:10`、`.ld-hd-r gap:6`、`.ld-stale margin-bottom:10`、`.ld-summary gap:10`、`.ld-charts gap:10`、`.ld-chart padding:10`、`.ld-alerts-tt padding:6px 10px`、`.ld-al-badge padding:1px 7px`、`.ld-alert padding:5px 10px`（10/6/5/7 非阶梯）等——本条约定为示例语义，修复时对同文件全量扫 px 落梯（阶梯 4/8/12/16/24/32），不限于列出的选择器 | S1 间距 token 化 | ☑（已修 C4：全文件 px 落梯 --sp-1..5（含 .ld-page.fs padding:20→sp-5）；<4px（.ld-node-row margin-bottom:3、badge/clear 纵向 1px/2px）与几何值未动） |
| 10 | P2 | /live | 900 | `.ld-summary repeat(6, 1fr)`、`.ld-charts repeat(3, 1fr)` 固定列数、无 @media：900px 下 6 张 KPI 卡每列 ~120px 挤排（未溢出但密度失衡）；§9.3 堆叠点应为 1100px | S2 断点归一（补 1100 降列） | ☑（已修 C4：1100 档 summary 6→3 / charts 3→2；900 档 summary→2 / charts→1） |
| 11 | P2 | /live | 1440 | 节点实时视图 3 张节点卡固定宽（~227px）左对齐，行右侧大片留白，与上方 KPI/图表行右缘不齐（§9.1）。当前源码 `.ld-nodes-grid` 已是 `auto-fill minmax(220px, 1fr)` 会撑满行宽，疑似旧部署版遗物 | S2 断点归一（响应式列宽） | ☑（源码已就位，待部署复验（F1）） |
| 12 | P2 | /security | — | 间距散写：`.fb-banner gap:8;padding:9px 14px;margin-bottom:14`、`.card padding:14px 16px`、`.tbl th/td padding:5px 8px`、`.role-tag padding:1px 7px`、`.empty padding:14px 0`、`.act-tag padding:1px 6px`（9/14/5/7/6 非阶梯）等——本条约定为示例语义，修复时对同文件全量扫 px 落梯（阶梯 4/8/12/16/24/32），不限于列出的选择器 | S1 间距 token 化 | ☑（已修 C4：全文件 px 落梯 --sp-1..4（含 .page-head）；<4px（role-tag/act-tag 纵向 1px）与几何值未动） |
| 13 | P2 | /security | 双档 | 「用户管理」卡 loading spinner 与空态文案「暂无正式账号……」同现，四态叠加。当前源码该卡无 spinner；失败时 err-bar 与 empty 仍会同现（empty 的 v-else 只挡 users.length）——如需严格互斥，empty 改 v-else-if="!usersErr"，列入修复考量，疑似旧部署版遗物；/overview 最近作业区同款「圆环+空态文案」同现亦属此项（同源旧部署遗物，当前源码两页均无此 spinner） | S6 四态归位 | ☑（主缺陷源码已就位，待部署复验（F1）；附加修复已落 C4：empty 改 v-else-if="!usersErr"，err-bar 与 empty 严格互斥，配 securityUsersErrEmpty.spec.ts 失败/成功双路径用例） |
| 14 | P2 | /favorites | — | 间距散写：`.fv-page padding:14px 16px 26px`、`.fv-hd margin-bottom:14`、`.fv-hd-l gap:10`、`.fv-hd-r gap:6`、`.fv-tabs gap:6`、`.fv-tab gap:5;padding:5px 10px`、`.fv-search gap:6;padding:5px 10px`、`.fv-list gap:10`、`.fv-card padding:12px 14px`、`.fv-card-meta gap:10;margin-top:6`（14/26/10/6/5 非阶梯）等——本条约定为示例语义，修复时对同文件全量扫 px 落梯（阶梯 4/8/12/16/24/32），不限于列出的选择器 | S1 间距 token 化 | ☑（已修 C4：全文件 px 落梯 --sp-1..5；<4px（.fv-hd-sub margin-top:2、.fv-card-sub margin-top:3、kind/tag/dest 纵向 1px）与几何值未动） |

## 审计约定（沿用 shell.md 口径）

- 亚阶梯发丝间距（< 4px，如 `.ov-topo-l gap:2`、`.ov-topo-kpi gap:1`、`.fv-kind padding:1px 6px` 的纵向 1px）属列表紧致设计，不动；几何值（width/height/max-width/min-width 等）不属 §9.2，不动。
- /overview 截断计数高（27 处）但逐元素核实均有 `:title` 全名可达（Top10 名列 `flex: 0 1 180px` + 尾省略 + title；拓扑节点名 JS `shortName` 截 12 字符 + chip `:title`），§9.5 合规不登记；例外观察项：最近作业 .ov-job-key 若截断仅承父级导航 title，全名不可达（本轮空数据未触发，下轮复核）；如需提升信息密度可读性，可参照 C1 midEllipsis 方案另行立项。
- SecurityView 断点（1100/900）、IndexHubView 断点（900）合规；LiveDashboardView/FavoritesView/WorkspaceView 无 @media（违规项按「缺失断点」登记于 #8/#10）。
- #1/#11/#13 为真机旧前端目检所见、当前源码规则已就位的条目，本轮不重复改码，部署新前端后复验销项；若复验仍现，转对应模式修复。
- 四态抽查：/favorites 空态（图标+文案+双 CTA 居中）、/live 图表「采样中」加载态三卡位置一致、/overview 最近作业空态居中（注意：截图里圆环与空态文案同现系旧部署遗物，已并入 #13），均对齐 §1；/workspace 各 widget 四态内聚于卡片，未见错位。

## 下轮登记

- 【已修 C4-fix（JS 钳制 Math.min(w.span, cols)，Fix 2）】/workspace：C4 按裁定补了 1100/900 降列，但组件卡的 `grid-column: span ${w.span}` 未随断点归位——默认布局含 defSpan=2 的组件（quick-sql/shortcuts），用户还可手选 3 列整行；900px 单列档下 span≥2 会撑出隐式列，可能横向溢出。本轮未加 span 归位规则（清单外）。下轮真机 900 视口复核，若溢出属实，补 `@media (max-width: 900px) { .ws-w { grid-column: span 1 } }` 类规则（1100 档 span 3 同理待查）。
- AdhocRebuildView .page-head/.hd-ic/.sub 仍为旧值 10px/14px/7px（未 token 化），已提升 theme.css 全局类，待 D3 search 组收敛删本地块

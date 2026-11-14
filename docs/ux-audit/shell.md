# shell 层审计清单（2026-08-07）

审计对象：`console/src/components/SideNav.vue`、`console/src/components/TopBar.vue`、`console/src/App.vue`（仅 banner 段）。
依据：console/DESIGN_SPEC.md §9 检查单；截图基线 `.e2e/ux-audit/all/{overview-w1440,overview-w900,indices-w1440}.png`；机检 `docs/ux-audit/baseline.json`。

**P0：无（基线 0 错误）**——baseline.json 53 页 `errors` 全空，无归属 shell 的运行时错误。
**P1：无**——三张基线截图目检：w900 窄屏侧栏自动收为 56px 图标轨（结构完整、图标居中、组分隔线在位）；顶栏单行无换行，≤1000px 时 self-chip / ⌘K 文案按既有规则隐藏；banner 三态共用同一条目结构（图标+文案+右侧按钮），位置固定在顶栏与内容区之间。无溢出、无截断、无结构缺失。

| # | 级别 | 位置 | 现象 | 修复模式 | 状态 |
|---|------|------|------|---------|------|
| 1 | P2 | SideNav .brand / .snav.icon .brand | `gap: 10px`、`padding: 14px 14px 12px` / `14px 0 12px`（10/14 非阶梯孤岛值） | S1 间距 token 化 → `gap: var(--sp-2)`、`padding: var(--sp-3)` / `var(--sp-3) 0 var(--sp-3)` | ☑ |
| 2 | P2 | SideNav .nav-search | `gap: 6px`、`margin: 0 10px 4px`、`padding: 0 8px`（6/10 非阶梯） | S1 → `gap: var(--sp-1)`、`margin: 0 var(--sp-3) var(--sp-1)`、`padding: 0 var(--sp-2)`（横向 10→12 与 brand 左缘对齐，§9.1） | ☑ |
| 3 | P2 | SideNav .nav-list / .snav.icon .nav-list | `padding: 6px 8px` / `6px 6px`（6 非阶梯） | S1 → `var(--sp-2)` / `var(--sp-2) var(--sp-1)`；icon 态横向 6→4 联动 `.snav.icon .nav-item.on::before` `left: -6px → -4px` 保持指示条贴边 | ☑ |
| 4 | P2 | SideNav .nav-g-hd | `gap: 5px`、`padding: 7px 6px 4px`（5/7 非阶梯） | S1 → `gap: var(--sp-1)`、`padding: var(--sp-2) var(--sp-2) var(--sp-1)`（30px 行高不动：内容区 18px vs 行盒 20.2px，溢出仅半行距空白，不裁字形） | ☑ |
| 5 | P2 | SideNav .nav-item / .snav.icon .nav-item | `gap: 9px`、`padding: 7px 9px`（9/7 非阶梯）；条目左缘 8+9=17px 与组标题 8+6=14px 不对齐（§9.1） | S1 → `gap: var(--sp-2)`、`padding: var(--sp-2)` / icon 态 `var(--sp-2) 0`；收编后条目与组标题左缘同为 16px | ☑ |
| 6 | P2 | SideNav .nav-g-cnt / .nav-ver / .nav-empty | `padding: 0 6px` / `3px 5px` / `16px 10px`（6/3/5/10 非阶梯） | S1 → `0 var(--sp-1)` / `var(--sp-1)` / `var(--sp-4) var(--sp-2)` | ☑ |
| 7 | P2 | SideNav .nav-foot / .foot-row / .snav.icon .nav-foot | `padding: 10px 14px 12px`、`gap: 7px` / icon 态 `10px 0 12px`（10/14/7 非阶梯） | S1 → `padding: var(--sp-3)`、`gap: var(--sp-2)` / icon 态 `var(--sp-3) 0 var(--sp-3)`（foot 横向 12 与 brand 对齐） | ☑ |
| 8 | P2 | SideNav .nav-g-sep / .snav.icon .nav-g-sep | `margin: 0 8px` / `6px 8px` 未 token 化（6 非阶梯） | S1 → `0 var(--sp-2)` / `var(--sp-2)` | ☑ |
| 9 | P2 | SideNav .foot-tx | `overflow: hidden` + `max-width: 120px` 但无 `text-overflow: ellipsis`，超长硬裁无省略号（title 全名在 .foot-row 上已可达） | S3 补 `text-overflow: ellipsis`（防御性，现文案均短于 120px 无视觉变化） | ☑ |
| 10 | P2 | TopBar .tbar / .tbar-left / .tbar-right / @media 1000px 内 .tbar | `padding: 0 16px`、`gap: 12px / 10px / 6px`、窄态 `padding: 0 10px; gap: 8px` 未 token 化（10/6 非阶梯） | S1 → `0 var(--sp-4)`、`var(--sp-3)` / `var(--sp-2)` / `var(--sp-1)`、窄态 `0 var(--sp-2)` + `var(--sp-2)` | ☑ |
| 11 | P2 | TopBar .self-chip | `padding: 2px 9px`（9 非阶梯；芯片高 ≈24px 低于工具条控件） | S1 → `var(--sp-1) var(--sp-2)`（高 ≈28px，顺带对齐 #12 S4 档） | ☑ |
| 12 | P2 | TopBar 工具条控件高度 | 同一工具条内高度不一：n-select small 28px / .btn.sm ≈26px / ClusterSwitcher .cs-chip ≈26px / UserMenu .um-chip ≈24px（§9.4 工具条参差） | S4 归一 28px（sm 档）：`.tbar .btn.sm { height: 28px }` + `.tbar-left :deep(.cs-chip)` / `.tbar-right :deep(.um-chip)` / `.tbar-right :deep(.nc-btn)` 同高；三容器本已 `align-items: center` | ☑ |
| 13 | P2 | TopBar `@media (max-width: 1280px)` / `@media (max-width: 1000px)` | §9.3 只许 1100px / 900px 两档，1280/1000 为历史非标断点 | 非模式库动作（断点迁移改变 idx-meta/self-chip/⌘K 文案/紧凑 padding 的生效区间，需专属回归）→ 转入区 | 转入 |
| 14 | P2 | App.vue .cluster-banner | `gap: 8px`、`padding: 6px 16px` 未 token 化（6 非阶梯，横幅高 ≈29px） | S1 → `gap: var(--sp-2)`、`padding: var(--sp-2) var(--sp-4)`（高 ≈31px，三态同步） | ☑ |

## 审计约定（本轮执行口径）

- 就近收编：px 落两阶梯中点时横向取较小档（保 §9.4 工具条/侧栏密度）；唯一例外是 #2 nav-search 横向 10→12，取与 brand 左缘对齐（§9.1 优先）。
- 亚阶梯发丝间距（`.nav-group margin-bottom: 2px`、`.nav-item margin-bottom: 1px`，均 < 阶梯下限 4px）属列表紧致设计，非孤岛随机值，不动。
- 几何值（width/height/max-width/left 等）不属 §9.2 间距节奏，不动；唯一例外是 #3 中 `::before left` 的联动修正（保持视觉贴边不变）。
- App.vue `@media (min-width: 1920px)` 为 B1 本轮新落的超宽屏居中规范（`--page-maxw`），不属 §9.3 历史断点，合规不动。
- ClusterSwitcher / UserMenu / NotifyCenter 仅触发器高度经 #12 从 TopBar 侧归一；其面板内部样式不在本轮三文件审计范围内。

## 转入区

| 事项 | 位置 | 建议归属 |
|------|------|---------|
| 断点归一：`@media (max-width: 1280px)` → 1100px、`@media (max-width: 1000px)` → 900px（§9.3 历史值逐组归一）；迁移会移动 idx-meta 隐藏、idx-select min-width、self-chip/⌘K 文案隐藏、紧凑 padding 的生效区间，需配截图回归 | TopBar.vue style 段 | 「响应式断点归一」后续组（全站历史断点统一收编时一并处理，避免单点迁移造成区间行为不一致） |

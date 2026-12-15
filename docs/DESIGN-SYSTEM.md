# 设计系统 · 精密控制面 v4（Precision Control Plane）

> 本文说明全站 UI/UX 视觉主张、令牌体系、单一组件架构与量化验证标准。
> 2026-12-07 整体替换旧「微信级扁平 v3（绿底 + 10 层补丁覆盖）」，按云基础设施控制面
> （Operate 模式：高扫描效率、精密发丝层级、单一组件真源）重新设计。代码入口见 [ARCHITECTURE.md](./ARCHITECTURE.md)。

## 1. 这个界面是什么

基础设施连接 / 资源定位 / 服务配置 / MCP 接入 / 接入治理控制面。控制台基于 React 19、Ant Design 6、
TanStack Query v5、CodeMirror 6 与 ECharts，提供 Light / Dark 语义令牌主题。
使用者是**排障与运维中的工程师**：
他要在上百条连接、上万张表、多套环境配置和实时调用审计中，**几秒内**筛出目标、对比差异、安全复制与诊断。

视觉的第一职责是**让判断变快、零歧义、跨页面零认知切换**：所有数据表同一套交互与排印，
所有详情/读数/抽屉/搜索/确认/徽标只保留唯一组件，拒绝「每张页面各造一套」。

## 2. 视觉主张（v4 替换 v3）

**精密克制，内容优先，单一真源。** 彻底退场消费级微信绿与多层覆盖补丁，建立三项视觉支柱：

| 手段 | 具体做法 |
|---|---|
| **三层冷灰石板中性面** | 侧栏 `#f1f5f9`、壳层底盘 `#f8fafc`、工作纸面 `#ffffff` + `1px #e2e8f0` 精密发丝；暗色为深海石板 `#0b0f19` / `#0f1524` / `#131b2e`，零死黑 |
| **精密钴蓝行动色** | 行动主色 `#1d4ed8`（白底 `6.70:1`、淡蓝底 `#eff6ff` `6.02:1`），品牌指示 `#2563eb`；暗色亮钴蓝 `#60a5fa`；行动色只归主动作、当前态与键盘焦点，不作装饰 |
| **高密度工程排印** | 无衬线系统链（Inter 优先）+ `JetBrains Mono` 等宽；所有数字、耗时、端口、时间戳强制 `tabular-nums`；桌面控件 `34px`，标准表格行 `44px` / 紧凑行 `36px` |

## 3. 令牌体系

唯一来源 `console/src/design/tokens.ts`，产物是 `tokens.css`（`npm run tokens` 生成，
手改会被 `designTokens` 守卫判红），同步喂给 antd `ConfigProvider` 与全部 CSS 变量。

### 字阶（7 级）

| 档 | 值 | 用途 |
|---|---|---|
| `hero` | **28px / 600** | 独立大读数（极少使用） |
| `display` | 18px / 600 | 页面标题 |
| `strong` | 15px / 600 | 抽屉/卡片/区块标题、主读数 |
| `body` | 14px / 400 | 标准正文、主要输入 |
| `muted` | 13px / 400 | 表格单元格、次要正文 |
| `group` | 12px / 500 | 表头、字段标签、紧凑子表 |
| `tag` | 11px / 500 | 徽标、环境标签、计数辅助字 |

### 间距

`4 / 8 / 12 / 16 / 24 / 32 / 40`（禁止 `7 / 9 / 11 / 13px` 凑数间距）。

### 表面（三层冷灰中性面）

| 层 | 亮色 | 暗色 | 作用 |
|---|---|---|---|
| sidebar 侧栏 | `#f1f5f9` | `#0f1524` | 独立导航层级 |
| shell 底盘 | `#f8fafc` | `#0b0f19` | 工作区底 |
| panel 纸面 | `#ffffff` | `#131b2e` | 表格、卡片、抽屉主面 |
| sunken 下沉带 | `#f1f5f9` | `#1a2438` | 表头、工具槽、代码块 |

### 语义色与分类色

- 语义色：`primary #1d4ed8` · `success #0f766e` · `warning #9a4e00` · `error #be185d`（亮色均配不透明淡底，对比度全部 ≥4.8:1 且红绿色盲 ΔE ≥10 可辨；暗色 `#60a5fa` / `#34d399` / `#fbbf24` / `#fb7185`）。
- 分类色（产品族 / 资源类型，与状态正交）：`cyan #0e647c` · `violet #5b21b6` · `purple #86198f`。

### 形状、密度与动效

- 圆角 6 档：`none 0` / `sm 2px` / `md 4px` / `lg 8px` / `pill 999px` / `circle 50%`。
- 桌面控件 `34px`（`small 26px`），移动端 `≤640px` 放宽至触屏友好档；表格标准行 `44px`、紧凑行 `36px`。
- 投影只归浮层（`--infra-shadow-overlay` / `--infra-shadow-drawer`），纸面零投影。
- 动效：交互反馈 `150ms cubic-bezier(0.23, 1, 0.32, 1)`，抽屉 `220ms`，键盘命令面板零动画直达；按压 `scale(0.97)`；全程遵守 `prefers-reduced-motion`。
- 浏览器原生表面同源化：`::selection`、`caret-color`、细滚动条、`:focus-visible` 焦点环全部从设计令牌派生。

## 4. 六条纪律（都有守卫）

**① 字号/圆角/投影走令牌，禁止凑数间距。** 守卫 `tokenConvergence`。

**② 全站唯一数据表格与共享原语，禁止重复实现。**
所有表格统一经 `ConsoleTable`（唯一入口，无双表面、无手写 `<table>` 或伪表格 div 网格）+ 唯一样式 `console-table.css`；
所有搜索框走 `SearchInput`、所有抽屉走 `ConsoleDrawer`、所有键值详情走 `KeyValueList`、所有读数带走 `ReadoutBand`、
所有二次确认走 `confirmAction` / `ConfirmButton`、所有复制走 `CopyButton` + `manualCopy`、所有徽标走 `SemanticTag`、
所有常用视图走 `useSavedViews` + `SavedViewsMenu`、所有命令面板走 `CommandPalette`。守卫 `tableSingleton` 等单源契约。

**③ 不得用 `<Tag color="warning">` 这类 antd 预设色名。** 统一经 `SemanticTag`（不透明淡底）。

**④ 文字对比度必须 ≥ 4.5:1（小字）/ 3:1（大字与控件边界）。** 亮暗双主题独立校验。守卫 `wcagContrast`。

**⑤ 动效遵守 `prefers-reduced-motion`，且仅动画化 `transform` / `opacity` / 色彩。**

**⑥ 投影只能来自令牌；边界靠冷灰层级与 1px 精密发丝。** 守卫 `flatLanguage`。

## 5. 结构：精密控制面解剖

1. **壳层（`shell.css`）**：`216px` 冷灰石板侧栏（可折叠为 `60px` 图标轨；`≤1100` 自动收窄；`≤640` 切底部标签栏）。
   几何向量品牌标 + `⌘K` 全局命令面板入口 + 三段分组导航 + 紧凑底簇（折叠 / 快捷键速查 / 深色切换 / 版本号）。
2. **页头（`PageMasthead`）**：粘性 `52px` 单行身份条（`18px` 标题 + 口径 + 截断副题 + 右侧动作区）。
3. **指标带（`ReadoutBand` + `ReadoutCell`）**：等高紧凑指标格，支持点击作为快速筛选，桌面单行、窄屏横向平滑滚动。
4. **工具栏**：`SearchInput` + 筛选控件 + `SavedViewsMenu` + `ResetFiltersButton`（有筛选即常驻清除入口）。
5. **唯一数据表格（`ConsoleTable` + `console-table.css`）**：
   - 大数据量快速定位：本地表 `≥20` 行自动常驻 `TableSearchBar`（过滤「只看命中行」/ 高亮游标 `n/m` 二合一），所有表支持 `Ctrl/⌘+F` 唤起；
   - 统一三态排序（`sortKind`）、列宽拖拽（整格横拖 + 14px 可见手柄 + 键盘 `←/→/Home`）与持久化、`ColumnSettingsPopover` 列显隐；
   - 内置 `virtual` 窗口化（`>80` 行自动启用）、统一行激活（让位交互子元素 + 选字保护）与 `↑↓/Home/End` 键盘行导航；
   - 首载骨架（`PanelSkeleton`）、刷新失败重试（`LoadFailureAlert`）、筛选无果（带清除按钮）、真空引导四态严格互斥；
   - 统一底部分页条（`ConsolePager`）。
6. **抽屉（`ConsoleDrawer`）**：右侧圆角白面 + 自动左缘拖拽调宽与记忆 + 统一底栏 `.infra-drawer-footer`；内部键值走 `KeyValueList`。

## 6. 如何量化验证视觉（不靠感觉）

在浏览器里遍历可见元素，统计字号种类 / 颜色总数 / 对比度 / 相邻间距中位数与交互状态：

- 字号 5–9 种、文字色 ≤12 种、圆角 ≤5 种、阴影 ≤4 种、对比度不达标 0 处；
- 视觉密度：版面块之间相邻间距中位数 ≥4px；表格行内双行文字间距 ≥2px 且无贴字；
- 行宽：中文 ≤90 字符/行（西文 ≤80）；
- 表格与抽屉在 1440 / 1024 / 768 / 390 四档均无横向溢出或文字压叠。

## 7. 验证覆盖情况

Playwright **42/42** 通过 WCAG 2.1 AA。已实测覆盖对比度遍历 **960 个文本节点**（亮暗双主题）、错误态双主题、
四类故障形态矩阵与视觉密度检查：

```bash
node scripts/verify-visual-quality.mjs    # 对比度 + 三档视口 + 幽灵溢出
node scripts/verify-error-state.mjs       # 错误态 · 亮暗双主题
node scripts/verify-fault-matrix.mjs      # 故障形态矩阵
node scripts/verify-density.mjs           # 视觉密度
```

### 未验证

| 场景 | 未覆盖原因 |
|---|---|
| 真机 Safari / 企业微信内置 WebView 触控手势 | 仅在无头 Chromium 模拟窄视口下实测，真机滚动弹性需人工走查 |
| 极端高缩放（200%+ 浏览器缩放 + 窄 iframe） | 自动化门禁覆盖 1440 / 1024 / 768 / 390 四档标准缩放 |

## 8. 自查命令

```bash
cd infrastructure-spring-boot-starter/console
npm test                               # 契约与单源守卫全量测试
npm run typecheck:guard                # TypeScript 严格检查
npm run lint:guard                     # ESLint 守卫
npm run build                          # 生产构建
npm run build:demo                     # 无后端演示站构建
node scripts/verify-pages-render.mjs   # 七页真实渲染（含 #/pipeline）
```

## 9. 变更记录

- **2026-12-07 v4（精密控制面深度重构 + 全栈单源统一）**：
  - 彻底替换旧「微信级扁平 v3（微信绿 + 10 层覆盖补丁）」：切换为冷灰石板 + 精密钴蓝双主题体系，
    桌面控件收敛至 34px、表格行高 44/36px、动效 150ms 强 ease-out、侧栏新增几何品牌 SVG 与 ⌘K 命令面板入口；
  - 表格架构彻底单源：移除 `ConsoleTableSurface` 双入口，将窗口化、表内检索/过滤、三态排序、行键盘导航、
    列设置与加载/失败/空态全部收敛进唯一的 `ConsoleTable` 与 `console-table.css`，并将所有绕开表格的手写网格与重复视图迁入；
  - 同职责组件全部合并单一实现：`SearchInput`、`ConsoleDrawer`、`KeyValueList`、`ReadoutBand`、
    `SemanticTag`（含 Env/Scan/Draft 预设）、`CopyButton`、`confirmAction`/`ConfirmButton`、
    `SavedViewsMenu`+`useSavedViews`、`CommandPalette`+`QuickCommandPalette`、`useExpandedPreference`。

## 10. 守卫清单

当前可机跑的守卫：

| 守卫 | 覆盖 |
|---|---|
| `tableSingleton`（`tests/tableSingleton.test.ts`） | 全站唯一表格实现 `ConsoleTable`，禁止第二套表体、双入口与表外 `.ant-table` 样式 |
| `componentSingleton`（`tests/componentSingleton.test.ts`） | 抽屉/标签/确认/搜索/键值/读数带/命令面板/常用视图全站单源防回潮 |
| `tokenConvergence`（`tests/tokenConvergence.test.ts`） | 字号/圆角/投影必须走令牌；禁止 7/9/11/13px 凑数间距 |
| `wcagContrast`（`tests/wcagContrast.test.ts`） | 亮暗双主题文字与语义徽标对比度 ≥ 4.5:1 |
| `flatLanguage`（`tests/flatLanguage.test.ts`） | 投影只归浮层、圆角族内同档、禁止假阴影画线 |
| `cssStructure`（`tests/cssStructure.test.ts`） | 切片导入序、无重复选择器、样式总行数预算 |
| `deadStyleSelectors`（`tests/deadStyleSelectors.test.ts`） | CSS 自有类名必须在源码出现 |
| `apiParamMappingContracts`（`tests/apiParamMappingContracts.test.ts`） | 前端调用与后端参数映射不漏字段 |
| `coupledNumericContracts`（`tests/coupledNumericContracts.test.ts`） | 耦合数值（宽度/断点/上限）必须两处同变 |
| `guardMetaContracts`（`tests/guardMetaContracts.test.ts`） | 守卫自身不许空转 |
| `docsGuardListContracts`（`tests/docsGuardListContracts.test.ts`） | 本文清单不许把守卫说小 |
| `mcpDocsDrift`（`tests/mcpDocsDrift.test.ts`） | MCP 端点/体检项与 `docs/MCP.md` 对账 |

可达性（`scripts/verify-host-height.mjs`）：**共 240 条**（12 条路由 × 4 档视口 × 每条 5 项断言），
判据为页面级不滚、scrollY 归零、视口外内容都有可滚祖先、无内部横向裁切、无内部横滚。
quotehub 嵌入（`scripts/verify-quotehub-embed.mjs`，`npm run verify:quotehub`）：同源 iframe
1440×606 跑 **7 条**——宽高、无页面级滚动、首行可见、抽屉 ≤2s、抽屉完整可见、
抽屉开合不推表格、606↔720 往返零跳动。
视觉质量四脚本（`verify-visual-quality` / `verify-error-state` / `verify-fault-matrix` /
`verify-density`）覆盖对比度、错误态、故障形态与密度。

## 11. 界面不给出它无法兑现的承诺

1. **未授就不渲染**：无权限的动作不显示入口，而不是显示后报 403。
2. **403 / 404 不给重试**：无权限与不存在不是瞬时故障，重试只会制造挫败。
3. **可能还有更多**：被截断/估算的结果必须显式说「可能还有更多」，不把下界当总数。
4. **三件事**：空态必须说清「发生了什么 / 为什么 / 下一步做什么」。
5. **口径必须跟着数字走**：本页 / 筛选范围 / 全量三种口径不得混用。
6. **别声称验证过**：没跑过的真机、没拿到的凭据、没点开的浮层，都要在交付里明说。
7. **排序必须发生在分页之前**：服务端排序键与分页同源；客户端不得对窗口切片假排序。
8. **导出的必须就是看到的**：导出复用当前筛选与列集，不另造一套查询。
9. **文案提到的每一块**：说明里点名的区域、按钮、字段必须真的存在。
10. **落到具体对象**：错误/空态要给对象名（连接名、Data ID、客户端名），不说「操作失败」。

以上判据与后端契约见 [docs/MCP.md](./MCP.md)，机械守卫全部落在 `console/tests/`（如 `mcpAccessPageContract`、`mcpDocsDrift`、`deadStyleSelectors`、`tableSingleton`、`componentSingleton`）。

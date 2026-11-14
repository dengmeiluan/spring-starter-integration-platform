# ES Console 统一可调工作区设计

日期：2026-08-17
状态：待用户评审
范围：`es-rebuild-spring-boot-starter/console` 前端第一阶段；不改后端接口
关联方案：

- `docs/superpowers/specs/2026-08-07-query-workbench-redesign-design.md`
- `docs/superpowers/specs/2026-08-10-devtools-body-intelligence-design.md`
- `docs/superpowers/specs/2026-08-13-console-editing-experience-design.md`

## 1. 背景和问题

ES Console 当前已经包含查询、索引、Mapping、Settings、模板、数据编辑、诊断、重建、迁移、快照、任务、DevTools 和安全中心等平台能力，但不同页面各自决定编辑器、结果、日志和 Diff 的尺寸。

本次静态扫描得到以下基线：

| 项目 | 当前数量/事实 | 影响 |
|---|---:|---|
| Vue 视图 | 60 | 需要平台级布局契约，不能继续逐页散写 |
| 重内容视图 | 50 | 编辑器/JSON/表格/日志是普遍需求，不是个别页面问题 |
| Monaco 实例 | 28 | 编辑器尺寸行为应统一 |
| Monaco 高度 ≤180px | 9 | 存在明显不可读区域；Reindex 脚本最低仅 80px |
| Monaco 高度 ≤220px | 14 | 复杂请求、脚本和配置容易被压缩 |
| JsonArea | 15 | JSON 输入区高度由 rows 直接换算，缺少用户控制 |
| `max-height` 样式 | 83 处 | 长结果和日志被多个硬上限切割 |
| `<pre>` 内容块 | 56 处 | 原始内容展示逻辑分散、行为不一致 |
| 原生 `resize: vertical` | 12 处 | 仅少量 textarea 可拉伸，Monaco/结果区不可拉伸 |

当前唯一较完整的布局调节实现主要在查询工作台：左侧条件树和右侧编辑器有局部横向拖拽和 `localStorage` 记忆。该实现证明交互方向可行，但能力仍绑定在 `DslQueryView.vue`，没有覆盖请求/响应、日志、Diff、表格和向导。

本设计解决的是“内容区域看不清、不能按任务放大、布局刷新后丢失、窄 iframe 继承错误尺寸”这一类平台问题，而不是单纯把所有固定高度改大。

## 2. 目标

### 2.1 功能目标

1. 统一提供横向和纵向可调面板。
2. 统一提供面板折叠、预设比例和聚焦模式。
3. 聚焦模式适配宿主 iframe，不依赖浏览器原生全屏权限。
4. 页面、模式、面板和视口档位的尺寸可持久化。
5. 小屏、低高度窗口和宿主 iframe 下自动降级为可读的上下布局。
6. 所有核心内容区有最小可读尺寸，不能被布局挤压到不可用。
7. 保留现有页面的数据、执行、取消、历史、补全、权限和三态语义。

### 2.2 体验目标

- 用户在两次操作内可以放大当前核心区域。
- 用户不需要猜测某个小面板能否调整；所有分隔条行为一致。
- 用户刷新页面、切换同一页面模式或返回页面后，布局恢复到上次状态。
- 用户进入聚焦模式后仍能看到页面、集群、索引、请求状态和错误信息。
- 键盘用户可以通过快捷键或预设完成与鼠标拖拽等价的布局调整。

### 2.3 非目标

本阶段明确不做：

- 不新增后端 API、数据库表、权限模型或审计字段。
- 不重做已有查询 AST、DSL 补全、DevTools body 智能和 tab/历史模型。
- 不把所有页面一次性重写成新布局；先完成共享能力和两个试点页面。
- 不引入新的重量级 split-pane UI 依赖。
- 不在本阶段实现完整 `JsonResultViewer` 的结构化 envelope 解析；只预留聚焦/容器接入契约，结果查看器另列为 P0-2。

## 3. 方案比较

### 方案 A：逐页增加 CSS resize

在现有页面上分别给 textarea、pre、Monaco 外层增加 `resize` 或固定高度按钮。

优点：改动小、首个页面上线快。
缺点：无法统一拖拽手柄、键盘行为、聚焦模式、持久化键、iframe 适配和最小尺寸；未来仍会产生多套实现。
结论：不采用，作为临时修复方式禁止继续扩散。

### 方案 B：共享 `WorkbenchLayout` + `ResizablePane`（推荐）

建立轻量布局层，页面只声明面板角色、方向、最小/默认/最大尺寸和持久化 ID；布局层统一处理拖拽、预设、聚焦、键盘、持久化和响应式。

优点：一次解决全平台一致性；可先接两个试点，再渐进迁移；不改变业务状态和后端契约。
缺点：需要设计稳定的 pane ID、响应式规则和测试辅助；初始抽象成本高于逐页加 CSS。
结论：采用。

### 方案 C：引入第三方 split-pane 组件

直接引入成熟的 split-pane 库，页面只负责组装。

优点：拖拽基础能力成熟。
缺点：需要处理现有 Vue/Naive UI 主题、iframe 聚焦、键盘行为、持久化、包体和现有测试契约；第三方 API 不能替代本项目的布局语义。
结论：暂不采用。若方案 B 的指针事件、键盘和可访问性测试成本不可接受，再局部评估，而不是一开始扩大依赖。

## 4. 架构设计

### 4.1 组件边界

```text
WorkbenchLayout
├── WorkbenchToolbar       预设、布局重置、当前面板提示
├── ResizablePane          面板尺寸、折叠、最小/最大约束
├── SplitHandle             鼠标/触摸/键盘调整入口
├── FocusableSurface        面板聚焦/退出聚焦和焦点恢复
├── useLayoutPreferences    读写、校验、迁移布局偏好
└── useViewportProfile      宽屏/标准/紧凑/嵌入式视口档位
```

组件职责必须保持单一：

- `WorkbenchLayout` 只负责面板编排和轴向关系，不知道 ES 查询业务。
- `ResizablePane` 只负责一个 pane 的尺寸约束、折叠和 slot 渲染。
- `SplitHandle` 只负责输入事件和无障碍调整，不持有业务状态。
- `FocusableSurface` 只负责面板级聚焦、覆盖层、退出和焦点恢复。
- `useLayoutPreferences` 只负责布局偏好，不与 `useDraft`、查询历史或权限状态混用。
- `useViewportProfile` 根据容器和宿主 iframe 的可用尺寸计算档位，不直接读取固定浏览器窗口假设。

### 4.2 Pane 声明模型

页面通过声明式配置描述面板，不在每个页面复制拖拽实现：

```ts
type PaneAxis = 'horizontal' | 'vertical';
type PaneRole = 'tree' | 'editor' | 'request' | 'response' | 'result' | 'log' | 'diff' | 'table' | 'detail';

interface PaneSpec {
  id: string;
  role: PaneRole;
  axis?: PaneAxis;
  minSize: number;
  defaultSize: number | 'flex';
  maxSize?: number | 'available';
  collapsible?: boolean;
  focusable?: boolean;
  persist?: boolean;
}
```

约束：

- `id` 必须稳定且由页面/模式/面板角色组成，例如 `devtools.search.request`、`devtools.search.response`、`query-builder.tree`。
- `minSize` 是可读下限，不允许被 flex 计算压低。
- `defaultSize` 只作为首次进入或恢复失败时的初始值。
- `persist=false` 用于临时弹层和一次性详情，不写入用户布局偏好。
- pane 组件不能把 `height="80px"` 这类调用方硬编码直接当成最终可用高度；调用方值只作为 default，最终尺寸由布局约束接管。

### 4.3 布局偏好存储

使用版本化的单一布局存储命名空间，避免和已有索引、主题、查询草稿键混淆：

```text
es-console.layout.v1:<targetKey>:<routeKey>:<modeKey>:<viewportProfile>
```

存储内容：

```ts
interface LayoutSnapshot {
  version: 1;
  updatedAt: number;
  panes: Record<string, {
    size: number;
    collapsed?: boolean;
  }>;
}
```

读取时必须校验：

1. JSON 可解析；
2. `version` 当前支持；
3. size 是有限数字；
4. size 重新按当前容器可用空间 clamp；
5. 未知 pane ID 忽略；
6. 存储异常时回退内存态，不影响页面使用。

不存储真实请求体、响应体、密码、Token 或集群凭据。

### 4.4 视口档位

布局层不直接把桌面宽度当作唯一事实，而是计算可用容器尺寸：

| 档位 | 判定 | 默认行为 |
|---|---|---|
| `embedded` | 宿主 iframe 或容器宽度 < 900px | 禁止并排双栏，默认上下布局，核心 pane 优先 |
| `compact` | 宽度 900–1099px 或高度不足 | 单列或上下布局，隐藏非核心辅助 pane |
| `standard` | 宽度 1100–1599px | 按页面默认比例展示，可拖拽 |
| `wide` | 宽度 ≥1600px | 保留更多辅助信息，允许较宽结果区 |

视口档位变化时：

- 不清空用户已保存的标准布局；
- 重新 clamp 到当前可用空间；
- 若从并排切到上下，保留各 pane 的相对优先级；
- 返回原档位后恢复该档位最后一次有效尺寸。

## 5. 交互行为

### 5.1 拖拽

- 分隔条可见宽度 7px，视觉线宽 1px；
- hover、按下、拖拽中有不同状态；
- 使用 Pointer Events，拖拽开始后调用 `setPointerCapture`，避免指针移出页面导致状态丢失；
- 在 `pointerup`、`pointercancel` 和组件卸载时统一回收监听；
- 尺寸实时 clamp 到 pane 的 min/max 和容器可用空间；
- 拖拽结束才持久化，避免每个 pointermove 写 storage；
- 双击分隔条恢复该轴默认比例；
- 拖拽期间给分隔条和相邻 pane 设置 `aria-valuenow`、`aria-valuemin`、`aria-valuemax`。

### 5.2 键盘调整

分隔条必须可聚焦：

- `ArrowLeft/ArrowUp`：缩小前一个 pane 8px；
- `ArrowRight/ArrowDown`：增大前一个 pane 8px；
- `Shift + Arrow`：以 32px 为步长；
- `Home`：恢复最小尺寸；
- `End`：恢复最大可用尺寸；
- `Enter`：切换当前 pane 折叠/展开；
- `R`：恢复当前轴默认比例。

键盘操作和鼠标拖拽必须经过同一套 clamp 和持久化函数，避免两套行为漂移。

### 5.3 预设

工具栏提供统一预设：

- 均分；
- 编辑器/请求优先；
- 结果/响应优先；
- 25 / 50 / 75；
- 恢复默认。

预设只修改当前工作区 pane 尺寸，不改请求、查询、响应或业务数据。

### 5.4 聚焦模式

`FocusableSurface` 在 Console 内创建覆盖式聚焦层，而不是依赖浏览器原生 Fullscreen API：

- 当前 pane 固定覆盖可用内容区；
- 页面顶栏、集群目标、索引和面板标题仍保留；
- 右上角显示退出按钮；
- `Esc` 退出；
- 进入时记录触发按钮并在退出后恢复焦点；
- 聚焦时禁止背景页面滚动；
- 允许面板内部继续滚动、搜索、复制和编辑；
- 不改变路由，不丢失页面草稿；
- 刷新后不默认恢复聚焦状态，只恢复尺寸和折叠状态。

快捷键入口建议为 `Ctrl/Cmd+Shift+F`，但必须在焦点位于可聚焦内容面板时生效，避免覆盖浏览器或宿主已有快捷键。

## 6. 试点页面

### 6.1 DevTools

当前请求体为 220px、响应为 260px；本阶段只改变容器布局，不改变 tab、历史、收藏、curl 导入、请求执行和响应语义。

目标布局：

```text
method + path + action toolbar
┌────────────────────────────────────────────┐
│ request body                               │
│ Monaco                                     │  ↕
├────────────────────────────────────────────┤
│ response                                   │
│ read-only Monaco                           │
└────────────────────────────────────────────┘
```

默认：request 40%、response 60%，两者最小高度 240px；当可用高度不足时进入 `compact/embedded`，保留当前 active pane，另一个 pane 折叠但保留状态和恢复入口。

本阶段不在 DevTools 中实现响应 envelope 的二次 JSON 解析；响应查看器改造作为后续独立任务，避免把布局试点和数据展示语义混在一个变更中。

### 6.2 查询工作台

复用现有条件树/Monaco 双栏和 `es_console_qb_split` 的用户意图，但把当前局部拖拽实现迁移到共享 `ResizablePane`：

- 左右 pane 的宽度由共享布局层处理；
- DSL 编辑器和结果区新增纵向调整能力；
- 原有 localStorage 键需要一次性迁移到版本化布局键，旧值可作为首次 default；
- ≤1100px 仍切换为上下结构；
- 条件树、编辑器、结果区的 pane ID 固定，不因组件重挂载变化；
- AST 同步、防环、字段补全、查询取消、历史和 URL 状态不变。

## 7. 后续迁移波次

### Wave 1：共享能力和两个试点

- 新增 `WorkbenchLayout`、`ResizablePane`、`SplitHandle`、`FocusableSurface`；
- 新增 `useLayoutPreferences`、`useViewportProfile`；
- 接入 DevTools；
- 接入 DslQuery；
- 增加共享组件和布局存储单测；
- 增加 4 档视口的组件级布局测试。

### Wave 2：高频编辑和查询页面

- Rest；
- Mapping；
- Index Settings；
- SQL Console / SQL Bridge；
- Painless；
- Reindex Advanced；
- Search Templates。

### Wave 3：结果和证据页面

- Diff；
- 诊断日志；
- 任务详情；
- Snapshot / ILM 详情；
- 表格聚焦和列宽拖拽；
- 审计详情抽屉。

Wave 2/3 只接入共享布局，不允许再次创建页面私有拖拽状态或新的 storage 键格式。

## 8. 错误和降级策略

1. `ResizeObserver` 不可用：使用窗口 resize 兜底，布局仍可用。
2. Pointer Events 不可用：降级到 mouse 事件，不阻断页面使用。
3. 布局 storage 解析失败：丢弃当前快照，使用默认值，并且不弹阻塞式错误。
4. 可用空间小于所有 pane 最小尺寸之和：按 pane 优先级折叠非核心 pane，不让核心编辑器低于最小可读高度。
5. 嵌套容器高度为 `auto` 或尚未完成测量：首次渲染使用 default，下一帧重新测量并 clamp。
6. 页面切换或组件卸载中发生拖拽：回收 pointer capture 和全局监听，不写入半成品尺寸。
7. 聚焦面板销毁：自动退出聚焦并恢复 body 滚动，不能留下页面不可滚动状态。

## 9. 可访问性

- 分隔条使用可聚焦元素和 `role="separator"`；
- 根据轴向设置 `aria-orientation`；
- 提供 `aria-valuenow/min/max`；
- 预设按钮使用明确 label，不只依靠图标；
- 聚焦模式使用 `role="dialog"` 或等价可访问容器，并标注标题；
- 聚焦打开时将焦点移入面板，退出时恢复到触发控件；
- `Esc` 行为不依赖鼠标；
- 面板折叠/展开状态通过 `aria-expanded` 暴露；
- 键盘调整不依赖拖拽精度；
- 颜色不是唯一的拖拽状态提示，增加边框、光标和文字状态。

## 10. 性能和兼容性

- 不在每个 pane 内创建独立的全局 mousemove 监听；由共享拖拽控制器按需注册并及时释放；
- pointermove 只更新内存态，使用 `requestAnimationFrame` 合并布局刷新；
- storage 只在拖拽结束、预设切换、折叠切换时写入；
- 只有进入聚焦或响应尺寸变化时调用 Monaco layout，不在每个 pointermove 直接触发全量 editor layout；
- 非 active tab 的 DevTools Monaco 行为保持现有策略，不因为布局组件而全部唤醒；
- 不新增重量级依赖；
- 共享组件必须支持 Vue 3 当前构建、暗色/浅色主题和宿主 iframe。

## 11. 测试策略

### 11.1 单元测试

- size clamp：最小值、最大值、容器不足、NaN 和负值；
- snapshot serialize/restore：版本、未知 pane、坏 JSON、过期/非法尺寸；
- viewport profile：四档判定和 iframe 容器变化；
- keyboard resize：箭头、Shift、Home、End、Enter、R；
- preset：均分、编辑器优先、结果优先、恢复默认；
- focus lifecycle：进入、Esc 退出、焦点恢复、组件销毁清理；
- pointer lifecycle：capture、cancel、up、卸载回收。

### 11.2 组件测试

- `ResizablePane` 最小尺寸不会被 flex 压穿；
- `SplitHandle` 的 `role`、aria 属性和键盘事件正确；
- `WorkbenchLayout` 在 compact/embedded 档位切换上下布局；
- DevTools 请求/响应 pane 可以恢复尺寸；
- DslQuery 左右分栏兼容旧 `es_console_qb_split`；
- 聚焦模式不会改变 route、请求体、DSL 或 tab 数据。

### 11.3 浏览器验收

至少覆盖：

- 1440×900；
- 1366×768；
- 1024×768；
- 宿主 iframe 约 866px；
- 低高度窗口；
- 深色/浅色主题；
- 鼠标拖拽、触摸/Pointer、键盘调整；
- 刷新恢复、切换路由恢复、切换集群隔离恢复；
- 页面级横向滚动为 0；
- 所有试点 pane 的最低尺寸满足契约。

## 12. 验收标准

本设计只有以下条件全部满足，才视为 Wave 1 完成：

1. DevTools 请求体和响应区都可以在两次操作内放大或进入聚焦。
2. DslQuery 条件树/编辑器横向尺寸和编辑器/结果区纵向尺寸都可调。
3. 默认编辑器和响应区不低于 240px；主要请求/响应区默认不低于 320px。
4. 1440×900、1366×768、1024×768 和 embedded 档位无页面级横向滚动。
5. 刷新后能恢复尺寸；切换 target、route、mode 或 viewport profile 不串布局。
6. `Esc` 能退出聚焦，退出后焦点恢复到触发控件。
7. 键盘可以调整分隔条或使用预设完成等价操作。
8. 现有查询执行、取消、补全、历史、收藏、URL 状态和三态测试不回归。
9. `npm run typecheck`、前端全量测试、`npm run build` 通过。
10. 共享布局组件没有新增页面私有拖拽实现或未版本化 storage 键。

## 13. 发布与回滚

### 发布顺序

1. 先发布共享组件和单测，不接页面；
2. 接入 DevTools，完成浏览器验收；
3. 接入 DslQuery，完成旧布局键迁移和浏览器验收；
4. 再开始 Wave 2；
5. 通过全量测试、类型检查、构建和 jar 核字节检查后再进入发布流程。

### 回滚策略

- 页面接入必须保留 feature flag 或 route-level fallback，允许回退到原布局；
- 共享组件出现问题时，页面回退到原有固定布局，不丢请求体、DSL、历史和 tab 数据；
- 新 storage key 独立于旧 key，回滚代码不会破坏旧布局值；
- 聚焦状态不跨刷新持久化，回滚不会留下无法退出的覆盖层；
- 回滚只影响视觉布局，不影响后端数据和 ES 操作。

## 14. 明确的后续实现边界

该设计通过后，下一步实施计划只允许覆盖：

- 共享布局组件；
- 布局偏好存储；
- viewport profile；
- DevTools 试点；
- DslQuery 试点；
- 对应测试和验证。

JSON envelope 结构化查看器、表格列宽拖拽、审计详情抽屉和 ChangePlan 继续作为独立后续设计，不在本次 Wave 1 中隐式扩大范围。

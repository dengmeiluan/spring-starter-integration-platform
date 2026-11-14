# ES Console 全站搜索与结果定位设计

> 2026-08-21 追加设计。用户在 visual companion 中选择 C：建设跨页面全局搜索浮层，并支持跳转到页面内部锚点。本设计与同日的目标集群托管重建/状态连续性设计并行，但作为独立子项目实施。

## 1. 背景与根因

当前 ES Console 中“搜索”有四种不同语义，却没有统一契约：

1. **页面过滤**：索引、模板、任务、Watcher、快照等列表把数据过滤成 `computed`，过滤后没有统一定位到首个结果、活动结果和键盘跳转。
2. **树搜索**：`JsonTree` 搜索会强制展开并高亮；`MappingFieldTree` 搜索会平铺并显示父路径；二者都没有“第 N/M 处”、上一处/下一处、活动行或跨容器滚动。
3. **响应文本查找**：`RestView` 有 `matchCount` 和 `<mark>`，但没有 `currentMatch`、活动命中、下一处/上一处或 `scrollIntoView`；命中很多时用户只能手滚。
4. **导航搜索**：`SideNav` 会按名称/路径过滤并自动展开组，但没有活动菜单项、上下键导航和 Enter 进入语义。

已有的 `usePopupList`、`IndexPicker`、`FieldPicker`、`LuceneInput` 已经证明了可复用的局部模式：active index、上下键、Enter、Esc 和 `scrollIntoView({ block: 'nearest' })`。缺口是没有把该模式抽成跨页面的搜索/定位协议。

## 2. 目标与非目标

### 2.1 目标

- 在任意页面按 `Ctrl/Cmd+K` 打开全站搜索浮层；`/` 仍聚焦当前页面搜索框，避免快捷键冲突。
- 全局搜索覆盖页面目录、页面标题/副标题、可发现的页面区块、最近工作现场和显式注册的动态资源。
- 结果必须能够导航到页面，并携带目标索引、资源 id、目标区块和恢复所需 query。
- 页面加载后消费 deep-link anchor：自动展开祖先、加载资源、滚动到目标、聚焦目标；找不到目标时显示可操作原因，不静默跳到页面顶部。
- 页面内查找统一提供活动命中、N/M、上一处/下一处、Enter/Shift+Enter，并适配树、普通列表、滚动容器和虚拟列表。
- 对 REST/DevTools/SQL 等任意正文默认使用页面内查找；不重复覆盖 Monaco 原生 Ctrl+F。
- 新页面/新区块未登记搜索锚点时，契约测试失败，而不是继续只有高亮没有定位。

### 2.2 非目标

- 本轮不建设跨 ES 集群的业务数据全文检索后端，不把所有文档内容上传到全局索引。
- 不在全局浮层中执行写操作；搜索结果只能导航、聚焦或填充安全 query，不直接提交。
- 不替换 Monaco 原生 Find Controller；只提供从全局结果跳到编辑器所在页面/区块的入口。
- 不把任意 API 响应、密码、token、连接串或用户输入正文自动加入全局搜索索引。

## 3. 统一模型

### 3.1 页面搜索文档

新增 `console/src/search/pageSearchRegistry.ts`，定义静态页面与显式区块：

```ts
export interface PageSearchEntry {
  id: string;                 // 稳定 key，例如 "adhoc-rebuild"
  route: string;              // Vue route，例如 "/adhoc-rebuild"
  title: string;
  subtitle?: string;
  group: string;
  keywords: string[];         // 同义词/中英文/旧名称
  anchor?: string;            // 页面默认焦点，例如 "page-head"
  openQuery?: Record<string, string | undefined>;
  dynamic?: boolean;          // 是否需要页面加载后再解析
}

export interface SearchAnchor {
  id: string;                 // route 内稳定锚点
  label: string;
  keywords?: string[];
  kind: 'section' | 'list' | 'tree' | 'result' | 'editor' | 'resource';
  resourceParam?: string;    // query 参数名，例如 index/id/jobId
  focusSelector?: string;    // 仅限页面自己登记的安全选择器
  expand?: (ctx: SearchNavigationContext) => Promise<void> | void;
  locate?: (ctx: SearchNavigationContext) => Promise<SearchLocateResult>;
}
```

`focusSelector` 不允许来自用户输入，也不允许用任意 CSS 选择器直达第三方 DOM；每个页面只暴露常量锚点。

### 3.2 全局结果

```ts
export interface GlobalSearchResult {
  type: 'page' | 'anchor' | 'recent';
  entryId: string;
  route: string;
  title: string;
  breadcrumb: string;
  snippet?: string;
  score: number;
  navigation: {
    query?: Record<string, string>;
    hash?: string;
    anchor?: string;
    resource?: Record<string, string>;
  };
}
```

评分顺序固定：完整标题 > 标题前缀 > 关键词完整匹配 > 副标题/区块名 > 路径/旧名称；中文和英文都做大小写不敏感的子串匹配。结果排序稳定，不能因对象遍历顺序变化而跳动。

### 3.3 页面内查找协议

新增 `useFindNavigator`：

```ts
interface FindMatch {
  id: string;
  label?: string;
  element?: HTMLElement;
  index?: number;              // 虚拟列表索引
  ensureVisible?: () => Promise<void> | void;
  focus?: () => Promise<void> | void;
}

interface FindNavigator {
  query: Ref<string>;
  matches: ComputedRef<FindMatch[]>;
  currentIndex: Ref<number>;   // -1 = 无活动命中
  count: ComputedRef<number>;
  next(): Promise<void>;
  previous(): Promise<void>;
  clear(): void;
  locate(index: number): Promise<void>;
}
```

`locate()` 顺序固定：

1. 调用 `ensureVisible()`（树展开、分页切换、虚拟列表 `scrollTo(index)`）；
2. 等待 Vue `nextTick` / 列表物化；
3. 调用元素 `scrollIntoView({ block: 'center', inline: 'nearest' })`；
4. 加活动命中属性和 focus ring；
5. 不改变用户当前数据筛选条件，除非该筛选条件本身就是导航协议的一部分。

键盘契约：

- Enter：下一处；
- Shift+Enter：上一处；
- Escape：清空当前查找或关闭浮层，取决于焦点所在控件；
- Home/End：第一处/最后一处；
- 没有命中时显示“无匹配”，不伪造 `1/0`；
- 查询字符串变化时 currentIndex 重置为 0，除非旧活动 match id 仍然存在。

## 4. 全局搜索浮层

### 4.1 宿主与快捷键

在 `App.vue` 中增加 `GlobalSearchOverlay`，与 `CmdPalette` 同级但不复用其写操作 command 列表。`Ctrl/Cmd+K` 行为变为：

- 若焦点在 input/textarea/contenteditable/Monaco：保留编辑器/输入框既有语义；
- 否则打开全局搜索；
- `/` 继续聚焦当前 SideNav 搜索；全局浮层不抢占 `/`。

浮层使用现有 Confirm/Palette 的焦点陷阱和 Escape 约定，不使用新的 Teleport clickoutside 机制。

### 4.2 第一屏布局

```text
┌──────────────────────────────────────────────┐
│ 搜索页面、区块、最近现场                 Esc │
├──────────────────────────────────────────────┤
│ 🔍 目标集群 / mapping / 托管重建             │
├──────────────────────────────────────────────┤
│ 页面                                           │
│   托管重建       重建与迁移 · /adhoc-rebuild  │
│ 区块                                           │
│   settings/mapping   托管重建 · 审编配置      │
│ 最近现场                                       │
│   QA 集群 / bond_index · 上次编辑             │
├──────────────────────────────────────────────┤
│ ↑↓ 选择  Enter 打开  Esc 关闭       4 个结果 │
└──────────────────────────────────────────────┘
```

结果必须显示来源类型、面包屑、目标集群/索引（若有）和可恢复 query；不能只显示一串页面名。

### 4.3 导航流程

1. 用户输入 query，纯函数过滤 `PageSearchEntry` 和已登记 anchor；不发 API。
2. Enter 选中结果，调用 `router.push`，携带安全 query/hash。
3. 页面 mount 后 `useSearchNavigation()` 读取 route query/hash。
4. 若资源型 anchor，先用页面既有 API 加载资源；慢响应期间显示“正在定位到 …”。
5. 定位成功后活动元素闪烁一次并 focus；不成功则显示“页面已打开，但找不到目标”的内联说明和“清除定位”按钮。
6. 消费成功后用 `router.replace` 移除一次性定位参数，避免刷新重复执行；业务筛选 query 保留。

### 4.4 最近现场

复用现有 `continuity.ts`，但 `LastRoute` 扩展为目标和页面区块摘要：

```ts
interface LastRoute {
  fullPath: string;
  name: string;
  targetId: string;
  targetName?: string;
  anchor?: string;
  resourceLabel?: string;
  ts: number;
}
```

不把正文或秘密放入最近现场；只保留路由、target、anchor 和资源显示名。

## 5. 页面接入分层

### 5.1 第一批必须接入（用户当前痛点）

- `RestView`：响应查找 navigator；当前 match 加强；下一处/上一处；定位到 pre/Monaco 输出视口；JQ 过滤改变结果后重置活动命中。
- `JsonTree`：搜索命中收集为稳定路径；祖先自动展开；下一处/上一处；活动行滚动到中心。
- `MappingFieldTree`：保留完整路径过滤；命中行稳定 id；下一处/上一处；展开祖先并定位；支持从全局 anchor 进入字段路径。
- `SideNav`：全局搜索结果进入页面；本地 nav 搜索增加 active item、上下键、Enter。
- `TaskTreeView` / `TasksView`：任务过滤后自动定位第一行；job/task anchor 可进入并展开任务详情。

### 5.2 第二批公共列表

Aliases、Templates、SearchTemplates、Snapshots、ILM、Watcher、Plugins、ClusterSettings、HealthReport、Browser、IndexHub、TemplateGallery、Favorites、RemoteClusters、Xmigrate remote indices。

公共列表接入要求：

- 行/卡片提供稳定 `data-search-id`；
- filtered rows 生成 `FindMatch[]`；
- 不依赖 DOM 文本作为唯一 id；
- 过滤为空时保留清除入口；
- 分页/虚拟列表先物化再 scroll；
- 行内主动作可由 Enter 触发，但删除/写入动作仍必须走既有确认门。

### 5.3 第三批编辑器与结果表

DslQuery、Lucene、SearchSandbox、SqlConsole、SqlBridge、Painless、Profile、RankDebug、QueryXray、ReindexPreview、Bulk、UpdateByQuery、ReindexAdvanced、Adhoc。

这些页面的正文继续遵守状态连续性设计：查找 query 可以保存，但全局搜索索引不收录正文；编辑器内查找与跨页面导航分离。

## 6. 稳定锚点规则

锚点 id 使用 `page.section[.resource-kind]`，例如：

```text
adhoc-rebuild.editors
adhoc-rebuild.job.j-001
mapping.fields
mapping.field.properties.issuer.name
rest.response
rest.response.match.3
task-tree.task.node-123
templates.template.my-template
```

资源值必须经过 `encodeURIComponent`，仅作为 route 参数；页面内部用已加载数据匹配，不把资源值直接拼入 CSS 选择器。

动态资源找不到时返回结构化结果：

```ts
type SearchLocateResult =
  | { ok: true; label: string }
  | { ok: false; code: 'RESOURCE_NOT_FOUND' | 'TARGET_UNAVAILABLE' | 'NOT_LOADED'; message: string };
```

## 7. 测试策略

### 7.1 纯函数

- 页面/区块搜索评分：标题完整、前缀、关键词、路径、中文大小写、稳定排序；
- route/query/hash 编解码；
- 锚点 id 编解码和资源值安全；
- `useFindNavigator`：空 query、无命中、循环、Enter/Shift+Enter、活动 match 保留/重置；
- virtual match 的 ensureVisible → nextTick → scroll 顺序。

### 7.2 组件契约

- `GlobalSearchOverlay`：打开/关闭、焦点陷阱、上下键、Enter、结果类型和目标信息；
- SideNav：本地搜索 active item、Enter 跳转、Esc 清空；
- Rest response：3/24 活动命中、下一处滚动、JQ 改变后重置；
- JsonTree：深层命中自动展开、活动行、滚动调用；
- MappingFieldTree：嵌套字段祖先展开和路径 anchor；
- TaskTree：任务 anchor 找不到时内联原因而非静默空白。

### 7.3 全站登记门

新增 `searchRegistry.spec.ts`：

- 所有页面契约路由都存在至少一个页面级 `PageSearchEntry`；
- 第一/二批列出的页面必须存在指定 anchor；
- anchor id 不重复；
- `locate` 不允许直接执行写 API；
- 动态资源 anchor 必须声明 resource 参数和 NOT_FOUND 分支；
- 页面搜索索引不得读取 password/token/任意 editor body。

### 7.4 真机验收

- `Ctrl/Cmd+K` 搜“托管重建”进入正确页面并保留目标；
- 搜“mapping issuer.name”进入目标集群 Mapping 页面、展开祖先、定位字段；
- 搜任务 id 进入 TaskTree 并展开节点；
- REST 响应输入关键词后 `3/24 → 下一处` 视口移动；
- 切标签、刷新、目标切换后全局搜索与页面定位不串目标；
- 目标删除/索引不存在时显示明确失败原因；
- 1440/1000/900 宽度无浮层裁切和焦点丢失。

## 8. 实施波次

### Search Wave 1：协议与浮层

`pageSearchRegistry.ts`、`searchTypes.ts`、`useFindNavigator.ts`、`useSearchNavigation.ts`、`GlobalSearchOverlay.vue`、`App.vue`/`CmdPalette.vue` 快捷键分流、纯函数与组件红测。

### Search Wave 2：当前痛点

`RestView`、`JsonTree`、`MappingFieldTree`、`SideNav`、`TaskTreeView`、`TasksView` 以及对应 anchors/定位测试。

### Search Wave 3：公共列表与动态资源

第二批页面逐个接入；每页独立提交，先登记 anchor 再写 locate 测试；禁止大面积正则替换。

### Search Wave 4：编辑器/结果表与文档

第三批页面、README/内嵌指南、全站登记审计、真机脚本与发布验证。

## 9. 完成判据

只有同时满足以下条件才算搜索定位完成：

1. 全局浮层可从页面/区块/最近现场导航到正确 route + target + anchor；
2. 第一批五类痛点页面均具备 N/M、上一处/下一处、活动命中和自动定位；
3. 树搜索会展开祖先，虚拟列表会先物化目标，动态资源找不到有明确错误；
4. 搜索结果不会执行写操作或恢复敏感正文；
5. 全站 anchor 登记契约通过，新增未登记页面会转红；
6. 前端 typecheck、全量测试、真机多宽度验收通过；
7. 与状态连续性和 target-aware Adhoc 的 target/route 恢复不串线。

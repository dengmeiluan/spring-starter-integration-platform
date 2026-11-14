# ES Console 目标集群托管重建与全站状态连续性设计

> 2026-08-21 定稿。用户选择：托管重建真实作用于 QuoteHub 当前选中集群；非敏感草稿跨浏览器会话恢复；敏感信息不进入 Web Storage；全控制台页面状态必须逐页登记并由自动化契约守门。
>
> 当前 starter 版本：`2.6.5.RELEASE`。本设计是跨前后端行为升级，目标版本为 `2.7.0.RELEASE`。

## 1. 结论先行

本轮不是给 `AdhocRebuildView` 多加几个 `useDraft`。根因与解决方案分成两条必须同时闭环的系统链路：

1. **托管重建目标链**：`prepare`、创建新索引、全量 reindex、增量追平、切换别名、abort、confirm-switch 必须全部作用于用户在 QuoteHub 顶栏选中的同一个 ES 目标；宿主集群只保存连接档案、锁、作业记录和审计。
2. **页面状态连续性链**：先消除浏览器标签切换导致的全页卸载，再按 URL、跨会话草稿、个人偏好、仅内存敏感态、不可恢复确认态五类登记全部 60 个视图。任何新交互页未登记状态策略，契约测试直接失败。

状态恢复采用用户在可视化中最终选择的 **B 方案**：

- 高危运维草稿：`localStorage`，有效期 24 小时；
- 普通编辑草稿：`localStorage`，有效期 7 天；
- 任意内容的通用控制台（REST、DevTools、SQL 等）：默认仅 `sessionStorage`，因为无法证明正文不含密码、token 或业务敏感值；用户显式“跨会话保存”时才进入 `localStorage`；
- 密码、token、连接串中的凭据：仅当前标签页内存，刷新即清；
- 高危确认勾选、确认 token、loading、error、网络响应：不恢复。

## 2. 已复现的根因

### 2.1 浏览器标签切换会销毁当前页面

`App.vue` 当前在 `document.hidden` 改变时切换两个结构不同的分支：

```vue
<transition v-if="!pageHidden" name="fade" mode="out-in">
  <component :is="Component" :key="route.path + '@' + store.target" />
</transition>
<component v-else :is="Component" :key="route.path + '@' + store.target" />
```

这不是“后台时关闭动画”，而是把页面从 `Transition → Component` 树换成裸 `Component` 树。最小 Vue 探针只执行 `hidden=false → true → false`，得到：

```text
mounts=3
unmounts=2
```

因此用户切到另一个浏览器标签复制 desired-state，再切回 QuoteHub 时，当前页面会被完整销毁两次。任何只存在组件 `ref` 中的文本都会丢失。

### 2.2 Adhoc 只保存 step，形成“步骤恢复、数据清空”的破碎现场

`AdhocRebuildView.vue` 当前仅持久化：

```ts
useDraft('adhoc.step', '0')
```

以下状态全部是组件内存：`indexName`、`pasteRaw`、`settingsJson`、`mappingJson`、`destIndex`、`strategy`、`timeField`、`bufferMs`、期望 mapping 来源、风险报告上下文和 job 上下文。

页面重挂后还会执行 `applyRouteContext()`。裸路由会回退读取 `store.pickedIdx`，重新 `prepare` 并把 step 推到审编页。最终表现为：步骤仍在或突然跳转，但编辑器内容、校准来源和用户修改全部消失。

### 2.3 Adhoc 页面宣称选中了远程目标，实际重建固定打宿主

当前证据链：

- `App.vue` 把 `/adhoc-rebuild` 放在 `HOST_ONLY`；
- `EsTargetInterceptor` 只把 `/cluster/**`、`/insight`、`/config-lab/validate` 识别为数据面；
- `/adhoc-rebuild/prepare` 与 `/start` 不绑定 `X-Es-Target`；
- `AdhocRebuildService` 注入 `controlClusterResolver::client`；
- worker 运行在线程池中，即使请求线程临时绑定了目标，ThreadLocal 也不会自动传播到 worker。

所以“当前选择生产集群、顶部却提示此功能恒定作用宿主集群”是代码真实行为，不是错误文案。期望 mapping 与宿主同名/空索引对比时，可产生“期望有实际没有 98 项”的整批假校准现场。

### 2.4 全站扫描结果

扫描 `console/src/views/*.vue`：

- 视图总数：60；
- 带 `v-model` 等交互状态的视图：53；
- 使用 `useDraft` 的视图：14；
- 带交互但没有 `useDraft` 的视图：39；
- 现有草稿多为全局固定键，未统一纳入 `target / route / resource` 隔离；
- `XmigrateView` 已把非凭据表单直接写入无过期时间的 `localStorage`；
- `DevToolsView` 会把可能包含任意正文的 tab 直接写入 `localStorage`；
- `ReindexAdvancedView` 的远程密码只在内存中，这是正确边界，必须保留。

## 3. 方案比较

### 3.1 只修 App.vue 重挂

优点：改动最小，能消除切换浏览器标签导致的立即清空。

缺点：真正切路由、刷新页面、宿主重新挂 iframe 时仍丢稿；Adhoc 仍固定宿主；无法防止新页面继续出现同类问题。

结论：只作为第一道根修，不构成完整交付。

### 3.2 全站 KeepAlive

优点：多数组件内存状态能在路由间保留。

缺点：60 个页面包含轮询器、Monaco、PIT 会话、任务监控和大结果集；全站缓存会制造后台请求、陈旧目标、内存膨胀和敏感字段长期驻留。现有大量页面只在 `onBeforeUnmount` 停止定时器，没有完整 `onDeactivated` 语义。

结论：不采用。

### 3.3 分层连续性契约

先保持页面实例稳定，再根据状态语义选择 URL、Web Storage、标签页内存或不保存；用页面策略登记表和自动化契约防回归。

结论：采用。

## 4. 目标集群托管重建架构

### 4.1 边界原则

```text
QuoteHub 当前目标
  → X-Es-Target
  → EsTargetInterceptor 鉴权并绑定
  → prepare/start 捕获服务端已验证目标
  → AdhocRebuildJob.targetId 持久化
  → worker 显式恢复 target scope
  → EsIndexAdmin + 低层 client 始终命中该目标
```

浏览器请求 body 不新增可自由填写的 `targetId`。作业目标只能来自服务端已校验的请求上下文，避免 header 与 body 分叉或越权伪造。

宿主控制存储继续承载：

- 连接档案；
- `AdhocJobStore`；
- `RebuildLockStore`；
- 控制台鉴权与操作审计。

目标 ES 承载：

- 源 mapping/settings/doc count；
- 新索引；
- reindex task；
- 写阻断；
- 别名切换；
- 旧索引处置。

### 4.2 EsTargetInterceptor

数据面判定新增两个精确端点：

- `/internal/es/index/adhoc-rebuild/prepare`
- `/internal/es/index/adhoc-rebuild/start`

`status/jobs/confirm-switch/abort` 保持控制面入口，因为它们先按 `jobId` 找作业，再由作业自己的 `targetId` 决定 ES 目标，不能受操作者此刻顶栏选择影响。

宿主隐藏模式下，prepare/start 未选远程目标继续返回 `HOST_DISABLED`；远程连接不存在、角色不足或被删除，沿用现有连接档案校验，不静默回落宿主。

### 4.3 EsClientRouter 目标作用域

为异步线程增加可嵌套、必清理的作用域：

```java
try (EsClientRouter.TargetScope ignored = router.openScope(targetId)) {
    // 所有 EsIndexAdmin / router.current() 调用命中 targetId
}
```

要求：

- `host` 是显式规范值，不用 `null` 同时表达“宿主”和“没有捕获”；
- scope 记录进入前目标，关闭时恢复，支持嵌套；
- 找不到远程目标时响亮失败，绝不 fallback host；
- worker、abort 的解除写阻断、失败收尾均通过 job target scope；
- `finally` 清理 ThreadLocal，防线程池复用串目标。

### 4.4 AdhocRebuildJob

新增不可变字段：

- `targetId`：规范值 `host` 或连接档案 id；
- `targetNameSnapshot`：发起时展示名，仅用于 UI/审计，不参与路由；
- `targetEsVersionSnapshot`：prepare/start 时探测到的版本，仅用于诊断；
- `sourceMappingFieldCount`：源 mapping 归一后的字段数，用于校准健康判断。

老作业 JSON 没有 `targetId` 时按 `host` 读取。升级前的 Adhoc 本来只可能打宿主，因此该兼容方向真实且安全。

`toMap()`、ES/JDBC store 序列化、列表摘要和详情响应全部带目标字段。

### 4.5 AdhocRebuildService

- 构造改为接收 `EsClientRouter`，低层 client supplier 改用 `router::current`；
- `prepare` 在请求目标 scope 中读取实际源索引；
- `start` 从 router 捕获规范 target，写入 job 后再提交 worker；
- worker 的完整 `run()` 外层包 target scope；
- `abort` 若需解除写阻断，按 job target 执行；
- `confirm-switch` 只赢 CAS 门，真正切换仍由 worker 在 job target scope 中完成；
- 目标连接失效时 job 进入明确失败/中止态，报告 `TARGET_UNAVAILABLE`，不触碰宿主；
- 作业活跃期间若连接档案被删除导致无法解除写阻断，报告必须标记“需人工在目标集群解除”，不得只给普通 toast。

### 4.6 锁隔离

现有锁只用逻辑索引名作为 key。改为：

```text
host::<logicalIndex>
conn:<connectionId>::<logicalIndex>
```

同一目标同名索引互斥；不同目标同名索引互不阻塞。续约、释放、强制释放和失锁报告统一使用 scoped key；用户界面仍展示原逻辑索引名与目标集群，不暴露拼接细节。

### 4.7 前端 Adhoc

- 从 `HOST_ONLY` 移除 `/adhoc-rebuild`；
- 页头常驻展示“执行目标：目标名 / id / ES 版本”；
- `prepare` 响应回显 target，若响应 target 与当前目标不一致，按过期响应丢弃；
- 顶栏切目标时切换到该目标自己的草稿，不把 A 集群 mapping 带到 B；
- 活跃 job 详情以 job target 为准，即使顶栏后来切到别的目标也不改变作业；
- 最近作业列表增加目标列和目标筛选；
- job target 与顶栏目标不同，在详情顶部显示明确说明，不自动改顶栏；
- bare route：有合法草稿先恢复草稿；没有草稿才回退 `store.pickedIdx`；
- 显式 `?index=` 深链代表新意图。若当前目标已有脏草稿，先提示“恢复现有 / 用深链新建”，不静默覆盖。

## 5. Mapping 校准体验

### 5.1 先证明比较的是哪个目标

差异区标题必须显示：

```text
期望来源：业务应用 desired-state
实际来源：<目标集群名> / <sourcePhysical> / ES <version>
字段数：期望 N / 实际 M
```

没有这些来源信息，不展示“校准完成”措辞。

### 5.2 整体空 mapping 不展开成 98 条同质叶子

当期望存在 `properties` 且实际 `properties` 缺席或为空时，先产出结构诊断：

```text
实际源 mapping 未读取到字段，无法按普通字段漂移解释。
请核对目标集群、源物理索引和 ES type 包层；可展开查看 N 个期望字段。
```

明细默认折叠。不能把“一棵实际树整体缺席”平铺为 98 行“每个 type 都缺失”，那会把一个系统错误伪装成 98 个业务差异。

### 5.3 正常差异继续分层

- 真差异默认展开；
- ES 已知等价默认值继续折叠；
- `same` 与 `ignored` 不进入主差异区；
- changed / conflict 永不折叠；
- 支持按字段根分组，路径叶子作为展开详情；
- 配置校验和 mapping 校准都通过后才能进入策略步；结构诊断未解除时不显示“校准通过”。

## 6. 状态连续性基础设施

### 6.1 App 根修

Transition 结构保持恒定，只切换是否执行 CSS 动画：

```vue
<transition name="fade" mode="out-in" :css="!pageHidden">
  <component :is="Component" :key="route.path + '@' + store.target" />
</transition>
```

验收：`visibilitychange` 往返时当前 view 的 mount 次数仍为 1，输入值、焦点和滚动位置不变。

目标集群变化保留现有 `route.path + '@' + store.target` 重挂语义，因为数据面目标变化必须清除旧结果；草稿恢复层负责切到新 target 对应的独立草稿。

### 6.2 状态信封

新增版本化草稿信封，而不是把任意对象裸写 storage：

```ts
interface DraftEnvelope<T> {
  version: number;
  savedAt: number;
  expiresAt: number;
  scope: {
    route: string;
    target: string;
    resource?: string;
  };
  value: T;
}
```

key 统一为：

```text
es-console.state.v1::<route>::<target>::<resource-or-page>::<draft-name>
```

规则：

- target 规范成 `host` 或 `conn:<id>`；
- resource 是索引、模板、仓库等稳定业务标识；
- 读取时校验 version、scope、过期时间和结构；
- 坏值/过期值移除并给一次低噪提示；
- 保存防抖，Monaco 大文本不在每个按键同步阻塞主线程；
- 成功执行/保存后清对应 draft；失败后保留；
- 提供“已恢复草稿 · 保存于 xx · 目标 yy · 丢弃”横幅；
- 恢复动作不自动提交任何请求。

### 6.3 两档持久化

| 档位 | TTL | 适用 | 示例 |
|---|---:|---|---|
| `editor` | 7 天 | 查询、分析、纯编辑，恢复不会产生写入 | DSL、分析文本、Painless 草稿 |
| `operation` | 24 小时 | 保存/执行会改变 ES 或触发长任务 | mapping/settings、模板、别名、reindex、快照、迁移 |

通用控制台正文（REST、DevTools、SQL、Workspace quick SQL）无法证明无秘密，默认 `sessionStorage`；只有用户显式点击“跨会话保存”才用 `editor` 档，并提示“请勿保存密码/token”。

### 6.4 仅内存状态

增加按 `route + target` 隔离的 Pinia 页面会话 store，供页面跳转时保留但刷新即清：

- password / token / 带凭据 URL；
- Security 用户密码、控制集群重绑密码；
- Xmigrate / ReindexAdvanced 手动连接密码；
- 无法安全分类的任意正文在未显式跨会话保存时。

该 store 不接 pinia 持久化插件，不写 storage，不进 URL，不进日志。

### 6.5 永不恢复状态

- `confirmDirectSwap`、`ackFullBlock` 等风险确认；
- ConfirmModal 开合状态；
- confirm token；
- delete/abort 目标；
- loading、error、toast；
- API 响应和过期校验报告；
- PIT id、临时 task 轮询句柄。

恢复业务草稿后，所有确认必须重新获取；输入或目标变化继续使旧确认失效。

## 7. 60 页面状态策略登记

缩写：`U` URL；`D7` 7 天草稿；`D1` 24 小时草稿；`S` sessionStorage；`P` localStorage 偏好；`M` 仅内存敏感态；`E` 永不恢复；`R` 服务端事实重拉/按 job 恢复；`N` 无需页面状态。

| 视图 | 策略 | 登记内容 |
|---|---|---|
| AdhocRebuildView | U/D1/M/E/R | 目标/索引上下文；整套向导草稿；无秘密；确认重置；job 按 targetId 恢复 |
| AliasesView | U/D1/E | 过滤；创建/切换表单；删除和切换确认不恢复 |
| AnalysisSettingsView | U/R | 目标索引；analysis 从服务端重拉 |
| AnalyzerLabView | U/D7 | 索引；测试文本与 analyzer 组合 |
| AnalyzeView | U/D7 | 索引；analyze body |
| BoostTunerView | U/D7/P | 索引；关键词/boost 草稿；live 作为偏好 |
| BrowserView | U/P/E | 索引/搜索；排序；删除/force-merge 确认不恢复 |
| BulkEditorView | U/D1/E | 索引；NDJSON 与执行选项；执行确认不恢复 |
| ClusterSettingsView | U/P/R | 过滤；showDefaults；设置从服务端重拉 |
| ConfigDriftView | U/R | indexKey；漂移报告重拉 |
| ConfigValidatorView | U/D1/E | importIndex；settings/mapping/createName；真实创建确认不恢复 |
| DevToolsView | S/D7(opt-in)/P/E | tab 请求默认 session；显式安全保存才跨会话；布局偏好；危险确认不恢复 |
| DiagView | R | 诊断数据重拉 |
| DiffEditorView | U/D1/E | idx/id/refresh；编辑文档；保存确认不恢复 |
| DslQueryView | U/D7/D1/P/E | index/query；查询草稿；文档增改草稿；模式/布局偏好；删除确认不恢复 |
| FavoritesView | U/P | 搜索条件；收藏事实继续本地持久化 |
| ForbiddenView | N | 无状态 |
| HealthReportView | U/S/R | 过滤；当前标签页最近报告；服务器重跑 |
| IlmView | U/D1/E/R | 过滤/explainIndex；策略编辑；删除/推进确认；策略重拉 |
| IndexHubView | U/D7/D1/P/E/R | tab/索引/搜索；查询；文档增改；尺寸/分栏；删除确认；列表重拉 |
| IndexOptimizerView | U/D1/E/R | 目标；优化参数；执行确认；建议重算 |
| IndexSettingsView | U/D1/E/R | 索引；只持久化 change-set+baseline 指纹；保存确认；原始设置重拉 |
| LifecycleView | U/D1/E/R | 索引；rollover/move 表单；确认；生命周期重拉 |
| LiveDashboardView | P/R | 刷新频率；实时数据不持久化 |
| LuceneQueryView | U/P | index/query/from/sort；size 偏好 |
| MappingDesignerView | U/D1/E/R | 索引；新增字段表单；写入确认；mapping 重拉 |
| MappingView | U/D1/P/E/R | 索引/tab；mapping/settings 编辑；展示偏好；写入确认；原数据重拉 |
| MatchMatrixView | U/D7 | 索引；DSL |
| NotFoundView | N | 无状态 |
| OverviewView | R | 概览重拉 |
| PainlessLabView | D7/E | context/source/params/scriptId；执行确认不恢复 |
| PitScrollView | U/D7/E/R | 索引；filter/keepAlive/sort；PIT id 不恢复，重开会话 |
| PluginsView | U/R | 过滤；插件信息重拉 |
| ProfileFlameView | U/D7 | 索引；DSL |
| QueryHubView | U/D7/P | 模式；任务输入；工作台模式偏好 |
| QueryXrayView | U/D7 | 索引；DSL/tv 字段与 id |
| RankDebugView | U/D7 | 索引；DSL/文档 id |
| ReindexAdvancedView | U/D1/M/E | source；非秘密表单；password/raw 任意正文仅内存；执行确认不恢复 |
| ReindexPreviewView | U/D7 | source/target；query |
| RemoteClustersView | U/R | 过滤/选择；连接事实重拉 |
| RestView | S/D7(opt-in)/E | method/path/body 默认 session；显式保存才跨会话；危险确认不恢复 |
| ScoreExplainView | U/D7 | 索引；DSL |
| SearchSandboxView | U/D7/P | 索引；DSL；explain/profile/highlight 偏好 |
| SearchTemplatesView | U/D1/E/R | 索引/template id；source/params；保存确认；模板重拉 |
| SecurityView | U/M/E/R | 审计过滤；全部密码与临时用户名表单仅内存；确认不恢复；用户/审计重拉 |
| SlmView | U/R/E | 过滤；策略重拉；执行确认不恢复 |
| SnapshotsView | U/D1/E/R | repo/filter；创建/恢复表单；删除/恢复确认；快照重拉 |
| SqlBridgeView | U/S/D7(opt-in) | index；SQL 默认 session；显式安全保存才跨会话 |
| SqlConsoleView | U/S/D7(opt-in)/P | 目标；SQL 默认 session；显式安全保存才跨会话；fetchSize/lenient 偏好 |
| SynonymsManagerView | U/D1/E/R | index/filter；规则正文；保存确认；现状重拉 |
| SystemView | U/D7/R | 系统索引/过滤；查询 DSL；结果重拉 |
| TasksView | U/P/R | actions filter；autoRefresh；任务重拉 |
| TaskTreeView | U/P/R | filter；autoRefresh/refreshMs；任务重拉 |
| TemplateGalleryView | U/P | 过滤/tab；选择状态可由 URL 表达 |
| TemplatesView | U/D1/E/R | tab/filter/template；名称/body；删除确认；模板重拉 |
| TopologyView | U/P/R | index pattern；autoRefresh；拓扑重拉 |
| UpdateByQueryView | U/D1/E | index；query/script/参数；高危确认不恢复 |
| WatcherView | U/R/E | 过滤；watcher 重拉；执行确认不恢复 |
| WorkspaceView | S/D7(opt-in)/P | quick SQL 默认 session；显式保存才跨会话；布局偏好 |
| XmigrateView | D1/M/E/R | 非凭据迁移表单；连接密码仅内存；start/abort 确认不恢复；job 服务端恢复 |

登记表是实现事实源，不是一次性审计附件。代码中的 `pageStatePolicies.ts` 与该表逐项对应。

## 8. 特殊恢复规则

### 8.1 服务端基线型表单

IndexSettings、Mapping、ILM、Templates 等表单不能把旧完整对象覆盖新服务器事实。草稿只保存：

- 用户 change-set；
- 保存时的 baseline fingerprint；
- resource id；
- target id。

恢复时先重拉当前服务器事实：

- fingerprint 相同：自动重放 change-set；
- fingerprint 不同：显示“服务端已变化”，让用户选择重放、查看差异或丢弃；
- resource 不存在：草稿保留为只读导出，不允许直接执行。

### 8.2 目标切换

- A 目标草稿切到 B 时不清除，只隐藏并加载 B 草稿；
- 切回 A 恢复 A；
- 运行结果不跨目标复用；
- URL 中同名索引在不同 target 下仍是两个 scope；
- 目标连接删除后，草稿可导出/丢弃，不允许自动改投宿主。

### 8.3 成功、失败与取消

- 成功保存/执行：清对应业务草稿；
- API 失败：保留草稿和内联错误；
- 用户取消确认：保留输入，清确认态；
- 用户点击“丢弃草稿”：二次确认仅用于长文本/多步骤草稿，删除后回到安全默认；
- 过期草稿：不自动恢复，可在一次提示中选择导出后删除。

## 9. 质量门与测试策略

### 9.1 App 根因回归

- 挂真实路由壳和测试 view；
- 输入文本、设置滚动位置；
- 触发 `document.hidden` 往返；
- 断言 mount=1、unmount=0、文本/焦点/滚动不变；
- 变异：恢复原 `v-if/v-else` 结构，测试必须转红。

### 9.2 状态信封

- target/route/resource 隔离矩阵；
- 24h/7d 边界；
- version 不兼容；
- 坏 JSON；
- quota 异常；
- 防抖写入与卸载前 flush；
- 成功清稿、失败留稿；
- baseline 一致重放与不一致冲突；
- session-only 正文不进入 localStorage；
- secret 字段不进入 URL/sessionStorage/localStorage。

### 9.3 页面登记契约

新增 `pageStatePolicy.spec.ts`：

- `pages-contract.json` 中 60 个页面必须各有且仅有一条策略；
- 含 `v-model` 的 view 不允许策略为空；
- `secretFields` 只能指向 memory 策略；
- data-plane 草稿必须声明 target scope；
- resource-bound 写表单必须声明 resource scope 或说明页面级原因；
- 新增路由或新交互页而未登记时测试失败；
- 注册表与文档表通过生成/断言保持同源，禁止两份手抄漂移。

### 9.4 Adhoc 前端

- 完整草稿跨路由卸载/重挂恢复；
- 浏览器标签切换不重挂；
- A/B 目标同名索引草稿隔离；
- 显式深链与已有脏草稿冲突选择；
- prepare 慢响应在目标切换后被丢弃；
- job 详情不随顶栏切换；
- 确认勾选不恢复；
- mapping 整体空只显示一条结构诊断，98 个字段折叠；
- 来源目标、物理索引、版本、字段数可见。

### 9.5 Adhoc 后端

- remote prepare 使用 remote client；
- start 捕获服务端验证 target，不信任 body；
- worker 换线程后仍使用原 target；
- UI 切到 B 不改变 A job；
- abort 在无 header/B header 下仍解除 A 的写阻断；
- confirm 后切别名仍在 A；
- A/index 与 B/index 锁互不冲突；A/index 内部互斥；
- scope finally 清理，线程复用不串目标；
- 目标消失时 fail closed，不访问 host；
- 老 job 缺 target 按 host 读取；
- ES/JDBC/InMemory 三类 job store round-trip 保留 target 字段。

### 9.6 全量验证

1. `console` 目标 spec；
2. `npm run typecheck`；
3. `npm test` 全量；
4. starter 目录 `mvn -o clean test`，离线缺父依赖时联网重跑；
5. `mvn -o clean package`；
6. jar 核字节：`BOOT-INF/` 数量必须为 0；
7. 真机 QuoteHub：至少宿主、QA 6.7.2、另一个连接档案三目标；
8. 浏览器实测：切标签、切 ES 页面、刷新、切集群、关闭重开浏览器；
9. 对 desired-state 真实 payload 重跑 mapping 校准，记录目标、字段数和分区结果；
10. 60 页状态策略烟测，敏感字段用哨兵值验证不落 storage。

## 10. 文档交付

### 10.1 README 日常流程

把现有“声明 → 展示 → 复制 → 到 quotehub 执行”扩为可独立操作的步骤：

1. 在业务应用打开 `{contextPath}/internal/es/index/desired-state.html`；
2. 确认页面列出的 alias/indexKey；
3. 点击“复制期望配置”；
4. 打开 QuoteHub → ES 控制台；
5. 顶栏选择**实际要重建的目标集群**；
6. 进入“重建与迁移 → 托管重建”；
7. 核对页头执行目标，再粘贴并解析；
8. 核对期望来源、实际集群、物理索引、ES 版本和字段数；
9. 处理结构诊断、真实差异和 date 风险；
10. 校验、选择策略、确认并监控 job。

### 10.2 故障判读

- “期望字段很多、实际字段为 0”：先查目标/物理索引/type 包层，不逐字段处理；
- “顶部目标与预期不一致”：停止，不启动 job；
- “草稿来自另一个目标”：不会自动出现；若导入外部 JSON，页面必须再次显示执行目标；
- “恢复了旧草稿”：看保存时间和 baseline 冲突提示，可丢弃或导出；
- “密码没恢复”：安全设计，需重新输入；
- “确认勾选没恢复”：安全设计，需基于当前事实重新确认。

### 10.3 控制台内接入指南

`integrationGuide.ts` 增加“业务侧 desired-state → QuoteHub 目标集群托管重建”一节，内容与 README 共用数据源或由测试逐段钉住，不再形成第二份过期手抄说明。

## 11. 实施分波

### Wave 1：全站重挂根修与状态基础设施

- App visibility 根修；
- DraftEnvelope、TTL、scope、memory session store；
- 页面策略注册表和契约测试；
- 不迁业务页面，先证明基础设施。

### Wave 2：Adhoc 目标链与完整草稿

- interceptor/router/job/service/store/lock；
- Adhoc 完整状态恢复；
- 目标来源展示；
- mapping 结构诊断。

### Wave 3：高风险写页面迁移

- ConfigValidator、IndexSettings、Mapping/MappingDesigner、Templates/SearchTemplates、ILM/Lifecycle、Snapshots、Bulk、UpdateByQuery、ReindexAdvanced、Xmigrate、Aliases、Synonyms。

### Wave 4：普通编辑页和通用控制台迁移

- 查询/分析/实验室页面；
- REST/DevTools/SQL 的 session 默认与显式跨会话保存；
- 布局/筛选/偏好统一。

### Wave 5：文档、真机与发布

- README/AGENTS/内嵌指南；
- 60 页状态烟测；
- 多目标 Adhoc 真机；
- 发布 2.7.0.RELEASE 并让 QuoteHub 升级依赖。

每个 Wave 独立红测、实现、全量回归和评审；不把 60 页机械迁移与后端目标路由揉成一次不可审查的大提交。

## 12. 明确不做

- 不用全站 KeepAlive；
- 不把密码/token/确认信息写入 storage；
- 不让浏览器 body 自报 target；
- 不让目标解析失败回落宿主；
- 不持久化 API 响应、大结果集和 loading/error；
- 不在本轮重构所有 60 页业务逻辑或视觉样式；
- 不建立仓根 Maven 聚合 pom；
- 不改 `_template/` 或其他 starter。

## 13. 完成判据

只有同时满足以下条件才可宣称完成：

1. 浏览器标签切换不再卸载页面；
2. Adhoc 对当前选中远程集群完成 prepare → start → reindex → switch 全链验证；
3. job 切目标/换页/刷新后仍按自己的 target 恢复；
4. Adhoc 草稿和 60 页状态策略全部通过契约测试；
5. 密码、token、确认哨兵不出现在 URL、sessionStorage、localStorage；
6. mapping 整体缺席不再平铺成 98 条同质主差异；
7. README 与内嵌指南能从 desired-state 页面开始独立指导操作；
8. 前端测试、类型检查、Maven 测试、package、非 fat jar 核字节全部通过；
9. QuoteHub 实际嵌入的 starter jar 版本确认为 `2.7.0.RELEASE`，不是只验证本地新资产；
10. 工作区中与本任务无关的已有修改未被覆盖或带入提交。

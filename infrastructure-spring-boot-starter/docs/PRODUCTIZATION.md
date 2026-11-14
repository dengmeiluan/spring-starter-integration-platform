# PRODUCTIZATION.md — 基础设施模块产品化章程

> 本文沉淀 quotehub 基础设施模块四轮产品化（2026-08 上旬，ux-deepening / ux-polish 等
> 四个波次）确立的目标、约束与期望。代码已迁入本 starter，规约随之生效：**凡改动本
> starter 的 console 前端、web 端点、core/catalog 领域服务，都必须遵守本文。**
> 遗留清单见 [BACKLOG.md](BACKLOG.md)；接入实操见 [../AGENTS.md](../AGENTS.md)。

每条规约都标注代码锚点（starter 内实际文件/符号），改代码前先读锚点。

## 1. 最高原则：下一步可达性

**任何界面状态不允许是死胡同。** 每个空态、错误态、终态都必须给出用户可执行的下一步：

- 空态不只是「暂无数据」——要解释为什么空（目录构成、来源停用、权限不足）并给出动作
  （调整筛选 / 刷新 / 去登记来源）。锚点：`console/src/pages/resourceLocatorView.ts`
  空态按目录构成解释（E3）。
- 错误态必须有重试入口，且重试必须真的能重试（锚点：`ResourceLocatorPage` 详情 /
  表元数据失败重试，C2）。
- 终态必须带「重试 / 关闭」动作（锚点：`console/src/pages/connectionProgress.ts`
  `connectionJobOutcome` 的 `retryAction`）。
- **文案承诺必须真实**：写了「已按最新结果更新」就必须真的更新了；做不到的不写。
  文案是契约，不是装饰。

## 2. 文案诚实与兜底渲染审查（A2 教训）

**事故原文级记录（2026-08-08 A2 / Task 14）**：前端 `startResourceRefresh` 自 WS 改造
（quotehub commit c67191f）起发送空 payload `{}`；后端 `normalizeRefresh` 要求范围字段
全非空 → 必抛 `INVALID_REQUEST` → job 毫秒级失败；而弹窗兜底分支把
QUEUED/FAILED/PARTIAL/CANCELLED **一律渲染成「任务结束 · 成功 0 · 失败 0 · 耗时 0s」**。
结果：「刷新来源」自 WS 改造起**从未可用**，失败被误导性 UI 完全掩盖——后端日志四次
RESOURCE_REFRESH 审计均无任何实际执行线程日志为铁证。单测与契约测试全部绿，因为它们
测的都是「假设中的事件流」，没人真实点过一次。

**由此立规**：

1. 新增任何兜底 / 默认渲染分支，必须自问一句「**它会不会掩盖失败**」。拿不准就把
   未知状态渲染为「未知状态 + 原始枚举值」，禁止美化成成功样。
2. 终态文案必须区分**四态**：COMPLETED / PARTIAL / FAILED / CANCELLED，各自有独立
   标题、说明与后续动作。锚点：`console/src/pages/connectionProgress.ts`
   `connectionJobOutcome`（修复后形态：成功 / 部分完成(warning) / 已取消(warning) /
   未完成(error)，非成功终态一律带 `retryAction`）。
3. 审查 checklist 固定一条：新增状态枚举时，必须审查它落入哪个渲染分支。

## 3. HTTP 首查 + WS 协同协议

本模块的实时协同协议，四轮迭代后定型如下（锚点：
`web/ws/InfrastructureConnectionWebSocketHandler`、`web/ws/InfraEventType`）：

- **HTTP GET 只用于首屏与断线恢复的全量基线**；后续 CRUD / 长任务一律走 WS action。
- **信封**：请求 `type=INFRA_CONNECTION_REQUEST`，`data={requestId, action, payload}`；
  响应 `type=INFRA_CONNECTION_RESPONSE`，`data={requestId, action, success, payload, error}`；
  `requestId` 必填（缺了返回 `REQUEST_ID_REQUIRED`），用于请求-响应配对。
- **广播增量不广播全量**：`INFRA_CONNECTION_UPDATED` 只推变化条目；全量刷新走显式
  首查。大列表全量广播曾被证实是性能与一致性双输。
- **每个 action 重新校验权限**（握手通过 ≠ 永久授权），且**每条消息重新
  `authenticateToken`**——连接存活期内令牌吊销对下一条消息即时生效。
- **WS 写操作显式审计**：`method="WS"`，`url="/ws/infrastructure#<ACTION>"`（锚点：
  `core/InfrastructureConnectionAuditService.recordWebSocket`），成功失败都记录。
- 错误码闭集：`REQUEST_ID_REQUIRED / ACTION_REQUIRED / SESSION_INVALID /
  PERMISSION_DENIED / ACTION_UNSUPPORTED / INFRA_REQUEST_FAILED`；新增 action 时
  错误语义必须落入既有码或显式扩展，禁止自由文本当错误码。

## 4. 测试锁定惯例

- **契约测试形态**（console）：`node:test` + `fs.readFileSync` 读源码 + 正则**锚定
  完整语句**（含 `{ return;` 等结构特征），不是锚定散片段。样本：
  `console/tests/resourceLocatorPageContract.test.ts`。
- **双锁防回退**：同一断言点既 `assert.match`（新形态存在）又 `assert.doesNotMatch`
  （旧形态消失），防「新代码加了、旧代码没删」的假绿。
- **断言绑定 helper 名**而非字面表达式（如 `/isProductionEnvironment/`），防门控退化
  时测试不红。
- **元验证（必做）**：新增断言后，临时回退被测代码确认测试**变红**，再恢复。
  不变红的断言是假命中，等于没有。
- 后端侧对应物：mapper / 配置的 `*ContractTest`（同形态：读资源文件锚定关键片段）。

## 5. 浏览器验收方法论

- **MutationObserver 帧取证优先于截图**：本仓开发机 OS 层后台标签页不产帧，截图工具
  15s 超时（非应用缺陷）；逐帧时间线 + a11y 快照是可靠替代。
- **验收 PASS 必须附帧序列证据**（如「首帧排队文案 +99ms 出现、无裸计数帧；CANCELLED
  终态标题…重试/关闭」），不允许「我看了眼没问题」式 PASS。
- **环境限制必须声明**：例如 prod 来源按设计停用 → 「COMPLETED → 自动刷新目录」只能给
  代码级证据时，验收结论写明「仅代码级证据 + 锚点行号」，不得含糊成 PASS。
- 验收清单必须包含**至少一次真实长任务全生命周期观察**（QUEUED → RUNNING 进度 →
  终态 → 重试链路）——A2 证明「功能从未可用但被 UI 掩盖」类缺陷只能靠真实点击发现。
- 环境纪律：后台服务各占独立 terminal，避免同 terminal 前后台穿插（前台命令完成可能
  回收终端杀服务）；改了 Java 必须重启后端再复验，前端 vite HMR 自动生效。

## 6. 滚动与表格布局规范

- **壳内固定一屏**：console 壳 `100vh`，header 48px，body `calc(100vh - 48px)`
  `overflow: hidden`（锚点：`console/src/theme.css` `.infra-console-shell`）。
  页面级滚动不允许出现——长内容在表格/面板内部滚。
- **页面级 Table 必配 `scroll.y`**：`calc(100vh - Npx)`，N 按页面上方占位实测。
  锚点：`ResourceLocatorPage` `scroll={{ x: 1180, y: 'calc(100vh - 330px)' }}`、
  `ConnectionsPage` `tableScrollHeight`。
- 验收硬指标：`**window.scrollY === 0**`（页面自身不滚动）。

## 7. 主题变量规范

- **只许用 `--qh-*` 变量，禁止硬编码色值**（hex / rgb / 命名色一律不许进 tsx/css）。
  变量唯一来源：`console/src/theme.css`（islands 暗色系）。
- console 壳变量与宿主持平：宿主（quotehub）与 console 共用同一组 `--qh-*` 语义
  （背景 / 描边 / 文本三档 / 品牌色），console 作为 iframe/独立页嵌入时视觉不断层。
  **绑定关系说破**：`--qh-*` 体系源自 quotehub（前缀即 quote-hub），并非中立命名；
  非 quotehub 宿主接入时，这套视觉约定需与宿主主题重新对齐（宿主补同名变量，或
  console 变量改名重映射）。
- antd token 只允许覆写 `colorPrimary` 等极少项（锚点：`console/src/ConsoleApp.tsx`
  `ConfigProvider` darkAlgorithm + `colorPrimary: #3574f0`——这是唯一允许的硬编码
  色值入口，因为它是 antd token 体系对接点）。

## 8. 子代理驱动执行纪律

四轮产品化全部由子代理流水线完成，沉淀纪律如下：

1. **流水线**：实现子代理 → 规格符合性审查 → 代码质量审查 → 修复子代理 → 复审。
   审查不通过不进入下一步；每任务两阶段审查（规格 → 质量）是固定动作。
2. **修复子代理超范围改动必须亲核**：主代理亲自 `git show` 核实全部 diff 再认可；
   符合最高原则的超范围改动可保留（有先例），但未亲核不得合入。
3. **断言类修复必元验证**（见第 4 章）。
4. 子代理发现既有逻辑受损 / 规格自相矛盾时，**停下来上报**，不允许自行「顺手修」
   扩大改动面。
5. 每个任务收尾：测试绿 + 提交链清晰（一个任务一到两个 commit，信息可溯）。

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

### 6.1 表格对齐细则（列宽 / 对齐 / 换行）

> 原 `console/docs/TABLE-ALIGNMENT.md`，2026-11-16 并入本节（正文原样保留）。

> 调研日期：2026-09-10。方法：五路并发 agent（infra 现状全盘点 / es 底座契约解耦 / 页面×能力需求矩阵 / 质感差异审计 / 接入架构与路线），全部一手代码证据。
> 本文是唯一开工依据。es 侧参照物：`es-rebuild-spring-boot-starter/docs/DBX-GRID-GAP-ANALYSIS.md`（227-236 批已发 2.8.9）。

#### 0. 核心结论

**infra console 是 React 19 + antd 6 + zustand + vite 7 + node:test（与 es 的 Vue3+naive-ui 完全异构）——组件不可直移，可移植的是三层资产**：
1. **纯函数层直移**（summarize/xlsxMini/splitMark/reorderArr/shardsHint/popFit/format 等，零框架依赖已逐文件验证，约 300 行）；
2. **逻辑层状态机按规格重写**为 React hooks（useTablePrefs/useGridSearch/useColFilters/useColDrag/useAutoRefresh/useRowNav/useHitNav 的规格已产出）；
3. **交互契约对齐**（「所见即所搜/所序/所筛/所导/所析」铁律组、渲染截断口径、键盘语义表、150 批 sticky min-width 铁律、防抖参数表）。

**架构决策（E 路推荐，采纳）**：选项 C 为主、A 为底料的混合——纯函数逐字平移进 infra `src/utils/`，逻辑层按 infra 既有「纯函数核心 + 薄 hook」模式重写，渲染壳保持 antd Table 沿 `components` 覆写/`summary`/`fixed` 扩展点长能力。**不建 packages/shared-table**（为 ~300 行中立代码引入跨 starter 耦合违背仓根隔离约定）；**不启用 antd 自带 virtual**（infra 已实测 rc-virtual-list 每滚轮全量重渲不达标，窗口化自研 windowedTable 已定型，新能力顺此路径长）。

**范围裁决（C 路矩阵结论，已按事实裁定）**：
- **接入**：Ctrl+F 结果内查找、单元格详情弹层、表数据导出族（CSV/JSON/MD/XLSX）、右键菜单、键盘行导航、前缀冻结、列拖拽、自动刷新、列值筛选增强、命令面板表格域命令、偏好键空间治理。
- **不接入**（infra 无消费方，复制即死代码）：就地编辑链族（pending/bulk NDJSON/Ctrl+Z——全仓无字段级 update 端点）、dot-path 展平（列模型是静态注册表）、多行转置（10 列分页形态无意义）、DSL 复制组（ES 语义）、estimated hits（infra 是精确 count）。
- 框选（region select）列为可选末批（唯一与 rc-table DOM 高冲突项）。

#### 1. 基线（五路调研摘要）

**infra 现状（A 路）**：28 项能力对照——有 6（列宽记忆/列显隐/分页跳页/偏好记忆/冻结首列+右操作列/空态骨架）、部分 10、**无 12**。已强项恰在 es 底座之外：自研窗口化（windowedTable，antd virtual 被实测否决）、61 个 node:test（12917 行，契约锁文化）、CommandPalette 四态状态机（纯函数判定+测试）、token 单源生成（tokens.ts→antd+CSS 双消费）。空白集中在**表内就地交互**（右键/Ctrl+F/框选/就地编辑/键盘行游标全无）与**导出格式族**（仅后端配置模板 ZIP，表数据文件导出零入口）。

**es 底座（B 路）**：规格书已产出——纯函数 9 模块（含 format.ts 24 函数边界语义）、逻辑层 7 状态机、交互契约 10 节（键盘语义表/防抖参数表/所见即所 X 铁律组/sticky 铁律）、spec 契约清单（逻辑测试 13 个可直接对齐 + Vue 渲染测试 36 个需等价重写）+ Vue→React 差异点 13 条。

**需求矩阵（C 路）**：强需求集中度极高——
- 连接中心：表数据文件导出（现零入口）> Ctrl+F（窗口化吞掉原生查找覆盖面）> 排序入口残缺（latency 白名单死代码+无第二维度）
- 资源中心：**跨页排序语义缺失**（现 sorter 是页内客户端序，`InfrastructureResourceQuery` 无 sortBy——比没有更误导）> 零导出/零批量复制 > Ctrl+F
- 编辑链整族（pending/bulk/Ctrl+Z）在 infra **无消费方**（无字段级 update 端点）
- 红线：平台链接凭据语义有结构性防泄漏红线（不接导出/复制增强）；导出必须走后端预检+确认 token 既有链不旁路

**质感差异（D 路）**：11 条显著差异——键盘体系整体缺位（无 ? 速查面板/登记表/权威源）、命令面板无表格域命令与角色裁剪、无通知中心、空态散用 antd Empty×9 无统一组件、偏好键无白名单总账、焦点环未 token 化、antd-dark-vars 生成器外置在审计工作区、无查询耗时/取消范式、无 typecheck script。反向差异（es 应学 infra）：token 单源生成、CSS 重复选择器/行数预算/var() 全量可解析守卫、主题纯 CSS 级联零重渲。

#### 2. 批次任务书

**验收门通则**：每件带 node:test（纯逻辑直测 + 源码契约锁，infra 既有两形态）；`node --test` 全绿 + 既有 61 测试零回归；表格改动附人工无头性能验证口径（windowedTable 预算不劣化）。

| 批次 | 内容 | 验收门 |
|---|---|---|
| **I1 纯函数底座平移** | 复制 summarize/xlsxMini/splitMark（自 useGridSearch 拆出）/reorderArr（自 useColDrag 拆出）/命中游标（useHitNav 游标逻辑抽纯函数）至 `src/utils/table-core/`；12 个纯 spec 平移为 tests/*.test.ts（vi→mock.timers/mock.fn） | ① 全绿（61 旧+~12 新）② 新增契约测试：`table-core/**` 零 react/antd/vue import ③ 既有测试零回归 | ✅ 2026-09-10 完成（83465922）：table-core 五模块（summarize/xlsxMini/splitMark/reorderArr/hitCursor）；6 个 node:test（含契约测试：零 react/antd/vue import+禁 localStorage 纯函数纪律）；**es spec 平移要点=直接 import 带 .ts 扩展（strip types 直跑，纯函数零导入链无需 resolver）**；全量 825 测试绿（既有 764 零回归） |
| **I2 逻辑层 hooks 重映射** | useGridSearch→扫描核心纯函数+hook（扫描集=windowedTable 窗口渲染集，钉死「所见即所搜」）；useColFilters→纯核心+hook；useAutoRefresh→visibilitychange+interval 版（去 KeepAlive 语义，guard 再验保留）；useColDrag→reorderArr+hook | ① 纯核心直测绿 ② hooks 以源码契约测试锁定 ③ 主题切换/滚动性能不劣化（✅ 238 批 dc007962 完成：searchCore 过滤模式（computeMatchedRows/firstHitCell/capMatched 300 护栏）+autoRefreshCore 纯对象控制器（setVisible 注入）；RL 依赖序重排 visibleSource→windowed→spacers→tbodyComponents；聚合条 Table.Summary 留补） |
| **I3 交互对齐第一波** | Ctrl+F（splitMark 高亮+命中游标落位）；Table.Summary+summarize 聚合条；冻结首 N 列（fixed:left 映射 freezeN） | ① 聚合口径与 es summarize.spec 逐条一致 ② **固定列+窗口化占位 tr 共存专项验证**（最大技术未知点）③ 快捷键入口契约测试（✅ 238 批 dc007962 完成：Ctrl+F 搜索条过滤模式先行+300 截断护栏（node:test 8 用例）；splitMark 逐格高亮待 antd render 列接线） （✅ 239 批 fe95f58b 完成：CP 同模式接线——Ctrl+F 搜索条过滤模式+300 截断护栏+行右键菜单+导出族下拉） （✅ 244 批 c19b4555 完成：splitMark 逐格高亮（HitSegments 接两页文本列 render）+命中游标（UpDownNav n/n+Enter/Shift+Enter+窗口化 scrollTop 滑窗定位+`.infra-hit-cur` 行描边）+聚合条（aggCellText 消费 summarize，RL Table.Summary fixed 常驻，聚合基座=visibleSource 所析=所见；CP 无数值列裁决不接）+冻结首 N 列（prefs.freezeN，名称列恒冻结，列头菜单「冻结到此列/取消冻结」；antd fixed:left 映射，窗口化占位 tr 与 tfoot summary 无冲突）） |
| **I4 右键菜单+导出+偏好治理** | onRow.onContextMenu+Dropdown（复制单元格/行 JSON/筛选入口）；xlsxMini/CSV 接线（走 ExportDrawer 既有预检确认链不旁路）；偏好键空间定稿（es 六键 vs infra {hidden,density,widths} 载荷映射写入 tablePrefs.ts，钳制口径统一 es[60,800] vs infra[40,1200]） | ① 导出预检链不旁路 ② 偏好读写往返测试 ③ `mvn clean package` 全链绿+jar 内 index.html 可达（✅ 238 批 dc007962 RL 完成：TableContextMenu 壳+行右键复制/详情+导出族下拉 CSV(BOM)/JSON/MD/XLSX；偏好键空间映射留后续） （✅ 244 批：CP 行右键菜单死接线修复（I3/I4 漏挂 onContextMenu，菜单从未可达）；右键复制接 manualCopy 兜底（产线 HTTP iframe 下裸 navigator.clipboard 是假功能）；偏好载荷扩展 order/freezeN（merge 剔脏+钳位+round-trip 测试）；XLSX meta 页（es 双页口径）；列头右键列管理组（复制列名/隐藏/置首/左移/右移/冻结）；prefsKeys.ts 白名单注册表+prefsAllowlist.test.ts 双向对账守卫——首跑即抓出 infra.connections.drawerWidth.v1 漏登记） |
| **I5 可选** | 框选（与 rc-table DOM 高冲突，I3 后按需评估）；PNG 快照（html-to-image 动态 import——唯一新依赖）；热力格快照进周报 | 单独评审（✅ 244 批评审裁决：①框选**不做**——rc-table DOM 冲突+infra 无后端编辑消费方，复制诉求已由右键行 JSON/导出族覆盖；②PNG 快照**待批**——需新增 html-to-image 运行时依赖，infra 侧引入须用户单独批准；③通知中心**不做**——infra 无 WS 推送中心语义，无消费方） |
| **质感工作流（独立并行）** | D 路 11 条差异：键盘速查面板+登记权威源（?）→命令面板扩表格域命令+角色裁剪→通知中心→EmptyState 统一组件→偏好键白名单→焦点环 token 化→gen-dark-vars.mjs 收编入 console/scripts | 每件单独小批（✅ 244 批：①? 键盘速查面板+hotkeys.ts 登记权威源（壳层全局 ? 键+头部 ? 钮，登记了才存在）；②命令面板表格域命令（两页 emptyCommands 注入导出族/只看命中行/自动刷新，PaletteCommand.kind 开放化由宿主分发）；③偏好键白名单（prefsKeys.ts+双向对账测试）；④EmptyState 统一组件（纯展示位 5 处替换，结构化位保留）；⑤gen-dark-vars.mjs 收编 console/scripts（cssStructure 注释同步）；⑥焦点环 token 化**裁决延后**——现状焦点环已全量走 var(--qh-primary) 无裸色值，独立 focus-ring 键的增量仅暗色独立调节，性价比不足；⑦自动刷新接线（autoRefreshCore 首个消费方 useAutoRefreshX 薄壳+两页档位下拉 0/10/30/60s 不默认开）+RL 跨页排序下推（resourceOrderByOf 投影列白名单+URL sort/dir 往返，窗口化下假客户端 sorter 摘除）——C 路 RL Top1 正确性缺口收口） |

#### 3. 关键风险

1. **antd 固定列 + 自研窗口化占位 tr 叠加**是最大技术未知点（I3 专项验证先行）。
2. **平移的是口径不是代码**——es 1762 行 ResultTable 的边角修复（IME/焦点环/拖拽抑制）散在模板与 CSS，每项交互先在 spec 层写口径断言再实现。
3. **ES 域特有件不进 infra**（buildDsl/bulkNdjson/shardsHint——bulk 诉求映射为 infra 自己的 NDJSON/CSV 口径）。
4. infra 已有 BACKLOG 接入待办 A：token 硬耦合 quotehub localStorage key——本任务书不触碰（第二宿主接入前的独立事项）。
5. 工程纪律对齐机会（顺手项）：偏好键白名单注册表（D 路 #5）、`--focus-ring` token 化（#6）、gen-dark-vars 收编（#7）已排入质感工作流。

#### 4. 证据索引

五路调研全文见 agent 输出归档（本文件为决策摘要）。关键锚点：infra 28 项能力矩阵（A 路 §5）、es 移植规格书（B 路全文=React 实现规格）、需求矩阵与缺口 Top3（C 路 §2/§3）、质感差异 11 条+反向差异（D 路）、三选项评估与测试基建对比（E 路 §1-4）。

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

## 9. 运行模式（client / console）

> 原 `docs/MODES.md`，2026-11-16 并入本章（内容原样保留）。

`infrastructure.mode` 决定安全上下文（SPI）的来源，对齐 ES 工作台的 `mode=client/console`。

### mode=client（默认）

嵌入宿主（如 quotehub）运行。**宿主必须提供 `InfrastructureSecurityContext`**（以及可选的
`InfrastructureAuditLogger` / `InfrastructureCache`）。缺失时 `InfrastructureSpiGuard` 启动期
fail-fast——这是防「端点上线但鉴权悬空」的有意设计。

```yaml
infrastructure:
  enabled: true
  mode: client   # 默认，可省略
```

### mode=console（独立/本机运行）

用于独立 server / demo-host 等**无宿主安全设施**的场景。宿主未提供 SPI 时，starter 自动补一个
内置控制台用户（`ConsoleSecurityContext`，授予全部 `infra:*` 权限），使 `SpiGuard` 通过。

```yaml
infrastructure:
  enabled: true
  mode: console
```

**安全边界（务必读）**
- 内置鉴权 = 固定全权用户，**仅限独立/本机运行**。生产宿主**绝不可**开启 `mode=console`。
- 宿主若同时提供了 `InfrastructureSecurityContext`，它经 `@ConditionalOnMissingBean` **优先**，
  内置用户不会顶替宿主鉴权。
- 真正对外暴露 MCP（`/mcp`）时，MCP 仍有独立的 API-key + 权限 + 审计门禁（见 [MCP.md](MCP.md)），
  与 `mode` 解耦。

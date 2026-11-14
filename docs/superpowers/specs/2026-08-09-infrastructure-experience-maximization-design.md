# 基础设施 starter 体验拉满（第五轮）设计文档

> 日期：2026-08-09
> 范围：`infrastructure-spring-boot-starter/**`（console 前端为主，web/ws 与 core/catalog 按需；不碰 es-rebuild 兄弟模块）
> 前置：[交割文档](../../../infrastructure-spring-boot-starter/docs/HANDOVER-2026-08-09-productization-kickoff.md)、[产品化章程](../../../infrastructure-spring-boot-starter/docs/PRODUCTIZATION.md)、[BACKLOG](../../../infrastructure-spring-boot-starter/docs/BACKLOG.md)
> 用户方向（原话驱动）：「从用户使用连接中心和资源中心的使用过程中的**每一步和下一步**的体验度拉满」+「**底层表结构设计架构**尽量做到位」

## 1. 背景与目标

迁移收官后，console 四轮产品化已建立「下一步可达性 / 文案诚实」章程体系，但本轮以最终用户任务流逐步走查（双 subagent 行号级取证 + 主代理亲核）发现：**27 条断点仍存**，其中 4 条谎言级缺陷直接违反章程 §2（含两条 walkthrough 级功能断裂）。同时 BACKLOG 14 条存量逐条代码级核实，确认 1/2/5/7/11/14 仍成立。

**目标**：
1. 两页任务流的每一步 × 每类状态（加载/空/错误/进行/终态）全部满足章程三问（自解释 / 下一步可达 / 文案诚实）。
2. 底层数据架构同步到位：表结构功能链路、WS 任务状态恢复模型、验证写回路径、异常归因分层、通配刷新容错语义——不做表面糊补丁。
3. 测试基线不回退：后端 2315 / console 430 只增不减；新断言全元验证。

**环境事实（2026-08-09 实测）**：冒烟环境存活（后端 7788 / 前端 5173 LISTENING），quotehub worktree `pM4oNF`（宿主接入参考实现）尚在——本轮浏览器取证按章程 §5 全规格执行。

## 2. 断点总账（走查实证，全部经行号级核实）

文件路径均相对 `infrastructure-spring-boot-starter/`。

### 2.1 谎言级（失败/未知渲染成成功或空态，最高优先）

| # | 断点 | 证据 |
|---|---|---|
| L1 | **结构状态列假成功**：`value === 'UNVERIFIED'` 永不命中（后端枚举仅 `CONSISTENT/STRUCTURE_DRIFT/UNFINGERPRINTED/NOT_APPLICABLE`），`UNFINGERPRINTED`（从未采集指纹）与 `NOT_APPLICABLE` 落 else 渲染绿色「结构一致」；view 层正确的 `structureStatusPresentation` 存在但未被引用 | `console/src/pages/ResourceLocatorPage.tsx:682-705`；`src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureStructureStatus.java:3-8`；`resourceLocatorView.ts:405-418` |
| L2 | **表结构功能整体断裂**：① `detailTabs` memo 依赖数组缺 `tableMetadata/tableMetadataLoading/tableMetadataErrorCode/selectedVariantId/columnKeyword`，结构 tab JSX 全在 memo 内 → 内容冻结「0 字段 · 0 索引」常驻、字段搜索框无法输入；② `loadTableMetadata` 仅被 `selectVariant`（Select onChange）与重试触发，无任何 useEffect 首载——单变体场景重选同值不触发 onChange → 元数据永远加载不到；列表「结构漂移」tag 直接把用户送进这个断裂的 tab | `ResourceLocatorPage.tsx:1002, 369-385, 872, 881-883, 691` |
| L3 | **搜索失败假空态**：axios 15s 超时/断网/5xx/后端绑定 400 经拦截器包成 `ApiError` 但无 `domainCode` → `listErrorCode=undefined` → `listError=null` → 无筛选时渲染 Hero（伪装全新空目录）/ 有关键词时渲染「目录中没有匹配」——失败被渲染成空态（BACKLOG 1 机制确认，影响面大于原估计） | `request.ts:41, 64-70`；`apiError.ts:59-66`；`ResourceLocatorPage.tsx:285, 1004, 1013, 1258-1275, 1293` |
| L4 | **首屏挂载窗口期假空态**：`snapshotVersion` 初值 `''` + `loading` 初值 `false`，首次 `loadConnections` 300ms 防抖后才发出；banner 只按 `snapshotVersion` 判定 → 即使服务端已有已发布快照，每次挂载/硬刷新先闪现「尚无已发布快照」+ 无谓「刷新来源」入口 300ms+RTT；`listLoadedOnce` 只门控了健康带；freshness 文案同屏第二叙事并存 | `ConnectionsPage.tsx:426, 462, 714-722, 2513-2528, 420, 2401`；`connectionProgress.ts:272-279`；`connectionsView.ts:622-628, 788-791` |

### 2.2 断点级（死胡同 / 下一步不可达）

| # | 断点 | 证据 |
|---|---|---|
| D1 | **401 会话失效死循环**：401 仅 `logout()` 清 token，不提示不跳转；错误 Alert「重新加载」重打同一必再 401 的接口；「刷新来源」走 WS 每消息重认证必败；token 清空后 WS 不再重连而按钮禁用文案仍承诺「正在重连」；全 console 无会话失效呈现与恢复指引 | `request.ts:71-74`；`ConnectionsPage.tsx:663-667, 2482-2511, 1155` |
| D2 | **WS 断连幻 RUNNING 锁死**：进度只在 WS 回调更新，断连期间事件无重放；重连后无 job 状态再同步 → 幻 RUNNING → `longJobActive` 恒真 → 刷新/批量验证/导出全部禁用，唯一恢复是刷新页面；断连期无常驻离线指示（`onStatusChange` 与「实时通道正在重连」banner 函数均无人调用） | `ConnectionsPage.tsx:864-872, 860-862, 900-903, 2412`；`infraSocket.ts:301`；`connectionWorkbenchGuidance.ts:61-67` |
| D3 | **WS 动作失败 toast 直出机器码**：startLongJob/cancelLongJob/runPreflight 三处 catch 原文透出 `error.message`；后端 `safeReason` 只透传机器码 → 用户必见 `PERMISSION_DENIED`/`SESSION_INVALID` 原文；同项目导出路径已有「机器码不倾倒主提示」纪律，此处自破 | `ConnectionsPage.tsx:1155, 1285, 1324`；`InfrastructureConnectionWebSocketHandler.java:311-319`；对照 `connectionExportWorkflow.ts:94-98` |
| D4 | **FAILED/CANCELLED 终态不重拉列表**：后端 VERIFY 逐条落库已生效，前端两终态分支仅 toast 不重拉 → 面板「已处理 x/y」与表格「尚未验证」并存，无同步入口 | `ConnectionsPage.tsx:707-711`；`InfrastructureConnectionCoordinator.java:319-322` |
| D5 | **`prd` 环境生产判定漏判**：抽屉生产红线 Tag 与 `isProdBlocked` 两处只判 `prod/production`，漏 `prd`；同文件环境列与探活入口用含 `prd` 的判定 → 同一环境同一页面两种命运，生产安全叙事缺失 | `ConnectionsPage.tsx:3205-3206, 2088-2089`；对照 `:1582, :3266`、`connectionCapabilities.ts:297-301` |
| D6 | **导出预检 SNAPSHOT_CHANGED 死循环**：预检携带冻结旧版本，响应新版本不被采纳；按 modal 文案「关闭后重新选择并预检」仍携带旧版本必再败 | `connectionExportWorkflow.ts:35-47, 79`；`ConnectionsPage.tsx:3456-3458, 1321, 582-611` |
| D7 | **空结果「切换前缀匹配」必败**：CONTAINS 已是最宽模式，空结果后切 PREFIX 结果集只会更小；仅 EXACT→PREFIX 有意义 | `ResourceLocatorPage.tsx:1270-1272` |
| D8 | **空目录档不说真实下一步**：`refreshSources` 为空时「待已登记来源完成刷新」的承诺永不到来；登记动作只能在宿主 yml 完成而全文未提；该 hint 仅 `hasConfigPermission` 可见，只读用户连引导都看不到 | `resourceLocatorView.ts:695-696, 1146-1148`；`ResourceLocatorPage.tsx:1159-1165` |
| D9 | **结构筛选两项必败**：选项值 `STRUCTURE_CONSISTENT`/`UNVERIFIED` 非后端枚举 → 绑定 400 → 无 errorCode → 走 L3 同一假空态；view 层 `STRUCTURE_FILTER_OPTIONS` 现成常量未被使用 | `ResourceLocatorPage.tsx:1130-1132`；`InfrastructureExceptionHandler.java:37-56`；`resourceLocatorView.ts:901-909` |
| D10 | **Hero 死示例词**：`EXAMPLE_KEYWORDS` 硬编码前宿主数据画像（trade_qu 等），空目录时必然展示、点击必搜空——新宿主 FTUE 第一个动作就是必然失败的动作 | `LocatorHero.tsx:11`；`ResourceLocatorPage.tsx:1013, 1258-1264, 623-630` |
| D11 | **表元数据错误位**：不消费 `tableMetadataErrorCode`（forbidden 也渲染重试=必再败）；重试 guard 用 `selectedVariantId` 而非 `effectiveVariantId` → 未手选变体时点击静默无效；`loadTableMetadata` 无 request-id 守卫（BACKLOG 7 确认） | `ResourceLocatorPage.tsx:886-905, 369-380` |

### 2.3 毛刺级（体验粗糙但不误导）

| # | 断点 | 证据 |
|---|---|---|
| M1 | 健康带真空源渲染绿色「来源 0/0」（loaded 门槛防首刷不防真空源） | `ConnectionHealthBand.tsx:29-30`；`ConnectionsPage.tsx:894` |
| M2 | 「已验证 X/Y」把失败结论计入分子（AUTH_FAILED/UNREACHABLE 等全计入） | `connectionsView.ts:314-317`；`ConnectionsPage.tsx:2435` |
| M3 | reveal/copy 失败吞后端清洗后原因；reveal 无 TTL 倒计时与手动隐藏 | `connectionSecretActions.ts:162-166, 201-204, 155-161`；`ConnectionsPage.tsx:2129-2131` |
| M4 | 探活弹窗不回显目标连接身份；英文超时原文（`timeout of 15000ms exceeded`）进错误位 | `ConnectionsPage.tsx:3328-3397, 1259-1265`；`apiError.ts:47-57` |
| M5 | 健康带刷新按钮禁用原因不可归因（hint 只有两种，不含「通道重连中/任务执行中」） | `ConnectionsPage.tsx:2412-2413`；`ConnectionHealthBand.tsx:51-52` |
| M6 | `loadOptions` 无参 catch 丢 `ApiError.domainCode`；`noticeTiers` 计算后零消费（BACKLOG 5 确认） | `ResourceLocatorPage.tsx:260-269, 526-532` |
| M7 | 首屏即遭 RATE_LIMITED（无关键词无筛选）时错误 Alert 无按钮、「重新查询」不渲染，无可点恢复路径 | `ResourceLocatorPage.tsx:1188-1197`；`resourceLocatorView.ts:875-886` |
| M8 | 目录状态列英文原值直出（`ACTIVE`）；`catalogStatusLabel` 死代码 | `ResourceLocatorPage.tsx:679, 734`；`resourceLocatorView.ts:231-233` |
| M9 | CANCELLED 终态 `reasonCode=JOB_CANCELLED` 落 `scanFailurePresentation` 兜底「扫描失败」，与「已取消」标题自相矛盾（BACKLOG 2 确认） | `ResourceLocatorPage.tsx:1488-1491`；`resourceLocatorView.ts:383-386` |
| M10 | QUEUED 态关刷新弹窗丢跟踪：RESET 后事件被丢弃，COMPLETED 自动刷新目录不再触发，任务后台跑完用户无从得知 | `ResourceLocatorPage.tsx:401-407`；`connectionProgress.ts:122-123` |
| M11 | 断连期进度 Modal 冻在 RUNNING 无「连接已断开」提示；取消按钮无断连 guard（等 15s 超时才报错） | `ResourceLocatorPage.tsx:250, 387-389, 425, 456-471`；`infraSocket.ts:249-253` |
| M12 | 抽屉「重新扫描关联来源」文案夸大（实际全局刷新；scoped API 已定义未接线）；spinner 绑定永不赋值的 `'refresh'` → 永不转 | `ResourceLocatorPage.tsx:755-763, 477, 501` |

### 2.4 工程锁（防回退）

| # | 项 | 说明 |
|---|---|---|
| G1 | B2 三处接线契约锁（BACKLOG 11） | `verifyStartSnapshotRef` 冻结、`snapshotVersionRef` 镜像、终态 `.then` 提示三处页面接线裸奔（纯函数 `snapshotRotationNotice` 已有测试） |
| G2 | 终态白名单补 PARTIAL + 契约锁 | `ConnectionsPage.tsx:678` 白名单缺 PARTIAL（当前不可达：REFRESH/VERIFY 不发 PARTIAL；后端未来引入即漏重拉） |

### 2.5 后端体验关联项（BACKLOG 存量）

| # | 项 | 现状证据 | 本轮处置 |
|---|---|---|---|
| B3 | 验证结果写回滞后：`updateVerification` 只在 L1 缓存版本匹配时持久化，publish 后视图最长滞后一个 TTL（300s） | `InfrastructureConnectionSnapshotStoreImpl.java:218-230`（直写 published 行）、`InfrastructureConnectionSnapshotCache.java` | **W4 修复**（§6.4） |
| B10② | 通配刷新单源 RuntimeException 中止剩余范围 → 任务级 FAILED（一个来源炸抹杀全部成功） | `InfrastructureResourceScanCoordinator.java#scanAndReconcile`、`InfrastructureResourceLocatorServiceImpl.java#refreshAllScopes` | **W4 修复**（§6.6） |
| B14 | `authenticateToken` 每 WS 消息 2 次 DB 查询 | `InfrastructureConnectionWebSocketHandler.java:78, 222` | **本轮不做**：建议窗口为「高并发宿主接入前」，当前单宿主 188 连接无感；BACKLOG 保留登记 |

## 3. 设计原则

继承章程全部原则（下一步可达性 / 文案诚实 / HTTP 首查+WS 协同 / 测试锁定 / 浏览器取证 / 滚动与主题规范），本轮新增两条：

1. **未知不猜**：任何「尚未加载 / 状态不可考」的窗口期一律显式呈现（加载态或「状态不可考」），禁止借空态/成功态兜底。首屏挂载窗口（L4）与 JOB_NOT_FOUND 超窗（§6.3）同受此约束。
2. **底层对齐**：凡前端呈现与后端事实存在两个口径（枚举名、环境判定、终态集合、错误码），一律以**后端事实为唯一真相源**收敛，view 层常量与后端枚举一一对应并进契约锁；禁止前端自创平行枚举。

## 4. 波次划分

| 波次 | 主题 | 内容 | 契约变化 |
|---|---|---|---|
| W1 | 信任清偿（谎言级全灭） | L1-L4 + D3/D4/D5 | 无（前端 + 异常 Advice 补码，见 §6.5） |
| W2 | 断点消除（下一步可达） | D1/D2/D6-D11 | **新增 WS 只读 action `JOB_STATUS`**（§6.3）；无 HTTP 新端点 |
| W3 | 毛刺清偿 + FTUE + 工程锁 | M1-M12 + G1/G2 | 无 |
| W4 | 底层数据路径加固 | B3（§6.4）+ B10②（§6.6） | 无 schema 变更 |

执行纪律：实现子代理 → 规格审查 → 质量审查 → 修复 → 复审（章程 §8）；每波末浏览器取证（章程 §5）。

## 5. 关键设计决策

### 决策 1：WS 断连恢复 = 新增只读 `JOB_STATUS` action（D2）

- **协议**：复用现有请求/响应信封，新增 action `JOB_STATUS`（只读，payload `{jobId}`）。权限取 `infra:connection:view` 或 `infra:resource-locator:view` 任一（与 `CANCEL_JOB` 同级的宽读口径；强约束由 `requireOwned` 的 owner 绑定承载——只能查到自己发起的 job）。
- **后端**：handler 分支调 `InfrastructureConnectionJobRegistry.requireOwned(jobId, userId)` 返回 `InfrastructureConnectionJobVO`（jobId/action/status/completed/total/reasonCode）。owner 绑定天然防越权查询他人 job。未找到返回 error code `JOB_NOT_FOUND`——WS 错误码闭集**显式扩展**此一枚（章程 §3 允许显式扩展，禁止自由文本）。
- **前端恢复链路**：`socketConnected` false→true 且本地 progress 非终态 → 发 `JOB_STATUS`：
  - 返回终态 → 走既有终态 effect（含重拉列表）；
  - 返回 RUNNING/QUEUED → 保持跟踪等后续事件（事件流恢复）；
  - `JOB_NOT_FOUND`（终态超 300s 保留窗或重启丢失）→ RESET + 重拉列表 + message.info「任务状态已不可考，列表已按最新数据刷新」——诚实声明不猜终态。
- **断连期呈现**：页面顶部常驻细条「实时推送已断开，操作不受影响，正在重连…」（ux-deepening W2 已设计未接线，本轮接线 `onStatusChange`）；进度 Modal 内同步「连接已断开，进度暂停更新」；取消/刷新类按钮断连时即时禁用并 Tooltip 归因（不再等 15s 超时）。
- **明确不做**：不做事件重放（registry 无事件历史，重建成本高；JOB_STATUS 快照已足够恢复一致性）。

### 决策 2：401 会话失效 = 显式会话态 + 失效位（D1）

- **auth store**（`console/src/store/auth.ts`）新增 `sessionExpired: boolean`；HTTP 401（`request.ts:71`）与 WS 握手 `POLICY_VIOLATION` 两条路径均置位。
- **页面级会话失效位**（两页共用）：常驻 Result/Alert——「门户会话已失效，数据接口与实时通道已暂停。请回到门户重新进入本控制台。」无任何重试类按钮（重试必败=死胡同），唯一动作=指引回门户。失效位期间停用列表重试、刷新来源等一切入口（按钮禁用 + Tooltip 归因）。
- **WS 状态文案三态化**：连接中「正在连接」/ 已连接（无提示）/ 会话失效「会话已失效」——删除永不兑现的「正在重连」承诺（token 清空后不再重连是现状行为，文案必须与其一致）。
- **不动**「console 无独立登录页」既定设计；不做自动跳转门户（console 可被独立直开，无门户 URL 可知）。

### 决策 3：Hero 去死示例 + 空目录引导分档（D10/D8）

- **删除 `EXAMPLE_KEYWORDS` 示例词区**（不替换为热点词端点——YAGNI；类型浏览 chip 已是 catalog-stats 数据驱动的真实入口）。
- 空目录引导按 `refreshSourcesEmpty` 分档：
  - `refreshSources` 为空 → 「尚未登记可扫描来源。来源登记在宿主应用配置中完成（`infrastructure.resource-catalog.aliyun-sources` / `nacos-sources` 等），请联系管理员完成登记后执行首次刷新。」——**对全部用户可见**（含只读），不再按权限隐藏引导；
  - 有来源未扫描 → 「已登记 N 个来源，尚未完成首次目录刷新」+「刷新来源」按钮（按权限渲染）；
  - stats 缺失（接口失败）→ 回退静态文案，不渲染计数。
- 连接中心侧同型修复（L4）：banner/空态/freshness 文案纳入 `listLoadedOnce` 门控，首响应前不渲染任何「无快照」叙事。

### 决策 4：假空态双防线（L3/D9）

- **前端兜底（防线）**：`loadResources`/`loadConnections` catch 一律 `error.domainCode ?? 'REQUEST_FAILED'` 驱动 `errorPresentation`——任何失败（含超时/断网/5xx/400）都有错误位 + 重试，空态仅在成功返回空数据时渲染。`errorPresentation` 增补 `REQUEST_FAILED` default 档（「请求未能完成（网络或服务异常），可重试」）。
- **后端治本（归因）**：`InfrastructureExceptionHandler` 增补 Spring MVC 绑定异常覆盖（`MethodArgumentTypeMismatchException` / `MissingServletRequestParameterException` / `BindException` / `HttpMessageNotReadableException`）→ 统一返回 `INVALID_REQUEST` errorCode + 安全文案。非法枚举值（D9 的 `STRUCTURE_CONSISTENT`）从此可归因。
- **D9 同步修复**：筛选选项值改用后端枚举（`CONSISTENT`/`UNFINGERPRINTED`），view 层 `STRUCTURE_FILTER_OPTIONS` 现成常量接线，筛选 chip 回显与 URL 序列化随枚举合法化自愈。

### 决策 5：表结构功能链路修复（L2/D11，「底层表结构」体验核心）

- **memo 修复**：`detailTabs` 依赖数组补全 5 个缺失状态；或拆出非 memo 的 `StructureTab` 子组件（实施时取改动面更小者，契约锁钉住「memo 依赖含 tableMetadata」）。
- **自动首载**：detail 到达且资源为 TABLE 且存在结构变体 → 自动 `selectVariant(resourceKey, variants[0])`（带 request-id 守卫，BACKLOG 7 同修）。
- **错误位**：接 `errorPresentation(tableMetadataErrorCode)` 分 kind——forbidden 类不渲染重试（给权限说明），其余渲染重试；重试 guard 改用 `effectiveVariantId`。
- **状态机完备**：加载中骨架 / 加载失败错误位（可归因可重试）/ 无变体空态（「该资源未采集到结构指纹」+「重新扫描来源」引导）/ 有数据（字段表 + 列筛选）四态显式分离。
- **结构状态列（L1）**：render 改用 `structureStatusPresentation`（后端枚举一一对应）：`CONSISTENT`→结构一致（success）、`STRUCTURE_DRIFT`→结构漂移（warning，保留点击直达结构 tab）、`UNFINGERPRINTED`→待重新扫描结构（default）、`NOT_APPLICABLE`→无需结构比对（default）。未知值兜底「未知状态 + 原始枚举」（章程 §2 新规）。

### 决策 6：WS 错误码文案映射（D3）

view 层新增 `wsActionErrorPresentation(code)` 映射表（复用 `connectionReasonText` 模式）：`PERMISSION_DENIED`→「当前账号无此操作权限，请联系管理员授权」、`SESSION_INVALID`→「会话已失效，请回门户重新进入」、`JOB_NOT_FOUND`→「任务不存在或已过期」、`JOB_CAPACITY_EXCEEDED`→「在途任务过多，请稍后重试」、`REQUEST_ID_REQUIRED`/`ACTION_REQUIRED`/`ACTION_UNSUPPORTED`/`INFRA_REQUEST_FAILED`→「操作未能完成，请重试；持续失败请联系管理员」。未收录码兜底「未知状态 + 原始码」。机器码不再直出 toast。

### 决策 7：验证写回路径闸门修复（B3，§6.4 细化）

publish 切换点同步失效/重建 L1 缓存视图，消除「验证结果最长滞后 300s」窗口；残余单行交错窗口维持 BACKLOG 3 的可接受声明。

### 决策 8：通配刷新 per-source 容错（B10②，§6.6 细化）

单源意外异常不再中止剩余来源：记该源 FAILED 继续执行，任务级终态 PARTIAL（复用既有 `SOURCE_PARTIAL`），与「部分失败不抹杀成功」的终态语义一致。

### 决策 9：其余断点修复契约（D4-D7 + M1-M12，逐条一句话）

| 断点 | 修复契约 |
|---|---|
| D4 | 终态 effect 的 FAILED/CANCELLED 分支同样调 `loadConnections`（已落库结论立即可见），toast 文案保留；G2 同步把 PARTIAL 纳入白名单 |
| D5 | 抽屉生产红线 Tag 与 `isProdBlocked` 两处统一改用 `isProductionEnvironment` helper（含 `prd`）；契约锁钉住「抽屉生产判定必经该 helper」 |
| D6 | 预检响应携带新 snapshotVersion 时页面采纳（同步 `snapshotVersionRef`）；SNAPSHOT_CHANGED 时自动 `loadConnections` 拉新快照后重跑预检一次，文案改「目录快照已更新，已按最新快照重新预检」；重跑仍败才显错误位 |
| D7 | 「切换为前缀匹配」按钮渲染条件改 `query.matchMode === 'EXACT'`；CONTAINS 空结果不再给必败动作 |
| M1 | 健康带 `sourceTotal === 0` 时渲染 default 色 + 「未配置来源」，不渲染绿色 0/0 |
| M2 | 健康带/面板口径改「可达 X · 失败 Y · 待验证 Z」三分，措辞不再用「已验证」笼统计数 |
| M3 | reveal/copy 失败透出后端清洗后 safeMessage；revealed 行加 TTL 倒计时与「立即隐藏」按钮（到期自动丢弃逻辑不动） |
| M4 | 探活弹窗标题回显目标连接 displayName/端点；超时/网络错误映射中文文案（「探活请求超时，可重试」） |
| M5 | 健康带刷新按钮 hint 按状态合成：通道重连中 / 任务执行中 / 快照已过期 / 正常四档 |
| M6 | `loadOptions` catch 记录 `ApiError.domainCode` 并按 forbidden/其他分文案；`noticeTiers` 死代码删除（或接线——实施时取其语义已覆盖者删除，契约锁防复活） |
| M7 | 列表错误 Alert 统一带「重试」（重发 `loadResources(query)`），不再仅限 not-ready kind |
| M8 | 目录状态列与详情接入 `catalogStatusLabel`（`ACTIVE`→「在目录中」等中文化）；死代码激活或删除 |
| M9 | `scanFailurePresentation` 收录 `JOB_CANCELLED` →「已取消」标签（与标题一致）；渲染前过滤兜底分支不再把 CANCELLED 说成失败 |
| M10 | QUEUED 态关弹窗二次确认（「关闭不等于取消，任务将在后台继续」）或保持跟踪不 RESET——实施取前者（与 RUNNING 关闭语义一致） |
| M11 | 进度 Modal 接 `socketConnected`：断连显示「连接已断开，进度暂停更新」；取消按钮断连即时禁用 + Tooltip 归因 |
| M12 | 抽屉刷新按钮文案改「刷新来源（全局）」；spinner 改绑 `refreshStarting`；scoped API 维持未接线（§9 YAGNI） |

### 决策 10：范围纪律（不动清单）

BACKLOG 4（PARTIAL 不自动刷新目录）、10①③、13（审计 action 退化）维持既定决策；8 条安全红线不动；不新增 WS 写 action、不改信封协议、不新增 HTTP 端点、**零 DDL**；console 会话去耦（BACKLOG A）不在本轮（第二宿主接入前窗口）。

## 6. 底层数据架构设计

### 6.1 表底座现状与「零 DDL」声明

`infra-schema/V2__infrastructure_core_tables.sql` 共 8 张表（幂等 `CREATE TABLE IF NOT EXISTS`）：

| 表 | 职责 |
|---|---|
| `infra_connection_snapshot` | 快照代际（BUILDING→PUBLISHED→SUPERSEDED） |
| `infra_connection_snapshot_record` | 快照内连接记录（含验证写回字段） |
| `infra_connection_source_state` | 来源状态（最近成功/失败、stale 判定） |
| `infra_connection_permission_proof` | 权限证明（PROVEN_OBSERVE_ONLY 等，TTL 24h） |
| `infra_connection_verification_audit` | 验证审计（90 天保留调度） |
| `infra_resource_catalog` | 资源目录（uk(origin, resource_key)、active 软删 + consecutive_missing 驱逐） |
| `infra_resource_scan_state` | 目录扫描状态 |
| `infra_resource_structure_snapshot` | 结构指纹版本（每 resource 保留最新两版，支撑 drift diff） |

本轮全部修复**不动表结构、不动索引、不动迁移脚本**——L1-L4/D1-D11 全部是前端装配层与异常分层缺陷，B3/B10② 是写回路径与容错语义缺陷，schema 无缺陷。ux-deepening §8.4 的表底座加固（快照保留策略、列注释）已在历史轮次落地。

### 6.2 表结构功能数据链路

链路：`GET /api/infrastructure/resource-locator/{resourceKey}/table-metadata?variantId=` → 目录 + `infra_resource_structure_snapshot` 查询。**链路本身无缺陷，断裂全部在前端装配层**（memo 冻结 + 无首载 + 错误位失能，决策 5）。后端查询路径不改、不新增索引；契约测试钉住「detail 到达自动首载」与「memo 依赖含元数据状态」两个装配事实。

### 6.3 JOB_STATUS 的注册表模型

`InfrastructureConnectionJobRegistry`：进程内 `ConcurrentHashMap<String, JobState>`，`create/cancel/progress/complete/fail/cancelled/partial` 全生命周期经 `requireOwned` 做 owner 校验；终态保留 `jobs.retention-seconds`（默认 300s，合法区间 30-3600）后 prune；上限 `jobs.max-jobs`（默认 200）。

JOB_STATUS 直接复用 `requireOwned`（零新模型、零新表）。**架构声明**：registry 是进程内易失模型——重启即丢、多实例各自为政。JOB_STATUS 的 `JOB_NOT_FOUND` 语义因此天然包含「任务曾存在但已不可考」，前端按决策 1 的「不猜终态」分支处理。多实例部署下进度推送本就依赖单实例 WS 黏连（现状既有约束），本轮不引入分布式 job 状态（YAGNI）。

### 6.4 验证写回路径（B3）

现状：`InfrastructureConnectionSnapshotStoreImpl.updateVerification` 直写当前 published 行（DB 是 LIVE 写回权威落点）；`InfrastructureConnectionSnapshotCache`（L1）publish 后视图按 TTL（`cache-seconds=300`）惰性刷新 → publish 切换后验证结果最长滞后 300s 才在列表可见。

设计：publish 完成点主动失效/重建 L1 中该快照代际的视图条目（不等 TTL）；`updateVerification` 写 DB 后同步更新 L1 当前视图对应记录（版本匹配时），版本不匹配时退化为仅写 DB + 失效 L1（下次读取重建）。实现细节在 plan 阶段以 `InfrastructureConnectionSnapshotCache` 现状为准落地；测试锁定「publish 后立即可读新视图」「验证写回后视图不滞后」。

### 6.5 异常归因分层

现状：`InfrastructureExceptionHandler`（`@RestControllerAdvice`）仅覆盖 `InfrastructureCatalogException` / `BizException` / `AccessDeniedException` 三类 → Spring MVC 层绑定异常（类型不匹配/缺参/消息不可读）落到容器默认 400，无 `data.errorCode` → 前端无码可归因（L3 影响面之一）。

设计：Advice 增补 `MethodArgumentTypeMismatchException`、`MissingServletRequestParameterException`、`BindException`、`HttpMessageNotReadableException` 四个 `@ExceptionHandler` → 统一 `{code:400, data:{errorCode:'INVALID_REQUEST'}}` + 安全 message（不回显非法值原文）。错误码闭集不动，`INVALID_REQUEST` 为既有码复用（实现时核实 starter 既有错误码集，若已有等效码则复用，不新造）。

### 6.6 通配刷新容错语义（B10②）

现状：`refreshAllScopes` 逐范围执行，单范围 `scanAndReconcile` 抛 RuntimeException → 任务级 FAILED，已成功范围的结果虽已落库但任务叙事是「失败」。

设计：`refreshAllScopes` 捕获单范围 RuntimeException → 记该范围 FAILED（reasonCode 保留）继续剩余范围 → 全部跑完后：有失败范围则任务级 PARTIAL（复用既有默认 reasonCode `SOURCE_PARTIAL`，`InfrastructureConnectionCoordinator.java:409-410` 已是该值，不新造码）、全失败 FAILED、全成功 COMPLETED。与单范围语义对齐（单源失败=该源 FAILED）。前端 `connectionJobOutcome` 的 PARTIAL 分支文案（「失败来源保留最近成功数据，可重试」）已能承载，无需改文案。

## 7. 测试与验收

### 7.1 自动化

- **console**：基线 430 只增不减；全部新断言元验证（临时回退确认变红）；G1/G2 契约锁落地；L1/L2/D9 等「后端枚举对齐」断言绑定 helper 名（章程 §4）。`tsc -b` 0 错误；`npm run build` 通过。
- **后端**：基线 2315 只增不减；JOB_STATUS action（handler 分支 + 权限 + JOB_NOT_FOUND）、异常 Advice 四 handler、B3 缓存失效、B10② 容错语义（单源炸 → PARTIAL + 剩余范围完成）全部 TDD。
- **双锁防回退**：修复旧形态处 `assert.doesNotMatch` 钉死（如 `UNVERIFIED` 不再出现在结构列与筛选项、`EXAMPLE_KEYWORDS` 不再被引用）。

### 7.2 浏览器取证（冒烟环境 7788/5173，章程 §5 全规格）

- 每波末 Browser subagent 取证（帧序列/a11y/network 至少两类）；
- 必含至少一次真实长任务全生命周期（QUEUED→RUNNING→终态→重试）；
- 本轮专项：**WS 断连恢复**（断网模拟 → 常驻条出现 → 恢复 → JOB_STATUS 复位链路）、**首屏硬刷新**（无「尚无快照」闪现）、**表结构 tab**（单变体资源自动加载出字段表）、**401 会话失效位**（清 localStorage token 后操作）。
- 验收硬指标：`window.scrollY === 0` 不回退；终态四态文案逐项核对；无机器码 toast。

### 7.3 提交纪律

小步提交、消息说清「为什么」；BACKLOG 变动随手更新（1/2/5/7/11/3/10② 清偿后勾销，14 保留登记）。

## 8. 安全红线遵守清单

| 红线 | 本轮落实 |
|---|---|
| prod 仅 INSTANCE 元数据 / 不下发坐标 | 不新增任何下发字段；JOB_STATUS 只回 job 元数据（无连接坐标） |
| 数据面仅 dev/qa/uat / live-search 对 prod 拒绝 | 不动 |
| connectionId 哈希 + no-store | JOB_STATUS 走 WS 既有通道，无 HTTP 新端点，no-store 面不扩大 |
| 秘密生命周期（char[] 清零、不持久化） | reveal/copy 改动仅文案与 TTL 呈现，不动秘密处理链路 |
| fail-closed 不伪造数据 | 假空态双防线（决策 4）即此原则的系统化 |
| 权限判定 | JOB_STATUS 复用既有 action 权限映射；`requireOwned` owner 绑定防越权 |

## 9. 明确不做（YAGNI）

- 不做事件重放 / 分布式 job 状态（registry 进程内模型已够，见 §6.3）
- 不做 Hero 热点词端点（决策 3）
- 不做 console 会话去耦 / 主题变量中立化（BACKLOG A，第二宿主接入前窗口）
- 不做 B14 认证缓存化（高并发宿主接入前窗口）
- 不做审计 action SPI（BACKLOG 13，既定决策）
- 不做 scoped 资源刷新接线（M12 只修文案与 spinner， scoped API 维持未接线现状）
- 不动 8 张表 schema / 索引 / 迁移脚本（§6.1 零 DDL）
- 不碰 `es-rebuild-spring-boot-starter/**`

## 10. 风险与权衡

| 风险 | 评估 | 应对 |
|---|---|---|
| WS 协议扩展（JOB_STATUS）破坏既有客户端 | 低：新增 action 对旧前端透明（不订阅不接收）；错误码闭集显式扩展一枚 | 契约测试钉住信封与错误码 |
| 断连恢复自动重拉列表打断用户正在浏览的筛选 | 低：重拉沿用当前 query（既有 loadConnections(query) 模式） | 浏览器取证覆盖该场景 |
| 表结构 memo 修复引发渲染抖动 | 低：依赖补全是收敛非发散 | 组件级测试 + 取证 |
| B3 缓存失效引入并发回源尖峰 | 低：失效按快照代际粒度，非全量 | 后端测试覆盖 publish 并发 |
| B10② 容错语义变更影响既有审计口径 | 中：任务级终态从 FAILED 变 PARTIAL 的场景审计行变化 | 审计测试同步更新；BACKLOG 勾销时注明语义变更 |
| 走查断点修复面大（27 条）波及契约测试大量更新 | 预期内（历史四轮同款） | 同步改 token，不放宽断言强度（章程 §4） |

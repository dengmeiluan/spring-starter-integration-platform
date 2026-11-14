# 基础设施 UX 打磨（第四轮）设计文档

> 承接三波次深化（Task 0-17 已完成）后的验收改进项：2 项 P2 体验断点 + 代码级体验走查识别的 11 项候选，合计 13 项。

**目标**：消除信任级缺陷（验证结论说谎、流程闭环断点、死胡同状态），统一术语与反馈标准，兑现键盘流承诺。

**最高设计原则**（沿用三波次约定）：任何界面状态不允许是死胡同；用户的下一步动作始终可达。

**技术栈**：前端 React 19 + TS + antd 6（`frontend/src/pages/infrastructure/`），后端 Spring Boot（仅 B2 涉及）。

---

## A 组：信任与闭环（P1）

### A1 实时确认分档呈现（杜绝假成功）

**现状**：`ResourceLocatorPage.tsx` L450-457 调用 `verifyInfrastructureResource` 后丢弃返回的 `InfrastructureResourceVerifyVO`（含 `successCount/failedCount/timeoutCount`，`infrastructure.ts` L548-556），一律弹绿色「实时确认已完成」。8 个位置全部失败用户也看到成功。

**行为契约**（按返回计数分档）：
- `failedCount=0 && timeoutCount=0 && successCount>0` → success：「只读验证通过，N 个位置全部可达」
- `successCount>0 && (failedCount+timeoutCount)>0` → warning：「部分位置不可达：x 可达 · y 失败 · z 超时。可在连接中心定位失败位置」
- `successCount=0 && (failedCount+timeoutCount)>0` → error：「全部位置不可达（y 失败 · z 超时），建议到连接中心排查」
- `errorCode` 非空或请求异常 → error：映射错误码文案（复用既有 `connectionReasonText` 约定）
- `successCount=failedCount=timeoutCount=0` → info：「该资源没有可验证的位置」

**范围限定**：`InfrastructureResourceVerifyVO` 无逐位置明细，本轮不做位置列表标注；warning/error 文案提供「查找连接」作为下一步（抽屉内已有该按钮，不做新跳转）。

**实现**：`resourceLocatorView.ts` 新增纯函数 `resourceVerifyOutcome(vo)` 返回 `{ tone, text }`；页面改为消费该函数。

### A2 扫描完成后自动刷新目录

**现状**：`ResourceLocatorPage.tsx` 的 `handledRefreshJobRef`（L246）在 L414 赋值后无消费；全文件无 `progress.status === 'COMPLETED'` 终态处理（连接中心 L661-685 有对应物）；完成态 Modal footer（L1314）只有「关闭」。用户扫完来源关弹窗后列表与「目录更新时间」仍是旧的。

**行为契约**：
- 刷新 job 进入 `COMPLETED` 终态 → 自动 `loadResources(query)` + `loadOptions()`（恢复目录与筛选选项），无需用户操作
- 完成态 Modal footer 增加主按钮「查看更新后的目录」（点击=关闭 Modal，列表已是新数据）
- `FAILED/CANCELLED` 终态不自动刷新（维持现状错误提示）

**实现**：照搬连接中心 L661-685 终态 effect 模式（`handledTerminalJobRef` 防重入）。

### A3 options 加载失败独立错误位与重试

**现状**：`ResourceLocatorPage.tsx` L249-257 `loadOptions` catch 借用 `setListErrorCode`；L303-305 仅挂载时调一次；错误 Alert 的 action 不含 options 重试，「重新查询」按钮只走 `loadResources`。options 失败时筛选选项为空且页面无任何恢复入口（只能 F5）。

**行为契约**：
- options 失败 → 独立 `optionsLoadFailed` 状态 + 筛选区错误 Alert（带「重试」按钮调用 `loadOptions`）
- options 失败不再污染 `listErrorCode`；列表错误与 options 错误可同时独立呈现、独立重试
- 重试成功后错误位消失、选项恢复

---

## B 组：验证状态连续性（P2，用户已定方案）

### B1 返回资源时保留搜索状态

**现状**：连接中心来源条「返回资源」的 `from.path` 只存裸路径（如 `/infrastructure/resource-locator`），返回后关键词/筛选丢失。资源定位页挂载时已支持从 URL query 恢复（`ResourceLocatorPage.tsx` L185 既有能力）。

**行为契约**：
- 资源定位 → 连接中心跳转时，`from.path` 携带完整序列化查询：`/infrastructure/resource-locator?q=mysql&env=...&product=...&type=...`（复用既有 `serializeResourceQueryForNav`，`crossModuleNav.ts` L267）
- 「返回资源」导航回该完整路径 → 资源定位页挂载恢复关键词与全部筛选并自动查询
- 无查询上下文时 `from.path` 保持裸路径（不制造空 query 参数）

**实现**：`buildResourceToConnectionUrl` 调用点（资源定位页）传入当前 `query` 拼进 `from.path`；`crossModuleNav.ts` 补 roundtrip 测试。

### B2 快照轮换继承验证状态（混合方案：抑制 + 继承 + 提示）

**机制**（已代码核实）：
- 前端无轮询；快照由扫描 job 完成时 `publish`（`InfrastructureConnectionSnapshotStoreImpl`，窄事务 supersede 旧 published）
- 验证写回 `updateVerification` → `mapper.updatePublishedRecordVerification`（L223）写**当前 published** 行——方向正确
- 竞态窗口：VERIFY 逐连接写回进行中 ∩ publish 切换点 → 切换前写入旧行的结果被新快照覆盖丢失（新行验证状态来自扫描时刻 cache，`stagedRecords` L246-253）

**行为契约**：
1. **后端继承**：publish 事务内，新 staged 行的验证状态字段（`connectivity_status/reason_code/last_verified_at/latency_ms/verification_origin/verification_reusable_until`）以切换前 published 行同 `connectionId` 的 DB 值为准（DB 是 LIVE 写回的权威落点）。新连接（旧快照无此行）保持扫描默认（待验证）。
2. **前端抑制**：VERIFY 任务进行中（progress.action==='VERIFY' 且非终态）不做任何被动的列表替换——现状已天然满足（无轮询），本项以契约测试锁定：验证进度展示只由 WS 事件驱动，不被 records 替换干扰。
3. **完成后提示**：VERIFY 完成触发 `loadConnections`（既有 L677）后，若响应 `snapshotVersion` 与任务开始时记录的值不同 → message.info「目录快照已更新，验证结果已并入最新目录」。
4. **残余窗口声明**：写回发生在继承读取之后的极小窗口（单行 UPDATE vs 事务内读取交错）不追求绝对消除；该窗口内丢失的结果随下一次验证/刷新恢复，可接受。

**测试**：后端 TDD——publish 时旧 published 行已验证 → 新行保留验证状态；旧行未验证 → 新行待验证。前端——snapshotVersion 变化提示的纯函数/组件测试。

---

## C 组：异步动作可见性（P2）

### C1 Key 探活失败在弹窗内呈现错误位

**现状**：`ConnectionsPage.tsx` L1210-1214 catch 仅 `messageApi.error`（一闪而过），`probeResult` 保持 null，结果区（L3310-3322）只在有结果时渲染——失败后弹窗看起来与未操作一样，用户会重复点击。

**行为契约**：探活失败 → 弹窗内常驻错误 Alert（含原因文案 + 「重试」按钮），与结果区同位互斥；保留 message 作为补充；发起新一次探活时清除旧错误。

### C2 资源详情/表元信息失败提供重试

**现状**：`ResourceLocatorPage.tsx` L1292-1294 详情失败仅 `<Alert title={detailError.message} />` 无 action；L832-834 表元信息失败仅「请稍后重试」文案。单变体时 Select 同值 onChange 不触发（L813-824），无法靠重选重试。连接中心验证记录失败有「重试」（L2274-2281），两页标准不一。

**行为契约**：两处失败 Alert 均带「重试」按钮，分别调 `loadDetail` / `loadTableMetadata`；重试中按钮 loading。

---

## D 组：键盘与聚焦（P2/P3）

### D1 「按 / 聚焦」快捷键兑现

**现状**：`resourceLocatorView.ts` L677/684/686 三处 placeholder 承诺「按 / 聚焦」，全仓库无实现——空头支票。

**行为契约**：
- 资源定位页 + 连接中心页：页面级 keydown 监听，按 `/` 且当前焦点不在任何输入控件（input/textarea/select/contenteditable）时 → `preventDefault` + 聚焦页面主搜索框
- 两页 placeholder 文案统一含「按 / 聚焦」（连接中心 placeholder 补上该提示）
- 页面卸载移除监听

### D2 搜索框挂载自动聚焦

**现状**：两个搜索优先页面的 `Input.Search` 均无 `autoFocus`（ConnectionsPage L2651-2658、ResourceLocatorPage L1003-1010），挂载后焦点在 body。

**行为契约**：
- 挂载时无 URL 预填关键词 → 自动聚焦搜索框
- 有 URL 预填关键词（跨页跳转/返回场景）→ 聚焦并选中全文（便于直接输入改词）
- 与 D1 共用 `focusSearchInput(selectAll)` helper；drawer 打开期间不抢占焦点

---

## E 组：一致性与文案（P2/P3）

### E1 术语统一：「来源」「只读验证」

**现状**：同一概念多词并存——`resourceLocatorView.ts` L694「资源源」/L798「资源源」vs 资源定位按钮「重新扫描来源」（L1085）vs 连接中心「刷新来源」；「实时确认」（资源定位 L699）vs「只读验证/立即验证/验证此连接」（连接中心 L3181/3262）。跨页闭环中心智模型断裂。

**术语表**（全局唯一）：
- 「来源」：替代「资源源」；扫描动作按钮统一为「刷新来源」（资源定位 L1085 改名）
- 「只读验证」：替代「实时确认」「立即验证」「验证此连接」（按钮/提示/结果文案统一；验证面板标题等既有「验证」二字语境不变）

**实现**：view helper 层集中术语常量；全局替换后契约测试绑定术语（防再次漂移）。

### E2 列表失败时空态让位错误位

**现状**：`ConnectionsPage.tsx` L3063-3094 `listLoadFailed` 时仍渲染 `connectionEmptyState`，其文案「尚未生成连接快照…」（`connectionsView.ts` L613-618）与同屏「连接数据未加载」错误 Alert（L2428-2457）自相矛盾。

**行为契约**：`connectionEmptyState` 接收 `listLoadFailed` 参数；加载失败时列表区只呈现错误位（含既有「重试」），不渲染空态文案。

### E3 空结果启用 emptyResultGuidance

**现状**：`ResourceLocatorPage.tsx` L1180-1188 硬编码一句「目录只收录已收录来源的结果；」+ L1206 表格 locale「未找到资源」双文案并存；`resourceLocatorView.ts` L689-703 的 `emptyResultGuidance`（能按目录构成解释「为什么搜不到」）全仓库无调用——死代码。

**行为契约**：
- 空结果区统一使用 `emptyResultGuidance(breakdown, hasKeyword)` 输出（目录为空 / 只收录实例级 / 通用无匹配三档既有逻辑）
- 删除 L1206 表格 locale 重复文案，空态只在一处呈现
- 保留既有两个引导按钮（刷新来源 / 清除筛选）

---

## F 组：首屏质感（P3）

### F1 健康带加载门槛

**现状**：`ConnectionHealthBand.tsx` L25-27 `sourceOk === sourceTotal` 即 success，首屏响应前 0===0 成立 → 绿色「来源 0/0」「验证 0/0」闪烁几百毫秒。

**行为契约**：健康带加 `loaded` 入参；未加载时计数位渲染 `-`（不渲染成功色）；首次响应到达后正常呈现。

---

## 测试策略

- **前端 TDD**：所有新 view helper 纯函数（`resourceVerifyOutcome`、术语常量、`connectionEmptyState` 分支、`emptyResultGuidance` 接线、快照提示判断）先测后码；组件级行为（聚焦、错误位、重试）用既有 node:test + React 测试约定
- **后端 TDD**：publish 继承验证状态（mapper XML + service 测试，复用三波次 snapshot 测试基建）
- **回归基线**：前端 412 pass 起步、`tsc -b` 0 错误；后端 2302 pass 起步
- **浏览器验收**：VERIFY 跨快照保留、扫描完成自动刷新、假成功分档、斜杠聚焦、术语一致性走查

## 明确范围外

- 位置级验证明细标注（`InfrastructureResourceVerifyVO` 无逐位置数据，需后端扩展，下轮评估）
- 验证执行中用户主动改筛选的列表替换（主动动作正常响应，现有行为可接受）
- 走查已确认无短板的维度：加载态骨架、批量操作、防误触确认、行键盘导航、窄视口降级

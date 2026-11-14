# BACKLOG.md — 基础设施模块遗留清单

> 来源：quotehub 侧 2026-08-08 ux-polish 波次收尾时逐字记录的「遗留事项（按优先级）」
> （quotehub 仓 `.workbuddy/memory/2026-08-08.md`，位于 quotehub 仓
> `codex/infrastructure-ux-deepening` 分支（未合并 master））。代码迁入本 starter 后，事项随之转移。
> 每条含：原始描述（保留 quotehub 侧任务编号上下文）+ 建议处理窗口 + **迁移语境**
> （该事项在 starter 内的代码落点）。
>
> 处理任一前，先读 [PRODUCTIZATION.md](PRODUCTIZATION.md) 的规约。

## 功能 / UX 遗留（15 条）

### 1. P2 搜索 XHR 15s 超时后显示空态引导而非错误提示（假空态，中危）

> ✅ 已清偿（2026-08-10 第五轮体验拉满）：L3 治本——后端 Advice 补 Spring MVC 绑定异常（plan Task 1）+ 前端 `ApiError` 无 domainCode 兜底 `REQUEST_FAILED` 错误位（plan Task 2），失败不再借空态兜底。

- **原始描述**：搜索请求超时走空结果分支，应区分错误态。修复方向：`loadResources`
  catch 区分超时 / 错误码，错误态复用 E2 错误位。（验收附带发现）
- **建议窗口**：下轮 UX 打磨，优先级最高（假空态违反「文案诚实」章程第 2 条）。
- **迁移语境**：该事项现位于 starter 的
  `console/src/pages/ResourceLocatorPage.tsx`（`loadResources`）。

### 2. P3 CANCELLED 终态 reasonCode 标签误显「扫描失败」

> ✅ 已清偿（2026-08-10 第五轮）：`SCAN_FAILURE_LABELS` 新增 `JOB_CANCELLED`「已取消」档（plan Task 22）。

- **原始描述**：`JOB_CANCELLED` 命中 `scanFailurePresentation` 通用兜底；标题已诚实
  （「来源刷新已取消」），标签措辞不精确，可为 `JOB_CANCELLED` 单独映射「已取消」。
- **建议窗口**：下轮文案类打磨顺手项。
- **迁移语境**：该事项现位于 starter 的
  `console/src/pages/resourceLocatorView.ts`（`scanFailurePresentation`）。

### 3. P3 缓存闸门窗口（ux-polish Task 6）

> ✅ 已清偿（2026-08-10 第五轮）：B3——验证结论持久化不再以 L1 命中为前提，L1 put 新代际即驱逐旧代际视图（plan Task 25）；单行交错残余窗口的可接受声明维持。

- **原始描述**：分钟级缓存闸门窗口（`updateVerification` 只在 L1 版本匹配时持久化）；
  L1 缓存 publish 后视图最长滞后一个 TTL（300s）。
- **建议窗口**：出现「验证结果长时间不显现」类反馈时，或下一轮连接中心后端打磨。
- **迁移语境**：该事项现位于 starter 的
  `core/InfrastructureConnectionSnapshotStoreImpl.java`（`updateVerification`）与
  `core/InfrastructureConnectionSnapshotCache.java`。

### 4. P3 PARTIAL 终态不自动刷新目录（ux-polish Task 3，既定决策）

- **原始描述**：PARTIAL 终态不自动刷新目录（既定决策；若要改需重新评估）；
  catalogStats Hero 数字不在自动刷新范围。
- **建议窗口**：**不主动处理**；仅当产品决策变化时重新评估。
- **迁移语境**：该事项现位于 starter 的
  `console/src/pages/ResourceLocatorPage.tsx`（COMPLETED-only 自动刷新分支与 Hero 区）。

### 5. P3 options 失败信息丢失（ux-polish Task 4）

> ✅ 已清偿（2026-08-10 第五轮）：`loadOptions` catch 记 `domainCode` 分档呈现 + `noticeTiers` 死代码三处删除（plan Task 21）。

- **原始描述**：`loadOptions` catch 丢 `ApiError.domainCode`；`noticeTiers` 死代码。
- **建议窗口**：下轮 UX 打磨顺手项。
- **迁移语境**：该事项现位于 starter 的
  `console/src/pages/ResourceLocatorPage.tsx`（`loadOptions` / `noticeTiers`）。

### 6. P3 探活弹窗在途请求竞态（ux-polish Task 7，既有）

> ✅ 已清偿（2026-08-13 打磨波次）：`probeRequestRef` 世代守卫——open/close 弹窗即作废在途请求，
> run 内结果/错误/loading 三落点均校验 requestId，迟到响应不再落入新弹窗；open/close 同步清残留
> probeLoading（不再卡新弹窗按钮）。契约锁：`connectionsPageContract.test.ts`「#6 probe modal discards
> stale in-flight responses after close/reopen」。

- **原始描述**：探活进行中关再开弹窗的在途请求竞态（既有）。
- **建议窗口**：低频场景；随连接中心下一轮打磨。
- **迁移语境**：该事项现位于 starter 的
  `console/src/pages/ConnectionsPage.tsx`（探活弹窗链路）。

### 7. P3 表元数据请求守卫缺口（ux-polish Task 8）

> ✅ 已清偿（2026-08-10 第五轮）：D11——`loadTableMetadata` request-id 守卫 + 错误位消费 `tableMetadataErrorCode`（forbidden 不渲染重试）+ 重试 guard 修正（plan Task 4）。

- **原始描述**：`loadTableMetadata` 无 request-id 守卫；forbidden 也渲染重试。
- **建议窗口**：随资源定位页下一轮打磨。
- **迁移语境**：该事项现位于 starter 的
  `console/src/pages/ResourceLocatorPage.tsx`（`loadTableMetadata`）。

### 8. P3 `@rc-component/select` element.ref React 19 dev 弃用警告（ux-polish Task 9）

- **原始描述**：antd 上游组件在 React 19 dev 下的弃用警告（既有），非本仓代码。
- **建议窗口**：随 antd 依赖升级窗口跟进上游修复。
- **迁移语境**：该事项现位于 starter 的 `console/package.json`
  （`antd: ^6.4.5` 依赖链上的上游包）。

### 9. P3 快照槽位未纳入 loaded 门槛（ux-polish Task 12）

> ✅ 已清偿（2026-08-13 打磨波次）：`ConnectionHealthBand` 快照槽位纳入 loaded 门槛——首次响应到达前
> 渲染「快照 -」占位（与「来源 -/-」「验证 -/-」同族），不再闪现「尚未生成快照」过早断言。契约锁：
> `connectionsPageContract.test.ts`「#9 health band snapshot slot honors the loaded gate」。

- **原始描述**：快照槽位未纳入 loaded 门槛（「尚未生成快照」过早断言）。
- **建议窗口**：随连接中心下一轮打磨。
- **迁移语境**：该事项现位于 starter 的
  `console/src/pages/ConnectionsPage.tsx`（快照 loaded 判定）。

### 10. P3 通配刷新三记录项（ux-polish Task 14）

> 🔶 ②已清偿（2026-08-10 第五轮）：阶段二 `scanAndReconcile` 单源 RuntimeException 记该源 FAILED 继续（plan Task 26）；①③ 维持既定决策（不主动处理 / 不做大重构）。

- **原始描述**：① 阶段一取消时合成失败事件未发出（仅 CANCELLED 终态、无用户可见谎言）；
  ② 阶段二 `scanAndReconcile` RuntimeException 传播语义与单范围一致（单源意外异常中止
  剩余范围 → 任务级 FAILED，评估是否改 per-source 容错）；③ 通配 / 单范围约 60 行重复
  （不做大重构惯例）。
- **建议窗口**：①③ 不主动处理；② 随目录扫描下一轮评估容错语义。
- **迁移语境**：该事项现位于 starter 的
  `catalog/InfrastructureResourceLocatorServiceImpl.java`（`refreshAllScopes`）与
  `catalog/InfrastructureResourceScanCoordinator.java`（`scanAndReconcile`）。

### 11. P3 B2 测试锁定缺口（ux-polish 终审发现）

> ✅ 已清偿（2026-08-10 第五轮）：G1——B2 三处页面接线契约锁落地（plan Task 24）。

- **原始描述**：spec B2 承诺的「前端抑制快照轮换刷新列表」契约测试未落地；
  `verifyStartSnapshotRef` 冻结、`snapshotVersionRef` 镜像、终态 `.then` 提示三处页面
  接线无契约锁（纯函数 `snapshotRotationNotice` 有测试，后端 49 个快照测试兜底功能）。
  建议下轮补锁。
- **建议窗口**：**最近一轮测试加固**（防回退假绿，章程第 4 条）。
- **迁移语境**：该事项现位于 starter 的
  `console/src/pages/ConnectionsPage.tsx`（三处接线）与 `console/tests/`（待补锁）。

### 12. 经验沉淀（两条）

- **原始描述**：① 修复子代理超范围自加改动时，主代理须亲自 `git show` 核实全部 diff
  再认可（Task 11 修复的 G/H 改动经核实符合最高原则予以保留）；② 断言类修复必须
  元验证（临时回退确认测试变红），本轮多处契约测试靠此防假命中。
- **建议窗口**：无——已落实为规约。
- **迁移语境**：无代码落点；已并入本 starter
  [PRODUCTIZATION.md](PRODUCTIZATION.md) 第 4 章（元验证）与第 8 章（亲核 diff）。

### 13. P3 starter controller 审计 action 退化为方法推导名（迁移既定决策）

- **原始描述**：迁入 starter 的 controller 不再携带 quotehub 的 `@AuditLog` 注解；
  宿主 AuditLogAspect 对 starter 端点的兜底审计行中，action 由 HTTP 方法映射推导
  （GET→查询 / POST→新增 / PUT→修改 / DELETE→删除），而非迁移前的精确中文文案。
  已决策：接受退化，不为此新增 SPI；如审计台账对 action 文案有精确要求，再评估新增
  SPI（如 action 提供器）。
- **建议窗口**：Task 8 切换后若审计台账对 action 文案提出精确要求时。
- **迁移语境**：starter 的 `web/` 包全部 controller（无审计注解）；宿主侧落点为
  quotehub `aspect/AuditLogAspect`（ACTION_MAP 推导分支）。

### 14. P3 authenticateToken 每条 WS 消息 2 次 DB 查询（用户+权限）

- **原始描述**：starter WS handler 每条 INFRA_CONNECTION_REQUEST 消息以会话内 token
  经 SPI `InfrastructureSecurityContext.authenticateToken` 现取用户；宿主实现
  （quotehub `UserDetailsServiceImpl.loadUserByUsername`）每条消息 2 次 DB 查询
  （用户+权限），继承自迁移前旧 handler 的逐消息认证行为。高并发宿主接入前评估
  用户/权限缓存化（如按 token 短 TTL 缓存，需同时评估与黑名单/停用语义的失效一致性）。
- **建议窗口**：高并发宿主接入前。
- **迁移语境**：starter 侧落点 `web/ws/InfrastructureConnectionWebSocketHandler.java`
  （逐消息 `authenticateToken` 调用）；宿主侧落点 SPI 实现
  （quotehub `adapter/QuoteHubInfrastructureSecurityContext`）。

### 15. P3 元信息采集的诚实留白（2026-08-13 元信息增强波次遗留）

> 🔧 部分清偿（2026-08-14 1.0.4 性能波次）：采集链路实测无 per-table N+1（已是实例级批量），
> 落 useCursorFetch 流式读取（T12）+ 单源时长预算（T15）+ 失败指数退避（T14）——产线 512MB
> 事故的放大器已拆除。下列留白项（视图定义文本 / topic configs / PG 视图列快照）仍未落，
> 原始描述保留。
> 🔧 再次清偿（2026-08-14 1.0.5 DDL 波次）：② KAFKA topic 配置项已落地——`GET
> /{resourceKey}/topic-config` 端点（AdminClient describeConfigs 白名单项透出）+ UI
> 「配置定义」区，云端对拍与 UI 截图证据齐。留白项剩：① 视图定义文本、③ PG 视图列快照。

- **原始描述**：元信息增强已落地 TABLE 五件套（relationKind/estimatedRows/engine/
  tableComment/createdAt）与 KAFKA TOPIC 分区/副本数；以下项已确认可采集但本轮未落：
  ① 视图/物化视图定义文本（pg_matviews.definition、information_schema.views）——
  单值可超 safeAttributes 512 字节上限，需先评估截断策略或独立字段；② KAFKA topic
  配置项（retention.ms、cleanup.policy 等，AdminClient describeConfigs）；③ PG 视图/
  物化视图的列结构快照（普通表已走 information_schema.columns 链路）。另：PG 系
  createdAt 恒空属诚实留白非缺陷——PG 系统目录不记录对象创建时间。
- **建议窗口**：接入方对「表/视图定义可查」提出实际需求时；②③ 属顺手项。
- **迁移语境**：`catalog/` 包各 DB scanner 元信息采集段与白名单注册，前端
  `resourceLocatorView.ts` 的 `SAFE_ATTRIBUTE_KEYS`。

## 接入 / 发布待办（starter 自身）

### A. P2 console 会话机制去 quotehub 耦合

- **现状**：console 的 token 硬编码从 localStorage 的 zustand persist key
  `quote-hub-admin-auth` 读取（`console/src/store/auth.ts`；HTTP 拦截器
  `console/src/api/request.ts` 与 WS 握手 `console/src/socket/infraSocket.ts` 同依赖），
  无备选注入机制。quotehub 门户同源同 key 零配置；其他宿主需同源写入同 key 同结构 JSON，
  缺失时 console 页能开但数据接口全 401、WS 握手 POLICY_VIOLATION（见 README 第 4 步）。
- **建议**：console 支持可配置 persist key，或支持 URL token 参数注入（进页面时落 store）。
- **建议窗口**：第二个宿主接入前。

### B. deploy 收尾：删 README install 前置注记 + 更新仓根索引状态

> ✅ 已清偿（2026-08-13 打磨波次）：1.0.2.RELEASE 已 deploy nexus；README install 前置注记已删、
> 两处坐标升至 1.0.2.RELEASE；仓根索引状态更新为「在用（quotehub）」。

- **现状**：starter 尚未 deploy 到 nexus，README「宿主接入」节首挂了临时注记（接入前
  先 `mvn clean install` 到本地仓库）；仓根 README starter 索引中本 starter 状态为
  「1.0.0.RELEASE 待 deploy」。
- **收尾动作**：`mvn clean deploy` 到 nexus thirdparty 后：① 删除 README 的 install
  前置注记；② 仓根 README starter 索引中本 starter 状态更新为已发布。
- **建议窗口**：首次 deploy 时。

## 宿主侧运维事项（quotehub 侧，不随 starter 迁移）

> 来源：quotehub 仓 `.workbuddy/memory/2026-08-07.md`「运维待办」（位于 quotehub 仓
> `codex/infrastructure-ux-deepening` 分支（未合并 master），下同）。这些事项作用于
> **宿主数据库与部署环境**，SQL 脚本与工具均在 quotehub 仓 `scripts/sql/`（含
> `20260807_infra_column_comments.sql`，同在该分支），**不随 starter 迁移**；新宿主接入时本节不适用。

- **128 条列注释 ALTER**：`scripts/sql/20260807_infra_column_comments.sql`，人工审阅后
  择窗口执行；仅元数据变更，锁表风险低。
- **快照保留首轮清理**：调度每日 03:40 自动跑；如需立即清理可先 `db_tool.py sql` 预演
  待删行数（不带 `--execute`）。保留参数经宿主环境变量
  （`QUOTEHUB_INFRA_SNAPSHOTS_KEEP_LATEST` 等）调整——迁移后对应 starter 配置键
  `infrastructure.snapshots.*`（见 README 配置项全表）。
- **`ANALYZE TABLE infra_resource_catalog`**：索引统计信息陈旧（优化器估算固定
  282,903 行），建议运维窗口执行。
- **「超龄 BUILDING 快照」清扫（建议后续任务）**：当前保留策略只清已发布快照
  （`published_at is not null` 排除 BUILDING，防误删）。

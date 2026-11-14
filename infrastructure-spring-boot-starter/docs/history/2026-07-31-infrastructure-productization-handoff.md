# 基础设施连接中心与资源定位产品化交接

更新时间：2026-07-31

## 0. 强制需求基线

接手前必须先阅读：

```text
docs/handoffs/infrastructure-requirements-baseline.md
docs/handoffs/infrastructure-requirements-traceability.md
```

需求基线将本次全部约束和目标编号为 `EXEC`、`SAFE`、`ENV`、`PARSE`、`CONN`、`SNAP`、`RES`、`UX`、`VERIFY` 和 `DB`；追踪矩阵为每个 ID 指定主责阶段和最终证据。本文负责交接执行状态，三份文档必须一起使用。

当前基线共包含 121 条独立要求：

| 类别 | 数量 | 覆盖范围 |
|---|---:|---|
| `EXEC` | 8 | 工作树、低并发、工具、单版本和变更纪律 |
| `SAFE` | 15 | 平台纯观察、测试/生产凭据、秘密、审计和登录态 |
| `ENV` | 11 | 五个固定来源、三命名空间和凭据域隔离 |
| `PARSE` | 13 | 数百配置逐项解析、状态分类和全产品注册 |
| `CONN` | 19 | 连接表、统计、批量、去重、复制、导出和迁移 |
| `SNAP` | 12 | 本地落库、原子发布、每小时刷新和重启恢复 |
| `RES` | 15 | 全环境定位、元数据、物化视图和逻辑分片归并 |
| `UX` | 10 | 加载、进度、错误、表格、窄屏和可重入交互 |
| `VERIFY` | 13 | 真实来源、权限、重启、浏览器和交付门槛 |
| `DB` | 5 | DDL 精确审批、表职责、生命周期和结构验收 |

特别容易遗漏但已在需求基线中单独锁定的要求包括：

- 五个固定环境/Provider 来源和 test/prod 凭据域硬隔离。
- 阿里云 QA 仅允许 `intl-qa`、`qa`、`qa-spider` 三个命名空间。
- Nacos 来源可用与其中引用的中间件已下架必须分开判断。
- 只保留一个产品版本，不暴露 V2/旧版并行入口。
- Spring Boot 2.3.12 `.properties`、Nacos、Python 和各工具导出。
- 数百个配置逐项归类和清零解析失败，不用 `UNKNOWN` 掩盖。
- 测试外部工具凭据可读写，但 QuoteHub 平台始终纯观察。
- 生产只允许经过证明的可读非写连接短时展示。
- TABLE 逻辑归并、物理成员保留、DDL/默认值/注释/索引和 MATERIALIZED_VIEW。
- 原子版本发布替代先 `TRUNCATE`，每小时刷新且失败保留上次成功。
- 真实来源、真实数据库、真实重启和真实浏览器验收，普通 mock E2E 不构成交付完成。

## 1. 交接目的

本交接用于继续 QuoteHub 的两个基础设施模块：

- 连接中心：`/infrastructure/connections`
- 资源定位：`/infrastructure/resource-locator`

当前阶段不是重新设计页面，而是按照已经确认的产品边界继续完成“持久化事实底座”，解决以下核心问题：

- 页面进入时不能依赖实时扫描，首屏必须优先读取本地已发布快照。
- 后端重启后不能丢失最近一次成功的连接解析结果和来源结论。
- 手动或定时刷新失败时，必须继续提供上次成功结果，并明确说明本次失败。
- 连接中心和资源定位都要以本地事实数据为主，外部基础设施仅在刷新或明确实时确认时访问。
- 平台自身保持纯观察，不执行目标基础设施 DML/DDL、消息消费/ACK、缓存写入、对象写入、索引写入、同步触发或通知发送。

## 2. 唯一正确工作区

必须在以下专用工作树继续：

```text
D:\idea_project\quotehub\.worktrees\infrastructure-validation
```

当前 Git 状态：

```text
branch: codex/infrastructure-validation
HEAD: f778712cb35df008a68383fc67d9df472d23ee9b
```

不要在 `D:\idea_project\quotehub` 的 `master` 工作区实现本功能。主工作区不包含当前基础设施实现的完整未提交状态。

当前工作树有大量既有未提交文件，属于本功能前序工作的连续成果。禁止：

- `git reset --hard`
- `git checkout -- <file>`
- `git clean`
- 切换分支
- 合并或覆盖 `infrastructure-tools` 工作树
- 批量格式化或无关重构
- 未经用户明确要求进行 stage、commit、push 或 PR

继续前先执行：

```powershell
cd D:\idea_project\quotehub\.worktrees\infrastructure-validation
git branch --show-current
git status --short
```

预期分支必须是 `codex/infrastructure-validation`。

## 3. 不可违反的安全和产品边界

### 3.1 凭据与配置

- 不读取、打开、打印或导出根目录 `.env` 和任何 `.env.*`。
- 可使用 `scripts/db_tool.py`，由脚本自行从 `.env` 连接 QuoteHub 主业务库。
- 不在回答、文档、日志、测试快照中复制真实地址、账号、密码、Token、AK/SK 或 Nacos 配置正文。
- 持久化快照只能保存脱敏 `InfrastructureConnectionVO` 和安全定位坐标。
- 禁止持久化原始 Nacos 正文、明文连接串、生成的凭据文件、复制内容或 reveal 结果。

### 3.2 权限和交付

- QuoteHub 平台本身始终只观察。
- DEV/QA/UAT 测试环境可以向有权限用户交付经审计的外部工具读写凭据，用户在 DataGrip、DBeaver、Navicat、Redis/ES 工具或本地项目中自行操作。
- 生产仅允许展示已证明为观察用途、可读非写的凭据或连接能力。
- 生产写入、管理、消费、ACK、同步和通知权限必须 fail closed。
- “网络可连接”不能等价为“有只读权限”；连接可用性和权限证明必须是两个独立事实。

### 3.3 资源定位

- 资源定位覆盖所有已配置环境，包括生产观察范围。
- 资源定位页面不能向浏览器返回密码、Token、AK/SK 或完整秘密连接串。
- PostgreSQL 只纳入 `MATERIALIZED_VIEW`，不纳入普通 `VIEW`。
- 数据库资源详情最终要展示观察元数据：原始建表 DDL、字段类型、默认值、表/字段注释、索引定义和索引表达式正文。
- 分片物理表必须全部保留，但主结果需要基于本地结构快照做可解释的逻辑归并；用户可以展开查看全部物理成员和归并证据。

## 4. 已确认的产品目标

面向开发、测试、运维、产品和业务用户，最终至少包含：

- 快速首屏：已有发布快照时不触发外部全量扫描。
- 刷新进度：显示总体进度、当前来源、来源状态、已完成数和失败原因的用户化说明。
- 清晰表格：环境、Provider、产品、端点、账号摘要、可用性、权限范围、来源和操作分列展示，不挤在一列。
- 批量能力：多选、全选当前筛选结果、去重预检、导出确认、失败项说明。
- 工具导出：DataGrip、DBeaver、Navicat、Redis/ES 工具、Spring Boot 2.3.12 `properties`、Spring Cloud 新版配置、Python 和通用明文配置。
- 云环境迁移：支持按 Provider 选择主连接并生成无重复本地调试集合。
- 解析状态分类：已解析、仅元数据、环境未购买/未配置、来源下架、刷新失败沿用旧结果、未知产品、真正解析失败。
- 详情可复制：通过紧凑操作菜单或详情工作台复制单个字段、连接坐标或允许的模板；不要在每个单元格堆满复制按钮。
- 资源下一步：从资源详情直接看到来源配置文件、对应连接、环境位置和允许执行的下一步操作。

## 5. 当前总体路线图

当前唯一产品化路线图：

```text
docs/superpowers/plans/2026-07-31-infrastructure-productization-roadmap.md
```

路线图要求串行执行四个阶段：

1. 持久化事实底座
2. 全产品能力与凭据交付
3. 结构快照与本地逻辑归并
4. 用户任务工作台与真实验收

当前只有第 1 阶段具备详细实施计划。第 2-4 阶段目前只有路线图中的范围和逐项需求归属，尚未创建对应详细计划文件；接手人不得把预留文件名当作已落盘成果。创建后续计划时，必须逐 Task 引用追踪矩阵中的需求 ID，并先做覆盖反查。

旧计划仍可作为历史信息，但与 2026-07-31 路线图冲突时不得继续采用旧假设。尤其已经废弃：

- JVM 内存缓存作为页面唯一事实源
- 连接测试成功即代表权限已证明
- 扫描阶段直接生成最终逻辑表分组
- 禁止展示 DDL、注释和索引定义
- 把测试环境凭据交付误认为 QuoteHub 平台写能力

## 6. 本轮已经真实落盘的成果

### 6.1 持久化事实底座详细计划

文件：

```text
docs/superpowers/plans/2026-07-31-infrastructure-persistent-fact-foundation.md
```

该计划共 9 个 Task、575 行，完整覆盖：

- 三表 DDL 和 mapper 契约
- 安全序列化边界
- 原子发布和重启恢复
- 连接中心 L1 -> 数据库 -> 外部发现读取顺序
- 来源状态持久化
- 每小时刷新调度
- DDL 精确审批
- 真实重启和浏览器验收

继续执行时必须使用这份计划，不要另起一套 `InfraSnapshot*` 架构。

### 6.2 新增三表 DDL 文件

文件：

```text
scripts/sql/20260731_infrastructure_connection_snapshot.sql
```

定义三张表：

- `infra_connection_snapshot`
- `infra_connection_snapshot_record`
- `infra_connection_source_state`

设计要点：

- 快照状态：`BUILDING -> PUBLISHED -> SUPERSEDED`
- 快照记录逐条保存，不把全页面塞成一个不可查询的大 JSON。
- `record_json` 只允许保存脱敏 `InfrastructureConnectionVO`。
- Locator 坐标使用独立列，便于重启后恢复 `SourceLocator`。
- 来源状态保存本次尝试和上次成功，失败不能清空 `last_success_at`。
- DDL 中没有密码、Secret、Token、原始配置正文或生成文件字段。

重要：该 DDL 尚未执行。

### 6.3 新增持久化实体

文件：

```text
backend/src/main/java/com/quotehub/admin/entity/InfrastructureConnectionSnapshot.java
backend/src/main/java/com/quotehub/admin/entity/InfrastructureConnectionSnapshotRecord.java
backend/src/main/java/com/quotehub/admin/entity/InfrastructureConnectionSourceState.java
```

敏感风险较高的 JSON 和定位字段使用了 `@ToString.Exclude`，避免对象日志直接输出。

### 6.4 新增 MyBatis mapper

文件：

```text
backend/src/main/java/com/quotehub/admin/mapper/InfrastructureConnectionSnapshotMapper.java
backend/src/main/resources/mapper/InfrastructureConnectionSnapshotMapper.xml
```

当前 mapper 有 12 个操作：

- `insertBuildingSnapshot`
- `insertSnapshotRecords`
- `selectPublishedSnapshotForUpdate`
- `markPublishedSnapshotSuperseded`
- `markSnapshotPublished`
- `selectPublishedSnapshot`
- `selectRecordsBySnapshotId`
- `selectPublishedRecordByConnectionId`
- `updatePublishedRecordVerification`
- `upsertSourceState`
- `selectAllSourceStates`
- `deleteBuildingSnapshot`

发布路径使用 `FOR UPDATE` 锁定当前 `PUBLISHED` 快照，并限制状态条件，避免无条件覆盖。

### 6.5 新增 mapper/DDL 契约测试

文件：

```text
backend/src/test/java/com/quotehub/admin/mapper/InfrastructureConnectionSnapshotMapperContractTest.java
```

覆盖：

- 三张表和唯一索引名称
- 禁止敏感存储列
- 12 个 mapper statement
- 禁止 MyBatis `${...}` 非绑定插值
- 真实 `XMLMapperBuilder` 解析和 statement 注册

## 7. 已完成的验证证据

### 7.1 既有连接中心核心回归

执行命令：

```powershell
cd D:\idea_project\quotehub\.worktrees\infrastructure-validation\backend
mvn -q '-Dtest=InfrastructureConnectionSnapshotCacheTest,InfrastructureConnectionServiceImplTest,InfrastructureConnectionControllerTest' test
```

结果：退出码 `0`。

这证明开始持久化改造前，现有连接缓存、服务和 Controller 核心测试通过。

### 7.2 新增 DDL/mapper 契约测试

执行命令：

```powershell
cd D:\idea_project\quotehub\.worktrees\infrastructure-validation\backend
mvn -q '-Dtest=InfrastructureConnectionSnapshotMapperContractTest' test
```

结果：

```text
Tests run: 3, Failures: 0, Errors: 0, Skipped: 0
```

### 7.3 实时数据库只读预检

使用 `scripts/db_tool.py` 查询当前数据库，没有读取 `.env`。

当前事实：

- `infra_resource_catalog` 已存在，约 264294 行。
- `infra_resource_scan_state` 已存在，约 168 行。
- `infra_connection_snapshot` 不存在。
- `infra_connection_snapshot_record` 不存在。
- `infra_connection_source_state` 不存在。

因此尚未具备连接快照持久化能力，当前连接中心仍主要依赖 JVM 内存快照。

## 8. 当前尚未完成

以下能力没有完成，不能对用户宣称已经可用：

### 8.1 持久化底座 Task 3-9

- `InfrastructureConnectionSnapshotCodec` 尚未创建。
- `InfrastructureConnectionSnapshotStore` / `InfrastructureConnectionSnapshotStoreImpl` 尚未创建。
- `InfrastructureConnectionServiceImpl` 尚未接入数据库发布和重启恢复。
- reveal/copy/verification history 尚未从数据库恢复 Locator。
- 来源刷新状态尚未写入新表。
- `InfrastructureConnectionRefreshScheduler` 尚未创建。
- 前端尚未展示“已发布快照 / 本次失败沿用上次结果 / 后台刷新中”等持久化状态。
- 三张新表尚未执行 DDL。
- 尚未完成后端重启后不访问 Nacos 即恢复连接列表的真实验收。

### 8.2 后续三个产品化阶段

- 全产品能力注册表和凭据交付策略尚未统一。
- 结构快照表、DDL/字段/索引/物化视图定义持久化尚未完成。
- 本地逻辑表归并版本、成员、候选、置信度和证据尚未完成。
- 面向开发/测试/运维/产品/业务的任务视图和最终浏览器验收尚未完成。

## 9. 对上一条回复的必要纠正

上一条助手回复直接给出了以下示例代码和路径，但没有通过工具写入当前工作树：

- `SnapshotRecordSanitizer`
- `SnapshotPublicationService`
- `/api/infra/snapshot`
- `codex/infrastructure-validation/...` 目录结构
- `infSnapshotTransactionManager`
- `InfraSnapshotRecordMapper` 等类型

这些内容不是当前仓库事实，不得复制或视为已完成实现，原因如下：

- 当前仓库真实包边界是 `com.quotehub.admin.service.infrastructure`、现有 Primary MyBatis mapper 和 `InfrastructureConnectionSnapshotMapper`。
- 当前设计复用 QuoteHub 主数据源，不存在已配置的 `infSnapshotTransactionManager`。
- 当前真实实体命名是 `InfrastructureConnectionSnapshot*`，不是 `InfraSnapshot*`。
- 当前 API 应继续收敛在 `/api/infrastructure/connections`，不应额外创建平行 `/api/infra/snapshot` 页面协议。
- 直接扫描 `password` 字样会误伤合法脱敏状态、字段名称和产品文案，正确边界是对待序列化对象做结构白名单和值模式校验。

接手人应从详细计划 Task 3 的 `InfrastructureConnectionSnapshotCodec` 开始，而不是实现上一条回复的示例类。

## 10. 推荐续接顺序

严格低并发、串行执行：

### 第一步：安全序列化边界

按计划 Task 3：

1. 新增 `InfrastructureConnectionSnapshotCodecTest`。
2. 先运行并确认因类不存在而 RED。
3. 实现 `InfrastructureConnectionSnapshotCodec`。
4. 验证 masked record/options/warnings 往返。
5. 验证 URI user-info、密钥赋值、PEM、原始多行正文和超长 JSON fail closed。

注意：

- 不要拒绝所有 endpoint；测试环境脱敏端点和账号摘要本来就是连接中心产品能力。
- 不要持久化 reveal/copy 返回值。
- 异常消息不能带被拒绝的原始值。

### 第二步：原子快照 Store

按计划 Task 4：

1. 新增 `InfrastructureConnectionSnapshotStoreImplTest`。
2. Mock 当前 `InfrastructureConnectionSnapshotMapper`。
3. 验证 staging、发布事务、失败清理、旧发布保留、Locator 恢复、来源成功时间保留。
4. 使用主数据源事务，不创建第二套数据源。

### 第三步：接入现有服务

按计划 Task 5：

```text
valid L1
  -> PUBLISHED database snapshot and warm L1
  -> external discovery only if neither exists
```

必须保证数据库 `publish(...)` 成功后才能替换 L1，避免内存和数据库事实倒置。

### 第四步：来源状态和小时刷新

按计划 Task 6/7：

- 页面刷新时保留当前已发布列表，不展示遮挡整页的 loading。
- 来源失败显示“本次失败，继续使用上次成功结果”。
- 默认每小时刷新。
- 单 JVM 使用轻量重入保护。
- 用户要求控制并发，验证探测最大并发维持低值，不做大规模并行扫描。

### 第五步：DDL 精确审批

虽然用户之前批准过“资源目录 DDL”，本次是三张新的连接快照表。执行前仍需：

1. 再次只读预检三张表不存在。
2. 扫描 DDL 不含敏感列。
3. 向用户列出这三个具体表名并请求执行该文件的精确批准。
4. 只有收到批准后，才通过 `scripts/db_tool.py ... --execute` 执行。

不要直接读取 `.env`，不要执行 `DROP` 或 `TRUNCATE`。

### 第六步：真实重启验收

验收标准：

- 先发布一次真实脱敏快照。
- 记录 `snapshotVersion`。
- 只重启后端。
- 打开连接中心时直接从发布快照显示列表。
- 首屏不触发 Nacos 全量发现。
- 版本号重启前后一致。
- 刷新期间旧列表可继续操作。
- 来源失败时旧结果仍在。
- 有权限 reveal/copy 时，使用恢复的 Locator 重新读取上游最新值，而不是从快照表读取秘密。

## 11. 续接验证命令

使用固定 Python 3.11 路径，不使用当前不可用的 `py` launcher：

```powershell
& 'C:\Program Files\Python311\python.exe' scripts/db_tool.py tables --format json
```

持久化契约回归：

```powershell
cd backend
mvn -q '-Dtest=InfrastructureConnectionSnapshotMapperContractTest' test
```

连接中心核心回归：

```powershell
mvn -q '-Dtest=InfrastructureConnectionSnapshotCacheTest,InfrastructureConnectionServiceImplTest,InfrastructureConnectionControllerTest' test
```

阶段完成后：

```powershell
mvn -q -DskipTests compile
cd ..\frontend
npm run build
cd ..
git diff --check
```

真实 UI 验收必须使用：

- Desktop：1440x900
- Narrow/mobile：390x844
- `window.scrollY` 保持 `0`
- 连接表格内部滚动
- 刷新进度不改变表格稳定尺寸
- 表头不重叠
- 无明确授权操作时页面不渲染秘密

## 12. 当前相关文件索引

路线和设计：

```text
docs/superpowers/plans/2026-07-31-infrastructure-productization-roadmap.md
docs/superpowers/plans/2026-07-31-infrastructure-persistent-fact-foundation.md
docs/superpowers/specs/2026-07-29-infrastructure-logical-resource-locator-design.md
docs/superpowers/specs/2026-07-28-infrastructure-verification-audit-design.md
docs/superpowers/specs/2026-07-27-infrastructure-developer-workbench-design.md
```

现有连接中心后端主链：

```text
backend/src/main/java/com/quotehub/admin/controller/InfrastructureConnectionController.java
backend/src/main/java/com/quotehub/admin/service/InfrastructureConnectionService.java
backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImpl.java
backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCache.java
backend/src/main/java/com/quotehub/admin/service/infrastructure/DefaultInfrastructureConnectionResolver.java
backend/src/main/java/com/quotehub/admin/service/infrastructure/model/SourceLocator.java
```

现有资源定位后端主链：

```text
backend/src/main/java/com/quotehub/admin/controller/InfrastructureResourceLocatorController.java
backend/src/main/java/com/quotehub/admin/service/InfrastructureResourceLocatorService.java
backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceLocatorServiceImpl.java
backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceScanCoordinator.java
backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceScanScheduler.java
```

前端主入口：

```text
frontend/src/pages/infrastructure/ConnectionsPage.tsx
frontend/src/pages/infrastructure/ResourceLocatorPage.tsx
frontend/src/pages/infrastructure/infrastructure.css
frontend/src/api/infrastructure.ts
```

## 13. 交付状态结论

当前可以确认完成的是：

- 产品化串行路线和持久化阶段详细计划已落盘。
- 三表 DDL、实体、mapper 和契约测试已落盘。
- DDL/mapper 契约测试和 MyBatis XML 真实解析通过。
- 数据库只读预检确认三张连接快照表尚未创建。

当前不能确认完成的是：

- 连接快照真正写入数据库。
- 后端重启恢复连接中心。
- 小时刷新和来源状态持久化。
- 前端快照首屏和持久化状态展示。
- 最终真实浏览器验收。

接手后从 `2026-07-31-infrastructure-persistent-fact-foundation.md` 的 Task 3 开始，串行执行，不重新设计、不复制上一条未落盘示例、不执行未经精确批准的 DDL。

## 14. 需求文档完整性审计

本次交接已完成以下机械检查：

- 需求基线包含 121 个唯一 ID，分类数量为 `EXEC=8`、`SAFE=15`、`ENV=11`、`PARSE=13`、`CONN=19`、`SNAP=12`、`RES=15`、`UX=10`、`VERIFY=13`、`DB=5`。
- 逐项追踪矩阵包含完全相同的 121 个唯一 ID；相对需求基线零缺失、零额外、零重复。
- Plan 1 共 9 个 Task，每个 Task 都有一行显式 `Requirements` 覆盖；引用的需求 ID 全部存在于需求基线。
- Plan 2-4 的详细计划目前不存在，路线图、交接和追踪矩阵均已明确标注，未把预留文件名伪装成已落盘成果。
- 本轮编辑的交接、基线、追踪矩阵和路线图无行尾空白；敏感模式扫描未发现真实 AK、MSE 地址、私钥或凭据赋值。
- `git diff --check` 退出码为 `0`；输出只有工作树既有文件的 LF/CRLF 提示，没有 whitespace error。

该审计只证明每个约束、目标和验收项已经被写入并可追踪，不证明 121 条已经实现或验收。最终交付仍必须生成逐 ID 的 `PASS / FAIL / BLOCKED` 验收报告。

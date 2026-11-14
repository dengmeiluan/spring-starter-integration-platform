# 资源定位：检索模式、表与字段备注、生产只读观测 —— 交接

更新时间：2026-07-31
状态：**三阶段代码全部完成，全部自动化门禁绿灯，未提交，缺浏览器验证**

## 0. 前置必读

按顺序读，不要跳：

```text
docs/handoffs/infrastructure-requirements-baseline.md          # 121 条需求基线（SAFE/RES/UX/DB 等编号）
docs/handoffs/infrastructure-requirements-traceability.md      # 需求 ID → 阶段 → 证据
docs/handoffs/2026-07-31-infrastructure-productization-handoff.md  # 上一阶段（持久化事实底座）交接
docs/superpowers/specs/2026-07-31-resource-locator-search-comments-production-observe-design.md
docs/superpowers/plans/2026-07-31-resource-locator-search-comments-production-observe.md
```

**最重要的一节是计划文档的 `## 0. 与设计文档的偏离说明`（L7-L34）**，其中记录了 **21 处**设计文档与真实代码不符或不可行之处及最终处理方式。这 21 处是本任务最容易被推翻重做的部分，接手后若发现"代码和设计文档不一致"，先查那张表，多数已有裁决。

## 1. 任务目标

用户原话（唯一权威需求来源）：

> 继续推进，提升体验，比如你看这个表名检索，你现在只允许完全Like，那我要精确查找呢，你这个也没实现，体验做的不好，然后表备注，表字段备注也没有，还是要切合实际用户使用这个板块的时候的体验入手的，为什么只有qa和uat筛选项，生产怎么没有了，资源定位是可以查找生产的资源的呀，只不过我们只做观测者，不写入也不提供任何写入的凭证或者入口

拆成三个阶段：

| 阶段 | 内容 |
|---|---|
| A | 表名检索的**精确 / 前缀 / 包含**三种匹配模式 + 检索范围加 `parent_path` + 筛选状态 URL 同步与可分享链接 |
| B | 表备注与**字段**备注（MySQL + PostgreSQL 都做），只在抽屉里展示 |
| C | 生产环境只读观测：可检索、筛选、看表结构，**不写入、不提供任何写入凭证或入口** |

会话中用户已裁决的关键选项（不要重新征询）：

| 议题 | 决策 |
|---|---|
| 精确匹配暴露方式 | 显式模式切换器（包含 / 精确 / 前缀） |
| 检索字段范围 | 原有 2 列 + `parent_path` |
| 备注展示位置 | 只在抽屉里；表备注放「字段结构与索引」段落头 |
| 数据库支持 | MySQL + PostgreSQL 都做 |
| 生产可见范围 | 与测试环境同等只读 |
| 生产门控判据 | 只读连接**且**有效 `PROVEN_OBSERVE_ONLY` 证明（双条件） |
| 生产打通方式 | 放开 `nacos-sources` **登记**链路（**不是**数据面实例链路，用户未采纳推荐方案） |
| URL 同步 | 做完整版 + 可分享链接 |

## 2. 唯一工作区

```text
D:\idea_project\quotehub\.worktrees\infrastructure-validation
```

分支 `codex/infrastructure-validation`，基线 commit `f778712`（fix: clarify infrastructure catalog recovery）。

**关键提醒**：该工作树累积了**多轮**基础设施工作的未提交改动（`git status --short` 约 279 项）。本任务只是其中一部分，**不要把 `git status` 全集当成本任务的改动面**。

## 3. 当前状态：门禁证据

全部在上述工作树内实测，非推断：

| 门禁 | 命令 | 结果 |
|---|---|---|
| 后端全量 | `cd backend; mvn -o test` | **Tests run: 1860, Failures: 0, Errors: 0, Skipped: 0 / BUILD SUCCESS** |
| 后端基础设施子集 | `cd backend; mvn -o "-Dtest=*Infrastructure*,DatabaseResourceScannerTest" test` | Tests run: 833, 全绿 |
| 前端类型 | `cd frontend; npx tsc -p tsconfig.app.json --noEmit` | 退出码 0 |
| 前端单测 | `cd frontend; node --test --test-reporter=tap "tests/*.test.ts"` | **# pass 326 / # fail 0** |
| 前端构建 | `cd frontend; npm run build` | built in 12.60s |

## 4. 改动面清单

下表是**本任务（三阶段）触及**的文件。部分文件在更早轮次就已创建，此处只标本任务的改动内容。

> **工作树累积改动远大于本清单。** `git status --short` 约 279 项，其中大量属于上一阶段「持久化事实底座」（`ConnectionsPage.tsx` +2910、`connectionsView.ts` +750、`infrastructure.css` +1631、`connectionCapabilities.ts` 新增、`connectionProgress.ts` 新增、`connectionSecretActions.ts` 新增、`AliyunMseNacosGateway.java`、`InfrastructureTypeDetector.java`、`PermissionProofFact.java` 等）。这些**不属于本三阶段**，不要混进本任务的三个 commit。

### 阶段 A

```text
backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureMatchMode.java   [新增枚举]
backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceQuery.java                          [+matchMode]
backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCatalogQuery.java [+keyword/+matchMode]
backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceLocatorServiceImpl.java [normalizeQuery]
backend/src/main/resources/mapper/InfrastructureResourceCatalogMapper.xml                              [SearchWhere 三分支 + parent_path]
frontend/src/pages/infrastructure/resourceLocatorView.ts                                               [模式选项 + URL 序列化]
frontend/src/pages/infrastructure/ResourceLocatorPage.tsx                                              [模式切换器 + 可分享链接]
frontend/src/api/infrastructure.ts
```

### 阶段 B

```text
backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCommentText.java  [新增，清洗+截断]
backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseResourceScanner.java   [表备注 SQL + 字段备注第 10 列]
backend/src/main/java/com/quotehub/admin/vo/InfrastructureTableMetadataVO.java
frontend/src/pages/infrastructure/ResourceLocatorPage.tsx                                              [抽屉展示]
```

### 阶段 C

```text
backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java                          [+观测开关与产品白名单]
backend/src/main/resources/application.yml                                                             [+两个环境变量占位]
backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/InfrastructureResourcePolicy.java
backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/NacosConnectionProvider.java
backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceScanScheduler.java
backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseResourceScanner.java   [生产观测门控]
frontend/src/pages/infrastructure/resourceLocatorView.ts                                               [PRODUCTION_OBSERVE_NOTICE 等]
frontend/src/pages/infrastructure/ResourceLocatorPage.tsx                                              [prod Tag title / 只读 Alert / 刷新禁用]
```

### 测试

```text
backend/src/test/.../catalog/InfrastructureCommentTextTest.java              [新增]
backend/src/test/.../scanner/DatabaseResourceScannerTest.java                 42 tests
backend/src/test/.../provider/InfrastructureResourcePolicyTest.java           72 tests
backend/src/test/.../provider/NacosConnectionProviderTest.java                30 tests
backend/src/test/.../catalog/InfrastructureResourceScanSchedulerTest.java
backend/src/test/.../catalog/InfrastructureResourceLocatorServiceImplTest.java
backend/src/test/.../controller/InfrastructureResourceLocatorControllerTest.java   [注意：在 controller/ 子目录，不在 service/infrastructure/controller/]
backend/src/test/.../config/InfrastructurePropertiesSecretSafetyTest.java     27 tests
frontend/tests/resourceLocatorView.test.ts
frontend/tests/resourceLocatorPageContract.test.ts
frontend/tests/resourceLocatorUrlState.test.ts
frontend/tests/resourceLocatorDrawer.test.ts
```

## 4.1 接口与权限契约

后端入口：`InfrastructureResourceLocatorController`，前缀 `/api/infrastructure/resource-locator`。

| 方法 | 路径 | 权限 | 本任务相关 |
|---|---|---|---|
| GET | `/options` | `infra:resource-locator:view` | 阶段 C：`productionAvailable` 标志；**不新增 Nacos 坐标字段** |
| GET | `/search` | `infra:resource-locator:view` | 阶段 A：`matchMode` 参数 |
| GET | `/{resourceKey}` | `infra:resource-locator:view` | — |
| GET | `/{resourceKey}/table-metadata` | `infra:resource-locator:view` | 阶段 B：`tableComment` + 字段 `comment`；阶段 C：生产观测门控点之一 |
| POST | `/verify` | view **且** `infra:resource-locator:config` | 红线：不放宽 |
| POST | `/live-search` | view **且** config | 红线：prod 永不可用 |
| POST | `/refresh` | view **且** config | 阶段 C：prod-only 时前端禁用 |
| POST | `/console-link` | `infra:resource-locator:view` | 红线：**不在**观测动作集，生产不可用 |

`matchMode` 取值（`InfrastructureMatchMode`，共 3 个）：

```text
CONTAINS   # 默认，向后兼容原有行为
EXACT
PREFIX
```

**菜单与权限已在库中，接手后不需要任何菜单 SQL。** 实时核对结果（`scripts/db_tool.py` 只读查询）：

| id | parent_id | 标题 | path | component | perms | type |
|---|---|---|---|---|---|---|
| 98 | 0 | 基础设施 | `/infrastructure` | — | — | 0 |
| 104 | 98 | 资源定位 | `/infrastructure/resource-locator` | `infrastructure/resource-locator` | `infra:resource-locator:view` | 1 |
| 106 | 104 | 资源定位配置 | — | — | `infra:resource-locator:config` | 2 |

已授权角色：`admin`（id 1）与 `infra_e2e_test`（id 10），两者均同时具备 view 与 config。

> 注意权限前缀是 **`infra:`** 而非 `infrastructure:`。

## 4.2 代码导航

两条互不相干的链路，改错地方是本模块最常见的返工原因：

```text
【读链路 — 用户检索】阶段 A 在这里
Controller#search
  → ServiceImpl#normalizeQuery      归一 keyword / matchMode，prod 范围门控
  → InfrastructureCatalogQuery       携带 keyword + matchMode
  → Mapper XML <sql id="SearchWhere"> 三分支 + parent_path
  → infra_resource_catalog（已落库目录，29.6 万行）

【写链路 — 扫描入库】阶段 B 的备注采集、阶段 C 的生产门控在这里
ScanScheduler#scanProviders
  → NacosConnectionProvider#discoverSources   登记链路（阶段 C 放开处）
  → DatabaseResourceScanner#scanInsideResolver
       → prepareReadOnlySession
       → requireProductionObservation           必须在 session 之后、listMetadata 之前
       → listMetadata / readTableComment
```

前端约定：**呈现决策全部下沉到 `resourceLocatorView.ts` 的纯函数**，`ResourceLocatorPage.tsx` 只负责渲染。新增行为请延用此模式，否则无法用 `node:test` 直测。

本任务新增的导出：

| 导出 | 阶段 | 作用 |
|---|---|---|
| `MATCH_MODE_OPTIONS` | A | 匹配模式切换器选项 |
| `serializeLocatorQuery` / `parseLocatorQuery` | A | URL 同步与可分享链接 |
| `PRODUCTION_OBSERVE_NOTICE` | C | 生产只读文案单一事实源（Tag title 与 Alert 共用） |
| `productionNoticeVisible` | C | 筛选含 prod 时才渲染 Alert |
| `catalogRefreshAffordance` | C | 刷新按钮的禁用与文案（目录级阻塞优先于生产说明） |

`canRefreshCatalog` 保留作为 `catalogRefreshAffordance` 的内部判据，未删除。

## 4.3 错误码对照

`InfrastructureCatalogErrorCode` 共 16 个。与本任务相关的四个，**改错一个就会打破既有回归**：

| 错误码 | 何时抛 | 为何不能随意改 |
|---|---|---|
| `SCOPE_FORBIDDEN` | 请求超出允许范围 | 观测开关**关闭**时，prod 仍应走原有拒绝路径 |
| `SOURCE_REGISTRATION_INVALID` | Nacos 登记不合法 | 偏离 #13：开关关闭时必须仍是这个码，不能变成 `SCOPE_FORBIDDEN` |
| `READONLY_VERIFICATION_FAILED` | 只读凭证校验未通过 | 偏离 #18：门控必须在 `prepareReadOnlySession` **之后**，否则退化为 `READONLY_CREDENTIAL_REQUIRED` |
| `CATALOG_NOT_READY` | 目录未就绪 | 偏离 #16：`productionObservationEnabled()` 不得调 `requireCatalogEnabled()`，否则此码会比原来更早抛出 |

前端对应处理在 `errorPresentation`（`resourceLocatorView.ts`），`kind === 'not-ready'` 会同时抑制假零指标并禁用重扫。

## 5. 红线：这些绝对不能碰

以下是用户明确裁决或安全底线，改动会破坏交付：

1. **生产不提供任何写入凭证或入口。** `observeOnlyAction` 只含 `OPTIONS` / `SEARCH` / `DETAIL`。`CONSOLE_LINK` **刻意排除**——控制台链接是可写控制台的入口。
2. **`VERIFY` / `REFRESH` / `LIVE_SEARCH` / `DEEP_SCAN` 继续要求 config 权限**，`requiresConfig` 不放宽。
3. **观测开关关闭时，生产行为必须与改动前逐字一致，包括错误码。** 这是 `requireNacosObservationEnvironment` 在开关关闭时委托 `requireNacosEnvironment`、以及 `productionObservationEnabled()` 刻意不调 `requireCatalogEnabled()` 的原因（否则 `CATALOG_NOT_READY` 会比原来更早抛出，改变既有拒绝路径的错误码）。
4. **Nacos 数据面三道拦截不动**：`addNacosDataPlaneLocations`、`validDataPlaneRegistrations`、`DATA_PLANE_NAMESPACE` 正则。用户裁决只放开**登记**链路。
5. **`requireRefreshScope` / `validRefreshLocationShape` 对 `NACOS + prod` 的拒绝保持禁止**，本任务不动。
6. **`requireLiveSearchEnvironment` 对 prod 无条件拒绝**，实时搜索永不进生产。
7. **`InfrastructureConnectionPolicy#requireConnectionDataId` 的 `(prd|prod|production)` 正则不改**，它属于"不给生产写入凭证"的底线。
8. **生产环境不下发 Nacos 坐标到前端**（`namespaceId` / `namespace` / `group` / `dataId`），`/options` 不新增字段。
9. **`verifyResolved` 完全不动**。原因见偏离 #17：`captureProof` 是 proof 的唯一生产者，若在此注入观测门控会造成死锁，并打破既有测试 `prodInstanceVerifyUsesProdDomainAndSurvivesProofCaptureFailure`。

## 6. 已验证 / 未验证（诚实分界）

### 已验证（有真实证据）

**8 项安全不变量人工逐条核对**（读真实代码，非子代理结论）：

- 双条件门控与四种 fail-closed：`DatabaseResourceScanner#requireProductionObservation`（约 L533-552）。proof service 缺失、proof 为 null、状态非 `PROVEN_OBSERVE_ONLY`、`proof.isExpired(now)` 四者任一即拒。
- 门控位置无窗口：两个读元数据入口（`scanInsideResolver` 约 L439、`tableMetadata` 约 L700）都在 `prepareReadOnlySession` 之后、任何 `listMetadata` / `readTableMetadata` 之前调用门控。
- `captureProof` 自举无信任环路：proof 由 `proveAndStore` 从**该连接的真实数据库授权**推导，不采信调用方声明；读写账号即使走到这里也拿不到 `PROVEN_OBSERVE_ONLY`。
- SQL 全部参数绑定：三分支均用 `#{}`；EXACT 用原始 `keyword` 配 `=`（不转义，正确），PREFIX / CONTAINS 用 `escapeLike` 后的 `keywordLike` 配 `ESCAPE '\'`。
- 备注容错降级：`readTableComment` 捕获 `SQLException` 返回 `null`，读不到 `pg_description` 不影响字段与索引结构返回。

**线上表结构核对：本任务不需要任何 DDL。**

真实表名是 **`infra_resource_catalog`**（不是 `infrastructure_resource_catalog`），当前 `catalog_origin='REAL'` 有 **295,875** 行、`E2E` 有 44 行。mapper 用到的 `logical_resource_name` / `resource_name` / `parent_path` / `catalog_origin` / `active` / `environment` / `product_type` / `resource_type` **全部已存在**。表备注不落库（`tableMetadata` 现查现返）。

> 这条必须真库核对：mapper 在单测里是 mock 的，列名对不上单测照样全绿。

**检索性能实测（29.6 万行真实数据）**

三种模式 `EXPLAIN` **完全相同**：都只用到 `uk_infra_resource_catalog_origin_resource` 的 `catalog_origin` 前缀（`key_len 18`），预估扫 **139,820** 行后 `Using where`。三列 `OR` 使 `idx_infra_resource_logical_name (catalog_origin, active, logical_resource_name)` 无法用于名称列范围扫描。

热缓存实测（已扣除 Python 启动开销约 193 ms）：

| 场景 | 耗时 |
|---|---|
| EXACT 命中 | ~0 ms |
| EXACT 无命中 | 90–96 ms |
| PREFIX | 95–99 ms |
| CONTAINS | 14–158 ms |

**结论：不需要加索引。** 精确模式的价值是查得准，不是查得快。

### 未验证（接手后必须补）

1. **浏览器验证全部欠缺**（需要起后端 + 登录，交接方无凭据）。清单见 §7.2。
2. **生产观测链路端到端未验证**：默认开关关闭，从未在真实生产源上跑通。
3. **跨轮遗留 L2 / L8 / L9**：代码完成、门禁绿，缺真实数据与浏览器证据。见计划文档 §7。

## 7. 下一步

### 7.1 提交策略（计划 §6）

按阶段分三次提交，每次提交前跑完该阶段验证命令：

1. `feat: add exact and prefix match modes to resource locator search`
2. `feat: surface table and column comments in resource locator`
3. `feat: allow read-only production observation in resource locator`

阶段 C 的提交信息里注明**默认开关为关闭**、上线需运维确认 dataId 命名。

**提交前务必先 `git status` / `git diff --stat` 核对范围**，工作树里有多轮累积改动，别把无关内容混进这三个 commit。

### 7.2 浏览器验证清单

需先起后端（7788）与前端（5173，`strictPort`，不能漂到 5174，否则破坏飞书登录与 iframe `postMessage` origin 校验），再登录。

阶段 A：
- 匹配模式切换器三个选项可切换，精确模式能查到用包含模式查得到的同名表
- 筛选状态写入 URL，复制链接后新标签打开可复现同一筛选
- 表格滚动时 `window.scrollY` 保持 0，左侧菜单与顶栏不位移，`.ant-table-body` 的 `overflow-y` 为 `scroll` 或 `auto`

阶段 B：
- 抽屉「字段结构与索引」段落头显示表备注
- 字段列表显示字段备注
- MySQL 与 PostgreSQL 两种源都验

阶段 C（依赖 7.3 运维前提）：
- 环境筛选出现 prod 选项
- 生产 Tag 悬浮显示 `PRODUCTION_OBSERVE_NOTICE`
- 筛选含 prod 时出现只读观测 Alert
- **只选 prod 时**「重新扫描来源」按钮禁用，title 为「生产环境不提供手动刷新，目录由定时只读扫描维护」
- 实时搜索按钮可见但禁用，title 为「实时搜索只支持 dev/qa/uat 测试环境」

### 7.3 运维前提（阻塞阶段 C 上线，不阻塞代码合并）

**未确认项**：生产 Nacos 连接配置的 dataId 不能包含 `prod` / `prd` / `production`。

`InfrastructureConnectionPolicy#requireConnectionDataId` 对所有 credential domain 无条件执行正则 `(^|[^a-z0-9])(prd|prod|production)[0-9]*([^a-z0-9]|$)`。该拦截**不改**。若生产 dataId 未避开这三个词，阶段 C 合并后仍扫不到任何生产源，需先做运维侧命名调整。

此项已向用户追问两次未得结论。阶段 A 与 B 不依赖它，可独立交付。

### 7.4 上线开关（容易漏）

两个都要设，缺一不可：

```text
QUOTEHUB_INFRA_PRODUCTION_OBSERVATION_ENABLED    # 默认 false
QUOTEHUB_INFRA_PRODUCTION_OBSERVATION_PRODUCTS   # 默认空列表
```

`productionObservationAllowed()` 要求**开关开启且产品在白名单内**。只把开关打开、不配产品白名单，生产依然一个资源都看不到。

## 8. 复现命令

```powershell
# 后端（PowerShell 不支持 &&，用 ;）
cd D:\idea_project\quotehub\.worktrees\infrastructure-validation\backend
mvn -o test                                                          # 全量
mvn -o "-Dtest=*Infrastructure*,DatabaseResourceScannerTest" test    # 子集，多类用逗号且整体加引号

# 前端
cd D:\idea_project\quotehub\.worktrees\infrastructure-validation\frontend
npx tsc -p tsconfig.app.json --noEmit
node --test --test-reporter=tap "tests/*.test.ts"
npm run build

# 数据库只读核对（本机 py launcher 指向缺失的 Python 3.13，必须走 venv）
cd D:\idea_project\quotehub
& "scripts\.venv\Scripts\python.exe" scripts\db_tool.py tables
& "scripts\.venv\Scripts\python.exe" scripts\db_tool.py schema infra_resource_catalog
```

## 9. 本轮踩过的坑（重跑时省时间）

1. **mvn `-q` 假绿灯。** `-q` 全绿时不打印 `Tests run`，与"测试被跳过"无法区分。必须用**不带 `-q`** 且过滤含 `Running com` 的方式确认真的跑了。
2. **PowerShell `Select-String` 读中文 md 输出乱码**，会把内容读成 `### Task C5��ǰ��������`。读文档必须用文件读取工具，不要用 `Select-String` 拼上下文。
3. **`Grep` 类工具会裁掉匹配行的前导空白**，判断缩进必须完整读文件。
4. **前端契约测试锁死字面调用形状。** `resourceLocatorPageContract.test.ts` 把 `ResourceLocatorPage.tsx` 读成字符串做正则断言。把 `canRefreshCatalog(...)` 重构成 `catalogRefreshAffordance({...})` 时破掉了既有断言 `catalog-not-ready state avoids false zero metrics and unsafe refresh actions`，需同步更新正则（意图未变）。
5. **计划伪代码可能与既有实现重复。** 计划要求给实时搜索加 prod 禁用，但 `liveSearchReadiness` **本就实现了**（返回 `visible: true` + 提示「实时搜索只支持 dev/qa/uat 测试环境」）。写红灯测试时该断言直接通过，就是证据——不要盲改代码。
6. **AntD 6 的 `Alert` 用 `title` + `description`，不是 `message`**（本项目 `ResourceLocatorPage.tsx` 三处实证）。
7. **`db_tool.py` 的 SQL 里字面 `%` 必须写成 `%%`**，否则被当参数占位符，报 `IndexError`。
8. **InnoDB 冷缓冲池会造成假性能问题。** 首次 EXACT 查询 1275 ms，连测两次后稳定 90 ms。**别拿第一次的数字下结论。**
9. **子代理默认读 IDE workspace 根目录，不是真实改动的 worktree。** 派出的 CodeReview 子代理读了 `C:\Users\Administrator\.qoder\worktree\quotehub\XukAmK`（旧代码），报告"看不到改动"，结论全部无效。取证方式：在两个目录分别 grep `requireProductionObservation`，D: 盘 3 次、C: 盘 0 次。**给子代理派活必须显式写死绝对路径，并对其结论做独立取证。**
10. **表名是 `infra_resource_catalog`**，不是 `infrastructure_resource_catalog`。查错名字时 `db_tool.py schema` 返回 `(no rows)` 而非报错，容易误判成"表不存在"。

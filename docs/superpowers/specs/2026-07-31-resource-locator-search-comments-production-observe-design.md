# 资源定位：检索模式、表与字段备注、生产只读观测

- 日期：2026-07-31
- 范围：`/infrastructure/resource-locator` 的检索能力、表结构备注展示、生产环境只读观测打通
- 状态：已与用户逐节确认，待转 writing-plans

## 1. 背景与问题

用户在实际使用资源定位板块时提出四个体验缺陷：

1. 表名检索只支持模糊包含，无法精确查找。
2. 表备注不展示。
3. 字段备注不展示。
4. 环境筛选只剩 qa / uat，生产消失；而资源定位的定位是"可以查找生产的资源，但只做观测者，不写入也不提供任何写入的凭证或者入口"。

### 1.1 检索现状

`InfrastructureResourceCatalogMapper.xml` 的 `SearchWhere` 片段（`selectGroupPage` 与 `countGroups` 共用）只有一个 contains 分支，只覆盖 `logical_resource_name` 与 `resource_name` 两列：

```xml
<if test="query.keywordLike != null and query.keywordLike != ''">
    and (logical_resource_name LIKE CONCAT('%', #{query.keywordLike}, '%') ESCAPE '\\'
         or resource_name LIKE CONCAT('%', #{query.keywordLike}, '%') ESCAPE '\\')
</if>
```

`InfrastructureResourceLocatorServiceImpl#normalizeQuery` 已经调用 `escapeLike()` 转义 `%` 与 `_`，且 MyBatis 全参数化。**不存在 SQL 注入问题**，本次不做"前端转义"类改动。

### 1.2 备注现状

表结构是**实时 JDBC 读取，不落库**：`DatabaseResourceScanner#tableMetadata` 通过 `resolver.withResolvedConnection(...)` 现场查 `information_schema`，结果直接组装成 `InfrastructureTableMetadataVO` 返回。因此**新增备注不需要任何 DDL**。

缺失位置：

- `MYSQL_TABLE_COLUMNS_SQL` / `POSTGRES_TABLE_COLUMNS_SQL` 各查 9 列，均无 comment。
- `readTableMetadata` 只执行 COLUMNS + INDEXES 两条查询，**没有任何表级查询**，所以表备注无处可取。
- `InfrastructureTableMetadataVO` 无 `tableComment`，`InfrastructureTableColumnVO` 无 `comment`。
- 前端"字段结构" tab 只有 name / type / constraints 三列。

### 1.3 生产环境消失的根因

`InfrastructureResourcePolicy#requireProductionAction` 中：

```java
if ((resourceType != InfrastructureResourceType.INSTANCE
        || action == InfrastructureCatalogAction.DEEP_SCAN)
        && !containsProduct(catalog().getProductionDeepScanProducts(), productType)) {
    throw error(SCOPE_FORBIDDEN);
}
```

`production-deep-scan-products` 默认为空 → prod 只剩 INSTANCE 类型可过 → `allowedCatalogScope` 内层循环全部抛 `SCOPE_FORBIDDEN` → `allowedTypes` 为空 → 整个 location 被丢弃 → `/options` 返回 `productionAvailable: false` → 前端不渲染 prod 筛选项。

同时第一道闸 `requireProductionAccess(hasView, hasConfig)` 要求 `view && config`，即"看生产"需要写权限，与"只做观测者"语义相反。

### 1.4 更深的阻塞：生产表根本进不了目录

即使放宽上述读门控也不够。生产的表**从来没有入库**，因为表级数据只能通过 NACOS provider 的只读连接串走 JDBC 采集，而 NACOS + prod 被四道硬闸封死：

| # | 位置 | 判据 | 后果 |
|---|---|---|---|
| 1 | `InfrastructureResourceScanScheduler` L92-95 | `"prod".equals(env) && providerType == NACOS` → `continue` | 定时扫描器自己跳过 |
| 2 | `NacosConnectionProvider#discoverSources` L68 | `policy.requireNacosEnvironment(scope.getEnvironment())` | 生产 NACOS 源永远发现不到 |
| 3 | `InfrastructureResourcePolicy#requireProductionLocation` L159-163 | NACOS provider 时调 `requireNacosEnvironment` | `detail` / `tableStructure` / `verify` / `consoleLink` 全拒 |
| 4 | `requireRefreshScope` L330-332 + `validRefreshLocationShape` L1600-1601 | NACOS + prod → 拒绝 | 手动 REFRESH 也扫不到 |

而 ALIYUN provider 这条路走不到表：`verificationSource()` 只对 NACOS provider 设置 `connectionLocator`，`tableMetadata()` 第一句就是 `if (source.getConnectionLocator() == null) throw requiredCredential()`。

**分工结论**：ALIYUN provider = 云 API 拿实例与库（不连库）；NACOS provider = 只读连接串 → JDBC 拿表与字段。表备注与字段备注只能来自后者。

## 2. 已确认的设计决策

| 议题 | 决策 |
|---|---|
| 精确匹配暴露方式 | 显式模式切换器（包含 / 精确 / 前缀） |
| 检索字段范围 | 现有两列 + `parent_path`；不加 `resource_key`；备注不参与检索 |
| 备注展示面 | 只在抽屉内展示；列表 8 列不变 |
| 数据库支持 | MySQL 与 PostgreSQL 都做 |
| 生产可见范围 | 与测试环境同等只读：可搜、可筛、可开抽屉看结构 |
| 生产门控判据 | 只读连接（`credentialMode == READ_ONLY_PREFIX`）**且**有效的 `PROVEN_OBSERVE_ONLY` 证明 |
| 生产打通方式 | 打通 NACOS 只读观测链路，按只读观测者收敛 |

## 3. 检索匹配模式

### 3.1 后端

- `InfrastructureResourceSearchRequest` 新增 `matchMode`，取值 `CONTAINS`（默认） / `EXACT` / `PREFIX`。非法值抛 `INVALID_REQUEST`。
- `NormalizedQuery` 需同时携带两个字段：
  - `keyword`：原文（EXACT 分支使用）
  - `keywordLike`：`escapeLike()` 转义后（CONTAINS / PREFIX 分支使用）
  - 理由：`=` 比较下 `%` 与 `_` 是字面量，若沿用转义后的值会破坏精确匹配。
- `normalizeQuery` 只在 CONTAINS / PREFIX 分支调用 `escapeLike()`；长度上限 `MAX_KEYWORD_LENGTH`、控制字符与 `isCredentialShaped` 校验对三种模式一致保留。

### 3.2 Mapper

改 `SearchWhere` 单一片段（`selectGroupPage` 与 `countGroups` 自动同步）。三分支各覆盖三列：

- `CONTAINS`：`LIKE CONCAT('%', #{query.keywordLike}, '%') ESCAPE '\\'`
- `PREFIX`：`LIKE CONCAT(#{query.keywordLike}, '%') ESCAPE '\\'`
- `EXACT`：`= #{query.keyword}`

三列为 `logical_resource_name`、`resource_name`、`parent_path`，以 `or` 连接。

`EXACT` 的大小写敏感性依赖 `infra_resource_catalog` 列的排序规则（主库 MySQL 默认不区分大小写），**不额外加 `BINARY` 或 `COLLATE`**，与现有 `LIKE` 分支行为保持一致。

`selectLogicalFamilyLocations` 不使用 keyword，不需改动。

### 3.3 前端

- `Space.Compact` 包裹 `Select`（模式）+ `Input.Search`（关键词）。
- 模式默认"包含"；切换模式立即触发重查（若关键词非空）。
- 模式值写入 URL query，便于链接分享与刷新保持。
- 三个模式的中文标签：包含 / 精确 / 前缀。

### 3.4 明确不做

不加正则匹配、不加多关键词、备注不参与检索。

## 4. 表备注与字段备注

### 4.1 新增 SQL 常量

`readTableMetadata` 目前没有表级查询，需新增两条常量并在其中各执行一次（抽屉由用户主动打开，多一次往返可接受）：

- `MYSQL_TABLE_COMMENT_SQL`：
  `SELECT table_comment FROM information_schema.tables WHERE table_type = 'BASE TABLE' AND table_schema = ? AND table_name = ? AND table_schema NOT IN ('information_schema','mysql','performance_schema','sys')`
- `POSTGRES_TABLE_COMMENT_SQL`：join `pg_catalog.pg_namespace` + `pg_catalog.pg_class` + `pg_catalog.pg_description`，取 `objsubid = 0` 的 `description`。

### 4.2 扩展现有 SQL 常量

- `MYSQL_TABLE_COLUMNS_SQL`：SELECT 列表尾部追加 `column_comment`（第 10 列）。
- `POSTGRES_TABLE_COLUMNS_SQL`：追加
  `LEFT JOIN pg_catalog.pg_namespace ns ON ns.nspname = columns.table_schema`
  `LEFT JOIN pg_catalog.pg_class cls ON cls.relname = columns.table_name AND cls.relnamespace = ns.oid`
  `LEFT JOIN pg_catalog.pg_description dsc ON dsc.objoid = cls.oid AND dsc.objsubid = columns.ordinal_position`
  并 SELECT `dsc.description`。

**不使用 `::regclass` 强制转换**：表不存在时会直接抛异常；走 `pg_catalog` join 与既有 `POSTGRES_INDEXES_SQL` 风格一致。

### 4.3 备注净化（DBA 自由文本，不可信）

统一流程：去 ISO 控制字符 → 截断 → 凭据形状检测。

- 表备注上限 512 字符，字段备注上限 256 字符。
- `InfrastructureSafeText.isCredentialShaped()` 命中时整体替换为 `[已屏蔽]`，不静默丢弃。
- MySQL 的空字符串 `''` 归一为 `null`。

### 4.4 VO 与前端

- `InfrastructureTableMetadataVO` 新增 `tableComment`；`InfrastructureTableColumnVO` 新增 `comment`。两者都是 Lombok `@Value`，需同步更新全参构造与 `immutableCopy`。
- 抽屉"定位概览"新增一行"表备注"，空值显示 `—`。
- 抽屉"字段结构" tab 新增第 4 列"备注"，超长使用 `Typography.Text ellipsis` + tooltip。
- 列表 8 列保持不变。

## 5. 生产只读观测打通

### 5.1 新增配置键（均 fail-closed）

```
quotehub.infrastructure.resource-catalog.production-observation-enabled=${QUOTEHUB_INFRA_PRODUCTION_OBSERVATION_ENABLED:false}
quotehub.infrastructure.resource-catalog.production-observation-products=${QUOTEHUB_INFRA_PRODUCTION_OBSERVATION_PRODUCTS:}
```

环境变量命名沿用既有 `QUOTEHUB_INFRA_PRODUCTION_*` 前缀约定。

对应 `InfrastructureProperties.ResourceCatalog` 新增 `productionObservationEnabled` 与 `productionObservationProducts`，后者的 setter 复用 `immutableList(...)` 模式。

### 5.2 Tier 1 · 配置级门控（无 IO）

`allowedCatalogScope` 每次 SEARCH / OPTIONS 都会调用，必须保持纯配置级、无 IO。

将 `requireProductionAccess(hasView, hasConfig)` 拆分为两个语义：

| 方法 | 权限要求 | 适用 action |
|---|---|---|
| `requireProductionObserve(hasView)` | 仅 `view` | OPTIONS / SEARCH / DETAIL / VERIFY |
| `requireProductionWrite(hasView, hasConfig)` | `view && config`（原语义不变） | REFRESH / DEEP_SCAN / CONSOLE_LINK |

`requireProductionAction` 按 action 分流：

- 观测类 action：校验 `production-observation-enabled` 为真，且 productType 在 `production-observation-products` 内。
- 写类 action：保持现状，校验 `production-deep-scan-products`。
- `LIVE_SEARCH`：prod 永久禁止，`requireLiveSearchEnvironment` 不变。

### 5.3 NACOS-prod 四道闸的处置

新增 `requireNacosObservationEnvironment(String environment)`：prod 时要求 `production-observation-enabled` 为真，否则抛原有的 `SOURCE_REGISTRATION_INVALID`；非 prod 行为与 `requireNacosEnvironment` 一致。

| 闸 | 处置 |
|---|---|
| `InfrastructureResourceScanScheduler` L92-95 | 删除 prod + NACOS 硬跳过，改由 policy 单点决定，避免两处规则打架 |
| `NacosConnectionProvider#discoverSources` L68 | 改调 `requireNacosObservationEnvironment` |
| `requireScheduledScan` L273-275 | 改调 `requireNacosObservationEnvironment` |
| `requireProductionLocation` L159-163 | 改调 `requireNacosObservationEnvironment` |
| `requireRefreshScope` L330-332 + `validRefreshLocationShape` L1600-1601 | **保留 prod 禁止**。手动 REFRESH 属主动触发扫描的写类动作；生产目录靠定时观测填充 |

前端对 prod 行的刷新按钮采用本模块既有模式：**可见但禁用 + title 说明**，文案为"生产资源由定时观测同步，不支持手动触发扫描"。

### 5.4 Tier 2 · 连库时门控

新增 `ProductionObservationGuard`（`service/infrastructure/security/`）：

```
requireObservationProof(resolved, credentialDomain):
    非 prod 环境                                    -> 放行
    credentialMode != READ_ONLY_PREFIX             -> READONLY_CREDENTIAL_REQUIRED
    currentProof 非 PROVEN_OBSERVE_ONLY 或已过期    -> READONLY_VERIFICATION_FAILED
```

- proof 通过 `PermissionProofService#currentProof(connectionId, credentialDomain, clock.instant())` 获取。该方法本身对存储不可用、未验证、已过期均 fail-closed。
- 调用点：`DatabaseResourceScanner` 三处 `withResolvedConnection` 回调内、**`openConnection` 之前**（只查 proof 表，不需要 JDBC 连接）：`tableMetadata()`、`scan()`、`verify()`。

**为什么必须两层**：`connectionId` 是 `digest(sourceKey, instanceName, namespace, configFormat, category, productType)`，只有 resolve 连接后才拿得到。若把 proof 检查塞进 `allowedCatalogScope`，每次搜索都要为所有 location 解析 Nacos 连接，并把目录浏览耦合到 Nacos 可用性。

## 6. 证明失效的体验

Tier 1 是配置级，Tier 2 才知道 proof 状态。这个分层恰好带来正确的体验：

- **prod 筛选项一旦配置开启就始终出现**，能搜到、能筛、能看列表行，不会某天突然消失。
- 只有真正点开表结构（Tier 2）才可能失败，且失败原因明确。复用 `resourceLocatorView.ts` 中已有的中文映射 `READONLY_CREDENTIAL_REQUIRED` 与 `READONLY_VERIFICATION_FAILED`，仅把 hint 改为指向连接中心。
- "字段结构" tab 失败时**不显示空表**，显示 `Alert` + 原因 + "前往连接中心验证只读凭据"的说明文字。该文字是纯指引，**不是可点击的写入入口**。
- prod 行在列表与抽屉内带 `Tag`："只读观测"。

**`/options` 契约不需要新字段**：现有 `productionAvailable` 会在 Tier 1 配置开启后自动翻转为 `true`（因为 `allowedCatalogScope` 不再把 prod location 整体丢弃），前端据此渲染 prod 筛选项。Tier 2 的 proof 状态不进入 `/options`，只在真正连库的响应里以错误码形式返回。

## 7. 边界声明：生产不放宽的部分

1. `REVEAL_SECRET` / `COPY_CONNECTION` / `EXPORT_CREDENTIALS`：连接中心已禁，不动。
2. `LIVE_SEARCH` 实时搜索：`requireLiveSearchEnvironment` 对 prod 的禁令保留。
3. NACOS provider 的手动 `REFRESH`：`validRefreshLocationShape` 对 NACOS + prod 返回 `false`，保持禁止。ALIYUN provider 的 prod `REFRESH` / `DEEP_SCAN` **不是全禁**，而是维持现状——需要 `view && config` 且 productType 在 `production-deep-scan-products` 内（默认为空，因此实际默认不可用）。本次不放宽这条。
4. Nacos 坐标（`namespaceId` / `group` / `dataId`）不下发前端。
5. `CONSOLE_LINK` 仍要求 `view && config`。
6. 连库只使用 `roHost` / `roUser` / `ro_passwd`；`prepareReadOnlySession` 已设置只读会话。
7. 不新增任何写接口，不新增任何凭据来源。

## 8. 验证

### 8.1 后端 JUnit

- matchMode 三分支生成的 SQL 与绑定参数。
- EXACT 模式下 `%` 与 `_` 按字面量匹配。
- 表备注与字段备注的解析、控制字符剥离、长度截断。
- 凭据形状备注被替换为 `[已屏蔽]`。
- MySQL 空备注归一为 `null`。
- Tier 1：`production-observation-enabled` 与 `production-observation-products` 的开关矩阵。
- Tier 2：`PROOF_NOT_ATTEMPTED` / `PROOF_EXPIRED` / `PROOF_STORE_UNAVAILABLE` / `PRODUCT_PROOF_UNSUPPORTED` / `PROOF_EVALUATOR_MISSING` 五种 reason 全部 fail-closed。
- prod 仍禁 `LIVE_SEARCH`；NACOS + prod 的手动 `REFRESH` 仍被 `validRefreshLocationShape` 拒绝；ALIYUN prod 的 `REFRESH` / `DEEP_SCAN` 仍需 `view && config` 且命中 `production-deep-scan-products`。

### 8.2 前端 node --test

- 模式切换器状态与 URL query 同步。
- 备注列渲染与超长截断。
- prod 筛选项可见性随 `/options` 响应变化。
- 失败原因到中文文案的映射。

### 8.3 门禁

在 `frontend` 目录：`npx tsc -p tsconfig.app.json --noEmit`、`node --test --test-reporter=tap "tests/*.test.ts"`、`npm run build`。
在 `backend` 目录按类定向执行，避免全量回归耗时：`mvn -o -q -Dtest=<TestClass> -DfailIfNoTests=false test`。

### 8.4 浏览器验证

勾选 prod 筛选 → 切精确模式搜一个表名 → 打开抽屉查看表备注与字段备注 → 断言 `window.scrollY === 0`、左侧菜单与顶栏无位移、`.ant-table-body` 存在且 `overflow-y` 为 `scroll` 或 `auto`。

## 9. 运维前提与风险

### 9.1 生产 Nacos 连接配置的 dataId 命名约束

`InfrastructureConnectionPolicy#requireConnectionDataId` 对**所有** credential domain 无条件执行 `PRODUCTION_TOKEN` 正则拦截：

```
(^|[^a-z0-9])(prd|prod|production)[0-9]*([^a-z0-9]|$)
```

因此生产 Nacos 连接配置的 dataId **不能包含** `prod` / `prd` / `production` 字样，prod 语义只能由 namespace 或环境登记承载。

**该拦截不在本次改动范围内**：它是"不给生产写入凭证"这条底线的组成部分。若现有命名未避开这三个词，需先调整配置命名，代码改动无法绕过。**此项待用户确认，未确认前视为未满足。**

### 9.2 生产连接必须先在连接中心验证过一次

`PermissionProofService#proveAndStore` 只在连通性验证成功后写入 proof。因此生产资源必须先在连接中心成功验证一次，资源定位才能查看表结构。这是 Tier 2 的设计前置，不是缺陷。

### 9.3 生产目录的填充时延

生产禁用手动 REFRESH，目录只靠定时扫描填充，默认 `scan-fixed-delay-millis` 为 300000（5 分钟）。首次开启观测后需等待一个扫描周期才能看到生产资源。

## 10. 跨轮遗留（不属于本设计范围）

- L2（同名表所在库）：代码完成、后端 JUnit 通过，缺真实数据证据，需重启后端补验。
- L8（术语双轨）/ L9（实时搜索可发现化）：代码完成、门禁全绿，需重新登录后浏览器验证。

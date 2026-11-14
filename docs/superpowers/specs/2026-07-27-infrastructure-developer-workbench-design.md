# 基础设施开发者工作台设计

## 1. 背景

QuoteHub 已具备从受控 Nacos/MSE 来源发现数据库、缓存、搜索和消息组件连接的基础能力，并已实现安全列表、单条秘密显示/复制、资源检索和部分真实 Provider 扫描。

当前连接页面仍偏向“扫描结果列表”，尚未形成开发人员和运维人员可直接使用的完整工作台：

- 列表缺少环境、Provider、Nacos 服务地址、Namespace ID、架构类型、连接能力和真实验证状态。
- Nacos 来源仅显示实例名称时，用户无法直接复制本地开发所需的 `server-addr`。
- 解析成功、网络可达、认证成功和权限可用没有被明确区分，容易出现裸露的 `Unknown` 或误导性的“可连接”。
- 刷新过程只有统一 Loading，无法判断正在发现来源、读取配置、解析内容还是建立快照。
- 单条秘密显示/复制已具备安全基础，但缺少跨筛选批量选择、权限预检、模板生成、流式导出和部分失败回执。
- 缺少 Spring Boot 2.3.12、Properties、Nacos、JDBC、Python 和开发工具导入模板。
- 测试环境与生产环境的能力边界需要由后端统一执行，不能依赖前端隐藏按钮。

本设计将连接页面升级为“基础设施开发者工作台”，让用户完成从资源发现、来源判断、连接验证到本地接入和审计追踪的闭环。

## 2. 已确认决策

### 2.1 主视图

采用“高密度表格主视图 + 按需详情抽屉”：

- 表格承担扫描、筛选、对比、跨页选择和批量操作。
- 详情抽屉承担完整来源坐标、安全字段、接入模板、诊断和审计记录。
- 不采用常驻主从分栏，避免 379 条以上连接在桌面端失去横向对比空间。

### 2.2 批量导出架构

采用“后端模板注册中心 + 导出预检 + HTTP 流式下载 + 共享 WebSocket 增量进度”：

- 前端不拼接包含秘密的模板。
- 后端预检每条连接的权限、格式兼容性和安全级别。
- 导出使用 `ZipOutputStream` 直接写 HTTP 响应，不在服务器磁盘生成临时文件。
- 刷新、验证、预检和导出进度复用现有 `/ws/events`，不创建第二条 WebSocket。

### 2.3 A+B 安全边界

- `dev`、`qa`、`uat`：具有 `infra:connection:config` 权限时，可批量显示、复制或导出权限范围内的凭据。
- `prod` 普通资源：批量操作仅导出安全元数据、控制台入口、Nacos 坐标和无密码模板。
- `prod` 已批准只读资源：来源被显式批准、只读能力可证明且用户完成二次确认时，可单条或批量导出只读凭据。
- `prod` 写权限或权限未知资源：秘密永不显示、复制或导出；权限未知按写权限处理。
- 所有秘密操作逐条重新读取来源、逐条审计、短时返回，不从列表缓存读取秘密。

### 2.4 Spring Boot 版本

Spring Boot `2.3.12.RELEASE` 是正式支持档位：

- 默认输出 `bootstrap.properties` 和 `application-dev.properties`。
- 对应 Spring Cloud Hoxton 与 Spring Cloud Alibaba `2.2.x` 模板族。
- 支持 Nacos 配置中心、服务发现或两者组合。
- 支持 `extension-configs`、Group、Namespace ID、Properties Data ID 和刷新选项。
- YAML 作为可选格式保留；Spring Boot 2.4+ 另提供 Config Import 模板，不与 2.3.12 混用。

## 3. 目标与非目标

### 3.1 目标

1. 让用户在表格中直接理解连接来自哪里、属于什么环境、能否连接、能做什么。
2. 让开发人员一键获得 Nacos 坐标、Spring Boot 配置、语言连接片段和经过验证的工具导入材料。
3. 让批量操作在选择、预检、确认、生成、下载和回执各阶段都可观察、可取消、可审计。
4. 让测试环境方便开发，同时保证生产写权限凭据永不离开后端受控作用域。
5. 用低并发、只读探测提供真实连接事实，不以解析结果冒充可达性。
6. 保持现有列表、Resolver、Parser、秘密策略和共享 WebSocket 架构，避免无关重构。

### 3.2 非目标

- 不以本需求名义改造 QuoteHub 的全局应用壳、系统管理、FeedX、Broker、Exchange、Excel、GitLab、DM 同步、巡检、模块管理、运营导出或其他业务页面；只复用它们已有的主题、权限、请求和共享 WebSocket 基础能力。
- 不提供数据库写入、建表、数据修改或 DDL 执行能力。
- 不提供 Redis 写命令、Kafka/RocketMQ 发消息或 Topic/Consumer 创建能力。
- 不提供 Elasticsearch 索引写入或集群配置修改能力。
- 不伪造 Navicat 等客户端的本地加密密码文件。
- 不承诺未经真实导入回归的 DataGrip、DBeaver、Redis 或 Elasticsearch 工具格式。
- 不在本阶段改造资源定位页的全部扫描架构；仅复用其 Provider 和只读扫描能力。
- 不创建新的 WebSocket 连接或第二套连接缓存。

## 4. 页面信息架构

### 4.1 页面头部

页面头部显示：

- 最近成功刷新时间。
- 当前快照版本和有效期。
- 已配置来源数、可用来源数和降级来源数。
- “刷新全部来源”主操作。
- 刷新进行中时的取消入口。

刷新不会遮挡整页。进行中继续展示上一次成功快照，并明确标记“正在刷新，当前显示旧快照”。

### 4.2 KPI 区

KPI 只展示可操作的事实：

- 全部连接。
- 可直接接入。
- 仅安全元数据。
- 需要适配。
- 可读写。
- 生产已批准只读。
- 网络不可达。
- 尚未执行真实验证。

KPI 可作为快捷筛选入口，但不会改变已经确认的批量选择集合。

### 4.3 筛选区

支持以下组合筛选：

- 关键词：连接名、实例名、Nacos 服务地址、Namespace ID、Group、Data ID、目标端点、账号摘要。
- 环境：`dev`、`qa`、`uat`、`prod`。
- Provider：阿里云、Nacos/MSE、自建，以及后端实际返回的其他 Provider。
- 架构：数据库、缓存、搜索、消息。
- 产品：MySQL、PostgreSQL、RDS、PolarDB、Redis、Elasticsearch、Kafka、RocketMQ。
- 访问模式：读写、只读、仅查询、仅安全元数据、受策略限制。
- 解析状态、连接状态和新鲜度状态。
- 支持的模板或导出格式。

筛选项来自后端 `InfrastructureConnectionOptionsVO`，前端不维护重复枚举事实。

### 4.4 表格列

| 列 | 内容 |
|---|---|
| 选择 | 当前页选择、半选和批量选择入口 |
| 环境 | 环境标签和旧快照状态 |
| Provider | 云或来源类型、区域 |
| 产品 | MySQL、Redis、Elasticsearch、Kafka 等产品类型 |
| 连接名称 | 配置显示名 |
| 架构 | 数据库、缓存、搜索、消息队列等架构分类 |
| Nacos 实例 | 实例名和可复制的安全服务地址 |
| Namespace | Namespace 名称和 ID，单行省略并支持完整提示 |
| Group | Nacos Group |
| Data ID | 配置 Data ID 和格式 |
| 安全端点 | 不含凭据的目标连接端点 |
| 账号 | 可安全展示的账号摘要；未加载或不可用时展示明确原因 |
| 凭据状态 | 可显示/复制、未解析、仅元数据、策略禁止、旧快照或权限不足 |
| 权限 | 读写、只读、仅查询、仅元数据或受限 |
| 解析状态 | 解析结果和安全原因 |
| 验证状态 | 真实连接状态、最近验证时间和耗时 |
| 操作 | 查看详情、受控显示/复制、单条模板、审批导出和诊断 |

表格继续使用内部纵向滚动，`window.scrollY` 必须保持为 `0`；左侧菜单、顶部栏和 tab 栏不得随数据滚动。

Namespace、Group、Data ID、端点和账号是开发调试的高频字段，禁止再次合并为多行“大杂烩列”。表格允许横向滚动，不能通过压缩、隐藏或堆叠这些字段来伪造紧凑感。

### 4.5 详情抽屉

详情抽屉分为四个 tab：

1. Spring Boot / Nacos。
2. 数据库和中间件客户端。
3. 语言与框架。
4. 源配置、诊断和审计。

抽屉中的秘密默认脱敏。显示、复制和下载分别触发独立操作与审计，不因为抽屉已打开而延长秘密生命周期。

## 5. 批量选择模型

批量选择支持两种模式：

```text
EXPLICIT_IDS
FILTER_ALL + filter + excludedIds
```

### 5.1 显式选择

- 用户逐条或按当前页选择。
- 前端只提交 `connectionId` 集合，不提交环境、端点、权限或秘密状态。
- 后端根据当前快照重新解析每个 ID，并校验定位信息和防篡改摘要。

### 5.2 全筛选结果选择

- 当前页全选后，页面明确提供“选择全部 N 条匹配结果”。
- 选择后记录当时的 filter 与 snapshotVersion。
- 用户可以排除个别记录，排除项写入 `excludedIds`。
- 筛选条件变化不会静默扩大原选择集合；用户必须重新确认新的筛选结果。
- 快照版本变化后，导出前必须重新预检，防止用户看到的记录与实际导出记录不一致。

### 5.3 批量操作栏

选择后显示固定批量操作栏：

- 已选择数量。
- 环境和产品分布。
- 已排除数量。
- 导出安全元数据。
- 生成接入模板。
- 复制 Nacos 坐标。
- 权限与格式预检。
- 清空选择。

## 6. 安全元数据与列表契约

现有 `InfrastructureConnectionVO` 保持扁平结构，新增字段以降低前后端迁移风险：

| 字段 | 含义 |
|---|---|
| `environment` | 规范化环境 |
| `providerType` | 来源 Provider |
| `nacosServerAddress` | 安全 Nacos 服务地址，不含账号密码 |
| `namespaceId` | 用于客户端配置的 Namespace ID |
| `namespaceName` | 面向用户的显示名称 |
| `architectureType` | DATABASE/CACHE/SEARCH/MESSAGING |
| `accessMode` | READ_WRITE/READ_ONLY/QUERY_ONLY/METADATA_ONLY/RESTRICTED |
| `connectivityStatus` | 真实验证状态 |
| `reasonCode` | 状态原因码 |
| `lastVerifiedAt` | 最近验证时间 |
| `latencyMs` | 最近验证耗时 |
| `snapshotVersion` | 当前记录所属快照版本 |
| `sourceUpdatedAt` | 来源最近成功读取时间 |
| `stale` | 是否来自旧快照 |
| `allowedExportFormats` | 后端计算的可导出格式 |
| `allowedActions` | 后端计算的安全操作集合 |

现有字段继续保留，避免一次性破坏前端和测试：

- `connectionId`
- `regionId`
- `instanceId` / `instanceName`
- `namespace`
- `group` / `dataId` / `configFormat`
- `category` / `productType`
- `displayName`
- `endpointSummary` / `principalSummary`
- `secretState` / `parseStatus` / `warning`
- `detailFields`
- `allowedRevealFields` / `allowedCopyFormats`

`namespace` 在迁移期保持兼容，但新 UI 使用 `namespaceId` 和 `namespaceName`，不再让一个字段同时承担机器 ID 与显示名。

### 6.1 Options 契约

`InfrastructureConnectionOptionsVO` 增加：

- `environments`
- `providerTypes`
- `architectureTypes`
- `accessModes`
- `connectivityStatuses`
- `exportFormats`

### 6.2 列表安全要求

- 列表、Options、KPI、进度和缓存中不得出现秘密值。
- `endpointSummary` 不得包含 `user:password@host` 形式的 authority。
- `detailFields` 只允许安全字段；秘密字段必须继续通过受控 Resolver 读取。
- `toString()`、异常消息、审计日志和应用日志不得包含解析后的秘密。
- HTTP 列表和秘密响应继续设置 `Cache-Control: no-store` 与 `Pragma: no-cache`。

## 7. 来源元数据补齐

新增 `SourceMetadataEnricher`，从 `InfrastructureProperties.NacosDataPlaneInstance` 等受信配置中补齐：

- `environment`
- `providerType`
- `regionId`
- `instanceId`
- `instanceName`
- `nacosServerAddress`
- `namespaceId`
- `namespaceName`

补齐规则：

1. 使用当前 `SourceLocator` 的实例、区域和 Namespace 坐标匹配受信配置。
2. 不根据实例显示名称、Data ID 或字符串前缀猜测服务地址和环境。
3. 无法唯一匹配时保留安全原始坐标，并返回明确 `reasonCode`，不显示裸露的 `Unknown`。
4. 生产来源仍必须通过现有生产 allowlist；元数据补齐不能绕过来源策略。

## 8. 刷新与快照

### 8.1 五阶段刷新

1. `DISCOVER_SOURCES`：发现允许的来源。
2. `LOAD_COORDINATES`：读取实例、Namespace、Group 和 Data ID。
3. `READ_CONTENT`：按环境策略安全读取配置内容。
4. `PARSE_AND_CLASSIFY`：解析连接并计算能力。
5. `BUILD_SNAPSHOT`：建立不可变安全快照并原子切换。

### 8.2 进度要求

每条进度消息包含：

- `requestId`
- `jobId`
- `stage`
- `status`
- `completed`
- `total`
- `sourceKey`
- `sourceDisplayName`
- `elapsedMs`
- `reasonCode`
- 安全文案

进度消息只发送增量，不发送持续增长的完整连接列表。

### 8.3 降级行为

- 刷新期间继续使用最近成功快照。
- 单个来源失败时，其他来源可以完成并建立新快照；失败来源保留其最近成功数据并标记 `stale=true`。
- 所有来源均失败时，不覆盖旧快照。
- 页面同时展示最近尝试时间和最近成功时间。
- 用户取消刷新后停止未开始的来源任务，正在执行的任务在安全边界处结束。

## 9. 真实连接验证

### 9.1 状态模型

`connectivityStatus` 使用以下状态：

- `NOT_VERIFIED`
- `VERIFYING`
- `REACHABLE`
- `AUTH_FAILED`
- `PERMISSION_LIMITED`
- `UNREACHABLE`
- `POLICY_BLOCKED`
- `UNSUPPORTED`

每个非成功状态必须携带 `reasonCode` 和安全说明。页面不得只显示 `Unknown`。

### 9.2 只读验证器

| 产品 | 验证方式 | 禁止动作 |
|---|---|---|
| MySQL/RDS/PolarDB MySQL | TCP/协议握手、认证、`SELECT 1` | DDL、DML、事务写入 |
| PostgreSQL/PolarDB PostgreSQL | 连接、认证、`SELECT 1` | DDL、DML |
| Redis | 连接、认证、`PING` | SET、DEL、脚本写入 |
| Elasticsearch | 安全的根信息、允许范围内的只读索引/别名查询 | 索引写入、集群配置 |
| Kafka | Broker 和 Topic/Consumer Group 元数据查询 | 生产消息、创建/删除 Topic |
| RocketMQ | NameServer/Broker 路由、Topic/Consumer Group 查询 | 发送消息、创建/删除资源 |

默认最大并发为 `2`，每次验证使用短连接、短超时和有界队列；不进行无上限重试。生产只验证已批准的查询身份或只读身份。

解析成功不自动写入 `REACHABLE`；只有真实探测成功才能标记可达。

## 10. 模板注册中心

模板键为：

```text
productType + stack + stackVersion + outputFormat + credentialMode
```

每个渲染器声明：

- 支持的产品。
- 支持的访问模式。
- 是否需要秘密。
- 输出文件名和 MIME 类型。
- 是否支持批量导出。
- 安全字段和秘密字段需求。
- 兼容性测试版本。

模板渲染器不能直接读取缓存中的秘密。批量服务通过 Resolver 在单条受控作用域内解析连接，将需要的数据传给渲染器，写出后立即清理。

### 10.1 Spring Boot 2.3.12 Properties

正式模板输出：

```text
bootstrap.properties
application-dev.properties
connection-manifest.json
```

`bootstrap.properties` 支持：

- `spring.application.name`
- `spring.profiles.active`
- `spring.cloud.bootstrap.enabled`
- Nacos config/discovery server address
- Namespace ID
- Group
- `file-extension=properties`
- 一个或多个 `extension-configs`
- `refresh=true/false`
- Nacos 用户名和密码环境变量占位符

`application-dev.properties` 支持直接连接目标中间件，并默认使用环境变量占位符。测试环境在权限允许时可以选择生成短时明文包；生产写权限永远只能生成占位符。

实现时必须使用模板快照测试锁定 Spring Boot 2.3.12、Hoxton 和 Spring Cloud Alibaba 2.2.x 的属性键，不能把 2.4+ Config Import 语法混入该模板。

### 10.2 其他模板

- Spring Boot 2.4+ Properties/YAML/Config Import。
- JDBC URL 与 datasource Properties/YAML。
- Python SQLAlchemy、Redis、Elasticsearch、Kafka 客户端配置。
- Node.js 环境变量和 JSON。
- Redis URI、Kafka properties、RocketMQ client properties。
- 安全 Nacos 坐标清单。

### 10.3 目标工具选择

单条和批量导出都必须先选择目标工具或开发框架，不再使用无上下文的泛化“导出”按钮。选择器按“框架配置、语言客户端、数据库工具、缓存/搜索工具、消息客户端、安全清单”分组，并同时展示兼容级别。

- 单条详情根据当前连接产品优先展示适用模板，同时允许查看不兼容原因。
- 批量选择允许选择一个或多个目标；预检按连接逐条判断产品、格式、权限、快照和凭据边界。
- 混合产品批次不静默生成错误格式。不兼容记录进入 `FORMAT_UNSUPPORTED`，在预检中按产品和原因聚合。
- `NATIVE_TEMPLATE` 与 `VALIDATED_IMPORT` 可以下载；`ASSISTED_COPY` 必须明确标为“辅助复制”，不能伪装为一键导入文件。
- 测试环境可在权限范围内选择短时凭据；生产只允许后端再次确认的只读能力，写权限或未知权限记录只能输出安全元数据或环境变量占位符。

### 10.4 唯一基础设施与本地调试方案

连接中心同时维护两种视角：

- **配置引用**：保留 Nacos 实例、Namespace、Group、Data ID，用于追溯一条连接被哪些配置引用。
- **唯一基础设施**：面向本地开发工具和客户端导入，按安全逻辑身份合并重复引用。

默认去重键采用保守口径：产品类型、规范化安全端点、逻辑库/Namespace、账号摘要和访问模式。来源实例、Group 和 Data ID 不参与唯一身份，但必须作为引用列表保留。同端点不同逻辑库、不同账号或不同读写边界不能合并。

批量预检必须展示：配置引用数、唯一连接数、重复引用数、冲突数和最终可导出数。默认导出唯一连接；用户可切回“按配置引用导出”用于排查，但页面必须明确说明会产生重复连接。

“本地调试方案”允许选择主 Provider。对于同一逻辑连接存在多 Provider 候选时，优先选择目标 Provider；其他 Provider 保留为备选和差异对照。系统不得仅凭产品名称猜测跨云等价关系：没有足够安全字段建立逻辑身份时进入冲突列表，由用户在预检中选择，不静默覆盖。

## 11. 工具兼容级别

工具格式分为四级：

| 级别 | 含义 |
|---|---|
| `NATIVE_TEMPLATE` | 平台原生文本模板，可直接消费 |
| `VALIDATED_IMPORT` | 已在指定工具版本执行真实导入回归 |
| `ASSISTED_COPY` | 提供字段映射、URI 和审计复制，不伪装为可导入文件 |
| `UNSUPPORTED` | 当前不能可靠交付 |

DataGrip 和 DBeaver 只有在对应版本的导入格式通过回归后才开放 `VALIDATED_IMPORT`。Navicat 的密码配置依赖本地加密存储，默认使用 `ASSISTED_COPY`，不生成伪造的加密密码文件。

## 12. 批量预检与流式导出

### 12.1 预检请求

预检输入：

- `requestId`
- `selectionMode`
- `connectionIds` 或 `filter + excludedIds`
- `snapshotVersion`
- `formats`
- 是否请求包含凭据

预检输出按记录分类：

- 可导出凭据和模板。
- 仅安全元数据。
- 生产只读，需要二次确认。
- 格式不兼容。
- 解析失败。
- 权限不足。
- 数据已变化，需要重新选择或预检。

预检不返回秘密。

### 12.2 二次确认令牌

`confirmationToken`：

- 短时有效。
- 绑定当前用户、选择摘要、快照版本、格式、是否包含生产只读和过期时间。
- 不包含密码、Token、连接串或配置正文。
- 导出时仍重新执行权限、来源和只读策略，不把令牌当作永久授权。

### 12.3 流式导出

`POST /api/infrastructure/connections/export`：

1. 在发送响应头前完成请求、权限、令牌和选择集合校验。
2. 设置 attachment、`Cache-Control: no-store` 和 `Pragma: no-cache`。
3. 使用 `ZipOutputStream` 直接写响应。
4. 逐条通过 Resolver 重新读取来源。
5. 在受控作用域内渲染允许的模板。
6. 写完单条记录后立即清空秘密；失败也必须在 `finally` 清理。
7. 单条失败记录到安全 manifest，不中断其他记录。
8. 客户端取消请求时停止后续记录并写取消审计。

导出包结构：

```text
quotehub-infrastructure-export.zip
├─ manifest.json
├─ nacos/
├─ applications/
├─ tools/
└─ secrets/
```

`manifest.json` 记录连接标识、环境、产品、格式、成功/失败、原因码和审计编号，不记录秘密。`secrets/` 仅在策略允许且用户明确选择时存在；生产写权限记录永远不会进入该目录。

## 13. WebSocket 协议

新增事件：

- `INFRA_CONNECTION_REQUEST`
- `INFRA_CONNECTION_RESPONSE`
- `INFRA_CONNECTION_PROGRESS`
- `INFRA_CONNECTION_UPDATED`

`INFRA_CONNECTION_REQUEST` 的 action：

- `REFRESH`
- `VERIFY`
- `EXPORT_PREFLIGHT`
- `CANCEL_JOB`

统一 data 信封：

```json
{
  "requestId": "客户端唯一请求 ID",
  "action": "REFRESH",
  "payload": {}
}
```

响应必须回传同一 `requestId`，并包含 `success`、`payload`、`error`。进度使用 `jobId` 关联长任务。

前端 `requestUserEvent()` 最小扩展为可传 request type；连接管理、重连、pending request 和订阅逻辑继续复用现有实现。

每条 WebSocket action 重新验证：

- 登录会话。
- token 黑名单。
- 用户状态。
- `infra:connection:view` 或 `infra:connection:config`。
- 数据范围、来源 allowlist 和环境策略。

WebSocket 写或高风险动作显式写 `SysAuditLog`，method 使用 `WS`，url 使用 `/ws/events#<ACTION>`。

## 14. 权限与生产策略

本设计复用当前权限：

- `infra:connection:view`：安全列表、来源状态、模板安全预览和允许范围内的刷新信息。
- `infra:connection:config`：显示/复制秘密、真实验证、批量预检和导出。

不在本设计阶段新增菜单权限 SQL。若实施时需要细分按钮权限，必须先执行 `py scripts/export_menu_context.py --compact` 获取实时菜单和角色上下文，再单独设计增量 SQL。

生产只读批量导出必须同时满足：

1. 来源位于生产 allowlist。
2. 产品位于生产允许产品集合。
3. 连接能力由后端明确标记为已批准只读，不能只根据字段名或账号名称猜测。
4. 用户具有 `infra:connection:config`。
5. 用户完成明确的生产二次确认。
6. confirmationToken 有效且绑定当前选择摘要。
7. 导出时再次解析并验证访问模式。

任一条件不满足时降级为安全元数据导出或拒绝，不返回秘密。

## 15. 诊断与错误模型

安全原因码至少包括：

- `SOURCE_UNREACHABLE`
- `SOURCE_ACCESS_DENIED`
- `NAMESPACE_NOT_FOUND`
- `DATA_ID_READ_FAILED`
- `UNSUPPORTED_LAYOUT`
- `REQUIRED_FIELDS_MISSING`
- `TARGET_UNREACHABLE`
- `AUTH_FAILED`
- `AUTH_PERMISSION_LIMITED`
- `PRODUCTION_SECRET_BLOCKED`
- `EXPORT_FORMAT_UNSUPPORTED`
- `SNAPSHOT_CHANGED`
- `JOB_CANCELLED`
- `JOB_TIMEOUT`

错误说明必须：

- 面向用户描述可执行事实。
- 不包含真实密码、Token、AccessKey、完整秘密连接串或配置正文。
- 提供允许的下一步动作，例如重新读取、重新验证、查看安全样本、查看权限范围、打开控制台或生成无密码模板。

测试环境查看源配置时默认脱敏；显示敏感字段仍走现有短时、逐次审计路径。生产只展示安全字段名、类型、解析状态和允许的查询能力。

## 16. 审计

每次显示、复制、验证、预检、导出和取消记录：

- 用户 ID 和用户名。
- requestId/jobId。
- action。
- 连接 ID 或批量选择摘要。
- 环境和产品分布。
- 目标格式。
- 是否涉及生产只读。
- 成功、降级、排除和失败数量。
- 安全原因码。
- 审计回执编号。
- 耗时。

审计不得记录：

- 密码或 Token。
- AccessKey。
- 带凭据的连接串。
- 完整配置正文。
- 导出 ZIP 内容。

## 17. 前端组件边界

保持 `ConnectionsPage` 为页面编排入口，但把可测试逻辑拆为小单元：

- `connectionSelection.ts`：选择模式、全筛选、排除项和快照变化处理。
- `connectionProgress.ts`：刷新/验证/导出增量进度 reducer。
- `connectionCapabilities.ts`：后端状态到展示文案和可用操作映射。
- `connectionTemplateView.ts`：模板目标、兼容级别和预检结果展示。
- 现有 `connectionSecretActions.ts`：继续负责单条秘密短时显示/复制，并扩展批量操作后的清理行为。

页面样式继续使用 QuoteHub CSS 变量和 `.page-panel`、`.toolbar` 等既有模式，不硬编码产品主题颜色。表格必须同时设置 `scroll.x` 和动态 `scroll.y`。

## 18. 后端组件边界

在现有服务上新增最小必要职责：

- `InfrastructureConnectionCoordinator`：刷新、验证、预检、取消和进度编排。
- `InfrastructureSourceMetadataEnricher`：安全来源元数据补齐。
- `InfrastructureConnectionCapabilityClassifier`：能力与状态计算。
- `InfrastructureConnectionTemplateRegistry`：模板注册和选择。
- `InfrastructureConnectionTemplateRenderer`：单个格式渲染接口。
- `InfrastructureConnectionVerificationRegistry`：产品到验证器映射。
- `InfrastructureConnectionVerifier`：单产品只读验证接口。
- `InfrastructureBatchExportService`：预检和流式导出。
- `InfrastructureConnectionAuditService`：统一生成安全审计回执。

不把全部逻辑继续堆入 `InfrastructureConnectionServiceImpl` 或 `UserEventWebSocketHandler`。WebSocket Handler 只负责信封解析、会话与权限入口、调用协调器、回执和广播。

## 19. 测试策略

### 19.1 单元测试

- SourceMetadataEnricher 唯一匹配、缺失、歧义和生产 allowlist。
- VO 新字段、Options 和缓存仍保持秘密为空。
- A+B 安全策略全矩阵。
- Spring Boot 2.3.12 Properties 模板快照。
- 2.3.12 与 2.4+ 模板不会混用属性键。
- 批量显式选择、全筛选选择、排除项和快照变化。
- 预检分类、格式兼容和生产二次确认。
- 每个只读验证器只调用允许操作。

### 19.2 后端集成测试

- HTTP 列表、秘密和导出响应的 no-store 头。
- WebSocket 每条 action 重新鉴权并回传 requestId。
- 进度为增量消息，不发送完整列表和秘密。
- 流式 ZIP 可解压、manifest 正确、部分失败可用。
- 取消和超时停止剩余工作。
- 旧快照降级和原子切换。
- 日志、异常、审计和 `toString()` 不含秘密。

### 19.3 前端测试

- 选择 reducer。
- 进度 reducer 和乱序/重复消息处理。
- 权限、状态和格式显示。
- 2.3.12 Properties 选项。
- 预检分类和生产二次确认。
- 秘密到期、关闭抽屉、刷新和导出完成后的清理。

### 19.4 浏览器 E2E

- 真实表格字段和内部滚动。
- 关键词和多维筛选。
- 当前页选择、全筛选选择、排除和清空。
- 刷新阶段进度、取消和完成后的快照更新。
- 单条和批量模板预览。
- 生产只读二次确认与生产写权限阻断。
- 导出部分失败回执。
- 四主题与窄屏布局无重叠。
- `window.scrollY === 0`，表格 body 内滚动。

### 19.5 真实 Provider 验收

在 `dev` profile 下使用本机已配置的真实 Provider 凭据执行：

- 读取已允许的真实 Nacos/MSE 来源。
- 验证安全 Nacos 服务地址、Namespace ID、Group 和 Data ID 与来源一致。
- 对测试环境执行并发不超过 `2` 的只读连接验证。
- 对生产仅执行允许的安全元数据和已批准只读查询验证。
- 生成真实 Spring Boot 2.3.12 Properties 配置包，并验证文件结构和属性键。
- 对标记为 `VALIDATED_IMPORT` 的工具格式执行真实导入回归；未验证格式不得显示为原生导入。
- 通过浏览器完成从筛选、选择、预检、确认、进度到下载和审计回执的完整流程。

真实验收不得打印、截图或记录秘密值。

## 20. 实施顺序

按串行、可验证闭环推进，不启动大并发 Agent：

1. 列表安全元数据与 VO/Options 契约。
2. 表格信息架构与批量选择模型。
3. Spring Boot 2.3.12 Properties 模板注册中心。
4. 批量预检、二次确认和 HTTP 流式导出。
5. 共享 WebSocket 刷新进度与旧快照降级。
6. 产品级只读验证器与诊断模型。
7. 真实 Provider、真实导出包和浏览器 E2E 验收。

每个阶段先写失败测试，再实现最小代码，再执行聚焦测试、相关回归和浏览器验证。当前工作继续保留在 `codex/infrastructure-validation`，不合并 `master`，不在用户明确要求前提交或推送。

## 21. 验收标准

完成后必须满足：

1. 表格直接展示环境、Provider、Nacos 实例和服务地址、Namespace ID/名称、Group、Data ID、架构、访问模式和真实验证状态。
2. Nacos 服务地址和完整安全坐标可单条或批量复制。
3. 支持当前页选择、全筛选结果选择和排除个别记录。
4. 预检明确显示可导出、仅元数据、生产只读确认、格式不兼容、解析失败和权限不足数量。
5. Spring Boot 2.3.12 默认生成 Properties 配置包，包含 `bootstrap.properties` 与 `application-dev.properties`。
6. 测试环境按权限支持批量凭据；生产已批准只读支持二次确认后批量导出；生产写或未知权限秘密永不返回。
7. 刷新展示五阶段进度和每个来源的执行状态，失败时保留最近成功快照。
8. 真实连接状态与解析状态分离，验证默认并发不超过 `2`，所有验证无写操作。
9. 导出 ZIP 直接流式返回、不落盘、支持部分失败 manifest。
10. 列表、缓存、进度、异常、日志、审计和 `toString()` 中不存在秘密值。
11. 所有显示、复制、验证和导出均产生可追踪审计回执。
12. 浏览器 E2E 覆盖完整用户工作流，并使用真实 Provider 对允许能力执行验收。

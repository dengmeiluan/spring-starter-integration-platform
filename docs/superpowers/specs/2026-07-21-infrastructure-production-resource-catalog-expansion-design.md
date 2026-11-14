# 基础设施生产只读目录与资源定位增量设计

## 1. 文档状态与覆盖关系

- 日期：2026-07-21
- 状态：会话设计已确认，等待书面规格审阅
- 项目：QuoteHub
- 实施分支：`codex/infrastructure-tools`
- 编写时基线：`2995b1e`

本文是以下两份已批准设计的增量规格：

- `2026-07-17-infrastructure-connections-design.md`
- `2026-07-17-infrastructure-resource-locator-design.md`

旧规格仍定义连接发现、默认脱敏、秘密短时显示/复制、基础资源目录和按需实时确认的基础能力。出现冲突时，以本文为准，主要覆盖以下变化：

1. 资源定位从“生产环境整体拒绝”调整为“生产只读资源目录，按产品和动作显式开放”。
2. 增加阿里云实例清单 Provider、官方控制台安全深链和自建 RocketMQ 只读查询来源。
3. 收敛第一批深层资源扫描范围，明确数据库、Kafka、RocketMQ、Elasticsearch 和 Redis 的差异。
4. 增加生产凭据、写权限账号、Nacos 整篇配置读取和只读身份验证的严格边界。
5. 页面布局采用已确认的“全宽结果表 + 覆盖式右侧 Drawer”。

本文不包含任何真实 AccessKey、AccessKeySecret、账号、密码、Token、内网地址、实例 ID 或完整配置正文。任何曾通过聊天、工单或其他非秘密通道传递的凭据均视为已暴露，必须先轮换，再用于验收。

## 2. 目标与非目标

### 2.1 目标

在 QuoteHub 中提供统一的基础设施目录，使获授权用户能够：

- 查询某个数据库、Schema、表存在于哪些允许环境和实例。
- 查询 Kafka 或 RocketMQ Topic、Consumer Group 存在于哪些允许环境和实例。
- 查询 Elasticsearch Index、Alias、Data Stream 存在于哪些允许环境和实例。
- 查询 Redis 实例及安全元数据，但不查询 Key/Value。
- 查看资源目录的新鲜度、来源扫描状态和最近实时确认结果。
- 从受信元数据生成阿里云或自建管理页面的安全深链。
- 在测试环境查看更丰富的只读元数据。
- 在生产环境只查看明确允许的资源定位结果和安全元数据。

### 2.2 非目标

- 不修改、创建、删除或发布任何云资源、数据库对象、Topic、Consumer Group、Index、Alias、Data Stream 或 Redis 数据。
- 不发送或消费 MQ 消息，不读取消息正文，不修改消费位点。
- 不读取数据库业务行、ES 文档、Redis Key/Value 或其他业务内容。
- 不把云控制台网页抓取作为数据来源。
- 不向前端提供写权限账号、写权限密码或完整配置正文。
- 不把生产 Nacos 作为连接发现来源。
- 不在第一阶段支持 RabbitMQ、MongoDB、ClickHouse、MinIO、Zookeeper 等深层资源扫描；这些类型仍可在连接中心显示“待适配”。

## 3. 已有实现基线

编写本文时，分支已完成连接中心后端的基础安全层：

- MSE/Nacos 测试范围发现与严格 allowlist。
- Properties、YAML、JSON 配置解码。
- 数据库、Redis、Elasticsearch、Kafka、RocketMQ 连接解析器。
- 脱敏快照缓存和单次秘密重新读取。
- 秘密清理、错误脱敏和生产 allowlist 复检。

尚未完成：

- HTTP Controller、前端连接中心页面和菜单交付。
- `ro_host`、`ro_user`、`ro_passwd` 等业务前缀字段的严格只读解析。
- 云实例目录 Provider、资源目录表、产品扫描器、调度、资源定位 API 和前端页面。
- 自建 RocketMQ 只读管理查询和控制台链接。

本增量设计不得削弱已完成的连接安全边界，也不得把资源扫描器直接接到原始 MSE SDK 或完整配置正文。

## 4. 总体架构

采用“本地资源目录 + 按需实时确认”，不允许每次输入关键词都访问所有云实例。

```text
只读来源
├── AliyunCloudInventoryProvider
│   ├── RDS / PolarDB
│   ├── Kafka / RocketMQ
│   ├── Elasticsearch
│   └── Redis
├── NacosConnectionProvider（仅 dev / qa / uat）
└── SelfHostedRocketMqProvider（服务端专用只读身份）
        │
        ▼
产品扫描器（固定只读操作）
├── DatabaseResourceScanner
├── KafkaResourceScanner
├── RocketMqResourceScanner
├── ElasticsearchResourceScanner
└── RedisMetadataScanner
        │
        ▼
SafeResourceAttributeValidator
        │
        ▼
infra_resource_catalog + infra_resource_scan_state
        │
        ├── 本地目录搜索
        ├── 资源详情 Drawer
        ├── 精确实时确认
        └── AliyunConsoleLinkBuilder / SelfHostedConsoleLinkBuilder
```

组件职责：

1. `AliyunCloudInventoryProvider` 只调用登记过的只读 OpenAPI，发现允许产品的实例和云侧安全元数据。
2. `NacosConnectionProvider` 复用连接中心的 `InfrastructureConnectionResolver`，只在测试环境产生可扫描的短时连接上下文。
3. `SelfHostedRocketMqProvider` 使用服务端专用只读身份查询自建集群；凭据不进入连接中心列表和资源定位响应。
4. 产品扫描器只执行固定、可审计的元数据操作，不接受用户 SQL、API 路径、Broker 地址或任意命令。
5. `SafeResourceAttributeValidator` 按产品和资源类型校验 `safeAttributes`；未登记字段在落库前拒绝。
6. `InfrastructureResourceCatalogService` 负责目录查询、按来源事务化 upsert、失效判断和聚合。
7. `InfrastructureResourceVerifyService` 只对目录已有候选执行精确实时确认。
8. Link Builder 只根据受信 Region、实例 ID、资源类型和资源名称生成固定域名链接。

资源定位是运维查询页，不是多人共同编辑实体。它使用受权限保护的 HTTP 查询和动作接口，不新增独立 WebSocket，也不复制共享 WebSocket 的连接管理逻辑。

## 5. 环境、权限和能力矩阵

### 5.1 权限

- `infra:resource-locator:view`
  - 查询 dev、qa、uat 本地资源目录。
  - 查看允许的测试环境安全元数据。
  - 打开允许的测试环境控制台链接。
- `infra:resource-locator:config`
  - 查询已启用的生产只读目录。
  - 执行精确实时确认、受限测试环境实时搜索和手动刷新。
  - 生成生产控制台深链。
- `infra:connection:view`
  - 查看连接中心脱敏列表。
- `infra:connection:config`
  - 只对允许的只读秘密执行短时显示或复制。

`config` 不自动替代页面的 `view` 权限。生产目录和生产控制台链接同时要求 `infra:resource-locator:view` 与 `infra:resource-locator:config`。连接中心权限和资源定位权限互不继承。前端隐藏按钮不是安全边界，所有 API 都必须在后端再次校验权限和环境范围。

### 5.2 测试环境能力

dev、qa、uat 允许展示：

| 产品 | 允许资源 | 允许的详细只读元数据 |
|---|---|---|
| MySQL / PolarDB MySQL / RDS MySQL | Instance、Database、Table | Database、表名、Schema/库归属、最近确认时间 |
| PostgreSQL / PolarDB PostgreSQL | Instance、Database、Schema、Table | Database、Schema、表名、最近确认时间 |
| Kafka | Instance、Topic、Consumer Group | 分区数、副本数、Group 状态、成员数量、订阅 Topic 摘要 |
| RocketMQ | Instance、Topic、Consumer Group | Topic、Consumer Group、安全可得的在线状态和订阅摘要 |
| Elasticsearch | Instance、Index、Alias、Data Stream | 健康状态、分片/副本摘要和资源归属 |
| Redis | Instance | 版本、规格、容量、安全状态和最近确认时间 |

Redis 在所有环境都不查询 Key、Value、Key 前缀，不执行 `KEYS` 或无界 `SCAN`。

### 5.3 生产环境最大允许能力

| 产品 | 默认生产展示 | 可选的生产深层能力 | 明确禁止 |
|---|---|---|---|
| RDS / PolarDB | 云实例和安全元数据 | 使用已验证只读连接查询 Database、Schema、Table | 写账号、任意 SQL、业务数据 |
| Kafka | Instance、Topic、Consumer Group | 精确实时确认 | 消息正文、发送消息、修改 Topic/Group/位点 |
| RocketMQ | Instance、Topic、Consumer Group | 精确实时确认 | 消息正文、发送消息、修改 Topic/Group/位点 |
| Elasticsearch | 默认只列实例 | 独立能力开关允许 Index、Alias、Data Stream | 文档、`_source`、写索引和集群设置 |
| Redis | 实例和安全元数据 | 无 | Key/Value、Keyspace 遍历和配置修改 |

该表描述系统允许实现的最大能力，不代表所有产品默认启用。生产 Provider 使用产品级 allowlist 和能力开关。第一批生产启用产品只包含已确认具备目录条件的 RDS 和 PolarDB；Kafka、RocketMQ、Elasticsearch、Redis 必须在只读 OpenAPI 权限和安全响应字段验证通过后逐项启用。

生产环境额外约束：

- 生产 Nacos 始终关闭，不能通过请求参数或配置热更新绕过。
- 目录未命中时不执行跨生产实例 fan-out 实时搜索。
- 只允许确认目录中已存在的生产候选，或刷新已配置的单个生产 Provider 范围。
- `view` 权限用户不能通过修改环境参数获取生产结果。
- 前端只渲染后端已裁剪字段，不能依靠 CSS 隐藏生产敏感字段。

## 6. 凭据与只读身份安全

### 6.1 云凭据

应用不能把一个高权限 RAM 身份自动降级为只读身份。因此系统只能保证：

- Provider 代码只包含登记过的只读 SDK 操作。
- Provider 接口不暴露创建、更新、删除、发布、重启、扩缩容等方法。
- 请求参数只能来自后端 allowlist，不能接收前端自定义 Action、Endpoint 或 Resource ID。
- 自动测试使用调用记录型假 SDK，断言没有任何写操作。

云账号本身仍必须由运维侧配置最小 RAM 权限。任何已通过非秘密通道暴露的云凭据必须轮换；系统验收不能以旧凭据继续使用为前提。

### 6.2 测试 Nacos 整篇配置风险

Nacos `getConfig` 返回整份配置文档。无法拆分 Data ID 或 Namespace 时，后端进程会在单次请求内短暂接触整篇正文。系统能保证的边界是：

- 原文不进入缓存、数据库、普通日志、审计详情或前端响应。
- 解析完成后清理可变秘密缓冲区。
- 只输出解析器登记的字段。
- 未知类型和未知凭据字段不输出。
- `rw_*`、`write_*`、`master`、`admin`、`root`、`dba` 以及未登记凭据字段全部拒绝。

不能宣称后端“从未读取整篇配置”。生产环境通过彻底关闭 Nacos 来源消除该风险。

### 6.3 数据库只读字段与账号验证

业务前缀解析器只接受显式登记的只读字段，例如：

- `ro_host`
- `ro_user`
- `ro_passwd`

不得把普通 `username`、`password`、`url` 或其他字段自动当作生产只读连接，也不得因为字段包含 `read`、`readonly`、`ro` 子串就模糊匹配。

字段命名不能证明账号真正只读。数据库深层扫描前必须通过 `ReadOnlyCredentialVerifier`：

- MySQL 系列检查当前账号授权，拒绝 `INSERT`、`UPDATE`、`DELETE`、`CREATE`、`ALTER`、`DROP`、`TRIGGER`、`GRANT OPTION`、`FILE`、`SUPER` 或等价高危授权。
- PostgreSQL 系列拒绝 superuser、createdb、createrole、replication、bypassrls，以及当前可见对象上的非只读授权。
- 无法读取授权、无法解析授权或存在未知高权限时失败关闭。
- 连接对象设置只读模式，但只读模式不能替代授权验证。
- 扫描器仍只执行固定系统目录查询，不接受用户 SQL。

第一阶段生产数据库深层扫描默认关闭；只有只读连接注册、权限验证和专项测试全部通过后才能按来源启用。

### 6.4 MQ 和其他服务凭据

- 没有专用只读账号的 Kafka、RocketMQ、Elasticsearch、Redis 不显示或复制账号密码，只提供云只读 API 可获得的查询能力。
- 自建 RocketMQ 专用只读凭据只在服务端运行期使用，不返回连接中心，不提供显示或复制。
- 自建管理 UI 的只读登录凭据不拼进 URL，不通过 QueryString 传递。
- 资源定位页永远不返回连接秘密；允许的短时显示/复制仍由连接中心独立接口处理。

## 7. Provider 与扫描器设计

### 7.1 `AliyunCloudInventoryProvider`

按产品拆分适配器，统一输出不含秘密的 `InfrastructureSource`：

- `providerType = ALIYUN`
- `environment`
- `regionId`
- `productType`
- `instanceId`
- `instanceName`
- `sourceKey`
- 已审核的实例安全属性

实例名称只用于展示，稳定身份使用 Region、产品和实例 ID。SDK 原始响应不能直接序列化到数据库或前端。

### 7.2 `NacosConnectionProvider`

- 只支持 dev、qa、uat。
- 复用连接中心的 `SourceLocator` 和回调式短时解析。
- 不复制 MSE/Nacos 读取逻辑。
- 资源扫描器不能保存 `ResolvedInfrastructureConnection`。
- `sourceKey` 从稳定物理来源派生，不包含解析状态、分类或其他可变字段。

### 7.3 `SelfHostedRocketMqProvider`

- 集群清单、管理 API 基址和只读凭据来自服务端受保护配置。
- 只支持后端登记的集群别名，前端不能提交地址。
- 只调用 Topic 和 Consumer Group 的列出/描述能力。
- 单集群失败不影响其他集群。
- 错误只返回固定安全错误码，不回显 URL、Authorization Header 或响应正文。

### 7.4 产品扫描器固定操作

| 扫描器 | 允许操作 | 禁止操作 |
|---|---|---|
| `DatabaseResourceScanner` | 固定 `information_schema`、`pg_catalog` 查询 | 用户 SQL、业务表查询、DDL/DML |
| `KafkaResourceScanner` | list/describe Topic 与 Consumer Group | produce、consume、alter、delete、offset mutation |
| `RocketMqResourceScanner` | list/describe Topic 与 Consumer Group | send、consume、create、update、delete |
| `ElasticsearchResourceScanner` | Index、Alias、Data Stream 与安全健康摘要 | search、get document、`_source`、cluster settings mutation |
| `RedisMetadataScanner` | 云实例与安全规格/容量元数据 | `KEYS`、`SCAN`、GET、CONFIG SET、任意命令透传 |

扫描器接口不包含通用 `execute`、`query` 或 `request(path)` 方法，避免以后绕过固定操作集合。

## 8. 控制台安全深链

### 8.1 数据来源

控制台链接只用于导航。资源数据必须来自只读 OpenAPI、固定系统目录或只读管理 API，不能抓取控制台页面，也不能依赖浏览器登录态采集资源。

### 8.2 Link Builder

`AliyunConsoleLinkBuilder` 根据产品枚举选择固定模板。受信主机集合包括已确认的阿里云 Kafka、RocketMQ、Elasticsearch、Redis 和 PolarDB 官方控制台域名。模板注册必须通过测试验证；未注册产品不生成链接。

输入只允许：

- 后端 allowlist 中的 Region。
- Provider 返回并已写入目录的实例 ID。
- 目录记录中的资源类型和资源名称。
- 后端固定的页面类型：实例、Topic、Consumer Group、Index、Alias、Data Stream 或实例详情。

生成规则：

- Region、实例 ID 和资源名称逐段 URL 编码。
- 不接受完整 URL、Host、Path、QueryString 或重定向地址作为前端输入。
- 去除 `spm` 等跟踪参数。
- 只保留模板明确需要的 Query 参数。
- 生成后再次校验 `https` 和主机 allowlist。
- 不把账号、密码、AccessKey、Token、Cookie 或登录信息放进 URL。

自建控制台使用独立 `SelfHostedConsoleLinkBuilder`，只能选择后端登记的 UI 别名和资源路径。内部地址不进入普通日志和审计详情。

## 9. 资源目录数据模型

正式生成 DDL 前必须执行 `scripts/db_tool.py` 核对实时数据库表结构和命名规范。本文只定义逻辑模型，不提供可执行 SQL。

### 9.1 `infra_resource_catalog`

核心字段：

- 自增 `id`，仅数据库内部使用，不作为 API 安全边界。
- 唯一 `resource_key`。
- 通用 `source_key`，适用于云实例、Nacos 连接或自建集群。
- `environment`、`provider_type`、`product_type`、`resource_type`。
- `resource_name`、`parent_path`。
- `region_id`、`instance_id`、`instance_name`。
- 可选 Nacos 来源字段：Namespace、Group、Data ID。
- 按产品审核的 `safe_attributes` JSON。
- `active`、`consecutive_missing_count`。
- `first_seen_at`、`last_seen_at`、`last_verified_at`、`update_time`。

`resource_key` 使用稳定物理来源、资源类型、父路径和规范化资源名生成，不包含状态、数量、扫描时间、显示名或其他可变属性。

`source_key` 只使用稳定物理标识生成：

- 阿里云来源：Provider、Region、产品、实例 ID。
- Nacos 来源：Provider、Region、集群 ID、Namespace ID、Group、Data ID。
- 自建 RocketMQ：Provider 和后端登记的稳定集群别名。

环境显示名、分类、解析状态和实例展示名不参与 `source_key`，避免重新分类时改变身份。

`safe_attributes` 采用产品级字段注册表：

- 未登记字段拒绝落库。
- 值类型、长度和枚举范围必须校验。
- 不允许任意嵌套原始 SDK 响应。
- 不允许 URL 凭据、用户凭据、Token、客户端 IP、消息内容或业务数据。

### 9.2 `infra_resource_scan_state`

每个 `source_key` 保存：

- 最近状态：`SUCCESS`、`PARTIAL`、`FAILED`。
- 最近尝试时间和最近成功时间。
- 扫描耗时和安全资源数量。
- 固定脱敏错误码。
- 可选、受长度限制的安全错误摘要。

不保存原始异常、SDK 请求/响应、配置正文、连接字符串或秘密。

## 10. 扫描与一致性

### 10.1 定时扫描

- 后台按环境、Provider、产品和来源执行周期扫描。
- 周期由后端配置控制，前端不能修改。
- 同一个 `source_key` 在同一 QuoteHub 实例内不能并发重复扫描。
- 每次扫描设置来源级超时、产品级并发上限和总资源数上限。
- 单来源失败不阻塞其他来源。

### 10.2 目录更新

- 只有完整 `SUCCESS` 扫描才能处理本次未出现的旧资源。
- `PARTIAL` 或 `FAILED` 不得增加缺失计数，不得失效旧目录。
- 定时扫描连续两次完整成功且资源均缺失后，才把资源设为 `active = 0`。
- 精确实时确认明确返回 `NOT_FOUND` 时，可立即失效目标资源。
- 历史记录不自动物理删除。
- 单个来源的目录 upsert、缺失计数和 scan state 更新使用同一事务边界。

### 10.3 查询和实时确认

- 页面搜索优先查询本地目录。
- 选择结果后，详情接口查询聚合位置和最新 scan state。
- 实时确认只访问当前资源组中的候选来源，不重新扫描全部实例。
- 测试环境目录未命中时，`config` 用户可以显式发起受限实时搜索。
- 生产环境目录未命中不允许 fan-out 实时搜索。
- 实时确认结果不包含秘密和原始错误。

## 11. HTTP API、权限和审计

### 11.1 查询接口

- `GET /api/infrastructure/resource-locator/options`
  - 权限：`infra:resource-locator:view`
  - 返回当前用户可用的环境、产品和资源类型。
- `GET /api/infrastructure/resource-locator/search`
  - 权限：`infra:resource-locator:view`
  - 返回 `PageResult<InfrastructureResourceGroupVO>`。
  - `config` 权限且后端启用生产目录时，才允许 `prod` 筛选。
- `GET /api/infrastructure/resource-locator/{resourceKey}`
  - 权限：`infra:resource-locator:view`
  - 返回 Drawer 所需的聚合位置、安全属性和扫描状态。
  - 生产记录额外要求 `infra:resource-locator:config`。

### 11.2 动作接口

- `POST /api/infrastructure/resource-locator/verify`
  - 权限：`infra:resource-locator:config`
  - 只接受目录 `resourceKey` 和后端枚举的确认范围。
- `POST /api/infrastructure/resource-locator/live-search`
  - 权限：`infra:resource-locator:config`
  - 只支持 dev、qa、uat，限制候选来源、并发和总超时。
- `POST /api/infrastructure/resource-locator/refresh`
  - 权限：`infra:resource-locator:config`
  - 只刷新一个后端允许的环境、Provider 和产品范围。
- `POST /api/infrastructure/resource-locator/console-link`
  - 权限：测试环境使用 `view`；生产环境同时使用 `view` 和 `config`。
  - 只接受 `resourceKey` 和页面类型枚举，返回一次安全深链。

所有接口使用 `Result<T>`。搜索使用参数化 SQL；关键字限制长度，不接受正则或 SQL 通配语义。单页最多 100 条，聚合结果设置硬上限。

基础设施目录、详情、实时确认和链接响应均设置 `Cache-Control: no-store`。请求不能包含地址、JDBC URL、Broker、账号、密码、云凭据或完整 URL。

### 11.3 审计

至少记录：

- 查询资源目录。
- 查看资源详情。
- 精确实时确认。
- 测试环境受限实时搜索。
- 手动刷新目录。
- 生成控制台链接。
- 查看生产目录。

审计包含用户、IP、时间、环境范围、Provider、产品、资源类型、候选来源数、成功/失败/超时数量、结果状态和固定错误码。关键字只记录不可逆摘要和长度，不进入普通 INFO 日志。审计不记录凭据、地址、完整实例响应、客户端成员明细、控制台完整链接或原始异常。

## 12. 已确认的前端设计

### 12.1 路由

- 父目录：基础设施
- 菜单名称：资源定位
- 路由：`/infrastructure/resource-locator`
- component：`infrastructure/resource-locator`
- 页面：`frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`

菜单 SQL 在实施末尾重新运行 `scripts/export_menu_context.py --compact` 后，只作为人工执行的增量 SQL交付。不得指定自增 ID，不自动执行，不自动授权角色。

### 12.2 页面结构

采用全宽单页面，不再展示并排的完整页面或常驻详情列：

1. 顶部使用简洁标题、功能说明和目录新鲜度。
2. 一条主搜索栏承载资源名称输入和搜索动作。
3. 环境、产品、资源类型使用紧凑筛选，不增加同权重 KPI 卡片。
4. 结果表是页面唯一视觉主体，展示资源名、类型、环境、实例数、目录状态和操作。
5. 点击结果行或“查看”后，右侧覆盖式 Drawer 打开，不改变表格宽度。
6. Drawer 关闭后保持搜索条件、页码、滚动位置和选中行。
7. Drawer 使用三个标签：`定位概览`、`资源元数据`、`扫描状态`。
8. 测试和生产差异通过字段裁剪、环境标签、策略标签和操作按钮表达，不堆叠额外卡片。

### 12.3 Drawer 行为

- `定位概览`：资源摘要、命中环境、实例位置和允许操作。
- `资源元数据`：只渲染后端返回的产品级安全字段。
- `扫描状态`：最近尝试、最近成功、耗时、资源数量和安全状态。
- 测试环境显示详细只读元数据和允许的实时确认。
- 生产环境使用“资源定位只读”标签，不出现秘密、连接字符串或测试专属字段。
- 控制台按钮调用后端 Link Builder 接口，不在前端拼接 URL。
- Drawer 数据加载失败时保留主表，不清空搜索结果。

### 12.4 主题和滚动

- 页面使用 `.page-panel`、`.toolbar`、`.toolbar-search` 和 `--qh-*` 变量。
- 支持 obsidian、frost、ocean、amber 四个主题。
- 主表同时设置 `scroll.x` 和 `scroll.y`，数据区内部滚动。
- `window.scrollY` 保持为 0，侧边栏、顶栏和 tab 栏不移动。
- Drawer 在窄内容区覆盖打开；不通过缩小主表模拟双栏。
- 设计验收基准为 2026-07-21 Visual Companion 中确认的协调版。

## 13. 错误与空状态

后端只返回固定错误码和安全消息：

| 错误码 | 页面行为 |
|---|---|
| `CATALOG_NOT_READY` | 显示目录尚未建立和最近扫描状态，不自动全量扫描 |
| `SOURCE_DISABLED` | 显示当前环境或产品未启用 |
| `SOURCE_PARTIAL` | 保留最近成功目录并显示部分来源失败 |
| `SOURCE_TIMEOUT` | 标记目标超时，其他来源继续 |
| `READONLY_CREDENTIAL_REQUIRED` | 只显示实例和控制台入口，不显示账号密码 |
| `READONLY_VERIFICATION_FAILED` | 禁止深层扫描并提示只读校验失败 |
| `RESOURCE_NOT_FOUND` | 实时确认后标记资源不存在或已失效 |
| `CONSOLE_LINK_UNAVAILABLE` | 禁用控制台按钮，不接收自定义 URL |
| `SCOPE_FORBIDDEN` | 拒绝生产或白名单外范围 |
| `RATE_LIMITED` | 显示可重试提示和安全 Request ID |
| `UNSUPPORTED_RESOURCE_TYPE` | 显示待适配，不调用通用管理 API |

附加规则：

- Consumer Group 必须区分“Group 存在但当前无成员”和“Group 不存在”。
- 目录搜索无结果时显示明确空状态；只有测试环境 `config` 用户看到“受限实时搜索”。
- 扫描器或 Drawer 请求失败不能让主表闪空。
- 原始 SDK 错误、SQL 错误、连接地址和响应正文不能进入用户消息。

## 14. 测试与验收

### 14.1 安全与策略测试

- 生产 Nacos 在发现、扫描、确认和刷新入口全部失败关闭。
- `view` 用户不能查询生产目录或生成生产链接。
- 未启用产品、Region、实例、资源类型和动作全部失败关闭。
- Provider 假 SDK 断言只调用登记过的只读操作。
- `ro_host`、`ro_user`、`ro_passwd` 只做精确字段匹配。
- `rw_*`、`write_*`、`master`、`admin`、`root`、`dba` 和未知凭据字段不能出现在响应、缓存、目录、审计或日志中。
- 只读权限验证器拒绝写权限、管理员权限和无法解析的授权。
- 自建 RocketMQ 凭据不进入连接列表、资源目录或控制台链接。
- 所有控制台链接使用 `https`、固定主机和编码后的受信路径参数。
- 任意前端自定义 URL、Host、Action、Broker 和实例 ID 注入均被拒绝。

### 14.2 产品扫描器测试

- 数据库扫描器只执行固定系统目录查询。
- Kafka/RocketMQ 只列出/描述 Topic 和 Consumer Group。
- Consumer Group 无成员与不存在正确区分。
- Elasticsearch 不调用搜索或文档 API。
- Redis 不执行 Keyspace 命令。
- `safeAttributes` 未登记字段、错误类型和超长值拒绝落库。

### 14.3 目录一致性测试

- `resourceKey` 不受状态、数量和显示名变化影响。
- 完整成功扫描正确 upsert。
- `PARTIAL`、`FAILED` 不失效旧资源。
- 连续两次完整成功缺失才失效。
- 精确 `NOT_FOUND` 可以立即失效。
- 来源事务失败不留下半更新目录或错误 scan state。

### 14.4 API 与前端测试

- `view`、`config` 和生产数据范围正确隔离。
- 搜索、详情、确认、刷新和链接接口均返回 `no-store`。
- 搜索分页、长度、结果上限和参数化 SQL 生效。
- 主表为视觉主体，Drawer 覆盖打开且不改变表格宽度。
- Drawer 关闭后保持搜索状态和滚动位置。
- 测试环境字段更丰富，生产字段由后端裁剪。
- 四主题可读，表格内部滚动，`window.scrollY = 0`。
- 后端 `mvn test`、`mvn compile` 和前端 `npm run build` 通过。

### 14.5 真实环境验收顺序

1. 使用已轮换、最小权限的测试凭据验证一个测试 Nacos 连接来源。
2. 验证数据库表定位，但不查询业务行。
3. 验证 Kafka 或 RocketMQ Topic 与 Consumer Group 定位。
4. 验证自建 RocketMQ 只读查询，确认凭据未出现在网络响应和审计中。
5. 只启用生产 RDS/PolarDB 实例目录，确认无秘密和无深层查询。
6. 注册并验证一个数据库只读身份后，再单独开启该来源的深层目录。
7. 检查所有普通日志、审计、缓存、目录表和浏览器存储中不存在秘密。
8. 逐产品验证官方控制台链接主机和路径。

真实验收由用户在本机配置凭据。Agent 不读取项目根目录 `.env`，不要求用户把秘密回贴到聊天中。

## 15. 实施边界与顺序

后续详细实施计划必须按以下依赖顺序拆分，并采用独立 TDD 和审查门禁：

1. 修订连接策略：业务 `ro_*` 精确字段、生产 Nacos 永久拒绝、只读身份模型。
2. 目录表增量 DDL 设计、Mapper、事务化目录服务和一致性测试。
3. 阿里云实例 Provider、自建 RocketMQ Provider 和控制台 Link Builder。
4. 数据库、Kafka、RocketMQ、Elasticsearch、Redis 产品扫描器。
5. 调度、实时确认、权限、审计和安全 HTTP API。
6. 前端 API、全宽结果表、覆盖式 Drawer、错误/空状态和四主题验证。
7. 实时数据库菜单上下文检查、人工 SQL交付和真实只读环境验收。

任何任务发现需要云端写操作、数据库 DDL 自动执行、凭据扩大权限或新增产品深层扫描时，必须停止并重新取得用户授权，不得把它当作本规格的隐含范围。

## 16. 完成标准

1. 一个搜索入口能定位已启用产品的跨环境资源。
2. 测试环境能查看批准的详细只读元数据。
3. 生产目录只对 `config` 用户开放，并按产品/动作 fail-close。
4. 第一批生产默认只启用 RDS/PolarDB 实例目录。
5. 数据库深层扫描只能使用通过授权验证的只读身份。
6. Kafka/RocketMQ 能定位 Topic 和 Consumer Group，且不读取消息正文。
7. Elasticsearch 不读取文档，Redis 不查询 Key/Value。
8. 云端和自建来源均不存在写操作路径。
9. 目录扫描失败不会错误删除旧资源。
10. 控制台链接只能指向固定受信模板，不携带凭据。
11. 前端使用全宽结果表和覆盖式 Drawer，保持一屏 shell 与内部滚动。
12. 响应、缓存、数据库、日志、审计和浏览器存储中不存在未批准秘密或完整配置正文。
13. 自动测试、编译、构建、浏览器验证和真实只读验收全部通过。

## 17. 明确排除

- 云资源或基础设施写操作。
- 生产 Nacos 连接发现。
- 生产目录未命中后的跨实例实时搜索。
- 写权限账号的显示、复制或使用。
- 自建 RocketMQ 服务账号的前端显示或复制。
- Redis Key/Value、数据库业务行、ES 文档和 MQ 消息正文。
- RabbitMQ、MongoDB、ClickHouse、MinIO、Zookeeper 的第一阶段深层扫描。
- 云控制台页面抓取、自动登录和账号密码拼接 URL。
- 批量导出连接、秘密或完整资源目录。
- 资源创建、修改、删除、发布、重启、扩缩容和权限修复。

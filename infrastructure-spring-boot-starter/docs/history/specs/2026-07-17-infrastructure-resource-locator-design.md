# 基础设施资源定位设计

## 1. 状态与目标

- 日期：2026-07-17
- 状态：设计已批准，等待书面规格复核
- 依赖：基础设施连接中心
- 目标项目：QuoteHub

目标是在 dev、qa、uat 测试环境中统一搜索基础设施资源，并回答“这个资源存在于哪些环境、哪些实例或集群中”。首批覆盖：

- 数据库、Schema、表
- Elasticsearch Index、Alias、Data Stream
- Kafka Topic、Consumer Group
- RocketMQ Topic、Consumer Group
- RabbitMQ Virtual Host、Exchange、Queue
- MongoDB Database、Collection
- ClickHouse Database、Table
- MinIO Bucket

资源定位只查询系统元数据或管理面目录，不读取业务表数据、消息正文、ES 文档、Redis Key/Value、MinIO 对象内容，也不修改任何基础设施资源。

## 2. 产品位置

菜单结构：

```text
基础设施
├── 连接中心
└── 资源定位
```

职责边界：

- 连接中心：发现连接配置，展示脱敏参数，按权限显示或复制秘密。
- 资源定位：使用连接中心的后端连接能力，查询某个资源位于哪些环境和实例。

资源定位页面不向浏览器返回连接密码、SecretKey、Token、API Key 或完整连接串。它只返回资源名称、类型、位置、来源和扫描状态。

## 3. 查询方案比较与决策

### 3.1 全量实时扫描

每次搜索都并发访问所有测试实例查询元数据。

优点：结果最新，不需要资源目录表。

缺点：搜索延迟高；每次输入都会产生跨实例访问；单个实例超时会拖慢查询；Consumer Group 等管理 API 可能对集群产生额外压力。

### 3.2 定时资源目录

后台周期采集资源名称和位置，页面只查询 QuoteHub 本地目录。

优点：搜索快、稳定，适合跨类型统一查询。

缺点：结果有时间差，Consumer Group 在线状态可能过期。

### 3.3 目录索引 + 按需实时确认（采用）

默认搜索本地资源目录并立即返回；用户对候选结果执行“实时确认”，或在目录未命中时显式发起受限实时搜索。

决策理由：

- 高频搜索不反复访问所有实例。
- Topic、表、Index 等相对稳定资源能快速定位。
- Consumer Group 等动态资源仍可实时确认。
- 实例不可达时仍可显示最近一次成功目录结果和时间。

## 4. 环境范围

允许环境：

- `dev`
- `qa`
- `uat`

第一批资源采集只启用 `uat2-config-nacos / uat / public` 中发现的连接，随后按后端白名单逐步启用其他测试实例。

以下范围在连接发现、目录采集、搜索和实时确认四个阶段都必须失败关闭：

- 任意 `prd` 环境或命名空间
- `prd-config-nacos`
- 未列入白名单的 Region、Nacos 实例、命名空间、Group
- 前端传入的任意自定义地址、JDBC URL、Broker 地址或云实例 ID

## 5. 可搜索资源

### 5.1 首批扫描器

| 产品 | 资源类型 | 查询来源 |
|---|---|---|
| MySQL / PolarDB MySQL | Database、Table | `information_schema`，排除系统 Schema |
| PostgreSQL / PolarDB PostgreSQL | Database、Schema、Table | 当前配置数据库的 `pg_catalog` / `information_schema` |
| ClickHouse | Database、Table | `system.databases` / `system.tables` |
| MongoDB | Database、Collection | 只读元数据命令 |
| Elasticsearch | Index、Alias、Data Stream | 只读集群管理 API |
| Kafka | Topic、Consumer Group | AdminClient 列表/描述 API |
| RocketMQ | Topic、Consumer Group | 只读 Admin API |
| RabbitMQ | Virtual Host、Exchange、Queue | Management API；连接配置必须包含可用管理入口 |
| MinIO | Bucket | `listBuckets` |

### 5.2 Consumer 定义

页面中的“Consumer”统一指 Consumer Group：

- Kafka：定位 Group 所属集群，可返回 Group 状态、成员数和订阅 Topic 摘要。
- RocketMQ：定位 Consumer Group 所属实例，可返回安全可得的在线状态和订阅关系。

第一阶段不默认返回客户端 IP、主机名、进程 ID、客户端版本或完整成员详情。这些字段如后续确有需求，必须增加更高权限、字段白名单和独立审计。

### 5.3 第一阶段明确排除

- Redis Key 搜索：禁止执行 `KEYS *` 或无界 `SCAN`。
- Zookeeper 任意递归路径搜索：避免大范围遍历节点树。
- 数据库视图定义、存储过程正文、列数据和统计样本。
- Kafka/RocketMQ 消息正文和消费内容。
- Elasticsearch 文档和 `_source`。
- MinIO 对象名称和对象内容。

后续若增加 Redis Key 前缀或 Zookeeper 路径搜索，必须另立受限规则、扫描上限和风险评估。

## 6. 统一资源模型

资源目录记录包含：

- `resourceKey`：由环境、连接来源、资源类型、父路径和资源名生成的稳定哈希
- `environment`
- `regionId`
- `category`
- `productType`
- `resourceType`
- `resourceName`
- `parentPath`
- `instanceName`
- `instanceId`：云侧实例 ID，与展示名称分开保存
- `namespaceId`：云侧 Namespace ID，用于后端重新定位连接，不作为环境展示名
- `namespace`
- `group`
- `dataId`
- `connectionSourceKey`：连接来源的稳定非秘密哈希
- `safeAttributes`：扫描器明确登记的非秘密属性
- `active`
- `firstSeenAt`
- `lastSeenAt`
- `lastVerifiedAt`
- `updateTime`

`safeAttributes` 只允许各扫描器登记字段。例如 Kafka Consumer Group 可保存状态、成员数、订阅 Topic 数；不能保存认证信息、成员客户端 IP 或任意原始管理 API 响应。

资源搜索响应不返回资源目录数据库主键作为安全边界。实时确认仍需根据稳定来源重新执行白名单、权限和资源类型校验。

## 7. 目录存储

第一阶段新增两张表，实施前必须通过 `scripts/db_tool.py` 重新核对当前数据库和字段规范，只提供增量 DDL 给用户人工执行。

### 7.1 `infra_resource_catalog`

用途：保存非秘密资源目录。

核心字段：

- 自增 `id`
- 唯一 `resource_key`
- 环境、分类、产品、资源类型、资源名称、父路径
- 实例、Namespace、Group、Data ID、连接来源哈希
- 已审核的安全属性 JSON
- 是否有效、首次发现、最后发现、最后实时确认、更新时间

索引：

- `resource_key` 唯一索引
- 资源名称与资源类型联合索引
- 环境、产品、资源类型联合索引
- 连接来源与有效状态联合索引

### 7.2 `infra_resource_scan_state`

用途：保存每个连接来源最近一次扫描状态，区分“资源不存在”和“实例扫描失败”。

核心字段：

- 自增 `id`
- 唯一 `connection_source_key`
- 环境、产品、实例、Namespace、Group、Data ID
- 最近状态：`SUCCESS`、`PARTIAL`、`FAILED`
- 最近成功时间、最近尝试时间、耗时、资源数
- 脱敏错误摘要

不新增秘密字段，不保存完整连接参数和原始异常堆栈。

### 7.3 一致性规则

- 只有某个连接来源完成一次成功全量元数据扫描后，才能把本次未出现的旧资源标记为无效。
- 扫描失败或部分失败时，不得把旧资源误标为已删除。
- 当前扫描结果先完成校验，再以单个连接来源为事务边界进行 upsert 和失效标记。
- 默认搜索只返回 `active=1`；页面可显示来源最近扫描失败警告。

## 8. 后端组件

### 8.1 连接依赖

`InfrastructureConnectionService` 提供后端内部连接定位和秘密即时读取能力。资源扫描器不能自行读取 Nacos、绕过白名单或持久化连接秘密。

### 8.2 扫描器接口

定义统一扫描器边界：

- `supports(productType)`：声明支持产品。
- `scan(connectionContext)`：列出该连接可见的安全资源目录。
- `verify(connectionContext, resourceQuery)`：实时确认指定资源。
- `sanitizeError(exception)`：转换为安全错误摘要。

扫描器实现按产品拆分，例如：

- `MySqlResourceScanner`
- `PostgreSqlResourceScanner`
- `ClickHouseResourceScanner`
- `MongoResourceScanner`
- `ElasticsearchResourceScanner`
- `KafkaResourceScanner`
- `RocketMqResourceScanner`
- `RabbitMqResourceScanner`
- `MinioResourceScanner`

### 8.3 目录服务

`InfrastructureResourceCatalogService` 负责：

- 查询本地资源目录
- 按来源事务化更新目录
- 维护扫描状态
- 限制搜索匹配方式和结果数量
- 组装按资源名称聚合的页面结果

### 8.4 调度服务

`InfrastructureResourceScanScheduler` 负责周期采集：

- 静态资源默认每 5 分钟扫描。
- Topic、Queue、Index 等默认每 2 分钟扫描。
- Consumer Group 状态默认每 60 秒扫描。

具体周期使用后端配置项，不允许前端修改。单个调度周期内同一连接来源不能并发重复扫描。

第一阶段假设 QuoteHub 单实例运行，不引入新的分布式调度依赖；通过本地运行锁避免重入。如果部署形态变为多实例，再补充 Redis 分布式锁。

### 8.5 实时确认服务

`InfrastructureResourceVerifyService` 负责：

- 校验 `infra:resource-locator:config`
- 根据目录结果重新解析连接来源
- 再次执行环境和实例白名单
- 获取本次连接所需的秘密但不缓存
- 调用对应扫描器 `verify`
- 返回单次确认结果和时间
- 写入审计日志

## 9. 搜索行为

### 9.1 默认目录搜索

页面搜索本地目录，支持：

- 关键词
- 资源类型
- 产品类型
- 环境多选
- 匹配方式：精确、前缀、包含
- 是否只看已实时确认
- 分页

默认匹配方式为“包含”，关键词去除首尾空格，限制长度，不接受正则表达式和 SQL 通配符语义。后端使用参数化 SQL。

单页最大 100 条，单次查询总结果上限 500 条；达到上限时提示增加筛选条件。

### 9.2 结果聚合

默认按 `resourceType + resourceName + parentPath` 聚合，展开后展示每个位置：

- 环境
- 产品和实例/集群
- 父资源
- Nacos Data ID 来源
- 目录最后发现时间
- 来源最后扫描状态
- 实时确认状态和时间
- 安全属性摘要

### 9.3 实时确认

用户可对单条位置或聚合结果执行实时确认：

- 单条确认只访问一个目标连接。
- 聚合确认只访问当前聚合结果中的候选连接。
- 默认不因一个关键词重新扫描所有连接。

当目录无结果时，具有 `config` 权限的用户可显式发起“测试环境实时搜索”。该操作只扫描与所选资源类型兼容的连接，最大候选连接数为 20，超出时要求增加产品或环境筛选。

实时搜索采用固定并发上限 4、单目标连接超时 5 秒、整次请求上限 30 秒。超时后返回已经完成的部分结果和逐目标安全状态，不返回原始异常。

## 10. API 设计

### 10.1 筛选元数据

`GET /api/infrastructure/resource-locator/options`

权限：`infra:resource-locator:view`

返回后端允许的环境、分类、产品和资源类型，不返回连接秘密。

### 10.2 目录搜索

`GET /api/infrastructure/resource-locator/search`

权限：`infra:resource-locator:view`

返回 `PageResult<InfrastructureResourceGroupVO>`，查询参数使用 DTO 绑定和校验。

### 10.3 单条或聚合实时确认

`POST /api/infrastructure/resource-locator/verify`

权限：`infra:resource-locator:config`

请求使用目录返回的资源定位标识和确认范围枚举；不接受地址、JDBC URL、Broker 地址、账号或密码。

### 10.4 目录未命中的受限实时搜索

`POST /api/infrastructure/resource-locator/live-search`

权限：`infra:resource-locator:config`

请求包含关键词、资源类型、产品和允许环境。后端限制候选连接数、并发、单目标超时和总超时，返回部分成功结果及安全状态。

### 10.5 手动刷新目录

`POST /api/infrastructure/resource-locator/refresh`

权限：`infra:resource-locator:config`

只允许选择后端返回的环境和产品范围。接口触发受限同步刷新并返回摘要；第一阶段不增加独立 WebSocket，也不广播结果给其他用户。

## 11. 权限与审计

### 11.1 权限

- 页面和本地目录查看：`infra:resource-locator:view`
- 实时确认、实时搜索和手动刷新：`infra:resource-locator:config`

连接中心的 `infra:connection:config` 不能自动获得资源定位实时扫描权限，反之亦然。

### 11.2 审计动作

至少区分：

- 查询基础设施资源目录
- 实时确认基础设施资源
- 测试环境实时搜索资源
- 手动刷新资源目录

审计记录包含用户、IP、资源类型、脱敏关键词、环境范围、候选连接数量、成功/失败/超时数量和结果状态。审计中不保存连接秘密、完整管理 API 响应、客户端 IP 或原始异常堆栈。

关键词可能包含内部资源名称，只写入现有受权限保护的审计表，不进入普通 INFO 日志。

## 12. 安全和负载边界

- 资源扫描只使用只读身份和只读 API。
- 数据库只允许固定系统目录 SQL，不接受用户 SQL。
- MQ 只使用列出/描述 Topic 和 Consumer Group 的管理 API。
- ES 只使用 Index、Alias、Data Stream 元数据 API。
- RabbitMQ 只使用 Management API 的安全目录接口。
- MinIO 只列 Bucket，不列对象。
- 不向前端返回任何连接秘密。
- 不持久化任何连接秘密。
- 所有生产环境在服务端拒绝。
- 全局并发、单连接超时、整次超时、候选连接数和结果数都设硬上限。
- 任何单实例失败不影响其他结果。
- 调度失败不能让旧资源被误判为删除。

## 13. 前端页面

### 13.1 路由和组件

- 父目录：基础设施
- 菜单名称：资源定位
- 路由：`/infrastructure/resource-locator`
- component：`infrastructure/resource-locator`
- 页面文件：`frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`

### 13.2 页面布局

1. 顶部标题说明目录更新时间和生产环境排除状态。
2. 主搜索框输入库、Schema、表、Index、Topic、Consumer Group、Queue 或 Bucket 名称。
3. 筛选区提供资源类型、产品、dev/qa/uat 环境和匹配方式。
4. 摘要区显示命中资源数、环境数、实例数、实时确认数和异常来源数。
5. 主表按资源聚合，展开显示每个环境和实例位置。
6. 操作区提供“实时确认”；具有 `config` 权限且目录无结果时显示“测试环境实时搜索”。
7. 状态标签区分目录命中、实时确认、可能已失效、实例不可达和待适配。
8. 搜索结果表格同时设置 `scroll.x` 和 `scroll.y`，使用内部滚动。

页面使用 `.page-panel`、`.toolbar`、`.toolbar-search` 和主题 CSS 变量，支持四种主题。`window.scrollY` 必须保持为 0。

## 14. 菜单和数据库增量

实施前重新执行：

```text
py scripts/export_menu_context.py --compact
```

菜单 SQL 只在对话中提供，默认人工执行：

- type=1 “资源定位”，path `/infrastructure/resource-locator`
- component `infrastructure/resource-locator`
- view 权限 `infra:resource-locator:view`
- type=2 实时扫描按钮权限 `infra:resource-locator:config`
- 通过 `/infrastructure` 查询父 ID
- 不填写自增 ID
- 不自动绑定角色

资源目录 DDL 同样只提供增量 SQL 给用户人工执行；Agent 不直接创建表，除非用户随后明确要求并按照数据库工具写操作规范预演。

## 15. 错误处理

- 目录尚未建立：显示空状态和最近扫描状态，不自动发起全环境实时扫描。
- 连接不存在或已变化：标记来源待刷新，不回显旧秘密。
- 权限不足：该来源状态显示“元数据权限不足”，其他来源继续。
- 连接超时：返回目标超时状态，不泄露地址之外的底层异常。
- 扫描器未适配：显示待适配，不尝试通用管理 API。
- 目录搜索结果过多：要求缩小环境、产品或资源类型。
- Consumer Group 无成员：区分“Group 存在但无在线成员”和“不存在”。
- 实例扫描失败：保留最近一次成功目录，不标记资源删除。

## 16. 测试与验证

### 16.1 单元测试

- 各扫描器只产生允许资源和安全属性。
- 数据库扫描器只执行固定系统目录 SQL。
- Redis Key、消息正文、ES 文档、MinIO 对象路径明确不可扫描。
- `prd` 和白名单外连接在所有入口失败关闭。
- 搜索关键词参数化，不接受 SQL/正则注入。
- 目录成功扫描按来源正确 upsert 和失效。
- 失败/部分失败扫描不会错误失效旧资源。
- Consumer Group 存在但无成员与不存在正确区分。
- 实时搜索候选数、并发、单目标超时和总超时生效。
- 目录响应和审计不包含秘密或原始异常。
- `view` 与 `config` 权限正确隔离。

### 16.2 集成和构建验证

- 使用模拟连接服务和模拟扫描器验证 Controller/Service。
- `mvn test`、`mvn compile` 通过。
- `npm run build` 通过。
- 四种主题下表格、展开行和状态标签可读。
- 表格内部滚动，`window.scrollY = 0`。

### 16.3 真实测试环境验收

由用户在本机配置已轮换、最小权限的凭据后，按产品逐个启用：

1. 先在 `uat2-config-nacos / uat / public` 发现连接。
2. 验证一个数据库表关键词。
3. 验证一个 Kafka 或 RocketMQ Topic。
4. 验证一个 Consumer Group，确认无成员和不存在状态可区分。
5. 检查审计和普通日志中没有秘密。
6. 确认任何 `prd` 参数都被后端拒绝。

## 17. 完成标准

1. 用户能用一个搜索入口查询多种基础设施资源。
2. 结果明确显示环境、产品、实例、父资源和 Nacos Data ID 来源。
3. 默认目录搜索能快速返回，实时确认只访问候选连接。
4. 目录未命中的全环境实时搜索受独立权限和硬上限保护。
5. Consumer Group 能定位实例，并区分存在无成员与不存在。
6. 失败扫描不错误删除旧目录资源。
7. 不查询或返回业务数据、消息正文、文档内容、对象内容和连接秘密。
8. 生产环境在所有入口失败关闭。
9. 所有实时操作有审计记录。
10. 后端测试、编译、前端构建和浏览器布局验证通过。

## 18. 第一阶段不包含

- 生产环境资源搜索
- Redis Key/Value 搜索
- Zookeeper 无界递归搜索
- 数据库业务数据和任意 SQL
- 消息正文、ES 文档、MinIO 对象内容
- 创建、删除、修改 Topic、Consumer Group、Index、Queue、Bucket、库或表
- Consumer 客户端 IP、主机名和进程级成员明细
- 自动修复权限或网络问题
- 长期资源变更历史分析和告警

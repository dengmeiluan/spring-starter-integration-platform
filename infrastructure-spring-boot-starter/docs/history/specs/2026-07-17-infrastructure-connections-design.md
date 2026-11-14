# 基础设施连接中心设计

## 1. 状态与目标

- 日期：2026-07-17
- 状态：设计已批准，等待书面规格复核
- 目标项目：QuoteHub
- 第一阶段目标：从阿里云 MSE/Nacos 测试环境自动发现数据库及其他基础设施连接配置，在 QuoteHub 中以默认脱敏、按需显示或复制、短时返回、逐次审计的方式提供给获授权开发人员，用于本地调试。

本文不包含任何真实 AccessKey、AccessKeySecret、数据库或中间件密码、Token、服务地址以及完整 Nacos 配置正文。

“基础设施资源定位”依赖本阶段的连接发现和安全秘密读取能力，但会主动访问多个实例并查询系统元数据，使用独立页面、权限和规格，不纳入本规格的第一阶段完成标准。

## 2. 产品命名与菜单结构

MySQL、PostgreSQL、PolarDB 属于数据库管理系统，不统一称为中间件。产品总称采用“基础设施”，覆盖：

- 数据库：MySQL、PostgreSQL、PolarDB、ClickHouse、MongoDB 等
- 缓存：Redis
- 搜索引擎：Elasticsearch
- 消息队列：Kafka、RocketMQ、RabbitMQ
- 对象存储：MinIO
- 协调服务：Zookeeper
- 其他连接型基础服务

新增顶级菜单结构：

```text
基础设施
├── 连接中心
└── 资源定位
```

Nacos 是连接配置的发现来源，不作为这两个页面的父级产品概念。现有 Nacos 服务升级、配置管理和域名转换页面保持不动。

## 3. 已确认决策

### 3.1 接入方式

采用 QuoteHub 后端直连阿里云 MSE/Nacos：

1. 后端使用阿里云标准凭据提供链。
2. 后端调用 MSE/Nacos OpenAPI 发现实例、命名空间、Group 和 Data ID。
3. 后端只读取符合连接配置命名规则的配置正文。
4. 后端按基础设施类型解析并生成统一的脱敏连接模型。
5. 浏览器只接收结构化、脱敏后的数据，不接收完整配置正文。
6. 密码、SecretKey、Token、API Key 等秘密的显示和复制必须调用独立、受权限保护且可审计的后端接口。

不采用以下方式：

- 不让前端直接访问阿里云 API。
- 不使用现有前端 `/dm-auto-api` 配置正文接口作为秘密来源。
- 不把完整配置或秘密周期性同步到 QuoteHub 数据库。
- 不从 RDS、PolarDB、Redis 或其他产品侧尝试恢复密码。
- 不为未知类型把任意配置字段直接返回浏览器。

### 3.2 第一阶段实例范围

系统设计支持以下测试实例白名单：

- `uat2-config-nacos`
- `qa2-config-nacos`
- `uat-config-nacos`
- `dev-qa-config-nacos`

允许命名空间：

- `dev`
- `qa`
- `uat`

第一批只启用：

- 实例：`uat2-config-nacos`
- 命名空间：`uat`
- Group：`public`

`uat2-config-nacos` 已根据用户提供的阿里云控制台截图确认。后端仍以 MSE API 返回值做精确匹配，不做模糊匹配或自动纠错。

以下范围必须在后端失败关闭：

- `prd-config-nacos`
- 任意 `prd` 命名空间
- 未配置的 Region
- 未列入白名单的实例、命名空间和 Group
- 前端试图构造的任意白名单外目标

### 3.3 连接配置发现规则

后端先分页枚举 Data ID 元数据，再读取命中项正文。第一阶段允许以下连接配置文件：

- `*_conn.properties`
- `*_conn.yaml`
- `*_conn.yml`
- `*_conn.json`

实例、命名空间和 Group 还必须同时通过白名单。普通业务配置、应用配置和不符合连接配置命名规则的文件不能因为包含 `password`、`redis` 等关键词而被读取。

未知前缀但符合连接文件命名规则时，后端只返回 Data ID、实例、命名空间、Group、配置格式和“待适配”状态；不返回正文中的任何字段。

## 4. 支持类型

### 4.1 第一批明确适配

- MySQL
- PolarDB MySQL
- PostgreSQL
- PolarDB PostgreSQL
- Redis
- Elasticsearch
- Kafka
- RocketMQ

### 4.2 发现后按实际配置增加适配

- MongoDB
- ClickHouse
- RabbitMQ
- Zookeeper
- MinIO
- Cassandra
- Doris
- 其他实际存在的连接型基础服务

“支持所有类型”采用安全的渐进策略：所有符合连接文件规则的 Data ID 都能被发现，但只有已登记解析器的类型可以输出结构化字段和秘密操作。未知类型必须先补充解析器、字段白名单和测试，不能使用“返回所有键值”的通用兜底。

## 5. 总体架构

功能拆分为六个边界清晰的单元：

1. `MseNacosClient`：封装阿里云 SDK，只负责实例、命名空间、Data ID 列表和单条配置读取。
2. `InfrastructureConnectionPolicy`：执行 Region、实例、命名空间、Group、Data ID 和生产环境拒绝策略。
3. `InfrastructureTypeDetector`：根据 Data ID、配置格式和安全特征键判断基础设施类型。
4. `InfrastructureConnectionParserRegistry`：按类型选择解析器；未知类型不解析正文。
5. `InfrastructureConnectionService`：组织发现、解析、脱敏缓存、秘密即时读取和安全错误转换。
6. `InfrastructureConnectionController`：提供脱敏列表、刷新、显示和复制接口，复用现有 Spring Security 和审计机制。

每个解析器只声明该类型允许输出的普通字段和秘密字段。增加新类型时不修改已有解析器，避免类型之间的字段别名互相污染。

前端新增独立页面和 API 封装，不复用会返回完整正文的 `configApi`。页面不包含多人编辑和实时广播，因此使用 HTTP，不新增 WebSocket。

## 6. 云凭据和配置

### 6.1 凭据提供链

共享环境优先使用 RAM Role 或实例角色；本地开发允许通过后端进程环境变量提供已轮换、最小权限、临时的 AccessKey。实现使用阿里云标准凭据提供链，不创建明文凭据文件。

约束：

- 云凭据只存在于后端进程。
- 不写入前端、数据库、普通日志、审计表或 Git。
- API 请求不能携带 AccessKey、AccessKeySecret 或 STS Token。
- 项目只在 `.env.example` 或 `application.yml` 占位符中声明配置键。
- Agent 不读取项目根目录 `.env` 或任何 `.env.*` 真实配置。

后端配置表达：

- 功能开关
- 允许的 Region、实例、命名空间和 Group
- 第一批默认实例和命名空间
- 脱敏列表缓存秒数
- 秘密显示秒数
- 单次 Nacos 请求超时和分页大小

### 6.2 最小云权限

RAM 身份只需要：

- 查看指定 MSE/Nacos 实例
- 查看指定实例下的命名空间
- 分页列出 Nacos 配置元数据
- 读取允许的单条 Nacos 配置

不授予发布、修改、删除 Nacos 配置以及基础设施产品管理权限。

## 7. 数据发现流程

### 7.1 脱敏列表

1. Controller 校验登录状态和 `infra:connection:view`。
2. Service 读取后端启用的白名单。
3. Client 在允许 Region 内枚举 MSE/Nacos 实例。
4. Policy 精确过滤实例并拒绝生产范围。
5. Client 解析允许的命名空间和 Group。
6. Client 分页列出 Data ID 元数据。
7. Policy 只保留允许的连接配置文件名。
8. Client 只读取命中项正文。
9. TypeDetector 判断类型，Registry 选择对应解析器。
10. 解析器只产出已登记字段，随后立即丢弃正文引用。
11. Service 生成脱敏记录和不含秘密的解析告警。
12. Service 只将脱敏结果写入 60 秒内存缓存。
13. Controller 返回统一 `Result<T>`。

单条配置读取或解析失败不能导致整批失败。响应可包含成功记录和脱敏告警摘要，但不能包含 SDK 请求签名、配置正文和原始秘密值。

### 7.2 显示或复制秘密

1. 前端提交列表返回的 `connectionId` 和固定操作格式。
2. Controller 校验登录状态和 `infra:connection:config`。
3. Service 从脱敏缓存定位实例、命名空间、Group 和 Data ID。
4. Policy 再次执行完整白名单和生产拒绝校验。
5. Client 重新读取目标单条配置，不使用缓存秘密。
6. TypeDetector 和对应解析器重新解析本次操作需要的最小字段。
7. Service 返回单次显示或复制所需内容。
8. Controller 设置 `Cache-Control: no-store`。
9. 现有审计机制记录独立动作和结果。

秘密不能进入后端缓存、数据库、普通日志、审计错误详情、浏览器持久化存储或 URL。

## 8. 统一连接模型

脱敏列表记录包含：

- `connectionId`
- `regionId`
- `instanceId`
- `instanceName`
- `namespace`
- `group`
- `dataId`
- `configFormat`
- `category`
- `productType`
- `displayName`
- `endpointSummary`
- `principalSummary`
- `secretState`
- `parseStatus`
- `warning`
- `detailFields`

`category` 使用：`DATABASE`、`CACHE`、`SEARCH`、`MESSAGE_QUEUE`、`OBJECT_STORAGE`、`COORDINATION`、`UNKNOWN`。

`detailFields` 只能包含对应解析器登记的非秘密字段。秘密字段只在秘密接口中按需返回。

后端内部另使用不可序列化到 Controller 响应的 `SourceLocator`，包含 `connectionId`、稳定的 `connectionSourceKey`、`regionId`、云侧 `instanceId`、实例名、云侧 `namespaceId`、环境展示名 `namespace`、Group、Data ID、格式、分类和产品类型。资源定位只能复用该内部定位模型及短生命周期解析回调，不得自行读取 Nacos 或重建一条秘密获取链路。

### 8.1 类型字段示例

| 类型 | 可展示字段 | 秘密字段 |
|---|---|---|
| MySQL/PostgreSQL | Host、Port、Database、Username | Password |
| Redis | Host、Port、DB、Username、SSL | Password |
| Elasticsearch | Nodes、Protocol、Username | Password、API Key |
| Kafka | Bootstrap Servers、Security Protocol、SASL Mechanism、Username | SASL Password、JAAS Secret |
| RocketMQ | NameServer、Namespace、AccessKey | SecretKey、Token |
| MongoDB | Hosts、Replica Set、Database、Username | Password、URI Credential |
| RabbitMQ | Host、Port、Virtual Host、Username | Password |
| ClickHouse | Host、Port、Database、Username、Protocol | Password |
| MinIO | Endpoint、Bucket、AccessKey | SecretKey、Session Token |

### 8.2 无法直接使用的值

以下值不返回明文：

- `ENC(...)` 或其他密文
- `${...}` 环境变量引用
- 外部 Secret 引用
- 无法识别的认证结构
- 未知类型配置中的任意字段

页面显示“加密值”“外部引用”或“待适配”，并禁用相应秘密操作。

## 9. 后端 API

### 9.1 脱敏列表

`GET /api/infrastructure/connections`

权限：`infra:connection:view`

返回允许范围内的脱敏连接列表、后端允许的筛选项和脱敏告警。实例、命名空间和类型参数必须是后端允许集合的子集。

### 9.2 主动刷新

`POST /api/infrastructure/connections/refresh`

权限：`infra:connection:view`

清除目标实例和命名空间的脱敏缓存并重新发现连接，不保存秘密。

### 9.3 显示秘密

`POST /api/infrastructure/connections/{connectionId}/secret/reveal`

权限：`infra:connection:config`

请求指定解析器登记的秘密字段枚举；响应只包含该字段本次值和服务端生成的 `expiresAt`。前端最多显示 30 秒。

### 9.4 复制秘密或连接参数

`POST /api/infrastructure/connections/{connectionId}/secret/copy`

权限：`infra:connection:config`

每种类型只接受后端登记的固定复制格式。例如：

- 数据库：`PASSWORD`、`USERNAME_PASSWORD`、`CONNECTION_URL`
- Kafka：`SASL_PASSWORD`、`CLIENT_PROPERTIES`
- RocketMQ：`SECRET_KEY`、`CLIENT_PROPERTIES`
- Elasticsearch：`PASSWORD`、`API_KEY`、`CONNECTION_PROPERTIES`

不接受用户自定义模板。即使秘密仍处于显示状态，点击复制也必须重新调用后端，以产生独立审计记录。

## 10. 权限与审计

### 10.1 菜单权限

- 页面查看：`infra:connection:view`
- 显示或复制秘密：`infra:connection:config`

只有查看权限的用户可以读取脱敏列表，但看不到秘密操作按钮。秘密接口必须在后端再次校验 `config` 权限。

### 10.2 审计动作

审计动作至少区分：

- 查询基础设施连接
- 刷新基础设施连接
- 显示基础设施秘密
- 复制基础设施秘密
- 复制基础设施连接参数

复用现有 `sys_audit_log`，不新增表。审计记录包含用户、用户 ID、IP、时间、HTTP 方法、动作、不含秘密的连接标识、成功或失败状态以及脱敏错误原因。

秘密接口使用独立 Controller 方法和 `@AuditLog` 动作。业务层先把 SDK 和解析异常转换为安全错误，禁止把配置正文、密码、SecretKey、Token 或 API Key 放入异常消息。

## 11. 缓存与秘密生命周期

### 11.1 后端

- 只缓存脱敏连接记录和非秘密定位信息。
- 默认缓存 60 秒，按实例和命名空间隔离。
- 主动刷新立即使目标缓存失效。
- 不缓存配置正文、密码、SecretKey、Token、API Key、带认证信息的 URL、AccessKey 或 STS Token。

### 11.2 前端

- 秘密默认显示为掩码。
- 显示后只保存在组件内存中，30 秒后自动清除。
- 页面刷新、路由切换、组件卸载和重新加载列表时立即清除。
- 复制接口返回值写入剪贴板后不写入 React 状态。
- 不写入 localStorage、sessionStorage、IndexedDB、URL、日志或浏览器控制台。

网页无法可靠地定时清除操作系统剪贴板。复制后必须提示用户在使用后主动覆盖剪贴板内容。

## 12. 前端页面

### 12.1 路由和组件

- 父目录：基础设施
- 父路径：`/infrastructure`
- 菜单名称：连接中心
- 路由：`/infrastructure/connections`
- component：`infrastructure/connections`
- 页面文件：`frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- API 封装：独立 QuoteHub 后端 API，不复用 `dmAutoUtils.ts` 的配置正文接口

### 12.2 已批准布局

采用“分类/类型筛选 + 统一表格 + 右侧动态详情”：

1. 顶部显示连接总数、类型数、解析成功数、待适配数和缓存状态。
2. 工具栏提供实例、命名空间、分类、产品类型和关键词筛选，以及主动刷新。
3. 分类标签快速切换数据库、缓存、搜索引擎、消息队列、对象存储、协调服务和其他类型。
4. 统一表格展示 Data ID、分类、产品、地址或集群摘要、账号摘要、秘密状态、解析状态和操作。
5. 选择记录后，右侧动态详情区按类型展示安全字段和秘密操作。
6. 未识别类型只显示来源元数据和待适配原因。
7. 第一阶段不提供批量导出。

### 12.3 样式和滚动

- 根面板使用 `.page-panel`。
- 工具栏使用 `.toolbar` 和 `.toolbar-search`。
- 使用 `--qh-*` CSS 变量和 Ant Design token，不硬编码生产页面颜色。
- 表格同时配置 `scroll.x` 和 `scroll.y`。
- `scroll.y` 使用类似 `calc(100vh - 310px)` 的视口表达式。
- 表格滚动时 `window.scrollY` 保持为 0，侧边栏、顶栏和 tab 栏不移动。
- 支持 obsidian、frost、ocean、amber 四个主题。

## 13. 菜单增量

2026-07-17 已通过 `scripts/export_menu_context.py --compact` 只读核对当前数据库。当前不存在 `/infrastructure`、`/infrastructure/connections` 及对应权限。

实施阶段需要再次运行同一脚本确认当前上下文，然后只在对话中提供幂等增量 `INSERT` SQL：

1. 创建 type=0 的“基础设施”顶级目录。
2. 创建 type=1 的“连接中心”菜单，使用 `infra:connection:view`。
3. 创建 type=2 的秘密显示/复制按钮权限，使用 `infra:connection:config`。
4. 不填写任何自增 `id`。
5. 通过稳定 path 查询父菜单和新菜单 ID。
6. 不自动执行 SQL。
7. 不自动修改角色授权。

角色权限由用户通过现有角色管理功能决定。第一阶段建议只授权给管理员或确有本地调试职责的开发角色。

## 14. 错误处理

- 未配置云凭据：返回“后端未配置 MSE 只读凭据”。
- 云权限不足：返回“无权读取指定测试实例”。
- 实例或命名空间不存在：标记目标不可用，不扩大查询范围。
- 限流或临时故障：返回可重试提示和安全 Request ID，不返回请求签名。
- 单条配置失败：返回其他成功记录和脱敏告警。
- 未知类型：只返回来源元数据，禁用详情字段和秘密操作。
- 秘密为空、加密或外部引用：禁用对应操作并显示安全原因。
- `connectionId` 不存在或缓存过期：提示刷新列表。
- 任意生产范围或白名单外请求：后端直接拒绝。

## 15. 测试与验证

### 15.1 后端测试

至少覆盖：

- 允许和拒绝的连接文件命名规则
- `prd` 和所有白名单外范围失败关闭
- 八类首批产品的类型识别和字段解析
- 未知类型不返回任何正文键值
- URL、URI、JAAS 等结构中的秘密被移除或掩码
- `ENC(...)`、`${...}` 和外部引用不返回秘密
- 脱敏对象不包含原始 content 和秘密字段
- 缓存不保存秘密
- 秘密接口需要 `config` 权限
- 各类型复制格式枚举校验
- 敏感响应包含 `Cache-Control: no-store`
- 每个显示或复制端点产生独立审计动作
- SDK 和解析错误被转换为安全业务错误

使用模拟的 MSE 客户端完成自动测试，不需要真实云凭据。

### 15.2 构建和浏览器验证

- 后端执行 `mvn test` 和 `mvn compile`。
- 前端执行 `npm run build`。
- 无权限用户不能访问页面。
- 只有 `view` 权限时只显示脱敏列表。
- 具有 `config` 权限时才能显示和复制秘密。
- 显示秘密 30 秒后自动清除。
- 每次复制都重新调用后端并产生独立审计。
- 四个主题下表格和右侧详情可读。
- 表格内部滚动，`window.scrollY` 保持为 0。
- 网络响应、控制台和持久化存储中不存在秘密。

### 15.3 真实环境验收

自动测试和构建通过后，由用户在本机配置已轮换、最小权限、临时的 RAM 凭据，对 `uat2-config-nacos / uat / public` 执行真实发现验收。Agent 不要求用户在聊天中提供 AccessKeySecret、Token 或基础设施密码。

## 16. 第一阶段完成标准

1. 页面发现允许测试范围内的全部连接型 Data ID。
2. 八类首批产品可以输出安全的结构化连接字段。
3. 未知类型只显示来源元数据，不能泄露正文。
4. 列表、缓存、日志和审计不包含秘密或完整配置正文。
5. 秘密默认脱敏，显示限时 30 秒。
6. 每次秘密显示或复制都有独立权限校验和审计。
7. 生产环境和白名单外资源在后端失败关闭。
8. 不新增秘密存储表，不持久化秘密。
9. 菜单 SQL 不写自增 ID、不自动执行、不自动授权角色。
10. 后端测试、编译、前端构建和浏览器布局验证通过。

## 17. 第一阶段不包含

- 修改、发布或删除 Nacos 配置
- 直接修改任何数据库或基础设施数据
- 批量导出全量连接与秘密
- 保存个人常用连接或秘密历史
- 任何生产环境接入
- 从云产品侧恢复密码
- 前端自定义解析脚本或任意复制模板
- 新增 WebSocket 或多人协同协议
- 跨环境库、Schema、表、Index、Topic、Consumer Group 等资源定位；该功能由独立规格定义

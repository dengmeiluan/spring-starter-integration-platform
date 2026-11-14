# 基础设施固定凭据域与真实目录隔离增量设计

## 1. 文档状态与覆盖关系

- 日期：2026-07-25
- 状态：会话设计已确认，等待书面规格审阅
- 项目：QuoteHub
- 实施分支：`codex/infrastructure-validation`
- 编写时基线：`3f1bdb2`

本文是 `2026-07-21-infrastructure-production-resource-catalog-expansion-design.md` 的聚焦增量规格。旧规格继续定义产品范围、资源类型、只读扫描器、权限、审计、控制台链接和页面布局；本文只补充以下缺口：

1. 固定 `test` / `prod` 凭据域及客户端缓存隔离。
2. 生产 Provider 的查询操作硬隔离和凭据不暴露边界。
3. 测试 MSE/Nacos 与生产云目录的凭据选择规则。
4. `REAL` 与 `E2E` 资源目录、扫描状态和浏览器验收隔离。
5. 真实 Provider 验收必须满足的证据链。

发生冲突时，凭据选择、目录来源和真实验收以本文为准；产品查询范围仍以 2026-07-21 设计为准。本文不包含任何真实 AccessKey、AccessKeySecret、账号、密码、Token、连接串、内网地址或实例标识。

## 2. 已确认的安全结论

生产环境允许查询资源，但不暴露写权限能力或凭据，具体含义是：

- QuoteHub 可以使用受保护的生产服务端身份调用已经登记的查询 API。
- 生产身份无论实际 RAM 权限大小，都不能进入连接中心列表、短时显示、复制、资源目录响应、审计详情、日志、数据库、缓存或浏览器状态。
- QuoteHub 不枚举 RAM 用户、AccessKey、授权策略或其他具备写权限的账号，不引入 RAM 账号管理 SDK。
- 生产 Provider 接口和实现中不能存在创建、修改、删除、发布、重启、扩缩容、授权或凭据管理操作。
- 前端不能提交 SDK Action、Endpoint、凭据域、账号、连接串、SQL、Broker 地址或任意命令。
- 数据库表级查询必须使用独立登记且通过 `ReadOnlyCredentialVerifier` 的数据库账号；云身份不能替代数据库只读账号。

本设计保证的是“应用查询能力只读”和“凭据不暴露”，不能把一个实际拥有写权限的 RAM 身份自动降级成最小权限身份。运维侧仍应尽快把生产身份轮换为最小只读 RAM 身份；在此之前，Provider 硬隔离可以防止 QuoteHub 正常代码路径执行写操作，但不能消除服务端身份本身权限过大的剩余风险。

## 3. 当前实现缺口与数据事实

### 3.1 凭据选择缺口

当前 `DefaultAliyunCloudInventoryGateway` 和 `AliyunMseNacosGateway` 都通过默认凭据链创建 `com.aliyun.credentials.Client`。当前客户端缓存键分别只包含：

- 云目录：`productType + region`
- MSE/Nacos：`region`

因此相同 Region 内的测试和生产请求可能复用同一客户端，代码也无法证明请求使用了正确凭据域。`AliyunCatalogSourceRegistration` 与 `NacosCatalogSourceRegistration` 当前同样没有安全的凭据域选择模型。

### 3.2 目录来源缺口

当前 `infra_resource_catalog` 和 `infra_resource_scan_state` 没有目录来源字段，正常页面无法区分真实 Provider 数据和自动化 E2E 种子数据。

2026-07-25 的只读数据库核对结果为：

- 当前有 44 条 active 目录记录，`last_seen_at` 完全相同。
- 当前扫描状态的 `duration_millis` 均为 120，时间与种子批次一致。
- 两次真实刷新审计均为失败，错误码为 `SOURCE_DISCOVERY_FAILED`。
- 目录搜索成功和已有候选的“实时确认”不能证明 Provider 真实调用成功。

这些记录必须保留用于自动化回归，但不能继续作为真实能力验收证据。

## 4. 固定凭据域模型

### 4.1 域定义

系统只定义两个不可扩展的内部枚举值：

```text
AliyunCredentialDomain.TEST
AliyunCredentialDomain.PROD
```

它们在受保护的服务端配置中对应固定别名 `test` 和 `prod`。第一阶段不支持租户自定义别名、动态注册、数据库存储、页面编辑或运行期热切换。

环境到凭据域采用唯一映射：

| 业务环境 | 凭据域 | 允许 Provider |
|---|---|---|
| `dev` / `qa` / `uat` | `TEST` | Aliyun 云查询、MSE/Nacos 测试发现、自建只读来源 |
| `prod` | `PROD` | Aliyun 云查询、已登记自建只读来源；禁止 MSE/Nacos 配置发现 |

映射由后端根据已经规范化并通过 allowlist 的 `environment` 计算。注册配置不能覆盖该映射，请求参数更不能选择凭据域。

### 4.2 受保护配置

配置只允许通过项目外部的受保护环境变量注入。配置键可以进入 `application.yml` 占位符，值不得写入仓库：

```yaml
quotehub:
  infrastructure:
    credential-domains:
      test:
        enabled: ${QUOTEHUB_INFRA_ALIYUN_TEST_ENABLED:false}
        access-key-id: ${QUOTEHUB_INFRA_ALIYUN_TEST_ACCESS_KEY_ID:}
        access-key-secret: ${QUOTEHUB_INFRA_ALIYUN_TEST_ACCESS_KEY_SECRET:}
      prod:
        enabled: ${QUOTEHUB_INFRA_ALIYUN_PROD_ENABLED:false}
        access-key-id: ${QUOTEHUB_INFRA_ALIYUN_PROD_ACCESS_KEY_ID:}
        access-key-secret: ${QUOTEHUB_INFRA_ALIYUN_PROD_ACCESS_KEY_SECRET:}
```

约束如下：

- Agent 不读取项目 `.env`，也不通过命令打印上述变量。
- 凭据配置对象不得使用 Lombok `@Data`、自动生成 `toString()`、`equals()` 或 `hashCode()`。
- 凭据字段不得出现在 Controller DTO/VO、Swagger 模型、业务实体或 MyBatis 映射中。
- 凭据配置只暴露“为指定域创建 SDK Credential”的窄方法，不提供面向业务代码的明文 getter。
- 由于阿里云 SDK 接口需要字符串，不能宣称 JVM 内存中从未出现明文；能保证的是不持久化、不序列化、不记录、不返回，并缩短中间对象生命周期。
- 缺少某个域的完整配置时，该域整体 fail-close，返回安全错误，不回显缺少的具体字段和值。

### 4.3 客户端创建与缓存

新增 `InfrastructureAliyunCredentialProvider`，职责只包括：

1. 接受内部枚举 `TEST` 或 `PROD`。
2. 校验该域已启用且配置完整。
3. 创建对应的阿里云 SDK Credential。
4. 永不暴露 AccessKey、账号身份或原始配置。

云目录网关的客户端缓存键调整为：

```text
credentialDomain + productType + region
```

MSE/Nacos 网关的客户端缓存键调整为：

```text
credentialDomain + region
```

即使产品和 Region 相同，`TEST` 与 `PROD` 也必须创建不同 SDK 客户端和锁对象。基础设施模块不得再使用无域参数的默认 `new com.aliyun.credentials.Client()`。

## 5. Provider 级查询硬隔离

### 5.1 调用链

```text
HTTP 查询或调度任务
    -> 服务端已登记 SourceRegistration
    -> 环境规范化与产品 allowlist
    -> 环境映射为固定 CredentialDomain
    -> QueryOperation allowlist
    -> 对应域的 SDK Client
    -> 安全响应映射
    -> SafeResourceAttributeValidator
    -> REAL 目录
```

任何一步失败都不得退回默认凭据链、另一个凭据域、Nacos 原文、写权限账号或已有 E2E 目录。

### 5.2 查询操作模型

内部只允许强类型的 `InfrastructureQueryOperation`，不接收字符串 Action。第一阶段允许的云操作为：

| 产品 | 允许操作 | 禁止操作举例 |
|---|---|---|
| RDS | `DescribeDBInstances`，经专项审核后可加 `DescribeDatabases` | Create、Modify、Delete、Restart、Grant |
| PolarDB | `DescribeDBClusters`，经专项审核后可加 `DescribeDatabases` | Create、Modify、Delete、Restart、Scale |
| Kafka | `GetInstanceList`、`GetTopicList`、`GetConsumerList` | CreateTopic、DeleteTopic、Send、ResetOffset |
| RocketMQ | `OnsInstanceInServiceList`、`OnsTopicList`、`OnsGroupList` | Create、Update、Delete、Send、ResetOffset |
| Elasticsearch | `ListInstance`；深层资源按旧规格单独启用 | Create、Update、Delete、Restart、写索引 |
| Redis | `DescribeInstances` | Create、Modify、Delete、Flush、配置修改 |
| MSE/Nacos | 仅 `TEST` 域的 List/Get 配置发现 | `PROD` 域任意 MSE/Nacos 调用、发布配置 |

Provider 设计规则：

- 网关接口只暴露 list/find/describe 语义方法，不能提供通用 `invoke(action, payload)`。
- Query Operation 由服务端方法固定决定，不能从前端字段映射。
- 环境、域、产品、操作校验必须在取得或创建 SDK 客户端之前完成。
- 每次 SDK 调用前再次执行操作 allowlist，防止缓存对象绕过新策略。
- SDK 原始响应不得直接序列化；只映射登记过的安全字段。
- 不增加 RAM、账号、AccessKey、授权策略、凭据管理或云资源写 API 的 SDK 依赖。

### 5.3 生产初始范围

第一批生产注册仍只启用 RDS 与 PolarDB，允许查询云实例和安全元数据。Kafka、RocketMQ、Elasticsearch、Redis 的生产代码保持查询能力，但在对应生产 SourceRegistration、产品开关和真实只读响应验收完成前保持禁用。

生产数据库深层能力分两层：

1. 云 OpenAPI 元数据：允许使用 `PROD` 域查询实例；数据库名仅在登记且审核过的只读 OpenAPI 支持时开放。
2. Database / Schema / Table：必须使用独立登记的数据库账号，并先通过 `ReadOnlyCredentialVerifier`。无法证明只读时返回 `READONLY_CREDENTIAL_REQUIRED`，不退回任何普通、管理员或写权限账号。

### 5.4 自建 RocketMQ

自建 RocketMQ 使用独立的服务端只读身份，不归入阿里云 `TEST` / `PROD` AccessKey 配置。它只允许列出或描述 Instance、Topic 和 Consumer Group。

- 只读身份不进入连接中心和资源定位响应。
- 页面不提供显示或复制账号密码。
- 控制台链接不拼接账号、密码或 Token。
- 若只读身份缺失或验证失败，该来源关闭，不使用其他账号兜底。

## 6. 生产响应、日志与审计边界

### 6.1 允许返回

- 环境、Region、产品、资源类型、资源名称。
- 已审核的实例显示名、状态、版本、规格摘要。
- Database / Schema / Table、Topic、Consumer Group、Index / Alias / Data Stream 等只读目录名称。
- 目录新鲜度、扫描状态、安全错误码和固定控制台深链。
- 固定目录来源标识 `REAL`。

### 6.2 永不返回或持久化

- AccessKey ID、AccessKey Secret、Token、Authorization Header。
- 用户名、密码、完整 JDBC/Redis/ES/MQ 连接串。
- 任何具备写权限或权限未知的账号信息。
- RAM 用户、AccessKey 列表、授权策略和角色信任关系。
- Nacos 完整配置正文、数据库业务行、ES 文档、Redis Key/Value、MQ 消息正文。
- SDK 原始请求、原始响应和未清洗异常消息。

生产凭据域不能被转换为 `InfrastructureConnection`，因此不参与连接中心的 reveal/copy 流程。即使用户拥有 `infra:connection:config` 或 `infra:resource-locator:config`，也不能显示或复制生产云身份、自建服务身份或写权限账号。

控制台深链只负责导航，不携带凭据、不代理登录，也不授予云权限。外部控制台最终可执行什么操作取决于用户浏览器中独立的阿里云登录身份；真实验收应使用只读云角色。QuoteHub 不能把高权限控制台会话包装成“只读页面”。

### 6.3 安全审计字段

审计只记录：

- 固定域标签 `TEST` / `PROD`
- Provider、产品、Region、查询操作
- 请求 ID、开始/结束时间、结果数量
- 成功/失败状态和安全错误码

不记录凭据身份、Secret、连接串、Nacos 原文、Header、SDK 请求对象或原始异常正文。失败统一映射已有安全错误码；凭据域缺失或不匹配使用 `SOURCE_DISABLED` / `SOURCE_REGISTRATION_INVALID`，不新增包含配置细节的错误文本。

## 7. REAL 与 E2E 目录硬隔离

### 7.1 数据模型

新增内部枚举：

```text
InfrastructureCatalogOrigin.REAL
InfrastructureCatalogOrigin.E2E
```

对两张表增加非空 `catalog_origin varchar(16)`：

- `infra_resource_catalog`
- `infra_resource_scan_state`

隔离要求：

- 资源唯一键调整为 `(catalog_origin, resource_key)`。
- 扫描状态唯一键调整为 `(catalog_origin, source_key)`。
- 所有 select/upsert/increment/reset/inactive/verify 操作必须显式携带 origin。
- `resource_key` 和 `source_key` 的稳定哈希算法不掺入 origin；origin 是独立的数据分区维度。
- Mapper 缺少 origin 时必须 fail-close，不能默认查询全部来源。

### 7.2 来源赋值

- 真实 Aliyun、MSE/Nacos、自建 RocketMQ Provider 的调度、刷新和验证只写 `REAL`。
- 自动化 fixture、测试脚本和 E2E 准备数据只写 `E2E`。
- Controller 请求中不存在 `origin` 或 `includeE2e` 参数。
- 任意非 E2E 的正常应用运行上下文固定查询 `REAL`，与被扫描的业务环境是 dev、qa、uat 还是 prod 无关。
- 专用自动化 `e2e` Spring Profile 固定查询 `E2E`，该 Profile 不允许加载真实凭据域。
- 专用自动化 `e2e` Spring Profile 必须关闭真实 Provider 调度器和手动真实刷新入口。

因此同一数据库可以保留自动化数据，但正常浏览器和真实验收看不到 E2E 数据；自动化进程也不能误用真实凭据。

### 7.3 当前数据迁移

当前目录数据不能用名称前缀猜测来源，因为部分 E2E 资源使用了正常业务风格名称。迁移必须采用受控清单：

1. 先停止旧版本调度器并临时关闭刷新入口，避免分类期间出现并发写入。
2. 迁移前只读导出当前 `resource_key`、`source_key` 与扫描批次摘要，不导出 `safe_attributes`。
3. 再次确认不存在成功的真实 Provider 刷新审计；若状态与本设计记录不一致，停止迁移并人工分类。
4. 先把 `catalog_origin` 以 nullable 方式加入两张表。
5. 仅按预检清单中的精确 key 把现存自动化记录回填为 `E2E`，禁止按名称 LIKE 或时间范围模糊更新。
6. 确认没有 null 后改为 NOT NULL，并替换唯一索引为复合唯一索引。
7. 部署新应用后再开启真实 Provider，由新版本写入 `REAL`。

若回填数量、唯一索引或审计预检不符合预期，迁移停在真实 Provider 尚未开启的状态，不删除现有记录。旧应用不允许在已经出现 REAL/E2E 复合键后直接回滚运行；实施计划必须提供与增量 DDL 配套的恢复步骤。

数据库写操作必须遵守仓库规则：先通过 `scripts/db_tool.py` 预演并核对影响行数，得到用户明确确认后才使用 `--execute`。本设计阶段不执行 DDL 或数据更新。

### 7.4 页面表现

资源定位页正常模式只展示 `REAL`：

- 页面状态区显示“真实 Provider 目录”。
- 搜索、详情、选项、实时确认、刷新和控制台链接都使用同一固定 origin 上下文。
- 详情 Drawer 不能混入另一个 origin 的 location。
- 已有 E2E 候选不能作为 REAL 实时确认的目标。
- REAL 目录为空时显示真实空状态，不回退展示 E2E 数据。

## 8. 错误处理与失败关闭

| 场景 | 行为 |
|---|---|
| `TEST` / `PROD` 凭据未配置完整 | 对应域禁用，返回安全错误 |
| 请求环境与固定域映射不一致 | 在创建 SDK Client 前拒绝 |
| 生产请求命中 MSE/Nacos | 返回 `SOURCE_DISABLED`，不调用 SDK |
| 产品或查询操作不在 allowlist | 返回 `SOURCE_DISABLED` |
| SDK 返回 403 或身份无权限 | 记录安全错误码，不更换域或账号重试 |
| 数据库账号只读状态无法证明 | 返回 `READONLY_CREDENTIAL_REQUIRED` |
| REAL 目录为空 | 返回真实空结果，不查询 E2E |
| REAL 刷新失败 | 保留旧 REAL 目录并记录失败状态，不复制 E2E 数据 |
| SDK 原始异常包含请求或凭据细节 | 丢弃原文，仅保留安全错误码和合规 Request ID |

生产请求不允许出现以下兜底：默认 SDK 凭据链、`TEST` 域、Nacos 普通账号、数据库普通账号、写权限账号、E2E 目录或前端提交的连接信息。

## 9. 实施边界与代码落点

预计只改动以下边界，详细文件清单在用户批准本规格后由实施计划给出：

1. `InfrastructureProperties`：增加固定凭据域配置，保持秘密对象不可打印。
2. 新增 `AliyunCredentialDomain` 与 `InfrastructureAliyunCredentialProvider`。
3. `AliyunCloudInventoryGateway` / `DefaultAliyunCloudInventoryGateway`：显式域参数、操作 guard 和三维缓存键。
4. `MseNacosGateway` / `AliyunMseNacosGateway`：只接受 `TEST` 域并按域隔离缓存。
5. `AliyunCloudInventoryProvider` / `NacosConnectionProvider`：从环境派生域，调用前校验。
6. 目录实体、Mapper、服务和查询上下文：加入 `catalog_origin` 硬隔离。
7. 前端资源定位页：展示 REAL 来源状态，不增加 origin 选择器。
8. 增量 DDL 与受控回填 SQL：只在实施计划和数据库预检后交付。

不在本增量范围内：

- 重写资源定位页面布局。
- 新增云资源写操作。
- 新增 RAM 账号/权限管理页面。
- 让用户在页面录入或切换云凭据。
- 生产 Nacos 发现。
- 自动轮换云凭据。
- 把真实凭据写入数据库或仓库。

## 10. TDD 与自动化验证

### 10.1 凭据域测试

- `dev` / `qa` / `uat` 只映射到 `TEST`，`prod` 只映射到 `PROD`。
- 相同产品和 Region 的 TEST/PROD 调用创建两个不同 Client。
- MSE/Nacos 的 PROD 调用在 ClientFactory 调用前失败。
- 缺失凭据不回退默认 Credential Chain。
- DTO/VO 和 OpenAPI 模型中不存在 credentialDomain、AccessKey、账号、密码或连接串输入字段。
- 凭据配置对象的 `toString()`、序列化和异常输出不包含秘密字段值。

### 10.2 Provider 查询硬隔离测试

- 记录型假 SDK 断言只调用已登记 list/find/describe 方法。
- 每个产品的写操作名称和通用 Action 调用入口都不存在于 Provider 接口。
- 前端无法构造自定义 Action、Endpoint、Region 外值或实例通配符。
- 403、超时、分页异常和部分结果都只返回安全错误。
- RAM 用户、AccessKey 和策略查询 API 从依赖和调用记录中均不可达。

### 10.3 目录来源测试

- Mapper 每个查询和更新语句都要求 `catalog_origin`。
- 同一 `resource_key` 可以分别存在于 REAL 和 E2E 分区，互不更新或失效。
- 正常 Profile 的 search/options/detail/verify/refresh 只读写 REAL。
- E2E Profile 只读写 E2E，凭据域 Bean 不加载真实配置，真实 Provider 调度和刷新入口不可达。
- REAL 为空时不返回 E2E；E2E 记录不能被 REAL verify 确认。
- REAL 扫描失败不会更新 E2E 的 scan state，反之亦然。

### 10.4 秘密不暴露测试

- 搜索、详情、选项、刷新、验证和控制台链接响应不含敏感字段。
- 审计资源和错误消息通过敏感字段 denylist。
- `safe_attributes` 拒绝 username、password、secret、token、credential、authorization、connectionString 及等价变体。
- 日志测试只允许固定域标签、操作名、Request ID 和计数。
- 生产连接中心 reveal/copy 对云身份、自建身份和权限未知账号始终拒绝。

## 11. 真实 Provider 浏览器验收

自动化测试通过后，真实验收必须按以下顺序执行：

1. 用户在本机受保护配置中放入已经轮换的 TEST/PROD 身份；Agent 不读取或打印值。
2. 使用 `dev` Profile 启动后端，确认测试 MSE/Nacos 使用 TEST 域，生产 RDS/PolarDB 使用 PROD 域。
3. 对单个已登记来源执行刷新，必须获得 Provider API 成功和 `catalog_origin = REAL` 的目录写入。
4. 通过只读数据库查询确认 REAL 资源和 REAL scan state 已落库，且 E2E 记录仍保留在独立分区。
5. 使用内嵌浏览器正常登录，在资源定位页搜索已知真实实例、库表或资源名称。
6. 验证搜索、筛选、详情 Drawer、刷新、实时确认和控制台链接均来自 REAL 目录。
7. 验证生产 RDS/PolarDB 只展示云元数据；没有已验证数据库只读账号时，表级查询明确返回 `READONLY_CREDENTIAL_REQUIRED`。
8. 验证页面 DOM、HTTP 业务响应、普通日志、审计、目录表和扫描状态中没有凭据、账号、密码、Token 或完整连接串。
9. 验证 E2E 名称不出现在正常页面，REAL 为空时不会显示种子数据。
10. 保存脱敏验收证据：Provider/产品/环境、成功时间、资源计数、审计状态和浏览器截图；不保存真实秘密或完整连接信息。

以下情况不算真实验收成功：

- 只运行单元测试或 mock E2E。
- 只搜索到已有种子目录。
- 只对种子候选执行“实时确认”。
- Provider 刷新失败但页面仍展示旧数据。
- 目录记录没有明确 `REAL` 来源。
- 需要把凭据粘贴到聊天、前端或数据库才能通过。

## 12. 完成标准

1. TEST/PROD 采用固定服务端凭据域，环境到域的映射不可被请求或注册配置覆盖。
2. SDK Client 缓存按域、产品、Region 隔离，基础设施模块不再使用默认凭据链。
3. 生产 Provider 只有查询操作，不存在云资源、账号、权限或凭据写操作路径。
4. 生产可以查询已批准资源，但任何生产身份和写权限账号都不能显示、复制、返回或持久化。
5. 数据库表级查询只使用通过验证的独立只读账号，否则 fail-close。
6. 生产 Nacos 始终不可达；测试 Nacos 只使用 TEST 域并保持原文瞬时处理边界。
7. REAL/E2E 在目录、扫描状态、服务和 API 全链路隔离，正常页面只展示 REAL。
8. 真实 Provider 刷新成功、REAL 落库、浏览器可见、审计成功和秘密不暴露五项证据同时成立。
9. 后端测试与编译、前端测试与构建、数据库预检和内嵌浏览器 E2E 全部通过。

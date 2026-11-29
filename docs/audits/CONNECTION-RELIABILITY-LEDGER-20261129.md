# 逐连接可靠性台账（2026-11-29）

生产 329 条连接，按「能否连上 / 能否生成资源 / 能否验证」逐产品盘点。
数据源：`GET /api/infrastructure/connections`(329) + `/resource-locator/sources`(308) + `/resource-locator/options`。
宿主 `20261129042625`（starter 2.0.358）。

> 2026-11-29 更新：OSS 资源已打通并落库（2.0.358），见三、四。

## 一、总览

| 判定 | 条数 |
|---|---|
| 可靠（可达且资源>0） | **171**（OSS 4 条纳入） |
| 可达·零资源 | **0** |
| 可达·权限受限（见下） | 2 |
| 可达·认证失败 | 1（ES uat） |
| 不可达 | 32 |
| 未验证（prod 禁主动探测） | 118 |
| 不适用（DINGTALK，webhook 验证有副作用） | 2 |
| 环境未配置（uat 空配置） | 5 |

## 二、逐产品：可解析层次与验证方式

| 产品 | 连接 | 扫描器 | 产出的资源层次 | 验证器 | 生产实测 |
|---|---|---|---|---|---|
| MYSQL / POLARDB_MYSQL | 46 / 41 | 数据库扫描器 | INSTANCE·DATABASE·SCHEMA·TABLE | 扫描器型 | 26/26 可达，资源 **441,664 / 531,503** |
| POSTGRESQL / POLARDB_POSTGRESQL | 3 / 21 | 同上 | 同上 | 同上 | 可达 2/13，合计 **160,176**；**本轮修 pg_class 后 dataapi qa 3→2866** |
| KAFKA | 66 | Kafka 扫描器 | INSTANCE·TOPIC·CONSUMER_GROUP | Kafka Admin | 41 可达，**46,536** |
| ROCKETMQ | 31 | RocketMQ 扫描器 | INSTANCE·TOPIC·CONSUMER_GROUP | RocketMQ Admin | 5 可达，**2,420**；15 条曾被误标「不可达」见 §三·2 |
| RABBITMQ | 6 | RabbitMQ 扫描器（云 OpenAPI） | INSTANCE·QUEUE·EXCHANGE | 端点 TCP | 4 可达，**1,580**（腾讯 400+388、阿里 289 队列） |
| ELASTICSEARCH | 17 | ES 扫描器 | INSTANCE·INDEX·ALIAS·DATA_STREAM | ES 只读探针 | 8 可达，**3,072**；1 条 AUTH_FAILED |
| REDIS | 72 | Redis 扫描器 | **仅 INSTANCE**（产品无键级扫描器） | Lettuce 只读 | 45 可达，45（1 条/连接，诚实） |
| MILVUS | 5 | Milvus 扫描器 | INSTANCE·COLLECTION | 端点 TCP | 1 可达，**4** |
| **OSS/COS** | 6 | **本轮新增**（桶即 INSTANCE） | **仅 INSTANCE（桶）**；对象级需云 OpenAPI（未接入） | **本轮新增** 端点 TCP | 4 条 qa/uat 实调 **REACHABLE（2–16ms）**；资源生成曾卡在 4 层代码闸门（见三） |
| ORACLE / SQLSERVER | 3 / 3 | **无扫描器** | — | 端点 TCP（均有产品注册） | 各 1 条不可达、2 条未验证（含 prod） |
| CANAL | 3 | **无扫描器** | 配置是 **SSH 到宿主机**（`192.168.19.203:22`），非数据面 | 端点 TCP | qa 不可达、uat 空配置 |
| KETTLEPACK | 3 | **无扫描器** | 配置是 **HTTP 服务地址**（`*.svc.cluster.local:9089`） | 端点 TCP | qa 不可达（集群内域名，宿主机外不可解析） |
| DINGTALK | 3 | **无扫描器** | 仅是 webhook token，**无资源可枚举** | **不适用** | — |

## 三、OSS 资源曾经恒 null：四层闸门，前三层是代码常量，不是宿主配置

**先更正上一版结论**。上一版写成「宿主 yml 的 `allowed-products` 未列 OSS」——
**错误**。`/resource-locator/refresh-sources` 实测已含 `OSS ×2`（tencent-qa /
tencent-uat），允许位置是对的。真正卡住的是代码里的四层，逐层修完才通：

| 层 | 位置 | 症状 | 修法 |
|---|---|---|---|
| 1 产品枚举 | `InfrastructureProductType` | 无 `OSS`，扫描器无法接入 | 加枚举值 |
| 2 允许位置 | `InfrastructureResourcePolicy.NACOS_CONNECTION_PRODUCTS` | 恒 10 项、无 OSS → 扫描器装配了也永不派发 | 加 OSS |
| 3 资源类型 | `policy.supports(product,type)`（`EnumSet.allOf` 空过滤） | `/options` 400 | 加 OSS→INSTANCE 分支 |
| 4 扫描能力 | 扫描器未声明 `supportedResourceTypes` | `intersectSupported` 把 OSS 过滤成空集 → `INVALID_REQUEST` | 显式声明 `{INSTANCE}` |

第 4.5 层（2026-11-29 本轮）：**扫描跑通了但结果入不了库**。日志形态极具误导性——
`[OSS-SCAN] completed resources=1` 紧接着 `status=FAILED errorCode=INVALID_REQUEST`，
没有栈、没有字段名。逐点埋点（validateSource / key recompute / toEntities）全不命中，
最后靠 coordinator 的完整堆栈才落到
`InfrastructureResourceCatalogServiceImpl.copyLocatorSnapshot:673`。

**根因是同一事实写了三份**。连接域 category 在写入端有两处、校验端有两处：

| 位置 | 角色 | OSS 应有值 | 修复前 |
|---|---|---|---|
| `DefaultInfrastructureConnectionResolver.category()` | 写 locator | `OBJECT_STORAGE` | ✅ 已有 |
| `InfrastructureResourceLocatorServiceImpl.locatorCategoryOf()` | 反推 locator | `OBJECT_STORAGE` | ✅ 已有 |
| `InfrastructureResourceCatalogServiceImpl.expectedLocatorCategory()` | 校验 locator | `OBJECT_STORAGE` | ❌ 落 `default` 抛 |
| `InfrastructureResourceCatalogServiceImpl.LOCATOR_CATEGORIES` | 白名单 | 含该值 | ❌ 未收录 |

任一处漏掉，扫描结果都进不了库，**且对外只回「The infrastructure request is invalid」**，
看不出漏在哪一层。这是本仓第 N 次「加枚举值漏一处」事故，所以本轮不留口头约定，
直接上门禁 `LocatorCategoryWhitelistCoverageTest`：枚举全部 `InfrastructureProductType`，
问两侧结果必须相等且必须在白名单内；负控实测撤掉 OSS 分支 → 2 条精确红
（`[OSS: resolver=OBJECT_STORAGE catalog=null]`）。

> 附带发现：`category()` 对 CANAL / KETTLEPACK 返回 `DATA_PIPELINE`、DINGTALK 返回
> `INTEGRATION`，这两个值同样不在白名单内——但它们**不在** `InfrastructureProductType`
> 枚举里，走不到 `copyLocatorSnapshot`，因此不影响本轮；若将来把这三类纳入 catalog，
> 必须同步扩白名单（门禁会在那时立刻变红）。

## 四、本轮修复与实证

| 修复 | 证据 |
|---|---|
| PG 目录枚举 `information_schema`→`pg_class/pg_namespace` | `polarpg_dataapi_conn qa` **3 → 2866**（tables=2860），抽屉里是真实业务表 `dwd_cs_bond_implied_rating` / `dws_fund_performance` |
| OSS 端点坐标 + 验证器注册 | 4 条 qa/uat **REACHABLE**（`ENDPOINT_REACHABLE_AUTH_NOT_VERIFIED`，2/2/3/16ms） |
| OSS 能力注册表可验证性 | 跨表一致性门禁：端点验证器产品必须 `connectivityVerifiable=true` |
| OSS 扫描器 + 枚举 + 属性白名单 + 资源类型映射 | 后端 4952/0 |
| OSS locator category 两处补齐（2.0.358） | `LocatorCategoryWhitelistCoverageTest` 4/4，含负控 |
| **OSS 资源生产落库（2.0.358 发版 20261129042625）** | 定向 `POST /resource-locator/refresh {product:OSS}` **qa 2/2、uat 2/2 SUCCESS**（此前恒 FAILED/INVALID_REQUEST）；`POST /search {productTypes:[OSS]}` 返回 **2 个逻辑桶** `dmdata-shanghai` / `uat-sftpgo`（INSTANCE）；日志 4 条源各 `completed resources=1`，无 failure 行 |

## 五、诚实边界

1. **REDIS 只有 INSTANCE**：72 条连接各 1 个资源，是「产品无键级扫描器」的真实形态，
   不是漏扫。要 key 级需新写 SCAN 型扫描器（会引入大 key 遍历成本）。
2. **prod 114 条未验证**：生产禁主动探测（`verification` 只放开测试域），
   这是安全边界，不是能力缺失。
3. **`polarpg_price_conn(qa/uat)` = 1**：`READONLY_VERIFICATION_FAILED`，
   uat 日志实证 `database "price" does not exist` —— 配置指向的库不存在。
4. **`polarpg_tool_conn(qa)` 不可达**、`prod` 资源为 1：网络与配置事实。
5. **OSS 对象级清册未实现**：需云 OpenAPI（阿里云 OSS / 腾讯 COS ListObjects）与读权限。

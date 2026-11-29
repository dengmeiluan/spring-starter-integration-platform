# 逐连接可靠性台账（2026-11-29）

生产 329 条连接，按「能否连上 / 能否生成资源 / 能否验证」逐产品盘点。
数据源：`GET /api/infrastructure/connections`(329) + `/resource-locator/sources`(308) + `/resource-locator/options`。
宿主 `20261129042625`（starter 2.0.358）。

> 2026-11-29 更新：OSS 资源已打通并落库（2.0.358），见三、四。

## 一、总览

| 判定 | 条数 |
|---|---|
| 可靠（可达且资源>0） | **189**（reachable） |
| 可达·零资源 | **0** |
| **可达但连不上（清单见 `CONNECTION-LISTS-20261129.md`）** | **5** = ES(uat) 认证失败 1 + PolarDB PG(qa/uat) 权限受限 2 + MySQL qa 握手失败 2 |
| 认证失败 / 权限受限（已含上行） | 1 / 2 |
| 不可达 | **14**（每条经宿主 TCP 独立复核「TCP 不通」） |
| 未验证（prod 禁主动探测） | 121 |
| └ 其中**有扫描成功被动证据**（同产品+环境来源 itemCount>0） | **108**（ES7/KAFKA22/MILVUS2/MYSQL16/POLARDB_MYSQL15/POLARDB_PG7/PG1/RABBITMQ2/REDIS25/ROCKETMQ11） |
| └ 无任何证据（全为特殊/不可达产品） | **13**（CANAL2/KETTLEPACK2/ORACLE2/SQLSERVER2/DINGTALK3/OSS-prod2） |
| 不适用（DINGTALK，webhook 验证有副作用） | 2 |
| 环境未配置（uat 空配置） | 5 |

## 二、逐产品：可解析层次与验证方式

| 产品 | 连接 | 扫描器 | 产出的资源层次 | 验证器 | 生产实测 |
|---|---|---|---|---|---|
| MYSQL / POLARDB_MYSQL | 46 / 41 | 数据库扫描器 | INSTANCE·DATABASE·SCHEMA·TABLE | 扫描器型 | 26/26 可达，资源 **441,664 / 531,503** |
| POSTGRESQL / POLARDB_POSTGRESQL | 3 / 21 | 同上 | 同上 | 同上 | 可达 2/13，合计 **160,176**；**本轮修 pg_class 后 dataapi qa 3→2866** |
| KAFKA | 66 | Kafka 扫描器 | INSTANCE·TOPIC·CONSUMER_GROUP | Kafka Admin | 41 可达，**46,536** |
| ROCKETMQ | 31 | RocketMQ 扫描器 | INSTANCE·TOPIC·CONSUMER_GROUP | RocketMQ Admin | **20 可达**（qa/uat 复验全绿，含 15 条 TDMQ 曾误标见 §三·2），**2,420** |
| RABBITMQ | 6 | RabbitMQ 扫描器（云 OpenAPI） | INSTANCE·QUEUE·EXCHANGE | 端点 TCP | 4 可达，**1,636**（腾讯 400+388、阿里 289 队列 + 56 交换机）；**EXCHANGE 自 2.0.362 起走阿里云 `ListExchanges`（此前恒 0：既误以为云无接口，又漏改 NACOS 云托管分支）** |
| ELASTICSEARCH | 17 | ES 扫描器 | INSTANCE·INDEX·ALIAS·DATA_STREAM | ES 只读探针 | 8 可达，**3,072**；1 条 AUTH_FAILED |
| REDIS | 72 | Redis 扫描器 | **仅 INSTANCE**（产品无键级扫描器） | Lettuce 只读 | 45 可达，45（1 条/连接，诚实） |
| MILVUS | 5 | Milvus 扫描器 | INSTANCE·COLLECTION | 端点 TCP | 1 可达，**4** |
| **OSS/COS** | 6 | **本轮新增**（桶即 INSTANCE） | **仅 INSTANCE（桶）**；对象级需云 OpenAPI（未接入） | **本轮新增** 端点 TCP | 4 条 qa/uat 实调 **REACHABLE（2–16ms）**；资源生成曾卡在 4 层代码闸门（见三） |
| ORACLE / SQLSERVER | 3 / 3 | **2.0.366 起全链就绪**（驱动引包 + 枚举 + locator category + 策略授权 + `driverProperties` 方言超时） | INSTANCE·DATABASE·SCHEMA·TABLE（待网络放通） | 端点 TCP | **生产定向刷新实测**：`refresh {product:ORACLE/SQLSERVER}` → HTTP 200 + `SOURCE_UNREACHABLE`；日志 `oracle.jdbc.driver.T4CConnection` / `sqlState=08006 Network Adapter could not establish`——**驱动、URL、超时全在跑，唯一阻塞是 1521/1433 端口不通**；安全组放通即产出表级元数据 |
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

## 三之二、RocketMQ「不可达」误判：TDMQ 不支持集群信息接口（2.0.359）

生产原 32 条「不可达」里 **15 条**是腾讯云 TDMQ RocketMQ。但它们在宿主上
`bash /dev/tcp` 实测**全部连得通**，且各自都扫描出过资源（1 项/连接）。

**取证方式**：用应用自带的 rocketmq-client 4.9.8（从 fat jar `BOOT-INF/lib` 取），
以连接自身的 namesrv + AK/SK 复现验证器的同一调用：

| 调用（请求码） | 结果 |
|---|---|
| `examineBrokerClusterInfo()`（106） | `MQBrokerException(CODE: 3, DESC: request type 106 not supported)` |
| `fetchAllTopicList()`（206） | `MQClientException(CODE: 3, DESC: request type 206 not supported)` |
| `examineTopicRouteInfo("RMQ_SYS_TRANS_HALF_TOPIC")`（105） | **OK，19ms，1 个队列** |
| `examineTopicRouteInfo("__exist_probe__")`（105） | `CODE: 17 No topic route info`（服务端权威应答） |

**结论（回答「能否解析」）**：TDMQ 的 namesrv **可达且可解析**——只是它只实现
客户端路由类请求（105），不实现管理面的集群信息（106）与全量 topic（206）。
旧探针把「服务端应答了但请求码不支持」和「连接超时/拒绝」都压成
`UNREACHABLE`，一个词两种含义 → 15 条被误标。

**修法**：106 失败时回落 105；拿到路由或明确 `TOPIC_NOT_EXIST` 均判 `REACHABLE`；
只有真正无应答才交回原异常分类（`RocketMqTopicRouteFallback`，3 条门禁）。
**复验**：2.0.359 发布后对 15 条逐一执行 MCP/WS `VERIFY`，**15/15 全部 `REACHABLE`**；
生产 `UNREACHABLE` 32 → 14。

## 四、本轮修复与实证

| 修复 | 证据 |
|---|---|
| PG 目录枚举 `information_schema`→`pg_class/pg_namespace` | `polarpg_dataapi_conn qa` **3 → 2866**（tables=2860），抽屉里是真实业务表 `dwd_cs_bond_implied_rating` / `dws_fund_performance` |
| OSS 端点坐标 + 验证器注册 | 4 条 qa/uat **REACHABLE**（`ENDPOINT_REACHABLE_AUTH_NOT_VERIFIED`，2/2/3/16ms） |
| OSS 能力注册表可验证性 | 跨表一致性门禁：端点验证器产品必须 `connectivityVerifiable=true` |
| OSS 扫描器 + 枚举 + 属性白名单 + 资源类型映射 | 后端 4952/0 |
| OSS locator category 两处补齐（2.0.358） | `LocatorCategoryWhitelistCoverageTest` 4/4，含负控 |
| **OSS 资源生产落库（2.0.358 发版 20261129042625）** | 定向 `POST /resource-locator/refresh {product:OSS}` **qa 2/2、uat 2/2 SUCCESS**（此前恒 FAILED/INVALID_REQUEST）；`POST /search {productTypes:[OSS]}` 返回 **2 个逻辑桶** `dmdata-shanghai` / `uat-sftpgo`（INSTANCE）；日志 4 条源各 `completed resources=1`，无 failure 行 |
| **云 MQ 元数据在库（2.0.359 实测 `catalog-stats`）** | 逻辑/物理：**TOPIC 5,760 / 39,236**、**CONSUMER_GROUP 8,406 / 22,908**、**QUEUE 480 / 1,886**（RabbitMQ 云 OpenAPI 分页拉全）；总逻辑 **51,500**、物理 **1,289,645**；EXCHANGE **56 / 56** |
| **实时面板（2.0.359 现场）** | KAFKA `CONSUMER_GROUP` 的 `GET /resource-locator/{key}/detail-panels` 返回 `KAFKA_CONSUMER_GROUP` 面板：消费组 / 状态=稳定 / 成员数=1 / 总堆积=0，`ttlSeconds=60`（打开面板即取实时值，不是独立实时页） |
| **MCP 同源（2.0.359 overview）** | `serverVersion=2.0.359.RELEASE`、tools=7；`infra_resources` 暴露 `detail-panels / consumer-group-detail / topic-config / cloud-detail` 等 16 个 action，`infra_connections` 11 个（与 REST 同一服务链） |
| **Redis key-value 生产实证（2.0.364）** | 用连接自身凭据在 qa `10.68.12.6:6379` 写入临时 key `kv-proof-plain-12345` → `POST /connections/{id}/redis-key/probe` 返回 `outcome=FOUND, type=string, value="kv-proof-plain-12345", valueTruncated=false`；写入的 `{"…password":"S3cr3tP@ss"}` 形态在回执中被打码。临时 key 已 DEL |
| **MQ 实时面板生产实证（2026-11-29）** | ROCKETMQ `CONSUMER_GROUP` total=**2,887**、`TOPIC` total=**2,062**、KAFKA `TOPIC` total=**3,698**；各自 `detail-panels` 返回 `ROCKETMQ_CONSUMER_GROUP` / `ROCKETMQ_TOPIC` / `KAFKA_TOPIC`，`ttlSeconds=60`（打开抽屉即取实时值，非独立页面） |
| **阿里云 AMQP Exchange（2.0.361/362 实测 `cloud-api`）** | `GET /cloud/query?operation=exchanges&provider=aliyun&product=AMQP&region=cn-shanghai&instanceId=amqp-cn-zvp2ct6pk004&environment=prod` → `available:true`、`maxResults=56`、**56 个交换机**（`amq.default`/`amq.direct`/`amq.topic`/`bond_deal_data_exchange`…）。此前扫描器注释「云 OpenAPI 无交换机读接口」被证伪；2.0.362 发版 `20261129114311` 后 `POST /search {productTypes:[RABBITMQ], resourceTypes:[EXCHANGE]}` 返回 **total=56**（`amq.default`/`amq.direct`/`area_news_content_exchange`…），此前恒 0 |

## 五、诚实边界

1. **REDIS 只有 INSTANCE**：72 条连接各 1 个资源，是「产品无键级扫描器」的真实形态，
   不是漏扫。要 key 级需新写 SCAN 型扫描器（会引入大 key 遍历成本）。
2. **prod 114 条未验证**：生产禁主动探测（`verification` 只放开测试域），
   这是安全边界，不是能力缺失。
3. **`polarpg_price_conn(qa/uat)` = 1**：`READONLY_VERIFICATION_FAILED`，
   uat 日志实证 `database "price" does not exist` —— 配置指向的库不存在。
4. **`polarpg_tool_conn(qa)` 已复验 REACHABLE**（2026-11-29；此前记录的「不可达」是陈旧误存，
   该连接同期已扫出 18,725 项资源，两者本就矛盾）。`prod` 资源为 4。
5. **OSS 对象级清册未实现**：需云 OpenAPI（阿里云 OSS / 腾讯 COS ListObjects）与读权限。

## 六、特殊中间件：可解析层次 / 是否需要解析 / 能否解析

> 用户要求「遇到特别特殊的中间件或配置，必须深度研究，至少明确可解析的层次以及是否需要解析，或者能否解析」。下表逐产品给结论，均基于本轮实测配置形态。

| 产品 | 配置形态（实测） | 可解析层次 | 是否需要解析 | 能否解析（结论） |
|---|---|---|---|---|
| **CANAL** | SSH 主机 `192.168.19.203:22`，root+密码 | host/port/user（已入库） | **当前不需要**：它指向宿主机 SSH，不是 Canal 服务面 | **不能按当前配置解析资源**。Canal 的资源面是 Admin REST（默认 11111）的 `/destinations`；配置没给这个端口。要资源须另登记 Admin 地址；qa 的 22 端口本身也不通（内网隔离） |
| **KETTLEPACK** | HTTP 服务 `onshore-kettle-pack.qa2.svc.cluster.local:9089`，admin+密码 | URL/host/port/user（已入库） | 若要项目/作业/仓库才需要 | **技术上可解析**（KettlePack 有 REST API），但域名是 K8s 集群内 DNS，**宿主在集群外解析不到**（18ms 失败）→ 当前网络位置不能解析；需集群内代理或改登记外部地址 |
| **DINGTALK** | 仅 webhook `access_token`（多条），无端点 | 无资源层级 | **不需要** | **不适用**：webhook 只有发送语义，无资源可枚举；主动探测还会触发真实消息（有副作用），故 `VERIFICATION_NOT_APPLICABLE` |
| **ORACLE** | `172.16.2.242:1521` + 用户 | host/port/user（已入库） | 若要 SCHEMA/TABLE 则需要 | **技术上可解析**（`ALL_TABLES`/`ALL_OBJECTS`），但**当前无扫描器**；且 qa 的 1521 TCP 不通（网络先决条件未满足） |
| **SQLSERVER** | `172.16.100.185:1433` + SA | host/port/user（已入库） | 同上 | **技术上可解析**（`sys.tables`），**当前无扫描器**；qa 的 1433 TCP 不通 |
| **REDIS** | `redis://host:6379/db` + 密码 | **仅 INSTANCE** | **不值得**：键级需 `SCAN`，大 key 遍历成本与风险高 | **能解析但刻意不做**（产品级取舍，非能力缺失）；72 条各 1 个资源即真实形态 |
| **MILVUS** | `host:19530` + rw/ro 用户 | INSTANCE·COLLECTION（已实现） | 是（已做） | **能解析**；qa 的 19530 当前 TCP 不通，历史资源仍在（4 项），属网络问题不是解析问题 |
| **MySQL（qa）** | 有 host/port/用户，**无 database 字段** | host/port/user（已入库） | 若要 TABLE 则需库名 | **TCP 可达但 MySQL 握手失败**（JDBC `Communications link failure`，5–8s）→ 属「可达但连不上」（白名单/SSL/凭据层），**不是不可达**；也缺库名，无法枚举表 |

### 5.0 Oracle/SQLServer 网络可达性：三方对照实测（2026-11-29）

用户问「本地应该可以打通网络的吧」——做了四方对照，结论是**目标主机级隔离**：

| 观测点 | 目标 | ICMP | TCP | 说明 |
|---|---|---|---|---|
| 宿主机（自身 `172.16.100.248`） | `172.16.100.14` | **通 0.24ms** | 8080 通 | 同网段对照，证明宿主网络正常 |
| 宿主机 | `172.16.100.185`（SQL Server） | **100% 丢包** | 1433/445/3389/8080 全 FAIL | 主机不回任何包 |
| 宿主机 | `172.16.2.242`（Oracle） | 丢包 | 1521/22/80 全 FAIL | 同上 |
| 宿主机 | `nexus.innodealing.com`=`172.16.13.115` | — | :80 通 | 内网其它主机可达 |
| 本机（DNS `10.65.2.99`） | 两目标 | 丢包 | 全 FAIL | 本地同样不可达 |

**判据**：宿主与目标同网段、同段对照机可达、内网域名可达，唯独这两台主机
**ICMP + 全端口均无响应** → 目标主机防火墙/DROP 规则或已下线，**不是「端口没放通」
也不是本方网络栈问题**。放通需要在目标主机/其安全组侧操作，或提供可直连的跳板机。

代码侧已全链就绪（驱动 LOADED、`T4CConnection` 真跑、方言 SQL 与超时键齐备），
一旦网络可达即产出表级元数据，无需再改代码。本地已备 `_scratch/DialectProbe.java`
（与扫描器同 SQL，一次跑通即证明），网络放通后可直接复验。

### 5.1 逐产品类型覆盖审计（2026-11-29 实测，声明 vs 实际）

| 产品 | 声明类型 | 实际有数据（`total`） | 结论 |
|---|---|---|---|
| MYSQL | INSTANCE·DATABASE·TABLE | 3 / 916 / 24,999 | 完整 |
| POSTGRESQL | INSTANCE·DATABASE·SCHEMA·TABLE | **0** / 1 / 13 / 145 | INSTANCE=0 是**逻辑族归并**：3 条 PG 连接的实例名与 POLARDB_PG 同族（`postgres_compatible`），已归到该产品（实测 POLARDB_POSTGRESQL INSTANCE=3），非缺失 |
| KAFKA | INSTANCE·TOPIC·CG | 3 / 3,698 / 5,519 | 完整 |
| ROCKETMQ | INSTANCE·TOPIC·CG | 3 / 2,062 / 2,887 | 完整 |
| RABBITMQ | INSTANCE·QUEUE·EXCHANGE | 3 / 480 / **56** | 完整（EXCHANGE 为今日新增） |
| ELASTICSEARCH | INSTANCE·INDEX·ALIAS·DATA_STREAM | 3 / 769 / 34 / **0** | DATA_STREAM=0 为**真实环境事实**：扫描器请求已含该类型（日志 `requested=[…DATA_STREAM]`），各实例 `_data_stream` 真返回 0——该集群未使用 data stream 特性 |
| REDIS | INSTANCE | 3 | 完整（+ 今日新增 key-value 查询） |
| MILVUS | INSTANCE·COLLECTION | 3 / 6 | 完整 |

> 审计方法：`POST /resource-locator/search {productTypes:[X], resourceTypes:[Y]}` 逐格取 `total`；
> 两个「0」均追到真因而非放过（PG 逻辑族归并 / ES 环境无数据流）。

### 6.0 已放弃的产品（用户 2026-11-29 裁决）

**CANAL / KETTLEPACK / DINGTALK 不再投入**——用户明确「直接放弃，暂时没什么意义」。
现状即终态，不再为三者写扫描器或实时面板：

| 产品 | 保留什么 | 不做什么 |
|---|---|---|
| CANAL | 连接目录可见（3 条）、端点验证（SSH:22 探 TCP） | 不解析 destination/instance 元数据 |
| KETTLEPACK | 连接目录可见（3 条）、端点验证（HTTP 探 TCP） | 不解析项目/作业/仓库 |
| DINGTALK | 连接目录可见（3 条）、`VERIFICATION_NOT_APPLICABLE` 如实标注 | 不做 webhook 主动探测（有真实发消息副作用）、不枚举 |

> 三者连接仍如实展示在连接中心（用户能看见「存在这条配置」），只是不产生资源、不参与资源检索匹配。
> 对应 14 条不可达清单里它们的 3 条（CANAL/KETTLEPACK 各 1）仍是真实网络事实。

### 6.1 「可补扫描器」可行性判定（2026-11-29 实测前提）

> 用户要求「可以补充扫描器的就请补充，本身就是要尽量能全部打通获取所有中间件的元信息」。逐项核查**硬前提**（驱动 / 网络 / 资源模型）后，结论如下：

| 产品 | 资源模型 | 驱动前提 | 网络前提 | 结论 |
|---|---|---|---|---|
| ORACLE | INSTANCE·DATABASE·SCHEMA·TABLE（`ALL_TABLES`，owner=SCHEMA） | **已补**（2.0.366 起 `ojdbc11` 入 jar；生产 `T4CConnection`/`08006` 实测驱动在跑） | qa `172.16.2.242:1521` TCP 不通 | **全链已就绪，仅等网络放通**；2.0.370 补齐四类实时面板（此前 INSTANCE 抽屉空） |
| SQLSERVER | INSTANCE·DATABASE·SCHEMA·TABLE（`sys.tables`/`sys.schemas`） | **已补**（2.0.366 起 `mssql-jdbc` 入 jar） | qa `172.16.100.185:1433` TCP 不通 | 同 ORACLE（2.0.370 面板就绪） |
| CANAL | INSTANCE·DESTINATION（Admin REST `/destinations`） | 无需驱动 | 配置是 SSH `:22`，非 Admin `:11111`；qa 22 也不通 | **补不了**：需另登记 Canal Admin 地址（当前配置无此坐标） |
| KETTLEPACK | PROJECT·JOB·REPOSITORY（REST） | 无需驱动 | `*.svc.cluster.local` 集群内 DNS，宿主集群外不可解析 | **当前不能补**：需集群内代理或改登记外部地址 |
| DINGTALK | 无资源层级 | — | — | **无需补**（webhook 无枚举语义） |

> 附：ORACLE/SQLSERVER 的**解析层次**本身是明确的（JDBC + 系统目录表即可到表级），因此一旦宿主补上驱动、
> 网络放通，扫描器可按 `InfrastructureDatabaseResourceScanner` 同款模式扩展；当前是**前提缺失**，不是设计放弃。

## 七、2.0.369→2.0.371 产线验收补洞（2026-11-29 晚）

### 7.1 面板覆盖普查（13 产品抽样，detail-panels 实调）

| 产品 | 抽样面板 | 结果 |
|---|---|---|
| MYSQL / POLARDB_MYSQL / POSTGRESQL / POLARDB_POSTGRESQL | TABLE / DATABASE / SCHEMA | `DATABASE_*`，2–3 节，200 |
| KAFKA / ROCKETMQ / RABBITMQ(QUEUE+EXCHANGE) | TOPIC / QUEUE / EXCHANGE | 非空，200 |
| ELASTICSEARCH（INDEX+ALIAS）/ REDIS / MILVUS / OSS | 对应面板 | 非空，200（OSS=2.0.369 新增桶面板） |
| ORACLE / SQLSERVER | INSTANCE | 2.0.369 前 `UNSUPPORTED_RESOURCE_TYPE`（**空抽屉**）→ 2.0.370 注册 provider → 2.0.371 连接失败按 `sqlState=08*` 如实译 **`SOURCE_UNREACHABLE`**（1521/1433 网络事实，不再谎报凭据失败） |

- **根因（2.0.369 验收发现）**：面板 provider 的 `SQL_PRODUCTS` 缺 ORACLE/SQLSERVER（注册表 fail-closed），
  scanner 也只有 MySQL/PG 两条面板分支；且两产品 `resourceTypes` 声明 `SCHEMA` 但 `listMetadata` 从不产出（声明≠产出）。
- **2.0.370 修复**：provider 收编；scanner 补 INSTANCE/DATABASE/SCHEMA/TABLE 四类方言实时面
  （`ALL_TABLES` / `sys.*`，逐条查询容错：`v$*`/`sys.dm_*` 缺授权降级「— + 所需权限」）；
  新增 Oracle owner / SQL Server 架构 SCHEMA 枚举。
- **门禁**：`DatabaseDialectPanelTests` 10 条、`WJ3PanelTests` 支持矩阵 +2 条（含「DB 全族必须支持 INSTANCE」普查）。

### 7.2 来源扫描墙钟与失败耗时语义（2.0.370）

- 产线成功扫描实测 p99：ROCKETMQ 21.7s、MYSQL 17.7s、KAFKA 15.2s——原默认墙钟 **30s** 在并发/大库下翻墙，
  来源被每轮记 `SOURCE_TIMEOUT` 并进退避黑洞。
- 修法：`scan-timeout-seconds` 默认 **180**；已执行的超时失败批记**真实耗时**
  （`failed(code, at, durationMillis)`），`0ms` 只留给从未执行的 `SOURCE_BUSY`（「未执行 ≠ 超时」）。
- 边界：`SOURCE_BUSY`（队列/并发门未获得执行机会）仍是 0ms，属如实语义。

### 7.3 来源页零条目与目录数据的口径差（**待收口，不阻塞数据正确性**）

- 2.0.369 快照：316 个来源中 40 个 `itemCount=0`；其中 ES prod×3、ES qa×1、ROCKETMQ prod×1
  为**真实不可达**（TCP 复核），其余多为 qa/uat 的 BUSY/TIMEOUT 波动行。
- **实测口径差（未解释，不粉饰）**：POLARDB_PG uat 的 7 个来源全部 `itemCount=0`，
  但同条件检索返回 **1,054 行**（INSTANCE 1 / DATABASE 1 / SCHEMA 40 / TABLE 1,012）。
  → `itemCount` 只统计「当前 sourceKey 名下」的投影；历史扫描/跨源采纳的资源不在其内。
- 结论：**资源在、检索得，来源页计数口径需要收口**（按逻辑组归并或增列「本键/归并」两列），
  列入下一轮；在此之前零条目只能当「该键本轮无产出」，不能当「实例没有资源」，也不能当成功。
- ES/RocketMQ 的 5 条零条目是真实网络事实（与 §一 的 14 条不可达同源）。

### 7.4 2.0.372 产线实测快照（2026-11-29 18:47，发布号 20261129183654）

| 项 | 实测 |
|---|---|
| 连接解析 | 329 条：SUCCESS 324 + METADATA_ONLY 5，**失败 0** |
| 连通判定 | REACHABLE 189 / NOT_VERIFIED 121 / UNREACHABLE 14 / AUTH_FAILED 1 / PERMISSION_LIMITED 4 |
| 可达但零资源 | **0** |
| 资源目录 | **59,006 逻辑 / 1,583,639 物理**；TABLE 41,984 / 1,500,748；TOPIC 5,945；CONSUMER_GROUP 8,606；QUEUE 480；EXCHANGE 56 |
| 逐产品 search | MYSQL 33,049 / POLARDB_MYSQL 5,676 / POLARDB_PG 4,528 / KAFKA 9,224 / ROCKETMQ 5,333 / RABBITMQ 539 / ES 806 / PG 159 / MILVUS 9 / REDIS 3 / OSS 2 / ORACLE 2 / SQLSERVER 2 |
| 来源 | 316（zeroItem **31**；18:43 轮次 114 源 = 110 SUCCESS + 4 PARTIAL + **0 FAILED**） |
| 能力面 | 13 产品 × 11 资源类型；MCP **2.0.372 / 7 tools / 56 actions** |
| 启动后错误 | `Started 18:38:13` 后 **0 ERROR**（G 段列出的 18:00–18:09 属重启前旧进程） |

> **TABLE 从 2.0.369 的 34,867 → 41,984（+7,117）**：本发布把单来源墙钟 30→180s 后，
> 大库（POLARDB/MYSQL）此前被判超时的全量枚举得以完成——这是本轮「数据正确」最直接的增益证据。

### 7.5 2.0.372：结构指纹不再中断整库扫描（本轮最深的解析缺陷）

- **现场**：`DEEP-SCAN RuntimeException ... Invalid structure metadata`（`DatabaseTableStructureFingerprint.requireToken`）
  整源被兜底成 FAILED。命中样本：`idx_tpsitico_curve_term_id_issue_datetime`（PostgreSQL 表达式/怪标识符）。
- **根因**：PG `pg_get_indexdef(..., pretty=true)` 的表达式文本可含换行；指纹校验把控制字符当非法输入直接抛错，
  而调用点未隔离 → 一个索引拖死整个库的目录刷新。
- **修法**：SQL 改 `pretty=false`；六个列/索引指纹调用点统一护栏——非法签名只把该表记入
  `incomplete`（跳过指纹优化），**枚举与落库继续**，WARN 留表/索引名定位。
- **产线验证（2.0.372，18:43 轮次）**：114 源 = 110 SUCCESS / 4 PARTIAL / **0 FAILED**；
  护栏命中 1 次（`identityLength=63`）但扫描正常完成；重启后 **0 ERROR**。
- 门禁：`DatabaseDialectPanelTests` +1（控制字符/超长表达式降级）、SQL 契约锁 `pretty=false`；全量 **5164/0/0**（8 skipped）。

## 八、RocketMQ5 生产数据全量核对（2026-11-29，2.0.377）

> 用户要求「不允许抽样，逐一检测」。核对方法：对 `aliyun-prod-rocketmq` 的 6 个云来源，
> ① 云 OpenAPI 按页（limit=100）拉全 topics / consumer-groups；
> ② 目录按 sourceId 拉全量逻辑资源 + 逐条 `GET detail` 取 locations 归并到实例；
> ③ 逐实例双向集合比较；④ 每条资源 `detail` + 面板/消费组定义逐个调用。

### 8.1 六实例逐条结果（目录计数 = 云 API 计数，全部一致）

| 实例（显示名） | 云 TOPIC | 目录 TOPIC | 云 CG | 目录 CG | 结论 |
|---|---:|---:|---:|---:|---|
| rmq-cn-7xh4fg7fk0b (uat-rmq) | 122 | 122 | 281 | 281 | ✅ |
| rmq-cn-bcd3v11p404 (prd-rmq-price) | 69 | 69 | 169 | 169 | ✅ |
| rmq-cn-1wy4lxloi03 (prd-rmq-trade) | 26 | 26 | 33 | 33 | ✅ |
| rmq-cn-god4pd6jr04 (prd-rmq-pirce-position-biz) | 16 | 16 | 18 | 18 | ✅ |
| rmq-cn-smw4ddxst08 (prd-rmq-bond) | 10 | 10 | 57 | 57 | ✅ |
| rmq-cn-kvw3t0va907 (prd-rmq-excel) | 2 | 2 | 4 | 4 | ✅ |
| **合计** | **245** | **245** | **562** | **562** | **813 资源（含 6 INSTANCE）** |

- 6 个云来源 `scanStatus=SUCCESS`，itemCount 合计 **813 = 6 INSTANCE + 245 TOPIC + 562 CG**。
- 逐条面板：245 个 TOPIC 的 `detail`+`detail-panels`、562 个 CG 的 `detail`+`consumer-group-detail`
  全部返回 200，**0 失败**；6 个 INSTANCE 面板 `ROCKETMQ_INSTANCE` 全部 200。
- 说明：按 sourceId 检索消费组会返回「逻辑族」视图（同一组跨 3 实例时每源都出现，
  如 400 > 281）——**不是多余数据**；`instance-type-matrix` 的物理实例计数与云 API 逐实例完全一致。

### 8.2 为打通 RocketMQ5 修掉的五层缺陷（2.0.373–377）

1. **2.0.373**：`aliyun-sources.instance-ids: []` 在发现侧=全部实例，授权侧却 0 坐标 →
   所有云来源 `SOURCE_DISABLED`；空列表落成 ALIYUN 通配坐标。
2. **2.0.374**：通配条件误入 `TrustedLocationMatch` 动态 SQL → PG 参数类型错误
   （目录 `/sources` `/search` 全 500）；回滚并新增专用通配来源键查询。
3. **2.0.375**：云资源能检索但 `detail`/面板 503——目录行匹配器仍精确比 instanceId；补通配。
4. **2.0.376**：RocketMQ5 枚举只取第 1 页 100（122/281 实例漏 22/181）；
   且云 TOPIC 面板走 4.x `onsTopicList` → SOURCE_PARTIAL；改逐页 + `getTopic/getConsumerGroup`。
5. **2.0.377**：云消费组「定义」400 UNSUPPORTED；RocketMQ 扫描器实现 `consumerGroupDetails`。
- 全量后端 **5168/0/0**（8 skipped）；MCP 2.0.377 / 7 tools / 56 actions。

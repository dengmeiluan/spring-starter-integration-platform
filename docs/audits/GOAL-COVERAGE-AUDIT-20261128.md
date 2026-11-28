# 目标覆盖审计（2026-11-28 收尾）

对照用户原始需求逐条核验，只记**可复核的证据**，并直说未完成的部分。

| # | 需求 | 状态 | 证据 |
|---|---|---|---|
| 1 | 「可达但连不上」「不可达」两张完整清单 | **已完成** | `docs/audits/CONNECTION-LISTS-20261128.md`：来源口径 38/5、连接口径 3/32（数字由产品 `pipelineView.ts` 直接算出，非手写复刻）；页面 `#/pipeline` 两个按钮同口径可点 |
| 2 | 全链路可观测 + 常驻监控页 + 可干预 | **已完成** | `#/pipeline` 五段漏斗、持续失败计数（生产 ROCKETMQ 连败 4288）、归因下钻、60s 刷新、**「处置」直达该来源**（2.0.325，真浏览器点击实测跳 `?source=nacos-qa`） |
| 3 | 某条连接识别到下线 → 打标 → 不再匹配 | **已完成（控制台可点按，生产实测）** | 2.0.338 起 `POST /sources/{sourceId}/match-enabled` + 来源页「打标下线/恢复参与」按钮；规则表改为可替换引用，打标后**立即**退出检索。生产实测：两条 qa RabbitMQ 来源同时打标 → 检索总数 **389 → 0**，恢复 → **389**。注：仅当前进程生效（`persisted=false`，重启回 yml），响应里如实告知 |
| 4 | 连接串打不到元数据时用 AK/SK 访问云资源 | **已完成（生产已配）** | 2026-11-28 用户授权「直接配好」后写入 `/opt/app/quotehub/config/application.yml`（外部文件，发布不触碰）。`GET /cloud/availability` → aliyun/tencent prodConfigured 均 true；生产实调 ROCKETMQ5 返回 6 实例 + topic，TROCKET 返回 2 实例，AMQP 返回真实队列 |
| 5 | RocketMQ/RabbitMQ/Kafka 元数据正确生成 | **已完成，生产逐项实测** | 2026-11-28 21:37 生产复核：ROCKETMQ prod TOPIC **2010** 个（含 `BenchmarkTest`、`RMQ_SYS_TRACE_TOPIC`）、KAFKA prod **2091** 个（含 `__alikafka_housekeeping_*`）、RABBITMQ qa **388** 个（真实队列名）；全库 QUEUE 逻辑 100→**480**、物理 100→**1886**。腾讯专享版 RabbitMQ 此前恒 0、阿里云 AMQP 恒 100 的两处截断/选错服务根因均已修（见下「本轮修复」与「追加修复」） |
| 6 | 实时面板（拿 topic 打开就能看位点）+ MCP 同步支持 | **已完成并生产验证** | QUEUE：真实队列 `area_news_content_queue` 返回 vhost=/ 的队列列表；TOPIC：`BenchmarkTest` 经反查返回 `provider=aliyun/product=ALIKAFKA/instanceId=alikafka_serverless-cn-0gl50ubpy01` 与真实 topic-detail，**不依赖 carrier 预先入库**；MCP `cloud-detail` 与 REST 同链同结果。2026-11-28 追加：腾讯专享队列 `${rabbitmq.queue.financesheet.creditrating}` 实时卡返回 `provider=tencent/TRABBIT`、`location.regionId=ap-shanghai`、`carrierInstanceId=amqp-zpqokqwp`、`QueueInfoList` 真实条目。**位点实测**（同一 TOPIC `BenchmarkTest` → 消费组 `dm-quant-func-service-six-tier-quote`）：`consumer-lag` 返回 `consumerProgress.topicList[].offsetList[]`，含 `brokerOffset=139356512`、`consumerOffset=139356512`、`clientId`、`clientIp=/172.16.38.154`、`partition` 与 `lastTimestamp` |
| 6b | 实时面板（组件侧） | **已完成** | `ResourceCloudLiveSection`（TOPIC/消费组/QUEUE 三种）；MCP `cloud-detail` 9 处引用、`consumer-lag` 跨产品统一动作。生产实测真实队列 → 承载坐标换算 + `queues` 默认动作 + 候选排序全通；腾讯专享响应键 `QueueInfoList`/`MessageHeapCount`/`ConsumerDetail.ConsumersNumber` 已入解析表并有门禁 |
| 7 | 7 大 tab 重整合/统一（尤其表格细节） | **已完成并有门禁** | 7 项导航 + 3 分组；`verify-original-goal` 18/18（含导航 hash 负控）；表格一致性 **34/34**、会话门 20/20、全元素 40/40、键盘 28/28；页头副标题窄屏统一 |

## 未完成 / 受限项（如实列出）

1. ~~生产云凭据未配置~~ **已于 2026-11-28 配好**：`credential-domains.prod`、
   `cloud-api.aliyun/tencent.prod`、`aliyun-regions=[cn-shanghai]`、
   `aliyun-sources`（ROCKETMQ/RABBITMQ/KAFKA，environment=prod）全部写入宿主
   `/opt/app/quotehub/config/application.yml`。云端调用已实测可用；
   云盘点来源的**首轮扫描入库**由调度器按 5min 初始延迟触发，需观察一次。
2. ~~「下线打标」的 UI 入口仍是生成 yml 片段 + 重启~~ **2026-11-28 已做成运行期点按**（2.0.338，
   来源页「打标下线/恢复参与」，生产实测 389→0→389）。遗留边界：**只对当前进程生效**，
   重启回到 yml 声明值（响应 `persisted=false` 已明确告知）；要永久生效仍需写入
   `source-match-rules.<key>.enabled`。做磁盘持久化会引入「界面制造第二份真相」，
   与仓库既有约定冲突，故未做。
3. **Flink/Ververica 只有按需查询，无入库**：`InfrastructureProductType` 无该枚举。
   用户「务必生成」的三产品不含 Flink，故未扩张。
4. **30 条历史矛盾行**要等下一次快照轮转才自愈（2.0.322 修复仅对轮转生效）；
   宿主 `staleRefreshEnabled=false`，自动重扫关闭，需手动 `POST /connections/refresh`。
5. **`/api/app/version` 不反映「本次构建时间」，这是宿主发布链的设计**：`release.py --target backend`
   走「局部发布」时会**复用服务器当前 appVersion**（`resolve_app_version` 只在 `--target all` 生成新值），
   避免每次热修都改版本号。故 2.0.338 已是 20:22 重启的 jar，接口仍回 `20261128.174846-5b81271`。
   判「新代码是否在跑」**不要只看版本号**——本次改用功能探针：2.0.338 才存在的
   `POST /sources/{id}/match-enabled` 生产实测 `389→0→389`，以及 `queues=400/388/289` 翻页计数，
   都是旧代码不可能有的行为。（如需版本号随构建变，用 `--target all`。）

## 本轮发布链（2.0.314 → 2.0.325，12 个版本，均已上线）

314 持续失败上表 / 315 停用真退出检索 / 316 RabbitMQ 入盘点+枚举为空可见 /
317 RabbitMQ 云面板可达 / 318 pipeline 无会话不转圈 / 319 页头副标题统一 /
320 凭据状态归一 / 321–322 carryOver 后重算健康（先错后对）/ 323 RabbitMQ 实时卡 /
324 Topic 反查补腾讯 / 325 pipeline 处置入口。
后端 4843/0、console 2670/0、tsc 通过。

## 本轮修复：腾讯专享版 RabbitMQ 队列恒 0（2.0.335 / 2.0.336，2026-11-28）

**症状**：腾讯云 `RABBITMQ · qa/uat · tencent-*` 四条来源长期 `PARTIAL`、`resourceCount=1`（只有实例本身），
QUEUE 全库 100 条恒定不变；实时卡打开为空表。

**两条独立根因（都已实测证实）**：

1. **API 选错服务**。`amqp-*` 是**专享版**，`trabbit`(2023-04-18, Serverless) 对它一律回
   `InvalidParameter: instance does not exist`。专享版要走 `tdmq`(2020-02-17)
   `DescribeRabbitMQQueues`；本地探针同一 AK/SK 直接列出真实队列。
2. **地域口径错**。连接登记的 `regionId` 是**配置中心**的 `cn-shanghai`（阿里云口径），腾讯 API
   回 `X-TC-Region invalid`；而主机短码 `sh` 直接传也不行（`InvalidParameterValue`）。必须把
   `amqp-<码>-<短码>-…` 的短码换算成 `ap-shanghai`。

**修复**：
- `TencentOpenApiClient` 增 `tdmq()` 工厂与 `describeTdmqRabbitMqQueues()`；
- `InfrastructureCloudMetadataService` 的 `queues` 分支**只在**错误消息为 `instance does not exist` 时兜底到 TDMQ，
  鉴权等其它错误原样返回（不误判、不吞真错）；
- 扫描器新增 `tencentRegionFromHost()` / `cloudRegionForCall()`，云调用与 `carrierRegionId` 都用主机换算后的地域；
- 队列翻页：单实例 `TotalCount=400`，单页 `Limit=200` 会**静默截半**，改为有界翻页（200×20）；
- 前端实时卡认 `QueueInfoList` / `MessageHeapCount` / `ConsumerDetail.ConsumersNumber`。

**生产验证（2026-11-28 19:36，构建 `20261128193415`，starter 2.0.336）**：

```
[RABBITMQ-DEEP-SCAN] cloud-managed via cloud-api queues=400  cloudInstance=amqp-5xbxzjrj  (TotalCount=400)
[RABBITMQ-DEEP-SCAN] cloud-managed via cloud-api queues=388  cloudInstance=amqp-zpqokqwp  (TotalCount=388)
```

四条来源 `refreshed=4 / partial=0 / failed=0`；`catalog-stats` QUEUE 逻辑 **429**、物理 **1697**；
实时卡实测 `available=true, provider=tencent, product=TRABBIT, location.regionId=ap-shanghai,
carrierInstanceId=amqp-zpqokqwp` 且 `QueueInfoList` 含真实队列。

**门禁**：`TencentDedicatedRabbitMqFallbackTest` 7 条（判据/接线/工厂 + 负控：正常响应与鉴权错误不得触发兜底）、
`TencentTrabbitQueueInventoryTest.paginatesUntilShortPage`（两满页+空页=400 条）、
`MqResourceScannerTests.tencentRegionIsMappedFromHostShortCode` / `cloudRegionForCallPrefersHostOverRegistryRegion`、
`cloudLiveQueueParse.test.ts` 4 条（镜像解析 + 源码锚点）。
后端 4863/0、console 2675/0、tsc 通过。

## 追加修复：阿里云 AMQP 队列同样被截断（2.0.337）

**症状**：`RABBITMQ · prod · aliyun-prod` 长期 `queues=100`（恰等于单页上限），来源 `resourceCount=101`。

**根因**：阿里云 `ListQueues` 的 `MaxResults` **上限就是 100**（传 200 回 `InvalidMaxResults`），
响应带 `nextToken`；实现只取首页，**实例真实 289 个队列只入 100**。

**修复**：`AliyunAmqpSdkClient.listQueues` 增 `nextToken` 重载；`InfrastructureCloudMetadataService.dispatch`
透传；`AliyunAmqpQueueInventory` 有界翻页（100×20），并保住凭据域回退语义——
**只有「域未配置」触发回退**，调用失败或确实为空都不误回退（首版把两者混为一谈，被既有
`prodEnvironmentFallsBackToConfiguredTestDomain` 抓到并修正）。

**生产验证（2026-11-28 20:00，构建 `20261128195041`，starter 2.0.337）**：

```
[RABBITMQ-DEEP-SCAN] cloud-managed via cloud-api queues=100  (19:41，旧进程)
[RABBITMQ-DEEP-SCAN] cloud-managed via cloud-api queues=289  (19:58，新进程)
```

来源 `resourceCount` 101 → **290**；全库 QUEUE 逻辑 **480**、物理 **1886**（本轮起点 100 / 100）。

**门禁**：`AliyunAmqpQueueInventoryTest.paginatesThroughNextToken`（100+50 两页必须取到 150，且确证发了第二页）、
`extractNextTokenReadsDataEnvelope`。后端 4865/0。

## 2026-11-28 20:27 当轮复跑（本轮改动的回归证据）

| 门禁 | 结果 | 说明 |
|---|---|---|
| 后端全量单测 | **4871 / 0**（跳过 8） | 含本轮新增 `TencentDedicatedRabbitMqFallbackTest` 7、`RuntimeSourceMatchToggleTest` 6、AMQP/TDMQ 翻页用例 |
| console 单测 | **2675 / 0**（跳过 1） | 含 `cloudLiveQueueParse.test.ts` 4 条 |
| `tsc --noEmit` | 通过 | |
| `verify:table-consistency` | **34/34** | 本轮改 `SourcesPage` 后复跑，表格语言未被破坏 |
| 负控 | 两条都真红 | ① 规则表改回 `final` 快照 → `RuntimeSourceMatchToggleTest` 红；② 正常响应/鉴权错误 → 不得触发 TDMQ 兜底（测试内建） |

发布：starter **2.0.335 → 2.0.338**（4 连发），宿主 `20261128202130`，进程 20:22 重启。

## 「可达连接的资源均准确生成」（2026-11-28 22:22 复核，2.0.340）

### 结论

| 指标 | 结果 |
|---|---|
| 可达连接（REACHABLE / AVAILABLE / PERMISSION_LIMITED） | **171 / 329** |
| 其中资源数为 0 或 null | **0** |
| 「接入链路」页匹配到扫描来源 | **171 / 171（100%）** |
| 资源段标签 | 全部为真实条数（`579 项` / `1153 项` / `40660 项` …），无一显示「未匹配来源」 |

逐连接抽验（抽屉 `related-resources`）：`kafka_ai_biz_conn(qa)` 列出 **1153** 条真实 topic；
`mysql_third_conn(qa)` 列出 **40660** 张真实表；`polarpg_dataapi_conn(qa)` 只有 3 项
（`qa` 库 / 实例 / `public` schema，无表）——**强制重扫（`manual refresh bypasses structure-skip`）
仍是 `resourceCount=3`、100ms**，证明该库确实为空，不是漏扫。

### 修掉的两个真根因（都不在扫描器，而在「怎么把来源和连接对上」）

1. **匹配键不同源**：来源 `sourceLabel` 第三段是注册别名（`tencent-qa`），连接侧是
   `qa2-config-nacos`，永不相等。→ 新增 `selectInstanceNamesBySourceKeys`，用已入库资源的
   `instance_name` 反推每个来源的真实实例名集合，VO 下发给前端。
2. **解析依赖展示串**：`sourceLabel` 用全角「·」拼接，宿主 `Content-Type: application/json`
   不带 charset，浏览器按 UTF-8 解码得到「MYSQL <乱码> uat」（原始字节 `\xa1\xa4` = GBK 的「·」），
   前端 `split(' · ')` 永远切不开，产品/环境成空串。→ VO 增 `productType` / `environment`
   结构化字段（取自注册表首行），前端「结构化优先、label 兜底」。

### 边界（如实）

- 171 条中 45 条 REDIS 连接资源数为 **1**（= 实例本身）：其来源在 `rules` 里只声明
  `resourceType in [...]`，目录里也确实只有实例行。这是「来源按实例登记」的真实形态，
  不是漏扫；要拿到 key 级清单需另接 REDIS 深扫（当前产品无该扫描器）。
- `polarpg_price_conn(qa/uat)` 是 **PERMISSION_LIMITED**（只读账号看不到表），1 = 仅实例，
  属诚实反映权限现状。
- 本轮未改任何扫描器逻辑：资源一直都在，修的是「界面对着有数据的连接说没匹配上」。

### 真实浏览器复核（2026-11-28 22:31，生产 2.0.340）

探针 `console/scripts/probe-production-pipeline.mjs`（Playwright，经 SSH 隧道打宿主 7788）：

```json
{ "readyMs": 1687, "rowCount": 100, "noMatch": 0, "zero": 0 }
```

- **就绪 1687ms**（≤2s 预算），首屏 100 行真实数据；
- **`未匹配来源` 出现 0 次**（修复前该页 171 条可达连接全部此状态）；
- **`0 项` 0 行**；
- 样例首行：`tdmysql_tx_spider_conn · prd · prd-config-nacos · 阿里云 MSE · MySQL · mse-2e1b1f50`。

复现：

```bash
# 宿主 7788 经 SSH 隧道映射到本机 17891（不动旧的 17888/17889）
PROD_CONSOLE_URL=http://127.0.0.1:17891/quotehub/infrastructure-console/index.html \
PROD_CONSOLE_TOKEN=<admin JWT> \
node infrastructure-spring-boot-starter/console/scripts/probe-production-pipeline.mjs
```

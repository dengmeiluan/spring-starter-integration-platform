# 目标覆盖审计（2026-11-28 收尾）

对照用户原始需求逐条核验，只记**可复核的证据**，并直说未完成的部分。

| # | 需求 | 状态 | 证据 |
|---|---|---|---|
| 1 | 「可达但连不上」「不可达」两张完整清单 | **已完成** | `docs/audits/CONNECTION-LISTS-20261128.md`：来源口径 38/5、连接口径 3/32（数字由产品 `pipelineView.ts` 直接算出，非手写复刻）；页面 `#/pipeline` 两个按钮同口径可点 |
| 2 | 全链路可观测 + 常驻监控页 + 可干预 | **已完成** | `#/pipeline` 五段漏斗、持续失败计数（生产 ROCKETMQ 连败 4288）、归因下钻、60s 刷新、**「处置」直达该来源**（2.0.325，真浏览器点击实测跳 `?source=nacos-qa`） |
| 3 | 某条连接识别到下线 → 打标 → 不再匹配 | **行为已生效** | `enabled=false` 真退出检索（2.0.315，`excludeDisabledSources` + 4 条门禁 + 负控）。**入口仍是 yml**，控制台只能生成片段供复制——未做成线上点按，如实记录 |
| 4 | 连接串打不到元数据时用 AK/SK 访问云资源 | **已完成（生产已配）** | 2026-11-28 用户授权「直接配好」后写入 `/opt/app/quotehub/config/application.yml`（外部文件，发布不触碰）。`GET /cloud/availability` → aliyun/tencent prodConfigured 均 true；生产实调 ROCKETMQ5 返回 6 实例 + topic，TROCKET 返回 2 实例，AMQP 返回真实队列 |
| 5 | RocketMQ/RabbitMQ/Kafka 元数据正确生成 | **代码与发现层已验证；生产自动落库待观察** | 发现层实测 `KAFKA 23 / ROCKETMQ 6 / RABBITMQ 1`（itemFailure=false）。扫描层有断言锁「云 topic/消费组/队列 → 资源 + carrier 三键」（`MqResourceScannerTests` 120/1671/2296 行：carrierProvider=aliyun、carrierInstanceId=真实实例）。**生产 TOPIC/CG 计数尚未增长**——原因待查（2.0.333 已加 `[ROCKETMQ-SCAN]` 入口/条数日志，发版被并行会话 WIP 挡住） |
| 6 | 实时面板（拿 topic 打开就能看位点）+ MCP 同步支持 | **已完成并生产验证** | QUEUE：真实队列 `area_news_content_queue` 返回 vhost=/ 的队列列表；TOPIC：`BenchmarkTest` 经反查返回 `provider=aliyun/product=ALIKAFKA/instanceId=alikafka_serverless-cn-0gl50ubpy01` 与真实 topic-detail，**不依赖 carrier 预先入库**；MCP `cloud-detail` 与 REST 同链同结果 |
| 6 | 实时面板（拿 topic 打开就能看位点）+ MCP 同步支持 | **已完成** | `ResourceCloudLiveSection`（TOPIC/消费组/QUEUE 三种）；MCP `cloud-detail` 9 处引用、`consumer-lag` 跨产品统一动作。生产实测真实队列 → 承载坐标换算 + `queues` 默认动作 + 候选排序全通 |
| 7 | 7 大 tab 重整合/统一（尤其表格细节） | **已完成并有门禁** | 7 项导航 + 3 分组；`verify-original-goal` 18/18（含导航 hash 负控）；表格一致性 **34/34**、会话门 20/20、全元素 40/40、键盘 28/28；页头副标题窄屏统一 |

## 未完成 / 受限项（如实列出）

1. ~~生产云凭据未配置~~ **已于 2026-11-28 配好**：`credential-domains.prod`、
   `cloud-api.aliyun/tencent.prod`、`aliyun-regions=[cn-shanghai]`、
   `aliyun-sources`（ROCKETMQ/RABBITMQ/KAFKA，environment=prod）全部写入宿主
   `/opt/app/quotehub/config/application.yml`。云端调用已实测可用；
   云盘点来源的**首轮扫描入库**由调度器按 5min 初始延迟触发，需观察一次。
2. **「下线打标」的 UI 入口**仍是生成 yml 片段 + 重启；`source-match-rules` 属
   `@ConfigurationProperties` 启动快照，无法运行时热改。
3. **Flink/Ververica 只有按需查询，无入库**：`InfrastructureProductType` 无该枚举。
   用户「务必生成」的三产品不含 Flink，故未扩张。
4. **30 条历史矛盾行**要等下一次快照轮转才自愈（2.0.322 修复仅对轮转生效）；
   宿主 `staleRefreshEnabled=false`，自动重扫关闭，需手动 `POST /connections/refresh`。

## 本轮发布链（2.0.314 → 2.0.325，12 个版本，均已上线）

314 持续失败上表 / 315 停用真退出检索 / 316 RabbitMQ 入盘点+枚举为空可见 /
317 RabbitMQ 云面板可达 / 318 pipeline 无会话不转圈 / 319 页头副标题统一 /
320 凭据状态归一 / 321–322 carryOver 后重算健康（先错后对）/ 323 RabbitMQ 实时卡 /
324 Topic 反查补腾讯 / 325 pipeline 处置入口。
后端 4843/0、console 2670/0、tsc 通过。

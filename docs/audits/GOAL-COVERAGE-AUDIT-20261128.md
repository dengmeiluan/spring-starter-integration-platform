# 目标覆盖审计（2026-11-28 收尾）

对照用户原始需求逐条核验，只记**可复核的证据**，并直说未完成的部分。

| # | 需求 | 状态 | 证据 |
|---|---|---|---|
| 1 | 「可达但连不上」「不可达」两张完整清单 | **已完成** | `docs/audits/CONNECTION-LISTS-20261128.md`：来源口径 38/5、连接口径 3/32（数字由产品 `pipelineView.ts` 直接算出，非手写复刻）；页面 `#/pipeline` 两个按钮同口径可点 |
| 2 | 全链路可观测 + 常驻监控页 + 可干预 | **已完成** | `#/pipeline` 五段漏斗、持续失败计数（生产 ROCKETMQ 连败 4288）、归因下钻、60s 刷新、**「处置」直达该来源**（2.0.325，真浏览器点击实测跳 `?source=nacos-qa`） |
| 3 | 某条连接识别到下线 → 打标 → 不再匹配 | **行为已生效** | `enabled=false` 真退出检索（2.0.315，`excludeDisabledSources` + 4 条门禁 + 负控）。**入口仍是 yml**，控制台只能生成片段供复制——未做成线上点按，如实记录 |
| 4 | 连接串打不到元数据时用 AK/SK 访问云资源 | **凭据已验证，生产未配** | 两账号实测可拉：腾讯 ap-shanghai 2 实例/125 topic/291 group；阿里 cn-shanghai 6 RMQ 实例 + AMQP 1 实例。**生产 `cloud-api.*.prod` 未配置**，故线上仍回 `CLOUD_API_NOT_CONFIGURED` |
| 5 | RocketMQ/RabbitMQ/Kafka 元数据正确生成 | **代码全通，待凭据** | 三条产品各有云路径：Kafka `listKafkaTopics/Groups`、RocketMQ `listRocketMqTopics/Groups`、RabbitMQ `aliyunDeepScan→listQueues`；2.0.316 补 AMQP 实例枚举；carrier 三键在 100/100 队列上回填 |
| 6 | 实时面板（拿 topic 打开就能看位点）+ MCP 同步支持 | **已完成** | `ResourceCloudLiveSection`（TOPIC/消费组/QUEUE 三种）；MCP `cloud-detail` 9 处引用、`consumer-lag` 跨产品统一动作。生产实测真实队列 → 承载坐标换算 + `queues` 默认动作 + 候选排序全通 |
| 7 | 7 大 tab 重整合/统一（尤其表格细节） | **已完成并有门禁** | 7 项导航 + 3 分组；`verify-original-goal` 18/18（含导航 hash 负控）；表格一致性 **34/34**、会话门 20/20、全元素 40/40、键盘 28/28；页头副标题窄屏统一 |

## 未完成 / 受限项（如实列出）

1. **生产云凭据未配置**（第 4/5 条的唯一阻塞）。需在宿主配
   `infrastructure.credential-domains.prod`、`cloud-api.aliyun/tencent.prod`，
   并登记 `aliyun-sources`（region 必须是 `cn-shanghai`，实测其他区全空）。
   配好后同一请求即可返回真实队列/topic/位点。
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

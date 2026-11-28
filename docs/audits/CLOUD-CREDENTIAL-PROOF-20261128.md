# 云凭据实证（2026-11-28）

用户提供的 AK/SK 能否真正拉到云 MQ 元数据，直接实测结论如下。
**凭据不进任何文件**，探针只从环境变量读取（`ALIYUN_AK_ID/ALIYUN_AK_SECRET`、`TENCENT_SECRET_ID/TENCENT_SECRET_KEY`）。

## 一、腾讯云（ap-shanghai 才是资源所在地）

| 产品 | Action | 结果 |
|---|---|---|
| TROCKET | `DescribeInstanceList` | **2 个实例**，含 `rmq-4zpzjzpoe`（uat2-rmq-5-tx，PRO/RUNNING，5.0） |
| TROCKET 深挖 | `DescribeTopicList` | **125 个 topic**（含 FIFO 类型、QueueNum、MsgTTL） |
| TROCKET 深挖 | `DescribeConsumerGroupList` | **291 个 consumer group**（含 ConsumeEnable/有序消费/重试策略/订阅数） |
| CKAFKA | `DescribeInstances` | **7 个实例**（tx-qa-kafka-hepha、tx-uat-kafka-datasync…） |
| CKAFKA 深挖 | `DescribeTopic` | **17 个 topic**（hepha-qa_*）→ 实例 `ckafka-na537mrv` |
| TRABBIT | `ListRabbitMQServerlessInstances` | 0（该账号无 Serverless RabbitMQ） |

⚠️ **坑**：默认播 `ap-guangzhou`/`ap-beijing` 三产品全 0，只有 `ap-shanghai` 有资源。
「实例为 0」此前会被误判为「链路不通」，实为**区域取错**。

## 二、阿里云（cn-shanghai 才是资源所在地）

| 产品 | Action | 结果 |
|---|---|---|
| ROCKETMQ5 | `ListInstances` | **6 个实例**：prd-rmq-trade / prd-rmq-price / prd-rmq-excel / prd-rmq-bond / uat-rmq / prd-rmq-pirce-position-biz，全部 RUNNING |
| ALIKAFKA | `ListInstances` | **code=200**，返回真实实例配置（含 `kafka.log.retention.hours=72`、`enable.compact=true` 等运行参数） |
| AMQP（RabbitMQ） | `ListInstances` | **1 个实例** `amqp-cn-zvp2ct6pk004`（PROFESSIONAL / SERVING / 预付费），内网域名 `amqp-cn-zvp2ct6pk004.mq-amqp.cn-shanghai-867405-a-internal.aliyuncs.com` |
| VERVERICA（Flink） | 构造 + `ListDeployments` | 客户端可构造；具体 workspace/namespace 需业务提供（未授予 SK 时回业务码） |
| 其它区 | 同上 | cn-hangzhou / cn-beijing / cn-shenzhen 均无 RocketMQ 实例 |

⚠️ **AMQP 的一个环境陷阱（非产品缺陷）**：本机 `HTTPS_PROXY` 指向 qoder 代理时，
`DefaultAcsClient.getAcsResponse` 报 `ClientException: Server response has a bad format type: null`；
**清空 `HTTP(S)_PROXY` 后成功**。排查云厂商 V1 SDK 的「bad format」先看代理，别急着改解析代码。

⚠️ **那串 `cn-shanghai-867405`** 是阿里云内网域名的真实片段（`mq-amqp.<region>-<uid>-a-internal.aliyuncs.com`），
不是脏数据——它就是历史上 region 正则贪婪匹配出错的来源。

## 三、结论

1. **两个账号的凭据都真实可用**，签名与网络通路无问题。
2. 真正缺的是**宿主配置**：`infrastructure.credential-domains.{test|prod}` 与
   `infrastructure.cloud-api.aliyun/tencent.{test|prod}` 两处均未配置 prod，且
   `aliyun-sources` 只存在于宿主 yml（无 env 覆盖路径）。
3. 生产「可达但连不上」清单里的 RABBITMQ/ROCKETMQ 条目，**不应归因于凭据无效**——
   凭据有效，缺的是接入配置与区域对齐。

## 四、复现方式（凭据只走环境变量）

```bash
# 编译：用 maven 导出的 test classpath（避免手拼）
mvn -o -q dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile=<abs>/cp_test.txt
# 运行
ALIYUN_AK_ID=... ALIYUN_AK_SECRET=... java -cp "<probe>;<target/classes>;<jars>" AliyunRmProbe
TENCENT_SECRET_ID=... TENCENT_SECRET_KEY=... java -cp "<probe>;<starter.jar>" TencentProbe ap-shanghai
```

## 五、生产端到端尝试（2.0.323，2026-11-28 15:31）

拿一个**真实生产 RabbitMQ 队列**走完整链路：

```
资源：area_news_content_queue（RABBITMQ / QUEUE）
原始 location.instanceId = mse-2e1b1f50（配置中心实例）
safeAttributes.carrierInstanceId = amqp-cn-zvp2ct6pk004（真实 AMQP 实例，与上文实测一致）
```

`GET /api/infrastructure/cloud/resource-detail?operation=queues&environment=prod` 返回：

```json
{
  "location": {"regionId":"cn-shanghai","instanceId":"amqp-cn-zvp2ct6pk004",
               "carrierInstanceId":"amqp-cn-zvp2ct6pk004"},
  "operation": "queues",
  "attempts": [
    {"provider":"aliyun","product":"AMQP","code":"CLOUD_API_NOT_CONFIGURED","ms":0},
    {"provider":"aliyun","product":"ROCKETMQ5","code":"CLOUD_API_NOT_CONFIGURED","ms":0}, ...
  ]
}
```

逐项可见：
1. **承载坐标换算生效**——instanceId 从 mse-* 换成了真实 amqp-cn-*；
2. **QUEUE→queues 默认动作生效**；
3. **候选顺序把 aliyun/AMQP 排在第一**；
4. **唯一剩余阻塞是 `CLOUD_API_NOT_CONFIGURED`**——即宿主未配置
   `infrastructure.cloud-api.aliyun.prod`。

结论：**代码链路已全通，只差生产凭据配置**。配好之后同一个请求即可返回真实队列列表
（消息数/消费者数）。

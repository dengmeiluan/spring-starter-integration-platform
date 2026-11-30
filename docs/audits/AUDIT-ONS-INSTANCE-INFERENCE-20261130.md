# 审计：ONS 消费者实例 + 按 Nacos 命名空间/实例名推断云实例（2.0.413–2.0.415）

> 用户原话：「你直接修改啊，怎么会没实例呢，你根据nacos的命名空间就可以推断出来的啊」
> 结论：不再以「该账号无 ONS 实例 / 无法验证」收口。改为两条可落地路径：
> ① 接上 ONS 的官方客户端连接接口；② 资源位置只记 Nacos 时按**命名空间 + 实例名**推断环境与承载实例。

## 1. 根因（生产实测证据）

| 现象 | 证据 |
|---|---|
| ROCKETMQ 资源位置大量只有 `mse-*`（Nacos 配置实例） | 目录普查：CONSUMER_GROUP 710 位置中 546 为 mse、164 为 rmq；TOPIC 787 中 734 为 mse。mse-only 资源 733 个 |
| 旧反查会拿错产品「命中」 | `analysis-data-center_spider_bond_...` 旧定位落到 `alikafka_pre-cn-2r42i01eu007`；直查该 Kafka 实例 `consumerProgress: null, success: true`（组不存在）→ 假阳性 |
| ONS 被误判「无客户端 IP 接口」 | SDK `ons20190214` 实际含 `OnsConsumerGetConnection`（`Data.ConnectionList.ConnectionDo[]`：ClientId/ClientAddr/Language/Version） |
| 来源把 uat2/qa2 实例登记成 prod | uat 组 `onshore-cfets-processing_...fx_swap_curve` 只有位置 `rmq-4zpzjzpoe / instanceName=uat2-rmq-5-tx / environment=prod / registrationAlias=tencent-prod-rocketmq` |
| 同实例多条目触发假歧义 | qa 同环境同 provider 的重复 Nacos 位置让抽屉停在「请选择云位置」，推断链根本走不到 |

## 2. 改动

1. **ONS 客户端连接**：`AliyunOnsSdkClient.consumerConnections` + 调度分支 `consumer-connections`；
   `attachConsumerConnections` 识别 `Data.ConnectionList.ConnectionDo[]`，`hasTeaBusinessKeys` 同补。
   前端 ONS 组同样渲染「消费者实例（IP）」。
2. **环境/实例推断**（`InfrastructureCloudTopicLocator`）：
   - 位置只记 Nacos 时，环境取 `namespaceId/namespace`（prd/qa/uat/intl-prd）；
   - 只试**同环境**云实例（证据：实例名 `prd-rmq-*`/`qa2-*`/`uat2-*`，或标签 `rmq.env`）；
   - 产品族收窄（ROCKETMQ → ROCKETMQ5/ONS/TROCKET；KAFKA → ALIKAFKA/CKAFKA）；
   - 未命中回执 `environment`/`productFamily`/`instanceEvidence`（最多 12 条）；
   - 命中回执 `location.resolvedBy=namespace-inferred` + `inferredEnvironment`/`namespace`。
3. **环境以实例名为准**（`pickLocation`）：登记环境与请求环境冲突时，实例名判定与请求一致即采用；
   两者都不指向请求环境才排除。仍未做跨环境回退。
4. **假歧义消除**：同环境同 provider 的重复 Nacos 行不再触发 `CLOUD_LOCATION_AMBIGUOUS`；
   前端选择器按「环境+provider 去重数」显隐。
5. **前端警示只看实例名**：此前 `physicalResourceName` 里的业务词（`..._group`）会误报冲突。

## 3. 线上验证（宿主 2.0.415.RELEASE）

| 用例 | 结果 |
|---|---|
| uat 组取消费者 IP（本次诉求核心） | `environment=uat` → 按实例名采用 `rmq-4zpzjzpoe`；`consumer-connections` 返回 1 个客户端 `10.69.8.57:56786`（JAVA V4_7_1） |
| 同资源 `prod` 请求 | `CLOUD_LOCATION_NOT_FOUND`（不跨环境，不被登记环境骗） |
| 同资源 `qa` 请求 | `CLOUD_LOCATION_NOT_FOUND`（实例名判定 uat） |
| 浏览器渲染（1440 宽，真宿主 console） | `消费者实例（IP）（1）` 表出现，可见 `10.69.8.57:56786`；「订阅 Topic」1 行；网络请求 `consumer-lag`/`consumer-connections`/`consumer-client-topics` 均 200，均带 `environment` |
| 阿里云 prod 回归 | `asset_mix_kline_flow_process` → `rmq-cn-bcd3v11p404`，8 个客户端 IP |
| qa 真实组（无在线客户端） | `TotalCount: 0, Data: []`——接口如实空，不以 0 冒充 |
| Nacos 命名空间推断（prod） | `analysis-data-center...` → 只扫 5 个 prd 实例（`uat-rmq` 被排除），`instanceEvidence` 列出实例名与 `rmq.env` 标签 |
| mse-only 组抽样 10 个 | 全部 `CONSUMER_GROUP_NOT_FOUND` + 证据；直查同组 Kafka 实例 `consumerProgress: null`——这些是**配置声明的组、云上没有承载实例** |

## 4. 未覆盖 / 约束

- ONS 4.0 实例枚举：prod/qa/uat × 9 地域全空，Nacos 配置（prd/qa/uat/intl-prd 共 1363 份）无 `MQ_INST_`；
  `OnsConsumerGetConnection` 只能由单测与代码路径证明，**没有生产实例可实测**。
- 来源侧把 `uat2-*/qa2-*` 登记为 prod 仍是数据配置问题；平台已按实例名纠正取数，并在候选标签与
  卡头明示「实例名判定 uat」。
- 抽样 10 个 mse-only 组在云上确实不存在；「组存在但成员为空」与「组不存在」现在是两种不同回执
  （前者 `membersSource=cloud-api` + 成员 0，后者 `CONSUMER_GROUP_NOT_FOUND`）。

## 5. 追加：2.0.416 云上无承载 → 自建 RocketMQ（2026-11-30 21:18）

**根因再确认**：40 个 mse-only 组样本 + 早前 10 个 = **50/50 在云 MQ 实例上不存在**。它们不是
「没有消费者」——而是承载在**自建 RocketMQ 集群**（namesrv 172.16.x:9876，宿主侧 TCP 4/4 可达）。

**数据本来就在，只是实时卡没接**：`detail-panels`（`DefaultMQAdminExt` 只读，按 Nacos 命名空间
解析 namesrv/ACL）对 `announcement_operation_record_history_transfer` 返回「在线消费实例」16 行
（172.16.21.52:39242 等，JAVA V4_7_1）、订阅 Topic 2 行、队列位点 17 行、总堆积 2、消费 TPS 0.1。

**改动（2.0.416，仅前端）**：`CLOUD_TOPIC_LOCATE_FAILED` 时按同一环境回落 `detail-panels`，
把 connections/topics/group 三段并入实时卡；`membersSource=self-hosted-admin`，卡头标
「自建 RocketMQ · 按 Nacos 命名空间读取」，注记「云实例上无此组的承载位置」。

**真浏览器验证（1440，宿主 2.0.416.RELEASE）**：选中 prod 候选后——
- 标题「消费者实例（IP）（16）」、可见 16 个 `172.16.x` 地址；
- 「订阅队列数 17 / 总堆积 2 / 消费 TPS 0.1 条/秒 / 最近消费时间 21:18:39」；
- 网络：`consumer-lag` → `detail-panels` 均 200；不再出现「未定位到」。

**部署拓扑注意（并行会话）**：QuoteHub 仓 HEAD 已拆分（`d4e27fd` 移除内嵌 starter，控制台改由
`infrastructure-quotehub-host` 7791 承载），但 7791 尚未上线、线上仍是 7788 内嵌控制台。本轮
2.0.416 宿主包按**仍含 starter 的基线 `6bd023a`** 构建（pin 2.0.416），避免把未上线的拆分形态
提前发布。后续拆分上线时应 pin ≥2.0.416。

## 6. 事故与纠正：2.0.417 误带并行 WIP（2026-11-30 22:02）

- **现象**：部署 2.0.417 后，内嵌宿主（7788）控制台所有 `/quotehub/api/infrastructure/*` 返回
  404，抽屉只显示「请求未能完成」，实时卡全空；WebSocket 走 `/quotehub/infra/ws/...`。
- **根因**：并行会话在本仓**工作区**改了 `console/src/api/request.ts` 等三处（控制台基址改
  `/quotehub/infra`、静态资源挂 `{ctx}/console`），尚未提交；我们的 `mvn clean deploy`
  从工作区构建控制台，把这份 WIP 打进了 2.0.417。发布门禁因 quotehub 脏树设了
  `QUOTEHUB_ALLOW_DIRTY=1`，同时绕过了本仓工作区检查——两个口子叠加。
- **纠正**：2.0.418 从 `git archive HEAD` 干净构建（临时树 junction 复用 node_modules），
  控制台回到 `<ctx>/infrastructure-console/` 与 API 基址 `<ctx>`。2.0.417 视为作废
  （nexus 不允许覆盖，消费方请勿 pin）。并行会话的拆分基址改动留在其工作区，待 7791 上线随其发布。
- **纪律**：控制台产物类发布一律从 `git archive HEAD` 构建，不读工作区；`ALLOW_DIRTY`
  只在「另一仓」脏时使用，且构建源必须与豁免仓无关。

## 7. 追加：2.0.419 元信息页签 TDZ 崩溃修复（2026-11-30 22:2x）

- 2.0.417/418 在元信息页签整块崩溃：实浏览器 `pageerror` 捕获
  `ReferenceError: Cannot access 'pn' before initialization`（ResourceLocatorPage chunk）；
  表现为切页签后抽屉消失、实时卡永不出现。
- 根因：2.0.417 新增的 `loadTopicDetail` 在依赖数组里引用了**后声明**的
  `loadSelfHostedTopic`（`const` TDZ）。实时卡仅在元信息页签挂载，所以恰好一进页签就炸。
- 修复：声明前移；新增源码顺序守卫（2 个回落 hook 必须先声明后引用）。
- 2.0.419 干净构建并部署后，实浏览器复验：TOPIC 回落与消费组回落均渲染（见 §8）。

## 8. 2.0.419 线上复验（2026-11-30 22:25，宿主 2.0.419.RELEASE）

**TOPIC**（`analytics_i_org_login`，位置仅 `mse-2e1b1f50/prod`）：
- 元信息页签正常（无 pageerror）；实时卡切「Topic 详情」后：
  「自建 RocketMQ · 按 Nacos 命名空间读取」，基础信息（读/写队列 4、读写权限 读+写、非顺序），
  「订阅 Group（2）」：`onshore-data-sync_analytics_i_org_login_to_analytics_i_org_login`、
  `..._to_bond_ext_i_org_login`（均离线、堆积 0）；注记「云实例上无此 Topic 的承载位置」。
- 请求：`resource-detail`×2 + `detail-panels`×2 均 200；无「未定位到」。

**消费组**（`announcement_operation_record_history_transfer`，prod+qa 多 Nacos 位置）：
- 选 prod 后：「自建 RocketMQ · 按 Nacos 命名空间读取」，订阅队列 17、总堆积 0、
  「消费者实例（IP）（16）」：172.16.21.52:39242 … 172.16.23.201:57642（JAVA V4_7_1）。
- 无 pageerror、无「未定位到」。

**结论**：2.0.417/418 的两层缺陷（误带 WIP 基址 → API 404；TDZ → 元信息崩溃）在 2.0.419
全部消除；消费组与 TOPIC 的「云上无承载 → 自建集群」回落均可在线使用。

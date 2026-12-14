# MCP 外部接入（infrastructure-console MCP）

> 让外部 AI 客户端（Claude Desktop / Cursor / VS Code 等）通过 **MCP（Model Context Protocol）**
> 读写基础设施控制台的三块能力：连接中心 / 资源中心 / 平台链接。
> 设计取舍与分期说明见仓根 `docs/ARCHITECTURE.md`（MCP 一节）

## 1. 架构（两层，照搬 ES 工作台）

```
MCP 客户端 ──stdio──> mcp/infra-mcp-stdio.mjs ──HTTP(JSON-RPC)──> 宿主 /mcp
                                                              └─ McpController → McpJsonRpcHandler
                                                                 → McpToolRegistry / McpAccessService / McpToolInvoker
                                                                 → 现有 core/platform 服务 + InfrastructureAuditLogger
```

- **服务端（Java）**：`io.github.dengmeiluan.infra.mcp.*` + `InfrastructureMcpAutoConfiguration`，
  streamable-HTTP 端点 `POST /mcp`（JSON-RPC 2.0），`GET /mcp` 返回发现信息。
- **客户端（Node，零依赖）**：`mcp/infra-mcp-stdio.mjs`（stdio→HTTP 桥）、`mcp/infra-mcp-cli.mjs`（安装/探测）。

## 2. 开启方式（宿主 yml）

MCP 默认**关闭**（fail-closed）。开启需显式开关 + 至少一把 API-key：

```yaml
infrastructure:
  mcp:
    enabled: true
    server-name: infrastructure-console
    server-version: 2.0.5
    path: /mcp                               # 端点路径，默认 /mcp；见下方「与其它 MCP 共存」
    keys:
      - name: cursor-readonly
        token: ${INFRA_MCP_TOKEN}          # 建议从环境/密管注入，勿明文入库
        permissions:
          - infra:resource-locator:view    # 只读平台链接所需
        allow-write: false                 # 默认 false；写操作在后续切片按此闸门放行
        # ── 凭据口径三件套（2026-11-22 起支持，均留空 = 不限制/存量零变化）──
        credential-scope: endpoint-account # 四档：full（默认）/ endpoint-account / endpoint / meta
        field-allowlist:                   # 字段级白名单，与面板签发 key 同一词汇表
          - url                            #   （合法全集 = McpKeyFieldCatalog 三族；
          - host                           #    密码类字段任何清单不可选）
        namespaces:                        # 命名空间作用域（仅约束连接/配置两面）
          - ns-order
```

- `enabled=false`（默认）→ 端点完全不装配。
- `keys` 为空 → 任何请求都 401（不因「没配 key」而放行）。
- 三件套任一**非法**（未知 scope / 未知或密码类字段 / namespaces 空白项）→ 不炸启动：
  WARN（带 key 名与原值）后**凭据口径整把回落 `meta` 档**（2026-11-22 裁决：配错给 full
  是静默放大——运维以为配了「endpoint 档 + 只看 url」，实际握着全量凭据可见的 key 且
  没人发现；给 meta 是显式收窄——连接面凭据坐标立刻消失，宿主第一次调用就会发现并顺着
  WARN 来修。key 本身仍能认证进门，锁不死自己）。与 REST 签发链的「非法值 400 拒」
  同一校验判据、不同处置：yml 是宿主自己的配置，炸启动等于把应急钥匙也锁在门外。
  **例外（2026-11-22 终审 P2）**：`namespaces` 维度在回落档**保留合法子集**（空白项剔除
  后照常收窄）——回落只该遮凭据，把「显式收窄」顺手放大成目录/坐标全量可见与收窄初衷
  自相矛盾；仅当原配置非空而合法子集为空（全部项非法，无从保留）时才放开（null）并 WARN。

### 与其它 MCP 提供方共存（`path` 为什么可配置）

宿主可能同时引入**多个各自提供 MCP 的 starter**。若两者都写死 `/mcp`，
Spring MVC 启动期直接失败：

```
IllegalStateException: Ambiguous mapping. Cannot map 'infraMcpController' method ...
to {GET [/mcp]}: There is already 'mcpController' bean method ... mapped.
```

这不是配置错误，是路径冲突，任一方都无法在框架层「协调」。所以本 starter：

- 端点路径由 `infrastructure.mcp.path` 决定（默认 `/mcp`，保持单 starter 场景零配置）；
- `GET` 发现文档里的 `endpoint` 会**如实回报实际路径**（不写死 `/mcp`）；
- 宿主要做的是两件事：给本 starter 分配一个独立路径，并在宿主 Security 里放行该路径
  （MCP 的鉴权由 starter 自己的 API-key 完成，宿主的 JWT 过滤器不能先拦掉外部客户端）。

实测（quotehub 同时引入 esquerystudio console starter，其 MCP 已占 `/mcp`）：
本 starter 配 `path: /infra-mcp` 后两者共存，`tools/list`、`tools/call` 均正常。

### 宿主 bean 名不会污染你的容器

本 starter 的 MCP 相关 bean 一律带 `infrastructure` 前缀
（`infrastructureMcpAccessService` / `infrastructureMcpToolRegistry` / …）。
早期版本用通用名（`mcpAccessService`），在同时引入另一个 MCP starter 的宿主上
直接启动失败：`A bean with that name has already been defined ... overriding is disabled`。

## 3. 端点与协议

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/mcp` | JSON-RPC 2.0：`initialize` / `ping` / `server/discover` / `tools/list` / `tools/call` / `resources/list` / `resources/templates/list` / `resources/read` / `prompts/list` / `prompts/get` / `completion/complete` / `notifications/*`；2025-03-26 起支持**批量**（请求体为数组） |
| GET | `/mcp` | **服务卡**（发现信息）：`protocolVersion` / `supportedVersions` / `serverInfo` / `capabilities` / `instructions` / `tools` / `resources` / `resourceTemplates` / `prompts` / `recommendedTools` / `ttlMs` / `cacheScope` |

- 认证：请求头 `Authorization: Bearer <token>`；`tools/list`、`tools/call`、`resources/*`、
  `prompts/*` 必须携带有效 key。`initialize` / `ping` / `server/discover` 允许匿名
  （先协商再带 key），但不泄露工具面以外的能力。
- **`X-Request-Id`**：客户端传了就用、没传就生成，并**回写到响应头**；同一个值同时进
  审计记录与 `[mcp-call]`/`[mcp-denied]` 日志（三处可关联）。
- **`?surface=compact` / `X-MCP-Surface: compact`**：只保留工具面，`resources` /
  `resourceTemplates` / `prompts` 列表置空（GUI 客户端侧栏不被铺满）。
  **只影响 discovery，不改变已签发 key 的权限**。
- 通知（`notifications/*`，无 `id`）返回 **202 空体**。
- **批量（2025-03-26 特性）**：POST 体为 JSON 数组时逐条走单条链路、按序返回**响应数组**；
  批内 notification（无 `id` 的合法请求项）不产生响应项（但**照常审计**——一条调用一条
  审计的立法在批量下逐条成立，配额也逐条预占，批量不是配额漏洞）；非法项（非对象 /
  `method` 缺失 / 嵌套数组）各自独立出错（`id=null` 的错误对象占位），不连坐其它项；
  空数组 → 单条 `-32600` 错误对象（回 `[]` 会被当成「批量成功零响应」）；纯通知批次
  返回 202 空体（JSON-RPC 规范禁止回空数组）。批量响应整体 **HTTP 200**——某项配额
  超限时错误落该项的 `error`（含 `retryAfter` 数据），HTTP 429 升格只保留给单条
  （一个批里可能多项各自不同的超限，一个 `Retry-After` 表达不了）。
- 错误走 JSON-RPC `error`（HTTP 仍 200）：`-32001` 未授权、`-32002` 资源不存在、
  `-32003` 无权限、`-32601` 方法/工具不存在、`-32602` 动作不支持/参数非法、`-32700` 解析错误。
- 唯一例外是配额超限：`-32029`（`MCP_RATE_LIMITED` / `MCP_DAILY_QUOTA_EXCEEDED` /
  `MCP_MONTHLY_QUOTA_EXCEEDED`），HTTP 落 **429 + `Retry-After`**，`error.data` 带
  `quotaCode` 与 `retryAfter`。与 `-32003` 分开是刻意的：403 改参数无用，429 等一会儿就能过——
  合成一个码会让客户端把可重试的限流当成永久拒绝。
- 所有成功 `result` 统一带 **`resultType: "complete"`**（明确承诺「已完整，不必等更多块」）；
  响应对对象另带顶层 `requestId`。
- 响应头另带 `MCP-Protocol-Version: 2024-11-05`（实现基线，见 §3.1）。
- **`logging/setLevel`**（2026-11-19 R20）：`{level}` 只认 `debug` / `info` / `warning` / `error`
  四级（缺失/非法报 `-32602`，消息里带合法值全集），需认证；成功返回空 `{}`。
  `capabilities` 已声明 `logging`。级别随 handler 实例存储（`getLogLevel()` 可观测）；
  **日志过滤输出点尚未接线**——本批只落「级别存储 + 声明」，不假装有过滤行为。

### 3.1 版本矩阵（`initialize` / 服务卡）

| 项 | 值 | 理由 |
|---|---|---|
| 实现基线 `protocolVersion` | `2024-11-05` | 报「这个服务真的按哪版写的」，不是报最新版；报最新会诱导客户端调用未实现的特性 |
| `supportedVersions` | `2025-06-18` / `2025-03-26` / `2024-11-05` | 三者在工具面 inputSchema、错误码区间、initialize 结果形状上同形，故受支持版本**原样回显** |
| 未知/过旧版本的回落目标 | `2024-11-05` | 未知版本无法判断它期待什么形状，回落到**自己真的实现的那版**是唯一能确定行为的选择。参考实现回落最新版（2025-06-18）；本仓刻意不同：没有 tasks / elicitation / sampling，报新版本等于承诺不存在的特性 |

回落时 `result` 会带 `requestedProtocolVersion` 与 `fallbackReason`——如实告知，不静默改写。


## 4. 工具面（读为主 + 白名单写动作）

| 工具 | 动作 | 所需权限 | 返回 |
|---|---|---|---|
> **2026-11-24 提示词 `infra_export_connections_to_dbx`**（第 7 条）：把「导出不是写、
> 文件不含密码、生产行只读、三层授权（超管/网段/RSA）、MCP 默认只出测试域 + exportToken」
> 写成可执行导引。`infra_production_change_risk` 会把它与写动作分流——避免模型把
> 「生产不能写」误答成「拿不到生产坐标」。

> **2026-11-25 提示词 `infra_connection_resource_inventory`**（第 8 条）：把「逐连接核对
> 资源是否正常生成」写成可执行导引——一次 `census` 取全（不要逐条 `related`），三态
> GENERATED/ZERO/UNKNOWN 分开报（UNKNOWN≠0，`unknownByProduct` 给分布），`reachable`
> 只在真校验过时有值；作用域越界回 `-32602`，超 2s 转 `ASYNC_ACCEPTED` 且可取消。

> **2026-11-26 提示词 `infra_metadata_freshness`**（第 9 条）：把「哪些连接元数据旧了 /
> 怎么只刷旧的」串成手册——① `census` 读 `summary.freshness`（fresh/stale/neverScanned/failing/
> oldestScanAgeSeconds，neverScanned≠刚扫过）；② `refresh-stale` 必须**先 `dryRun=true` 拿计划**
> （只读、不吃 allow-write）；③ 用户确认后 `confirm=true` 执行并**重跑 census 报 fresh 增量**；
> ④ prod/未知 → `-32003`、单轮限量/退避跳过、`ASYNC_ACCEPTED` + 可取消 + 3 分钟硬顶；
> ⑤ 能区分「数据旧」与「扫描没开」（`resource-catalog.enabled` / `stale-refresh-*` /
> `scan-batch-reuse-ttl-seconds`）。

> **2026-11-24 一键环境标识**：API-key 可绑定环境作用域（签发面板「环境标识」tags，
> 留空 = 不限制）。填 `qa`/`uat` 后该 key 的连接/配置/导出三面只看得见这些环境
> （服务端 WHERE 下推，total 同口径）；生产环境另需超管权限——该字段只收窄，不放权。
> **2026-11-25 起配置面同款**：未显式圈 `namespaces` 时，命名空间必须能映射到允许环境
> （id == env 或 `env-`/`env_` 前缀），`prd/intl-prd` 等生产命名空间直接 `-32003`；
> 自定义命名空间（如 `spider`）需在 key 上显式列 `namespaces`。
> **2.0.156 生产读取「限制人群」**：生产命名空间标签（`prd`/`intl-prd`）与环境名
> `prod` 不同名，故单圈 `prod` 仍读不到。要读生产配置，key 必须**显式圈 `prod`
> 且持超管权限 `infra:connection:export-production`**（与生产导出同一权限串）——缺一
> 仍 `-32003`；显式 `namespaces` 授权路径不变。回包仍走服务层生产脱敏（默认
> `maskProductionSecrets=true`）：密钥/账号/URL 值一律 `******`，键名与结构保留，
> 正对「生产 vs 测试看哪些键值没对齐」；生产可写凭证明文永不出现在任何回包。

### MCP v2 读写分离 12 工具面（2026-12-14 升级，共 70 动作）

- 只读与任务工具：`infra_session`、`infra_search`、`infra_connections`、`infra_resources`、`infra_configs`、`infra_topology`、`infra_platform_links`、`infra_tasks`
- 受控写工具（需 `allowWrite=true` + `confirm=true`，严禁生产/public 写）：`infra_config_write`、`infra_ops_write`
- 管理面工具（仅 `ADMIN` 角色）：`infra_admin_read`、`infra_admin_write`（需 `allowWrite=true` + `confirm=true`）

| `infra_connections` | `list`（只读）/ `get`（只读）/ `related`（只读，2026-11-25 起接入：连接→资源/配置反查——这条连接生成了哪些资源、由哪份配置定义；key 无资源读权限时 `resourceAccessible=false`、反查未装配时 `relationAvailable=false`，两者都不折成 0 条） / `verify`（只读，2026-11-25 起接入：单连接连通性校验——连接并读取元数据、不写任何中间件；**生产/未知环境 fail-closed**，只允许测试域连接；结果回写目录，之后 `related.list/get` 的 `connectivityStatus`/`lastVerifiedAt` 才有值）/ `instances`（只读，2026-11-25 起接入：按实例聚合连接，过滤 keyword/productTypes/environments，分页返回 instances[] 与 total/totalConnections 两个粒度）/ `census`（只读，2026-11-25 起接入：连接×资源清册——每条连接的 resourceCount + resourceStatus（GENERATED/ZERO/UNKNOWN）+ healthState + reachable，行内 metadataGroups 给七组元数据存在位（identity/coordinates/environment/endpoint/health/credential/resource，只报有没有、不含值），summary.composition 汇总 full7/partial/missingByGroup；行内 scan 给最近一次扫描事实（scanStatus/lastSuccessAt/scanAgeSeconds/nextAttemptAfter/structureAgeSeconds，fresh=最近成功**或 PARTIAL**（freshBasis 标明 SUCCESS/PARTIAL/RETRY）且年龄 ≤ freshnessWindowSeconds 默认 1800，neverScanned≠刚扫过；只读目录、不触达中间件），summary.freshness 给 fresh/stale/neverScanned/failing + partial/failed 分列计数，并按环境/产品汇总；census 结果有 **15s 短缓存**（按 key 身份+作用域+参数分桶），回包 `cache={hit,ageMs,ttlSeconds}` 如实标注，扫描并发期重复调用不再叠加压力；`maxConnections` 默认 500、上限 2000；rows 另带 `instanceId`/`instanceName`（实例坐标，非凭据）；`summary.unknownByProduct` 给出未入物化表的产品分布；`resourceCount=null` 即 UNKNOWN，不是 0；显式 environments 超出本 key 作用域 → `-32602`（硬边界，报允许集））/ `verification-history`（只读）/ `redis-key-probe`（只读，2026-11-21 起接入）/ `dbx-config`（只读，2026-11-24 起接入）/ `connection-impact`（只读：单连接反向影响分析——托管资源分布 + 定义配置坐标 + 有界 Nacos 配置反查）/ `cloud-api`（只读，2026-11-27 起接入：云 OpenAPI 兜底取证——provider 取 aliyun 或 tencent，action 取 availability、instances、topics、consumer-groups、topic-detail、consumer-detail、consumer-lag、queues、virtual-hosts、consumers、deployments、jobs、deployment-detail、job-detail 之一（consumer-lag 为跨产品统一实时位点：ROCKETMQ5 走 GetConsumerGroupLag，ONS/ALIKAFKA 的累积量/消费进度与 TROCKET/CKAFKA 组详情同源；TRABBIT 另有 instances/virtual-hosts/queues；VERVERICA 为实时计算 Flink：deployments/jobs/deployment-detail/job-detail，需 workspace+namespace，详情另需 deploymentId/jobId）；产品面 aliyun=ROCKETMQ5/ONS/AMQP/ALIKAFKA/VERVERICA、tencent=TROCKET/CKAFKA/TRABBIT；topic-detail 需 instanceId+topic 回分区/队列状态，consumer-detail/consumer-lag 需 instanceId+groupId 回在线/堆积（ONS 累积量、Kafka 消费进度）；凭据按环境域、未配置结构化 available:false）/ `refresh`（写） | list：`infra:connection:view`；get：`infra:connection:view` + `connectionId`（必填）；verification-history：`infra:connection:view` + `connectionId`（必填）；redis-key-probe：`infra:connection:view` + `connectionId` + `key`（两参必填）；cloud-api：`infra:connection:view` + `provider` + `action`（必填）；refresh：`allow-write: true` + `infra:connection:view` + `infra:connection:refresh` + `confirm: true` | 连接目录分页结果（2026-11-19 起 list 响应带 `nextCursor` 游标，见下方条目；2026-11-20 起 list/refresh 响应带 `credentialScope` 回显本 key 的凭据口径、行内凭据坐标按口径裁剪，见下方「凭据口径」条目）；get（2026-11-20 起接入）按 `connectionId` 单查，返回 `connection` 行 + `credentialScope` 回显——行内凭据坐标与 list **同款口径裁剪**（单查绕过口径即后门），不存在 → `-32602`；verification-history 返回该连接的校验轨迹（records[connectivityStatus/reasonCode/verifiedAt/latencyMs/sourceLabel]，2026-11-20 起接入，与 REST 同源）；redis-key-probe 单 key 精确探活（EXISTS/TYPE/TTL，与 REST redis-key/probe 同一条 service 链；**只读、不读键值内容**，因此生产环境同样可用——回执 message 注明「生产只读探测：不读取键值内容」；环境空白/未知仍 fail-closed 返回 outcome=POLICY_BLOCKED，探针服务未装配 → `-32003` 明说）；dbx-config 导出连接为 DBX 原生可直导载荷（`{format:"dbx-config"}`：按库型+host+port+database 去重、环境标签进名称、显式生产连接带 `read_only+is_production`、未标环境按只读兜底、**永不含密码**；端点不可见/泛称产品/RabbitMQ 缺管理端口进 `skipped` 并说明理由；**2.0.203 起每条 skipped 带 `name/environment/connectionId/reason`**——同名连接在 qa/uat 各一条时可按环境区分，不再看起来像重复）——同一导出器与 REST `GET /connections/dbx-config` 同源。**2026-11-24 起生产行需授权**：默认只导出测试域行（`scope=non-production`、`omittedProduction` 如实计数、`note` 给可行动路径）；要生产坐标须 key 权限含 `infra:connection:export-production`，且宿主 `allow-mcp-production-export=true` 或传入控制台签发的 `exportToken`（audience=mcp，120s 一次性）。REST 侧对应 OAuth（authorize→token）与 RSA 机器签名，见 `infrastructure-spring-boot-starter/docs/DBX-IMPORT.md`；refresh 触发全量发现+快照轮转（重动作，生产仅授超级管理员） |
| `infra_resources` | `search`（只读）/ `get`（只读）/ `sources`（只读）/ `refresh-policy`（只读）/ `verify` `live-search` `console-link`（只读，2026-11-21 起接入）/ `table-metadata` `table-inspect` `table-schema-diff` `database-inspect` `index-inspect` `topic-health` `consumer-group-inspect` `topic-config` `consumer-group-detail` `index-mapping` `detail-panels`（只读，2026-11-21 起接入）/ `cloud-detail`（只读，2026-11-27 起接入：已入库 TOPIC/消费组/**QUEUE** 资源→厂商 OpenAPI 实时位点，resourceKey 定位云坐标，无坐标返回 CLOUD_LOCATION_NOT_FOUND；CONSUMER_GROUP 缺省 operation=consumer-lag，QUEUE 缺省 operation=queues；RabbitMQ 队列支持 AMQP/TRABBIT 候选；cloud-detail 在同一环境挂多个云位置（如 prod 同时有阿里云/腾讯云实例）时返回 CLOUD_LOCATION_AMBIGUOUS + locationCandidates，必须显式传 provider；该环境无位置时返回 CLOUD_LOCATION_NOT_FOUND（**不跨环境回退**）。消费组另有 operation=consumer-connections（2026-11-30：ROCKETMQ5 ListConsumerConnections / TROCKET DescribeConsumerClientList / ONS OnsConsumerGetConnection，返回 clientId、客户端 IP、语言、版本、消费模式；资源抽屉「消费者实例（IP）」表同源。位置只记 Nacos（mse-*）时按命名空间推断环境，只在同环境云实例中反查且产品族收窄——ROCKETMQ 资源不会被同名 Kafka 组误命中）与 consumer-client-topics（TROCKET DescribeConsumerGroup 不含订阅 Topic：逐个客户端 DescribeConsumerClient.TopicList 聚合 Topic/堆积/队列数/订阅规则/更新时间）；AMQP 队列另有 operation=queue-metrics（2026-11-30：云监控 acs_amqp 的 InstanceVhostQueueMessageAccum/InstanceVhostQueueConsumers，按 vhost 一次取回全部队列的消息堆积量与消费者数，失败如实空、不以 0 冒充））/ `hosting`（只读，2026-11-27 起接入：回答「这个资源在哪个实例」——位置分 direct 与 configDerived，并结合 relatedConnections 回 connections 清单；verdict=DIRECT（直连）/ CONNECTED（由连接可达）/ CONFIG_ONLY（仅配置文本）/ UNKNOWN（无位置），CONNECTED 表示由某条连接解析且可达，回答实例要用连接名/连接端点（providerType=NACOS 只是「连接定义登记在配置中心」，不是承载实例）；TOPIC/消费组无连接时提示用 cloud-detail 反查）/ `refresh-single` `refresh-stale`（写） | search：`infra:resource-locator:view`；get：`infra:resource-locator:view` + `resourceKey`（必填）；sources：`infra:resource-locator:view`（可选 `sourceId` 精确过滤）；verify：`infra:resource-locator:view` + `infra:resource-locator:config` + `resourceKey` + `scope`（RESOURCE_ONLY/ALL_LOCATIONS）；live-search：`infra:resource-locator:view` + `infra:resource-locator:config` + `keyword` + `environment`（dev/qa/uat）；console-link：`infra:resource-locator:view` + `resourceKey` + `pageType`（INSTANCE/TOPIC/CONSUMER_GROUP/INDEX/ALIAS/DATA_STREAM）；table-metadata：`infra:resource-locator:view` + `resourceKey` + `structureVariantId`（两参必填）+ **可选 `environment`**（2026-11-27：只取该环境的位置，跨环境对比用；空=族内 fail-over）；topic-config / consumer-group-detail / index-mapping / detail-panels：`infra:resource-locator:view` + `resourceKey`（必填；**detail-panels 另收可选 `environment`**）；写：`allow-write: true` + `infra:resource-locator:config` + `confirm: true` + `resourceKey`（refresh-stale 另收 `environments`/`olderThanSeconds`/`maxSources`/`sourceIds`/`dryRun`；dryRun 只读计划） | 资源目录 BM25 检索分页（2026-11-19 起支持 `sortBy`/`sortOrder` 排序与 `nextCursor` 游标续页，白名单与游标语义见下方条目）；get（2026-11-20 起接入）按 `resourceKey` 单查详情——`resource` 分组行 + `locations` 所在位置 + `structureVariants`/`scanStates`/`capabilities`/`locationHealth`，与资源面 `infra://resources/{resourceKey}` 同一条 `detail` 链，查不到 → `-32602`；sources 返回接入源描述符数组（rules/keywordFields/scanStatus 等 17 字段——2026-11-21 起扩 errorCode/nextAttemptAt/consecutiveFailures 三字段，能答「这个源为什么 FAILED/什么时候重试」，解释「资源为何命中/来自哪个源」，2026-11-20 起接入）；refresh-policy（2026-11-28 起，只读）返回刷新策略快照 `{known,staleRefreshEnabled,staleRefreshOlderThanSeconds,staleRefreshFixedDelayMillis,productionObservationEnabled,productionObservationProducts,catalogEnabled,hint}`——回答「QUEUE/连接为什么没有自动更新」：宿主 stale-refresh 默认关闭时 `hint` 会点明「来源只在手动刷新时更新」，与 REST `GET /resource-locator/sources` 的 `refreshPolicy` 同一组件（`InfrastructureRefreshPolicyView`），未装配时 `known=false` 不臆测；verify 资源存活只读探针（与 REST POST /resource-locator/verify 同链）；live-search 绕过目录扫描延迟的实时探测（与 REST 同链，**非 prod 双层守卫**：MCP 层 prod → `-32602`，service 层兜底）；console-link 返回人类可点的资源控制台链接（`{url}` 单键回执，与 REST 同链）；refresh-single 触发单资源刷新（access scope 由 key 权限派生）；refresh-stale（2026-11-25 起，2.0.161）按扫描状态只刷**元数据陈旧**的来源——无状态行=从未扫描也算旧、`lastSuccessAt` 空=从未成功、最旧优先限量（`olderThanSeconds` 默认 1800、`maxSources` 默认 5/上限 20）、退避中的失败源跳过；回执 `candidates/selected/refreshed/partial/failed/skippedFresh/skippedBackoff/truncated` + 逐行 `outcome`；`environments` 只允许 dev/qa/uat（prod/未知 → `-32003`），生产元数据由只读观测负责，与 REST `POST /resource-locator/refresh-stale` 同链；资源详情面板族五个只读 action（2026-11-21 起接入，均与 REST `GET /resource-locator/{resourceKey}/…` 同一条 service 链）：table-metadata 返回表结构元数据（columns 列定义/indexes 索引/ddl 完整建表原文/ddlSections PG 附加段，仅 TABLE 资源）；topic-config 返回 TOPIC 配置定义（白名单 KV 文本，仅 TOPIC）；consumer-group-detail 返回消费组快照（state/成员/lag，仅 CONSUMER_GROUP）；index-mapping 返回 ES 索引 mapping（JSON 原文，仅 INDEX）；detail-panels 返回实时元信息面板（sections 三型 kv-table/child-table/metrics）。**服务端复用窗口（15s）**：detail-panels 与定义三端点（topic-config/consumer-group-detail/index-mapping）对「同一 key 作用域 + 同一资源（+ 同一 environment / 同一定义类型）」复用上次真实读取——键含全部区分维、单飞、只缓存成功、任何刷新动作立即失效；窗口必须短于 provider 下发的 ttlSeconds(60s)（`infrastructure.resource-catalog.detail-panel-cache-seconds`，0=关闭）。resourceKey 不存在或资源类型不符 → `-32602`（类型前置校验语义与 REST 400/404 对齐，报文点明各动作的开放类型） |
| `infra_platform_links` | `list`（只读）/ `get`（只读）/ `create` `update` `delete`（写） | list：`infra:resource-locator:view`；get：`infra:resource-locator:view` + `id`（必填）；写：`allow-write: true` + `infra:resource-locator:config` + `confirm: true` | 平台链接过滤分页列表（`records`/`total`/`totalReliable`，参数见下方条目）；get（2026-11-20 起接入）按 `id` 单查，返回行字段同 list——**秘钥面纪律不变**：凭据只有 `hasSecret` 位，明文任何路径取不到，不存在 → `-32602`；写操作回写记录；**秘钥明文不返回**（secret-reveal 仍不进工具面） |
| `infra_session` | `session`（只读）/ `security-audit`（只读） | session：—（认证即得）；security-audit：`infra:mcp:overview` | session：当前 key 的 name / permissions / allowWrite / credentialScope / 配额余量；security-audit：统一基础设施安全审计查询（汇总页面 UI / WS 与 AI-Agent MCP 全通道审计记录、守卫拦截与 HMAC 防篡改状态） |
| `infra_config_center` | `list-namespaces` / `list-groups` / `list-configs` / `get-config` / `get-configs` / `diff` / `diff-group` / `namespace-drift` / `search-content` / `list-history` / `get-history` / `list-listeners` / `publish-audit` / `referencing-resources`（十三项只读，后两个 2026-11-22 波14 起接入）/ `publish-config`（写，2026-11-21 起接入）/ `delete-config`（写，2026-11-21 波10 起接入）/ `rollback-config`（写，2026-11-22 波14 起接入） | 只读十三项：`infra:config:view`（各自校验；referencing-resources 的资源侧读权限另按 key 是否持 `infra:resource-locator:view` 装配 AccessScope——无该权限时 `accessible=false` 诚实降级）；publish-config：`allow-write: true` + `infra:config:view` AND `infra:config:write`（双权，与 REST `POST /config-center/publish` 同构）+ `confirm: true` + 坐标三件 + `content` + `baseMd5`（必填）；delete-config：同款四道门禁（`allow-write: true` + 双权 + `confirm: true` + per-key namespaces）+ 坐标三件 + `expectedMd5`（**MCP 面刻意必传**防误删——取码通道=`get-config` 回执 `md5`）；rollback-config：同款四道门禁 + 坐标三件 + `nid` + `expectedMd5`（均必填——回滚是覆盖写，没有无锁形态；取码通道同 `get-config` 回执 `md5`） | 服务配置中心：命名空间列表**带 `scope=REGISTERED\|ALL`**（让调用方知道看到的是全集还是子集）；`list-groups` 按关键字**跨命名空间列出分组**（服务端 60s 索引缓存，每组返回配置条数；`list-configs` 必须先知道 namespaceId 且只回 Data ID，不能替代它）；Data ID 分页列表；单份原文（超阈值 `truncated=true`；2026-11-21 起回执带 `md5` 字段＝出参内容的 MD5，**publish-config 乐观锁的取码通道**——REST 走 ETag 头，MCP 走字段，同值；受限档对打码后内容计算，与远端原文必不等 → 发布恒冲突，fail-closed 是设计）；`get-configs` **批量取原文**（排障对比 5-10 份配置，逐项隔离失败，行内同款 `md5`，见下方条目）；`diff` 跨环境对比（`rightDataId` 可空＝自动配对，**`paired=false` 表示没配上对，不可当成「两边一样」**）；`diff-group` **组级跨环境对比**（两侧目录按严格同名 dataId 配对 → `both`/`leftOnly`/`rightOnly` 三组清单+真值计数，各组前 30 条字典序、超出 `truncated=true`；双侧都在的**不自动逐份 diff**——用 `get-configs`+`diff` 逐份，见下方条目）；`search-content` **按内容找配置**（改了密码/域名想知道哪些文件里有：keyword 子串匹配原文、大小写不敏感；命中只回坐标+行号+前后 40 字符片段，**密钥行只回坐标不回片段**；单次扫描上限 500 份、`pageSize` 默认 20 上限 50 超限 `-32602`，见下方条目）；`list-history`/`get-history`（2026-11-20 起接入）**配置变更历史**（Nacos v1 history 端点：`list-history` 回 `nid`/`lastModifiedAt`/`md5` 版本记录分页（`pageSize` 默认 10 上限 100），`get-history` 按 `nid` 取该版本原文——生产环境与 `get-config` 同链脱敏；该端点在数据面上是否开放不确定，**不可用时结构化返回 `{available:false, code:"HISTORY_NOT_AVAILABLE"}`**，须如实转述「该数据面不支持历史查询」，不可当成「没有历史」，与 REST `GET /config-center/history(-content)` 的 409 同源）。；`list-listeners`（2026-11-21 起接入）**监听者查询**——「改了配置哪些实例还没收到」：返回正在订阅该配置的客户端列表（`ip`/`appName`/`agent`/`md5`/`status` 五字段全可空，数据面命名漂移防御性归一），**客户端 md5 与服务端不一致 = 该实例还没收到最新配置**；该端点在数据面上是否开放不确定（v1 listener 形态漂移，GET 405 自动改 POST 表单重试一次），不可用时结构化返回 `{available:false, code:"LISTENER_NOT_AVAILABLE"}`，须如实转述「该数据面不支持监听者查询」，与 REST `GET /config-center/listeners` 的 409 同源。`publish-config`（2026-11-21 起接入）**发布一份配置全文**：`baseMd5` 乐观锁取自 `get-config`/`get-configs` 回执的 `md5`，远端已被他人修改 → `PUBLISH_CONFLICT`（`-32603` 如实带码，语义=重取 `md5` 再试，可自愈）；生产命名空间默认拒发 `PRODUCTION_PUBLISH_FORBIDDEN`（`-32003`，**由服务层承担**——与 REST 同一条链、`infrastructure.config-center.allow-publish-production` 控制，不在 §4.1 的 MCP 面硬禁令内，见 §4.1 表末行）；回执只回坐标+新 `md5`+`publishedAtEpochMs`（`content` 绝不回显、绝不进审计留档——argsDigest 整值打码，坐标照记）。`delete-config`（2026-11-21 波10 起接入）**删除一份配置**（与 REST `POST /config-center/delete` 同一条链）：`expectedMd5` 与远端不符 → `DELETE_CONFLICT`（`-32603` 带码，语义=重取 `md5` 再试）；public 无条件拒删（红线一体）；生产默认拒删 `PRODUCTION_DELETE_FORBIDDEN`（`-32003`，独立开关 `infrastructure.config-center.allow-delete-production`，刻意不复用发布开关——删除不可逆，语义更重）；Nacos v1 DELETE 协议无 casMd5，乐观锁=服务层「重读→比对→删→删后回读」闭合（比对与删除之间的并发窗口 TOCTOU 无法根除，删后被并发重发会如实报 `DELETE_REJECTED` 让人复核——fail-closed 不假成功）；回执只回坐标+`deletedMd5`（被删内容摘要，恢复取码用）+`deletedAtEpochMs`；**删错可救**——`list-history`/`get-history` 取删除前版本，走「历史回滚（新建式发布）」还原。`rollback-config`（2026-11-22 波14 起接入）**一键回滚**：把历史版本 `nid` 的原文以 CAS 发布为当前内容——守卫链全复用 REST `/rollback`（public 两道红线/组白名单/生产开关与发布同门 `allow-publish-production`）；`ROLLBACK_CONFLICT`（`-32603` 带码，语义=想覆盖的基线已被改，重取 `md5` 再试）；内容源在服务端直达数据面 history，**原文绝不回显**；回执只回坐标+回滚源 `nid`+新 `md5`+`rolledBackAtEpochMs`；审计 opType=ROLLBACK。`publish-audit`（同批接入）**发布审计流水**：按坐标（三件可选过滤）查发布/删除/回滚决策流水（时间倒序，行含 `atEpochMs`/`operator`/`success`/`reasonCode`/`opType`——PUBLISH/DELETE/ROLLBACK，`contentMd5` 只是摘要**绝无原文**；宿主无内置审计表时结构化 `available:false`，与「没有流水」区分）。`referencing-resources`（同批接入）**配置→资源位置反查**：`dataId` 必填精确匹配，`limit` 默认 20 上限 50（超限 `-32602`）；key 无资源读权限时 `accessible=false` 诚实降级——「看不了资源目录」≠「没有引用」。与连接中心是两个入口：连接中心是解析后的连接，这里是配置文件本身 |
| `infra_unified_search` | `search`（只读） | `infra:connection:view` 或 `infra:config:view` 或 `infra:resource-locator:view`（三权任一即可进门，2026-11-21 起补第三权；结果再按 key 权限裁剪分组） | 统一搜索：一次输入同时检索连接目录、**配置坐标（活桥）**与平台链接，按 objectType 分组返回（title 精确匹配置顶 + search_text 分词召回）；CONFIG 走活桥（2026-11-21 起）：配置坐标不进投影表，命中时实时查配置中心目录——**仅坐标不触内容**（title=dataId、subtitle=namespaceId/group），命中顺序=命名空间登记序（无相关性信号），活桥未装配时 CONFIG 组静默缺席；检索范围刻意**不含资源**（RESOURCE 分区有行级授权缺口，找库/表/Topic 用 `infra_resources.search`）；`q` 空白/超长返回空分组而非报错；`limit` 收敛 [1,20]；2026-11-19 起支持 `offset` 翻页（`offset+limit ≤ 200`，见下方条目）。依赖 PG 投影表，未装配时明确报错 |
| `infra_mcp_admin` | `calls`（只读）/ `call-stats`（只读）/ `keys-list` `keys-get`（只读）/ `keys-rotate` `keys-revoke`（写） | **仅 ADMIN 角色 key**（权限串含 `infra:mcp:key:manage-all`，`McpKeyRole.of` 是唯一角色来源；列表层 tools/list / 服务卡对该工具按角色收窄，执行层 invoker 再判一次——双保险） | 调用留档分页查询（2026-11-19 刀3）：`records`（method/tool/IP/UA/HTTP/requestId/`at`/`ms`/`ok`/keyId/keyName/billable + 2026-11-20 起每行另带 `argsDigest`＝本次 `tools/call` 的参数留档 JSON，敏感键值打码 `***`、超长截断 512 字符带尾标，存量留档与非 tools/call 调用为 `null`）+ `total`（本页条数口径）+ `truncated`/`limit`/`offset`/`source`/`durable`。与 REST `GET /keys/calls` **同源同语义**（同一 `McpKeyService#calls` 链、同一 `McpCallFilter`，不复制判定）；参数 `keyId`/`window`(`all\|1h\|24h\|7d`)/`status`(`ok\|fail\|all`)/`minMs`/`keyword`/`limit`（默认 20、上限 200，超限 `-32602` 而非静默收敛——审计导出是典型滥用面）/`offset`（≥0）。`call-stats`（2026-11-20 起接入）＝同参聚合视图：`byKey`/`byTool`/`byHour` 三份汇总直取（窗口 ≤2000 条口径，`rows`/`truncated` 如实标注；`limit`/`offset` 刻意不收——导出明细用 `calls`），自答「哪把 key 在失败、哪个工具最慢」。`keys-list`/`keys-get`/`keys-rotate`/`keys-revoke`（2026-11-20 起接入）＝密钥台账四动作，与 REST `/api/infrastructure/mcp/keys` 同一条 `McpKeyService` 链：`keys-list` 分页 redacted 台账（参数 `keyword`（匹配 name/owner/prefix 三路子串）+ `pageNum`/`pageSize`（默认 20、上限 200，超限 `-32602`），返回 `records`（**永不含明文/哈希**，每行含 `credentialScope` 口径位）+ `total`（过滤后真值）+ `pageNum`/`pageSize`）；`keys-get` 按 `keyId` 单查（返回 `key` 对象，不存在 → `-32602`）；`keys-rotate` 轮换（写：`confirm: true`；新明文 `secret` **只随本次响应出现一次**，旧明文立即失效；口径/权限/用量全保留）；`keys-revoke` 撤销（写：`confirm: true`，不可逆：`enabled=false` + `revokedAt`） |
> 三中心只读已接入；写操作按同款门禁接入：连接刷新 `refresh`、平台链接 `create/update/delete`、
> 资源 `refresh-single` `refresh-stale`（2.0.161，`dryRun` 只读计划）、密钥 `keys-rotate`/`keys-revoke`、配置发布 `publish-config`、
> 配置删除 `delete-config`（2026-11-21 波10 起接入），
> 均需 API-key `allow-write: true` + 对应权限 + 参数 `confirm: true` 显式确认 + 审计。
> **生产写被硬禁（见 §4.1）**，读不受影响；例外是 `publish-config`/`delete-config`——生产拒由
> **服务层**承担（与 REST 同一条链，各自独立开关 `allow-publish-production` /
> `allow-delete-production` 控制，删除语义更重故刻意不复用发布开关），见 §4.1 表末两行。
> 资源写动作在后续切片接入，并同步扩展工具枚举与 parity 测试。
> **声明了却没实现的动作不允许存在**。

2026-11-19 R34 起，`infra_connections.list` 支持 `healthState` 过滤——AI 排障「只看降级
连接」不必再拉全量自行过滤。取值域与 REST 连接查询的 `healthStates` 筛选同一份
（`InfrastructureConnectionQueryNormalizer` 白名单）；`refresh` 是重写动作，不收此参数。
同日多值化：参数收 **string（老客户端单值）或 array 双形态**（「只看异常」=
`["DEGRADED","BLOCKED"]`），归一口径与 REST `normalizeHealthStates` 逐条同款——
null/空白项跳过、trim+大写归一（四态是封闭枚举，归一后取值域仍封闭，与 `sortBy`
开放字段名域刻意不同）、去重保序、未知值报 `-32602` 且消息带合法值全集与**原值**。
`completion/complete` 对该参数的枚举候选与校验白名单同源。

2026-11-20 起，MCP 连接面按**调用方 key 的凭据口径**（`credentialScope`，四档）裁剪行内
凭据坐标——「签发的范围 = 执行的边界」在凭据维度的落地：

| 档位 | endpointSummary（连接串摘要） | principalSummary（账号摘要） | detailFields | allowedRevealFields / allowedCopyFormats |
|---|---|---|---|---|
| `full`（默认，存量 key 零变化） | 保留 | 保留 | 保留 | 保留 |
| `endpoint-account`（用户点名档：最多查到连接串/账号） | 保留 | 保留 | 置空 Map | 清空（受限 key 不得揭示） |
| `endpoint` | 保留 | null | 置空 Map | 清空 |
| `meta` | null | null | 置空 Map | 清空 |

- 口径跟 key 走：签发/改口径见 §8.2（`credentialScope` 字段，非法值 400 拒）；
  存量 key（无该字段）一律按 `full` 解释，行为零变化。
- yml bootstrap key 同款三件套（2026-11-22 起）：`credential-scope` +
  `field-allowlist` + `namespaces`（示例见 §2），与 store key 走同一条
  `McpCredentialPolicy` 装配链、同一份字段词汇表；非法值不炸启动——WARN 后凭据口径
  整把回落 `meta` 档（`namespaces` 合法子集仍收窄；裁决理由见 §2 末条），与 REST
  面板的 400 拒同一判据、不同处置。
- `infra_connections.list` / `refresh` 响应信封带 `credentialScope` 回显本 key 口径；
  行内 null 是「本 key 无权看」，不是「该连接没有」——两个事实对下一步动作的指引不同。
- 旁路同裁：`resources/read` 的 `infra://connections[/{id}]` 连接行同款裁剪（只裁工具面
  的话资源读就是后门）；密码明文任何档都不出（reveal/copy 本就只在 REST 面且受控）。
- `infra_unified_search` 的 CONNECTION 分区结构性不含凭据坐标（投影只有 title/subtitle/
  environment/productType/healthState 目录元信息），任何档都不需要逐行裁剪——往投影加
  凭据字段时必须同步补裁剪（测试钉住）。
- REST 连接面不裁：口径是 MCP 接入方的边界，宿主控制台有自己的会话授权体系。

2026-11-19 起，`infra_resources.search` 支持排序（此前工具面完全没有排序参数，REST 侧
早有——服务端 `resourceOrderByOf` 白名单下推 SQL）：

- **排序**：`sortBy` 白名单 `instanceCount` / `lastSeenAt` / `displayName`（与 REST 服务端
  `resourceOrderByOf` 的 switch 分支同集；**与 `infra_connections`（name/verifiedAt/latency）、
  `infra_platform_links`（linkName/platformGroup/environment/sortNo）是三份不同集合**，
  跨工具带值会被 `-32602` 拒下并附合法值全集）；`sortOrder` 取 `asc` / `desc`（与连接/
  链接两工具同口径）。未传时走既有 BM25 打分序，默认序完全不变；显式排序覆盖打分序
  （用户点列头的意图优先，服务端既定取舍）。`completion/complete` 的 `sortBy` 候选按
  工具三分家，与各自校验白名单同源。

2026-11-19 起，`infra_connections.list` 与 `infra_resources.search` 支持**游标续页**
（此前只有 `pageNum` 偏移翻页——数据在两次调用之间漂移时会漏行/重行）：

- **用法**：响应新增 `nextCursor` 字段（string|null，**null=没有更多**）；把原值回传到
  `cursor` 参数取下一页。`cursor` 与 `pageNum` **互斥**（同传 `-32602`）；续页不必重抄
  `sortBy`/`sortOrder`（缺省继承游标上下文），但给了且与首页不同、或改了 `pageSize`，
  一律 `-32602`（翻页途中换序/换窗口必然漏/重）。游标是不透明 Base64 串，跨工具混用
  （连接的游标拿到资源工具）会被 `-32602` 拒下。
- **两种模式（按是否显式带 `sortBy`）**：带 `sortBy` 时游标编码末行的排序键值+稳定键，
  续页按「(排序键, 稳定键) 复合大于游标值」切片——**真键分页（keyset），抗数据漂移**
  （推荐用法）；未带 `sortBy`（默认序）时游标只编码「下一页页码+末行稳定键」做**尽力
  防重**（续页掐掉与上页末行同稳定键的头部行），首版诚实：默认序下整页级漂移窗口仍在
  （资源侧带关键词时是 BM25 打分序，行上取不出可比较的键），**推荐客户端带 `sortBy`
  用游标**。键分页从游标所在页向后扫描（服务接口只有 pageNum 形态，键过滤无法下推
  SQL），扫描页数有硬上限 50，到上限如实返回已收集行+继续游标、不谎称翻完。
- **REST 侧不动**：这是 MCP 面的翻页增强，REST 端点保持 `pageNum`/`pageSize` 契约。

2026-11-19 起，`infra_config_center` 新增 `get-configs`（复数，**批量取原文**）——排障
对比 5-10 份配置时逐份 `get-config` 要打满整轮工具调用：

- **入参**：`namespaceId`（必填）+ `dataIds`（必填，字符串数组 **1~10 条**，超 10 条
  `-32602` 带上限值；空数组/非数组/含空项同样 `-32602`）+ `group`（可选，与
  `get-config` 同语义）。
- **出参**：`records[]` 每项 `{dataId, content?, format?, sizeBytes?, truncated?, masked?,
  error?}`——**逐项隔离失败**：某条 404 / 分组白名单拒 / 数据面超时，只落该项的
  `error` 短码（`NAMESPACE_NOT_VISIBLE` / `DATA_PLANE_TIMEOUT` / `CONFIG_NOT_FOUND`，
  与 REST 错误码同名），其余照常返回，**绝不整批连坐**；顶层 `errors` 字段计失败条数。
- **守卫与配额**：每项都走 `getConfig` 同一条链（可见命名空间 / group 白名单 / 生产
  脱敏 / 截断），零旁路；配额按「一次 tools/call 一条」计（批量不放大计费，反向由
  上限 10 收敛——本工具面向排障对比，不是配置导出）。

2026-11-20 起，`infra_config_center` 新增 `diff-group`（**组级跨环境对比**，把前端
GroupDiffDrawer 的组级对比语义下沉到工具面）与 `search-content`（**按内容找配置**——
改了个密码/域名，想知道哪些配置文件里有）：

- **diff-group 入参**：`leftNamespaceId` / `leftGroup` / `rightNamespaceId` /
  `rightGroup` **全必填**（组级对比的前提是两侧分组都确定）；实现＝两侧 `list-configs`
  分页 ×200 全量拉目录 → 按**严格同名 dataId** 配对 → `both` / `leftOnly` / `rightOnly`
  三组清单+计数（计数恒为真值，不随清单截断变小）。
- **diff-group 不自动逐份 diff**：双侧都在的只回配对清单——N 份原文拉取量不可控，
  调用方拿到清单后按需用 `get-configs`（一次 ≤10 份）+ `diff` 逐份对比，拉取量始终
  在调用方手里。注意 `leftOnly`/`rightOnly` 是**严格同名口径**：可能存在单文件 `diff`
  按「去环境前后缀」能自动配上对的文件（左 `qa-app.properties` ↔ 右 `app.properties`
  在组级清单上是两个「独有」，逐份 diff 却 `paired=true`）——拿不准就对「独有」逐份验证。
- **diff-group 截断**：各组清单保留字典序前 **30** 条（对齐前端 30 截断先例；字典序
  保证截断可复现——服务端分页顺序不保证跨命名空间一致），超出 `truncated=true` +
  `hint` 说明；任一侧目录打满分页护栏（10×200）同样如实标注清单不完整。
- **search-content 入参**：`keyword`（必填，原文子串匹配、大小写不敏感——改密码/域名
  场景漏报比误报危险）+ `namespaceId`（可选，缺省＝当前可见全部命名空间）+ `group`
  （可选收窄）+ `pageSize`（默认 20、上限 **50**，超限 `-32602` 而非静默收敛）。
- **search-content 出参**：命中只回坐标（`namespaceId`/`group`/`dataId`）+ 首个命中
  行号 + 命中点前后 40 字符的行内片段——**内容不整份返回**（要全文用 `get-config`）。
  疑似密钥行（key 名含 `password`/`secret`/`token`/`tokenKey`/`apiKey`，不区分大小写，
  刻意从简——误脱敏的代价是调用方多点一次 `get-config`，漏脱敏的代价是明文密码流进
  模型上下文与审计日志，不可逆）只回坐标 + `redacted=true`，**不回片段**；`masked`
  位提示该份原文已被服务端脱敏（生产命名空间），按明文密钥搜索会漏。
- **search-content 护栏**：单次扫描上限 **500 份**（逐份原文拉取是一次重扫），候选
  超限只扫前 500 份并 `truncated=true` + `hint` 提示加 `namespaceId`/`group` 收窄
  （此时 `total` 不是全集口径）；命中超出 `pageSize` 同样截断+提示；单份读取失败计入
  `errors` 跳过（与 `get-configs` 逐项隔离同判例，不连坐）。

2026-11-19 起，`infra_unified_search.search` 支持 `offset` 翻页（此前只有 `limit≤20`，
命中多于第一页时模型拿不到后续）：语义为**先按既有全序（title 精确置顶 → 相关度 →
title asc）取满 `offset+limit` 取数窗口，再窗口内切片**——排序/置顶逻辑零改动。
`offset` 默认 0、`≥0`（负数/非整数 `-32602`）；越过命中数返回空分组而非报错
（「翻完了」不是「出错了」）；`offset+limit` 有硬上限 **200**（命令面板语义的单次
翻页深度，越界 `-32602` 而非静默收敛——收敛 offset 等于把模型翻到的页换成另一页）。
判断「翻完」用「本页条目数 < `limit`」（窗口语义下该推断精确成立）；刻意不加
`nextOffset` 提示字段：「还有更多」只能按窗口满载推断（边界处会误导），且会把返回
形状从分组数组包一层对象、对既有调用方是破坏性变更。

2026-11-19 P1 起，`infra_platform_links.list` 从零参数全量倾倒升级为过滤/分页/排序
（此前是工具矩阵里唯一没有查询能力的只读动作）：

- **过滤**：`keyword` 对 `linkName` / `platformGroup` / `url` 三路子串匹配（大小写不敏感，
  与连接 `keyword` 同款）；`environment` / `platformGroup` 精确相等且**大小写敏感**
  （`qa` ≠ `QA` ≠ `qa2`——环境名是开放字符串域、没有可归一的封闭枚举，`healthState`
  能归一是因为四态白名单封闭，此处不具该性质）；空/空白参数＝不过滤。
- **分页**：`pageNum` 从 1 起，`pageSize` 默认 20、收敛上限 200（越界收敛而非报错——
  非整数才 `-32602` fail-fast）；返回 `records` / `total`（过滤后、分页前口径）/
  `totalReliable`（恒 `true`：invoker 层内存全量过滤，计数是真值——REST 侧 list 同样
  全量、小表前端本地过滤，过滤分页落在 MCP invoker 层做，若未来表涨到千行以上应下沉
  SQL）。
- **排序**：`sortBy` 白名单 `linkName` / `platformGroup` / `environment` / `sortNo`
  （**与 `infra_connections` 的 `sortBy` 是两份不同集合**，把连接的 `name` 带过来会被
  `-32602` 拒下并附合法值全集）；`sortOrder` 取 `asc` / `desc`；未传时保持服务端顺序
  （`platform_group asc, sort_no asc, id asc` 稳定全序）。`completion/complete` 对
  `sortBy` 的枚举候选按工具分家，与各自校验白名单同源。

2026-11-19 R21 起，`tools/list` 的每个工具描述符带 **`outputSchema`**（JSON Schema，MCP 规范
字段）：描述的是 `tools/call` 结果里 `content[0].text` 反序列化后的 **data 形状**（本服务把工具
返回统一包在 MCP content 信封里，schema 针对 data 本身）。按 `McpToolInvoker` 各分支的**真实
返回**写实声明，多 action 工具用 `oneOf` 逐动作列顶层形状（宁粗勿假：records 行内字段多且
演进快，只承诺到「调用方能解析」的粒度）。契约测试 `McpToolingTests$McpOutputSchemaTest`
用「序列化真实返回对象 → 字段名对账」钉住 schema 与实现的漂移。

## 4.1 生产写禁令（硬不变量，不是配置）

一句话：**读全部放行（含生产只读观测），写永不出生产。**

三道门（`allow-write` + 权限串 + `confirm=true`）都是「配置对了就放行」，而配置会漂。
MCP 的调用方在进程之外、不在任何一次评审里——生产写漂出去的代价不可逆，读不会。
所以这条禁令落在代码里（`McpProductionGuard`），**没有任何配置项能打开它**
（`McpProductionWriteBanTest` 用反射钉住：MCP 配置面不得出现任何 `production*` 字段）。

| 写动作 | 生产判定依据 | 拒绝条件 |
|---|---|---|
| `infra_connections.refresh` | 请求里的 `environments` | 含生产环境 → 拒绝；**留空 → 也拒绝**（空 = 全环境，含生产）。报文直接给改写指引 |
| `infra_resources.refresh-single` | **资源实际所在位置**（回查 `detail`，不信调用方自报） | 任一位置落在生产 → 拒绝；查不到位置 → 也拒绝（fail-closed） |
| `infra_resources.refresh-stale`（2026-11-25） | 请求里的 `environments`（scheduler 侧再兜一道） | 含 `prod`/未知环境 → 拒绝（MCP 层 `-32003`、scheduler `SCOPE_FORBIDDEN`）；缺省只扫 dev/qa/uat |
| `infra_platform_links.create` | 请求里的 `environment` | 指向生产 → 拒绝 |
| `infra_platform_links.update` | **既有行 + 新值两侧都查** | 既有行在生产 → 拒绝（改到 qa 也算对生产行的写）；新值指向生产 → 拒绝 |
| `infra_platform_links.delete` | 既有行 | 既有行在生产 → 拒绝 |
| `infra_config_center.publish-config`（2026-11-21） | 目标命名空间的环境（**服务层**判定，与 REST `POST /config-center/publish` 同一条链） | 生产命名空间 → `PRODUCTION_PUBLISH_FORBIDDEN`（`-32003`）；**例外语义**：本行不是 `McpProductionGuard` 的代码硬不变量——`infrastructure.config-center.allow-publish-production=true` 显式打开时生产可发（REST 与 MCP 同时放行，发布动作的生产策略由宿主运维决策；其余五行的硬禁令没有任何配置能打开） |
| `infra_config_center.delete-config`（2026-11-21 波10） | 目标命名空间的环境（**服务层**判定，与 REST `POST /config-center/delete` 同一条链） | 生产命名空间 → `PRODUCTION_DELETE_FORBIDDEN`（`-32003`）；例外语义同上——`infrastructure.config-center.allow-delete-production` 独立开关控制（**刻意不复用发布开关**：删除不可逆，语义更重，宿主运维应单独决策）；`expectedMd5` MCP 面必传防误删 |

**生产判定是白名单，不是黑名单**（2026-11-14 改的，别按旧口径理解）：

1. `null` / 空白 → **算生产**（没写环境不等于不是生产）；
2. 切词后**任一词元**落在测试白名单 `dev / qa / uat / test / testing / sit` → 不算生产；
3. **其余一律算生产**——包括 `prod1` / `production01` / `staging` / `gray` / `live` / 任意未知名字。

早期实现只匹配 `prod` / `prd` / `production` / `pro`，于是 `prod1`（数字后缀切不出词元）与
`staging`（压根不在黑名单里）都**漏判**；而业务侧 `EnvironmentDomains.isProductionDomain`
用的是白名单——两套口径不一致，意味着「业务侧认为是生产、MCP 侧认为不是」的环境
可以**通过 MCP 触发写操作**。现在两侧口径一致，`McpProductionGuard` 是 fail-closed 的那一半。

词元解析保留不改成字符串相等：`intl-qa`、`cn_uat`、`qa2` 这类带前后缀的测试环境仍要被
正确识别为测试（否则会把它们误锁），而归一化（`_ . / \ : 空格` → `-` 后切词）让
`intl-prd`、`cn-prod`、`PROD`、`pre_prod` 全部落到「其余 = 生产」。

拒绝时返回 JSON-RPC `-32003 FORBIDDEN`，报文里带**具体环境名**，便于调用方直接改参数重试。

## 5. 审计（P2：一条调用一条）

**每次 JSON-RPC 调用都写一条**独立审计（§C.5），不只是 `tools/call`：
`initialize` / `ping` / `server.discover` / 列表类方法也留档，只是 `billable=false`。
审计挂在 handler 的最外层，不可能漏记；`billable` 由 `tools/call` + `resources/read` 两项判定。

字段（`mcp/audit/McpCallAudit`）：`method / tool / at / ok / ms / billable / requestId / ip /
remoteIp / ua / http / origin / transport / keyId / keyName`。
`tool` 为空时回填 `method`（否则 `initialize` 这类调用在任何「按工具筛选」下都会消失）。

- 存储：`McpCallAuditStore` SPI。默认 `InMemoryMcpCallAuditStore`（环形 5000 条，丢最旧）；
  宿主主 `DataSource` 可用时自动换 `JdbcMcpCallAuditStore`（表 `infra_mcp_call`，启动幂等建表，
  建表失败 WARN 降级内存档）。`source=persistent` 仅当落库；内存档如实标 `source=memory`
  ——两档都不再是「key 记录上的 100 条预览」。
- 保留期：`infrastructure.mcp.audit-retention-days`（默认 30，**低于 7 按 7 处理并 WARN**）。
- prune：**每小时最多一次**，由 `McpCallAuditRecorder.maybePrune()` 在每次写的最后顺带判定。
  **刻意不起后台线程**：starter 里的 `@Scheduled` 会跟宿主调度器抢配置（宿主关掉
  `@EnableScheduling` 就静默不跑），多实例时又变成 N 个实例定时同时 DELETE。
- 写失败**绝不影响工具执行**（`record` 内部 catch + WARN），读失败按空列表降级。
- **分页（2026-11-18）**：`GET /keys/calls` 支持 `limit`（默认 500、上限 2000）与
  `offset`（跳过最近多少条），响应带 `count` / `limit` / `offset` / `truncated`。
  `truncated` 的语义是「**可能还有更多**」（取满 limit 即为 true）——
  只给 `count` 时面板会把它渲染成「一共 N 条」，那是把「最近 N 条」说成「全部」。
  SPI 侧的 `list(keyId, limit, offset)` 是 **default 方法**（默认「多读再跳过」），
  故意不加抽象方法：`McpCallAuditStore` 是宿主可实现的 SPI，加抽象方法会让已有实现编译不过；
  `JdbcMcpCallAuditStore` 覆盖成真正的 `LIMIT ? OFFSET ?`。
  筛选是「取哪些」，分页是「取多少」：**筛选不下推 SPI，但下推到 HTTP 层**（2026-11-18）——
  `GET /keys/calls` 接 `keyword` / `window`（`all|1h|24h|7d`）/ `status`（`all|ok|fail`）/
  `minMs`（耗时下限），由服务端在**已取回的这一页**上应用（与导出同一套规则，
  `McpCallFilter`）。响应因此多两个字段：
  - `scanned`：筛前扫描行数——它是「筛选没命中」与「本来就没有留档」的**唯一**区分依据；
  - `filtered`：本次是否真的筛过。

  `truncated` 仍按**取回窗口**判定（取满 limit 即 true）：筛后条数变少不代表账本到头，
  这两个数字必须分开表达，否则「筛完只剩 1 条」会被读成「一共就 1 条」。
  存储 SPI 坚持不带查询语法：那是宿主实现的方言风险，而筛选规则必须两边一致——
  所以它只有**一份**实现（`McpCallFilter`），面板与导出共用。
  2026-11-19 刀3 起，同一份筛选/越权/分页链也经 MCP 工具暴露（`infra_mcp_admin.calls`，
  仅 ADMIN 角色 key，见 §4 工具面）——仍是同一条链，不是第二套口径。
- **`argsDigest`（2026-11-20）：`tools/call` 的参数留档**。此前留档只有 method/tool，
  排障答不了「这次到底传了什么参」（keyword 拼错 / confirm 漏传 / id 写错都是参数现场）。
  落档口径：
  - **来源**：invoker 收到的参数 Map **全量**（含 `action` 与 `confirm`——审计要完整，
    「没确认就尝试写」恰是排障要找的现场）；失败调用同样记（同一调用的事实账本
    不因成败不同而不同）。
  - **脱敏**：键名命中 `password` / `secret` / `token` / `apikey` / `authorization`
    （小写包含、`- _ . 空格` 分隔符归一——`api_key` 与 `Api-Key` 是同一个键）的值
    **整值打码 `***`**；Map/List 递归下钻，嵌套层级再深不豁免。脱敏在截断之前：
    后续截断无论断在哪里，都不可能劈出半截敏感明文。
  - **截断**：序列化后总长（含尾标）≤ 512 字符，超长以 `…(truncated)` 结尾——
    JDBC 列宽 `VARCHAR(512)` 与之对齐。留档表 `infra_mcp_call` 对已存在的旧表
    启动期 `ALTER TABLE ADD COLUMN args_digest` 幂等补列（判例同 `infra_mcp_key`
    补 `credential_scope`）。
  - **透出**：REST `GET /keys/calls` 与 `infra_mcp_admin.calls` 的行字段同名 `argsDigest`；
    **存量留档为 `null`**（诚实，不伪造）——null 是「当时没记」，不是「空参数」。
    非 `tools/call` 调用（initialize / tools/list / resources/read）同样为 null：
    它们的「参数」（uri 等）已由 tool 字段承载。
- 日志三族（`[mcp-call]` 与 `[mcp-denied]` 同一 `requestId` 可关联）：
  `[mcp-call] key=… method=… tool=… requestId=… ip=… ua=… http=… ms=…`、
  `[mcp-denied] status=… code=… keyPrefix=… requestId=… ip=… method=… path=… ua=…`
  （`status` 是 HTTP 语义：401/403/404/429/400/500；`keyPrefix` 绝不出现完整 key）。
  `[mcp-export] user=… keyId=… format=detail|summary filters=… rows=… scanned=… truncated=… schema=…`
  ——**把账导出去这件事本身也是审计对象**：调用留档记的是客户端调用，
  而「谁在什么时候导走了哪一批账」是另一件事，合规视角下同样是审计对象。
  刻意**不记导出内容本身**（日志不是数据的第二副本），只记范围与条件。
  同时经 `InfrastructureAuditLogger` 落一条宿主审计事件：`module=infrastructure-mcp-key`、
  `action=export`、`method=INTERNAL`、`url=/mcp/keys/calls/export#<format>`，
  `resource` 是 SAFE-12 摘要（`format=…,filters=…,rows=…,scanned=…`）。
  **不混进 `tools/call` 审计**：调用审计记「客户端调了什么」，导出记「人把哪一批账拿走了」——
  主体与用途都不同，混在一起按 action 过滤就会漏。

`tools/call` 另经既有的 `InfrastructureAuditLogger` SPI 落一条业务审计
（`module=infrastructure-mcp`、`action=<tool>.<action>`、`method=MCP`、`url=/mcp#<tool>.<action>`，
成功失败都记）。宿主未实现该 SPI 时走 no-op（启动 WARN，SAFE-12 合规风险）。

## 5.1 资源面与提示词面（P3）

**资源面只读、只覆盖三中心 + 配置原文模板**，URI 前缀 `infra://`：

| URI / 模板 | 内容 | 所需权限 |
|---|---|---|
| `infra://connections` | 连接目录分页（可带 `?keyword=&pageNum=&pageSize=`） | `infra:connection:view` |
| `infra://connections/{connectionId}` | 单连接（按 id 精确匹配，找不到报 `-32002`） | `infra:connection:view` |
| `infra://resources` | 资源目录分页（BM25） | `infra:resource-locator:view` |
| `infra://resources/{resourceKey}` | 单资源详情（含位置与安全属性） | `infra:resource-locator:view` |
| `infra://platform-links` | 平台链接全量列表 | `infra:resource-locator:view` |
| `infra://configs/{namespaceId}/{dataId}{?group}` | **单份配置原文**（2026-11-19 刀2：模板形态，不进 `resources/list` 的具体资源列表） | `infra:config:view` |

`infra://configs/*` 与 MCP 工具 `infra_config_center.get-config` **同读语义**（同一个
`InfrastructureConfigCenterService#getConfig`，可见命名空间、group 白名单、原文脱敏
「三守卫」全部在服务内部发生，资源面零旁路）；`{?group}` 是 RFC 6570 可选查询参数
（实例化形如 `infra://configs/ns-qa/app.yaml?group=QA_GROUP`，缺省 `DEFAULT_GROUP`）。
`contents[0].text` 是**配置原文本身**（不是 JSON 包装），`mimeType` 按 `format`
（json → `application/json`、yaml → `application/yaml`、其余 `text/plain`）；
`truncated` / `masked` 原样带出（丢了它们读者会把截断当全文、打码当原文）。
服务侧守卫拒绝（不可见命名空间 / 白名单外分组 / 读不到）一律翻译成 `-32002 资源不存在`
——服务侧刻意用「不存在」口径不泄露「存在但无权」，资源面保留这条纪律。
**默认自动装配尚未传入该服务**（`InfrastructureMcpAutoConfiguration` 的
`infrastructureMcpResourceReader` Bean 仍用 4 参构造，配置中心服务软注入位待补一行）：
在此之前需经 `infra://configs/*` 读配置的宿主，请自定义 `McpResourceReader` Bean
（`@ConditionalOnMissingBean` 会让位）并用 5 参构造传入 `InfrastructureConfigCenterService`；
默认装配下读该模板会得到 `-32003 未装配`（明确报错而非空内容）。

- **生产写禁令不适用于读**（§4.1：读全部放行），但**权限串照旧校验**——
  「读放行」说的是生产写禁令不拦读，不是「MCP key 免权限」。
- **秘钥明文永远不进资源**：出参一律白名单式组装（不整体序列化 VO），
  自由 Map 再叠一道 `sanitize`（`password/passwd/pwd/secret/token/apikey/accesskey/
  privatekey/credential/authorization/cookie`，大小写与 `- _ . 空格` 均不敏感）。
  掩码串也不行——一个能看出「这里有密码」的掩码仍会诱导模型追问。

提示词面（`prompts/list` / `prompts/get`）三条，均参数化且带「生产写被硬禁」的措辞：
`infra_where_service_available`（跨环境定位服务）、
`infra_compare_config_environments`（按 Data ID 对比两套环境，**提醒 `paired=false` ≠ 两边一样**）、
`infra_production_change_risk`（生产要不要动：先查实际环境，再给不可写的固定结论）。
2026-11-19 P1 增补两条排障向（共五条，同样参数化、同样带生产写硬禁措辞）：
`infra_troubleshoot_connection`（连接排障：目录检索定位 → 读 `healthState` 四态与 `verifiedAt`
→ 区分「没纳管 / 配置坏了 / 连通性问题」）、
`infra_locate_resource`（跨环境定位资源：BM25 检索 → 按环境汇总 `locations` → 与连接目录交叉确认纳管状态）。

2026-11-23 v3.4–v3.5 **取消 / 硬超时 / 异步续传**（服务卡 `capabilities.cancellation` 如实声明）：

- `notifications/cancelled`（params.requestId）→ 立即 `Future.cancel(true)`，真停数据面工作；
  未命中如实回报（日志 `[mcp-cancelled] hit=false`）。
- 软预算 **2s** 超时不再一刀切失败，改回 `ASYNC_ACCEPTED` + `taskId`；**2026-11-25 起**该回执是 `error.code=-32004` 且带结构化 `error.data={asyncAccepted:true, taskId, resumeMethod:"tasks/get", hardCeilingMs}`——客户端读 `data.taskId` 续传，不要去正则抠中文 message（实测确有客户端这么做，文案一改就断）；
  用 **`tasks/get`**（params.taskId）续传：`RUNNING`（带 retryAfterMs）/ `SUCCEEDED`（带 result，
  取走即删，保留 10 分钟）/ `FAILED`·`CANCELLED`（**一律以 `result.status` 回，不再回 JSON-RPC
  error**；2026-11-26 修正——生产实测 AI 客户端把「轮询回错」当噪音一直转到 180s）。`FAILED`
  带 `result.errorCode`、`result.error` 与可枚举 `result.reasonCode`（如 `DATA_STORE_UNAVAILABLE`
  + `result.retryAfterMs=5000`）；数据面失败文案**不含 SQL/驱动原文**。未知或过期 taskId 回
  `NOT_FOUND` 错误，**不伪装 RUNNING**。
- 硬上限 **3 分钟（180000ms）**：后台任务到点强制中断并标 CANCELLED，避免长时间占用生产中间件连接。
- **在飞上限 8（2026-11-26）**：数据面打嗝时无上限异步提交会让请求排在连接池外等连接，
  每个都吃满 2s 再转异步（越转越堵）。达到上限即回 **`-32029` + `Retry-After`**，
  `error.data` 带 `SERVER_BUSY` 语义：客户端等 5s 重发同一请求，不要改参数重试；
  名额在任务收尾/执行器拒绝两路都归还。
- **跨实例续传**（v3.5）：任务快照写入 `InfrastructureCache` 共享 KV（键 `mcp:task:<id>`，
  TTL 10 分钟），多实例部署下「任务在 A、`tasks/get` 打到 B」也能取回。为此 SPI 增加
  **非破坏读** `get(key)`（default 方法，既有实现零改动）——轮询必须反复读，用
  `getAndDelete` 会让第二次轮询直接 NOT_FOUND（任务「凭空消失」）。未装配共享存储时
  退回进程内语义，跨实例查询如实 NOT_FOUND。
- stdio 桥同步支持：并发转发（不排队堵 `ping`/`tools/list`）、桥超时 195s（≥服务端硬上限）、
  取消时先中断桥自身 HTTP 再转发通知。

2026-11-23 v3.3 增补第六条**数据面元数据侦察**：
`infra_inspect_data_metadata`（表在哪个实例 / 预估数据量 / 表结构 / 索引 / Topic 分区与消费者在线与 lag /
Redis key 是否存在与类型），把用户真实会问的一串问题串成可执行只读链路，并在提示词里钉死两条纪律：
① `estimatedRows` 是 statistics 目录（MySQL `information_schema.TABLE_ROWS` / PG `pg_class.reltuples`）
的**采样估算**，回答必须说「约 N 行」，为 null 时答「统计不可得」而非 0 行；
② Redis 只回 `EXISTS/TYPE/TTL`，**不回键值内容**；生产连接返回 `POLICY_BLOCKED` 是策略而非故障。
缺参数不报错，留 `{{arg}}` 占位符让模型自己追问——提示词与工具调用的根本差别：
工具缺参数必须失败（错调用有副作用），提示词缺参数只是不具体。

`completion/complete` 只补「提示词名 / 资源 URI」这两类可枚举值，不猜运行时 id。
2026-11-19 P1 起也补**工具参数**：ref 名以 `tool/` 或具名工具开头
（形如 `tool/infra_connections.list`，分隔符 `.` / `/` 均可，`ref.name` / `ref.uri` 都认）时——
只给到工具名 → 补该工具 action 清单；给了 `tool.action` 没给参数名 → 补该动作的参数名
（与 invoker 校验白名单**同一份常量**，绝不建议一个会被 `-32602` 拒掉的参数）；
给了参数名 → 枚举参数（`sortBy` / `sortOrder` / `matchMode` / `productTypes` / `resourceTypes` /
`structureStatuses`）补合法值，`infra_config_center` 的 `namespaceId` 类参数在配置中心可用
（且 key 有 `infra:config:view`）时回真实命名空间，未装配/无权限如实为空。
候选上限 20 条（截断时 `total` 报全量数、`hasMore` 如实置位）；空 ref / 未知 ref
返回空候选数组而非报错——补全是尽力而为语义。

## 6. 客户端接入（复制即用）

### 6.0a 本地单文件 EXE（免 Node，与 DBX 的 `dbx-mcp.exe` 同形态）

机器上没有 Node、也不方便装运行时时的正路：**一个可执行文件**，stdio 直连。

```bash
cd infrastructure-spring-boot-starter/mcp
npm install --no-save postject     # 仅构建期（Node SEA 官方注入工具），不进运行时依赖
npm run verify:exe                 # 构建 + 真起一次 stdio initialize 自证（失败即报错）
# → build/infra-mcp.exe（Windows；macOS/Linux 为 build/infra-mcp，CI 三平台各出一份）
```

客户端配置（**凭据不进二进制**，全部由 env 注入）：

```json
{
  "mcpServers": {
    "infrastructure": {
      "command": "C:\path\to\infra-mcp.exe",
      "env": { "INFRA_MCP_URL": "http://127.0.0.1:5602/mcp", "INFRA_MCP_TOKEN": "<token>" }
    }
  }
}
```

- **为什么不用 pkg / nexe**：pkg 已停维护（内置 Node 停在 18）；nexe 需联网下载预编译二进制，
  内网易失败。Node 官方 SEA 用「当前 node + postject 写 PE 段」，产物与运行时同版本。
- **两个已固化的坑**：`--experimental-sea-config` 产出的是 **blob**（不是可执行文件，
  正确流程 = blob → 拷贝 node 基底 → postject 注入）；SEA 里 `process.execPath` **就是 EXE 自己**，
  用 `spawn(process.execPath)` 会无限递归——构建期把桥转成 CJS 主文件并断言无 import/export 残留。
- **产物不入库**：85MB 二进制已在 `.gitignore`；由 CI `mcp-exe` 作业（windows/ubuntu/macos）
  构建并上传 artifact，本地预演脚本同段可跑。


```bash
# 1) 打印主流客户端配置片段
node mcp/infra-mcp-cli.mjs install

# 1b) 直接落盘（2026-11-21 波6 W-CLI）：--write 深度合并进既有 mcp.json——
#     upsert infrastructure 条目、保留其他服务器与顶层键、写回前先生成 .bak-<时间戳> 备份；
#     JSON 损坏一律拒写（原文件一字节不动）；未设置 INFRA_MCP_TOKEN（或 token 仍是
#     <YOUR_MCP_TOKEN> 占位符形态）同样拒写——绝不落盘一条永远 401 的死配置，改用 --print 手动粘贴。
#     JSON 形态均可自动写入（vscode 与 copilot-agent 同为 {servers:…} 可合并形状，
#     2026-11-21 修正此前对 vscode 的误拒）；codex（TOML）自 2026-11-21 波7 起同样可写——
#     段级合并语义：[mcp_servers.infrastructure] 段整段替换（旧段废弃键不残留）、
#     段外配置与注释一字不动；多行字符串等无法安全定位段头的形态一律拒写（原文件不动）。
#     拒写 9 家 = generic-http/cherry-studio/jetbrains（无独立配置文件）+
#     deepseek-runtime/goose/continue（YAML）+ crush（crushrc 是 Bash 语法）+
#     stdio-bridge/local-node（configPath 是可执行本体），拒写时附可粘贴片段。
#     2026-11-21 波8 名册 24→29：新增 continue/kilo-code/q-cli/crush/warp（Aider 官方
#     无 MCP 选项未进）；kilo-code/q-cli/warp 三家 JSON 可自动写入
node mcp/infra-mcp-cli.mjs install cursor --write

# 2) 验证连通性（initialize + tools/list）
INFRA_MCP_URL=http://127.0.0.1:5602/mcp INFRA_MCP_TOKEN=<token> node mcp/infra-mcp-cli.mjs probe

# 3) 试跑单个工具（2026-11-19 R22）：拼 JSON-RPC tools/call 并 pretty-print 响应
node mcp/infra-mcp-cli.mjs call http://127.0.0.1:5602/mcp infra_connections list \
  --arg keyword=order --arg pageSize=5 --token <token>

# 4) 一条命令端到端自检（2026-11-21 波10 R188；2026-11-22 波14 补数据面帧）：probe →
#    install zcode --write（HOME/cwd 重定向到临时目录，不碰真实客户端配置）→ 读回校验落盘形态 →
#    stdio 桥握手（initialize/tools/list）+ 数据面（tools/call infra_session，2026-11-22 起：
#    握手通但调用被服务端语义拒绝＝口径正常非链路断；桥合成 -32603/无响应＝链路断记 FAIL）→
#    自动清理；--keep 保留临时目录排障（默认跑完即删）；任何 FAIL 退出码 1
node mcp/verify-local-mcp.mjs --url http://127.0.0.1:5602/mcp --token <token>
```

> **端口口径（2026-11-20 纠偏）**：本节所有 `5602` 是 **stdio 桥 / CLI 的默认值**
> （两者的 `INFRA_MCP_URL` 默认 `http://127.0.0.1:5602/mcp`）。**demo-host 默认是 8080**
> （`application.yml` 未设 `server.port`）——要么 demo-host 启动时加 `--server.port=5602`，
> 要么给桥/CLI 设 `INFRA_MCP_URL=http://127.0.0.1:8080/mcp`，两边对上才有连接。

配置片段示例（Claude Desktop / Cursor 的 `mcpServers`）：

```json
{
  "mcpServers": {
    "infrastructure-console": {
      "command": "node",
      "args": ["<绝对路径>/mcp/infra-mcp-stdio.mjs"],
      "env": { "INFRA_MCP_URL": "http://127.0.0.1:5602/mcp", "INFRA_MCP_TOKEN": "<token>" }
    }
  }
}
```

### 6.0 npx 一键接入（npm 包形态，待发布后生效）

> **状态（2026-11-22）**：npm 包 `infrastructure-console-mcp` 已做**发布就绪**（`private` 已摘、
> `files` 白名单与冒烟回归齐备，见 `mcp/tests/packSmoke.test.mjs`），**当前尚未 `npm publish`、
> 候令发布**——本节 `npx` 用法在发布前不可用（会 404），发布动作见 `mcp/PUBLISH.md`。

发布后，客户端**免 clone 本仓**即可挂 stdio 桥——`npx -y` 会临时拉包并执行 `infra-mcp-stdio`
bin（桥本体与仓内 `mcp/infra-mcp-stdio.mjs` 同一份字节，协议行为一致）：

```json
{
  "mcpServers": {
    "infrastructure-console": {
      "command": "npx",
      "args": ["-y", "infrastructure-console-mcp", "infra-mcp-stdio"],
      "env": { "INFRA_MCP_URL": "http://127.0.0.1:5602/mcp", "INFRA_MCP_TOKEN": "<token>" }
    }
  }
}
```

与上文「绝对路径桥」两形态对照（何时用哪个）：

| 形态 | 配置 | 适合 | 代价 |
|---|---|---|---|
| **npx 桥** | `command:"npx"` + `args:["-y","infrastructure-console-mcp","infra-mcp-stdio"]` | 不想 clone 本仓的客户端用户、多机分发（配置可原样复制） | 首次启动要联网拉包（有全局 npx 缓存）；npx 会随 npm registry 解析版本，离线环境不可用 |
| **绝对路径桥** | `command:"node"` + `args:["<绝对路径>/mcp/infra-mcp-stdio.mjs"]` | 本仓开发者、离线/内网机器、要跟仓内未发布改动 | 每台机器路径不同（CLI `install` 会取本机真实路径代填）；升级要 `git pull` |

> 注意：zcode 配置**不展开模板变量、不解析 PATH 简名**（§6.1 判例）——npx 形态在 zcode 下
> 同样受此约束，`command:"npx"` 是否能被 zcode 直接种类解析，发布后以实测为准；不行则退
> 回绝对路径桥（`node <绝对路径>`）形态。CLI 侧 `node mcp/infra-mcp-cli.mjs install` 生成的
> 片段仍是绝对路径形态（本机已 clone 场景的正确缺省）。

### 6.1 zcode（ZCode CLI）——必须走 stdio 桥

> **判例（2026-11-20）**：ZCode 对 http transport 的响应做**严格校验**，本仓 JSON-RPC 响应
> 顶层带非标 `requestId` 键会被直接拒绝——http 直连表现为 Connection closed，排障困难。
> 服务端修复该键之前（修复后以实测为准），**zcode 的接入正路是 stdio 桥**，不要配 http 直连。

- 配置文件：`~/.zcode/cli/config.json`（Windows：`%USERPROFILE%\.zcode\cli\config.json`）。
- 服务器清单嵌在 **`mcp.servers`**，**不是顶层 `mcpServers`**——粘错层级不报错、只是不加载：

```json
{
  "mcp": {
    "servers": {
      "infrastructure": {
        "command": "C:\\Program Files\\nodejs\\node.exe",
        "args": ["<绝对路径>/mcp/infra-mcp-stdio.mjs"],
        "env": { "INFRA_MCP_URL": "http://127.0.0.1:5602/mcp", "INFRA_MCP_TOKEN": "<token>" }
      }
    }
  }
}
```

- **Windows 注意**：`command` 用 `node.exe` **绝对路径**（`where node` 可查，或直接抄
  CLI 生成片段）——ZCode 配置**不展开模板变量**、不解析 PATH 简名，写 `"command": "node"`
  可能静默起不来。
- 改完配置须**重开会话**才生效。
- 片段可由 `node mcp/infra-mcp-cli.mjs install --client zcode` 生成（`command` 自动取本机
  `process.execPath`，桥路径取脚本同目录的真实绝对路径）。

`call` 子命令说明（2026-11-19 R22）：`--arg k=v` 可重复给出，`true` / `false` 转真布尔
（写动作的 `confirm=true` 依赖它——服务端检查 `instanceof Boolean`）、纯整数转数值、
前导零串（如 `007`）保持字符串。JSON-RPC 错误（code/message）**如实透传**且退出码非零，
参数形态错误（缺位置参数、`--arg` 缺 `=`、重复键、未知选项）报用法而非静默忽略；
参数拼装逻辑在独立纯函数模块 `mcp/callArgs.mjs`（可被 `node --test` 直接单测）。

### 6.2 仅支持 SSE 的老客户端（HTTP+SSE 双端点老形态）→ 走 stdio 桥

部分老客户端只认 MCP **2024-11-05 时代的 HTTP+SSE 传输**（两个端点：`GET /sse` 挂长连接
收事件、`POST /messages?sessionId=…` 发请求），不支持 2025-03-26 起的单端点
streamable HTTP。本服务**只实现后者**（`POST /mcp` 一个端点、每请求完整 JSON-RPC
响应），这类客户端直连表现为「SSE 端点 404 / 连不上」——不是配置错误，是传输形态
不匹配。

**正路是 stdio 桥**（`mcp/infra-mcp-stdio.mjs`）：桥对客户端说 **stdio**（几乎所有
MCP 客户端都支持的最古老传输），对服务端说 **streamable HTTP**——老客户端只需要
支持 stdio 就能接入。两种形态（与 §6.0 对照）：

| 形态 | 配置 | 适合 |
|---|---|---|
| **npx 桥**（§6.0，npm 包发布后生效） | `command:"npx"` + `args:["-y","infrastructure-console-mcp","infra-mcp-stdio"]` | 不想 clone 本仓的客户端用户（首次启动需联网拉包） |
| **绝对路径桥** | `command:"node"` + `args:["<绝对路径>/mcp/infra-mcp-stdio.mjs"]` | 本仓开发者、离线/内网机器（每台机器路径不同，CLI `install` 会代填） |

> **为什么不在服务端开 SSE**（判例出处：`McpController` 类注释 P3 段，2026-11 设计
> 取舍）：本端点是无状态的 request/response——没有任何服务端推送
> （`resources/subscribe=false`，服务卡如实声明），开一条 SSE 通道只会让客户端以为
> 「有事件会来」而一直挂着等。刻意不做的边界与 zcode http 直连判例（§6.1）同族：
> 与其多承诺一个没有语义的传输形态，不如让 `transport` 如实报 `streamable-http`。
> 老客户端的接入缺口由 stdio 桥补（桥就是为「传输形态对不上」存在的），而不是
> 由服务端永久维护一条无人推流的 SSE 通道。

## 7. 安全姿态（默认 fail-closed）

- 默认只读；写/破坏性动作需 `allow-write: true` + 对应权限 + `confirm: true` + 审计（连接 `refresh`、配置发布 `publish-config` 已按此门禁接入）。
- **生产写永远不出 MCP**（§4.1）：不是「默认关闭」，是代码里的硬不变量，无配置可开。唯一例外：`infra_config_center.publish-config` 的生产拒由**服务层**承担（与 REST `/config-center/publish` 同一条链、`allow-publish-production` 控制）——该动作的生产策略语义与 REST 完全一致，不因走 MCP 面而更宽或更窄（见 §4.1 表末行）。`delete-config`（2026-11-21 波10 起）同款服务层例外，独立开关 `allow-delete-production` 控制。
- **secret-reveal / copy 默认完全不进 MCP 工具面**（最敏感能力）。
- key 比对定长比较；key 从密管/环境注入，勿明文入库。
- 多实例部署时 key 配置应一致（或改由 `McpKeyStore` SPI 统一管理，后续切片）。

## 8. 目标形态：对齐 esquerystudio 的「MCP 接入控制台」（设计契约）

> 为什么单列一节：本 starter 的 MCP 目前只有**服务端一个接入面 + yml 声明式 key**，
> 而参考实现（`es-rebuild-spring-boot-starter`）把 MCP 做成了**产品的一等公民**：
> 三接入面 + 面板实时签发 key + 配额 + 调用审计 + 客户端接入矩阵。
> 用户实报「MCP 功能设计、页面设计完全没对齐」，下面这一节就是对齐后的契约。
> 逐条出处见仓内调研 `.recon/mcp-alignment.md`（不入库，可复现）。

### 8.1 五工作台（页面信息架构，固定 5 个，不增不减）

| # | 标签 | 回答什么问题 | 关键区块 |
|---|---|---|---|
| 01 | 接入总览 | 「外部客户端能不能连上、连的是哪条路」 | 三接入面矩阵（**服务端 HTTP / stdio 桥 / 本地 Node CLI**）+ 连接体检四步 + 协议基线 + 30 秒验证命令 |
| 02 | 工具目录 | 「它们能调用什么」 | 工具清单（分组视图 / 细粒度视图，可展开到动作）+ 选中工具的动作策略与示例 JSON + **资源与提示词**（URI/所需权限、提示词名/参数数） |
| 03 | 客户端接入 | 「我该把什么粘到哪里」 | 三步指示 + 客户端矩阵（**全部真实客户端 + 1 个「MCP Server 不是客户端」边界块**：配置路径 / 片段类型；家数不写死，以 `infra-mcp list` 输出为准）+ 排障三段 |
| 04 | 密钥 | 「谁、能做什么、用到多少」 | KPI 行 + 近 7 天用量账本 + 签发/编辑表单（工具白名单 + 配额）+ 台账 + Inspector |
| 05 | 调用审计 | 「谁在什么时候调了什么、成没成」 | KPI 五格 + 工具条（搜索/key/状态/实时）+ 九列表格 + 行内展开排障包 |

> 与本仓实现的三处刻意差异（别再照抄参考实现的措辞）：
> ① 没有「页面内桥」这一面——console 不消费自己的工具面，写能力一律经服务端；
> ② 02 **没有试跑表单**：工具面只有 5 组、参数少，表单必须发真实请求才诚实，维护成本高于收益，
>    页面明确写「试跑请用 CLI / curl」；
> ③ 03 只列真实客户端，最后一条是边界说明块，不是客户端；家数不写死（以 `infra-mcp list`
>   为准，2026-11-20 纠偏：写死数字会随矩阵增长漂移成假信息）。


页头常驻一条**信号链**：`CLIENT → TRANSPORT → AUTH → SCOPE → AUDIT`，每段可点跳转到对应标签。
它存在的理由只有一个：把「**签发的范围 = 执行的边界**」变成一条看得见的链路。

### 8.2 密钥生命周期（后端契约）

| Method + Path | 语义 | 关键约束 |
|---|---|---|
| `GET /api/infrastructure/mcp/keys` | 当前身份可见的 key（redacted） | ADMIN 见全部，其余仅本人；**永不回显明文与哈希** |
| `POST /api/infrastructure/mcp/keys` | 签发 | 明文**只在响应里出现一次**；角色/配额不得超过签发人上限；活跃 key 有数量上限；`credentialScope`（可空 = full）控制该 key 在 MCP 连接面看到的凭据坐标，非法值 400 拒（合法值 full / endpoint-account / endpoint / meta，语义见 §4「凭据口径」条目） |
| `PUT /api/infrastructure/mcp/keys/{id}` | 原地改权限/配额/口径 | 保留 id、哈希与用量；已撤销/已过期一律 409；`credentialScope` 同款「null = 不改」 |
| `POST /api/infrastructure/mcp/keys/{id}/rotate` | 轮换 | 旧明文立即失效；保留权限、**口径**与用量 |
| `POST /api/infrastructure/mcp/keys/{id}/revoke` | 撤销 | `enabled=false`；记录 `revokedAt` 与管理审计 |
| `GET /api/infrastructure/mcp/keys/{id}/secret` | 取回明文（owner 或 ADMIN） | 明文只在签发/轮换响应里出现、丢了就得轮换的话，用户要改所有客户端；认证只认哈希，回显是另一条链，随时取回不削弱认证面 |
| `GET /api/infrastructure/mcp/keys/calls` | 调用审计（**读独立审计存储**） | 默认保留 30 天（最低 7 天），`limit` 夹 1..2000；非 ADMIN 指定他人 key → 403；筛选参数见 §5 分页/筛选一段 |
| `GET /api/infrastructure/mcp/keys/calls/export` | 导出 CSV（**服务端渲染**） | 复用 `infra:mcp:overview`（不另造「导出权限」）；`format=detail`（默认）或 `format=summary`；跟随全部筛选参数；响应头 `X-MCP-Export-Schema`（契约版本）/ `-Rows` / `-Scanned` / `-Filtered` / `-Truncated` |
| `POST /api/infrastructure/mcp/keys/scope-preview` | 口径试算（2026-11-21 签发沙盘） | 复用 `infra:mcp:key:issue`（能签 key 的人才能试算——试算结果是签发决策的一半，看台账的 OVERVIEW 不该顺带拿到）；body 为可选 `McpKeySpec`（缺省按表单当前值），对**全合成 fixture** 跑 `credentialScope` 口径——不读任何真实连接/配置数据，响应仍 no-store（与六个端点同一条缓存纪律） |

key 记录字段：`id / prefix / name / owner / role / keyHash / secretEncrypted /
allowedTools / permissions / credentialScope / requestsPerMinute / dailyQuota / monthlyQuota /
enabled / createdAt / expiresAt / lastUsedAt / revokedAt / requestCount /
errorCount / toolCounts / dailyCounts / auditLog / recentCalls / lastTool`。
`credentialScope`（2026-11-20）：凭据口径四档（full / endpoint-account / endpoint / meta，
null 与存量记录一律按 full 解释；JDBC 档落 `infra_mcp_key.credential_scope` 列，启动期
幂等补列）；redacted 视图永远回显归一后的 wire 名。

- 认证只认 `SHA-256(明文)`；落盘另存 `AES-256-GCM` 密文（`v1:` + base64(iv‖ct)），
  供 owner/ADMIN 随时取回——**认证与回显是两条独立的链**。
- 限流：固定 60 秒窗口 → UTC 日配额 → UTC 月配额，超限 429（带 `Retry-After`）。
- 计量口径：`tools/call` + `resources/read` 计费；资源/提示词**列表**不计。
- 多实例每实例独立计数——这是**显式部署边界**，不伪装成分布式配额。

#### 调用审计的三条汇总（服务端算，窗口内口径）

`GET /keys/calls` 与导出回包里带三条聚合，**全部由服务端计算**：

| 字段 | 回答的问题 | 排序 |
|---|---|---|
| `byKey` | 谁在打最多 | 调用量倒序 |
| `byTool` | **哪个工具慢** | 最大耗时倒序 |
| `byHour` | **几点开始慢** | UTC 整点升序 |

每项带 `count / failed / avgMs / maxMs`。三条共同的口径约束：

- `byKeyScope="window"`：统计的是**本次取回的行**，不是全量账本——面板必须照此标注；
- `byHour` **只输出出现过的小时，不补空档**：补出来的空桶会被读成「这些小时有数据且都是 0」，
  与「空 ≠ 没有」是同一类谎；
- 放服务端而不是前端：前端再算一遍就是第二套口径，一旦与截断不一致，
  「表格 3 条」与「汇总 47 次」会互相矛盾，而且不会报错。

导出侧的两个文件刻意分开：`format=detail` 是一行一条调用；`format=summary` 是
`group,name,count,failed,avgMs,maxMs` 单行表头 + `byKey` / `byTool` / `byHour` 三段（`byHour` 的 name 是 ISO-8601 UTC 整点，不是 epoch 数字）。
**汇总绝不塞进明细文件开头**——CSV 没有注释行，前言会被解析器当成数据，列全部错位且不报错。

#### 面板交互契约（console 的 MCP 面）

这些规则不是「实现细节」，而是**面板读数可信**的前提——每一条都对应一次实测事故。

| 规则 | 为什么（事故） |
|---|---|
| 「没有留档」与「筛选没命中」必须分开说 | 只说「命中 0 条」会被读成「这个工具从没被调用过」；接口给了 `scanned` 就必须用上 |
| 排序必须发生在分页**之前** | 只在当前 50 条里排，得到的是「这一页里最慢的」，而用户问的是「整个窗口里最慢的」 |
| 下钻要带走**正确的**作用域 | 按 key 下钻保留该 key 的 scope；按工具下钻必须**解掉** key scope——否则跳过去看到 0 条，会被当成「这个工具没调用过」 |
| 换工作台/下钻后把焦点交给新面板 | 焦点留在被卸载的按钮上，键盘用户按 Tab 会从文档开头重走，读屏用户不知道页面变了 |
| 筛选变化要有礼貌级播报 | KPI 数字视觉上会跳，读屏听不到；播报带上 `scanned` 才不会被听成「没有调用过」 |
| 汇总只统计「本次取回的行」，并写明 | 三条汇总（`byKey`/`byTool`/`byHour`）都是窗口内口径；不写清楚就是把截断说成全部 |
| 导出跟随当前筛选，文件名带条件 | 「导出的」与「看到的」必须是同一批；归档时「这是哪一批」不该靠记忆 |
| 体检里的「真实调用验证」恒为警告 | 面板刻意不持有明文 key，无法代替客户端发一次真实请求——报成通过就是给了「已验证」的错觉 |
| 会话失效的按钮只承诺它能做到的事 | 真机实测（无效 token）：提示说「请回门户重新进入」，按钮却写「重新加载」——重载不会把过期会话变回来；现在会话过期给「重新检测」（并说明它不恢复会话），网络异常才给「重新加载」 |

与之配套的机械守卫（都在 `console/tests/` 与 `console/scripts/`）：

- 窗口口径与截断诚实性、裸 `loadCalls()` 计数为 0、导出跟随筛选、`loadCalls` 作用域；
- **可达性**：四档（1440×606 / 1280×720 / 768×1024 / 390×844）× 六页（含 MCP 五个工作台
  + 两个交互态：跑完协议自检 / 签发表单打开）× **五项**，共 240 条断言
  （`npm run verify:reachability`，自带预览与 headless Chrome，已进 CI）；
- **跨处一致性**（`npm run probe:mcp-consistency -- --start-preview --fail-on-mismatch`，已进 CI）：
  同一个数在 rail 徽标、信号带、各工作台 KPI 与清单标题里必须说同一个值。
  这些数分别从 envelope / overview / 客户端清单 / 工具清单算出来——**同一份事实走了四条计算
  路径**，任何一条改口径都会露出来。它和另外两个探针（`probe:mcp-buttons` 管「按钮有没有反应」、
  `probe:mcp-perf` 管「快不快」）一样，属于**探针**而不是守卫：只答特定问题，不替代人看；
- **产物校验**：`npm run verify:deployed`（原始字节 UTF-8 + ASCII 指纹 + 中文探针
  + **chunk 名与本地构建比对**——宿主跑的是不是工作区这一版；标记检查对旧产物可能照样通过，
  只有内容哈希能分辨）；
- **一条命令跑完整条链**：`npm run verify:host:full -- --since <上次复验的提交>`
  —— 判断要不要重建 → 重建（vite build → starter install → 宿主 package）→ 起宿主 →
  轮询等就绪 → 五道校验 → **停宿主**。实测 1.2 分钟（手工约 4 分钟，且两次因漏步重来）。
  可选：`--skip-rebuild`（明知变了仍用旧 jar，结论只对旧产物成立）、`--keep-host`、
  `--host-dir`、`--port`、`--context`。
- **分步命令（要单独跑某一道时用）**：`npm run verify:host -- --base http://127.0.0.1:7788/quotehub`
  —— 串起「产物指纹 + 会话闸门」两道（前者不过就直接停，因为供出的不是这一版时后面没有意义）
  - 也能验**预览站**：`--base http://127.0.0.1:8899`——产物在根目录（不拼 `/infrastructure-console`），
    会话闸门自动跳过（预览站没有鉴权，那一道只对宿主有意义），结尾写「产物指纹 通过」而不是「均通过」。
    通过后它会打印本次验的提交号，下一次 `console:changed --since` 直接用它。
  - 省时判据：先跑 `npm run console:changed -- --since <上次复验的提交>`——它回答「这次要不要重建」：
    退出码 0 = 产物未变，可直接用**已有 jar** 启动复验；退出码 2 = 已变，才走 build → install → package。
    **别拿「chunk 名和上次一样」当判据**：2026-11-19 实测，只改了一个页面（ConfigContentDrawer），
    另一个页面（McpAccessPage）源码一字未动、字节数也相同，它的 chunk 名却从 `CyMj08IP` 变成了
    `B0dd78aD`——Vite 的哈希会卷进模块图与其它 chunk 的 id。是不是同一版，看 `verify:deployed`
    拿**宿主供出的 chunk** 与**本地当前构建**比对那一条。
    这条实测过一次（2026-11-19）：先判断「产物不会变」，启动后宿主供出的 chunk 与本地构建一致。
    **但注意它只证明了「比对能工作」，没证明「chunk 名会保持」**——同一天晚些时候，
    源码一字未动、字节数相同，chunk 名却变了（见上一条）。单次观察只能当「曾经成立」。
- **宿主会话闸门**：`npm run verify:host-session-gate`（需宿主已启动；用**无效 token** 验证
  错误路径诚实——闸门渲染、确实在打宿主接口、会话过期按钮是「重新检测」而不是「重新加载」）；
- **api 参数映射**：类型里有的可选字段必须在函数体里被读到（`byKey` / `minMs` / `limit` 都栽过）；
- **耦合数值**：`calc(100% - N)` 必须与同规则里的 margin/padding-left 同值或同走变量；
- 守卫的**元守卫**：白名单片段不得为空、匹配逻辑必须显式拒绝空片段；
- 死样式、样式预算、重复选择器、文档漂移。

#### 响应式：三档断点各做什么（写「行为」，不写「条数」）

几何是否成立不靠人眼：`npm run verify:reachability` 用**四档视口**（1440×606 / 1280×720 /
768×1024 / 390×844）× 十个路由（六个页面，MCP 面拆到五个工作台）× 五项断言逐档检查，
任一处「内容比容器宽且没人负责滚」即红。下面的表说明**每一档发生什么**，不重复条数。

窄档的**实拍证据可随时重新生成**：`npm run capture:mcp-viewport`（默认 390×844；
`-- --width 768 --height 1024` 换档。五个工作台各一张
实拍 + `digest.txt` 摘要，产物落在 `.design-review/mcp-390/`，不入库）。截图不能入库，
所以固化的不是图，而是「怎么看」。

| 断点 | MCP 面发生什么 | 为什么 |
|---|---|---|
| ≤1024 | 工作台从「rail + 内容」两列改为上下两段；rail 由竖排变横排并可换行；左右分栏（清单/详情、台账/检查器）塌成单列 | 1024 以下两列会把主表压到放不下 9 列，且检查器会遮住台账 |
| ≤900 | 审计行改紧凑形态：只显示「时间 / KEY / 方法 / 状态 / 耗时」五列并带列名，其余四列（来源 / IP / UA / requestId）进排障包；rail 标签换成正式短名（接入 / 工具 / 客户端 / 密钥 / 审计） | 768 实测：9 列全显示要横拖 335px（635/970）——**平板是最难受的一档**，而紧凑形态原本只在 ≤760 生效，差 8px 就错过 |
| ≤760 | 所有表格隐藏表头，单元格用 `data-label` 带出列名；密钥卡片的 chip 与配额值允许折行；权限串折行显示全文；信号链保持横向自滚 | 表头一藏，值就成了裸数据；chip 里一枚 `infra:resource-locator:view` 能把卡片撑出 82px |

> 允许清单（`KNOWN_SCROLLERS`）只保留「横滚本身就是该控件语义」的少数几条：审计表在 1280 档
> 需 +45px（9 列的常规表头）、信号链在 390 档 +412px（它本来就是一条链）、资源目录表列多。
> 代码块三条按「等宽文本折行会破坏可复制性」保留。**条目必须靠「删掉试一次」复核**——
> 「密钥卡片列表」曾被误写成「列多的台账」，替 82px 的真缺陷挡了枪（见 `CONTRIBUTING.md` §7 第七条纪律）。

#### 体检契约（运维脚本按这份读）

控制台「运行体检」把「这套配置现在能不能用」判成可断言的结论。它有四个出口，
**全部由同一份报告生成**（`console/src/pages/mcpDoctor.ts`），不会各说一套：

| 出口 | 消费者 | 内容 |
|---|---|---|
| 面板列表 | 人（现场） | 逐条「结论 + 事实 + 下一步」 |
| 复制报告 | 人（转述） | Markdown 文本 |
| 复制 JSON | 程序（巡检 / CI） | 结论 + **现场快照** |
| probe 命令 | 人 / CLI | 真实验证入口（面板不持有明文，只能由外部执行） |

**JSON 形状**（脚本按 `checks[].key` 断言，不要匹配中文标签——标签会改，key 不会。
`snapshot` 里的计数——`toolGroups: 5, actions: 13` 等——是 2026-11-18 的历史值，**形状示例**：
工具/动作数随能力面增长（2026-11-22 已 7 组 40+ 动作），脚本不得按示例数字断言，以实际读数为准）：

```json
{
  "schemaVersion": 1,
  "verdict": "ok | warn | fail",
  "summary": "体检通过（N 项需人工确认）",
  "checkedAt": "2026-11-18T13:16:14.188Z",
  "snapshot": {
    "endpoint": "/infra-mcp", "transport": "streamable-http",
    "protocolVersion": "2024-11-05", "serverName": "…", "serverVersion": "…",
    "toolGroups": 5, "actions": 13, "resources": 3, "prompts": 3,
    "keys": 3, "usableKeys": 2,
    "productionWrite": "BLOCKED_BY_POLICY", "auditRetentionDays": 30
  },
  "checks": [
    { "key": "enabled", "label": "端点已启用", "level": "ok", "detail": "已启用，路径 /infra-mcp" },
    { "key": "liveCall", "label": "真实调用验证", "level": "warn", "detail": "…", "action": "…" }
  ]
}
```

**版本规则**：`schemaVersion` 是这份 JSON 的契约版本。加字段（向后兼容）不动版本；
改字段含义或删字段**必须 +1**，并在本节记一句「第 N 版改了什么」。
脚本读到不认识的版本应当**告警而不是静默忽略**——静默忽略会把语义变化当成数据缺失。

**检查项 key（稳定契约）**：

| key | 回答什么 | 不合格意味着 |
|---|---|---|
| `enabled` | 端点开没开 | 全部 MCP 接口 404 |
| `tools` | 工具面是否非空 | 客户端连上也调不到任何能力 |
| `credentials` | 有没有一把可用 key（启用 + 未撤销 + 未过期） | 任何请求都会 401 |
| `productionWrite` | 生产写禁令口径是否仍是 `BLOCKED_BY_POLICY` | 代码层硬约束被改，属事故 |
| `issuePermission` | 调用者有没有 `infra:mcp:key:issue` | 能看不能发；权限未知时只记 warn，不冤枉人 |
| `audit` | 留档保留期与是否落库 | 保留 < 7 天或仅内存档 → 事故复盘窗口不够 |
| `liveCall` | 有没有做过**真实调用**验证 | **恒为 warn**：面板刻意不持有明文 key，无法代替客户端发请求 |

级别语义：`fail` 表示端点对外不可用或口径异常；`warn` 表示需要人确认但不阻塞；
`ok` 表示有证据支持。`action` 字段只在 `warn`/`fail` 时出现——缺省时**省略该字段**，
不写空串（空串会让脚本误判「有建议」）。

**为什么 `liveCall` 恒为 warn**：把它报成 `ok` 就是伪造证据。面板能证明的是「配置自洽」，
不能证明「端点真能应答」——后者只能由 `mcp/infra-mcp-cli.mjs probe` 或在真实客户端里发一次请求来证明。

### 8.3 与参考实现的差异（本仓必须保留的）

| 差异 | 原因 |
|---|---|
| **生产写禁令不变**（§4.1） | 参考实现用「连接级 read/write + 角色门」表达边界；本仓多一条**代码里的硬不变量**：生产写永不出 MCP。签发面板要如实展示这条，不能因为「可写」就暗示生产可写 |
| key 存宿主数据库（JDBC），不存 ES 索引 | 本仓是连接/资源目录控制台，ES 不是它的控制点 |
| 工具面 7 个工具 / 43+ 个动作（2026-11-22 实数下限；动作数随能力面增长，以 `tools/list` 为准、不写死——同 §8.1 ③「家数不写死」纪律），不是 130 个 | 能力面跟着本 starter 的三个中心走（+ 会话/统一搜索/ADMIN 审计查询），不继承 ES 的工具宇宙 |
| 无「浏览器直连 ES」演示分支 | 本仓 console 的写能力一律经服务端，页面内不存在裸凭据 |

### 8.4 分期（每一期都要能独立验收）

| 期 | 内容 | 验收 |
|---|---|---|
| P1 | `McpKeyStore` SPI + 记录模型 + 诊断/存储实现；`/keys` 六个端点；认证从「yml key 列表」迁到 store（yml 保留为 bootstrap key） | 后端测试：签发→调用→轮换→撤销全链路；明文只出现一次；哈希不落响应 |
| P2 | 配额/限流 + 调用审计存储（保留期、prune）+ `[mcp-call]` / `[mcp-denied]` 日志 + `X-Request-Id` | 429 三档、审计一条调用一条、失败不影响执行 |
| P3 | 协议面补齐：`GET /mcp` 服务卡、`server/discover`、版本矩阵、`resources/*`、`prompts/*`、`?surface=compact` | 与参考实现同形的发现文档；精简面只影响 discovery |
| P4 | 页面五工作台（新扁平语言 F1–F8）+ 客户端接入矩阵 + 一次性明文弹窗三铁律 | `npm test` + 六页渲染 + 截图；quotehub 实机验收 |
| P5 | 文档与 CLI：`mcp/infra-mcp-cli.mjs` 补 `list / detect --json / probe / install / config` | `probe` 打印协议/工具数/key 角色；`installed` 可为 `null` 的诚实语义 |

### 8.7 P5 CLI 落地说明（2026-11-18）

`mcp/infra-mcp-cli.mjs` 现在与页面客户端矩阵共用一套接入命令面：

```bash
# 列出客户端 id、配置路径与片段类型
node mcp/infra-mcp-cli.mjs list --json

# 检查本机命令/官方配置路径；installed 无法可靠判断时返回 null；
# 2026-11-21 波6 起 detect 同时逐家探测名册声明的 CLI 命令（claude/code/qoder…），
# JSON 模式每行带 cliFound；未安装不算错误（✗ 如实呈现）
node mcp/infra-mcp-cli.mjs detect --json

# 真实跑服务卡 + initialize + tools/list；HTTP/JSON-RPC 失败返回非零
node mcp/infra-mcp-cli.mjs probe --url http://127.0.0.1:7788/quotehub/infra-mcp --token "$INFRA_MCP_TOKEN" --json

# 试跑单个工具（tools/call，2026-11-19 R22）：JSON-RPC 错误（code/message）如实透传且退出码非零；
# --arg k=v 可重复，true/false 转真布尔（写动作 confirm 依赖）、纯整数转数值、前导零串保持字符串。
# 注意 --surface 是 install/config 的选项，call 独立解析、不收该选项（报未知选项）
node mcp/infra-mcp-cli.mjs call http://127.0.0.1:7788/quotehub/infra-mcp infra_session session --token "$INFRA_MCP_TOKEN"

# 输出指定客户端配置；compact 只给 endpoint 加 surface=compact，不改权限
node mcp/infra-mcp-cli.mjs install --client cursor --url http://127.0.0.1:7788/quotehub/infra-mcp --surface compact
node mcp/infra-mcp-cli.mjs config --client codex --url http://127.0.0.1:7788/quotehub/infra-mcp --token "$INFRA_MCP_TOKEN"
```

- `--url` / `--token` 优先于 `INFRA_MCP_URL` / `INFRA_MCP_TOKEN`。
- `probe` 输出 `protocolVersion`、`serverInfo`、`toolCount`、脱敏 `keyPrefix` 与 `surface`；完整 token 永不进入默认输出。
- `detect` 不猜配置内容：配置存在但无法可靠判断是否已安装时，`installed` 保持 `null`，而不是伪造 `true/false`。
- `install` 与 `config` 都支持 `--client`、`--url`、`--token`、`--surface compact|full`；`config` 是脚本语义更明确的别名。
- **客户端清单只有一份事实**：`mcp/infra-mcp-cli.mjs` 的 `--client` 与页面客户端矩阵必须逐字一致
  （守卫：`console/tests/mcpAccessPageContract.test.ts`）。实测曾漂移——页面有 `claude-code`、CLI 只有
  `claude-desktop`，用户照页面复制会直接拿到「未知客户端」。
- `claude-code` 与 `claude-desktop` 是**两个产品**：前者给 `claude mcp add --transport http …` 接入命令，
  后者写 `claude_desktop_config.json` 的 `mcpServers`。把 probe 诊断命令当接入片段给出去是误导。

### 8.5 P1 落地说明（2026-11-17）

P1 的后端部分已实现，落在 `io.github.dengmeiluan.infra.mcp.key` 包（配置项与端点表见 starter
README「MCP 外部接入」与「HTTP：MCP 密钥」两节）。与实际实现的差异，逐条写清原因：

| 项 | 落地形态 | 为什么 |
|---|---|---|
| 认证顺序 | 先 `McpKeyStore`（SHA-256 命中）→ 未命中回落 yml `keys`；principal 标 `source=store\|config` | store 在后会让 yml 的一把 bootstrap key 绕过全部配额；撤销也必须真的生效 |
| 配额 | 60s 窗口 → UTC 日 → UTC 月，**三档都判过才记账**；`tools/call` 计费，`tools/list` 不计 | 先记账再判日/月会让被拒的请求白吃窗口额度（自锁限流器） |
| 角色档 | 只有 VIEWER / OPERATOR / ADMIN 三档，由权限串推导（`manage-all`→ADMIN、`issue`→OPERATOR） | `InfrastructureSecurityContext` 只承诺权限串，没有角色字段；凭空加一个角色 SPI 会把「只差一个接口」的宿主挡在门外。参考实现的 rank3 是 ES 工作台角色，已砍 |
| 存储 | 内存（默认）/ 宿主主 DataSource 的 `infra_mcp_key` 表，启动期 `CREATE TABLE IF NOT EXISTS` | 这张表在**宿主主库**上，starter 自己的 Flyway locations 跑不到它；分布式 starter 也无法预知宿主迁移目录 |
| 审计 | ~~P1 的「调用审计」= key 记录上的 `recentCalls`，标 `source=key-recent-calls`~~ **已被 P2 取代**（见 §5 与 §8.6） | P1 当时刻意不假装已有独立审计表；预览不是账本，标成同一件事会让面板在 key 轮换后凭空丢历史 |
| 生产写禁令 | **一行未改**（`McpProductionGuard` 与 `McpProductionWriteBanTest` 原样） | 签发面板只改变「谁拿得到 key」，不改变「写能不能出生产」 |

### 8.6 P2 / P3 落地说明（2026-11-17）

P2（审计与可观测性）与 P3（协议面补齐）已实现，行为见 §3 / §5 / §5.1。
与参考实现的差异，逐条写清原因：

| 项 | 落地形态 | 为什么 |
|---|---|---|
| 审计存储 | `McpCallAuditStore` SPI：内存环形 5000 条 / 宿主主库 `infra_mcp_call` | 与 `McpKeyStore` 同一「显式选档 + 启动日志可见」口径；表在宿主主库上，starter 的 Flyway 跑不到它，只能启动幂等建表 |
| 审计粒度 | **每条 JSON-RPC 调用一条**（含 `initialize`/列表类），`billable` 单独一位 | §C.5 要求「每次 JSON-RPC 调用都写一条」；计费位落库而不是让面板按 method 硬编码推断 |
| `source` 取值 | `persistent`（落库）/ `memory`（进程内），另带 `durable` / `store` | 参考实现只有 persistent 一档；本仓内存兜底确实不持久，标成 persistent 是撒谎 |
| prune 时机 | 每次写的最后顺带判定，**每小时最多一次**，无后台线程 | starter 里藏调度器会跟宿主调度器抢配置、多实例时重复 DELETE；「有请求才维护」在无流量时也无成本 |
| 版本回落 | 未知版本回落**实现基线** `2024-11-05` | 参考实现回落最新版；本仓没有 tasks/elicitation/sampling，报新版本等于承诺不存在的特性 |
| `resources.subscribe` | **false** | 本端点无服务端推送；声明 true 会让客户端开一条永远不来的订阅 |
| `server/discover` | 与 `GET /mcp` **同一份构造逻辑** | 不同形会让「老客户端看到的工具面 ≠ 新客户端」只在特定客户端复现 |
| `Accept: text/event-stream` | 仍返回 JSON | 无状态端点没有事件可推；切 SSE 会让客户端挂着等（参考实现有 http+sse 兼容面，本仓未做） |
| 提示词 | 3 条，全部含「生产写被硬禁」措辞 | 模型先读提示词再决定调用；让它一开始就知道边界，比撞 403 再解释便宜 |
| `resources/read` 计费 | 与 `tools/call` 同为计费口径 | 参考实现 §C.4 明确：`tools/call` + `resources/read` 计费，列表不计 |
| 管理端 overview 暴露资源/提示词 | `GET /api/infrastructure/mcp/overview` 的 `resources` / `resourceTemplates` / `prompts` 与 `GET /mcp` 服务卡同形，`summary` 的计数与列表同源 | 面板的「资源/提示词」读数与 02 工具目录都读这里。曾经 P3 已交付但 overview 没暴露，页面只好显示「—」并写着「P3 补齐后自动有值」——**已交付的能力在运维眼里等于不存在**；这条不是风格问题，是可见性缺陷 |

### 8.8 console 消费的 REST 端点表（写路径与分析面，2026-11-21 补齐）

> 为什么在 MCP 文档里写 REST：这些端点是 MCP 接入控制台（§8.1 五工作台）与服务配置中心
> 页面的**数据面**，与 §8.2 的 keys 表同族；曾因只写 MCP 面导致 scope-preview 撞上
> `mcpDocsDrift` 守卫（实现先行、文档欠账）。表格式沿 §8.2。

| Method + Path | 语义 | 关键约束 |
|---|---|---|
| `POST /api/infrastructure/config-center/publish` | 发布一份配置（2026-11-21 写路径） | **双权**：`infra:config:view` AND `infra:config:write`（写的人必须先能看——取不到原文与 ETag 就构造不出合法 `baseMd5`）；**乐观锁**：`baseMd5` 取自 `GET /config-center/config` 响应头 `ETag`（对响应体内容算 MD5），远端已被他人修改 → `PUBLISH_CONFLICT` 409（语义是「刷新后重试」；生产读侧打码开着时**恒冲突**——没看到全文就不该能覆盖写，fail-closed 是设计）；**生产默认拒发**：生产命名空间 → `PRODUCTION_PUBLISH_FORBIDDEN` 403（`infrastructure.config-center.allow-publish-production` 显式打开才放行）；数据面侧再带 `casMd5` 第二段锁；`content` 绝不进任何日志/审计串（坐标走摘要） |
| `POST /api/infrastructure/config-center/delete` | 删除一份配置（2026-11-21 波10 写路径，与 /publish 对称） | **双权**同 publish；**乐观锁**：`expectedMd5` 可空（空=无锁删除，MCP 面刻意必传），非空且与远端不符（引号形态归一比对）→ `DELETE_CONFLICT` 409；public 无条件拒删 `PUBLIC_WRITE_FORBIDDEN` 403（红线一体：删除就是写入）；**生产默认拒删**：`PRODUCTION_DELETE_FORBIDDEN` 403（独立开关 `infrastructure.config-center.allow-delete-production`，刻意不复用发布开关）；Nacos v1 DELETE 无 casMd5——服务层「重读→比对→删→删后回读 404」闭合，TOCTOU 并发窗口 javadoc 诚实标注（fail-closed 不假成功）；回执 `deletedMd5`（被删内容摘要，恢复取码用）；审计落档 opType=DELETE 可区分发布流水 |
| `GET /api/infrastructure/resource-locator/instance-type-matrix` | 实例×资源类型交叉计数（热力矩阵，2026-11-21 波7） | `infra:resource-locator:view`；返回 `cells`（稀疏三元组 `{instanceId,instanceName,resourceType,count}`，count=该实例该类型的活跃物理目录行数）+ `instanceCount`/`typeCount`（与 cells 同源去重）+ `generatedAtEpochMs`；行级授权经源注册表预解析 source_key 数组下推（V7 半连接，与检索同纪律）；旧后端缺席时前端按 404 诚实降级 |
| `GET /api/infrastructure/resource-locator/adoption-audit` | 跨源收养审计（2026-11-21 波7） | `infra:resource-locator:view`；`adoptedGroups`（同 logical_identity 多 source_key 的组，按 sourceCount 降序，**上限 200、超出 `truncated=true` 不得装全量**；`displayName` 逻辑组表有则带、无则 null）+ `orphanSuspects`（扫描态异常且仍有活跃资源：FAILED / 连续失败≥3 / 24h 无尝试，判据写死在 mapper）+ `truncated` + `generatedAtEpochMs`；授权下推同上 |

## 2 秒软预算、异步续传与取消（2026-11-24 契约）

外部 AI 客户端把「长时间无响应」当作服务消失，会重试并放大数据面压力。MCP 面统一执行：

- **2s 软预算**：`tools/call` 与 `resources/read` 的数据面执行移入受管 daemon 线程。
  2s 内完成 → 正常返回；超过 → **`ASYNC_ACCEPTED` + `taskId`**（不阻塞客户端），后台继续。取消命中后 **`tasks/get` 回 `result.status=CANCELLED` 的成功回执**（2026-11-25 修正：此前回 `-32800` 错误，轮询方会当失败并重试设置）。回执为 `-32004`，`error.data.taskId` 是机读字段（`resumeMethod=tasks/get`、`hardCeilingMs=180000`）。
- **续传**：`tasks/get {taskId}` 轮询 `RUNNING / SUCCEEDED / FAILED / CANCELLED`（**终态一律 `result.status`**：
  `FAILED` 回 `errorCode` + `reasonCode` + `retryAfterMs`，不回 JSON-RPC error、不含 SQL 原文）；结果保留
  **600s** 供取回；装配共享 `InfrastructureCache` 时支持「任务在 A、查询打到 B」的跨实例续传。
- **3 分钟硬上限（180000ms）**：到点强制 `cancel(true)` 中断阻塞 IO，任务落 `CANCELLED`——
  避免长期占用生产中间件连接。
- **客户端取消**：任意时刻发 `notifications/cancelled {requestId: <原 JSON-RPC id>, reason}`，
  服务端立即中断工作线程并把任务标 `CANCELLED`。命中/未命中如实记录（`hit=false` 不谎报）。
  **2.0.129 修复**：此前在飞表用传输层 UUID 登记，客户端按协议发取消**永远 miss**；现已按
  JSON-RPC id 登记（`tools/call` 与 `resources/read` 同判例）。
- **写工具不自动重试**：publish/delete/rollback 超时或转异步后，先 `tasks/get` 拿结果，
  再按错误码重新取 `md5` 决定是否重发，避免重复写。

## 9. 发布后闭环验收（生产只读 key）

控制台（MCP 接入 → 密钥）签发一把**只读 key**（`allow-write=false`，权限 `infra:*:view`），
即可对已发布环境跑与本地一致的两条门禁：

```bash
cd infrastructure-spring-boot-starter/console
# 能力闭环：服务卡/工具册/connections.list/资源检索/配置读取 2s 作答/DBX 载荷/资源定位与分类计数/-32602/写动作被拒
node scripts/verify-host-mcp-closure.mjs \
  --base https://quotehub.innodealing.com/quotehub/infra-mcp --token <只读key>
# 取消契约：服务卡声明 notifications/cancelled + 180000ms + tasks/get；未知 taskId -32602；空取消 202
node scripts/verify-host-mcp-cancel.mjs \
  --base https://quotehub.innodealing.com/quotehub/infra-mcp --token <只读key>
```

两条脚本自身的慢探针依赖「不可达数据面 / 未启用来」，宿主侧如实 SKIP 环境边界项，不当失败。
生产写面永远不由这两条脚本触发（`allow-write=false` 的负控就在闭环脚本里）。

测试数据面能力（表结构/索引/预估行数、消费组在线与滞后、qa↔uat 配置差异）可再加一条——
它强制只挑 `environments ⊆ dev/qa/uat` 的资源，数据面不可达/无测试样本时如实 SKIP：

```bash
node scripts/verify-host-testdata.mjs   --base https://quotehub.innodealing.com/quotehub/infra-mcp --token <只读key>
```

**全动作巡检（2026-11-27，46 个 action 逐个真实调用）**——读动作允许可行动域错误、
写动作必须 `allow-write=false` 拒绝、同步调用 ≤2000ms（`-32004` 异步会强制用
`tasks/get` 轮询到终态才记 PASS）。一次巡检约 45 次调用，**请用 OPERATOR 档 key
（120/min）**；VIEWER 档 30/min 会被限流（-32029）导致结果不可读：

```bash
HOST_MCP_TOKEN=<operator-key> node scripts/verify-host-mcp-actions.mjs   --base https://quotehub.innodealing.com/quotehub/infra-mcp
```

## 10. 用户问题 → 动作速查（AI 排障口径，2026-11-25）

外部 agent 拿到工具册后最容易走错的两步：把「在哪个实例」答成配置中心实例（`locations[].providerType=NACOS`
只是「连接定义登记在配置中心」，不是承载实例——先调 `hosting` 看 verdict/connections）、把
「消费者有多少」当成没有对应工具。下表每行都是**一次调用即可回答**，不需要 agent 自己拼多路。

| 用户原话（典型） | 动作 | 返回里直接读 |
|---|---|---|
| 这个表/这个 topic 在哪个实例？实例链接发我 | `infra_resources.get`（`resourceKey`） | `locations[]`（instanceId/instanceName/namespaceId/group/dataId/connectionId/环境）+ `structureVariants[]`；要人可点的控制台链接再调 `infra_resources.console-link`（`pageType` 按资源类型） |
| 这个表预估数据量多少？ | `infra_resources.table-metadata`（`resourceKey`+`structureVariantId`） | `estimatedRows`（null=统计不可得，**不是 0**）+ `estimatedRowsSource` + `statisticsUpdatedAt` |
| 表结构是什么？索引都有哪些？ | 同上 | `columns[]`（名/类型/可空/默认/注释）+ `indexes[]`（名/唯一性/列序）+ `ddl`/`ddlSections` |
| 这个 topic 有几个分区？副本几个？ | `infra_resources.detail-panels`（TOPIC）**或** `get` 的 `locations[].safeAttributes` | 面板 `overview`/`partitions` 段（`partitionCount`/`replicaCount`/ISR/双端位点）；`safeAttributes` 是目录侧快照，面板是实时面——两者不一致时以面板为准并说明 |
| 这个 topic 的消费者有多少？都正常吗？ | `infra_resources.detail-panels`（TOPIC） | `sections[groups]`（列：消费组/状态/成员/堆积/本 Topic 提交分区）；`note` 会注明「消费组超过 N 个只核对前 N 个」——别把它答成「只有这么多」 |
| 这个消费组在线吗？滞后多少？ | `infra_resources.consumer-group-detail`（`resourceKey`=消费组） | `state`（Stable/Empty/Dead…）、`memberCount`、`lagTotal`、`lagMax`、`members`、`committedPartitions`；也可用 `detail-panels`（CONSUMER_GROUP）拿分区级表 |
| 这个表/topic 在生产与测试各是什么样？ | `infra_resources.table-metadata` / `detail-panels` **各带 `environment` 各调一次** | 不带 environment 会在族内按环境名 fail-over——拿到的是某一个环境的结果，不能当「两边一样」；逐环境各调一次再对比（配合「对比口径」说明差异） |
| 这个应用依赖了哪些配置和 DB/Redis/MQ？ | `infra_topology.app-dependencies`（`appName`） | 一跳查 PG 依赖图，返回 `configs[]`、`connections[]` 与 `summary` |
| 这个配置被哪些资源引用？ | `infra_configs.referencing-resources`（`dataId` 必填，`namespaceId`/`group` 可收窄） | 回 `accessible/truncated/resources[]`——「读不了」与「没有引用」分列，别折成 0 条 |
| 这个 redis-key 在生产是否存在？ | `infra_connections.redis-key-probe`（`connectionId`+`key`） | `outcome`（FOUND/NOT_FOUND/AUTH_FAILED/PERMISSION_LIMITED/UNREACHABLE/POLICY_BLOCKED/CONNECTION_NOT_FOUND）+ `type` + `ttlSeconds`；**只探存在性与类型，不读值**，故生产只读 key 同样可用；`POLICY_BLOCKED` 是策略拒绝（环境空白/未知 fail-closed），与 `NOT_FOUND` 是两件事 |
| 这个索引的 mapping / 分析器配置是什么？ | `infra_resources.index-mapping`（`resourceKey`=INDEX） | `definitionText`（映射原文；超长 `truncated=true`）+ `get.locations[]` 定位所属实例；索引属哪张表的逻辑身份看 `get` 的 `logicalResourceName` |
| 这份配置改过哪些版本？能不能回到上一版？ | `infra_configs.list-history`（坐标）→ `get-history`（`nid` 取原文） | `available:false + HISTORY_NOT_AVAILABLE`＝**数据面不支持历史**（Nacos v1 常见），不是「没有历史」；回滚是写动作 `infra_config_write.rollback-config`（allow-write + `infra:config:write` + `confirm` + `expectedMd5`，生产硬禁） |
| 这条连接现在可达吗？ | `infra_connections.verify`（`connectionId`，生产 fail-closed） | `connectivityStatus`（AVAILABLE/UNREACHABLE/UNSUPPORTED…）+ `reachable`（true/false）+ `reasonCode`/`latencyMs`/`verifiedAt`；**只读探针**（连接+读元数据，不写中间件）；生产环境会被拒绝——生产可达性只能用目录健康（`healthState`）作参考，且它不是可达性 |
| 哪些连接没生成资源？每条连接生成了多少资源（全量清册）？ | `infra_connections.census`（可选 environments/productTypes/keyword/healthState/maxConnections） | `summary`（totalConnections/scanned/truncated/withResources/zeroResources/unknownResources/resourceRows/reachable/unreachable/neverVerified/byEnvironment/byProductType）+ `rows[]`（connectionId/name/productType/environment/namespace/healthState/connectivityStatus/lastVerifiedAt/reachable/resourceCount/resourceStatus）+ `zeroResourceConnectionIds`/`unknownResourceConnectionIds`；一次调用取代逐条 related；`UNKNOWN`（resourceCount=null）≠ 0 个资源 |
| 这条连接到底生成了哪些资源？由哪份配置定义？ | `infra_connections.related`（`connectionId`） | `resources[]`（resourceKey/logicalResourceName/displayName/productType/environments/locationCount）+ `configs[]`（namespaceId/group/dataId/configFormat/environment）；`resourceCount=-1`/`resourceAccessible=false` = 看不见资源目录（≠ 0 个资源），`relationAvailable=false` = 反查未装配 |
| 这条连接属于哪个实例？这个实例下还有哪些其他配置？ | `infra_connections.instances`（`keyword` / `productTypes` / `environments`，分页） | `instances[]`（每个实例带 `instanceName`/`endpointSummary`/`environments[]`/`connectionCount`/`healthyCount`/`records[]`——records 是该实例下全部配置条目：dataId/namespace/group/环境/健康）；`total`=实例组数、`totalConnections`=配置条目数，两个粒度都要说清；`unassigned=true` 是**来源未标 instanceId** 的单行组（带「未标注实例」后缀），不是真实实例名 |
| 这个 nacos 配置在生产/测试各是什么？键值哪不对齐？ | `infra_configs.diff`（`leftNamespaceId`+`leftDataId`+`rightNamespaceId`，或传 `leftEnvironment`/`rightEnvironment` 自动解析） | `paired`（**false 表示没配上对，不能当成「两边一样」**）、`identical`、`addedLines`/`removedLines`/`changedLines`、`truncated`；要原文用 `get-config`（超阈值 `truncated=true`，生产内容按口径脱敏 `masked=true`）。**生产 vs 测试**：key 显式圈 `prod` 且持 `infra:connection:export-production`，生产侧密钥/账号/URL 值 `******`、键名保留 |
| 整个命名空间的配置差在哪？ | `infra_configs.diff-group`（`leftGroup`+`rightGroup`）或 `infra_configs.namespace-drift` | 三组清单 `both`/`leftOnly`/`rightOnly`+ 真值计数；`namespace-drift` 走 PG 覆盖索引零 TOAST 毫秒对比 |
| 哪些配置引用了这个实例/库？ | `infra_configs.referencing-resources`（`dataId`）或 `infra_topology.connection-impact`（`connectionId`） | 引用列表；PG 依赖图毫秒级反查定义配置、业务引用配置与受影响应用 |
| 改了配置哪些实例还没收到？ | `infra_configs.list-listeners` | `ip`/`appName`/`agent`/`md5`/`status`；**客户端 md5≠服务端 md5 = 还没收到最新配置**；数据面不支持时 `{available:false, code:"LISTENER_NOT_AVAILABLE"}` |
| 两个环境的数据库表结构差在哪？ | `infra_resources.database-schema-diff`（`databaseName`+`leftEnvironment`+`rightEnvironment`） | 返回 `onlyInLeft`/`onlyInRight`/`commonTableCount` 与 `nextCall`（可一键下钻 `table-schema-diff`） |
| 这个资源还活着吗？ | `infra_resources.verify`（`resourceKey`+`scope`） | `status`/`success`/`failed`/`timeout` 计数 + `errorCode`；`ALL_LOCATIONS` 逐位置探，超 2s 自动转 `ASYNC_ACCEPTED`+`taskId` |
| 把所有连接给 DBX 导入（测试环境） | `infra_connections.dbx-config` | `{format:"dbx-config", connections[], skipped[]}`（skipped 每条含 name/environment/connectionId/reason）；按库型+host+port+database 去重、环境标签进名称、**永不含密码**；生产行默认不出现（`omittedProduction` 如实计数），要生产坐标须显式授权——授权后的生产行带 `read_only` + `is_production`（DBX 侧写入被拦） |

两条纪律（答用户话时必须带上）：

1. **`null` ≠ 0 ≠ 空**。`estimatedRows=null` 是「统计不可得」；`locations=[]` 是「本 key 看不见
   这些位置」；`sections` 缺席是「该产品不支持这个面板」。把它们答成 0/没有会让排障跑错方向。
2. **超 2s 不是失败**。收到 `ASYNC_ACCEPTED` 就拿 `taskId` 去 `tasks/get` 轮询（最长 3 分钟），
   期间可以响应客户端取消；不要把 taskId 丢掉重新发一次（慢数据面上重发会放大压力）。


# 新会话完整目标与规范（交接自 2026-11-30 会话，基线 v2.0.401）

> 用途：把本文件全文作为新会话的首条目标消息（或首条 prompt 的附件）。它整合了原始用户目标、
> 本次会话的全部调整与证据、环境坐标、发版链、安全红线、剩余任务与验收定义。
> 读取顺序：本文件 → 仓根 `AGENTS.md` → `CONTRIBUTING.md` → `docs/QUALITY-CHECKLIST.md`。
> **2026-11-30 晚增补**：基线已升到 starter `2.0.412.RELEASE` / 宿主 `20261130.183851-6bd023a`
> （源码 commit `ca8cce7a`，pin `6bd023a`）；消费者实例 IP/腾讯订阅 Topic/原始返回见 §10；A/B/C/D/E/F 已完成，证据见 §10 与
> `docs/audits/DECISION-OFFLINE-LIFECYCLE-20261130.md`。

---

## 0. 角色与启动动作（新会话第一条就做）

你是本项目（spring-starter-integration-platform / infrastructure-spring-boot-starter 与其
内置 console，宿主为 quotehub）的执行型工程助手。目标不是"看起来完成"，而是每条结论都有
**可复现证据**（REST 原始返回 / MCP 返回 / 真实浏览器 DOM 与截图 / 版本回读 / 测试摘要）。

启动自检（顺序执行，任一失败先修环境再干活）：
1. `cd D:/idea_project/spring-starter-integration-platform/infrastructure-spring-boot-starter`
   ——仓根没有聚合 pom，所有 mvn 必须进 starter 目录。
2. 读 `pom.xml` 项目版本（应为 `2.0.401.RELEASE`）与 `CHANGELOG.md` 最新两条。
3. 宿主版本回读（不要用本机公网 URL，已知 TLS EOF）：
   通过 SSH 在宿主执行 `curl -s http://127.0.0.1:7788/quotehub/api/app/version`，
   期望 `{"version":"20261130.153404-c6e8888"}`（2.0.401 线上）。
4. `git -C D:/idea_project/spring-starter-integration-platform log --oneline -3`
   期望 HEAD 为 `242a28ec feat(console): 实时卡标注 broker 侧未解析模板队列名（2.0.401）`。
5. `git -C D:/idea_project/quotehub log --oneline -1` 期望 pin 提交 `c6e8888`。

---

## 1. 最终目标（原始用户诉求，不得缩小）

1. **输出完整的两份连接清单**：`可达但连不上` 与 `不可达`（不是抽样；列表长度必须等于页面
   徽标计数；给出名称/环境/证据码）。
2. **五段链路可观测性**（实例解析 → 命名空间解析 → 配置解析 → 连接解析 → 资源解析）必须
   有持续可观测的监控页面；识别为「已下线」的连接默认**不参与匹配/视图**，并能行内「处置」
   深链到来源页；连接被下线后可直接打标（当前为双证据自动判定，手动打标为待评估项）。
3. **云资源元信息正确入库 + 深度实时交互**：阿里云/腾讯云的 RocketMQ(4.0 ONS/5.0)、
   RabbitMQ(AMQP/TDMQ TRABBIT)、Kafka(ALIKAFKA/CKAFKA)、Flink(Ververica) 的 topic/
   consumer/queue 等元信息必须入库（含云坐标），连接串到不了元数据时走 AK/SK OpenAPI；
   实时数据（消费者位点等）在**资源抽屉的实时卡**与 **MCP `infra_resources:cloud-detail`**
   两处同源提供，**不建独立实时页面**。
4. **7 大 tab 重整与全站统一**：命名/布局/UI/配置/意图/交互/链路/功能的重新定位；组件、
   表格（表头/行/操作/列宽/排序/分页/空态）、前后端与 MCP 全链路口径统一。
5. 本次会话追加：**脏例治理**——连接中心与资源目录不得残留 `${...}`/`$VAR` 类占位符；
   broker 上真实存在的脏名必须在 UI 如实标注（不隐藏、不伪造）。

---

## 2. 本次会话已完成状态（基线，勿重复施工）

### 2.1 版本与发布
| 项 | 值 |
|---|---|
| starter 版本 | `2.0.401.RELEASE`（nexus thirdparty 已上传，本地仓 `D:\mvn_repository` 已 install） |
| 宿主线上版本 | `20261130.153404-c6e8888`（health=200，版本回读一致） |
| GitHub（origin，权威公开线） | master `242a28ec`，已推送 |
| quotehub pin 提交 | `c6e8888 chore(deps): 接入 infrastructure 2.0.401` |
| 后端基线测试 | 2.0.400 时 5202/0/0（8 skipped）；2.0.401 仅前端增量（后端源码未变） |
| 控制台测试 | 2678 pass / 0 fail / 1 skip（2679 总） |

### 2.2 已修复并在线上验证的行为
- **2.0.398**：实时卡 `pickLocation` 云坐标优先（同环境 cloudMatch > anyMatch > cloudFallback >
  anyFallback），修复「Kafka 消费组同时有 NACOS(mse-*) 与 ALIYUN(alikafka_*) 时误把 Nacos
  当承载实例 → CLOUD_TOPIC_LOCATE_FAILED」。
- **2.0.399/2.0.400**：`attachView` 统一载荷解包——腾讯 `Response`；阿里 tea 信封
  `detail().result = {provider,...,result:{code,consumerProgress|topicStatus|data}}`；
  RocketMQ5 `data` 驼峰与 `topicLagMap/totalLag`；ALIKAFKA `consumerProgress`/
  `topicStatus.offsetTable`；CKAFKA `Result.TopicList[0]` 下钻；请求 `groupId` 参与判组并
  回填组名（TROCKET 不回组名）；嵌套 `RetryPolicy` 摊平。
  前端新增子表：`Topic 堆积`、`分区堆积`、`分区位点`、`在线客户端`；毫秒时间戳本地化；
  `consumer-members` 仅 CKAFKA 调用（ALIKAFKA/TROCKET 无此动作，此前会叠 INVALID_ARGUMENTS 红条）。
- **2.0.401**：实时队列卡对名称命中 `${...}`/`$VAR` 的行加警示三角 + Tooltip
  「名称含未解析模板变量（broker 上真实存在；请到来源端修正建队列配置）」——标注而非隐藏。

### 2.3 本轮线上证据（新会话不得当作待办，除非要复跑）
- 云详情视图（REST `GET /api/infrastructure/cloud/resource-detail?resourceKey=...&environment=prod&operation=...`）：
  - ALIKAFKA 组 `8ac4fe26…`（`bank-acceptance-bill-price-service_bank_bill_discount_quote_flow`，prod）：
    `view={groupInfo,topicLag(1),partitionLag(1),members(1)}`，provider `aliyun/ALIKAFKA`，无 locate、约 190–712ms。
  - ALIKAFKA Topic `datasync_plus-dwd_bill_detail_bank_bill_discount_quote_flow`：
    `view={topicInfo,topicPartitions(1)}`（instance `alikafka_serverless-cn-1ls3thgps01`）。
  - 腾讯 TROCKET 组 `broker-trading-engine_nlp_group_ordered_msg`：`view={groupInfo}`（组名回填）。
  - 腾讯 CKAFKA 组 `ta-hepha-realtime-compute-svc-hepha-qa_hepha_source_mt_assignment-34-group`：
    `view={topicInfo,groupInfo,subscribedTopics(1)}`。
  - AMQP 队列卡 `area_news_content_queue`（aliyun/AMQP，`amqp-cn-zvp2ct6pk004`）与 TRABBIT 卡
    `MQ_QUEUE_FOCUS_BOND_FINANCIAL_DELAY`（tencent/TRABBIT，`amqp-zpqokqwp`）各渲染 20 行，无红错。
- MCP 同源：`POST /quotehub/infra-mcp`（Bearer=临时 key；key 需 `permissions:["infra:resource-locator:view"]`）
  `tools/call` → `infra_resources`，arguments `{action:"cloud-detail", resourceKey, environment:"prod", operation:"consumer-lag"}`
  返回同一 `view`（STABLE、topicLag[0] 真实位点、partitionLag、members）。**临时 key 用完必须 POST `/api/infrastructure/mcp/keys/{id}/revoke`（DELETE 不支持）。**
- 真实浏览器（Playwright，1440×900，经 SSH 隧道）：截图同款消费组抽屉 → `元信息` tab →
  `[data-panel="cloud-live"]`：`aliyun / ALIKAFKA`、消费组状态「稳定（Stable）」、总堆积 0、
  在线客户端 1、Topic 堆积/分区堆积均在，无任何 `CLOUD_*` 错误；TRABBIT 卡警示图标恰为 2 个
  （`${rabbitmq.queue.financesheet.creditrating}`、`${rabbitmq.queue.work-dist}`），正常名 0 误报。
- 390×844 窄档：实时卡 3 张子表横向溢出 0、docOverflow 0、四区段齐全、动作高度 ≤30。
- 接入链路页（v2.0.401）：`可达但连不上 5`、`不可达 14`、`显示已下线（2）`、默认 `显示 327 / 329`。
  两份清单逐页枚举与徽标计数一致：
  - 可达但连不上（5）：`es_innodealing_conn·uat`、`mysql_inter_conn·qa`、`mysql_intl_conn·qa`、
    `polarpg_price_conn·qa`、`polarpg_price_conn·uat`。
  - 不可达（14）：`canal_instance_conn·qa`、`es_innodealing_conn·qa`、`kafka_broker_inbound_2_conn·qa`、
    `kafka_old_exchange_conn·qa`、`kafka_trade_biz_conn·qa`、`kettlepack_onshore_conn·qa`、
    `milvus_announcement_conn·qa`、`milvus_general_conn·qa`、`mysql_inter_conn·uat`、
    `mysql_intl_conn·uat`、`oracle_datasync_conn·qa`、`redis_exchange_biz_conn·qa`、
    `redis_spider_conn·uat`、`sqlserver_datasync_conn·qa`。
  - 已下线（2）：`oracle_datasync_conn·ORACLE·qa`（SOURCE_UNREACHABLE，2026/11/27 14:10:55）、
    `sqlserver_datasync_conn·SQLSERVER·qa`（2026/11/27 14:12:46）；开启开关后出现在末页，
    带「已下线」标签与「处置」入口；默认视图不包含它们。
- 脏例普查（v2.0.400/401）：连接中心 `POST /api/infrastructure/connections` 全量 **329/329**，
  displayName/endpointSummary/principalSummary/nacosServerAddress/namespaceId/detailFields
  全字段 `${...}`/`$VAR` 正则 **0 命中**；资源目录按产品×类型全量拉名 **15,726 条**（TOPIC KAFKA 3818、
  ROCKETMQ 2401；CG KAFKA 5598、ROCKETMQ 3431；QUEUE RABBITMQ 478）**占位符名 0**。
  broker 侧 `${rabbitmq.queue.*}` 是云真相（非目录脏数据），已在 2.0.401 标注。
- 表格一致性门禁（本地 flat-preview 当前构建）：`verify:table-consistency` **34/34**（表头 12px/600/
  #5f6368/40px、排序 caret、行内动作 ≤30、预设色 Tag 零命中、抽屉子表 36px 表头 + 拖拽列宽）。
  同一构建（flat-preview 18999）另跑：`all-elements 40/40`、`keyboard-targets 28/28`、`reflow-zoom 12/12`、
  `theme-contrast 66/66`、`reduce-motion 9/9`（含负控：旧规则下弹层越界 → 撤除后回视口）。
  `verify:pages-render` 依赖 CDP 9333（本机空闲时可自起无头 Chromium 复跑，跑完即杀，见 §3.4）。
- **「处置」深链闭环已证**（v2.0.401 真实浏览器）：链路页开启「显示已下线」→ 末页点
  `sqlserver_datasync_conn·qa` 行「处置」→ 路由落 `#/sources` 且 `location.search=?source=3a6c197a…`，
  来源页右侧详情显示该 sourceId、`priority: 720`、匹配字段与规则（resourceType in [INSTANCE]、
  environment eq qa）。截图：`quotehub-ops/screenshots-probe/sources-deeplink2.png`。
- **口径发现（需决策）**：「下线不参与匹配」目前仅是链路视图的前端过滤（`includeOffline=false`
  默认排除；「可达但连不上/不可达」清单显式包含下线行），**服务端没有 decommission/打标字段**；
  来源匹配规则（yml/SPI）不受连接生命周期影响。若要做「服务端打标→匹配排除」，需新设计
  （持久字段 + 扫描/匹配读取 + MCP/审计/权限），见 §4 C3。

---

## 3. 环境坐标与操作手册（高频复用的确切命令）

### 3.1 仓库与进程
- starter + console：`D:\idea_project\spring-starter-integration-platform\infrastructure-spring-boot-starter`
  - 前端：同目录 `console/`（Vite + React + antd）；前端测试 `cd console && npm test`；
    构建 `npm run build`；本地预览 `node scripts/flat-preview.mjs <port>`（位置参数端口）。
  - 后端测试：`mvn -o test`；打包 `mvn clean deploy -Dmaven.test.skip=true`（deploy 前该树必须已跑过全量绿）。
- 宿主后端（quotehub）：`D:\idea_project\quotehub\backend`（pin 在 `backend/pom.xml`）。
- 发布工具：`D:\idea_project\quotehub-ops`（`release.py`、`deploy2.py`、`.env`）。
  `.env` 键：`QUOTEHUB_RELEASE_HOST/PORT/USERNAME/PASSWORD`、`JWT_SECRET`（仅供本机探针 mint JWT）。

### 3.2 宿主探针（REST）
- 本机公网 `https://quotehub.innodealing.com` 有已知 TLS EOF，**一切验证走 SSH**：
  - mint JWT（HS256）：claims 至少 `{jti,uuid, sub:"admin", userId:1, tokenId=uudi, iat, exp}`，
    `Authorization: Bearer <jwt>` 调 `http://127.0.0.1:7788/quotehub/api/...`。
  - 隧道：本机 `python /tmp/forward_tunnel.py <port>` 把 `127.0.0.1:<port>` 转到宿主 7788；
    端口会被僵尸占用，失败就换端口；用完杀进程。Playwright 走隧道访问 console：
    `http://127.0.0.1:<port>/quotehub/infrastructure-console/index.html`。
  - 浏览器鉴权：`localStorage["quote-hub-admin-auth"] = {"state":{"token":"<jwt>"},"version":0}`。
- 常用端点：
  - 版本：`/quotehub/api/app/version`
  - 实时卡：`GET /quotehub/api/infrastructure/cloud/resource-detail?resourceKey=<64hex>&environment=prod&operation=<consumer-lag|topic-detail|queues|...>[&groupId=&topic=&provider=&product=]`
  - 资源检索：`GET /quotehub/api/infrastructure/resource-locator/search?pageSize=&pageNum=&resourceTypes=&productTypes=&environments=&keyword=`
    （`keyword` 不接受 `$`、`{`——字段守卫 INVALID_REQUEST；全名普查要分页拉全在本地正则）
  - 连接中心：`POST /quotehub/api/infrastructure/connections` body `{"pageNum":1,"pageSize":500}`
  - 链路页数据：connections 全量 + `getLocatorSourcesWithPolicy`（`/api/infrastructure/resource-locator/sources?withPolicy=...` 以 console 源码为准），
    分类逻辑在 `console/src/features/pipeline/pipelineView.ts`（客户端计算，不是独立后端接口）。

### 3.3 MCP（临时 key 流程，用完必须吊销）
1. `POST /quotehub/api/infrastructure/mcp/keys`（Bearer JWT）
   body：`{"name":"verify-xxx","permissions":["infra:resource-locator:view"],"allowedTools":["infra_resources"]}`
   返回 `data.secret`（一次性明文）与 `data.key.id`；不带 permissions 的 key 调 cloud-detail 会 `-32003 FORBIDDEN`。
2. `POST /quotehub/infra-mcp`，头 `Authorization: Bearer <secret>`，JSON-RPC：
   `{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"infra_resources","arguments":{"action":"cloud-detail","resourceKey":"...","environment":"prod","operation":"consumer-lag","groupId":"..."}}}`
   结果在 `result.content[0].text`（JSON，含 `view`）。
3. 吊销：`POST /quotehub/api/infrastructure/mcp/keys/{id}/revoke`（**DELETE 返回 405/“不支持”**）。
4. 探针脚本不得把 secret 落盘；用完删脚本。

### 3.4 Playwright
- Node 全局包：`const req = createRequire('D:/nvm/node_global/node_modules/'); const { chromium } = req('playwright');`
- 页面门禁脚本在 `console/scripts/verify-*.mjs`；大多数吃 `PREVIEW_PORT` 并依赖 flat-preview；
  `verify:pages-render` / `verify:reduce-motion` 需要共享 CDP `127.0.0.1:9333`。
- CDP 空闲时自起（本会话已验证可行，跑完即杀，勿与其他会话抢）：
  `C:\Users\Administrator\AppData\Local\ms-playwright\chromium-1223\chrome-win64\chrome.exe`
  `--headless=new --remote-debugging-port=9333 --user-data-dir=<临时目录> --no-first-run about:blank`，
  然后 `curl http://127.0.0.1:9333/json/version` 确认（本机实测 Chrome/148，Protocol 1.3）。
- 关闭前清无头 Chrome 残留（曾致门禁假红）。

---

## 4. 剩余任务清单（新会话按此推进；每项含验收证据）

> 原则：先证据后结论；能线上验的不靠单测；"清单写 N 面 ≠ 每面都有断言"。每完成一项，
> 更新本文件末尾的进度表并在 `CHANGELOG.md` 记一行（若发版）。

### A. 7 tab IA / 命名 / 意图 现状审计（当前构建）
- 对 7 个导航项（连接中心、资源中心、接入与规则、平台链接、接入链路、服务配置、MCP 接入）
  在 1440/1024/390 三档截取真实渲染，记录分组（连接与资源 / 接入治理 / 配置与集成）、
  命名与页面标题一致性、跨路由保留查询参数行为、390 横向零溢出。
- 验收：三档截图 + 断言摘要（可见导航项数、分组标题、overflow=0）；若发现漂移，修后走发版链。

### B. 全组件统一（表头/行/操作）残余面
- 把 `verify:table-consistency` 的 ROUTES 扩充到本次新增/接触的表面（资源抽屉实时卡子表已在
  抽屉探针内；确认「定义/导出/扫描状态/消费者位点」等所有表格都被覆盖），跑出 ≥ 现有 34 项的全绿。
- 验收：门禁输出摘要 + 新增覆盖项清单（不得只报总数）。

### C. 「下线 → 处置」闭环与"不再匹配"语义
- 已完成：下线判定（连通失败 + 扫描不可达双证据）、默认排除（327/329）、开关 显示已下线（2）、
  两条下线连接点名、行内「处置」存在。
- 已完成（本会话）：1) 「处置」深链验证通过——落到 `#/sources` + `?source=3a6c197a…`，来源页右侧
  详情显示该 sourceId/priority/规则（见 §2.3）。
- 待办：
  1) ~~验证「处置」深链目标~~（已完成；sourceId 缺失时按钮不渲染，属诚实降级，可在 UI 注释里写明）。
  2) **服务端「下线不参与匹配」缺口**：现状只有链路视图前端过滤；资源匹配/检索不受影响。
     要么补「匹配排除」服务端契约（持久 lifecycle/decommission + catalog 匹配读取 + 审计），
     要么在监控页/文档明确"下线仅影响本视图与清单，不改扫描规则"——决策后再动代码。
  3) 评估用户提议的**手动打标下线**（人工置标记不再匹配）：若实现，需 MCP/审计/权限配套；
     不做则写明理由与替代（双证据自动 + 处置深链）。
- 验收：处置跳转的 URL、落地页断言、匹配排除证据；决策记录。

### D. 云产品覆盖缺口（环境受限项要可证伪）
- **ONS 4.0**：生产该 AK 下 `instances` 为空（`instanceVO: []`），无法实证 topic→订阅关系；
  评估并（若能）接入 `OnsTopicSubDetail` 等读接口，保留降级说明；找不到数据时**不得记 empty**。
- **Ververica（Flink）**：无 SK，真实端点回 `990301`；记录环境阻塞证据与补验步骤。
- **ORACLE/SQLSERVER**：宿主无 JDBC 驱动且 TCP 不可达（清单里的 qa 两条已判下线）；
  **CANAL** 仅 SSH:22；**KETTLEPACK** 集群 DNS。这些是"不可达"的既有实证，不要重开无证据的"补扫描器"。
- 验收：每项的实测证据（原始返回/错误码/网络探测），结论"可达/不可达/环境阻塞"三态之一。

### E. 实时面剩余深度
- AMQP 队列「消息数/消费者数」列当前为空（ListQueues 不回指标）；评估 CloudMonitor/GetQueue 等
  官方读接口的可行性，可行则接入，不可行在 UI 注明来源限制（不得用 0 冒充）。
- TRABBIT 队列指标（MessageHeapCount/ConsumersNumber）已在实时卡呈现，保持。
- 任何新读接口加入后：同步 MCP `cloud-api`/`cloud-detail` 描述、registry schema 门禁、面板与测试。

### F. 门禁刷新（当前构建）
- 已在本会话当前构建（flat-preview 18999）跑绿：`table-consistency 34/34`、`all-elements 40/40`、
  `keyboard-targets 28/28`、`reflow-zoom 12/12`、`theme-contrast 66/66`、`reduce-motion 9/9`（含负控）。
- 待跑：`verify:pages-render`（本次执行被用户中断；CDP 9333 已可按 §3.4 自起）、`verify:clicks`、
  其余门禁；生产页优先「隧道 + 真实宿主」，`verify:prod-pages` 无 CDP 则跳过并注明。
- 每次用固定端口并先探活组件构建时间，避免"旧产物绿证"。
- 验收：每道门禁的当轮摘要行（N/N）+ 端口/进程清理。

### G. 治理与脏例
- 复跑连接中心 329 与资源目录 15,726 的占位符普查（脚本已存在思路：分页拉全在本地正则）。
- 配置中心「值里的 `${env}`」默认合法（运行时变量），不要误标；只对**名称/坐标**类字段判脏。
- 验收：两份计数 + 命中样例（0 或逐条解释）。

---

## 5. 工作规范（硬约束）

### 5.1 证据纪律
- 每个结论附证据：命令 + 原始输出片段 / 截图路径 / 断言值；不得拿"测试全绿"代替功能验证。
- 清单类产出必须证明**完整**：条数 == 徽标计数；分页拉全；否定性结论先做阳性对照
  （例：`$` 关键词被守卫拒绝 ≠ 没有脏名，改用全量拉名本地正则）。
- 浏览器断言优先结构化（DOM 文本/aria/scrollWidth），截图只作辅证；窄档必须量 docOverflow。

### 5.2 发版链（顺序固定）
1. 改代码 + 测试（后端 `mvn -o test` 全量；前端 `cd console && npm test`、`npm run build`）。
2. 版本 `x.y.z.RELEASE`，同步 5 处文档版本引用（`docs/QUICKSTART.md`、`infrastructure-spring-boot-starter/README.md`、
   `README.md`、`README_EN.md`、starter `pom.xml`）+ `CHANGELOG.md` 条目。
3. `git add <明确文件>` → commit（中文、`feat/fix(scope): …`）→ `git push origin master`
   （origin 为 GitHub 权威线；internal-origin 是另一血脉，push 被拒禁止 merge/force）。
4. `mvn clean deploy -Dmaven.test.skip=true`（该树已全量绿）；核 `unzip -l target/*.jar | grep -c BOOT-INF/` = **0**。
5. quotehub `backend/pom.xml` pin 新版本 → commit。
6. `cd D:/idea_project/quotehub-ops && PYTHONIOENCODING=utf-8 python release.py`
   - 已知坑：脚本自身读公网版本会 `SSL EOF` → 以宿主本地回读为准；
   - 已知偶发：`FileNotFoundError target/quote-hub-admin-0.0.1-SNAPSHOT.jar`（package 退出 0 但 jar 未落盘）
     → 手动 `cd quotehub/backend && mvn -o package -Dmaven.test.skip=true` 后重跑 release.py；
   - 脏树闸门覆盖 starter 与 quotehub 两仓（未跟踪文件也算），发布前两仓必须干净。
7. 宿主版本回读 == 期望后，按第 2.3 节方式做真实浏览器/MCP 验证。

### 5.3 安全红线
- 云 AK/SK 只在宿主 `/opt/app/quotehub/config/application.yml`（600 root），**绝不**打印/写入仓库或临时脚本；
  宿主写入需 sudo。
- 临时 MCP key 用完立刻 revoke；含 secret 的临时文件删除。
- 生产连接不做主动探测（登录保护探针只限 dev/qa/uat）；生产只读观测，写操作先获授权。
- 不删除/覆盖他人未提交文件；不用 `git checkout --` 清工作区；提交只 add 明确文件。

### 5.4 发布质量闸门（出事后先看）
- `docs/QUALITY-CHECKLIST.md`；release.py 内置：脏树、console 契约、nested starter 含 console 入口、
  线上版本回读、console index 200。
- 门禁假红排查顺序：残留无头 Chrome → 端口僵尸 → 旧产物预览 → 共享 CDP 抢占 → 服务模式不符（mock vs 真实）。

---

## 6. 本会话已知坑（照抄，避免重复踩）

1. `attachView` 视图空 ≠ 数据空：先看厂商原始载荷形状（腾讯 `Response`；阿里 tea 顶层 `data`/
   `consumerProgress`/`topicStatus`，且 detail() 外面还有一层 cloud.query 信封）。
2. `cloud/query` 不打 `attachView`；验证视图必须打 `/api/infrastructure/cloud/resource-detail`。
3. `keyword` 搜索拒绝 `$`/`{`（INVALID_REQUEST）；脏名普查用分页全量拉 + 本地正则。
4. 资源键是 64 位十六进制；先用 search 取 `resourceKey` 再 resource-detail。
5. MCP key 不带 `permissions:["infra:resource-locator:view"]` → `-32003 FORBIDDEN`；吊销用 `/revoke` 而非 DELETE。
6. 隧道端口僵尸（17888/179xx 等）→ 换端口；预览站 8898 可能是旧产物（先看启动日志/构建时间），
   自己起用新端口（如 18998），跑完杀进程。
7. `mvn -q` + `; echo` 会吞失败；只认 surefire 摘要/BUILD 行；长跑测试只对应启动时编译快照，
   改动晚于 run 起点必须重跑。
8. 编辑含 `\n` 的 Java 源码时 heredoc 会折叠转义（用 `(char) 10`）；正则 `\\$\\{` 双反斜杠。
9. JUnit4 三参 `assertEquals` 是 `(message, expected, actual)`。
10. 线上公网 HTTPS 读版本在本机会 `SSL EOF`；一切走 SSH 本地回环。
11. release.py 的 `-q package` 偶发"退出 0 但 jar 不在"；手动补 package 后重跑。
12. Playwright：页面刚开抽屉时 tab 可能未渲染，先 `waitForSelector('.ant-drawer .ant-tabs-tab')`；
    低带宽下首屏 40s 超时属正常，重跑即可。

---

## 7. 验收定义（Definition of Done，新会话结束前逐条勾）

- [ ] 上述 A–G 每项都有"当轮证据"链接/输出，缺失项明确标注"未做/环境阻塞 + 证据"。
- [ ] 任何新增/修改的云读路径：REST + MCP + 浏览器三处同源验证（或说明为何不适用）。
- [ ] 任何新 UI：1440/390 两档渲染断言（溢出、动作高度、空态不冒充加载失败）。
- [ ] 任何发版：宿主版本回读 == 期望；`BOOT-INF` 计数 0；GitHub 已推送；quotehub pin 已提交。
- [ ] 脏例：连接 329 与资源 15,726 的占位符普查结果（0 或逐条解释），broker 真脏名有 UI 标注。
- [ ] 两份连接清单可随时重新生成，且条数与链路页徽标一致（5 / 14）。
- [ ] 更新本文件末尾进度表与 `CHANGELOG.md`。

---

## 8. 建议的执行编排（如用多 Agent）

- **主线（不可并行）**：发版链、pin、release.py、宿主验证（共享环境，串行）。
- **只读并行**：A（IA 三档截图审计）、D（云缺口可行性）、F（本地预览门禁）可并行取证；
  审查类 Agent 只读不写，产出证据清单回主线裁决。
- **写代码并行**：B/E 分属前端/后端两条；合并前主线跑全量测试与表门禁。
- 每个 Agent 的 prompt 必须自带：仓库路径、当前版本、证据格式要求、禁改文件清单。

---

## 9. 新会话开场消息（可直接复制）

```text
接续 spring-starter-integration-platform 交接目标（基线 v2.0.401 / 宿主 20261130.153404-c6e8888）。
先读 docs/audits/NEXT-SESSION-GOAL-20261130.md 全文，再读仓根 AGENTS.md 与 docs/QUALITY-CHECKLIST.md。
然后按该文件 §4 的 A–G 顺序推进「可以推进的」：先做 A（7 tab IA 现状三档审计）与 F（本地门禁刷新），
并完成 C 的「处置」深链验证；所有结论必须附线上/浏览器/测试证据，清单必须证明完整（条数==徽标）。
发版遵循 §5.2 固定链路；安全红线见 §5.3。每完成一项更新该文件 §进度表。
```

---

## 10. 进度表（新会话每完成一项在此打勾并附证据）

| 项 | 状态 | 最近证据 |
|---|---|---|
| A 7 tab IA 现状审计 | 完成（2026-11-30） | 本地构建 129/129、生产 2.0.401 140/140；7 路由×3 档标题=导航名、左轨 7 项/3 分组、390 底栏 7 短名且 docOverflow 全 0；内联 query→search 迁移、跨路由清空、同路由保留 3/3；截图 `quotehub-ops/screenshots-probe/ia-20261130/`（21+21） |
| B 全组件统一残余面 | 完成（2026-11-30） | `verify:table-consistency` **40/40**（34→40：+platform-links 路由、抽屉「扫描状态」子表×4、配置「定义」页）；生产实测：导出预检表 12/600/#5f6368/36、grip 命中、行内动作 30、预设色 0；实时卡分区位点子表 grips=6、拖拽 291→351 无选区、刷新保持（2.0.402） |
| C1 处置深链 | 完成（2026-11-30） | `#/sources?source=3a6c197a…` + 详情面板 sourceId/priority/规则；截图 sources-deeplink2.png |
| C2 服务端「下线不参与匹配」 | 已决策（2026-11-30） | 采用**视图口径**：下线只影响链路页匹配/视图，不改扫描/来源规则；服务端无 decommission 字段（grep 0 命中）；UI 文案写明作用域（2.0.402）。记录 `docs/audits/DECISION-OFFLINE-LIFECYCLE-20261130.md` |
| C3 手动打标下线 | 已决策：暂不实现 | 保留双证据自动 + 处置深链；理由/复评条件见决策记录（权限/审计/MCP 配套与误标风险） |
| D 云覆盖缺口 | 完成三态取证（2026-11-30） | **环境阻塞**：ONS `instances` 在 cn-hangzhou/shanghai/beijing 均 `instanceVO: []`（读接口 topics/consumer-groups/topic-detail/consumer-detail/consumer-lag 已实现）；Ververica `deployments` 回 `990301 A workspace with ID default does not exist`（需真实 workspace+namespace）。**不可达**：ORACLE/SQLSERVER/CANAL/KETTLEPACK 沿用既有实证，当轮线上徽标「不可达 14 / 已下线 2」复核一致 |
| E 实时面剩余深度 | 完成（2026-11-30，2.0.403） | 实测阿里云 AMQP `ListQueues`（cn-shanghai `amqp-cn-zvp2ct6pk004`）字段仅 name/ownerId/vhostName/attributes/createTime/lastConsumeTime——无消息数/消费者数；腾讯 TRABBIT `DescribeRabbitMQQueues` 有 `MessageHeapCount`/`ConsumersNumber`。UI 增加「来源限制」注记（不以 0 冒充）；CloudMonitor 接入需新 CMS 读接口 + AK 权限验证，列为后续独立任务 |
| F2 校准（2026-12-01 HEAD d94854b8） | 完成 | 干净 HEAD 归档 + 8911 预览 + 独立 CDP 9444：pages-render 42/42、table 40/40、col-resize 27/27、scroll 80/80、CLS 全过、jitter 全过、prefs 全过、contrast 66/66、reduce-motion 9/9、all-elements 40/40、keyboard 28/28、reflow 12/12、clicks 124/124、load-budget 33/33、density 6/6、capability 23/23、breakpoints 192/192、dark-surfaces 47/47；typecheck 0、console 2696（2695 pass/1 skip）。修 `verify-dark-surfaces` 旧编号导航（04/05→密钥/调用审计）。详见 `docs/audits/CALIBRATION-20261201.md` |
| F 门禁刷新 | 完成（2026-11-30，2.0.402 构建） | pages-render **42/42**（CDP 9444 自起）、clicks **124/124**、all-elements **40/40**、keyboard **28/28**、reflow-zoom **12/12**、theme-contrast **66/66**、reduce-motion **9/9**、breakpoints **192/192**、table-consistency **40/40**、col-resize **27/27**、table-scroll **80/80**、prefs 全过（mcp 无概览开关 SKIP）、jitter 全过、CLS ≤0.1（六页×两档+交互五例）；生产 IA 140/140 |
| G 治理脏例 | 完成（2.0.400/401） | 连接 329/329 干净；资源名 15,726 占位符 0；broker `${...}` 已标注 |
| 2.0.419 干净发版：TDZ 修复 + TOPIC/消费组回落线上复验 | 完成（2026-11-30 22:25） | 2.0.417 误带并行 WIP（基址 `/quotehub/infra`）→ 7788 API 404；2.0.418 干净构建修复基址但暴露 TDZ（`loadTopicDetail` 引用后声明的 `loadSelfHostedTopic`，切元信息整块崩溃）；2.0.419 声明前移 + 源码顺序守卫。线上 2.0.419 真浏览器：TOPIC `analytics_i_org_login` 显示自建集群 Topic 元信息/路由/订阅 Group×2；消费组 `announcement_operation_record_history_transfer` 显示消费者实例（IP）（16）。后端 5219/0、控制台 2696/2695、typecheck 0；提交 `eff60069` |
| 2.0.417→418 TOPIC 回落与误带 WIP 纠正 | 完成（2026-11-30 22:0x） | 2.0.417 增加 TOPIC 侧回落（topic-detail 失败 → detail-panels：元信息+关联消费组）；**同版误从工作区打入并行 WIP（控制台基址 `/quotehub/infra`），线上 7788 全部 API 404**。2.0.418 从 HEAD 归档干净构建并部署，控制台恢复 200；2.0.417 作废。审计 §6 |
| 2.0.416 云上无承载 → 自建 RocketMQ 在线客户端 | 完成（2026-11-30 21:18） | mse-only 组 50/50 云上无承载（含旧 Kafka 假命中 `consumerProgress:null`）；自建集群有真实消费者：`detail-panels`（DefaultMQAdminExt 只读，Nacos 命名空间解析 namesrv/ACL）实测 16 个客户端 IP、17 队列、堆积 2、TPS 0.1。实时卡在 `CLOUD_TOPIC_LOCATE_FAILED` 时回落 detail-panels，`membersSource=self-hosted-admin`，卡头「自建 RocketMQ · 按 Nacos 命名空间读取」。浏览器 1440 实测：消费者实例（IP）（16）、16 个 172.16.x 地址、订阅队列 17；请求 consumer-lag→detail-panels 均 200。控制台 2694/2693；宿主 2.0.416.RELEASE；提交 `b08ca452`。拓扑注意：quotehub HEAD 已拆分（7791 未上线），宿主按 `6bd023a` 基线构建 |
| 2.0.413–415 ONS 消费者实例 + 按命名空间/实例名推断（用户直接裁决） | 完成（2026-11-30 20:08） | **用户原话「怎么会没实例呢，你根据nacos的命名空间就可以推断出来的啊」**。① ONS 接上 `OnsConsumerGetConnection`（此前误判「无客户端 IP 接口」）。② 位置只记 Nacos（mse-*，mse-only 资源 733 个）时按命名空间 prd/qa/uat 推断环境，只在同环境云实例反查（实例名 `prd-rmq-*`/`qa2-*`/`uat2-*` 或标签 `rmq.env`），产品族收窄（ROCKETMQ 组曾被 `alikafka_pre-*` 假命中，直查 `consumerProgress:null`）；未命中回执 `instanceEvidence`，命中回执 `resolvedBy=namespace-inferred`。③ 同环境同 provider 重复 Nacos 行不再误判 AMBIGUOUS（否则推断走不到）。④ **环境以实例名为准**：uat 组位置被来源登记 prod（`rmq-4zpzjzpoe / uat2-rmq-5-tx`），此前 uat 请求 NOT_FOUND；现在 uat → 采用该位置 → `consumer-connections` 取到 `10.69.8.57:56786`，prod/qa 仍 NOT_FOUND（不跨环境）。浏览器 1440 真宿主：消费者实例（IP）（1）+ 订阅 Topic（1），三个请求 200 且带 environment。回归：阿里云 prod 8 个 IP；qa 组无在线客户端如实 `TotalCount:0`。mse-only 抽样 10/10 云上无承载（组不存在≠成员为空）。后端 5219/0（8 skipped）、控制台 2692/0/1、typecheck 0；宿主 `2.0.415.RELEASE`；提交 `6c202bda`→`4ddfddc3`→`b82b24c5`。审计：`docs/audits/AUDIT-ONS-INSTANCE-INFERENCE-20261130.md`。**约束**：ONS 4.0 实例枚举 3 环境×9 地域全空 + Nacos 1363 份配置无 `MQ_INST_`，该路径只有单测 |
| 2.0.412 腾讯订阅 Topic + 原始返回 | 完成（2026-11-30 18:41） | TROCKET `DescribeConsumerGroup` 不含订阅关系 → 新增 `consumer-client-topics`（ListClients→逐 ClientId `DescribeConsumerClient.TopicList` 聚合，上限 10/truncated）；payloadOf 补 `topics[]` 业务键（否则聚合视图静默空）；生产实测腾讯组返回 `broker_best_price_v2_cloud`（堆积 0/队列 16/规则 *），订阅 Topic 表在腾讯侧成立（此前只有阿里云 RocketMQ5 有）。实时卡新增可折叠「原始返回」(`data-note=cloud-raw-result`)，未映射字段不再从界面消失；1440 docOverflow 0。MCP cloud-detail 同源（consumer-client-topics → topicLag，source=trocket-client-detail；临时 key 已吊销）；阿里云回归：topicLag 有 broker_best_price_v2_cloud、consumer-connections 3 成员。版本 2.0.412，宿主 `20261130.183851-6bd023a`（pin `6bd023a`，GitHub `ca8cce7a`）；后端 5211/0（8 skipped）、控制台 2692/0/1 |
| 2.0.410–411 消费者实例 IP + 实例名环境判定 | 完成（2026-11-30 18:22） | **用户实报①「看不到消费者实例 IP 列表」**：新增只读 `consumer-connections`——ROCKETMQ5 `ListConsumerConnections`（hostname=IP）、TROCKET `DescribeConsumerClientList`（ClientAddr）；ALIKAFKA 从 `GetConsumerProgress.offsetList[].clientIp` 提取并为成员补 `ClientAddr` 别名；CKAFKA 保持 DescribeGroupInfo；ONS 无成员接口时如实说明。生产实测：aliyun 3 个（172.16.21.91/23.250/39.126，JAVA V4_8_0 集群消费）、TROCKET 1 个（10.69.6.225:35806）、ALIKAFKA 1 个（172.16.22.96）；1440/390 渲染通过、docOverflow 0；MCP cloud-detail 同源（3/1 条，临时 key 已吊销）。**用户实报②「腾讯云明显是测试环境」**：候选新增 `environmentHint/Conflict`（实例名正则），选择器显示「uat（实例名判定；来源登记 prod）」+ ⚠；TOPIC 抽验同样命中（QUICKFIXJ_BROKER_SIX_TIER_QUOTE 两条 prod 位置实例名 qa2/uat2 → AMBIGUOUS + hint=qa/uat）。版本链 2.0.410→411，宿主 `20261130.181832-909c327`（pin `909c327`，GitHub `feb58a49`）；后端 5210/0（8 skipped）、控制台 2691/0/1。**遗留**：来源侧把 uat2/qa2 实例登记为 prod 属数据配置问题，需按警示核对来源；ONS 4.0 客户端列表接口（OnsConsumerStatus）因该账号无实例暂不可验 |
| 2.0.404–409 E 项落地 + 多云位置修复 | 完成（2026-11-30 17:56） | **E 项（CloudMonitor）**：新增 `queue-metrics`（aliyun/AMQP，STS 账号 + CMS acs_amqp 两条指标，按 vhost 一次取回，30s 缓存）；生产实测 72 个队列数据点、AMQP 卡 20 行首行 0/0、注记消失；MCP cloud-detail 同源（72 条）并已吊销临时 key。**多云位置（用户实报 prod/qa 混用）**：该组目录有 2 条 prod 位置（TENCENT `rmq-4zpzjzpoe` / ALIYUN `rmq-cn-smw4ddxst08`）；旧逻辑取第一条且无环境时跨环境回退。现在候选>1 且未指定 provider 一律 `CLOUD_LOCATION_AMBIGUOUS`（与 environment 是否为空无关），前端选择项带「环境·厂商·地域」，选中后同时透传 environment+provider（effect 重取，修掉 setState 后旧闭包）。生产 REST：无环境/无 provider=AMBIGUOUS；prod+aliyun=ROCKETMQ5、订阅 Topic `broker_best_price_v2_cloud`；prod+tencent=TROCKET；qa=NOT_FOUND（不跨环境）。浏览器 1440/390：默认不显示任何云数据→选阿里云后请求带 `environment=prod&provider=ALIYUN`，出现「订阅 Topic（按 Topic 堆积）」行 0/5/58，docOverflow 0；拖拽回归 5/5、AMQP 指标卡 20 行无注记。版本链：2.0.404→409，宿主 `20261130.175230-c0c3299`（pin `c0c3299`，GitHub `1c897c8c`）；后端 5206/0（8 skipped）、控制台 2689/0/1。**数据观察与守卫**：腾讯位置实例名为 `uat2-rmq-5-tx` 却由来源 `tencent-prod-rocketmq` 登记为 prod（阿里云为 `prd-rmq-bond`）——2.0.409 在位置标签加 ⚠ 并点名「prod · 腾讯云 · uat2-rmq-5-tx，请核对来源配置」（`data-note=location-env-name-mismatch`，1440/390 实测）；来源侧环境标签需人工核对 |
| 版本漂移恢复 | 完成（2026-11-30 17:02） | 16:58 并行发布用未带 `-Dquotehub.app.version` 的包覆盖宿主，版本回读变 `dev`（console 产物仍为 2.0.403，含注记 chunk）；以同源 HEAD `df2df50` 重建并部署 `20261130.170107-df2df50`，回读一致、console 200；功能回归：拖拽 5/5、AMQP 注记 1440/390 均在（docOverflow 0） |
| 2.0.403 发版 + AMQP 指标注记 | 完成（2026-11-30） | 宿主 `20261130.164842-df2df50`（pin `df2df50`，GitHub `16cbccfe`）；生产实测 AMQP 队列卡 20 行且 `data-note="amqp-queue-metrics-limited"` 出现（指标两列不再无解释留白）；拖拽回归 5/5（v2.0.403、grips=6、291→351、刷新保持）；控制台 2685/0/1（2686） |
| 2.0.402 发版 + 实时卡拖拽修复 | 完成（2026-11-30） | 用户实报「表格无法拖动」根因=实时卡三族表未接列宽拖拽；修复后生产 5/5：徽标 v2.0.402、grips=6、291→351 无选区、偏好落 `infra.cloudLive.colWidths.v1`、刷新保持；契约测试 5 条（负控会咬）；控制台 2683/0/1、typecheck 0、lint 0；宿主 `20261130.163859-96b9bb7`、console 200 |

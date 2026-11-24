# DBX 一键导入（连接中心导出 → DBX 直导）

> 2026-11-24 新增。目标：把连接中心**去重后的全部连接**一键导出成 DBX 原生可直导的
> JSON，生产连接在 DBX 里天然只读；**文件永不含密码**。

## 用户路径

1. 连接中心工具条 → 「导出」下拉 → **DBX 连接配置（全部连接）**。
2. 下载 `dbx-connections.json`（`{ "format": "dbx-config", "connections": [...] }`）。
3. DBX（桌面/Web 同一套）：**设置 → 导入连接**，选择该文件；首次连接时补录密码。

> AI/agent 路径：`infra_connections` MCP 动作 `dbx-config`（只读）返回同一载荷
> （当前 key 可见范围 + 同款凭据裁剪），可直接落盘给用户导入。

## 产物语义

| 项 | 规则 |
|---|---|
| 去重 | 按 `db_type + host + port + database` 合并同一物理连接的多个环境行 |
| 环境标识 | 名称前缀合并全部环境标签（如 `[PROD/TEST] 订单库`）；未标环境为 `[未标环境]` |
| 生产只读 | 显式生产标签（prod/prd/intl-prd/live/生产）→ `read_only:true` + `is_production:true` + `production_badge_scope:"connection"`；**执行层**能否拦截取决于 DBX 版本（0.6.73 验到 `CONNECTION_READ_ONLY`；0.6.72-beta 的 `/api/query/execute` 不读该位，见下节），不把 DBX 当唯一保障 |
| 未标环境 | 按**只读兜底**（`read_only:true`）但**不冒充**生产（`is_production` 不出现），note 说明 |
| 测试/预发 | `TEST`/`staging` 等**不会**被误标只读 |
| 凭证 | `password` 恒空、`save_password:false`；username 属连接坐标（连接中心本就可见） |
| 跳过 | `skipped[]` 逐条说明：RDS/POLARDB 泛称无方言、RabbitMQ 缺管理端口、端点不可见、未支持类型 |
| 中间件 | KAFKA/ROCKETMQ → `db_type:"mq"` + `external_config{systemKind, extra{bootstrapServers|namesrvAddr}}`；REDIS/ELASTICSEARCH/NACOS/MILVUS 直映 |

### 端点解析（真实目录的形态，2026-11-24 三轮补强）

真实连接目录的端点字段并不统一：**早期只认 `host`+`port` 两个键，宿主 329 条实测里
146 条被误判「端点不可见」而跳过**（Kafka 只有 `bootstrap.servers`、RocketMQ 只有
`namesrvaddr`、ES 只有 `uris`、MySQL/PG 的 `host` 常是 `host:port` 合一体且没有
`port` 键、只读库只有 `roHost`）。现按下列顺序逐级回退，缺失时用产品默认端口兜底：

| 顺序 | 字段 | 形态 | 说明 |
|---|---|---|---|
| 1 | `host`（+`port`） | `10.0.0.1:3307` / `10.0.0.1` | 合一体自动拆；无端口按产品默认 |
| 2 | `endpointHost` | 同上 | 目录的行级端点摘要 |
| 3 | `roHost` | 同上 | 只读端点（用户名回退 `roUser`） |
| 4 | `bootstrap.servers` / `namesrvaddr` | `k1:9092,k2:9092` | 首条作坐标，**整串**进 mq `extra` |
| 5 | `uris` / `url` / `endpoint` | `https://es:9243`、`redis://h:6380/0` | 解析 scheme/host/port，去路径 |

默认端口：MySQL/PolarDB-MySQL 3306、PG/PolarDB-PG 5432、Redis 6379、ES 9200
（https 9243）、Kafka 9092、RocketMQ 9876、Nacos 8848、Milvus 19530。
未知产品**不猜端口**（照旧跳过并说明）。

## 真机复验（2026-11-24 二轮，DBX 0.6.73）

官方 Release `dbx-web_0.6.73_x86_64-browser-static.zip` 下载后按官方 `.sha256` 校验一致
（`bba1ad29…e127`），用**独立 `DBX_DATA_DIR`** 起 `dbx-web.exe`（`DBX_DISABLE_PASSWORD=1`），
页面未受污染。用产品导出器生成样例后：

| 检查 | 结果 |
|---|---|
| 导入 | DBX 0.6.73 的 save API 收 `{configs:[...]}`；`{format:"dbx-config", connections:[...]}` 由 DBX 前端 `im()` 原生识别（设置 → 导入连接直接可用） |
| 列表读回 | 3 条原样；`[PROD/TEST]` 行 `read_only=true / is_production=true / production_badge_scope=connection`；TEST 的 Redis/Kafka **无**只读标记 |
| 持久化 | `dbx.db → connections.config_json` 与上面逐字一致；`connection_secrets` **0 行**（密码为空字符串） |
| DBX MCP（0.4.144, `DBX_WEB_URL` 模式） | `dbx_list_connections` 可见三条（名称/主机/库/note 一致） |
| 只读生效 | 对 `[PROD/TEST] 订单库` 执行 `INSERT` → `CONNECTION_READ_ONLY ... SQL write blocked` |
| 同层负控 | 同库型、仅去掉 `read_only` 的连接执行同一 INSERT → **不报只读**，走到连接层（MySQL 连接超时 500）——拦截确由导出的标记驱动 |

> 所有验证只用测试/合成坐标（10.20.x.x 示例段），未触碰任何真实生产中间件。

## 真机复核（2026-11-25，本机 DBX 0.6.72-beta.20261119.2）

用同一份产品导出样例（`{format:"dbx-config", connections:[...]}`）在**隔离 `DBX_DATA_DIR`**
起本机 `dbx-web`（免密 `DBX_DISABLE_PASSWORD=1`，端口 4326）复跑：

| 检查 | 结果 |
|---|---|
| 导入 | `POST /api/connection/save` **200**，`{configs:[...], removedIds:[]}` 直接接受 |
| 列表读回 | 3 条原样；`[PROD/TEST] 订单库` 带回 `read_only=true / is_production=true / production_badge_scope="connection"`，`password=""`、`hasSecret=false`；两条 TEST 连接**无**只读/生产标记 |
| 执行层只读拦截 | **本版本未复现**：对只读连接 `POST /api/query/execute` 的 INSERT 与「删掉 read_only 的同型克隆」返回**同一条** `DBX-LEGACY-0001 / MySQL connection timed out`。即 0.6.72 的这个端点不读 `read_only`（0.6.73 记录的 `CONNECTION_READ_ONLY` 由其新执行链产生） |

**因此第二条防线必须在我们这侧**：导出只给**坐标**（不含密码），生产行恒带 `read_only+is_production`；
凡走 `exportToken`/RSA 签名的生产导出，使用方必须同时具备 DBX 侧只读设置与本仓审计留痕——
不把「DBX 会拦」当成唯一保障。复验 0.6.73 时请用其官方包，并记录 `GET /api/version` 的返回值。

## 真机验证记录（2026-11-24 一轮，DBX 0.6.72）

用**产品导出代码**（`InfrastructureDbxConfigExporter`）生成样例 →
`dbx-web 0.6.72`（Release browser-static 包的 Windows 版，独立 `DBX_DATA_DIR`）→
官方 Web API `POST /api/connection/save` 导入 → 再以 `@dbx-app/mcp-server 0.4.145`
（`DBX_WEB_URL` web 模式）复核：

- `GET /api/connection/list`：3 条连接原样读回；合并行 `[PROD/TEST] 订单库` 带
  `read_only:true / is_production:true / production_badge_scope:"connection"`，
  密码均为空字符串；TEST 的 Redis/Kafka **没有**只读标记。
- DBX 存储 `data/dbx.db → connections.config_json`：上述标记与 note 原样持久化，
  `connection_secrets` 0 行（没有任何密码进入密钥表）。
- DBX MCP `dbx_list_connections`：列表包含导出连接（名称/主机/库/note 一致）。
- 只读生效：对 `[PROD/TEST] 订单库` 执行 INSERT →
  `Error [CONNECTION_READ_ONLY]: ... has read-only protection enabled. SQL write blocked.`
- **同层负控**：同库型、仅去掉 read_only 的连接执行同一 INSERT → 不报只读，
  继续走到连接层（不可达 500）——拦截确由导出的 `read_only` 驱动，不是 SQLite/连接通用拒绝。

> 复现要点：`DBX_PORT`/`DBX_DATA_DIR`/`DBX_DISABLE_PASSWORD=1` 起 `dbx-web.exe`；
> MCP server 用 `DBX_WEB_URL` 指向它；样例文件由
> `mvn -o test-compile dependency:build-classpath` 后运行
> `io.github.dengmeiluan.infra.core.DbxSampleDump`（测试源码集，不随主代码发布）。

## 门禁（真交互）

`npm run verify:dbx`（自起预览 8874 + CDP 真点击）：入口在「导出」下拉 → 点击 →
`createObjectURL` 收到 Blob → `format=dbx-config` 且含 connections/skipped →
生产连接三件套（read_only/is_production/徽标）→ 全量密码空且 save_password=false →
成功提示含「条数/跳过/导入位置/无密码」。另：下载撤销延后 30s（1s 撤销在慢内核/无头
下会取消仍在写盘的下载，CDP 实测 `state=canceled`）。

## 边界

- 导出的是**全部去重连接**，不是当前筛选页——提示文案已写明。
- 端点不可见（凭据口径受限）的连接会进 `skipped[]`，不猜端点。
- 该能力是**只读导出**：不写任何状态、不触发刷新；权限沿用 `infra:connection:view`。

## 生产导出授权（2026-11-24 用户点名：超管 + 同网段 + RSA + OAuth）

导出文件里有生产端点坐标，所以**含生产行的导出**必须过三层；测试域行（dev/qa/uat）
不受影响，随时可用。

| 层 | 规则 | 失败时 |
|---|---|---|
| 权限 | 宿主必须把 `infra:connection:export-production` 授给超级管理员 | 403 `PRODUCTION_EXPORT_FORBIDDEN_PERMISSION` |
| 网段 | 来源 IP 必须落在 `allowed-cidrs`（空 = 全拒，fail-closed） | 403 `PRODUCTION_EXPORT_FORBIDDEN_IP` |
| 机器身份 | `require-signature=true` 时机器调用方必须 RSA 签名；浏览器超管走 OAuth 票据 | 403 `PRODUCTION_EXPORT_SIGNATURE_REQUIRED/INVALID` |

### OAuth（浏览器体验）

控制台点一次「DBX 连接配置（全部连接）」即可，用户看不到额外步骤：

1. `GET /dbx-config` 先试全量；
2. 403 且原因码 `EXPORT_TICKET_REQUIRED` → `POST /dbx-config/authorize`（超管 + 网段判定）
   拿 `code`（60s、一次性）；
3. `POST /dbx-config/token` 用 `code` 换 `token`（120s、一次性、绑定用户 + IP）；
4. 带 `X-Infra-Export-Token` 重试导出；token 用掉即失效。

`GET /dbx-config/authorization` 返回逐条要求（enabled / permissionGranted / ipAllowed /
requireSignature / trustedKeyCount），控制台据此给出「缺哪一层」的人话。
**仅测试环境**入口走 `?scope=non-production`，不需要授权；载荷里
`scope=non-production` + `omittedProduction=N` 如实写明省略了多少条。

### RSA（机器调用方）

方向不可反：**调用方持私钥、本机存公钥**。本机为指定服务器签发密钥对：

```http
POST /api/infrastructure/connections/dbx-config/partners
{"name": "ci-worker-01"}
```

需 `allow-partner-key-generation=true` 且过前两层守卫。响应里的 `privateKeyPem`
**只出现这一次**，装到对方服务器；本机只把公钥写进
`~/.infra/connection-export/trusted-keys.json`（或 `partner-key-file` 指定）。
对方请求签名串：

```
METHOD \n PATH?QUERY \n TIMESTAMP \n NONCE \n sha256Hex(body)
```

算法 `SHA256withRSA`，头为 `X-Infra-Export-Key/Timestamp/Nonce/Signature`；
时间戳超容差（默认 300s）或 nonce 复用一律拒绝。

### 配置示例

```yaml
infrastructure:
  connection-export:
    enabled: true
    allowed-cidrs: ["10.20.0.0/16", "172.18.0.0/16"]   # 与运行服务器同网段
    trust-forwarded-for: false                          # 仅在可信反代之后才开
    require-signature: false                            # true = 机器调用必须签名
    trusted-keys:                                       # keyId → Base64(DER)/PEM 公钥
      ci-worker-01: "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8A..."
    allow-partner-key-generation: false                 # 生成密钥对需显式开启
    allow-mcp-production-export: false                  # MCP 默认只出测试域
```

### 中间件类型覆盖（真机 0.6.73 逐类导入验证）

导出器会产出的 8 种 `db_type` 全部在隔离实例里导入并读回成功：
`mysql` / `postgres` / `redis` / `elasticsearch` / `nacos` / `milvus`，
以及 KAFKA/ROCKETMQ 映射的 `mq`（带 `external_config.systemKind` + bootstrap/namesrv）。
RabbitMQ（缺管理端口）、RDS/POLARDB（泛称无方言）如实进 `skipped[]`，不猜。

### 多实例部署（授权状态必须共享）

生产导出授权有**三份状态**，部署多实例时各有归属：

| 状态 | 存放 | 多实例要求 |
|---|---|---|
| OAuth 授权码 / 令牌 | `InfrastructureCache` | 宿主接共享存储（Redis）。**不接则票据不跨实例**——负载均衡打到另一台会报「授权码无效」，这是部署前提不是缺陷 |
| 签名 nonce 去重 | `InfrastructureCache` + 进程内表 | 同上；共享后「A 验过的 nonce，B 必须拒」 |
| 伙伴公钥 | `partner-key-file`（本地文件） | **各实例挂同一份**；漏挂的实例对已登记 keyId fail-closed（签名无效） |

`ProductionExportMultiInstanceTest`（4 例）把这三条钉住：A 签发的票据 B 能消费且仍一次性、
跨实例重放被拒、B 未挂公钥文件时拒绝、以及**未接共享 cache 时票据不跨实例**的显式边界。
签发密钥对（`POST /dbx-config/partners`）只写**本机**文件——多实例下需运维把该文件同步到其余实例
（或改用共享挂载），否则会出现"在一台上签发、另一台不认"。

### MCP 侧

`infra_connections.dbx-config` 默认只导出测试域行，`omittedProduction` 如实计数并附
可行动 `note`。要生产坐标必须同时具备：
- key 权限含 `infra:connection:export-production`；
- 且（宿主显式 `allow-mcp-production-export=true`，**或**控制台签发的
  `exportToken`（`audience=mcp`，120s 一次性）作为参数传入）。

**令牌从哪来（控制台）**：MCP 面板 04「密钥台账」卡头 →「生产导出令牌」。仅当登录态含
`infra:connection:export-production` 时渲染；点击走 OAuth 两步换取 `audience=mcp` 的一次性令牌
（120s，用掉即失效），页面只显示这一次，并明说「它不是 MCP key、导出不含密码」。
门禁 `npm run verify:mcp-export-token`（6/6，含**真负控**：去掉该权限后入口不渲染）。

```json
{"tool": "infra_connections", "action": "dbx-config", "arguments": {"exportToken": "…"}}
```

## 指定机器一键拉取（「某台机器拿生产配置，导入它自己的 DBX」）

用户原话：「某类、某台机器支持获取生产秘钥，让他导入到这台服务器的 DBX 中，并且配好生产只读，
限制人群，限制机器，减少秘钥扩散」。三层限制全部在**服务端**判定，机器侧只证明身份：

| 限制 | 落点 | 运维动作 |
|---|---|---|
| 限制人群 | key 权限需含 `infra:connection:export-production` | 只授给超级管理员角色 |
| 限制机器 | RSA 私钥签名，服务端只存公钥 | 本机 `POST /dbx-config/partners` 签发，私钥**只回一次**交给那台机器 |
| 限制网络 | 来源 IP 必须在 `allowed-cidrs` | 配置成与运行服务器同网段 |

机器侧（无依赖脚本 `console/scripts/dbx-partner-pull.mjs`）：

```bash
INFRA_EXPORT_URL=https://infra.example.com/api/infrastructure/connections/dbx-config \
INFRA_EXPORT_KEY_ID=ci-worker-01 \
INFRA_PRIVATE_KEY_FILE=/etc/infra/export.key \
INFRA_ACCESS_TOKEN=<宿主登录态，可选> \
node dbx-partner-pull.mjs --out dbx-connections.json
```

拿到文件后 DBX「设置 → 导入连接」即可；生产行自带 `read_only/is_production/badge`，
DBX 侧任何写入都会被 `CONNECTION_READ_ONLY` 拦住。私钥**永不进入**导出文件与日志。

签名串（两侧各有一条测试钉死，跨语言漂移会同时红）：

```
METHOD \n PATH?QUERY \n TIMESTAMP \n NONCE \n sha256Hex(body)
```

**门禁** `npm run verify:dbx-partner`（7/7，零依赖不出网）：正常签名导出落盘 /
生产只读三件套 / 文件无密码 / **错机器被拒** / **重放被拒** / **时间戳超容差被拒** /
仅测试域省略数如实。服务器侧 `ProductionExportPartnerKeyTest` 覆盖同一签名串。

**本机真机闭环（DBX 0.6.73）**：门禁产物 `pulled.json` → `POST /api/connection/save`
导入 → 列表读回 `read_only=true / is_production=true / badge=connection / password=""` →
`dbx-mcp 0.4.144` 对该连接执行 INSERT → `CONNECTION_READ_ONLY ... SQL write blocked`。
仅使用测试/合成坐标。

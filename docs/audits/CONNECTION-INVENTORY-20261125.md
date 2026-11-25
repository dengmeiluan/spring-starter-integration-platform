# 连接资源清册 · 思维导图（全环境只读，2026-11-25 生产实测）

> 数据来源：quotehub 生产 MCP `infra_connections.list` + `.related`（只读 key，allow-write=false；**未调用任何写动作、未取凭据明文**）。
> Excel：`D:/idea_project/connection-inventory/连接资源清册_全环境_20261125.xlsx`

```mermaid
mindmap
  root((连接资源清册 全环境 2026-11-25))
    范围
      目录总数 329
      qa 连接 108（有资源 101 / 零 7）
      uat 连接 106（有资源 99 / 零 7）
      prod 连接 115（有资源 104 / 零 11）
    资源生成
      有资源 304
      零资源 25 = UNKNOWN 21(无扫描器) + ZERO 4(计数为0)
      反查不可得 0
      资源行合计 1303870
      related p50/p95/max 76/279/813ms
      census 全环境 329 行 399ms
    元数据组成 七组
      七组齐全 308/329
      缺失只在端点/资源反查 21(无扫描器产品)
      身份/坐标/环境/健康/凭据 0 缺失
    按产品
      REDIS 72
      KAFKA 66
      MYSQL 46
      POLARDB_MYSQL 41
      ROCKETMQ 31
      POLARDB_POSTGRESQL 21
      ELASTICSEARCH 17
      OSS 6
      RABBITMQ 6
      MILVUS 5
    元数据组成(每连接七组)
      身份: connectionId/productType/instanceId/instanceName
      配置坐标: namespaceId/group/dataId/configFormat
      环境来源: environment/providerType/category/regionId
      端点(按key口径裁剪): endpointSummary/detailFields
      健康验证: healthState/healthReasonCode/lastVerifiedAt/latencyMs/stale
      凭据态(仅状态位): secretState/allowedRevealFields/allowedCopyFormats
      资源反查: resources[]/configs[] + resourcesTotal/resourceCount/truncated
    资源最多 TOP8
      qa MYSQL mysql_third_conn = 40473
      qa POLARDB_MYSQL polar_general_conn = 40468
      qa POLARDB_MYSQL polar_hehe_conn = 40468
      qa POLARDB_MYSQL polar_platform_conn = 40468
      qa POLARDB_MYSQL polar_trade_conn = 40468
      qa POLARDB_MYSQL polar_data_conn = 40467
      qa POLARDB_MYSQL polar_datapush_conn = 40467
      qa POLARDB_MYSQL polar_datasync_conn = 40467
    零资源(需复核)
      qa CANAL canal_instance_conn
      uat CANAL canal_instance_conn
      prod CANAL canal_instance_conn
      qa DINGTALK dingtalk_onshore_conn
      uat DINGTALK dingtalk_onshore_conn
      prod DINGTALK dingtalk_onshore_conn
      prod ELASTICSEARCH es_innodealing_conn
      prod ELASTICSEARCH es_intl_conn
      prod ELASTICSEARCH es_onshore_conn
      qa KETTLEPACK kettlepack_onshore_con
```

## ⚠ 可达性与零资源结论（2026-11-25 批量实测）

**可达性（测试域 214 条全部跑过只读校验）**：可达 **170** ／ 不可达 **31** ／ 无只读校验器 **10**
（CANAL/DINGTALK/KETTLEPACK/ORACLE/OSS/SQLSERVER）／ 认证失败 1 ／ 权限受限 2。
生产 115 条按底线**拒绝校验**，保持「未校验」。健康态是目录派生值，**不等于可达**。

**零资源结论（25 条）**：
- **测试域 14 条全部**属于没有资源扫描器/资源模型的产品（CANAL 2 / DINGTALK 2 / KETTLEPACK 2 / ORACLE 2 / OSS 4 / SQLSERVER 2）
  —— 连接能解析，但没有可发现的资源类型，不是漏扫。
- **生产 11 条**：2026-11-25 2.0.155 起已按**目录只读**（物化计数表，不探测生产中间件）扫描；
  其中 **7 条无扫描器**（CANAL/DINGTALK/KETTLEPACK/ORACLE/OSS×2/SQLSERVER 各 1）、
  **4 条计数表明确为 0**（`es_innodealing`、`es_intl`、`es_onshore`、`rocketmq_intl`）——这 4 条需核实来源扫描覆盖。
- **ORACLE / SQLSERVER 是数据库却没有登记扫描来源——真实覆盖缺口，值得补源。**

## 逐连接元数据组成与资源生成（2026-11-25 · 2.0.155 全环境目录只读）

本次用只读 key（VIEWER / allow-write=false / `credentialScope=endpoint` / 环境 qa+uat+prod）一次拉齐
`infra_connections.list`（329 行 / 1.3s，48 字段）与 `infra_connections.census`（329 行 / 399ms）：
**生产行只读目录表，不探测生产中间件**；key 用后已吊销，快照不含任何凭据明文。

| 口径 | 结果 |
|---|---|
| census 全环境 | `scanned=329`（qa 108 / uat 106 / prod 115）、`withResources=304`、`ZERO=4`、`UNKNOWN=21`、`resourceRows=1,303,870` |
| 与「反查无行 25」对账 | **25 = 21 UNKNOWN（无扫描器）+ 4 ZERO（计数表明确为 0）**，两条口径闭合 |
| 可达性 | `reachable=170` / `unreachable=31` / `neverVerified=128`（128 含全部 115 条生产：底线只读目录、不做连通校验） |
| 七组元数据组成 | **308/329 七组齐全**；21 条缺失落在「资源反查」（无扫描器产品），其中 6 条还缺端点；**身份/配置坐标/环境来源/健康验证/凭据态 0 缺失**（2.0.157 起同口径可由 `census` 行内 `metadataGroups` + `summary.composition` 直接回答，生产实测 325ms） |
| 产物 | Excel 新增「逐连接元数据组成」「资源生成核对」「元数据组成汇总」三张表；原始快照 `D:/idea_project/connection-inventory/inventory_raw_20261125.json` |

## 元数据新鲜度（2.0.158 生产实测，2026-11-25）

`infra_connections.census` 自 2.0.158 起行内返回 `scan`（最近一次扫描事实）与
`summary.freshness`（fresh/stale/neverScanned/failing/oldestScanAgeSeconds/maxScanDurationMillis），
**只读目录表、不触达任何中间件**——看新鲜度本身不产生数据面压力。

生产实测（只读 key，qa+uat+prod，用后吊销）：

| 口径 | 结果 |
|---|---|
| 扫描 | `scanned=329`，`rowsWithScan=329`，census 510ms（含计数+组成+新鲜度三层） |
| 新鲜度（窗口 1800s） | **fresh=97 / stale=211 / neverScanned=21 / failing=41**（2.0.160 UTC 修正后） |
| 最旧 | `oldestScanAgeSeconds=7,994,078`（≈92.5 天）；样本 `es7_intl_conn` 年龄 ≈ 35min（与 14:13 那次扫描一致） |
| 含义 | 宿主 `infrastructure.resource-catalog.enabled` 默认 **false**——周期扫描不跑，元数据只随历史手动刷新更新 |

**2.0.160 时区修正（关键）**：`infra_resource_scan_state` 的 TIMESTAMP 按 UTC wall-clock 写入，
读取若按系统时区（Asia/Shanghai）会整体 **+8h**——2.0.158 首版实测「刚刷完仍 8 小时前」即此因；
同口径 UTC 换算后年龄回到真实值（样本 35min 与扫描时刻吻合）。

### 生产 30 分钟刷新可行性（2.0.165 实测，2026-11-25/26）

**结论：可以，且余量很大——生产 115 条里可刷的 98 条实测约 2 分钟刷新完；稳态上界 30 分钟。**

做法（2.0.165）：把「串行按 dev→qa→uat→prod 排队」改为**生产优先 + 有界并行**（派发池 =
`max-concurrent-sources`，默认 4，与协调器工作池同大——峰值并发不增，只消除排队）；批次复用 TTL
独立为 `scan-batch-reuse-ttl-seconds=1500`（25min 到期 + ≤5min 节拍 = **稳态上界 30min**），
结构枚举仍按 7200s 跳过，不加重列/索引重读。

实测时间线（只读 key，census 每 2min 采样）：

| 时刻 | prod fresh | prod stale | never | failing | min age |
|---|---|---|---|---|---|
| 23:52:17（首轮刚起） | 0 | 108 | 7 | 10 | 5892s |
| 23:54:18（+2min） | **98** | **10** | 7 | 10 | **0s** |
| 00:02:20（重启后首轮，00:00:40 起扫） | **98** | 10 | 7 | 10 | **1s** |

- 98/115 = 生产可扫描连接全部在 **2 分钟内**刷新；`stale=10` 与 `failing=10` 是同一批失败源
  （连接不通/凭据能力缺失），刷新动作改变不了它们；`never=7` 是无扫描器产品（CANAL/DINGTALK/
  KETTLEPACK/ORACLE/OSS/SQLSERVER 类）——**这是数据面事实，不是刷新节奏问题**。
- 压力上界：每轮派发并发 ≤4、单源扫描超时 30s；稳态每 5min 只真扫「TTL 到期」的来源
  （约 1/5～1/6），不会每轮全量重打中间件。

### 稳态实测与剩余边界（2.0.169/170，2026-11-26 01:05–01:09）

prod 每 2 分钟采样：**fresh=104/115 恒定**，refreshable（SUCCESS/PARTIAL）**104/104**，
`maxRefreshableAge` 1202s → 159s → 279s（均 < 1800s，30 分钟上界成立）；remaining = failed 4 + never 7。

- **4 条 FAILED 根因（只读端点 TCP 探测）**：`es_innodealing_conn` 172.16.1.1:9200 **CLOSED**、
  `es_intl_conn` 172.16.1.1:9300 **CLOSED**、`es_onshore_conn` 172.16.50.57:9200 **CLOSED**、
  `rocketmq_intl_conn` 9876 **OPEN** 但 NameServer 扫描 30s 超时——网络/服务侧或 ACL，任何刷新节奏都改变不了。
- **7 条 never**：无扫描器产品（CANAL/DINGTALK/KETTLEPACK/ORACLE/OSS/SQLSERVER 类），属产品覆盖缺口。
- **census 扫描并发期偶发 >2s**：00:59–01:03 三次 `-32004`；2.0.170 加 15s 短缓存（单飞、按 key 身份+作用域+参数分桶，
  刷新后失效，cache.hit/ageMs 如实回显）。单次仍超软预算时按既有契约转异步（taskId + tasks/get），不是挂起。

### PARTIAL 口径修正（2.0.167/168，2026-11-26）

写入侧只在 SUCCESS 更新 `last_success_at`；读取侧若也要求它非空，**PARTIAL（部分成功）永远显旧**——
生产 10 条 fail 里多数是 PARTIAL。修正：`fresh` = SUCCESS **或 PARTIAL** 且年龄 ≤ 窗口，
`scan.freshBasis` 标明依据；`summary.freshness` 增加 `partial`/`failed` 分列，`failing` 仍为和。
实测（CARD 2.0.168）：prod **fresh 102/115**（partial 6 / failed 4 / never 7；
freshBasis SUCCESS 104 / PARTIAL 4），控制台陈旧读数同步对齐（成功优先、否则最近尝试）。

**2.0.165 终态（2026-11-26 00:21，CARD `2.0.165.RELEASE`）**：prod **98/115 fresh**
（fail 10 / never 7，min age 121s）、qa **93/108**、uat **78/106**；宿主闭环 19/19（SKIP 1）。
结论：生产 30 分钟内刷新**可行且已达成**——可刷的 98 条在约 2 分钟内刷新完；
另 17 条（10 条连接失败 + 7 条无扫描器）是数据面事实，任何刷新节奏都改变不了。

**定向刷新证真（仅测试域，2026-11-25）**：一条 QA Elasticsearch 连接 `lastSuccessAt`
停在 **2026-11-12（13 天前，FAILED）** → `POST /resource-locator/{resourceKey}/refresh-single`
**158ms** → 扫描 `SUCCESS`、`lastSuccessAt=now`、`scanAgeSeconds=0`、`fresh=true`（窗口 30s）。
证明闭环：**先看见旧（census.scan）→ 只刷旧的那一个源（不扫全量）→ 立刻变新可验证**，
对中间件的压力限于单源一次只读枚举。

结论：**「最新最全」的断点不在读取（读取已 ≤1.1s），在刷新节奏**。可行动路径：
① 打开宿主目录扫描并设置新鲜度目标；② 用「最旧优先、单轮限量」的陈旧重扫把有限预算花在旧源上；
③ 用 `census.scan` 的 fresh/stale/never 分布验证「哪些连接旧了、刷完有没有变新」。
生产写底线不变：扫描只读元数据、不写中间件；生产可写能力/凭证仍永不暴露。

产物对照：`D:/idea_project/connection-inventory/连接资源清册_全环境_20261125.xlsx`
（逐连接行含七组勾选、资源数、生成状态、可达/连通/健康/最近校验）。

**不可达 31 条归因**（测试域只读校验结果）：

| 归因 | 条数 | 说明 / 建议 |
|---|---|---|
| 目标端点不可达 | 25 | ROCKETMQ 15、MYSQL 4、MILVUS 2、REDIS 2、KETTLEPACK/ORACLE/SQLSERVER 各 1：核网络/白名单/端口/服务 |
| 来源缺可用凭据能力 | 4 | KAFKA 3 + ES 1（`CREDENTIAL_CAPABILITY_NOT_AVAILABLE`）：来源要补 SASL/账号凭据（测试域） |
| 权限受限 | 2 | POLARDB_POSTGRESQL（qa/uat）：只读账号缺元数据读权限，补最小只读权限 |
| 凭据被拒（认证失败） | 1 | ES uat：核对账号/密钥有效性 |
| 该产品无校验器 | 1 | CANAL 报 UNREACHABLE 但健康码是 `VERIFICATION_NOT_APPLICABLE`——该状态不是可达真值 |

## MCP 复现与取消契约（2.0.152，可重跑）

清册不再只靠脚本产出：连接×资源清册已是只读动作 `infra_connections.census`。
下面四条即可复现本页所有数字（只读 key，建议 `environments=["qa","uat"]`）。

```text
POST /quotehub/infra-mcp        Authorization: Bearer <只读key>
{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"infra_connections",
 "arguments":{"action":"census","maxConnections":500}}}
→ summary{totalConnections,scanned,truncated,withResources,zeroResources,unknownResources,
          resourceRows,reachable,unreachable,neverVerified,byEnvironment,byProductType,unknownByProduct}
  rows[]{connectionId,name,instanceId,instanceName,productType,environment,namespace,
         healthState,connectivityStatus,lastVerifiedAt,reachable,resourceCount,resourceStatus}
  zeroResourceConnectionIds[] / unknownResourceConnectionIds[]

{"...":"infra_connections","arguments":{"action":"related","connectionId":"<id>","limit":200}}
{"...":"infra_connections","arguments":{"action":"verify","connectionId":"<测试域id>"}}   # 生产 fail-closed
{"...":"infra_resources","arguments":{"action":"table-metadata","resourceKey":"<key>",
 "structureVariantId":"<id>"}}   # columns/indexes/ddl/estimatedRows（statistics 口径）
```

**2.0.150 生产实测**（scoped key，qa/uat）：`census` **293ms**，`scanned=214`，
**214/214 行带 `instanceId`/`instanceName`**，`unknown=14` 且
`unknownByProduct={CANAL:2, DINGTALK:2, KETTLEPACK:2, ORACLE:2, OSS:4, SQLSERVER:2}`
——与「零资源 25（测试域 14 无扫描器 + 生产 11 未探测）」口径一致：
**计数表没有行 ≠ 资源数为 0**（`resourceStatus=UNKNOWN`）。

**取消 / 异步续传（2.0.151/152，已生产验收）**
- 超 2s：`-32004` + **`error.data={asyncAccepted:true, taskId, resumeMethod:"tasks/get", hardCeilingMs:180000}`**；
- 随时：`notifications/cancelled{requestId:<原 JSON-RPC id>}`；
- 终态：`tasks/get` 回 **`result.status=CANCELLED`**（不是错误码）；
- 生产实测：`verify` 转异步 → 取消 → `status=CANCELLED`（finishedAt 2.4s），全程 **2757ms**。
- 读接口延迟普查：10 个接口全部 **<2s**（census 138ms、related 105ms、search 648ms、sources 357–1041ms）。

**边界**：生产可写永禁、生产可写凭证永不暴露；校验只对测试域；作用域外参数直接 `-32602`（不降级为不过滤）。

## 纯文本版
```
连接资源清册 2026-11-25（全环境只读）
├─ 范围：目录 329 ｜ qa 108(有资源101/零7) ｜ uat 106(有资源99/零7) ｜ prod 115(有资源104/零11)
├─ 资源：有资源 304 ｜ 零 25 ｜ 不可得 0 ｜ 资源行合计 1,303,751
├─ 延迟：related p50 76ms / p95 279ms / max 813ms（回包上限 200，截断位如实回传）
├─ 按产品：REDIS 72，KAFKA 66，MYSQL 46，POLARDB_MYSQL 41，ROCKETMQ 31，POLARDB_POSTGRESQL 21，ELASTICSEARCH 17，OSS 6，RABBITMQ 6，MILVUS 5，CANAL 3，DINGTALK 3，KETTLEPACK 3，ORACLE 3，POSTGRESQL 3，SQLSERVER 3
├─ 按健康态：UNKNOWN 210，HEALTHY 72，BLOCKED 47
├─ 元数据组成（每连接七组）
│   ├─ 身份：connectionId / productType / instanceId / instanceName
│   ├─ 配置坐标：namespaceId / group / dataId / configFormat
│   ├─ 环境来源：environment / providerType / category / regionId
│   ├─ 端点（按 key 口径裁剪）：endpointSummary / detailFields
│   ├─ 健康验证：healthState / healthReasonCode / lastVerifiedAt / latencyMs / stale
│   ├─ 凭据态（只有状态位）：secretState / allowedRevealFields / allowedCopyFormats
│   └─ 资源反查：resources[] + configs[]；resourcesTotal 为真值，resourceCount 为本页返回
├─ MCP 契约（2.0.152）
│   ├─ 清册：infra_connections.census（214/214 带 instanceId/instanceName；unknownByProduct 区分无扫描器）
│   ├─ 取消：notifications/cancelled(requestId) → tasks/get 回 result.status=CANCELLED
│   └─ 续传：-32004 error.data.taskId / resumeMethod=tasks/get / hardCeilingMs=180000
├─ 资源最多 TOP8
│   ├─ qa MYSQL · mysql_third_conn → 40473
│   ├─ qa POLARDB_MYSQL · polar_general_conn → 40468
│   ├─ qa POLARDB_MYSQL · polar_hehe_conn → 40468
│   ├─ qa POLARDB_MYSQL · polar_platform_conn → 40468
│   ├─ qa POLARDB_MYSQL · polar_trade_conn → 40468
│   ├─ qa POLARDB_MYSQL · polar_data_conn → 40467
│   ├─ qa POLARDB_MYSQL · polar_datapush_conn → 40467
│   └─ qa POLARDB_MYSQL · polar_datasync_conn → 40467
└─ 零资源 25 条（反查成功无目录行：核来源扫描覆盖）
    ├─ qa CANAL · canal_instance_conn
    ├─ uat CANAL · canal_instance_conn
    ├─ prod CANAL · canal_instance_conn
    ├─ qa DINGTALK · dingtalk_onshore_conn
    ├─ uat DINGTALK · dingtalk_onshore_conn
    ├─ prod DINGTALK · dingtalk_onshore_conn
    ├─ prod ELASTICSEARCH · es_innodealing_conn
    ├─ prod ELASTICSEARCH · es_intl_conn
    ├─ prod ELASTICSEARCH · es_onshore_conn
    ├─ qa KETTLEPACK · kettlepack_onshore_conn
    ├─ uat KETTLEPACK · kettlepack_onshore_conn
    ├─ prod KETTLEPACK · kettlepack_onshore_conn
    ├─ qa ORACLE · oracle_datasync_conn
    ├─ uat ORACLE · oracle_datasync_conn
    ├─ prod ORACLE · oracle_datasync_conn
    ├─ qa OSS · oss_onshore_conn
    ├─ uat OSS · oss_onshore_conn
    ├─ prod OSS · oss_onshore_conn
    ├─ qa OSS · oss_sftp_conn
    ├─ uat OSS · oss_sftp_conn
    ├─ prod OSS · oss_sftp_conn
    ├─ prod ROCKETMQ · rocketmq_intl_conn
    ├─ qa SQLSERVER · sqlserver_datasync_conn
    ├─ uat SQLSERVER · sqlserver_datasync_conn
    └─ prod SQLSERVER · sqlserver_datasync_conn
```

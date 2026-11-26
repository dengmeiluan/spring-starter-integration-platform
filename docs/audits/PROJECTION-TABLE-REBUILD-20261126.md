# 投影/派生表重建记录（2026-11-26 生产维护）

> 本文只记录**数据面维护动作**与**对应代码变更**的实测证据。事故归因与外部存储层
> 停摆见 `docs/FULL-STACK-AUDIT.md` §6.3–6.5（并行会话在写），此处不重复。

## 1. 为什么重建

生产共享 qa PolarDB 上，`infra.*` 的投影/派生表长期被「整表删除+重灌 / 全列 ON CONFLICT
upsert」刷新。集群的 6 个复制槽把最老 xmin 钉在 `291947406`（catalog 表 age≈27 万事务），
**任何早于该快照的死元组都无法回收**——`VACUUM FULL` 实测跑完 55s 堆大小不变
（1,195MB → 1,199MB），`CREATE INDEX CONCURRENTLY` 两次被卡在 Lock 数小时。

后果（修复前实测）：

| 表 | 活跃行 | 物理大小 | 倍率 |
|---|---|---|---|
| infra_resource_search_doc | 49,179 | 1,570 MB | ~60x |
| infra_resource_catalog | 1,408,485 | 18–19 GB | ~10x |
| infra_resource_logical_group | 49,183 | 1,092 MB | ~40x |
| infra_connection_search_doc | 329 | 84 MB | ~400x |
| infra_unified_search_doc | 48,409 | 130 MB | — |
| infra_facet_value | 189,957 | 95 MB | — |

典型症状：同一 SQL 直连 JDBC 4–10ms，应用侧恒 2.1s；703 行的源注册表 `count(*)`
实测 40s；`CREATE INDEX CONCURRENTLY` 排队互相锁死 7.8h。

## 2. 做了什么（2026-11-26 02:0x–10:5x，生产）

全部只动 **infra schema 的派生投影**，行内容逐字拷贝（`INSERT ... SELECT`），
换名走单事务 `ALTER TABLE ... RENAME`（短暂 AccessExclusive），旧表随后 DROP。

| 表 | 方法 | 结果 |
|---|---|---|
| `infra_resource_search_doc` | 新表 + 拷贝 49,179 行 + 重建 5 索引 + 新增 `pg_trgm` GIN（`public.gin_trgm_ops`，含 pg_search BM25 索引的逐字重建） | 1,570MB → **48MB**；ILIKE 走 bitmap 索引（18 命中 0.1–0.3ms） |
| `infra_resource_catalog` | 新表 + 拷贝（排除生成列 `logical_identity`）+ 重建 10 索引 | 19GB → **1,351MB** |
| `infra_resource_logical_group` | 同款 + 4 索引 | 1,092MB → **24MB** |
| `infra_connection_search_doc` | 同款 + 7 索引 | 84MB → **4MB** |
| `infra_unified_search_doc` | 同款 + 索引 | 130MB → **60MB** |
| `infra_facet_value` | 同款 + 6 索引 | 95MB → **87MB** |

配套处置：
- 取消两条卡在 Lock 7.8 小时的 `CREATE INDEX CONCURRENTLY`（catalog 分片索引；取消后
  换名的 AccessExclusive 立刻通过）。取消我早前探针遗留的 4 条 catalog 全表 `count(*)`
  孤儿查询。
- 重建后索引与序列名全部改回规范名（`idx_*`、`uk_*`、`infra_resource_catalog_id_seq`）。
- 每次重建后重启应用一次（清掉服务端 prepared 计划对旧 relfilenode 的绑定）。

## 3. 对应代码变更（2.0.185–2.0.188，均已发版并生产验证）

| 版本 | 变更 | 现场依据 |
|---|---|---|
| 2.0.185 | 交互读/维护**双池隔离**：HTTP 过滤器标 `INTERACTIVE` → 独立 read 池（连接等待 1.5s 快速失败）；异步投影查询把提交时标记带进池线程 | 单池 8 连接被扫描/预热 5s 超时语句占满后，交互一律 2.1s |
| 2.0.186 | 随版发布（并行会话的在飞上限 8/SERVER_BUSY） | — |
| 2.0.187 | stats/facets **独立 4 线程执行器** | mapper DEBUG 实证：检索 SQL 6–10ms，但 stats 4–6 条 ×0.8–1.6s 占满同一 8 线程执行器，检索排队 |
| 2.0.188 | **瞬时空清册不入缓存**（totalConnections=0 且未截断 → 跳过 15s/5min 缓存） | 快照发布窗口内 list 瞬时 0 行，census 缓存后 5 分钟一直回 0 行（实际发布后 329 行） |

测试：全量 **4,682 / 0**（含 `InfrastructureReadRouteTest` 4 例、
`McpResourceSearchCacheTest` 3 例、`emptyCensusIsNotCached` 1 例）。
发版：starter `mvn deploy` → quotehub pin → `release.py`；生产 `serverInfo=2.0.188.RELEASE`。

## 4. 实测效果

健康窗口（邻居无长查询、缓存热）3 分钟内 24 次采样：

- `infra_resources.search` ×3 关键词 ×每 10s：**24/24 全部 ≤220ms**（p95 152ms、min 93ms），
  `total` 为真实计数（users=18、order=1163、quickfix…bak=0）。
- `infra_connections.census`：**101–142ms**（命中缓存/旧值窗口）。
- 冷查询（首算、未命中缓存）：`users` 1.7s、`order` ~1s——仍在 2s 内。

冻结窗口（外部 `WITH param` 2,720s / `yield_spread` IPC 1,023s 等）：`select 1` 毫秒，
但 329 行表 `count(*)` 8–84s；此时所有工具按 2s 软预算转 `ASYNC_ACCEPTED`+`tasks/get`，
**不是请求挂死**。这是共享实例的存储层停摆，非本仓 SQL（见 FULL-STACK-AUDIT §6.5）。

## 5. 后续建议（未做，需决策）

1. 把 infra 存储从共享 qa 库迁到**独立实例**，或要求库 owner 处置 6 个复制槽
   （`retained≈342GB` 与最老 xmin 钉住会让任何表都永久膨胀）。
2. `infra_unified_search_doc`（60MB/48k 行）与 `infra_facet_value`（87MB/19 万行）
   仍是中等体量，若继续膨胀可同法再重建。
3. 任何「清库/重建」操作必须单条串行执行 `CREATE INDEX CONCURRENTLY`（两条并发会
   互相等待锁）；本仓 2.0.173 的异步索引初始化器已在生产留下过 7.8h 的锁等待。
4. 重建期间避免同一表上并发 DDL；本次因两条僵尸 CIC 占 SUE，换名曾被阻塞，
   取消后才通过。

## 6. 复现/复核命令

```bash
# 大小与行数（只读）
cd /d/idea_project/_scratch && python -X utf8 prod_sql_runner.py '["select relname, reltuples::bigint, pg_size_pretty(pg_total_relation_size(oid)) from pg_class where relname like '"'"'infra_%'"'"' and relkind='"'"'r'"'"' order by 3 desc limit 12"]'
# 延迟探针（临时只读 key，验后撤销）
python -X utf8 prod_latency_183.py
# 后端全量
cd infrastructure-spring-boot-starter && mvn -o clean test
```

## 7. 2026-11-26 11:3x 追加观测：集群级 LWLock 楔死（外部）

- `pg_stat_activity` 实测（只读）：`announcement_chunk.document_chunk_v2` 的批量 INSERT、
  其 autovacuum 与 BM25 检索查询同时卡在 `LWLock` / `Lock` 达 **42,000+ 秒（11.7 小时）**，
  彼此与 autovacuum 互相等待；同实例上我方 1 行查询（published 快照 record count）
  也要 **70 秒**。
- 影响：该窗口内所有交互（含我们 48MB 的检索投影）都会被 2s 软预算截断转
  `ASYNC_ACCEPTED`；健康窗口实测仍为 search 24/24 ≤220ms、census 101–234ms。
- 处置：非本仓 schema，未介入（不杀他人会话、不做 DDL）。建议库 owner 按
  pid+query 核对后处置该批会话；我方 2.0.189 起的「最后成功快照兜底 + 10s 熔断」
  与 2.0.188 起的「空清册不缓存」已保证这种窗口里列表/清册**明确降级而不伪装**。

## 8. 启动洪峰错峰（2.0.192）

- 现场规律：每次重启后前 2–4 分钟所有请求恒 2.1s 转异步，随后恢复 100–200ms。
- 措施（均可配）：检索预热延迟 15s（`infrastructure.search.warmup-delay-millis`）、
  连接快照预热延迟 10s（`infrastructure.connection.warmup-delay-millis`）、启动对账
  （1.4M 行 catalog DISTINCT）延迟 120s（`infrastructure.catalog.bootstrap-check-delay-millis`）；
  宿主扫描首轮本就延迟 300s。
- 实测首分钟：`initialize` 148ms、`census` 955ms（其余被上述外部 LWLock 楔死截断）。

## 9. 保留清理首跑与前端门禁复跑（2026-11-26 12:0x）

- **每小时保留清理（2.0.190/191）首跑 12:05**：`Infrastructure snapshot record retention
  deleted 54,943 records`（旧快照记录积压一次性清掉）；随后的 facet/结构版本选择在同窗口
  撞 5s 语句超时（前一步大删除压住了库），按设计只告警、下一小时重试。
- **启动对账失败重试（2.0.193）**：`tryCheckAndRebuild()` 返回成败，daemon 线程
  延迟 120s 首跑 + 失败每 10 分钟重试至 3 次；单测 8/8（含成败判据）。
- **前端门禁复跑（当前构建）**：`verify:clicks` **124/124**、`verify:load-budget`
  **33/33 ≤2000ms**、`verify-jitter-stability` 全过（drift=0/reversals=0）、
  `verify-prefs-persist` 全过（密度/列显隐/列宽/两处折叠刷新在且可逆）。
- 生产 `serverInfo=2.0.193.RELEASE`；后端全量 **4,686/0**。
- 仍未闭合：外部 `announcement_chunk` 的 LWLock/Lock 楔死（>11.7h）未解除，冻结窗口内
  MCP/页面按 2s 软预算转异步、列表走最后成功快照兜底；健康窗口仍为
  search ≤220ms / census 101–234ms。

## 10. search 专属瓶颈：positions 装配查询（2.0.196，2026-11-26 12:2x）

- 线程级取证（`infra-mcp-tool` 线 + 全线程时间窗）：一次 `users` 检索里
  - `selectAuthorizedSourceKeys`（308 keys）**31ms**；
  - `selectPage` **14ms**（18 行）；
  - 但 `selectActivePositionsByIdentities`（DISTINCT ON 10 列 + `logical_identity IN 18`
    + `source_key IN 308`）在同一线程上 **>4s**，把 count 也拖过 1.5s 预算——
    这正是「页 SQL 很快、MCP 检索却恒 2.1s」的最后一环。
- 根因：catalog 重建后未 `ANALYZE`（统计缺失期，且 ANALYZE 本身在停摆窗口挂住），
  规划器把 300+ 个 `source_key` 当成扫描入口并叠加 10 列 DISTINCT 排序。
- 修复（2.0.196）：SQL 改「子查询 **OFFSET 0** 隔断扁平化 → 先按
  `(origin, active, logical_identity)` 索引取 18 个 identity 的成员 → 外层再按
  授权 `source_key IN` 过滤」，权限语义不变。生产 `EXPLAIN (ANALYZE)` 实测：
  `Index Scan using idx_infra_resource_logical_identity` + Subquery Scan 过滤，
  **0.18ms**；locator 测试 190/190、全量 4,687/0。
- 端到端复测（12:37，实例仍被邻居 `WITH param` 2.3h / LWLock 干扰）：
  `census` **313ms / 214 行**；search 仍出现 57014→`-32603`/async——属实例停摆，
  非本查询（计划 0.18ms 已证）。停摆解除后需补一次端到端三关键词复测。
- 现场自省：本轮多起「1 行查询 26s」也来自**自己**遗留的长查询会话（客户端超时断开、
  服务端继续跑）——探针超时后必须按 pid 取消，已取消 1 条 28 分钟的孤儿 count。

## 11. 同步/异步错误机读口径与终态实测（2.0.197，2026-11-26 12:4x）

- 澄清：`-32603` 是数据面错误的**既有稳定码**（JSON-RPC 无 503 家族），并非「被误当内部错误」；
  真正的缺口是**同步错误只有 message 文本、没有机读字段**。2.0.197 在 -32603 分支补
  `error.data={reasonCode:DATA_STORE_UNAVAILABLE, retryAfterMs:5000}`（码与文案不变）。
- **生产终态实测（2.0.197）**：冻结窗口内 `infra_resources.search`：
  - 触发：`-32004` + `data={asyncAccepted,taskId,resumeMethod:tasks/get,hardCeilingMs:180000}`；
  - `tasks/get` → **FAILED**，`reasonCode=DATA_STORE_UNAVAILABLE`、`retryAfterMs=5000`，
    返回体**不含任何 SQL/表名**（已断言）。
- 同步路径的 `error.data` 由单测钉住（`McpRpcErrorChannelTest` 7/7）；全量（clean）**4,688/0**。
- 发版链路小坑：nexus 2.0.197 已上传但本地 m2 的 jar **zip corrupted**（宿主编译报
  「无法读取 class」）——`mvn -o install` 用本机构建覆盖本地仓后，宿主发版成功
  （20261126124541）。

## 12. 更正：dbx-config skipped「重复」= 缺环境字段（2.0.203，2026-11-26 13:4x）

- 此前判断「skipped 62 条仅 32 个唯一 = 分页降级重复」**不成立**：若真回同页，
  skipped 应为 124；实际恒 62，说明是同名连接在 **qa/uat 各一条独立记录**。
- 真正问题是载荷不带环境，两份看起来像重复。2.0.203：`skipped` 每条带
  `name/environment/connectionId/reason`，按 (name,env,id,reason) 去重（完全相同的行
  仍收敛为一条）；连接侧不动。
- 载荷合规复核（2.0.202/203 生产）：`password` 字段要么不存在、要么空串，
  `save_password=false`；`scope=all` + `omittedProduction=0` 的语义是「没有生产行被省略」。

## 13. 2.0.203/204：skipped 环境列上线 + 「半包 jar」构建事故

- **2.0.204 生产实测**（`serverInfo=2.0.204.RELEASE`）：dbx-config `connections=30`、
  `skipped=62`，**unique(name,environment)=62、missingEnv=0、环境集合=[qa,uat]**——
  证明 62 条是 qa/uat 同名成对，不是重复；载荷 `save_password` 不出现、`password` 恒空/无字段。
- **构建事故**：2.0.203 的 `mvn clean deploy` 与并行会话的构建共用 `target/`，编译日志
  报「Compiling 520 source files」但产物只有 **112 个文件、0 个 McpToolInvoker.class**、
  jar 855kB（正常 3.1MB/1021 文件）。该产物已上传 nexus 但**未发布到宿主**。
- 处置：把模块源码复制到隔离目录 `_scratch/build204`，`mvn -o package
  -Dconsole.build.skip=true`（静态资源已在源码树），核 `1021 files / McpToolInvoker.class
  / 0 BOOT-INF` 后从隔离目录 deploy，2.0.204 正常 3.1MB 并发布（20261126134915）。
- 纪律：**发布前核 jar 文件数与关键类**；与并行会话共用工作树时，构建/发布尽量在隔离
  目录进行（或确认对方无在跑构建）。

### 13.1 2.0.203 在 nexus 上是「半包」，禁止 pin

- 修复尝试：隔离目录重建同版本（1021 files / McpToolInvoker.class 均在），
  `mvn deploy` 被 nexus 以 **400（release-only 仓库拒绝覆盖）** 拒收。
- 结论：**nexus 的 `2.0.203.RELEASE` 不可用**（0 个业务 class）；所有消费方 pin
  `>= 2.0.204`。本地 m2 中的 2.0.203 已被修复构建的 install 覆盖（仅本机有效）。
- 宿主当前生产 = 2.0.204（20261126134915），实测 `serverInfo=2.0.204.RELEASE`、
  dbx skipped 62/62 带环境。

## 14. 官方宿主闭环门禁复跑（2.0.205，2026-11-26 14:3x）

- 命令：`node scripts/verify-host-mcp-closure.mjs --base http://127.0.0.1:17888/quotehub/infra-mcp --token <临时只读 key>`
  （公网 TLS 从本机被重置，改 SSH 直转 17888→宿主 7788；key 验后撤销）。
- 结果：**14/16 通过 + SKIP 3**。
  PASS 含：工具册 4 件（connections/resources/config_center/session）、`infra_session` 97ms、
  connections.list（异步续传）、`infra_config_center.list-namespaces` 94ms、配置读取 50 条 63ms、
  DBX 载荷 connections=30/skipped=62/omittedProduction=0、写负控 FORBIDDEN 94ms、prompts 可读、
  所有同步调用 ≤97ms。
  FAIL 2 项均为**冻结窗口的续传终态失败**：`search(quickfix…)` 异步续传 FAILED
  （DATA_STORE）、以及随后的 `get` 不存在键检查被同一窗口拖成异步（code=undefined）。
  门禁判据确认：续传只有 SUCCEEDED 才算可读，FAILED 必判红——即红项属实。
- SKIP 3：资源检索域为空/数据面来源未注册（环境事实）、目录无该关键词命中。

## 15. DBX 0.6.74 本机复核（2026-11-26 15:0x）

- 载荷（2.0.204 生产）：`format=dbx-config`、`connections=30`、`skipped` 带环境，文件不含密码。
- 本机 DBX **0.6.74** 变化：**不再暴露本地 HTTP API**（0.6.73 时 `127.0.0.1:4324/api/connection/save`
  可用的导入自动化路径已失效；4224/56580 仅内部 socket，非 CDP/HTTP）。
- 可用证据：`dbx.exe` 二进制内识别 `save_password`/`is_production`/`read_only`/
  `production_badge_scope` 四个字段；`app_settings.mcp_global_policy.readOnly=true`
  （DBX 侧 MCP 全局只读）；`dbx-mcp.exe 0.4.145` 工具面 16 个只读/执行工具、无导入工具。
- 结论：**运行时导入验收需一次人工 UI 操作**（或降级到 0.6.7x 才能脚本化）；结构与字段
  兼容性已证，历史 0.6.72/0.6.73 已实测「导入后只读拦截 + 生产徽标 + secrets 0 行」。
- 已恢复本机状态：验证期间启动的 4 个 `dbx.exe` 进程已全部关闭（本机连接表为空，未被改动）。

## 16. DBX 0.6.75 本机端到端：导入 + 徽标/只读 + DBX MCP 实测（2026-11-26 15:2x）

- **导入（UI：导入/导出 → 导入 DBX 配置）**：我们的 `dbx-config` 载荷被 0.6.75 接受，
  选择框显示 **30/30**，导入后连接数 **50→80**、类型 6→9；名称带 `[QA]/[UAT]`；
  全部 `save_password=false`、`password=""`，`connection_secrets` 未新增（**凭据永不出现在导出里**）。
- **合成生产形态行**（测试域连接伪装，name 前缀 `[PROD-VERIFY]`，不连接真实生产）：
  导入后 DBX DB 完整保留 `read_only=true / is_production=true / production_badge_scope=connection`；
  UI 显示红色 **「PROD」徽标 + 「只读」**。验证后已删除（81→80）。
- **DBX MCP（dbx-mcp.exe 0.4.145，16 工具）实测**：
  - `dbx_execute_query(select 1)` 打 QA 测试连接 **59ms 到达端点**，仅因「导入不含凭据」
    在认证处失败（`Access denied for user ''`）——拓扑正确、密码确实没带过去；
  - 写语句 **12ms 被 `[MCP_READ_ONLY] MCP execution permission ... is read-only. SQL write blocked.`**
    拒绝（DBX MCP 全局只读策略默认 `readOnly=true`，未触达数据库）；
  - 合成生产行（ES）`select` **25ms 到达 10.68.24.5**（401 同因缺凭据）。
- **DBX MCP 的定位（回答"有没有用"）**：有用的三段——①导入后的可用性验证
  （list/open/describe/execute）；②默认只读执行（与我们生产只读底线同向）；
  ③可作为"查数据"类问题的下游查询引擎。**它没有导入/删除工具**，导入仍走 UI
  （或未来 DBX 若提供 CLI）。源码依据：`t8y2/dbx` 的
  `apps/desktop/src/lib/connection/connectionConfigTransfer.ts#parseConnectionConfigObject`
  接受 `{format:"dbx-config", connections:[]}`，`ConnectionConfig` 类型含
  `read_only/is_production/production_badge_scope`。

### 16.1 本机导入清理（2026-11-26 15:1x）

- 配置文件：`%APPDATA%\com.dbx.app\dbx.db`（SQLite；连接表 `(id, config_json)`）。
- 备份：`D:/idea_project/_scratch/dbx-db-backup-20261126-151236`（db + wal + shm）。
- 删除：按导出标记 `note=基础设施控制台导出` 精确删 **30 条连接**（80→50）、
  清理 `history` 2 条（本次探针）、`sidebar_layout` 30 处 id 引用（递归 scrub），
  `connection_secrets` 未动（50→50）。回读复核 0 残留，重启 DBX UI 仅见原有 50 条。

## 17. 2026-11-26 下午两件事：门禁端口口径 & 连接被拒型停摆（2.0.210/211）

- **前端门禁全绿（当前构建）**：clicks 124/124、2s 33/33、jitter 全过、breakpoints 192/192、
  **prefs 全过**——prefs 此前的 SETUP 假红根因是**默认 APP_URL=8899** 撞上另一份预览服务；
  用 `APP_URL=http://127.0.0.1:8898/index.html` 即全过。口径：五个门禁里 clicks/load-budget
  用 `FLAT_PREVIEW_PORT`，jitter/prefs 用 `APP_URL`(默认 8899)，跑前先确认端口一致。
- **连接被拒型停摆**：16:16 的启动补跑日志出现 `infrastructure-pg - Starting...` +
  `Exception during pool initialization` 连续失败（不是 5s 语句超时）——实例在拒绝新连接
  （EOF/网关丢连），此时任何阶段都无法执行；2.0.211 的阶段重试（15s×1）在分钟级停摆下
  同样打不中。属外部容量/故障，非代码可解。
- **保留清理修复链现状**：2.0.208 结构阶段事务+120s；2.0.210 补跑 2min + 双 cron；
  2.0.211 阶段级短重试——机制均已上线，**待一次「可建连且语句不超时」的窗口**验证三阶段全绿。

## 18. 2026-11-26 17:0x 事件：qa PolarDB 不可恢复 → 11-24 20:00 备份克隆；读路径挂死修复

- **运维公告**：qa polar pg 长时间无法恢复，已从 **24 号 20:00 备份克隆新集群**；**Nacos 地址已更新**。
  解释 16:16 起持续 `EOFException`（旧域名仍 TCP 可连但 PG 握手即 EOF，LB 黑洞）。
- **数据含义**：新集群数据=11-24 20:00。今日的六表重建/保留清理/索引都不会在克隆里；
  Flyway 会在切换后补跑迁移。切换后需重新核对体量与统计（可能重现旧膨胀/无 ANALYZE 状态）。
- **代码缺陷（与故障无关，已修）**：断连期 `connections.list` 挂死 >40s；jstack 实证多个
  `http-nio-exec-*` 停在 `InfrastructureConnectionServiceImpl.coordinatedRead` 的
  **无界 `lock()`**（持锁线程卡在悬挂 GET）。2.0.214：degraded 兜不住时二次 `tryLock`
  上限 **1.2s**，超时抛 `DATA_STORE_UNAVAILABLE` 快速失败；单测「持锁线程卡死→2s 内失败」；
  clean 全量 **4710/0**。产物已上 nexus，**未发宿主**（等新数据源/Nacos 坐标）。
- **切换清单（待坐标）**：更新 `/opt/app/quotehub/.env` 的 `infrastructure.datasource.url`
  （及用户名/口令）与 `QUOTEHUB_NACOS_{ALIYUN,TENCENT}_{QA,UAT}_SERVER_ADDRESS` →
  pin 2.0.214 发版重启 → 看 Flyway/启动 → `serverInfo` + 健康探针 → 三关键词/清册闭环 →
  视体量决定是否再做投影重建与 ANALYZE。

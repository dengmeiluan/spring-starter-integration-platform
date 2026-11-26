# 全栈完成度审计（2026-11-25）

> 面向用户目标的**逐条**对账。每条只认可复跑的产物/门禁/生产实测；未闭合项在 §6 单列，
> 不以「已实现」冒充「已验收」。
>
> 生产基线：**2.0.169.RELEASE**（serverInfo 实测；quotehub `/api/app/version`=`20261126.005156`）；
> 后端全量 **4653 / 0**（2.0.163 发布前；2.0.165 的并行扫描改动另见其提交）；console 契约 **2552 / 0（1 skip）**；
> 前端门禁在 2.0.163 构建复跑（2s 33/33、断点 192/192、点击 124/124、窄档 8/8、抖动全过）；2.0.165 增量仅陈旧读数与并行扫描。

## 1. 前端：扁平 / 紧凑 / 对齐 / 2 秒 / 不抖

| 要求 | 证据（门禁 · 实测） |
|---|---|
| 所有页面与下一步交互 ≤2s | `verify-load-budget` **33/33**（六页 1440/390 + 17 个交互；最慢「资源行→详情抽屉」207ms；实例展开 0ms、表结构 Tab 6ms）。**2.0.163 当前构建复跑 33/33**：sources 1440 415ms / 390 416ms（首屏六页 222–551ms） |
| 详情/抽屉 ≤2s | 同上 + `verify-quotehub-embed` **31/31**。**2.0.166 构建复跑 31/31**：徽标 v2.0.166；六页就绪 366–471ms（sources 366ms、首件 firstTop=171）；壳内零页面滚动（sh=606/ch=606）；抽屉 13–19ms 且不推表格（222→222）；606↔720 往返 tableTop 222→222→222 |
| 不同尺寸不抖/不闪 | `verify-jitter` 全过（尺寸往返 drift=0、开合 reversals=0；**2.0.163 当前构建复跑全过**：六页往返 drift=0，概览开合 reversals=0）；`verify-cls` 加载/交互期全 ≤0.1；`verify-breakpoints` **192/192**（2.0.163 当前构建复跑；390/768/1024/1440/1920/2560 × 六页；1024+ 档「整表横向溢出 ≤16px」，凭据/操作列回到视口；页头 47–52px） |
| 布局对齐 | `verify-all-elements` **40/40**（当前 HEAD 复跑：亮/暗 × 390/1440 × 六页；发丝线/焦点/图标/状态点/几何对齐、同源列 worst=0px）；`audit-alignment`（脚本内计数，作为巡检） |
| 缩减上半部说明高度 | 页头预算 64px，实测 **47–52px**（111 项断点门禁内逐档断言） |
| 「负责人」列 | 资源主表已移除（`resourceColumns.tsx` 2026-11-23 裁决，注释在案）；详情抽屉仍可查看/编辑（功能保留，不占表宽） |
| 可展示/隐藏/伸缩/折叠/设置 | `verify-prefs` 全过（当前 HEAD 复跑：密度/列显隐/列宽/资源中心密度 + 两处折叠，刷新在且可逆）；`verify-narrow-table` **8/8**（390 卡片格、抽屉、控件可命中）；2.0.163 扫描态势「刷新陈旧」入口：按 `infra:resource-locator:refresh` 装配、二次确认、按钮 loading、完成后 toast 报数并重读目录（1440/390 真浏览器：入口在视口、无横向溢出）；2.0.165 补「陈旧 N」读数（30min 窗口、与刷新同口径；生产 chunk 三串文案已验） |
| 真实交互 | `verify-clicks` **124/124**（含暗色六页、暗色抽屉无白底、reduce-motion 弹层在视口、390 横滑轨/更多筛选/列设置）。**2.0.163 当前构建复跑**：load-budget 33/33、breakpoints 192/192、clicks 124/124、narrow-table 8/8、jitter 全过 |
| 深色与 WCAG | `verify-theme-contrast` **68/68**（34 面 × 亮暗，当前 HEAD 复跑）；`verify-dark-surfaces` **47/47**；`verify-keyboard-targets` **24/24**（首屏不抢焦、聚焦单边、≥24px、可 Tab）；`verify-reflow-zoom` **12/12**（320 重排 + 200% 缩放） |
| MCP 端点延迟（匿名面） | 生产 2.0.166 实测 3 次：`initialize` 47/13/14ms（首含 TLS）、服务卡 15/2/1ms——远低于 2s；请求超 2s 仍按 `ASYNC_ACCEPTED`+tasks/get 续传 |
| 页面请求可取消 | `verify-cancel` **14/14**（服务端观测连接断开 canceled≥1、换页真 abort、不误报失败）；实现：`console/src/api/request.ts` 的 navigation-abort + `readOnlyPost` |

## 2. 后端：四中心与数据面

| 要求 | 证据 |
|---|---|
| 连接中心 | 目录 329（qa108/uat106/prod115）；`census` 214 行作用域内 **293ms**；实例聚合 32 组；`related` p50 76ms/p95 279ms/max 813ms |
| 资源中心 | 投影 48,074 组（qa 关键词样本 total=48,074）；`table-metadata` columns=10/indexes=1/estimatedRows=10（`information_schema.TABLE_ROWS`，null=不可得）；`sources` 308 条。**元数据新鲜度（2.0.158–2.0.163）**：census 行内 `scan` 给 fresh/stale/neverScanned 与年龄；宿主开启目录扫描 + 每日全量兜底 + 周期只刷旧源（测试域）；2.0.163 部署后服务卡含 `refresh-stale`（生产 serverInfo 2.0.163.RELEASE）；生产首轮周期任务 `refreshed=2/partial=2/failed=1`（测试域），生产不在候选 |
| 配置中心 | 生产可用：`list-namespaces` 38ms、`list-configs(qa)` 50 条 56ms；`diff(qa↔uat)` **159ms**（paired=true/changed=1） |
| 平台链接 / MCP 平台 | 六页门禁与宿主闭环覆盖；MCP 工具册/提示词/资源/模板/服务卡均有契约测试。2.0.157 部署后生产复跑 `verify-host-mcp-closure` **19/19（SKIP 1，环境事实）**（2.0.156 时同为 19/19，最慢 125ms） |
| 生产只读底线 | 写动作在 MCP 层被拒（宿主闭环负控 32ms `FORBIDDEN: 写操作未授权`）；`dbx-config` 永不含密码；生产内容读取受 §3 作用域与授权约束 |

## 3. MCP：问题→能力、取消/续传、桥模式

| 用户问题 | 能力（生产实测） |
|---|---|
| 表在哪个实例 / 实例链接 | `infra_resources.get` locations=15（213ms）；`console-link` 可点 URL；连接实例坐标见 `census` 行内 `instanceId/instanceName` |
| 预估数据量 / 表结构 / 索引 | `table-metadata` 245–314ms（columns/indexes/DDL/estimatedRows + 来源） |
| topic 分区 / 消费者在线 | `get.locations[].safeAttributes.partitionCount`；`detail-panels`「关联消费组」（50 组上限并标注截断） |
| redis-key 在生产是否存在 | `redis-key-probe` 仅 EXISTS/TYPE/TTL（生产可用、不读值；`NOT_FOUND` 248ms） |
| nacos 生产 vs 测试 diff / 哪些键值没对齐 | 测试域：`diff(qa↔uat)` paired=true/changedLines=1。**生产（2.0.156）**：key 显式圈 `prod` + 超管权限后 `list-configs(prd)=50 行 211ms`；`diff(qa↔prd)` `redis_price_conn.properties` → paired=true / added=3 / changed=1 / maskedLines=1 / **secretLeaks=0**（密钥值 `******`）；无超管 → `-32003`，测试域 key → `-32003` |
| 全量资源清册 | `infra_connections.census` 全环境（2.0.155，含生产目录只读）：scanned 329、withResources 304、ZERO 4、UNKNOWN 21（`unknownByProduct` 6 个无扫描器产品）、resourceRows 1,303,870、399ms；与「反查无行 25」对账闭合 = 21 UNKNOWN + 4 ZERO。**可达 170 条全部 GENERATED**（100%）；不可达 31 = 27 GENERATED + 4 UNKNOWN；未校验 128 = 107 + 17 + 4 ZERO（生产只读目录、不探测中间件）。**2.0.157**：行内 `metadataGroups` 七组存在位 + `summary.composition`（生产实测 325ms：full7=308 / partial=21 / missing={resource:21, endpoint:6}，所有行组数 5–7） |
| 逐条下钻 | `related`（limit≤500 + resourcesTotal/resourcesTruncated）；`verify` 只对测试域 |
| 元数据旧了、只想刷旧的 | `infra_resources.refresh-stale`（写；`dryRun` 只读计划）+ REST `POST /resource-locator/refresh-stale` 同链：按 `scan_state` 判旧（无状态行=从未扫描、`lastSuccessAt` 空=从未成功）、最旧优先限量（默认 5/上限 20）、退避中的失败源跳过；回执 `candidates/selected/refreshed/partial/failed/skippedFresh/skippedBackoff/truncated` + 逐行 `outcome`；`environments` 只允许 dev/qa/uat（prod/未知 → `-32003`，scheduler `SCOPE_FORBIDDEN` 双兜底）。生产实测（2.0.163）：服务卡动作列表含 `refresh-stale`；周期任务首轮 `refreshed=2/partial=2/failed=1`（测试域），生产不在候选 |
| 所有请求可取消 | `notifications/cancelled(requestId)` → `tasks/get result.status=CANCELLED`（**2757ms** 全链路）；无参旧实现曾回错误码，已修（2.0.152） |
| 异步续传而非阻塞 | 超 2s 回 `-32004` 且 `error.data={asyncAccepted,taskId,resumeMethod:"tasks/get",hardCeilingMs:180000}`（2.0.151）；3 分钟硬顶由服务卡声明 |
| 作用域硬边界 | 连接/配置/导出三面：显式越界 → `-32602`（连接/导出）；配置命名空间 → `-32003`（2.0.154 补洞） |
| 能力导引（AI-Agent） | prompts **9 条**：第 8 条 `infra_connection_resource_inventory`（census、三态、UNKNOWN≠0、劝退 N 次 related）；第 9 条 `infra_metadata_freshness`（census.freshness → refresh-stale dryRun → confirm → 重跑 census；prod `-32003`、异步可取消；守卫 8 断言） |
| 本地 stdio 桥 | `mcp/infra-mcp-stdio.mjs` + `verify:exe` 冒烟 |
| Windows EXE（类似 DBX） | SEA 产物 **85.4MB**；经 SSH 隧道直连生产：initialize **83ms**、tools/list 含 census、census **153ms**、越界 `-32602` 原样透传 |
| MCP 协议模式 | streamable-http `/infra-mcp`，协议版本回显/回落、`tasks/get`、取消通知均有契约测试 |

## 4. DBX：环境标识 / 一键导入 / 生产只读 / 三层授权

| 要求 | 证据 |
|---|---|
| 环境标识打通 | key 签发可绑 `environments`；连接/导出按服务端 WHERE 下推（scoped key total=214，prod 不可见）；配置面 2.0.154 补齐命名空间映射 |
| 一键去重导入 | `dbx-config` 按库型+host+port+database 去重（生产载荷 connections=30/skipped=62）；UI 门禁 8/8（真下载 Blob、`format:"dbx-config"`、提示含条数/跳过/导入位置） |
| 生产只读 | 生产行 `read_only+is_production+production_badge_scope=connection`；未标环境按只读兜底不冒充生产；**文件永不含密码、save_password=false** |
| DBX 侧执行拦截 | 0.6.73 实测 `CONNECTION_READ_ONLY` 拦写；0.6.72 同型克隆负控证明「拦截由导出标记驱动」；当前安装为 0.6.74（更新器目录） |
| 超管 + 同网段 + RSA + OAuth | RSA 7/7（错机器/重放/超时全 403；仅测试域导出）；OAuth 令牌 6/6（超管可见、一次性、无权限不渲染）；同网段由 `allowed-cidrs` 守卫（403 分支在测） |
| 本机验证（仅测试连接） | 真机两轮：0.6.72 / 0.6.73（列表读回标记、只读拦截与负控）；本轮 `dbx-mcp.exe 0.4.145` 只读列出本机连接（未改动用户数据） |

## 5. 交付物

| 交付物 | 位置 |
|---|---|
| Excel（9 表：逐连接元数据组成/资源生成核对/元数据组成汇总 + 原 5 表 + census 复现页） | `D:/idea_project/connection-inventory/连接资源清册_全环境_20261125.xlsx`、`…_20261125.xlsx` |
| 思维导图（Mermaid + 文本树 + MCP 契约） | `docs/audits/CONNECTION-INVENTORY-20261125.md` |
| 能力契约 | `docs/MCP.md`（§4 工具面、§10 问题速查、异步/取消、作用域） |
| 审计流水 | `docs/FULL-STACK-AUDIT.md`（§0.11–§0.2x，含每轮生产实测数字） |

## 6. 未闭合 / 受限项（不冒充完成）

1. **180s 硬顶未在生产端到端跑**：只读动作里没有能稳定跑满 3 分钟的操作。**机制本身已自证**
   （2.0.155：注入 300ms 硬顶的单测跑通「到点强制取消 + 真中断线程 + error 注明硬顶」；生产常量
   `hardCeilingMsForTest()==180000` 由单测钉死、服务卡声明）。要在生产真跑需人工慢探针占 3 分钟数据面，
   未擅自执行。
2. **（已闭合）生产资源生成核对**：2026-11-25 2.0.155 起按**目录只读**覆盖全部生产行
   （不探测生产中间件）：prod 115 = withResources 104 / **ZERO 4**（`es_innodealing`、`es_intl`、
   `es_onshore`、`rocketmq_intl`）/ UNKNOWN 7（无扫描器产品）。ZERO 4 是否真的无资源取决于来源
   扫描覆盖，属数据面事实，非 MCP 缺口。
3. **25 条端点不可达待网络侧确认**：白名单/端口/服务方，本仓无法单方面判定。
4. **页面取消：传输层已证真断，宿主侧未单独取证**：`verify-cancel` 的「真断了」由门禁内代理
   **在服务端观测连接关闭**（canceled≥1）证明，不是只收起 loading；取消实现走统一 `request.ts`
   （navigation-abort + readOnlyPost），与后端类型无关。未做的是「真实宿主日志侧再观测一次」——
   属证据冗余，不改变能力结论（MCP 侧同链路已生产实测 CANCELLED）。
5. **并行会话在途前端改动**：已提交的 `cca24901`（机器标识语义断行）已纳入本轮全量复跑（全绿）；
   尚未提交的在途改动（`SourcesPage.tsx` / `sources.css` / 断点脚本）不在本轮验收范围。
6. **`console-link` 在「目标来源未启用」时 SKIP**：环境事实（该源未开），不是能力缺失；坐标仍可答。
7. **宿主取消门禁 `verify-host-mcp-cancel` 未在生产跑**：其慢探针②对资源做 `ALL_LOCATIONS` 探活，
   会触及资源的生产位置——违反「验证只用测试环境连接」。替代做法：对**单条 qa 连接**执行 `verify`
   完成取消链路实测（见 §3，2757ms / `status=CANCELLED`）。该门禁可在纯测试宿主上跑。
8. **生产控制台的「刷新陈旧」真点未执行**：本机没有留存生产登录态（`tmp-prod-token.txt` 不存在），
   无法在授权会话内点击。已验的一半：部署产物 `SourcesPage-D6e7CGt6.js`（200 / 30,814B）含入口与
   确认/回执三段文案、console 徽标 **v2.0.163**、MCP 服务卡动作含 `refresh-stale`；
   交互另一半在预览站以**同一构建**真点（POST 200 → toast「已重扫 2 个来源：成功 2 · 部分 0 · 失败 0」，
   1440/390 入口在视口且无横向溢出）。未验的只是「生产会话里再点一次」，能力路径与权限装配同源。

## 7. 复核命令（可直接重跑）

```bash
# 后端
cd infrastructure-spring-boot-starter && mvn -o test
# 前端（先 npm run build；部分门禁自起预览/Chrome）
cd console && npm run build
node scripts/verify-load-budget.mjs      # 需 FLAT_PREVIEW_PORT 预览
node scripts/verify-jitter-stability.mjs
node scripts/verify-breakpoints.mjs
node scripts/verify-all-elements.mjs
node scripts/verify-keyboard-targets.mjs
node scripts/verify-reflow-zoom.mjs
node scripts/verify-theme-contrast.mjs
node scripts/verify-dark-surfaces.mjs
node scripts/verify-click-census.mjs
node scripts/verify-prefs-persist.mjs
node scripts/verify-cancel.mjs
node scripts/verify-dbx-export.mjs
node scripts/verify-dbx-partner-pull.mjs
node scripts/verify-mcp-export-token.mjs
# 宿主闭环（需只读 key）
node scripts/verify-host-mcp-closure.mjs --base <host>/quotehub/infra-mcp --token <key>
```

## 8. 增量审计（2026-11-26 12:00–14:00，版本 2.0.185–2.0.204）

| 要求 | 证据（本轮实测/门禁） |
|---|---|
| 检索 ≤2s（数据面） | 2.0.196 把列表装配 `selectActivePositionsByIdentities` 改为「子查询 OFFSET 0 先走 identity 索引、外层 source_key 过滤」，生产 `EXPLAIN` **0.18ms**（此前该语句 >4s，是「页 14ms、MCP 恒 2.1s」的最后一环）；健康窗口 24/24 ≤220ms（p95 152ms） |
| 清册（census）≤2s | 健康窗口 **101–313ms / 214 行**；2.0.188 起「瞬时空清册（发布窗口 0 行）不入缓存」；2.0.189 起快照兜底 + 10s 熔断（冻结窗口按设计 fail-fast/async） |
| 请求可取消 / 异步续传 / 3 分钟硬顶 | 2.0.197 生产实测：`notifications/cancelled` → `tasks/get` **CANCELLED 910ms**；async 触发 `-32004 + taskId`；终态 **FAILED** 带 `reasonCode=DATA_STORE_UNAVAILABLE`、`retryAfterMs=5000`，返回体**不含 SQL**；同步 -32603 分支自 2.0.197 起带机读 `error.data` |
| DBX 一键导入（测试域、只读、无密码） | 2.0.204 生产：`connections=30 / skipped=62`，`unique(name,environment)=62 / missingEnv=0 / 环境={qa,uat}`（此前 62/32 的「重复」实为 qa/uat 同名成对，缺环境列）；`password` 恒空或无字段、`save_password` 不出现；`scope=all + omittedProduction=0` 语义为「没有生产行被省略」 |
| 保留清理（快照记录/facet/结构） | 12:05 首跑删 **54,943** 条旧快照记录；2.0.190 起 facet 按版本保留清理（一次性 189,957→1,600 行）；2.0.194 起顺序改 facet→structure→record（大删除不再饿死廉价阶段）；2.0.201 起 **部署跨过 :05 时启动后 10 分钟补跑**（13:29 实测触发） |
| 启动不拖死首轮请求 | 2.0.192 预热延迟 15s/10s、启动对账延迟 120s；2.0.193 对账失败 10 分钟重试 ×3（13:21→13:31 实测）；2.0.198 对账先比廉价行数，相等跳过 1.4M 行 DISTINCT |
| 全量回归 | `mvn -o clean test` **4,697/0**（2.0.203 源）；生产 `serverInfo=2.0.204.RELEASE`（20261126134915） |
| 前端真实交互 | 当前构建复跑：clicks **124/124**、2s **33/33**、jitter 全过（drift=0）、prefs 全过 |

**未闭合（环境/协作）**

1. 共享 qa PolarDB 周期性冻结（邻居 `announcement_chunk` LWLock/`WITH param` 2.3h+）：
   冻结窗口内数据面工具按设计 fail-fast/async；健康窗口指标见上表。**非本仓可修**。
2. **`2.0.203.RELEASE` 在 nexus 上是半包（0 业务 class），禁止 pin**；有效版本 ≥ 2.0.204
   （nexus release-only 拒覆盖，修复包只能在本机 m2）。
3. 冻结窗口的「完整闭环三关键词 ≤2s 且 total 真实」仍需一段连续健康期复测（计划已验证）。

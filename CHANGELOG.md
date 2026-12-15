# Changelog

本仓遵循 Keep a Changelog 风格；版本形态 `x.y.z.RELEASE`。

## [Unreleased]

### Round-2 极致打磨（PG V34 索引与全类型统一检索、MCP v3.5 一跳排障中枢、控制台 SSE/401 根治与 14 项终审加固）

- **PolarDB PG 16.15 性能与统一搜索完整性（Flyway `V34`）**：
  - 新增幂等迁移 `V34__perf_covering_indexes_and_rollups.sql`（`object_key` 扩容至 `VARCHAR(768)`、窄列覆盖索引避免 2,704 字节 B-tree 键上限并精准匹配 `lower(environment)` 过滤），保持 `V28`–`V33` 零修改。
  - 打通 `CONFIG` / `PLATFORM_LINK` 统一搜索增量写入、删除同步与启动防抢跑自动补齐（`InfrastructureUnifiedSearchWarmup` + `setMaintenanceStatementTimeout`），并在 SQL `SearchAuthorizationFilter` 落实 `CONFIG` 按 `namespace_id` fail-closed（`META` 档走坐标活桥阻断主机反查侧信道）。
  - 落地 `InfrastructureResourceReadCache` 3 秒写失效统一缓存（收敛 Exact/Wildcard 解析并接入 `InfrastructureCloudEnvironmentHealer` 失效）、Exact→Prefix→BM25 按需短路以及 Nacos Namespace 有界虚拟线程并发发现（上限 4）。
- **AI-Native MCP v3.5（13 工具 / 76 动作）与严格 Draft 2020-12 零 `oneOf`/零 `null` 契约**：
  - `infra_diagnose` 升级为 **6-Action 一跳排障中枢**：`service`/`resource`/`connection` 支持自然名自动解析 + `AMBIGUOUS` 候选 + `nextCall`；新增 `triage`（故障线索一跳分诊）、`env-diff`（跨环境连接/脱敏配置 MD5/资源结构漂移审计）与 `blast-radius`（爆炸半径 `LOW`/`MEDIUM`/`HIGH`/`CRITICAL` 风险评估，接入真实 `affectedApps` 拓扑键）。
  - `infra_connections.census` 默认 `detail="summary"` 瘦身至 `< 15 KB`（95% Token 缩减，支持 `detail="full"` / `onlyStale` / `limit` 与带 `action:"census"` 的可行动 `nextCall`）；打通 `compact`/`fields` 白名单并按动作严格边界校验；`McpSchemaContracts` 以无 `oneOf` 的 `if/then/else` 兼容 `async=true` 回执；`McpPayloadGuard` 支持裁剪嵌套 `data.dependencies`；`McpException.actionUnsupported` 静态复用动作目录并给出 `didYouMean`。
  - 置顶 `McpProtocol.INSTRUCTIONS`（v3.5），新增 4 套生产级 SRE Prompts（`sre-incident-triage` / `env-drift-audit` / `change-blast-radius` / `connection-health-check`），补齐 `McpStrictOutputSchemaContractTest` 全链路零 `null` + Draft 2020-12 强门禁。
- **控制台 UX 根治与 MCP v3.5 工作台升级**：
  - 根治 `#/resource-locator` 首跳 `401` 闪断与切页 SSE `net::ERR_ABORTED`（`infraStatusStream.ts` Token 就绪门控 + 400ms 路由切页宽限防抖 + 登出立即断开；`useResourceLocatorPage.tsx` `authReady` 门控）。
  - 升级 MCP 工作台展示 13 工具 / 76 动作、6-Action `infra_diagnose` 快捷诊断预设、4 套 SRE Prompt 一键复制与客户端刷新工具列表指引；修复 `ReadoutBand` 窄屏横向滚动无障碍 `tabIndex={0}`（Playwright + `@axe-core/playwright` **41/41 PASS**、前端契约 **2,630/2,631 PASS**、`mcp npm test` **53/53 PASS**、Starter **5,531/5,531 PASS**、Host **35/35 PASS**）。

## [3.0.0.RELEASE] - 2026-12-15
### Java 21 + Spring Boot 3.4 + 高星开源底座全面重构、AI-Native MCP v3 与 React 19 / AntD 6 控制台现代化

- **后端现代化与高星开源底座（Java 21 + Spring Boot 3.4.13 + Jakarta EE 10 + Virtual Threads）**：
  - 全面迁移至 Java 21 LTS（隔离 JDK 21 运行，零影响既有 Java 8 宿主）与 Spring Boot 3.4.13，启用虚拟线程并发执行与 HikariCP 原生 `keepaliveTime=240000ms`；Flyway 升级至 10.20.1（`V31`–`V33`）。
  - 全面替换自研轮子为成熟开源库：Caffeine 3.1.8（根治 `authzKeysCache` 32 位 `hashCode()` 碰撞并替换全部泄漏锁 Map）、Resilience4j 2.3.0（Bulkhead + CircuitBreaker）、Bucket4j 8.11.0（平滑令牌桶限流 + `V33` 状态持久化）、ShedLock 6.3.0（`V32` 分布式定时任务锁）、`java-diff-utils 4.15`、SnakeYAML `LoaderOptions`、Google RE2J 1.7（抗 ReDoS）、Guava 33.4、`seancfoley/IPAddress 5.5.1`（IPv4/IPv6/CIDR/IPv4-mapped 抗 XFF 伪造）、Commons CSV 1.12（OWASP 公式防护）、`McpSecretCipher` v2（PBKDF2-HMAC-SHA256 + AES-GCM，兼容 v1）。
  - 统一搜索升级为 3 档精准排序（Exact > Prefix > `pg_search` BM25）与 `V31` 索引（内置幂等 `pg_trgm` 扩展守卫）；`JdbcInfraSecurityAuditStore` 升级为异步微批写 + `pg_search` BM25 检索；配置快照同步引入 `succeededNamespaces` 失败水印防误删。
- **AI-Native MCP v3 与一跳复合排障（`infra_diagnose`）**：
  - 彻底拆解原 9,747 行 `McpToolInvoker.java` 为 **419 行调度入口 + 20 个内聚领域 Action 类**（删除 `McpActionRuntime`）。
  - 新增一跳 AI-Agent 复合排障工具 **`infra_diagnose`**（`action = service | resource | connection`，`depth = summary | standard | deep`），整合连接/资源/拓扑/配置上下文、权限 fail-closed 下推、脱敏与可行动 `nextCall`，严格符合 Victools 4.37 + NetworkNT 1.5.6 JSON Schema Draft 2020-12 零 `null` 规范。
  - 安全终审加固：MCP 资源详情与 `infra_diagnose` 强制下推 API Key `environments` 作用域（`McpResourceEnvironmentScope` fail-closed）；签发 API Key 省略 `allowWrite` 严格默认 `false`；MCP `refresh-stale` 拒绝缺失/空 `environments`；配置中心 `CREATE`/批量发布同步拦截敏感字段脱敏占位符。
- **前端高星开源底座与 UI/UX 全面现代重构（React 19 + AntD 6 + Tailwind v4）**：
  - 升级 React 19.2.3 + Vite 7.3 + Ant Design 6.7.2（原生 `darkAlgorithm` + `cssVar` + `<StyleProvider layer>`）+ Tailwind CSS v4 + Zustand 5 + TanStack Query v5 / Virtual + Sonner + `cmdk` + `fuzzysort` + `react-hotkeys-hook` v5 + Day.js。
  - 配置中心全面重建于 CodeMirror 6 + `@codemirror/merge` + `diff` Myers + `yaml` + `jsonc-parser` + `@uiw/react-json-view` + `fflate` ZIP + `papaparse` CSV；表格与图表切换为 `write-excel-file`、事件委托 `useCellTitleFallback`、懒加载 `echarts/core` 图表套件与 SSE `Last-Event-ID` 断点续传。
  - 三大巨页彻底模块化瘦身：`McpAccessPage.tsx`（356 KB → 21.5 KB）、`ResourceLocatorPage.tsx`（314 KB → 13.5 KB）、`ConnectionsPage.tsx`（170 KB → 8.6 KB），配置中心 UI 同步收口为非生产环境白名单 fail-closed 保护。
  - 落地真机 **Playwright + `@axe-core/playwright`** 40/40 端到端与 WCAG 2.1 AA 无障碍门禁（7 主路由 × 明暗双主题 × 390/768/1440 视口 0 critical/serious 违规、0 横向溢出）与 **Knip** 死代码/幽灵依赖清零。

## [2.1.0.RELEASE] - 2026-12-14
### Infra PG 全聚合与极致读写性能、AI-Native MCP v2、控制台体验重塑与 SRE 硬化

- **Pillar 1 — Infra PolarDB PG 16 全聚合与极致读写性能（Flyway `V28`–`V30`）**：
  - `InfrastructureDataSourceConfig` 与 `InfrastructureDataSourceResolver` 统一将全部 Infra 表（MCP 密钥/调用审计/统一安全审计/配置快照/依赖图谱）聚合至独立 `infrastructureDataSource`（PolarDB PG 16 `infra` schema）；读写分离双 Hikari 池与 pgjdbc 极致调优（`reWriteBatchedInserts=true`、`prepareThreshold=3`、`preparedStatementCacheQueries=256`、`tcpKeepAlive=true`、`statement_timeout` 隔离）。
  - `V28` 原生 PG 表（`infra_mcp_key` `fillfactor=80` 支撑 HOT 更新 + 原子 `reserveQuotaAtomic` + 5s SHA-256 鉴权缓存 + 1s 统计写聚合 `SET LOCAL synchronous_commit = off`、`infra_mcp_call_audit` `ArrayBlockingQueue(4096)` 异步批写 + 覆盖索引 `summarizeKeyUsage`、`infra_security_audit` 统一落 PG）。
  - `V29` / `V30` 新增安全脱敏配置快照 `infra_config_snapshot`（GIN trigram 索引支撑毫秒级全文搜索 `search-content` 与环境漂移比对，且仅提取脱敏 host 坐标绝不落明文密码）与应用依赖图谱 `infra_dependency_edge`，统一搜索文档同步扩展 `config` / `platform_link` 类型；平台链接支持无明文密码 JSON 导出与导入。
- **Pillar 2 — AI-Native MCP v2 协议合规与安全加固（2025-06-18 基线）**：
  - 全量拆分重构为 **12 组读写分离工具 × 70 动作**（ADMIN 全量 `tools/list` ≤25 KB 且零内部波次日志），统一严格 JSON Schema Draft 2020-12 信封 `outputSchema`，引入 `McpStructuredContentNormalizer`（递归剥除 `null` 字段彻底根治严格客户端 `MCP_INVALID_RESULT`）与 `McpPayloadGuard`（128 KB 自动裁剪 + `meta.nextHint`），全量通过 `networknt/json-schema-validator` 严格校验。
  - `McpToolInvoker` 拆分为 8 个领域 Handler，新增 `infra_topology.app-dependencies`、`infra_resources.database-schema-diff`、`topic-health(includeClients=true)`、`infra_configs` 按 `environment` 自动解析 `namespaceId`、PG `search-content` / `namespace-drift`、`infra_tasks` 异步轮询与 `fields` 投影（默认 `includeDdl=false`）。
  - 安全与协议硬化：`McpScopeEnforcer` 封闭 `McpResourceReader` 全部 URI 旁路；`McpController` 支持 `X-Mcp-Token` / `X-Infra-Mcp-Key`、`GET` SSE `405 + Allow`、`DELETE` `204`、`Origin` 白名单与动态 `MCP-Protocol-Version`；`notifications/cancelled` 先鉴权并按 `ownerKeyId:id` 隔离；参数校验前置不扣配额；轻量工具绕过 16 槽重任务池；12s/25s 分层预算超限返回合规 `isError:false, async:true` 回执；可恢复错误返回 `isError:true`；修复 `completions` 与 RFC 5424 全 8 级日志。
  - 单源 33 家客户端配置生成器 `mcp/clientTemplates.mjs`（零 JSON 注释、VS Code `servers`、`X-Mcp-Token`/`Bearer` 双模式）并修复 `infra-mcp-stdio.mjs` / `callArgs.mjs` / `infra-mcp-cli.mjs` 5 处运行时缺陷。
- **Pillar 3 — Console `ui-ux-pro-max` 深度体验升级与稳定性加固**：
  - MCP 管理台新增「在线一键试调」抽屉（`POST /api/infrastructure/mcp/keys/{id}/live-probe`，服务端 4 步只读实测 + 递归擦除明文）、两段式签发抽屉（`allowWrite` 总闸 + v2 工具组权限推荐）、顶部 IP 白名单态势条与 `Bearer`/`X-Mcp-Token` 切换、04→03 上下文保留跳转、PG 覆盖索引驱动的 7 天趋势图（`GET /api/infrastructure/mcp/keys/usage-trend`）。
  - 全站统一错误提示至 `failureHints`/`requestFailureReason`；修复 KeepAlive 多页 `⌘K` 按实例 `hostRef` 隔离；全部 KeepAlive 路由包裹 `RouteErrorBoundary`；`ConnectionsPage` 改为 `React.lazy` 独立拆包（主包降至 105 kB，保留 `@ant-design/icons` 在 `antd` chunk 内）；隐藏态自动暂停 `SourcesPage` SSE 与 `PipelinePage` 30s 轮询；移动端底栏收敛为 5 项且输入字号防 iOS 缩放；配置中心接入 PG 快照同步，平台链接接入 JSON 导出/导入；重新启用 6 条核心 `jsx-a11y` 规则并 0 告警通过。
- **Pillar 4 — SRE 运维与日志降噪硬化**：
  - 新增默认 `RequestAttributeInfrastructureAuditEnrichment`（消除启动 WARN）；`InfraSecurityAuditService` + `InfrastructureSecurityDenialAuditFilter` 自动捕获 5xx `DATA_STORE_UNAVAILABLE` 并按 `path+errorCode` 1 分钟去重；`[RO-BYPASS]` 列表能力评估降为 DEBUG（reveal/copy/handoff 维持 WARN）；未启用自建 RocketMQ 静默短路返回空；Nacos/Redis 详情面板收敛为 `DisposableBean` 托管有界线程池（4/16/64）。

## [2.0.446.RELEASE] - 2026-12-08
### 生产环境可写隔离精准收口、DBX 导出口径 1 与办公网 `/mcp` 同页体验对齐

- **连接中心与批量导出精准收窄至仅生产环境可写隔离（未知/空环境 Fail-Closed）**：
  - `InfrastructureSecretAccessPolicy` 新增 4 参权威方法 `capabilitiesFor(resolved, proof, environment, now)`（1 参/3 参重载维持 `environment = null` fail-closed），`InfrastructureConnectionCapabilityClassifier`、`InfrastructureConnectionServiceImpl`、`InfrastructureExportPolicy` 与 `InfrastructureBatchExportService` 统一对齐 `EnvironmentDomains.isTestEnvironment(env)`：
    - **生产域（`prod`/`prd`/`intl-prd`/`spider` 及未标注环境）**：保持 `2.0.445` 全部红线——所有可写连接、单账号无只读语义产品及实证可写 `PROVEN_READ_WRITE` 账号对自然人（含超级管理员）永不暴露（直调 `/secret/reveal` / `/copy` 返回 `HTTP 403 WRITABLE_SECRET_UI_FORBIDDEN` + `Cache-Control: no-store` + `HIGH` 级 HMAC 审计），仅明确生产只读账号保留按需审计揭示；
    - **非生产测试域（`dev`/`qa`/`uat`）**：恢复研发正常查看、复制与批量导出测试连接能力（`TEST_READ_WRITE` / `TEST_READ_ONLY`），解除对测试 Redis/MQ/ES/写库的误拦截。
- **服务配置中心恢复默认仅生产脱敏（`maskAllSecrets = false`）**：
  - `InfrastructureConfigCenterProperties.maskAllSecrets` 默认回调为 `false`（`maskProductionSecrets = true` 保持默认生效并完整保留 `ConfigSecretMasker` 对 YAML 块标量/PEM/JSON 转义与 `.properties` 续行的脱敏加固）；`qa`/`uat` 恢复原文可见与正常编辑/回滚/删除；当宿主显式开启 `maskAllSecrets = true` 时，`MASKED_CONFIG_WRITE_FORBIDDEN` 写保护护栏继续生效。
- **DBX 导出口径 1 与控制台交互文案对齐**：
  - `InfrastructureConnectionController.dbxConfig` 仅对含生产范围（`scope=all` / 默认）执行精确生产机 IP 白名单拦截（`HTTP 403 DBX_EXPORT_IP_DENIED` + HMAC 审计），`scope=non-production` 放开给办公网有权限研发导出测试连接；`/dbx-config/authorize`、`/token`、`/partners`、MCP 生产导出及 `/internal/sync/**` 继续严格锁死生产服务器 IP 白名单与抗 XFF 伪造校验。
  - 控制台 `ConnectionsPage` / `ConnectionListControls` 仅在非生产机 IP 下禁用「含生产 DBX 导出」并保留「仅测试环境 DBX 导出」可用；`ConfigCenterPage` 按真实命名空间脱敏态展示「生产密钥脱敏」；`McpAccessPage` 态势条准确反映办公网同页体验与生产机边界（零裸 IP/CIDR 泄露）。

## [2.0.445.RELEASE] - 2026-12-08
### 可写连接凭据隔离（含超管）、全环境配置脱敏、抗 XFF 伪造双生产机精确 IP 白名单与审计/UX 深度加固

- **统一抗 XFF 伪造来源 IP 解析与规范化 CIDR 匹配 (`IpAllowlistMatcher` / `TrustedClientIpResolver`)**：
  - 纯字面量 IPv4/IPv6/CIDR 位掩码匹配（零 DNS 阻塞、fail-closed 空集全拒、IPv4-mapped `::ffff:x.x.x.x` 与未压缩 IPv6 回环 `0:0:0:0:0:0:0:1` ≡ `::1` 等价规范化）。
  - 根治 4 处旧 `X-Forwarded-For` 首跳伪造漏洞：非可信直连对端 100% 忽略代理头；仅可信反代下从右向左取第一非可信跳，畸形末跳 fail-closed；精准识破直连带头或左侧注入回环/白名单特权 IP 企图（正常企业多跳代理零误报）。
- **结构性彻底封死人类 UI 可写连接明文密码（含超级管理员）**：
  - 全环境（`qa` / `uat` / `prod`）`InfrastructureSecretAccessPolicy`、`InfrastructureConnectionCapabilityClassifier`、`InfrastructureExportPolicy` 与 `InfrastructureConnectionServiceImpl` 对所有可写连接及任何实证可写账号（`PROVEN_READ_WRITE`，含名为 `ro_passwd` 实证可写的伪只读库）一票否决，UI 能力清空并标注 `WRITABLE_UI_BLOCKED`；直调 `/secret/reveal`、`/secret/copy` 返回 `HTTP 403 WRITABLE_SECRET_UI_FORBIDDEN` + `Cache-Control: no-store` + `HIGH` 级 HMAC 审计；合法纯只读账号（`READ_ONLY_PREFIX` 且非 `PROVEN_READ_WRITE` / 新鲜 `PROVEN_OBSERVE_ONLY` 数据库）继续支持按需审计揭示/复制/只读导出。
  - 平台链接纵深防御：生产域平台链接拒绝控制台揭示/复制密码（`HTTP 403 PROD_PLATFORM_LINK_SECRET_FORBIDDEN`）。
- **服务配置中心全环境密钥脱敏与防覆写护栏 (`maskAllSecrets=true`)**：
  - `qa` / `uat` / `prod` 全环境读取、跨环境对比、历史原文、全文检索、MCP `infra://configs/*` 资源默认启用密钥与 URL 内嵌凭据脱敏；`ConfigSecretMasker` 补齐 YAML 多行块标量私钥/PEM 块、`.properties` `\` 续行、带注释 YAML 列表 URL、JSON 数组独立 URL 与 `\"` 转义引号 4 类边界。
  - 含已脱敏密钥的配置文件在 `publish`（编辑）、`rollback`、`deleteConfig`（含无锁删除与批量操作）CAS 之前统一返回 `HTTP 403 MASKED_CONFIG_WRITE_FORBIDDEN`（MCP `-32003`）并写高危 HMAC 审计；不含密钥的普通非生产业务配置保持正常可编辑/回滚/删除。
- **三通道 Fail-Closed 精确双生产机 IP 白名单与内部同步直连自动化通道**：
  - `/mcp`（`POST` & `GET`，前置于 Bearer 认证与匿名发现卡）、`/api/infrastructure/connections/dbx-config/**`（覆盖 `scope=non-production` 与授权/伙伴密钥端点，保留 `/authorization` 200 零数据能力探测）、`/internal/sync/**`（前置于 `X-Infra-Sync-Token` 校验，200/403 统一附带 `Cache-Control: no-store`）全面启用 fail-closed 精确 IP 白名单与 HMAC 审计（`MCP_IP_DENIED` / `DBX_EXPORT_IP_DENIED` / `INTERNAL_SYNC_IP_DENIED`）。
  - `EsConnectionSyncService`（及 `MysqlConnectionSyncService` 无只读账号非生产回落）直调 `revealForAutomation()`，消除内部同步撞击 UI 403 守卫产生的假告警风暴。
- **统一安全审计零 DDL 增强与控制台 4 模块 UX 升级**：
  - 统一安全审计新增 `guardTriggered` 与 `xffSpoofOnly` 参数化快筛与 `xffSpoofSuspected` 计算字段（零 DDL、100% 兼容存量 HMAC 封签），全链装配 `infrastructure.audit.trusted-proxies`。
  - 连接中心、服务配置中心、MCP 接入页（紧凑 IP 访问边界态势条，零内网 IP 泄露）与统一安全审计页（守卫下拉快筛、疑似伪造 XFF 红标零裁剪、一键深链跳转）全面升级并保持横向列表头表格与双主题语义令牌一致。

## [2.0.444.RELEASE] - 2026-12-08
### 服务配置对比抽屉「只看差异」交互根治与双列表头对齐修复

- **根治「只看差异」点击无效果与计数虚高**：后端 `ConfigDiffEngine` 返回的未变化行枚举为 `SAME`，前端 `diffView.ts` 此前仅过滤 `EQUAL`，导致所有未变化行都被误判为差异行（计数等于总行数且开启只看差异后返回原全部行）；新增 `isUnchangedDiffLine` 统一识别 `SAME`/`EQUAL` 并补齐回归单测（`diffView.test.ts`）。
- **修复对比抽屉表头 2 列网格塞入 3 项的错位缺陷**：`ConfigDiffDrawer` 将「只看差异（N）」收口至上方「对比口径」工具行（与「忽略空白」「忽略注释」并列），`ConfigContentDrawer` 历史对比同步收口右侧统计，`.config-center-diff-head` 严格保持 2 列并与 `--cc-diff-left / --cc-diff-right` 拖拽比例实时对齐。

## [2.0.443.RELEASE] - 2026-12-08
### 资源中心对账四态治理、连接中心验证面板收口、服务配置去双侧栏与 MCP 接入四大视图 UX 深度重构

- **资源中心 (`ResourceLocatorPage`) 扫描对账假告警根治 + 抽屉横向表格 + 工具栏防裁切**：
  - 后端 `InfrastructureResourceScanStateMapper`（`selectCountReconciliation`）与 `InfrastructureResourceLocatorServiceImpl` 增补 `scanStatus`、`errorCode`、`graceRetainedCount`（宽限期观察行 `active=true AND consecutive_missing_count>0`）、人类可读 `sourceLabel` 与四态归因 `reconcileStatus`（`MATCHED` / `PARTIAL_CAPPED` / `GRACE_RETAINED` / `DRIFT`），彻底消除将超大库限流截断（`PARTIAL`）与失活宽限期观察行误报为红色异常的假告警。
  - 前端彻底删除 2000px 纯黑巨柱 `<Tooltip>` 与行内堆叠标签，升级为 2 行摘要 + 点击弹出标准横向列头 `ConsoleTable` 抽屉（`SourceReconcileDrawer`，五分段筛选 + 检索 + 分页）；收紧搜索框宽度与工具栏换行策略，1280px 视口下查询行单行对齐、`命令面板 [Ctrl K]` 及全部按钮零裁切。
- **连接中心 (`ConnectionsPage`) 验证面板重构与口径统一**：
  - 将 `.infra-connection-verify-panel` 从 KPI 卡片上方下沉至 `ConnectionHealthBand` 正下方，并约束 `<Progress>` 固定宽度 `160px`，彻底消灭顶部悬空大粗蓝条；分页态健康带明确区分「本页」与「当前范围」待验证口径（`本页 37/122 待验证`），全部健康带 Tooltip 统一 `placement="bottom"` 向下弹出不再遮挡上方 KPI 卡片。
- **服务配置 (`ConfigCenterPage`) 彻底拆除冗余双侧栏**：
  - 移除常驻 240px 左侧树边栏、拖宽手柄与重复命名空间下拉，升级为顶部单行横向命名空间分段条（`.config-center-ns-bar`）+ 工具栏分组/前缀筛选下拉，主表格 100% 铺满内容区宽度，`整组对比` 与 `环境矩阵` 零省略号截断。
- **MCP 接入 (`McpAccessPage` & `UnifiedSecurityAuditPanel`) 四大视图重构**：
  - **工具目录**：拆除造成 800px 左侧空白与 50/50 挤压的分栏，升级为顶部子页签（`工具组 | 资源 | 提示词`）+ 顶部横向工具组切换网格 + 100% 全宽动作/入参/资源/提示词横向表；删除「工具面只有 5 组…」啰嗦自述文案，替换为单行可复制 CLI 探活条。
  - **客户端接入**：统一 `33 家` 唯一数据源口径消灭 `33 vs 34` 矛盾，重构为 268px 紧凑可滚动左栏（含检索与接入方式筛选）+ 宽敞右工作区，4 列横向规格表舒展呈现不再折成窄竖条。
  - **调用审计**：`统一安全审计` 彻底删除碰撞堆叠的 15 药丸墙，升级为主体分段 + 分组可搜索操作人下拉；`MCP 协议明细` 彻底删除占满半屏的 11 行密集蓝字链接墙，默认将 85%+ 首屏还给主审计表，按需点击「聚合分析」弹出 3-Tab 标准横向表格抽屉（按 Key / 按工具 / 按小时，支持一键筛选下钻）。

## [2.0.442.RELEASE] - 2026-12-08
### 全站横向列头表格深度重构（零左侧 K-V、零挤压、零右缘裁切）与国内大宗 MySQL 同步双端口根治

- **国内大宗（期货合约发布）MySQL 同步 `CommunicationsException` 根治**：
  - 修复 `infrastructure-quotehub-host` 中 `MysqlConnectionSyncService` 直接原样透传带端口的 `detailFields.roHost`（如 `pc-uf6ege2ca34ul92n0.rwlb.rds.aliyuncs.com:3306`）导致下游 JDBC 拼出双端口 `host:3306:3306` 抛出 `CommunicationsException` 的缺陷；新增规范化 `splitEndpoint`（统一剥离协议头 / 尾随路径 / 多节点首节点 / IPv6 与嵌入端口），同步保护 UAT 与生产只读坐标并补齐回归单测（24/24 PASS）。
- **全站彻底清零左侧 K-V 布局 + `ConsoleTable` 列宽引擎根治**：
  - `ConsoleTable` 将 `hasUserWidths` 严格限定为当前表自有列（彻底消除共享 `storageKey` 跨表污染），并在存在 `width: 'auto'` 列时以 `Math.max(containerWidth, fixedTotal + autoCount * 180)` 兜底，一举根治 `120px` 挤压与 `620px` 右侧大片空白。
  - 全站彻底退役旧左侧 K-V（`detail-drawer.css` 88/120/160px、`sources.css` 84px、`mcp-tools.css` 64px、`polish.css` 单列虚线），将 `KeyValueList`、资源抽屉 `资源概览 / 承载连接坐标 / 物理成员与发现位置 / 元信息 / 云实时信息`、连接抽屉 `连接坐标 / 客户端属性 / 来源与解析元信息 / 安全解析结果`、接入约定、MCP 客户端接入规格、安全审计展开行全部升级为统一的**横向列头表格**（英文原始属性名自动中文化、枚举中文化、净删 286 行旧 CSS）。
- **全站 7 页布局与列宽收口**：
  - `平台链接` 从竖向分组卡片全面重构为顶部胶囊分组筛选条 + 8 列全宽横向列头 `ConsoleTable`，1280px/1440px 亮暗双主题全列零裁切零横滚展示完整 URL 与操作按钮。
  - `服务配置` 修复顶栏右偏裁切、替换 8 颗浏览器原生丑按钮为语义胶囊钮，重调列宽使 `数据文件` 与 `格式（PROPERTIES + 非 public）` 零截断且分页条常驻可见。
  - `接入链路 / 接入与规则 / 连接中心 / 资源中心` 统一消除 1280px 下的徽标/表头/读数带右缘裁切（2,860 项前端单测 + 31/31 列宽拖拽门禁全绿）。

## [2.0.441.RELEASE] - 2026-12-08
### 线上实测热修复（MySQL 安全审计 `LIKE ESCAPE '!'` 与历史后台行读侧归一化）

- **修复 MySQL 宿主环境下安全审计 `?actor=` / `?keyword=` 检索报错**：`JdbcInfraSecurityAuditStore` 将 15 处 `ESCAPE '\\'` 统一切换为 ANSI 兼容的 `ESCAPE '!'`（同步调整 `escapeLike`），彻底根治 MySQL 默认开启反斜杠转义时 `ESCAPE '\'` 转义闭合单引号引发 `Parameter index out of range` 的缺陷。
- **2.0.440 前存量后台任务行读侧无损归一化（零改库、HMAC 100% 完整）**：`JdbcInfraSecurityAuditStore`、`InMemoryInfraSecurityAuditStore` 与前端 `UnifiedSecurityAuditPanel` 对无 `actorId` 的历史 `system` / `internal-sync` 行在聚合、榜单与筛选时统一归类至 `SYSTEM / MACHINE`，彻底杜绝点击「仅人工操作」或活跃人榜单混入后台任务噪音，且不修改数据库既有行、保持所有历史 HMAC 封签完整有效。

## [2.0.440.RELEASE] - 2026-12-08
### 云资源多环境架构根治、统一安全审计人维度与工作台重构、全局抽屉环境切换与表格化升级

- **云资源多环境登记错配架构级根治（彻底消灭「疑似登记环境写错」）**：
  - `InfrastructureCloudEnvironmentResolver` 新增 fail-closed `resolvedCatalogEnvironment` 与 `isMultiEnvironmentCloudAccount`（非生产云账号严禁提升至 `prod`；企业共享 `prod` 云账号按云标签/实例名精准归类为 `dev/qa/uat/prod`）。
  - `InfrastructureTencentCloudInventoryProvider` 与 `InfrastructureAliyunCloudInventoryProvider` 彻底分离「云账号凭据域（`safeAttributes.cloudAccountEnv`）」与「实例真实业务环境（`source.environment`）」，并引入 15s 账号级 `listInstances` 缓存避免跨环境轮扫重复打云 API；`InfrastructureResourcePolicy` 同步为通配 `prod` 云账号展开四环境只读坐标（`prod` 观测与写红线门禁保持 100% 不变）。
  - 审计并升级全部 7 个资源扫描器（RocketMQ / Kafka / RabbitMQ / Database / Elasticsearch / Milvus / Redis）统一通过 `credentialEnvironment(source)` 鉴权、向子资源透传 `cloudAccountEnv`，并更新 `InfrastructureAliyunConsoleLinkBuilder` 与 `InfrastructureResourceCloudDetailService.describeLocations`（输出 `effectiveEnvironment` / `cloudAccountEnv`，根治误报 `environmentConflict`）。
  - 新增启动期幂等存量自愈器 `InfrastructureCloudEnvironmentHealer`：`REAL` 启动时自动修复 `infra_resource_catalog` 与 `infra_resource_source_registry` 中存量误标为 `prod` 的 `qa2-* / uat2-*` 云实例并原子刷新逻辑组与检索投影。
- **统一安全审计后端深度重构（人维度 + 根治 `_______` 与 `system UI` 污染）**：
  - `InfrastructureConnectionAuditService` 新增 `clipAction` 保留中文/Unicode 动作名，彻底修复「显示只读秘密 / 复制只读连接 / 系统自动化凭据拉取 / 导出凭据文件」被替换成下划线 `_______` 的缺陷。
  - `InfraSecurityAuditService` 严格隔离后台内部同步（`SYSTEM / MACHINE`）与真实人工页面操作（`UI / HUMAN`）；新增 `actorOwner` 字段（增量兼容加列 + 向后兼容 HMAC 封签）与 30s 缓存 `McpKeyStore` 归属人解析（支持 `keyId` / `prefix` / `name` / 6 位前缀），将每条 AI/MCP 调用与拒绝事件精准追溯到签发责任人。
  - 升级双层 Spring Security 过滤器（外层 `-102` 401/403 兜底 + 内层 `-90` `HumanActivityAuditFilter`），在 `SecurityContextHolder` 有效期内捕获真实登录 `InfraUser` 的页面写操作与敏感只读动作；汇总接口新增 `humanCount` / `aiCount` / `machineCount` / `distinctHumanCount` / `topActors`，查询/导出与 `self` 隔离同步支持 `actorType` 与 `actorOwner`。
- **MCP 接入布局重构与统一安全审计前端升级**：
  - 彻底移除左侧与主导航重叠的垂直子侧栏与 150px 空白「展开工作台 ›」死列，升级为扁平化顶部单行水平工作台导航栏（`.mcp-workbench-bar`），释放 100% 全宽视口。
  - `UnifiedSecurityAuditPanel` 补齐「活跃操作人」读数、交互式「按操作人筛选」高频人员条（含人工 / AI 密钥及归属人 / 后台系统图标区分与点击行内人名即筛）、`主体类型` 与 `后台系统` 筛选；重构为严格左对齐的 9 列宽防截字布局（1440px 零裁切、零列间裂谷），并对历史库遗留纯下划线动作提供人类可读兜底展示。
- **全局抽屉环境筛选上下文、去重与标准表格化升级**：
  - `ResourceLocatorPage` 抽屉顶栏升级为真正 `position: sticky` 常驻环境/实例上下文控制条（单环境亦常驻，标题栏环境标签可点击联动），明确标识当前处于生产只读或 QA/UAT 具体实例，与 `ResourceDetailPanels` 及 `ResourceCloudLiveSection` 100% 同步；消除 `订阅 Group` 与下方云实时消费组双表堆叠及「疑似登记环境写错」噪音。
  - 全局重构 `KeyValueList` 为紧贴对齐的水平规格表（左弱底标签格 + 发丝分隔线 + 右值格 + 悬停复制钮），并将 `ResourceDetailPanels` 与 `ResourceCloudLiveSection`（含 `消费进度`）升级为「紧凑 KPI 指标带 + 标准 `ConsoleTable` 属性表」，同步清洗 `-1` 哨兵时间戳、隐藏全 `0` 空蓝线 sparkline，并以智能白名单杜绝普通计数/布尔值上的复制图标噪音。

## [2.0.439.RELEASE] - 2026-12-08
### 全站表头列宽拖拽丝滑重构（1:1 独立列宽 + GPU 引导线 + 零误排序 + 零回弹）

- **1:1 独立列宽引擎（`tableColumnResize.ts` + `ConsoleTable.tsx`）**：
  - 彻底取代旧「挤压右邻让位」模型：只调整被拖列宽度并同步表总宽，不再撞上右邻最小宽隐形墙、不再压碎邻列或拉伸空列、末列同样 1:1 自由调宽/收窄，超出视口自然启用横滚。
  - 按下首帧锁定全表直属 `colgroup` 与表总宽（零首帧跳变，过滤嵌套展开子表），拖拽期每帧仅写被拖列 1–2 个 `<col>` 与 GPU `translate3d` 贯通引导线 / 实时像素胶囊（`px`，触界切换琥珀提示），并屏蔽表内 hover 过渡与 Tooltip 弹出（实测 60fps 零慢帧、光标漂移 0–1px）。
  - 彻底根治拖拽可排序列 >240ms 松手误触发排序（改为 `mouseup` 落位瞬间挂一次性捕获期 click 吞噬器，并排除 `th[role="button"]` 误判）；支持 `Escape` 原样回滚与 `window.blur` 自动收尾。
  - 修复 `Home` / 双击复位在 `widthsFromColumns` 宿主（连接中心/资源中心）与 `fitToContainer` 表格上不回位的缺陷，连接/资源列工厂存在用户偏好列宽时跳过自动填充/等比缩放杜绝松手回弹。
- **表头视觉与光标打磨（`console-table.css`）**：
  - 移除整个 `th[data-resizable]` 的 `col-resize` 噪点光标（正文回归平静 `default`，可排序列统一 `pointer`，仅右缘 12px 全高精准手柄显示 `col-resize`），预留右侧 16px 呼吸间距避免与右对齐表头/排序箭头/`?` 图标碰撞；补齐 31/31 Playwright 丝滑门禁（`verify-col-resize.mjs`）与专项契约测试。

## [2.0.438.RELEASE] - 2026-12-08
### 线上实测热修复（表元信息与跨环境表结构 Diff 源属性隔离）

- **修复表元信息 `table-metadata` 与 `table-schema-diff` 在带行级属性表上误报 400**：`InfrastructureResourceLocatorServiceImpl.verificationSource` 收窄为仅向云来源（`ALIYUN`/`TENCENT`）透传 `cloudAccountEnv` 凭据域，不再将子资源（`TABLE`/`TOPIC`/`QUEUE`）行级 `safeAttributes`（如 `tableType`/`engine`）灌入 `InfrastructureSource`，彻底消除 NACOS/数据库表 `table-metadata` 与 `table-schema-diff` 触发源属性白名单 `INVALID_REQUEST` 的问题，并补齐专项回归单测。

## [2.0.437.RELEASE] - 2026-12-08
### 深度全栈迭代升级（云环境根因治理、全中间件闭环联动、6 大 MCP SRE 动作、统一安全审计加固与 1280px 极致打磨）

- **云实例运行环境与账号凭据域分离（根治多环境单云账号误判与 `SOURCE_DISABLED` 报错）**：
  - 新增统一 `InfrastructureCloudEnvironmentResolver`，拆离云账号凭据域（`cloudAccountEnv`）与实例运行环境（`effectiveEnvironment`），打通腾讯/阿里云盘点器、位置过滤与云 OpenAPI 凭据回退，彻底根治单云账号混管 `qa2-*`/`uat2-*`/`prd-*` 引发的环境错配与 `?environment=uat/qa` 误报 `503 SOURCE_DISABLED`。
  - 前端 `ResourceDetailPanels` 保留后端真实诊断文案，当云 OpenAPI 实时面板已就绪时自动降噪为轻量提示；`ResourceCloudLiveSection` 拆分 `topicDetail` 与消费组 `detail` 状态，根治切「Topic 详情」卡在旧消费组的 Bug。
- **全中间件深度联动与 2 秒 SLA 升级**：
  - 打通阿里云 RocketMQ 4/5 与 ALIKAFKA `detail-panels`、腾讯云消费组在线客户端 IP、CKafka 成员分区反推订阅、自建 Kafka `MemberDescription.host()` 在线成员表与并行位点、RabbitMQ 消费者明细与绑定；修复 ES 别名反查路径（`GET /{index}/_alias`）与 ES/RabbitMQ 响应体截断上限（2 MB / 512 KB）；修复 PG `quote_ident(schemaname)` 并新增表总数与 1,500ms 面板预算。
  - 新增多环境表结构差异接口 `GET /api/infrastructure/resource-locator/{resourceKey}/table-schema-diff`；首页无过滤 `search` 复用暖 `catalog-stats` 加速；`GET /{connectionId}/related-resources` 修正为 SQL `LIMIT` 下推；`topicConfigs`/`consumerGroupDetails`/`indexMapping` 接入 30s 缓存与多位置 failover。
- **P0 红线加固、全链路审计补全、REST 真取消与 DBX/OAuth 增强**：
  - Milvus 扫描器/面板与 QuoteHub Host `MysqlConnectionSyncService` 强制 `roUser`/`ro_passwd` 优先，严禁生产回落 `rwUser`；`McpProductionGuard` 拦截带编号生产词元（如 `qa-prod1`）；QuoteHub Host 补齐 `spring-boot-starter-validation`。
  - 统一安全审计补全平台链接凭据查看/复制、MCP Key 明文取回、REST Redis 探活、非生产 DBX 导出、Partner 查询拒绝、资源管理写操作与 `/internal/sync/**` 全量落账，并按角色收紧统一审计查询/导出行级隔离。
  - 新增 `InfrastructureCancelContextFilter`（`/api/infrastructure/*` 180s 硬上限真取消），覆盖 ConfigContentSearcher / Redis / Nacos / 云 OpenAPI 客户端；完善 DBX RabbitMQ SSL `15671` / Kafka SASL / RocketMQ ACL & 5.x / Redis Sentinel & Cluster / Nacos / MongoDB 导出字段，以及 `ProductionExportGuard` 原子防重放与 BYOK 公钥登记；清理 `pom.xml` 重复依赖。
- **6 大一站式 MCP SRE 动作与跨实例可续传任务**：
  - 修复 `infra_connections.instances` `endpointSummary` 凭据口径绕过与 `topic-health` 云兜底/RocketMQ 分区数解析；新增 `consumer-group-inspect`、`table-schema-diff`、`database-inspect`、`index-inspect`（ES + Milvus）、`connection-impact`、`namespace-drift` 并同步文档。
  - `McpTaskStore` / `McpJsonRpcHandler` 支持进度/阶段/断点游标、幂等 `tasks/get`、跨实例 Redis `tasks/list` 与 `tasks/cancel`、超 512 KB 结构化摘要恢复及 Batch 上限（20）与共享预算。
- **前端 1280px 极致打磨与抽屉全链路闭环**：
  - 统一安全审计表收敛至 7 列 + `tableLayout="fixed"`（1280px `790px ≤ 802px` 零裁切）、根治双展开箭头并压缩 `#/mcp` 上部高度 ~100px；`ConnectionsTable` 旧缓存列宽保底防 `PolarDB PostgreSQL` 截断；`LiveTelemetryPill` 多态诊断挂载至接入与规则/接入链路页；连接抽屉合并单一「关联资源」真表且跨页跳转自动关闭零残影；资源抽屉统一原地压栈钻取（库→满宽「包含表」`ConsoleTable`、多环境列+索引 Schema Diff、Redis 原地探活抽屉、RabbitMQ Queue↔Exchange、ES 结构化 Mapping 表）并补全无后端交互式 Demo 站。

## [2.0.436.RELEASE] - 2026-12-08
### 视觉打磨（固定列实色防透字与统一安全审计表自适应）

- **全站表格固定列实色防透字**：`console-table.css` 为固定列单元格（`ant-table-cell-fix-*`）改为实色基底 `var(--infra-table-fixed-bg)` 叠 `linear-gradient(var(--row-bg))` 混合层，彻底根治亮色/暗黑模式下选中行、悬停行与异常连接行在横向滚动时右侧列文本透字重叠的问题。
- **统一安全审计表自适应**：`UnifiedSecurityAuditPanel` 启用 `ConsoleTable` `fitToContainer` 并收紧列宽配额（`scroll.x = 760`），避免 `#/mcp` 调用审计分栏在 `1280px` 桌面宽度下右侧列头裁切。

## [2.0.435.RELEASE] - 2026-12-08
### 重构与升级（全栈 2 秒 SLA、统一安全+MCP 审计底座、跨环境全中间件抽屉联动、实时状态 SSE 与 DBX 全中间件只读安全导出）

- **前端 UI/UX、60fps 丝滑交互与全站真分页统一**：
  - 根治抽屉内表格粘顶表头浮空错位（仅自带内部纵向滚动区启用 sticky 表头、移除刷新态表头半透明），消除暗黑模式可排序表头切换闪白与 `1280×800` MCP 接入面表溢出。
  - 全站数据表彻底清零 `<ShowMoreRow>` 滚动追加与无分页长表，统一迁入单一 `ConsoleTable` 真分页（`ConsolePager` 统一摘要 + 页长切换器），同步修复 `ConnectionInstancesPanel` 单行等高工具栏与满宽铺展、`SourcesPage` 右侧契约表 440px 无裁切。
  - 全链路拖拽 60fps 零卡顿重构：移除每列 `HeaderResizeGrip` 的 `ResizeObserver`，`ConsoleTable` 表头单元格组件身份稳定化、`tableColumnResize`/`beginDragResize`/`useResizableDrawer` rAF 合帧直写 DOM + 松手一次性提交与持久化、`usePanelSplitWidth` 零每帧写 `localStorage`，消除 `.infra-spine` 220ms 缩放风暴与切页闪屏。
  - 深度交互体验重建：桌面端隐藏冗余 `PageFamilyTabs`（仅窄屏保留）、升级左轨激活指示与组间发丝线、修复 `ScanTimeline` 裁切；资源详情抽屉新增**粘顶多环境分段联动条**与**抽屉内钻取面包屑栈**（`← 返回`），重建 RocketMQ 5 / Kafka **Topic ↔ 消费组 ↔ 在线客户端 IP ↔ 分区位点/堆积**双向交叉筛选与一跳直钻，以及承载连接速览/库表互跳/连接抽屉承载资源一键开抽屉闭环。
  - 全接口补齐 `AbortSignal` 取消透传与 `180s` 硬上限拦截。
- **后端 P0 安全红线、2 秒 SLA 性能与实时状态 SSE**：
  - **严格生产只读红线**：Redis 生产/预发探活下推 `readValue=false`（绝不向生产发送 `GET`）；配置中心 `FULL` 档补齐 URL 嵌入式凭据脱敏；MCP `findConnectionPage`/`redis-key-probe` 补齐受限 key 作用域校验；MCP Nacos 写操作显式接入 `McpProductionGuard.requireNonProductionConfigWrite` 硬禁令；`tasks/get` 强制 `ownerKeyId` 属主隔离。
  - **2 秒 SLA 与零故障 `catalog-stats`**：`/resource-locator/sources`（原 2,045ms）与 `catalog-stats` 升级为永不清空旧健康值的 SWR 缓存 + 启动预热；`connections/{id}/related` SQL `LIMIT` 下推；`listInstances` 改非阻塞 `coordinatedRead`；`cloud-detail` 收紧至 1,750ms 并行探测且支持 RocketMQ 5 / CKafka 一跳并发富化成员 IP 与分区位点；修复 Redis 面板 `reveal("password")`、Nacos `shutDown()` 线程泄漏与 RabbitMQ 脱敏/vhost；补齐表存储字节与 Oracle/SQL Server 表元数据分支。
  - **实时状态 SSE 流**：新增 `GET /api/infrastructure/events/stream`（`text/event-stream` + `X-Accel-Buffering: no` + 20s 心跳 + 零 DB 首帧快照），镜像 WS 连接/扫描进度并驱动前端 `useInfraStatusStream` 无 URL 令牌实时刷新。
- **全链路 MCP 排障、真取消/跨实例续传、统一安全审计底座与 DBX 全中间件只读导出**：
  - 新增 `InfrastructureCancelContext`（JDBC `Statement.cancel()` + HTTP `disconnect()` + 180s 守护定时硬上限），接入 `notifications/cancelled`、HTTP 断连与 `tasks/cancel`/`tasks/list`；`McpTaskStore` 支持 Redis 结果持久化（512 KB 护栏）与 2s 懒创建。
  - 新增 MCP 一站式动作 `infra_resources.table-inspect`、`infra_resources.topic-health`、`infra_session.security-audit` 及配置中心结构化跨环境 KV Diff（`keyDiff` + `valueDiffMasked`）。
  - 落地**统一基础设施安全审计底座**（`infra_security_audit` + `BridgingInfrastructureAuditLogger` + 401/403 拒绝过滤器 + `McpCallAuditRecorder` 双向回写宿主 `sys_audit_log` + HMAC 防篡改封签 + 前端统一 `ConsoleTable` 审计面板）。
  - `InfrastructureDbxConfigExporter` 生产/保护环境优先 `roHost`/`roUser` 且永不暴露 `rwUser`，全覆盖 MySQL/PolarDB/PostgreSQL/Oracle/SQLServer/Redis/Elasticsearch/Milvus/Nacos/Kafka/RocketMQ/RabbitMQ/MongoDB/ClickHouse 等中间件；导出安全面新增 Partner 公钥列表/吊销、`RSA-OAEP-256+AES-256-GCM` 混合信封加密、不可变 `userId` OAuth 绑定、全链路审计与 `quotehub-host` 宿主配置。

## [2.0.434.RELEASE] - 2026-12-07
### 重构（精密控制面 v4 视觉重塑 + 全站组件绝对单源统一 · 2026-12-07）

彻底退役旧「微信扁平 v3（`#07c160` 绿 + 1,820 行 `wechat-flat.css` 补丁栈）」与历史多套平行表格/抽屉/检索/键值实现，完成前端全站架构级单源重构与视觉体验深度升级：

- **设计系统 v4「精密控制面（Precision Control Plane）」**：
  - 亮色板三层冷灰石板（`#f1f5f9` 侧栏 / `#f8fafc` 画布 / `#ffffff` 面板）+ 精密钴蓝行动色（`#1d4ed8` / `#2563eb`）+ 色盲友好语义三色（青绿 `#0f766e` / 深琥珀 `#9a4e00` / 玫红 `#be185d`，WCAG AA ≥4.5:1 且红绿色盲 ΔE ≥ 9）；暗色板 Obsidian Slate（`#0b0f19` / `#0f1524` / `#131b2e` + 亮钴蓝 `#60a5fa`）。
  - 桌面控件统一 `34px` 精密节奏、`150ms cubic-bezier(0.23, 1, 0.32, 1)` 动效、侧栏新增几何 SVG 品牌徽章与 `⌘K` 全局命令入口、全局关闭两字中文按钮插空格（`autoInsertSpace: false`）。
  - 样式架构瘦身：删除 `wechat-flat.css`（1,820 行），收敛为唯一表格样式层 `console-table.css`（禁止跨文件 `.ant-table` 规则）与全局语言层 `control-plane.css`，总样式行数由 **12,350 → ~10,645 行**（净减 1,700+ 行）。
- **全站组件绝对单源（「代码只保留一套」）**：
  - **唯一表格引擎 `ConsoleTable`**（全站 7 大页面、所有子表与抽屉表统一，删除 `ConsoleTableSurface`、消除全部手写 `<table>`、伪表 div 网格与 `mcp-key-card` 平行视图；内建表内查找/只看命中行/三态排序/列宽拖拽/分页/空态/错态）。
  - **共享原语全面合并并删除 18 份重复源码**：`ConsoleDrawer`（自动注入 `.infra-console-layer` portal 皮肤与拖拽调宽）、`KeyValueList`（全站零 `antd Descriptions`）、`SearchInput`、`ReadoutBand`、`SemanticTag`（收编 `EnvTag`/`ScanStatusBadge`/`DraftBadge`）、`CopyButton`、`confirmAction`/`ConfirmButton`、`SavedViewsMenu` + `useSavedViews`、`CommandPalette`/`QuickCommandPalette`、`ColumnSettingsPopover`、`useExpandedPreference`；新增 `componentSingleton.test.ts` 与强化 `tableSingleton.test.ts` 锁死零回潮。
- **真实浏览器全链路验收与防线加固**：
  - 修复 `index.html` 无域名限定的登录跳转（对齐 `hostLogin.ts`，仅在 `innodealing.com` / `*.innodealing.com` 自动跳登录，恢复开源宿主与 `dist/demo` 演示站 `6/6` 渲染）。
  - 修复 `request.ts` 拦截非预期 `text/html` SPA 回落响应，并在 `commandPaletteView.ts` / `filterChipsView.ts` / `ConnectionsPage.tsx` / `ResourceDetailPanels.tsx` 补齐防御守卫，消除演示/异常响应下的 3 处白屏崩溃。
  - 修复 1024px 侧栏折叠瞬态与分组标题 1px 分割线、连接页「刷新来源」按钮边框间距、产品列宽裁切（`PolarDB PostgreSQL`）及 MCP 检查器 ≥80% 用量 warning 告警高亮。

### 修复（Infra 扫描批次复用缓存过期滞留 + 总量预算 + PG 故障熔断 · 2026-12-07）

生产事故：infra 宿主（Xmx1024m）2026-12-03 → 12-07 深度扫描期间反复
`OutOfMemoryError: Java heap space`（OOM 前日志紧挨 `[DEEP-SCAN] … InfrastructureDatabaseResourceScanner`），
OOM 打死 Tomcat NIO Poller 线程，服务僵死 4 天。full GC 后 `jcmd GC.class_histogram`（存活 ≈450MB）：
char[] 2,295,031（284MB）、String 2,293,819（55MB）、`LinkedHashMap$Entry` 1,144,408（45MB）、
`Collections$UnmodifiableMap` 20,077、`ScannedInfrastructureResource` **18,877**——约 1.9 万个扫描资源被钉住，
每个 `safeAttributes` 平均 ~57 项（≈20KB/个，合计 ≈400MB）。

- 根因：`InfrastructureResourceScanCoordinator.batchReuseCache` 的过期条目**只在同一来源再次扫描时**
  惰性移除；轮转扫描（每轮 64 源 / 共 358 源）下一个来源数小时才轮回一次，过期批次全程滞留。
  且只有单条上限（2000）与条目上限（256），没有总量预算（理论 256 × 2000 = 51.2 万资源）。
- 修复：写入时主动清过期 + 扫描入口节流清过期（≤1 次/60s）；新增
  `infrastructure.resource-catalog.scan-batch-reuse-max-total-resources`（默认 **10000**，0 = 不限制），
  超出按 cachedAt **从旧到新淘汰**；满 256 条也改为淘汰最旧一条，不再整体 `clear()`（clear 会让所有源同时
  退回全量扫描形成扫描波）。单批超过总预算/单条上限时不缓存，并移除该源旧条目（防止手动刷新后复用更旧数据）。
- 同类收口：ES 扫描器 `esScanCache`（持有整源 `ScannedInfrastructureResource` 列表）原无条目/总量上限、
  过期永不移除、TTL 关闭时只写不读——改为同一套预算（清过期 + 256 条 + 共用总量预算，TTL 关闭不再写入）。
- 宿主 quotehub-host 同步暴露 `QUOTEHUB_INFRA_SCAN_BATCH_REUSE_MAX_TOTAL_RESOURCES`（默认 10000）。
- 启动期 PG 挂死时每个探针串行吃满 60s（`socketTimeout=60`）→ `InfrastructureDataSourceConfig`
  补 pgjdbc `connectTimeout=5` / `loginTimeout=10`，建连限 10s；同时在 `InfrastructureConnectivityFailures`、
  `InfrastructurePermissionProofService` 与 `InfrastructureVerificationAuditService` 中补齐 10s PG 连通性快速熔断，
  避免底座库故障时同步请求级联阻塞。
- 测试：协调器新增 5 条（过期条目无需同源再读即被清、扫描入口节流清理、总量预算按旧到新淘汰且全程不超预算、
  256 条淘汰最旧而非清空、开预算后复用命中不变）+ `InfrastructureScanCacheBudgetTest` 5 条；
  后端全量 **5,236 / 0 失败 / 0 错误（8 skipped）**（此前 5,226，+10）。

### 修复（2.0.433 会话过期自动跳门户登录 · 2026-12-03）

用户实报：infra 独立域名（infra.innodealing.com）下 token 过期后只显示「会话已失效」横幅，
必须回 quotehub 重新进入才能恢复。

- 新增 `utils/hostLogin.ts` 补**已进页面后**的失效链路：401 / WS 1008 统一经
  `markSessionExpired` 跳 `quotehub /login?redirect=<当前地址>`（60s 防抖，回跳后仍 401
  则停在横幅，不形成跨站死循环）；未识别宿主（本地 dev/预览/第三方宿主）不跳，保留横幅。
- 分工保持单源：进入页面时的登录交接消费（`window.name = quotehub-auth:<token>`）与
  无 token 顶层跳转仍由 `index.html` 内联引导脚本负责，本次不重复实现。
- 失效横幅补「去登录」手动入口（防抖期内/宿主不可识别时的出路）；不新增 localStorage 键。
- 另修生产接入面：`infra.innodealing.com` 的 nginx server 块补 `location = /mcp` /
  `location ^~ /mcp/` → `127.0.0.1:7791/quotehub/infra/mcp`（此前 `/mcp` 落入兜底
  `location /` 被 302 到控制台，外部 MCP 客户端连不上）。
- 测试：console **2,836（2,835 pass / 1 skip，新增 hostLogin 6 条）**，`tsc` 0 错；
  后端 5,226/0（8 skipped）。

### 修复（2.0.423 Topic 点组拉不到消费者实例 IP · 2026-12-01）

用户追问「消费者都拉不到」：Topic 实时卡的组列表能出，但点「位点」只调 `consumer-lag`，
**从不调 `consumer-connections`**——消费者实例表只对 CONSUMER_GROUP 资源存在。

- 抽出 `enrichGroupView`（位点 + 在线客户端 + 腾讯订阅 Topic 聚合），`loadGroupDetail`
  与 CONSUMER_GROUP 卡片共用；Topic 点组后同样拉成员。
- 成员列统一 `ClientId/ClientAddr/Language/Version/MessageModel`（此前 Topic 走旧
  `ClientHost/MemberId` 键，真实 `ClientAddr` 被裁列）；标题统一「消费者实例（IP）」。
- 空态说明对 Topic 点组也生效：该组确实无在线客户端时显示
  「TROCKET 的消费者实例接口未返回明细（consumer-connections：EMPTY）；在线客户端数仍以位点接口为准」。
- 验证（线上 7791 真实数据）：`onshore-excel-service_dynamic-function-cache`（ConsumerNum=1）
  → 消费者实例（IP）（1），`10.68.6.158:42920 / JAVA / V4_7_1`；
  `onshore-ws-gateway_group-message-request`（ConsumerNum=0）→ 诚实空态说明。
- 控制台 2698（2697 pass/1 skip）、typecheck 0（并行 WIP 的 ConsoleTable 类型红不在本改动内）。

### 修复（2.0.422 实时卡云位置不可选/假空态 · 2026-12-01）

用户截图实报：Topic 实时卡的「云位置」是一条约 600px 的超长文本带，中间还夹着
「该实例未返回消费组（不是加载失败）/ 暂无消费组」——位置选不了，看着像没数据。

- **选择器**：原生 Segmented 承载 4 个长标签（含「（实例名判定；来源登记 prod）」）会被压成
  文本带且不可点选。改为紧凑 `Select`，按「真实环境 + 厂商」分组（组内多实例合并标「等 N 个」），
  标签只留「厂商 · 实例 · 真实环境 ⚠」，冲突细节仍在下方警示段。
- **假空态**：`CLOUD_LOCATION_AMBIGUOUS` 时只清空行、未清 `detail/lastAt/resolvedBy`，
  于是继续显示上一资源（或组视图）的「暂无消费组」，标题还写「最近刷新」。
  现歧义/不可用一律清空三者，并在未取数时显式标注「尚未取数：选择云位置后显示该实例的实时数据」。
- 验证（线上 7791 真实数据 + 本地新 bundle，只读代理）：4 个候选正确成组；选中腾讯 qa2 →
  123 个组、选阿里云 prd-rmq-bond → `rmq-cn-smw4ddxst08` 的组；1440/390 无溢出、无 pageerror。
- 控制台 2697（2696 pass/1 skip）、typecheck 0；契约 +2。

### 修复（2.0.421 配置中心排序 aria-sort 接线 + TOPIC 默认视图 · 2026-12-01）

- **配置中心主列表排序**：文档声称 `aria-sort 报方向`，但页面从未引用 `ariaSortOf`——
  读屏/自动化拿不到排序方向。现按 WAI-ARIA 挂在 `role=columnheader` 格容器（button 不挂），
  三列补 `data-cc-sort` 锚点；两处契约守卫同步。
- **TOPIC 实时卡默认视图**：自建集群 TOPIC 打开时默认停「消费组」，云上无承载 → 首屏红色
  `CLOUD_TOPIC_LOCATE_FAILED`；现在定位失败自动切「Topic 详情」并回落自建集群。
- **独立宿主**：`infrastructure-quotehub-host` pin 升到 2.0.421（下次拆分发布即带上以上修复）。
- 控制台 2696（2695 pass/1 skip）、typecheck 0；操作审计探针现代化后 19/19。

### 修复（2.0.420 Infra 全量扫描 OOM/卡死：大源结构枚举熔断 + 轮次边界 · 2026-12-01）

- 生产 00:38 实测：4 路并发扫描 12k/17k 表共享 PolarDB 时，列/索引指纹对象图（单次堆转储
  52.8 万个 `ColumnSignature`）把 384MB 堆打爆，HTTP 线程 `OutOfMemoryError`，Infra 卡死。
- 新增 `scan-structure-max-tables`（默认 2000）：超过上限的源每轮最多收录 2000 张表，
  按游标轮转、多轮覆盖全部；跳过列/索引枚举并标记 SOURCE_PARTIAL，PARTIAL 不触发存量表失活。
- 批次复用缓存新增 `scan-batch-reuse-max-resources`（默认 2000），大源批次不再滞留 20 分钟。
- 调度新增 `scan-max-sources-per-round` / `scan-round-budget-seconds`：限量 + 墙钟预算 +
  游标轮转，避免一轮跑数小时、尾部来源饥饿；`roundRunning` 防止手动刷新与定时轮次叠加。
- Host 默认单路扫描（`max-concurrent-sources=1`），并暴露上述配置键。
- 测试：starter 5220/0；host 17/0。

### 修复（2.0.419 元信息页签 TDZ 崩溃：回落 hook 声明顺序 · 2026-11-30）

- 2.0.417/418 切到「元信息」页签时整块 React 子树崩溃：
  `ReferenceError: Cannot access 'pn' before initialization`（实浏览器 pageerror 捕获）。
  根因：`loadTopicDetail` 的依赖数组引用了**在其后面才声明**的 `loadSelfHostedTopic`
  （`const` 的 TDZ），而实时卡只在元信息页签挂载——所以恰好一切页签就炸、抽屉消失。
- 修复：`loadSelfHostedTopic` 声明前移；新增源码顺序守卫（两个回落 hook 必须先声明后引用）。
- 2.0.419 取代 2.0.417/418；控制台 2696/2695、typecheck 0。

### 修复（2.0.418 纠正 2.0.417 误带并行 WIP：控制台基址回退宿主前缀 · 2026-11-30）

- **2.0.417 作废**：其控制台产物从工作区构建，误带入了另一会话未提交的「控制台基址
  改 `/quotehub/infra`」改动，导致内嵌宿主（7788）下所有 `/quotehub/api/infrastructure/*`
  404、实时卡全空。发布门禁的 ALLOW_DIRTY 同时绕过了本仓工作区检查，构建又直接读工作区——
  两个口子叠加才会发生。
- 2.0.418 从 **HEAD 归档**（`git archive`）干净构建：控制台仍挂
  `<ctx>/infrastructure-console/`、API 基址 `<ctx>`（宿主 `/quotehub`），不含任何未提交 WIP。
- 并行会话的拆分基址改动保留在其工作区，待 7791 服务上线时随其提交发布。
- 测试沿用 2.0.417（TOPIC 回落）；后端 5219/0、控制台 2695/2694。

### 新增（2.0.417 TOPIC 侧同样回落自建 RocketMQ · 2026-11-30）

- 2.0.416 只给消费组接了「云上无承载 → 自建集群」回落；TOPIC 仍只报未定位到。
  现在 `topic-detail` 返回 `CLOUD_TOPIC_LOCATE_FAILED` 时，同样按 Nacos 命名空间回落
  `detail-panels`：Topic 元信息（队列数/权限/顺序）+ 关联消费组（堆积/位点/TPS）并入卡片，
  卡头「自建 RocketMQ · 按 Nacos 命名空间读取」。
- 生产实测样本：`QUICKFIXJ_BROKER_SIX_TIER_QUOTE`、`aigc-task`（各 1 组）、
  `analytics_i_org_login`（2 组）在自建集群有订阅组与位点。
- 测试：控制台契约 +1（topic 回落 + 两个 section）；控制台 2695/2694 pass。

### 新增（2.0.416 云上无承载时回落自建 RocketMQ 在线客户端 · 2026-11-30）

- 生产实报的 mse-only 组（位置只记 Nacos `mse-*`）在云 MQ 实例上确实没有承载——50 个样本
  0 命中（旧反查曾拿同名 Kafka 组顶替，直查 `consumerProgress:null`）。但这些组在自建
  RocketMQ 集群里有真实消费者：元信息面板（`detail-panels` → `DefaultMQAdminExt` 只读，
  按 Nacos 命名空间解析 namesrv/ACL）实测返回 16 个在线客户端 IP。
- 实时卡：云定位返回 `CLOUD_TOPIC_LOCATE_FAILED` 时，按同一环境回落 `detail-panels`，
  把「在线消费实例」「订阅 Topic」「队列位点」并入卡片（`membersSource=self-hosted-admin`，
  注记「已按 Nacos 命名空间从自建 RocketMQ 集群读取」），不再只给一句「未定位到」。
- 测试：控制台契约 +1（回落链与来源标注）；控制台 2694/0（2693 pass/1 skip）、typecheck 0。

### 修复（2.0.415 环境以实例名为准：uat2-*/qa2-* 被登记 prod 时不再取不到 · 2026-11-30）

- 生产实报：uat 消费组的位置只有 `rmq-4zpzjzpoe`（实例名 `uat2-rmq-5-tx`），来源把它登记成
  prod——uat 用户按登记环境取数得到 `CLOUD_LOCATION_NOT_FOUND`，看不到自己那台实例上的
  消费者 IP（实测该组在 uat 实例上有 1 个客户端 10.69.8.57:56786）。
- 环境判定改为「实例名优先」：实例名（uat2-* / qa2-* / prd-*）与请求环境一致即采用，
  即使登记环境不同；登记环境与实例名都指向别的环境才排除。仍未做跨环境回退
  （qa 请求不会拿到 uat 实例）。
- 前端警示只看实例名（此前把组名 `onshore..._group` 里的业务词误判为环境冲突）。
- 测试：后端 +1（uat/prod/qa 三向）；控制台 2692/0/1。

### 修复（2.0.414 重复 Nacos 位置不再误判 AMBIGUOUS · 2026-11-30）

- 同一环境同一 provider 的重复 Nacos 位置（配置中心同实例多条目）不再触发
  `CLOUD_LOCATION_AMBIGUOUS`——它们没有可选差异，选中任何一条结果相同；只有环境或厂商
  真正不同才要求调用方选择。此前 qa 环境抽屉卡在「请选择云位置」且选项全是 Nacos，
  按命名空间推断云实例的链路根本走不到。
- 前端选择器同步按「环境+provider 去重数」显隐（重复 Nacos 行不再渲染选择器）。
- 测试：后端 +1（同 provider 重复/跨环境/多云判据）；控制台 2692/0/1。

### 新增（2.0.413 ONS 消费者实例 IP + 按 Nacos 命名空间推断云实例 · 2026-11-30）

- **ONS 消费者实例（IP）**：`OnsConsumerGetConnection`（Data.ConnectionList.ConnectionDo[]，
  含 ClientAddr/ClientId/Language/Version）接入 `consumer-connections`；修正 2.0.411 的
  「ONS 不返回客户端 IP」错误结论。前端 ONS 组同样渲染「消费者实例（IP）」表。
- **按 Nacos 命名空间推断云实例**：资源位置只记 Nacos（mse-*，生产实测 733 个资源）时，
  用命名空间（prd/qa/uat/intl-prd）推断环境，只在**同环境**云实例中反查（实例名线索
  prd-rmq-* / qa2-* / uat2-* 优先）；反查产品族收窄到资源类型（ROCKETMQ → ROCKETMQ5/ONS/TROCKET，
  KAFKA → ALIKAFKA/CKAFKA），杜绝同名 Kafka 组冒充 ROCKETMQ 组（生产实测曾命中 alikafka_pre-*）。
- 回执 `location.resolvedBy=namespace-inferred` + `inferredEnvironment`/`namespace`，
  推断依据可见而非含糊；未命中时 `locate.instanceEvidence` 带回该环境参与判定的实例名与
  `rmq.env` 标签（最多 12 条），回答「为什么没定位到」。
- 顺序修正：`rmq-cn-*`（阿里云）优先 ROCKETMQ5，不再先拿腾讯 TROCKET 空跑。
- 测试：后端 +8（ONS 成员视图、命名空间推断、产品族收窄、环境过滤反查、
  `rmq.env` 标签证据、未命中证据）；控制台 2692/0/1。

### 新增（2.0.412 腾讯消费组订阅 Topic 聚合 + 原始返回可见 · 2026-11-30）

- **TROCKET 消费组看不到关联 Topic**：`DescribeConsumerGroup` 不带订阅关系；新增只读
  `consumer-client-topics`——先用 `DescribeConsumerClientList` 取客户端（上限 20），
  再逐个 `DescribeConsumerClient.TopicList` 聚合（最多 10 个客户端，`truncated` 如实标记），
  返回 Topic/堆积量/队列数/订阅规则/最后更新时间；组视图「订阅 Topic」表对腾讯同样成立。
- **不丢字段**：实时卡底部新增可折叠「原始返回（未映射字段也在这里，排障用）」
  （`data-note=cloud-raw-result`）——结构化视图未覆盖的字段不再在界面上消失。
- payloadOf 识别 `topics[]` 业务键（否则聚合载荷会被当成无业务键、视图静默为空）。
- 测试：后端 +1（聚合→topicLag）；前端契约 +1；控制台 2692/0/1。

### 修复（2.0.411 ALIKAFKA/CKAFKA 成员 IP 补齐 · 2026-11-30）

- ALIKAFKA `GetConsumerProgress.topicList[].offsetList[]` 已含 `clientIp/clientId/memberId`，
  但成员行只有 `ClientHost` 键，新的组视图「消费者实例（IP）」按 `ClientAddr` 取列会漏掉——
  后端为 ALIKAFKA/CKAFKA 成员同时写 `ClientAddr` 别名；实测 agent-recharge-group-prd
  可见 `/172.16.22.96`。ONS 位点接口（OnsConsumerAccumulate）不返回客户端 IP，
  组视图如实说明「可在云控制台查看消费者实例」。
- 后端 +1 单测（ALIKAFKA 位点→成员 IP）；控制台 2691/0/1。

### 新增（2.0.410 消费者实例 IP 列表 + 实例名环境判定 · 2026-11-30）

- **消费者实例（IP）**：消费组实时卡新增「消费者实例（IP）」表——clientId、客户端地址、
  语言、版本、消费模式。新增只读 `consumer-connections`（REST/MCP 同链）：
  - 阿里云 ROCKETMQ5：`ListConsumerConnections`（hostname 即客户端 IP、egressIp、language/version/messageModel）；
  - 腾讯 TROCKET：`DescribeConsumerClientList`（ClientAddr/ClientId/Language/Version/ConsumerLag，5.x 集群）；
  - 产品门控：CKAFKA 仍走 DescribeGroupInfo；ALIKAFKA/ONS 无该接口时不发请求，并显示
    「消费者实例接口未返回明细」的诚实说明（不以空表冒充完整）。
- **环境判定（按实例名）**：候选位置新增 `environmentHint/environmentConflict`——
  `uat2-rmq-5-tx` 之类实例名会被判定为 uat，选择器标签显示「uat（实例名判定；来源登记 prod）」
  并加 ⚠；不再把腾讯测试实例当作 prod 直接展示。TOPIC/消费组/队列共用同一判据。
- 测试：后端 +3（环境推断/两种成员载荷→成员视图）；前端契约 2 条；控制台 2691/0/1。

### 修复（2.0.409 位置环境与实例名不符警示 · 2026-11-30）

- 生产核对：同一消费组的腾讯位置实例名为 **uat2-rmq-5-tx**，却由来源
  `tencent-prod-rocketmq` 登记为 prod（阿里云位置为 `prd-rmq-bond`）。这是来源侧
  环境标注问题，平台不擅自改标签。
- 实时卡位置选择器：候选的「环境/厂商/地域」标签在实例名与环境疑似不符时加 ⚠，
  并在下方注明「位置环境标签与实例名疑似不符，请核对来源配置」（`data-note="location-env-name-mismatch"`），
  点名可疑候选；同名规则也覆盖 qa/uat 环境里出现 prod 实例名的情况。
- 控制台 **2690 pass / 0 fail / 1 skip**。

### 修复（2.0.408 选择云位置后立即重取 · 2026-11-30）

- 2.0.407 在 Segmented onChange 里 `setChosenLocation` 后立刻调用 `loadGroups()`：
  callback 闭包仍是旧 chosenLocation，首次重取不带 environment/provider，界面停在歧义态。
  改为「chosenLocation 变化 → effect 触发 loadGroups」，在状态提交后的渲染里取数；
  浏览器实测选择「prod · 阿里云」后请求带 environment=prod&provider=aliyun 并出订阅 Topic。

### 修复（2.0.407 未带 environment 时也禁止默认取第一个云位置 · 2026-11-30）

- 2.0.406 的歧义判定只在 environment 非空时生效；抽屉未选环境时 `environment` 为空，
  后端仍取第一条（腾讯云）——界面会先显示腾讯数据，用户实报的「混用」未除根。
- 现**与 environment 是否为空无关**：候选云位置 >1 且未指定 provider 一律返回
  `CLOUD_LOCATION_AMBIGUOUS` + `locationCandidates`；前端选择项携带「环境+厂商+地域」，
  选中后同时透传 environment 与 provider。后端单测补「未带 environment 仍返回全部候选」。

### 修复（2.0.406 同环境多云位置选择 / 禁止跨环境取数 · 2026-11-30）

- **用户实报「prod/qa 混用」根因**：资源位置选择在无该环境坐标时**静默回退**到别的环境
  （qa 请求拿到 prod 的腾讯实例），且同环境多云时取第一条——prod 的阿里云与腾讯云实例
  被混成一套实时数据。现改为：environment 非空时只接受该环境位置（无则
  `CLOUD_LOCATION_NOT_FOUND`，不跨环境）；同环境多云且未指定 provider 时返回
  `CLOUD_LOCATION_AMBIGUOUS` + `locationCandidates`，前端在实时卡提供「云位置」选择并
  透传 provider；指定不存在厂商 → `CLOUD_LOCATION_PROVIDER_NOT_FOUND`。TOPIC/消费组/队列通用。
- **消费组关联 Topic**：阿里云 RocketMQ5 `GetConsumerGroupLag` 的 `topicLagMap` 在组视图
  以「订阅 Topic（按 Topic 堆积）」表呈现（Topic/待消费/在途/投递耗时）；腾讯 TROCKET
  无该字段时保持原有诚实说明。用户选的阿里云位置即可看到关联 Topic。
- 测试：后端 +1（同环境多云候选/provider 选择/qa 不跨环境回退）；前端契约 +3；
  控制台 **2689 pass / 0 fail / 1 skip（2690）**。

### 修复（2.0.405 resource-detail 信封解包 · 2026-11-30）

- **与 2.0.399 同款「多一层信封」**：resource-detail 的 `result` 是 cloud.query 外层
  （`{provider,...,result:{metrics}}`），2.0.404 前端按 `result.metrics` 读会得到空，
  队列卡误判「指标未取到」。现按递归解包（metrics 或 result 下钻，深度 ≤4），
  与后端 `result.result.metrics`（实测 72 个队列）对齐；契约定点锁定 `unwrapMetrics(body.result)`。

### 新增（2.0.404 AMQP 队列指标接入云监控 · 2026-11-30）

- **E 项落地（实测生产 AK 具备 CMS 读权限）**：新增只读读路径 `queue-metrics`
  （aliyun/AMQP）：STS `GetCallerIdentity` 取账号 ID + 云监控 `DescribeMetricList`
  （`acs_amqp` 命名空间，`InstanceVhostQueueMessageAccum` / `InstanceVhostQueueConsumers`，
  维度 userId/regionId/instanceId/vhostName）。实测不带 queueName 维度可一次返回该
  vhost 下全部队列数据点，因此一次调用覆盖整页；后端按「每队列最新时间点」归并并缓存 30s。
- **前端**：AMQP 队列卡在 `queues` 之后静默合并指标——消息数/消费者数两列不再留白；
  取到即隐藏来源限制注记；CMS 失败/无数据时仍如实标注「本次未取到（不以 0 冒充）」。
  腾讯 TRABBIT 保持 DescribeRabbitMQQueues 的 MessageHeapCount/ConsumersNumber 不变。
- **MCP**：`cloud-api` / `cloud-detail` 操作面新增 `queue-metrics`（注册表描述与
  `docs/MCP.md` 同步；REST 与 MCP 同一条 service 链）。
- 测试：后端单测 2 条（最新时间点归并/跳过空 queueName）；前端契约 3 条
  （调用、按队列名合并、失败文案）。控制台 **2686 pass / 0 fail / 1 skip（2687）**。

### 修复（2.0.403 AMQP 队列指标来源限制注记 · 2026-11-30）

- **E 项评估（当轮实测取证）**：阿里云 AMQP `ListQueues`（cn-shanghai
  `amqp-cn-zvp2ct6pk004`）只回 name/ownerId/vhostName/attributes/createTime/
  lastConsumeTime，**不回**消息数/消费者数；腾讯 TRABBIT `DescribeRabbitMQQueues`
  才回 `MessageHeapCount`/`ConsumerDetail.ConsumersNumber`。
- **UI 如实标注**：AMQP 队列卡在「全部行都缺两列指标」时给出注记
  「消息数/消费者数：AMQP ListQueues 不返回该指标（来源限制）；CloudMonitor
  指标未接入，不以 0 冒充」（`data-note="amqp-queue-metrics-limited"`）。
  CloudMonitor 接入需新 CMS 读接口与 AK 权限验证，列为后续独立任务。
- 新增源码契约测试 2 条（注记条件 + 列绑定来源字段、不得渲染成 0）。
  控制台 **2685 pass / 0 fail / 1 skip（2686）**。

### 修复（2.0.402 实时卡表格可拖拽 + 已下线作用域文案 · 2026-11-30）

- **用户实报「表格无法拖动」**：资源抽屉「元信息 → 实时（云 OpenAPI）」的
  「订阅 Group / Topic 堆积 / 分区堆积 / 分区位点 / 在线客户端」等子表以及
  队列/消费组列表表头**拖拽只选中文字、列宽不动**。根因：这三族表由
  `ResourceCloudLiveSection` 内联渲染，晚于 2026-11-27 表格统一战役，从未接
  列宽拖拽（无手柄、无 `data-resizable` 列序锚，rc-table 也没有 colgroup 可写）。
  现与抽屉子表同一套：可见手柄 + 右侧让位 + ←/→/Home + 独立记忆命名空间
  （`infra.cloudLive.colWidths.v1`，键按分区隔离）。附源码契约测试（含负控：
  移除 `data-resizable` 必红）。
- **接入链路页「已下线」作用域文案精确化**：开关 tooltip 与行详情明确
  「默认不参与**本页**链路匹配与视图；扫描/来源匹配规则不受影响」——与
  `docs/audits/DECISION-OFFLINE-LIFECYCLE-20261130.md`（C2/C3 决策记录）同源。
- **表格一致性门禁扩面**：34 → 40 项。新增 platform-links 路由、抽屉「扫描状态」
  子表（表头/手柄/行内动作/预设色）、「配置定义」页；导出预检表在预览站无
  实时通道（诚实失败），改由生产实测取证（表头 12/600/#5f6368/36、手柄命中、
  行内动作 ≤30、预设色 0）。
- **lint 基线归零**：导出预检 `useMemo` 依赖、未用 `ariaSortOf`、未用
  `baseWidth` 入参 4 条历史告警清零（`eslint-baseline.json` 维持 0）。
- 前端契约测试 5 条新增：控制台 **2683 pass / 0 fail / 1 skip（2684）**。

### 新增（2.0.401 队列名脏例标注 · 2026-11-30）

- **治理线索产品化**：腾讯 TRABBIT broker 上真实存在名为
  `${rabbitmq.queue.xxx}` 的队列（目录侧已清零，这是云侧真相）。实时卡不再让它
  静默混在正常队列里：名称命中 `${...}`/`$VAR` 时加警示图标，Tooltip 说明
  「broker 上真实存在，请到来源端修正建队列配置」——标注而非隐藏。
- 前端门禁：既有 TDMQ/AMQP 渲染用例补 `placeholder` 断言（真名不误报），
  源码锚点锁 `looksLikeTemplate` 与无障碍名；控制台 2678/0。

### 修复（2.0.400 信封解包与组名回填 · 2026-11-30）

- **生产复核发现 2.0.399 仍空视图**：`detail()` 把 `cloud.query` 的信封整体放在
  `result` 下（`{provider,...,result:{code,consumerProgress}}`），阿里 tea 载荷比
  自测样本多一层——统一解包补「信封内层 tea 业务键」分支。
- **腾讯 TROCKET 组详情不回组名**：`DescribeConsumerGroup` 只回 ConsumerNum/Tps/
  ConsumeType 等字段，旧判据按组名键识别→整卡空视图；改为请求 `groupId` 参与判组
  并回填「消费组」一格，嵌套 `RetryPolicy{PolicyType,RetryInterval}` 一并摊平。

### 修复（2.0.399 云 MQ「详情空视图」 · 2026-11-30）

- **用户截图「元信息不直观/好多 bug」的根因**：`attachView` 只认腾讯的
  `Response` 包裹；阿里云 RocketMQ5/ALIKAFKA 的 tea SDK 把业务字段放在顶层
  `data`（ALIKAFKA GetConsumerProgress 甚至顶层 `consumerProgress`），于是
  这三类详情**视图永远为空**，界面只能摊平 `result.Response.Tps` 这种裸键。
- **修法**：统一载荷解包（`Response` / `result.Response` / `data` / 顶层 tea 载荷），
  并补齐映射——RocketMQ5 topic-detail（驼峰键）、consumer-detail（嵌套
  `consumeRetryPolicy`）、GetConsumerGroupLag（`totalLag` + `topicLagMap`）；
  ALIKAFKA 消费组（状态/总堆积/分区堆积/在线客户端）与 Topic 分区位点；
  CKAFKA topic-detail 按 `Result.TopicList[0]` 下钻。原始 `result` 保留给 MCP 排障。
- **前端**：实时卡新增「Topic 堆积 / 分区堆积 / 分区位点」三张子表（列按本批行
  实际字段裁剪），毫秒时间戳（`*Timestamp`）本地化，消费组状态枚举中文化；
  `consumer-members` 仅对 CKAFKA 调（ALIKAFKA/TROCKET 无此动作，无条件并取
  会额外弹 INVALID_ARGUMENTS 红条）。

### 新增（2.0.379 腾讯云 MQ 来源接入 · 2026-11-30）

- **用户核查腾讯云元数据**：AK/SK 已配置且运行时读族全通（TROCKET 2 实例 /
  CKAFKA 7 实例 / TRABBIT 0），但 starter **没有腾讯来源登记 Provider**，
  腾讯实例从未进入资源目录（`aliyun-*` 盘点只覆盖阿里云）。
- **新增 `InfrastructureProviderType.TENCENT`**（发现通道；键空间
  `source-v1/TENCENT/region/product/instance`，与 ALIYUN 同形态不重叠）。
- **配置**：`infrastructure.resource-catalog.tencent-sources`（与 aliyun-sources 同结构；
  空 instance-ids = 全部实例）；产品用目录名 ROCKETMQ/KAFKA/RABBITMQ，Provider 映射
  TROCKET/CKAFKA/TRABBIT。
- **Provider**：`InfrastructureTencentCloudInventoryProvider`（实例发现/翻页/属性白名单）；
  `InfrastructureTencentCloudReader`（topics/groups/queues/vhosts 全量分页 +
  topic-detail/consumer-detail 标量展平）。
- **扫描**：RocketMQ/Kafka/RabbitMQ 扫描器补 TENCENT 分支（TROCKET TOPIC+CG、
  CKAFKA TOPIC+CG、TRABBIT QUEUE）；面板补云来源分支（此前云 Kafka 资源点开即失败）。
- **策略/授权**：`addTencentLocations`、通配坐标（同 ALIYUN）、locator 通配/行匹配；
  登记校验（tencent region 为 ap-* 形态，不依赖 aliyun-regions）。
- 全量 **5173/0/0**（8 skipped）。

### 修复（2.0.378 云 Topic「配置」503 · 2026-11-29）

- **产线实测**：云 RocketMQ5 Topic 的 `topic-config` 返回 503 `SOURCE_PARTIAL`
  —— `topicConfigs` 一律要求 NACOS namesrv，云来源被迫走 4.x admin 通道失败。
- **修法**：ALIYUN 云来源改走 5.0 `getTopic`，标量字段展平为 KV（与面板同源，
  不编造队列数/权限位）；NACOS 路径不变。
- **附带修复**：消费组实时位点把**组名当 topic** 传给 `GetConsumerGroupLag` → 静默
  `totalLag=0`（组名≠topic 名时恒「无堆积」）。`CONSUMER_GROUP` 未显式带 topic 时不再伪造，
  由云侧按组聚合；`resolveTopic` 纯函数钉住语义。
- **门禁**：`MqResourceScannerTests` +1（云 Topic 配置读云详情、无资源如实 404）、
  `InfrastructureResourceCloudDetailServiceTest` +1（组名不伪造 topic）。

### 修复（2.0.377 云消费组「定义」400 UNSUPPORTED · 2026-11-29）

- **全量逐条核对发现**：云来源 RocketMQ 消费组的「定义」端点（`consumer-group-detail`）
  返回 400 UNSUPPORTED——scanner 只有 KAFKA 实现 `consumerGroupDetails`。
- **修法**：RocketMQ 扫描器实现该方法（仅 ALIYUN 云来源），转发
  `getConsumerGroup` 并把 data 标量展平为稳定 KV 文本（与面板同源同字段，不编造位点）；
  NACOS 来源仍如实声明不支持。
- **门禁**：ScannerGuardrailTests 只读面白名单补登记该方法（30/30）；全量 **5168/0/0**（8 skipped）。

### 修复（2.0.376 RocketMQ5 云枚举分页与详情面板 · 2026-11-29）

- **全量逐条核对发现**：RocketMQ5 云枚举只取第 1 页 100 条——实例 `rmq-cn-7xh4fg7fk0b`
  云上 122 topic/281 group，目录各 100（漏 22/181）；`rmq-cn-bcd3v11p404` group 漏 69。
  且云端 TOPIC 面板全部 503 `SOURCE_PARTIAL`：`findRocketMqTopic` 仍走 4.x `onsTopicList`。
- **修法**：新增 `collectRocketMq5Pages`（pageSize=100 逐页、名称去重、上限 50 页）；
  `findRocketMqTopic/ConsumerGroup` 对 `rmq-cn-*` 走 `getTopic/getConsumerGroup` 并把
  data 标量展平为面板属性。
- **门禁**：gateway 测试 +2（100+22 分页、重叠去重、null/嵌套标量过滤）；全量 **5168/0/0**（8 skipped）。

### 修复（2.0.375 云资源「能检索、点不开」· 2026-11-29）

- **全量逐条核对 ROCKETMQ5 时发现**：云 TOPIC/消费组已入目录且可检索，
  但 `GET /{resourceKey}` 与 `detail-panels` 全部 **503 SOURCE_DISABLED**——
  目录行匹配器 `matchesAllowed(row, allowed)` 仍按 `instanceId` 精确比较，
  ALIYUN 通配坐标（instanceId=null）匹配不到任何行。
- **修法**：该匹配器同样对 ALIYUN 通配放行；NACOS 空实例坐标仍严格拒绝。
- **门禁**：`InfrastructureResourceLocatorServiceImplTest#aliyunWildcardLocationOpensCloudCatalogRow`
  （云行可见 / 非通配不误配 / NACOS 空实例拒绝三条断言），全量 **5166/0/0**（8 skipped）。

### 修复（2.0.374 通配授权 SQL 参数类型事故 · 2026-11-29）

- **事故**：2.0.373 在 `TrustedLocationMatch` 内用 `<if test="location.providerType.name()...">`
  去掉通配坐标的 `instance_id` 条件，导致 PG 报
  `could not determine data type of parameter $10`——`/sources`、`/search`、`/catalog-stats`、
  `/options` 全部 500（目录查询不可用）。**已立即回滚该动态 SQL**。
- **修法**：通配坐标不再进 `TrustedLocationMatch`；新增专用
  `selectAuthorizedSourceKeysForWildcard`（不限定 instance_id/namespace/group/data_id，
  无「? is null」参数），`resolveAuthorizedSourceKeys` 按 exact / wildcard 分流合并。
- 原 2.0.373 目标不变：ALIYUN `instance-ids: []` 落成授权通配坐标，云 RocketMQ5
  INSTANCE/TOPIC/CONSUMER_GROUP 可入库/可检索。
- 全量 **5173/0/0**（8 skipped）。

### 修复（2.0.373 云来源「全部实例」授权通配 · 2026-11-29）

- **用户核查 ROCKETMQ5 生产数据发现**：`ALIYUN-DISCOVERY env=prod product=ROCKETMQ
  discoveredSources=6`（云 API 六实例），但目录检索 `rmq-cn-*` **0 条**、`[ROCKETMQ-SCAN]`
  一次都没有——云 RocketMQ5 的 INSTANCE/TOPIC/CONSUMER_GROUP 从未入库。
- **根因**：`aliyun-sources.instance-ids: []` 在**发现侧**表示「纳管该产品全部实例」，
  但策略 `addAliyunLocations` 循环空列表 = **0 条授权坐标** → 每个云来源
  `requireScheduledScan` 报 `SOURCE_DISABLED`（无异常日志、无注册行、无扫描）。
- **修法**：空列表落成 ALIYUN「实例通配」坐标（`instanceId=null`）；策略
  `sameLocation` 与 locator `matchesAllowed` 对 ALIYUN 通配跳过实例比较；
  `TrustedLocationMatch` SQL 对通配坐标不限定 `instance_id`。
- **门禁**：`InfrastructureResourcePolicyTest#aliyunWildcardRegistrationAllowsEveryDiscoveredInstance`
  （先红后绿）+ 全量 **5165/0/0**（8 skipped）。
- **发布后验收项**：`/sources` 出现 6 个 prod ROCKETMQ 云来源；`rmq-cn-*` 可检索；
  `[ROCKETMQ-SCAN] aliyun cloud deep scan ... enumerated=` 出现；面板/cloud-detail 可查位点。

### 修复（2.0.372 结构指纹不中断整库扫描 · 2026-11-29）

- **产线 2.0.371 实测**：`DEEP-SCAN RuntimeException ... Invalid structure metadata`
  （PG 表达式索引经 `pg_get_indexdef(..., pretty=true)` 返回带换行的表达式，
  `DatabaseTableStructureFingerprint.requireToken` 抛 `IllegalArgumentException`），
  整源扫描被兜底成 FAILED——一个怪索引拖死整个库的目录刷新。
- **修法**：PG 索引 SQL 改 `pretty=false`；六个列/索引指纹调用点统一加护栏
  （`fingerprintColumn`/`fingerprintIndexColumn`）：非法标识符只把该表记入
  incomplete（跳过指纹优化），**枚举与落库继续**，并留 WARN 带表/列名便于定位。
- **门禁**：`DatabaseDialectPanelTests` +1（控制字符 / 超长表达式降级、正常签名收录）。
- 全量后端 **5164/0/0**（8 skipped）。

### 修复（2.0.371 面板连接失败分档 · 2026-11-29）

- **产线 2.0.370 实测**：ORACLE/SQLSERVER 抽屉已不再是 `UNSUPPORTED_RESOURCE_TYPE`，
  但目标 1521/1433 不通时返回 503「Read-only credential verification failed」——
  连接建立期 `sqlState=08xxx` 被泛化成凭据失败，会把运维引向换口令。
- **修法**：四个 DB 面板的 `SQLException` 出口改用扫描同款 `connectionFailureCode()`
  分档：08* → `SOURCE_UNREACHABLE`；只有确证「TCP 已连上、读握手超时」与认证拒绝
  才留在凭据语义。门禁 `DatabaseDialectPanelTests` +1（10 条）。
- 全量后端 **5163/0/0**（8 skipped）。

### 修复（2.0.370 Oracle/SQL Server 空抽屉 + 来源扫描墙钟 · 2026-11-29）

- **产线验收发现 ①**：13 个产品的面板抽查里 11 个正常，ORACLE / SQLSERVER 的
  `INSTANCE` 资源返回 `panelKind=null / sections=0`——4 条 MSE 承载节点点开全空。
  根因两层：面板 provider 的 `SQL_PRODUCTS` 未含这两种产品（注册表 fail-closed），
  且 scanner 只有 MySQL/PG 两条面板分支；同时 `resourceTypes` 声明了 `SCHEMA`
  但 `listMetadata` 从不产出（声明≠产出）。
- **修法 ①**：provider 收编 ORACLE/SQLSERVER；scanner 补齐四类方言实时面
  （INSTANCE/DATABASE/SCHEMA/TABLE，`ALL_TABLES` 与 `sys.*` 权限中立口径），
  并新增 Oracle owner / SQL Server 架构的 SCHEMA 枚举。逐条查询 `panelRow` 容错：
  `v$*`/`sys.dm_*` 缺授权时条目降级为「— + 所需权限」，整面板不 500。
- **产线验收发现 ②**：qa 多个 MYSQL/POLARDB 来源反复 `SOURCE_TIMEOUT`，
  `durationMillis=0`；产线成功扫描实测 p99 已达 21.7s（ROCKETMQ）、17.7s（MYSQL），
  离默认 30s 墙太近，并发+大库直接翻墙并被退避放大。
  修法：`scan-timeout-seconds` 默认 30 → **180**（与单条 JDBC 读超时 120s 分层）；
  已执行超时的失败批记**真实耗时**（新 `failed(code, at, durationMillis)` 重载），
  「0ms」只留给从未执行的 `SOURCE_BUSY`，不再把真超时伪装成未执行。
- **门禁**：`DatabaseDialectPanelTests` 9 条（两方言四类面板 + v$ 降级 + SCHEMA 产出）、
  `WJ3PanelTests` 支持矩阵 +2 条（ORACLE/SQLSERVER 四类型、DB 全族必须支持 INSTANCE）。
- 全量后端 **5162/0/0**（8 skipped）。

### 修复（2.0.369 OSS 抽屉空面板 · 2026-11-29）

- **产线验收发现**：9 个产品面板抽查里 8 个正常，唯独 OSS `INSTANCE` 返回
  `panelKind=null / sections=0` —— 资源中心抽屉点开是空的（有行、无内容）。
  根因：面板注册表按产品路由，OSS 从未注册 provider。
- **修法**：新增 `InfrastructureObjectStorageDetailPanelProvider`（SPI 自动装配）：
  桶名 / 端点地址（取解析期落库的 `endpointUrl` 安全属性）/ 承载方式 /
  **对象级清册如实说明「需云 OpenAPI，当前未接入」**，不编造对象数或容量。
- **门禁**：`ObjectStoragePanelTests` 4 条——面板非空且回显桶名与端点；
  无端点时不发空行；非 INSTANCE 目标抛 Unsupported；只声明 OSS×INSTANCE。
- 全量后端 **5179/0/0**。

### 修复（2.0.368 大库扫描读超时与验证解耦 · 2026-11-29）

- **产线验收发现**：POLARDB 40,206 表的 `information_schema.statistics` 单查询实测 > 5s，
  而扫描连接沿用了验证口径 `operationTimeoutSeconds=5` → 每轮 `sqlState=08S01`
  断连，日志 `full enumeration failed, degrade to cached fingerprints`。
  表清单本身仍来自本轮真实 SQL（诚实降级），但列/索引指纹无法刷新。
- **修法**：新增 `resource-catalog.scan-operation-timeout-seconds`（默认 120，上限 600）；
  扫描连接用它做 JDBC 读超时，验证连接仍 5s（接口要快）。
- **过程中修掉一个更严重的回归**：`DriverManagerConnectionFactory` 两个超时都走
  `timeoutSeconds()`（≤30 校验），传入 120 直接抛
  `IllegalArgumentException: verification timeout must be between 1 and 30` →
  **宿主启动失败**（全量 20 条 Spring 上下文测试实测红）。现连接超时仍 ≤30s、
  读超时 ≤600s，并加 `beanConstructionAcceptsLongScanReadTimeout` 防回归。
- 门禁：`scanReadTimeoutExceedsVerificationTimeoutForBigCatalogs`（≥120、严格大于验证、
  上限 600、非法值退 120）+ 构造器可接受 120。
- 全量后端 **5175/0/0**。

### 修复（2.0.367 Oracle 服务名接错字段：serviceName vs database · 2026-11-29）

- **网络放通后第一个会炸的地方**：连接解析器把 Oracle 的 `service_name/sid` 写进
  `safeFields.serviceName`（`DatabaseConnectionParser:147`），而扫描器
  `openConnection` 只读 `fields.get("database")` → `jdbcUrl` 永远拿到 null →
  **回退默认 `ORCL`**。真实 PDB（如 `DMETLPDB`）根本不是 ORCL，放通网络也会连不上。
- **修法**：新增 `databaseOf(product, fields)`——Oracle 优先 `serviceName`、回退
  `database`；其余产品不变。两处 `jdbcUrl` 调用点统一走它。
- **门禁**：`oracleServiceNameBeatsDatabaseFieldDefault`（serviceName 优先、
  无则回退 database、SQL Server 仍取 database）。
- 全量后端 **5173/0/0**。

### 网络可达性实测（2026-11-29，用户问「本地是不是能打通」）

- 本机（DNS `10.65.2.99`）：`172.16.2.242:1521`、`172.16.100.185:1433` 全 FAIL（ICMP 也丢包）。
- 宿主：**同段对照** `172.16.100.14` ping 通（0.24ms）、`172.16.50.186:8080` TCP 通，
  还能解析内网域名 `nexus.innodealing.com → 172.16.13.115`；但
  `172.16.100.185` ICMP 100% 丢包、1433/445/3389/8080 全 FAIL，
  `172.16.2.242` 1521/22/80 全 FAIL。
- **结论**：不是端口未放通，是**目标主机级隔离**（同段对照可达）；代码侧已全链就绪
  （驱动 LOADED + `T4CConnection` 真跑 + 方言 SQL），需网络侧放通这两台主机或提供跳板。

### 修复（2.0.366 引了包却连不上：driverProperties 不认 Oracle/SQLServer 方言 · 2026-11-29）

- **用户问「直接引包为什么不能解决」——答案是引包只做了第一步**。2.0.364 把驱动引进来了、
  2.0.365 把刷新入口放行了，但生产实测 ORACLE 定向刷新仍 `READONLY_VERIFICATION_FAILED`，
  日志落在 `driverProperties ... IllegalArgumentException: Unsupported database JDBC endpoint`：
  该方法只认 `jdbc:postgresql:` 与 `jdbc:mysql:`，其余一律抛。
- **修法**：补两段方言超时口径——
  Oracle `oracle.net.CONNECT_TIMEOUT`（毫秒）+ `oracle.jdbc.ReadTimeout`（毫秒）；
  SQL Server `loginTimeout`（秒）+ `socketTimeout`（毫秒）。
- **门禁**：`dialectJdbcUrlsAllYieldDriverPropertiesWithTimeouts` 对四种 URL 逐一求证
  必须拿到带超时键的 Properties——漏一种即扫描期抛异常。
- **当前真实边界**（不是代码问题）：宿主实测四端点 TCP 全部 `connect timed out`
  （Oracle 127s、SQL Server 5s，驱动 `LOADED`）。**驱动层与协议层已就绪**，
  需安全组放通 1521/1433 才会产出表级元数据。
- 全量后端 **5172/0/0**。

### 修复（2.0.365 定向刷新策略漏 Oracle/SQLServer · 2026-11-29）

- **2.0.364 只补了扫描器**：`POST /resource-locator/refresh {product:ORACLE}` 仍回
  `UNSUPPORTED_RESOURCE_TYPE` —— 策略层还有一条并列的「库·模式·表」分支只列了
  MYSQL/PG，枚举加了、扫描器写了，**刷新入口仍拒**。
- **修法**：该分支补 ORACLE/SQLSERVER。
- **门禁（带负控）**：`policyAcceptsEveryTypeItsScannerDeclares` 用反射拿 locator
  `supportedResourceTypes`（扫描器真实能力）× 策略 3 参 `supports(provider,product,type)`
  （生产刷新实际走的那条）逐项求证。**首版门禁打的是 2 参 `supports`，负控不红 → 判定假绿**，
  改打 3 参后撤分支精确红 6 条（ORACLE/SQLSERVER × DATABASE/SCHEMA/TABLE），
  同时暴露出既有遗留：MYSQL 扫描器声明 SCHEMA 而策略不认（MySQL 无 schema 概念），
  已单独标注待清理、不入本轮回归。
- 全量后端 **5171/0/0**。

### 功能（2.0.364 Oracle/SQLServer 直接引驱动 + Redis key-value 查询 · 2026-11-29）

**1) Oracle / SQL Server：引包 + 方言扫描（用户裁决「这个就直接引包啊」）**
- `pom.xml` 新增 `ojdbc8:19.8.0.0` 与 `mssql-jdbc:9.4.1.jre8`（均 Java 8 兼容、Maven Central 可达，
  compile 随 starter 传递）。
- 产品枚举补 `ORACLE`/`SQLSERVER`（此前只以字符串存在 → 数据面扫描器无法装配），
  并同步：`isDatabase()`、locator category（DATABASE）、策略授权面、属性白名单、
  DB 扫描器 `PRODUCTS`/`RESOURCE_TYPES`。
- 方言实现：Oracle `jdbc:oracle:thin:@//host:port/service` + `ALL_TABLES`（权限中立，
  与 PG 用 pg_class 同一判例）+ `USERENV CURRENT_SCHEMA`；SQL Server
  `jdbc:sqlserver://host:port;databaseName=…;encrypt=false` + `sys.tables/sys.schemas` + `DB_NAME()`。
- **诚实边界**：网络前提未满足——宿主实测三环境 1521/1433 全部 TCP 不通
  （prod Oracle `120.24.23.219` ICMP 通但端口 8s 静默丢弃）。扫描会以
  `SOURCE_UNREACHABLE` 如实失败，**不会伪造资源**；一旦安全组放通即出表级元数据。

**2) Redis key-value 查询（用户裁决「REDIS 仅仅提供 key - value 查询即可」）**
- string 键：在 EXISTS/TYPE/TTL 之外读取一次 GET；值经 `RedisValueMasker`
  截断（2048 字符，界面标「已截断」）与凭据形态打码（JWT / Bearer / password|secret|
  token|accessKey 键值）。
- **边界未松**：仅测试域（dev/qa/uat）返回值内容；生产仍只回 EXISTS/TYPE/TTL 并在回执写明
  口径。非 string 类型不取值（如实说明），枚举与多字段读取、写命令仍全线禁止
  （`ScannerGuardrailTests` 钉住探针只允许单键 GET 且必须经 Masker）。
- 抽屉新增「Key 值」行（等宽、限高 220px 内滚，只用既有设计令牌）。

门禁：`RedisValueMaskerTest` 4 条、`ScannerGuardrailTests` 30 条、
`InfrastructureDatabaseResourceScannerTest` 88 条（新增 Oracle/SQLServer 方言扫描与 URL 形态）。
全量后端 **5170/0/0**，前端 **2678/0**。
### 修复（2.0.363 RabbitMQ 交换机抽屉 SOURCE_DISABLED：云托管如实面板 · 2026-11-29）

- **2.0.362 让 56 个交换机入库，但点开抽屉报 `SOURCE_DISABLED`**：`exchangePanels` 只认
  「NACOS 源 + 15672 管理面」，云托管主机（阿里云 AMQP）没有 15672，直接拒。
- **修法**：`exchangePanels` 先判 `cloudManagedHost` → 走 `cloudExchangePanels` 如实面板
  （交换机 / 承载方式 / 承载实例 / 接入主机 / 绑定关系出口说明），全程不触 15672。
- **门禁**：`R166PanelTests` 新增 `cloudManagedExchangePanelExplainsInsteadOfFailingClosed`
  （kind=RABBITMQ_EXCHANGE、含承载实例、管理面路径必须为 null）。
- 全量后端 4976/0/0（8 skipped）。

### 修复（2.0.362 RabbitMQ Exchange 补丁：生产真正走的是 NACOS 云托管分支 · 2026-11-29）

- **2.0.361 只改了一半**：它改的是 `aliyunDeepScan`（ALIYUN 盘点源分支），但生产
  RabbitMQ 的 289/400 队列实际来自 **NACOS 源**（`nacosDeepScan` 里识别云托管 host →
  `cloudInventory` 云 API）。该分支第 339 行仍写着「交换机如实缺席」——所以交换机仍为 0。
- **取证**：日志 `[RABBITMQ-SCAN] ... requested=[INSTANCE, QUEUE, EXCHANGE]` 之后，
  `[RABBITMQ-DEEP-SCAN] cloud-managed via cloud-api queues=289` 有、`exchanges=` 无。
- **修法**：在 NACOS 云托管分支内，QUEUE/EXCHANGE 共用同一套 cloudInstanceId/region/
  carrier 计算；`listExchanges` 结果非空即写入 EXCHANGE 行（带 carrier 三键），
  腾讯默认空如实缺席。渠道：阿里云 `ListExchanges`（cloud-api 实测 56 个交换机）。
- **门禁**：`MqResourceScannerTests` 新增 `nacosDeepScanAliyunAmqpEnumeratesExchangesThroughCloudInventory`
  （EXCHANGE-only 不触发 listQueues、carrier 三键齐全）。
- 全量后端 4975/0/0（8 skipped）。

### 修复（2.0.361 RabbitMQ 交换机元信息补齐：阿里云 ListExchanges · 2026-11-29）

- **缺口**：`catalog-stats` 里 **EXCHANGE 恒 0**，而扫描器声明支持 `RABBITMQ×EXCHANGE`。
  代码注释称「云 OpenAPI 无交换机读接口」——**这是错的**：`aliyun-java-sdk-amqp-open`
  自带 `ListExchangesRequest`（参数 InstanceId / VirtualHost / MaxResults / NextToken），
  响应 `ExchangeVO.name` 即交换机名。
- **修法**：
  - `AliyunAmqpSdkClient.listExchanges(...)`（NextToken 分页，与 ListQueues 同款）；
  - `InfrastructureCloudMetadataService` 增加 AMQP `exchanges` operation；
  - `RabbitMqCloudQueueInventory` 增加默认 `listExchanges`（腾讯无该接口→默认空，如实缺席不臆造）；
  - `AliyunAmqpQueueInventory` 队列/交换机共用同一套有界翻页与凭据域回退；
  - 扫描器 `aliyunDeepScan` 同时处理 QUEUE/EXCHANGE，交换机行带 carrier 承载坐标；
  - `SafeResourceAttributeValidator` 给 `RABBITMQ×EXCHANGE` 放行 carrier 三键（此前无字段→属性校验直接 INVALID_REQUEST）。
- **门禁**：`MqResourceScannerTests` 新增「阿里云交换机名单入库 + carrier 三键」；交换机缺席仍按成功（不臆造）。
- 全量后端 4974/0/0（8 skipped）。

### 修复（2.0.360 SQL 连接失败分档：读超时 ≠ 不可达 · 2026-11-29）

- **现象**：`mysql_inter_conn(qa)`、`mysql_intl_conn(qa)` 显示「不可达」，但宿主
  `/dev/tcp` 实测 3306 端口连通，资源也各有 1 项。
- **取证**（宿主侧 JDBC 复现，5s connect / 8s socket）：
  - qa：`java.net.SocketTimeoutException: **Read timed out**` —— TCP 已连接、
    等 MySQL 握手包超时（8.2s）
  - uat：`java.net.SocketTimeoutException: **connect timed out**` —— 连接阶段即失败（5.1s）
  两种事实都带 SQLState `08S01`，旧 `connectionFailureCode` 一律译
  `SOURCE_UNREACHABLE`，把 qa 也标成「网络不可达」。
- **修法**：`08*` 内再分档——只有**连接阶段**失败（`ConnectException` /
  `NoRouteToHostException` / `UnknownHostException` / message 含 “connect” 的
  `SocketTimeoutException`）译 `SOURCE_UNREACHABLE`；TCP 已连上后的读超时等
  译 `READONLY_VERIFICATION_FAILED`（验证器映射 PERMISSION_LIMITED，
  归「可达但连不上」清单）。
- **门禁**：`DatabaseConnectionFailureCodeTest` 5 条——读超时→非不可达、
  连接超时/拒绝/未知主机→不可达、深层原因链仍能识别、非 08* 维持凭据失败。
- 全量后端 4972/0/0（8 skipped）。

### 修复（2.0.359 RocketMQ「不可达」误判：TDMQ 不支持集群信息接口 · 2026-11-29）

- **现象**：生产 32 条「不可达」里 15 条是腾讯云 TDMQ RocketMQ；但在宿主上
  `bash /dev/tcp` 实测这些 namesrv 端口**全部连得通**，且它们各自都扫描出过资源。
- **取证**（宿主侧复现验证器的同一调用）：`examineBrokerClusterInfo()`（请求码 106）
  返回 `MQBrokerException(CODE: 3, DESC: request type 106 not supported)`；
  `fetchAllTopicList()`（206）同样 `CODE: 3`；但 `examineTopicRouteInfo()`
  （105）正常——系统 topic `RMQ_SYS_TRANS_HALF_TOPIC` 19ms 返回 1 个队列。
  即 **TDMQ 5.x 只支持按 topic 查路由，不支持集群信息/全量 topic**。
- **根因**：`InfrastructureRocketMqAdminReadOnlyProbe` 把「服务端已应答但请求码不支持」
  和「连接超时/拒绝」一起归入 `ProbeOutcome.UNREACHABLE` —— 前者是可达，
  后者才不可达。同一事实两种含义被压成一个词，于是 15 条被误标「网络不可达」。
- **修法**：集群信息调用异常时**回落按 topic 路由**（`RMQ_SYS_TRANS_HALF_TOPIC`）。
  服务端给出权威应答（拿到路由，或明确回 `TOPIC_NOT_EXIST`）即判 `REACHABLE`；
  只有真正无应答（超时/拒绝/未知主机）才交回原异常分类。判据抽成纯函数
  `RocketMqTopicRouteFallback.decide`。
- **门禁**：`RocketMqTopicRouteFallbackTest` 3 条（权威应答→可达；`TOPIC_NOT_EXIST`
  →可达；**静默→null 交回原分类**，防止把真不可达误判为可达）。
- 全量后端 4966/0/0（8 skipped）。

### 修复（2.0.358 OSS 扫描结果入不了库：locator category 三处口径补齐 · 2026-11-29）

- **现象**：OSS 扫描器跑通了（`[OSS-SCAN] completed resources=1`），但下一行立刻
  `status=FAILED errorCode=INVALID_REQUEST`；`/sources` 恒 308 条、OSS 恒 0 行。
  逐点埋点全不命中，最后靠 coordinator 的完整堆栈才落到
  `InfrastructureResourceCatalogServiceImpl.copyLocatorSnapshot:673`。
- **根因**：「连接域 category」在本仓写了三份，改一处漏两处：
  写入端 `DefaultInfrastructureConnectionResolver.category()` 与 locator 侧
  `locatorCategoryOf()` 都返回 `OBJECT_STORAGE`，而校验端
  ① `expectedLocatorCategory()` 没有 OSS 分支（落 `default` 直接抛），
  ② `LOCATOR_CATEGORIES` 白名单也没收录该值。任一处漏掉，扫描结果都进不了库，
  且对外只体现为「The infrastructure request is invalid」，看不出漏在哪一步。
- **修法**：两处补齐 OSS → `OBJECT_STORAGE`。
- **门禁**：`LocatorCategoryWhitelistCoverageTest` 不信某处写对，直接枚举全部
  `InfrastructureProductType` 值问两侧结果：resolver 能推出的 category，
  catalog 必须返回同一个值且必须在白名单内；负控实测撤掉 OSS 分支后 2 条精确红
  （`[OSS: resolver=OBJECT_STORAGE catalog=null]`）。
- **同时清理**：本轮定位用的临时诊断（`[OSS-RECONCILE-FAIL]`、`[RECONCILE-REJECT]`
  ×3、`[TO-ENTITIES-REJECT]` ×2、`[OSS-FAIL]`）与 2026-09-01 遗留的
  `[TO-ENTITIES-DIAG]` 一并移除；保留 `[OSS-SCAN]`（产品级进度）与
  `[SCAN-PENDING]`（每轮待扫汇总）作为常驻可观测性。
- 全量后端 4963/0/0（8 skipped）。

### 修复（2.0.313 KAFKA 云来源真正写入 carrier · 2026-11-28）

- **上一轮只做了一半**：2.0.309 给 `KAFKA × TOPIC/CONSUMER_GROUP` 开了 carrier 白名单，
  但 **Kafka 扫描器从未写入**这三个键（`namedResource` 只透传云返回的 attributes）。
  白名单放开了却没人写——典型的「开了口子没接线」。
- **修法**：`InfrastructureKafkaResourceScanner` 新增 `carrierOf(source)`（ALIYUN 来源的
  instanceId 即云实例 id，非云来源返回空不写假坐标）；`appendNamed` 增加 source 参数，
  `namedResource` 合并 carrier；**verify 路径同改**（否则单资源校验拿到的行缺坐标）。
- 测试：Kafka ALIYUN 扫描用例追加断言（`carrierProvider=aliyun`、
  `carrierInstanceId=alikafka-case`）。MQ 扫描器 146/0。
- 至此三类 MQ 资源（QUEUE / TOPIC / CONSUMER_GROUP）在 RABBITMQ、ROCKETMQ、KAFKA 三个产品上
  的 carrier 写入路径都接通并有测试钉住。
### 修复（2.0.312 凭据域未配置时点名「缺哪一档」· 2026-11-28）

- **问题**：云盘点来源在 prod 环境下必然失败（线上 `cloud/availability` 实测
  `aliyun.prodConfigured=false`），但 `Domain.createCredential` 只回 `SOURCE_DISABLED`
  固定文案——调用方分不清「域没启用」「AK/SK 没填」「key 无效」，只能逐项翻配置。
- **修法**：`Domain` 记档位名（test/prod），异常文案带上档位与配置键
  （`infrastructure.credential-domains.<domain>.*`）+ 需要哪几个字段非空；
  客户端构建失败单独说明「AK/SK 无法构建客户端」，并只给异常类型不回显密钥。
- 测试：`unconfiguredCredentialDomainErrorNamesTheDomainAndKeys`（prod 未配点名 prod 与配置键；
  test 缺 secret 时点出 `access-key-secret`；断言不回显 id 明文）。绑定测试 78/0。
- **与 2.0.298 的差异说明**：AMQP 队列路径在域未配置时会**有界回退**到已配置域；
  云盘点来源走 `AliyunCredentialDomain.forEnvironment` 无回退——因为盘点会枚举**全部**实例，
  跨域取数的爆炸半径远大于读一个队列。本轮只改善文案，不改跨域行为。
### 修复（2.0.311 carrier 属性此前被前端白名单静默过滤 · 2026-11-28）

- **写了却看不见**：2.0.300/2.0.309 让扫描器写入 `carrierProvider/carrierInstanceId/carrierRegionId`，
  接口也确认返回（`locations[].safeAttributes` 三个键都在）。但前端
  `resourceLocatorView.detailMetadataRows` 有一道 `SAFE_ATTRIBUTE_KEYS` 白名单，
  不在名单里的键**静默 `return`**——用户界面上完全看不到「承载实例」。
- **这轮靠复核读取方才发现**：上轮只验证了「写入成功」，没验证「有没有人读」。写接口有值、
  页面没值，这类缺陷单测与接口断言都抓不到。
- **修法**：三键加入前端白名单；`METADATA_LABELS` 给中文名（云厂商/承载实例/承载地域）；
  `carrierInstanceId` 归 `identifier` 档（等宽，便于与云控制台逐字符对账）。
- 测试：`renders cloud carrier attributes…`（三行都渲染 + `metadataValueKind` 分档）；
  resourceLocatorView 107/0，console 2668/0。
- **自查提示**：读 `safeAttributes` 时字段名是 `safeAttributes` 不是 `attributes`——
  本轮开头我读错键，一度误判为「数据被覆盖清空」。
### 功能（2.0.310 云盘点来源支持「纳管全部实例」· 2026-11-28）

- **能力缺口**：`AliyunCatalogSourceRegistration.instanceIds` 此前**强制非空**（校验器直接
  `registrationInvalid()`），意味着云盘点来源只能精确列实例；**新开实例永远不会被发现**，
  必须人工改配置才能纳入——这与「持续观察、自动跟进」的诉求正相反。
- **修法**：留空 = 纳管该产品全部实例（云 API 枚举到什么就是什么）；非空仍按白名单精确纳管，
  既有语义与去重校验都保留（空集合跳过逐 id 的 stableIdentity 校验）。
- 生产护栏不变：仍受 `production-enabled` / `production-products` 与
  `production-observation-products` 双重开关约束——留空不等于无门槛纳管生产。
- 测试：新增 `emptyInstanceIdsManagesAllInstancesFoundByCloudApi`（3 个实例全部纳管）。
  provider 90/0。
### 功能（2.0.309 TOPIC/消费组也带承载坐标 · 2026-11-28）

- **同一缺口在 MQ 的另一半**：2.0.300 只给 RABBITMQ/QUEUE 加了 `carrier*`，TOPIC 与
  CONSUMER_GROUP 仍只有登记侧坐标（`mse-*`）。实测目录里 `BenchmarkTest` 有 3 个位置，全是配置派生
  重复，答不出「落在哪个云实例」。
- **修法**：`SafeResourceAttributeValidator` 为 ROCKETMQ/KAFKA × TOPIC/CONSUMER_GROUP 四个组合
  开放 `carrierProvider/carrierInstanceId/carrierRegionId`；RocketMQ 扫描器云分支
  （ALIYUN 来源，instanceId 本就是云实例 id）在 topic/消费组行上写入这三个键——与队列同一套语义。
  `cloudNamed` 增加 carrier 参数并合并属性，verify 路径同改（否则单资源校验拿到的行缺坐标）。
- 测试：ALIYUN 云扫描用例追加断言（topic 与消费组都带 `carrierInstanceId=rocket-case`、
  `cn-test` 地域、`aliyun` 厂商）。扫描器 146/0。
- 注：`register(...)` 是变参 `Field...`，不能把 `Field[]` 与单个 `field(...)` 混传（编译报
  「无法应用」）——早期尝试抽成 `carrierFields()` 返回数组后必须整体替换或展开为三个参数。
### 修复（2.0.308 SOURCE_DISABLED 首个抛点才在策略层 · 2026-11-28）

- **连续三次改错位置**（2.0.305 异常类 / 2.0.306 handler / 2.0.307 下游策略门）——线上文案一字未变。
  真正首个抛点是 `InfrastructureResourcePolicy.requireRefreshScope`：按
  provider/product/alias/environment **过滤后为空**即抛 `SOURCE_DISABLED`，它在
  `allowedCatalogScope` 之后、任何 service 层判断之前执行。
- **定位方法（这次有效）**：`awk` 扫该方法的全部 `throw error(...)`，按行号对照调用链；
  再用「jar 内是否含新文案 + 线上响应体是否变化」双证确认生效层级，而不是只跑单测。
- **修法**：该分支带 detail（provider/product/alias/environment + 「请登记或确认角色可见」）。
- **教训**：`SOURCE_DISABLED` 全仓有 20+ 抛点，同一错误码必须先定位**实际执行到的那一处**；
  前三次都在「看起来相关」的位置改，属于没验证执行路径就动手。
### 修复（2.0.307 刷新策略门也带上「拒绝在哪一项」· 2026-11-28）

- **2.0.306 仍没生效（第二次当场发现）**：`POST /refresh` 的 `SOURCE_DISABLED` 实际来自
  **策略门** `requireRefreshAllowed`（allowed scope 为空），它在 `discoverSources` 之前抛出——
  我前两次改的是后面两处分支，永远走不到。这是同一类错误的二次案例：只改「看起来该改的地方」，
  没先确认异常从哪一行抛。
- **定位方法**：按 `grep -n "sourceDisabled()"` 逐处比对，看哪处于 `refreshInternal` 入口路径上。
- **修法**：该分支改用带 detail 的异常，写明是「策略门拒绝」并附 provider/product/alias/environment
  与下一步（确认已登记 + 角色有刷新权限）。
- 现在 `SOURCE_DISABLED` 在三种语境下文案不同：策略门拒绝 / 未找到可刷新来源 / 来源本身禁用。
### 修复（2.0.306 异常上下文真正到达前端 · 2026-11-28）

- **2.0.305 没生效（当场发现）**：给异常加了 detail，但 `InfrastructureExceptionHandler` 固定用
  `code.getSafeMessage()` 组装响应体，**把异常 message 整段丢掉**——线上实测错误文案一字未变。
  只改一半等于没改，这类「改在 A 层、被 B 层覆盖」的缺陷只有端到端验证才能抓到。
- **修法**：handler 改用 `ex.getMessage()`（为空时回落 safeMessage）。异常 message 由本方代码构造、
  不含外部输入，回显安全；`errorCode` 与 HTTP 状态仍由错误码决定。
- 测试：2 例（detail 到达 `data.message` 与外层 `Result.message` 且码/状态不变；无 detail 时保持原样、
  不凭空追加分隔符）。
### 修复（2.0.305 SOURCE_DISABLED 带上「是哪一项没登记」· 2026-11-28）

- **问题**：线上 `POST /resource-locator/refresh` 对未登记来源只回 `SOURCE_DISABLED`
  与固定文案，用户无法区分「该 provider/product/alias 从未登记」与「来源存在但被禁用」——
  两者处置完全不同（登记 vs 启用）。这正是用户反复说的「链路可观测性差」。
- **修法**：`InfrastructureCatalogException` 增加带 detail 的构造（message 追加可读原因，
  **errorCode 不变**，前端判据仍按码走）；refresh 的 `sources.isEmpty()` 分支改为输出
  `provider/product/alias/environment` 与下一步提示。
- 测试：3 例（detail 追加且码不变 / 空白 detail 保持旧文案 / null 码回落 INTERNAL_ERROR）。
  空白与 null 分支保证既有日志检索不被破坏。
### 功能（2.0.304 云队列面板显示承载实例 + carrier 回填路径实证 · 2026-11-28）

- **面板**：云托管队列面板新增「承载实例」行（此前只有接入主机域名，用户看不出队列落在哪个实例）。
  实例 id 判定与扫描器一致：阿里云取首段（`amqp-cn-zvp2ct6pk004`），腾讯 TDMQ 只取
  `amqp-<8字符>`（首段的 `-sh-j23x50ee-…` 是后缀不是实例 id，测试钉死两种形态）。
- **纠正上轮边界**：`refresh-single` 线上实测即可回填 carrier（单资源刷新走 NACOS locator + 单资源扫描），
  **不需要** `aliyun-sources` 登记、也不经过 `/refresh` 生产门禁。对目录全部 100 条 QUEUE 逐一刷新，
  **100/100 成功**，复查 `carrierInstanceId` 覆盖率 **100/100**（`aliyun / amqp-cn-zvp2ct6pk004 / cn-shanghai`）。
- 测试：面板「承载实例」断言 + `carrierInstanceFromHost` 三种形态（阿里云 / TDMQ / null）；
  R166 面板 32/0。
### 修复（2.0.303 云盘点来源的 RABBITMQ 队列终于能入库 · 2026-11-28）

- **真缺口**：`InfrastructureRabbitMqResourceScanner` 的 ALIYUN 分支至今直接返回
  `SOURCE_DISABLED`（注释写着「typed gateway 没有 RabbitMQ 队列方法」），尽管 2.0.298 已实现
  `RabbitMqCloudQueueInventory`。后果：**登记阿里云盘点来源后，队列永远入不了库**——
  只有 Nacos 派生来源这条路能出队列，这正是「所有 topic/consumer 正确入库」缺的一块。
- **修法**：ALIYUN 分支新增 `aliyunDeepScan`——云盘点来源的 `instanceId` 本就是云实例 id
  （无需按 host 解析），直接喂给云名单实现，并写同一套 `carrier*` 承载坐标。
  - 只要求 EXCHANGE → 成功且如实缺席（云 OpenAPI 无交换机读接口，不臆造）；
  - 实例 id 不是已知云 MQ 形态（如 `mse-*` 误配为 ALIYUN）→ `SOURCE_PARTIAL`，不静默成功；
  - 名单为空 / 云调用异常 → `SOURCE_PARTIAL`。
- 测试：`aliyunInventorySourceEnumeratesQueuesThroughCloudInventory`（云 id → 2 条 QUEUE +
  carrier 三键 + SUCCESS，且不触管理 HTTP）、`...ReportsExchangeAbsenceAsSuccess`、
  `...WithNonCloudInstanceFailsPartial`；旧用例 `aliyunEmitsInstanceAndFails...` 语义同步
  （QUEUE 由 `SOURCE_DISABLED` 改为 `SOURCE_PARTIAL`，EXCHANGE 改为 SUCCESS）。

### 功能（MCP refresh-policy：REST 与 MCP 同一刷新策略判据 · 2026-11-28）

- 2.0.301 把刷新策略放上 REST `/sources.refreshPolicy`，但 MCP 的 `sources` 动作仍只有
  `{items,count}`——AI 调用方问「为什么 QUEUE/连接 没更新」时无答案。用户要求「MCP 同步支持」。
- 抽 `InfrastructureRefreshPolicyView`（`@Component("infraRefreshPolicyView")`）承载判据，
  REST 与 MCP **共用同一组件**（避免两处各写一份口径以后漂移）；controller 只负责取用。
- MCP 新增只读动作 `infra_resources(action=refresh-policy)`：权限同 search（`resource-locator:view`），
  未装配策略视图时回 `known=false`（不臆测）；已加入 registry 描述与动作白名单。
- 测试：MCP 3 例（关闭态字段 + hint、无 view 权限拒绝、软注入缺席 known=false）+ REST 2 例；
  MCP/Web 合计 567/0。动作白名单契约测试同步（新增动作必须登记才能被 agent 调用）。

### 功能（刷新策略可观测：/sources 回答「数据为何不自动更新」· 2026-11-28）

- **问题**：用户问「QUEUE / 连接为什么不自动更新」，此前只能翻日志。线上实测根因是宿主
  `stale-refresh-enabled` 默认 **false**（定时重扫关闭）+ 生产深扫按白名单——都是配置，不是缺陷，
  但**没有任何界面能说明这一点**。
- **修法**：`GET /resource-locator/sources` 除 `sources` 外新增 `refreshPolicy`
  （`known` / `staleRefreshEnabled` / `staleRefreshOlderThanSeconds` / `staleRefreshFixedDelayMillis` /
  `productionObservationEnabled` / `productionObservationProducts` / `catalogEnabled` / `hint`）。
  纯只读快照，无密钥、无副作用；properties 缺席（单源部署/4 参构造）时 `known=false`，不臆测。
  关闭自动重扫时附 `hint`：「来源只在被手动刷新时更新；新增承载坐标/队列需一次带 QUEUE 的刷新
  或开启 stale-refresh 才会回填」。
- **监控页**：`PipelinePage` 复用同一次请求（`getLocatorSourcesWithPolicy`，不重复拉取），
  在口径区显示警告行「自动重扫已关闭：本页数据只反映最近一次扫描」。
- 测试：Web 控制器 2 例（开启态字段齐全 + 关闭态 hint 必现 + properties 缺席时 known=false）；
  console 全量回归。

### 功能（2.0.300 队列承载坐标入库 + 云托管队列如实面板 · 2026-11-28）

- **承载坐标随队列入库**：云托管 MQ 的队列由云 OpenAPI 枚举，目录行 provider/instance 只能是
  登记侧（Nacos `mse-*`）。新增 `carrierProvider` / `carrierInstanceId` / `carrierRegionId`
  三个安全属性（RABBITMQ/QUEUE 白名单），扫描器云分支写入——位置可回答「真正承载它的是哪个云实例」。
  地域取自**主机段**（`…mq-amqp.cn-shanghai-…` → `cn-shanghai`），不用登记的 `cn-test`
  （实测：登记地域与云实例地域不同，写错比不写更糟）；主机无 `cn-` 段（腾讯 TDMQ 只有 `sh`）时不写。
  不改 resourceKey——`instanceId` 参与 sourceKey，改它会让 48k 既有资源全部换键。
- **云托管队列面板由「报错」改为「如实说明」**：此前点开云队列恒抛 `SOURCE_DISABLED`（有行、无解释、
  无下一步）。现在返回 KV 面板：队列 / 承载方式（云托管，无标准 15672）/ 接入主机 / 实时指标去向
  （cloud-api 与 MCP detail-panels），并附口径说明。自建 RabbitMQ 行为不变。
- 测试：承载坐标三键断言（`aliyun` / `amqp-cn-zvp2ct6pk004` / `cn-shanghai`）；
  地域解析正负样本（阿里云两种主机命中、TDMQ `sh` 与普通主机为 null）；云托管识别正负样本；
  云队列面板不触 15672（`queuePathName` 保持 null）。后端全量 4797/0（+2）。

### 验证（2.0.299 线上复核：AMQP 队列真正入库 QUEUE 0→100 · 2026-11-28）

- 刷新 prod RABBITMQ 源（含 QUEUE）→ 源 `SUCCESS`/`resourceCount=101`，目录 **`QUEUE` 0 → 100**，
  真实业务队列（`area_news_content_queue`/`blockuser`/`bond.abnormal.broker.deal` …），与云 API 直读一致。
  即「prod 环境 → 未配置 prod 域 → 有界回退 test 域 → 取队列 → 入库」在真实实例上跑通（此前仅单测）。
- 「资源 → 面板拿实时位点 + MCP 同构」线上实证：RocketMQ 消费组面板 `queues` 17 行位点
  （消费位点/最大位点/堆积/最后消费时间）、`connections` 16 个在线实例；MCP
  `infra_resources(action=detail-panels)` 返回同一份 section 结构（临时 key 验后已撤销）。
- 仍存边界：队列/主题的 `location` 仍记 `mse-*` 登记实例，承载云实例坐标未回写（需资源级坐标覆盖，
  属架构改动）；`aliyun-sources` 盘点来源仍为空；腾讯 TDMQ 账号权限现状导致 4 源 PARTIAL。

### 修复（2.0.299 监控页连通枚举对齐数据面 + AMQP 凭据域有界回退 · 2026-11-28）

- **可观测性真缺陷（前端）**：`pipelineView.classify()` 只认 `AVAILABLE`/`UNREACHABLE`，
  但后端 `InfrastructureFacetValueRebuilder` 实际取值是 `REACHABLE / AUTH_FAILED /
  PERMISSION_LIMITED / NOT_VERIFIED`。生产 329 条连接里 **169 条可达被误显示「未验证」**，
  用户点名的「可达但连不上」清单**恒为 0**（无法进入 `connect=ok` 分支）。
  修法：补齐枚举；`AUTH_FAILED`（服务端已应答、凭据被拒）与 `PERMISSION_LIMITED`（网络可达、
  只读受限）判为「可达但连不上」（新增 `denied` 归因），`UNREACHABLE`（TARGET_UNREACHABLE/
  JOB_TIMEOUT）才是「不可达」。修复后生产两张清单：**可达但连不上 3 条 / 不可达 32 条**。
- **所有 topic/consumer/queue 正确入库的拦路石（后端）**：生产 prod RABBITMQ 源实例
  `amqp-cn-zvp2ct6pk004` **只配在 test 凭据域**，源环境 prod → 选 prod 域 →
  `CLOUD_API_NOT_CONFIGURED` → 队列恒空 → 源 `PARTIAL`。修法：`AliyunAmqpQueueInventory`
  仅在「选中域未配置且另一域已配置」时**有界回退**，双域都配置时绝不跨域（那是两套凭据），
  并记日志留痕实际使用的域——守住「域未配置不再静默吞成空」的可观测性底线。
  实测同一实例 test 域可列真实队列（`area_news_content_queue` 等）。
- 测试：`pipelineView` 新增连通枚举正负控（REACHABLE=可达、AUTH_FAILED/PERMISSION_LIMITED→
  可达但连不上、UNREACHABLE→不可达）4 断言；`AliyunAmqpQueueInventoryDomainFallbackTest`
  4 例（prod→test 回退、双域配置不回退、已配置空名单不回退、双域皆空不二次查询）。
  控制台全量 2667/0。

### 功能（2.0.298 阿里云 AMQP 队列经云 OpenAPI 入库 + 多厂商云名单路由 · 2026-11-28）

- **第三个真缺口（同族）**：阿里云 AMQP 主机是
  `amqp-cn-xxxx.mq-amqp.<region>-….aliyuncs.com`（云托管，**没有 15672**），通用分支
  `GET /api/queues` 恒空 → 生产 `QUEUE=0` 的另一侧。阿里云 `amqp-open ListQueues` 其实可用。
- **生产实测可行性**（只读，临时 key 已撤销）：`virtual-hosts` 回 `[{name:"/"}]`；
  `queues`（vhost=`/`）**真实返回业务队列** `area_news_content_queue` / `blockuser` /
  `bond.abnormal.broker.deal` 等（`ownerId=amqp-cn-zvp2ct6pk004`）。
- **修法**：新增 `AliyunAmqpQueueInventory`（复用 `cloud-api` 的 `aliyun/AMQP/queues`，
  vhost 缺省 `/`，只认 `queues[].name` 且要求 queue 形状键，避免把 vhost 的 name 当队列）；
  `RabbitMqCloudQueueInventory` 增加 `supports(host)`（**默认 false，fail-closed**），
  扫描器改为按 host 在多实现里路由，不再硬编码厂商，也不再把未适配主机误送云 API。
- 测试：`AliyunAmqpQueueInventoryTest` 5 例（主机识别正负、**生产实采响应结构**解析、
  空载荷、未配置必须空）；扫描器新增阿里云 AMQP 端到端用例（队列 → QUEUE 行 + SUCCESS，
  且不触 management HTTP）；TDMQ 用例入参改类型化 `getArgument(0, String.class)`。
- 顺带修正：旧 TDMQ「无云名单」用例的期望从 PARTIAL 改为 SUCCESS（实例行在、不臆造队列），
  与新语义一致。

### 修复（2.0.297 TDMQ 云实例 id 取自主机段 + 生产取证 · 2026-11-28）

- **第二个真缺陷**：2.0.296 把 `source.getInstanceId()`（连接**登记**的 Nacos 实例 `mse-*`）
  当云实例 id 传给云 API，生产实测 `InvalidParameter: instance does not exist`。
  新增 `tdmqInstanceId(host)`：只认连接串主机首段（`amqp-5xbxzjrj-sh-…` → `amqp-5xbxzjrj`）；
  解析不出则如实 PARTIAL，不盲调。
- 测试：`tdmqInstanceIdComesFromHostHeadNotRegistryInstance` 正负样本 6 条；
  TDMQ 入库用例把入参三项**钉死**（env / 云实例 id / vhost），防静默漂移。
- **诚实边界（生产取证，只读）**：`TRABBIT instances` 在 ap-shanghai / ap-guangzhou /
  ap-beijing / ap-nanjing 四地域均 `TotalCount=0`（成都 UnsupportedRegion）；
  宿主连接串里的 `amqp-5xbxzjrj` 在本账号下 `instance does not exist` ——
  **该腾讯账号看不到这条 TDMQ 实例**，故生产 QUEUE 仍为 0，属账号/权限现状而非代码缺陷。
- 行为对照证据：同一源刷新前 `SOURCE_DISABLED`（旧代码 TDMQ 恒让位）、刷新后
  `SOURCE_PARTIAL`（云调用已发出）——证明新路径已生效。

### 修复（2.0.296 腾讯 TDMQ RabbitMQ 队列入库 + 云盘点缺口澄清 · 2026-11-28）

- **实报缺口**：生产来源 308 条全部是 Nacos 配置文本派生（`aliyun-prod` 108 / `tencent-qa` 101 /
  `tencent-uat` 99），**没有一条来自云 OpenAPI 盘点**；目录里 `QUEUE=0`。
- **根因（代码注释即证据）**：`InfrastructureRabbitMqResourceScanner` 对
  `*.amqp.tencenttdmq.com` 主机整段返回 `SOURCE_DISABLED`——理由是「TDMQ 无标准 RabbitMQ
  management API」，而云侧其实已有 `DescribeRabbitMQServerlessQueues`。
- **修法**：新增只读 SPI `RabbitMqCloudQueueInventory` 与实现 `TencentTrabbitQueueInventory`
  （走既有 `cloud-api` 同链，产品 `TRABBIT`/操作 `queues`，凭据按环境域，**只回队列名**——
  消息数/消费者等易漂移属性交给实时卡按需拉）；TDMQ 分支改为「有云名单 → QUEUE 行 +
  SUCCESS；云侧空/未配置 → 仍如实 PARTIAL」，绝不臆造行、不触碰 management HTTP。
- 兼容：扫描器保留 5 参构造（测试与宿主直建不破），Spring 走 6 参 `ObjectProvider` 注入。
- 测试：新增 `TencentTrabbitQueueInventoryTest` 4 例（腾讯真实响应结构解析/空与垃圾载荷/
  未配置域必须空/空参数短路）；`MqResourceScannerTests` 新增 TDMQ 云队列入库正面用例，
  并把旧用例断言更新为「无云名单仍 PARTIAL」。

### 功能（2.0.295 阿里云实时计算 Flink（Ververica）只读读链 · 2026-11-28）

- `cloud-api` 新增产品 **VERVERICA**（REST `/cloud/query` 与 MCP `infra_connections.cloud-api` 同链）：
  `deployments` / `jobs` / `deployment-detail` / `job-detail` 四个只读动作，走官方异步 SDK
  `alibabacloud-ververica20220718:1.0.22`（含 gateway-pop/darabonba/auth 传递依赖，compile 随 starter）。
- 定位参数 `workspace` + `namespace`（官方 API 两者均必填）在**凭据门之前**校验；`deployment-detail`
  另需 `deploymentId`、`job-detail` 另需 `jobId`；单次调用 8s 有界，无任何写路径。
- 真实验证（用户提供的测试域 AK/SK，本地 live 测试）：签名与端点打通，返回结构化业务错误
  `990301 A workspace with ID default does not exist`（HTTP 200），响应不含 SK；该账号测试域未开通
  Flink 工作空间，不伪造空业务数据。
- 单测：缺 workspace / namespace / deploymentId / jobId 均在零云调用前拒绝；既有 4777 例基线不回退。

### 功能（2.0.294 实时消费者位点统一动作 + 腾讯 RabbitMQ/Kafka 元数据补齐 · 2026-11-27）

- **`consumer-lag` 跨产品统一动作**（REST `/cloud/query`、`/cloud/resource-detail` 与 MCP
  `infra_connections.cloud-api` / `infra_resources.cloud-detail` 同一条服务链）：RocketMQ 5.0 走官方
  `GetConsumerGroupLag`（可带 topic 聚合）；RocketMQ 4.0（ONS）的 `OnsConsumerAccumulate(detail=true)`、
  阿里云 Kafka 的 `GetConsumerProgress`、腾讯 TROCKET/CKAFKA 的组详情本就返回堆积量——`consumer-lag`
  与 `consumer-detail` 在这些产品上同源，动作名统一后抽屉/MCP 不再按产品猜。
- **已入库消费组打开即看位点**：资源抽屉「实时（云 OpenAPI）」卡对 CONSUMER_GROUP 以及 TOPIC 面板的
  消费组行默认调用 `consumer-lag`（`InfrastructureResourceCloudDetailService` 缺省操作按资源类型派生，
  缺 groupId 时结构化返回 GROUP_ID_UNRESOLVED，不发起云调用）。
- **腾讯云 TRABBIT 元数据补齐**：新增 `instances` / `virtual-hosts` / `queues` 只读动作
  （`ListRabbitMQServerlessInstances` / `DescribeRabbitMQServerlessVirtualHost` /
  `DescribeRabbitMQServerlessQueues`），与既有 `consumers` 同一条腾讯云签名客户端；CKAFKA 新增
  `topic-detail`（`DescribeTopicDetail`）。均只回结构或明确错误，绝不回显 SecretKey。
- 测试：`consumerLagRequiresGroupBeforeAnyCall`、`ckafkaTopicDetailRequiresTopicBeforeAnyCall`
  （参数校验先于凭据门）；live 测试补 RocketMQ5 lag 与 TRABBIT vhost/queues、CKafka topic-detail
  （`TC_SDK_ID` 门控，缺省跳过）。
- 文档：`docs/MCP.md` 两处动作清单同步 `consumer-lag` 与 TRABBIT 三操作。

### 修复（列表页滚动/表头遮挡/选择框黑块 + 接入链路解析口径 · 2026-11-27）

- **用户实报「表头都往下滚遮挡了」根因**：表头统一时加的 `th{position:relative}` (0,4,2)
  压过了所有 `position:sticky` 表头规则（连接页/抽屉/共享契约均 (0,3,2) 档）——滚动时表头
  跟着内容滚走。祖先段改 `:where()` 降为 (0,3,1) 兜底，连接页/抽屉/新契约的粘性表头恢复；
  滚动 300px 后 th 顶 ≡ 表区顶、不透明底、命中点仍在该列（真浏览器实测）。
- **用户实报「下面翻页都看不到了」根因**：接入链路页是唯一没有「固定高 page-panel + 表区
  flex:1 内部滚动 + 表尾常驻分页」契约的列表页，超出视口的内容被 `.page-panel` 的
  overflow:hidden 静默裁掉（连滚动都没有）。抽出共享类 `.infra-list-page / .infra-list-region /
  .infra-list-pager / .infra-list-footnote` 并接入管线段；606（quotehub iframe 实高）与
  1680×900 两档实测：分页器在视口内、表区可滚、表头钉顶。
- **用户实报「勾选变黑块」根因**：antd 6.7.2 把勾号从 `-inner` 移到了 `.ant-checkbox::after`，
  而 WCAG 24px 命中区规则正好用同一伪元素铺空盒——勾号被整块替换。命中区改由透明 input
  对称外扩（inset −3px = 24×24）承担，勾选/单选底色与白勾恢复；`verify-table-scroll`
  逐项断言（勾号 opacity/浅色笔画/命中盒）。
- **接入链路解析口径按用户判词重做**：①「连接解析」段改接**连接聚合解析**（parseStatus），
  不再是 0/329 的连通探测；「连通验证」单独成段；②新增**不适用（na）**态并排除出漏斗分母：
  产品无验证器（connectivityStatus=UNSUPPORTED）→ 连通不适用；产品无扫描源 →「无扫描源」；
  有源但本环境没接 →「本环境未扫描」；产品+环境有源但实例对不上 →「未匹配来源」
  （真·匹配不上，不是不适用，且不升级为下线）；③新增**归因**列与筛选：已下线 / 未解析
  （聚合无状态或 ERROR）/ 仅元数据 / 连通失败 / 匹配不上（零资源或未匹配来源）/ 未验证 / 正常；
  缺口与阶段下钻均不再把 na 当缺口。
- 防漏装：新增 `verify:table-scroll`（7 路由 × 606/1680 两档 + 粘性表头 + 选择框皮肤，
  80/80，`--self-test` 对「relative 滚走/透明底/行盖表头/黑块勾选」坏样本判红）；
  键盘目标尺寸探针改为「根盒与 input 覆盖层取大」；接入链路页纳入同一门禁。
- 实测：本批文件范围内契约 2665/0、tsc 0；table-consistency 34/34、table-scroll 80/80、
  pages 42/42、keyboard 28/28、clicks 124/124、all-elements 40/40、theme-contrast 66/66
  （并行 7-tab WIP 的 shell.css 裸字号/硬色值守卫红不属本批，未触碰其文件）。
- 生产字节核对（匿名 HTTP，2026-11-27）：`/quotehub/infrastructure-console` 已提供 v2.0.283
  资产——`index-PY6p6s9l.css` 含 `infra-list-region / :where(body .infra-console-shell / inset:-3px`，
  `PipelinePage-DiEXk9mS.js` 含「聚合解析 / 归因 / 未匹配来源 / 本环境未扫描 / 无扫描源」。
- 诚实 mock：预览站补 `/infrastructure/cloud/availability`（未配置）与
  `/infrastructure/cloud/resource-detail`（available:false + hint），不编造云位点；
  README/QUICKSTART 版本同步到当前 pom。
### 功能（2.0.276 MCP cloud-api 官方 SDK 落地 · 2026-11-27）

- `cloud-api` 只读兜底接入阿里云官方 SDK：RocketMQ5（`rocketmq20220801` 5.0.0）与
  AMQP（`amqp-open` 1.0.0）；同 AK 实连验证（`prd-rmq-trade` / `amqp-cn-zvp2ct6pk004`）。
  凭据按环境域（test/uat 与 prod 分档）、未配置结构化返回 `available:false`；宿主默认关。
- 本版同时携带 2.0.275 的全部表格/表头统一（生产 `20261127.152756` 已验证）与
  2.0.274 的接入链路页并入；`McpToolingTests` 动作清单已含 `cloud-api`。

### 修复（2.0.275 新增接入链路页并入统一列表语言 + 无值/动作口径收口 · 2026-11-27）

- **新页并入统一契约**（此前是名单外的新表面）：`#/pipeline` 接入链路页——预设色 `<Tag color>` 全部
  换 `SemanticTag`（生命周期/解析状态）；补排序（`consoleSortIcon` + 三态含默认序 + `sortCycleLabel`
  + 受控 aria-sort，6 列）、列宽（可见手柄 + 右侧让位 + ←→ ±8/Shift ±24/Home，键 `infra.pipeline.colWidths.v1`）、
  `ConsolePager` 统一分页、`EmptyState` 空态、页标题 `h1`；五段圆点命中盒 13px → **24×24**。
- **真缺陷：scroll.x 小于容器时浏览器等比压缩列宽**（240 渲染成 231），拖拽/键盘的 +8 被缩放吞掉
  （实测 +8 只涨 0/-1）→ 改 `scroll={{ x: 'max-content' }}`，列宽 1:1；实测 → +8/右邻 −8 精确、
  prefs 与渲染同值、总宽守常。
- **全站「无值」单一口径**：连接侧 `value || '-'`（顺带把数字 0 画成占位）与资源侧 `'-'`、抽屉 `'—'`
  三套字形 → 统一 `EMPTY_VALUE='—'`（`utils/emptyValue.ts`），两侧 presentation 只转出共享实现；
  一并修正 0 被判空的缺陷。
- **行内动作尺寸统一**：资源表「查看定位」30px、名称格图标钮 30×30 vs 连接表 24×28 → 全部 **28px 高**
  （图标钮 28×28）。
- **防漏装**：接入链路页纳入 `verify:pages-render`（42/42）与 `verify:keyboard-targets`（28/28）路由；
  排序普查名单加入 `PipelinePage`。
- 实测：契约 2656/0、tsc 0；col-resize 27/27、keyboard 28/28、pages 42/42、all-elements 40/40、clicks 124/124；
  新页真浏览器：表头 40/12/600/secondary/0.02em、caret 三态 aria asc→desc→null、圆点 24×24、
  预设色 Tag 0、列宽 → +8/右 −8。
- 子表空态统一：抽屉子表由纯文本改 `EmptyState compact`，对比/导出表补 `locale.emptyText`
  同款空态（定义/扫描/索引已有 EmptyState 闸门）。
- 导出预检明细分页并入 `ConsolePager`（原 ad-hoc 每页 8）；新增 `resizePagerCensus`——
  源码派生全部列宽锚宿主必须共享手柄、禁止手写 th 级 separator、分页只允许 `pagination={false}`。
- 同版并入（并行提交 `bca5cbf5`）：MCP `cloud-api` 只读兜底——aliyun（RocketMQ5 / AMQP）与
  tencent（TROCKET/CKAFKA/TRABBIT）取证动作，凭据按环境域、未配置结构化 `available:false`；
  `McpToolingTests` 的 action 清单断言同步补 `cloud-api`。
### 修复（2.0.272 遗留拖宽面全部收编——定义/索引/扫描/对比 + 导出预检 · 2026-11-27）

- **最后两族旧拖宽面**：资源页定义字段表/索引表/扫描状态表/结构对比表 + 连接导出预检表此前是
  「th 右缘 8px 隐形热区 + 只改本列」。现全部接入统一手柄：
  `createHeaderResizeCell`（新，把 `HeaderResizeGrip` 挂进 th，ARIA/键盘/焦点语义单源）+
  `beginTableColumnResize`（鼠标右侧让位）+ `yieldedRowWidths`（按表头行实测列序让位，
  只写变化列）+ Home 清该列偏好；th 只保留 `data-resizable` 列序锚。
- 导出抽屉（`infra-console-layer`）与资源抽屉（`infra-resource-drawer`）的手柄几何/焦点/
  antd 表头字色覆盖补齐到同一皮肤。
- 教程类契约更新：`layoutElasticityA1`（导出）、`layoutElasticityF1`（定义/扫描/对比）从
  「separator + 只改本列」改钉「统一手柄 + 右侧让位 + Home」。
- 实测：契约 2634/0、tsc 0；col-resize 27/27、keyboard 24/24、all-elements 40/40、clicks 124/124；
  扫描状态表真浏览器：五列手柄可命中；→ +8/右邻 −8；Shift +24（右邻触底后级联到下一列）；
  Home 回该列默认 180；总宽守常。
### 修复（2.0.271 抽屉子表拖宽收编——可见手柄 + 右侧让位 + 键盘 · 2026-11-27）

- **遗留拖宽面第一批**：详情抽屉子表（ES 分片路由 / Segment 明细、MySQL 分片成员…）列宽此前是
  「8px 隐形热区 + 只改本列」——无可见手柄、无 ←/→/Home，拖宽挤压整表。现与列表同一语言：
  `HeaderResizeGrip` 可见手柄 + `beginTableColumnResize`（右侧让位）+ `yieldedPanelWidths`
  （按列序让位、只写变化列）+ Home 清该列偏好；`useColumnWidths` 增批量写入
  （一次落两列，ref 先行防连续拖丢步）。
- **手柄位置取证**：冻结列右缘被相邻滚动表头覆盖（elementFromPoint 不可达），「贴列右缘」是
  不可点的假手柄——实测回退到「标题尾部」锚点，并把原因钉进 CSS 注释防再优化。
- 纯函数 `yieldedPanelWidths` + 6 条单测（右邻让位/左邻不动/触底即止/收窄归还/零变化不写回/
  越界安全）；新增 `detailPanelResizeContract` 三门禁；`panelTests` 契约更新到新接线。
- 实测：契约 2633/0、tsc 0；col-resize 27/27、keyboard 24/24、all-elements 40/40、clicks 124/124；
  抽屉子表真浏览器：手柄可命中（10px）、→ +8/右邻 −8、Shift +24/右邻 −24、总宽守常、Home 清偏好、
  鼠标拖 +30/右邻 −30。

### 界面（2.0.270 覆盖度口径修正 + 构建可 lint · 2026-11-27）

- 资源页覆盖度微条 tooltip：「部分成功」后注明「其中未启用 N」——SOURCE_DISABLED
  （如 RABBITMQ 未启用扫描）按 PARTIAL 落账，不注明会被运营读成「部分失败」；
  数据来自 options.scanCoverage.failureSources，前端自算，无新增后端字段。
- 0.269 提交在 `ResourceLocatorPage` 的形态 useMemo 里用 `defSortProps` 却未入依赖，
  `npm run lint` 恒红——`defSortProps` 收 `useCallback([defSort])` 并补进依赖；
  console 测试 2634/0、tsc 0、eslint 0。

### 修复（2.0.269 全站表头普查——抽屉/定义表排序并入统一语言 + 排印二次收口 · 2026-11-27）

- **用户实报「分片路由这类表格为什么没审视到」**：详情抽屉子表（ES 分片路由/Segment 明细、
  MySQL 分片成员…）与资源页「定义字段表」此前是第 4 套排序语言——antd 双三角、两态、无统一文案、
  指示器贴列右缘。现统一 `consoleSortIcon` + 三态 `sortDirections`（含默认序）+ 受控 `sortOrder`
  （aria-sort 随列）+ `sortCycleLabel` 文案；抽屉作用域补「标题后随」布局。
- **排印二次普查（六表面实测）**：来源目录表头 tertiary/29px → secondary/40px；资源表头 47px → 40px
  （元凶=表头漏斗按钮 30px，降到 24px 与排序按钮同档）；配置/MCP 表头字距 normal → 0.02em；
  抽屉表头经 wechat-flat 的 antd 表头字色覆盖转 secondary。六面统一 12/600 · secondary · 40px · 0.02em。
- **修「默认值」列排序比较器复制粘贴缺陷**（原按 `a.comment` 排）；补 TS VO 缺失的 `defaultValue`。
- **新增 `headerSortCensus` 门禁**：从源码派生**全部** `sorter:` 列（不再按表面点名），每个都必须带
  统一 caret/三态/文案；同名单外的可排序表直接红——这是「为什么没审视到」的结构性答案。
- 实测：契约 2624/0、tsc 0；keyboard 24/24、contrast 66/66、col-resize 27/27、all-elements 40/40、
  clicks 124/124；抽屉子表三态循环（aria-sort ascending→descending→null、caret asc→desc→none）真浏览器复验。
### 界面（2.0.268 资源中心对账明细默认收起 · 2026-11-27）

- 首行内容 top 生产实测 **405px**，其中 48px 是「扫描对账」明细带。明细收起、
  摘要 chip（「N 个不一致 / M 来源」）常驻；点击 chip 或 Enter/Space 展开（aria-expanded），
  展开/收起实测 **311 ↔ 359px**，键盘与鼠标双通。信息不丢：不一致计数常驻，
  三元组仍可悬停查看，明细一次点击即得。

### 修复（2.0.267 表头手柄单组件 + 键盘/焦点/默认宽单源 · 2026-11-27）

- **能力统一**：antd 表头 `HeaderResizeGrip` 收成「测量 th 实物宽」的薄层，ARIA/文案/
  键盘全部委托 `ColumnResizeHandle`——六个可调表面（连接/资源 + 配置/MCP 三表/来源）
  真正同一组件；删除 `keyboardHint` 两档文案（键盘已是全表面能力）。
- **键盘统一**：表头一律 ←/→ ±8、Shift ±24、Home 复位（原 MCP 三表 16/48、两 antd 页
  th 32/96 并入）；手柄键盘阻断冒泡——th 自身也有方向键调宽，双触发会让 +8 变 +32；
  两 antd 页 th 方向键改走**偏好空间**让位提交，宽屏填充不再二次叠加。
- **修复拖拽后整表等宽化**：松手同步清内联 col 宽会把 React 同一提交里刚写的 colgroup
  宽一起擦掉，antd 测量行随后按内容宽上报（实测 100/164/180/150/64 → 132×5，5 秒不收敛）。
  改为不清、交 React 覆盖（内联与提交值同源）。
- **修复资源表默认列宽双源**：偏好注册表（240/150/170…）与装配层字面量（220/110/120…）
  不一致且漏登记「成员数」；首次键盘调宽整表跳变。注册表对齐装配现值，装配层改
  `widthFor` 从注册表取默认，真正单源。
- **a11y**：`aria-valuenow` 由 ResizeObserver 跟随 th 实物宽（实测滞后 33px）；
  grip 补 focus-visible 描边（键盘可达）。
- 门禁：`verify:col-resize` **27/27**（5 表面「聚焦 → +8/右邻 −8 → Shift +24/右邻 −24 →
  Home 回初始」+ aria 一致 + `others=0`；`--self-test` 对「左缩右不动」「整表等宽化」
  两种缺陷形状判红）；keyboard 24/24、pages 36/36、all-elements 40/40、prefs 绿；
  console 2618/0、tsc 0。
### 修复（2.0.266 配置写权限对签发 key 不可达 · 2026-11-27）

- **生产实测缺陷**：签发 key 显式授予 `infra:config:write` 后调用
  `infra_config_center.publish-config`（带 `confirm=true`）仍回
  `-32003 FORBIDDEN: 写操作未授权（该 API-key allow-write=false）`——
  `allowWrite` 由写权限白名单派生，而白名单只有连接/资源四个串，
  配置中心三写动作（publish/delete/rollback）对签发 key **永远不可达**。
- 处置：`McpKeyPermissions.WRITE_PERMISSIONS` 补入 `infra:config:write`。
  不放宽任何动作：每个写动作仍各自 `requirePermission`，生产写禁令、
  命名空间作用域、`confirm=true` 全部不变。
- 测试 `configWritePermissionGrantsAllowWrite`（派生结果 + `isWritePermission` 双断言）。

### 性能（2.0.265 内容搜索 15s 复用 + 复用逻辑收敛 · 2026-11-27）

- `infra_config_center.search-content`（全量扫描，巡检实测 1790–1940ms 贴 2s 预算）纳入
  15s 复用：键覆盖**关键词/命名空间/分组/页大小**四个区分维；错误不缓存（无效关键词
  每次都如实报）。
- 三处复用逻辑（detail-panels / 定义三端点 / 内容搜索）收敛为一份 `cachedByKey`
  （TTL/单飞/只成功/上限），键由调用方构造——消除三套重复实现。
- 缓存测试 8/8 保持绿（重构未破坏既有路径）；后端全量 **4740/0/0/0**。

### 修复（2.0.264 异步终态 FAILED 必带 reasonCode · 2026-11-27）

- **巡检实测缺陷**：`topic-config` 转异步后 `tasks/get` 回 `FAILED` 但**无 reasonCode**
  ——轮询方无从判断「重试有用（数据面）」还是「重试无用（改请求）」，违背「FAILED 必须
  带 reasonCode/retryAfterMs」口径。
- 根因：worker 业务失败与执行器拒绝两条 `tasks.fail(...)` 调用是 4 参形态
  （reasonCode=null → snapshot 不含该字段）。
- 处置：业务失败 → `TOOL_FAILED` + `retryAfterMs=0`（明确不要原样重试）；执行器拒绝 →
  `EXECUTOR_UNAVAILABLE` + `5000`（可等后重试）。数据面失败的
  `DATA_STORE_UNAVAILABLE/5000` 原本就正确。
- 测试 `asyncBusinessFailureAlsoCarriesReasonCode`；**负控**（撤掉 reasonCode → 红）；
  后端全量 **4740/0/0/0**。

### 修复（2.0.263 列宽拖拽「右侧让位」+ 表头细节 · 2026-11-27）

- **方向缺陷（用户实报）**：向右拖列宽此前压的是**左侧列**（config 拖分组 +60 → 数据文件
  238→200、分组只到 198；MCP/来源同病）；连接名因宽屏填充当基准 + 冻结列右缘被滚动表头
  覆盖，拖了完全没反应。现统一 `yieldResizeWidths`：向右只从右邻依次扣减（触底即止、
  绝不回借左侧），向左对称归还，总宽守常；四张自定义表 setter 与键盘/列菜单全接入，
  两页 antd 表经 `beginTableColumnResize` 收口（双 table colgroup 同步、冻结副本按 key
  去重、基准=DOM 实测宽、松手一次提交全列实测宽）。
- **antd 表头可见右缘手柄** `HeaderResizeGrip`（冻结列右缘不可达的一半根因），与自定义表
  同一手柄语言；表头排印四面统一 12px/600/secondary/40px；config「对比」列表头改与
  单元格同左对齐；antd 可拖列补悬停右缘线；来源目录手柄选择器失配修复。
- **新门禁 `verify:col-resize`**（5 表面真拖 +60：目标 +≥15 / 右邻 −≥15 / 左邻 ±≤2 /
  总宽 ±≤3；--self-test 用「左缩右不动」缺陷形状证明会判红）——此前门禁只断言被拖列
  自身变宽，从未断言谁让位，这是漏检根因。
- 实测：conn +60/−60、res +60/−60、cfg +38/−38、mcp +60/−60、src +36/−36；
  console 2618（2617 pass / 1 skip）、tsc 0、lint 0。
### 性能（2.0.262 定义端点 15s 复用 · 2026-11-27）

- `topic-config` / `consumer-group-detail` / `index-mapping` 三个定义端点都真实读中间件，
  巡检实测 `topic-config` **2086ms 触发 -32004 异步**。现纳入与 `detail-panels` 同一
  15s 复用窗口（键含**定义类型**，同 key 不跨类型串用；单飞；只缓存成功）。
  重复问询回到毫秒级——「超 2s 转异步」从常态降为偶发。
- 测试 `definitionEndpointsReuseWithinTtlAndDoNotMixKinds`（命中 + 跨类型不串）；
  **负控**（禁用复用 → 变红）；后端全量 **4739/0/0/0**。

### 测试（MCP 全动作巡检门禁 · 2026-11-27）

- 新增 `verify:host-mcp-actions`：把 tools/list 声明的**每个 action**（46 个）真实调用一次，
  判据分三类——读动作允许「可行动的域错误」、**写动作必须 `allow-write=false` 拒绝**、
  `-32004 ASYNC_ACCEPTED` 属 2s 软预算的合规出口（记 PASS/async）。
- 生产实测 **46/46**：写 6 动作（connections.refresh / resources.refresh-single /
  platform_links.create·update·delete / config publish·delete·rollback）全部 DENIED；
  `topic-config` 2086ms → 异步（taskId）；其余 37+ 读动作 29–1790ms。
- 排障记两课：①巡检脚本曾漏把 `action` 放进 arguments → 服务端回
  `ACTION_UNSUPPORTED: <tool>.null`（**先怀疑探针**：curl 单发立刻证伪服务端问题）；
  ②`requestsPerMinute=30` 的 VIEWER key 会被 45 次巡检打爆（-32029），巡检需 OPERATOR 档。

### 体验（2.0.261 配置「监听者」请求可取消 · 2026-11-27）

- `fetchConfigListeners`（读 Nacos 的订阅者快照）收可选 `signal`（放在 params 内——
  `apiParamMappingContracts` 的「可选字段必须被读到」守卫要求就地映射）；面板在加载时
  中止上一请求、卸载即 abort，取消不落失败态。
- 真实交互：配置原文抽屉点「监听者」（请求延迟 1.5s）→ 关抽屉 → `net::ERR_ABORTED`；
  契约 `detailRequestCancelContract` 扩到 **6 条**。console 2612/0/1、tsc 0、lint 0。
- 排障：契约解析器只支持单内联 params，双参 `(params, options)` 会被误并入——改成
  `params.signal` 后既满足守卫也让「传了 signal 却静默丢」这类缺陷继续被抓住。
- **生产门禁 20→23**：接口级再纳入详情三条——资源详情 get **84ms**、元信息
  detail-panels **168ms**、配置原文 **36ms**（全部 HTTP 200 / ≤2s）。

### 修复（2.0.259 表头排序四面统一 + 健康列回读缺陷 · 2026-11-27）

- 指示器单源：antd 列接 `sortIcon=consoleSortIcon`，配置列表头文本箭头 → SortCaret；
  位置统一「标题后随」（antd 弃 space-between，右对齐数值列保持右缘）。
- 三态与首点方向：5 处 antd sortDirections 补「默认序」第三态；`nextSortDirection`
  修复「降序起列退化成两态」；配置「最近变更」改为时间列降序起（与另外三表一致）。
- 文案单源 `sortHeaderLabel`（当前态+循环句），antd tooltip 用循环句；aria-sort
  只落当前排序列（config 改由 label 表达、MCP 非当前列省略）。
- **真缺陷**：连接「健康」列受控 sortOrder 用 `field===def.key` 比较（verifiedAt≠health），
  点击后 URL 已写 c-sort=verifiedAt 而表头永不点亮 → 经映射回读。
- 回归修复：SortCaret 比文本箭头矮致配置表头按钮 22px → 排序表头按钮保底 24px。
- 真浏览器：四表面 health/instance/lastMod/ms 全部 desc→asc→none；连接名 asc→desc→none。
  console 2610/0、tsc 0、lint 0；clicks 124/124、keyboard 24/24、contrast 66/66、
  breakpoints 192/192。
### 体验（2.0.260 连接详情反查 + 配置定义请求可取消 · 2026-11-27）

- 连接详情「同源资源 / 同源配置」两节的请求再补 `signal`：此前关抽屉靠
  `destroyOnHidden` 卸载（旧响应落到已卸载组件是 no-op），但**请求本身仍跑完**。
  现在 `ConnectionRelatedSection` 在加载时 abort 上一请求、卸载即 abort，取消经
  `isRequestCancelled` 与失败区分（关抽屉不会把面板打成「加载失败」）。
- 真实交互：展开「同源资源」（请求延迟 1.5s）→ 关抽屉 → `net::ERR_ABORTED`；
  契约 `detailRequestCancelContract` 扩到 4 条（负控：删 cleanup → 红）。
- console 契约 **2610/0/1**、tsc 0、lint 0。
- **资源「配置定义」页签同样可中止**：`topic-config` / `index-mapping` /
  `consumer-group-detail` 三个定义端点收 `signal`（默认导航信号），`loadDefinition`
  加载时中止上一请求、换资源/关抽屉即 abort，取消不落错误态。真实交互：TOPIC 资源
  点「配置定义」→ 关抽屉 → `topic-config` `net::ERR_ABORTED`。契约扩到 5 条（负控：
  删 index-mapping signal → 红）。

### 体验（2.0.257 对比默认对端按环境语义 + 详情请求可取消 · 2026-11-27）

- 「跨环境对比」默认目标环境改为**按环境语义**推断（此前按命名空间列表顺序取相邻）：
  线上 `intl-prd` 的列表下一个恰好是自定义命名空间 `spider`，导致默认对端是 spider、
  打开即显示「未配对」。现读命名空间的 `environment` 字段，按方向链取第一个存在的目标——
  **生产（prod/prd/production）默认对 qa**、qa 对 uat、uat 对 prod；未标环境回退列表相邻。
- 单文件对比与整组对比共用同一推断（`groupDiff.suggestRightNamespace`，签名收为
  `{namespaceId, environment}` 行数组）；契约与单测同步（生产→qa、归一、回退、null）。
- **提示词同步两条新能力**：`infra_compare_config_environments` 现在先要求
  `list-namespaces` 拿真实 namespaceId 与 environment（生产 id 常不是字面 `prd`，如
  `intl-prd`；猜错会 CONFIG_NOT_FOUND），并写明生产读取的授权条件与「密码已按策略打码、
  不要说拿不到值」的口径；`infra_inspect_data_metadata` 在表结构与 topic 分区两处补
  「跨环境对比加 `environment`，各环境各调一次」（不带环境会族内 fail-over 到别的环境）。
  提示词 parity 8/8、后端全量 4738/0。
- **详情请求可取消（补齐「所有页面请求可取消」的最后缺口）**：`table-metadata` /
  `detail-panels` 每次都真实读中间件；此前关抽屉/换资源只做序号守卫（响应丢弃），请求
  仍在后台跑完。现在两个 API 收 `signal`（默认挂当前导航信号，换页即断），组件在
  **卸载、换资源、换环境**时 abort，取消不落失败态。真实交互：关抽屉 →
  `net::ERR_ABORTED` 且无失败提示；负控（禁用 unmount abort）→ 不再中止。契约
  `detailRequestCancelContract` 3 条钉三层接线（负控：删 signal → 红）。
- 本版因并行会话未提交的排序 WIP 暂缓发布（契约红与本次改动无关）。

### 安全（2.0.256 生产配置只读口令不再豁免脱敏 · 2026-11-27）

- **修复生产凭据明文外泄**：线上 `intl-prd` 实测配置原文返回
  `rw_passwd=******` 但 **`ro_passwd` 明文**——任何持 `infra:config:view` 的登录用户
  静默读原文即可拿到生产只读库口令。
- 根因：`ConfigSecretMasker` 的 `^ro[._-]` 只读豁免（2026-11 起的旧口径，理由是「与
  连接中心 READ_ONLY_PREFIX 放行同口径」）。该理由不成立：连接中心显示只读口令是
  **显式动作**（allowedRevealFields 授权 + WARN 审计），配置原文是**全量静默下发**，
  风险不对等。
- 处置：**移除 ro_ 豁免**——生产命名空间下所有密码类键（含 `ro_passwd`）一律 `******`。
  连接中心的「显示只读口令」能力不受影响（`InfrastructureSecretAccessPolicy` 独立链路）。
- 测试：`ConfigSecretMaskerTests` / `ConfigSecretMaskerScopeTests` 改为新语义
  （full 档同样打码）；**负控**（把豁免加回 → 3 条断言变红）；后端全量 **4738/0/0/0**。
- 破坏性提示：依赖「配置原文携带只读口令」的脚本需改用连接中心的显式显示链路。

### 体验（2.0.255 来源环境升级为抽屉级 · 2026-11-27）

- 「来源环境」从「表结构」页签提升为**抽屉级**：表结构与「元信息」tab 共用同一环境维度。
  此前表结构可按环境取、元信息仍看自动 fail-over 的位置——同一抽屉两 tab 语义不一致。
- `ResourceDetailPanels` 收 `environment`：缓存键改 `resourceKey|environment`（换环境必须
  重载、不得复用上一环境面板）；TTL 刷新与重试按钮同样带环境。
- 真实交互验收：选 prd 后表结构 `?environment=prd`；切「元信息」`detail-panels?environment=prd`；
  **停在元信息 tab 切到 uat → 重新拉 `?environment=uat`（不复用自动数据）**。
- console 2602/0、tsc 0、lint 0。

### 体验（2.0.254 结构区「来源环境」切换 · 2026-11-27）

- **前端闭环 2.0.253 的跨环境能力**：资源详情「表结构」页签新增「结构来源环境」下拉
  （自动 / prd / qa / uat…），只在资源族跨多环境时出现——单环境资源不多一个控件。
  选环境即按该环境重拉同一变体的结构（`table-metadata?structureVariantId=..&environment=..`）。
- 后端 REST 两个端点（`table-metadata` / `detail-panels`）补可选 `environment` 并登记
  request-field 白名单。
- 真实交互验收：抽屉 → 表结构 → 下拉有「自动（首个可达）/prd/qa/uat」→ 选 prd
  请求真带 `environment=prd`、触发器回显「prd」。
- console **2602/0**（契约改钉两分支：有/无环境都必须在源码里）、tsc 0、lint 0；
  后端全量 **4738/0/0/0**。

### 能力（2.0.253 资源元数据跨环境定位 · 2026-11-27）

- **table-metadata / detail-panels 新增可选 `environment` 参数**：此前两者在
  logical family 内按 environment asc **自动 fail-over**——「同一张表在 qa 与 prod
  各多少行、结构差多少」这个问题拿不到确定答案（传 prod 行也可能先打 qa）。
  现在 `environment` 非空只在该环境的位置里选（大小写不敏感；未标环境的位置不冒充
  任何环境），无匹配 → SOURCE_DISABLED；null/空 = 原行为零变化。
- 接口用 **default 重载**实现（指定环境时默认抛 UnsupportedOperationException，
  绝不静默忽略）；`detail-panels` 的 15s 缓存键补环境维（2.0.232 同类教训：
  漏过滤维会把「指定 qa」与「指定 prod」串用）。
- 测试：`EnvironmentLocationFilterTest` 4/4（null/空不过滤、大小写不敏感、未标环境
  不冒充、无匹配空集）+ `differentEnvironmentsDoNotShareCache`；**负控**（禁掉过滤
  → 3/4 变红）；后端全量 **4738/0/0/0**。
- 工具描述与参数 schema 同步（`environment` 三义：live-search 必填 / 两动作可选过滤）。

### 体验（2.0.252 分栏手柄统一 SplitterHandle · 2026-11-27）

- 11 处手写 `role="separator"` 块（配置中心 rail、MCP rail/inspector/tools/三 split、
  来源契约栏、平台链接分组列、配置对比双栏 ×2）属性逐项同构 → 一份
  components/SplitterHandle（ARIA window-splitter 语义壳 + 事件/testid 透传）；
  宿主只传几何类/当前值/边界/处理器（percent 指针拖与 px 鼠标拖两种机制不动）。
- 真交互回归：rail 拖拽 240→300px、键盘 240→248→272→240；9 条旧契约改锚组件接线；
  新增守卫「除三个语义组件外不得手写 role=separator」。
- console 2603（2602 pass / 1 skip）、tsc 0、lint 0；门禁 keyboard 24/24、clicks
  124/124、breakpoints 192/192。
### 文档（2.0.251 MCP detail-panels 描述对齐 15s 复用 · 2026-11-27）

- 工具描述 `detail-panels（每产品实时元信息面板 sections）` 与 2.0.247 的 15s 服务端
  复用不一致——对 agent 是「每次实时」的假承诺。改为「近实时——服务端对同一资源
  15 秒内复用上次真实读取以护住中间件；页端按回执 ttlSeconds(60) 刷新」。
- 口径修正（文档）：生产 **Redis key 探针可用**（只读 EXISTS/TYPE/TTL、不读键值；
  prod 作用域 key 实测 224ms NOT_FOUND + 回执「生产只读探测」）。原文「生产探针按
  红线拒绝」不准确——`-32003` 只发生在 key 的 environments 不含 prod 时；只有生产
  **配置内容**读取按红线 fail-closed。
- 复用窗口加**硬上界 60s**（= provider 下发的 ttlSeconds）：宿主把
  `detail-panel-cache-seconds` 配超时钳制而非静默越界（配错不该让宿主起不来，
  也不该让「近实时」承诺被缓存吃掉）。测试 6/6。
### 体验（2.0.249 分页摘要口径统一 · 2026-11-27）

- 三处分页摘要统一「共 N 条/个 · 第 x/y 页 · 每页 M」；契约钉完整口径；
  实测连接页「共 22 条 · 第 1/1 页 · 每页 100 条」。
- 命令面板「展开全部」左内衬 6px → 10px（与其列表项对齐）。
- console 2600（2599 pass / 1 skip）、tsc 0、lint 0。
### 修复（2.0.248 进度条口径 + 链接三族悬停 + 链接态重试 · 2026-11-27）

- 5 处 antd Progress：刷新扫描条 8px → small；3 处补 aria-label；守卫「所有 Progress
  必须 small + aria-label」。
- Typography.Link 并入按钮链接同一悬停规则（→正文深色、无底色）；悬停契约三族同块。
- GroupDiffDrawer 两处链接态「重试」→ 小按钮；重试守卫修 `=>` 截断盲区。
- console 2599（2598 pass / 1 skip）、tsc 0、lint 0。
### 性能（2.0.247 detail-panels 服务端短 TTL 复用 · 2026-11-27）

- **MCP `detail-panels` 此前每次实时读中间件**（Kafka describe / Redis INFO / ES mapping），
  生产实测稳定 1.26–1.28s。多个 agent 轮询同一资源会把这份代价乘以请求数——既压中间件，
  也让 MCP 感知延迟贴着 2s 预算。
- 新增服务端复用窗口（`infrastructure.resource-catalog.detail-panel-cache-seconds`，默认
  **15s**，`0` = 关闭即恢复每次真读）：键含**权限作用域指纹**（permissions + environments +
  namespaces）+ resourceKey，不跨作用域共享；**单飞**（同键并发只让一个线程进中间件）；
  **只缓存成功**（异常照常上抛，下一次立刻重试）；任何真实刷新（refresh-single/refresh-stale）
  立即失效本缓存。窗口必须小于 provider 下发的 `ttlSeconds`（60s）——实时性不变。
- 测试 `McpDetailPanelCacheTest` **5/5**（同资源一次 / 不同资源不串 / 不同环境作用域不串 /
  失败不缓存 / TTL=0 关闭），并做**负控**（禁掉缓存读取 → 命中用例变红）。
- 后端全量 **4732/0/0/0**。

### 体验（2.0.246 分节标题/输入命名/分页原语 · 2026-11-27）

- 分节标题行两类类名合并（`connection-preflight-section-heading` → `infra-detail-section-heading`）。
- 三处只有 placeholder 的输入补 aria-label；a11y 探针 10/10。
- 连接实例子表分页并入 ConsolePager（新增密度档 `size`，结构/行为同一分页语言）；
  新增守卫「除 ConsolePager 外不得直连 antd Pagination」。
- console 2597/0、tsc 0、lint 0。
### 体验（2.0.245 分节标题统一 + 输入无障碍命名 · 2026-11-27）

- 「分节标题行」两类类名（infra-detail-section-heading ×10 / connection-preflight-
  section-heading ×1 ExportDrawer）合并为一份：删孤立样式，≤560 竖排规则改 scope。
- 三处只有 placeholder 的输入补 aria-label（资源字段搜索 / 命令面板 / 来源弹层筛选）。
- a11y 探针 **10/10**（h1=1 全页、标题不跳级、控件名齐）；console 2595/0。
### 体验（2.0.244 键盘调宽统一 handleResizeKeydown · 2026-11-27）

- 11 处各写「Home 复位 / ←→ ±step / Shift 加速 / 双向钳制」（配置中心列宽与分组栏、
  MCP rail/inspector/tools/三 split/审计列/密钥列/三列小表、来源目录列与契约栏）——
  结构同构、步长 8/24 与 16/48 两档、方向左右两向。收进 utils/resizeKeydown
  （方向/步长/边界经 options），语义与防漂移单源。
- 真键盘验收：轨道 240→248(→)→272(Shift→)→240(Home)；列宽 ArrowRight +8。
- console 2595/0、tsc 0、lint 0；门禁 keyboard 24/24、clicks 124/124。
### 体验（2.0.243 列宽手柄 + 拖拽机制双统一 · 2026-11-27）

- **列宽手柄 ColumnResizeHandle**：四处 10 属性同构 span（配置中心 / MCP 审计 ×2 /
  密钥台账 / 来源目录）收进一份组件（ARIA 值域与两档文案单源）。
- **拖拽机制 beginDragResize**：4 处列宽 + 7 处导航栏/分栏 + 来源契约栏共 12 处手写
  `mousedown→mousemove→mouseup` 收口；补上自定义族缺失的拖拽期光标
  （列宽 col-resize / 分栏 ew-resize）与禁选，方向/上下限/取整走 options。
- 真交互：列宽拖拽 160→198px、双击复位、键盘 +8；轨道拖拽 240→300px，拖拽期
  cursor=ew-resize、松手复位；console 2593/0、tsc 0、lint 0。
### 体验（2.0.242 列宽手柄统一 ColumnResizeHandle · 2026-11-27）

- 四处表头列宽手柄（配置中心 / MCP 审计表 ×2 / 密钥台账 / 来源目录）是 10 属性同构
  的 `<span>`：role/aria 值域/tabIndex/双击复位一致，仅几何类与 title 措辞各写各的。
  统一 `components/ColumnResizeHandle`（语义与两档文案单源，几何类宿主传入）。
  真交互：拖拽 160→198px、双击复位 160、ArrowRight +8；console 2591/0。
### 体验（2.0.241 重试形态 + MCP 复制链收敛 · 2026-11-27）

- **「重试」形态统一**：全仓 22 处重试动作 21 处是 Alert action 内小按钮，仅配置对比
  抽屉用 `Typography.Link`——现统一，新增守卫（禁链接态 + 主形态数量下限）。
- **MCP copyText 收敛全站复制链**：此前自写回执（无内容摘要、unverified 文案不同）、
  失败二次重试再落抽屉、缺「再点一次直接开窗」逃生链。改走
  `copyWithManualFallback` + `copiedToastText` 单源。`copySecret` 保持密钥专属
  「全选 + Ctrl+C」流程（有意例外）。
### 体验（2.0.240 六页会话门禁 + 链接悬停统一 + Modal 皮肤 · 2026-11-27）

- **会话门禁补齐六页同形**：连接/资源/服务配置此前无 `!token` 门禁（直接打开显示
  接口错误态）。三页在全部 hooks 之后、最终 return 之前早返回统一 `ConsoleSessionGate`。
  真浏览器探针 18/18：无 token 六页同一门禁（文案+重新加载），有 token 六页均无门禁。
- **主色链接悬停统一**：antd `type="link"` hover 对齐 `.mcp-link-button`（→正文深色、
  透明底；实测主色 #0B7A3B → #191919）；text 按钮保留「次级灰 + 浅填充」档。
- **Modal 皮肤文档级修复**：portal 从未命中 + antd v6 容器类名是 `.ant-modal-container`
  （`.ant-modal-content` 已不存在）+ 遮罩被 `.ant-modal-root .ant-modal-mask`(0,2,0) 压过。
  iframe 嵌入下放文档级；声明式（批量导入）与静态 `Modal.confirm`（删常用视图）
  实测同皮肤：padding 24px / radius 8px / mask 0.35 / title 16px·600。
- 验证：console **2587（2586 pass / 1 skip）**、tsc 0、lint 0；门禁 theme-contrast
  66/66、all-elements 40/40、breakpoints 192/192、reflow-zoom 12/12、pages-render
  36/36、keyboard 24/24、narrow-table 8/8、clicks 124/124、load-budget 33/33、jitter 全过。
### 修复（2.0.239 InlineLoading 弹出层内字号失效 · 2026-11-27）

- 2.0.238 的 InlineLoading 样式的双根只覆盖壳与抽屉；常用视图下拉是 `.ant-dropdown`
  portal，行内加载行实际落回 UA 默认 14px。控制台专属类名的根扩到
  dropdown/select-dropdown/popover/modal；真探针 4/4（出现→12px/small spinner→
  响应后消失）。
### 体验（2.0.238 预设色 Tag 补漏 + 行内加载行统一 · 2026-11-27）

- **三处漏网的 antd 预设色 Tag 迁移 SemanticTag**：2026-11-14 那轮单行 grep 漏掉多行
  写法（KPI 概览域 processing / 扫描阶段 processing / 刷新结果 success·error·warning），
  实测合成背景后对比度 5.10:1（≥4.5）；SemanticTag 补 className 透传；新增跨行正则
  守卫禁全仓 `<Tag color=>`（多行也拦）。
- **行内加载行统一 InlineLoading**：保存视图下拉 / 验证记录 / 来源刷新排队三处
  Spin+文案手拼（尺寸档不一）→ 一份组件（small + `role=status` + 双根样式类）；
  与 PanelSkeleton 分界：整面板首载给骨架、小动作等待给行内加载行。
- 验证：console **2584（2583 pass / 1 skip）**、tsc 0、lint 0。
### 体验（2.0.237 手柄统一 + 会话门禁收敛 + 200% 缩放裁字修复 · 2026-11-27）

- **抽屉拖拽手柄 18 份 → 1 份**：18 个抽屉各写一份相同 div，分叉出两种 tooltip
  （「拖拽调整抽屉宽度…」13 处 vs「拖拽调整宽度…」5 处）。统一
  `components/DrawerResizeHandle`（role/aria/文案单源）；9 条既有契约改钉组件接线。
  真交互：真鼠标拖拽 1004→1121px、真双击复位 1004px（5/5）。
- **「未建立控制台会话」门禁收敛**：来源/平台链接/MCP 三页逐字相同的 Result 块 →
  `components/ConsoleSessionGate` 一份。
- **200% 缩放真实裁字修复（WCAG 1.4.4）**：配置行格式簇三轨 96+64+1fr 在 720 CSS px
  下第三轨恒 0，「532 字符」被 ellipsis 裁成空（cw=0/sw=47）。≤1024 改两轨 + 字符数
  独占第二行；新增源码守卫；K12 媒体块提取改花括号配平（非贪婪正则会提前截断）。
- 验证：console **2580（2579 pass / 1 skip）**、tsc 0、lint 0；门禁 reflow-zoom
  **12/12**、breakpoints **192/192**（首跑传错端口名假红）、clicks **124/124**、
  all-elements **40/40**、load-budget **33/33 ≤2000ms**。
### 体验（2.0.236 首载占位统一 PanelSkeleton + 抽屉皮肤 portal 双根治本 · 2026-11-27）

- **面板/抽屉首载占位**同一语义三种实现：居中转圈 `.page-loading`+`<Spin />`（资源详情
  Tabs 四面板 / 分布抽屉 ×2 / 资源详情面板，共 8 处）、资源目录自造包装
  `.infra-resource-skeleton`、相邻面板裸 Skeleton——同一「面板未就绪」三种节奏，
  加载时页面先跳一下。统一 `components/console/PanelSkeleton`（antd Skeleton，
  尊重 prefers-reduced-motion；`role=status` + aria 标签；双根包装类
  `.console-panel-skeleton`），删两个旧包装规则，9 处全迁移。
- **抽屉皮肤从未生效的根因修复**：antd Drawer 内容走 portal 挂 body，`.ant-drawer`
  无 `.infra-console-shell` 祖先——wechat-flat.css 里 7 条抽屉皮肤规则（左圆角/
  发丝线头脚/遮罩 0.35）**从未命中过任何抽屉**；统一类（ShowMoreRow/PanelSkeleton）
  落进抽屉也退回 UA 默认（实测 14px 字阶/2px 边框）。全部 19 个控制台抽屉挂
  `rootClassName="infra-console-layer"`，皮肤规则改双根
  `:is(.infra-console-shell, .infra-console-layer)`；新增契约钉「抽屉数 == 根类数」。
- 验证：console **2575 契约（2574 pass / 1 skip）**、tsc 0、lint 0；真实交互探针
  **8/8**（详情抽屉骨架出现→消失、aria=正在加载资源详情、16px 包装命中；审计抽屉同）；
  门禁 narrow-table **8/8**、cancel **14/14**、theme-contrast **66/66**、
  reduce-motion **9/9**（首跑共享 CDP 假红，复跑绿）、jitter 全过。
### 体验（2.0.235 显示更多/加载更多页脚统一 ShowMoreRow · 2026-11-27）

- 同一件事（列表尾部展开更多）**9 处出口、3 套实现**：配置中心三面板各抄一份
  手写内联样式 `<button>`（History/Listeners 一份 8px 8px、Stream 同款多写 fontSize 12
  → 同款控件字阶不一致，且三份都没有 hover 态）；配置中心页内三处手写按钮共用一个
  **从未定义过 CSS 的死类名** `config-center-xns-more`；来源页/平台链接页/跨源抽屉用
  antd `Button type="text"`（间距、字阶、加载语义全不同）。
- 统一：`components/console/ShowMoreRow` 一份组件——block（列表页脚整行：顶部分隔线、
  左对齐、12px、次级色 .75，hover/focus 提亮）与 inline（随文出口：无分隔线、自适应宽）
  两变体；`busy` 禁用 + `aria-busy` + 文案替换「加载中…」；悬停/焦点/禁用走
  `.console-show-more` 类（深色主题随令牌）。文案与剩余计数留在各宿主。
- **实测修复 portal 作用域**：antd Drawer 内容挂 body（`.ant-drawer` 无
  `.infra-console-shell` 祖先），壳前缀选择器够不到抽屉里的页脚——落进抽屉即退回
  UA 默认（实测 14px 字阶 / 2px 边框 / 无 hover）。承托页脚的三个抽屉挂
  `rootClassName="infra-console-layer"`，CSS 改双根
  `:is(.infra-console-shell, .infra-console-layer)`；新增契约钉「Drawer 数量 ==
  rootClassName 数量」，漏挂即红。
- 顺手清三处统一空态遗留的未用 `Empty` 导入、`RESOURCE_SORT_KIND` 提为模块常量
  （useCallback 依赖告警），lint 0 / 类型 0。
- **复制动作同形同实现**：`CopyViewLinkButton`、配置中心右键复制、批量导入「复制失败清单」
  此前直连 `navigator.clipboard`——生产是 HTTP 嵌 iframe（非安全上下文），API 不存在，
  只弹「复制失败，请手动选中」；而其余复制入口都走 `copyWithManualFallback`
  （execCommand 选区验证兜底 + 失败落手动复制抽屉）。现四处统一到同一条链，
  成功/降级提示走 `copiedToastText` 单源（失败清单契约同步改钉兜底链）。
- 验证：console **2569 契约（2568 pass / 1 skip）**；`tsc --noEmit` 0；真实交互探针
  **14/14**（抽屉内 block 页脚 1px 发丝线/8px 内距/12px/整行 956px、hover .75→1、
  真点击 20→32 条后页脚消失并显示「没有更多了」；inline 无分隔线/76px 自适应宽/12px）；
  门禁 keyboard-targets 24/24、pages-render 36/36、clicks 124/124、jitter 全过。
### 体验（2.0.234 时间格式统一 utils/datetime · 2026-11-26）

- 同类数据（时间）三套实现：`utils/datetime`（Intl 版，连接/资源/审计用）、
  `config-center/history`（手写 pad 版）、`pages/platformLinksView`（另一套 pad2 + 相对档）。
  档位阈值一致但各写一份，改一处另外两处会静默漂移。
- 统一：`utils/datetime` 新增 `formatEpochMillis / formatRelativeFromEpoch /
  formatShortDateTime` 三个 epoch/短日期口径；`history` 与 `platformLinksView`
  改为**委托**（绝对时间、相对档位、短日期各一处定义）；R44 契约改钉「委托」而非
  旧实现文本。console **2565/0**。
### 增强（2.0.234 DBX 导出补结构化环境标识 · 2026-11-26）

- 生产复验（2.0.232）发现：DBX 导出行的环境只出现在 `name` 的 `[QA]` 前缀里，
  **没有稳定字段**——「环境标识打通识别」在机器侧无法可靠判定（导入方只能正则解析名称）。
- `DbxConnection` 新增 `environment`（字符串数组；多连接合并时给全部环境的升序去重清单，
  未标注环境时省略）。`name` 前缀保留（人工在列表里一眼分辨），DBX 侧容忍未知键。
- 契约测试补断言：每条连接必须下发 `environment` 且与标注一致；导出族测试
  `InfrastructureDbxConfigExporterTest 10/0`、`ProductionExport{Endpoint,Guard,MultiInstance,PartnerKey}`
  `6/8/4/3` 全绿。
- **守卫稳定性**：`McpCancellationTest` 的两条「取消/硬顶必须真中断」断言此前是
  **瞬时判定**——终态先落库、工作线程稍后才观察到中断，高负载下会随机假红
  （两次全量各红不同一条）。改为有界等待（≤2s），连续 3 轮 **11/0** 稳定；
  契约语义不变（仍必须中断，只是允许调度窗口）。
- **上线（2026-11-27 00:02，批次 `20261127.000254-8287b7e`，并行会话发布）**：
  `initialize` 回 `2.0.234.RELEASE`；nexus jar `javap` 核对含 `getEnvironments()`。
  生产 `dbx-config` **237ms / 42 行 / scope=all / omittedProduction=0**；
  结构化环境 **QA 21 / UAT 20 / QA,UAT 1、0 行缺字段、0 行非空密码**。
### 体验（2.0.233 空态统一 EmptyState · 2026-11-26）

- 空态是「教下一步」的叙事位，全站已有 `EmptyState` 三件套（柔光圆底 + 主文案 + hint）；
  但连接表（2 处）、资源表（2 处）、平台链接（1 处）仍直引 antd `Empty`
  （PRESENTED_IMAGE_SIMPLE），与其它页两套观感。
- 五处全部改走 `EmptyState`：连接表补主文案+hint 两档（原两段 Typography 拆为
  description/hint）；资源「库内暂无表」与资源选择器空态收编为 compact 档；
  平台链接首建空态补「下一步」hint。
- 契约：新增 `emptyStateSingleton`（扫描 src 全部 .tsx，禁止 `<Empty` 直引）；
  原有 `emptyStateContract` 保持不动。console **2565/0**。
### 修复（2.0.232 MCP 检索缓存键漏过滤维——同关键词不同资源类型串用 · 2026-11-26）

- **生产实测（2.0.230）**：`infra_resources.search` 同 keyword/env/product/page 的
  TOPIC 查询后，紧随的 CONSUMER_GROUP 查询命中同一缓存（`cache.hit=true`），
  返回 TOPIC 载荷 → agent 拿到错类型资源再被 `consumer-group-detail` fail-closed 拒绝。
  REST 同参对照正常（total 8358/1821 正确），缺陷只在 MCP 短缓存键。
- 根因：`searchCacheKey` 只拼 keyword/environments/productTypes/pageSize/pageNum/
  sortBy/sortOrder/cursor，漏了 **resourceTypes/structureStatuses/parentPath/
  matchMode/locationHealth**。
- 修：键覆盖全部落入查询的过滤维；回归 `resourceTypeFiltersDoNotShareCache`
  （同参两问不同资源类型必须两次都 miss）→ 2.0.231。
- 流程坑记录：Maven 增量编译曾**跳过**改动后的 `McpToolInvoker`（class 时间戳更新但
  常量池仍是旧键，红测不变）——删 class 后红→绿；发版构建一律 `clean`。
- **上线（2026-11-26 23:36，批次 `20261126.233503-f3c051a`）**：`initialize` 9ms
  回 `2.0.232.RELEASE`；宿主复验：CG 检索 61–70ms 首行即 CONSUMER_GROUP（total 2102）、
  `consumer-group-detail` 176ms（Stable/memberCount=1/lag 0）、KAFKA topic-config 870ms、
  TABLE 76/112/193ms（15 列/3 索引/估 1556 行）、redis 70ms、config diff 42ms。
  ROCKETMQ topic-config 冷调 2021ms → ASYNC_ACCEPTED（2s 软预算，按设计转异步）。
  2.0.231 属并行会话只读代码块发布；本修复因此在 nexus 占用 2.0.231 后改挂 2.0.232。

### 体验（2.0.231 只读代码块统一 CodeBlock · 2026-11-26）

- 同一形态（只读代码/配置文本）此前两套容器：MCP `mcp-code-block`（10×12、无边框、
  tag 字阶）与来源 `sources-contract-code`（12×12、有边框、group 字阶）；分词器虽已
  共用 `configLineTokenize`，容器/字体/横滚仍各写一套。
- 新增共享 `CodeBlock`：`console-code-block` 基座（背景/边框/圆角/tag 字阶/1.6 行高/
  细滚动条）+ `is-wrap` 折行档 + `lang: json | properties | plain`；词法统一走
  `infra-ddl-token-*`。MCP 7 处（示例/客户端配置/明文两段/配置前后/argsDigest）与
  来源契约/草稿 2 处全部迁移；`ContractCodeLines`、`renderJsonTokens` 退役。
- 契约：新增 `tests/codeBlockContract.test.ts`（容器/分词器唯一、两页接线）；
  既有两个来源断言与三个 MCP 断言改钉共享组件。console **2564/0**。
### 体验（2.0.230 同类数据同一套表格/排序/分页/悬停 · 2026-11-26）

- 连接/资源/MCP 调用审计三处曾有**三分页实现**（antd Pagination+摘要 span、antd
  Pagination+聚合文本、上一页/下一页按钮）与**两种排序符号**（文本 ↕↑↓ vs antd
  双三角），首点一律升序——时间列点一下跳最旧、耗时列点一下跳最快，与「想看的方向」
  相反。用户实报「同类数据不同组件、操作方向与数据移动方向相反」。
- 新增共享 `tableSort.ts`（零 JSX，可单测）+ `tableKit.tsx`：首点方向按列语义
  （时间/数值降序，文本/状态升序——状态失败在前）、三态循环、`SortCaret`（与 antd
  表头一致的双三角）、`ConsolePager`（左摘要右翻页 + showLessItems + 快速跳页 +
  页长档位）。三处全部迁移；审计列头启用 20/50/100 页长。资源/连接的点击首点方向
  与既有键盘路径（本就从 descend 起步）对齐。
- 行悬停统一：antd 表格亮色此前 rowHoverBg=transparent（无反馈），配置/来源行有
  灰底、审计网格无规则——亮色把 antd 行悬停对齐 `--qh-row-hover-bg`（暗色保留
  专用值），审计网格补 0.15s transition。
- 契约：新增 `tests/tableKitContract.test.ts`（首点方向/三态/分页能力/四页接线/
  悬停统一）；console 全量 **2563/0**。
### 修复（2.0.229 源登记对账：孤儿登记/状态行不再永久 FAILED · 2026-11-26）

- §6.22 定位的真缺口：来源键随 Nacos 配置更新变化后，旧 `source_key` 的
  `infra_resource_source_registry` / `infra_resource_scan_state` 行**没有任何删除路径**，
  `/sources` 把它们当活源展示为永久 FAILED，主动强扫也恢复不了（本轮根本没被尝试）。
- 每轮调度在**发现完成后**做一次登记对账：对「发现状态 SUCCESS 且发现集非空」的作用域
  (environment × provider_type × product_type)，退役本轮未发现、且 `update_time`
  早于阈值的登记行（`DELETE ... RETURNING source_key`），状态行只跟随被退役的键删除
  （并要求其同样过龄且已无任何注册行残留）。四重护栏：部分/失败/空发现集一律不动；
  `source-retire-enabled=false` 可整体关闭。纯本库维护，不触达任何中间件；
  源回归后重扫 upsert 自动重新登记（可自愈）。
- 新增配置：`infrastructure.resource-catalog.source-retire-enabled`（默认 true）、
  `source-retire-after-seconds`（默认 21600 ≈ 6h，范围 600–604800）。
- 测试：`ScanPolicyTests` 新增 4 例（成功作用域退役+状态跟随、PARTIAL 不退役、
  空发现集 fail-safe、开关关闭）→ **23/0**；全量 **4726/0**。
- **上线（2026-11-26 22:53，批次 `20261126.225213-e63b8c6`）**：MCP overview
  `serverVersion=2.0.229.RELEASE`、`productionWrite=BLOCKED_BY_POLICY`；宿主本机回读
  `/api/app/version` 一致；六接口热态 33–241ms（connections 107 / options 48 /
  catalog-stats 53 / sources 120 / search 241 / config 33 / mcp 36）。
  源清单 **308 条：SUCCESS 265 / PARTIAL 37 / FAILED 6**——6 条 FAILED 的
  `lastAttemptAt` 均为 14:36–14:52（最近 20 分钟内），即**真实在册但失败**的源
  （4 条死链 ES + qa ES + prod ROCKETMQ），不是孤儿行；对账**未误删任何行**
  （无 `[REGISTRY-RETIRE]` 日志）。
- 谓词级验证：隔离 H2（PostgreSQL 模式）同形 SQL 种子场景 →
  第一步恰好挑出 `{fresh, orphan}`（2/2）；终态 `registry=6 / states=6 /
  leaked=0 / freshState=1 / protected=6`，年龄阈值、作用域隔离、发现集保护三护栏成立。
### 修复（2.0.228 轮次预算耗尽不再伪装源超时 · 2026-11-26）

- 强制全量观测复跑（22:15）：5 条存量 FAILED 全部脱离（ES 三条由死链扫描给出真实可达性、
  qa ES 恢复、prod ROCKETMQ 82 项 SUCCESS/272ms）；但另有一条 prod ROCKETMQ 仍
  `SOURCE_TIMEOUT/dur=0`——来自 `awaitLiveScan` 的「remaining≤0 且未开始」分支：
  轮次/总预算在该源开始前已耗尽，它从未执行，却记成源超时并叠 1h 退避。
- 改记 **SOURCE_BUSY**；真正执行后超时（get 超时）仍为 SOURCE_TIMEOUT。
  与 2.0.226 的 begin-false 修复同一判例，扫描器全路径不再把「未执行」说成「超时」。
### 修复（2.0.227 对账展开按钮 24px 命中盒 · 2026-11-26）

- 2.0.221 的「展开其余 N 个」用了手写 `<button>`（fontSize 12 + padding 0）：
  实测高约 15px，低于 WCAG 2.5.8 的 24px 命中盒，也与同页既有的
  「展开其余 N 处位置」antd link-button 形态不一致。
- 改 `Button type="link" size="small"` + `height/minWidth 24`；
  `verify:keyboard-targets` **24/24** 全绿。
### 修复（2.0.226 扫描「取消未执行」不再伪装成源超时 · 2026-11-26）

- §6.20 取证：prod ROCKETMQ 源 TCP 全通却记 `SOURCE_TIMEOUT`（duration=0、
  consecutiveFailures 4k+）——协调器把 `operation.begin()==false`（操作在排队期被取消/
  状态已流转，**从未真正执行**）一律记成源超时，掩盖真实原因并叠加 1h 退避。
- 扫描与验证两条路径同改：未执行记 **SOURCE_BUSY**（与既有「排队超时→BUSY」判例一致），
  真实 deadline 超时仍记 SOURCE_TIMEOUT。协调器测试 41/0。
### 修复（2.0.225 读池预热按名取 bean · 2026-11-26）

- 2.0.224 的 `InfrastructureReadPoolWarmup` 用 `ObjectProvider<DataSource>` +
  `@Qualifier` 注入，**实测静默跳过**（21:09 部署后读池仍由首个 HTTP 请求在
  21:10:03 冷启动）——starter 的数据源 bean 被 candidateGuard 标记
  `setAutowireCandidate(false)`，候选标记连 `@Qualifier` 一并屏蔽（与
  SqlSessionFactory/事务管理器的既定判例同源；类注释已写明）。
- 修：改 `BeanFactory.containsBean/getBean("infrastructureReadDataSource")` 按名直取；
  单测改为 mock BeanFactory（含「bean 缺席=静默跳过」用例）。
### 修复（2.0.224 统一检索授权强转 + 交互读池启动预热 · 2026-11-26）

- **统一检索带授权必炸（2.0.223 产物，随 2.0.224 发布）**：生产 MCP 实测
  （带资源查看权的只读 key）`infra_unified_search.search` 恒回 `-32603
  DATA_STORE_UNAVAILABLE`，服务端栈为 `ERROR: operator does not exist:
  text[] && character varying[]`——`source_keys && ARRAY[?…]` 的参数经 pgjdbc
  `setString` 推送为 varchar[]，与 text[] 列没有 `&&` 运算符；此前能力链用
  **无资源权**的 key 验证，走 null 判据分支（RESOURCE/SOURCE 整段移除）从未
  执行到该谓词，缺陷被绕开。修：数组字面量显式 `::text[]` + 契约断言。
- **交互读池启动预热**：读池懒初始化——重启后第一个交互请求（实测 20:55 的
  MCP 统一检索）承担 Hikari 冷启动，建连打嗝即回 DATA_STORE。新增
  `InfrastructureReadPoolWarmup`：ApplicationReady +2s 借一条读池连接执行
  `select 1`（3 次重试、失败只 WARN、绝不拦启动）；成功记
  `[infra-warmup] 交互读池已预热`。
- 单测：契约断言 1 例 + 读池预热 4 例；全量 **4722/0**。
### 修复（2.0.222 退避时刻口径诚实化 · 2026-11-26）

- 来源清单的 `nextAttemptAt` 此前只写「退避中，预计 N 分钟后 / 下次预计 HH:mm」——
  实测生产源的失败重试受每日全量窗口与 production-observation 白名单约束，
  退避时刻逾期数小时未尝试属正常调度行为；文案容易被读成「到点必重试」的承诺。
- 改为一句话软措辞 + hover 说明真实节奏（测试域按周期陈旧刷新、生产域随每日窗口）；
  契约测试同步钉住「退避时刻仅供参考」文案（sourcesPageContract）。
### 体验（2.0.221 资源页对账明细默认折叠 · 2026-11-26）

- 生产实测（1440×900）：资源页首条数据距顶 **430px**，其中「扫描对账」明细条
  一项就占 **144px**（36 个不一致来源平铺换行）。用户诉求「缩减上半部分描述
  信息的高度，紧凑但不失大气」。
- 修法：明细条默认只露前 6 个来源条（~48px），其余折叠为「展开其余 N 个」按钮
  （aria-expanded，展开/收起可逆）；「36 个不一致 / 308 来源」的摘要读数仍在
  目录观测带里，信息不减。窄屏/短视口本就走「概览默认收起」的既有偏好逻辑。
- console 构建通过、契约 2557 全绿；预计首条数据距顶 ~334px（-96px）。
### 修复（2.0.220 结构保留清理窗口覆盖索引 · 2026-11-26）

- **克隆库实测**：`infra_resource_structure_snapshot` 1.09M 行 / 5.7GB，保留清理的
  `row_number()` 窗口（每 key 保留 N 版）在 V25 点读索引上仍要逐行回表 +
  work_mem=8MB 外排：实测 >120s 被语句超时掐断，中间层 60s 上限还会直接断连
  （08006）——2.0.218 让维护事务真正生效后，这条重型查询第一次暴露出来。
- 修复：V27 补 `(catalog_origin, resource_key, schema_version DESC) INCLUDE (id)`
  覆盖索引，窗口选择走 **index-only**（免排序免回表），克隆库实测 **1.4s**（原 >120s）。
  线上已 CONCURRENTLY 建同名索引，迁移保证新库同形（V25/V26 同判例）。
- 边界：2.0.219 曾试过「max(schema_version) 闸门 + (schema_version) 索引」并在本仓
  短暂存在；共享 PolarDB 上该索引的 CREATE INDEX CONCURRENTLY 两次异常中止、
  DROP 等待老事务 279s，无法可靠在线构建。窗口索引单独已把清理降到秒级，
  2.0.220 撤回闸门与配套索引；**2.0.219 请勿用于任何宿主**（nexus 上仅作历史留档）。
- 结构阶段失败日志补**最深 cause 摘要**（顶层 MyBatis 消息含 SQL，不能整条入日志）——
  克隆库 19:05 的 55s 失败只有类名无从定位；单测锁「只取最深 cause」。
- 全量 **4718/0**。
### 修复（2.0.218 事务管理器与 SqlSessionFactory 同源 + 统一检索增量镜像 · 2026-11-26）

- **克隆库实测暴露的链路缺陷**：维护事务管理器绑 `infrastructureDataSource`，而
  SqlSessionFactory 用 `infrastructureRoutingDataSource`——Spring 按 DataSource
  **实例身份**绑定事务连接，两者不是同一对象，事务内 mapper 语句各自取新连接
  autocommit：
  - `SET LOCAL statement_timeout=120000` 落在另一条连接且非事务块内无效——结构快照
    保留选择仍被 5s 掐断（18:14/18:24 连续两轮 `selection failed`）；
  - 快照发布/投影双写的「原子事务」名存实亡——统一检索 RESOURCE 分区出现
    `unified=0` 或整段残留的中间态，启动对账反复 `diverged — rebuilding`。
- 修复：事务管理器优先绑 `infrastructureRoutingDataSource`（未启用路由双池时回退
  维护池）。事务语句与 `SET LOCAL` 同连接生效；路由键仍按线程判定（HTTP→read 池、
  扫描/调度/维护→维护池）。
- **统一检索 RESOURCE 分区补增量镜像**：资源对账每批 identity 在主事务**提交后**
  upsert/delete 对应统一文档行（失败只降级不抛，与全量重灌同一契约）。此前该分区
  只在启动对账时全量重灌——持续扫描期统一检索落后资源投影（克隆库实测
  unified=48,343 vs docs=48,348 且差距随扫描拉大）。
- **V26 迁移**：`infra_resource_catalog (catalog_origin, active, logical_identity,
  source_key)` 覆盖索引——`adoptedGroupTotal`（catalog-stats 多源组全量计数）此前
  热缓存 1.97s / 冷 4.3s（逐行回表取 source_key），启动预热期被并行预算降级 null。
  线上已以 `CONCURRENTLY` 建同名索引，迁移保证新库同形（V25 同判例）。
- 单测：事务管理器同源 2 例、增量镜像 4 例（分批/精确删除/空操作/降级）；全量 **4717/0**。
### 性能（2.0.217 聚合面 stale-while-revalidate + 资源目录预热 · 2026-11-26）

- 克隆库实测：`resource-locator.catalog-stats` 单次重算 **2.6s**（1.4M 行列的
  GROUPING SETS），60s TTL 一过就同步重算，页面 ready 被推到 3.0–4.2s。
- 修法：聚合缓存改 **stale-while-revalidate**——软过期（>60s）先返旧值（VO 自带
  generatedAtEpochMs，页面如实显示数据时刻），后台单飞刷新（信号量 2，刷新失败保留
  旧值）；超过硬上限 30min 或从未有值才同步算。
- 新增 `InfrastructureResourceLocatorWarmup`：启动后 12s 以「全权作用域」预热
  options + catalog-stats（与连接快照预热同纪律：失败只记 debug，不影响启动）。
- locator 测试类 190/0（原「过期即同步重查」用例改钉 SWR：先返旧值、后台轮询重查）。
### 修复（2.0.216 结构快照点读索引 V25 · 2026-11-26）

- 克隆库（11-24 20:00）实测：`infra_resource_structure_snapshot` 1.08M 行 / **9.5GB**，
  只有 pkey 与 version 唯一键——`selectByResourceKey`（catalog_origin+resource_key,
  order by schema_version）与保留清理的 `row_number()` 窗口都退化为全表扫
  （count 14s、按 key 读 1.2s 且 0 命中），`resources.get`/`table-metadata` 撞 5s
  语句超时被翻成 `DATA_STORE_UNAVAILABLE`。
- V25 迁移补 `idx_infra_structure_origin_resource (catalog_origin, resource_key,
  schema_version DESC)`；线上克隆库已以 `CONCURRENTLY` 建同名索引（迁移在新库同形、
  已存在则 IF NOT EXISTS 跳过）。
### 修复（2.0.215 positions 子查询缺 logical_identity 投影 · 2026-11-26）

- **克隆库切换后的生产首跑炸点**：`infra_resources.search` 回
  `DATA_STORE_UNAVAILABLE`，栈为 `column "logical_identity" does not exist`。
  根因不是 schema——`selectActivePositionsByIdentities` 外层
  `distinct on (logical_identity, …)` 引用了**子查询未投影**的列（BaseColumns 不含它）；
  该 SQL 自 2.0.196 重写后一直被旧库的冻结窗口挡住，从未真正执行到。
- 修复：子查询显式投影 `logical_identity`（BaseColumns 不动，避免影响其它语句的
  resultMap 映射面）；新增契约断言 `activePositionsQueryProjectsDistinctOnColumns`，
  钉住「distinct on 键必须在子查询投影里」。
- 克隆库（24 日 20:00）已接上：Flyway 迁移完成、pg_search 探针通过、启动 16.5s；
  连接面 refresh 后快照 `snapshot-20261126-093411-1`（214 条，list 118ms）。
### 韧性（保留清理 2.0.208–2.0.213：超时/部署洪峰/断连三类失败逐一收口 · 2026-11-26）

- **2.0.208**：结构快照保留选择是全表窗口排序，连接级 5s `statement_timeout` 下每轮必失败
  （facet/record 同轮成功可证非冻结）。清理阶段改在维护事务内先
  `SET LOCAL statement_timeout=120000`（仅事务生效，检索读仍 5s）。
- **2.0.210**：密集部署（重启 <10min）会把 10 分钟启动补跑次次杀掉 → 补跑降到 **2 分钟**，
  hourly cron 改为 **每小时两次（:05/:35）**。
- **2.0.211**：每阶段失败后 **15s 重试一次**（幂等），跨过数秒级停摆突发；
  重试延迟为实例字段，单测置 0。
- **2.0.213**：facet（最廉价阶段）两试皆败＝数据面不可用 → **本轮短路**其余阶段；
  16:28 真实断连期实测输出 `skipped remaining phases (data store unavailable)`，
  不再对同一堵墙重复建连。
- 验证：单测 18/18；clean 全量 **4709/0**；生产 2.0.213（20261126162458）。
  三阶段全绿与三关键词 ≤2s 的端到端仍待「可建连且语句不超时」窗口（当日多次
  连接被拒 EOF 停摆，机制已按上述顺序逐层兜底）。
### 修复（2.0.212 读路径有界等待：悬挂型存储故障也走降级 · 2026-11-26）

- §6.15 实测缺口：PolarDB crash recovery 期连接「悬挂」（握手卡住不抛错）时，读路径
  的 10s 熔断永远 arm 不上——MCP `connections.list` 连续三次都在 2.09s 转异步后超时，
  L1/stale 兜底完全没被走到。
- 修法：快照过期且有 stale 兜底时，装载方转后台线程、**最多等 1.2s**；超时/存储类异常
  按存储故障处理（arm 熔断 + 回 stale 视图 + 降级声明），**不取消**底层装载——它完成即
  写入缓存，恢复后首个读即新鲜。无 stale（首次装载）才允许阻塞。
- 回归 `staleSnapshotIsServedWithinBoundedWaitWhenDiscoveryHangs`：HEAD 上 10.2s 失败
  （红）→ 修复后单类 **97/0**；全量随 2.0.212 发版批次出具。
### 修复（2.0.210 连接级判定补 statement_timeout 形态 · 2026-11-26）

- 2.0.209 上线实测暴露缺口：QA 库对 `pg_extension` 目录读先触发库端
  `statement_timeout`（SQLState **57014**，`canceling statement due to statement
  timeout`），未在连接级分类器集合内 → 探针仍按 fail-fast 抛错、启动失败。
  实测同刻 `select 1` 313ms、目录读 8s 超时：这是「库此刻读不动」的又一形态。
- 分类器补 `57014` 与 statement timeout 报文；回归用例 +1（PSQLState.QUERY_CANCELED
  包装在 IllegalStateException 里也要认出）。
### 修复（2.0.209 启动抗数据面抖动：连接级故障降级 + 迁移后台补跑 · 2026-11-26）

- **生产事故（15:0x–15:34）**：QA PolarDB 存储楔死期间部署 2.0.207，Flyway 与 pg_search
  探针在 `getConnection()`/`pg_extension` 读取上撞 `I/O error … EOF`（SQLState 08006），
  两者都按 fail-fast 判启动失败——**与 PG 无关的门户整站不可用 ~35 分钟**；失败 JVM 还因
  非守护线程悬着不退出，运维脚本误判「仍在启动」。选定 `select 1` 正常时
  `pg_extension` 目录查询仍被楔死，证明「能连 ≠ 目录读得动」。
- **硬化**：
  - `InfrastructureConnectivityFailures`：连接级判定（SQLState 08*/57P01-03 + PG 驱动
    I/O/EOF/拒绝/管理端断开报文），确定性失败（checksum、扩展缺失、约束冲突）不误判；
  - `InfrastructureSchemaMigrator`：连接级失败 → ERROR 留痕、**不阻断启动**、
    守护线程补跑（60s 后首试，其后每 5 分钟 ×12）；确定性失败仍 fail-fast；
  - `InfrastructurePgSearchGuard`：连接级失败 → WARN 跳过（检索面在库恢复前报
    DATA_STORE 类错误）；扩展真缺失仍 fail-fast；
  - `InfrastructureMcpAutoConfiguration`：条件改为
    `infrastructure.enabled and infrastructure.mcp.enabled`——此前只认后者，
    宿主置总开关 false 时因缺核心 Bean 启动失败（文档承诺的整站停用实际不可用）。
- 回归：`InfrastructureStartupResilienceTest` 7/0（分类器正反例、迁移降级+补跑、
  确定性失败 fail-fast、探针跳过 vs 扩展缺失失败、总开关退场）；随全量出具。
- 运维处置（诚实记录）：事故期为保门户，短时置 `INFRASTRUCTURE_FLYWAY_ENABLED=false`
  + `INFRASTRUCTURE_SCHEMA_AUTO_DDL=false` 降级启动；PG 恢复后移除；2.0.209 起
  正常配置即可在同类故障下存活（迁移后台补跑）。
### 修复（2.0.207 配置中心列宽按容器预算钳制 · 2026-11-26）

- 用户实报「表格往右拉、内容往左压」：主列表列宽只按 96–480 钳制、不看容器实宽，
  持久化的拖拽值一旦超过列表面宽，首轨（数据文件，minmax(0,1fr)）被压到 0px、
  列表出现横向滚动条，右缘「与环境对比」被拖出视野（实测 1244 窗：首轨 0px、
  scrollWidth 1081 vs clientWidth 680）。
- 修复：新增容器预算 `ccTracksBudget`（扣首轨保底 200 + 4×12 gap + 左右 10 padding）
  与 `fitCcColWidths` 等比收缩；渲染宽度 = fit(偏好, 预算)，偏好仍持久化并在宽窗恢复；
  ResizeObserver 跟随容器宽度（左树收展/窗口缩放/iframe）；拖拽与键盘调宽上限改为
  `预算 − 其余定轨`，从机制上不可能再压出横向滚动。
- 实测（真实 quotehub 数据 + 本机构建产物）：1244 窗首轨 200px、sw==cw；1024/390
  无溢出、390 行高 68px；拖拽 400px 被上限截停；窄→宽恢复偏好。
  契约测试 2557/0（K12 判据改钉渲染宽度下发 + 新增预算/ResizeObserver/拖拽上限断言）。
### 修复（2.0.206 读路径抢锁超时不再 unlock 未持有的锁 · 2026-11-26）

- 生产实测（MCP `dbx-config`/页面 list 并发刷新窗口）：偶发
  `INTERNAL_ERROR：服务端内部错误`，服务端栈为
  `IllegalMonitorStateException → releaseRef → coordinatedRead → list`。
  根因：`coordinatedRead` 抢锁 800ms 超时（或中断）后调用 `releaseRef`，而
  `releaseRef` 无条件 `unlock()`——超时线程从未持有锁，unlock 抛 IMSE，
  把本应「降级视图应答」的路径变成 500。
- 修复：新增 `dropRef`（只归还引用计数、不碰锁）；超时/中断路径走 `dropRef`，
  仅当 degraded 兜不住、重新 `acquireRef + lock()` 成功后才进入持锁区间。
- 回归测试 `readThatLosesReadLockRaceFallsBackInsteadOfUnlockingUnownedLock`：
  先在 HEAD 上复现生产同款 IMSE（红），修复后单类 96/0；全量随发版批次出具。
### 性能（2.0.194/2.0.195 保留清理重排 · 2026-11-26）

- 每小时保留清理首跑（12:05）实测：record 旧快照删除 **54,943 行**一次落地，但同一轮
  后续的 facet/结构版本清理被大删除挤进 5s 语句超时（按设计只告警、下轮重试）。
- 清理顺序改为 **facet → structure → record**：廉价阶段先落地，最重的 record 删除放最后
  （幂等，失败下一小时再来）。
- 2.0.195 同时随版带上 2.0.193 诚实性修复（存在性检查读库失败不再回「连接不存在」），
  该修复此前只提交未发布。全量 **4,687/0**；生产 `serverInfo=2.0.195.RELEASE`。
- 附现场记录：重建 4 张投影表时曾把 PRIMARY KEY 约束降级为普通唯一索引，在全表发布
  `dbz_publication` 下导致 1,894 次 `replica identity` 写失败；已用
  `ADD CONSTRAINT … PRIMARY KEY USING INDEX` 恢复并逐表 no-op UPDATE 自证。
  **今后重建表必须显式保留 PK 约束并复核 `relreplident`。**

### 修复（2.0.193 诚实性：库打嗝不再伪装成「连接不存在」）

- 生产实测：降级列表给出的 connectionId 调 `infra_connections.related` 时收到
  `INVALID_PARAMS connectionId 不存在或已过期`——实际是存在性检查读库撞 statement
  timeout，`requirePublishedConnection` 把「读失败」当成「不存在」，MCP 层再翻成参数
  错误；AI 客户端据此会去改参数，而不是按节奏重试。
- 读失败改抛 `SNAPSHOT_READ_DEGRADED` 并保留 cause；MCP `related` 归类为
  `DATA_STORE_UNAVAILABLE`（带 reasonCode/retryAfterMs），只有真不存在才是
  INVALID_PARAMS。契约测试同步翻转旧断言（旧断言钉的正是这条不诚实口径）。
  同批把 `isStoreFailure` 提升为公开分类器供 mcp 层复用；全量 4687/0。
### 修复（2.0.200 get 与 list 同源兜底：列表里看得到的 id，打开必出）

- 生产实测：投影点读在存储停摆时 5s 超时（DATA_STORE_UNAVAILABLE 语义已正确），但 list
  一直能出 214 行（L1 内存快照）——「列表里看得到的 id，打开报存储不可用」仍是体验断裂。
- `findById` 改为：熔断窗口外先点查（<50ms），失败即armed 10s；点查失败/熔断中回落到
  **L1 快照按 id 取行**（与 list 同源，毫秒级）；两处都没有时——
  - 投影成功返回 null → 真不存在（null）；
  - 投影失败或熔断中 → 抛「连接快照暂不可读」（DATA_STORE 档），不伪装成不存在。
- 契约测试 +1（投影故障下 L1 兜底 / 两处皆无不得伪装），本类 95/0。
### 修复（2.0.199 存储故障分类补自家文案）

- 生产实测：`related` 在快照读库超时时回 `INTERNAL_ERROR: DATA_STORE…`、reasonCode 为空——
  路径把存储故障翻成 McpException 后 cause 链已断，分类器只看驱动原文（已被我们自己
  洗掉）便认不出。`isDataStoreFailureText` 增加自家诚实文案识别
  （`DATA_STORE_UNAVAILABLE` / `连接快照暂不可读`），使其回到「可重试 DATA_STORE +
  retryAfterMs」档，而不是 INTERNAL_ERROR。
### 修复（2.0.198 按 id 投影点查：get 从 2.1s 收口到毫秒级）

- 2.0.197 的「扫 1000 行精确比对」正确但单次 2.1s（列表装配带 count/facets/
  resourceCounts）。新增投影点查 mapper `selectByConnectionId`
  （uk(catalog_origin, connection_id) 直命中）+ service `findById`；MCP
  `findConnectionPage` 先点查、miss 退回关键词路径。
- 契约测试 `findByIdResolvesTheSameRowListReturns`：list 返回的 id 必须可被
  findById 解析；未知 id 返回 null。本类 94/0。
### 修复（2.0.197 按 id 打开连接：get/related 不再「不存在」）

- 生产实测（§6.10）：`list` 返回的 id 交给 `get`/`related` 全部报「不存在」。
  直测关键词路径：`keyword=<完整 id>` 与 `<id 前缀>` 均 **0 行**，而 `keyword=canal` /
  `canal_instance_conn` 命中——根因不是存储，而是 `findConnectionPage` 用
  **关键词模糊匹配来按 id 找行**：`search_text` 虽含 id，BM25 分词不把 70 字符哈希
  切成可检索词元，恒 0 命中。
- 改为**先按页精确扫描比对 connectionId**（页 1000，最多 5 页；目录 214 行一页即中），
  扫不到再退回关键词路径（保留按名字找的旧用法）。
### 修复（反查存在性闸门与 get/list 同口径 · 2026-11-26，随下一版发布）

- 生产实测（§6.9）：同一 `connectionId`，`infra_connections.get` 121ms 成功，
  而 `infra_connections.related` 219ms 报「不存在或已过期」。根因：get/list 从 L1
  快照服务，反查的 `requirePublishedConnection` 只查 `infra_connection_snapshot_record`；
  重启后两边短暂不齐 → 「看得到、反查说没有」。
- 闸门新增第二来源（`InfrastructureConnectionSnapshotCache.containsConnection`，不看 TTL）：
  记录行查无 ≠ 不存在，只要本进程正在服务的快照里有这条连接就放行；两侧都没有才是
  CONNECTION_EXPIRED。ObjectProvider 注入保持单测/旧宿主可回退。
- 契约测试 +1（记录行缺失但快照有 → 放行且 0 资源；两侧都没有 → 仍报不存在）。
### 修复（读路径锁等待上限 + 投影表膨大处置 · 2026-11-26 2.0.190/2.0.191）

- **MCP list 与 HTTP 列表差 100 倍的真凶不是 SQL**：同一服务调用 HTTP 25ms、
  MCP `infra_connections.list` 稳定 2.1s 转异步；jstack 实证 MCP 工作线程阻塞在
  `InfrastructureConnectionServiceImpl.acquire()` 的 coordinated 锁上（刷新/发布
  持锁 ~2.5s），任务随后 2.6s SUCCEEDED。新增 `coordinatedRead`：最多等 800ms，
  超时按「最近快照进程内分页」应答并带降级声明；无可用快照或筛选无法忠实兜底
  （credentialStatuses）才退回阻塞等待。
- **`infra_connection_search_doc` 表级读取停摆**：329 行却 82MB（反复 delete+insert
  留下的死页），单行按 id 读也 8s 超时；同库 190k 行/49k 行表 15–40ms 正常。
  `VACUUM FULL`（22s）后 `count(1)` 1ms、整库各表恢复毫秒级。该表是纯派生投影，
  VACUUM FULL 不丢数据；宿主应在每次大版本重建投影后对投影表做一次 VACUUM FULL。
- 现场还观察到启动预热与交互读抢同一存储窗口（并行会话 2.0.192 已加 10s/15s
  错峰延迟，本条目只登记事实）。
### 修复（数据面停摆兜底：连接列表按最后成功快照内存分页 · 2026-11-26）

- 生产实测：QA PolarDB 存储层 IO 停摆（外部会话 37 分钟卡 `PolarVfsFileOpen`、另有
  `pg_logindex_bloom` / `SLRURead` 长时间等待）时，`select count(1)` 在 **329 行**的
  `infra_connection_search_doc` 上连续 8s 超时——连接列表/资源检索一起退化为
  `DATA_STORE_UNAVAILABLE`，而进程内明明有几分钟前的完整快照。
- 快照缓存新增同代际「最后一次成功发布」副本（跨 TTL 保留），装配层**仅在异常链确实是
  数据访问故障**时改读它：投影读失败 → 复用 `matches(query, VO)` 全维度筛选 + 同口径
  排序切片，`warnings` 显式声明「检索投影暂不可用，本次为内存快照」。
- 宁可失败也不伪装：`credentialStatuses` 在连接 VO 上无对应字段、内存无法忠实过滤，
  该维度非空时放弃兜底原样上抛；SPI 缺失/配置错误等非数据访问异常同样不兜。
- 顺带修复本仓迁移遗留（现场处置）：并行会话重建后的 `infra.infra_resource_catalog`
  只有同名唯一索引、**没有 PRIMARY KEY 约束**，在 `dbz_publication (FOR ALL TABLES)`
  下每次 reconcile `UPDATE` 都被拒（`cannot update table … does not have a replica
  identity`，错误日志 1260 条/12 分钟）；已 `ADD CONSTRAINT … PRIMARY KEY USING INDEX`
  恢复（catalog 表 1.4M 行 / 1.3GB，索引已唯一有效，未重建）。
- 契约测试 4 例：故障注入下降级返回 + 降级声明、0 命中仍带声明、不可忠实过滤维度
  原样上抛、分类器只认数据访问故障；缓存兜底副本跨 TTL 保留。全量 4681/0。
- 2.0.189 收口（生产 2.0.188 实测仍以「基础设施快照发布失败」失败）：快照发布的
  `BizException` 现在保留底层 cause（分类器才看得到数据访问故障）；判定数据面故障后
  进入 **10s 熔断窗口**——窗口内直接内存分页应答，不再让每页都撞一次 discovery/投影读
  （停摆单次 ≥2s，连续撞=每页都超 2s 且继续给停摆库加压）；投影读失败同样触发熔断。
  契约测试 +1（冷却窗口内不再发投影查询），93/0 通过。
### 修复（2.0.186 MCP 在飞上限 + 交互/维护双池隔离 · 2026-11-26）

- 交互读与后台维护分池（并行会话）：HTTP 线程走独立 read 池（连接超时 1.5s 快速失败），
  调度/扫描/预热/自愈保持维护池——qa 实测直连 8ms 的 SQL 不再因单池被 5s 超时语句占满
  而一律撞 2s 软预算（`InfrastructureReadRouteTest` 4 例）。
- 数据面打嗝时无上限异步提交会把请求堆在 8 连接池外，每个吃满 2s 再转异步——越转越堵。
  达到在飞上限 8 直接回 `-32029` + `Retry-After`（可枚举 `SERVER_BUSY`），名额在收尾与
  执行器拒绝两路归还；契约测试 `McpBusyAdmissionTest`（第 9 个快速拒绝 + 收尾后恢复）。
- 现场处置记录：`infra.infra_resource_catalog` 上两条 `CREATE INDEX CONCURRENTLY`
  被外部 3.9h 长事务挡住 7.3h，持有表级锁饿死实例；按 pid+query 核对后取消，
  遗留无效索引待实例回落后重建（详见 docs/FULL-STACK-AUDIT.md §6.3）。
### 修复（2.0.184 MCP 异步终态与错误可枚举 · 2026-11-26）

- 用户实测缺陷：任务撞上共享 RDS 的 statement timeout 后，`tasks/get` 回 JSON-RPC error
  且文案是驱动原文（`### Error querying database…`），AI 客户端把「轮询回错」当噪音
  一直转到 180s，无法判断该等还是该改参数。
- `tasks/get` 的 FAILED/CANCELLED 一律以 `result.status` 回；FAILED 带 `errorCode` /
  `error` / `reasonCode`（如 `DATA_STORE_UNAVAILABLE`）/ `retryAfterMs=5000`。
- 异步与同步两条路都把 DataAccess*/SQLException 映射为 `DATA_STORE_UNAVAILABLE`，
  文案不含 SQL/驱动原文；域异常（DATA_STORE_x、SOURCE_TIMEOUT）缺机读节奏时自动补齐。
- 新契约测试 `McpTaskTerminalStateTest`（3 例，含 SQL 泄露负控）；MCP 面板同步去掉
  01–05 编号元标识（用户口味：文案与元标识要省）。

### 性能（2.0.183 检索短缓存 · 2026-11-26）

- 扫描写窗口内 `infra_resources.search` 偶发被拖到语句超时（闭包门禁 2027ms 转异步仍失败）。
  按「生效权限 + 作用域 + 取数参数」分桶加 15s 新鲜 / 5min 旧值窗口（同 census 款）：
  命中毫秒回、过期先回旧值并后台单飞刷新；刷新后立刻失效。键**不含 key 身份**——
  同权限的多把 key 共享结果，且不跨权限泄漏。
- 单测 3 例：同参命中/异参不命中、TTL=0 旧值先回且后台补新、同权限两把 key 共享。
### 性能（2.0.182 扫描写脉冲摊平 · 2026-11-26）

- 宿主共享 PG 在 4 万行 upsert 的窗口内，`resources.search` / `connections.list` 被拖到语句超时
  （闭包门禁 2027–2073ms 转异步后仍失败）。
- 新增 `reconcile-pause-millis`（默认 0，宿主设 2000）：每次 reconcile 后短停，给交互读留 IO；
  宿主 yml 同时把 reconcile 并发显式钉为 2（`scan-max-concurrent-reconciles`）。

### 修复（2.0.181 摘要回填失败可重试 · 2026-11-26）

- 2.0.180 的摘要回填在负载期点查超时一次后，被标记「已加载」→ 整个进程不再重试，重启首轮优化失效。
- 改为：仅查询成功才标记；失败返回 null 并在下一轮重试（日志带异常类型）。

### 性能（2.0.180 目录摘要持久化 · 2026-11-26）

- **每次重启首轮必整批重写**：内容摘要只在内存，重启后 4 万表库全部 upsert 一遍，
  宿主 PG 被压到 `connections.list` / `resources.search` 都 statement timeout（闭包门禁实测 2038ms）。
- V24 给 `infra_resource_scan_state` 加 `reconcile_digest`（秒级 ALTER）：reconcile 成功后落摘要，
  下一轮/重启首轮从状态表回填，相同即跳过整批重写；`updateReconcileDigest` 失败只告警。
- 新增单测：重启后（内存空、状态表有摘要）首轮直接跳过 reconcile、upsert 照常。

### 性能（2.0.179 dbx-config 分页减半 · 2026-11-26）

- 目录 329 行时 `dbx-config` 走 100/页 × 4 次库查询，负载期在 2s 边界被转异步（闭包门禁 2024ms）。
- 页大小提到 200（2 页），数据库往返减半；其余导出语义（去重/环境/生产只读/无密码）不变。

### 性能（2.0.178 大库跳过跨源收养 · 2026-11-26）

- 收养家族的百万行 COUNT 仍会在**每族首次**触发（族缓存只省重复）：4 万表库一轮数百族 →
  `statement timeout`、整批 reconcile 失败（03:33 实测）。
- 新增 `adoption-max-batch`（默认 5000）：单源资源数超过阈值时**跳过跨源收养**（只记 INFO），
  upsert 照常；收养是兜底校正，不值得让大库拖垮整库。同时把 `statement_timeout=300s` 豁免
  提前到收养之前（校验已完成，拒批路径仍零写交互），中小源的收养计数不再被 5s 掐断。
- 新增单测：5001 行批次不触发任何收养查询、upsert 照常。

### 性能（2.0.177 census 过期旧值先回 + 摘要跳过覆盖刷新 · 2026-11-26）

- 扫描全量重写窗口内首次 census 仍可能 >2s（观测：02:43/02:45 两次 2131/2142ms -32004）。
- 新增 stale-while-revalidate：TTL 15s 过期后先**毫秒返回旧值**（`cache.stale=true`、`ageMs` 如实），
  后台单线程单飞补新；失败保留旧值不把刷新失败变成接口失败。旧值窗口 5 分钟（`staleMaxSeconds` 回显）。
- 代价明确：新鲜度结论最长滞后 5 分钟；换取「任何扫描风暴下 census ≤2s」。
- 摘要跳过**不再只限调度路径**：手动/周期陈旧刷新只绕过批次复用（必须真读中间件），
  目录未变同样跳过整批重写——否则每轮 20 个测试源持续整批 upsert（观测：部署后 10 分钟
  `[SCAN-UNCHANGED]` 仅 6 次、reconcile 仍失败 22 次）。

### 性能（2.0.175 目录摘要未变跳过重写 · 2026-11-26）

- **扫描的重写量才是 DB 压垮源**：稳定的 4 万表库每 25 分钟整批 upsert/失活标记一次，
  宿主 PG 被压到连 `scan_state` 小查询都 `statement timeout`、census 越过 2s。
- 新增内容摘要（资源类型/名/逻辑名/分片形态/父路径/结构签名/安全属性，SHA-256）：
  同一来源摘要与上轮相同 → **跳过 reconcile**，只轻量更新 `scan_state`（成功时间/耗时/资源数/清零退避），
  新鲜度照常推进；摘要只在 reconcile 成功后记录（失败不记，防误跳过）。空批次/FAILED 不跳过，
  源故障时失活标记照常落库。mapper 软注入：测试/旧构造为 null 时行为不变。
- 预期：稳态下绝大多数来源零重写；`[SCAN-UNCHANGED]` 日志可核。

### 性能（2.0.174 跨源收养按族缓存 · 2026-11-26）

- 扫描 reconcile 的跨源收养对每个孤悬分表发一次 130 万行 `count(*)`，无匹配索引——负载期实测
  `statement timeout`（`DataAccessResourceFailureException`，整批 reconcile 失败）。
- **事故与修复**：2.0.172 首发时宿主 PG 的会话 `statement_timeout` 把 1.3M 行索引构建取消 →
  Flyway 迁移失败、实例启动失败；立即回滚 2.0.171 恢复（部署 `20261126015756`，Flyway 事务回滚无残留）。
  2.0.173 尝试改为应用就绪后 `CREATE INDEX CONCURRENTLY` 异步构建——仍失败：宿主网络对长连接 ~60s 断连
  （INDEX-INIT 60070ms I/O error）。**2.0.174 结论：该实例上 >60s 的 DDL 不可行，索引方案放弃**。
- 改走查询侧优化：reconcile 的跨源收养证据按「产品+父路径+逻辑族名」缓存——此前**每张孤悬分表**
  一次 130 万行 `count(*)`（数十族 × 上百表 → 数千次重 COUNT，负载期 statement timeout、整批失败），
  现在**每族最多一次** tier-a 计数 + 一次 tier-b 前缀探测，收养结果不变。
- V23 保留空迁移占位（版本号不复用）。新增单测：同族两张表只计数一次且收养结果一致。

### 性能（2.0.171 reconcile 写库全局闸门 · 2026-11-26）

- **扫描自身把宿主 PG 压爆**：扫描器执行在协调器池里，但 `reconcile` 落库在**调用线程**——调度派发
  4 路 + 周期陈旧刷新 1 路可同时写目录，实测出现 `DataAccessResourceFailureException`、census 连续越过 2s。
- 新增全局 `Semaphore` 闸门（`scan-max-concurrent-reconciles` 默认 2）：读中间件可并行，写目录有上限；
  等待期间的 interrupt 不吞（落库后恢复标记，既有迟到 worker/token 语义不变）。
- 目标：扫描并发期 census 回到 2s 内；写库压力不再叠加。

### 性能（2.0.170 census 短缓存 · 2026-11-26）

- **扫描并发期 census 偶发 >2s 转异步**：稳态探针实测 00:53/00:55 两次 `-32004`——reconcile 大目录时
  占用 PG 连接，重复 census 被拖慢。新增 **15s 短 TTL 缓存**：按「key 身份 + 生效权限 + 作用域 +
  全部取数参数」分桶（列表参数排序），单飞防击穿；回包 `cache={hit,ageMs,ttlSeconds}` 如实标注，
  新鲜度结论最长滞后 15s。绝不跨 key 共享。
- 命中返回独立副本（缓存原件不含 cache 元信息）——避免先返回的调用方被后续调用改写 `hit`（单测已钉）。
- 新增单测：同参二次命中、参数不同不命中；后端全量 4661/0。

### 修复（2.0.169 PARTIAL 年龄参照点 · 2026-11-26）

- **长期 PARTIAL 的源显示「92 天前」**：写入侧只在 SUCCESS 更新 last_success_at，PARTIAL 的年龄若仍以
  last_success_at 为参照，会把「刚刚尝试过」显示成几个月前（生产实测 `mysql_sell_conn` /
  `polar_coze_conn`：lastAttempt 就在几分钟前，lastSuccessAt 停在 9 月）。
- 修正：PARTIAL 的 `scanAgeSeconds`/`fresh` 以**最近尝试**为参照（FAILED 仍按上次成功/首次尝试）；
  与控制台陈旧读数同一谓词（`scanTimelineView` 已按此实现）。
- 新增单测：PARTIAL + 旧 lastSuccessAt + 新 lastAttemptAt → 年龄≈90s 而非 90 天。

### 修复（2.0.168 控制台陈旧口径对齐 census · 2026-11-26）

- 前端「陈旧 N」参考时刻改为 `lastSuccessAt ?? lastAttemptAt`，覆盖 SUCCESS/PARTIAL/FAILED；无时刻（年龄未知）与未扫描不计——与 2.0.167 的 `fresh=(成功||PARTIAL) 且年龄≤窗口` 同一参考时刻，解决「部分/权限受限源永远显旧」。明细与悬停文案同步改为「最近一次成功（或部分/失败的最后尝试）」。
- 单测钉住：60min 成功、60min 部分尝试=陈旧；15min/5min 不算；无时刻不计；窗口放大不再旧；行模型补 `lastAttemptAt`。console 2552/0、typecheck 0、build 通过；预览 1440/390 `陈旧 2` 可见且零横向溢出。

### 修复（2.0.167 PARTIAL 新鲜度口径 · 2026-11-26）

- **PARTIAL 扫描实际刷新了数据，却被判「旧」**：写入侧只有 SUCCESS 更新 `last_success_at`，
  读取侧又要求它非空才算 fresh——权限受限/部分失败的源永远显示旧（生产 10 条 fail 中多数是 PARTIAL）。
- fresh 口径改为 **SUCCESS 或 PARTIAL 且年龄 ≤ 窗口**；新增 `scan.freshBasis`（SUCCESS/PARTIAL/RETRY）
  标明依据。`scanStatus` 仍如实回 PARTIAL；`summary.freshness` 新增**分列计数** `partial`/`failed`
  （`failing` 仍为二者之和，兼容旧客户端）——新鲜不以掩盖失败为代价。
- 新增单测：PARTIAL 无 lastSuccessAt、年龄 60s → fresh=true、freshBasis=PARTIAL、partial=1/failing=1。

### 增强（2.0.166 元数据新鲜度导引提示词 · 2026-11-26）

- 新增提示词 `infra_metadata_freshness`（第 9 条）：把「哪些连接元数据旧了 / 怎么只刷旧的」
  串成一条可执行手册——① `census` 读 `summary.freshness`（fresh/stale/neverScanned/failing/
  oldestScanAgeSeconds）与行内 `scan`；② `refresh-stale` 先 `dryRun=true` 拿计划（只读、不吃 allow-write）；
  ③ 用户确认后 `confirm=true` 执行并重跑 census 报增量；④ 明写 prod/未知 → `-32003`、
  单轮限量/退避跳过、`ASYNC_ACCEPTED` + 可取消 + 3 分钟硬顶；⑤ 能区分「数据旧」与「扫描没开」
  （`resource-catalog.enabled` / `stale-refresh-*` / `scan-batch-reuse-ttl-seconds`）。
- 新增守卫测试 `freshnessPromptChainsCensusPlanExecuteAndBansProduction`（8 个断言，含 neverScanned≠刚扫过）；
  `promptsAreParameterizedSoMissingArgsDoNotThrow` 纳入新提示词。

### 增强（2.0.165 全量扫描有界并行 + 生产优先 · 2026-11-25）

- **串行瓶颈**：调度按 dev→qa→uat→prod 顺序同步扫，实测 10 分钟仍停在 qa（qa 的 4 万表库单源耗时长），
  生产 `min scanAge≈5208s` 完全没轮到——「生产 30 分钟刷新」不可能。
- 改为**有界并行派发**：`infra-scan-dispatch-*` 池大小 = `max-concurrent-sources`（默认 4），
  与协调器工作池同大，峰值并发不增（不放大中间件压力），只消除排队等待；**生产环境排最前**。
- **批次复用 TTL 独立**：新增 `scan-batch-reuse-ttl-seconds`（≤0 沿用结构跳过 TTL，历史行为）。
  设为 1800 即「同一来源（含生产只读观测）最迟 30 分钟真扫一次」；结构枚举仍由
  `scan-structure-skip-ttl-seconds`（宿主 7200）跳过——新鲜度上界与列/索引重读解耦。
- 测试修正：`schedulerLogsSanitizedRuntimeFailuresAndContinuesLaterWork` 原按「第 1 次抛、第 2 次成功」
  的调用顺序桩与 a/b 顺序断言，并行下不稳定；改为按 sourceKey 桩 + 顺序无关断言（断言意图不变）。
- 控制台「扫描态势」补 **陈旧 N** 读数（有 `lastSuccessAt` 且 >30min；从未成功/未扫留在失败/未扫档，
  不重复计数），与「刷新陈旧」默认窗口同口径、随 60s 覆盖读数刷新、零新增请求；明细给出
  「只刷这些（最旧优先、单次最多 5 个）」的可行动说明。单测钉窗口语义（60min=旧 / 15min 不算 /
  窗口放大不再旧），console 契约 2552/0、真浏览器 1440/390 `陈旧 2` 可见且零横向溢出。

### 增强（2.0.162 周期陈旧元数据刷新 · 2026-11-25）

- 新增 `InfrastructureStaleRefreshSchedule`：按 `stale-refresh-fixed-delay-millis`（默认 10min）
  周期执行「只刷旧源」——`stale-refresh-older-than-seconds`（默认 1800）判旧、
  `stale-refresh-max-sources`（默认 5，上限 20）限量、最旧优先；退避中的失败源跳过。
  单轮压力上界 = 每节拍最多 N 个来源各一次只读枚举，来源最迟在「来源数/N × 节拍」内刷新一轮。
- **默认关闭**（`stale-refresh-enabled=false`）；目录总闸 `resource-catalog.enabled=false` 时静默。
  调度器侧 `refresh-stale` 仍只接受 dev/qa/uat（prod/未知 fail-closed），生产写底线不变。
- 新增 `InfrastructureStaleRefreshScheduleTest`（4 例：默认关、总闸关、按配置窗口/上限执行、单轮失败不停摆）。

### 增强（2.0.163 控制台「刷新陈旧」入口 · 2026-11-25）

- 控制台「扫描态势」新增「刷新陈旧」入口（持 `infra:resource-locator:refresh` 才露出）：
  二次确认后调用 `POST /resource-locator/refresh-stale`，按钮进行中 loading，完成后 toast 报
  「已重扫 N · 成功/部分/失败」并按需重读来源目录；预览站同步了同一回执替身（示例数据最旧 2 条，
  只取示例里的测试域环境值，绝不冒充触发生产来源）。
  真实浏览器验收：1440/390 入口均在视口内、无横向溢出；点击 → 确认 → 200 → 提示文案齐全。
- 文档守卫归位：`scanTimeline` 源码断言改为多行 JSX + `canRefresh` 权限装配；docs 顶层文档
  11→10（清册快照迁入 `docs/audits/`，两处链接同改）；`docs/MCP.md` 动作列去 backticks
  误判（`rows`/`environments` 是字段不是 action）。

### 增强（2.0.161 陈旧来源定向刷新 · 2026-11-25）

- MCP `infra_resources.refresh-stale`（写；`dryRun=true` 只读计划）：按扫描状态只刷**元数据陈旧**的来源，
  最旧优先限量（`olderThanSeconds` 默认 1800、`maxSources` 默认 5/上限 20），退避中的失败源跳过。
  回执 `candidates/selected/refreshed/partial/failed/skippedFresh/skippedBackoff/truncated` + 逐行
  `outcome`——回答「哪条旧了、这次刷了哪些、结果如何」。**生产写禁令**：`environments` 只允许
  dev/qa/uat（prod/未知 → `-32003`；scheduler 侧 `SCOPE_FORBIDDEN` 兜底），生产元数据由只读观测负责。
- REST 同链 `POST /api/infrastructure/resource-locator/refresh-stale`（view+refresh 双权；单飞，重叠返回 409）。
- 选源自证 `InfrastructureStaleSourcePlanner`（纯函数）：无状态行=从未扫描、`lastSuccessAt` 空=从未成功、
  退避未到期跳过且单独计数、最旧优先截断；scheduler 与 MCP 门禁测试共 14 例。
- 动机（2.0.158 生产实测）：census `stale=308 / neverScanned=21 / oldest≈92.8 天`——「最新」断点在
  刷新节奏，不在读取；本动作让「看见旧了 → 只刷旧的」闭环，替代无差别全量重扫。

### 修复（2.0.160 新鲜度时区偏移 · 2026-11-25）

- **刚刷完仍显示 8 小时前**：`infra_resource_scan_state` 的 TIMESTAMP 列按 **UTC wall-clock**
  写入（`ofInstant(instant, ZoneOffset.UTC)`），新鲜度读取却按系统时区换算——宿主为 Asia/Shanghai
  时整体 +8h，`scanAgeSeconds`/`fresh` 全失真（生产实测：refresh-single 后 695ms 回 SUCCESS，
  年龄仍 28,800s）。改为同口径 UTC 换算；生产复验后刚刷新的连接年龄应回到秒级、`fresh=true`。
- 单测时间样本改按 UTC 构造，钉住「UTC 存/UTC 读」同口径。


### 增强（2.0.158 连接元数据新鲜度与中间件压力可视化 · 2026-11-25）

- `infra_connections.census` 行内新增 `scan`：最近一次扫描事实（`scanStatus`/`lastSuccessAt`/
  `scanAgeSeconds`/`nextAttemptAfter`/`durationMillis`/`consecutiveFailures`/`errorCode`/
  `structureInspectedAt`/`structureAgeSeconds`），并给出 `fresh`（最近成功且年龄 ≤
  `freshnessWindowSeconds`，默认 1800、可传 60–86400）与 `neverScanned`（无状态行 ≠ 刚扫过）。
- `summary.freshness` 汇总 `fresh/stale/neverScanned/failing/oldestScanAgeSeconds/maxScanDurationMillis`；
  无资源读权的 key 回 `{available:false, note}`，不把「看不见」写成「从未扫描」。
- **零新增中间件压力**：新鲜度只读 `infra_resource_scan_state`（一条按快照代际 + 连接批量 join 的 SQL），
  不触达任何数据面；用途是「先看见哪条连接元数据旧了，再按需单刷」——按需刷新只扫旧源，替代无差别全量重扫。
- 新增 `InfrastructureConnectionScanFreshnessServiceTest`（6 例：无权/缺代际不查库、状态映射、
  从未成功按 attempt 算年龄、失败降级为空、空 id 清洗）与 census 新鲜度汇总断言。


### 增强（2.0.157 census 逐连接元数据组成 · 2026-11-25）

- `infra_connections.census` 行内新增 `metadataGroups`（identity/coordinates/environment/endpoint/
  health/credential/resource 七组**存在位**，只有布尔、不含任何值）与 `metadataGroupCount`；
  `summary.composition` 汇总 `full7` / `partial` / `missingByGroup`——回答「这条连接的元数据齐不齐」
  不必再逐条 `get`。口径与清册 Excel 七组一致；无资源读权时 resource 组为 false（与 resourceCount=null 同判例）。
- 提示词 `infra_connection_resource_inventory` 与工具描述同步：清册同时报「资源生成 + 元数据组成」。
- 新增 `metadataGroupsReportCompositionWithoutValues`（full 七组齐全 / sparse 全缺 / 汇总计数）。


### 增强（2.0.156 生产配置读取的「限制人群」+ 生产 vs 测试 diff · 2026-11-25）

- **生产命名空间标签与环境名不同名**：`prd` / `intl-prd` 映射不到 `prod` 环境，圈了 prod 的 key
  也读不到生产配置，生产 vs 测试的键值对齐分析做不了。
- 新规则（**显式 prod 环境 + 超管权限**，缺一仍 `-32003`）：key 圈了 `prod` 且持
  `infra:connection:export-production`（与生产导出同一权限串）时，允许 `list-configs` /
  `get-config` / `diff` 访问生产命名空间；显式 `namespaces` 授权路径不变。
- **值不外泄**：生产内容仍走服务层 `maskProductionSecrets`（默认 true）与 key 档位打码——
  密钥/账号/URL 值一律 `******`，键名与结构保留，正对「看哪些键值没对齐」。
- 新增 3 例作用域测试（prod+超管放行 prd/intl-prd、prod 无超管拒、测试域 key + 超管仍拒）。


> 只列**使用者能感知**的改动。判据与守卫的内部收敛（10 条设计判据、7 条纪律、
> 元守卫、破坏自检、真机校验脚本）不占这里，见 `docs/DESIGN-SYSTEM.md` §11 与
> `CONTRIBUTING.md` §8/§10。

### 修复（2.0.155 硬顶取消归属 + 机制自证 · 2026-11-25）

- **硬顶取消被误记为客户端取消**：`armHardCeiling` 先 `entry.markCancelled()` 触发 onCancel 把任务写成
  「客户端已取消」，随后按硬顶原因的 `tasks.cancel` 对已终态任务成 no-op——审计与 `tasks/get.error`
  把服务端 3 分钟强制中断误归因给客户端。改为**先按硬顶原因落终态**，再标记条目/中断线程。
- **3 分钟语义此前只有常量断言**：新增单测缝 `useHardCeilingForTest(ms)`，用 300ms 硬顶跑通
  「到点强制取消 + 真中断工作线程 + error 注明 `ms 硬上限`」；生产常量仍 `180000ms` 不变。

### 安全修复（2.0.154 配置面环境作用域补洞 · 2026-11-25）

- **生产实测**：只圈 `environments=[qa,uat]`、未圈 namespaces 的 key，`list-configs(prd)`
  仍能读生产命名空间（`namespaces=null` 被当成「不限制」）——「一键环境标识」宣称
  连接/配置/导出三面下推，配置面漏了。
- 修法：**未显式圈 namespaces 时，命名空间必须能映射到允许环境**（id == env，或
  `env-` / `env_` 前缀），否则 `-32003` fail-closed；显式 `namespaces` 仍优先（签发人明确授权）。
  生产命名空间（prd/intl-prd）因此自然被挡住；自定义命名空间（如 spider）需显式签发。
- 新增 `McpConfigNamespaceEnvScopeTest`（5 例：prd 拒 / 自身环境放行 / 前缀映射 / 显式覆盖 / 无作用域不回归）。

### 增强（2.0.153 MCP 清册导引提示词 · 2026-11-25）

- 新增第 8 条提示词 `infra_connection_resource_inventory`：把「逐连接核对资源是否正常生成」
  写成可执行导引——一次 `census` 取全（**不要**逐条 related），三态 GENERATED/ZERO/UNKNOWN
  分开报（UNKNOWN≠0，`unknownByProduct` 给分布），`reachable` 只在真校验过时有值；
  作用域越界 `-32602`，超 2s 转 `ASYNC_ACCEPTED` 且可取消。
- 服务卡 `prompts` 计数 7→8；新增 parity 断言（环境透传、UNKNOWN≠0、劝阻 related）。

### 修复（2.0.152 取消终态回 status=CANCELLED · 2026-11-25）

- 生产实测：`notifications/cancelled` 命中后，`tasks/get` 回 **`-32800 客户端已取消` 错误**——
  轮询方按文档读 `status` 会把它当失败并可能重试设置。现在终态回
  `result.status=CANCELLED`（`finishedAt`/`error` 如实带），`FAILED` 仍走错误码。
  单测改为结构化断言：必须拿到 `result.status=CANCELLED` 且响应里不得出现 `REQUEST_CANCELLED`。
- 与 2.0.151 合并成完整链路：`ASYNC_ACCEPTED(error.data.taskId)` → `notifications/cancelled` →
  `tasks/get(status=CANCELLED)`；硬上限 180000ms 不变。

### 增强（2.0.151 异步回执结构化 taskId · 2026-11-25）

- **`ASYNC_ACCEPTED` 的 `taskId` 只活在中文文案里**：客户端要续传只能正则抠串，文案一改就断。
  现在 `error.data = {asyncAccepted:true, taskId, resumeMethod:"tasks/get", hardCeilingMs}`，
  message 仍保留人话；`McpException` 新增可选 `data`（Ripple 仅限本回执，其它错误不新增字段）。
- 单测钉住三条：`data.asyncAccepted/taskId/resumeMethod/hardCeilingMs` 齐全；端到端
  `ASYNC_ACCEPTED → tasks/get` 的 `data.taskId` 与文案一致；取消仍走
  `notifications/cancelled(requestId)`，硬上限 180000ms 不变。

### 增强（2.0.150 census 实例坐标与未入表产品分布 · 2026-11-25）

- `census` 行内补 `instanceId`/`instanceName`（非凭据字段）：问「这条连接在哪个实例」不必再下钻。
- `summary.unknownByProduct`：把「计数未入物化表」的连接按产品聚合——生产实测 14 条全落在
  CANAL/DINGTALK/KETTLEPACK/ORACLE/OSS/SQLSERVER（无扫描器产品），一眼区分「模型缺失」与「漏扫」。

### 安全修复（2.0.149 per-key 环境作用域空交集泄露 · 2026-11-25）

- **P0：圈了环境的 key 可以被一个参数绕开**。生产实测：作用域 qa/uat 的只读 key 调
  `census` 传 `environments:["prod"]`，回了 **329 行（含 115 条生产连接）**而不是 0。
  根因：调用方显式环境与 key 作用域求交为空时，旧实现把空列表下推成查询参数，而
  服务端 `matches()` 对空列表的语义是「不过滤」。修法：**空交集直接 -32602**，报文
  回允许集（`允许=[qa,uat]`），拒绝发生在取数之前；namespaces 同款。
- 影响面：所有共用该下推的连接动作（list/get/related/verify/census/refresh/instances）。
  新增 `McpScopeIntersectionTest`（4 例）钉死「拒绝而非降级为不过滤」，并钉住
  「未传环境时仍按 key 作用域下推」与「作用域内子集原样保留」。

### 新增（2.0.148 MCP 连接×资源清册 `census` · 2026-11-25）

- **「逐连接核对资源是否正常生成」变成一次调用**：新增只读动作
  `infra_connections.census`（可选 `environments`/`productTypes`/`keyword`/`healthState`/
  `maxConnections`，默认 500、上限 2000）。按页批量取物化计数（一次 `in (...)`），
  回 `summary`（totalConnections/scanned/truncated/withResources/zeroResources/
  unknownResources/resourceRows/reachable/unreachable/neverVerified/byEnvironment/
  byProductType）+ `rows[]`（connectionId/name/productType/environment/namespace/
  healthState/connectivityStatus/lastVerifiedAt/reachable/resourceCount/resourceStatus）
  + `zeroResourceConnectionIds`/`unknownResourceConnectionIds`——取代逐条 `related` 的 N 次往返。
- **三态不合并**：`resourceStatus` = GENERATED（count>0）/ ZERO（count==0）/
  UNKNOWN（无 `infra:resource-locator:view`、计数服务未装配、或该源尚未入物化表；
  `resourceCount=null`）。把 UNKNOWN 折成 0 会让清册谎报「这条连接没有资源」。
  `reachable` 只在真实校验过时有值（`verify` 只对测试域连接开放），`healthState`
  仍是目录健康、不代表可达。
- 权限：`infra:connection:view`；per-key namespaces/environments 作用域照旧下推
  （清册永远不会越过 key 的可见范围）。接口契约见 `docs/MCP.md` §10。

### 新增/修复（2.0.132 「减少动效」弹层可达性 · 2026-11-25）

- **系统开启「减少动态效果」后 antd 弹层停在视口外**（inset:-4850/-7640）：全局
  reduce 兜底只写 `transition-duration:0.01ms`，浏览器按默认 `transition-property:all`
  生效，rc-trigger 的 onAlign 复位测距（left=0/top=0）也被当成过渡，读到旧坐标，
  offset 反复累加后弹层飞出。修法：弹层根（Select/Dropdown/Popover/Tooltip/Picker/
  Message 等）只保留 `opacity` 过渡——定位属性瞬时生效、入场退化为纯淡入（正是
  「减少动效」期望），opacity 过渡也让 rc-motion 收到 transitionend。
- 新增门禁 `verify:reduce-motion`（9/9）：MCP 页筛选 Select 在 reduce/常规两档弹层
  均落在视口内、reduce 档 computed transition-property 必须为 opacity；**内置负控**
  注入旧规则后弹层必须越界（实测 x=-7640），撤除后恢复 x=104。390 输入聚焦防抖与
  safe-area 基线沿用 2.0.131。

### 新增/修复（2.0.147 MCP 单连接只读校验 `verify` · 2026-11-25）

- **Agent 拿不到「连接可达」真值**：校验此前只在页面（WS 作业）触发。新增
  `infra_connections.verify`（`connectionId`）：连接 + 读元数据、**不写任何中间件**，
  结论回写记录表与投影——之后 `list/get/related` 的 `connectivityStatus` /
  `lastVerifiedAt` 才有真值。权限同页面（`infra:connection:view` AND `infra:connection:config`）。
- **生产/未知环境 fail-closed**：用户口径「验证只能拿测试环境连接」；未知环境名按生产
  处理（与生产写护栏同判例）。回执 `connectivityStatus`/`reachable`/`reasonCode`/
  `latencyMs`/`verifiedAt`。
- 超 2s 由既有软预算转 `ASYNC_ACCEPTED` + `tasks/get` 续传（不需要新机制）。
- 契约 5/5（生产拒绝/未知环境按生产/缺权限/未装配诚实报/正常探活）；Java 4612/0。

### 新增/修复（2.0.146 可达性语义单列 · 2026-11-25）

- **「目录健康」被误读成「连接可达」**：生产实测 329/329 `lastVerifiedAt` 为空
  （从未跑过连通校验），`connectivityStatus` 全 `NOT_VERIFIED`，但 `healthState`
  有 HEALTHY——两个字段答的不是同一个问题（后者是解析/凭据/证明的派生值）。
  `infra_connections.related` 回包新增 `connectivityStatus` / `lastVerifiedAt` /
  `healthState` / `reachable`（只在确实校验过时才是 true/false，从未校验=null）/
  `reachabilityNote`，让 Agent 不再把健康当可达。
- `get` 与 `related` 共用「按 id 取行」助手（同一 ns 作用域下推判例，避免两处漂移）。
- Java 4607/0。

### 新增/修复（2.0.145 迁移撞号修复 · 2026-11-25）

- **生产启动失败（P0，已恢复）**：2.0.144 的迁移被命名为 `V21__connection_search_doc_namespace.sql`，
  而并行会话已提交 `V21__resource_note.sql` —— Flyway 报「同一版本号存在多个迁移」，
  新实例无法启动（`/infra-mcp` 000）。本批把本仓迁移改为 **V22** 后重新构建发版。
  教训：迁移版本号必须从目录里「当前最大版本 + 1」取，不能凭记忆写。

### 新增/修复（2.0.144 per-key 命名空间作用域真正下推 + related 回包有界 · 2026-11-25）

- **`infra_connections.list` 旁路 per-key 命名空间作用域（P0）**：投影表
  `infra_connection_search_doc` 没有 namespace 列 → 分页 SQL 无法下推，
  `applyConnectionNamespaceScope` 写进 query 后被静默忽略。生产实测：key 圈定
  qa/uat/intl-qa/qa-spider 后 list 仍返全量 329（生产行 35、production=115）。
  修法：V21 迁移补列（lower(coalesce(namespace_id, namespace_name)) + 表达式索引 +
  存量回填）、投影 upsert 写入、`PUSHED_DOWN_FILTER_COLUMNS` 接管 namespaces；
  同时把它从「不支持下推」清单移除（两条守卫测试会校验两清单不相交、索引与谓词同形）。
- **`related` 回包无上限（P1）**：214 条连接合计 273MB、单条大库连接数千资源。
  新增 `limit`（默认 200/上限 500）+ `resourcesTotal` + `resourcesTruncated`，
  inputSchema 同步声明（四同步契约）。
- Java 4607/0。

### 新增/修复（2.0.143 `related` 资源反查判权修正 · 2026-11-25）

- **`infra_connections.related` 的资源反查在生产恒为空**：服务内部用
  `securityContext.currentUser()` 判「有没有资源读权限」，而 MCP 请求没有 HTTP 会话，
  `currentUser()` 恒 null → 214 条测试连接全部 `resourceCount=-1`（实测）。
  新增重载 `relatedResources(connectionId, allowResourceDetails)`：判权交给调用方；
  MCP 走 principal 权限（同一口径），REST 侧仍走无参重载，行为不变。
- 契约测试改为**证明走两参重载**（单参返 null、两参返数据），防止回退。
- Java 4607/0。

### 新增/修复（2.0.142 MCP 连接→资源反查 `related` · 2026-11-25）

- **页面有「同源资源」而 MCP 没有**：`GET /connections/{id}/related-resources` 早就存在，
  但 Agent 侧无法回答「这条连接到底生成了哪些资源、由哪份配置定义」。新增只读动作
  `infra_connections.related`（`connectionId`），回 `resources[]`（resourceKey/逻辑名/
  产品/环境/位置数）+ `configs[]`（namespaceId/group/dataId/格式/环境）。
- **两种「不可得」不折成 0 条**：key 无资源读权限 → `resourceAccessible=false` 且
  `resourceCount=-1`；反查服务未装配 → `relationAvailable=false` + `note`。
  「看不见」和「真的没有」必须分开，否则排障会被引到错误方向。
- 契约：`McpConnectionRelatedActionTest` 4/4（缺 connectionId、无资源权、未装配、正常）；
  精确动作集与 docs 速查表同步（两处声明同改，此前只改一处导致契约红）。

### 新增/修复（2.0.141 stdio 桥/EXE 退出崩溃 · 2026-11-25）

- **Windows EXE 模式退出即崩溃**：MCP 客户端关 stdin 后，桥调 `process.exit(0)`，
  与 undici keep-alive 套接字的收尾撞车，触发 libuv 断言
  `Assertion failed: !(handle->flags & UV_HANDLE_CLOSING), file src\win\async.c, line 76`。
  用户看到的是一闪而过的崩溃而不是「正常结束」。修法两条：① 桥的 HTTP 请求改
  `connection: close`（stdio 桥调用频率低，复用收益远小于风险）；
  ② 退出改为「事件循环自然排空 + 1.5s unref 兜底」而不是硬 `process.exit`。
- 端到端实测（不是只看启动）：本地 mock MCP HTTP 服务 + 生产构建的 EXE，
  `initialize` / `tools/list` 都正确回写 stdout，**退出码 0、无断言**；
  node 运行时同路径同样干净退出。桥测试 45/45。

### 新增/修复（2.0.140 消费组面板两查并行 · 2026-11-25）

- **「这个消费组在线吗、滞后多少」生产实测 1848ms**，贴住 2s 软预算：根因是
  `describeConsumerGroups` 与 `listConsumerGroupOffsets` 两次独立 RTT **串行**叠加
  （两者都只要 groupId、互不依赖）。改为并行发起后是 `max(RTT)` 而非 `sum(RTT)`；
  失败仍各自隔离成 null（一个查不到不连坐另一个）。Kafka 相关测试 63/0、Java 4603/0。

### 新增/修复（2.0.139 MCP 服务卡版本诚实化 · 2026-11-25）

- **服务卡 / 管理面板广播的版本是写死的 `2.0.5`**：生产 `GET /infra-mcp` 实测
  `serverInfo.version=2.0.5`，而 starter 实际已是 2.0.138。外部 Agent 靠这个字段
  判断「对方有什么能力」，版本撒谎比不报更糟——它会按旧能力清单规划。
  现从 jar 清单 `Implementation-Version` 读取（开发期无清单回落 `dev`），
  宿主显式配置仍最高优先；面板 `serverVersion` 与服务卡同源。
- 契约测试钉住「服务卡版本必须等于 `effectiveVersion`，且不得回到写死常量」。
- Java 4603/0。

### 新增/修复（2.0.138 实例卡复制坐标 + 页面请求可取消补全 · 2026-11-25）

- **实例卡新增「复制坐标」**（名称 · 实例 ID · 端点）：用户最常问的一句是「这个表在
  哪个实例，链接发我」。走全站 manualCopy 兜底链（HTTP 非安全上下文嵌 iframe 下
  `navigator.clipboard` 不存在，裸 `writeText` 是静默无操作）；悬停/聚焦才显，
  触屏（`hover:none`）恒显。
- **POST 形态的读查询此前不享受「换页即断」**：连接列表与资源检索因筛选维度×值集合
  超 URL 长度改用 POST body，但导航中断只挂了 GET——这两条最重的查询换页后仍在跑。
  新增 `readOnlyPost` 显式 opt-in（写请求绝不可标记）。
- 门禁：`verify:instances` 11→13（复制动作 + 可见回执）、`verify:load-budget` 29→33
  （实例视图三步 + 资源详情「表结构」Tab）；回归 quotehub 31/31、breakpoints 111/111。

### 新增/修复（2.0.137 数组筛选兼容 · 2026-11-25）

- **2.0.136 的 REST 白名单会误拒前端自己的数组筛选**：axios 1.x 默认把数组序列化为
  `productTypes[]=A&productTypes[]=B`，Spring `@RequestParam Map` 保留方括号键名
  （MockMvc 实测确认值仍能绑进 DTO）。白名单现同时接受 `productTypes[]`/`environments[]`，
  并加真实 MVC 绑定测试钉住「方括号形式必须 200 且值真的进 DTO」。

### 新增/修复（2.0.136 实例筛选参数 fail-closed · 2026-11-25）

- **REST `GET /connections/instances` 的未知 query 参数此前被静默忽略**：`@JsonAnySetter`
  只作用于 JSON body，GET 的 query 由 Spring `@RequestParam Map` 绑定、根本不过 Jackson。
  生产实测 `bogusField=1` 仍返回 200 + 全量数据——拼错的筛选会让调用方把全量当「筛选后」。
  现返回 400 + `INVALID_REQUEST`，并在报文里点出非法参数名。
- **MCP `infra_connections.instances` 参数名拼错此前也被静默忽略**：补进统一
  `KNOWN_ARGUMENTS` 白名单（与 list 同一条 fail-fast 判例），错误报文列出五个合法参数。
- **MCP `instances` 显式 `pageSize>100` 未收敛**（`Math.min` 只包了默认值）：现无论
  显式还是缺省都钳到 100，避免「传 500 只回 100 条」的静默偏差。
- 新增真实端点测试 `ConnectionInstancesEndpointTest`（不是 DTO 反序列化副本测试）与
  MCP 契约三例；Java 4601/0。

### 新增/修复（2.0.135 实例聚合接入 MCP · 2026-11-25）

- **`infra_connections.instances`**（只读）：与页面同一能力——按 (productType, instanceId)
  去重成实例，每个实例带该下全部配置条目；关键字/产品/环境筛选与分页；回包同时给
  `total`（实例组数）与 `totalConnections`（配置条目数）。per-key 命名空间/环境作用域
  走**下推**（两个数都是作用域内口径），每行仍过 `credentialPolicy.applyTo`——
  换视图不放宽凭据坐标。未标 instanceId 的行各自成组并标 `unassigned`。
- 契约测试 `McpConnectionInstancesActionTest` 钉住动作登记；既有「精确动作集」契约同步。

### 新增/修复（2.0.134 连接中心「实例聚合」视图 · 2026-11-25）

- **连接中心新增「实例聚合」视图**（页内分段切换，非新顶级页）：按
  `(productType, instanceId)` 去重成物理实例行，行内展开可见该实例下**全部附属连接
  配置**（dataId / 命名空间 / 分组 / 环境 / 健康），每条可直接打开既有详情抽屉或跳
  配置中心（复用 `buildConfigCenterUrl` + 宿主 postMessage 双轨）。检索命中实例名、
  端点、dataId、命名空间、连接 id；产品/环境多选筛选；分页前同时给出「N 个实例 /
  M 条连接配置」两个粒度。
- **未标注实例不合并**：来源没给 instanceId 的行各自成组并带「未标注实例」后缀，
  绝不把不能证明同源的行折进一个假实例（后端分组器有 7 条单测钉住）。
- 后端 `GET /api/infrastructure/connections/instances`（`infra:connection:view` 权限），
  与列表共用同一份 L1 快照与 coordinated 锁——不会看到半新半旧的快照。
- 门禁 `verify:instances` **11/11**：真实鼠标切视图、卡片渲染、两粒度汇总、展开子行、
  子行详情开抽屉、无命中空态与清筛选恢复、390 整页无横向溢出；探针两处自证
  （CDP 返回 DOM 节点恒假、antd 中文两字间自动插空格）。

### 新增/修复（2.0.133 页头密度收口 · 2026-11-25）

- **平板/手机页头再收 10–43px**：641–1100 档页头上下内边距 16/12→10/8；≤640 档
  身份条改**单行**（标题保底、动作簇吃剩余宽度横滑），不再让动作独占第二行。
  实测六页页头：768 档 73–92 → 52–59；1024 档 69–73 → 52–59；390 档 67–100 → 47–57。
- **资源中心概览 chips 不再折行占高**：平板档 aside 保持一行，chips 在自身窗口
  横滑（细滚动条可见，内容可滚非硬裁；契约「折行或可滚」）；768 页头 92→52。
- **平台链接页头搜索框 44→34px**，≤640 与「+」同排；另修 antd `Space` 的 `wrap`
  prop 内联样式把「+」挤到第二行、搜索项 211px 不收縮（页头一度 112px）的问题。
- 门禁：`verify:breakpoints` 由 4 页扩到 **6 页×4 档 = 111/111**（页头 ≤64px、整页
  无横向溢出、表格右缘/负控、抽屉四边与控件命中）；抽屉「可点控件」判据改为只对
  **完整在视口内**的控件要求命中（半截按钮取样点会落到视口外，假红修正）。

### 新增/修复（2.0.131 微信/移动 WebView 基线 · 2026-11-24）

- **微信/iOS 抖动三源收口**：`viewport` 补 `viewport-fit=cover`（此前底部导航的
  `env(safe-area-inset-bottom)` 恒 0）；`html` 锁 `-webkit-text-size-adjust:100%`
  （微信字体放大不再撑破紧凑布局）；窄档可编辑控件 16px（<16px 聚焦会触发 iOS/微信
  自动放大=「点一下整页抖一下」）；去 `-webkit-tap-highlight-color`（安卓点击灰闪）。
  390 实测：viewport 含 cover、text-size-adjust=100%、tap 透明、scrollWidth=clientWidth=390；
  密度 6/6、四档可达 240/240。
- **lint 基线回归 0**：`McpAccessPage` 多余依赖 `notify`（模块级稳定引用）移除。

### 新增/修复（2.0.130 取消回执语义 + 生产真机闭环 · 2026-11-24）

- **在飞取消的回执改为 `REQUEST_CANCELLED`**：生产实测内容扫描（1957ms）进行中按协议取消，
  请求 383ms 即中止（取消真的生效），但回执落成 `INTERNAL_ERROR 服务端内部错误`——旧实现只把
  「工作线程抛 McpException 且已取消」翻成 cancelled。现改为：取消命中时任何底层异常
  （InterruptedException 包装、库内 IllegalStateException）以及 `future.get()` 的
  `CancellationException` 都统一映射 `-32800 REQUEST_CANCELLED`。单测 10/10。
- **生产实例真机闭环（临时只读 key，验完即回收）**：闭环 19/19（连接 329、配置 qa 50 条 71ms、
  来源 308、DBX 42 条、redis 探针、写动作 FORBIDDEN）；取消契约 3/3；测试数据面
  （表 7 列/4 索引/162688 行、qa↔uat 差异 1 行）；在飞取消真机中止 383ms。
- **`verify:host-testdata`**：新增门禁，只选 `environments ⊆ dev/qa/uat` 的资源验证
  表结构/索引/预估行数、消费组、qa↔uat 差异；数据面边界如实 SKIP。

### 新增/修复（2.0.129 MCP 取消契约 + 可行动错误 + 前端体验证据 · 2026-11-24）

- **【P0】异步受理后客户端取消永远 miss**：`notifications/cancelled.params.requestId` 按协议是
  原请求的 **JSON-RPC id**，但服务端在飞表用传输层 UUID 登记——真机日志
  `[mcp-cancelled] requestId=… hit=false inFlight=1`，任务照跑。现改为按 JSON-RPC id 登记
  （`tools/call` 与 `resources/read` 同判例）；取消同时把任务状态落 `CANCELLED`（终态不可被
  后到的成功/失败覆盖）；任务完成即释放在飞登记（异步任务不再把取消表变垃圾场）。
  `McpCancellationTest` 9/9，MCP 包 32 类 465/0。
- **数据面来源未启用改为可行动错误**：此前只回 `SOURCE_DISABLED: The infrastructure source is
  disabled`，agent 会误判 resourceKey 错/资源不存在。现在保留域码，同时说明 `locations[]` /
  `consoleLink` 仍能回答「在哪个实例/去哪看」，并点名宿主侧
  `infrastructure.nacos-sources / credential-domains`。
- **quotehub 头部常驻当前版本**：此前版本面板只在有新版本时出现，用户看不出「升没升」。
  管理台头部现常驻 `v<构建号>` 徽标（有升级面板时不重复），title 说明构建号来源。
- **体验门禁（本机实测）**：抖动 `verify:jitter` 全绿（390 静置零位移；1440→390→1440
  往返表格起点漂移 **0px**；概览开合可逆 **0px**）；`verify:load-budget` **29/29 ≤2s**
  （六页首屏 282–471ms，关键交互 1–204ms）；`verify:quotehub-embed` **26/26**（606 宿主内
  各页 389–495ms 就绪、无页面级滚动、宿主 606↔720 往返 tableTop 235→235→235）。

### 新增/修复（2.0.128 DBX 导出端点形态补强 + MCP 错误码/探针闭环 · 2026-11-24）

- **DBX 一键导入：端点解析按真实目录形态回退**。此前只认 `host`+`port` 两个键，
  真实 329 条连接里 **146 条**被误判「端点不可见」跳过（Kafka 只有 `bootstrap.servers`、
  RocketMQ 只有 `namesrvaddr`、ES 只有 `uris`、MySQL/PG 的 `host` 是 `host:port` 合一体
  或只有 `roHost`）。现按 `host`(+port) → `endpointHost` → `roHost` → `bootstrap.servers`/
  `namesrvaddr` → `uris`/`url`/`endpoint` 逐级回退，缺端口按产品默认端口兜底；
  MQ 的完整 broker 列表整串进 `external_config.extra`。**同一宿主实测：导出 11 → 42 条**
  （mysql 11 / postgres 6 / redis 9 / mq 11 / elasticsearch 3 / milvus 2），
  跳过 164 → 18（只剩 CANAL/DINGTALK/KETTLEPACK/ORACLE/OSS/SQLSERVER/RabbitMQ 等真不支持的），
  生产行仍按无票据省略（`omittedProduction=115`），文件无任何密码。
- **MCP `infra_resources.get` 错误码对齐契约**：service 对「查无此键」是抛
  `RESOURCE_NOT_FOUND` 域异常，get 分支此前直通调用 → 落兜底 **-32603 BIZ_ERROR**，
  与工具描述（-32602）和面板族五个动作不一致。现接入同一 `catalogToRpc` 翻译层：
  404 → **-32602**（带「先 search 取正确 resourceKey」的可行动文案），403 → -32003。
- **Redis key 探针的环境门补强**：此前只看 Nacos 数据面登记元数据——宿主未启用
  `nacos-data-plane-instances` 时恒 `POLICY_BLOCKED`，用户问「这个 redis-key 在哪个环境存在」
  能力形同虚设。现回退顺序：登记元数据 → L1 可发布快照的连接行 environment →
  持久快照同字段 → 都没有才 fail-closed；空白/未知环境仍拒绝。只读契约不变
  （EXISTS/TYPE/TTL，绝不读值）。
- **连接快照启动预热**：冷启动后第一次 `/connections` 列表实测 2.08–2.6s（DB 快照装载 +
  来源状态），超出 2s 预算；新增 `InfrastructureConnectionStartupWarmup` 在
  `ApplicationReadyEvent` 后守护线程预热一次（失败只记 debug）。宿主实测预热日志
  `连接快照已预热 3673ms`，**首个 MCP list 调用 197ms**（此前 2.6s→异步续传）。
- **宿主真实数据面复核**：宿主登记 QA/UAT 两个数据面定位 + `regions=cn-shanghai` 后，
  `infra_resources.search("quickfix datafeed")` 经 quotehub MCP 命中 UAT
  `kite_quickfix_datafeed_origin`（TOPIC，225ms）——用户实报「资源在库里搜不到」的
  链路已在真实目录上验证通。
- **宿主 MCP 能力闭环门禁扩到用户问题清单**（`verify-host-mcp-closure`）：
  新增 DBX 载荷（42 条/无密码/生产省略计数）、`resourceKey` 不存在 = -32602、
  资源来源 200、同步调用 ≤2s（最慢 1265ms）、异步续传单列；宿主实测
  **20/20 通过（SKIP 1）**——SKIP 为「该来源未在宿主 nacos-sources 注册」的 Redis
  单键探活（解析门 fail-closed，属宿主登记配置不是能力缺失）。
- **多实例投影版本漂移自愈（连接中心「空了」的根因）**：连接投影按 `snapshot_version`
  过滤；另一实例发布新快照并重写投影后，本实例 L1 仍持旧版本 → 旧版本查投影恒 0 行
  （实测 QA 库已发布 329 行、本机列表 0，直到 L1 过期 5 分钟才自愈）。`list` 在
  「空结果 + 持久快照版本不同」时立即从已发布快照重载并按新版本重查（一次 header 读，
  仅异常态）；新增单测 `listReloadsNewerPublishedSnapshotWhenProjectionVersionIsStale`
  （服务类 **88/88**）。
- **资源位置/分区真机可答**：`infra_resources.get` 返回 UAT TOPIC 的 **19 个位置**
  （environment/instanceId/instanceName/namespaceId/group/dataId/connectionId），
  `locations[].safeAttributes` 带 `partitionCount=1`、`replicaCount=3`——「在哪、分区几个」
  无需连实时中间件即可回答；门禁新增两条断言后 **19/19（SKIP 1）**，最慢 591ms。
- **INSPECT_METADATA 提示词纠偏**：「在哪个实例」改用 `locations[]`；写明 console-link
  仅 ALIYUN 资源目录 / SELF_HOSTED 集群有直链，Nacos 解析资源没有直链。
- **「实例链接」全链打通（Nacos 资源无厂商模板的老大难）**：`console-link` 在宿主配置
  `infrastructure.console-base-url` 时返回**本控制台资源详情深链**
  （…/index.html#/resource-locator?resourceKey=…）；前端 ResourceLocatorPage 新增
  `?resourceKey=` 深链（URL 噪音白名单，非法不打开）。同时把服务层 `consoleLink` 的权限
  从「view+config」纠正为契约声明的**仅 view**（真机 view-only key 此前恒 SCOPE_FORBIDDEN）。
  真机深链 **466ms** 打开抽屉、**723ms** 出详情，非法键不打开；宿主闭环 **20/20（SKIP 1）**。
- **版本**：`2.0.128.RELEASE`（quotehub 宿主依赖同步；README/QUICKSTART 同步）。

### 新增/修复（v3.36 关键词多重 LIKE + 生产只读观测在宿主开启 · 2026-11-24）

- **资源/连接检索：包含模式 = 多重 LIKE**（用户令「像 SQL 编辑器补全，iss_rate 要能搜到 iss_fee_rate」）。
  空格 / `_` / `-` 一律作词分隔，每词子串 `ILIKE '%词%'` 并 AND；`-` 不再是 BM25 否定前缀
  （用户实报按 `-quickfix_datafeed_origin-bak` 搜出 0 行、资源却在库里）。`glob`/`regex`/`~` 三分支保留。
  排序随之落确定性 `display_name asc`。资源搜索框常驻提示「多词空格分隔，全部命中」。
- **多重 LIKE 的规模护栏**：新增 `InfrastructureSearchLikeIndexAdvisor`——启动期按
  `pg_class.reltuples` 估算投影行数，≥20 万且 `search_text` 缺 trgm GIN 时打**可执行 DDL** WARN
  （含 `CREATE EXTENSION pg_trgm` 与 `CREATE INDEX CONCURRENTLY ... gin_trgm_ops`），
  大表不在启动事务内建；探针失败一律不阻断启动。真机日志实测：
  `资源检索投影估算 48000 行（< 200000），多重 LIKE 顺序扫在 2s 预算内`。
- **真实投影表实测（QA schema，只读）**：`infra_resource_search_doc` **47,999 行**；
  双词 `quickfix`+`datafeed` 命中 **7 行**、**37ms**，四词 count **32ms**；`pg_trgm` 已装、
  尚无 trgm 索引（当前规模顺序扫在 2s 内，百万级建议 DBA 预建 GIN）。
  投影里确有 `TOPIC | kite_quickfix_datafeed_origin`（uat）——证明**资源已生成、旧语义搜不到**；
  用户所指消费组尾部名在 QA 不存在，需生产只读观测 + 重扫后入目录。
- **调度判据钉死**：`ScanPolicyTests` 新增 2 例——生产观测含 KAFKA → 请求 TOPIC+CONSUMER_GROUP；
  观测白名单只列 MYSQL 时 KAFKA 不得进生产（负控）。
- **MCP 2s 预算取证**：`verify-host-mcp-closure` 每次调用计时并断言 ≤2000ms（最慢连接列表
  329 条=1200ms，资源检索 259ms），**13/13**。
- **发布到 quotehub 并以其 MCP 验闭环**：宿主（commit 34a277a6 产物）产物指纹 11 标记全中、
  会话闸门 401/401；`verify-host-mcp-closure` **12/12**——tools/list 6 工具、会话回显、
  连接列表 total=329、资源检索链路可读、配置命名空间可读、写动作被拒（allow-write=false）、
  prompts 可读。本机宿主 yml 未登记 aliyun/nacos 来源（sources=0），故资源为空是
  「环境未登记」而非检索失效；用户运行实例 3.3 万资源在旧语义下按 `-词` 检索 0 命中，即本次修复面。
- **会话闸门判据修正**：只认 Network.responseReceived 会在共享页被并行会话占用时漏收事件；
  改为自建 CDP 目标 + 「请求已发出（requestWillBeSent）」+ 响应必须 401/403 两层判据。
- **生产只读观测**：starter 仍默认关且名单空=不观测（fail-closed，公共库不替宿主决定）；
  **quotehub 宿主默认开**并把 13 个只读产品列白名单——topic/消费组/索引/表在生产也会生成资源。
  生产写仍由 MCP 生产护栏 / 资源策略写分支 / 写凭证不导出三道门硬禁，与本开关无关。

### 新增/修复（v3.35 页面长请求取消出口 + 环境维度可见 · 2026-11-24）

- **页面显示当前版本**（用户：「quotehub 页面没显示当前版本，不知道升级没」）：左轨底新增
  `v2.0.125` 徽标，版本来自 **starter pom 构建期注入**（不是 console/package.json，避免两套
  版本漂移），完整版本 + 构建时刻在 title；收起档（58px）自动隐藏。`verify:quotehub` 增断言
  （626 宿主内徽标 `vX.Y.Z` 且 title 含 `.RELEASE` 与「构建于」）→ **26/26**。
- **换页即中断在飞读请求**：request 实例给未自带 signal 的 GET 挂导航信号，`hashchange/popstate`
  换页即 abort（写请求不自动掐）；两处裸 axios（连接导出 POST、DBX 导出 GET）显式回退同一信号；
  取消错误改为**静默**不弹「已取消」，并带 `cancelled` 标记供调用方让位。真机门禁 `verify:cancel`
  扩到 **14/14**：慢导出途中切页 → XHR 真 abort、服务端观测到断连、不误报「操作未能完成」。
- **页面长请求可取消**：配置内容全量扫描（最长 60s）在扫描态新增「取消检索」——点击即
  abort 连接，面板落「已取消检索」并给「重新检索」，不再只能等或切走页面。取消与失败
  分两条呈现（不误报成扫描失败），新一轮检索自动清掉取消态。真机门禁 `npm run verify:cancel`
  **9/9**：预览把该端点延迟 5s，断言服务端观测到连接关闭 ×2（真断连而非换文案）、
  重新检索真的再发、取消不上屏半截结果。
- **密钥环境限定可见**：`scopeNarrowingSummary` 增第四参 environments，检查器概览 /
  管理动作行 / 审计徽标三处可见这把 key 被限定在哪些环境；审计徽标由含糊的「已收窄」
  改为报清维度（字段 / ns / 环境）。
- **门禁环境隔离**：`verify:dbx` / `verify:mcp-export-token` / `verify:quotehub` / 2s 预算 /
  CLS / 偏好 / 抖动七个门禁改**自建 CDP target**——共享页面会被并行会话导航或注入失败态
  脚本（劫持 fetch/XHR），实测造成 5/6、8 项假红，且让「无权限入口不渲染」负控**假通过**。
  现在负控先验页面健康（page-panel 在、无「操作权限加载失败/模拟后端不可用」）再判缺席。
- **quotehub 606 嵌入验收扩到六页**：`verify:quotehub` 7 → **25/25**——连接页之外五页
  （资源/平台链接/接入与规则/服务配置/MCP）在同一 1440×606 iframe 里按真实 hash 换页，
  每页判 2s 就绪、无页面级滚动、首件内容在视口内（实测就绪 0–494ms、首件 top 127–299px）。
  门禁改自建 CDP target（共享页面会被并行会话的失败态注入污染成「模拟后端不可用」）。

### 修复（v3.31 交互缺陷全面收口 + 检索投影存储损坏自愈 · 2026-11-24）

用户逐项点名的六类交互缺陷，全部按「先量后改」修完并有像素证据（CDP 实测 1500/1600 宽）：

- **弹层不跟触发器**：配置中心命名空间/分组下拉曾把弹层钉在 `trigger.parentElement`，
  父级非定位元素 → 弹层跑到页头左侧盖住读数带（实测 x=22 vs 触发器 x=440）。
  改回 antd 视口定位，实测弹层 x=232 与触发器同左、贴下沿。
- **左侧栏无法折叠**：左轨新增折叠档（208px ↔ 58px 图标档），底部一键切换并跨会话记忆
  （`infra.spine.collapsed.v1`）；实测 208→58、标签 display:none、刷新保持。
- **展开/收起按钮偏移**：MCP 信号链开关原分居页头右簇（收起态）与链尾（展开态）两处，
  窄档还与「客户端接入」重叠；现两态常驻同一行容器、同一右缘、同一 y（实测两态
  均 x=1482/y=60）。
- **状态按钮位置漂移**：配置中心格式轨原本 `justify-self:end` + 变宽子项，每行胶囊起位
  不同（实测 1060/1118/1067 三值）；改为固定三槽后六行全部 x=1098。
- **类列表格式不对齐**：结构预览字段行、连接声明清单动作、MCP 参数/动作两张三列表
  分别改为固定列轨（实测跨行同列同位：params 20/150/240，结构 14/220/322/843，
  来源清单动作右缘一致）。
- **表格伸缩方向反人类 / 不作用列表**：拖拽只改表头所在 colgroup，而资源表是「表头表 +
  表体表」双 table、连接表含测量行——表头变宽而表体不动（实测 th 410 / td 318）。
  改为按 `th.cellIndex` 同列写所有 colgroup，松手清内联宽交回受控 state；
  实测拖拽中 th 与 td 同步（470/470）。

**资源检索报错（线上）**：根因是 PG 存储级损坏（`could not open file … previous segment
is only 211847`、`assertion left == right`，SQLState XX000），时间线早于本轮发布。
新增 `InfrastructureSearchProjectionSelfHealer`：探针失败且只命中**存储损坏特征**时
TRUNCATE 投影表（表与索引重绑新文件）并从逻辑组表全量重灌；默认关闭（宿主显式
`infrastructure.resource-catalog.self-heal-search-projection=true` 启用，quotehub 已启用），
仅 REAL origin、10 分钟冷却、失败只记日志不上抛。连接抖动/语句超时/权限错误一律不触发
（6 条单测锁定判据面）。

**测试**：后端全量 **4559 / 0 / 0**（含并行会话的生产导出授权 3 组测试）；console
**2513 / 0 失败**；类型检查 0 错。5 条旧契约按新裁决重写并写明理由（左轨类名模板、
信号链开关同容器、三列表第二轨禁 auto、样式行数基线 10780→10880）。

### 修复（v3.34 MCP 审计页陈旧响应串号 · 2026-11-24）

用户要求「所有请求都要能取消」。连接/资源列表早已由 `useServerPagination` 取消前序请求，
但 **MCP 页三个 loader（总览/台账/留档）没有序号守卫**——在 05 审计页快速切换两个 key 时：

- 先点 A（更慢）再点 B（快）→ A 的响应晚到，把 **B 的调用记录覆盖成 A 的**。
- 数据「串号」且看起来完全正常（有行、有数据、不报错），比白屏更难发现。

修法：三个 loader 各持单调序号，落地前比对（含 loading 位）；不等于当前序号整段丢弃。
**门禁 `npm run verify:stale-guard` 3/3**：预览站让 A 的 `/keys/calls` 延迟 1.5s，
真点两次下拉切换，断言「竞态确实形成（慢请求结束更晚）」+「表里不出现旧 key 行」。
**负控已跑**：同一门禁跑改前版本 → `hasOpsBot=true` 红（确认缺陷真实存在、守卫真的会咬）。

### 新增（v3.33 MCP 面板「生产导出令牌」入口 + DBX 类型覆盖实证 · 2026-11-24）

- **面板入口**：MCP 04 密钥台账卡头新增「生产导出令牌」按钮（仅超管权限可见）。
  点击走 OAuth 两步换 `audience=mcp` 的一次性令牌（120s，用掉即失效），页面显示一次并
  明说「它不是 MCP key」「导出不含密码」。此前该能力只存在于 API，超管在页面上做不了。
- **门禁** `npm run verify:mcp-export-token` **6/6**：入口可见 → 真点击 → 明文出现 →
  三条免责说明 → **真负控**（另起预览实例去掉该权限，入口不渲染）。
  预览侧新增 `FLAT_PREVIEW_DENY_EXPORT_PROD=1` 负控开关（默认行为不变）。
- **DBX 类型覆盖实证（0.6.73，隔离数据目录）**：导出器产出的 8 种 `db_type`
  （mysql/postgres/redis/elasticsearch/nacos/milvus + mq×2）逐类导入并读回成功；
  RabbitMQ/RDS/POLARDB 仍如实进 `skipped[]`。

### 修复（v3.32 MCP 提示词补齐生产导出授权语义 · 2026-11-24）

新能力上线后提示词仍是旧话术——AI 会把「生产写硬禁」误推广成「拿不到生产坐标」，
这正是本仓已判过两次的「文档说谎」类缺陷（分区数走错端点 / 生产探活误称 BLOCKED）。

- 新增提示词 `infra_export_connections_to_dbx`（`prompts/list` 6 → 7）：讲清导出**不是写**、
  文件**永不含密码**、生产行标 `read_only`（DBX 写入被 `CONNECTION_READ_ONLY` 拦）、
  三层限制（超管权限 / `allowed-cidrs` / RSA 签名）、两条路径（浏览器 OAuth 一次点击 /
  机器 `dbx-partner-pull.mjs`）、MCP 侧默认只出测试域与 `exportToken` 用法、
  `scope=non-production` 免授权。
- `infra_production_change_risk` 前置分流：只读导出（如 `dbx-config`）指向上述提示词，
  不再一律给「代码层硬禁」；写动作结论不变。
- 测试：`McpPromptCapabilityParityTest` 新增 2 例（导出提示词的 6 条必说事实 + 生产风险分流），
  `McpProtocolSurfaceTest` / `McpEndpointTests` 的条数断言 6 → 7 并写明演进原因。后端 4565/0。

### 新增（v3.31 指定机器一键拉取生产配置 · 2026-11-24）

用户诉求：「某台机器拿生产配置，导入它自己的 DBX，配好生产只读，限制人群、限制机器」。

- **机器侧脚本** `console/scripts/dbx-partner-pull.mjs`（零依赖）：读本机私钥 → 按
  `METHOD
PATH?QUERY
TIMESTAMP
NONCE
sha256(body)` 签名 → GET 导出 → 落盘；
  403 报文原样带出（「缺哪一层」直接可读）。
- **门禁** `npm run verify:dbx-partner` **7/7**（不出网，自起验签对端）：签名导出落盘、
  生产只读三件套、文件无密码、**错机器拒**、**重放拒**、**时间戳超容差拒**、仅测试域省略数。
- **真机闭环（DBX 0.6.73）**：门禁产物导入 DBX → 列表读回 `read_only/is_production/badge`、
  密码空 → `dbx-mcp 0.4.144` 对该连接 INSERT → `CONNECTION_READ_ONLY` 拦截。
- 签名串单一构造点（`canonicalString`），服务器侧 `ProductionExportPartnerKeyTest` 钉同一格式。

### 新增（v3.31 MCP 密钥「一键环境标识」· 2026-11-24）

用户点名：MCP 连接暴露要能一键标环境。落地为 API-key 的环境作用域——签发/编辑面板新增
「环境标识」tags（留空 = 不限制，填 qa/uat 即生效）：

- **模型/存储**：`McpKeyRecord.environments` + `McpKeySpec.environments`；JDBC 幂等补列
  `environments TEXT`（判例同 namespaces/field_allowlist，旧表自动补，null 保持
  「不限制」而非第二态）。
- **校验**：空白项 400（静默丢弃会造成「以为圈了 qa」的作用域错觉）；去重保序 + 小写归一
  （与 `EnvironmentDomains` 的大小写不敏感同向）。
- **下推**：`McpToolInvoker` 新增 `applyConnectionEnvironmentScope`，与 namespaces 同判例
  ——写进 `query.environments` 由服务端 WHERE 过滤，**下推不后滤**（total 同口径）；
  调用方显式环境与 key 作用域求交，空交集如实下推空集。
- **口径纪律**：该字段**只收窄可见面**。生产环境即使列入，写/生产导出仍另需超管权限；
  面板文案如实写明「只收窄可见范围，放不开任何写能力」。
- **回显与审计**：`redacted()` 回显 `environments`（否则用户不知道这把 key 圈了什么）；
  create/update/rotate 审计快照带 `env=[..]`。
- **测试**：`McpKeyServiceTest` 新增签发归一/回显/清空/空白 400 一例（36/36）；
  前端契约 4 条（类型/表单/载荷三处齐、勾了不落空、编辑不丢作用域、文案不吹牛）。

### 新增（v3.30 生产导出授权：超管 + 同网段 + RSA + OAuth · 2026-11-24）

用户点名：能拿到 DBX 生产导出配置的入口必须收紧。含生产行的导出现在要过三层，
测试域导出不受影响（`?scope=non-production`，载荷 `omittedProduction` 如实计数）：

- **权限**：新增 `infra:connection:export-production`（只授超管；starter 消费权限串 12→13）。
  没有它，`GET /connections/dbx-config` 在载荷含生产/未标环境行时一律 403。
- **网段**：`infrastructure.connection-export.allowed-cidrs`（空 = 全拒，fail-closed；
  默认用直连地址，不采信可伪造的 XFF，除非显式 `trust-forwarded-for=true`）。
- **RSA（机器调用方）**：`require-signature=true` 时必须带
  `X-Infra-Export-Key/Timestamp/Nonce/Signature`（SHA256withRSA，canonical 含
  method/path/query/timestamp/nonce/body-sha256；时间戳容差 + nonce 去重）。
  本机为指定服务器签发密钥对（`POST /dbx-config/partners`，私钥只回一次、本机只存公钥）。
- **OAuth（浏览器体验）**：控制台仍是一次点击——试全量 → 403 `EXPORT_TICKET_REQUIRED` →
  `authorize`（超管 + 网段）拿 code（60s 一次性）→ `token`（120s 一次性，绑用户 + IP）→
  带 `X-Infra-Export-Token` 重试；`GET /dbx-config/authorization` 回逐条要求，
  缺哪层说哪层。下拉新增「DBX 连接配置（仅测试环境）」显式降级入口。
- **MCP**：`infra_connections.dbx-config` 默认只导出测试域行（`omittedProduction` + 可行动
  `note`）。生产坐标需 key 含超管权限，且宿主显式 `allow-mcp-production-export=true`
  或传入控制台签发的 `exportToken`（audience=mcp，120s 一次性）。工具 schema 同步声明该参数。
- **本机复验（DBX 0.6.73 真实包）**：用产品导出代码生成样例 → `dbx-web 0.6.73`
  （官方 SHA-256 校验）导入 → 列表/数据库读回 read_only/is_production/徽标、密码空、
  `connection_secrets` 0 行 → `dbx-mcp 0.4.144` 执行 INSERT 被 `CONNECTION_READ_ONLY`
  拦截；同层负控（同库型仅去掉 read_only）不再报只读而走连接层（MySQL 连接超时）——
  证明拦截由导出标记驱动。DBX 前端源码 `im()` 确认原生识别 `format:"dbx-config"`。
- **测试**：`ProductionExportGuardTest` 8/8（权限/网段/验签/过期/重放/code 绑定/audience）、
  `ProductionExportEndpointTest` 6/6（403 分层、OAuth 直通、仅测试域、RSA 直签）、
  MCP 侧 3 例（默认省略生产、票据解锁、无超管权限不放行）、前端契约 4 条。

### 修复（v3.29 三中心「刷新不出最新同步结果」· 2026-11-24）

用户实报：连接中心 / 资源中心 / 配置中心的刷新动作拿不到最新同步结果。逐层核实后
不是「同步没跑」，而是**刷新动作被三层缓存静默挡回**，按中心分别修复：

- **资源中心（主根因）**：手动刷新此前走协调器普通扫描，30 分钟「批次复用」TTL 内
  直接返回上轮 SUCCESS 批次、根本不重扫；DB/ES 扫描器的结构签名跳过（默认 1800s）
  再省掉一轮重枚举；KPI/分布/矩阵/审计聚合还有 60s 缓存不随刷新失效。
  现在：`markManualRefresh` 一次性令牌 → 下一次该源扫描穿透批次复用与扫描器跳过缓存
  （按 sourceKey 消费，与执行线程无关；调度节拍继续复用，省成本不受影响）；
  `refresh` / `refresh-single` / `refresh-all` 前后清空全部派生聚合。
  `refresh-all` 改走 `scanConfiguredSourcesForced()`（此前是调度器普通扫描，等于什么都没做）。
- **配置中心**：条数与分组索引都有服务端 60s 缓存，刷新按钮此前无穿透手段。
  `GET /config-center/namespace-counts?refresh=true` 与 `GET /config-center/groups?refresh=true`
  跳过缓存；页面「刷新」同时重置计数补齐链并按新数据重取（含跨命名空间分组索引）。
- **连接中心**：连接刷新本身走实时发现（无缓存），但其关联资源计数依赖扫描落库——
  随资源中心「真重扫」一并恢复更新。
- **测试**：新增 `forcedScanBypassesBatchReuseWhileSchedulerKeepsReusing`
  （显式 1800s 复用窗口下，调度扫描仍复用、手动令牌必须重扫且写回新鲜批次）、
  `manualRefreshBypassesStructureSkipCache`（DB 扫描器签名未变也必须重枚举列/索引）、
  `refreshFlagBypassesCountCacheWhileNormalReadReusesIt`（配置中心普通读吃缓存、
  refresh=true 穿透）。定向回归：定位服务 188 / 协调器 39 / DB 扫描器 85 / 配置中心读 16 全绿。


### 新增（v3.27 DBX 一键导入配置导出 · 2026-11-24）

- **连接中心 → 「导出」下拉 → DBX 连接配置（全部连接）**：生成 DBX 原生可直导的
  `{format:"dbx-config"}` 文件（`GET /api/infrastructure/connections/dbx-config`，
  `infra:connection:view`、attachment、noStore）。
- **MCP 侧同能力（只读）**：`infra_connections` 新增 `dbx-config` 动作（与 REST 同一导出器；
  行按当前 key 的 credentialPolicy 同款裁剪；invoker 单测 2 例：合并/只读/无密码 + 缺权限拒绝）。
- **语义**：按 `db_type+host+port+database` 去重并合并环境标签（`[PROD/TEST] 名称`）；
  显式生产标签 → `read_only + is_production + production_badge_scope`；未标环境按只读兜底
  但不冒充生产；TEST/staging 不误标；**密码恒空 + save_password:false**；
  RDS/POLARDB 泛称、RabbitMQ 缺管理端口、端点不可见等进 `skipped[]` 并说明理由；
  KAFKA/ROCKETMQ 走 DBX `mq + external_config`。
- **真机验证（本机）**：用产品导出代码生成样例 → `dbx-web 0.6.72` 导入 → 列表/DB 存储
  读回 read_only/is_production/badge、secrets 0 行 → `@dbx-app/mcp-server 0.4.145`
  （web 模式）`dbx_list_connections` 可见、对只读连接 INSERT 被 `CONNECTION_READ_ONLY`
  拦截；同层负控（同库型仅去掉 read_only）不报只读而走连接层——证明拦截由导出标记驱动。
  记录见 `infrastructure-spring-boot-starter/docs/DBX-IMPORT.md`。
- **测试**：`InfrastructureDbxConfigExporterTest` 7/7；demo-host 冒烟新增导出端点检查
  （H2 空目录无来源快照时如实 SKIP，不冒充 PASS）。

### 改进（v3.28 DBX 导出真交互门禁 + 下载撤销修正 · 2026-11-24）

- **`verify:dbx` 新门禁（6 条，真实点击）**：连接页 →「导出」菜单含 DBX 入口 → 点击 →
  `createObjectURL` 收到 Blob → 载荷 `format=dbx-config`/connections/skipped →
  生产连接 `read_only+is_production+徽标` → 全量密码空且 `save_password=false` →
  成功提示含「条数/跳过/导入位置/无密码」。已接进预演（自起 8874 预览）。
- **下载撤销延后到 30s**：CDP 实测 1s 撤销会把「仍在写盘」的下载取消
  （`downloadProgress state=canceled`，receivedBytes 已满但文件未落地）；慢内核/无头同样受益。
- **flat-preview 支持裸文件响应**（`{__file,__filename}`）：与真端点同形，不包 `data` 信封；
  另补 `dbx-config` mock（生产只读 + 空密码 + 1 条跳过）。
- **顺手修两处门禁腐化**：① `docsGuardListContracts` 的 mock 锚点从路径前缀改为
  **精确分支符号**（新增 `/connections/dbx-config` 分支后旧锚点会先命中它→假红）；
  ② 导出 catch 统一走 `wsActionErrorPresentation`（不直出原始 message），并新增
  「DBX 入口在导出菜单里」的契约测试。

### 改进（v3.26 视觉质量与失败态复跑 · 2026-11-24）

- **`verify-visual-quality` 复跑 15/15**：亮/暗六页对比度 0 不达标；1024/1280 无页面横溢、
  读数带不竖排；1600 六页无幽灵横滚。已接进预演（吃 8899 预览，缺预览时显式 SKIP）。
- **`verify-error-state` 复跑 10/10**：六页接口 500 时全部给出重试入口、无卡骨架，
  亮/暗错误态对比度 0 不达标（亮 189 / 暗 185 节点）。它需要 `FLAT_PREVIEW_FAIL=1`
  的 8898 失败态预览，保留手动并在质量清单与脚本索引写明命令。

### 改进（v3.25 两条长期空转的版式门禁重定口径并接进预演 · 2026-11-24）

- **先分清「值变了」还是「设计坏了」**：`verify-typography` / `verify-readout-consistency`
  自 2026-11-15 起没进过 CI 与预演，保持红灯——但它们量的前提已被两轮设计演进改掉：
  扁平化把读数带全局改成 600/display；连接页换成自己的紧凑 KPI 行（16/600）；
  MCP 页统计面是**舞台内** KPI（`.mcp-kpi-value`），不是页级读数带。
- **typography 修正误报**：等宽元素不再计入 tabular 分母（等宽天然定宽，实测 11 条
  红灯全是 `.mcp-rail-no`/`.mcp-step-no`/`<code>` 这类 mono 编号与代码样本）→ 由 82% 升至 **97%**；
  等宽占比上限 15%→25%（排障控制台里端点/命令/ID 是内容），并新增**零容忍**判据
  「散文块不得用等宽」（mcp-note/舞台说明/页头副标题/平台链接副标题，实测 **0** 违规）。
  读数带尾注 `.infra-readout-note` 是设计内的 mono 出处注，不列入散文。
- **readout 重定判据**：六页统计面各取自己的组件类；**band 族四页（资源/平台链接/来源/配置）
  同字号字重行高必须一致**（实测均 20px/600/24px）；六页读数数字全 tabular（6/6）。
- **接进预演**：`preflight-ci.mjs` 的 Chrome 段新增 typography / readout 两步，
  改产品后与 capability 同前提（先重建 dist/demo）。
- **实测**：typography 4/4、readout 3/3；预演步数 16→18。

### 改进（v3.24 交互期 CLS 增加「选中另一个工具」· 2026-11-24）

- **工具目录里换选工具**（右栏 inspector 整块换内容）是高频下一步交互，此前只在加载期
  与「切页签」样例里覆盖。`verify:cls` 增加第五例：深链 `?mcp-tab=tools` 直达工具目录，
  点一条非当前选中的 `.mcp-tool-row`，等工具详情标题出现后量位移。
- **深链形态踩坑记录**：`#/mcp?mcp-tab=tools` 不是合法路由键（壳层会回退连接页），
  参数必须在真实 search（`index.html?mcp-tab=tools#/mcp`）——门禁已按后者拼 URL 并注释。
- **实测**：1440 与 390 两档 **均为 0.000**；交互期合计五例 × 两档全绿。

### 改进（v3.23 `verify:prefs` 补两处折叠状态闭环 · 2026-11-24）

- **「可折叠」也有刷新闭环了**：平台链接读数带（`infra.platform-links.overviewCollapsed.v1`）
  与 MCP 信号链（`infra.mcp.signalCollapsed.v1`）此前只验加载期渲染，没断言
  「点了真收起 → 刷新仍收起 → 可展开回原样」。两处共用 `useChromeCollapse`（存 '1'/'0'），
  默认态还会随视口（<720 高或 ≤640 宽）自动收起且**不落盘**——门禁每段先删键再取基线。
- **实测**：读数格 3→0（stored=1）→ 刷新仍 0 → 展开回 3（stored=0）；信号链
  true→false（stored=1）→ 刷新仍收起 → 展开恢复。`verify:prefs` 合计 **22 条**，连跑两轮幂等。

### 改进（v3.22 `verify:prefs` 补上列宽拖拽闭环 · 2026-11-24）

- **`widths` 载荷此前零断言**：列显隐与密度都有「刷新还在」的门禁，唯独列宽——
  注册表默认宽与用户拖宽在刷新后肉眼难分，失效只表现为「每次都要重拖一遍」。
- **第 ⑤ 组四条**：用 CDP `Input.dispatchMouseEvent` 走**真实**鼠标事件拖表头右缘
  8px 热区（JS 合成 mousedown 不算数）→ 宽度真变（108→228）、`widths` 落盘
  （{"provider":228}）、刷新仍 228、「恢复默认列宽」还原 108 且载荷清空。
- **第 ⑥ 组四条（资源中心）**：它有自己的存储键（`infra.locator.tablePrefs.v1`）与
  自己的虚拟滚动实现（`renderWindow` 消费 density），与连接页两条消费链互不覆盖。
  实测选「紧凑」行高 78→70、写自己的键、刷新仍 70、切回「标准」回 78。
- **`verify:prefs` 合计 16 条**（密度 5 + 列显隐 3 + 列宽 4 + 资源中心 4），全绿。

### 修复（v3.21 交互期 CLS + MCP 换台抖动根因 · 2026-11-24）

- **`verify:cls` 从「加载期」扩到「交互期」**：开连接详情抽屉 / 开资源详情抽屉 /
  切 MCP 页签 / 开合配置概览四类动作，动作前先等连续 3 次采样（≈900ms）计数不变
  再清零，动作后等目标出现 + 静置 600ms 读累计值；超线时打印来源元素
  （tag + class），直接定位是哪块在跳。
- **抓到一个真 bug**：MCP 切「工具目录」报 **CLS 0.142**，来源
  `DIV.mcp-surface-split / P.mcp-note`。注入标记探针证实根因是 `{stage}` 在同一
  位置换树时，React 按位置**复用**了顶层 div（kid0 `mcp-kpi-row→mcp-split`、
  kid1 `mcp-split→mcp-surface-split`）——复用节点换坐标就是用户看到的「点页签
  抖一下」，还会把上一台的焦点/滚动残留带进新台。
- **修法**：舞台子树改为 `key={activeTab}` 强制重建；同一门禁复测
  **0.142 → 0.000**。门禁保持合成 click（不引入 `hadRecentInput` 豁免窗），
  继续能抓「复用位移」这类换台抖动。
- **顺带修掉换台残留**：`.mcp-stage` 是滚动容器、不随子树重建——明细滚到底再切
  「工具目录」会半截起头。换台现在回顶；门禁先滚到底再切页签，1440 实测有 58px
  行程（断言非空转），390 不可滚记 SKIP。
- **实测（两档 1440/390 都测——用户投诉的就是「不同尺寸下交互闪动」）**：连接 0.000 /
  资源 0.000 / MCP 0.000 / 配置概览 0.021（仅 1440，开合本身推一次，属预期且 <0.1；
  390 为 0.000）。负控 `verify:cls-selftest` 仍咬：0.006 → **0.363**。
- **整合预演 16/16 全绿（EXIT=0）**：verify-hooks / console / mcp-parity / mcp-exe /
  reachability / pages-render / cls / density / prefs / jar-contract×3 / demo-host×3 / backend；
  单测 2512（2511 过 / 1 跳过 / 0 失败），typecheck / lint / 死模块守卫零新增，
  原始需求自检 17/17。

### 改进（v3.20 新增加载期 CLS 门禁 · 2026-11-24）

- **「闪动」终于有了量纲**：`verify:jitter` 只测静置后的几何稳定，看不见「骨架 → 真内容」
  那一下上移。新增 `verify:cls`：六页 × 两档（1440/390）冷缓存导航，等首屏就绪再静置 1.2s，
  统计 `layout-shift` 累计值（排除 `hadRecentInput`）。
- **实测**：十二个组合全部 **0.000–0.006**（唯一 0.006 在连接页 KPI 卡），阈值 0.1
  ——说明页面加载期没有可见跳动。
- **负控自证**：`verify:cls-selftest` 注入 600px 外边距，CLS **0.006 → 0.363**
  （证明采集管线与阈值真的会咬）。首版用「prepend 300px div」只换来 +0.052——
  被面板 `overflow:hidden` 与内滚吸收，已改为外边距并记录原因。
- **接进预演**：`preflight-ci.mjs` 的 Chrome 段现跑 cls / density / prefs 三条；
  整合预演 **EXIT=0 全绿**。脚本索引 52 个（0 缺头注释）。
- **验收**：单测 2511/0。

### 修复（v3.19 示例宿主冒烟「全过却崩退」+ 预演接入两条浏览器门禁 · 2026-11-24）

- **`verify-demo-host` 假红根治**：断言 **7/7 全过**，进程却在退出瞬间崩在
  `Assertion failed: !(handle->flags & UV_HANDLE_CLOSING), src\winsync.c`
  ——`SIGKILL` 子进程后**立即** `process.exit()`，撞上 Windows 上 libuv 的句柄关闭竞态，
  退出码变 1，预演把它记成「示例宿主不可用」。现改为：等子进程真退出 → 销毁三条管道
  → `process.exitCode` 让事件循环自然收尾。实跑 **EXIT=0 / 7/7**。
- **预演接入两条「存在但不在流程里」的门禁**：`preflight-ci.mjs` 的 Chrome 段现在同时跑
  `verify:density`（6 项）与 `verify:prefs`（8 项）；预览未起时**显式 SKIP 并给出命令**，
  不静默通过。整合预演 **EXIT=0 全绿**（verify-hooks / console / mcp-parity / mcp-exe /
  reachability / pages-render / density / prefs / jar-contract×3 / demo-host×3）。
- **验收**：单测 2511/0；预演全绿。

### 改进（v3.18 列显示/隐藏也纳入持久化门禁 · 2026-11-24）

- **`verify:prefs` 从 5 条扩到 8 条**：除密度三档/改了变/刷新在/可切回之外，新增
  **列设置**（可展示/隐藏）的同级判据——判据不是「弹层能打开」，而是：
  1. 勾选「架构」后表头真的多出该列（实测 **7→8 列**）；
  2. **刷新后「架构」列仍在**（列偏好真持久化）；
  3. 取消勾选后表头**逐列回到原样**（可逆，不是单向锁死）。
- **幂等复跑两次均 8/8**：门禁开场先清 `*tablePrefs*` 键再取基线（上一版曾因前次
  运行留下的 compact 造成假红）。
- **验收**：`verify:prefs` 8/8 ×2；单测 2511/0。

### 改进（v3.17 「可设置」持久化门禁 + 密度门禁接入口 · 2026-11-24）

- **新增 `verify:prefs`（5 条断言）**：用户要求「可设置」，而此前没有任何断言覆盖
  「改了刷新还在」。实测链路：密度下拉三档齐全（紧凑/标准/宽松）→ 选「紧凑」
  行高 **74→66** 且写入 `infra.conn.tablePrefs.v2`（density=compact）→
  **刷新后仍是 66 + compact** → 可切回「标准」并回到 74（不是单向锁死）。
- **门禁自查纠了一个假红**：首版直接取基线，而**上一次跑门禁把 compact 留在了
  localStorage**，于是「改了就变」永远为假。现在开场先清 `*tablePrefs*` 键再取基线，
  已连跑两次确认幂等。
- **`verify:density` 接上 npm 入口**：该脚本早已存在但**没有 npm 脚本**（等于没人会跑）。
  接上后实跑 **6/6**——顺带证明本轮系列压缩（chips/动作区/描述句）**没有把页面压挤**：
  六页版面中位数均 ≥4px、过密占比均 ≤55%、行内贴字间距 0 处。
- **验收**：单测 2511/0；`verify:prefs` 5/5（幂等复跑 5/5）；`verify:density` 6/6；
  脚本索引已同步（51 个脚本，0 缺头注释）。

### 改进（v3.16 MCP 接入页平板档页头/stage 头收口 · 2026-11-24）

- **768 实测两处占高**：
  1. 页头 **77px**——端点胶囊（`mcp-endpoint-chip`）把动作簇挤成 2 行（68px，
     桌面档是 18px 单行）；
  2. stage 头 **88px**——描述句枚举「服务端 HTTP / stdio 桥 / 本地 CLI / 单文件 EXE
     四种形态」在 768 折成 2 行（37px），而下方「4 种接入面」表格已逐行列出每种形态。
- **处置**：① 平板档隐藏页头端点胶囊——该端点在同页另有**两处**可达（「4 种接入面」
  表的「入口」列 + 「四条命令」卡的 curl），不丢信息；② 描述改为
  「确认端点、传输方式与鉴权；四种接入形态共用同一套工具与权限」。
- **实测**：页头 **77→52**、stage 头 **88→70**、stage 正文起点 **299→255**（省 44px）；
  768 实拍确认页头单行、描述单行、4 种接入面与工具名行完整无裁切。
- **验收**：单测 2511/0；2s 预算 29/29；抖动全通过；对齐 0 超差。

### 改进（v3.15 连接页平板档分类行 2→1 行 · 2026-11-24）

- **768 实测**：分类行四个子项（chips 组 457 + 复制视图链接 110 + 命令面板 66 +
  常用视图 66）装不进 649，折成 2 行（62px）。chips 本身就是**可横滑 segmented**
  （`connections.css` 已给 `overflow-x:auto` + `scrollbar-width:thin` + group nowrap，
  全宽度区间都这么用），故只收紧其 basis 到 360px：四个子项回到一行，
  **62→40px**，连接页内容起点 **274→252**。
- **一次撤回（判例）**：中途把滚动条改成 6px 发丝档，766 实拍发现 thumb 颜色太淡
  **几乎不可见**，而末尾 chip 正好被截半——「看不见的滚动条 + 半截词」比省 4px 更糟。
  已回退到可见、可拖的 thin 滚动条。
- **验收**：单测 2511/0；2s 预算 29/29；抖动全通过；对齐 0 超差；可达性 240/240。

### 改进（v3.14 数据量估算文案成契约 · 2026-11-24）

- **`estimatedRows` 端到端实链验证**：对 TABLE 资源走完
  `资源详情 → structureVariantId → table-metadata`，确认
  `estimatedRows=48213`、`estimatedRowsSource=information_schema.tables.TABLE_ROWS`、
  8 列 / 2 索引——新字段真的从后端流到了出参。
- **文案抽成纯函数 `tableRowEstimateText`**：原来「约 N 行 / 行数不可得」是内联 JSX，
  口径（**必须说「约」**、null **不得写成 0 行**）只能靠肉眼守。抽成纯函数 + 5 条断言
  （48213→「约 48,213 行」、0→「约 0 行」、null/undefined/NaN→「行数不可得」）。
- **两处「本可以做但不该做」的取舍已记录**：把「行数 vs 总数」断言推广到
  配置中心/平台链接/来源时发现这三页**没有声明总数字**（配置按组过滤、平台链接用
  胶囊计数、来源无「N 条」），硬接会把合法态判红——故只覆盖有分页器的两页，
  其余交由 `verify:pages-render` 的节点断言。
- **验收**：单测 **2511 / 0**；2s 预算 29/29；抖动全通过；对齐 0 超差。

### 改进（v3.13 假空态守卫常驻 + 判据自证 · 2026-11-24）

- **`verify:load-budget` 新增「有数据就必须有行」断言（27→29 项）**：此前该门禁的
  就绪判据把 `.ant-empty` 也算「就绪」，分不清「真的没数据」与「有数据但表体空」——
  v3.12 修的那个空表缺陷正是因此长期全绿。现在对资源中心与连接中心比对
  「分页器声明的总数」与「实际渲染行数」，`总数>0 且 行数=0` 直接判失败。
- **判据抽成纯函数并自证**（`scripts/predicates.mjs` + 4 条单测）：第一版把 `total`
  恒读成 null（模板字面量把 `\s` 吃成 `s`），守卫**形同虚设**；负控时把首窗改回 0
  也未复现（该缺陷是竞态）。所以改为判据级自证：喂「15 条 0 行」必须判假。
- **三处取数坑已固化**：① 外层模板字面量里的正则转义会被吞 → 改纯字符扫描；
  ② 分页文案尾部还有「100 条/页」→ 取**第一处**「N 条」而非最后一处（实测 15 被读成 100）；
  ③ 连接页必须用 `.connection-table-pager` 而不是整个表格区域（正文里也含「…条」，
  实测读成 8848）。
- **验收**：单测 **2510 / 0**；2s 预算 **29/29**；抖动全通过；对齐 0 超差；可达性 240/240。

### 修复（v3.12 资源表「有 15 条却显示空表」· 2026-11-24）

- **实测缺陷（严重）**：资源中心页脚显示「1-15 / 15 条」「15 行 · Σ 27 …」，**表体却是空态**
  「目录中没有匹配当前条件的逻辑资源」，且滚一下也不恢复。抓包确认接口返回 `records:15`，
  即数据没问题、渲染为空。
- **根因（窗口化死锁）**：窗口化渲染的初始窗口是 `{ start: 0, count: 0 }`，靠一条
  「`records.length` 变化 → rAF → 重新计算窗口」的 effect 回填。那次 rAF 一旦被清理
  （`measuredRowHeight` 变化会先 cleanup）或此刻查不到滚动容器，窗口就**永久停在 0 行**；
  而没有行就没有滚动事件，同步永远不再触发——自锁。
- **处置**：首窗改为保守上限 **50 行**（半页），先渲染出来、再由同步逻辑照常收敛。
  实测同一采样点 **0 行 → 15 行**，截图确认 15 行完整渲染。
- **新增守卫 `resourceTableWindowContract`（2 条）**：① 首窗 count 必须 > 0 且 ≥20
  （为 0 即空表死锁）；② 窗口同步 effect 仍在、仍查 `.infra-resource-table .ant-table-body`、
  仍以 `records.length` 为依赖（否则窗口永不收敛）。
- **顺带纠正**：中英 README 的 console 测试下限 `2400+ → 2500+`（实测 2506，下限过低会被
  读者低估覆盖面，守卫同批抓到）。
- **验收**：单测 **2506 / 0**；抖动全通过；对齐 0 超差；可达性 240/240；能力可见性 23/23；
  2s 预算 27/27。

### 改进（v3.11 服务配置平板档动作区 3→2 行 · 2026-11-24）

- **768 实测：读数带动作区三行，第三行只有一颗「刷新」**（82px）——白占 48px，
  内容被推到 228px 才开局。根因是贪心换行：第二行（搜索 288 + 复制 138 + 新建 88 +
  导入 111）已 625px，再加刷新 82 溢出 649。
- **处置（不隐藏、不裁切任何可操作控件）**：641–1100 下搜索框收窄到 180px
  （内联 min/max 用 `!important` 覆盖，与仓内密度档同判例）、按钮左右内衬 15→8px、
  行距 8→6px。实测第二行 ≈567px，**刷新归位**。
- **实测收益**：读数带 **136→86**、内容起点 **228→167**（省 61px）、控件行数 **3→2**、
  页面级横向溢出 0；768 实拍确认 5 件控件全部完整可见。
- **验收**：单测 2504/0；2s 27/27；抖动全通过；对齐 0 超差；可达性 240/240；
  能力可见性 23/23。

### 改进（v3.10 MCP 首屏工具名 + 能力探针判据纠错 · 2026-11-24）

- **MCP 总览首屏列出工具名**：此前工具名只在「工具目录」第二页，读完总览仍不知道能调什么。
  现在接入面卡片尾用一行紧凑串列出 `infra_connections · infra_resources · infra_config_center …`
  与「共 N 组 / M 动作」，复用既有 `.mcp-note` 样式，零新增 CSS。
- **能力可见性探针三处纠错**（`verify:capability`，23/23）：
  1. **复制反馈读不到**：产品早已把全局提示迁到自研 `NoticeHost`（`role="status"`），
     探针仍只查 `.ant-message*` → 把「有反馈」误判成「无反馈」。现已合并读取；
  2. **「调整规则」判据与设计矛盾**：规则是「某来源的规则」，按钮只在**选中来源后**渲染，
     而探针在未选中时就断言「能看见」。现移到选中来源之后断言（检查点未放松）；
  3. **探针服务的是 `dist/demo` 独立构建**，只跑 `npm run build` 不更新它，会验证到旧产物。
     已在脚本注释与审计文档写明：先 `npm run build && node scripts/build-demo-site.mjs`。
- 相关门禁实测：`verify:capability` **23/23**、`verify:host-height` **240/240**、
  2s **27/27**、抖动全通过、对齐 0 超差、单测 **2504 / 0**、typecheck/dead-modules/lint 均 0 新增。

### 改进（v3.9 生产只读探针 + 提示词纠正 · 2026-11-24）

- **Redis key 探针放行生产（只读）**：用户实问「这个 redis-key 在生产是否存在」。探针契约
  本就只发 `EXISTS/TYPE/TTL`、**从不读取键值**（接口 javadoc + 守卫测试双钉），把生产一刀切
  `POLICY_BLOCKED` 是把只读需求当写风险处理。现允许 DEV/QA/UAT/**PROD/PRD/PRODUCTION**/STAGING，
  回执 `message` 自述「生产只读探测：不读取键值内容」；**环境空白/未知仍 fail-closed**。
  底线不变：不写、不读值、不回凭证。
- **提示词纠正（原本会误导模型）**：`infra_inspect_data_metadata` 曾写「TOPIC 的分区数用
  topic-config」——实际分区数/副本数在 `infra_resources.get` 的
  `locations[].safeAttributes.partitionCount|replicaCount`，`topic-config` 只有保留期/压缩等。
  已改正，并写明 `consumer-group-detail` 是**按消费组**查、不是按 topic 列全部组。
- **复核纠错（我上一版判断错了）**：曾把「topic → 全部消费组」记为未做缺口。实际上
  `infra_resources.detail-panels` 返回的**「关联消费组」段**就是该 topic 的全部关联组
  （列含 消费组/状态/成员/堆积/本 Topic 提交分区，超 50 组带截断说明），数据面
  `describeTopicPanel` 在单个 Admin 会话内聚合。已在 `docs/FULL-STACK-AUDIT.md §2`
  更正该条，并把正确路径写进 `infra_inspect_data_metadata` 提示词（先 `get` 拿 resourceKey
  → `detail-panels`；单组明细再 `consumer-group-detail`）。
- **验收**：后端 **4518 tests / 0 failures**（含探针用例改写为「生产放行 + 仍不读值」与
  「未知环境 fail-closed」两条负控）。

### 改进（v3.8 平板档页头/工具栏占高 · 2026-11-23）

- **平板档（641–1100）页头不再竖排堆叠**：`resource-locator.css` 曾在 ≤900 把页头
  `flex-direction: column`，与「页头固定单行」冲突——768 实测页头 **105px**、
  工具栏 **136px**，表格到 272px 才开局。断点收到 ≤640 后，768 实测页头 **105→91**、
  资源页内容起点 **272→257**。
- **aside 三案对比后选「折行」**：全局规则是 `flex-wrap: nowrap`，768 实测内容右溢到
  1072（容器右 737）。① 硬裁 →「搜索引」半截（最差）；② 横滑+隐滚动条 → 桌面无
  触摸手势、仍像被裁；③ **折行** → 信息完整、不裁不淡（采用，代价页头 +33px）。
  只读元信息的完整性优先于这 33px。
- **撤回一个「省高但更糟」的方案（判例入档）**：曾把动作行改单行横滑轨 + 右缘渐隐
  省 40px，768 实拍「命令面板」被淡成「命令面」——桌面没有触摸横滑手势，渐隐对它
  不是「还有更多」而是**半截词**。可操作控件一律折行不裁切（用户历史投诉
  「筛选被裁半颗」）。
- **新增守卫 `tabletChromeBandContract`（3 条）**：页头竖排只许 ≤640、平板档 aside
  必须有 overflow 兜底、平板档不许把动作行改成横滑轨。
- **验收**：前端 **2504 通过 / 0 失败**（含新增 3 条守卫）；
  对齐 0 超差、2s 27/27、quotehub 7/7、抖动全通过；1024/900/768 三档 × 六页
  **页面级横向溢出 0**。

### 改进（v3.7 本地 EXE 接入形态入面板 · 2026-11-23）

- **MCP 面板新增第 4 种接入形态「本地单文件 EXE」**：接入总览表从「三种接入面」变
  「4 种接入面」，标题与栏首导读同步改为四种。**它不进 33 家客户端矩阵**——矩阵上限
  守的是「每家都核实过 configPath 的真客户端」（34 家会被守卫判成凑数），EXE 是**形态**
  不是客户端，这个边界已在代码注释与守卫口径里写明。
- **docs/MCP.md 增 §6.0a**：构建命令（`npm install --no-save postject` + `npm run verify:exe`）、
  客户端 `mcpServers` 片段、**凭据不进二进制**（URL/token 由 env 注入）、以及两个已固化的
  构建坑（output 是 blob；SEA 里 execPath 即 EXE 会递归）。
- **修正 npm 发布面泄漏**：`build-exe.mjs` / `sea-config.json` 曾在 `files` 白名单里，
  它们是**构建期工具**（依赖 postject），不该随 npm 包发布——已撤出，包只含 4 个运行时文件。
  EXE 产物由 CI `mcp-exe` 作业产出 artifact，不走 npm。
- **验收**：mcp 包 **44/44**；前端 **2501 通过 / 0 失败**；真实截图确认「本地单文件 EXE」
  行已渲染（入口 `infra-mcp.exe（构建产物，stdio）`）。

### 改进（v3.6 跨实例续传 · 2026-11-23）

- **异步续传支持跨实例**：任务快照写入 `InfrastructureCache` 共享 KV（键 `mcp:task:<id>`，
  TTL 10 分钟），多实例部署下「任务在 A、`tasks/get` 打到 B」也能取回。此前是进程内
  Map，跨实例只能 NOT_FOUND——这是上一轮明确留下的唯一未决项，现已闭环。
- **SPI 新增非破坏读 `InfrastructureCache#get`**（default 方法，宿主既有实现零改动）：
  轮询必须反复读同一任务，用 `getAndDelete` 会让第二次轮询直接 NOT_FOUND（任务「凭空消失」）。
  InMemory（惰性过期不删）与 Redis（GET + SETEX TTL）均已实现。
- **诚实边界**：未装配共享存储时退回进程内语义，跨实例查询如实 NOT_FOUND；
  共享存储抖动不阻断主流程（`publish` 失败仅退化为单实例可见）。
- **验收**：新增跨实例用例（A 建任务 → B 共享缓存读到 `RUNNING`+`retryAfterMs` →
  完成后 `SUCCEEDED`；**负控**：不共享 cache 的实例必须 NOT_FOUND；**连续两次轮询仍
  RUNNING** 证明非破坏读生效）。后端 **4517 tests / 0 failures**；真实服务实测
  `cancellation={notification, hardCeilingMs:180000, resumeMethod:"tasks/get", resultTtlMs:600000}`，
  `infra_resources.search` 40.7ms / `infra_connections.list` 53.9ms 均在 2s 内且错误可行动。

### 改进（v3.5 异步续传闭环/CI EXE/页面取消 · 2026-11-23）

- **异步续传闭环（补上 v3.4 的半成品）**：`ASYNC_ACCEPTED` 此前只回 taskId、没有查询入口，
  taskId 是死胡同。新增 `tasks/get`：RUNNING 回 `retryAfterMs`（继续轮询）、SUCCEEDED
  取走真实结果（取走即删，结果保留 10 分钟）、FAILED/CANCELLED 回可行动错误码；
  未知/过期 taskId **如实 NOT_FOUND**，不伪装 RUNNING（否则客户端永远轮询）。服务卡
  `capabilities.cancellation` 补 `resumeMethod=tasks/get` + `resultTtlMs`。3 分钟硬断时任务
  同步标 CANCELLED，客户端能看到「为什么没了」。
- **Windows EXE 进 CI（三平台）**：新增 `mcp-exe` 作业（windows/ubuntu/macos 各构建一次
  `build-exe.mjs --verify`，**真起一次 stdio initialize**，失败即作业失败），产物作为
  artifact 下载、不入库（85MB 二进制已在 .gitignore）。本地预演脚本同步加该段，
  缺 postject 时**显式 SKIP 并说明**（不静默通过）。
- **页面导出可取消**：`downloadInfrastructureExport` 接受 `AbortSignal`；页面持
  `AbortController`，导出中抽屉主位换成「取消导出」（用户能看见进行中并可停），
  取消文案与「导出失败」分开（`ERR_CANCELED`）。此前只能干等。
- **维护性**：新增守卫 `exportCancelContract`（4 条）与 `requestBudgetContract`（4 条），
  防预算/取消能力被静默改回；`docs`/`README` 的 job 计数随 CI 从 7 同步为 8（中英一致）。

### 改进（v3.4 取消/硬超时/EXE/抖动门禁 · 2026-11-23）

- **MCP 请求可取消 + 3 分钟硬断**：实现 `notifications/cancelled`（按 requestId 命中在飞请求
  → `Future.cancel(true)` 真停数据面工作）；软预算 2s 超时不再一刀切失败，改**异步续传回执**
  （`ASYNC_ACCEPTED` + taskId），后台最多再跑 **180s** 由看门狗强制中断；服务卡显式声明
  `capabilities.cancellation = { notification, hardCeilingMs: 180000 }`——不声明的话客户端
  会认为不可取消，机制等于不存在。
- **stdio 桥三处修正**：并发转发（旧实现逐行排队，长任务堵死 `ping`/`tools/list`）；
  超时 60s → 195s（必须 ≥ 服务端硬上限，否则桥先掐断而服务端还在跑）；
  取消时先中断桥自身在飞 HTTP 再转发通知。
- **Windows 单文件 EXE（与 DBX `dbx-mcp.exe` 同形态）**：`npm run build:exe` 用 Node 官方 SEA
  产出 **85.4MB PE32+ x64**，`npm run verify:exe` 真起一次 stdio initialize 自证；凭据不进二进制
  （URL/token 由客户端 env 注入）。构建脚本固化两个踩过的坑（blob vs 产物、SEA 里 execPath
  就是 EXE 会递归）。
- **页面请求同口径预算**：交互读 15s / 长任务 180s 双常量；导出从写死 60s（会静默掐断大批量
  导出）改为长任务预算；超时/取消/网络异常三态文案分开（`ECONNABORTED` / `ERR_CANCELED`）。
- **抖动门禁 `verify:jitter`（新增，六页 × 四尺寸）**：静态帧间零位移、1440→390→1440 往返
  表格起点零漂移（实测 6/6 drift=0）、概览开合**几何单调变化 + 可逆**（实测 drift=0、
  reversals=0）。门禁自身修了两次假判：环境挂了必须报 `GATE: SETUP` 而不是产品抖动；
  锚点必须取「内容容器」而不是常驻页头（否则量到恒 0 的假稳定）。

### 改进（v3.3 实测收口 · 2026-11-23）

- **配置中心读数带溢出根治**：1440 实测动作组右缘 **1825px**（视口 1440），搜索/模式/
  复制/新建整组被裁出屏幕不可点。动作组改可收缩 + 换行（W-F1 兜底），实测右缘 **1401px**。
- **资源表幽灵空表头退场**：antd 在 `scroll.x` + 竖向滚动时插入的 15px 无文字
  `.ant-table-cell-scrollbar` 占位格（与本表 `scrollbar-gutter` 叠加）隐藏并归零列宽，
  表头与表体不再错位。
- **「库/Schema」零信息列门槛 2→3**：实拍 15 行里只有 1 行有库名时该列仍占 150px，
  与用户「多了一列毫无意义字段」同源判据；≥3 行才渲染。
- **平台链接行卡等高**：同页卡高曾 82/122/148/156/188 五档参差（备注 rows:2 按文案长度
  撑高 + 地址行 6 件在 373px 折 3 行）。备注改单行 ellipsis、次级动作收进悬停组、
  页脚压单行——实测 52/78/100/134，只随信息轨数量变化。
- **来源目录横滚条消除**：1440 目录列 759px 装不下 850 轨道；第三列 170→132 + 列间距
  12→8，实测 `scrollWidth 810→759`（=容器宽），契约代码块滚动条改发丝细仅悬停显现。
- **表数据量估算（MCP + 页面）**：`table-metadata` 新增 `estimatedRows` /
  `estimatedRowsSource` / `statisticsUpdatedAt`——来自 **statistics 目录**
  （MySQL `information_schema.TABLE_ROWS` / PG `pg_class.reltuples`），
  **不发 `COUNT(*)`**（大表会打爆生产）；null=统计不可得**不是 0**，详情抽屉显示
  「约 N 行」并交代口径。
- **新 MCP 提示词 `infra_inspect_data_metadata`**：把用户真实会问的一串问题
  （表在哪个实例 / 预估数据量 / 结构 / 索引 / Topic 分区与消费者在线 / Redis key 存在与类型）
  串成可执行只读链路，钉死三条纪律：估算必须说「约」、Redis 只回 EXISTS/TYPE/TTL 不回键值、
  生产连接 `POLICY_BLOCKED` 是策略不是故障。
- **MCP 错误可行动化（真机判例）**：`infra_resources.search` / `infra_connections.list`
  的域异常此前落通用兜底，agent 只看到「服务端内部错误」。现分别翻成
  `CATALOG_NOT_READY`（迁移/投影表未就绪）与 `DATA_STORE_UNAVAILABLE`（快照写入失败），
  带处置建议；实测 **144.7ms / 71.2ms**，均远低于 2s。
- **demo-host 版本漂移修正**：依赖曾钉 `2.0.100.RELEASE`，本地验收跑的是旧 jar
  （新提示词不生效）。已随源码对齐 `2.0.118.RELEASE`——真机验收必须打当前源码。

### 改进（微信级扁平 v3 · 2026-11-23）

- **整站壳层换成微信级扁平**：208px 浅灰侧栏 / 粘性页头 / 行动绿 / 8px 圆角 /
  灰底盘 + 白纸面；六页读数统一为指标胶囊，不再用 40px 细体大数字统治页面。
- **手机不再是压扁的桌面**：≤640 用底部标签栏，指标/筛选/工具栏改横向滚动带，
  连接与资源表格变成卡片列表（名称是卡头，其余 label/value）；页头动作保留文字。
- **表格/抽屉/弹层统一**：40px 表头、52/40 行高、发丝行线；抽屉 8px 圆角 + 发丝头脚；
  按钮/标签/搜索/分段全部走微信形态；按压 0.97、160ms 反馈。
- **后端全栈审计修复**：业务错改回真实 HTTP 400（不再 200 + 信封 400）；最近使用补
  权限注解并改出参 VO；配置内容检索 4 路并发 + 20s 预算；全量重扫单飞（运行中 409）；
  资源估算总数 `totalReliable=false` 如实标注「可能还有更多」。
- **2 秒体验预算**：`verify:load-budget` 覆盖六页 × 1440/390 冷缓存首屏 + 连接/资源/配置详情抽屉 + MCP 工作台切换 + 筛选下拉，**19/19 ≤2s**（实测 9–596ms）；MCP 工具执行与配置内容检索均加 2s 预算/可行动超时错误。
- **离线 demo 站修复**：合成 XHR 补 `getAllResponseHeaders()` 的 content-type（axios 1.x 只读这个），`verify:demo` 从 0/6 → **6/6**，0 次出网。
- **稳定读 ETag/304**：`resource-locator/options` 与 `catalog-stats` 下发 ETag + 30s 私有缓存，`If-None-Match` 命中回 304，二次进入不再重拉整目录统计。
- **写 body 未知字段 fail-closed**：四个写 DTO 继承 `StrictJsonBody`，拼错字段不再被静默忽略；MCP `resources/read` 也纳入 2s 预算。
- **验收**：对比度 15/15、错误态 10/10、可达性 240/240、对齐 0 超差、交互 18/18、六页渲染 36/36、尺寸抖动全稳定、故障矩阵 16/16、demo 6/6；前端 2494 测试 / 后端 4500 测试全绿。

### 改进（微信级扁平 v3.2 · 2026-11-23）

- **手机首屏真正还给列表**：窄屏默认收起概览；资源页搜索行压成单行、动作组从 3 行
  132px 收成一条 40px 横滑轨、来源统计 chips 退场；MCP 工作台导航 3 行按钮墙→44px
  tab 轨；连接页筛选网格 gap 收口让第三颗筛选不再换行。390 实测表体起点：连接
  447→293、资源 473→235、MCP 465→204。
- **桌面更紧凑**：KPI 胶囊改「值+标签同基线」单行；概览展开时抑制与健康带重复的
  DEGRADED 横幅；资源「库/Schema」列仅当本页 ≥2 行有库名才渲染（空列不再占 150px）。
  1440 表体起点：连接 300→235、资源 243→218。
- **服务配置手机端不再「目录树 + 列表」上下堆叠**：≤720 左侧树退场（顶部命名空间/
  分组/排序三选择器接管过滤），行改 flex 换行卡片——390 实测 dataId 从 0 宽竖排、
  行高 495px 修到 **247px 宽 / 53px 高**，表体起点 96px。组头两钮收成「整组对比」单入口。
- **quotehub 宿主体验有独立门禁**：`npm run verify:quotehub` 在真实 1440×606 iframe
  内跑 7 条——无页面级滚动、首行可见、详情抽屉 ≤2s、抽屉完整可见、开合不推表格、
  606↔720 往返零跳动。
- **后端条数批量端点**：`GET /config-center/namespace-counts` 服务端 4 路并发 +
  800ms 总预算 + 60s 缓存，一次取代前端 N 个命名空间的 `pageSize=1` 往返；不可得
  项仍回 -1（未知，不是 0）。
- **MCP 面板文案去英文大写眉标**：SURFACES/DOCTOR/30 SECONDS 等 25 处改中文正文标签。
- **验收**：前端 2494 测试 / 后端 4507 测试全绿；2 秒预算 27/27；MCP 感知首屏
  559ms；可达性 240/240；视觉 15/15、密度 6/6、对齐 0 超差、交互 19/19。

### 修复

- **导出漏行**：面板支持「加载更多」（每页 500，上限 2000），而导出不传 `limit`，
  服务端按默认 500 导——眼前 1500 行、导出 500 行，且不报错。现在导出带「面板已加载行数」，
  顶到 2000 上限时提示里明说「更早的留档未包含」。
- **会话失效的按钮说了做不到的事**：提示写「请回门户重新进入」，按钮却是「重新加载」——
  重载不会恢复过期会话。现在会话过期给「重新检测」并说明它不恢复会话；网络/服务异常仍给
  「重新加载」。三处闸门（MCP / 平台链接 / 来源目录）一致。
- **密钥卡片在窄屏要横拉才看得全**：390 宽下一枚权限 chip 撑出 82px、配额行撑出 9px，
  整张列表横滚。已改为折行。

### 改进（MCP 面）

- **「即将耗尽」可点下钻**：KPI 上的数字本身就是判断词，点它把台账收窄到这几把 key，
  并给出「正在只看…（取消这个筛选）」的出口。0 把时不渲染成按钮（点了也没事发生）。
- **配额读数补两个答案**：原来的「402/450 · 89%」只说用了多少，现在补「· 剩 48 次」，
  并在悬停说明「占比达到 80% 即计入上方「即将耗尽」；配额在 UTC 零点/月初重置」。
- **权限串可点复制**：能力矩阵里的 `infra:mcp:key:manage-all` 曾被省略成 `infra:mcp:mana…`，
  而它正是要粘进宿主角色配置的值。现在窄档折行显示全文，点击直接复制。
- **范围页签有标题了**：「工具白名单（3）」「权限串（3）」各自带计数与口径；
  空列表会说明是「未单独限制——沿用全部 action 型工具」，而不是让人猜「空 = 全禁」。
- **审计页首次进入引导**：三条汇总带改为「谁在打最多 / 哪个工具慢 / 几点开始慢」，
  并说明点名字可下钻；引导只在「有数据且未筛选」时出现，一开筛就消失。
- **窄屏表格不再是一堆裸值**：≤760 隐藏表头后，单元格用 `data-label` 带出列名；
  审计行在 ≤900 起只留「时间 / KEY / 方法 / 状态 / 耗时」五列，其余四列进排障包
  （排障包为此补上了「来源」一列，收起不等于丢失）。
- **会话回执说清对象**：步骤从「已复制」改成「已复制 Cursor，粘到它里面后重启」。
- **rail 徽标改为状态**：第一项徽标原写 `Streamable HTTP`，把「接入总览」挤成截断；
  现在报「在线 / 未启用」，传输方式仍在信号带的「传输」节点里。
- **「生产写策略」列的两个取值都能读懂了**：「生产写禁止」原来容易被读成「写全禁」，
  实际是**非生产白名单**（dev / qa / uat / test / testing / sit）可执行、且需该 key 允许写，
  白名单之外一律按生产拦下；「不适用」也补了说明（读动作没有写策略，不会被生产护栏拦）。
- **KEY INSPECTOR 四个页签都说清自己在展示什么**：「调用」原来把「按工具次数」与
  「最近调用」两组数据挤在一起，且 `× 1204` 没单位也没口径；现在分两组带标题，
  次数写成「1204 次」，并说明「本次已加载 N 条、只列前 N 条」。
  「记录」补了「管理动作（最近 N 条，倒序）」标题，并指出调用证据在「调用」页签与 05 审计。
- **体检就绪数有单位了**：「连接体检 3/4」→「3/4 项就绪」，悬停列出四项判据
  （端点可发现 / 凭证已签发 / 客户端配置已复制 / 发生过一次真实调用）。

### 空态与文案一致性（2026-11-19 逐个筛选入口实测后修）

- **筛选到 0 条不再是一片空白**：工具目录、密钥台账、客户端矩阵三个入口原来要么整片空白、
  要么只靠标题里的「0/3」暗示。现在统一说明「没有匹配「xxx」（共 N 个/把/组）」并给出口
  （清除过滤 / 清除筛选 / 清除搜索）；真的没有数据时说的是另一句（如「还没有密钥——点右上角签发密钥建一把」）。
- **空态文案不再假设布局**：工具目录原写「**左侧**没有可展示的工具」——≤1024 是单栏，
  屏幕上没有「左」。同类：配置对比抽屉的「**右侧** Data ID」在 ≤720 折叠成行内后没有指代物，
  已改为按名字引用「目标环境的 Data ID」。
- **跨页签引用用名字不用方位**：「与上方『累计调用』同源」里那个读数其实在**概览页签**里，
  切到「调用」页签时它不在屏幕上；现在写「与『概览』页签里的『累计调用』同源」。

### 行为与文案对齐（2026-11-19 逐按钮点出来的）

- **「以此为模板签发」原来执行的是「编辑原 key」**：点它打开的是 `EDIT KEY 编辑「xxx」`，
  点保存会**改掉原来那把**（配额/白名单/权限按模板写回去）。现在真的签发新的一把：
  名称留空、其余按模板继承，表单标题旁标注「模板 · xxx」。
- **密钥卡片的「审计」原来不去审计**：它留在 04、只把检查器切到「调用」页签；真正的台账在
  05 调用审计。现在带 key 跳过去，05 的筛选显示该 key、行数按它收窄。
  同组的「接入配置」一直是真的跳转——一组按钮里一个跳一个不跳，用户没法预判。
- **轮换的确认框默认焦点在「轮换」**：轮换会让旧明文立即失效、所有客户端都要改一圈配置，
  与「撤销」同级。现在默认聚焦「取消」（撤销那边早就是这样）。
- **撤消失败后不刷新**：别人已经撤过时后端返回 409，页面只弹 toast、卡片仍写「启用」，
  用户会反复点。现在失败后重新同步，卡片随即翻成「已撤销」。
- **「接入」按钮自动复制的明文被带到 03 页之后没人管**：片段里就是真 key（「下载配置」写出的
  文件里也是），而页面只说「已带入完整明文」。现在片段下方明说「这是刚生成的完整明文，
  不要贴进共享文档/工单/群聊；怀疑泄露就轮换」——只在真的带入明文时出现。

### 可访问性 / 响应式

- 可达性断言从「三档 × 六页 × 四项」扩到 **四档（含 1280×720）× 十一路由（含 MCP 五个工作台
  + 一个「跑完协议自检」的交互态）× 五项，共 220 条**，并进了 CI 与 `preflight:ci`；未知横向
  滚动容器一律报红（允许清单现有 6 条：其中表格 / 信号链 / 资源目录表三条带实测数字，
  代码块三条按「等宽文本折行会破坏可复制性」这条语义理由保留）。
- **审计表的排序按钮有可读名称了**：里面原来只有「时间 ↓」——箭头是装饰字符，读屏念
  「向下箭头」，当前方向也只能靠字形看。现在 `aria-label="按时间排序（当前降序）"`，
  随状态变化。
- **跑完「协议自检」不再把页面撑宽 73px**：体检判定里「真实调用验证」那一行带长命令，
  而 `flex: 0 0 auto` 让它既不能收缩也不肯换行。现在允许收缩并在任意处断词——
  这一行是命令，断行比横向滚动好。

## [2.0.100.RELEASE] - 2026-11-16

### 修复

- **打包会把「上一代」console 产物一起打进 jar**：Vite 产物带内容哈希，
  `emptyOutDir` 只清源目录，而 `process-resources` 是把源目录**叠加**拷进
  `target/classes` —— 旧哈希文件不会被删。于是不带 `clean` 的
  `mvn package/install` 会把历代产物一起打包（实测已发布的 2.0.99 jar 里
  同一个页面有 3 份 chunk，白占 0.75MB）。
  现在 pom 在 `prepare-package` 阶段先删 `target/classes/static/infrastructure-console`
  再整目录重拷，jar 内容恒等于当前源产物，不再依赖使用者记得 `clean`。
  配套守卫：`selfContainedBuild` 断言该 execution 必须存在（含 delete + copy）。

### 测试与工程化

- **测试提速**：console 契约测试 20.3s → 约 8s（只读测试并行、改写源码的测试独占串行）；
  后端 57s → 约 45s（surefire fork×4）；把「不可达 broker」的 3 个慢用例从
  `KafkaCatalogDataPlaneTest` 拆出，避免让一个 fork 空转等超时。
- **CI 提速**：console 产物只在 `console` 作业构建一次，其余作业复用 artifact
  （原来四个作业各跑一遍 `npm ci` + `vite build`）；`backend` 作业不再为
  「产物存在」校验先构建前端（改为显式豁免，由 `jar-contract` 对真 jar 断言）。
- **文档收敛**：删除全部历史文档与一次性产物（交接材料、实施流水账、审计取证、
  按日期编号的计划稿，共 120+ 文件），新增守卫禁止历史稿回流；二次收敛再删三份
  历史件（ACCEPTANCE 交割报告 / BACKLOG 遗留账本 / PRODUCTIZATION 章程原稿，常青
  规约迁入 CONTRIBUTING §9 与 ARCHITECTURE / DESIGN-SYSTEM），MCP.md 升根 docs/，
  根 docs/ 终态 6 份常青。

### 宿主冲突最小化（bean 命名规范）

- **55 个内部组件类统一 `Infrastructure` 前缀**（bean 名随之全量带 infra 标记，
  如 `kafkaResourceScanner` → `infrastructureKafkaResourceScanner`），宿主同名 bean
  冲突面清零；新增 `InfrastructureBeanNamingContractTest` 守卫——类路径扫描 +
  `AnnotationBeanNameGenerator` 语义断言全部组件 bean 名与 @Bean 方法名带 infra 标记，
  未来加回裸名组件直接红。quotehub 零联动已实证（宿主 import 面全部是 SPI/VO/接口）。
- **MCP 平台链接依赖软化**（真实宿主 boot 实证回归）：`mcpToolDispatcher` 对
  `InfrastructurePlatformLinkService` 改 `ObjectProvider` 软注入——MCP 独立开门
  （`infrastructure.enabled=false` + `mcp.enabled=true`，E2E 即此形态）时核心不装配，
  硬依赖会让宿主启动直接炸；现平台链接工具在该形态下优雅拒绝（明确报「未装配」）。
- **服务配置中心闸门对齐**：`InfrastructureConfigCenterAutoConfiguration` 叠加与主
  自动配置同语义的总闸（`infrastructure.enabled` 缺省 true）——config-center 单独开门
  而核心关死的组合从「启动期注入失败」变为「不装配」。
- quotehub 真宿主回归：boot_local.mjs 冒烟全 PASS（console 静态页 / 会话 / 连接 /
  MCP 路由 + 发现），`infrastructure.mcp.enabled` 开关与总闸随 2.0.100 接入。

### 测试深度重组（文件数收敛，测试数字与断言零增减）

- 后端 206 → 80 个测试文件：50 个 `@Suite` 域套件容器（`@SelectClasses` 显式选中
  静态嵌套成员类，jupiter/vintage 混装各自执行、独立生命周期）；机制踩坑实测留档：
  surefire 默认扫描跳过一切 `$` 嵌套类、注解内嵌套类简单名须限定名。
- console 100 → 49 个测试文件：13 个域合并件（裸块作用域隔离成员、import 按模块
  并集）；misc 三杂烩语义化退役；全局操纵型/reactRouterShim 类与 guardsBite 改写
  目标等 25 个路径耦合件保持独立。
- forkCount 梯度实测定论：套件化后调度单元=套件容器，forkCount 4≈8（约 84s/3460），
  瓶颈为最大套件串行时长；CI 加 concurrency cancel-in-progress。

## [2.0.99.RELEASE] - 2026-11-13

本轮两件主线：**把坐标变成可公开的**（包名 / 父 POM / 仓库声明 / CI），
以及 **把 MCP 的生产写路径彻底焊死**。

### Added
### Added

- **原始需求逐条自检（17 项）变成常驻测试**：`scripts/verify-original-goal.mjs` +
  `originalGoalEvidence.test.ts`。测试全绿只回答「代码写得对不对」，回答不了
  「原始承诺还在不在」——这份自检按承诺核对**证据存在**：包名开源化 / 父 POM 公共坐标 /
  无私有仓库 / **nexus 发布通道保留** / 版本形态 / 服务配置中心端点·页面·MCP 工具 /
  多命名空间 / 生产写护栏 + 端到端证据 / 匹配规则自定义与声明式 / SPI 契约 /
  六面页面 / 开源文档 / CI 工作流。
  **当前 17 / 17 全部有证据**。实证会咬：临时移走 `CITATION.cff` → 测试立刻红 → 还原后绿。
  自检首跑抓到一个**自己的误报**：把「包名开源化（com.innodealing → io.github.dengmeiluan）」
  这句**更正说明**当成残留坐标——改为逐行判定 + 更正语义词豁免后通过
  （第九次「守卫读取口径」问题）。


- **guardsBite.test.ts：把「守卫真的会咬」做成常规测试**。对 10 条关键守卫各施加一次**语义破坏**（删短路 / 改文案 / 去掉阻断 / 塞回 scroll.y / 改回 ny / 改文档里的文件名…），断言对应守卫**必须变红**，然后字节级还原。10/10 全部咬住。
  这条自检自己也踩了两个「假绿」坑：① **NODE_TEST_CONTEXT 会让子进程假绿**——测试跑在 ode --test 里，该变量被子进程继承后它按测试子进程协议运行、不用退出码表达失败，于是「明明破坏了守卫仍然绿」；② 路径算错（join(ROOT, 绝对路径)）报 ENOENT 又被当成「子进程失败」判成通过。
  另有一条设计决定：**找不到破坏点必须直接失败，不能跳过**——那意味着自检已不覆盖该文件。
  CONTRIBUTING.md §8 增加「第四条纪律：绿的守卫不算证据，破坏它就红才算」。
- **生产写禁令的端到端证据**：`McpProductionWriteE2ETest`（5 条）真起 Tomcat、用 `HttpURLConnection`
  发真实 HTTP 请求，覆盖 Bearer 认证 → JSON-RPC → 工具分发 → action 路由 → 护栏判定 → 错误码映射
  整条链路。亮点是**反向对照**：qa 环境的 refresh 不被生产禁令拦下，证明拒绝是精准的而非「所有写都拒」。
  **决定性实证**：临时注释掉 `McpProductionGuard.requireNonProductionConnectionRefresh` 后，
  生产写请求真的执行成功（响应 `"isError":false`）、测试立刻红；按字节还原后全绿——
  说明这条测试真的会为红线叫，而不只是「碰巧是绿的」。
- **测试日志捕获统一 + 隔离守卫**：`testing/LogCapture`（关 additivity + 自己管 level + 幂等还原），
  替换三份私有拷贝与 ES 测试两处手工 appender。新增 `backendLogCaptureIsolation.test.ts` 四条守卫。
  修掉的是一次「全量红、单跑绿」：探针打出 `effective=WARN`，根因是某个 Spring 上下文测试把 root
  抬到了 WARN，`log.info` 在源头被过滤，捕获器收不到任何东西。这类红最贵——它教人「重跑一次就好」。
  踩坑也记下：`@SpringBootConfiguration` 夹具放同包会污染 19 个无关测试（搬到独立包）、
  Java 8 无 `java.net.http`、`WriteAllText` 相对路径解析到 session 目录导致先删后建丢了文件。
- **`CONTRIBUTING.md` §8「前端结构债：三类问题、四条纪律」**：把前几轮的判断方法写进开发文档
  （重复 / 异时机同动作 / 不对称），每类附一个真实案例与对应守卫文件名，另加三条通用纪律：
  先钉行为再改结构、调用点要说「为什么」、守卫自己也会说谎。
  新增 `methodDocContract.test.ts` 五条守卫**文档本身不撒谎**——核对 §8 提到的守卫文件与实现名真的存在。
  守卫第一版把三个文件名**硬编码在测试里**（只能证明文件存在，证明不了文档说的是真的；实测改掉文档里的名字仍绿），
  改为从 `CONTRIBUTING.md` 正文提取文件名再核对；重测：改掉名字 → 立刻红 → 还原后 1009/0 绿。
  这是本项目第五次栽在「守卫没有真正读它要保护的那个东西」上。
- **MCP 工具面页**（`#/mcp`）+ `GET /api/infrastructure/mcp/overview`（只读，权限串
  `infra:mcp:overview`，`Cache-Control: no-store`）：把「外部 AI 客户端能调用什么、每个 key 能做什么、
  生产写是否真的禁止」变成可验收的事实，而不是只写在文档里。
  安全口径：返回体**永不含 token**（只给 `tokenConfigured`）；写动作按白名单判定（`session`/`diff`
  这类只读动作不会被误标成写）；生产写恒显示「禁止」而非「建议」；MCP 关闭时如实显示「关着」。
  配套 `McpAdminOverviewTest`（10）+ `McpAdminControllerTest`（4）+ `mcpToolsPageContract`（8）。
- **设计评审矩阵四面 → 六面**：补 `#/config-center` 与 `#/mcp`，36 张（6 面 × 3 档 × 亮暗），
  联系表 6×6；`designReviewScript` 守卫改为**逐面点名**（漏登记一面 = 那一面没有任何视觉证据）。
- **匹配规则编辑面**（接入与规则页）：点「调整规则」进入编辑态——命中字段多选芯片
  （可检索实线 / 认识但不可检索虚线）、关键字模式、参与检索开关；本地即时校验三类错误
  （未知字段 / 不在检索口径 / 一个都没选）各给一句不同的修法；合法时产出与后端同形的
  yml 片段可复制。数据面新增 `ruleDeclared` / `matchEnabled` / `matchRuleKey` / `matchRuleYaml`，
  yml 拼装抽成 `InfrastructureSourceMatchRuleYaml`（接口与测试共用一份实现）。
- **匹配规则自定义**（`infrastructure.resource-catalog.source-match-rules.{source_key}`）：
  每个来源可声明命中 `fields`、`keyword-mode`（`contains`/`glob`/`regex`）、`conditions` 与 `enabled`；
  未声明回落内置默认。`/sources` 端点的 `keywordFields` / `keywordMode` 与契约骨架的 `match`
  段**逐字取实际配置**，不再是常量。字段白名单分两层（认识 ⊃ 可检索），配错**启动即失败**
  并给出可用清单与定向理由。
- **服务配置中心**（页面 + 后端 + MCP）：`GET /api/infrastructure/config-center/{namespaces,configs,config,diff}`；
  页面 `#/config-center`（命名空间 × 分组目录 + Data ID 列表 + 原文抽屉 + 跨环境并排对比）；
  MCP `infra_config_center`（`list-namespaces` / `list-configs` / `get-config` / `diff`，全只读）。
  与连接中心的分工是刻意的：连接中心把配置**解析**成连接（解析不了就丢），配置中心**直通原文**
  （任何 Data ID 都必须能看），两条降级策略相反，所以不合并。
- **MCP 生产写禁令**（`McpProductionGuard`）：连接刷新、资源单刷、平台链接增改删三条写路径
  全部压上硬闸。读全部放行（含生产只读观测），写永不出生产。
  生产判定不是字符串相等——`prod/prd/production/pro` 按分隔符切词比对，`intl-prd`、`cn-prod`、
  `PROD`、`pre_prod` 全命中，`product` 不误伤。连接刷新留空 `environments`（=全环境）同样拒绝。
   配套 `McpProductionWriteBanTest`（反射钉死「MCP 配置面不得出现任何生产开关」）。
- **CI 补齐后端两层**：`backend`（Java 8 公共 runner 跑 mvn test）与 `jar-contract`
  （`BOOT-INF` 必须 0 + 关键类/资源必须在 jar）。
- `CITATION.cff` 更新为 2.0.99 / dengmeiluan。

### Fixed
### Fixed

- **前端生产域判定收成一处，并修掉旧枚举漏判**：`connectionsView` 与 `connectionCapabilities`
  各有一份 `['prd','prod','production']` 枚举。判错在前端不是展示问题——
  `hasUsablePermissionProof` 要求生产连接必须持有未过期的仅观察权证明才能「直接使用」，
  把 `staging` / `prod1` 判成非生产等于让它们跳过这个前置条件。
  统一到新文件 `features/connections/environmentDomains.ts`（白名单 `dev/qa/uat` 之外一律生产）。
  守卫 `productionDomainConsistency.test.ts` 五条；实证：在实现里排除 `staging` → 立刻红 → 还原后绿。
- **「空白算不算生产」上推翻了自己的第一版实现**：第一版让空白也判生产（对齐后端 fail-closed），
  全量测试红 3 条，其中老测试明确断言 `''`/`null` 不是生产。查证后果后确认**老断言是对的**：
  `environment` 可空，前端判生产的地方是徽标与探活按钮，空环境判生产会让大量未标环境的记录
  显示「生产·禁止写入」并禁用探活——那是把界面改坏而不是改安全。
  改为**三档**（unknown / test / production），互斥且完整，并把这条不变量本身写成守卫。
  第一版 `isTestDomain = !isProductionDomain` 也是错的：它让空白同时属于「测试」和「未知」，
  那种 bug 的表现正是「徽标与探活按钮互相矛盾」。
- **生产域判定又修掉一处漏判（后端）**：`InfrastructureConnectionHealth.isProduction` 原来只比固定枚举


- **生产域判定又修掉一处漏判**：`InfrastructureConnectionHealth.isProduction` 原来只比固定枚举
  `prd/prod/production`，`staging` / `prod1` / 未知名字全漏。它不是展示问题——健康判定里
  「生产域 + 未验证 → BLOCKED + 要求只读预检」这条闸门会因此被静默跳过，未验证的生产域连接
  被当作可继续操作。已改为委托 `EnvironmentDomains`（fail-closed 白名单），
  并新增 `ProductionClassificationConsistencyTest` 四条钉住三处判定一致。
- **这一轮我差点把对改成错，记在案**：一致性测试第一版把 `intl-qa` / `cn-uat` / `uat_2`
  列为测试域，报 `intl-qa` 被判生产。我的第一反应是「白名单该支持分词」——查证后该反过来：
  仓内没有任何地方产出这种值，而扫描器里 15+ 份私有 `isTestEnvironment` 中有几份是
  **产品 owner 2026-08-21 确认的政策**（生产环境带写权限的连接允许只读元数据扫描，
  `PROD` 与 dev/qa/uat 同等放行）。**把它们「统一」掉就是推翻政策。**
  所以那 15 份我一份没动，改为让断言服役于既定语义，并单独记录「带分隔符写法属生产域」。
  场景差异也写清了：MCP 护栏面对**外部自由输入**（要分词拦 `cn_prod`），
  域判定面对**仓内规范值**（整串相等）。判据强度可不同，但都必须 fail-closed。

- **MCP 生产写禁令存在真实缺口（已修）**：两套判定口径不一致——业务侧 EnvironmentDomains 用**白名单**（只有 DEV/QA/UAT 是测试，其余一律生产，fail-closed），而 MCP 护栏 McpProductionGuard 用**黑名单**词元（prod/prd/production/pro）。结果是 staging、gray、live、prod1、任意未知名字都被判为非生产，**可经 MCP 触发写操作**——正是红线要禁止的事。仓内测试数据里本就存在 prod1 / prd2-config / production01 这类生产命名。
  修法：MCP 判定改为与业务侧一致的 fail-closed 白名单（null/空白也算生产；白名单外一律生产），保留词元解析以正确识别 intl-qa / cn_uat 这类带分隔符的测试环境。
  新判据的代价（qa2 这类无分隔符数字后缀会被当成未知名字拦下）**写进测试而不是悄悄放宽**：umericSuffixWithoutSeparatorIsUnknownAndTreatedAsProduction。
  新增边界表 McpProductionEnvironmentClassificationTest（6 条）+ E2E 新增 staging 用例；反向验证：把判定改回旧黑名单 → E2E 立刻红 → 还原后绿。
- **测试日志级别污染隐患收干净（9 处 → 0 处）**：上一轮只修了已经红的两处，这一轮收掉还没红但迟早会红的同类隐患——仓里还有 9 处手工 ddAppender 却不管级别，当时能过只因 root 恰好是 INFO。采用**最小充分修法**：在原挂载点后补 setLevel(TRACE) 并在 teardown 还原（不改任何现有引用与语义），而不是一轮里做 9 次结构改写。守卫上限从「≤8 处」收紧到**必须为零**。
  值得一提：这个守卫自己错了三次，**全是读取口径问题**——① 按文件判「有没有 setLevel」（被同文件的还原语句 setLevel(__prevLevel) 骗过 → 漏报）；② 只向前看 12 行（实际写法在挂载点之后 → 9 处全误报）；③ 前后各 12 行才正确。**版本 ① 如果留在仓里会比没有守卫更糟**：它一直绿，直到我故意删掉一处 setLevel 才发现它没在守。
- **预检抽屉静默关闭**：`runPreflight` 里两句相邻分支一处有解释、一处没有——快照轮换导致
  「冻结的连接被清空」时抽屉直接收起，用户得不到任何说明。补上
  「快照已轮换，原先冻结的连接已被清空；请重新选择后再预检」。
  这是历史上「TTL 静默关闭预检」的**第二次出现**：上次只修了那一条路径，没修这类 bug 的土壤。
  守卫 `connectionPreflightCloseContract.test.ts` 因此写成**逐条遍历** `runPreflight` 里每一处
  `setPreflightOpen(false)`，其后必须有解释——钉流程而不是钉某一行。
  实证：删掉新加的解释 → 守卫红并指出行号 → 还原后 1004/0 绿。

### Changed

- **诊断方法沉淀：从「找重复」到「找不对称」**。把页面所有清理类语句抽成序列、用长度 2/3/4 的
  滑动窗口找重复片段后确认：真正的债不是重复，而是**同义操作在一处解释、在另一处不说**。
  三类问题的修法据此分开：执行体完全相同 ⇒ 合并成一处；时机不同动作相同 ⇒ 合并成**幂等**动作；
  **同义操作做法不一致 ⇒ 补齐 + 守卫写成「逐条检查」**。第三类最容易复发，因为它不是「写了两遍」
  而是「写得不一样」——重复可以一眼看出，不对称只能专门去找。
- **合并导出凭据处置（第二处去重，但形状不同）**：`executeExport` 里两处作废**时机不同**
  （download 回调 = 文件落地立刻清；finally = 任何结局都清），所以**不能简单删一处**——
  只留 finally 会在文件落地到清理之间留窗口，只留 clearSecrets 则失败路径不清。
  改为**幂等清理器** `disposeExportSecrets`：先跑的那次生效（`disposed` 标记），每轮导出重置，
  下载时调用 + finally 兜底。`invalidateForReload` 6 → **5**。
  记录一条判断准则：**完全相同的执行体 ⇒ 合并成一处；时机不同但动作相同 ⇒ 合并成幂等动作**，
  用错修法会造 bug。守卫 `connectionExportSecretDisposal.test.ts` 三条；实证：删掉 `disposed` 守卫 → 立刻红 → 还原后 1002/0 绿。
  **两次合并的诚实账**：页面分别 +3 / +17 行——收益是正确性边界更清楚、漏改变得不那么可能，不是行数。
- **合并快照过期的双路径（第一处去重）**：同一段「过期了要做什么」原来写了两遍
  （进入即过期 / 定时器到期），**一字不差**。新增 `hooks/useConnectionSnapshotExpiry.ts`：
  进入即判 + 定时器到期 + 不重复置位（`expiredRef`）+ 清理时取消定时器，两条路径共用同一个 `onExpired`。
  `invalidateForSnapshotExpiry` 调用 **2 → 1**。重复的代价不是行数而是**漏改**——将来多一步清理，
  只改一处就会变成「刚进页面过期是好的，挂着挂着过期就漏了」，这种不对称 bug 最难查。
  守卫 `connectionSnapshotExpiryContract.test.ts` 四条；实证：把定时器改回自己再写一遍清理 → 立刻红 → 还原后 999/0 绿。
  **一处「改对了却让测试红」也记下**：原断言要求 `discardPreflightOnSnapshotExpiry()` 出现**恰好 2 次**——
  那是重复的形状而非契约本意；改为「恰好 1 次 + 钩子里两条路径都调同一回调」，
  这是把断言从「重复的形状」纠正回「它真正要保护的事实」，不是放宽。
- **作废动作改说「为什么清」（第一次改编排而非搬代码，可观察行为一处未改）**：
  新增 `hooks/useConnectionSecretActions.ts`，页面不再调 `refreshList / changeFilter / closeDrawer /
  selectConnection` 四个同义方法名，改说五个具名动词：`invalidateForSnapshotExpiry` ×2 /
  `invalidateForReload` ×6 / `invalidateForFilterChange` ×1 / `invalidateForSelectionChange` ×1 /
  `invalidateAll` ×1。**动词数 11 = 旧调用数 11**——不是拆分，是把意图写回调用点
  （原来 8 处 `refreshList()` 代表 4 种不同原因，读代码看不出来）。底层映射写死在 hook 的一张表里，
  将来某条要分叉只改一行。守卫 `connectionSecretVerbsContract.test.ts` 四条：页面不得再出现底层方法名 /
  五动词映射写死 / hook 不得自带 generation 与计时器 / mount-unmount 顺序不变。
  实证：把 `invalidateForFilterChange` 映射改成 `refreshList()` → 立刻红 → 还原后 995/0 绿。
  两处自我纠正也记下：契约测试先红（行为表口径从方法名换动词名，非误报）；「只封装」守卫
  第一版把注释里的 `generation` 算成实现（读取口径要剔除注释，第三次栽在同一类问题上）。
- **解耦前先把「作废时机」钉成契约（行为零改动）**：`connectionSecretInvalidationContract.test.ts` 五条。
  发现 `selectConnection` / `refreshList` / `changeFilter` / `closeDrawer` **四个方法实现一行不差**
  （都是 `invalidate`）——名字不同只是调用方想表达的不同，这正是它被当成通用解绑器的原因。
  契约钉住：作废粒度表（`refreshList` 8 / `changeFilter` 1 / `closeDrawer` 1 / `selectConnection` 1，
  **少一处 = 凭据泄漏，多一处 = 乱清**）、四法等价（解耦可逐步进行的前提）、作废必须
  generation+选中+计时器+已揭示集合**一起清**（不得只清一半）、卸载也是作废、单字段隐藏不越界。
  实证双向：写表时把 8 数成 7，契约当场纠正；删掉一处 `changeFilter()` → 立刻红 → 还原后 991/0 绿。
- **先诊断耦合，再下刀**：用 TypeScript 编译器 API 建「谁依赖谁」图后发现——页面 309 个声明里，
  **一个 889 行 / 62 声明的巨型分量**把几乎所有编排连成一片；耦合中心是 `secretActions`（入度 9），
  而它其实是被当成**通用解绑器**使用（拉完列表要关抽屉、换筛选要清揭示态、关抽屉也清一次），
  9 条互不相关的路径因此被迫共享一个对象。诊断结论改变了下一刀的选择。
- **行内秘密动作闸门下沉**：`hooks/useConnectionSecretGate.ts`——快照门 / 全局互斥 / 只清自己的键，
  页面 3537 → **3514**。`secretActionKeyRef` 镜像仍留页面（列渲染闭包读 ref 避免重渲染，注释说明原因）。
  守卫 `connectionSecretGateContract.test.ts` 五条：快照门两条路径同一句话 / 全局互斥两处 /
  收尾只清自己的键 / 不吞错（只有 try/finally 无 catch）/ 键格式唯一。
  实证：把收尾改成无条件置空 → 立刻红（那会让后发那次永久转圈）→ 还原后 986/0 绿。
- **抽屉挂载点下沉（页面 JSX 收口）**：`features/connections/ConnectionDrawerHost.tsx`（204 行），
  详情 / 探活 / 字段复制 / 导出四个抽屉共 72 个 props 按 `detail / redisProbe / fieldCopy / exportPanel`
  四组入参。页面净行数 0（分组入参比平铺长）——**收益是页面 `return` 里只剩五块结构图**：
  外壳 / 页头 / 工具栏 / 表区 / 抽屉 / 命令面板。
  新守卫 `connectionDrawerHostContract.test.ts` 四条：四个抽屉必须始终挂载（不允许包进 `open ?`
  条件，否则「打开」那一步丢入场动效与焦点）/ `safeEndpointSummary` 必须共用同一份实现
  （两份会漂移成一份脱敏、一份漏脱敏）/ 挂载点只转发不持有状态 / 入参按抽屉分组。
  实证：塞一个 `useState` 进去 → 立刻红 → 还原后 981/0 绿。
- **命令面板接线块 + 空态命令面下沉**：`features/connections/ConnectionCommandPalette.tsx`（111 行），
  页面 3552 → **3537**。新守卫 `connectionCommandPaletteContract.test.ts` 五条，钉的是**因果**而非字符串：
  开关类命令的文案必须反映「点下去会怎样」（`只看命中行` ⇄ `显示全部行`、
  `自动刷新：每 30 秒` ⇄ `关闭自动刷新`）——写反用户会点出预期外的结果；跳转必须先用
  `item.environment` 再回查 `records`（顺序反了会静默降级成无条件跳转，看着跳了其实筛选丢了）；
  空态命令面六条完整；最近使用记录失败不阻塞跳转；模块只接线不持有状态。
  实证：把文案改成写反的形态 → 立刻红 → 还原后 977/0 绿。行数预算 3600 → **3560**。
- **工具栏 41 props 的装配收成一处**：新增 `hooks/useConnectionToolbarProps.ts`，页面改为
  `<ToolbarFilters {...toolbarProps} />` + 两个插槽。页面净 +8 行——**收益完全不在行数**：
  上一轮冻结的类型契约真正被用起来（返回类型即 `ToolbarFiltersProps`，少一个字段编译不过），
  「工具栏需要什么」从 41 行散落变成一处清单。三条装配细节原样保留：插槽留在页面渲染
  （是 UI 不是数据）/ `optionsLoading` 语义是「在途」不是「没数据」/ `filterAllMode` 从选择状态派生。
  守卫两处「读得不对」当场修掉：装配对象里的 23 个 **ES6 简写字段**被漏读（与上一轮「越界读取」
  是同一类错误的两面）、「在途≠没数据」的算式随装配搬家后断言仍指旧位置（算式一字未改）。
- **连接页结构债第六刀**：表格区域壳（结果内查找条 / 后台刷新细条 / 行与列头右键菜单 / 表体 /
  回到顶部 / 独立分页器，共 275 行）下沉到 `features/connections/ConnectionTableRegion.tsx`，
  页面 **3613 → 3544**。新守卫 `connectionTableRegionContract.test.ts` 六条全部对应产线踩过的坑：
  不写 `scroll.y`（iframe 下遮挡分页器）/ `componentSize="small"` 只包 Table（扩到容器会联动筛选行）/
  分页器必须是 Table 兄弟节点 / 右键菜单 `preventDefault` / 换页长显式重载 + 写 localStorage + 清 URL /
  换页长与换页两分支不互相吞并。实证：加 `scroll={{ y: 600 }}` → 立刻红 → 还原后绿。行数预算 3700 → **3600**。
- **调用点守卫改为「按组件名跨文件搜索」**：`ConnectionsTable` 随表区下沉后，只为页面设计的守卫报
  「应有一处调用」——看似组件丢了，其实是守卫的搜索面没跟着搬家。改为跨文件按组件名找，
  组件搬到哪守卫就跟到哪（否则下次下沉还得改守卫，而改守卫容易被顺手放宽）。
- **连接页结构债第五刀**：页头 + 横幅条（会话失效 / 离线 / 跨页来源 / 加载失败 / 快照 / 来源健康）+
  验证面板 + 任务进度面板（共 416 行）下沉到 `features/connections/ConnectionPageChrome.tsx`，
  页面 **3835 → 3613**。该模块**只读**：三个注入回调（重新加载 / 刷新来源 / 取消任务）、
  零请求、零 `useState`（守卫钉住）。
  新守卫 `connectionPageChromeContract.test.ts` 五条：横幅进常驻插槽且多行面板必须在插槽之外 /
  禁用可解释（Tooltip+span+tabIndex）/ 无权限给归因 / 会话过期横幅唯一 / 只读模块。
  实证：把插槽闭合挪到验证面板之后（复刻当年叠压事故）→ 立刻红 → 还原后绿。
  行数预算 3900 → **3700**。
- **5 条断言从「格式耦合」中解放**：下沉后长条件为可读性折行，而原断言要求「A && B && C 在同一行」。
  改为「顺序一致且相邻 40–80 字符内」，变量名仍逐个精确匹配——**只剥掉格式，不留信息损失**。
  另 `<SessionExpiredNotice />` 随横幅条搬入 chrome，`sessionExpiredContract` 改读 chrome
  并补一条「页面必须把 sessionExpired 传进去」。
- **补上「调用点 ↔ 契约」的洞**：上一轮冻结 `ToolbarFilters` 契约时，类型只能保证「传的东西对」，
  保证不了「该传的都传了」——页面少传一个回调时 TypeScript 仍通过（JSX 传 `undefined` 合法），
  直到运行时才炸。新增 `componentCallSites.test.ts`：用 **TypeScript 编译器 API** 解析页面，
  抓出调用点实际传的属性名与契约比对（少传红、多传也红），覆盖 `ToolbarFilters`（41 项逐项）
  与 `ConnectionsTable`（24）/ `ConnectionBatchBar`（37）的数量下限。
  实证：删掉调用点一个 prop → 报「漏传了：selectionCount」→ 还原后绿。
  两处自己的错也记进注释：正则抓不全（只抓到 1/41，改用 AST）、守卫越界读取相邻接口
  （把 `label`/`value` 误当必填项，改为按花括号配对只取主接口体内）。
- **连接页结构债第四刀（真正动页面主体）**：`columnRenderers` 407 行（11 个列的渲染器）整段下沉到
  `features/connections/connectionColumnRenderers.tsx`，13 个闭包依赖换成显式参数
  `ConnectionColumnRendererInputs`。页面 **4200 → 3835**（407 行 → 38 行调用点）。
  三条界面契约随实现搬走并由新守卫钉住：健康即沉默（且 silent 判定必须在 quiet 之前）/
  行内动作阻断冒泡 / 不可用原因可到达（guard span + 可聚焦 hint）；另加「模块不持有状态」
  （不得 useState/useEffect/fetch）。
  页面组契约的 `combinedSource` 并入新模块，**11 条断言一条没改**，只承认实现换了位置。
  行数预算上限跟着实际收紧：4250 → **3900**。实证：删掉 `if (row.silent) return null;` 立刻红 → 还原后绿。
- **`ToolbarFilters` 的 props 契约冻结**：41 个 `any` → `features/connections/toolbarFiltersProps.ts`
  （按界面读序分六组：筛选状态 / 关键字建议 / 命令面板 / 选项与维度计数 / 常用视图 / 标签函数）。
  组件删掉自带 interface 改为 `import type` + 再导出（调用方路径不变，384 → 358 行）。
  签名**照抄调用点真实形状**（`facetSelectOptions(counts, values, labeler)` 是三实参）。
  新增 `toolbarPropsContract.test.ts` 五条守卫：契约零 `any` / 组件不得自带接口 / 边界清单完整 /
  下拉口径三实参 / 分组按界面读序；并实证「改成 `any` 立刻红 → 还原后绿」。
- **连接页结构债第三刀**：`startLongJob`（REFRESH / VERIFY 启动编排：四道前置门 → 抽屉处置 →
  验证现场 → 进度起跑 → 失败文案 → `jobStarting` 收尾）搬进 `hooks/useConnectionLongJob.ts`。
  页面三处 ref（失败扫描 / 快照版本冻结 / 终态处理标记）改成 sink 的四个具名回调——
  hook 不知道页面有 ref，页面也不暴露 ref。页面 4235 → **4200**。
  契约 D3 断言按归属改读 hook，并把「未包装的 `error.message` 直出」扩成**两条**否定断言
  （页面 + hook），页面侧计数从 3 降到 2 并写明理由。
- **连接页结构债第二刀**：常用视图四段编排（加载 / 应用 / 保存 / 删除 + 三个展示态）搬进
  `hooks/useConnectionSavedViews.ts`——它只从页面拿「当前 query」与「replaceQuery」两样，
  三条语义随之搬走（原始 urlFragment 缓存 / 失败必须回响 / 空名不可存）。页面净行数 0（4235），
  收益在**边界**而非行数：七个 saved-views import 从页面消失，编排只存在于 hook 里；
  契约测试按归属改读 hook，并新增两条反向守卫（页面不得直接调 saved-views 端点、失败文案必须在 hook 里）。
- **连接页行数预算**（上限 4250，当前 4235）：与 CSS 预算同一纪律——净增必须随任务评审上调，
  「又胖回去了」要在 CI 里可见。实证会红：首版把上限写成 4000，测试当场报出真实行数 4235。
- **连接页结构债第一刀**：WebSocket 在线态与「断线重连后任务一次对齐」搬进
  `hooks/useConnectionLiveStatus.ts`（三条不变量随之搬走：一次连接周期只对齐一次 / 断线即复位 /
  `JOB_NOT_FOUND` 诚实收敛）。页面从 4040 → 4031 行，且**在线态从此只有一个来源**——
  `onStatusChange` / `subscribeUserEventConnectionState` 两个 import 从页面消失。
  契约测试按归属改读 hook，并新增「页面不得再自己订阅连接状态」一条。
- **「接入与规则」页读序收口**：接入四步改原生 `<details>` 默认折叠（只在「要接新来源」时展开；
  单源降级态仍展开），折叠头下沉到左列底部与右列对齐。此前四步常驻页面下半屏，把真正要看的
  规则挤到首屏之外。
- **包名 / 坐标开源化**：`com.innodealing.*` → `io.github.dengmeiluan.*`
  （415 主源 + 198 测试 + demo-host + `_template`，5744 处替换）。**jar 里 `com/innodealing` 命中 0。**
- **父 POM 换成 `org.springframework.boot:spring-boot-starter-parent:2.7.18`**，
  **依赖解析不再声明任何私有仓库**（`<repositories>` 整段删除）；发布目标仍为内部 nexus thirdparty，
  参数化为 `deploy.repository.*`（`-D` 可覆盖到 GitHub Packages）。
  → 「clone 即构建」成立，这是开源的第一道门；内部发版通道不受影响。
  Boot 2.7.18 是 Java 8 可用的最后一个 Boot 线，仍是 `javax.*`，宿主不需要 Jakarta 迁移。
- `_template/pom.xml`、`infrastructure-demo-host/pom.xml`、根 `README`/`README_EN`/`AGENTS`/`CONTRIBUTING`
  全部跟到新坐标；`AGENTS.md` 增加两条踩坑：JUnit 4 静默不执行、H2 版本钉住的理由。

### Fixed

- **文档一致性守卫**（`console/tests/docsConsistency.test.ts`，5 条）：文档里的 starter 版本必须等于
  pom 版本、每个相对链接必须指向真实文件、文档声称的 starter 目录必须存在、包名不得写回
  `com.innodealing.*`。三条都做过「故意改坏 → 红 → 还原」的实证。
- **交割文档 `docs/ACCEPTANCE.md` 全文重写**：此前列了一个**不在本仓**的目录（es-rebuild starter 在
  独立仓）、信息停在 1.0.2/2.6.2 时代、还留着一句已过期的「工作区有大量未提交改动，勿动」。
- starter README 两处依赖版本 `2.0.0.RELEASE` → `2.0.99.RELEASE`。
- **测试数 3395 → 3323 的静默丢失**：Boot 2.4+ 的 `spring-boot-starter-test` 不再带
  `junit-vintage-engine`，17 个 JUnit 4 测试类**不报错地不执行**。显式引 vintage 后恢复 3409。
  「测试变少但全绿」是最危险的假绿，这条已写进 CONTRIBUTING 约定 4。
- **H2 升 2.1.214 让 6 条 SQL 执行探针失效**：2.x 拒收 MySQL 行内 `COMMENT` / `KEY idx_...`，
  而这批探针的价值恰恰是「把生产 MySQL/PG DDL 原样喂给 H2」。钉 `h2.version=1.4.200`（test scope），
  pom 注释写明债务（升 2.x 需换 Testcontainers 起真库）。
- 2 条 Jackson `InvalidDefinition`：Boot 2.7 裸 `new ObjectMapper()` 不认 `LocalDateTime`，
  测试改注册 `JavaTimeModule`（与运行时同款）。
- `DatabaseResourceScannerSqlContractTest` 源码锚点写死包路径 → 改为从测试自身包名推导。
- `InfrastructureUserRecentServiceTest` 一条**长期潜伏的偶发红**：断言拿 `before` 单边比较
  「since 不得晚于 before-30d」，而 since 来自服务内部 `now()`，晚一纳秒就不成立——
  此前靠 Windows 时钟 1ms 粒度巧合才绿。改为 `[before, after]` 双边界夹逼，语义不变。
- **≤1180 读序错位**（接入与规则页）：目录与侧栏之间被「四步指引」隔开，1024 下侧栏起始
  位置被推到 ~1500px。改单列流 + `order`：目录 → 侧栏 → 四步指引。
- **390 横向溢出**（同一页）：匹配字段列 `nowrap` 撑出视口；改窄档换行 + `overflow-wrap`，
  代码块显式 `max-width: 100%`。
- `NacosDataPlaneClientSemanticsTest` 的测试替身截错层（`requestMetadata` 而非
  `requestMetadataPage`），导致新增 `totalCount` 解析后两条浏览语义测试直接红；改在真正的分叉点截。

### Breaking

- **包名与 groupId 变更**：宿主升级需改 import 与依赖坐标
  （`io.github.dengmeiluan.infra:infrastructure-spring-boot-starter`）。
- **父 POM 由 Boot 2.3 → 2.7**：宿主需与 starter 用同一条 Boot 线；仍为 `javax.*`，
  但 Boot 2.7 的依赖仲裁值（H2 2.x、Jackson 2.13、Spring 5.3.31 等）会随之上移。
- **MCP 写动作语义收紧**：`infra_connections.refresh` 现在**必须**显式给非生产 `environments`，
  留空即 403；原先「留空 = 全环境」的用法不再可用。
- **`/sources` 默认命中字段去掉 `instanceName`**：它从未进入检索投影，此前是对接入方的假承诺。

### Notes

- 公开发布（推送公共远端）仍需用户明确授权；`LICENSE` 已是 Apache-2.0。
- **仍未做**：连接页 4k 行组件深拆；控制台没有 MCP 面板。
- **设计取舍（不是缺口）**：规则编辑面只产出 yml、不写回配置——这与「控制台不写入来源配置」
  的硬约定一致：配置与代码是唯一事实源，界面不制造第二份真相。

## [Unreleased before 2.0.99] - 2026-11-12

### Added
- **微信扁平化设计系统**：`console/src/design/tokens.ts` 亮/暗色板换 `r364-flat` 取值（canvas/surface/hairline/ink/blue），
  玻璃紫渐变退役；`flatDesignTokens.test.ts` 钉住取值并禁止回潮。结构性扁平原语：分段轨导航、卡片去边框去阴影、
  面板去投影（`shell.css`/`polish.css`）。
- **MCP 外部接入**（三中心只读）：Java `POST /mcp`（streamable-HTTP JSON-RPC：initialize/ping/tools/list/tools/call）+
  `GET /mcp` 发现；API-key Bearer 鉴权 + fail-closed 权限 + `InfrastructureAuditLogger` 审计；
  零依赖 Node `mcp/infra-mcp-stdio.mjs`（stdio→HTTP 桥）+ `mcp/infra-mcp-cli.mjs`（install/probe）。
  工具契约 parity 门禁（`mcp/tests/toolContract.test.mjs`）。
- 设计结论已并入 `docs/ARCHITECTURE.md`（本仓不保留历史设计稿）。

### Changed
- 平台链接页薄壳化：卡片/凭据/倒计时下沉 `features/platform-links/PlatformLinkCard`（页面 519→340 行）。
- 平台链接页扁平化：卡片间距 10px、搜索框无边框软底 + 3px 聚焦环。

### Fixed
- `McpController` 去构造型（类级 `@RequestMapping` + `@ResponseBody`），修复 `infrastructure.mcp.enabled=false`
  时被组件扫描导致 8 个 config 测试上下文启动失败。

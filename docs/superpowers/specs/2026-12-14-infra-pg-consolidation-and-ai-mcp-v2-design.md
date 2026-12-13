# Infra 全量数据聚合 PG 与 AI-Native MCP v2 全栈架构设计（方案 A）

> **日期**：2026-12-14（Builder Check 盲审收敛定稿版）  
> **范围**：`infrastructure-spring-boot-starter`（PG 存储底座 / MCP v2 / 控制台 UI / 扫描与查询内核）、`infrastructure-quotehub-host`（独立生产宿主）、`quotehub/scripts`（发版、迁移与 PG 备份脚本）  
> **用户核心裁决**：
> 1. 一次性解决，**不保留任何旧兼容包袱**（「没人在用，就我们这个服务在用」）；
> 2. 选定 **方案 A**（Infra 全量数据聚合 PG + AI-Native MCP v2 + 控制台 `ui-ux-pro-max` 收口 + SRE 运维硬化）；
> 3. **线上 MCP 无在用流量，直接硬切换**；**仅迁移宿主 MySQL 中已启用的有效 MCP Key**，不迁历史审计数据与废止 Key，4 张新表完全面向 **PostgreSQL 16 架构升级**干净设计。

---

## 1. 意图与背景（Why Now）

### 1.1 现状痛点与实测触发点
1. **数据割裂导致的跨库摩擦与性能瓶颈**：
   - `infrastructure-quotehub-host` 当前将 Infra 自身数据拆在三处：连接/资源/平台链接/统一搜索在 **Infra PG**；MCP 密钥（`infra_mcp_key`）、MCP 调用审计（`infra_mcp_call`）、统一安全审计（`infra_security_audit`）、配置发布审计（`infra_config_publish_audit`）散落在 **宿主 QuoteHub MySQL**；Nacos 配置（全环境约 ~1,351 条）无本地镜像，检索走实时 HTTP 活桥。
   - 这种割裂带来五重直接后果：
     1. **MCP 限流并发锁失效与 6× DB 放大**：`McpKeyService` 在 JDBC 返回的瞬态对象上做 `synchronized(record)` 锁形同虚设，每次 `tools/call` 触发 6 次同步 MySQL 读写且每轮重写巨型 `recent_calls`/`daily_counts`/`tool_counts` JSON 文本，同时先扣配额后校验参数；
     2. **配置检索与跨环境对比超预算**：`search-content` 每次实时拉取至多 500 份 Nacos 配置，极易突破同步预算；`CONFIG` 统一搜索依赖 800ms 实时 Nacos 活桥（无相关性排序）；
     3. **跨实体关联无法一跳回答**：「查某应用依赖的全部 DB/Redis/MQ 与配置」需要 AI 做 4–8 轮人肉拼接；
     4. **审计与安全治理割裂**：审计表无 `pg_search` BM25 全文检索；独立宿主缺 `InfrastructureAuditEnrichment`，连续 4 天 HTTP 500 `DATA_STORE_UNAVAILABLE` 在审计表里为 0 条；
     5. **运维脆弱**：四张人工资产表零备份、切 PG 库即归零；`release_infra.py` 仍调用旧 `springboot.sh`，绕过线上 `systemd` 与 `config/infra.env`。
2. **MCP 子系统在真实 AI Agent 接入中存在协议阻断与高摩擦**：
   - **实测阻断（截图 + `@deepseek-ai/dsh-mcp-client` / Python `mcp.ClientSession` 实证）**：`outputSchema` 将可空字段声明为非空，且 50 个 `oneOf` 变体全部 0 `required` / 0 `additionalProperties: false` 并漏 10+ 动作，严格客户端直接报 **`MCP_INVALID_RESULT`**，迫使下游绕回裸 JSON-RPC。
   - **Token 税极高**：7 工具 / 65 动作的 ADMIN `tools/list` 达 **89,073 字符（~120 KB，约 35.6k–49.3k tokens）**，其中 `outputSchema` 独占 64.2%，并混入 23 处内部研发日期/波次日志。
   - **只读自动放行几乎归零**：54/65（83.1%）为只读动作，但因读写混装在 5/7 工具内，**51/54（94.4%）被迫标为 `readOnlyHint=false, destructiveHint=true`**，AI 每次查表都要弹窗审批。
   - **多处安全旁路与协议缺陷**：`McpResourceReader`、`infra_resources`、`search-content` 等 7 处绕过 `environments`/`namespaces` 隔离；`notifications/cancelled` 零认证且裸 `id` 全局碰撞；`GET /mcp` 面对 `Accept: text/event-stream` 返回 `200 JSON` 而非 `405`；不支持 `X-Mcp-Token` 裸令牌头；2s 软预算转 `-32004 ASYNC_ACCEPTED` 无 `infra_tasks` 工具形成死胡同；同步响应无大小上限（最高 10 MB）。
3. **控制台 UI/UX 与工程债**：
   - 33 家 MCP 客户端配置生成器多处“死配置”且与 CLI 漂移；跨页 5 套错误提示割裂；KeepAlive 页共用 `.infra-quick-palette-host` 导致 `⌘K` 失效/双开；全站 0 `ErrorBoundary`；首屏 1.82 MB（静态引入 3,475 行 `ConnectionsPage`、全局 CSS 243 KB）；`McpAccessPage.tsx` 达 7,130 行且缺少浏览器在线探活闭环；移动端底栏 7 项、iOS 15px 缩放、11px 正文、`jsx-a11y` 全关、159 个残留 `p*.log`；Git 工作区 488 文件跨 15 版本未提交。

### 1.2 成功标准（What Success Looks Like）
- **数据层**：Infra 自身 100% 状态收敛至单一 Infra PG（`infra` schema，Flyway 托管），4 张治理/审计表全面 PG 原生化（`JSONB` / `pg_search` BM25 / 原子限流 / 异步批量写入 / 聚合直出），脱敏配置快照 + 应用依赖图一跳可读，一键备份/恢复随时可迁库。
- **AI Agent 侧**：标准严格 MCP 客户端（DSH `@deepseek-ai/dsh-mcp-client`、Claude Code、Cursor、Codex、Antigravity、官方 Python/TS SDK）**零绕过直连通过**；`tools/list` 压降至 **≤25 KB（降幅 ≥78%）**；100% 常规只读动作获得 `readOnlyHint: true` 自动放行；高频排障从 4–8 轮压缩到 **1–2 轮**；零跨环境旁路、零未鉴权取消误杀、零响应撑爆上下文。
- **控制台与运维侧**：33 家客户端配置与 CLI 单源同构、0 死配置且支持浏览器一键只读验证 Key；全站统一错误归因 + `ErrorBoundary` + KeepAlive 隔离 + 首屏瘦身；`release_infra.py` 完全对齐 `systemd` + `infra.env` + 自动回滚；488 存量文件与本次改造按主题清晰提交。

---

## 2. 目标、非目标与反目标

### 2.1 目标（Goals）
1. **Pillar 1 · Infra 数据全量聚合至 PG（Flyway `V28`–`V30`，面向 PG 架构升级）**：
   - 在 Infra PG 以 PG 原生形态新建 `infra_mcp_key`、`infra_mcp_call`、`infra_security_audit`、`infra_config_publish_audit`：使用 `JSONB` 存结构化策略、引入显式 `allow_write` 总闸列、从 `infra_mcp_key` **彻底剥离**冗余大 JSON 账本（`recent_calls`/`daily_counts`/`tool_counts` 改由同库 PG 直接聚合 `infra_mcp_call`）、彻底删除 `LEGACY_SYSTEM_ROW_SQL` 历史兼容补丁、保留新行 HMAC-SHA256 防篡改封签。
   - 提供轻量幂等脚本 `migrate_infra_mcp_keys_to_pg.py`，**仅迁移宿主 MySQL 中已启用且未撤销/未过期的有效 Key**（同步将 `allowed_tools` 升级映射为 v2 工具名并推导 `allow_write`）。
   - 新增 `infra_config_snapshot`（脱敏 Nacos 配置快照 + `pg_search` BM25 + 凭证剥离后的安全主机索引）与 `infra_dependency_edge`（`APP <-> CONFIG <-> CONNECTION` 物化依赖图）。
   - 统一控制台 REST 与 MCP 的 `search-content` 至 PG `infra_config_snapshot`（退役 `ConfigContentSearcher` 实时扫描与 `SCAN_POOL`），配置详情读取/编辑（`GET /config-center/config`）仍直连 Nacos 保持 `qa`/`uat` 原文编辑体验。
   - 扩展 `infra_unified_search_doc` 原生覆盖 `CONNECTION / RESOURCE / PLATFORM_LINK / CONFIG / MCP_KEY`，彻底下线实时 Nacos 活桥（`CONFIG_BRIDGE_POOL`）与跨库 `MCP_KEY` 活桥。
   - PG 原子 `UPDATE ... RETURNING` 替代 `synchronized(record)`；批量异步审计写入；读池（5s）与维护池（120s）超时拆分 + Hikari `idleTimeout=240s` + 托管保活线程池。
   - 新增基于纯 Python `pg8000` 的 PG 非派生资产备份/恢复脚本与平台链接导出/导入 API。
2. **Pillar 2 · AI-Native MCP v2（干净重构，硬切换零旧债）**：
   - 读写彻底拆离为 12 个语义清晰的工具（只读 Key 仅见只读工具，`readOnlyHint=true`），覆盖既有全部 65 个能力并新增 `app-dependencies`、`database-schema-diff`、`infra_tasks`。
   - 统一严格的 `structuredContent` + Draft 2020-12 `outputSchema`（引入 `com.networknt:json-schema-validator:1.5.1` 离线单测门禁，零 `MCP_INVALID_RESULT`）。
   - 全链路封闭 `McpScopeEnforcer`（`environments`/`namespaces`/生产写禁令）与 `notifications/cancelled` 鉴权 + `keyId:id` 隔离。
   - 完整 Streamable HTTP 合规（`GET /mcp` SSE 返回 `405`、`DELETE /mcp`、动态协商 `MCP-Protocol-Version`、`Origin` 校验、`X-Mcp-Token` / `X-Infra-Mcp-Key` 裸头）。
   - AI 防撑爆与自愈：分层同步软预算（12s/25s）+ 轻量调用免占重任务槽 + `infra_tasks` 工具 + 128 KB 硬上限 + `compact`/`includeDdl=false` 默认投影 + 参数容错与结构化 `isError: true` + `nextCall` 提示；修复 Stdio/CLI 5 个 Bug；按域垂直拆分 9,599 行 `McpToolInvoker.java`。
3. **Pillar 3 · 控制台 UI/UX（`ui-ux-pro-max`）与前端工程收口**：
   - 抽出 33 家客户端配置单源共享纯函数模块（前端与 CLI 共用）；新增浏览器「在线验证 Key / 只读试调」抽屉；修复 7 天用量图表筛选口径（直接由 PG `infra_mcp_call` 聚合返回）、04→03 上下文、IP 白名单前置与两段式签发抽屉（含 `allowWrite` 写总闸 + 工具↔权限联动推荐）。
   - 统一全站错误归因（`requestFailureReason` + `failureHints.ts`）、修复 KeepAlive `⌘K` 冲突、补每路由 `<RouteErrorBoundary>`、隐藏页暂停 SSE/轮询、统一 `resolveContextPath()`；配置中心搜索栏补充快照同步时间与手动立即同步入口。
   - 懒加载 `ConnectionsPage`、拆分页面 CSS、按 Tab 拆分 `McpAccessPage.tsx` 并补 `useMemo`/`React.memo`；移动端底栏收口 ≤5 项 + 清 `location.search` + 16px iOS 字号 + 正文 ≥12–13px + 恢复核心 `jsx-a11y` 规则 + 清理 159 个 `p*.log`。
4. **Pillar 4 · SRE 运维、审计可观测与代码治理**：
   - 升级 `quotehub/scripts/release_infra.py` 为 `systemd` + `infra.env` + `starter→host` 联动构建 + 原子替换与自动回滚 + `infraPg=UP` 强校验；同步升级线上 `/opt/app/quotehub/tools/health_probe.py` 纳入 MCP v2 探活。
   - 补齐默认 `RequestAttributeInfrastructureAuditEnrichment` 并让 HTTP 5xx（如 `DATA_STORE_UNAVAILABLE`）真实落安全审计。
   - 清零 3 大高频 WARN 日志噪音，收敛无界 `newCachedThreadPool` 为托管有界线程池；整理并提交 488 个历史未提交文件与本次改动，更新 `CHANGELOG.md` / `docs/MCP.md` / `docs/VERIFICATION-GAPS.md`。

### 2.2 非目标（Non-Goals）
- **不保留任何向后兼容、灰度双写或零中断平滑过渡层**：无旧工具名别名、无 `?surface=compact` 参数、无旧 `oneOf` 输出结构、无 `-32004` 错误码、不迁移 MySQL 历史审计表与已禁用/撤销/过期 Key。
- **不移除宿主 MySQL 上的 QuoteHub 身份表查询**：`infrastructure-quotehub-host` 的 `HostAuthenticationService` 仍通过只读查询 QuoteHub 主库 `sys_user` / `sys_permission` 完成 SSO JWT 鉴权，`QuoteHubInfrastructureAuditLogger` 仍保留向主站 `sys_audit_log` 的 SPI 旁路镜像。
- **不将 PG 变成 Nacos 配置的写主库**：Nacos 仍是配置发布/删除/回滚、CAS 乐观锁与 `qa`/`uat` 原文编辑读取的唯一真源；PG `infra_config_snapshot` 仅作脱敏读缓存、BM25 全文检索索引与依赖图源。
- **不放松 `ConfigSecretMasker` 的任何既有脱敏红线**：`ConfigSecretMasker` 整串打码规则与现有测试集保持原样不变；PG 快照与任何审计表中绝不出现明文口令/Token/私钥/含密码原始 URL。
- **不在本次范围内重写底层数据库扫描器协议驱动**（如新增全新云厂商探针）。

### 2.3 反目标（Anti-Goals — 技术上跑通但仍算失败的情形）
1. **明文生产凭据或内嵌密码 URL 泄露进 PG**：若 `infra_config_snapshot` 或 `infra_dependency_edge` 存了未脱敏密码/Token/含凭据 URL，或 `ENDPOINT`/`META` 档位 Key 经 `search-content`/`infra_search` 读到了账号/端点，即属安全事故。
2. **内嵌密码 URL 导致依赖图大面积漏边**：若因未在内存脱敏前提取安全主机坐标导致 Redis/MongoDB/AMQP/JDBC 依赖边丢失，即属架构缺陷。
3. **仅靠手工 Mock 宣称 `outputSchema` 修好**：不跑真实 JSON Schema Draft 2020-12 校验器全动作实测，或线上 `@deepseek-ai/dsh-mcp-client` 仍报 `MCP_INVALID_RESULT`，即属未完成。
4. **前端 Vite 拆块触发 `@ant-design/icons` TDZ 白屏**：违背 `vite.config.ts` 第七轮实测教训把图标拆离 `antd` 主块。
5. **维护池长语句或冷启动同步拖死交互读**：配置同步或扫描回填影响在线读池 1.5s/5s 预算。

---

## 3. 约束与运行环境

| 约束维度 | 实测基线与硬性规则 |
|---|---|
| **Java / Spring Boot** | Java 8（禁止 `var` / `List.of` / `Stream.toList` / 文本块）；Spring Boot `2.7.18`（`javax.*`）；HikariCP `3.4.5`（无 `keepaliveTime` API）；MyBatis `2.3.2`；Flyway `8.5.x`（starter 中 `provided`） |
| **PostgreSQL 底座** | PolarDB PostgreSQL **16.16**，当前生产指向 UAT 实例（`schema=infra`），已装 `pg_search 0.24.4` 与 `pg_trgm 1.6`；`bm25` 索引每表限 1 个，且 `key_field` 须为 `UNIQUE` 且居索引首列（统一使用 `BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE`） |
| **构建与离线单测** | `spring-starter-integration-platform` 根无 `pom.xml`，须分模块构建；离线 `mvn -o` 须全绿（`com.networknt:json-schema-validator:1.5.1` 已在本地 `D:\mvn_repository`）；starter 产物必须满足 `BOOT-INF=0` 且内嵌 `console` `index.html`；H2 测试探针钉 `1.4.200` |
| **前端栈** | React `19.2.3` + Ant Design `6.7.2` + TypeScript `5.9.3` + Vite `7.3.0` + Node `>=22.6`；必须通过 `npm test`、`npm run typecheck:guard`、`npm run lint:guard`、`npm run dead-modules:guard`、`npm run build` |
| **生产部署形态** | 线上 `7791` 由 `systemd`（`/etc/systemd/system/quotehub-infra.service`）直接托管固定文件名 `/opt/app/quotehub/infrastructure-quotehub-host-1.0.0.RELEASE.jar`（无外层包装脚本），依次加载 `/opt/app/quotehub/.env` 与 `/opt/app/quotehub/config/infra.env`；线上定时巡检在 `/opt/app/quotehub/tools/health_probe.py`；严禁打印真实凭据到日志、文档或仓库 |
| **数据规模** | 逻辑资源 ~22.8k 行、物理目录 ~47.8k 行、Nacos 配置全环境 ~1,351 条（脱敏总体积 ~5–8 MB）、活跃 MCP Key ≤18 条 |

---

## 4. 备选方案对比与选型结论

| 维度 | **方案 A：全量 PG 聚合 + AI-Native MCP v2 + 控制台 & SRE 全收口（已选定）** | 方案 B：仅修 MCP P0 协议/安全缺陷，维持双库现状与 Nacos 活桥 |
|---|---|---|
| **存储与查询架构** | 4 张治理/审计表按 PG 16 原生架构升级迁入 Infra PG；新增脱敏配置快照 + 依赖图 + 统一搜索全 PG 化；PG 原子限流 + 批量审计 + SQL 直出统计 | 继续双库运行；`search-content` / `CONFIG` 仍每次实时打 Nacos HTTP；限流仍靠应用层锁 |
| **AI Agent 体验** | 读写拆工具（100% 常规只读 `readOnlyHint=true`）、`tools/list` 降 80%+（≤25 KB）、1 轮 `app-dependencies`、<20ms 配置搜索、零 `MCP_INVALID_RESULT` | 仅消除 `MCP_INVALID_RESULT` 与环境旁路；仍背 120 KB Token 税、无只读自动放行、4–8 轮查应用依赖 |
| **实施复杂度** | 4 个清晰波次 TDD 落地；因**硬切换 + 不迁历史审计 + 零旧兼容包袱**，代码大幅瘦身、架构一步到位 | 改动小但所有性能、双库割裂、控制台与发版隐患全部留债 |
| **选型结论** | **用户明确选定方案 A 并拍板硬切升级**。 | 弃用。 |

---

## 5. 架构总览与四大支柱详细设计

```mermaid
flowchart TB
  subgraph Clients["调用方"]
    AI["AI Agents\n(DSH / Claude Code / Cursor / Codex / Antigravity)"]
    UI["Console SPA\n(React 19 + AntD 6)"]
    CLI["infra-mcp-cli / stdio"]
  end

  subgraph Host["infrastructure-quotehub-host (systemd :7791)"]
    MCP["MCP v2 Streamable HTTP\n(12 读写分离工具 / Draft 2020-12)"]
    REST["Console REST + Live Probe API"]
    AUTH["QuoteHub SSO JWT Auth\n(只读 Host MySQL sys_user + Redis)"]
    SYNC["Config Snapshot & Dependency Graph Sync\n(Maintenance Pool 120s)"]
  end

  subgraph PG["Infra PolarDB PG 16.16 (schema: infra, Flyway V1..V30)"]
    CORE["Connections / Resources / Catalog / Manual Assets"]
    SNAP["infra_config_snapshot\n(Masked + Safe Hosts + pg_search BM25)"]
    GRAPH["infra_dependency_edge\n(APP <-> CONFIG <-> CONNECTION)"]
    SEARCH["infra_unified_search_doc\n(5 类对象统一 BM25)"]
    GOV["infra_mcp_key (JSONB + allow_write) / infra_mcp_call (BM25)\ninfra_security_audit (BM25 + HMAC) / infra_config_publish_audit"]
  end

  subgraph Ext["外部真源（写/实时编辑/实时探针）"]
    NACOS["Nacos / MSE\n(配置写真源 + CAS + qa/uat 原文读)"]
    CLOUD["DB / Redis / MQ / Cloud OpenAPI"]
  end

  AI --> MCP
  CLI --> MCP
  UI --> REST
  REST --> AUTH
  MCP -->|"Interactive Read Pool (5s)"| PG
  MCP -->|"Atomic UPDATE RETURNING"| GOV
  MCP -->|"Live Read / CAS Write"| NACOS
  MCP -->|"Live Probe"| CLOUD
  SYNC -->|"Incremental MD5 Diff\n(Pre-mask Edge Extract -> Mask)"| NACOS
  SYNC --> SNAP
  SYNC --> GRAPH
  SYNC --> SEARCH
```

---

### Pillar 1：Infra 全量数据聚合 PG（Flyway `V28`–`V30`，面向 PG 架构升级）

#### 1.1 Flyway 迁移与 PG 原生表结构（`infrastructure-spring-boot-starter/src/main/resources/infra-schema-pg/`）

1. **`V28__mcp_and_audit_tables.sql`** — 面向 PG 16 干净重建 4 张治理与审计表：
   - **`infra_mcp_key`**（彻底剥离旧 P1 冗余大 JSON 列 `recent_calls` / `daily_counts` / `tool_counts`，新增显式写总闸 `allow_write`）：
     - 身份与安全列：`id VARCHAR(64) PRIMARY KEY`、`prefix VARCHAR(64) NOT NULL`、`name VARCHAR(128) NOT NULL`、`owner_name VARCHAR(128) NOT NULL`、`role_name VARCHAR(32) NOT NULL`、`credential_scope VARCHAR(32) NOT NULL DEFAULT 'full'`、`allow_write BOOLEAN NOT NULL DEFAULT FALSE`、`key_hash VARCHAR(128) NOT NULL`、`secret_encrypted TEXT NULL`。
     - 结构化策略列（**PG 原生 `JSONB`**）：`allowed_tools JSONB NOT NULL DEFAULT '[]'::jsonb`、`permissions JSONB NOT NULL DEFAULT '[]'::jsonb`、`field_allowlist JSONB NULL`、`namespaces JSONB NULL`、`environments JSONB NULL`、`scope_overrides JSONB NULL`、`audit_log JSONB NOT NULL DEFAULT '[]'::jsonb`。
     - 生命周期与原子限流标量列：`requests_per_minute INT NOT NULL`、`daily_quota BIGINT NOT NULL`、`monthly_quota BIGINT NOT NULL`、`enabled BOOLEAN NOT NULL DEFAULT TRUE`、`created_at BIGINT NOT NULL`、`expires_at BIGINT NOT NULL DEFAULT 0`、`last_used_at BIGINT NOT NULL DEFAULT 0`、`revoked_at BIGINT NOT NULL DEFAULT 0`、`request_count BIGINT NOT NULL DEFAULT 0`、`error_count BIGINT NOT NULL DEFAULT 0`、`last_tool VARCHAR(128) NULL`、`window_start BIGINT NOT NULL DEFAULT 0`、`window_count BIGINT NOT NULL DEFAULT 0`、`day_key VARCHAR(16) NULL`、`day_count BIGINT NOT NULL DEFAULT 0`、`month_key VARCHAR(16) NULL`、`month_count BIGINT NOT NULL DEFAULT 0`。
     - 索引：`UNIQUE INDEX uk_infra_mcp_key_hash ON infra_mcp_key (key_hash)`、`idx_infra_mcp_key_owner ON infra_mcp_key (owner_name, enabled)`。
     - **统计口径升级**：控制台与管理接口需要的 `dailyCounts`（近 7/31 天按天趋势）、`toolCounts`（Top 20 工具次数）与 `recentCalls`（最近调用尾巴）不再重复写进 `infra_mcp_key` JSON 文本，而是直接由同库 PG 对 `infra_mcp_call` 做 SQL `GROUP BY` / `ORDER BY at_ms DESC LIMIT` 实时查询（彻底消除每次调用重写大 JSON，并从根源统一单 Key 筛选与近 7 天图表口径）。
   - **`infra_mcp_call`**：
     - 列：`seq_id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY UNIQUE`、`id VARCHAR(64) NOT NULL PRIMARY KEY`、`method VARCHAR(96)`、`tool VARCHAR(96)`、`action VARCHAR(64)`（新增独立 `action` 列便于按动作聚合分析）、`at_ms BIGINT NOT NULL`、`ok BOOLEAN NOT NULL`、`ms BIGINT NOT NULL`、`billable BOOLEAN NOT NULL`、`request_id VARCHAR(128)`、`ip VARCHAR(64)`、`remote_ip VARCHAR(64)`、`ua VARCHAR(255)`、`http VARCHAR(160)`、`origin VARCHAR(160)`、`transport VARCHAR(32)`、`key_id VARCHAR(64)`、`key_name VARCHAR(128)`、`credential_scope VARCHAR(32)`、`args_digest VARCHAR(512)`。
     - 索引：`idx_infra_mcp_call_at ON infra_mcp_call (at_ms DESC)`、`idx_infra_mcp_call_key_at ON infra_mcp_call (key_id, at_ms DESC)`、`idx_infra_mcp_call_bm25 USING bm25 (seq_id, (tool::pdb.literal), (action::pdb.literal), (method::pdb.literal), (request_id::pdb.literal), (key_name::pdb.jieba), (args_digest::pdb.jieba), key_id, ok) WITH (key_field = 'seq_id')`。
   - **`infra_security_audit`**（彻底删除 `LEGACY_SYSTEM_ROW_SQL` 历史兼容逻辑，保留纯净 HMAC-SHA256 `integrity_hash` 防篡改封签）：
     - 列：`seq_id BIGINT NOT NULL GENERATED ALWAYS AS IDENTITY UNIQUE`、`id VARCHAR(64) NOT NULL PRIMARY KEY`、`occurred_at BIGINT NOT NULL`、`channel VARCHAR(16) NOT NULL`、`actor_type VARCHAR(16) NOT NULL`、`actor_id VARCHAR(64)`、`actor_name VARCHAR(128)`、`actor_owner VARCHAR(128)`、`key_id VARCHAR(64)`、`domain VARCHAR(32) NOT NULL`、`module VARCHAR(64)`、`action VARCHAR(96) NOT NULL`、`resource VARCHAR(256)`、`environment VARCHAR(16)`、`method VARCHAR(16)`、`path VARCHAR(256)`、`outcome VARCHAR(16) NOT NULL`、`risk_level VARCHAR(16) NOT NULL`、`guard_triggered VARCHAR(64)`、`client_ip VARCHAR(64)`、`remote_ip VARCHAR(64)`、`request_id VARCHAR(128)`、`duration_ms BIGINT NOT NULL`、`credential_scope VARCHAR(32)`、`args_digest VARCHAR(512)`、`error_code VARCHAR(64)`、`error_summary VARCHAR(128)`、`integrity_hash VARCHAR(64)`。
     - 索引：6 条倒序 B-Tree + `idx_infra_sec_audit_bm25 USING bm25 (seq_id, (action::pdb.jieba), (resource::pdb.jieba), (actor_name::pdb.literal), (error_code::pdb.literal), (error_summary::pdb.jieba), channel, outcome, domain, environment, risk_level) WITH (key_field = 'seq_id')`。
   - **`infra_config_publish_audit`**：
     - 列：`id VARCHAR(64) NOT NULL PRIMARY KEY`、`at_ms BIGINT NOT NULL`、`namespace_id VARCHAR(128)`、`group_name VARCHAR(128)`、`data_id VARCHAR(256)`、`content_md5 VARCHAR(64)`、`operator VARCHAR(128)`、`success BOOLEAN NOT NULL`、`reason_code VARCHAR(64)`、`op_type VARCHAR(16) NOT NULL`。
     - 索引：`idx_infra_cfg_pub_audit_coord ON infra_config_publish_audit (namespace_id, group_name, data_id, at_ms DESC)`、`idx_infra_cfg_pub_audit_at ON infra_config_publish_audit (at_ms DESC)`。

2. **`V29__config_snapshot_and_dependency_graph.sql`** — 脱敏配置快照与依赖图：
   - **`infra_config_snapshot`**：
     - 列：`id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY`、`namespace_id VARCHAR(128) NOT NULL`、`environment VARCHAR(32) NULL`、`group_name VARCHAR(128) NOT NULL`、`data_id VARCHAR(256) NOT NULL`、`config_format VARCHAR(32) NULL`、`nacos_md5 VARCHAR(64) NOT NULL`、`content_size_bytes INT NOT NULL`、`line_count INT NOT NULL`、`has_secrets BOOLEAN NOT NULL DEFAULT FALSE`、`content_masked TEXT NOT NULL`、`secret_line_numbers_json JSONB NULL`（1-based 涉密行号数组）、`referenced_hosts TEXT NULL`（仅存凭证剥离后的纯 `host` / `host:port` 索引词，永不含账号/密码/Token）、`search_text TEXT NOT NULL`（不含 `referenced_hosts`，仅由 `data_id + group_name + content_masked` 组成）、`last_synced_at TIMESTAMP(3) NOT NULL`、`update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)`。
     - 约束与索引：`UNIQUE (namespace_id, group_name, data_id)`；B-Tree `(environment, namespace_id, group_name)`；`idx_infra_config_snapshot_bm25 USING bm25 (id, (content_masked::pdb.jieba), (referenced_hosts::pdb.jieba), (search_text::pdb.jieba), (data_id::pdb.literal), namespace_id, environment, group_name) WITH (key_field = 'id')`。
     - **安全铁律与内嵌密码 URL 冲突消解**：
       - **保持 `ConfigSecretMasker` 100% 既有规则不动**（零安全放松，既有 `ConfigSecretMaskerTests` 全绿）；
       - `InfrastructureConfigSnapshotSyncService` 仅在内存中持有 `rawContent` 的瞬态窗口内做两件事后立即丢弃原文：① 跑 `ConfigSecretMasker.mask(rawContent, FULL)` 产出 `content_masked` 与 `secret_line_numbers_json`；② 用独立的凭证剥离解析器仅提取**纯主机名与端口**（剥除 `user:pass@` 与所有查询参数），用于建 `CONFIG_REFS_CONN` 边与写 `referenced_hosts`。
       - **查询侧档位收口**：当 `META` 档位（`!policy.revealsEndpoint()`）查询 `search-content` 时，SQL **不匹配 `referenced_hosts`** 且片段经 `ConfigSecretMasker.mask(snippet, META)` 再次打码；任何档位命中 `secret_line_numbers_json` 中的行均**严禁返回行片段**（只返坐标与行号），既保证内嵌密码 Redis/MongoDB/AMQP/JDBC URL 100% 建边与按主机可搜，又零密码/零账号/零越权泄露！
   - **`infra_dependency_edge`**：
     - 列：`id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY`、`source_type VARCHAR(24) NOT NULL`（`APP | CONFIG | CONNECTION`）、`source_key VARCHAR(256) NOT NULL`、`edge_type VARCHAR(32) NOT NULL`（`APP_USES_CONFIG | CONFIG_DEFINES_CONN | CONFIG_REFS_CONN`）、`target_type VARCHAR(24) NOT NULL`（`CONFIG | CONNECTION`）、`target_key VARCHAR(256) NOT NULL`、`environment VARCHAR(32) NULL`、`product_type VARCHAR(64) NULL`、`source_label VARCHAR(256) NULL`、`target_label VARCHAR(256) NULL`、`confidence SMALLINT NOT NULL DEFAULT 100`、`evidence VARCHAR(256) NULL`（仅键名或规则名，永不含密钥值或原始 URL）、`update_time TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)`。
     - 约束与索引：`UNIQUE (source_type, source_key, edge_type, target_type, target_key)`；B-Tree `(source_type, source_key, environment)`、`(target_type, target_key, environment)`、`(edge_type, environment)`。
     - **边界设计**：只物化 `APP <-> CONFIG <-> CONNECTION`（~3k–10k 边），`CONNECTION -> RESOURCE` 在查 `app-dependencies` / `connection-impact` 时通过同库 PG 单次 SQL JOIN `infra_resource_catalog` 完成，避免 47k 资源行写放大。

3. **`V30__unified_search_expand_types.sql`** — 统一搜索全 PG 化：
   - 放宽 `chk_infra_unified_search_doc_type` 为 `('CONNECTION', 'RESOURCE', 'PLATFORM_LINK', 'CONFIG', 'MCP_KEY')`，增加 `namespace_id VARCHAR(128) NULL`，重建 `idx_infra_unified_search_bm25` 纳入 `namespace_id`。
   - 移除 `InfrastructureUnifiedSearchQueryService` 中的 `CONFIG_BRIDGE_POOL`（实时 Nacos 活桥）和跨库 `MCP_KEY` 活桥。

#### 1.2 数据源装配、PG/H2 双运行态边界、原子限流与异步审计
- **统一按名解析 Infra PG 数据源（`InfrastructureDataSourceResolver`）**：按顺序解析 `BeanFactory.getBean("infrastructureRoutingDataSource")` → `"infrastructureDataSource"` → 仅在无 Infra PG 的单元测试/纯内存演示环境中回落唯一宿主 `DataSource` 或内存档。
- **生产 PG 原生 vs 离线 H2 1.4.200 单测边界（明确解耦，不破坏 `mvn -o` 离线测试）**：
  - 4 个 JDBC Store 在构造时通过 `DatabaseMetaData.getDatabaseProductName()` 一次性探测是否为 `PostgreSQL`：
    - **PostgreSQL（生产及实库集成测试）**：Flyway 独占 DDL（跳过运行期建表/补列，零启动 WARN）；JSON 策略列走 `::jsonb` 读写；配额扣减走单条原子 `UPDATE ... RETURNING`；搜索走 `pg_search` BM25（`@@@`）；用量统计直接走 PG `GROUP BY`；
    - **H2 1.4.200（离线单元测试夹具）**：自动切轻量 ANSI DDL（`TEXT` 替 `JSONB`）与按 `keyId` 分段锁兜底，保障既有 15+ 行为单测套与 `mvn -o clean test` 在 30 秒内全绿，且 Wave 1 另行在真实 PolarDB PG 16.16 上实测验证 `V28`–`V30`、BM25 与原子并发限流。
- **PG 原子配额与限流（`JdbcMcpKeyStore#reserveQuotaAtomic`）**：
  - 单条 `UPDATE infra_mcp_key SET window_start=..., window_count=..., day_key=..., day_count=..., month_key=..., month_count=..., request_count=request_count+1 WHERE id=? AND enabled=TRUE AND revoked_at=0 AND ... RETURNING ...`（1 次 DB 往返、多实例/多线程 100% 原子无穿透）。若返回 0 行则补查 1 次精确给出 RPM `retryAfter` / 日限 / 月限 / 失效原因。
  - **校验前置**：`McpJsonRpcHandler` 在工具存在、动作合法、参数基本校验与 `McpScopeEnforcer` 权限/环境校验通过**之后**才扣配额。
- **异步批量审计写入**：`McpCallAuditRecorder` 与 `McpKeyService` 的 `last_used_at`/`last_tool`/`error_count` 更新改走有界队列（`ArrayBlockingQueue(2048)`）+ Spring 托管守护线程每 500ms 或满 50 条 `batchUpdate` 刷入 PG，`@PreDestroy` 同步 flush，热路径零同步审计开销。

#### 1.3 配置快照同步、控制台 REST 搜索统一与双池硬化
- **增量同步（`InfrastructureConfigSnapshotSyncService`）**：
  - 定时每 **300 秒**跑在 `maintenance` 池（`statement_timeout=120s`），启动后延迟 15 秒首次回填，同时暴露控制台手动触发端点 `POST /api/infrastructure/config-center/snapshot/sync`（带 10s 冷却防连点）与状态查询 `lastSyncedAt`。
  - 仅对新增或 `nacos_md5` 变化的配置并发拉取原文（并发度 4）→ 内存提取安全主机与 `CONFIG_REFS_CONN` 边 → `ConfigSecretMasker.mask(..., FULL)` 脱敏 → UPSERT `infra_config_snapshot` / `infra_unified_search_doc` / `infra_dependency_edge`，并清理已删配置。
  - 每次 `publish-config` / `delete-config` / `rollback-config` 成功后**立即单条同步** PG 快照、搜索文档与依赖边。
- **控制台 REST `GET /api/infrastructure/config-center/search-content` 统一迁 PG**：
  - 彻底退役实时拉 500 份 Nacos 配置的 `ConfigContentSearcher` 与静态 `SCAN_POOL`；控制台与 MCP 共享同一套毫秒级 PG BM25 检索（注：控制台点开单份配置 `GET /config-center/config` 仍直读 Nacos，保持 `qa`/`uat` 原文编辑能力不变）。
- **双池参数与极致 PG 读写性能工程规格（`InfrastructureDataSourceConfig` + `V28`–`V30` + 批量写入器）**：
  - **pgjdbc 驱动层极致参数（双池统一）**：
    - `reWriteBatchedInserts=true`（JDBC `batchUpdate` 自动改写为多值 `INSERT INTO ... VALUES (...), (...), (...)`，批量写入吞吐提升 5×–15×）；
    - `prepareThreshold=3` + `preparedStatementCacheQueries=256` + `preparedStatementCacheSizeMiB=16`（服务端预编译计划常驻池内连接，消除热点读写 SQL 重复解析与规划开销）；
    - `tcpKeepAlive=true`（OS 级 TCP 心跳防中间盒静默断连）。
  - **双池隔离参数**：
    - 交互读池（`infrastructureReadDataSource`）：`maximumPoolSize=12`、`minimumIdle=2`、`connectionTimeout=1500ms`、`-c statement_timeout=5000`、`idleTimeout=240000ms`、`maxLifetime=600000ms`；
    - 维护/异步写池（`infrastructureDataSource`）：`maximumPoolSize=8`、`minimumIdle=1`、`connectionTimeout=5000ms`、`-c statement_timeout=120000`、`idleTimeout=240000ms`、`maxLifetime=600000ms`；
    - 保活 `ScheduledExecutorService` 纳入 `DisposableBean` 优雅关闭。
  - **写库极致优化（零锁竞争、零膨胀、零同步 WAL 阻塞）**：
    - `infra_mcp_key` 建表指定 **`WITH (fillfactor = 80)`**，保障高频配额自增走 **PG HOT（Heap-Only Tuple）更新**（`window_count`/`day_count`/`month_count`/`request_count` 均非索引列，原子自增期间零索引页修改、零索引膨胀）；
    - **5 秒短期 SHA-256 认证缓存**（变更/轮换/撤销即刻失效，且后续 `reserveQuotaAtomic` SQL `WHERE` 子句内置 `enabled = TRUE AND revoked_at = 0 AND (expires_at = 0 OR expires_at > now)` 强校验保证撤销瞬时生效），把单次 MCP 认证+限流从 **6 次 DB 往返压成 1 次 HOT 原子往返**；
    - **Key 统计写入合并（Write Coalescing）**：`last_used_at`、`last_tool`、`error_count` 在内存按 `keyId` 合并增量，每 1 秒 1 条批量 `UPDATE` 落盘（1,000 QPS 同 Key 仅产生 1 次轻量统计写）；
    - **派生表零空写膨胀**：`infra_config_snapshot`、`infra_dependency_edge`、`infra_unified_search_doc` 的 `ON CONFLICT DO UPDATE` 均带 `WHERE ... IS DISTINCT FROM ...` 守卫，无变更行零死元组（dead tuple）写入，减轻 VACUUM 压力；
    - **异步遥测与派生缓存事务级 `SET LOCAL synchronous_commit = off`**：仅在 `infra_mcp_call` 批量刷盘、非拒绝类 `infra_security_audit` 批量刷盘、`infra_config_snapshot`/`infra_dependency_edge` 同步事务内显式启用 `SET LOCAL synchronous_commit = off`（PG 原生单事务异步 WAL 提交，无损库一致性且消除突发写入 WAL fsync 抖动）；持久资产表（`infra_mcp_key` / `infra_platform_link` / `infra_saved_view` / `infra_resource_note` / `infra_config_publish_audit`）与安全拒绝事件保持严格 `synchronous_commit = on`。
  - **读库极致优化（全链路 Index-Only Scan，零 TOAST 回表）**：
    - `infra_mcp_call`：`idx_infra_mcp_call_key_at ON (key_id, at_ms DESC) INCLUDE (tool, action, ok, ms)` 与 `idx_infra_mcp_call_at ON (at_ms DESC) INCLUDE (key_id, tool, ok, ms)`，使近 7 天图表、`toolCounts`/`dailyCounts` 与时间窗大盘 100% 走 **Index-Only Scan**；
    - `infra_security_audit`：`idx_infra_sec_audit_at ON (occurred_at DESC) INCLUDE (channel, actor_type, outcome, risk_level, domain)`，KPI 汇总卡片 100% 走 Index-Only Scan；
    - `infra_config_snapshot`：`idx_infra_cfg_snap_env_ns ON (environment, namespace_id, group_name) INCLUDE (data_id, nacos_md5, content_size_bytes, has_secrets)`，使增量 MD5 比对、`diff-group`、`namespace-drift` **零读取 `content_masked` TOAST 大字段**，毫秒级返回；
    - `infra_dependency_edge`：双向覆盖索引 `idx_infra_dep_edge_src ON (source_type, source_key, environment) INCLUDE (edge_type, target_type, target_key, product_type, target_label, confidence, evidence)` 与 `idx_infra_dep_edge_tgt ON (target_type, target_key, environment) INCLUDE (edge_type, source_type, source_key, source_label, confidence, evidence)`，使 `app-dependencies` 与 `connection-impact` 双向走 Index-Only Scan。

#### 1.4 有效 Key 迁移脚本与 PG 备份/可迁移方案
- **有效 Key 迁移脚本（`quotehub/scripts/migrate_infra_mcp_keys_to_pg.py`）**：
  - 基于纯 Python `pg8000`（添加到 `quotehub/scripts/requirements.txt`，Windows 与 CentOS 7 零编译依赖）+ `PyMySQL`，复用 `dotenv_loader` 零明文输出。
  - **仅读取并迁移 MySQL `infra_mcp_key` 中 `enabled = 1 AND revoked_at = 0 AND (expires_at = 0 OR expires_at > now_ms)` 的有效行**，按 `ON CONFLICT (id) DO NOTHING` 写入 PG `infra.infra_mcp_key`：
    - 保留 `id`, `prefix`, `name`, `owner_name`, `role_name`, `credential_scope`, `key_hash`, `secret_encrypted`, `permissions`, `field_allowlist`, `namespaces`, `environments`, `scope_overrides`, `requests_per_minute`, `daily_quota`, `monthly_quota`, `created_at`, `expires_at`；
    - 自动将 `allowed_tools` 映射为 v2 工具名（空保持 `[]`）；根据原 `permissions` 是否含写权限推导 `allow_write`（不含业务写权限与 `key:issue`/`key:revoke` 时默认 `false`）；支持 `--dry-run`。
- **PG 非派生资产备份/恢复（`quotehub/scripts/backup_infra_pg.py`）+ 平台链接导入导出 API**：
  - 纯 Python `pg8000` 实现（不依赖 CentOS 7 老旧 `pg_dump 9.2`），同时支持在**生产 Linux 宿主机定时 cron 跑**与在**本地 Windows 运维机按需执行**；备份全部 8 张不可重建表（`infra_platform_link`、`infra_saved_view`、`infra_resource_note`、`infra_user_recent`、`infra_mcp_key`、`infra_mcp_call`、`infra_security_audit`、`infra_config_publish_audit`）为 gzip JSONL + SHA-256 清单，支持 `--restore` 一键跨 PG 实例还原。
  - 新增控制台 API：`GET /api/infrastructure/platform-links/export` 与 `POST /api/infrastructure/platform-links/import`（按 `name + environment` 幂等 upsert）。

---

### Pillar 2：AI-Native MCP v2（干净重构，硬切换零旧债）

#### 2.1 读写彻底分离的 12 工具面与完整动作映射
不保留旧混合工具名与 `?surface=compact` 参数——所有客户端统一获得同一套**精简、强类型、读写分离、权限自裁**的 v2 工具面：

| 工具名 | 读写性 | MCP Annotations (`readOnly`/`destructive`/`idempotent`/`openWorld`) | `tools/list` 展示门禁 | 动作全集（共 68 动作，覆盖既有 65 + 新增 3） |
|---|---|---|---|---|
| `infra_session` | 只读 | `true / false / true / false` | 任意已认证 Key | `session`, `security-audit`（需 `infra:mcp:overview`） |
| `infra_search` | 只读 | `true / false / true / false` | 任一 view 权 | `search`（全 PG BM25 跨对象搜索，支持 `environments`/`namespaces`/`types`/`keyword`/`q`） |
| `infra_connections` | 只读 | `true / false / true / false` | `infra:connection:view` | `list`, `instances`, `get`, `related`, `verify`, `census`, `verification-history`, `redis-key-probe`, `cloud-api`, `dbx-config` |
| `infra_resources` | 只读 | `true / false / true / false` | `infra:resource-locator:view` | `search`, `get`, `hosting`, `sources`, `refresh-policy`, `table-metadata`, `table-inspect`, `database-inspect`, **`database-schema-diff`（新）**, `table-schema-diff`, `topic-health`（+`includeClients`）, `topic-config`, `consumer-group-inspect`, `consumer-group-detail`, `index-inspect`, `index-mapping`, `detail-panels`, `cloud-detail`, `verify`, `live-search`, `console-link` |
| `infra_configs` | 只读 | `true / false / true / false` | `infra:config:view` | `list-namespaces`, `list-groups`, `list-configs`, `get-config`, `get-configs`, `diff`, `diff-group`, `search-content`（PG BM25）, `namespace-drift`（PG 秒级比对）, `list-history`, `get-history`, `list-listeners`, `publish-audit`, `referencing-resources` |
| `infra_topology` | 只读 | `true / false / true / false` | `connection:view` 或 `config:view` | **`app-dependencies`（新，1 轮 PG 图查应用全部配置+连接+资源）**, `connection-impact`（升级 PG 图秒级反查） |
| `infra_platform_links` | 只读 | `true / false / true / false` | `connection:view` 或 `resource-locator:view` | `list`, `get` |
| `infra_tasks` | 任务控制 | `false / false / true / false` | 任意已认证 Key | **`get`, `list`, `cancel`（新，标准 MCP 工具替代自定义 `tasks/get`）** |
| `infra_config_write` | **写** | `false / true / false / false` | `allowWrite=true` 且具 `infra:config:write` | `publish-config`, `delete-config`, `rollback-config`（强制 `confirm=true` + 禁写 prod/public） |
| `infra_ops_write` | **写** | `false / true / false / false` | `allowWrite=true` 且具对应业务写权 | `connection-refresh`, `resource-refresh-single`, `resource-refresh-stale`, `platform-link-create`, `platform-link-update`, `platform-link-delete`（强制 `confirm=true` + 禁写 prod） |
| `infra_admin_read` | 只读（管理） | `true / false / true / false` | 仅 `ADMIN` 角色 Key | `calls`, `call-stats`, `keys-list`, `keys-get` |
| `infra_admin_write` | **写（管理）** | `false / true / false / false` | `ADMIN` 且 **`allowWrite=true`** 且具 `infra:mcp:key:issue`/`revoke`（或 `manage-all`+`allowWrite=true`） | `keys-rotate`（校验 `key:issue` 或 `manage-all`）, `keys-revoke`（校验 `key:revoke` 或 `manage-all`），均强制 `confirm=true` |

> **鉴权模型统一说明**：`infra_mcp_key` 新增显式布尔列 `allow_write`（与 `McpProperties.Key.allowWrite` 同构），作为所有写工具（`infra_config_write` / `infra_ops_write` / `infra_admin_write`）的统一写总闸——彻底解耦「只读 ADMIN Key（`manage-all` + `allow_write=false` 仅见 `infra_admin_read`）」与「可写 ADMIN Key（`allow_write=true` 可见 `infra_admin_write`，无需绑定无关业务写权限）」。  
> **Token 收益**：常规只读 AI Key 仅加载前 8 个工具；删除描述中全部 23 处内部日期/波次日志、补齐所有参数 `enum` 并修复 `limit`/`environment` 重复 `put` 覆写 Bug，`tools/list` 总字节数压降至 **≤22 KB（降幅 ≥80%）**。

#### 2.2 严格 `outputSchema` / `structuredContent` 契约与 Draft 2020-12 校验门禁
1. **统一标准成功信封**：所有工具正常结果（`isError: false`）均输出同一套严格信封：`{ action, ok: true, async?: boolean, data: { ... }, meta?: { truncated?, returned?, total?, nextCursor?, nextHint?, scopeSummary? } }`。
2. **递归剥离 `null` 值**：`McpStructuredContentNormalizer` 在生成 `structuredContent` 前递归移除对象中所有值为 `null` 的可选键（保留数组语义与显式 0/false），从根源消灭「非空字段吐 `null`」违约。
3. **废除脆弱的 50 变体 `oneOf`**：小型单/双动作工具提供精确字段级单一 `object` `outputSchema`；多动作工具提供严格信封级 `outputSchema`（顶层 `additionalProperties: false`，强制 `action`/`ok`/`data`，强类型 `meta` 子对象，`data: { "type": "object" }`）。
4. **单测硬门禁**：在 `infrastructure-spring-boot-starter/pom.xml` 引入 `test` scope 的 `com.networknt:json-schema-validator:1.5.1`（本地离线仓已就绪），`McpOutputSchemaValidationTest` 覆盖全部 12 工具 × 68 动作（含含 `null` 样本、`AMBIGUOUS_*`、`available: false`、异步续传分支）执行真 Draft 2020-12 校验，0 报错方可通过构建。

#### 2.3 安全隔离封闭、Streamable HTTP 协议合规与协议元数据修复
1. **统一权限与环境隔离收口（`McpScopeEnforcer`）**：集中收口 `McpResourceReader` 全部 URI 模板与全部读/写工具，`effectiveEnvs = intersect(policy.environments, requestedEnvs)`（空交集 fail-closed `SCOPE_FORBIDDEN`），双向映射 `environment <-> namespaceId` 并统一执行 `McpProductionGuard`，堵死全部 7 处越权旁路。
2. **`notifications/cancelled` 鉴权与多租户隔离**：取消通知强制先鉴权；`McpInFlightRegistry` 注册键改为 `principal.getKeyId() + ":" + jsonRpcId`。
3. **Streamable HTTP 合规（`McpController`）**：
   - 认证头依次识别：`Authorization: Bearer <token>`、`X-Mcp-Token: <raw-token>`、`X-Infra-Mcp-Key: <raw-token>`；
   - `GET /mcp` 面对 `Accept: text/event-stream`（不含 `application/json`）返回 **`405 Method Not Allowed`**（`Allow: POST, DELETE, GET`）；其余返回精简 `McpServerCard` JSON；
   - 新增 `DELETE /mcp` 返回 `204 No Content`（带鉴权与 `MCP-Session-Id` 时同步取消对应会话在飞任务）；
   - `MCP-Protocol-Version` 响应头动态回显协商版本（默认 `2025-06-18`）；
   - 对浏览器 `Origin` 头按 `infrastructure.mcp.allowed-origins` 校验（默认放行同源、`localhost`/`127.0.0.1` 与 `console-base-url`；无 `Origin` 的非浏览器客户端不受限）。
4. **协议元数据修复**：`initialize` 能力键由 `completion` 修正为标准 **`completions`**；`completion/complete` 按 `argument.value` 前缀过滤并隔离 `ADMIN` 动作；`logging/setLevel` 接受 RFC 5424 全部 8 个标准级别。

#### 2.4 AI 可靠性、防撑爆安全阀、自愈容错与 Turn-Tax 压缩
1. **分层同步软预算 + 轻量免占槽 + 标准异步续传**：
   - 轻量本地 PG/内存工具（`infra_session`, `infra_search`, `infra_platform_links`, `infra_topology`, `infra_tasks`, `infra_admin_read`）绕过重任务池直行，绝不被慢查询连坐 429；
   - 重任务池上限提升至 **16**；同步软预算分级：**常规读 12s、重探测/写刷新 25s**；
   - 超时转后台任务返回合规 `isError: false` 结构化结果（`async: true, data: { taskId, status: "RUNNING", nextCall: { tool: "infra_tasks", arguments: { action: "get", taskId } } }`）。
2. **全局防撑爆护栏 + 默认精简投影**：
   - 同步响应总字节硬顶 **128 KB**（`McpPayloadGuard` 自动截断列表尾部并写入 `meta.truncated/returned/total/nextHint`）；
   - 默认精简投影：`includeDdl=false`、`compact=true`、可选 `fields` 白名单、分页默认 `pageSize=20`（硬顶 `100`）。
3. **AI 自愈容错与 5 个 Bug 根治**：
   - 修复 `strings()` 静默吞单字符串（兼容单值与逗号分隔）、`enumValue()` 大小写不敏感并附 `validValues`、`ACTION_UNSUPPORTED` 附 `allowedActions`、跨工具 `keyword`/`q` 别名互认、`topic-health` 透传 `locationCandidates`/`nextCall` + `includeClients=true` 补齐 Top 10 消费组在线 IP、`McpPromptRegistry` 非法占位符修复与 v2 提示词升级；
   - 可恢复业务错误统一走 MCP **`isError: true`** + `content[0].text` 结构化 JSON `{ errorCode, message, validValues?, candidates?, nextCall? }`（已实证 `@deepseek-ai/dsh-mcp-client` `tools.ts:248-255` 原样透传给模型且跳过 `outputSchema` 校验）。
4. **Turn-Tax 压缩新能力**：`infra_topology.app-dependencies`（1 轮 PG 图）、`infra_configs` 支持 `environment`/`leftEnvironment`/`rightEnvironment` 自动解析 `namespaceId`、`infra_resources.database-schema-diff`。
5. **CLI / Stdio 5 Bug 修复 + `McpToolInvoker` 垂直拆分**：修 `infra-mcp-stdio.mjs`（`abort('client-cancel')`、429 `retryAfter`、`pending` 清理）与 `infra-mcp-cli.mjs`/`callArgs.mjs`（JSON 对象/数组参数、`INFRA_MCP_TOKEN`、`X-Mcp-Token`、30s fetch 超时、`process.execPath`、Windows `commandFound`）；将 9,599 行 `McpToolInvoker.java` 拆分为 8 个领域 Handler + `McpArgumentValidator` + `McpScopeEnforcer`。

---

### Pillar 3：控制台 UI/UX（`ui-ux-pro-max`）与前端工程收口

1. **单源 33 家客户端配置生成器（`mcp/clientTemplates.mjs` + `.d.ts`）**：
   - 前端 `console` 与 `mcp/infra-mcp-cli.mjs` 共享唯一纯函数模块，返回 `{ format, extension, content, installHint }`；
   - 修复 `opencode`/`amp`/`copilot-cli` 分支、移除废弃的 `?surface=compact` 切换、移除 `claude-desktop` 非法 `//` JSON 注释、按 `extension` 下载正确后缀、VS Code 明文弹窗修正为 `servers`、支持切换 `Authorization: Bearer` 与 `X-Mcp-Token`（DSH 模式）；补全 33 家逐一快照单测。
2. **浏览器「在线验证 Key / 只读试调」与 MCP 工作台闭环**：
   - 新增服务端端点 `POST /api/infrastructure/mcp/keys/{id}/live-probe`（校验归属权或 `manage-all`，服务端解密 Key 进程内实测 `initialize` → `tools/list` → `infra_session` → `infra_connections(list, pageSize=3)`，返回耗时、工具数、生效环境/凭据档位与脱敏样本，明文永不出服务端）；
   - 前端补「在线验证 / 只读试调」抽屉、03 零 Clone `curl` 复制命令、03 顶部 IP 白名单状态条、04→03 保留当前客户端与 Key 上下文、7 天用量图表直接消费 PG `infra_mcp_call` 聚合（与单 Key 筛选 100% 同步）；
   - 原 630 行签发表单迁入两段式 `ConsoleDrawer`（① 基础 + `allowWrite` 写总闸 + 选 v2 工具组自动联动推荐权限串；② 高级收窄/试算默认折叠；字段级内联错误 + 可聚焦错误摘要）。
3. **全站错误态、KeepAlive 容错、性能与移动端/A11y**：
   - 全站页面（含 `PlatformLinksPage`/`ResourceLocatorPage`/`SourcesPage`/`ConnectionsPage` WS）统一走 `requestFailureReason(error)` + `failureHints.ts`；配置中心搜索栏展示 PG 快照同步时间并提供「立即同步」按钮；
   - 修复 `CommandPalette.tsx` / `usePageHotkeys.ts` KeepAlive `⌘K` 冲突；每条 KeepAlive 路由包裹 `<RouteErrorBoundary>`；向 KeepAlive 子页透传 `active` 自动暂停隐藏页 `SourcesPage` SSE 与 `PipelinePage` 轮询；`McpAccessPage` 统一复用 `resolveContextPath()`；
   - `ConsoleApp.tsx` 懒加载 `ConnectionsPage`、拆分页面 CSS、按 Tab 拆分 7,130 行 `McpAccessPage.tsx` 并用 `useMemo`/`React.memo` 固化表格列（保持 `vite.config.ts` 中 `@ant-design/icons` 与 `antd` 同块铁律防 TDZ）；
   - 移动端底栏收口 ≤5 项 + 切页清 `location.search`；`control-plane.css` iOS 输入框字号升至 `16px`；`mcp-tools.css` 正文升至 `>=12–13px`；恢复 6 条核心 `jsx-a11y` 规则并清零违规；删除 `console/` 下 159 个历史 `p*.log` 并写入 `.gitignore`。

---

### Pillar 4：SRE 运维硬化、统一审计与代码治理

1. **`quotehub/scripts/release_infra.py` 全面重构 + 线上 `health_probe.py` 联动**：
   - 构建链默认执行 `starter`（含 console 构建与 `BOOT-INF=0` 校验）→ `host` 打包，默认校验 `infra_root` 脏树（支持 `--allow-dirty`）；
   - 部署链淘汰 `springboot.sh`：校验 `/opt/app/quotehub/config/infra.env` 存在 → 备份 `/opt/app/quotehub/infrastructure-quotehub-host-1.0.0.RELEASE.jar` 至 `backups/jars/` → `mv` 原子替换 → `systemctl restart quotehub-infra.service` → 等待新 PID 就绪并强校验 `/internal/sync/health` 中 `db=UP && redis=UP && infraPg=UP && infra=UP`；任一步失败自动回滚旧 jar 并重启；
   - Wave 4 同步更新生产 `/opt/app/quotehub/tools/health_probe.py`（增加 MCP v2 `initialize` / `tools/list` / `GET /mcp` SSE `405` 探测，并将副本纳入 `quotehub/scripts/` 便于版本管控）。
2. **默认审计补强与 5xx 留痕**：内置默认 `RequestAttributeInfrastructureAuditEnrichment`，`InfrastructureSecurityDenialAuditFilter` 捕获 `status >= 500`（按 `path + errorCode` 1 分钟去重）写入 PG `infra_security_audit`。
3. **日志降噪、线程池收敛与历史 Git 收敛**：清零 3 大高频 WARN（`JdbcMcpKeyStore` PG 走 Flyway、`[RO-BYPASS]` 列表期降 `DEBUG`、`SelfHostedRocketMq` 未启用短路）；收敛 2 处无界 `newCachedThreadPool` 及分散线程池为 Spring 托管有界 `ThreadPoolTaskExecutor`；先将 488 个历史未提交文件按主题归档提交打 `v2.0.446.RELEASE` Tag 并补 `.gitattributes`，再按波次提交本次改造并同步更新 `CHANGELOG.md` / `docs/MCP.md` / `docs/VERIFICATION-GAPS.md`。

---

## 6. 留给实施者裁决的细节（What's Left to the Builder）

1. `McpToolInvoker` 拆分后的子包组织与 Spring 装配细节（`io.github.dengmeiluan.infra.mcp.handler.*`）。
2. `infra_config_snapshot` 增量同步队列尺寸、单条重试策略与 `search_text` 分词拼接细节。
3. `McpPayloadGuard` 截断明细数组时的字段优先级。
4. `McpAccessPage.tsx` 拆分子组件精确 props 与 `ConsoleDrawer` 动画细节（遵守 `prefers-reduced-motion`）。
5. 488 个历史未提交文件的主题拆分提交粒度。

---

## 7. 我们代做的 5 项关键技术拍板（请审阅确认）

| # | 拍板项 | 我们的选型 | 理由 |
|---|---|---|---|
| 1 | **PG 4 张新表升级深度 & H2 单测边界** | 生产 `V28` 全面采用 PG 原生（`JSONB`、显式 `allow_write`、删 `recent_calls`/`daily_counts`/`tool_counts` 冗余列改由 `infra_mcp_call` SQL 聚合、删 `LEGACY_SYSTEM_ROW_SQL`、保留新行 HMAC 防篡改封签）；4 个 Store 启动探测方言，仅在离线 H2 单元测试走轻量 ANSI 兜底 | 既兑现 PG 16 架构升级（写放大降 >90%、零历史包袱），又保留防篡改安全能力与离线 `mvn -o` 秒级单测门禁 |
| 2 | **内嵌密码 URL 与依赖图/检索的冲突** | **保持 `ConfigSecretMasker` 100% 既有规则不动**；同步服务在内存中脱敏前仅提取**凭证剥离后的纯 `host:port`** 写入 `infra_dependency_edge` 与 `referenced_hosts` 列（涉密行仍禁返片段，`META` 档不查 `referenced_hosts`） | 零安全退让（不碰任何既有脱敏测试红线），同时保证 Redis/MongoDB/AMQP/JDBC 依赖图与主机检索 100% 不漏报 |
| 3 | **`infra_admin_write` 与写总闸解耦** | 在 `V28` `infra_mcp_key` 增加显式布尔列 `allow_write`（与 `McpProperties.Key.allowWrite` 同构），独立于 `permissions` | 彻底解决「只读 ADMIN vs 可写 ADMIN」冲突，不再强迫 ADMIN Key 绑定无关业务写权限 |
| 4 | **控制台 REST `search-content` 去向** | 与 MCP 一并统一迁至 PG `infra_config_snapshot`（退役实时 Nacos `ConfigContentSearcher` + `SCAN_POOL`），配置详情/编辑仍直读 Nacos，控制台补「同步时间 + 立即刷新快照」 | 全站搜索提速至 <20ms、彻底消除双轨代码与实时扫描超时，同时 `qa`/`uat` 原文编辑零影响 |
| 5 | **PG 备份与迁移工具运行形态** | 采用纯 Python `pg8000`（加入 `quotehub/scripts/requirements.txt`），同时支持在生产 Linux cron 定时跑与本地 Windows 运维机按需跑；Wave 4 同步更新线上 `/opt/app/quotehub/tools/health_probe.py` 纳入 MCP v2 探活 | 避开 CentOS 7 老旧 `pg_dump 9.2` 无法备份 PG 16 的版本断层，且未来无论是否切离当前 UAT PolarDB PG 均可 1 条命令零丢数据迁移 |

---

## 8. 分波次实施顺序与硬验收门禁

| 波次 | 核心内容 | 硬验收门禁（必须实跑通过） |
|---|---|---|
| **Wave 0** | 488 个历史未提交文件归档提交并打 `v2.0.446.RELEASE` Tag；清理 `console/` 159 个 `p*.log` | `git status` 干净；基线全量单测绿 |
| **Wave 1** | **Pillar 1 PG 数据聚合**：Flyway `V28`–`V30`、4 表 PG 原生化 + 原子限流 + 异步审计 + SQL 聚合统计、`infra_config_snapshot` + `infra_dependency_edge` + 统一搜索与 REST `search-content` 全 PG 化、双池 5s/120s 拆分、有效 Key 迁移与 `pg8000` 备份脚本 | `mvn -o clean test` 全绿；真实 PolarDB PG 16.16 实测 `V28`–`V30` 与 BM25 索引；`migrate_infra_mcp_keys_to_pg.py --dry-run` 校验有效 Key 映射无误 |
| **Wave 2** | **Pillar 2 AI-Native MCP v2**：12 读写分离工具、Draft 2020-12 `outputSchema` 门禁、`McpScopeEnforcer`、`notifications/cancelled` 鉴权、Streamable HTTP（405/DELETE/Origin/`X-Mcp-Token`）、128 KB 护栏 + 分层预算 + `infra_tasks` + `app-dependencies` + `database-schema-diff`、CLI/Stdio 5 Bug、`McpToolInvoker` 拆分 | `McpOutputSchemaValidationTest`（networknt Draft 2020-12）68 动作 100% PASS；`tools/list` ≤25 KB；`mcp/tests/*.test.mjs` 全绿；starter 全量单测绿 |
| **Wave 3** | **Pillar 3 控制台 UI/UX**：单源 33 家生成器、浏览器在线探活 API + 抽屉、两段式签发抽屉、全站错误态收口、`⌘K` 修复、`<RouteErrorBoundary>`、KeepAlive 暂停、`ConnectionsPage` 懒加载与拆页、移动端 & A11y | `console`: `npm test`、`typecheck:guard`、`lint:guard`、`dead-modules:guard`、`npm run build` 全绿；starter jar 字节验 `BOOT-INF=0` 且含最新 `index.html` |
| **Wave 4** | **Pillar 4 SRE 与硬切上线**：`release_infra.py` 迁 `systemd`+回滚、默认审计补强+5xx 落库、3 大 WARN 清零、线程池收敛、文档更新；生产硬切上线 + 执行有效 Key 一次性迁移 + 升级 `health_probe.py` | `infrastructure-quotehub-host` 全量单测绿；生产 `health_probe.py` 全绿；线上实测 MCP v2（含 `X-Mcp-Token`、`GET /mcp` SSE `405`、严格 Schema 校验与有效 Key 认证）PASS |

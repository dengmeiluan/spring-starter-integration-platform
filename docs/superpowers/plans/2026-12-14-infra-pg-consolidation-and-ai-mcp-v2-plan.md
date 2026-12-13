# Infra 全量 PG 聚合、极致读写性能与 AI-Native MCP v2 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (with strict TDD via superpowers:test-driven-development and verification via superpowers:verification-before-completion) to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将 Infra 模块治理/审计/配置快照/依赖图数据全量聚合至 PostgreSQL 16 并达到极致读写性能，完成零旧债的 AI-Native MCP v2 重构、控制台 `ui-ux-pro-max` 收口与 SRE 运维硬化，最终硬切部署生产并全量验收。

**Architecture:** 分 5 个波次（Wave 0 存量基线归档 → Wave 1 PG 聚合与极致读写性能 → Wave 2 AI-Native MCP v2 与 Draft 2020-12 门禁 → Wave 3 控制台 UI/UX 与首屏性能 → Wave 4 SRE 硬化与生产硬切验证）。生产 PG 采用 Flyway `V28`–`V30` 原生 DDL（`fillfactor=80` HOT 更新、`INCLUDE` 覆盖索引、`pg_search` BM25、`JSONB`、`IS DISTINCT FROM` 防膨胀、`reWriteBatchedInserts=true`、异步批量写入与 `SET LOCAL synchronous_commit = off`），同时保留 H2 1.4.200 轻量兜底确保 `mvn -o clean test` 离线秒级门禁。

**Tech Stack:** Java 8, Spring Boot 2.7.18, MyBatis 2.3.2, HikariCP 3.4.5, PostgreSQL 16.16 + `pg_search 0.24.4`, Flyway 8.5.x, `com.networknt:json-schema-validator:1.5.1` (test), React 19.2.3, Ant Design 6.7.2, TypeScript 5.9.3, Vite 7.3.0, Node `>=22.6`, Python 3 + `pg8000` + `PyMySQL` + `paramiko`.

**Spec:** [2026-12-14-infra-pg-consolidation-and-ai-mcp-v2-design.md](file:///d:/idea_project/spring-starter-integration-platform/docs/superpowers/specs/2026-12-14-infra-pg-consolidation-and-ai-mcp-v2-design.md)

## Global Constraints

- **Java 8 语法硬边界**：禁止 `var` / `List.of` / `Map.of` / `Stream.toList()` / 文本块；使用 `javax.*`；无根 `pom.xml`，始终在模块子目录执行 `mvn -o`。
- **starter 产物硬红线**：`spring-boot-maven-plugin` 保持 `<skip>true</skip>`，jar 内 `BOOT-INF=0` 且包含最新 `static/infrastructure-console/index.html`；版本号形态 `x.y.z.RELEASE`。
- **凭据安全红线**：`ConfigSecretMasker` 既有整串打码规则与单测 **100% 保持不动**；绝不把明文密码/Token/私钥/含凭据 URL 写入 PG、日志、文档或仓库；绝不打印 `.env` / `infra.env` 明文。
- **前端构建铁律**：`console/vite.config.ts` 中 `@ant-design/icons` 必须与 `antd` 同块防 TDZ 白屏；必须全过 `npm test`、`typecheck:guard`、`lint:guard`、`dead-modules:guard`、`npm run build`。
- **PowerShell 5.1 语法**：禁止 `&&`/`||` 链式拼接；Maven `-D` 参数必须双引号包裹（如 `"-Dconsole.build.skip=true"`）。

## Review Focus

以下 5 类高危失效模式须被对应任务的单测死死钉住：
1. **认证缓存与即时撤销竞态**：Key 被撤销后在 5s 认证缓存窗口内再发 `tools/call`，`reserveQuotaAtomic` SQL 条件 `enabled = TRUE AND revoked_at = 0` 必须 100% 拒绝且清除缓存，不得误放行（归属 Task 3）。
2. **内嵌密码 URL 同步建边 + `META` 档防侧漏**：含 `redis://:secret@10.0.0.8:6379` 的配置必须为 `APP/CONFIG -> CONNECTION` 建成依赖边，同时 `content_masked` 绝不含 `secret`，`secret_line_numbers_json` 记入该行，`META` 档 `search-content` 按 `10.0.0.8` 搜必须返回 0 命中（归属 Task 5）。
3. **Draft 2020-12 `outputSchema` 全量真校验**：全部 12 工具 × 68 动作的真实 `structuredContent`（含原对象有 `null` 字段、歧义候选、`available: false`、异步续传回执）必须 100% 通过 `com.networknt:json-schema-validator:1.5.1` Draft 2020-12 校验，绝不再报 `MCP_INVALID_RESULT`（归属 Task 7 & Task 9）。
4. **跨环境/命名空间越权与未鉴权取消隔离**：仅授权 `qa` 的 Key 经 `infra://configs/prd/...`、`infra_configs.search-content`（省 `namespaceId`）、`infra_resources`、`infra_search`、`infra_topology` 均须被 `McpScopeEnforcer` 拦断；未带令牌或跨 Key 同 `id=1` 发 `notifications/cancelled` 不得中断他人查询（归属 Task 8）。
5. **33 家客户端生成器与 KeepAlive 隔离**：33 家客户端产物均须语法可解析（JSON 零 `//` 注释、VS Code 用 `servers`、下载扩展名与 `format` 匹配、`X-Mcp-Token` 模式正确），且多 KeepAlive 页同时挂载时 `⌘K` 只打开当前激活页唯一面板、单页抛错由 `<RouteErrorBoundary>` 兜底不白屏（归属 Task 11 & Task 13）。

---

## Wave 0：基线归档与仓库清洁

### Task 1: 清理残留日志、归档存量 488 文件并打 `v2.0.446.RELEASE` 基线 Tag

**Files:**
- Delete: `infrastructure-spring-boot-starter/console/p*.log` (159 files)
- Modify: `infrastructure-spring-boot-starter/console/.gitignore`
- Create: `.gitattributes` (in `spring-starter-integration-platform`)

**Interfaces:**
- Produces: 干净的 `v2.0.446.RELEASE` 基线 commit + tag（含昨日已验证的 `infraPg` 健康探针与 `PROJECTION_FALLBACK_WARNING` 去重修复），作为本次方案 A 全量升级的精确回滚锚点。

- [ ] **Step 1: 删除 `console/` 根目录 159 个历史 `p*.log` 并在 `.gitignore` 中屏蔽 `p*.log`**
- [ ] **Step 2: 新增根 `.gitattributes` 统一文本行尾（`* text=auto eol=lf`，`*.bat`/`*.cmd`/`*.ps1` 保持 `crlf`）**
- [ ] **Step 3: 核验 `git status` 确认无任何 `.env` / 凭据文件混入暂存区，按主题归档提交存量 2.0.432–2.0.446 变更与设计文档，并打本地 tag `v2.0.446.RELEASE`**
- [ ] **Step 4: 验证 `git status --short` 为空且 `git tag -l v2.0.446.RELEASE` 命中**

---

## Wave 1：Pillar 1 — Infra 全量 PG 聚合与极致读写性能优化

### Task 2: PG 双池极致性能参数、超时拆分与保活线程池优雅关闭

**Files:**
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/config/InfrastructureDataSourceConfig.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/config/InfrastructureProperties.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/config/InfrastructureDataSourceResolver.java`
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/config/InfrastructureDataSourcePerformanceConfigTest.java`

**Interfaces:**
- Produces:
  - `InfrastructureDataSourceConfig`: 读池（`maxPool=12`, `minIdle=2`, `connTimeout=1500`, `statement_timeout=5000`, `idleTimeout=240000`, `maxLifetime=600000`）、维护池（`maxPool=8`, `minIdle=1`, `connTimeout=5000`, `statement_timeout=120000`, `idleTimeout=240000`, `maxLifetime=600000`）、双池统一 `reWriteBatchedInserts=true` / `prepareThreshold=3` / `preparedStatementCacheQueries=256` / `preparedStatementCacheSizeMiB=16` / `tcpKeepAlive=true`、实现 `DisposableBean` 关闭全部保活 `ScheduledExecutorService`。
  - `InfrastructureDataSourceResolver.resolveInfraDataSource(BeanFactory, ObjectProvider<DataSource>)`: 优先按名取 `infrastructureRoutingDataSource` → `infrastructureDataSource` → 单宿主 `DataSource`。
  - `InfrastructureDataSourceResolver.isPostgreSql(DataSource)`: 一次性识别 PG 方言（异常时安全返回 `false`）。

- [ ] **Step 1: 编写失败单测 `InfrastructureDataSourcePerformanceConfigTest`**，断言读池/维护池各自的 `statement_timeout`、`connectionTimeout`、`idleTimeout=240000`、`maximumPoolSize`、`reWriteBatchedInserts=true`、`prepareThreshold=3`、`preparedStatementCacheQueries=256`、`tcpKeepAlive=true`，以及 `destroy()` 后保活执行器 `isShutdown()==true` 和 `InfrastructureDataSourceResolver` 优先解析 `infrastructureRoutingDataSource`。
- [ ] **Step 2: 运行单测确认 RED**：`mvn -o test "-Dtest=InfrastructureDataSourcePerformanceConfigTest"`（在 `infrastructure-spring-boot-starter` 目录）。
- [ ] **Step 3: 实现 `InfrastructureDataSourceConfig`、`InfrastructureProperties` 可选池上限配置与 `InfrastructureDataSourceResolver`**。
- [ ] **Step 4: 运行单测确认 GREEN + 跑全量 `InfrastructureDataSource*` 既有测试**。
- [ ] **Step 5: 提交 commit**：`perf(pg): split read/maintenance timeouts, enable pgjdbc batch rewrite & statement cache, manage keepalive lifecycle`。

---

### Task 3: Flyway `V28` 四张 PG 原生治理/审计表 + 极致性能 Store（HOT 原子限流、5s 认证缓存、异步批量写入与写合并）

**Files:**
- Create: `infrastructure-spring-boot-starter/src/main/resources/infra-schema-pg/V28__mcp_and_audit_tables.sql`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/key/McpKeyRecord.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/key/McpKeyStore.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/key/InMemoryMcpKeyStore.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/key/JdbcMcpKeyStore.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/key/McpKeyService.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/audit/McpCallAudit.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/audit/McpCallAuditStore.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/audit/InMemoryMcpCallAuditStore.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/audit/JdbcMcpCallAuditStore.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/audit/McpCallAuditRecorder.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/audit/JdbcInfraSecurityAuditStore.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/audit/InfraSecurityAuditService.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/core/JdbcConfigPublishAuditStore.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/core/InfrastructureConfigPublishAuditService.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/config/InfrastructureMcpAutoConfiguration.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/audit/InfrastructureSecurityAuditAutoConfiguration.java`
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/mcp/key/McpKeyAtomicQuotaAndCacheTest.java`
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/mcp/audit/McpCallAuditBatchWriterTest.java`

**Interfaces:**
- Consumes: `InfrastructureDataSourceResolver` (Task 2).
- Produces:
  - `V28__mcp_and_audit_tables.sql`: `infra_mcp_key` (`WITH (fillfactor = 80)`, `JSONB` 策略列, `allow_write BOOLEAN`, 无 `recent_calls`/`daily_counts`/`tool_counts` 冗余列), `infra_mcp_call` (`seq_id` + `action` + `INCLUDE` 覆盖索引 + `bm25`), `infra_security_audit` (`seq_id` + `INCLUDE` 覆盖索引 + `bm25` + 纯净 HMAC 无 `LEGACY_SYSTEM_ROW_SQL`), `infra_config_publish_audit`。
  - `McpKeyRecord.isAllowWrite()` / `setAllowWrite(boolean)`。
  - `McpKeyStore.reserveQuotaAtomic(String keyId, long nowMs, String dayKey, String monthKey)` -> 返回 `QuotaReservationResult`（`ALLOWED` / `RATE_LIMITED(retryAfter, rpm)` / `DAILY_QUOTA_EXCEEDED` / `MONTHLY_QUOTA_EXCEEDED` / `UNUSABLE`）。
  - `McpKeyStore.batchRecordStats(Map<String, KeyStatDelta> deltas)`（1s 写合并批量更新 `last_used_at` / `last_tool` / `error_count`）。
  - `McpCallAuditStore.appendBatch(List<McpCallAudit> batch)`（PG 下事务内 `SET LOCAL synchronous_commit = off` + `jdbc.batchUpdate`）。
  - `McpCallAuditStore.summarizeKeyUsage(String keyId, int days, int recentLimit)` -> 直接由 `infra_mcp_call` 覆盖索引 SQL 聚合返回 `{ dailyCounts, toolCounts, recentCalls }`（支持 `keyId == null` 查全局或按单 Key 精确过滤）。

- [ ] **Step 1: 编写失败单测 `McpKeyAtomicQuotaAndCacheTest` 与 `McpCallAuditBatchWriterTest`**，覆盖：① 16 线程并发抢占 `rpm=10` 精确通过 10 次、其余 429；② 认证缓存命中时不重复查库，但在 Key 撤销后（即使未过期缓存）`reserveQuotaAtomic` 必须 100% 拒绝且清缓存（Review Focus #1）；③ `allowWrite` 显式持久化且独立于业务写权限；④ 异步批量写入器每批 `batchUpdate` 落库、`flushNow()`/`destroy()` 零丢失、SQL 聚合返回精确 `dailyCounts`/`toolCounts`/`recentCalls`；⑤ PG 模式下跳过运行期 DDL 且自动走 `InfrastructureDataSourceResolver`。
- [ ] **Step 2: 运行单测确认 RED**。
- [ ] **Step 3: 编写 `V28__mcp_and_audit_tables.sql` 并重构 4 个 Store、Service 与 AutoConfiguration**（保持 `McpKeyRecord.toRedactedMap()` 结合 `McpCallAuditStore.summarizeKeyUsage()` 向外提供统一视图；`JdbcInfraSecurityAuditStore` 删除 `LEGACY_SYSTEM_ROW_SQL` 保留新行 HMAC；非拒绝类高并发安全审计走异步批量刷盘 + `SET LOCAL synchronous_commit = off`，拒绝/高危写事件同步立即刷盘）。
- [ ] **Step 4: 更新受新 Schema/删除 `LEGACY_SYSTEM_ROW_SQL` 影响的既有单测，运行 `mvn -o test "-Dtest=McpKey*,McpCall*,*SecurityAudit*,Config*Audit*"` 确认全绿**。
- [ ] **Step 5: 提交 commit**：`feat(pg): migrate MCP keys and audit tables to native PG V28 with HOT atomic quota, auth cache, and async batch writers`。

---

### Task 4: Flyway `V29` & `V30` + `infra_config_snapshot` / `infra_dependency_edge` / 统一搜索与 REST `search-content` 全 PG 化

**Files:**
- Create: `infrastructure-spring-boot-starter/src/main/resources/infra-schema-pg/V29__config_snapshot_and_dependency_graph.sql`
- Create: `infrastructure-spring-boot-starter/src/main/resources/infra-schema-pg/V30__unified_search_expand_types.sql`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/configcenter/ConfigSafeHostExtractor.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/configcenter/InfrastructureConfigSnapshotStore.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/configcenter/InfrastructureConfigSnapshotSyncService.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/core/InfrastructureDependencyEdgeStore.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/core/InfrastructureTopologyQueryService.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/configcenter/InfrastructureConfigCenterServiceImpl.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/web/InfrastructureConfigCenterController.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/core/InfrastructureUnifiedSearchQueryService.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/core/InfrastructureUnifiedSearchService.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mapper/InfrastructureUnifiedSearchDocMapper.java`
- Modify: `infrastructure-spring-boot-starter/src/main/resources/mapper/infrastructure/InfrastructureUnifiedSearchDocMapper.xml`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/config/InfrastructureAutoConfiguration.java`
- Delete / Retire: `ConfigContentSearcher` 实时 Nacos 扫描与 `SCAN_POOL`、`CONFIG_BRIDGE_POOL` 活桥
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/configcenter/ConfigSnapshotAndDependencyGraphTest.java`
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/core/InfrastructureUnifiedSearchPgNativeTest.java`

**Interfaces:**
- Consumes: `ConfigSecretMasker` (保持原样不动), `InfrastructureConfigCenterService`, `InfrastructureConnectionService`, `InfrastructureDataSourceResolver` (Task 2).
- Produces:
  - `ConfigSafeHostExtractor.extractHosts(String rawContent)` -> 仅返回凭证剥离后的 `List<HostEvidence>`（`host`, `port`, `keyName`），绝不含密码/Token/原始 URL。
  - `InfrastructureConfigSnapshotStore`:
    - `upsertBatch(List<ConfigSnapshotRow> rows)`（PG 下 `ON CONFLICT DO UPDATE ... WHERE nacos_md5 IS DISTINCT FROM EXCLUDED.nacos_md5` + `SET LOCAL synchronous_commit = off`）
    - `listMd5Index()`（走 `idx_infra_cfg_snap_env_ns` Index-Only Scan，零读 TOAST）
    - `searchContent(String keyword, List<String> environments, List<String> namespaces, String group, boolean allowHostMatch, McpCredentialScope scope, int limit)`
    - `computeNamespaceDrift(String leftNs, String rightNs, String group, String keyword, int limit)`
  - `InfrastructureConfigSnapshotSyncService`:
    - `syncIncremental()`（定时 300s + 启动延迟 15s + 手动触发带 10s 冷却）
    - `syncSingleAfterMutation(String namespaceId, String group, String dataId)` / `deleteSingleAfterMutation(...)`
    - `getSyncStatus()` -> `{ lastSyncedAt, configCount, edgeCount, syncing }`
  - `InfrastructureTopologyQueryService`:
    - `appDependencies(String appName, List<String> environments, List<String> namespaces, McpCredentialPolicy policy)` -> 1 次 PG 覆盖索引图查询 + 同库连接/资源聚合
    - `connectionImpact(String connectionId, List<String> environments, McpCredentialPolicy policy, int limit)` -> 升级为 PG 图查询
  - REST 新增：`POST /api/infrastructure/config-center/snapshot/sync`、`GET /api/infrastructure/config-center/snapshot/status`、`GET /api/infrastructure/platform-links/export`、`POST /api/infrastructure/platform-links/import`。

- [ ] **Step 1: 编写失败单测 `ConfigSnapshotAndDependencyGraphTest` 与 `InfrastructureUnifiedSearchPgNativeTest`**，覆盖：① 含内嵌密码 `redis://:mysecret@10.0.0.8:6379` 与 `jdbc:mysql://10.0.0.9:3306/app?user=u&password=p` 的配置同步后：`content_masked` 零明文密码、`secret_line_numbers_json` 含对应行号、`referenced_hosts` 仅含 `10.0.0.8:6379 10.0.0.9:3306`、`infra_dependency_edge` 准确生成 `APP_USES_CONFIG` + `CONFIG_REFS_CONN` 边；② `FULL`/`ENDPOINT` 档搜 `10.0.0.8` 命中该配置且**涉密行片段置空**，`META` 档搜 `10.0.0.8` 返回 **0 命中**（Review Focus #2）；③ 重复增量同步 MD5 未变化时跳过 Nacos `getConfig` 拉取且零覆盖写；④ `InfrastructureUnifiedSearchQueryService` 查 `CONFIG`/`MCP_KEY` 直接走 PG `infra_unified_search_doc` 并下推 `environments` + `namespaces`（无 `CONFIG_BRIDGE_POOL`）。
- [ ] **Step 2: 运行单测确认 RED**。
- [ ] **Step 3: 编写 `V29` / `V30` SQL 与全部同步、存储、拓扑、统一搜索及平台链接导入导出实现**。
- [ ] **Step 4: 运行相关测试套件 + `ConfigSecretMaskerTests` 确认全绿（证明未触碰任何既有脱敏红线）**。
- [ ] **Step 5: 提交 commit**：`feat(pg): add V29/V30 masked config snapshots, dependency graph, PG unified search, and platform-link import/export`。

---

### Task 5: 有效 Key 迁移脚本（`migrate_infra_mcp_keys_to_pg.py`）与 PG 非派生资产备份/恢复脚本（`backup_infra_pg.py`）

**Files:**
- Modify: `d:\idea_project\quotehub\scripts\requirements.txt`（追加 `pg8000`）
- Create: `d:\idea_project\quotehub\scripts\migrate_infra_mcp_keys_to_pg.py`
- Create: `d:\idea_project\quotehub\scripts\backup_infra_pg.py`
- Create: `d:\idea_project\quotehub\scripts\tests\test_infra_pg_scripts.py`

**Interfaces:**
- Consumes: `V28` `infra_mcp_key` 表结构与 MCP v2 12 工具名映射表；`dotenv_loader`。
- Produces:
  - `migrate_infra_mcp_keys_to_pg.py [--dry-run]`: 仅迁 `enabled = 1 AND revoked_at = 0 AND (expires_at = 0 OR expires_at > now)` 的有效 Key，幂等 `ON CONFLICT (id) DO NOTHING`，自动映射旧 `allowed_tools` 至 v2 工具名并推导 `allow_write`。
  - `backup_infra_pg.py [--output-dir ...] [--restore <archive.tar.gz>]`: 纯 Python `pg8000` 备份/恢复全部 8 张不可重建 PG 表（gzip JSONL + SHA-256 清单），Windows 与 CentOS 7 零编译直跑。

- [ ] **Step 1: 编写失败单测 `test_infra_pg_scripts.py`**，覆盖：① 仅筛选有效 Key（跳过已禁用/已撤销/已过期行）；② 旧 v1 `allowed_tools` 映射到 v2 12 工具名及 `allow_write` 推导；③ JSONL 导出 + SHA-256 校验 + 恢复 SQL 往返一致性。
- [ ] **Step 2: 运行 `pytest` / `unittest` 确认 RED**。
- [ ] **Step 3: 实现 `migrate_infra_mcp_keys_to_pg.py`、`backup_infra_pg.py` 并更新 `requirements.txt`**。
- [ ] **Step 4: 运行测试确认 GREEN**。
- [ ] **Step 5: 提交 commit**（在 `quotehub` 仓库）：`feat(scripts): add active MCP key MySQL-to-PG migrator and pg8000 backup/restore tool`。

---

## Wave 2：Pillar 2 — AI-Native MCP v2（读写分离、Draft 2020-12 门禁、安全封闭与自愈）

### Task 6: 引入 `networknt:json-schema-validator` + MCP v2 12 工具注册表、`outputSchema` 严格信封与参数防呆

**Files:**
- Modify: `infrastructure-spring-boot-starter/pom.xml`（`test` scope 引入 `com.networknt:json-schema-validator:1.5.1`）
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpStructuredContentNormalizer.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpPayloadGuard.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpArgumentValidator.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpToolRegistry.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpToolDefinition.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpPromptRegistry.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpProtocol.java`
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/mcp/McpV2ToolRegistryAndSchemaContractTest.java`

**Interfaces:**
- Produces:
  - 12 个严格读写分离工具定义（`infra_session`, `infra_search`, `infra_connections`, `infra_resources`, `infra_configs`, `infra_topology`, `infra_platform_links`, `infra_tasks`, `infra_config_write`, `infra_ops_write`, `infra_admin_read`, `infra_admin_write`），共 68 动作；`tools/list` 全量 JSON ≤ **25 KB**，零内部日期/波次文案，零重复 key 覆写，全量枚举 `enum` 齐全。
  - `McpStructuredContentNormalizer.wrapSuccess(action, data, meta)` -> 递归剥离所有 `null` 键值并输出标准 `{ action, ok: true, async?, data, meta? }` 信封。
  - `McpPayloadGuard.guard(envelope, maxBytes)` -> 超 128 KB 自动截断主明细列表并写 `meta.truncated/returned/total/nextHint`。
  - `McpArgumentValidator`: 修复 `strings()`（支持单字符串与逗号分隔）、`enumValue()`（大小写不敏感 + 返回完整 `validValues`）、`keyword`/`q` 别名互认、`pageSize` 统一默认 20 / 硬顶 100。

- [ ] **Step 1: 编写失败单测 `McpV2ToolRegistryAndSchemaContractTest`**，断言：① 12 工具列表与只读工具 `readOnlyHint=true, destructiveHint=false, idempotentHint=true`；② 只读 Key `tools/list` 不含 3 个写工具与 2 个 Admin 工具；③ ADMIN 全量 `tools/list` JSON 字节数 `<= 25_600` 且不含 `2026-` / `波` 等研发日志词；④ `strings("qa")` 返回 `["qa"]`、`strings("qa,uat")` 返回 `["qa","uat"]`、`enumValue("mysql", ...)` 返回 `"MYSQL"`、非法枚举异常带 `validValues`；⑤ `McpPayloadGuard` 对 300 KB 列表响应裁剪至 `<= 131_072` 字节且带 `meta.truncated=true`；⑥ `McpPromptRegistry` 默认参数不再生成非法占位符。
- [ ] **Step 2: 运行单测确认 RED**。
- [ ] **Step 3: 实现 12 工具注册表、`McpStructuredContentNormalizer`、`McpPayloadGuard`、`McpArgumentValidator`、`McpPromptRegistry` 与 `McpProtocol` 升级**。
- [ ] **Step 4: 运行单测确认 GREEN**。
- [ ] **Step 5: 提交 commit**：`feat(mcp): design AI-native MCP v2 12-tool read/write split surface, compact Draft 2020-12 outputSchema, payload guard, and forgiving arg validator`。

---

### Task 7: 安全隔离封闭（`McpScopeEnforcer`）、`notifications/cancelled` 鉴权与 Streamable HTTP 合规

**Files:**
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpScopeEnforcer.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpController.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpJsonRpcHandler.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpInFlightRegistry.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpResourceReader.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpProperties.java`
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/mcp/McpStreamableHttpAndSecurityHardeningTest.java`

**Interfaces:**
- Consumes: `McpKeyService.reserveQuotaAtomic` (Task 3), `McpToolRegistry` / `McpArgumentValidator` (Task 6).
- Produces:
  - `McpScopeEnforcer`: 统一环境/命名空间交集裁剪与生产写门禁，覆盖 `McpResourceReader` 全部 URI 与全部 12 工具。
  - `McpController`: 支持 `Authorization: Bearer`、`X-Mcp-Token`、`X-Infra-Mcp-Key`；`GET /mcp` 遇 `Accept: text/event-stream`（无 `application/json`）返回 `405 Method Not Allowed`；新增 `DELETE /mcp` 返回 `204`；动态回显 `MCP-Protocol-Version`；浏览器 `Origin` 白名单校验。
  - `McpJsonRpcHandler`: 鉴权前置覆盖 `notifications/cancelled` + `ownerKeyId:jsonRpcId` 注册键；校验前置（先检工具/动作/参数/权限再扣配额）；轻量工具绕过 16 槽重任务池；分层软预算（12s/25s）超时返回合规 `isError: false, async: true` + `infra_tasks` `nextCall`；可恢复业务错误统一走 `isError: true` + 结构化 JSON 文本；修正 `completions` 拼写与前缀/ADMIN 过滤；`logging/setLevel` 支持 RFC 5424 全 8 级。

- [ ] **Step 1: 编写失败单测 `McpStreamableHttpAndSecurityHardeningTest`**，覆盖：① `X-Mcp-Token` 与 `X-Infra-Mcp-Key` 认证通过；② `GET /mcp` 带 `Accept: text/event-stream` 返回 `405`；③ `DELETE /mcp` 返回 `204`；④ `MCP-Protocol-Version` 回显 `2025-06-18`；⑤ 非法 `Origin` 返回 `403`；⑥ 未认证与跨 Key 同 `id=1` 发 `notifications/cancelled` 无法中断他人任务（Review Focus #4）；⑦ `qa`-only Key 经 `infra://configs/prd/...` 或 `infra://resources` 返回 `SCOPE_FORBIDDEN`；⑧ 参数拼错不扣配额；⑨ `initialize` 返回 `capabilities.completions`、`completion/complete` 前缀过滤并隐藏 Admin 动作；⑩ 业务参数错返回 `isError: true` + 含 `errorCode`/`validValues`/`nextCall` 的文本。
- [ ] **Step 2: 运行单测确认 RED**。
- [ ] **Step 3: 实现 `McpScopeEnforcer`、`McpController`、`McpJsonRpcHandler`、`McpInFlightRegistry`、`McpResourceReader`、`McpProperties`**。
- [ ] **Step 4: 运行单测确认 GREEN**。
- [ ] **Step 5: 提交 commit**：`fix(mcp): close scope bypasses, enforce cancel auth & isolation, complete Streamable HTTP and tiered async task protocol`。

---

### Task 8: 垂直拆分 `McpToolInvoker` 为 8 个领域 Handler + 新增高 ROI AI 能力 + 全量 68 动作 Draft 2020-12 校验门禁

**Files:**
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/handler/McpSessionHandler.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/handler/McpSearchHandler.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/handler/McpConnectionHandler.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/handler/McpResourceHandler.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/handler/McpConfigHandler.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/handler/McpTopologyHandler.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/handler/McpPlatformLinkHandler.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/handler/McpAdminAndTaskHandler.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpToolInvoker.java`（精简为路由门面委托 8 个领域 Handler）
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/mcp/McpOutputSchemaValidationTest.java`
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/mcp/McpV2AiWorkflowActionsTest.java`

**Interfaces:**
- Consumes: `InfrastructureTopologyQueryService` / `InfrastructureConfigSnapshotStore` (Task 4), `McpScopeEnforcer` (Task 7), `McpStructuredContentNormalizer` / `McpPayloadGuard` / `McpArgumentValidator` (Task 6).
- Produces: 8 个领域 Handler 完整实现 12 工具 × 68 动作，包含：`infra_topology.app-dependencies`、`infra_resources.database-schema-diff`、`infra_resources.topic-health(includeClients=true)` + `locationCandidates`/`nextCall`、`infra_configs` 支持 `environment`/`leftEnvironment`/`rightEnvironment` 自动解析 `namespaceId`、`infra_tasks(get|list|cancel)`、`compact=true`/`includeDdl=false`/`fields` 投影。

- [ ] **Step 1: 编写失败单测 `McpOutputSchemaValidationTest`（用 `com.networknt:json-schema-validator:1.5.1` Draft 2020-12 校验全部 12 工具 × 68 动作含 `null`/歧义/异步样本，Review Focus #3）与 `McpV2AiWorkflowActionsTest`（覆盖 `app-dependencies`、`database-schema-diff`、`environment` 自动解析、`topic-health` `includeClients` + `locationCandidates`、`compact`/`includeDdl`）**。
- [ ] **Step 2: 运行单测确认 RED**。
- [ ] **Step 3: 拆分实现 8 个领域 Handler 并精简 `McpToolInvoker.java`，更新受 v2 工具名/结构影响的既有 MCP 单测**。
- [ ] **Step 4: 运行全量 MCP 测试套件 `mvn -o test "-Dtest=Mcp*"` 确认 100% GREEN**。
- [ ] **Step 5: 提交 commit**：`feat(mcp): split McpToolInvoker into 8 domain handlers, add AI workflow actions, and enforce Draft 2020-12 outputSchema gate`。

---

### Task 9: 修复 `mcp/` Stdio / CLI 桥接 5 个运行时 Bug 与抽出单源 33 家客户端配置生成器

**Files:**
- Create: `infrastructure-spring-boot-starter/mcp/clientTemplates.mjs`
- Create: `infrastructure-spring-boot-starter/mcp/clientTemplates.d.ts`
- Modify: `infrastructure-spring-boot-starter/mcp/infra-mcp-stdio.mjs`
- Modify: `infrastructure-spring-boot-starter/mcp/infra-mcp-cli.mjs`
- Modify: `infrastructure-spring-boot-starter/mcp/callArgs.mjs`
- Modify: `infrastructure-spring-boot-starter/mcp/tests/toolContract.test.mjs`
- Create: `infrastructure-spring-boot-starter/mcp/tests/clientTemplatesAndBridge.test.mjs`

**Interfaces:**
- Produces:
  - `clientTemplates.mjs`: `CLIENTS`（33 家元数据）、`generateClientConfig({ clientId, endpointUrl, token, authMode, transport, nodePath, cliPath })` -> `{ format: 'json'|'toml'|'yaml'|'sh', extension, filename, content, installHint }`（供 CLI 与 Console 前端唯一共同导入）。
  - Stdio 桥正确传递 `abort('client-cancel')`、透传 429 `retryAfter`、清理 `pending`；CLI `callArgs.mjs` 自动解析 JSON 对象/数组、支持 `INFRA_MCP_TOKEN` 与 `X-Mcp-Token`、30s `fetch` 超时、`process.execPath` 与 Windows `commandFound`。

- [ ] **Step 1: 编写失败单测 `clientTemplatesAndBridge.test.mjs`**，断言：① 全部 33 家客户端生成产物非空、所有 `format==='json'` 产物 `JSON.parse` 无错（`claude-desktop` 零 `//` 注释、VS Code 用 `servers`、`opencode`/`amp`/`copilot-cli` 正确分支）、下载扩展名与 `format` 匹配、`authMode='x-mcp-token'` 输出 `X-Mcp-Token`；② `callArgs.mjs` 正确解析 `--environments '["qa","uat"]'` 与 `INFRA_MCP_TOKEN`；③ Stdio 取消请求不报 `BRIDGE_TIMEOUT`、429 保留 `retryAfter`、`pending` 完结后清空。
- [ ] **Step 2: 运行 `node --test mcp/tests/*.test.mjs` 确认 RED**。
- [ ] **Step 3: 实现 `clientTemplates.mjs`/`.d.ts` 并修复 `infra-mcp-stdio.mjs`、`infra-mcp-cli.mjs`、`callArgs.mjs` 与 `toolContract.test.mjs`**。
- [ ] **Step 4: 运行 `node --test mcp/tests/*.test.mjs` 确认全部 GREEN**。
- [ ] **Step 5: 提交 commit**：`fix(mcp-cli): unify 33-client template generator and fix 5 stdio/CLI runtime bugs`。

---

## Wave 3：Pillar 3 — 控制台 UI/UX（`ui-ux-pro-max`）与前端工程收口

### Task 10: 浏览器「在线验证 Key / 只读试调」服务端端点 + 按 PG 聚合升级用量接口

**Files:**
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/key/McpKeyAdminController.java`
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/key/McpKeyLiveProbeService.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/config/InfrastructureMcpAutoConfiguration.java`
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/mcp/key/McpKeyLiveProbeServiceTest.java`

**Interfaces:**
- Consumes: `McpKeyService` (Task 3), `McpJsonRpcHandler` (Task 7).
- Produces:
  - `POST /api/infrastructure/mcp/keys/{id}/live-probe`: 鉴权（owner 或 `manage-all`），进程内实测 `initialize` → `tools/list` → `infra_session` → `infra_connections(list, pageSize=3)`，返回 `{ ok, totalMs, steps: [{ name, ok, ms, summary, errorCode? }], visibleTools, scopeSummary, sampleConnections }`，**响应体绝不含任何 Key 明文**。
  - `GET /api/infrastructure/mcp/keys/usage-trend?keyId=&days=7`: 由 PG `infra_mcp_call` 覆盖索引直出近 7 天按日统计，供控制台图表按单 Key 实时联动。

- [ ] **Step 1: 编写失败单测 `McpKeyLiveProbeServiceTest`**，验证越权用户 403、正常 Key 返回 4 步探针结果且序列化的 JSON 中不含明文 secret、单 Key 与全局 `usage-trend` 精确聚合。
- [ ] **Step 2: 运行单测确认 RED**。
- [ ] **Step 3: 实现 `McpKeyLiveProbeService` 与 `McpKeyAdminController` 端点**。
- [ ] **Step 4: 运行单测确认 GREEN**。
- [ ] **Step 5: 提交 commit**：`feat(mcp-admin): add server-side read-only key live-probe endpoint and PG-backed usage trend API`。

---

### Task 11: MCP 接入页拆分与工作台闭环（单源 33 家模板、在线试调抽屉、两段式签发抽屉、7 天图表口径与 `resolveContextPath`）

**Files:**
- Create: `infrastructure-spring-boot-starter/console/src/pages/mcp/clientConfigGenerator.ts`（直接封装导入 `../../../../mcp/clientTemplates.mjs`）
- Create: `infrastructure-spring-boot-starter/console/src/pages/mcp/McpLiveProbeDrawer.tsx`
- Create: `infrastructure-spring-boot-starter/console/src/pages/mcp/McpKeyIssueDrawer.tsx`
- Create: `infrastructure-spring-boot-starter/console/src/pages/mcp/McpSetupTab.tsx`
- Create: `infrastructure-spring-boot-starter/console/src/pages/mcp/McpKeysTab.tsx`
- Create: `infrastructure-spring-boot-starter/console/src/pages/mcp/McpAuditTab.tsx`
- Modify: `infrastructure-spring-boot-starter/console/src/pages/McpAccessPage.tsx`（从 7,130 行瘦身为协调壳，表格 `columns` 全部 `useMemo` + 子组件 `React.memo`）
- Modify: `infrastructure-spring-boot-starter/console/src/api/mcp.ts`
- Modify: `infrastructure-spring-boot-starter/console/src/api/request.ts`（导出统一 `resolveContextPath()` + 双拼防卫）
- Test: `infrastructure-spring-boot-starter/console/src/pages/mcp/__tests__/clientConfigGenerator.test.ts`

**Interfaces:**
- Consumes: `mcp/clientTemplates.mjs` (Task 9), `POST /keys/{id}/live-probe` & `GET /keys/usage-trend` (Task 10).
- Produces: 拆分后的 MCP 工作台子模块：支持 33 家零死配置 + `X-Mcp-Token` / `Bearer` 切换 + 正确后缀下载 + 零 Clone `curl` + 03 顶部 IP 白名单状态条 + 04→03 保留客户端与 Key 上下文 + 7 天图表随单 Key 联动 + 两段式签发抽屉（`allowWrite` 写总闸 + 工具组自动推荐权限串 + 字段级内联错误）+ 浏览器一键在线试调抽屉。

- [ ] **Step 1: 编写失败单测 `clientConfigGenerator.test.ts`**，覆盖 33 家配置一致性、下载扩展名、VS Code `servers` 键、`resolveContextPath` 防双拼 `/quotehub/infra/infra/mcp`、工具组→权限自动推荐逻辑（Review Focus #5 前半）。
- [ ] **Step 2: 运行 `npm test` 确认 RED**。
- [ ] **Step 3: 拆分并实现 `McpAccessPage` 与 6 个子模块，接入 `live-probe` 与 `usage-trend`**。
- [ ] **Step 4: 运行 `npm test`、`npm run typecheck:guard`、`npm run lint:guard` 确认 GREEN**。
- [ ] **Step 5: 提交 commit**：`feat(console): split McpAccessPage, unify 33-client generator, add live-probe & two-tier issue drawer`。

---

### Task 12: 全站错误态统一、KeepAlive `⌘K` 隔离、`<RouteErrorBoundary>`、首屏懒加载、配置快照提示、移动端与 A11y（`ui-ux-pro-max`）

**Files:**
- Create: `infrastructure-spring-boot-starter/console/src/components/RouteErrorBoundary.tsx`
- Modify: `infrastructure-spring-boot-starter/console/src/ConsoleApp.tsx`（`ConnectionsPage` 改为 `React.lazy`、每路由包 `<RouteErrorBoundary>`、透传 `active` prop、移动端底栏收口 ≤5 项 + 切页清 `location.search`）
- Modify: `infrastructure-spring-boot-starter/console/src/components/CommandPalette.tsx`
- Modify: `infrastructure-spring-boot-starter/console/src/hooks/usePageHotkeys.ts`
- Modify: `infrastructure-spring-boot-starter/console/src/pages/platformLinksView.ts`
- Modify: `infrastructure-spring-boot-starter/console/src/pages/PlatformLinksPage.tsx`（补充导出/导入按钮）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ResourceLocatorPage.tsx`
- Modify: `infrastructure-spring-boot-starter/console/src/pages/SourcesPage.tsx`（隐藏态暂停 SSE + 统一 `failureHints`）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/PipelinePage.tsx`（隐藏态暂停轮询）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConfigCenterPage.tsx`（搜索栏展示 PG 快照同步时间与「立即同步」按钮）
- Modify: `infrastructure-spring-boot-starter/console/src/pages/ConnectionsPage.tsx`（WS 错误统一 `failureHints` + 独立引入页面 CSS）
- Modify: `infrastructure-spring-boot-starter/console/src/styles/control-plane.css`（iOS 输入框 `16px`）
- Modify: `infrastructure-spring-boot-starter/console/src/styles/mcp-tools.css`（正文提升至 `12px`/`13px`）
- Modify: `infrastructure-spring-boot-starter/console/eslint.config.js`（恢复 6 条核心 `jsx-a11y` 规则）
- Test: `infrastructure-spring-boot-starter/console/src/components/__tests__/RouteErrorBoundaryAndPalette.test.ts`

**Interfaces:**
- Consumes: `failureHints.ts`, `requestFailure.ts`, `POST /config-center/snapshot/sync`, `GET/POST /platform-links/export|import` (Task 4).
- Produces: 全站单源错误归因、KeepAlive 安全 `⌘K` 与后台暂停、路由级错误边界、瘦身后首屏构建产物、合规移动端与 A11y。

- [ ] **Step 1: 编写失败单测 `RouteErrorBoundaryAndPalette.test.ts`**，验证单页抛错被边界捕获并展示恢复按钮、多 KeepAlive 页下 `⌘K` 仅激活当前活跃页（Review Focus #5 后半）、`platformLinksView` 对 `DATA_STORE_UNAVAILABLE` 映射标准中文提示而非「未知状态」。
- [ ] **Step 2: 运行 `npm test` 确认 RED**。
- [ ] **Step 3: 实施全站错误态统一、`RouteErrorBoundary`、KeepAlive 隔离与 `ConnectionsPage` 懒加载、CSS 拆分、移动端/A11y 与 `eslint.config.js` 恢复**。
- [ ] **Step 4: 全跑控制台门禁：`npm test`、`npm run typecheck:guard`、`npm run lint:guard`、`npm run dead-modules:guard`、`npm run build`**（检查打包产物：主 chunk 显著缩小、`@ant-design/icons` 与 `antd` 同块）。
- [ ] **Step 5: 提交 commit**：`feat(console): unify error hints, isolate KeepAlive palette/SSE, add RouteErrorBoundary, lazy-load ConnectionsPage, fix mobile & a11y`。

---

## Wave 4：Pillar 4 — SRE 运维硬化、日志降噪、全量验收与生产上线

### Task 13: 默认审计补强 + 5xx 落安全审计 + 3 大高频 WARN 清零 + 有界线程池收敛

**Files:**
- Create: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/audit/RequestAttributeInfrastructureAuditEnrichment.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/audit/InfrastructureSecurityAuditAutoConfiguration.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/audit/InfrastructureSecurityDenialAuditFilter.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/web/InfrastructureExceptionHandler.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/core/InfrastructureSecretAccessPolicy.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/provider/InfrastructureSelfHostedRocketMqProvider.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/provider/InfrastructureNacosServiceDetailPanelProvider.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/provider/InfrastructureRedisInstanceDetailPanelProvider.java`
- Modify: `infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/config/InfrastructureAutoConfiguration.java`
- Test: `infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/audit/ServerErrorAndWarnHygieneTest.java`

- [ ] **Step 1: 编写失败单测 `ServerErrorAndWarnHygieneTest`**，覆盖：① 500 `DATA_STORE_UNAVAILABLE` 响应落入统一安全审计且带真实 `errorCode`（1 分钟同键去重）；② `[RO-BYPASS]` 列表路径不打 WARN；③ 未启用自建 RocketMQ 短路返回空不打 WARN；④ Nacos/Redis 详情面板不再使用无界 `newCachedThreadPool`。
- [ ] **Step 2: 运行单测确认 RED**。
- [ ] **Step 3: 实现审计补强、5xx 捕获、WARN 清零与 Spring 托管有界线程池收敛**。
- [ ] **Step 4: 跑 starter 与 host 全量编译与单测 + starter jar 字节验（`BOOT-INF=0` 且内嵌 `index.html`）**。
- [ ] **Step 5: 提交 commit**：`fix(sre): capture 5xx DATA_STORE_UNAVAILABLE in security audit, eliminate WARN noise, bound panel thread pools`。

---

### Task 14: 重构 `quotehub/scripts/release_infra.py` 为 `systemd` + 自动回滚 + 升级文档 & 生产硬切上线验收

**Files:**
- Modify: `d:\idea_project\quotehub\scripts\release_infra.py`
- Create: `d:\idea_project\quotehub\scripts\health_probe.py`（纳入版本管控并补 MCP v2 探活）
- Create: `d:\idea_project\quotehub\scripts\tests\test_release_infra.py`
- Modify: `d:\idea_project\spring-starter-integration-platform\CHANGELOG.md`
- Modify: `d:\idea_project\spring-starter-integration-platform\docs\MCP.md`
- Modify: `d:\idea_project\spring-starter-integration-platform\docs\VERIFICATION-GAPS.md`

- [ ] **Step 1: 编写 `test_release_infra.py` 校验 `release_infra.py` 远端脚本模板不含 `springboot.sh`、强制检查 `infra.env`、包含备份/原子替换/`systemctl restart quotehub-infra.service`/`infraPg` 校验与失败自动回滚**。
- [ ] **Step 2: 运行测试 RED → 实现 `release_infra.py` 与 `health_probe.py` → 运行测试 GREEN**。
- [ ] **Step 3: 同步更新 `CHANGELOG.md`、`docs/MCP.md`、`docs/VERIFICATION-GAPS.md` 并提升版本号至 `2.1.0.RELEASE`（或对齐 `infrastructure-quotehub-host/pom.xml`），全量构建 `starter` (`mvn -o clean install`) 与 `host` (`mvn -o clean package`) 校验双模块 100% 绿且 nested starter MD5 一致**。
- [ ] **Step 4: 全分支最终独立评审（Fresh Code Reviewer Subagent）并修复所有 Critical/Important 发现**。
- [ ] **Step 5: 生产硬切上线与真实端到端验收**：
  1. 执行 `release_infra.py`（`systemd` 原子替换 + 自动运行 Flyway `V28`–`V30` + 验证 `db/redis/infraPg/infra` 全 `UP`）；
  2. 执行 `migrate_infra_mcp_keys_to_pg.py`（先 `--dry-run` 再正式迁移已启用有效 Key）；
  3. 部署新版 `health_probe.py` 与 `backup_infra_pg.py` 并实跑 1 次备份 + 1 次全量探活；
  4. 实测生产 MCP v2 端点：`GET /mcp` SSE `405`、`X-Mcp-Token` 鉴权、`tools/list` ≤25 KB、`infra_connections`/`infra_topology.app-dependencies`/`infra_configs.search-content` 响应耗时与严格 Schema 校验 100% PASS。

---

## Self-Review Check (Completed)

1. **Spec coverage**: Pillar 1 (`V28`–`V30` + 极致 PG 性能 + 迁移/备份 + REST `search-content` + 平台链接导入导出)、Pillar 2 (12 工具 + Draft 2020-12 + 安全隔离 + Streamable HTTP + 防撑爆/分层预算/`infra_tasks`/AI 新动作 + CLI 5 Bug + `McpToolInvoker` 拆分)、Pillar 3 (单源 33 家 + 在线试调 + 签发抽屉 + 错误态 + KeepAlive + 懒加载 + 移动端/A11y)、Pillar 4 (`release_infra.py` + 5xx 审计 + WARN + 线程池 + Git 归档 + 文档) 全部 1:1 映射到 Task 1–14，无遗漏。
2. **Type consistency**: `InfrastructureDataSourceResolver`、`McpKeyStore.reserveQuotaAtomic`、`McpKeyStore.batchRecordStats`、`McpCallAuditStore.summarizeKeyUsage`、`ConfigSafeHostExtractor`、`InfrastructureTopologyQueryService`、`McpScopeEnforcer`、`McpStructuredContentNormalizer`、`McpPayloadGuard`、`McpArgumentValidator`、`clientTemplates.mjs` 跨任务签名严格一致。
3. **Review Focus**: 5 条高危边角已全部钉入对应 Task 的 Step 1 失败单测。

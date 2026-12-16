## spring-starter-integration-platform · 初版（滚动更新）

**AI 原生 MCP 基础设施控制面与可插拔 Spring Boot 3.4（Java 21）Starter——一跳 SRE 诊断，生产写删硬禁。** 以瘦库 starter（`BOOT-INF=0`）形态直接嵌入宿主应用，通过声明式 SPI 统一纳管 Nacos、PostgreSQL / PolarDB、MySQL、Redis、Kafka、RocketMQ、RabbitMQ、Elasticsearch、Milvus，内嵌 React 19 + Ant Design 6 + Tailwind v4 七页精密控制台，并向 33+ AI Agent 暴露严格契约、极省 Token、生产写删硬禁的原生 MCP 网关。

**本版 3.0.0.RELEASE 完成 AI 原生 MCP 控制面闭环、PolarDB PG 16 `V35` 极限读写性能、Java 21 / Spring Boot 3.4.13 底座现代化与旗舰开源演示交付**：

### 核心能力

- **AI 原生 MCP 网关（Streamable HTTP · 三端单文件 stdio 桥 · 33+ AI 客户端）**：
  - **13 个读写分离工具 / 76 个动作 / 14 套内置 SRE 提示词 / 3 个只读资源 URI + 3 个 RFC 6570 模板**：普通只读 Key 自动裁剪为 9 个安全工具（清单 `≤ 32 KB`），写与管理工具对无权主体彻底不可见；支持无状态 `GET /mcp`（`server/discover`）发现服务卡、`?surface=compact` 精简模式，并通过 `MCP-Protocol-Version` 协商兼容 `2025-06-18` / `2025-03-26` / `2024-11-05`。
  - **一跳 SRE 诊断枢纽（`infra_diagnose`）**：6 个 Java 21 有界虚拟线程并发动作（`service` ~40ms 含 `AMBIGUOUS` 候选与可执行 `nextCall`、`resource` ~286ms、`connection` ~120ms、`triage` ~367ms、`env-diff` 6 路并发 ~297ms、`blast-radius` ~210ms），配合 `infra_topology.app-dependencies` 一跳拉出应用全栈依赖。
  - **严格 Draft 2020-12 零 `oneOf` / 零 `null` 契约 + 双层 Token 工程**：统一信封递归剥离 `null`，根治严格 MCP 客户端 `MCP_INVALID_RESULT`；`census` 默认摘要省 ~95%，请求头 `X-MCP-Compact-Text: true` 再省 **51.9%**（`24,707 B → 11,886 B`）并 100% 保留 `structuredContent`；全线兼容 `query` / `keyword` / `q` 参数别名。
  - **企业级安全与可靠性铁律**：`McpProductionGuard` fail-closed 6 环境白名单（仅 `dev/qa/uat/test/testing/sit`，其余一律生产）代码层硬禁生产写与删（`-32003`）；四档凭据口径 + 字段白名单配错回落最严 `meta`；JSON-RPC Batch 逐条审计并预占 Bucket4j PG 配额；限流 `-32029`/429+`Retry-After` 与 403 分层；长任务 2s 转 `ASYNC_ACCEPTED` + 真取消 + 3 分钟硬顶；支持自定义 `infrastructure.mcp.path` 多 Starter 共存。
  - **零依赖跨平台分发**：同步发布 Windows x64 / Linux x64 / macOS ARM64 单文件 Node SEA stdio 桥、`infra-mcp-cli.mjs` 33+ 客户端探测与备份落盘、以及粘贴即自建自验的 [`AGENT_SETUP.md`](https://github.com/dengmeiluan/spring-starter-integration-platform/blob/master/AGENT_SETUP.md)。
- **PostgreSQL 16 / PolarDB 统一数据面与极限读写性能（V28–V35）**：
  - 将 MCP 密钥与 Bucket4j 限流桶、HMAC 防篡改安全与调用审计、脱敏 Nacos 配置快照、服务依赖拓扑图、以及三阶统一检索（`EXACT` / `PREFIX` / `BM25` + `pg_trgm`）统一收编至原生 PostgreSQL。
  - **`V35` 物化 `source_count` 与覆盖索引**：`idx_infra_resource_search_doc_stats_v35` 实现 61,339 条逻辑资源目录统计 **15.17 ms Index-Only Scan**（提速 ~36×）；`selectCountReconciliation` 重写为单趟 `GROUP BY`；30 分钟 SWR 缓存与全源授权短路消除慢路径。
- **Java 21 + Spring Boot 3.4.13 + 高星开源底座**：
  - 全面升级至 Java 21 LTS、Spring Boot 3.4.13、Jakarta EE 10、Flyway 10 与 `AutoConfiguration.imports`；采用 Caffeine 3、Resilience4j 2、Bucket4j 8、ShedLock 6、Victools + NetworkNT JSON Schema Draft 2020-12、`java-diff-utils`、RE2J、Guava、IPAddress 与 Commons CSV 替换手搓轮子；`infrastructure-demo-host`（内嵌 H2）60 秒零外部依赖体验。
- **内嵌精密控制台 v4（React 19 + Ant Design 6 + Tailwind v4）与旗舰在线演示**：
  - 集成 CodeMirror 6 + Merge View、TanStack Query v5 + Virtual、ECharts 6、`cmdk`（`Ctrl K`）、SSE `Last-Event-ID` 断点续传、0 截断双层 MCP 命令预览与 HMAC 审计工作台；同步上线 GitHub Pages 旗舰展示官网与零后端七页演示站（[官网](https://dengmeiluan.github.io/spring-starter-integration-platform/) · [直达控制台演示](https://dengmeiluan.github.io/spring-starter-integration-platform/demo/)）。

### 验证证据

| 门禁 | 结果 |
|---|---|
| 后端全量测试（JDK 21 / Spring Boot 3.4.13） | 5,574 / 0 失败 |
| 前端契约测试 + Vitest + TypeScript + ESLint + Knip | 2,631 契约 / 73 Vitest / 0 错 0 死代码 |
| MCP 协议契约与三平台单文件 EXE E2E（Win/Linux/macOS-15） | 54 / 54 + 三端端到端全绿 |
| 可达性（4 视口 × 12 路由 × 5 断言）+ 跨面一致性 + 无障碍普查 | 240 / 240 · 6 / 6 · 11 / 11 |
| Playwright + axe-core WCAG 2.1 AA 双主题实机 E2E | 42 / 42 |
| Demo Host 真机拉起 + 零后端静态演示站（7 页 0 泄漏请求） | 7 / 7 · 7 / 7 |
| 库 JAR 契约 + 供应链档案（`BOOT-INF=0` / sources / javadoc / CycloneDX SBOM） | 全部通过 |

### 发行资产

| 文件 | 用途 |
|---|---|
| `infrastructure-spring-boot-starter-3.0.0.RELEASE.jar` | Starter 主库 JAR（内嵌控制台，`BOOT-INF=0`） |
| `infrastructure-spring-boot-starter-3.0.0.RELEASE-sources.jar` | 源码 JAR |
| `infrastructure-spring-boot-starter-3.0.0.RELEASE-javadoc.jar` | Javadoc 文档 JAR |
| `infrastructure-spring-boot-starter-sbom.json` | CycloneDX 1.6 SBOM |
| `infra-mcp-windows-x64.exe` | Windows x64 单文件 MCP stdio 桥 |
| `infra-mcp-linux-x64` | Linux x64 单文件 MCP stdio 桥 |
| `infra-mcp-darwin-arm64` | macOS Apple Silicon 单文件 MCP stdio 桥 |
| `SHA256SUMS` | 全部发行资产 SHA-256 校验和 |

### 5 分钟上手

```xml
<dependency>
  <groupId>io.github.dengmeiluan.infra</groupId>
  <artifactId>infrastructure-spring-boot-starter</artifactId>
  <version>3.0.0.RELEASE</version>
</dependency>
```

详细接入与 AI 一键闭环见 [`AGENT_SETUP.md`](https://github.com/dengmeiluan/spring-starter-integration-platform/blob/master/AGENT_SETUP.md)、[`docs/QUICKSTART.md`](https://github.com/dengmeiluan/spring-starter-integration-platform/blob/master/docs/QUICKSTART.md)、[`docs/MCP.md`](https://github.com/dengmeiluan/spring-starter-integration-platform/blob/master/docs/MCP.md) 与 [`infrastructure-demo-host/README.md`](https://github.com/dengmeiluan/spring-starter-integration-platform/blob/master/infrastructure-demo-host/README.md)。

> 资产完整性快速校验：`sha256sum -c SHA256SUMS --ignore-missing`（Windows PowerShell：`Get-FileHash infra-mcp-windows-x64.exe -Algorithm SHA256` 对照 `SHA256SUMS`）。

> 发布线约定：「初版（滚动更新）」是本仓唯一公开发布线；版本号递增，但仓库始终只保留一个初版提交、一个标签、一个滚动更新 Release，资产与说明直接覆盖刷新。

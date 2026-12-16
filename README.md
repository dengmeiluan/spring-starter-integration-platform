<p align="center">
  <img src="docs/assets/banner-zh.svg" alt="spring-starter-integration-platform：AI 原生 MCP 基础设施控制面，一跳 SRE 诊断，生产写删硬禁" width="100%" />
</p>

<h1 align="center">spring-starter-integration-platform · AI 原生 MCP 基础设施控制面</h1>

<p align="center">
  <strong>一跳 SRE 诊断，生产写删硬禁——把「连接发现 → 只读验活 → 15ms 资源定位 → 脱敏配置 Diff → AI 原生 MCP 排障」收进一个瘦库 Spring Boot 3.4 Starter（<code>BOOT-INF=0</code>）。</strong><br />
  统一纳管 Nacos、PolarDB / PostgreSQL、MySQL、Redis、Kafka、RocketMQ、RabbitMQ、Elasticsearch、Milvus；<br />
  原生 PG 16 <code>V35</code> 驱动 15.2ms 目录聚合，33+ AI Agent 经 <strong>Streamable HTTP / 三端单文件 stdio 桥</strong> 安全只读排障。
</p>

<p align="center">
  <a href="https://dengmeiluan.github.io/spring-starter-integration-platform/"><img src="https://img.shields.io/badge/%F0%9F%8E%AA_%E5%9C%A8%E7%BA%BF%E6%BC%94%E7%A4%BA-%E7%82%B9%E5%BC%80%E5%8D%B3%E7%8E%A9-14c8b0?style=flat-square" alt="在线演示" /></a>
  <a href="https://github.com/dengmeiluan/spring-starter-integration-platform/releases"><img src="https://img.shields.io/github/v/release/dengmeiluan/spring-starter-integration-platform?display_name=release&style=flat-square" alt="Release" /></a>
  <a href="https://github.com/dengmeiluan/spring-starter-integration-platform/actions/workflows/ci.yml"><img src="https://github.com/dengmeiluan/spring-starter-integration-platform/actions/workflows/ci.yml/badge.svg" alt="CI" /></a>
  <a href="docs/MCP.md"><img src="https://img.shields.io/badge/MCP-Streamable%20HTTP%20%7C%2013%20Tools%20%7C%2014%20Prompts-6E56CF?style=flat-square" alt="AI-Native MCP" /></a>
  <a href="https://openjdk.java.net"><img src="https://img.shields.io/badge/Java-21%20LTS-007396?style=flat-square&logo=openjdk&logoColor=white" alt="Java 21" /></a>
  <a href="https://spring.io/projects/spring-boot"><img src="https://img.shields.io/badge/Spring%20Boot-3.4.13-6DB33F?style=flat-square&logo=springboot&logoColor=white" alt="Spring Boot 3.4.13" /></a>
  <a href="https://www.postgresql.org"><img src="https://img.shields.io/badge/PolarDB%20PG-16%20%7C%20V35%2015.2ms-336791?style=flat-square&logo=postgresql&logoColor=white" alt="PolarDB PG 16" /></a>
  <a href="https://github.com/dengmeiluan/spring-starter-integration-platform/actions/workflows/codeql.yml"><img src="https://github.com/dengmeiluan/spring-starter-integration-platform/actions/workflows/codeql.yml/badge.svg" alt="CodeQL" /></a>
  <a href="https://securityscorecards.dev/viewer/?uri=github.com/dengmeiluan/spring-starter-integration-platform"><img src="https://api.securityscorecards.dev/projects/github.com/dengmeiluan/spring-starter-integration-platform/badge" alt="OpenSSF Scorecard" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-blue.svg?style=flat-square" alt="License Apache-2.0" /></a>
  <a href="#-贡献"><img src="https://img.shields.io/badge/PRs-welcome-brightgreen.svg?style=flat-square" alt="PRs Welcome" /></a>
</p>

**一句话**：别人给你分散的 Nacos 网页、云控制台和脆弱的排障胶水脚本；`spring-starter-integration-platform` 直接嵌进你的 Spring Boot 宿主，交付一条**面向 AI 时代构建、一跳排障、极省 Token、零明文、生产写删硬禁**的完整基础设施控制面闭环。

**直达入口**：[🎪 旗舰官网与在线演示](https://dengmeiluan.github.io/spring-starter-integration-platform/) · [🖥️ 零后端七页控制台 Demo](https://dengmeiluan.github.io/spring-starter-integration-platform/demo/) · [🤖 AI 一键搭建/接入 (`AGENT_SETUP.md`)](AGENT_SETUP.md) · [📦 Release 发行包（含三端 MCP 单文件 EXE & SBOM）](https://github.com/dengmeiluan/spring-starter-integration-platform/releases) · [⚡ 5 分钟接入](#-5-分钟接入) · [📚 文档索引](docs/README.md) · [English README](README_EN.md)

> **30 秒看懂为什么 AI 时代需要它**：
> - **AI 一跳诊断，不是 6 轮盲查**：`infra_diagnose` 在 Java 21 有界虚拟线程上并发汇聚连接、配置、资源与拓扑（`env-diff` 6 路并行 **297ms**、`service` **40ms** 模糊消歧并带可执行 `nextCall`），配合 `infra_topology.app-dependencies` 一跳拉出应用全栈依赖。
> - **为 LLM 上下文与严格客户端做极限工程**：严格 JSON Schema Draft 2020-12（**0 `oneOf` · 0 `null`**）根治严格客户端拒收；`census` 摘要省 **~95%**，`X-MCP-Compact-Text: true` 再省 **51.9%** 传输体积且 100% 保留 `structuredContent`；只读 Key 自动将 13 工具裁剪为 **9 个安全工具**（清单 ≤ 32 KB）。
> - **敢放给 AI 用的生产安全铁律**：`McpProductionGuard` fail-closed 6 环境白名单（空/未知一律按生产）代码层硬禁生产写与删（`-32003`，不可关闭）；四档凭据口径 + 字段白名单配错回落最严 `meta`；HMAC 防篡改统一安全审计 + 批量逐条审计配额 + 2s 转异步真取消 + 3 分钟硬顶。
> - **零摩擦全闭环嵌入**：瘦库 JAR（`BOOT-INF=0`）共享宿主登录/权限 SPI，PG 16 `V35` 实现 61,339 文档 **15.2ms** 索引仅扫描，附零依赖 H2 Demo Host、三端单文件 stdio EXE、33+ 客户端一键落盘 CLI 与 [AGENT_SETUP.md](AGENT_SETUP.md)。

---

## 🤖 为什么 AI 时代需要原生 MCP 基础设施控制面

![从多轮查证到一跳诊断：对比传统 AI Agent 接入基础设施的五大死穴与 spring-starter-integration-platform 原生 MCP 工程闭环](docs/assets/ai-mcp-workflow.svg)

在 AI Agent 接管日常排查与研发协作的今天，把「零散运维脚本」套一层简陋 MCP 包装，几乎必然撞上五堵墙。本项目从架构底层重写了整条链路：

| 传统 AI Agent 接入基建的死穴 | `spring-starter-integration-platform`（`3.0.0.RELEASE`）的硬核工程解 |
|---|---|
| **串行查证、5–8 轮拼线索，极易幻觉** | **13 读写分离工具 / 76 动作 / 14 套 SRE 提示词**，`infra_diagnose` 一跳有界虚拟线程并发汇聚（`env-diff` 297ms / `service` 40ms），模糊命中自带 Top-10 候选与可执行 `nextCall` |
| **原始大响应（270 KB+）瞬间挤爆上下文** | 双层 Token 工程：`infra_connections.census(detail=summary)` 省 **~95%**；请求头 `X-MCP-Compact-Text: true` 再省 **51.9%**（`24,707 B → 11,886 B`）且完整保留 `structuredContent`；`?surface=compact` 精简侧栏 |
| **返回契约漂移，严格 MCP 客户端直接拒收** | 严格 JSON Schema Draft 2020-12 统一信封 + 递归剥离 `null`（**0 `oneOf` · 0 `null`**），彻底消除严格客户端 `MCP_INVALID_RESULT`；只读 Key 工具清单自动收窄至 ≤ 32 KB |
| **生产误写删库、凭据明文过曝、配错静默放大** | `McpProductionGuard` fail-closed 白名单硬禁生产写删（`-32003`，写进服务卡 `instructions` 让模型未调用先知边界）；四档凭据口径 + 字段白名单配错回落最严 `meta` 绝不静默放大 |
| **批量绕限、长任务占死连接池、33 客户端手搓配置** | JSON-RPC Batch 逐条审计并预占 Bucket4j PG 配额；限流 `-32029`/429+`Retry-After` 与 403 分层；长任务 2s 转 `ASYNC_ACCEPTED` + `notifications/cancelled` 真取消 + 3 分钟硬顶；三端单文件 EXE + 33+ 客户端 CLI + `AGENT_SETUP.md` |

### 直接复制给你的 AI Agent（Claude Code / Cursor / Codex）的三条真实 SRE 剧本

接入后，无需记住任何参数表，直接用自然语言发问即可触发一跳只读排障：

> **剧本 1 · 跨环境差异定位（`env-diff`，6 路并发 ~297ms）**
> `用 infra_diagnose 的 env-diff 对比 qa 与 uat 的 order-service，列出配置、连接和健康差异及证据。`

> **剧本 2 · 变更前爆炸半径评估（`blast-radius`，~210ms）**
> `用 infra_diagnose 的 blast-radius 查 order-service 关联连接重启的影响范围，标明受影响服务、配置引用与证据。`

> **剧本 3 · 报警故障一跳初诊与自愈（`triage` + `nextCall`，~367ms）**
> `用 infra_diagnose 的 triage 排查 uat 订单服务超时线索，给出脱敏证据与下一步可执行只读建议。`

### 真实一跳 JSON-RPC 往返样例（开启 `X-MCP-Compact-Text: true` 省 51.9%）

```bash
curl -sS -X POST http://127.0.0.1:18080/mcp \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer $INFRA_MCP_TOKEN" \
  -H "X-MCP-Compact-Text: true" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"infra_diagnose","arguments":{"action":"env-diff","target":"order-service","leftEnvironment":"qa","rightEnvironment":"uat"}}}'
```

```json
{
  "jsonrpc": "2.0",
  "id": 1,
  "result": {
    "content": [{ "type": "text", "text": "infra_diagnose/env-diff ok: order-service (qa vs uat, 3 diffs, 297ms)" }],
    "structuredContent": {
      "ok": true,
      "tool": "infra_diagnose",
      "action": "env-diff",
      "data": {
        "target": "order-service",
        "leftEnvironment": "qa",
        "rightEnvironment": "uat",
        "diffCount": 3,
        "masked": true,
        "nextCall": { "tool": "infra_configs", "arguments": { "action": "diff", "leftDataId": "order-service.properties", "leftEnvironment": "qa", "rightEnvironment": "uat" } }
      }
    }
  }
}
```

> **让 AI 自动完成安装与协议验收**：直接把 **[AGENT_SETUP.md](AGENT_SETUP.md)** 中的契约段粘贴给你的 AI Agent，即可自动完成本地 Demo Host 拉起或宿主嵌入、`SHA256SUMS` 校验、33+ 客户端安全备份落盘，并实跑 `probe` + `tools/list` + `prompts/list` + `infra_diagnose` 端到端验收。

---

## 🛡️ 企业级 MCP 协议、权限自裁与安全护栏

![AI 原生 MCP 接入面与一跳诊断闭环：Streamable HTTP、三端单文件 stdio 桥与 33+ 客户端 CLI 统一汇聚至 infra_diagnose 枢纽与 Fail-Closed 生产写删禁令](docs/assets/mcp-surfaces.svg)

### 完整 MCP 能力面（13 工具 / 76 动作 · 14 套 SRE 提示词 · 6 资源/模板）

| 分层 | 注册数量 | 真实对象与权限自裁规则 |
|---|---|---|
| **只读观测与诊断工具** | **8 工具**（`readOnlyHint=true`） | `infra_diagnose`（6 动作并发枢纽）、`infra_topology`（应用全栈依赖/逆向影响）、`infra_search`（PG BM25 统一检索）、`infra_connections`（10 动作含 `census` / `redis-key-probe` / `dbx-config`）、`infra_resources`（21 动作含 `table-inspect` / `topic-health` / `index-inspect`）、`infra_configs`（14 动作含 `diff` / `search-content` / `namespace-drift`）、`infra_platform_links`、`infra_session` |
| **异步长任务控制** | **1 工具**（3 动作） | `infra_tasks`（`get` / `list` / `cancel`）：2s 软预算转 `ASYNC_ACCEPTED`，支持跨实例续传、`notifications/cancelled` 真中断与 3 分钟硬顶。**普通只读 Key 在 `tools/list` 中自动裁剪，仅可见上述 9 个安全工具** |
| **非生产受控写工具** | **2 工具**（9 动作） | `infra_config_write`（`publish/delete/rollback-config`，需 CAS MD5 + `confirm=true`）与 `infra_ops_write`（连接/陈旧资源刷新、平台链接变更）。**对只读 Key 彻底不可见；对生产及未知环境永远返回 `-32003`** |
| **ADMIN 治理工具** | **2 工具**（6 动作） | `infra_admin_read`（调用审计/统计/脱敏密钥台账）与 `infra_admin_write`（轮换/吊销密钥）。**对非 ADMIN 角色彻底不可见** |
| **内置 SRE 提示词** | **14 套**（`prompts/list`） | 4 套一跳诊断快捷提示词（`sre-incident-triage` / `env-drift-audit` / `change-blast-radius` / `connection-health-check`）+ 10 套深度运维手册（应用全栈依赖、跨环境配置对比、生产变更风险评估、异常连接排查、元数据侦察、连接清册、DBX 导出、新鲜度刷新等） |
| **只读资源与模板** | **3 URI + 3 模板** | 具体 URI：`infra://connections`、`infra://resources`、`infra://platform-links`；RFC 6570 模板：`infra://connections/{connectionId}`、`infra://resources/{resourceKey}`、`infra://configs/{namespaceId}/{dataId}{?group}`（同源权限与脱敏守卫） |

### `infra_diagnose` 六大有界虚拟线程并发动作

全线兼容 `query` / `keyword` / `q` 检索别名，可恢复错误统一附带 `hint`、`validValues` 与权限内只读 `nextCall`：

| 动作 (`action`) | 一次调用解决什么问题 | 实测耗时 |
|---|---|---|
| **`service`** | 汇总目标服务的配置快照、关联连接、依赖资源与拓扑；模糊命中返回 `AMBIGUOUS` + Top-10 候选 + 可执行 `nextCall` | ~40 ms |
| **`resource`** | 定位库表 / Topic / ES 索引的跨源归属、物理成员与结构漂移详情 | ~286 ms |
| **`connection`** | 拉取连接健康四态、脱敏坐标、关联配置与关联资源 | ~120 ms |
| **`triage`** | 按故障线索跨连接 / 配置 / 资源并行初诊，输出假设与下一步只读动作 | ~367 ms |
| **`env-diff`** | 6 路并发比对左右环境（如 `qa` vs `uat` / `prod`）的存在性、MD5 与健康差异 | ~297 ms |
| **`blast-radius`** | 从单个连接或资源反向评估受影响的服务、配置引用与环境分布 | ~210 ms |

### 难以复制的企业级 MCP 工程护城河

- **四档凭据口径 + 字段白名单（配错绝不静默放大）**：API Key 支持 `credential-scope`（`full` / `endpoint-account` / `endpoint` / `meta`）、`field-allowlist`（密码类字段任何清单均不可选）与 `namespaces` / 环境标签服务端 WHERE 下推；若 yml 配置写错，宁可 WARN 后**整把回落最严 `meta` 档并保留合法 namespaces 收窄**，绝不静默放宽成 `full`。
- **生产写与删硬禁令（不可关闭的不变量）**：`McpProductionGuard` 采用 fail-closed 白名单，**仅** `dev`、`qa`、`uat`、`test`、`testing`、`sit` 归类测试域，空白/未知/空值一律按生产处理，写删请求永久返回 JSON-RPC `-32003`，并在 `GET /mcp` 服务卡 `instructions` 中实名宣告。
- **批量防绕过、错误码分层与多 Starter 共存**：JSON-RPC Batch 逐条审计、逐条预占 Bucket4j PG 配额；限流返回 `-32029` + HTTP `429` + `Retry-After`（刻意与 `-32003` 403 分开，避免 Agent 误判永久失败）；`X-Request-Id` 贯穿响应头、PG 审计表与服务端日志；支持自定义 `infrastructure.mcp.path` 及 `infrastructure*` Bean 命名隔离，与宿主其他 MCP Starter 零冲突共存。
- **协议规格与多修订兼容**：提供无状态 Streamable HTTP `POST /mcp` 与发现服务卡 `GET /mcp`（同形于 `server/discover`，支持 `?surface=compact` / `X-MCP-Surface: compact`），认证兼容 `Authorization: Bearer`、`X-Mcp-Token` 与 `X-Infra-Mcp-Key`；协议版本协商完整兼容 `2025-06-18` / `2025-03-26` / `2024-11-05`（客户端请求原样回显，未命中回落实现基线并诚实回报 `fallbackReason`）。

### 33+ AI 客户端一键探测、安全落盘与探活

```bash
# 1. 探测本机已安装的 AI 客户端（Claude Code / Cursor / Codex / VS Code / Windsurf / Cline / Zed / Kiro / TRAE / +24）
node infrastructure-spring-boot-starter/mcp/infra-mcp-cli.mjs detect --json

# 2. 安全合并写入配置（写入前自动备份原文件，拒绝写入占位符 token）
node infrastructure-spring-boot-starter/mcp/infra-mcp-cli.mjs install cursor --url http://127.0.0.1:18080/mcp --token "$INFRA_MCP_TOKEN" --write

# 3. 端到端协议探活（输出协议版本、工具数与脱敏 key 前缀）
node infrastructure-spring-boot-starter/mcp/infra-mcp-cli.mjs probe --url http://127.0.0.1:18080/mcp --token "$INFRA_MCP_TOKEN"
```

> 完整 13 工具 / 76 动作明细、14 套提示词、三端单文件 EXE（`infra-mcp-windows-x64.exe` / `linux-x64` / `darwin-arm64`）与权限矩阵见 **[docs/MCP.md](docs/MCP.md)**。

---

## 🖼️ 真机控制台一览（11 张真实截图 · 4 张 MCP 专题 + 亮暗双主题）

### MCP 控制面四联专题（工具目录 / 33 家客户端 / 密钥与配额 / 统一安全与调用审计）

<p align="center">
  <img src="docs/screenshots/mcp-workbench.png" width="49%" alt="MCP 工具目录：AI 一跳快捷诊断、13 工具 76 动作 14 提示词与无截断 JSON-RPC / CLI 双层预览" />
  <img src="docs/screenshots/mcp-clients.png" width="49%" alt="MCP 33 家 AI 客户端接入矩阵：Bearer / X-Mcp-Token 鉴权切换、四步向导与实时配置生成" />
</p>
<p align="center">
  <img src="docs/screenshots/mcp-keys.png" width="49%" alt="MCP 分级密钥与配额治理：权限点矩阵、读数带、近 7 天 ECharts 调用趋势与生产导出令牌" />
  <img src="docs/screenshots/mcp-audit.png" width="49%" alt="MCP 统一安全审计：HMAC 防篡改主库、AI/UI/WS 通道归因与生产写硬拦截实证" />
</p>

### 核心基础设施控制面（亮暗双主题全覆盖）

<p align="center">
  <img src="docs/screenshots/hero-console.png" width="49%" alt="连接中心（亮色）：8 类基础设施连接发现、只读验活与零明文凭据保护" />
  <img src="docs/screenshots/resource-locator.png" width="49%" alt="资源中心：PG 16 V35 15.2ms 跨源目录聚合、结构漂移标识与分面检索" />
</p>
<p align="center">
  <img src="docs/screenshots/config-center.png" width="49%" alt="服务配置中心：多命名空间原文浏览、CodeMirror 6 高亮与跨环境 AST Diff" />
  <img src="docs/screenshots/connections-dark.png" width="49%" alt="连接中心（暗色主题）：共享语义令牌的高对比暗夜工作面" />
</p>

<details>
<summary><b>展开更多真机画面（3 张）：接入与规则（实时 YAML） / 五段接入链路归因 / 脱敏平台链接台账</b></summary>

<p align="center">
  <img src="docs/screenshots/sources-rules.png" width="49%" alt="接入与规则：P10-P40 来源优先级与右侧实时可复制 YAML 匹配契约" />
  <img src="docs/screenshots/pipeline-topology.png" width="49%" alt="接入链路：实例→命名空间→连接→连通→资源五段健康点与缺口归因" />
</p>
<p align="center">
  <img src="docs/screenshots/platform-links.png" width="60%" alt="平台链接：按安全/可观测/配置中心分组的脱敏台账与连接/资源/MCP 互跳" />
</p>

</details>

> 以上全部 11 张 `1440×860` 画面均由当前源码构建后的控制台在真实无头 Chromium 中拍摄（合成数据），与 [在线演示站](https://dengmeiluan.github.io/spring-starter-integration-platform/demo/) 完全同源——不是概念图，也不做静态拼图。

---

## ✨ 核心能力全景与架构对比

| 维度 | 具体落地 | 为什么少见 |
|---|---|---|
| **AI 原生 MCP 网关** | Streamable HTTP + 三端单文件 stdio EXE + 33+ 客户端 CLI；13 读写分离工具 / 76 动作 / 14 提示词 / 6 资源模板；`infra_diagnose` 6 动作并发排障 | **严格 Draft 2020-12 零 `oneOf`/零 `null`**，`X-MCP-Compact-Text: true` 省 **51.9%** 流量；四档凭据口径配错回落 `meta`；**生产写删禁令不可关闭** |
| **连接中心** | Nacos / PolarDB / PostgreSQL / MySQL / Redis / Kafka / RocketMQ / RabbitMQ / ES / Milvus 解析、只读连通探活与安全复制 | 凭据**永不在常规 API、复制文本或导出中暴露明文**——不是 CSS 遮罩，而是服务端全链路零明文防线 |
| **资源中心 · V35** | 9 类资源目录化定位、结构快照漂移检测与三阶跨源统一检索（`EXACT` / `PREFIX` / PolarDB `pg_search` BM25 + `pg_trgm`） | `V35` 物化 `source_count` 与覆盖索引实现 61,339 逻辑文档 **15.2ms Index-Only Scan**（~36× 提速），87 万行任意子串 <200ms；来源优先级去重合并 |
| **服务配置中心** | 多命名空间 Nacos 配置原文浏览、CodeMirror 6 + Merge View 跨环境 AST Diff、配置反查关联资源 | 未登记命名空间与不存在返回**同一个错误码**（`NAMESPACE_NOT_VISIBLE`），杜绝存在性侧信道泄漏 |
| **声明式 SPI 接入** | `InfrastructureSecurityContext` / `AuditLogger` / `Cache` / `ConnectionProvider` / `ResourceScanner` + 声明式匹配规则 | 新增来源只写 1 个 Provider + 1 个 Scanner；缺核心 SPI 或规则写错在**启动期 fail-fast** 并给出可用枚举 |
| **精密控制面 v4** | React 19 + Ant Design 6 + Tailwind v4 + TanStack Query v5 + TanStack Virtual + CodeMirror 6 + ECharts 6 + `cmdk`（`Ctrl K`） | 亮暗双主题语义令牌、单源数据表/抽屉/搜索、SSE `Last-Event-ID` 断点续传、**0 截断双层 MCP 命令预览**与 HMAC 防篡改审计面板 |
| **可验证开源供应链** | 后端 5,570+ / console 2,630+ 个测试；Playwright WCAG 2.1 AA 42/42；可达性 240/240；GitHub Packages + Sources/Javadoc + CycloneDX 1.6 SBOM + `SHA256SUMS` | 每项指标、权限数、文档锚点、零后端演示与生产写禁令均由自动化守卫反向自证必咬 |

### 和常见零散方案的实质区别

| 你关心的 | 零散脚本 / 独立运维台 / 自建 MCP 桥 | spring-starter-integration-platform `3.0.0.RELEASE` |
|---|---|---|
| **交付与身份** | 另搭一套独立管理台，账号、菜单、审计与业务宿主割裂 | 单 Maven 依赖瘦库嵌入（`BOOT-INF=0`），无缝复用宿主登录态与权限 SPI |
| **检索与统计** | 实时轮询 Nacos / 中间件或 `2N` 相关子查询，动辄秒级超时 | PG 16 `V35` 覆盖索引 **15.2ms** + 单趟 `GROUP BY` 对账 + 30 分钟 SWR 缓存 |
| **AI Agent 排障** | 5–8 轮胶水调参；schema 含 `oneOf`/`null` 遭严格客户端拒收；270KB 爆上下文 | `infra_diagnose` 1 跳 6 路并发诊断 + 严格 Draft 2020-12 零 null + `census` 省 95% + `Compact-Text` 省 51.9% |
| **生产安全边界** | 靠前端隐藏按钮或正则猜测，未知环境误放行写动作；配错静默放权 | `McpProductionGuard` fail-closed 白名单（仅 `dev/qa/uat/test/testing/sit` 为测试，**其余一律按生产硬禁写删**）+ 凭据口径错配回落 `meta` |
| **试用与分发** | 只放设计稿，无离线演示、无单文件桥、无 AI 接入闭环 | [旗舰官网 + 零后端 7 页真机演示](https://dengmeiluan.github.io/spring-starter-integration-platform/) + 三端单文件 EXE + 33+ 客户端 CLI + [AGENT_SETUP.md](AGENT_SETUP.md) |

---

## 🏗️ 运行时架构与项目结构

![spring-starter-integration-platform 运行时架构：宿主应用、Demo Host 与 33+ AI Agent 经声明式 SPI 与原生 MCP 进入瘦库控制面，底层由原生 PG 16 V35 驱动多云八类基础设施只读观测](docs/assets/architecture.svg)

### 项目结构

```text
spring-starter-integration-platform/
├─ infrastructure-spring-boot-starter/   核心瘦库 Starter（BOOT-INF=0，Spring Boot 3.4 / Java 21）
│  ├─ src/main/java/.../infra/           后端内核：连接 / PG V35 资源 / 配置 Diff / 原生 MCP / SPI / HMAC 审计
│  ├─ src/main/resources/db/migration/   Flyway V1–V35 增量迁移（独立 infra_* 前缀表）
│  ├─ console/                           React 19 + AntD 6 + Tailwind v4 控制台与 2,630+ 契约守卫
│  └─ mcp/                               三端单文件 stdio 可执行桥构建脚本 + 33+ 客户端安装 CLI
├─ infrastructure-demo-host/             零外部依赖本地体验宿主（内嵌 H2，60 秒起控制台 + /mcp）
├─ site/                                 GitHub Pages 旗舰展示官网源码（与 /demo/ 同源构建发布）
├─ docs/                                 常青架构 / SPI / MCP / 快速开始 / 质量清单 / 蓝图 SVG / 真实截图
├─ _template/                            新建并列 Starter 的标准模板（不参与构建）
└─ AGENT_SETUP.md                        AI Agent 一键搭建、落盘客户端与真实协议验收契约
```

### 兼容矩阵

| 维度 | 支持范围 |
|---|---|
| **JDK** | **Java 21 LTS**（使用有界虚拟线程并发汇聚；Maven 编译与 CI 全量验证） |
| **Spring Boot / Jakarta** | **Spring Boot 3.4.13** · Jakarta EE 10 · Flyway 10 · `AutoConfiguration.imports` |
| **数据与检索底座** | 生产推荐 **PostgreSQL 16 / PolarDB PG 16**（`pg_search` BM25 + `pg_trgm`）；本地评估可用内嵌 **H2**（`infrastructure-demo-host`） |
| **纳管基础设施** | Nacos · PolarDB / PostgreSQL · MySQL · Redis · Kafka · RocketMQ · RabbitMQ · Elasticsearch · Milvus |
| **MCP 协议与客户端** | **Streamable HTTP + 无状态 `server/discover` + Node SEA 三端单文件 stdio 桥**（协商兼容 `2025-06-18` / `2025-03-26` / `2024-11-05`）；内置 33+ 主流 AI 客户端配置生成器 |
| **操作系统与浏览器** | Linux / macOS (Apple Silicon) / Windows x64；现代 Chromium / Firefox / Safari（支持同源 iframe 嵌入与亮暗主题） |

---

## 🎯 深度引擎：PG 16 V35 × Java 21 虚拟线程

全面采用高星成熟开源底座替代脆弱手搓实现：**Caffeine 3**（30m SWR 缓存）、**Resilience4j 2**（熔断限流）、**Bucket4j 8**（PG 原子限流桶）、**ShedLock 6**（分布式锁）、**Victools + NetworkNT JSON Schema Draft 2020-12**、**`java-diff-utils`**、**RE2J**、**Guava**、**IPAddress**、**Commons CSV**。

| 实测指标（生产 PolarDB PG 16.15 · 61,339 逻辑资源 / 207 万物理成员） | 实测结果 | 架构支撑 |
|---|---|---|
| **目录汇总聚合 (`selectCatalogStats`)** | **15.17 ms**（~36× 提速） | `V35` 物化 `source_count` + 覆盖索引 `idx_infra_resource_search_doc_stats_v35`（`Index Only Scan`，带 `lock_timeout=10s`） |
| **跨表计数对账 (`selectCountReconciliation`)** | **423.66 ms**（单趟扫描） | 由 `2N` 相关子查询重写为单趟 `GROUP BY` |
| **跨环境诊断 (`infra_diagnose.env-diff`)** | **297 ms** | Java 21 有界虚拟线程 6 路并发汇聚 |
| **模糊服务消歧 (`infra_diagnose.service`)** | **40 ms** | 返回 `AMBIGUOUS` + Top-10 候选 + 可直接执行的 `nextCall` |
| **MCP 省 Token 传输 (`X-MCP-Compact-Text: true`)** | **-51.9%** 传输体积 | `24,707 B → 11,886 B`，100% 完整保留 `structuredContent` |
| **MCP 契约合规性（只读工具 / 12 实机样本）** | **0 errors / 0 nulls** | 严格 JSON Schema Draft 2020-12（零 `oneOf`、零 `null` 字段） |

---

## 🚀 三种交付形态与场景选型

![spring-starter-integration-platform 三种交付形态：嵌入式瘦库 Starter、零依赖 H2 Demo Host、三端单文件 MCP 桥与静态演示](docs/assets/delivery-modes.svg)

| 你的使用场景 | 推荐形态 | 所需前置 |
|---|---|---|
| **已有 Spring Boot 3.4 内部门户，需要无缝内嵌控制台 + MCP** | 嵌入式瘦库 `infrastructure-spring-boot-starter`（`BOOT-INF=0`） | 实现 1 个 `InfrastructureSecurityContext` + PG 16 |
| **60 秒零依赖体验全功能后端、七页控制台与 `/mcp`** | 仓内 `infrastructure-demo-host`（内嵌 H2） | 仅需 JDK 21 + Maven |
| **让没有安装 Node 的桌面/CLI AI Agent 接入 `/mcp`** | Release 三端单文件 stdio 桥 `infra-mcp-{win,linux,darwin}` | 仅环境变量 `INFRA_MCP_URL` + `INFRA_MCP_TOKEN` |
| **只需要后端 API + MCP 网关，不需要前端界面** | 引入 Starter 但不暴露静态页，直调 REST / `POST /mcp` | 同嵌入式瘦库 |
| **先看界面与交互，再决定是否接入** | [GitHub Pages 官网 + `/demo/` 七页静态演示](https://dengmeiluan.github.io/spring-starter-integration-platform/) | 打开浏览器即可，零后端 |

---

## 🔌 宿主优先 SPI 边界

![宿主优先 SPI 边界：宿主掌控身份、审计、缓存与自定义来源，控制面承载 13 枚权限门禁、零明文防线、PG 16 投影与生产写禁令](docs/assets/host-integration.svg)

| SPI / 扩展点 | 职责 | 装配与防错语义 |
|---|---|---|
| **`InfrastructureSecurityContext`** | `currentUser()` 与 WebSocket `authenticateToken()` | **必填**：缺失且未显式关闭 `infrastructure.enabled=false` 时启动期 **fail-fast** |
| **`InfrastructureAuditLogger`** | 落盘凭据查看/复制、WS 动作与 MCP 调用审计 | `@ConditionalOnMissingBean`；未提供时走 no-op 并输出启动 WARN |
| **`InfrastructureCache`** | 导出确认 token、异步 MCP 任务跨实例续传与短生命周期状态 | 默认 Caffeine 进程内实现；多实例部署可无缝切换为 Redis 实现 |
| **`ConnectionProvider` / `ResourceScanner`** | 扩展自定义配置中心、云管平台或私有中间件扫描 | 约定优先，新增来源无需改核心代码 |
| **`infrastructure.sources[]` 匹配规则** | 声明式命中字段、关键字模式与优先级去重合并 | 规则字段写错在**启动期 fail-fast** 并列出全部可用枚举，详见 [docs/SPI-CONTRACT.md](docs/SPI-CONTRACT.md) |

---

## 🧭 精密控制面 v4、交互宪法与快捷键

产品的材料是**坐标与出处**：一个 Nacos Data ID / 实例地址 / 库表名，来自哪个来源、哪一刻的快照、是否已验证。控制台采用 **React 19 + Ant Design 6 + Tailwind v4 + TanStack Query v5 + CodeMirror 6 + ECharts 6**，亮暗双主题共用语义令牌。

| 页面路由 | 首屏读数（合成演示） | 核心交互 |
|---|---|---|
| **MCP 接入** `#/mcp` | 13 工具 / 76 动作 / 14 提示词 / 33 家客户端 | 五大水平工作台（概览 / 工具目录 / 客户端接入 / 密钥与配额趋势 / HMAC 统一安全审计），0 截断 JSON-RPC / CLI 双层预览 |
| **连接中心** `#/connections` | 22 连接 / 9 可直接复用 / 8 生产连接 | 环境·产品·状态六维筛选；凭据默认脱敏，按需「显示/复制」全程留审计 |
| **资源中心** `#/resource-locator` | 15 资源 / 258 物理成员 / 9/9 来源已扫 | 三阶跨源统一检索；结构漂移高亮并支持与实况比对 |
| **服务配置中心** `#/config-center` | 3 命名空间 / 7 配置文件 / 3 分组 | 左栏切命名空间与分组；CodeMirror 6 原文浏览 + 跨环境 AST Diff |
| **平台链接** `#/platform-links` | 9 链接 / 4 分组 / 5 含密码凭据 | 加密存储、默认脱敏；一键直达内网平台并支持连接/资源/MCP 互跳 |
| **接入与规则** `#/sources` | 4 来源 / 9 命中规则 / 8 匹配字段 / P10–P40 | 右侧实时生成**可复制的 yml 匹配约定** |
| **接入链路** `#/pipeline` | 22 实例五段健康归因 | 串联实例→命名空间→连接→连通→资源五段健康点与缺口筛选 |

### 交互宪法与快捷键

1. **单源组件体系**：数据表、抽屉、搜索栏、语义标签、读数带与命令面板全站单一实现，拒绝页面各自维护一套交互。
2. **双主题 AA 对比度硬门禁**：亮暗色板正文、辅助文字与语义标签对比度全部经自动化守卫校验 `≥ 4.5:1`（Playwright **WCAG 2.1 AA 42/42**）。
3. **跨视口可达性硬门禁**：可达性守卫覆盖 **240/240**（12 条路由 × 4 档视口 × 5 项断言：无页面级外滚、无内部横滚、无横向裁切、首行可达）。
4. **诚实归因，永不把失败伪装成空态**：加载错误、权限不足、部分来源失败均带明确错误码与重试入口。

| 快捷键 | 作用 |
|---|---|
| `Ctrl / ⌘ + K` | 打开全局命令面板（跨连接 / 资源 / 配置 / 路由快速跳转） |
| `/` | 在连接中心、资源中心或平台链接一键聚焦主搜索框 |
| `Esc` | 关闭当前抽屉、弹窗或命令面板，并立即清空查找框防抖残留 |
| `← / → / Home / End` | 在控制面标签页与工作台模式间无障碍键盘切换 |

视觉取证覆盖七页、三档视口和亮暗主题，共 **42 张实拍**（完整设计令牌与六条纪律见 [docs/DESIGN-SYSTEM.md](docs/DESIGN-SYSTEM.md)）：

```bash
cd infrastructure-spring-boot-starter/console
npm run build && npm run preview      # http://127.0.0.1:8899/index.html#/connections
APP_URL=http://127.0.0.1:8899/index.html npm run design-review
npm run design-review:sheet           # 拼成一张可整屏浏览的大图 + 每张的几何断言
```

---

## 🛳️ 适合谁与边界声明

### 适合谁

| 你的团队场景 | spring-starter-integration-platform 给你的 |
|---|---|
| **想把生产基础设施安全开放给 AI Agent 的研发 / SRE** | `infra_diagnose` 一跳并发排障 + 严格 Draft 2020-12 零 null + 省 51.9% Token + 生产写删硬禁 + 三端单文件 MCP 桥 |
| **Java 21 / Spring Boot 3.4 平台与基础架构团队** | 不再另起一套运维系统；控制面作为瘦库随宿主发布，共享登录、菜单、路由与审计 |
| **多环境 Nacos / 多云库表 / MQ / ES 资产混乱的团队** | 统一连接发现、15.2ms 资源目录、跨环境配置 AST Diff 与结构漂移定位 |

### 它不是什么

| 是 | 不是 |
|---|---|
| 可嵌入 Spring Boot 宿主的连接 / 配置 / 资源控制面与 AI 原生 MCP 网关 | 替代 Nacos / 阿里云后台的通用生产写入或变更发布系统 |
| 生产写删硬禁（fail-closed 白名单）的 AI 排障数据面 | 允许 AI Agent 直接改生产配置、删库表或导明文密码的危险代理 |
| 零胖包瘦库（`BOOT-INF=0`）、公开 Maven Central 父 POM 的社区项目 | 捆绑特定公司业务代码、私有仓库或硬编码内网域名的内部工程 |

---

## ⚡ 5 分钟接入

### 方式 A：嵌入现有 Spring Boot 3.4 宿主

```xml
<dependency>
    <groupId>io.github.dengmeiluan.infra</groupId>
    <artifactId>infrastructure-spring-boot-starter</artifactId>
    <version>3.0.0.RELEASE</version>
</dependency>
```

```java
@Component
public class HostSecurityContext implements InfrastructureSecurityContext {
    @Override public InfraUser currentUser() { /* 从宿主安全上下文取，未登录返回 null */ }
    @Override public InfraUser authenticateToken(String token) { /* 每条 WS 消息都调，必须廉价 */ }
}
```

```yaml
infrastructure:
  enabled: true
  mcp:
    enabled: true
    path: /mcp                               # 多 MCP Starter 共存时可独立配置，如 /infra-mcp
  sources:
    - sourceKey: nacos-qa
      providerType: NACOS
      environment: qa
```

放行 `/infrastructure-console/**`、`/ws/infrastructure` 与 `/mcp`，并把 **13 个** `infra:*` 权限串纳入角色授权（只看连接中心的最小集是 4 个；13 个是完整集——少授不会报错，只会让对应页面变成「无权限」死页）。

### 方式 B：60 秒本地零依赖体验（内嵌 H2 Demo Host）

无需安装外部 PostgreSQL 或 Nacos，仓内 [`infrastructure-demo-host`](infrastructure-demo-host/README.md) 开箱即起完整后端、七页控制台与 `/mcp` 端点：

```bash
cd infrastructure-spring-boot-starter
mvn clean install -DskipTests
cd ../infrastructure-demo-host
mvn spring-boot:run                   # 访问 http://127.0.0.1:18080/infrastructure-console/index.html#/mcp
```

### 方式 C：让 AI Agent 自动完成搭建与验证

把 **[AGENT_SETUP.md](AGENT_SETUP.md)** 中的契约段粘贴给你的 AI 助手，按 Step 0–6 自动完成搭建、安全配置写入、真实 `tools/list`、`prompts/list` 与 `infra_diagnose` 验收并输出回滚清单。

> 完整接入步骤（含三个前置条件与六个高频故障处置）见 **[docs/QUICKSTART.md](docs/QUICKSTART.md)**，自定义来源与匹配规则见 **[docs/SPI-CONTRACT.md](docs/SPI-CONTRACT.md)**。

---

## 📦 Starter 索引与供应链资产

| 目录 | 坐标 | 状态 |
|---|---|---|
| [infrastructure-spring-boot-starter](infrastructure-spring-boot-starter/) | `io.github.dengmeiluan.infra:infrastructure-spring-boot-starter:3.0.0.RELEASE` | 在用 |
| [infrastructure-demo-host](infrastructure-demo-host/) | 本地零外部依赖（内嵌 H2）演示宿主 | 在用 |

**结构约定：并列目录、互不引用。** 仓根没有 Maven pom，每个 starter 一个顶层目录、各自的 pom 直接继承 `org.springframework.boot:spring-boot-starter-parent`（**从 Maven Central 解析**）。发布目标由 `deploy.repository.id`、`deploy.repository.name` 与 `deploy.repository.url` 配置，默认 GitHub Packages，并可用 `-Ddeploy.repository.*` 覆盖到任意 Maven 仓库。

每次滚动发版在 [GitHub Releases](https://github.com/dengmeiluan/spring-starter-integration-platform/releases) 同步附带完整供应链资产：
- `infrastructure-spring-boot-starter-3.0.0.RELEASE.jar`（瘦库 `BOOT-INF=0`，含内嵌控制台）
- `infrastructure-spring-boot-starter-3.0.0.RELEASE-sources.jar` & `-javadoc.jar`
- `infrastructure-spring-boot-starter-sbom.json`（CycloneDX 1.6 物料清单）
- `infra-mcp-windows-x64.exe` · `infra-mcp-linux-x64` · `infra-mcp-darwin-arm64`（三端零依赖单文件 MCP 桥）
- `SHA256SUMS`（全部发行资产 SHA-256 校验和）

<details>
<summary><b>版本沿革</b>（点开看每一版解决了什么真实故障）</summary>

| 版本 | 关键变更 |
|---|---|
| 1.0.5–1.0.15 | 资源定位详情（DDL / Topic / ES Mapping）、全栈错误码分层、操作台大厂化排版与表→连接直达 |
| 1.0.17 | 存储底座强制 PG（MySQL→PG 迁移，87 万行任意子串 <200ms） |
| **2.0.0** | **检索底座强制 PolarDB `pg_search` BM25**——破坏性变更：启动探针 fail-fast、服务端分页新契约；升级前置：`CREATE EXTENSION pg_search` |
| 2.0.2–2.0.5 | 源注册表权限下推（根治冷启动 8.6s）、独立 PG 事务管理器、MyBatis `BoundSql` 渲染级契约测试与快照发布事务修正 |
| 2.0.99–2.0.100 | 坐标/包名开源化 + 公共父 POM + 服务配置中心 + MCP 生产写禁令 + 宿主去冲突命名空间化 |
| **3.0.0.RELEASE** | **当前初版（滚动更新）**：Java 21 + Spring Boot 3.4.13 + Jakarta EE 10 + Flyway 10；高星开源组件底座；PG 16 `V28–V35` 统一收编（15.2ms 覆盖索引）；AI 原生 MCP 控制面（13 工具 / 76 动作 / 14 提示词 / 6 资源模板、`infra_diagnose` 一跳 6 动作并发排障、`X-MCP-Compact-Text` 省 51.9%、四档凭据口径回落 `meta`、Batch 逐条配额、2s 异步真取消）；React 19 / Ant Design 6 精密控制面 v4；旗舰开源官网 + 11 张真实截图（含 4 张 MCP 专题）+ 5 张架构蓝图 + `AGENT_SETUP.md` + 完整供应链发版 |

</details>

---

## ❓ FAQ

### 启动就报 `缺少 SPI 实现 Bean：InfrastructureSecurityContext`

这是**有意的 fail-fast**，不是 bug。报文即修法，两条路：实现该 SPI（见 [QUICKSTART](docs/QUICKSTART.md)），或显式置 `infrastructure.enabled=false`（整个 starter 不装配：无端点、无迁移、无守卫），避免端点上线而鉴权悬空。

### 端点全是 404，日志却没有任何报错

两个常见原因：
1. `infrastructure.enabled` 被**显式**置了 `false`——未配置时端点照常装配；
2. 宿主 Security 没放行 `/infrastructure-console/**`、`/ws/infrastructure` 或 `/mcp`。

### 端点返回 200，但界面说「功能未启用」

白名单 fail-closed：`regions` / `instances` 为空时业务侧拒绝服务。按配置表把白名单填上即可——这是设计，不是故障。

### 启动失败，提示 `pg_search` 扩展缺失

检索底座强制 PolarDB `pg_search` BM25（解决 87 万行任意子串 LIKE 超时问题）。请 DBA 执行 `CREATE EXTENSION pg_search;`；若部署账号无创建扩展权限，同步执行 `CREATE EXTENSION pg_trgm;` 后重跑 Flyway 迁移。

### 导出确认 token 或异步 MCP 任务跨实例找不到

多实例部署时使用了默认的进程内 `InfrastructureCache`。提供一个基于共享存储（如 Redis）的 `InfrastructureCache` 实现 Bean 即可。

### console 页面 404，但 jar 里明明有产物

宿主 Security 拦了静态路径，或 context-path 拼错。正确地址为 `{ctx}/infrastructure-console/index.html#/...`。

### 审计表没有记录

宿主未实现 `InfrastructureAuditLogger`，走了默认 no-op（启动期有 WARN 提示）。生产宿主**应当**实现以确保凭据访问留痕。

### 能不能关掉「生产写禁令」？

不能。它是硬不变量，不是配置项——没有任何开关能让 MCP 在生产环境执行写或删动作。环境判定用 fail-closed 白名单（仅 `dev` / `qa` / `uat` / `test` / `testing` / `sit` 算测试，**其余一律按生产**）。

### 宿主同时引入了另一个 MCP Starter 冲突怎么办？

为本 starter 设置独立的 `infrastructure.mcp.path`（如 `/infra-mcp`），并在宿主 Security 放行该路径即可。所有 MCP 相关 Bean 均带 `infrastructure` 前缀，不会污染宿主容器。

### 我不想用内置控制台，只想要后端能力与 MCP

完全可以。控制台只是打进 jar 的静态资源，不引用不影响任何后端能力。按 [SPI-CONTRACT](docs/SPI-CONTRACT.md) 与 [MCP.md](docs/MCP.md) 直接调用 API 或 MCP 即可。

---

## 🛠 构建、预演与质量验证

```bash
cd infrastructure-spring-boot-starter
mvn clean test                         # 后端全量（5,570+ 个测试，surefire 并行）
mvn clean package                      # 完整构建（含内嵌控制台产物）
cd console && npm test                 # 控制台契约（2,630+ 个测试，Node ≥ 22.6）
cd ../mcp && npm test                  # MCP 契约与客户端测试（54/54）
```

**推送前先跑一遍本地 CI 预演**（把 `.github/workflows/ci.yml` 的 **8 个 job** 在本机逐条跑一遍——CI 在 Ubuntu 上，本机常是 Windows，「本机能过」不等于「CI 能过」）：

```bash
cd infrastructure-spring-boot-starter/console
npm run preflight:ci          # 全部 8 个 job，含 backend（慢）
npm run preflight:ci:fast     # 跳过 backend，运行其余 7 个 job
npm run build:demo && npm run verify:landing   # 本地组装官网 + /demo/ 并五档视口核验
```

> **透明边界**：守卫越多的仓越容易被误读为「全都验过」。我们在 **[docs/VERIFICATION-GAPS.md](docs/VERIFICATION-GAPS.md)** 中明确列出尚未由 CI 覆盖的四类真实缺口及间接证据；改动前必读 **[docs/QUALITY-CHECKLIST.md](docs/QUALITY-CHECKLIST.md)**。仓根刻意不放聚合 pom，请进入具体模块目录执行 `mvn`。

---

## 🗺️ 路线图

- [x] **阶段 1 · 多源连接与资源定位**：8 类基础设施只读探活、跨源优先级去重与 PG 16 BM25 统一检索。
- [x] **阶段 2 · 服务配置中心与安全防线**：多命名空间只读浏览、跨环境 AST Diff、凭据零明文与 `McpProductionGuard` 硬禁令。
- [x] **阶段 3 · 现代底座与 AI 原生 MCP 网关（`3.0.0.RELEASE`）**：Java 21 + Spring Boot 3.4.13、PG 16 `V28–V35`（15.2ms 覆盖索引）、13 工具 / 76 动作 / 14 套 SRE 提示词 / 6 资源模板、`infra_diagnose` 一跳 6 动作并发排障与 `-51.9%` 省流。
- [x] **阶段 4 · 顶级开源交付闭环**：旗舰展示官网 + 零后端 7 页真机演示 + 11 张真实截图（含 4 张 MCP 专题）+ 5 张架构蓝图 + `AGENT_SETUP.md` + GitHub Packages / SBOM / 三端单文件 MCP EXE。
- [ ] **阶段 5 · 社区生态**：更多云厂商 Provider 插件示例（AWS / GCP / 华为云）、Kubernetes Service/ConfigMap 发现适配器与 Helm / Compose 演示模板。

---

## 📚 目录与文档导航

**完整文档索引见 [docs/README.md](docs/README.md)**（按角色分流：接入方 / MCP 使用方 / 贡献者）。

- [AGENT_SETUP.md](AGENT_SETUP.md) — AI Agent 一键搭建、落盘 33+ 客户端与协议验收契约
- [docs/MCP.md](docs/MCP.md) — AI 原生 MCP 协议、13 工具 / 76 动作 / 14 提示词、省 Token 与 33+ 客户端接入
- [docs/QUICKSTART.md](docs/QUICKSTART.md) — 接入方 5 分钟从零到可用
- [docs/SPI-CONTRACT.md](docs/SPI-CONTRACT.md) — 自定义来源与声明式匹配规则契约
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) / [docs/DESIGN-SYSTEM.md](docs/DESIGN-SYSTEM.md) / [docs/releasing.md](docs/releasing.md) / [docs/VERIFICATION-GAPS.md](docs/VERIFICATION-GAPS.md) — 常青架构、设计系统、发版规范与验证缺口清单

---

## 🤝 贡献

> **如果它让你的 AI Agent 排障从 6 轮盲查缩成 1 跳、帮你少维护一套独立运维台，或第一次把生产基础设施安全接入 Claude Code / Cursor / Codex——欢迎点亮一颗 Star ⭐**，也欢迎把[在线演示](https://dengmeiluan.github.io/spring-starter-integration-platform/)分享给正在搭建 AI 时代内部基础设施平台的同事。

欢迎提交 Issue / PR、补充新来源 Provider 或改进文档。动手前请读 [CONTRIBUTING.md](CONTRIBUTING.md)——那里不是「格式要求」，而是**这个仓踩过的坑与对应约定**。贡献者见 [CONTRIBUTORS.md](CONTRIBUTORS.md)，安全披露见 [SECURITY.md](SECURITY.md)，治理与支持见 [GOVERNANCE.md](GOVERNANCE.md) 与 [SUPPORT.md](SUPPORT.md)。

特别值得先读的三条：
1. **仓根没有 Maven pom 是有意的**，请 `cd <starter>` 再跑，不要建聚合 pom；
2. **库 jar 必须关掉 repackage**（`BOOT-INF=0`），否则宿主引入后一个类都找不到；
3. **[CONTRIBUTING §8「前端结构债：三类问题、九条纪律」](CONTRIBUTING.md#8-前端结构债三类问题九条纪律)** —— 本仓最贵的一类 bug 怎么产生的，以及为什么「绿的守卫不算证据」。

---

## 📄 License

[Apache-2.0](LICENSE)

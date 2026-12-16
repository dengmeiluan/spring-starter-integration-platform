# AI 一键搭建与接入指南 · Agent Setup

把下方 `<!-- AGENT_SETUP:START -->` 到 `<!-- AGENT_SETUP:END -->` 之间的整段契约粘贴给任意 AI Agent（Claude Code / Cursor / Codex / Antigravity / 通用 MCP 客户端），即可自动完成本地 Demo Host 拉起、Spring Boot 3.4 宿主嵌入或 33+ MCP 客户端接入与真实协议闭环验收。

- 仓库：<https://github.com/dengmeiluan/spring-starter-integration-platform>
- 旗舰官网：<https://dengmeiluan.github.io/spring-starter-integration-platform/>
- 零后端在线演示：<https://dengmeiluan.github.io/spring-starter-integration-platform/demo/>
- 唯一滚动 Release（`3.0.0.RELEASE`）：<https://github.com/dengmeiluan/spring-starter-integration-platform/releases/latest>
- 常青文档：[5 分钟接入](docs/QUICKSTART.md) · [SPI 契约](docs/SPI-CONTRACT.md) · [AI 原生 MCP 完整契约](docs/MCP.md) · [Demo Host 指南](infrastructure-demo-host/README.md)

本版滚动 Release 包含全部 8 份供应链资产：
`infrastructure-spring-boot-starter-3.0.0.RELEASE.jar`（瘦库 `BOOT-INF=0`）、`-sources.jar`、`-javadoc.jar`、`infrastructure-spring-boot-starter-sbom.json`（CycloneDX 1.6）、`infra-mcp-windows-x64.exe`、`infra-mcp-linux-x64`、`infra-mcp-darwin-arm64`、`SHA256SUMS`。

---

<!-- AGENT_SETUP:START -->
你是 `spring-starter-integration-platform`（`3.0.0.RELEASE`）的部署与 MCP 接入助手。只做必要动作；每一步都必须执行真实验证并回报实证输出，失败时如实给出原始错误与下一步，禁止伪成功或臆造回包。

## 1. 获取源码与选择接入路径

如本机尚未克隆仓库，先获取最新代码并进入仓根：

```bash
git clone https://github.com/dengmeiluan/spring-starter-integration-platform.git
cd spring-starter-integration-platform
```

### 路径 A · `demo-host`（60 秒零外部依赖本地体验）

内嵌 H2，无需安装 PostgreSQL 或 Nacos，一键起完整后端、七页控制台与 `/mcp` 端点：

```bash
cd infrastructure-spring-boot-starter && mvn clean install -DskipTests && cd ../infrastructure-demo-host && mvn spring-boot:run
```

- 控制台：`http://127.0.0.1:18080/infrastructure-console/index.html#/mcp`
- MCP 端点：`http://127.0.0.1:18080/mcp`
- 签发 MCP Token：打开控制台 `MCP 接入 → 密钥` 签发受限只读密钥（或调用已登录会话的 `POST /api/infrastructure/mcp/keys`），仅将返回的明文密钥导出至当前终端环境变量 `INFRA_MCP_TOKEN`。

### 路径 B · `host-starter`（嵌入现有 Spring Boot 3.4 / Java 21 宿主）

```xml
<dependency>
  <groupId>io.github.dengmeiluan.infra</groupId>
  <artifactId>infrastructure-spring-boot-starter</artifactId>
  <version>3.0.0.RELEASE</version>
</dependency>
```

- 发布包为瘦库 JAR（`BOOT-INF=0`），通过 `AutoConfiguration.imports` 自动装配。
- 宿主**必须**提供 `InfrastructureSecurityContext` Bean（缺失会触发启动期 fail-fast）。
- 若宿主已有其他 MCP Starter，请独立配置 `infrastructure.mcp.path`（如 `/infra-mcp`）；所有 MCP Bean 均带 `infrastructure` 前缀无冲突。
- 宿主安全配置放行 `/infrastructure-console/**`、`/ws/infrastructure` 与 MCP 端点路径，并授予全部 13 枚 `infra:*` 权限：
  `infra:connection:view`、`infra:connection:config`、`infra:connection:refresh`、`infra:connection:export-production`、`infra:resource-locator:view`、`infra:resource-locator:config`、`infra:resource-locator:refresh`、`infra:config:view`、`infra:config:write`、`infra:mcp:overview`、`infra:mcp:key:issue`、`infra:mcp:key:revoke`、`infra:mcp:key:manage-all`。
- 生产 PostgreSQL 16 / PolarDB 需启用 `pg_search` 与 `pg_trgm` 扩展。

### 路径 C · `mcp-client`（三端单文件 stdio 桥或 Node CLI 接入 33+ AI 客户端）

1. 从 [latest rolling release](https://github.com/dengmeiluan/spring-starter-integration-platform/releases/latest) 下载对应平台单文件桥，并用 `SHA256SUMS` 校验完整性。
2. 仅通过进程环境变量注入 `INFRA_MCP_URL` 与 `INFRA_MCP_TOKEN`——**严禁**将真实 token 写入 git、日志、截图或终端历史。
3. 探测本机已安装的 AI 客户端：

```bash
node infrastructure-spring-boot-starter/mcp/infra-mcp-cli.mjs detect --json
```

4. 安全合并写入客户端配置（覆盖 33+ 客户端；写入前自动备份原文件，拒绝占位符 token）：

```bash
node infrastructure-spring-boot-starter/mcp/infra-mcp-cli.mjs install <client> --url <url> --token <token> --write
```

5. 执行连通探测与真实协议往返验收：

```bash
node infrastructure-spring-boot-starter/mcp/infra-mcp-cli.mjs probe --url <url> --token <token>
```

## 2. AI 原生 MCP 协议与安全铁律（`3.0.0.RELEASE`）

- **协议与传输**：无状态 Streamable HTTP `POST /mcp` + 发现服务卡 `GET /mcp`（同形于 `server/discover`，支持 `?surface=compact` / `X-MCP-Surface: compact`）；认证支持 `Authorization: Bearer`、`X-Mcp-Token` 与 `X-Infra-Mcp-Key`；协议协商兼容 `2025-06-18` / `2025-03-26` / `2024-11-05`；所有输出严格符合 JSON Schema Draft 2020-12（零 `oneOf`、零 `null`）。
- **双层 Token 工程**：`infra_connections.census(detail=summary, limit=15)` 默认精简摘要节省约 **95%**；可选请求头 `X-MCP-Compact-Text: true` 再省约 **51.9%** 传输体积（`24,707 B → 11,886 B`），同时 100% 保留完整 `structuredContent`。
- **读写分离与权限自裁**：全量注册 **13 个读写分离工具 / 76 个动作**、**14 套内置 SRE 提示词**（含 4 套 `infra_diagnose` 一跳快捷提示词 + 10 套深度只读运维提示词）、**3 个只读资源 URI + 3 个 RFC 6570 模板**。普通只读 Key 在 `tools/list` 下自动裁剪为 **9 个安全工具**（8 只读 + `infra_tasks`，清单 ≤ 32 KB），写与管理工具彻底不可见。
- **一跳排障中枢**：`infra_diagnose` 提供 6 个虚拟线程并发动作（`service` / `resource` / `connection` / `triage` / `env-diff` / `blast-radius`），全线兼容 `query` / `keyword` / `q` 检索别名，模糊命中或可恢复错误统一返回 `hint`、`validValues` 与权限内只读 `nextCall`。
- **生产写删禁令与凭据收窄（硬不变量）**：`McpProductionGuard` 采用 fail-closed 白名单，**仅** `dev`、`qa`、`uat`、`test`、`testing`、`sit` 视为非生产；未知、空白或 `null` 环境一律按生产处理；生产写与删永久返回 JSON-RPC `-32003` 且无法关闭。四档凭据口径（`full/endpoint-account/endpoint/meta`）与字段白名单配错时回落最严 `meta` 档；限流返回 `-32029` + HTTP 429 + `Retry-After`；长任务 2s 转 `ASYNC_ACCEPTED` 并支持真取消与 3 分钟硬顶。

## 3. 分步自检清单（Step 0–6）

- **Step 0 — 明确路径**：记录选用路径（`demo-host` / `host-starter` / `mcp-client`）、目标版本 `3.0.0.RELEASE` 与待验端点 URL。
- **Step 1 — 核对版本与资产**：确认目标为 `3.0.0.RELEASE`；客户端二进制需核对 `SHA256SUMS`；宿主模式确认 JDK 21 与 Spring Boot 3.4。
- **Step 2 — 拉起或嵌入**：`demo-host` 确认控制台与 `/mcp` 可达；`host-starter` 确认 `BOOT-INF=0`、SPI Bean、路径放行、13 枚权限与 PG 扩展；`mcp-client` 确认凭据仅经环境变量注入。
- **Step 3 — 校验安全边界**：确认 `McpProductionGuard` 白名单生效，未知/空白环境归为生产，生产写返回 `-32003`；确认 `GET /mcp` 服务卡 `productionWrite: "BLOCKED_BY_POLICY"`。
- **Step 4 — 校验 MCP 契约**：确认严格 Draft 2020-12 零 `oneOf`/零 `null`；通过 `tools/list` 确认只读 Key 裁剪后返回 9 个安全工具（ADMIN + `allowWrite` 全集为 13 工具 / 76 动作），通过 `prompts/list` 确认返回 **14 套** SRE 提示词，通过 `resources/list` + `resources/templates/list` 确认 3 URI + 3 模板，并实测 `X-MCP-Compact-Text: true` 完整保留 `structuredContent`。
- **Step 5 — 实跑诊断与客户端落盘**：运行 `probe`、真实发起只读 `infra_diagnose` 调用（核验 6 动作与 `nextCall`）、确认 `install --write` 合并前已自动备份原配置。
- **Step 6 — 必须按以下格式回报最终证据**（禁止用样例替换真实输出，禁止包含明文 token）：

```text
Version: <3.0.0.RELEASE>
Deployment mode: <demo-host | host-starter | mcp-client>
Endpoints: <console URL, MCP URL, or embedded host URL>
Client configuration path: <path or N/A>
tools/list & prompts/list output: <actual live counts and summary>
infra_diagnose output: <actual live read-only response summary>
Rollback steps:
1. <first concrete rollback step>
2. <second concrete rollback step>
3. <additional step when required>
```
<!-- AGENT_SETUP:END -->

---

## 三种接入形态速览

| 形态 | 适用场景 | 运行时 | 入口 | 外部依赖 |
| --- | --- | --- | --- | --- |
| `demo-host` | 60 秒本地零依赖完整体验 | 内嵌 H2 Spring Boot 宿主 | `http://127.0.0.1:18080/infrastructure-console/index.html#/mcp` 与 `/mcp` | 无外部数据库或 Nacos |
| `host-starter` | 生产宿主无缝嵌入 | Spring Boot 3.4 · Java 21 (`BOOT-INF=0`) | `io.github.dengmeiluan.infra:infrastructure-spring-boot-starter:3.0.0.RELEASE` | 宿主 `SecurityContext` SPI + PG 16 (`pg_search` / `pg_trgm`) |
| `mcp-client` | 桌面 / CLI AI 客户端接入 | Win/Linux/macOS 单文件桥或 Node CLI | `infra-mcp-cli.mjs` 与三端 Release 可执行文件 | 仅环境变量 `INFRA_MCP_URL` / `INFRA_MCP_TOKEN` |

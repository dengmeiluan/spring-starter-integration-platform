# MCP 外部接入（infrastructure-console MCP）

> 让外部 AI 客户端（Claude Desktop / Cursor / VS Code 等）通过 **MCP（Model Context Protocol）**
> 读写基础设施控制台的三块能力：连接中心 / 资源中心 / 平台链接。
> 设计取舍与分期说明见仓根 `docs/ARCHITECTURE.md`（MCP 一节）

## 1. 架构（两层，照搬 ES 工作台）

```
MCP 客户端 ──stdio──> mcp/infra-mcp-stdio.mjs ──HTTP(JSON-RPC)──> 宿主 /mcp
                                                              └─ McpController → McpJsonRpcHandler
                                                                 → McpToolRegistry / McpAccessService / McpToolInvoker
                                                                 → 现有 core/platform 服务 + InfrastructureAuditLogger
```

- **服务端（Java）**：`io.github.dengmeiluan.infra.mcp.*` + `InfrastructureMcpAutoConfiguration`，
  streamable-HTTP 端点 `POST /mcp`（JSON-RPC 2.0），`GET /mcp` 返回发现信息。
- **客户端（Node，零依赖）**：`mcp/infra-mcp-stdio.mjs`（stdio→HTTP 桥）、`mcp/infra-mcp-cli.mjs`（安装/探测）。

## 2. 开启方式（宿主 yml）

MCP 默认**关闭**（fail-closed）。开启需显式开关 + 至少一把 API-key：

```yaml
infrastructure:
  mcp:
    enabled: true
    server-name: infrastructure-console
    server-version: 2.0.5
    path: /mcp                               # 端点路径，默认 /mcp；见下方「与其它 MCP 共存」
    keys:
      - name: cursor-readonly
        token: ${INFRA_MCP_TOKEN}          # 建议从环境/密管注入，勿明文入库
        permissions:
          - infra:resource-locator:view    # 只读平台链接所需
        allow-write: false                 # 默认 false；写操作在后续切片按此闸门放行
```

- `enabled=false`（默认）→ 端点完全不装配。
- `keys` 为空 → 任何请求都 401（不因「没配 key」而放行）。

### 与其它 MCP 提供方共存（`path` 为什么可配置）

宿主可能同时引入**多个各自提供 MCP 的 starter**。若两者都写死 `/mcp`，
Spring MVC 启动期直接失败：

```
IllegalStateException: Ambiguous mapping. Cannot map 'infraMcpController' method ...
to {GET [/mcp]}: There is already 'mcpController' bean method ... mapped.
```

这不是配置错误，是路径冲突，任一方都无法在框架层「协调」。所以本 starter：

- 端点路径由 `infrastructure.mcp.path` 决定（默认 `/mcp`，保持单 starter 场景零配置）；
- `GET` 发现文档里的 `endpoint` 会**如实回报实际路径**（不写死 `/mcp`）；
- 宿主要做的是两件事：给本 starter 分配一个独立路径，并在宿主 Security 里放行该路径
  （MCP 的鉴权由 starter 自己的 API-key 完成，宿主的 JWT 过滤器不能先拦掉外部客户端）。

实测（quotehub 同时引入 esquerystudio console starter，其 MCP 已占 `/mcp`）：
本 starter 配 `path: /infra-mcp` 后两者共存，`tools/list`、`tools/call` 均正常。

### 宿主 bean 名不会污染你的容器

本 starter 的 MCP 相关 bean 一律带 `infrastructure` 前缀
（`infrastructureMcpAccessService` / `infrastructureMcpToolRegistry` / …）。
早期版本用通用名（`mcpAccessService`），在同时引入另一个 MCP starter 的宿主上
直接启动失败：`A bean with that name has already been defined ... overriding is disabled`。

## 3. 端点与协议

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/mcp` | JSON-RPC 2.0：`initialize` / `ping` / `tools/list` / `tools/call` / `notifications/*` |
| GET | `/mcp` | 发现信息（`transport=streamable-http`、`protocolVersion`） |

- 认证：请求头 `Authorization: Bearer <token>`；`tools/list`、`tools/call` 必须携带有效 key。
  `initialize` / `ping` 允许匿名（先协商再带 key），但不泄露工具面以外的能力。
- 通知（`notifications/*`，无 `id`）返回 **202 空体**。
- 错误走 JSON-RPC `error`（HTTP 仍 200）：`-32001` 未授权、`-32003` 无权限、
  `-32601` 方法/工具不存在、`-32602` 动作不支持/参数非法、`-32700` 解析错误。
- 唯一例外是配额超限：`-32029`（`MCP_RATE_LIMITED` / `MCP_DAILY_QUOTA_EXCEEDED` /
  `MCP_MONTHLY_QUOTA_EXCEEDED`），HTTP 落 **429 + `Retry-After`**，`error.data` 带
  `quotaCode` 与 `retryAfter`。与 `-32003` 分开是刻意的：403 改参数无用，429 等一会儿就能过——
  合成一个码会让客户端把可重试的限流当成永久拒绝。

## 4. 工具面（当前切片：只读）

| 工具 | 动作 | 所需权限 | 返回 |
|---|---|---|---|
| `infra_connections` | `list`（只读）/ `refresh`（写） | list：`infra:connection:view`；refresh：`allow-write: true` + `infra:connection:view` + `infra:connection:refresh` + `confirm: true` | 连接目录分页结果；refresh 触发全量发现+快照轮转（重动作，生产仅授超级管理员） |
| `infra_resources` | `search`（只读）/ `refresh-single`（写） | search：`infra:resource-locator:view`；写：`allow-write: true` + `infra:resource-locator:config` + `confirm: true` + `resourceKey` | 资源目录 BM25 检索分页；refresh-single 触发单资源刷新（access scope 由 key 权限派生） |
| `infra_platform_links` | `list`（只读）/ `create` `update` `delete`（写） | list：`infra:resource-locator:view`；写：`allow-write: true` + `infra:resource-locator:config` + `confirm: true` | 平台链接列表；写操作回写记录；**秘钥明文不返回**（secret-reveal 仍不进工具面） |
| `infra_session` | `session` | —（认证即得） | 当前 key 的 name / permissions / allowWrite |
| `infra_config_center` | `list-namespaces` / `list-configs` / `get-config` / `diff`（全部只读） | `infra:config:view`（四个 action 各自校验；无写动作） | 服务配置中心：命名空间列表**带 `scope=REGISTERED\|ALL`**（让调用方知道看到的是全集还是子集）；Data ID 分页列表；单份原文（超阈值 `truncated=true`）；`diff` 跨环境对比（`rightDataId` 可空＝自动配对，**`paired=false` 表示没配上对，不可当成「两边一样」**）。与连接中心是两个入口：连接中心是解析后的连接，这里是配置文件本身 |
> 三中心只读已接入；写操作按同款门禁接入：连接刷新 `refresh`、平台链接 `create/update/delete`
> 均需 API-key `allow-write: true` + 对应权限 + 参数 `confirm: true` 显式确认 + 审计。
> **生产写被硬禁（见 §4.1）**，读不受影响。
> 资源写动作在后续切片接入，并同步扩展工具枚举与 parity 测试。
> **声明了却没实现的动作不允许存在**。

## 4.1 生产写禁令（硬不变量，不是配置）

一句话：**读全部放行（含生产只读观测），写永不出生产。**

三道门（`allow-write` + 权限串 + `confirm=true`）都是「配置对了就放行」，而配置会漂。
MCP 的调用方在进程之外、不在任何一次评审里——生产写漂出去的代价不可逆，读不会。
所以这条禁令落在代码里（`McpProductionGuard`），**没有任何配置项能打开它**
（`McpProductionWriteBanTest` 用反射钉住：MCP 配置面不得出现任何 `production*` 字段）。

| 写动作 | 生产判定依据 | 拒绝条件 |
|---|---|---|
| `infra_connections.refresh` | 请求里的 `environments` | 含生产环境 → 拒绝；**留空 → 也拒绝**（空 = 全环境，含生产）。报文直接给改写指引 |
| `infra_resources.refresh-single` | **资源实际所在位置**（回查 `detail`，不信调用方自报） | 任一位置落在生产 → 拒绝；查不到位置 → 也拒绝（fail-closed） |
| `infra_platform_links.create` | 请求里的 `environment` | 指向生产 → 拒绝 |
| `infra_platform_links.update` | **既有行 + 新值两侧都查** | 既有行在生产 → 拒绝（改到 qa 也算对生产行的写）；新值指向生产 → 拒绝 |
| `infra_platform_links.delete` | 既有行 | 既有行在生产 → 拒绝 |

**生产判定不靠字符串相等**：`prod` / `prd` / `production` / `pro` 都算生产；环境名按
`_ . / \ : 空格` 归一成 `-` 后切词比对，于是 `intl-prd`、`cn-prod`、`PROD`、`pre_prod`
全部命中，而 `product` 不会被误伤（整词不在集合里）。

拒绝时返回 JSON-RPC `-32003 FORBIDDEN`，报文里带**具体环境名**，便于调用方直接改参数重试。

## 5. 审计

每次 `tools/call` 经既有的 `InfrastructureAuditLogger` SPI 落一条审计：
`module=infrastructure-mcp`、`action=<tool>.<action>`、`method=MCP`、`url=/mcp#<tool>.<action>`、
成功失败都记。宿主未实现该 SPI 时走 no-op（启动 WARN，SAFE-12 合规风险）。

## 6. 客户端接入（复制即用）

```bash
# 1) 打印主流客户端配置片段
node mcp/infra-mcp-cli.mjs install

# 2) 验证连通性（initialize + tools/list）
INFRA_MCP_URL=http://127.0.0.1:5602/mcp INFRA_MCP_TOKEN=<token> node mcp/infra-mcp-cli.mjs probe
```

配置片段示例（Claude Desktop / Cursor 的 `mcpServers`）：

```json
{
  "mcpServers": {
    "infrastructure-console": {
      "command": "node",
      "args": ["<绝对路径>/mcp/infra-mcp-stdio.mjs"],
      "env": { "INFRA_MCP_URL": "http://127.0.0.1:5602/mcp", "INFRA_MCP_TOKEN": "<token>" }
    }
  }
}
```

## 7. 安全姿态（默认 fail-closed）

- 默认只读；写/破坏性动作需 `allow-write: true` + 对应权限 + `confirm: true` + 审计（连接 `refresh` 已按此门禁接入）。
- **生产写永远不出 MCP**（§4.1）：不是「默认关闭」，是代码里的硬不变量，无配置可开。
- **secret-reveal / copy 默认完全不进 MCP 工具面**（最敏感能力）。
- key 比对定长比较；key 从密管/环境注入，勿明文入库。
- 多实例部署时 key 配置应一致（或改由 `McpKeyStore` SPI 统一管理，后续切片）。

## 8. 目标形态：对齐 esquerystudio 的「MCP 接入控制台」（设计契约）

> 为什么单列一节：本 starter 的 MCP 目前只有**服务端一个接入面 + yml 声明式 key**，
> 而参考实现（`es-rebuild-spring-boot-starter`）把 MCP 做成了**产品的一等公民**：
> 三接入面 + 面板实时签发 key + 配额 + 调用审计 + 客户端接入矩阵。
> 用户实报「MCP 功能设计、页面设计完全没对齐」，下面这一节就是对齐后的契约。
> 逐条出处见仓内调研 `.recon/mcp-alignment.md`（不入库，可复现）。

### 8.1 五工作台（页面信息架构，固定 5 个，不增不减）

| # | 标签 | 回答什么问题 | 关键区块 |
|---|---|---|---|
| 01 | 接入总览 | 「外部客户端能不能连上、连的是哪条路」 | 三接入面矩阵（服务端 / 页面内桥 / 本地 Node）+ 连接体检四步 + 协议基线 + 30 秒验证命令 |
| 02 | 工具目录 | 「它们能调用什么」 | 工具清单（按 action 分组，可展开到动作）+ 试跑面板 + 资源与提示词 |
| 03 | 客户端接入 | 「我该把什么粘到哪里」 | 三步指示 + 客户端矩阵（20 家：配置路径 / 片段类型）+ 排障三段 |
| 04 | 密钥 | 「谁、能做什么、用到多少」 | KPI 行 + 近 7 天用量账本 + 签发/编辑表单（连接×读写矩阵 + 工具白名单）+ 台账 + Inspector |
| 05 | 调用审计 | 「谁在什么时候调了什么、成没成」 | KPI 五格 + 工具条（时间窗/状态/来源/实时）+ 九列表格 + 行内展开排障包 |

页头常驻一条**信号链**：`CLIENT → TRANSPORT → AUTH → SCOPE → AUDIT`，每段可点跳转到对应标签。
它存在的理由只有一个：把「**签发的范围 = 执行的边界**」变成一条看得见的链路。

### 8.2 密钥生命周期（后端契约）

| Method + Path | 语义 | 关键约束 |
|---|---|---|
| `GET /api/infrastructure/mcp/keys` | 当前身份可见的 key（redacted） | ADMIN 见全部，其余仅本人；**永不回显明文与哈希** |
| `POST /api/infrastructure/mcp/keys` | 签发 | 明文**只在响应里出现一次**；角色/配额不得超过签发人上限；活跃 key 有数量上限 |
| `PUT /api/infrastructure/mcp/keys/{id}` | 原地改权限/配额 | 保留 id、哈希与用量；已撤销/已过期一律 409 |
| `POST /api/infrastructure/mcp/keys/{id}/rotate` | 轮换 | 旧明文立即失效；保留权限与用量 |
| `POST /api/infrastructure/mcp/keys/{id}/revoke` | 撤销 | `enabled=false`；记录 `revokedAt` 与管理审计 |
| `GET /api/infrastructure/mcp/keys/calls` | 调用审计 | 默认保留 30 天（最低 7 天），`limit` 夹 1..2000 |

key 记录字段：`id / prefix / name / owner / role / keyHash / secretEncrypted /
allowedTools / permissions / requestsPerMinute / dailyQuota / monthlyQuota /
enabled / createdAt / expiresAt / lastUsedAt / revokedAt / requestCount /
errorCount / toolCounts / dailyCounts / auditLog / recentCalls / lastTool`。

- 认证只认 `SHA-256(明文)`；落盘另存 `AES-256-GCM` 密文（`v1:` + base64(iv‖ct)），
  供 owner/ADMIN 随时取回——**认证与回显是两条独立的链**。
- 限流：固定 60 秒窗口 → UTC 日配额 → UTC 月配额，超限 429（带 `Retry-After`）。
- 计量口径：`tools/call` + `resources/read` 计费；资源/提示词**列表**不计。
- 多实例每实例独立计数——这是**显式部署边界**，不伪装成分布式配额。

### 8.3 与参考实现的差异（本仓必须保留的）

| 差异 | 原因 |
|---|---|
| **生产写禁令不变**（§4.1） | 参考实现用「连接级 read/write + 角色门」表达边界；本仓多一条**代码里的硬不变量**：生产写永不出 MCP。签发面板要如实展示这条，不能因为「可写」就暗示生产可写 |
| key 存宿主数据库（JDBC），不存 ES 索引 | 本仓是连接/资源目录控制台，ES 不是它的控制点 |
| 工具面 5 个工具 / 15 个动作，不是 130 个 | 能力面跟着本 starter 的三个中心走，不继承 ES 的工具宇宙 |
| 无「浏览器直连 ES」演示分支 | 本仓 console 的写能力一律经服务端，页面内不存在裸凭据 |

### 8.4 分期（每一期都要能独立验收）

| 期 | 内容 | 验收 |
|---|---|---|
| P1 | `McpKeyStore` SPI + 记录模型 + 诊断/存储实现；`/keys` 六个端点；认证从「yml key 列表」迁到 store（yml 保留为 bootstrap key） | 后端测试：签发→调用→轮换→撤销全链路；明文只出现一次；哈希不落响应 |
| P2 | 配额/限流 + 调用审计存储（保留期、prune）+ `[mcp-call]` / `[mcp-denied]` 日志 + `X-Request-Id` | 429 三档、审计一条调用一条、失败不影响执行 |
| P3 | 协议面补齐：`GET /mcp` 服务卡、`server/discover`、版本矩阵、`resources/*`、`prompts/*`、`?surface=compact` | 与参考实现同形的发现文档；精简面只影响 discovery |
| P4 | 页面五工作台（新扁平语言 F1–F8）+ 客户端接入矩阵 + 一次性明文弹窗三铁律 | `npm test` + 六页渲染 + 截图；quotehub 实机验收 |
| P5 | 文档与 CLI：`mcp/infra-mcp-cli.mjs` 补 `list / detect --json / probe / install / config` | `probe` 打印协议/工具数/key 角色；`installed` 可为 `null` 的诚实语义 |

**P1–P2 是硬骨头**（涉及认证主链改造），P3 其次，P4 是设计与实现的合流点。

### 8.5 P1 落地说明（2026-11-17）

P1 的后端部分已实现，落在 `io.github.dengmeiluan.infra.mcp.key` 包（配置项与端点表见 starter
README「MCP 外部接入」与「HTTP：MCP 密钥」两节）。与实际实现的差异，逐条写清原因：

| 项 | 落地形态 | 为什么 |
|---|---|---|
| 认证顺序 | 先 `McpKeyStore`（SHA-256 命中）→ 未命中回落 yml `keys`；principal 标 `source=store\|config` | store 在后会让 yml 的一把 bootstrap key 绕过全部配额；撤销也必须真的生效 |
| 配额 | 60s 窗口 → UTC 日 → UTC 月，**三档都判过才记账**；`tools/call` 计费，`tools/list` 不计 | 先记账再判日/月会让被拒的请求白吃窗口额度（自锁限流器） |
| 角色档 | 只有 VIEWER / OPERATOR / ADMIN 三档，由权限串推导（`manage-all`→ADMIN、`issue`→OPERATOR） | `InfrastructureSecurityContext` 只承诺权限串，没有角色字段；凭空加一个角色 SPI 会把「只差一个接口」的宿主挡在门外。参考实现的 rank3 是 ES 工作台角色，已砍 |
| 存储 | 内存（默认）/ 宿主主 DataSource 的 `infra_mcp_key` 表，启动期 `CREATE TABLE IF NOT EXISTS` | 这张表在**宿主主库**上，starter 自己的 Flyway locations 跑不到它；分布式 starter 也无法预知宿主迁移目录 |
| 审计 | P1 的「调用审计」= key 记录上的 `recentCalls`（每 key 最近 100 条），响应标 `source=key-recent-calls` | 独立审计表 + prune + `[mcp-call]` 日志是 P2 的内容，P1 不假装已经具备 |
| 生产写禁令 | **一行未改**（`McpProductionGuard` 与 `McpProductionWriteBanTest` 原样） | 签发面板只改变「谁拿得到 key」，不改变「写能不能出生产」 |



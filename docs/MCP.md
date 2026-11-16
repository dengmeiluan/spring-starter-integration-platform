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

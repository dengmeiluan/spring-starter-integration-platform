# infrastructure-console-mcp

[infrastructure-spring-boot-starter](https://github.com/dengmeiluan/spring-starter-integration-platform)
控制台（连接中心 / 资源中心 / 配置中心 / 平台链接）的 **MCP 接入工具包**，零依赖，Node ≥ 18：

- `infra-mcp-stdio`——**stdio → HTTP 桥**：把本地 MCP 客户端的 JSON-RPC 逐行转发到控制台
  streamable-HTTP 端点（`INFRA_MCP_URL`，默认 `http://127.0.0.1:5602/mcp`），
  `INFRA_MCP_TOKEN` 以 `Authorization: Bearer` 透传；HTTP 失败合成 JSON-RPC `-32603`
  回写，客户端看到的是可读错误而不是 `Connection closed`。
- `infra-mcp`——**安装 / 探测 CLI**：`install`（打印或 `--write` 落盘 33 家客户端配置）、
  `probe`（连通性 + 协议 + 工具数）、`detect`、`list`、`config`、`call`。

## npx 一键接入（待发布）

> **状态（2026-11-22）**：npm 包 `infrastructure-console-mcp` 已做发布就绪（`private` 已摘、
> `files` 白名单与冒烟回归齐备），但**尚未 `npm publish`、候令发布**——本节 `npx` 用法在
> 发布前不可用（会 404），发布动作见 [mcp/PUBLISH.md](https://github.com/dengmeiluan/spring-starter-integration-platform/blob/master/infrastructure-spring-boot-starter/mcp/PUBLISH.md)。
> 发布前请用绝对路径桥接入：`node <本仓路径>/mcp/infra-mcp-stdio.mjs`（形态见
> [docs/MCP.md §6](https://github.com/dengmeiluan/spring-starter-integration-platform/blob/master/docs/MCP.md)）。

```json
{
  "mcpServers": {
    "infrastructure": {
      "command": "npx",
      "args": ["-y", "infrastructure-console-mcp", "infra-mcp-stdio"],
      "env": { "INFRA_MCP_URL": "http://127.0.0.1:5602/mcp", "INFRA_MCP_TOKEN": "<token>" }
    }
  }
}
```

token 在控制台「MCP 密钥」面板按登录人签发（或宿主 yml 的 bootstrap key）。
服务器键名与 CLI `install` / 页面矩阵一致，用 `infrastructure`。

## CLI

```bash
# 以下 npx 形态同上：npm 包发布后可用；发布前在本仓内用 node mcp/infra-mcp-cli.mjs …
npx -y infrastructure-console-mcp infra-mcp list          # 支持的客户端名册
npx -y infrastructure-console-mcp infra-mcp install cursor --write
npx -y infrastructure-console-mcp infra-mcp probe         # initialize + tools/list 连通性
```

## 相关文档

- 客户端接入全量指引（含各客户端配置形态、安全姿态、审计）：
  [docs/MCP.md](https://github.com/dengmeiluan/spring-starter-integration-platform/blob/master/docs/MCP.md)
- 发布流程：[mcp/PUBLISH.md](https://github.com/dengmeiluan/spring-starter-integration-platform/blob/master/infrastructure-spring-boot-starter/mcp/PUBLISH.md)

## License

Apache-2.0（与仓库根 LICENSE 一致）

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

## Windows 单文件 EXE（与 DBX 的 `dbx-mcp.exe` 同形态）

**不依赖 Node 安装**：把桥打成单个可执行文件，客户端直接以 `command` 指向它即可（stdio）。
本机实测产物 **85.4 MB PE32+ x64**（DBX 的 `dbx-mcp.exe` 为 36 MB，同形态不同打包器）。

```bash
cd mcp
npm install --no-save postject   # 仅构建期需要（Node SEA 官方注入工具），不进运行时依赖
npm run build:exe                # → build/infra-mcp.exe
npm run verify:exe               # 构建 + 真起一次 stdio（initialize）自证
```

客户端配置（**凭据不进二进制**，URL/token 由 env 注入）：

```json
{
  "mcpServers": {
    "infrastructure": {
      "command": "C:\\path\\to\\infra-mcp.exe",
      "env": { "INFRA_MCP_URL": "http://127.0.0.1:5602/mcp", "INFRA_MCP_TOKEN": "<token>" }
    }
  }
}
```

**为什么不用 pkg / nexe**：pkg 已停维护（内置 Node 停在 18）；nexe 需联网下载预编译二进制，
内网易失败。Node 官方 SEA 只用「当前 node + postject 写 PE 段」，产物与运行时同版本。

**构建期踩过的两个坑（脚本已固化防回归）**：
1. `--experimental-sea-config` 产出的是 **blob（5.7 KB）**，不是可执行文件——正确流程是
   `blob → 拷贝 node 基底 → postject 注入`；把 `sea-config.output` 当最终文件会把产物覆盖成占位。
2. SEA 里 `process.execPath` **就是 EXE 自己**，用 `spawn(process.execPath)` 会**无限递归挂死**
   （实测需杀进程）。因此构建期把桥源码确定性转成 CJS 主文件（Node 24 的 SEA 只吃 CJS），
   转换后断言「无 import/export 残留」，不静默降级。

## 取消与硬超时（2026-11-23）

- 客户端发 `notifications/cancelled` 时，**stdio 桥会先中断自己那条在飞 HTTP**，再转发通知；
  服务端据此置取消旗标并 `Future.cancel(true)`，真正停下数据面工作。
- 服务卡声明 `capabilities.cancellation = { notification, hardCeilingMs: 180000 }`——
  客户端据此知道可取消、且服务端会在 **3 分钟**强制掐断（避免长时间占用生产中间件连接）。
- 桥超时默认 **195s**（=服务端硬上限 + 15s 余量）；旧版 60s 会先掐断桥而服务端还在跑，
  两边真相不一致。可用 `INFRA_MCP_TIMEOUT_MS` 覆盖。
- 桥改为**并发转发**：旧实现逐行排队，一个长任务会堵死 `ping` / `tools/list`。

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

## Windows 单文件 EXE（与 DBX 的 `dbx-mcp.exe` 同形态）

`npm run build:exe` 产出 `build/infra-mcp.exe`（Node SEA，免装 Node）；客户端配置只需：

```json
{"mcpServers":{"dbx":{"command":"C:\path\infra-mcp.exe","env":{
  "INFRA_MCP_URL":"https://infra.example.com/mcp","INFRA_MCP_TOKEN":"<YOUR_MCP_TOKEN>"}}}}
```

凭据**不进二进制**，全部由客户端 env 注入。

验证分两层（都必须绿）：

- `npm run verify:exe` —— 构建 + 冒烟（只证明协议面能回错误）；
- `npm test` 里的 `exeEndToEnd.test.mjs` —— **对真实 streamable-HTTP 端点**说协议：
  initialize/tools/list 穿透、每请求带 `Authorization: Bearer`、服务端回 SSE 时抽最后一条
  `data:`、以及慢请求在飞时 `ping` 不被排队堵塞。

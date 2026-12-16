# PUBLISH.md — infrastructure-console-mcp 发布手册

> 本包**当前未发布**。本文是候令执行的 checklist：发布是外部动作，须用户明确下令后才跑
> `npm publish`。包内容与发布就绪回归见 `tests/packSmoke.test.mjs`（pack 白名单 +
> tarball 安装冒烟），接入文档见 [docs/MCP.md §6.0](../../docs/MCP.md)。

## 版本号策略

- **npm 包独立语义化版本，与 starter 的 `2.0.x.RELEASE` 完全解耦**——不改 Java 代码只改
  `mcp/*.mjs` 时，starter 版本不动、本包独立升；不要把 starter 版本号抄进来。
- 起始版本 `1.0.0`（`package.json` 现值）。桥/CLI 有破坏性配置变更（bin 名、环境变量
  语义）升 major；新增能力升 minor；修 bug 升 patch。
- 升版用 `npm version patch|minor`（同时打 git tag，提交仍须用户令）。

## 发布前检查（全过再发）

1. `cd mcp && npm test` —— 全绿（含 packSmoke 的产物白名单 + tarball 安装冒烟）。
2. `npm pack --dry-run` —— 产物**只含** 5 件：`README.md`、`callArgs.mjs`、
   `infra-mcp-cli.mjs`、`infra-mcp-stdio.mjs`、`package.json`。多出文件 = 发布面泄漏。
3. `package.json` 无 `"private": true`（有则 publish 直接被拒）。
4. `npm whoami` —— 已登录目标账号/registry；org 包确认对 namespace 有发布权。
5. 版本号已按上面策略 bump，且该版本在 registry 上不存在
   （`npm view infrastructure-console-mcp version`）。

## 发布

```bash
cd mcp
npm publish --access public --registry=https://registry.npmjs.org
# 非 scope 包默认即 public，该 flag 无害、显式表意；本机 registry 若是 npmmirror
# 镜像（publish 不走镜像），必须显式 --registry 指回 npmjs.org，否则 ENOAUTH/404 假象。
```

## 发布后验证（十分钟内做完）

```bash
# 干净环境拉刚发的版本，bin 真能跑、桥帧真通（INFRA_MCP_URL 指向任一可用端点）
npx -y infrastructure-console-mcp@<刚发的版本> infra-mcp list
INFRA_MCP_URL=http://127.0.0.1:5602/mcp INFRA_MCP_TOKEN=<token> \
  npx -y infrastructure-console-mcp@<刚发的版本> infra-mcp probe
```

再按 [docs/MCP.md §6.0](../../docs/MCP.md) 的 npx 配置片段在真实客户端挂一次。

## 回滚

- **`npm unpublish` 只在发布后 72 小时内可用**（单版本：
  `npm unpublish infrastructure-console-mcp@<版本>`；全包移除需 --force 且条件更苛刻）。
- 超过 72 小时只能 `npm deprecate infrastructure-console-mcp@<版本> "原因"`——已下载
  的缓存不受影响，修复走新版本，**npm 不允许重发同号版本**。
- 所以发布后验证要趁早：发现问题在 72h 窗口内决策 unpublish 还是立刻发修复版。

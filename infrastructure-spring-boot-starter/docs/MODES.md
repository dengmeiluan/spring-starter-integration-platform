# 运行模式（client / console）

`infrastructure.mode` 决定安全上下文（SPI）的来源，对齐 ES 工作台的 `mode=client/console`。

## mode=client（默认）

嵌入宿主（如 quotehub）运行。**宿主必须提供 `InfrastructureSecurityContext`**（以及可选的
`InfrastructureAuditLogger` / `InfrastructureCache`）。缺失时 `InfrastructureSpiGuard` 启动期
fail-fast——这是防「端点上线但鉴权悬空」的有意设计。

```yaml
infrastructure:
  enabled: true
  mode: client   # 默认，可省略
```

## mode=console（独立/本机运行）

用于独立 server / demo-host 等**无宿主安全设施**的场景。宿主未提供 SPI 时，starter 自动补一个
内置控制台用户（`ConsoleSecurityContext`，授予全部 `infra:*` 权限），使 `SpiGuard` 通过。

```yaml
infrastructure:
  enabled: true
  mode: console
```

**安全边界（务必读）**
- 内置鉴权 = 固定全权用户，**仅限独立/本机运行**。生产宿主**绝不可**开启 `mode=console`。
- 宿主若同时提供了 `InfrastructureSecurityContext`，它经 `@ConditionalOnMissingBean` **优先**，
  内置用户不会顶替宿主鉴权。
- 真正对外暴露 MCP（`/mcp`）时，MCP 仍有独立的 API-key + 权限 + 审计门禁（见 [MCP.md](MCP.md)），
  与 `mode` 解耦。

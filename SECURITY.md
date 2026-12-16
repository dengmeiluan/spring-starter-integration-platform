# Security Policy

## Supported Versions

| Version | Supported |
|---------|-----------|
| 3.0.x   | ✅ |

## Reporting a Vulnerability

**请勿在公开 issue 披露安全漏洞。** 请使用 GitHub Private Vulnerability Reporting 提交私密报告：
https://github.com/dengmeiluan/spring-starter-integration-platform/security/advisories/new
维护者会在 5 个工作日内确认与响应。

报告中请包含：受影响版本、复现步骤、影响面评估、PoC（如有）。

## Security Scope（本仓重点防护面）

- **MCP 外部接入（`/mcp`）**：API-key 鉴权（定长比对）、按工具/动作的权限串（fail-closed）、
  调用审计（`InfrastructureAuditLogger`）、secret-reveal/copy 默认不进工具面。
- **凭据揭示（secret reveal/copy）**：TTL 自动隐藏、显示与复制各写一条审计、审计字段注入防护。
- **SPI 安全上下文**：宿主鉴权（`InfrastructureSecurityContext`）、WebSocket 每条消息重认证、
  多实例共享缓存（`InfrastructureCache`）。
- **检索底座**：pg_search BM25 投影检索，SQL 白名单拼接（`${}` 注入面封闭）。

## Disclosure

修复发布后我们会在 CHANGELOG 记录（不含利用细节）。感谢负责任披露。

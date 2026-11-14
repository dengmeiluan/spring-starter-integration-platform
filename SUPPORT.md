# Support

## Getting help

- **Usage / integration questions** — read the starter's [README](infrastructure-spring-boot-starter/README.md),
  [AGENTS.md](infrastructure-spring-boot-starter/AGENTS.md) (host integration), and
  [docs/MCP.md](infrastructure-spring-boot-starter/docs/MCP.md) (MCP external access).
- **Bugs / feature requests** — open an issue with: starter + version, reproduction steps, expected vs actual,
  relevant logs (redact secrets), and environment (host, DB, `pg_search` installed?).
- **Security issues** — do **not** open a public issue; see [SECURITY.md](SECURITY.md).

## Before you ask

- Run the starter's tests (`mvn -o clean test`) and console contract tests
  (`cd console && node --test tests/*.test.ts`) — include the failing output.
- Confirm `infrastructure.enabled` and, for MCP, `infrastructure.mcp.enabled` + keys as documented.

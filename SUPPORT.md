# Support

## Getting help

- **Usage / integration questions** — read the starter's [README](infrastructure-spring-boot-starter/README.md),
  [AGENTS.md](infrastructure-spring-boot-starter/AGENTS.md) (host integration), and
  [docs/MCP.md](docs/MCP.md) (MCP external access).
- **Bugs / feature requests** — open an issue with: starter + version, reproduction steps, expected vs actual,
  relevant logs (redact secrets), and environment (host, DB, `pg_search` installed?).
- **Security issues** — do **not** open a public issue; see [SECURITY.md](SECURITY.md).

## Before you ask

- Check the supported baseline (Java 21 / Spring Boot 3.4.13) and run the starter tests (`mvn clean test`) plus
  console contracts (`cd console && npm test`) — include the failing output.
- For auto-configuration issues, confirm the starter jar contains `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`.
- Confirm `infrastructure.enabled` and, for MCP, `infrastructure.mcp.enabled` + keys as documented.

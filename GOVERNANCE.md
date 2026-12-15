# Governance

## Model

This repository hosts multiple independent Spring Boot starters. Each starter is owned by the team
that maintains it; changes are reviewed by that team.

The current integration starter baseline is Java 21 / Spring Boot 3.4.13. Starter auto-configuration
is registered through `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`.

## Roles

- **Maintainers** — review and merge changes to their starter; own releases.
- **Contributors** — anyone submitting issues or pull requests.

## Decision making

- Routine changes: maintainer review + green CI + self-check gate (see
  [CONTRIBUTING.md](CONTRIBUTING.md) and [AGENTS.md](AGENTS.md)).
- Cross-cutting or breaking changes (public API, SPI contracts, persistence/schema): require
  maintainer consensus and a design section in `docs/ARCHITECTURE.md` before implementation.

## Contracts are sacred

The SPI contracts (`InfrastructureSecurityContext`, `InfrastructureAuditLogger`, `InfrastructureCache`),
the MCP tool surface, and the `x.y.z.RELEASE` version/deploy conventions are **contracts**. Changing them
requires a documented migration note in `CHANGELOG.md` and, where breaking, a major version bump.

## Releases

The current release is `3.0.0.RELEASE`. Maven deployment uses the configurable
`deploy.repository.id`, `deploy.repository.name`, and `deploy.repository.url` properties, defaulting to GitHub Packages.
Release versions follow `x.y.z.RELEASE`; verify the build is reproducible and the library jar contains no `BOOT-INF/` entries.

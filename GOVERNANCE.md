# Governance

## Model

This repository hosts multiple independent Spring Boot starters. Each starter is owned by the team
that maintains it; changes are reviewed by that team.

## Roles

- **Maintainers** — review and merge changes to their starter; own releases.
- **Contributors** — anyone submitting issues or pull requests.

## Decision making

- Routine changes: maintainer review + green CI + self-check gate (see
  [CONTRIBUTING.md](CONTRIBUTING.md) and [AGENTS.md](AGENTS.md)).
- Cross-cutting or breaking changes (public API, SPI contracts, persistence/schema): require
  maintainer consensus and a design document under `docs/superpowers/specs/` before implementation.

## Contracts are sacred

The SPI contracts (`InfrastructureSecurityContext`, `InfrastructureAuditLogger`, `InfrastructureCache`),
the MCP tool surface, and the `x.y.z.RELEASE` version/deploy conventions are **contracts**. Changing them
requires a documented migration note in `CHANGELOG.md` and, where breaking, a major version bump.

## Releases

Releases go to the internal nexus `thirdparty` repository, version `x.y.z.RELEASE`, reproducible build,
and `jar` verified free of `BOOT-INF/` (library jar, not fat jar).

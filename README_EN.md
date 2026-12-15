# spring-starter-integration-platform · Connection & Resource Locator

> **A pluggable "connections / config / resources" console, shipped as a Spring Boot Starter.**
> Add the dependency, implement one `SecurityContext` SPI, and your own portal shows every Nacos
> connection, multi-namespace config sources, and database/table/topic/index catalog — each labelled
> with its source, snapshot, and verification state.
> External AI clients can reach it read-only over MCP; **production writes are never available over MCP.**

[![Release](https://img.shields.io/github/v/release/dengmeiluan/spring-starter-integration-platform?display_name=release)](https://github.com/dengmeiluan/spring-starter-integration-platform/releases)
[![CI](https://github.com/dengmeiluan/spring-starter-integration-platform/actions/workflows/ci.yml/badge.svg)](https://github.com/dengmeiluan/spring-starter-integration-platform/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-21-007396?logo=openjdk&logoColor=white)](https://openjdk.java.net)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.4.x-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![PolarDB PG](https://img.shields.io/badge/PolarDB%20PG-16%20%7C%20pg__search%20BM25-336791?logo=postgresql&logoColor=white)](https://www.postgresql.org)
[![MCP](https://img.shields.io/badge/MCP-2025--06--18-6E56CF)](docs/MCP.md)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](LICENSE)
**[🎪 Live demo (synthetic data, click and play)](https://dengmeiluan.github.io/spring-starter-integration-platform/)** —
the same build output plus an in-browser synthetic data layer; **no backend**, all seven pages are clickable.

**Shortcuts**: [5-minute setup](#-5-minute-setup) · [Integration guide](docs/QUICKSTART.md) · [Custom sources & match rules](docs/SPI-CONTRACT.md) · [MCP](docs/MCP.md) · [中文](README.md)

---

## ✨ Capabilities at a glance

| Capability | What it does | Why it is uncommon |
|---|---|---|
| **Connection center** | Parse, read-only verify, and safely copy 8 connection families: Nacos / PolarDB / Redis / Kafka / RocketMQ / RabbitMQ / ES / Milvus | Credentials are **never displayed, copied, or exported** — not a hidden password field, the plaintext does not exist anywhere on the path |
| **Resource center** | Nine resource types: catalog addressing, structure snapshots, cross-source unified search (one PolarDB `pg_search` BM25 query returns hits + filters + sort + paging + facets) | 870k rows, arbitrary substring, all shapes under 200 ms; on priority merge **duplicates keep only the higher-priority copy** |
| **Config center** | Multi-namespace Nacos config source viewing plus cross-environment diff (read-only) | An unregistered namespace and a nonexistent one return **the same error code** — no leaking of "exists but you lack permission" |
| **Custom sources** | One declarative match rule per source (fields / keyword mode / conditions), **convention over configuration** | A new source needs one Provider and one Scanner; a bad rule **fails fast at startup** and lists the valid values instead of silently doing nothing |
| **MCP surface** | MCP 2025-06-18; 13 tools / 76 actions / 14 prompts; six-action `infra_diagnose` one-hop troubleshooting hub; Draft 2020-12 schemas with zero `oneOf`; Bearer API keys and per-tool/action authorization | **Production writes are a hard invariant**: unknown environments count as production and all six diagnosis actions offer only authorized read-only next calls |
| **Host-first** | `InfrastructureSecurityContext` / `AuditLogger` / `Cache` SPIs with `@ConditionalOnMissingBean`; missing SPI without explicit opt-out fails fast | Not a logo swap: the console shares the host's login, routing, and permissions |
| **Verifiable delivery** | 5,550+ backend tests / 2,630+ console contract tests; seven real-rendered pages; Playwright + WCAG 2.1 AA 42/42; reachability 240/240; guards proven to bite | Automated checks cover implementation, interactions, and reachability |

The seven pages are `#/connections`, `#/resource-locator`, `#/platform-links`, `#/sources`, `#/config-center`, `#/mcp`, and `#/pipeline` (integration pipeline).

## 🧭 Console design: Precision Control Plane v4

The product's material is **coordinates and provenance**: a Nacos Data ID, an instance address, a table name —
which source it came from, which snapshot saw it, whether it has been verified.
The console uses React 19, Ant Design 6, TanStack Query v5, CodeMirror 6, and ECharts for a dense operational
workspace with consistent source attribution and interactions. Light and dark themes share semantic design tokens.

| Layer | Rule |
|---|---|
| Shell | Cool-grey semantic surfaces clearly distinguish navigation, page identity, and workspace |
| Stack | React 19 + Ant Design 6 + TanStack Query v5 + CodeMirror 6 + ECharts |
| Themes | Light and dark share semantic tokens for surfaces, borders, status, text, and focus |
| Components | One implementation each for data tables, drawers, search, readouts, semantic tags, and command palette |

Playwright covers **WCAG 2.1 AA 42/42**; reachability checks cover **240/240** (12 routes × 4 viewport profiles × 5 assertions).
Visual capture covers seven pages, three viewport sizes, and both themes for **42 screenshots**.

```bash
cd infrastructure-spring-boot-starter/console
npm run build && npm run preview      # http://127.0.0.1:8899/index.html#/connections
APP_URL=http://127.0.0.1:8899/index.html npm run design-review
npm run design-review:sheet           # one contact sheet + per-shot geometry assertions
```

## 🚀 5-minute setup

```xml
<dependency>
    <groupId>io.github.dengmeiluan.infra</groupId>
    <artifactId>infrastructure-spring-boot-starter</artifactId>
    <version>3.0.0.RELEASE</version>
</dependency>
```

```java
@Component
public class HostSecurityContext implements InfrastructureSecurityContext {
    @Override public InfraUser currentUser() { /* from the host security context; null when anonymous */ }
    @Override public InfraUser authenticateToken(String token) { /* called on every WS message — keep it cheap */ }
}
```

```yaml
infrastructure:
  enabled: true
  sources:
    - sourceKey: nacos-qa
      providerType: NACOS
      environment: qa
```

Permit `/infrastructure-console/**` and `/ws/infrastructure`, and grant all 13 `infra:*` permission strings. Under-granting does not error and silently turns the corresponding page into an access-denied state.

```text
`infra:connection:view`                 `infra:connection:config`
`infra:connection:refresh`              `infra:connection:export-production`
`infra:resource-locator:view`           `infra:resource-locator:config`
`infra:resource-locator:refresh`        `infra:config:view`
`infra:config:write`                    `infra:mcp:overview`
`infra:mcp:key:issue`                   `infra:mcp:key:revoke`
`infra:mcp:key:manage-all`
```

> Full steps (three preconditions and six common failures) are in **[docs/QUICKSTART.md](docs/QUICKSTART.md)**.

## 📦 Starter index

| Directory | Coordinates | State |
|---|---|---|
| [infrastructure-spring-boot-starter](infrastructure-spring-boot-starter/) | `io.github.dengmeiluan.infra:infrastructure-spring-boot-starter:3.0.0.RELEASE` | Active |

**Layout convention: sibling directories, no cross-references.** There is no aggregating Maven pom at the
repository root; each starter is a top-level directory whose pom inherits `spring-boot-starter-parent`
straight **from Maven Central**. Changing one starter cannot affect another. Deployment uses the configurable
`deploy.repository.id`, `deploy.repository.name`, and `deploy.repository.url` properties, currently defaulting to GitHub Packages.

<details>
<summary><b>Release history</b> (what each version actually fixed)</summary>

| Version | Key change |
|---|---|
| 1.0.5 | Resource detail: DDL / topic config / ES mapping |
| 1.0.6–1.0.9 | Definition-endpoint code layering + `definitionKind` capability bit |
| 1.0.10 | Compact/collapsible location cards + `parentPath` filtering |
| 1.0.11–1.0.14 | Dense operations layout: zhCN locale, single-row filters, full-width scan tables |
| 1.0.15 | Table → same-database table in one step; location-level "find connections" |
| 1.0.17 | Storage moved to PostgreSQL (MySQL → PG; 870k rows arbitrary substring under 200 ms) |
| **2.0.0** | **Search forced onto PolarDB `pg_search` BM25** — breaking: startup probe fails fast, server-side paging contract for the connection list API, six filter dimensions not pushed down (declared in `warnings`). Upgrade requires `CREATE EXTENSION pg_search` |
| 2.0.2 | V7 source-registry permission pushdown (fixed a cold start exceeding `statement_timeout` at 8.6 s) + a starter-owned PG transaction manager (`@Transactional` previously bound to the host MySQL manager, leaving PG in autocommit) |
| 2.0.3 | **Do not use**: `foreach close` attribute produced invalid SQL, every suggest request returned 500 — mock tests did not catch an XML rendering defect |
| 2.0.4 | Connection resilience (shared PG killing long connections: `maxLifetime` 30 → 10 min) + suggest tokenisation fix + MyBatis `BoundSql` rendering-level contract test |
| 2.0.5 | Snapshot publish transaction fix (publish path bound to the host `@Primary` manager, so projection rewrites could not roll back) |
| 2.0.99 | Open-source coordinates + public parent POM + config center + MCP production-write ban |
| 2.0.100 | No stale console bundles in the jar + host-mode collision fixes (namespaced beans, configurable MCP endpoint path) + faster tests and CI |
| **3.0.0.RELEASE** | **Current**: Java 21 + Spring Boot 3.4.13 + Jakarta EE 10 + Flyway 10; MCP 2025-06-18 (13 tools / 76 actions / 14 prompts); React 19 / Ant Design 6 Precision Control Plane v4 + seven console pages; bilingual open-source community docs |

</details>

## ❓ FAQ

### Startup fails with `Missing SPI bean: InfrastructureSecurityContext`

That is deliberate fail-fast, not a bug. The message is the fix: implement the SPI
(see [QUICKSTART](docs/QUICKSTART.md)), or set `infrastructure.enabled=false` explicitly
(the whole starter then stays unassembled: no endpoints, no migrations, no guards).
The point is that endpoints never go live with authentication hanging in the air.

### All endpoints 404 and the log says nothing

Either `infrastructure.enabled` is explicitly `false`, or the host security config does not
permit `/infrastructure-console/**` and `/ws/infrastructure`.

### Endpoint returns 200 but the UI says the feature is disabled

The allow-list is fail-closed: with empty `regions` / `instances` the business side refuses
to serve. Fill the allow-list — this is design, not a fault.

### Startup fails because the pg_search extension is missing

Search is forced onto PolarDB `pg_search` BM25. Have your DBA run
`CREATE EXTENSION pg_search;` once.
Flyway V31 also attempts to create `pg_trgm` for config-content indexes. If the deployment role cannot
create extensions, have the DBA run `CREATE EXTENSION pg_trgm;` and retry the migration.

### Export confirmation token is intermittently invalid

Multi-instance deployments are using the default in-process `InfrastructureCache`.
Provide an implementation backed by shared storage (e.g. Redis).

### Audit table stays empty

The host did not implement `InfrastructureAuditLogger`, so the no-op default is used.
A startup WARN says so. Production hosts **should** implement it — no-op means credential
access leaves no trace.

### Can the production write ban be turned off?

No. It is a hard invariant, not a setting — no switch lets MCP write in production.
Environment classification uses a fail-closed allow-list (only `dev` / `qa` / `uat` / `test` / `testing` / `sit` count as test; **everything else counts as production**).

### I do not want the bundled console, only the backend capabilities

That works. The console is static assets inside the jar; not referencing it changes nothing
about the backend. Call the API directly or use MCP, per [SPI-CONTRACT](docs/SPI-CONTRACT.md).

---
## 🛠 Build & test

```bash
cd infrastructure-spring-boot-starter
mvn clean test                               # backend (5,550+ tests, parallel surefire)
mvn clean package                            # full build (includes console assets)
cd console && npm test                      # console contracts (2,630+, Node >= 22.6)
cd ../mcp && npm test                       # MCP contracts and client tests
```

**Run the CI preflight before pushing** — it executes all eight `ci.yml` jobs locally.
CI runs on Ubuntu while development here happens on Windows, so "passes locally" is not
"passes in CI":

```bash
cd infrastructure-spring-boot-starter/console
npm run preflight:ci          # all eight jobs, including backend (slow)
npm run preflight:ci:fast     # skip backend and run the other seven jobs
```

> **`mvn` at the repository root always fails** — there is no aggregating pom there, by design
> (see [CONTRIBUTING.md](CONTRIBUTING.md)).

## 📚 Layout

- `_template/` — copy source for a new starter; **not part of the build**
- `docs/QUICKSTART.md` — from zero to a working console
- `docs/SPI-CONTRACT.md` — custom sources and match-rule contract
- `docs/` — evergreen docs (architecture / design system / SPI contract / acceptance); no historical drafts kept
- `.github/ISSUE_TEMPLATE/` — how to report

## 🤝 Contributing

Issues, ideas, docs, tests, and new source integrations are all welcome.
Before you start, read [CONTRIBUTING.md](CONTRIBUTING.md) — it is not a style guide, it is
**the list of traps this repository already fell into**. Contributors are listed in
[CONTRIBUTORS.md](CONTRIBUTORS.md).

Three things worth reading first:
1. **No Maven pom at the root is intentional** — `cd <starter>` to build; do not add an aggregating pom.
2. **The library jar must skip repackage** — otherwise hosts resolve zero classes.
3. **[CONTRIBUTING §8 "front-end structural debt: three problem classes, nine disciplines"](CONTRIBUTING.md#8-前端结构债三类问题九条纪律)** —
   how this repository's most expensive bugs were produced, and why *a green guard is not evidence*.

## 📄 License

[Apache-2.0](LICENSE)

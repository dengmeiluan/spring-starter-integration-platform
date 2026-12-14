# spring-starter-integration-platform · Connection & Resource Locator

> **A pluggable "connections / config / resources" console, shipped as a Spring Boot Starter.**
> Add the dependency, implement one `SecurityContext` SPI, and your own portal shows every Nacos
> connection, multi-namespace config sources, and database/table/topic/index catalog — each labelled
> with its source, snapshot, and verification state.
> External AI clients can reach it read-only over MCP; **production writes are never available over MCP.**

[![Release](https://img.shields.io/github/v/release/dengmeiluan/spring-starter-integration-platform?display_name=release)](https://github.com/dengmeiluan/spring-starter-integration-platform/releases)
[![CI](https://github.com/dengmeiluan/spring-starter-integration-platform/actions/workflows/ci.yml/badge.svg)](https://github.com/dengmeiluan/spring-starter-integration-platform/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-8%2B-007396?logo=openjdk&logoColor=white)](https://openjdk.java.net)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-2.7.x-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![PolarDB](https://img.shields.io/badge/PolarDB-pg__search%20BM25-336791?logo=postgresql&logoColor=white)](https://www.postgresql.org)
[![MCP](https://img.shields.io/badge/MCP-streamable--HTTP-6E56CF)](docs/MCP.md)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](LICENSE)
\n**[🎪 Live demo (synthetic data, click and play)](https://dengmeiluan.github.io/spring-starter-integration-platform/)** —
the same build output plus an in-browser synthetic data layer; **no backend**, all six pages are clickable.

**Shortcuts**: [5-minute setup](#-5-minute-setup) · [Integration guide](docs/QUICKSTART.md) · [Custom sources & match rules](docs/SPI-CONTRACT.md) · [MCP](docs/MCP.md) · [中文](README.md)

---

## ✨ Capabilities at a glance

| Capability | What it does | Why it is uncommon |
|---|---|---|
| **Connection center** | Parse, read-only verify, and safely copy 8 connection families: Nacos / PolarDB / Redis / Kafka / RocketMQ / RabbitMQ / ES / Milvus | Credentials are **never displayed, copied, or exported** — not a hidden password field, the plaintext does not exist anywhere on the path |
| **Resource center** | Nine resource types: catalog addressing, structure snapshots, cross-source unified search (one PolarDB `pg_search` BM25 query returns hits + filters + sort + paging + facets) | 870k rows, arbitrary substring, all shapes under 200 ms; on priority merge **duplicates keep only the higher-priority copy** |
| **Config center** | Multi-namespace Nacos config source viewing plus cross-environment diff (read-only) | An unregistered namespace and a nonexistent one return **the same error code** — no leaking of "exists but you lack permission" |
| **Custom sources** | One declarative match rule per source (fields / keyword mode / conditions), **convention over configuration** | A new source needs one Provider and one Scanner; a bad rule **fails fast at startup** and lists the valid values instead of silently doing nothing |
| **MCP surface** | `POST /mcp` (streamable-HTTP JSON-RPC) + `GET /mcp` discovery; Bearer API-key (fail-closed) + per-tool/action permissions + audit | **The production-write ban is a hard invariant**: environment classification uses a fail-closed allow-list (unknown counts as production), with real-HTTP end-to-end evidence |
| **Host-first** | `InfrastructureSecurityContext` / `AuditLogger` / `Cache` SPIs with `@ConditionalOnMissingBean`; missing SPI without explicit opt-out fails fast | Not a logo swap: the console shares the host's login, routing, and permissions |
| **Verifiable delivery** | 3600+ backend tests / 2600+ console contract tests (**floor notation**: the doc cannot go stale as tests are added, and over-claiming is still rejected — a floor above the real number is a false claim); **guards proven to bite**; 17 original requirements checked item by item | Screenshots are not the evidence — what the guards *reject* is |

## 🧭 Console design: WeChat-grade flat v3

The product's material is **coordinates and provenance**: a Nacos Data ID, an instance address, a table name —
which source it came from, which snapshot saw it, whether it has been verified.
Since 2026-11-23 the UI follows a **WeChat-grade flat** language: white surface + light-grey canvas + action green +
rounded cards + list cells, not a dashboard template.

| Layer | Rule |
|---|---|
| Shell | A 208px light-grey sidebar (72px icon rail at ≤1100; bottom tab bar at ≤640) carries identity and navigation |
| Masthead | Sticky white header: 20px title + 13px subtitle; actions on the right; metrics never live here |
| Metrics | White bordered pills: 16px/600 value + 11px label; horizontal scroll on phones, no two-column grid |
| Toolbar | Filled search, borderless selects, WeChat segmented control (grey track + white thumb + green text) |
| Lists | White surface + hairline row separators + 40px header + 52/40px rows; at ≤640 each row becomes a card list (name as header, label/value rows) |
| Dark mode | Same tokens flipped (`data-theme`); overlays, forms, and headers all use semantic tokens, zero hard-coded colours |

Design is **verified, not eyeballed**: 7 surfaces × 3 viewports × light/dark = 42 shots; any horizontal
overflow exits non-zero. Contrast 15/15, reachability 240/240, alignment 0 outliers, interactions 18/18,
and resize jitter is stable.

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

Permit `/infrastructure-console/**` and `/ws/infrastructure`, and grant all 11 `infra:*` permission strings (the minimum visible set is four; the full set is 11 — under-granting does not error, it silently turns the corresponding page into an "access denied" dead page)
strings to your roles.

> Full steps (three preconditions and six common failures) are in **[docs/QUICKSTART.md](docs/QUICKSTART.md)**.

## 📦 Starter index

| Directory | Coordinates | State |
|---|---|---|
| [infrastructure-spring-boot-starter](infrastructure-spring-boot-starter/) | `io.github.dengmeiluan.infra:infrastructure-spring-boot-starter:3.0.0.RELEASE` | Active |

**Layout convention: sibling directories, no cross-references.** There is no aggregating Maven pom at the
repository root; each starter is a top-level directory whose pom inherits `spring-boot-starter-parent`
straight **from Maven Central**. Changing one starter cannot affect another. Deployment defaults to the
team nexus and can be redirected anywhere with `-Ddeploy.repository.*`.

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
| **2.0.100** | **Current**: no more stale console bundles in the jar (the published 2.0.99 jar carried 0.75MB of dead files) + host-mode collision fixes (namespaced beans, configurable MCP endpoint path) + faster tests and CI |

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
mvn -o clean test                            # backend (3600+ tests, parallel surefire)
mvn clean package                            # full build (includes console assets)
cd console && npm test    # console contracts (1200, Node >= 22.6)
cd ../mcp && node --test tests/toolContract.test.mjs   # MCP tool parity
```

**Run the CI preflight before pushing** — it executes all eight `ci.yml` jobs locally.
CI runs on Ubuntu while development here happens on Windows, so "passes locally" is not
"passes in CI":

```bash
cd infrastructure-spring-boot-starter/console
npm run preflight:ci          # all six checks, including backend (slow)
npm run preflight:ci:fast     # skip backend: console / MCP / jar / artifact hygiene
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

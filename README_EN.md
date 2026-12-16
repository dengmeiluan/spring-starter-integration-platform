<p align="center">
  <img src="docs/assets/banner-en.svg" alt="spring-starter-integration-platform: AI-native MCP Infrastructure Control Plane, one-hop SRE diagnostics with production writes & deletes blocked" width="100%" />
</p>

<h1 align="center">spring-starter-integration-platform · AI-native MCP Infrastructure Control Plane</h1>

<p align="center">
  <strong>One-hop SRE diagnostics. Production writes &amp; deletes blocked.</strong><br />
  Unify connection discovery → read-only probes → 15.2ms PG 16 resource addressing → masked config diff → AI-native MCP diagnostics inside one slim Spring Boot 3.4 Starter (<code>BOOT-INF=0</code>).<br />
  Manage Nacos, PolarDB / PostgreSQL, MySQL, Redis, Kafka, RocketMQ, RabbitMQ, Elasticsearch &amp; Milvus, and connect 33+ AI Agents via <strong>Streamable HTTP &amp; 3-OS single-file stdio bridges</strong>.
</p>

<p align="center">
  <a href="https://dengmeiluan.github.io/spring-starter-integration-platform/"><img src="https://img.shields.io/badge/%F0%9F%8E%AA_Live_Demo-Click_%26_Play-14c8b0?style=flat-square" alt="Live Demo" /></a>
  <a href="https://github.com/dengmeiluan/spring-starter-integration-platform/releases"><img src="https://img.shields.io/github/v/release/dengmeiluan/spring-starter-integration-platform?display_name=release&style=flat-square" alt="Release" /></a>
  <a href="https://github.com/dengmeiluan/spring-starter-integration-platform/actions/workflows/ci.yml"><img src="https://github.com/dengmeiluan/spring-starter-integration-platform/actions/workflows/ci.yml/badge.svg" alt="CI" /></a>
  <a href="docs/MCP.md"><img src="https://img.shields.io/badge/MCP-Streamable%20HTTP%20%7C%2013%20Tools%20%7C%2014%20Prompts-6E56CF?style=flat-square" alt="AI-Native MCP" /></a>
  <a href="https://openjdk.java.net"><img src="https://img.shields.io/badge/Java-21%20LTS-007396?style=flat-square&logo=openjdk&logoColor=white" alt="Java 21" /></a>
  <a href="https://spring.io/projects/spring-boot"><img src="https://img.shields.io/badge/Spring%20Boot-3.4.13-6DB33F?style=flat-square&logo=springboot&logoColor=white" alt="Spring Boot 3.4.13" /></a>
  <a href="https://www.postgresql.org"><img src="https://img.shields.io/badge/PolarDB%20PG-16%20%7C%20V35%2015.2ms-336791?style=flat-square&logo=postgresql&logoColor=white" alt="PolarDB PG 16" /></a>
  <a href="https://github.com/dengmeiluan/spring-starter-integration-platform/actions/workflows/codeql.yml"><img src="https://github.com/dengmeiluan/spring-starter-integration-platform/actions/workflows/codeql.yml/badge.svg" alt="CodeQL" /></a>
  <a href="https://securityscorecards.dev/viewer/?uri=github.com/dengmeiluan/spring-starter-integration-platform"><img src="https://api.securityscorecards.dev/projects/github.com/dengmeiluan/spring-starter-integration-platform/badge" alt="OpenSSF Scorecard" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-blue.svg?style=flat-square" alt="License Apache-2.0" /></a>
  <a href="#-contributing"><img src="https://img.shields.io/badge/PRs-welcome-brightgreen.svg?style=flat-square" alt="PRs Welcome" /></a>
</p>

**In one sentence**: Instead of scattered Nacos tabs, cloud consoles, and brittle troubleshooting scripts, `spring-starter-integration-platform` embeds an **AI-native, one-hop, token-engineered, zero-plaintext, fail-closed** infrastructure control plane directly inside your Spring Boot host.

**Shortcuts**: [🎪 Showcase & Live Demo](https://dengmeiluan.github.io/spring-starter-integration-platform/) · [🖥️ Zero-Backend 7-Page Demo](https://dengmeiluan.github.io/spring-starter-integration-platform/demo/) · [🤖 AI One-Shot Setup (`AGENT_SETUP.md`)](AGENT_SETUP.md) · [📦 Releases (3-OS MCP EXEs & SBOM)](https://github.com/dengmeiluan/spring-starter-integration-platform/releases) · [⚡ 5-minute setup](#-5-minute-setup) · [📚 Docs index](docs/README.md) · [中文 README](README.md)

> **30-second summary**:
> - **One-hop AI diagnostics, not 6 blind calls**: `infra_diagnose` runs 6 bounded Java 21 virtual-thread SRE actions (`env-diff` 6-way parallel **297ms**, `service` **40ms** with Top-10 `AMBIGUOUS` candidates + executable `nextCall`), paired with `infra_topology.app-dependencies` for full-stack app dependency maps in 1 call.
> - **Engineered for LLM context windows & strict MCP clients**: Strict JSON Schema Draft 2020-12 (**0 `oneOf`, 0 `null`**) eliminates `MCP_INVALID_RESULT` rejections; `census` saves **~95%** volume, `X-MCP-Compact-Text: true` trims another **51.9%** while preserving 100% of `structuredContent`, and read-only keys auto-trim the 13-tool registry to **9 safe tools** (`<= 32 KB`).
> - **Production safety enforced in code**: `McpProductionGuard` fail-closed 6-environment allow-list blocks every production write & delete (`-32003`, cannot be disabled); 4-tier credential scopes & field allow-lists fall back to strictest `meta` on misconfiguration; HMAC-protected unified audit + per-item batch quota + 2s async handoff with real cancellation & 3-minute hard ceiling.
> - **Zero-friction delivery loop**: Slim Maven library (`BOOT-INF=0`) sharing host auth/permissions via SPI, native PG 16 `V35` **15.2ms** Index-Only Scan across 61,339 docs, embedded-H2 Demo Host in 60s, 3-OS single-file stdio binaries, 33+ client CLI installer & [AGENT_SETUP.md](AGENT_SETUP.md).

---

## 🤖 Why the AI era needs a native MCP infrastructure control plane

![Before vs After: Five failure modes of ad-hoc AI Agent infra glue vs spring-starter-integration-platform native MCP engineering closed loop](docs/assets/ai-mcp-workflow.svg)

Wrapping ad-hoc ops scripts in a thin MCP bridge breaks immediately on real enterprise infrastructure. `spring-starter-integration-platform` rebuilds the entire path from PostgreSQL up to the AI client:

| Ad-hoc AI Agent infra glue failure | `spring-starter-integration-platform` (`3.0.0.RELEASE`) engineering answer |
|---|---|
| **Serial 5–8 hop lookups that stall & hallucinate** | **13 read/write-split tools / 76 actions / 14 SRE prompts** with one-hop `infra_diagnose` on bounded virtual threads (`env-diff` 297ms / `service` 40ms) + executable `nextCall` self-healing |
| **270 KB+ raw payloads blow up context windows** | Two-tier token engineering: `census(detail=summary)` saves **~95%**; `X-MCP-Compact-Text: true` cuts another **51.9%** (`24,707 B → 11,886 B`) with lossless `structuredContent`; `?surface=compact` keeps GUI sidebars clean |
| **Drifting schemas with `oneOf`/`null` crash strict clients** | Strict JSON Schema Draft 2020-12 uniform envelope + recursive `null` stripping (**0 `oneOf`, 0 `null`**) prevents `MCP_INVALID_RESULT`; read-only keys expose a `<= 32 KB` safe tool manifest |
| **Accidental production writes & secret leakage** | `McpProductionGuard` fail-closed 6-env allow-list blocks production writes & deletes (`-32003`, declared upfront in `GET /mcp` `instructions`); 4-tier credential scopes fall back to `meta` on misconfig |
| **Batch quota bypass, runaway queries & 33-client setup pain** | Per-item batch audit & Bucket4j PG quota; distinct `-32029` (`429 + Retry-After`) vs `-32003` (`403`); 2s async handoff + real cancellation + 3m ceiling; 3-OS single-file EXEs + 33+ client CLI + `AGENT_SETUP.md` |

### Three copy-paste SRE prompts for Claude Code / Cursor / Codex

Once connected, ask in plain language to trigger one-hop read-only diagnostics:

> **Playbook 1 · Cross-environment drift (`env-diff`, 6-way parallel ~297ms)**
> `Use infra_diagnose env-diff to compare order-service between qa and uat, listing config, connection, and health differences with evidence.`

> **Playbook 2 · Pre-change blast radius (`blast-radius`, ~210ms)**
> `Use infra_diagnose blast-radius on order-service connections to map impacted apps, config references, and evidence before restart.`

> **Playbook 3 · One-hop incident triage & self-healing (`triage` + `nextCall`, ~367ms)**
> `Use infra_diagnose triage to investigate uat order-service timeout clues, returning masked evidence and the next read-only call.`

### Live one-hop JSON-RPC round trip (`X-MCP-Compact-Text: true` saves 51.9%)

```bash
curl -sS -X POST http://127.0.0.1:18080/mcp \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer $INFRA_MCP_TOKEN" \
  -H "X-MCP-Compact-Text: true" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"infra_diagnose","arguments":{"action":"env-diff","target":"order-service","leftEnvironment":"qa","rightEnvironment":"uat"}}}'
```

```json
{
  "jsonrpc": "2.0",
  "id": 1,
  "result": {
    "content": [{ "type": "text", "text": "infra_diagnose/env-diff ok: order-service (qa vs uat, 3 diffs, 297ms)" }],
    "structuredContent": {
      "ok": true,
      "tool": "infra_diagnose",
      "action": "env-diff",
      "data": {
        "target": "order-service",
        "leftEnvironment": "qa",
        "rightEnvironment": "uat",
        "diffCount": 3,
        "masked": true,
        "nextCall": { "tool": "infra_configs", "arguments": { "action": "diff", "leftDataId": "order-service.properties", "leftEnvironment": "qa", "rightEnvironment": "uat" } }
      }
    }
  }
}
```

> **Let an AI Agent set up and verify everything**: Paste the contract block in **[AGENT_SETUP.md](AGENT_SETUP.md)** into Claude Code / Cursor / Codex / Antigravity to boot Demo Host or embed the starter, verify `SHA256SUMS`, safely merge client configs, and prove live `probe` + `tools/list` + `prompts/list` + `infra_diagnose` responses.

---

## 🛡️ Enterprise MCP protocol, scoped tool trimming & fail-closed guards

![AI-native MCP closed loop: Streamable HTTP, 3-OS single-file stdio bridge and 33+ client CLI converging on infra_diagnose and fail-closed production write ban](docs/assets/mcp-surfaces.svg)

### Complete MCP surface (13 tools / 76 actions · 14 SRE prompts · 6 resources/templates)

| Surface | Registered count | Real items & automatic permission trimming |
|---|---|---|
| **Read-only diagnosis & catalog tools** | **8 tools** (`readOnlyHint=true`) | `infra_diagnose` (6-action parallel hub), `infra_topology` (app full-stack dependencies & reverse impact), `infra_search` (PG BM25 unified search), `infra_connections` (10 actions incl. `census` / `redis-key-probe` / `dbx-config`), `infra_resources` (21 actions incl. `table-inspect` / `topic-health` / `index-inspect`), `infra_configs` (14 actions incl. `diff` / `search-content` / `namespace-drift`), `infra_platform_links`, `infra_session` |
| **Async task control** | **1 tool** (3 actions) | `infra_tasks` (`get` / `list` / `cancel`): 2s soft budget hands off to `ASYNC_ACCEPTED` with cross-instance resume, real `notifications/cancelled` abort, and 3-minute hard ceiling. **Read-only keys auto-trim `tools/list` to these 9 safe tools only** |
| **Non-prod controlled write tools** | **2 tools** (9 actions) | `infra_config_write` (`publish/delete/rollback-config` requiring CAS MD5 + `confirm=true`) and `infra_ops_write` (connection/stale-resource refresh & platform link edits). **Hidden from read-only keys; permanently return `-32003` against production or unknown envs** |
| **ADMIN governance tools** | **2 tools** (6 actions) | `infra_admin_read` (audit calls, stats, redacted key ledger) & `infra_admin_write` (rotate/revoke keys). **Hidden from non-ADMIN principals** |
| **Built-in SRE prompts** | **14 prompts** (`prompts/list`) | 4 one-hop diagnose shortcuts (`sre-incident-triage`, `env-drift-audit`, `change-blast-radius`, `connection-health-check`) + 10 deep read-only runbooks (app dependencies, env config diff, production risk, connection troubleshooting, metadata inspect, inventory census, DBX export, freshness refresh) |
| **Read-only resources & templates** | **3 URIs + 3 templates** | Concrete URIs: `infra://connections`, `infra://resources`, `infra://platform-links`; RFC 6570 templates: `infra://connections/{connectionId}`, `infra://resources/{resourceKey}`, `infra://configs/{namespaceId}/{dataId}{?group}` (shared permissions & masking) |

### Six parallel virtual-thread `infra_diagnose` actions

Accepts unified `query` / `keyword` / `q` aliases across all tools and enriches recoverable errors with `hint`, `validValues`, and authorized read-only `nextCall`:

| Action (`action`) | What one call resolves | Measured latency |
|---|---|---|
| **`service`** | Aggregates config snapshots, related connections, resources, and topology; emits `AMBIGUOUS` + Top-10 candidates + executable `nextCall` | ~40 ms |
| **`resource`** | Resolves cross-source ownership, physical members, and schema drift details for tables / topics / indices | ~286 ms |
| **`connection`** | Fetches health posture, masked coordinates, linked configs, and dependent resources | ~120 ms |
| **`triage`** | Parallel cross-domain investigation across connections, configs, and resources from one clue | ~367 ms |
| **`env-diff`** | 6-way parallel diff of existence, MD5, and health across two environments (e.g. `qa` vs `uat` / `prod`) | ~297 ms |
| **`blast-radius`** | Reverse-maps affected services, config references, and environments from a single connection or resource | ~210 ms |

### Enterprise MCP engineering moats

- **4-tier credential scopes & field allow-list (never widens on misconfig)**: API keys support `credential-scope` (`full` / `endpoint-account` / `endpoint` / `meta`), `field-allowlist` (password fields are never selectable), and server-side `WHERE` pushdown for `namespaces` & environment tags. Any invalid YAML scope falls back with a WARN to strictest `meta` (while retaining valid namespace filters) — never widening silently to `full`.
- **Fail-closed production write & delete ban (hard invariant)**: `McpProductionGuard` uses an explicit allow-list — **only** `dev`, `qa`, `uat`, `test`, `testing`, `sit` are non-production; blank/null/unknown environments default to production and permanently return JSON-RPC `-32003`. Declared directly inside `GET /mcp` `instructions` so models know boundaries before calling.
- **Per-item batch quotas, distinct error semantics & multi-starter coexistence**: JSON-RPC batch arrays audit and reserve Bucket4j PG quota per item; rate limits return `-32029` + HTTP `429` + `Retry-After` (deliberately separated from `-32003` 403 so Agents retry instead of aborting); `X-Request-Id` correlates HTTP headers, PG audit rows, and logs; `infrastructure.mcp.path` and `infrastructure*` bean names prevent collisions with sibling MCP starters.
- **Protocol & revision compatibility**: Stateless Streamable HTTP `POST /mcp` + discovery service card `GET /mcp` (identical to `server/discover`, supporting `?surface=compact` / `X-MCP-Surface: compact`); accepts `Authorization: Bearer`, `X-Mcp-Token`, or `X-Infra-Mcp-Key`; negotiates protocol revisions `2025-06-18`, `2025-03-26`, and `2024-11-05` cleanly with honest `fallbackReason`.

### 33+ AI client detection, safe install & probe CLI

```bash
# 1. Detect installed AI clients (Claude Code / Cursor / Codex / VS Code / Windsurf / Cline / Zed / Kiro / TRAE / +24)
node infrastructure-spring-boot-starter/mcp/infra-mcp-cli.mjs detect --json

# 2. Safely merge client config (auto-backup before merge, refuses placeholder tokens)
node infrastructure-spring-boot-starter/mcp/infra-mcp-cli.mjs install cursor --url http://127.0.0.1:18080/mcp --token "$INFRA_MCP_TOKEN" --write

# 3. End-to-end live protocol probe
node infrastructure-spring-boot-starter/mcp/infra-mcp-cli.mjs probe --url http://127.0.0.1:18080/mcp --token "$INFRA_MCP_TOKEN"
```

> Full 13-tool / 76-action reference, 14 prompts, 3-OS single-file EXEs (`infra-mcp-windows-x64.exe` / `linux-x64` / `darwin-arm64`), and authorization matrix are in **[docs/MCP.md](docs/MCP.md)**.

---

## 🖼️ Real Chromium captures (11 real captures · 4 MCP surfaces + light & dark)

### Dedicated MCP Control Plane suite (Tools / 33+ Clients / Scoped Keys & Quotas / HMAC Audit)

<p align="center">
  <img src="docs/screenshots/mcp-workbench.png" width="49%" alt="MCP Tool Catalog: one-hop AI diagnose presets, 13 tools / 76 actions / 14 prompts and non-truncating JSON-RPC & CLI previews" />
  <img src="docs/screenshots/mcp-clients.png" width="49%" alt="MCP 33+ AI Client Matrix: Bearer vs X-Mcp-Token toggle, 4-step wizard and live config generator" />
</p>
<p align="center">
  <img src="docs/screenshots/mcp-keys.png" width="49%" alt="MCP Scoped Key & Quota Governance: permission matrix, readout band, 7-day ECharts usage trend and key ledger" />
  <img src="docs/screenshots/mcp-audit.png" width="49%" alt="MCP Unified Security Audit: HMAC tamper-evident ledger, AI/UI/WS channel attribution and blocked production write evidence" />
</p>

### Core Infrastructure Control Plane (light & dark themes)

<p align="center">
  <img src="docs/screenshots/hero-console.png" width="49%" alt="Connection Center (light): multi-cloud discovery, read-only probes, and zero plaintext credentials" />
  <img src="docs/screenshots/resource-locator.png" width="49%" alt="Resource Center: PG 16 V35 15.2ms cross-source aggregation, drift badges, and faceted search" />
</p>
<p align="center">
  <img src="docs/screenshots/config-center.png" width="49%" alt="Config Center: multi-namespace browser, CodeMirror 6 highlighting, and cross-env AST diff" />
  <img src="docs/screenshots/connections-dark.png" width="49%" alt="Connection Center (dark theme): semantic token dark operational surface" />
</p>

<details>
<summary><b>Expand 3 more real captures: Declarative YAML Rules / 5-Stage Pipeline Attribution / Encrypted Platform Links</b></summary>

<p align="center">
  <img src="docs/screenshots/sources-rules.png" width="49%" alt="Sources & Rules: P10-P40 priority merge and live copyable declarative YAML contract" />
  <img src="docs/screenshots/pipeline-topology.png" width="49%" alt="Integration Pipeline: 5-stage health dots from instance to namespace, connection, probe and resource" />
</p>
<p align="center">
  <img src="docs/screenshots/platform-links.png" width="60%" alt="Platform Links: masked portal directory with cross-links to connections, resources and MCP" />
</p>

</details>

> All 11 `1440×860` captures are rendered in real headless Chromium from the current source build (synthetic data), identical to the [live demo](https://dengmeiluan.github.io/spring-starter-integration-platform/demo/) — never mockups.

---

## ✨ Capabilities at a glance & comparison

| Capability | What it does | Why it is uncommon |
|---|---|---|
| **AI-native MCP gateway** | Streamable HTTP + 3-OS single-file stdio EXEs + 33+ client CLI; 13 read/write-split tools / 76 actions / 14 prompts / 6 resources; 6-action `infra_diagnose` hub | **Strict Draft 2020-12 zero `oneOf` / zero `null`**, `X-MCP-Compact-Text: true` saves **51.9%** wire tokens; 4-tier scopes fall back to `meta`; **production writes & deletes cannot be enabled** |
| **Connection center** | Parse, read-only verify, and safely copy 8 connection families: Nacos / PolarDB / PostgreSQL / MySQL / Redis / Kafka / RocketMQ / RabbitMQ / ES / Milvus | Credentials are **never displayed, copied, or exported in plaintext** — protected across the entire server path, not hidden by CSS |
| **Resource center · V35** | Nine resource types: catalog addressing, structure drift snapshots, and 3-tier cross-source search (`EXACT` / `PREFIX` / PolarDB `pg_search` BM25 + `pg_trgm`) | `V35` materialized `source_count` + covering index delivers **15.2ms Index-Only Scan** across 61,339 docs (~36× faster) and <200ms arbitrary substring on 870k rows |
| **Config center** | Multi-namespace Nacos config viewing, CodeMirror 6 + Merge View cross-env AST diff, and reverse resource references | Unregistered and nonexistent namespaces return **the same error code** (`NAMESPACE_NOT_VISIBLE`) — zero existence leakage |
| **Declarative SPI** | `InfrastructureSecurityContext` / `AuditLogger` / `Cache` / `ConnectionProvider` / `ResourceScanner` + declarative match rules | New sources need one Provider + one Scanner; invalid rules or missing SPIs **fail fast at startup** with valid values |
| **Precision Control Plane v4** | React 19 + Ant Design 6 + Tailwind v4 + TanStack Query v5 + TanStack Virtual + CodeMirror 6 + ECharts 6 + `cmdk` (`Ctrl K`) | Shared light/dark semantic tokens, single-source tables/drawers, SSE `Last-Event-ID` resume, **non-truncating two-tier MCP previews** & HMAC tamper-evident audit UI |
| **Verifiable supply chain** | 5,570+ backend tests / 2,630+ console contract tests; Playwright WCAG 2.1 AA 42/42; reachability 240/240; GitHub Packages + Sources/Javadoc + CycloneDX 1.6 SBOM + `SHA256SUMS` | Automated contract guards mutation-test every invariant, permission count, anchor, demo route, and production write ban |

### How it compares to ad-hoc setups

| Concern | Typical ad-hoc scripts / standalone portals | spring-starter-integration-platform `3.0.0.RELEASE` |
|---|---|---|
| **Delivery & auth** | Another service to operate with separate login, menus, and audit logs | Single slim Maven library (`BOOT-INF=0`) inheriting host auth & permission SPI |
| **Catalog & search** | Live Nacos/broker scans or `2N` correlated subqueries timing out in seconds | PG 16 `V35` covering index **15.2ms** + single-pass `GROUP BY` reconciliation + 30m SWR cache |
| **AI Agent experience** | 5–8 glue calls, `oneOf`/`null` rejections in strict MCP clients, 270KB payloads | `infra_diagnose` 1-hop 6-way parallel diagnosis + strict Draft 2020-12 zero nulls + `-95%` census + `-51.9%` compact text |
| **Production safety** | Hidden UI buttons or regex guesses that misclassify unknown envs | `McpProductionGuard` fail-closed allow-list (only `dev/qa/uat/test/testing/sit` are test; **everything else is production**) + `meta` fallback |
| **Evaluation & dist** | Static mockups, no live demo, no standalone bridge, no AI setup loop | [Showcase + 7-page zero-backend demo](https://dengmeiluan.github.io/spring-starter-integration-platform/) + 3-OS EXEs + 33+ client CLI + [AGENT_SETUP.md](AGENT_SETUP.md) |

---

## 🏗️ Runtime architecture & repository layout

![spring-starter-integration-platform runtime architecture: Host app, Demo Host and 33+ AI Agents enter the slim starter via SPI and native MCP, backed by PG 16 V35 and multi-cloud read-only targets](docs/assets/architecture.svg)

### Repository layout

```text
spring-starter-integration-platform/
├─ infrastructure-spring-boot-starter/   Core slim library starter (BOOT-INF=0, Spring Boot 3.4 / Java 21)
│  ├─ src/main/java/.../infra/           Backend: connections / PG V35 catalog / config diff / native MCP / SPI / HMAC audit
│  ├─ src/main/resources/db/migration/   Flyway V1–V35 incremental migrations (namespaced infra_* tables)
│  ├─ console/                           React 19 + AntD 6 + Tailwind v4 console & 2,630+ contract guards
│  └─ mcp/                               3-OS single-file stdio bridge builder & 33+ client installer CLI
├─ infrastructure-demo-host/             Zero-external-dependency local host (embedded H2, 60s boot + /mcp)
├─ site/                                 GitHub Pages showcase landing site (deployed alongside /demo/)
├─ docs/                                 Evergreen architecture / SPI / MCP / quickstart / SVG blueprints / captures
├─ _template/                            Copy source for new sibling starters (excluded from builds)
└─ AGENT_SETUP.md                        AI Agent one-shot setup, client merge & live protocol verification contract
```

### Compatibility matrix

| Dimension | Supported range |
|---|---|
| **JDK** | **Java 21 LTS** (bounded virtual threads; verified across full Maven & CI suite) |
| **Spring Boot / Jakarta** | **Spring Boot 3.4.13** · Jakarta EE 10 · Flyway 10 · `AutoConfiguration.imports` |
| **Storage & search** | Production: **PostgreSQL 16 / PolarDB PG 16** (`pg_search` BM25 + `pg_trgm`); local eval: embedded **H2** (`infrastructure-demo-host`) |
| **Managed infra** | Nacos · PolarDB / PostgreSQL · MySQL · Redis · Kafka · RocketMQ · RabbitMQ · Elasticsearch · Milvus |
| **MCP & clients** | **Streamable HTTP + stateless `server/discover` + Node SEA 3-OS single-file stdio bridges** (negotiates `2025-06-18` / `2025-03-26` / `2024-11-05`); 33+ AI client config generators |
| **OS & browsers** | Linux / macOS (Apple Silicon) / Windows x64; modern Chromium / Firefox / Safari (iframe & light/dark aware) |

---

## 🎯 Deep dive: PG 16 V35 × Java 21 Virtual Threads

Built on battle-tested open-source libraries replacing hand-rolled plumbing — **Caffeine 3** (30m SWR cache), **Resilience4j 2**, **Bucket4j 8** (atomic PG rate limits), **ShedLock 6**, **Victools + NetworkNT JSON Schema Draft 2020-12**, **`java-diff-utils`**, **RE2J**, **Guava**, **IPAddress**, and **Commons CSV**.

| Verified metric (Live PolarDB PG 16.15 · 61,339 logical docs / 2.07M members) | Measured result | Architecture backing |
|---|---|---|
| **Catalog stats rollup (`selectCatalogStats`)** | **15.17 ms** (~36× faster) | `V35` materialized `source_count` + covering index `idx_infra_resource_search_doc_stats_v35` (`Index Only Scan`, `lock_timeout=10s`) |
| **Cross-table count reconciliation (`selectCountReconciliation`)** | **423.66 ms** (single pass) | Rewritten from `2N` correlated subqueries into single-pass `GROUP BY` |
| **Cross-env diagnosis (`infra_diagnose.env-diff`)** | **297 ms** | 6-way parallel bounded virtual threads |
| **Ambiguous service resolution (`infra_diagnose.service`)** | **40 ms** | Returns `AMBIGUOUS` + Top-10 candidates + executable `nextCall` |
| **MCP compact wire mode (`X-MCP-Compact-Text: true`)** | **-51.9%** payload bytes | `24,707 B → 11,886 B` while preserving 100% of `structuredContent` |
| **MCP schema compliance (read-only tools / 12 live payloads)** | **0 errors / 0 nulls** | Strict JSON Schema Draft 2020-12 (zero `oneOf`, zero `null` fields) |

---

## 🚀 Three delivery shapes & selection matrix

![Three delivery shapes: Embedded slim starter, zero-dependency H2 Demo Host, and 3-OS single-file MCP bridge + static Pages demo](docs/assets/delivery-modes.svg)

| Your scenario | Choose | Prerequisites |
|---|---|---|
| **Embed console + MCP inside an existing Spring Boot 3.4 portal** | Slim starter `infrastructure-spring-boot-starter` (`BOOT-INF=0`) | Implement 1 `InfrastructureSecurityContext` + PG 16 |
| **Evaluate full backend, 7-page console, and `/mcp` locally in 60s** | `infrastructure-demo-host` (embedded H2) | JDK 21 + Maven only |
| **Connect desktop/CLI AI Agents without installing Node** | Release 3-OS single-file stdio bridge `infra-mcp-{win,linux,darwin}` | Env vars `INFRA_MCP_URL` + `INFRA_MCP_TOKEN` only |
| **Use only backend REST API + MCP without mounting UI** | Add starter without linking static console routes | Same as slim starter |
| **Explore the real UI before installing anything** | [GitHub Pages showcase + `/demo/` 7-page static demo](https://dengmeiluan.github.io/spring-starter-integration-platform/) | Browser only, zero backend |

---

## 🔌 Host-first SPI boundary

![Host-first SPI boundary: Host owns identity, audit, cache and custom sources; Control plane enforces 13 permissions, zero-plaintext shield, PG 16 projections and fail-closed production write ban](docs/assets/host-integration.svg)

| SPI / Extension | Responsibility | Assembly & fail-fast contract |
|---|---|---|
| **`InfrastructureSecurityContext`** | `currentUser()` and WebSocket `authenticateToken()` | **Required**: fails fast at startup unless `infrastructure.enabled=false` |
| **`InfrastructureAuditLogger`** | Persist secret reveal/copy, WS actions, and MCP call trails | `@ConditionalOnMissingBean`; falls back to no-op with a startup WARN |
| **`InfrastructureCache`** | Share export confirmation tokens, async MCP task state & ephemeral cache | Default in-process Caffeine; swap in Redis for multi-instance hosts |
| **`ConnectionProvider` / `ResourceScanner`** | Plug in custom config centers, cloud inventories, or brokers | Convention over configuration — no core code edits |
| **`infrastructure.sources[]` match rules** | Declarative fields, keyword mode, and priority deduplication | Invalid fields fail fast at startup and print valid enums ([docs/SPI-CONTRACT.md](docs/SPI-CONTRACT.md)) |

---

## 🧭 Precision Control Plane v4, interaction rules & shortcuts

The console treats **coordinates and provenance** as first-class material: every Nacos Data ID, endpoint, and table shows its source, snapshot time, and verification status. Built with **React 19 + Ant Design 6 + Tailwind v4 + TanStack Query v5 + CodeMirror 6 + ECharts 6** on shared light/dark semantic tokens.

| Route | First-screen readout (synthetic demo) | Core interactions |
|---|---|---|
| **MCP Access** `#/mcp` | 13 tools / 76 actions / 14 prompts / 33 clients | 5 horizontal workbenches (Overview / Tool Catalog / Client Matrix / Scoped Keys & 7d Trend / HMAC Unified Audit) + non-truncating RPC/CLI previews |
| **Connection Center** `#/connections` | 22 connections / 9 reusable / 8 prod | 6-facet filters; credentials masked by default with audited reveal/copy |
| **Resource Center** `#/resource-locator` | 15 resources / 258 physical members / 9/9 sources | 3-tier unified search; schema drift badges with live comparison |
| **Config Center** `#/config-center` | 3 namespaces / 7 configs / 3 groups | Namespace & group switcher; CodeMirror 6 viewer + cross-env AST diff |
| **Platform Links** `#/platform-links` | 9 links / 4 groups / 5 encrypted credentials | Encrypted portal links with cross-jumps to connections, resources & MCP |
| **Sources & Rules** `#/sources` | 4 sources / 9 rules / 8 match fields / P10–P40 | Live copyable declarative YAML match contract on the right pane |
| **Integration Pipeline** `#/pipeline` | 22 instances · 5-stage health attribution | Instance → namespace → connection → probe → resource dots with gap filters |

### Interaction constitution & keyboard shortcuts

1. **Single-source components**: tables, drawers, search inputs, semantic tags, readout bands, and command palette share one implementation across all seven pages.
2. **Dual-theme WCAG 2.1 AA contrast gate**: every text token and semantic badge passes `>= 4.5:1` contrast (Playwright **WCAG 2.1 AA 42/42**).
3. **Cross-viewport reachability gate**: **240/240** assertions across 12 routes × 4 viewports × 5 geometry checks (zero overflow, zero clipping, reachable first rows).
4. **Honest attribution**: errors, denied permissions, and partial source failures never disguise themselves as empty states.

| Shortcut | Action |
|---|---|
| `Ctrl / ⌘ + K` | Open global command palette across connections, resources, configs & routes |
| `/` | Focus primary search input on Connection Center, Resource Center, or Platform Links |
| `Esc` | Close active drawer, modal, or palette and flush pending search debounce |
| `← / → / Home / End` | Accessible roving-tabindex switching across tabs and workbenches |

Visual review covers seven pages × three viewports × light & dark (**42 screenshots** total; see [docs/DESIGN-SYSTEM.md](docs/DESIGN-SYSTEM.md)):

```bash
cd infrastructure-spring-boot-starter/console
npm run build && npm run preview      # http://127.0.0.1:8899/index.html#/connections
APP_URL=http://127.0.0.1:8899/index.html npm run design-review
npm run design-review:sheet           # Contact sheet + per-capture geometry assertions
```

---

## 🛳️ Who it is for & non-goals

### Who it is for

| Your team | What spring-starter-integration-platform delivers |
|---|---|
| **Engineering / SRE teams exposing infra safely to AI Agents** | One-hop `infra_diagnose`, strict Draft 2020-12 zero nulls, `-51.9%` compact wire mode, hard production write/delete ban & 3-OS stdio binaries |
| **Java 21 / Spring Boot 3.4 platform teams** | Embed the control plane as a slim starter sharing host auth, menus, routes & audit — no separate portal to maintain |
| **Teams wrangling multi-env Nacos, DB, MQ & ES sprawl** | Unified connection discovery, 15.2ms PG 16 catalog, cross-env config AST diff & schema drift tracking |

### Non-goals

| It IS | It is NOT |
|---|---|
| An embeddable Spring Boot control plane & AI-native MCP gateway for connections, configs & resources | A replacement for Nacos or cloud provider consoles for general production mutation/deployments |
| A fail-closed read-only AI diagnostic data plane | An agent proxy that mutates production configs, drops tables, or dumps plaintext passwords |
| A slim library (`BOOT-INF=0`) inheriting public Spring Boot parent from Maven Central | A company-specific internal portal with hardcoded domains or proprietary dependencies |

---

## ⚡ 5-minute setup

### Option A: Embed in an existing Spring Boot 3.4 host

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
    @Override public InfraUser currentUser() { /* return null when unauthenticated */ }
    @Override public InfraUser authenticateToken(String token) { /* called per WS frame — keep fast */ }
}
```

```yaml
infrastructure:
  enabled: true
  mcp:
    enabled: true
    path: /mcp                               # customizable (e.g. /infra-mcp) when coexisting with other MCP starters
  sources:
    - sourceKey: nacos-qa
      providerType: NACOS
      environment: qa
```

Permit `/infrastructure-console/**`, `/ws/infrastructure`, and `/mcp` in host security, and grant the **13 `infra:*`** permissions to operator roles (minimal Connection Center view needs 4; missing permissions render clean denied views rather than errors):

- Connections: `infra:connection:view`, `infra:connection:config`, `infra:connection:refresh`, `infra:connection:export-production`
- Resource catalog: `infra:resource-locator:view`, `infra:resource-locator:config`, `infra:resource-locator:refresh`
- Config center: `infra:config:view`, `infra:config:write`
- MCP governance: `infra:mcp:overview`, `infra:mcp:key:issue`, `infra:mcp:key:revoke`, `infra:mcp:key:manage-all`

### Option B: 60-second zero-dependency local demo (embedded H2)

No external PostgreSQL or Nacos needed — [`infrastructure-demo-host`](infrastructure-demo-host/README.md) boots the full backend, 7-page console, and `/mcp` endpoint locally:

```bash
cd infrastructure-spring-boot-starter
mvn clean install -DskipTests
cd ../infrastructure-demo-host
mvn spring-boot:run                   # Open http://127.0.0.1:18080/infrastructure-console/index.html#/mcp
```

### Option C: Let an AI Agent wire and verify everything

Paste the contract block in **[AGENT_SETUP.md](AGENT_SETUP.md)** into your AI coding assistant to execute Step 0–6 automatically (boot or embed, safe client merge with backup, live `tools/list` / `prompts/list` / `infra_diagnose` verification, and rollback steps).

> Full walkthrough (including prerequisites & troubleshooting) is in **[docs/QUICKSTART.md](docs/QUICKSTART.md)**; custom providers & declarative match rules are in **[docs/SPI-CONTRACT.md](docs/SPI-CONTRACT.md)**.

---

## 📦 Starter index & supply-chain assets

| Directory | Maven coordinates | Status |
|---|---|---|
| [infrastructure-spring-boot-starter](infrastructure-spring-boot-starter/) | `io.github.dengmeiluan.infra:infrastructure-spring-boot-starter:3.0.0.RELEASE` | Active |
| [infrastructure-demo-host](infrastructure-demo-host/) | Embedded-H2 zero-dependency local demo host | Active |

**Repository layout**: Sibling directories with no root aggregator POM. Each module inherits directly from `org.springframework.boot:spring-boot-starter-parent` on Maven Central. Publishing defaults to GitHub Packages and can be redirected to any Maven repository via `-Ddeploy.repository.*`.

Every rolling release on [GitHub Releases](https://github.com/dengmeiluan/spring-starter-integration-platform/releases) ships complete supply-chain artifacts:
- `infrastructure-spring-boot-starter-3.0.0.RELEASE.jar` (slim library `BOOT-INF=0` with embedded console)
- `infrastructure-spring-boot-starter-3.0.0.RELEASE-sources.jar` & `-javadoc.jar`
- `infrastructure-spring-boot-starter-sbom.json` (CycloneDX 1.6 SBOM)
- `infra-mcp-windows-x64.exe` · `infra-mcp-linux-x64` · `infra-mcp-darwin-arm64` (3-OS zero-dependency stdio bridges)
- `SHA256SUMS` (SHA-256 checksums for every release asset)

<details>
<summary><b>Release history</b> (click to inspect milestones & real-world fixes)</summary>

| Version | Highlights |
|---|---|
| 1.0.5–1.0.15 | Resource DDL / Topic / ES mapping inspection, layered error codes, table-to-connection jumps |
| 1.0.17 | PostgreSQL storage backend (<200ms arbitrary substring search across 870k rows) |
| **2.0.0** | **PolarDB `pg_search` BM25 search engine** — startup fail-fast probe & server-side pagination (`CREATE EXTENSION pg_search`) |
| 2.0.2–2.0.5 | Source registry permission pushdown (fixing 8.6s cold start), isolated PG transaction manager & MyBatis `BoundSql` contract tests |
| 2.0.99–2.0.100 | Open-source package/coordinate migration, public parent POM, Config Center, MCP production write ban & bean namespacing |
| **3.0.0.RELEASE** | **Current rolling initial release**: Java 21 + Spring Boot 3.4.13 + Jakarta EE 10 + Flyway 10; OSS library modernization; PG 16 `V28–V35` unification (15.2ms covering index); AI-native MCP control plane (13 tools / 76 actions / 14 SRE prompts / 6 resources, one-hop `infra_diagnose`, `-51.9%` `X-MCP-Compact-Text`, 4-tier `meta` fallback, per-item batch quota, 2s async cancellation); React 19 / Ant Design 6 Control Plane v4; flagship Pages site + 11 real captures (4 MCP) + 5 blueprints + `AGENT_SETUP.md` + full supply-chain release |

</details>

---

## ❓ FAQ

### Startup fails with missing `InfrastructureSecurityContext` SPI bean

Intentional **fail-fast** protection so endpoints never boot unprotected. Either register an `InfrastructureSecurityContext` bean (see [docs/QUICKSTART.md](docs/QUICKSTART.md)) or explicitly set `infrastructure.enabled=false`.

### Endpoints return 404 without errors in logs

Usually one of two causes:
1. `infrastructure.enabled` is explicitly set to `false`;
2. Host Spring Security blocks `/infrastructure-console/**`, `/ws/infrastructure`, or `/mcp`.

### Endpoints return 200, but the UI shows "feature disabled"

Fail-closed allow-list behavior: empty `regions` / `instances` refuse service until configured.

### Startup fails reporting missing `pg_search` extension

Production search requires PolarDB `pg_search` BM25 (`CREATE EXTENSION pg_search;`, plus `CREATE EXTENSION pg_trgm;` if needed) before running Flyway migrations.

### Export confirmation tokens or async MCP tasks fail across instances

Multi-instance deployments using the default in-process `InfrastructureCache` cannot share tokens or async task state. Supply a Redis-backed `InfrastructureCache` bean.

### Console returns 404 even though static assets exist in the JAR

Host security filters static paths or the context path is wrong. Use `{ctx}/infrastructure-console/index.html#/...`.

### Audit table stays empty

The host has not provided an `InfrastructureAuditLogger` bean and fell back to the no-op logger (logged as a startup WARN). Production hosts should provide a persistent implementation.

### Can the production write ban be disabled?

No. It is a hard fail-closed invariant — no property allows MCP writes or deletes against production. Only `dev`, `qa`, `uat`, `test`, `testing`, and `sit` count as non-production; **everything else is treated as production**.

### What if my host already embeds another MCP starter on `/mcp`?

Set a custom `infrastructure.mcp.path` (for example `/infra-mcp`) and permit it in host security. All MCP beans carry the `infrastructure` prefix to avoid Spring bean collisions.

### Can I use only the REST API and MCP without the embedded UI?

Yes. The console is static assets inside the JAR — omit linking it and call the REST API or `/mcp` directly per [docs/SPI-CONTRACT.md](docs/SPI-CONTRACT.md) and [docs/MCP.md](docs/MCP.md).

---

## 🛠 Build, preflight & verification

```bash
cd infrastructure-spring-boot-starter
mvn clean test                         # 5,570+ backend tests (surefire parallel)
mvn clean package                      # Full slim JAR build with embedded console
cd console && npm test                 # 2,630+ console contract tests (Node >= 22.6)
cd ../mcp && npm test                  # MCP contract & client installer tests (54/54)
```

Run the local CI preflight mirroring **all eight `ci.yml` jobs** before pushing:

```bash
cd infrastructure-spring-boot-starter/console
npm run preflight:ci          # Full 8-job preflight including backend
npm run preflight:ci:fast     # Fast 7-job preflight skipping Maven backend
npm run build:demo && npm run verify:landing   # Assemble site + /demo/ across 5 viewports
```

> **Honest verification boundaries**: See **[docs/VERIFICATION-GAPS.md](docs/VERIFICATION-GAPS.md)** for the four categories not covered by CI and their indirect evidence, and **[docs/QUALITY-CHECKLIST.md](docs/QUALITY-CHECKLIST.md)** before modifying code.

---

## 🗺️ Roadmap

- [x] **Phase 1 · Multi-source connections & catalog**: 8 infrastructure families with read-only probes, priority deduplication & PG 16 BM25 unified search.
- [x] **Phase 2 · Config Center & zero-plaintext shield**: Multi-namespace viewer, cross-env AST diff, masked credentials & `McpProductionGuard`.
- [x] **Phase 3 · Modern runtime & AI-native MCP (`3.0.0.RELEASE`)**: Java 21 + Spring Boot 3.4.13, PG 16 `V28–V35` (15.2ms covering index), 13 tools / 76 actions / 14 SRE prompts / 6 resources, one-hop `infra_diagnose` & `-51.9%` compact text.
- [x] **Phase 4 · Flagship open-source closed loop**: GitHub Pages showcase + 7-page zero-backend demo + 11 real captures (4 MCP) + 5 architectural blueprints + `AGENT_SETUP.md` + GitHub Packages / SBOM / 3-OS MCP EXEs.
- [ ] **Phase 5 · Community ecosystem**: Additional cloud provider samples (AWS / GCP / Huawei Cloud), Kubernetes Service/ConfigMap discovery adapter & Helm / Compose templates.

---

## 📚 Documentation map

**Start with [docs/README.md](docs/README.md)** (grouped by integrator, MCP user & contributor).

- [AGENT_SETUP.md](AGENT_SETUP.md) — AI Agent one-shot setup, 33+ client config merge & live protocol verification contract
- [docs/MCP.md](docs/MCP.md) — AI-native MCP protocol, 13 tools / 76 actions / 14 prompts, compact mode & 33+ clients
- [docs/QUICKSTART.md](docs/QUICKSTART.md) — 5-minute host integration guide
- [docs/SPI-CONTRACT.md](docs/SPI-CONTRACT.md) — Custom providers & declarative match rules
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) / [docs/DESIGN-SYSTEM.md](docs/DESIGN-SYSTEM.md) / [docs/releasing.md](docs/releasing.md) / [docs/VERIFICATION-GAPS.md](docs/VERIFICATION-GAPS.md) — Evergreen architecture, design system, release workflow & verification boundaries

---

## 🤝 Contributing

> **If this turned 6-hop AI infra troubleshooting into 1 hop, saved you from building another ops portal, or let you wire production infra safely into Claude Code / Cursor / Codex — please give it a Star ⭐** and share the [live demo](https://dengmeiluan.github.io/spring-starter-integration-platform/) with your platform team.

Issues, PRs, new `ConnectionProvider` / `ResourceScanner` adapters, and documentation improvements are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) first — it captures the real pitfalls and invariants of this codebase. See also [CONTRIBUTORS.md](CONTRIBUTORS.md), [SECURITY.md](SECURITY.md), [GOVERNANCE.md](GOVERNANCE.md), and [SUPPORT.md](SUPPORT.md).

Three rules worth reading upfront:
1. **No root aggregator POM by design** — run `mvn` inside each sibling starter directory;
2. **Keep `repackage` disabled (`BOOT-INF=0`)** on the starter library JAR so hosts can resolve classes;
3. **Read [CONTRIBUTING §8](CONTRIBUTING.md#8-前端结构债三类问题九条纪律)** on why green checks alone never substitute for real visual evidence.

---

## 📄 License

[Apache-2.0](LICENSE)

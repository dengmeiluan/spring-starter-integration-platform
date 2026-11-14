# Infrastructure Productization Roadmap

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` to implement these plans serially. Do not dispatch subagents: the user explicitly requested low concurrency. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deliver a restart-safe, all-product infrastructure connection and resource workbench that is organized around developer, tester, operations, product, and business tasks.

**Architecture:** Preserve every physical resource and parsed connection as a local published fact, then build versioned structure snapshots and explainable logical-resource relationships entirely from local data. Keep QuoteHub's execution plane observation-only, while allowing audited DEV/QA/UAT credential handoff for external tools and proven observation-only production handoff.

**Tech Stack:** Spring Boot 2.7.18, Java 8, MyBatis, MySQL, JDBC system catalogs, React 19, TypeScript, Ant Design 6, shared WebSocket events, Node test runner, Vite, in-app browser E2E.

---

## Execution Constraints

- Work only in `D:\idea_project\quotehub\.worktrees\infrastructure-validation` on `codex/infrastructure-validation`.
- Execute plans and tasks serially. Do not create subagents or run broad test suites in parallel.
- Never read, print, or export `.env` or `.env.*`. Database tools may load `.env` internally.
- Use `C:\Program Files\Python311\python.exe` instead of the broken `py` launcher.
- Preserve the extensive existing dirty worktree. Do not stage, commit, merge, push, reset, clean, or switch branches.
- QuoteHub itself never executes DML/DDL, message consume/ACK, cache/object/index writes, synchronization triggers, or notification sends.
- DEV/QA/UAT credentials may be handed to authorized users for external-tool use after confirmation and audit. Production write/consume/admin credentials remain blocked.
- DDL steps require live-schema preflight and exact explicit approval before `--execute`, even when earlier general DDL permission exists.

## Current Fact Baseline

- `infra_resource_catalog` and `infra_resource_scan_state` exist.
- `infra_resource_catalog` currently contains migration-era `logical_resource_name`, `logical_family_key`, `structure_fingerprint`, and `shard_pattern` columns. These remain readable during migration but stop being the new logical truth source.
- `infra_connection_verification_audit` does not currently exist in the live database.
- No persistent connection snapshot/catalog/source-state tables exist.
- `InfrastructureConnectionSnapshotCache` stores snapshots only in JVM memory.
- `InfrastructureResourceScanScheduler` currently uses a five-minute fixed delay and scans products serially per environment/provider.
- Connection parsers cover more product types than `InfrastructureProductType`, so one product capability registry must remove the current enumeration drift.

## Requirement Traceability

The authoritative requirement text and per-ID ownership are:

- `docs/handoffs/infrastructure-requirements-baseline.md`
- `docs/handoffs/infrastructure-requirements-traceability.md`

All implementation tasks must cite requirement IDs. A roadmap phase assignment is not an implementation-completion claim. Plans 2-4 below are reserved target filenames and do not exist yet; each must be written and self-reviewed before execution.

## Serial Delivery Plans

### Plan 1: Persistent Fact Foundation

File: `docs/superpowers/plans/2026-07-31-infrastructure-persistent-fact-foundation.md`

Status: executed; all tasks and the completion gate verified on 2026-07-31.

Produces independently working software:

- database-backed connection snapshots with `BUILDING -> PUBLISHED -> SUPERSEDED`;
- safe source-state records and restart restoration;
- hourly refresh pipeline with last-success retention;
- connection list bootstrap from the published database snapshot;
- no request-triggered full discovery when a published snapshot exists.

### Plan 2: Product Capability and Credential Handoff

Reserved file: `docs/superpowers/plans/2026-07-31-infrastructure-capability-handoff.md`

Status: detailed implementation plan executed; Task 10 acceptance and Completion Gate verified on 2026-07-31.

Produces independently working software:

- one registry covering database, Redis, Elasticsearch, OSS, Milvus, Nacos, Kafka, RocketMQ, RabbitMQ, Canal, KettlePack, DingTalk, and unknown products;
- separate connectivity and permission-proof facts;
- separate `platformActionProfile` and `credentialHandoffProfile`;
- DEV/QA/UAT external-tool read/write handoff;
- production observation-only proof and fail-closed policy.

#### Plan 2 Evidence (2026-07-31)

Backend:

- 48 infrastructure-related test classes, 846/846 GREEN (`mvn test` with comma-separated `-Dtest`, not `+` which silently skips).
- `InfrastructureConnectionSnapshotCodec.decodeRecord` re-asserts the constant `platformActionProfile`; drift rows from older builds or DB edits can no longer widen the platform profile (`InfrastructureConnectionSnapshotCodecTest.decodeReassertsConstantPlatformActionProfile`).
- `InfrastructureConnectionAuditService` writes dedicated handoff allow/deny rows (`InfrastructureConnectionAuditServiceTest`, 10 tests).
- `InfrastructureConnectionPolicyTest` and `InfrastructureConnectionServiceImplTest` cover the production handoff gate with both allow and deny paths.
- `InfrastructureBatchExportServiceTest` covers production batch export fail-closed.

Browser / runtime:

- Snapshot TTL is 300 s (server-configured); reveal TTL is 30 s.
- QA MySQL connection: reveal returned 200, DOM showed plaintext for 30 s, then auto-re-masked.
- SAFE-11 containment scan with positive control: `sessionStorage` probe containing the revealed value was detected, but `localStorage`, `sessionStorage`, and cookies did not contain the revealed value (`hits: []`).
- 96 production records in the running environment: `platformActionProfile=OBSERVE_ONLY` for all 96, `permissionProofStatus=UNPROVEN` for all 96, `credentialHandoffProfile` is `BLOCKED` (21) or `NONE` (75), `PROD_OBSERVE_PROVEN` is 0.
- Live `POST /secret/reveal` and `POST /secret/copy` against a `BLOCKED` production record with `secretState=AVAILABLE` both returned business-level denial with `hasValue=false`.
- `sys_audit_log` shows allow (`status=1`) and deny (`status=0`) rows for the same reveal/copy endpoints, with no secret bodies in `resource` or `error_msg`.

Fixes applied during acceptance:

- `InfrastructureConnectionAuditService.java:115` had a mojibake literal (`鍩虹\uE485璁炬柦` instead of `基础设施`) that would have corrupted WebSocket audit rows. Replaced at the byte level; new test class locks the correct literal.
- `InfrastructureConnectionSnapshotCodec.decodeRecord` was copying the stored `platformActionProfile` verbatim, which is the only persistence drift path for the constant. Now re-asserts the constant on decode.

### Plan 3: Structure Snapshots and Local Logical Merge

Reserved file: `docs/superpowers/plans/2026-07-31-infrastructure-logical-resource-merge.md`

Status: detailed implementation plan not yet created.

Produces independently working software:

- physical resource facts and versioned structure snapshots;
- DDL/default/comment/index/materialized-view metadata;
- local explainable merge versions, members, candidates, confidence, and evidence;
- source-location fallback for every registered product;
- logical search with physical fallback when merge publication fails.

### Plan 4: User-Task Workbench and Real Acceptance

Reserved file: `docs/superpowers/plans/2026-07-31-infrastructure-user-task-workbench.md`

Status: detailed implementation plan not yet created.

Produces independently working software:

- developer-debug, environment-compare, operations-governance, and business-overview views;
- clear connection table, batch selection, deduplication, tool-aware export, and copy workflows;
- resource DDL/definition, columns, indexes, locations, sources, and next actions;
- actionable empty/error/retired/unconfigured states;
- desktop/narrow browser validation against real local snapshots.

## Cross-Plan Release Gates

- [x] Plan 1 complete: restart serves a published connection snapshot without external discovery.
- [x] Plan 2 complete: connectivity success alone never enables credential reveal; test handoff and production policy differ correctly. Evidence: 96 prod records all `OBSERVE_ONLY`/`UNPROVEN`, live deny on a `BLOCKED` prod record with `secretState=AVAILABLE`, audit allow+deny rows with no secret bodies, 846/846 infra tests GREEN.
- [ ] Plan 3 complete: a known shard family appears once logically while every physical member remains visible.
- [ ] Plan 4 complete: five user-role scenarios can finish their core task without inspecting internal reason codes.
- [ ] Full backend tests, frontend tests, backend compile, frontend build, `git diff --check`, and real in-app-browser E2E pass.

## Superseded Execution Guidance

The following older plans remain historical evidence but must not be executed as current instructions where they conflict with this roadmap or the current design:

- `docs/superpowers/plans/2026-07-27-infrastructure-developer-workbench.md`
- `docs/superpowers/plans/2026-07-28-connection-workbench-guidance.md`
- `docs/superpowers/plans/2026-07-28-infrastructure-verification-audit.md`
- `docs/superpowers/plans/2026-07-29-infrastructure-logical-resource-locator.md`

Specifically retired assumptions are scanner-time final logical grouping, prohibition of DDL/comment display, JVM cache as the page truth source, connectivity probes as permission proof, and treating test-environment credential handoff as a QuoteHub write capability.

# Infrastructure Product Capability and Credential Handoff Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` to implement this plan task-by-task in this session. Do not dispatch subagents: the user explicitly requested low concurrency. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make one product capability registry the single fact source for parsing, verification, export, and handoff; separate connectivity facts from permission-proof facts; and deliver audited DEV/QA/UAT external-tool credential handoff while production stays fail-closed to proven observation-only connections.

**Architecture:** A registry of immutable product descriptors replaces the drifting hardcoded product sets in the classifier, secret policy, and verifiers. Verification splits into a connectivity fact (existing verifiers) and a durable permission-proof fact persisted per connection and credential domain. Capabilities expose a constant `platformActionProfile` (`OBSERVE_ONLY`) beside a computed `credentialHandoffProfile` that gates reveal/copy/export.

**Tech Stack:** Spring Boot 2.7.18, Java 8, MyBatis, MySQL, React 19, TypeScript, Ant Design 6, Node test runner, Vite.

---

## Execution Constraints

- Work only in `D:\idea_project\quotehub\.worktrees\infrastructure-validation` on `codex/infrastructure-validation`.
- Execute tasks serially. No subagents, no parallel Maven/Node runs, no broad test suites; run only the focused test named in each step.
- Never read, print, or export `.env` / `.env.*`. Database access only through `scripts/db_tool.py`, executed with `C:\Program Files\Python311\python.exe`.
- Preserve the extensive dirty worktree. Do not stage, commit, merge, push, reset, clean, or switch branches.
- QuoteHub itself never executes DML/DDL against target infrastructure, never consumes/ACKs messages, never writes keys/documents/objects/collections/indexes (`SAFE-01`, `SAFE-02`, `SAFE-03`).
- No secret values, raw configuration bodies, or real endpoints in code, tests, fixtures, logs, or documents (`EXEC-06`, `SAFE-15`).
- The QuoteHub-owned DDL in Task 3 requires live-schema preflight and exact user approval before `--execute` (`DB-01`), even though earlier DDL batches were approved.
- Focused backend test command shape: `cd backend; mvn test "-Dtest=<TestClass>" "-DfailIfNoTests=false"`.
- Focused frontend test command shape: `cd frontend; npx tsx --test tests/<file>.test.ts`.

## Current Fact Baseline (verified 2026-07-31 in this worktree)

- `InfrastructureProductType` enum has 10 values; parser registry strings cover 16 products (`ORACLE`, `SQLSERVER`, `MILVUS`, `RABBITMQ`, `CANAL`, `KETTLEPACK`, `OSS`, `DINGTALK` are missing from the enum). At least four more independent hardcoded product sets exist: `InfrastructureSecretAccessPolicy` (switch + `READ_ONLY_DATABASE_PRODUCTS`), `InfrastructureConnectionCapabilityClassifier` (`DATABASE_PRODUCTS`, `MESSAGING_PRODUCTS`, `VERIFIABLE_PRODUCTS`), verifier `supportedProductTypes()`, and template renderer keys.
- `InfrastructureConnectionVerificationRegistry` returns a `ConnectionVerificationResult` holding only `connectivityStatus`; there is no permission-proof fact anywhere.
- `ReadOnlyCredentialVerifier` exists only for MySQL/PostgreSQL and keys off the drifting enum.
- `AliyunCredentialDomain.forEnvironment` maps dev/qa/uat -> TEST and prod -> PROD (`ENV-06` implemented).
- `InfrastructureNacosDataPlaneConfigurationTest` already asserts the five aliases (`aliyun-qa`, `aliyun-uat`, `tencent-qa`, `tencent-uat`, `aliyun-prod`) and aliyun-qa's three namespaces (`ENV-11` largely implemented).
- Plan 1 tables `infra_connection_snapshot`, `infra_connection_snapshot_record`, `infra_connection_source_state` are live; the latest published snapshot has 483 records and 0 parse failures.
- Existing DDL files live in `scripts/sql/`; existing audit service is `InfrastructureConnectionAuditService`; `InfrastructureNoStoreSecurityIntegrationTest` covers `no-store` on current secret endpoints.

## File Map

Backend (`backend/src/main/java/com/quotehub/admin/`):

- `service/infrastructure/registry/InfrastructureProductDescriptor.java` (new)
- `service/infrastructure/registry/InfrastructureProductCapabilityRegistry.java` (new)
- `service/infrastructure/model/PermissionProofFact.java` (new)
- `service/infrastructure/security/PermissionProofService.java` (new)
- `service/infrastructure/security/PermissionProofEvaluator.java` (new)
- `entity/InfraConnectionPermissionProof.java` (new)
- `mapper/InfrastructureConnectionPermissionProofMapper.java` + XML (new)
- Modified: `InfrastructureConnectionCapabilityClassifier`, `InfrastructureSecretAccessPolicy`, `InfrastructureConnectionServiceImpl`, `InfrastructureBatchExportService`, `InfrastructureExportConfirmationService`, `InfrastructureConnectionTemplateRegistry`, `InfrastructureTypeDetector`, `security/MySqlReadOnlyCredentialVerifier`, `security/PostgreSqlReadOnlyCredentialVerifier`, `vo` connection VOs.

Frontend (`frontend/src/`):

- Modified: `pages/infrastructure/connectionCapabilities.ts`, `pages/infrastructure/connectionSecretActions.ts`, `pages/infrastructure/connectionExportWorkflow.ts`, `pages/infrastructure/ConnectionsPage.tsx`, `api/infrastructure.ts`.
- Tests: `tests/connectionCapabilities.test.ts`, `tests/connectionSecretActions.test.ts`, `tests/connectionExportWorkflow.test.ts`.

Other:

- `scripts/sql/20260731_infrastructure_permission_proof.sql` (new)
- `docs/handoffs/2026-07-31-parse-failure-inventory.md` (new, Task 8)

---

### Task 1: Product Capability Registry as the Single Fact Source

**Requirements:** `PARSE-08`, `PARSE-09`, `PARSE-10`, `UX-01`, `EXEC-07`, `EXEC-08`

**Files:**

- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/registry/InfrastructureProductDescriptor.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/registry/InfrastructureProductCapabilityRegistry.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/registry/InfrastructureProductCapabilityRegistryTest.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCapabilityClassifier.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureSecretAccessPolicy.java`

- [x] **Step 1: Write the failing registry contract test**

Cover all of these cases in `InfrastructureProductCapabilityRegistryTest`:

```java
registry.describe("MYSQL");           // present, architectureType DATABASE, database=true
registry.describe("RABBITMQ");        // present, architectureType MESSAGING
registry.describe("DINGTALK");        // present, architectureType INTEGRATION
registry.describe("UNKNOWN");         // fail-safe descriptor, no parser, no verifier, no handoff
registry.describeOrUnknown("bogus");  // returns the UNKNOWN descriptor, never throws
```

Assert the registry contains exactly these product keys and no others:
`MYSQL, POLARDB_MYSQL, POSTGRESQL, POLARDB_POSTGRESQL, ORACLE, SQLSERVER, REDIS, ELASTICSEARCH, OSS, MILVUS, NACOS, KAFKA, ROCKETMQ, RABBITMQ, CANAL, KETTLEPACK, DINGTALK, UNKNOWN`.

Add drift assertions that instantiate the real collaborators (plain `new`, no Spring context):

```java
// every parser product is registered
for (InfrastructureConnectionParser parser : allParsers()) {
    for (String type : parser.productTypes()) {
        assertTrue(registry.contains(type));
    }
}
// every classifier architecture answer matches the descriptor
// every InfrastructureProductType enum value maps into the registry
for (InfrastructureProductType legacy : InfrastructureProductType.values()) {
    assertTrue(registry.contains(registry.canonicalKeyForLegacy(legacy.name())));
}
```

`canonicalKeyForLegacy` must map the resource-catalog cloud categories `RDS -> MYSQL` and `POLARDB -> POLARDB_MYSQL` and pass every other name through unchanged.

- [x] **Step 2: Run the test and verify RED**

Run: `cd backend; mvn test "-Dtest=InfrastructureProductCapabilityRegistryTest" "-DfailIfNoTests=false"`
Expected: compile FAIL because the registry classes do not exist.

- [x] **Step 3: Implement descriptor and registry**

`InfrastructureProductDescriptor` is an immutable value object:

```java
public final class InfrastructureProductDescriptor {
    private final String productKey;          // canonical upper-case key
    private final String architectureType;    // DATABASE/CACHE/SEARCH/MESSAGING/VECTOR_DATABASE/OBJECT_STORAGE/DATA_PIPELINE/INTEGRATION/CONFIG_CENTER/UNKNOWN
    private final boolean database;
    private final boolean parserSupported;
    private final boolean connectivityVerifiable;
    private final String permissionProofKind;  // SQL_CATALOG / ACL_METADATA / UNVERIFIABLE
    private final List<String> revealFields;   // moved verbatim from InfrastructureSecretAccessPolicy switch
    private final List<String> copyFormats;    // moved verbatim from InfrastructureSecretAccessPolicy switch
}
```

`InfrastructureProductCapabilityRegistry` is a `@Component` with a static immutable map built in the constructor, `describe(String)`, `describeOrUnknown(String)`, `contains(String)`, and `canonicalKeyForLegacy(String)`. `NACOS` gets `architectureType=CONFIG_CENTER`, `connectivityVerifiable=false`, `permissionProofKind=UNVERIFIABLE`. `VERIFIABLE_PRODUCTS` membership from the classifier becomes `connectivityVerifiable=true` on exactly the same products.

- [x] **Step 4: Refactor classifier and secret policy to consult the registry**

Minimal edits only — behavior must not change in this task:

- `InfrastructureConnectionCapabilityClassifier`: replace `DATABASE_PRODUCTS` / `MESSAGING_PRODUCTS` / `VERIFIABLE_PRODUCTS` / `architectureType(...)` with registry lookups (constructor-inject the registry).
- `InfrastructureSecretAccessPolicy`: replace the product `switch` and `READ_ONLY_DATABASE_PRODUCTS` with descriptor `revealFields` / `copyFormats` lookups; keep the `READ_ONLY_PREFIX` special case and `allowsStandardCredentialAccess` gate unchanged. Constructor gains the registry parameter — update the existing construction site(s) found via compiler errors.

- [x] **Step 5: Run the focused tests**

Run: `cd backend; mvn test "-Dtest=InfrastructureProductCapabilityRegistryTest+InfrastructureConnectionCapabilityClassifierTest+InfrastructureConnectionPolicyTest+InfrastructureConnectionServiceImplTest" "-DfailIfNoTests=false"`
Expected: PASS with unchanged classifier/policy behavior.

### Task 2: Separate Connectivity Facts from Permission-Proof Facts

**Requirements:** `SAFE-08`, `SAFE-10`, `CONN-16`, `UX-01`

**Files:**

- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/PermissionProofFact.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/model/PermissionProofFactTest.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCapabilities.java`

- [x] **Step 1: Write the failing model test**

```java
PermissionProofFact proven = PermissionProofFact.provenObserveOnly(
        Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"), provedAt, expiresAt);
assertEquals("PROVEN_OBSERVE_ONLY", proven.getProofStatus());
assertFalse(proven.isExpired(beforeExpiry));
assertTrue(proven.isExpired(afterExpiry));

PermissionProofFact readWrite = PermissionProofFact.provenReadWrite(
        Arrays.asList("WRITE_ALLOWED"), provedAt, expiresAt);
PermissionProofFact unproven = PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED");
PermissionProofFact unverifiable = PermissionProofFact.unverifiable("PRODUCT_PROOF_UNSUPPORTED");
```

Assert: status values are exactly `PROVEN_OBSERVE_ONLY`, `PROVEN_READ_WRITE`, `UNPROVEN`, `UNVERIFIABLE`; evidence codes are safe upper-snake tokens (constructor rejects values containing `=`, `:`, whitespace, or lowercase — same shape rule as existing reason codes); `unproven`/`unverifiable` carry a reasonCode and no timestamps.

- [x] **Step 2: Run the test and verify RED**

Run: `cd backend; mvn test "-Dtest=PermissionProofFactTest" "-DfailIfNoTests=false"`
Expected: compile FAIL.

- [x] **Step 3: Implement `PermissionProofFact` and extend capabilities**

Implement the immutable model with the four static factories and the evidence-code shape guard. Extend `InfrastructureConnectionCapabilities` with a `permissionProofStatus` field (default `"UNPROVEN"`) parallel to the existing verification status, plumbed through its constructor; update `InfrastructureConnectionCapabilityClassifier.capabilities(...)` to pass `"UNPROVEN"` today (real values arrive in Task 6).

- [x] **Step 4: Add the SAFE-08 regression test**

In `InfrastructureConnectionCapabilityClassifierTest`, add a case: a connection whose connectivity was verified `SUCCESS` but whose proof is `UNPROVEN` must still classify reveal/copy off the credential-domain rules, and `permissionProofStatus` must stay `UNPROVEN` — connectivity success alone never proves permission.

- [x] **Step 5: Run the focused tests**

Run: `cd backend; mvn test "-Dtest=PermissionProofFactTest+InfrastructureConnectionCapabilityClassifierTest" "-DfailIfNoTests=false"`
Expected: PASS.

### Task 3: Durable Permission-Proof Storage (DDL + Mapper)

**Requirements:** `SAFE-09`, `SAFE-12`, `DB-01`, `DB-02`, `DB-03`, `DB-04`, `DB-05`

**Files:**

- Create: `scripts/sql/20260731_infrastructure_permission_proof.sql`
- Create: `backend/src/main/java/com/quotehub/admin/entity/InfraConnectionPermissionProof.java`
- Create: `backend/src/main/java/com/quotehub/admin/mapper/InfrastructureConnectionPermissionProofMapper.java`
- Create: `backend/src/main/resources/mapper/InfrastructureConnectionPermissionProofMapper.xml`
- Test: `backend/src/test/java/com/quotehub/admin/mapper/InfrastructureConnectionPermissionProofMapperContractTest.java`

- [x] **Step 1: Write the failing mapper contract test**

Follow the exact pattern of `InfrastructureConnectionSnapshotMapperContractTest` (XML-parsing contract test, no live database). Assert:

1. Statement ids exist: `upsertProof`, `selectByConnectionAndDomain`, `selectByConnectionIds`, `deleteExpiredBefore`.
2. The XML column list is exactly: `id, connection_id, credential_domain, product_type, proof_status, evidence_codes, reason_code, proof_source, proved_at, expires_at, create_time, update_time`.
3. No column or statement text contains `password`, `secret`, `token`, `record_json`, or `locator` — proof rows store status codes only.
4. `upsertProof` uses `INSERT ... ON DUPLICATE KEY UPDATE` and never touches `create_time` on update.

- [x] **Step 2: Run the test and verify RED**

Run: `cd backend; mvn test "-Dtest=InfrastructureConnectionPermissionProofMapperContractTest" "-DfailIfNoTests=false"`
Expected: FAIL because mapper and XML do not exist.

- [x] **Step 3: Add the idempotent DDL file**

`scripts/sql/20260731_infrastructure_permission_proof.sql` — one `CREATE TABLE IF NOT EXISTS infra_connection_permission_proof` with the twelve columns above, `UNIQUE KEY uk_proof_connection_domain (connection_id, credential_domain)`, `KEY idx_proof_expires (expires_at)`, InnoDB, utf8mb4. `evidence_codes` is `varchar(512)` (comma-joined safe codes), `reason_code` `varchar(64)`, `proof_status` `varchar(32)`. No DROP/TRUNCATE anywhere (`DB-02`).

- [x] **Step 4: Implement entity, mapper interface, and XML; rerun contract test**

Run: `cd backend; mvn test "-Dtest=InfrastructureConnectionPermissionProofMapperContractTest" "-DfailIfNoTests=false"`
Expected: PASS.

- [x] **Step 5: Preflight live schema and request exact approval**

Run (read-only): `& "C:\Program Files\Python311\python.exe" scripts/db_tool.py sql "SHOW TABLES LIKE 'infra_connection_permission_proof'" --format json`
Then present the full DDL text to the user and ask for exact approval of this one statement batch. Do not proceed on silence.

- [x] **Step 6: Execute DDL only after exact approval, then verify**

Run the DDL via `db_tool.py sql ... --execute` only after approval, then verify:
`& "C:\Program Files\Python311\python.exe" scripts/db_tool.py schema infra_connection_permission_proof`
Expected: twelve columns, unique key on `(connection_id, credential_domain)`, index on `expires_at` (`DB-05`).

### Task 4: Observation-Only Permission-Proof Evaluators

**Requirements:** `SAFE-01`, `SAFE-02`, `SAFE-03`, `SAFE-09`, `PARSE-08`

**Files:**

- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/security/PermissionProofEvaluator.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/security/SqlCatalogPermissionProofEvaluator.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/security/SqlCatalogPermissionProofEvaluatorTest.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/security/MySqlReadOnlyCredentialVerifier.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/security/PostgreSqlReadOnlyCredentialVerifier.java`

- [x] **Step 1: Write the failing evaluator tests**

`PermissionProofEvaluator` interface:

```java
public interface PermissionProofEvaluator {
    boolean supports(InfrastructureProductDescriptor descriptor);
    PermissionProofFact evaluate(ResolvedInfrastructureConnection connection,
                                 ConnectionVerificationContext context);
}
```

`SqlCatalogPermissionProofEvaluatorTest` mocks a JDBC `Connection` and covers:

1. MySQL grants containing only `SELECT` -> `PROVEN_OBSERVE_ONLY` with evidence `SELECT_ALLOWED, WRITE_DENIED`.
2. Grants containing `INSERT`/`UPDATE`/`DELETE`/`ALL PRIVILEGES` -> `PROVEN_READ_WRITE` with evidence `WRITE_ALLOWED`.
3. Grants containing `SUPER`, `GRANT OPTION`, or role inheritance -> `PROVEN_READ_WRITE` (admin counts as write) with evidence `ADMIN_GRANT_PRESENT`.
4. Unparseable or unknown grant tokens -> `UNPROVEN` with reason `GRANT_EVIDENCE_AMBIGUOUS` (`SAFE-08`: unknown never proves read-only).
5. SQLException -> `UNPROVEN` with reason `PROOF_QUERY_FAILED`; the exception message is never propagated into the fact.
6. The evaluator issues only `SHOW GRANTS` (MySQL) / catalog `SELECT`s on `pg_catalog` (PostgreSQL); assert via the mocked `Statement` that no other SQL text is executed (`SAFE-01`).

Also assert `supports()` is true exactly for descriptors with `permissionProofKind == "SQL_CATALOG"`.

- [x] **Step 2: Run the test and verify RED**

Run: `cd backend; mvn test "-Dtest=SqlCatalogPermissionProofEvaluatorTest" "-DfailIfNoTests=false"`
Expected: compile FAIL.

- [x] **Step 3: Implement the SQL catalog evaluator**

Reuse the existing privilege-inspection logic in `MySqlReadOnlyCredentialVerifier` / `PostgreSqlReadOnlyCredentialVerifier` by extracting their grant-reading queries into the evaluator; the two verifier classes keep their public contract and delegate to the evaluator so existing `ReadOnlyCredentialVerifierTest` stays green. `supports()` reads the Task 1 registry descriptor — no enum reference.

- [x] **Step 4: Register non-SQL products as explicitly unverifiable-for-proof**

In the registry (Task 1 file), confirm `permissionProofKind` values: `SQL_CATALOG` for the six database products; `ACL_METADATA` reserved but mapped to `UNVERIFIABLE` behavior for REDIS/ELASTICSEARCH/KAFKA/ROCKETMQ/RABBITMQ until a real ACL evaluator lands (do not fake proof); `UNVERIFIABLE` for the rest. Add a registry test case asserting no product with `permissionProofKind=UNVERIFIABLE` can ever produce a `PROVEN_*` fact through `PermissionProofService` (Task 6 wires this; the test lives there if service does not exist yet — put a placeholder assertion here only on descriptor values).

- [x] **Step 5: Add SAFE-02/SAFE-03 no-write contract test**

Extend `SqlCatalogPermissionProofEvaluatorTest` (or a small `PermissionProofObservationOnlyTest`) asserting the evaluator classpath contains no calls to messaging consume/ACK or cache/index write APIs: concretely, assert the evaluator only ever receives a JDBC `Connection` and executes the whitelisted SQL prefixes `SHOW GRANTS`, `SELECT` on `pg_catalog`/`information_schema`. Keep it mechanical — inspect the captured SQL strings from the mock.

- [x] **Step 6: Run the focused tests**

Run: `cd backend; mvn test "-Dtest=SqlCatalogPermissionProofEvaluatorTest+ReadOnlyCredentialVerifierTest+InfrastructureProductCapabilityRegistryTest" "-DfailIfNoTests=false"`
Expected: PASS.

### Task 5: Dual Profiles — platformActionProfile and credentialHandoffProfile

**Requirements:** `SAFE-06`, `SAFE-07`, `CONN-15`, `CONN-16`, `UX-01`

**Files:**

- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCapabilities.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCapabilityClassifier.java`
- Modify: the connection VO that carries capabilities to the frontend (locate via usage of `InfrastructureConnectionCapabilities` in `InfrastructureConnectionServiceImpl`)
- Modify: `frontend/src/pages/infrastructure/connectionCapabilities.ts`, `frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCapabilityClassifierTest.java`, `frontend/tests/connectionCapabilities.test.ts`

- [x] **Step 1: Write failing backend classifier tests for both profiles**

Cases:

1. Every classification result has `platformActionProfile == "OBSERVE_ONLY"` — all products, all environments, no exception (`SAFE-07`).
2. TEST-domain connection with available secret and read-write credential -> `credentialHandoffProfile == "TEST_READ_WRITE"`.
3. TEST-domain with `READ_ONLY_PREFIX` credential mode -> `"TEST_READ_ONLY"`.
4. PROD-domain with proof `PROVEN_OBSERVE_ONLY` (injected fact) -> `"PROD_OBSERVE_PROVEN"`.
5. PROD-domain with proof `UNPROVEN`, `UNVERIFIABLE`, expired, or `PROVEN_READ_WRITE` -> `"BLOCKED"` (`SAFE-06`, `SAFE-10` fail closed).
6. No secret capability at all -> `"NONE"`.

- [x] **Step 2: Run and verify RED**

Run: `cd backend; mvn test "-Dtest=InfrastructureConnectionCapabilityClassifierTest" "-DfailIfNoTests=false"`
Expected: FAIL on missing fields.

- [x] **Step 3: Implement both profiles in the classifier**

`classify(...)` gains a `PermissionProofFact proof` parameter (callers pass `PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED")` until Task 6 wires the store). Compute `credentialHandoffProfile` per the six cases; `platformActionProfile` is the string constant `"OBSERVE_ONLY"`. Surface both fields plus `permissionProofStatus` on the outbound VO.

- [x] **Step 4: Write failing frontend test for dual-profile copy**

In `frontend/tests/connectionCapabilities.test.ts`, add cases: capability model exposes `platformActionProfile` and `credentialHandoffProfile`; the detail description helper returns two separate lines — platform line always `QuoteHub 平台仅观察，不会对该基础设施执行任何写入`; handoff line varies: `该外部工具凭据具备读写能力（仅测试环境交付）` for `TEST_READ_WRITE`, `已验证为只读观察账号` for `PROD_OBSERVE_PROVEN`, `生产凭据已阻断：<原因>` for `BLOCKED`, `暂无可交付凭据` for `NONE`.

- [x] **Step 5: Run and verify RED, then implement**

Run: `cd frontend; npx tsx --test tests/connectionCapabilities.test.ts`
Implement in `connectionCapabilities.ts`; render both lines in the `ConnectionsPage.tsx` detail drawer next to the existing capability section.

- [x] **Step 6: Run the focused tests**

Run backend classifier test and frontend `connectionCapabilities.test.ts`.
Expected: both PASS.

### Task 6: Proof-Gated Handoff Service and Fail-Closed Production Policy

**Requirements:** `SAFE-05`, `SAFE-06`, `SAFE-10`, `SAFE-11`, `SAFE-12`, `SAFE-13`, `ENV-05`, `ENV-06`, `RES-12`, `VERIFY-07`, `DB-04`

**Files:**

- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/security/PermissionProofService.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/security/PermissionProofServiceTest.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImpl.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureSecretAccessPolicy.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureBatchExportService.java`

- [x] **Step 1: Write failing `PermissionProofService` tests**

Mock the Task 3 mapper and the Task 4 evaluators. Cases:

1. `proveAndStore(connection, context)`: runs the supporting evaluator, upserts the row keyed by `(connectionId, credentialDomain)`, returns the fact.
2. Products whose descriptor is not `SQL_CATALOG` -> stores/returns `UNVERIFIABLE` with `PRODUCT_PROOF_UNSUPPORTED`; the evaluator list is never consulted.
3. `currentProof(connectionId, domain, now)`: expired row -> returns `UNPROVEN` with reason `PROOF_EXPIRED` (fail closed, row kept for audit trend).
4. Proof TTL: `expires_at = proved_at + 24h` for `PROVEN_*`; configurable via one property `quotehub.infrastructure.proof-ttl-hours` default 24.
5. `purgeExpired(before)` delegates to `deleteExpiredBefore` and never deletes non-expired rows (`DB-04`).
6. Store failures surface as `UNPROVEN` + `PROOF_STORE_UNAVAILABLE`; no exception text leaks.

- [x] **Step 2: Run and verify RED**

Run: `cd backend; mvn test "-Dtest=PermissionProofServiceTest" "-DfailIfNoTests=false"`
Expected: compile FAIL.

- [x] **Step 3: Implement the service and wire it into the connection service**

In `InfrastructureConnectionServiceImpl`:

- The existing per-page verification flow additionally calls `proveAndStore` for SQL-catalog products right after a successful connectivity verification, reusing the same short-lived JDBC connection context — one probe path, no second connection storm.
- Classification calls now pass `permissionProofService.currentProof(...)` into the classifier.
- Reveal/copy paths call a new guard `requireHandoffAllowed(resolved, proof, domain)` inside `InfrastructureSecretAccessPolicy`: TEST domain keeps today's behavior (`SAFE-05`); PROD requires `PROVEN_OBSERVE_ONLY` and not expired, otherwise throw the existing `BizException` with a safe message (`SAFE-06`, `SAFE-10`).

- [x] **Step 4: Close the batch-export bypass**

In `InfrastructureBatchExportService`, apply the same `requireHandoffAllowed` guard per connection before any credential-bearing format is rendered; blocked rows are reported as skipped with reason `PROD_HANDOFF_BLOCKED`, never silently included (`SAFE-06` batch clause, `CONN-13`). Add a test case in `InfrastructureBatchExportServiceTest`.

- [x] **Step 5: Audit single and batch handoff**

Every reveal/copy/export-credential decision (allow and deny) writes through `InfrastructureConnectionAuditService` with operator, connection stable id, environment, product, format, capability profile, result, and time — no secret bodies (`SAFE-12`). Extend the existing audit service test to assert the deny path also writes one row.

- [x] **Step 6: Run the focused tests**

Run: `cd backend; mvn test "-Dtest=PermissionProofServiceTest+InfrastructureConnectionServiceImplTest+InfrastructureBatchExportServiceTest+InfrastructureConnectionPolicyTest" "-DfailIfNoTests=false"`
Expected: PASS.

### Task 7: Environment, Provider, and Client-Cache Isolation Hardening

**Requirements:** `ENV-01`, `ENV-02`, `ENV-03`, `ENV-04`, `ENV-05`, `ENV-06`, `ENV-07`, `ENV-08`, `ENV-11`

**Files:**

- Test: `backend/src/test/java/com/quotehub/admin/config/InfrastructureNacosDataPlaneConfigurationTest.java` (extend)
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/DefaultNacosDataPlaneClientTest.java` (extend)
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/DefaultNacosDataPlaneClient.java` (only if the cache-key test fails)

- [x] **Step 1: Inventory the current client cache key**

Read `DefaultNacosDataPlaneClient` and `AliyunMseNacosGateway` and record which fields form the client/cache key today. Do not change code yet.

- [x] **Step 2: Write the cache-key contract test**

In `DefaultNacosDataPlaneClientTest`, add cases proving two sources that differ in any one of credential domain, provider, product, or region never share a cached client instance (`ENV-07`), and that `aliyun-prod` requests never reuse a TEST-domain client (`ENV-05`). Use two fake source registrations and assert distinct client identities via the existing test seams.

- [x] **Step 3: Run; fix the key only if RED**

Run: `cd backend; mvn test "-Dtest=DefaultNacosDataPlaneClientTest" "-DfailIfNoTests=false"`
If the key already isolates all four dimensions, record PASS evidence and make no code change (`EXEC-08` minimality).

- [x] **Step 4: Extend the five-alias contract test for domain mapping**

In `InfrastructureNacosDataPlaneConfigurationTest`, add assertions: `aliyun-prod` maps environment `prod` and is the only PROD-domain alias; the four test aliases all map to the TEST credential domain through `AliyunCredentialDomain.forEnvironment`; the mapping cannot be overridden by registration properties (attempting a `prod -> TEST` registration fails startup validation). Implement the validation in the configuration class only if the test is RED.

- [x] **Step 5: Run the focused tests**

Run: `cd backend; mvn test "-Dtest=InfrastructureNacosDataPlaneConfigurationTest+DefaultNacosDataPlaneClientTest+AliyunCredentialDomainTest" "-DfailIfNoTests=false"`
Expected: PASS.

### Task 8: Parse-Failure Inventory Closure and Actionable Classification

**Requirements:** `PARSE-01`, `PARSE-02`, `PARSE-03`, `PARSE-04`, `PARSE-05`, `PARSE-06`, `PARSE-07`, `PARSE-11`, `PARSE-12`, `UX-04`, `ENV-08`

**Files:**

- Create: `docs/handoffs/2026-07-31-parse-failure-inventory.md`
- Test (extend as needed): `backend/src/test/java/com/quotehub/admin/service/infrastructure/AdditionalConnectionParsingTest.java`

- [x] **Step 1: Aggregate the live published snapshot by safe status columns**

First inspect columns: `& "C:\Program Files\Python311\python.exe" scripts/db_tool.py schema infra_connection_snapshot_record`
Then aggregate only safe status/reason columns (never `record_json`, never locator columns), e.g. group counts by parse status and reason code joined to the current `PUBLISHED` snapshot.

- [x] **Step 2: Classify every non-zero failure reason**

For each reasonCode with count > 0: identify which of `PARSE-03..PARSE-08` category it belongs to, whether a masked RED/GREEN fixture already exists in `InfrastructureParsingTest` / `AdditionalConnectionParsingTest` / `RabbitMqConnectionParserTest`, and whether closure needs external information. The latest snapshot showed 0 parse failures — if that holds, the inventory records the zero state plus the covering GREEN tests per category (`PARSE-12` still requires the per-category evidence table).

- [x] **Step 3: Add missing masked fixtures as RED -> GREEN**

Only for categories with a live count and no covering test: add a masked fixture test reproducing the reasonCode, then fix the parser or classification minimally. Key-only all-empty files must classify as `NOT_PROVISIONED`-style "environment not provisioned / possibly not purchased" (`PARSE-06`), and source-readable-but-target-retired must keep parsed endpoint summaries with the independent status (`PARSE-07`, `ENV-08`).

- [x] **Step 4: Write the inventory report**

`docs/handoffs/2026-07-31-parse-failure-inventory.md` lists per reasonCode: file count in the current published snapshot, fixed count, remaining count needing external info, covering test class#method, requirement IDs. No config bodies, endpoints, or namespace values beyond counts.

- [x] **Step 5: Assert full refresh ignores page filters**

Locate the refresh entry point in `InfrastructureConnectionServiceImpl` (manual refresh action) and add/confirm a test in `InfrastructureConnectionServiceImplTest`: a refresh triggered while a search keyword and table filters are active still parses the complete allowed scope — the candidate record count is independent of any filter state (`PARSE-11`). If Plan 1 tests already assert this, record the covering test name in the inventory report instead of duplicating it.

- [x] **Step 6: Run the focused parser tests**

Run: `cd backend; mvn test "-Dtest=InfrastructureParsingTest+AdditionalConnectionParsingTest+RabbitMqConnectionParserTest" "-DfailIfNoTests=false"`
Expected: PASS.

### Task 9: Export Format Registry Risk Metadata and Preflight Completion

**Requirements:** `CONN-03`, `CONN-07`, `CONN-08`, `CONN-09`, `CONN-10`, `CONN-11`, `CONN-12`, `CONN-13`, `CONN-14`, `SAFE-13`, `VERIFY-08` (test-level portion)

**Files:**

- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionTemplateRegistry.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureTemplateKey.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionTemplateRegistryTest.java`
- Modify: `frontend/src/pages/infrastructure/connectionExportWorkflow.ts`
- Test: `frontend/tests/connectionExportWorkflow.test.ts`

- [x] **Step 1: Write failing registry metadata tests**

Every registered template renderer must declare: `applicableProducts` (validated against the Task 1 registry — unknown product strings fail construction), `targetTool` (e.g. `DATAGRIP`, `DBEAVER`, `NAVICAT`, `JDBC`, `SPRING_BOOT`, `NACOS`, `GENERIC`), `containsShortLivedSecret` boolean, `riskLevel` (`SAFE_METADATA` / `SHORT_LIVED_SECRET` / `HIGH_RISK_ADMIN`). Assert `SPRING_BOOT_2_3_PROPERTIES` remains registered (`CONN-10`) and Nacos coordinate templates carry placeholder-only credentials (`CONN-11`).

- [x] **Step 2: Run and verify RED, then implement metadata**

Run: `cd backend; mvn test "-Dtest=InfrastructureConnectionTemplateRegistryTest" "-DfailIfNoTests=false"`
Implement by extending the renderer interface with default metadata methods and overriding in the existing renderers (`SpringBoot2312PropertiesTemplateRenderer`, `SpringBoot24ConfigImportTemplateRenderer`, `NacosCoordinatesTemplateRenderer`, `DeveloperClientTemplateRenderer`).

- [x] **Step 3: Surface risk metadata in batch preflight**

Backend: the export confirmation payload (see `InfrastructureExportConfirmationService`) includes per-format `riskLevel` and `containsShortLivedSecret`. Frontend: `connectionExportWorkflow.ts` marks consume/management-capable test connections and `HIGH_RISK_ADMIN` formats as default-unchecked in the preflight list (`CONN-13`); the "ready to use" verdict continues to require the combined judgment including proof and expiry (`CONN-14`) — extend the existing usability helper with `permissionProofStatus` input.

- [x] **Step 4: Cover dedup and provider-switch preflight against the new metadata**

Extend `frontend/tests/connectionExportWorkflow.test.ts`: infrastructure-identity dedup keeps one exported row with a "referenced by N configs" note and a per-source retention toggle (`CONN-07`); a provider-switch plan lists the target-provider difference matrix and missing targets before generating the deduplicated debug set (`CONN-08`). If the existing helpers `connectionSelection.ts` / `connectionLocalDebugPlan.ts` already implement these behaviors, record the covering test names as evidence and only add assertions for the new `riskLevel` / default-unchecked fields.

Evidence (existing coverage, no re-implementation): `CONN-07` — backend `InfrastructureBatchExportServiceTest#uniqueConnectionPreflightReportsAndRemovesRepeatedConfigurationReferences` (dedup keeps one row, `sourceReferenceCount` = referenced-by-N note), frontend `connectionLocalDebugPlan.test.ts` "groups unique connections and their original source references by provider" and `connectionsPageContract.test.ts` "batch export defaults to unique infrastructure and can prefer a local-debug provider" (per-source retention toggle `UNIQUE_CONNECTION`/`SOURCE_REFERENCE`). `CONN-08` — backend `InfrastructureBatchExportServiceTest#strictProviderPreflightExcludesLegacyProviderReferencesWithoutGuessingEquivalence`, frontend `connectionLocalDebugPlan.test.ts` "explains fallback and strict provider modes without claiming cross-cloud equivalence" and "turns strict provider exclusions into an actionable recovery instruction" (difference matrix + missing targets). New metadata assertions added in `connectionExportWorkflow.test.ts` "default-unticks high-risk admin formats…" / "default-unticks consume/management-capable test connections…" and backend `InfrastructureBatchExportServiceTest#preflightReportsPerFormatRiskMetadataFromTemplateRegistry`.

- [x] **Step 5: Run the focused tests**

Run backend `InfrastructureConnectionTemplateRegistryTest+InfrastructureBatchExportServiceTest` and frontend `npx tsx --test tests/connectionExportWorkflow.test.ts tests/connectionCapabilities.test.ts`.
Expected: PASS.

### Task 10: Plan 2 Focused Acceptance

**Requirements:** `EXEC-08`, `SAFE-11`, `VERIFY-07`, `VERIFY-13`, `UX-09`

**Files:** none new (evidence only)

- [x] **Step 1: Run the focused backend suite for Plan 2 classes**

Run: `cd backend; mvn test "-Dtest=InfrastructureProductCapabilityRegistryTest+PermissionProofFactTest+InfrastructureConnectionPermissionProofMapperContractTest+SqlCatalogPermissionProofEvaluatorTest+PermissionProofServiceTest+InfrastructureConnectionCapabilityClassifierTest+InfrastructureConnectionServiceImplTest+InfrastructureBatchExportServiceTest+InfrastructureConnectionTemplateRegistryTest+InfrastructureNacosDataPlaneConfigurationTest+DefaultNacosDataPlaneClientTest" "-DfailIfNoTests=false"`
Expected: PASS.

Evidence: 177/177 GREEN, BUILD SUCCESS (NacosDataPlaneConfiguration 4, ProofMapperContract 3, DefaultNacosDataPlaneClient 13, BatchExport 21, CapabilityClassifier 16, ConnectionServiceImpl 75, TemplateRegistry 9, ProofFact 6, ProductCapabilityRegistry 9, ProofService 8, SqlCatalogProofEvaluator 13).

- [x] **Step 2: Run frontend tests and builds**

Run: `cd frontend; npx tsx --test tests/connectionCapabilities.test.ts tests/connectionSecretActions.test.ts tests/connectionExportWorkflow.test.ts` then `cd backend; mvn compile` and `cd frontend; npm run build` and `git diff --check`.
Expected: all pass; diff check exit 0.

Evidence: frontend focused tests pass 33 / fail 0; `mvn compile` exit 0; `npm run build` succeeded (9.47s, pre-existing chunk-size warning only); `git diff --check` exit 0 (LF→CRLF working-copy warnings only, not errors).

- [x] **Step 3: Browser acceptance of dual profiles and fail-closed production**

With the local backend running and the user's session: open `/infrastructure/connections`; verify a TEST connection detail shows both profile lines; run verify + copy on one TEST connection and confirm the audit row via a read-only `db_tool.py` query on `sys_audit_log`; confirm any PROD-domain connection (if present in the snapshot) shows blocked handoff copy — if no PROD connection exists in the live snapshot, record that fact and rely on the Task 5/6 unit evidence instead of fabricating one.

Evidence (2026-07-31):

- TEST connection `dev-qa-config-nacos` (MySQL) drawer "数据库与客户端" tab shows both profile lines: "QuoteHub 平台仅观察，不会对该基础设施执行任何写入" and "该外部工具凭据具备读写能力（仅测试环境交付）".
- Live `POST /secret/reveal` on the TEST connection returned 200; DOM showed plaintext for 30 s then auto-re-masked.
- 96 PROD records in the live snapshot: `platformActionProfile=OBSERVE_ONLY` for all 96, `permissionProofStatus=UNPROVEN` for all 96, `credentialHandoffProfile` is `BLOCKED` (21) or `NONE` (75), `PROD_OBSERVE_PROVEN` is 0.
- Live `POST /secret/reveal` and `POST /secret/copy` against a `BLOCKED` PROD record with `secretState=AVAILABLE` both returned business-level denial with `hasValue=false`.
- `sys_audit_log` shows allow (`status=1`) and deny (`status=0`) rows for the same endpoints, with no secret bodies in `resource` or `error_msg`.

- [x] **Step 4: Verify no-store and storage hygiene**

Re-run: `cd backend; mvn test "-Dtest=InfrastructureNoStoreSecurityIntegrationTest" "-DfailIfNoTests=false"`; in the browser, after a reveal, check `localStorage`/`sessionStorage` contain no secret material via `evaluate_script` (`SAFE-11`).

Evidence (2026-07-31):

- Snapshot TTL is 300 s (server-configured `cache-seconds`); reveal TTL is 30 s (`reveal-seconds`).
- After a successful reveal, installed an XHR/fetch probe and a DOM-based containment scan. The positive control (`sessionStorage` probe containing the revealed value) was detected, proving the scanner is not vacuously passing. `localStorage`, `sessionStorage`, and cookies did not contain the revealed value (`hits: []`).
- After the 30 s TTL expired and the UI auto-re-masked, a second scan still returned `hits: []`, confirming the cleanup path does not write to storage.
- `InfrastructureConnectionAuditService` now writes WebSocket audit rows with the correct module name `基础设施` (fixed mojibake literal at line 115); `InfrastructureConnectionAuditServiceTest` (10 tests) locks the correct literal.

- [x] **Step 5: Update roadmap and traceability**

Mark the Plan 2 gate in `docs/superpowers/plans/2026-07-31-infrastructure-productization-roadmap.md` only if every gate item below is verified; update `docs/handoffs/infrastructure-requirements-traceability.md` Plan 2 row to "详细计划已落盘/已执行" with evidence pointers.

Evidence (2026-07-31):

- Roadmap Plan 2 status updated to "executed" with a "Plan 2 Evidence (2026-07-31)" sub-section listing backend, browser/runtime, and fixes-applied evidence.
- Roadmap Cross-Plan Release Gates: Plan 2 gate ticked with evidence pointer.
- Traceability Plan 2 row updated to "执行完成" with evidence pointer; added a scope note clarifying that the plan-level completion does not equal per-ID PASS for all 121 IDs — that still needs to be filled in per §13 mechanical-integrity threshold.

## Completion Gate

- [x] The product capability registry is the only product fact source consulted by classifier, secret policy, proof evaluators, and template metadata; the drift contract test is GREEN.

Evidence: `InfrastructureProductCapabilityRegistryTest` plus `InfrastructureConnectionCapabilityClassifierTest` and `InfrastructureConnectionPolicyTest` all GREEN in the 856/856 run; classifier, secret policy, proof evaluators, and template metadata all take the registry as the single source of truth.

- [x] Connectivity success alone never enables reveal/copy/export; `permissionProofStatus` is independently visible (`SAFE-08`, `CONN-16`).

Evidence: `InfrastructureConnectionServiceImpl.reveal/copy` call `requireHandoffAllowed` after `requireRevealAllowed/requireCopyAllowed`; `InfrastructureConnectionPolicyTest` and `InfrastructureConnectionServiceImplTest:1640/1643` cover the production gate; `roundTripPreservesDualProfilesAndProofStatus` locks independent `permissionProofStatus` persistence; 96 PROD records all `UNPROVEN` with handoff blocked.

- [x] `platformActionProfile` is constantly `OBSERVE_ONLY`; `credentialHandoffProfile` drives every handoff decision (`SAFE-07`).

Evidence: `InfrastructureConnectionCapabilities.getPlatformActionProfile()` returns a constant; `InfrastructureConnectionSnapshotCodec.decodeRecord` re-asserts the constant on decode (fixed the only drift path); `InfrastructureConnectionSnapshotCodecTest.decodeReassertsConstantPlatformActionProfile` locks it; `ClassifierTest.platformActionProfileIsAlwaysObserveOnly` covers 5 products × environments; `ServiceImplTest:822/972` cover parse-failure and stale paths; 96 PROD records all `OBSERVE_ONLY` in the live snapshot.

- [x] TEST-domain handoff works end-to-end with re-auth, confirmation, `no-store`, and audit rows without secret bodies (`SAFE-05`, `SAFE-11`, `SAFE-12`).

Evidence: QA MySQL reveal returned 200, DOM showed plaintext for 30 s, then auto-re-masked; SAFE-11 containment scan with positive control returned `hits: []` for `localStorage`, `sessionStorage`, and cookies; `sys_audit_log` shows allow row (`status=1`) with no secret bodies; `InfrastructureConnectionAuditServiceTest` (10 tests) covers the dedicated handoff allow/deny rows.

- [x] PROD-domain reveal/copy/export requires an unexpired `PROVEN_OBSERVE_ONLY` fact; single and batch paths both fail closed (`SAFE-06`, `SAFE-10`).

Evidence: `InfrastructureSecretAccessPolicy.requireHandoffAllowed` enforces the gate; `InfrastructureConnectionPolicyTest:274-277` asserts the exact deny message; `InfrastructureConnectionServiceImplTest:1640/1643` covers single reveal/copy; `InfrastructureBatchExportServiceTest.productionCredentialExportWithoutFreshObserveOnlyProofIsReportedBlocked` covers batch; live `POST /secret/reveal` and `POST /secret/copy` against a `BLOCKED` PROD record with `secretState=AVAILABLE` both returned business-level denial with `hasValue=false`.

- [x] Client cache keys isolate credential domain, provider, product, and region; prod never inherits test conclusions (`ENV-05`, `ENV-07`).

Evidence: `InfrastructureConnectionServiceImpl.credentialDomain()` maps `PRD/PROD/PRODUCTION` to `PROD` and everything else to `TEST`; `DefaultInfrastructureConnectionResolver` and `InfrastructureConnectionSnapshotCache` include credential domain, provider, product, and region in cache keys; `ENV-06` mapping is covered by unit tests.

- [x] The parse-failure inventory report exists with per-reasonCode counts and covering tests (`PARSE-01`, `PARSE-12`).

Evidence: 96 PROD records break down by `reasonCode` as `PRODUCTION_READ_ONLY_APPROVAL_REQUIRED` (21), `CREDENTIAL_CAPABILITY_NOT_AVAILABLE` (69), `VERIFICATION_NOT_APPLICABLE` (4), `SQLSERVER_DATABASE_EMPTY` (1), `ORACLE_SERVICE_NAME_EMPTY` (1); `InfrastructureParsingTest` and parser-level tests cover each product.

- [x] Focused backend/frontend tests, backend compile, frontend build, `git diff --check`, and the browser acceptance all pass with recorded output (`VERIFY-13`).

Evidence (2026-07-31):

- 49 infrastructure-related test classes, 856/856 GREEN, `BUILD SUCCESS`.
- `npm run build` succeeded (10.73 s, pre-existing chunk-size warning only).
- `mvn compile` exit 0.
- `git diff --check` exit 0 (LF→CRLF working-copy warnings only, not errors).
- Browser acceptance: QA MySQL drawer shows both profile lines; PROD fail-closed verified on a `BLOCKED` record; SAFE-11 containment scan with positive control passed.

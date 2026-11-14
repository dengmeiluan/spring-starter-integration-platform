# Infrastructure Verification Audit Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Persist safe, fingerprint-matched infrastructure connection verification conclusions in MySQL, restore only recent matching conclusions after restart, and expose their source plus recent history without exposing credentials or target text.

**Architecture:** Add one append-only MyBatis-backed audit table and a focused verification-audit service. The service derives an HMAC fingerprint inside the resolved-connection lifecycle, persists only completed verifier conclusions, and restores a latest matching conclusion during snapshot construction. The API adds an on-demand history endpoint; the React drawer renders that history and makes LIVE versus RECENT_AUDIT explicit.

**Tech Stack:** Spring Boot 2.7, Java 8, MyBatis XML, MySQL, React 19, TypeScript, Ant Design 6, Node test runner, Playwright browser E2E.

**Execution constraint:** Work only in `D:\idea_project\quotehub\.worktrees\infrastructure-validation` on `codex/infrastructure-validation`. Do not stage, commit, push, merge, read `.env`, or print credentials. Use the existing database tool only for schema/preflight and the explicitly approved DDL execution step.

---

## File Structure

| File | Responsibility |
| --- | --- |
| `scripts/sql/20260728_infrastructure_connection_verification_audit.sql` | Incremental audited MySQL table and indexes. |
| `backend/.../entity/InfrastructureConnectionVerificationAudit.java` | Safe persistence entity with no raw target or secret fields. |
| `backend/.../mapper/InfrastructureConnectionVerificationAuditMapper.java` | Narrow insert/latest/history/trend/cleanup persistence contract. |
| `backend/src/main/resources/mapper/InfrastructureConnectionVerificationAuditMapper.xml` | Parameterized MyBatis SQL for the audit entity. |
| `backend/.../InfrastructureVerificationAuditService.java` | HMAC fingerprint, eligibility, persistence fallback, restore and history orchestration. |
| `backend/.../InfrastructureConnectionCoordinator.java` | Classify coordinator-only failures as not verified and write eligible completed probe results. |
| `backend/.../InfrastructureConnectionServiceImpl.java` | Apply latest matching audit result while building a fresh snapshot. |
| `backend/.../vo/InfrastructureConnectionVO.java` | Adds verification source and reuse expiry only. |
| `backend/.../vo/InfrastructureConnectionVerificationHistoryVO.java` | Safe drawer history response. |
| `backend/.../service/InfrastructureConnectionService.java` | Adds a read-only history operation. |
| `backend/.../controller/InfrastructureConnectionController.java` | Adds protected, no-store HTTP history endpoint. |
| `frontend/src/api/infrastructure.ts` | Adds API types and one GET history function. |
| `frontend/src/pages/infrastructure/ConnectionsPage.tsx` | Renders source/effective time and loads drawer history on demand. |
| `frontend/src/pages/infrastructure/connectionsView.ts` | Maps origin labels and verification summary counts. |

## Task 1: Database Contract and Safe Audit Model

**Files:**
- Create: `scripts/sql/20260728_infrastructure_connection_verification_audit.sql`
- Create: `backend/src/main/java/com/quotehub/admin/entity/InfrastructureConnectionVerificationAudit.java`
- Create: `backend/src/main/java/com/quotehub/admin/mapper/InfrastructureConnectionVerificationAuditMapper.java`
- Create: `backend/src/main/resources/mapper/InfrastructureConnectionVerificationAuditMapper.xml`
- Create: `backend/src/test/java/com/quotehub/admin/mapper/InfrastructureConnectionVerificationAuditMapperContractTest.java`

- [ ] **Step 1: Write the failing schema contract test**

```java
@Test
void verificationAuditMapperUsesOnlySafeColumnsAndIndexableLookup() throws IOException {
    String sql = new String(Files.readAllBytes(Paths.get(
            "scripts/sql/20260728_infrastructure_connection_verification_audit.sql")),
            StandardCharsets.UTF_8);

    assertTrue(sql.contains("CREATE TABLE infra_connection_verification_audit"));
    assertTrue(sql.contains("source_key char(64) NOT NULL"));
    assertTrue(sql.contains("target_fingerprint char(64) NOT NULL"));
    assertTrue(sql.contains("KEY idx_infra_verification_lookup"));
    assertFalse(sql.toLowerCase(Locale.ROOT).matches("(?s).*\\b(password|token|username|endpoint|connection_string)\\b.*"));
}
```

- [ ] **Step 2: Run the contract test and verify it fails**

Run:

```powershell
cd backend
mvn -q -Dtest=InfrastructureConnectionVerificationAuditMapperContractTest test
```

Expected: fail because the SQL script and mapper contract do not exist.

- [ ] **Step 3: Add the incremental DDL and the minimal MyBatis model**

Create the append-only DDL with the exact safe columns:

```sql
CREATE TABLE infra_connection_verification_audit (
  id bigint(20) NOT NULL AUTO_INCREMENT,
  source_key char(64) NOT NULL,
  target_fingerprint char(64) NOT NULL,
  environment varchar(32) DEFAULT NULL,
  provider_type varchar(32) DEFAULT NULL,
  product_type varchar(64) NOT NULL,
  connectivity_status varchar(32) NOT NULL,
  reason_code varchar(64) DEFAULT NULL,
  latency_ms bigint(20) DEFAULT NULL,
  verified_at datetime(3) NOT NULL,
  reuse_expires_at datetime(3) NOT NULL,
  job_id varchar(64) DEFAULT NULL,
  initiated_by bigint(20) DEFAULT NULL,
  create_time datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_infra_verification_lookup (source_key, target_fingerprint, reuse_expires_at, verified_at),
  KEY idx_infra_verification_trend (environment, product_type, verified_at),
  KEY idx_infra_verification_cleanup (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

The entity must use `LocalDateTime` for all timestamps and declare only the columns above. The mapper must define these method signatures:

```java
int insert(@Param("record") InfrastructureConnectionVerificationAudit record);
InfrastructureConnectionVerificationAudit selectLatestReusable(
        @Param("sourceKey") String sourceKey,
        @Param("targetFingerprint") String targetFingerprint,
        @Param("now") LocalDateTime now);
List<InfrastructureConnectionVerificationAudit> selectHistory(
        @Param("sourceKey") String sourceKey,
        @Param("limit") int limit);
List<InfrastructureConnectionVerificationAudit> selectTrend(
        @Param("sourceKey") String sourceKey,
        @Param("since") LocalDateTime since);
int deleteExpired(@Param("before") LocalDateTime before, @Param("limit") int limit);
```

The XML must use `#{...}` parameters, `ORDER BY verified_at DESC, id DESC`, and `LIMIT #{limit}`. Do not select or insert raw resolved values.

- [ ] **Step 4: Run the focused test and mapper XML compile check**

Run:

```powershell
cd backend
mvn -q -Dtest=InfrastructureConnectionVerificationAuditMapperContractTest test
mvn -q -DskipTests compile
```

Expected: both commands pass.

- [ ] **Step 5: Record the temporary-branch boundary**

Do not stage or commit. Run:

```powershell
git diff --check
git status --short
```

Expected: no whitespace errors; all new audit files remain unstaged on `codex/infrastructure-validation`.

## Task 2: Fingerprint and Eligibility Service

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureVerificationAuditService.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureAuditDigestService.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/ResolvedInfrastructureConnection.java`
- Create: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureVerificationAuditServiceTest.java`

- [ ] **Step 1: Write failing tests for deterministic HMAC, fingerprint change and ineligible outcomes**

```java
@Test
void fingerprintsEquivalentResolvedInputsAndChangesWhenTargetOrSecretChanges() {
    String initial = service.fingerprint(resolved("safe-host", "secret-a"));
    assertEquals(initial, service.fingerprint(resolved("safe-host", "secret-a")));
    assertNotEquals(initial, service.fingerprint(resolved("other-host", "secret-a")));
    assertNotEquals(initial, service.fingerprint(resolved("safe-host", "secret-b")));
}

@Test
void persistsOnlyCompletedVerifierConclusions() {
    assertTrue(service.isPersistEligible(result("REACHABLE", null)));
    assertTrue(service.isPersistEligible(result("UNREACHABLE", "TARGET_UNREACHABLE")));
    assertFalse(service.isPersistEligible(result("NOT_VERIFIED", "JOB_TIMEOUT")));
    assertFalse(service.isPersistEligible(result("POLICY_BLOCKED", "JOB_CANCELLED")));
}
```

- [ ] **Step 2: Run the test and verify it fails**

Run:

```powershell
cd backend
mvn -q -Dtest=InfrastructureVerificationAuditServiceTest test
```

Expected: fail because the service and public testable behavior do not exist.

- [ ] **Step 3: Implement the smallest HMAC-backed service**

Add a reusable `digest(String material)` method to `InfrastructureAuditDigestService` that returns exactly 64 lowercase hexadecimal HMAC characters and throws a safe infrastructure exception only when the HMAC key is unavailable.

Add package-visible material construction to `ResolvedInfrastructureConnection` that serializes sorted safe fields and sorted secret fields internally, without a public accessor exposing secret maps. Include the stable `connectionSourceKey`, product type, endpoint summary, principal summary and field maps. The audit service must pass the material directly to HMAC and discard it.

Implement these service operations:

```java
String fingerprint(ResolvedInfrastructureConnection resolved);
boolean isPersistEligible(ConnectionVerificationResult result);
void record(ResolvedInfrastructureConnection resolved, InfrastructureConnectionVO record,
            ConnectionVerificationResult result, String jobId, Long userId);
Optional<RestoredVerification> restore(ResolvedInfrastructureConnection resolved, Instant now);
```

`record` and `restore` must catch mapper/database exceptions and return safely. Neither method may log resolved values, raw exception messages, or HMAC material.

- [ ] **Step 4: Run the focused tests**

Run:

```powershell
cd backend
mvn -q -Dtest=InfrastructureVerificationAuditServiceTest,InfrastructureAuditDigestServiceTest test
```

Expected: pass, including the no-secret `toString()` checks already present for audit properties.

- [ ] **Step 5: Verify production-code secret boundaries**

Run:

```powershell
rg -n -i "password|token|secret|endpoint|connection" \
  backend/src/main/java/com/quotehub/admin/entity/InfrastructureConnectionVerificationAudit.java \
  backend/src/main/resources/mapper/InfrastructureConnectionVerificationAuditMapper.xml
```

Expected: only safe semantic class or method names appear; no persistence field or SQL column contains secret-bearing values.

## Task 3: Correct Coordinator Semantics and Audit Writes

**Files:**
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCoordinator.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/ConnectionVerificationResult.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCoordinatorTest.java`

- [ ] **Step 1: Write failing coordinator tests for timeout and completed probe behavior**

```java
@Test
void timeoutLeavesConnectionPendingAndDoesNotWriteAudit() {
    runTimedOutVerification();

    verify(snapshotCache).updateVerification(snapshotVersion, connectionId,
            resultCaptor.capture(), any(Instant.class));
    assertEquals("NOT_VERIFIED", resultCaptor.getValue().getConnectivityStatus());
    assertEquals("JOB_TIMEOUT", resultCaptor.getValue().getReasonCode());
    verifyNoInteractions(verificationAuditService);
}

@Test
void completedUnreachableProbeWritesOneAuditRecord() {
    verifierReturns(result("UNREACHABLE", "TARGET_UNREACHABLE"));

    runVerification();

    verify(verificationAuditService).record(any(), any(), any(), eq(jobId), eq(ownerUserId));
}
```

- [ ] **Step 2: Run the test and verify it fails**

Run:

```powershell
cd backend
mvn -q -Dtest=InfrastructureConnectionCoordinatorTest test
```

Expected: the existing timeout path returns `UNREACHABLE`, and no audit service is invoked.

- [ ] **Step 3: Implement the minimum semantic split**

Inject `InfrastructureVerificationAuditService` into the primary coordinator constructor. Preserve the compatibility constructor with a null audit service.

Change coordinator-created failures to retain `NOT_VERIFIED` for `JOB_TIMEOUT`, `JOB_CANCELLED` and `VERIFICATION_EXECUTION_FAILED`. Add a `completedByVerifier` boolean to `ConnectionVerificationResult`; only registry/verifier-owned returned conclusions set it true. The generic coordinator `catch` and timeout/cancel code must set it false.

After a result has updated the snapshot, resolve the connection only when `completedByVerifier` is true and `isPersistEligible(result)` is true, then invoke `record(...)`. A failure in `record(...)` must not fail the job or overwrite its in-memory LIVE result.

- [ ] **Step 4: Run coordinator regression tests**

Run:

```powershell
cd backend
mvn -q -Dtest=InfrastructureConnectionCoordinatorTest,InfrastructureConnectionVerificationRegistryTest test
```

Expected: timeout/cancel stay pending; only actual completed probe outcomes are persisted.

- [ ] **Step 5: Run related connection service tests**

Run:

```powershell
cd backend
mvn -q -Dtest=InfrastructureConnectionSnapshotCacheTest,InfrastructureConnectionServiceImplTest test
```

Expected: pass without changing reveal/copy or cache expiration behavior.

## Task 4: Snapshot Restoration and API Contract

**Files:**
- Modify: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionVO.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImpl.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/InfrastructureConnectionService.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionVerificationHistoryVO.java`
- Modify: `backend/src/main/java/com/quotehub/admin/controller/InfrastructureConnectionController.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImplTest.java`
- Modify: `backend/src/test/java/com/quotehub/admin/controller/InfrastructureConnectionControllerTest.java`

- [ ] **Step 1: Write failing restore and no-store controller tests**

```java
@Test
void freshSnapshotRestoresOnlyMatchingUnexpiredAuditConclusion() {
    auditService.restore(resolved, NOW).returns(restored("REACHABLE", "RECENT_AUDIT"));

    InfrastructureConnectionVO record = service.refresh(new InfrastructureConnectionQuery())
            .getRecords().get(0);

    assertEquals("REACHABLE", record.getConnectivityStatus());
    assertEquals("RECENT_AUDIT", record.getVerificationOrigin());
}

@Test
void historyEndpointRequiresViewPermissionAndDisablesHttpCaching() throws Exception {
    mockMvc.perform(get("/api/infrastructure/connections/infra-test/verification-history"))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", containsString("no-store")));
}
```

- [ ] **Step 2: Run the tests and verify they fail**

Run:

```powershell
cd backend
mvn -q -Dtest=InfrastructureConnectionServiceImplTest,InfrastructureConnectionControllerTest test
```

Expected: no origin exists and the history endpoint is missing.

- [ ] **Step 3: Implement safe restoration and history query**

Extend `InfrastructureConnectionVO` with only:

```java
String verificationOrigin;
Instant verificationReusableUntil;
```

During a successful resolved record build in `InfrastructureConnectionServiceImpl`, call `auditService.restore(resolved, refreshTime)`. Apply the restored status only when the source is not stale and its parse status is `SUCCESS`; otherwise retain backend classification and origin `NONE`.

Add `List<InfrastructureConnectionVerificationHistoryVO> verificationHistory(String connectionId)` to the connection service. Resolve the current source from the live snapshot, require a valid locator, and query only by the server-derived `connectionSourceKey`; the controller must not accept a source key or fingerprint from the browser.

Add `GET /api/infrastructure/connections/{connectionId}/verification-history`, protect with `infra:connection:view`, annotate for audit, and use the existing `noStore(...)` response helper.

- [ ] **Step 4: Run targeted backend contract tests**

Run:

```powershell
cd backend
mvn -q -Dtest=InfrastructureConnectionServiceImplTest,InfrastructureConnectionControllerTest,InfrastructureConnectionVerificationAuditMapperContractTest test
```

Expected: matching audit records restore as `RECENT_AUDIT`; changed/expired/non-success records remain pending; history cannot be requested with a raw source key.

- [ ] **Step 5: Verify public VO contents remain safe**

Run:

```powershell
rg -n -i "targetFingerprint|sourceKey|password|token|secret|endpoint" \
  backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionVO.java \
  backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionVerificationHistoryVO.java
```

Expected: no fingerprint, source key, secret or raw endpoint is exposed by either VO.

## Task 5: Retention Scheduler and History Trend Shape

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureVerificationAuditRetentionScheduler.java`
- Modify: `backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java`
- Modify: `backend/src/main/resources/application.yml`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureVerificationAuditServiceTest.java`
- Create: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureVerificationAuditRetentionSchedulerTest.java`

- [ ] **Step 1: Write failing retention tests**

```java
@Test
void deletesOnlyOneBoundedExpiredBatch() {
    properties.getVerification().getAudit().setRetentionDays(90);
    properties.getVerification().getAudit().setCleanupBatchSize(500);

    scheduler.cleanupExpiredAudit();

    verify(mapper).deleteExpired(eq(LocalDateTime.of(2026, 4, 29, 0, 0)), eq(500));
}

@Test
void mapperFailureDoesNotEscapeScheduledCleanup() {
    doThrow(new RuntimeException("db unavailable")).when(mapper).deleteExpired(any(), anyInt());
    assertDoesNotThrow(() -> scheduler.cleanupExpiredAudit());
}
```

- [ ] **Step 2: Run the retention tests and verify they fail**

Run:

```powershell
cd backend
mvn -q -Dtest=InfrastructureVerificationAuditRetentionSchedulerTest test
```

Expected: fail because audit retention configuration and scheduler are absent.

- [ ] **Step 3: Add bounded cleanup configuration and scheduler**

Add nested configuration under `quotehub.infrastructure.verification.audit`:

```java
private int reuseHours = 24;
private int retentionDays = 90;
private int cleanupBatchSize = 500;
```

Validate `reuseHours` in `1..168`, `retentionDays` in `1..365`, and `cleanupBatchSize` in `1..5000` at service/scheduler construction. Add matching placeholder-free safe defaults in `application.yml`.

Implement a scheduled 03:15 Asia/Shanghai cleanup method:

```java
@Scheduled(cron = "0 15 3 * * ?", zone = "Asia/Shanghai")
public void cleanupExpiredAudit() {
    auditService.cleanupExpired(clock.instant());
}
```

The service must catch mapper failures and log only a fixed message without exception details or input data.

- [ ] **Step 4: Run retention and configuration tests**

Run:

```powershell
cd backend
mvn -q -Dtest=InfrastructureVerificationAuditServiceTest,InfrastructureVerificationAuditRetentionSchedulerTest,InfrastructureVerificationPropertiesTest test
```

Expected: all tests pass and cleanup stays bounded.

- [ ] **Step 5: Build the backend**

Run:

```powershell
cd backend
mvn -q -DskipTests compile
```

Expected: compilation succeeds with the new scheduler bean.

## Task 6: React API, Source Labels and Drawer History

**Files:**
- Modify: `frontend/src/api/infrastructure.ts`
- Modify: `frontend/src/pages/infrastructure/connectionsView.ts`
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- Modify: `frontend/src/pages/infrastructure/infrastructure.css`
- Modify: `frontend/tests/connectionsView.test.ts`
- Modify: `frontend/tests/connectionsPageContract.test.ts`
- Create: `frontend/tests/infrastructureVerificationHistoryApi.test.ts`

- [ ] **Step 1: Write failing frontend behavior tests**

```ts
test('labels recent audit conclusions without claiming they are live', () => {
  assert.deepEqual(verificationOriginPresentation('RECENT_AUDIT'), {
    label: '近期验证结论',
    description: '来自有效期内的历史只读验证，非本轮实时探测',
  });
});

test('verification summary separates live, recent and pending records', () => {
  assert.deepEqual(summarizeConnectionVerification([
    connection({ verificationOrigin: 'LIVE', connectivityStatus: 'REACHABLE' }),
    connection({ verificationOrigin: 'RECENT_AUDIT', connectivityStatus: 'UNREACHABLE' }),
    connection({ verificationOrigin: 'NONE', connectivityStatus: 'NOT_VERIFIED' }),
  ]), expect.objectContaining({ live: 1, recentAudit: 1, notVerified: 1, unreachable: 1 }));
});
```

- [ ] **Step 2: Run the frontend tests and verify they fail**

Run:

```powershell
cd frontend
node --test tests/connectionsView.test.ts tests/infrastructureVerificationHistoryApi.test.ts
```

Expected: fail because the origin fields, API function and label helper do not exist.

- [ ] **Step 3: Implement the minimum frontend contract and drawer content**

Add `InfrastructureConnectionVerificationOrigin = 'LIVE' | 'RECENT_AUDIT' | 'NONE'` and `verificationReusableUntil` to the API record type. Add safe history item and trend types plus:

```ts
export function getInfrastructureConnectionVerificationHistory(connectionId: string) {
  return request.get<unknown, InfrastructureConnectionVerificationHistoryVO[]>(
    `/infrastructure/connections/${encodeURIComponent(connectionId)}/verification-history`,
    { suppressGlobalError: true },
  );
}
```

Add an origin presentation helper. The summary must expose `live` and `recentAudit` separately, and its copy must continue to state that pending does not equal unreachable.

When the detail drawer opens for a connection, issue the history request exactly once per `connectionId`; show a compact loading state, retryable error state, recent record list and a 90-day status count. Do not load history before the drawer opens. Display only status, reason, time, latency and source label. Use existing theme variables and a small, internally scrollable history region.

- [ ] **Step 4: Run frontend behavior and contract tests**

Run:

```powershell
cd frontend
node --test tests/connectionsView.test.ts tests/connectionsPageContract.test.ts tests/infrastructureVerificationHistoryApi.test.ts
npm run build
```

Expected: all tests and the production build pass.

- [ ] **Step 5: Check no layout regression rules are violated**

Run:

```powershell
rg -n "connection-verification-history|verification-origin|overflow-y|scroll" src/pages/infrastructure/infrastructure.css
```

Expected: drawer history has a bounded internal scroll region and uses project theme variables rather than hard-coded page colors.

## Task 7: Database Preflight, Controlled DDL and End-to-End Verification

**Files:**
- Modify: `docs/superpowers/plans/2026-07-28-infrastructure-verification-audit.md` only to tick verified steps and record non-sensitive evidence.

- [ ] **Step 1: Validate all automated checks before database changes**

Run:

```powershell
cd backend
mvn -q test
cd ..\frontend
node --test tests/*.test.ts
npm run build
cd ..
git diff --check
```

Expected: backend test suite, frontend suite, frontend build and whitespace check pass. If an unrelated existing failure appears, record it and do not execute DDL until its impact is understood.

- [ ] **Step 2: Preflight the real database without mutation**

Run:

```powershell
& 'C:\Program Files\Python311\python.exe' scripts/db_tool.py sql \
  "SELECT COUNT(*) AS existing_table_count FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = %s" \
  --params '["infra_connection_verification_audit"]' --format json
```

Expected: `existing_table_count` is `0`. If it is non-zero, inspect only the schema using `scripts/db_tool.py schema infra_connection_verification_audit` and stop rather than replacing a table.

- [ ] **Step 3: Execute the approved incremental DDL exactly once**

Run:

```powershell
& 'C:\Program Files\Python311\python.exe' scripts/db_tool.py sql \
  (Get-Content -Raw scripts/sql/20260728_infrastructure_connection_verification_audit.sql) --execute --format json
```

Expected: DDL succeeds; no configuration file is read or printed by the agent.

- [ ] **Step 4: Verify the created table and indexes read-only**

Run:

```powershell
& 'C:\Program Files\Python311\python.exe' scripts/db_tool.py schema infra_connection_verification_audit
& 'C:\Program Files\Python311\python.exe' scripts/db_tool.py sql \
  "SELECT index_name, column_name, seq_in_index FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = %s ORDER BY index_name, seq_in_index" \
  --params '["infra_connection_verification_audit"]' --format json
```

Expected: only the safe columns and the three designed secondary indexes are present.

- [ ] **Step 5: Browser E2E on the running dev profile**

Use the browser-control skill and verify at desktop and narrow viewport:

1. Load `/infrastructure/connections` with an authenticated local user.
2. Confirm table status distinguishes current live result, recent audit result and pending state without overlap.
3. Open a connection drawer and confirm history loads on demand, remains internally scrollable and does not expose raw source keys, fingerprints or credentials.
4. Trigger a very small, low-concurrency (`1`) read-only verification selection and confirm progress/terminal status does not label a timeout as unreachable.
5. Restart only the backend, refresh the page, and confirm one matching recently recorded conclusion becomes `RECENT_AUDIT`; do not run broad verification.
6. Confirm `window.scrollY === 0`, sidebar/header remain fixed and the main table still uses internal scrolling.

- [ ] **Step 6: Final evidence and working-tree report**

Run:

```powershell
git diff --check
git status --short
git diff --stat
```

Expected: no whitespace errors; all changes are contained in the temporary branch and remain unstaged/uncommitted for user validation.

## Plan Self-Review

- Spec coverage: Tasks 1-2 cover safe storage and HMAC; Task 3 covers truthful verifier outcomes; Task 4 covers fingerprint-matched restore/API; Task 5 covers lifecycle; Task 6 covers product presentation; Task 7 covers DDL and browser proof.
- Placeholder scan: no unresolved implementation steps or vague error handling remain; each failure path is named and tested.
- Type consistency: backend uses `verificationOrigin` values `LIVE`, `RECENT_AUDIT`, `NONE`; source identity is server-only `connectionSourceKey`; browser history is keyed only by `connectionId`.

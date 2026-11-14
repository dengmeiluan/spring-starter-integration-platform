# Infrastructure Persistent Fact Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Execute serially and do not dispatch subagents.

**Goal:** Make the connection center start from a restart-safe published database snapshot, refresh it hourly or on demand, preserve the last successful result when sources fail, and keep all persisted data free of secrets and raw configuration bodies.

**Architecture:** Add a three-table primary-database fact store: one table for atomic snapshot publication, one row per masked connection fact, and one row per safe source status. `InfrastructureConnectionSnapshotCache` remains a short-lived L1 cache, while the database becomes the durable fact source. Refresh builds a complete candidate snapshot, writes records under `BUILDING`, atomically publishes it and supersedes the previous version, then updates L1; list and secret actions can restore the published snapshot and safe `SourceLocator` coordinates after a restart.

**Tech Stack:** Spring Boot 2.7.18, Java 8, MyBatis, MySQL 8, Jackson, JUnit 5, Mockito, Spring scheduling, existing QuoteHub infrastructure service and React contracts.

---

## Execution Constraints

- Work only in `D:\idea_project\quotehub\.worktrees\infrastructure-validation` on `codex/infrastructure-validation`.
- Preserve the existing dirty worktree. Do not stage, commit, merge, push, reset, clean, or switch branches.
- Never read, print, or export `.env` or `.env.*`; `scripts/db_tool.py` may load `.env` internally.
- Use `C:\Program Files\Python311\python.exe`, not the broken `py` launcher.
- Run one command/test group at a time. Do not parallelize Maven, Node, browser, or database work.
- Persist only masked `InfrastructureConnectionVO` values and safe source coordinates. Never persist secret values, raw Nacos content, generated credential files, connection strings containing passwords, access keys, tokens, or configuration bodies.
- QuoteHub remains observation-only. This plan does not add any DML/DDL execution against discovered infrastructure.
- The new QuoteHub primary-database DDL requires a fresh live-schema preflight and exact user approval immediately before `--execute`. Earlier general DDL approval does not satisfy that gate.

## File Map

- `scripts/sql/20260731_infrastructure_connection_snapshot.sql`: idempotent DDL for three durable fact tables and their indexes.
- `backend/src/main/java/com/quotehub/admin/entity/InfrastructureConnectionSnapshot.java`: snapshot version and publication metadata.
- `backend/src/main/java/com/quotehub/admin/entity/InfrastructureConnectionSnapshotRecord.java`: one masked connection fact plus safe locator coordinates.
- `backend/src/main/java/com/quotehub/admin/entity/InfrastructureConnectionSourceState.java`: latest safe source refresh status.
- `backend/src/main/java/com/quotehub/admin/mapper/InfrastructureConnectionSnapshotMapper.java`: staged publication and published snapshot queries.
- `backend/src/main/resources/mapper/InfrastructureConnectionSnapshotMapper.xml`: transactional MyBatis SQL for snapshot, record, and source-state storage.
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCodec.java`: JSON serialization boundary with secret-safety validation.
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotStore.java`: database-backed load, publish, locator lookup, source-state update, and verification update API.
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotStoreImpl.java`: transactional implementation of that API.
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionRefreshScheduler.java`: delayed startup refresh and hourly refresh.
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImpl.java`: L1 -> database -> discovery read path, publish ordering, and restart-safe locator lookup.
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCache.java`: explicit non-expiring restore input and updated-record access without changing its L1 responsibility.
- `backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java`: persistence and scheduling settings.
- `backend/src/main/resources/application.yml`: placeholder-only settings for the durable snapshot feature.
- `backend/src/test/java/com/quotehub/admin/mapper/InfrastructureConnectionSnapshotMapperContractTest.java`: DDL/mapper schema contract.
- `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCodecTest.java`: serialization and leak-prevention tests.
- `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotStoreImplTest.java`: staged publication, restore, last-success retention, and source-state tests.
- `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImplTest.java`: restart, database bootstrap, refresh, and locator fallback tests.
- `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionRefreshSchedulerTest.java`: scheduler feature-gate and failure-isolation tests.

## Durable Schema

`infra_connection_snapshot`

- `snapshot_version` is the externally visible stable version generated by the service.
- `status` is one of `BUILDING`, `PUBLISHED`, or `SUPERSEDED`.
- Exactly one row may be `PUBLISHED`; publication obtains a transaction lock, supersedes the current row, then publishes the candidate.
- `warnings_json` and `options_json` contain only safe list metadata.
- `record_count`, `last_attempt_at`, `last_success_at`, and publication timestamps power the page status without external discovery.

`infra_connection_snapshot_record`

- Unique key: `(snapshot_id, connection_id)`.
- `record_json` is the masked `InfrastructureConnectionVO` only.
- `connection_source_key`, Nacos coordinates, config format, category, and product type reconstruct `SourceLocator` after restart.
- Indexed environment/provider/product/parse/connectivity dimensions support future database-side filtering without changing this phase's in-memory `project(...)` behavior.
- Verification conclusion columns can be updated after a live probe without rewriting secret-bearing content.

`infra_connection_source_state`

- Unique key: `connection_source_key`.
- Stores safe display coordinates, state, reason code, duration, last attempt, and last success.
- A failed attempt updates `last_attempt_at` and failure state but never clears `last_success_at`.

### Task 1: Lock the DDL and Mapper Contract

**Requirements:** `EXEC-05`, `EXEC-06`, `EXEC-08`, `SNAP-02`, `SNAP-09`, `DB-02`, `DB-03`, `DB-05`

**Files:**

- Create: `scripts/sql/20260731_infrastructure_connection_snapshot.sql`
- Create: `backend/src/test/java/com/quotehub/admin/mapper/InfrastructureConnectionSnapshotMapperContractTest.java`

- [x] **Step 1: Write the failing mapper contract test**

Parse the SQL and mapper XML as text and assert the exact table/column/index names needed by later code. The test must assert:

```java
assertTrue(ddl.contains("CREATE TABLE IF NOT EXISTS infra_connection_snapshot"));
assertTrue(ddl.contains("CREATE TABLE IF NOT EXISTS infra_connection_snapshot_record"));
assertTrue(ddl.contains("CREATE TABLE IF NOT EXISTS infra_connection_source_state"));
assertTrue(ddl.contains("UNIQUE KEY uk_infra_connection_snapshot_version (snapshot_version)"));
assertTrue(ddl.contains("UNIQUE KEY uk_infra_connection_snapshot_record (snapshot_id, connection_id)"));
assertTrue(ddl.contains("UNIQUE KEY uk_infra_connection_source_state (connection_source_key)"));
assertFalse(ddl.toLowerCase(Locale.ROOT).contains("password"));
assertFalse(ddl.toLowerCase(Locale.ROOT).contains("secret_value"));
assertFalse(ddl.toLowerCase(Locale.ROOT).contains("raw_content"));
```

- [x] **Step 2: Run the contract test and verify RED**

Run:

```powershell
cd backend
mvn -q '-Dtest=InfrastructureConnectionSnapshotMapperContractTest' test
```

Expected: FAIL because the DDL and mapper do not exist.

- [x] **Step 3: Add the idempotent DDL file**

Create all three tables with `InnoDB`, `utf8mb4`, foreign keys from record to snapshot, the status and filter indexes described above, and comments explicitly saying data is masked/safe metadata. Use `datetime(3)` for timestamps and `json` for safe JSON payloads. Do not add a secret, plaintext connection-string, generated-file, or raw-content column.

The publication table must include:

```sql
id, snapshot_version, status, record_count, warnings_json, options_json,
last_attempt_at, last_success_at, published_at, superseded_at,
create_time, update_time
```

The record table must include:

```sql
id, snapshot_id, connection_id, connection_source_key,
environment, provider_type, product_type, category, parse_status,
connectivity_status, reason_code, last_verified_at, latency_ms,
verification_origin, verification_reusable_until,
region_id, instance_id, instance_name, namespace_id, namespace_name,
config_group, data_id, config_format, record_json, create_time, update_time
```

The source-state table must include:

```sql
id, connection_source_key, connection_id, environment, provider_type,
product_type, instance_name, namespace_name, config_group, data_id,
status, reason_code, last_attempt_at, last_success_at, duration_millis,
create_time, update_time
```

- [x] **Step 4: Re-run the contract test after Task 2 mapper creation**

Expected: PASS only after the mapper introduced in Task 2 references the same exact columns.

### Task 2: Add Persistence Entities and MyBatis Operations

**Requirements:** `EXEC-06`, `SNAP-02`, `SNAP-08`, `SNAP-09`, `DB-03`, `DB-05`

**Files:**

- Create: `backend/src/main/java/com/quotehub/admin/entity/InfrastructureConnectionSnapshot.java`
- Create: `backend/src/main/java/com/quotehub/admin/entity/InfrastructureConnectionSnapshotRecord.java`
- Create: `backend/src/main/java/com/quotehub/admin/entity/InfrastructureConnectionSourceState.java`
- Create: `backend/src/main/java/com/quotehub/admin/mapper/InfrastructureConnectionSnapshotMapper.java`
- Create: `backend/src/main/resources/mapper/InfrastructureConnectionSnapshotMapper.xml`
- Modify: `backend/src/test/java/com/quotehub/admin/mapper/InfrastructureConnectionSnapshotMapperContractTest.java`

- [x] **Step 1: Extend the RED contract test with mapper operation names**

Assert the XML contains these statements:

```java
assertMapperStatement(xml, "insertBuildingSnapshot");
assertMapperStatement(xml, "insertSnapshotRecords");
assertMapperStatement(xml, "selectPublishedSnapshotForUpdate");
assertMapperStatement(xml, "markPublishedSnapshotSuperseded");
assertMapperStatement(xml, "markSnapshotPublished");
assertMapperStatement(xml, "selectPublishedSnapshot");
assertMapperStatement(xml, "selectRecordsBySnapshotId");
assertMapperStatement(xml, "selectPublishedRecordByConnectionId");
assertMapperStatement(xml, "updatePublishedRecordVerification");
assertMapperStatement(xml, "upsertSourceState");
assertMapperStatement(xml, "selectAllSourceStates");
assertMapperStatement(xml, "deleteBuildingSnapshot");
```

- [x] **Step 2: Run the test and verify RED**

Expected: FAIL because the mapper API/XML does not exist.

- [x] **Step 3: Add the three Lombok entities**

Use `@Data`; use `Long`, `Integer`, `String`, and `LocalDateTime` fields matching the DDL. Add `@ToString.Exclude` to `recordJson` and every locator-coordinate field so diagnostics cannot dump persisted payloads or coordinates.

- [x] **Step 4: Add the mapper interface**

Use these exact method responsibilities:

```java
int insertBuildingSnapshot(@Param("snapshot") InfrastructureConnectionSnapshot snapshot);
int insertSnapshotRecords(@Param("records") List<InfrastructureConnectionSnapshotRecord> records);
InfrastructureConnectionSnapshot selectPublishedSnapshotForUpdate();
int markPublishedSnapshotSuperseded(@Param("snapshotId") Long snapshotId,
                                    @Param("supersededAt") LocalDateTime supersededAt);
int markSnapshotPublished(@Param("snapshotId") Long snapshotId,
                          @Param("publishedAt") LocalDateTime publishedAt);
InfrastructureConnectionSnapshot selectPublishedSnapshot();
List<InfrastructureConnectionSnapshotRecord> selectRecordsBySnapshotId(@Param("snapshotId") Long snapshotId);
InfrastructureConnectionSnapshotRecord selectPublishedRecordByConnectionId(@Param("connectionId") String connectionId);
int updatePublishedRecordVerification(@Param("record") InfrastructureConnectionSnapshotRecord record);
int upsertSourceState(@Param("state") InfrastructureConnectionSourceState state);
List<InfrastructureConnectionSourceState> selectAllSourceStates();
int deleteBuildingSnapshot(@Param("snapshotId") Long snapshotId);
```

- [x] **Step 5: Add the XML with explicit result maps and guarded batches**

`insertSnapshotRecords` must use `<foreach>` and callers must never invoke it with an empty list. `markPublishedSnapshotSuperseded` must update only `status = 'PUBLISHED'`. `markSnapshotPublished` must update only `status = 'BUILDING'`. `selectPublishedSnapshotForUpdate` must use `FOR UPDATE`. `selectPublishedRecordByConnectionId` must join the current `PUBLISHED` snapshot.

- [x] **Step 6: Run the mapper contract test**

Expected: PASS.

### Task 3: Enforce a Secret-Safe Serialization Boundary

**Requirements:** `EXEC-06`, `SAFE-10`, `SAFE-11`, `SAFE-13`, `SAFE-15`, `SNAP-09`, `DB-03`

**Files:**

- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCodec.java`
- Create: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCodecTest.java`

- [x] **Step 1: Write RED tests for round-trip and prohibited content**

Cover all of these cases:

```java
codec.encodeRecord(maskedRecord);
codec.decodeRecord(codec.encodeRecord(maskedRecord));
codec.encodeOptions(options);
codec.decodeOptions(codec.encodeOptions(options));
codec.encodeWarnings(Arrays.asList("safe warning"));
```

Assert structural equality after round-trip. Build malicious masked records whose detail field value contains `jdbc:mysql://user:password@host/db`, `secretKey=abc`, or a multiline Nacos body and assert `encodeRecord` throws `IllegalArgumentException` with a fixed safe message. Assert exception messages and `toString()` never include the tested value.

- [x] **Step 2: Run the codec test and verify RED**

Expected: FAIL because `InfrastructureConnectionSnapshotCodec` does not exist.

- [x] **Step 3: Implement the codec around the application `ObjectMapper`**

The codec must:

- serialize only `InfrastructureConnectionVO`, `InfrastructureConnectionOptionsVO`, and `List<String>`;
- reject any non-empty value in `detailFields` whose key is not already part of the existing safe masked-detail contract;
- reject URI user-info, password/secret/token/access-key assignment patterns, PEM markers, and payloads containing line breaks beyond safe warning text;
- cap a single record JSON at 64 KiB and the complete options/warnings JSON at 256 KiB;
- convert Jackson failures to `IllegalStateException("Infrastructure snapshot serialization failed")` without including payload text.

- [x] **Step 4: Run the codec test**

Expected: PASS.

### Task 4: Implement Atomic Publication and Restart Restore

**Requirements:** `SNAP-02`, `SNAP-04`, `SNAP-05`, `SNAP-08`, `SNAP-09`, `SNAP-10`, `DB-03`, `DB-04`

**Files:**

- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotStore.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotStoreImpl.java`
- Create: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotStoreImplTest.java`

- [x] **Step 1: Write RED store tests**

Mock the mapper and cover:

1. `loadPublished()` returns empty when there is no published row.
2. `loadPublished()` decodes records, options, warnings, source states, and safe locators.
3. `publish()` inserts `BUILDING`, inserts every record, locks the previous publication, supersedes it, and publishes the candidate in that order.
4. Zero records still publishes a valid empty snapshot without calling the batch insert.
5. Encoding or mapper failure deletes the candidate `BUILDING` row and leaves the previous publication untouched.
6. `findPublishedLocator(connectionId)` returns only coordinates from a record joined to `PUBLISHED`.
7. `updateSourceState` never clears a non-null prior `lastSuccessAt` on failure.
8. `updateVerification` changes only safe verification columns.

- [x] **Step 2: Run the test and verify RED**

Expected: FAIL because the store does not exist.

- [x] **Step 3: Define the store API**

```java
Optional<InfrastructureConnectionSnapshotCache.CachedSnapshot> loadPublished(Instant l1ExpiresAt);
void publish(InfrastructureConnectionListVO list,
             Map<String, SourceLocator> locators,
             Instant l1ExpiresAt);
Optional<SourceLocator> findPublishedLocator(String connectionId);
void updateSourceState(InfrastructureConnectionSourceStatusVO status);
List<InfrastructureConnectionSourceStatusVO> loadSourceStates();
void updateVerification(String connectionId, ConnectionVerificationResult result);
```

- [x] **Step 4: Implement publication with two narrow transactions**

Use a `TransactionTemplate` backed by the primary transaction manager:

1. Insert candidate header and records as `BUILDING`.
2. In one publication transaction, lock current `PUBLISHED`, supersede it, then mark candidate `PUBLISHED`.

If staging fails, delete the candidate. If publication fails, delete it in a cleanup transaction. Never delete or mutate the previous published records during candidate construction.

- [x] **Step 5: Rebuild `CachedSnapshot` on load**

Use persisted `record_json` for masked records and the explicit safe coordinate columns for `SourceLocator`. Set the returned list to `fromCache=true`, preserve `snapshotVersion`, `lastAttemptAt`, and `lastSuccessfulRefreshAt`, and use the caller-provided fresh L1 expiry instead of the old persisted cache expiry.

- [x] **Step 6: Run the store test**

Expected: PASS.

### Task 5: Make Database Publication the Connection-Center Fact Source

**Requirements:** `SAFE-10`, `SAFE-11`, `SAFE-13`, `PARSE-11`, `CONN-14`, `CONN-16`, `CONN-17`, `SNAP-01`, `SNAP-02`, `SNAP-04`, `SNAP-05`, `SNAP-07`, `SNAP-09`

**Files:**

- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImpl.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCache.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImplTest.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCacheTest.java`

- [x] **Step 1: Add RED restart and fallback tests**

Add these exact behaviors:

```java
listLoadsPublishedDatabaseSnapshotWithoutCallingResolverDiscovery();
listWarmsL1AfterDatabaseRestoreAndSecondListAvoidsDatabase();
listDiscoversOnlyWhenBothL1AndDatabaseAreEmpty();
successfulRefreshPublishesDatabaseBeforeReplacingL1();
failedPublicationLeavesPreviousL1AndPublishedDatabaseAvailable();
revealAfterRestartFindsPublishedLocatorWithoutAListRequest();
copyAfterRestartFindsPublishedLocatorWithoutAListRequest();
verificationHistoryAfterRestartFindsPublishedLocatorWithoutAListRequest();
liveVerificationUpdatesL1AndDurableVerificationFacts();
```

- [x] **Step 2: Run the focused tests and verify RED**

Run:

```powershell
cd backend
mvn -q '-Dtest=InfrastructureConnectionSnapshotCacheTest,InfrastructureConnectionServiceImplTest' test
```

Expected: new tests FAIL because the service knows only the JVM cache.

- [x] **Step 3: Add the store dependency without weakening existing constructors**

Production wiring must require `InfrastructureConnectionSnapshotStore`. Existing unit-test convenience constructors may receive an explicit no-op store fixture; do not hide missing production wiring behind `@Autowired(required=false)`.

- [x] **Step 4: Refactor discovery into candidate creation and publication**

The current `discover(...)` method must stop calling `cache.put(...)` directly. Return a small package-private `PreparedSnapshot` containing list, locators, and L1 expiry. The caller performs:

```java
PreparedSnapshot prepared = discoverCandidate(...);
snapshotStore.publish(prepared.getList(), prepared.getLocators(), prepared.getExpiresAt());
cache.put(key, prepared.toCachedSnapshot());
```

Database publication must complete before L1 replacement. A publication exception returns the still-available previous published snapshot when one exists and otherwise fails with a fixed safe `BizException`.

- [x] **Step 5: Implement the list read order**

Use this exact order under the existing single-flight coordination:

```text
valid L1 snapshot
  -> published database snapshot, then warm L1
  -> external discovery only when neither exists
```

Filtering remains the existing backend `project(fullSnapshot, effectiveQuery)` operation so all queries share one full durable snapshot.

- [x] **Step 6: Add restart-safe locator lookup**

Create one private `findLocator(connectionId, now)` helper that checks valid L1 first and then `snapshotStore.findPublishedLocator(connectionId)`. Use it in reveal, copy, verification history, batch export/template lookup, and connection verification paths. Do not duplicate database fallback logic.

- [x] **Step 7: Persist live verification conclusions**

After a successful cache `updateVerification`, call `snapshotStore.updateVerification`. A database update failure must not expose secrets or change authorization; return the live probe result but log a safe error code and allow the next hourly refresh/audit restore to heal it.

- [x] **Step 8: Run the focused tests**

Expected: PASS, including all existing cache/single-flight/last-success tests.

### Task 6: Persist Source Progress Without Losing Last Success

**Requirements:** `ENV-08`, `ENV-09`, `CONN-16`, `CONN-17`, `SNAP-07`, `SNAP-08`, `UX-02`, `UX-03`, `UX-08`

**Files:**

- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImpl.java`
- Modify: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionSourceStatusVO.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImplTest.java`
- Modify: `frontend/src/api/infrastructure.ts`
- Modify: `frontend/src/pages/infrastructure/connectionProgress.ts`
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- Modify: `frontend/tests/connectionProgress.test.ts`

- [x] **Step 1: Add RED backend tests for status retention**

Assert a source transition `RUNNING -> COMPLETED` persists both attempt and success timestamps. Assert `RUNNING -> FAILED` updates the attempt and reason but preserves the previous success timestamp. Assert list bootstrap merges the current durable source states into the restored published list.

- [x] **Step 2: Add RED frontend tests for durable status copy**

Cover page state labels:

- `PUBLISHED`: “已发布快照” with the last successful refresh time.
- current source failed with older success: “本次失败，继续使用上次成功结果”.
- `BUILDING`: “后台刷新中” without blocking the table.
- no snapshot: “尚无已发布快照” with a refresh action for authorized users.

- [x] **Step 3: Persist every emitted safe source transition**

Extend the existing progress observer composition so WebSocket progress and `snapshotStore.updateSourceState(...)` both receive the same safe status object. Persistence failure must be isolated per source and must not abort discovery.

- [x] **Step 4: Render snapshot freshness separately from source health**

Do not replace the table with a loading spinner during refresh. Keep the last published rows visible, show refresh progress in the existing progress area, and label stale source rows with the retained-result explanation.

- [x] **Step 5: Run backend and frontend focused tests**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureConnectionServiceImplTest,InfrastructureConnectionSnapshotStoreImplTest' test
cd ..\frontend
node --test tests/connectionProgress.test.ts tests/connectionsPageContract.test.ts
```

Expected: PASS.

### Task 7: Add Restart-Safe Hourly Refresh Scheduling

**Requirements:** `EXEC-03`, `PARSE-11`, `SNAP-06`, `SNAP-07`, `SNAP-08`

**Files:**

- Modify: `backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java`
- Modify: `backend/src/main/resources/application.yml`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionRefreshScheduler.java`
- Create: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionRefreshSchedulerTest.java`

- [x] **Step 1: Write RED scheduler tests**

Cover:

```java
disabledInfrastructureSkipsRefresh();
disabledPersistenceSkipsRefresh();
enabledSchedulerRefreshesTheFullUnfilteredSnapshot();
refreshFailureIsLoggedAndDoesNotEscapeScheduledInvocation();
overlappingInvocationIsSkippedBySingleNodeGuard();
```

- [x] **Step 2: Run the scheduler test and verify RED**

Expected: FAIL because the scheduler does not exist.

- [x] **Step 3: Add properties and placeholder-only YAML**

Add under `quotehub.infrastructure.connection-snapshot`:

```yaml
enabled: ${QUOTEHUB_INFRA_CONNECTION_SNAPSHOT_ENABLED:false}
refresh-initial-delay-millis: ${QUOTEHUB_INFRA_CONNECTION_REFRESH_INITIAL_DELAY_MILLIS:60000}
refresh-fixed-delay-millis: ${QUOTEHUB_INFRA_CONNECTION_REFRESH_FIXED_DELAY_MILLIS:3600000}
```

Validate initial delay from 10 seconds to 30 minutes and fixed delay from 5 minutes to 24 hours. Do not add any endpoint or credential configuration.

- [x] **Step 4: Implement the single-node scheduler guard**

Use an `AtomicBoolean` to skip overlap within one JVM. Call `service.refresh(new InfrastructureConnectionQuery())`. Log only fixed status/reason codes and elapsed milliseconds. Do not log query results, locators, endpoints, principals, warnings, or exception messages that could contain source values.

- [x] **Step 5: Run the scheduler test**

Expected: PASS.

### Task 8: Preflight and Execute the QuoteHub DDL

**Requirements:** `EXEC-05`, `EXEC-06`, `DB-01`, `DB-02`, `DB-05`

**Files:**

- Verify: `scripts/sql/20260731_infrastructure_connection_snapshot.sql`

- [x] **Step 1: Re-read live schema without printing `.env`**

Run serially:

```powershell
& 'C:\Program Files\Python311\python.exe' scripts/db_tool.py tables --format json
& 'C:\Program Files\Python311\python.exe' scripts/db_tool.py sql "SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('infra_connection_snapshot','infra_connection_snapshot_record','infra_connection_source_state') ORDER BY TABLE_NAME, ORDINAL_POSITION" --format json
```

Expected before first execution: none of the three tables exists.

- [x] **Step 2: Validate DDL text and request exact approval**

Run:

```powershell
rg -n -i "password|secret_value|raw_content|token|access_key" scripts/sql/20260731_infrastructure_connection_snapshot.sql
```

Expected: no prohibited storage columns. Present the exact table names and ask the user to approve executing this specific file. Stop here until explicit approval is received.

- [x] **Step 3: Execute only after exact approval**

Use `scripts/db_tool.py sql` with the DDL statements and `--execute`; do not open `.env`. Execute statements one at a time so a failure identifies the exact table. Never use `DROP`, `TRUNCATE`, or destructive migration statements.

- [x] **Step 4: Verify live schema and indexes**

Query `information_schema.COLUMNS`, `information_schema.STATISTICS`, and `information_schema.REFERENTIAL_CONSTRAINTS`. Assert all expected columns/indexes exist and no secret-bearing column exists.

### Task 9: End-to-End Restart and Product Acceptance

**Requirements:** `EXEC-03`, `EXEC-06`, `SAFE-11`, `ENV-08`, `ENV-09`, `SNAP-05`, `SNAP-07`, `SNAP-08`, `SNAP-09`, `SNAP-12`, `UX-02`, `UX-03`, `UX-07`, `UX-08`, `VERIFY-01`, `VERIFY-05`, `VERIFY-06`, `VERIFY-11`, `VERIFY-12`, `VERIFY-13`, `DB-05`

**Files:**

- Verify only unless a focused defect is found in the files listed by prior tasks.

- [x] **Step 1: Run focused backend tests**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureConnectionSnapshotMapperContractTest,InfrastructureConnectionSnapshotCodecTest,InfrastructureConnectionSnapshotStoreImplTest,InfrastructureConnectionSnapshotCacheTest,InfrastructureConnectionServiceImplTest,InfrastructureConnectionRefreshSchedulerTest,InfrastructureConnectionControllerTest' test
```

Expected: PASS.

- [x] **Step 2: Run frontend infrastructure tests**

```powershell
cd frontend
node --test tests/infrastructureApiContract.test.ts tests/connectionProgress.test.ts tests/connectionsPageContract.test.ts tests/connectionsView.test.ts
```

Expected: PASS.

- [x] **Step 3: Run builds and diff hygiene**

```powershell
cd backend
mvn -q -DskipTests compile
cd ..\frontend
npm run build
cd ..
git diff --check
```

Expected: all commands PASS. Existing unrelated dirty files remain untouched.

- [x] **Step 4: Publish one real masked snapshot**

With the local backend authenticated and the snapshot feature enabled, trigger one authorized connection refresh. Verify database counts only:

```sql
SELECT status, COUNT(*) FROM infra_connection_snapshot GROUP BY status;
SELECT COUNT(*) FROM infra_connection_snapshot_record r
JOIN infra_connection_snapshot s ON s.id = r.snapshot_id
WHERE s.status = 'PUBLISHED';
SELECT status, COUNT(*) FROM infra_connection_source_state GROUP BY status;
```

Do not select or print `record_json` or locator columns during acceptance.

- [x] **Step 5: Verify restart behavior**

Record the published snapshot version, stop and restart only the backend, then open `/infrastructure/connections`. Acceptance criteria:

- first table content appears from the published snapshot without a Nacos discovery request;
- snapshot version remains identical across restart;
- `fromCache` is true and freshness timestamps remain visible;
- the page remains usable while an hourly/manual refresh runs;
- failed sources retain the last successful rows and show a clear retained-result label;
- an authorized secret/copy action can resolve a fresh source through the restored locator without the secret ever being read from the snapshot tables.

- [x] **Step 6: Verify narrow desktop layout**

At 1440x900 and 390x844, verify the connection table owns vertical scrolling, `window.scrollY` remains 0, source health and snapshot freshness do not overlap, refresh progress does not resize the table, and no secret is rendered until an explicit authorized action.

## Completion Gate

- [x] A process restart serves the last `PUBLISHED` connection snapshot without external discovery.
- [x] Full discovery is never request-triggered while a published snapshot exists.
- [x] Manual and hourly refresh publish only complete candidates and preserve the last success on failure.
- [x] Source status distinguishes current failure from last successful data.
- [x] Secret values, raw configuration bodies, and generated credential files are absent from all three tables and logs.
- [x] Restart-safe reveal/copy uses fresh upstream content through a restored safe locator.
- [x] Focused backend/frontend tests, compile/build, `git diff --check`, and real browser restart acceptance pass.

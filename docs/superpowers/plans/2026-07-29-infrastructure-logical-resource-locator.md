# Infrastructure Logical Resource Locator Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` to implement this plan task-by-task. The user requires serial execution, so do not use subagents. This worktree contains extensive uncommitted infrastructure work; replace commit steps with verification checkpoints and do not stage, commit, merge, push, clean, or switch branches.

**Goal:** Turn the resource locator into a logical-resource workbench that conservatively groups real database shards by name and structure, while finishing actionable connection-parse diagnostics without exposing runtime secrets or write capability.

**Architecture:** Keep every physical catalog row and its existing `resource_key`, then add logical-name, logical-family, structure-fingerprint, and shard-pattern fields during read-only metadata scanning. Search groups by the persisted logical family while detail responses retain structure variants and every authorized physical location; old rows without the new fields remain independent physical resources. Connection parsing continues through parser-specific reason codes, and both pages use the existing HTTP-first-query plus shared WebSocket refresh flow.

**Tech Stack:** Spring Boot 2.7.18, Java 8, JDBC system metadata, MyBatis XML, MySQL/PostgreSQL, React 19, TypeScript 5.9, Ant Design 6, Node test runner, Vite, in-app browser E2E.

---

## Execution Constraints

- Work only in `D:\idea_project\quotehub\.worktrees\infrastructure-validation` on `codex/infrastructure-validation`.
- Never read, print, or export `.env` or `.env.*`; `scripts/db_tool.py` may load it internally.
- Use `C:\Program Files\Python311\python.exe` for database-tool commands.
- Do not execute catalog DDL until the schema has been re-read, the dry contract is reviewed, and the user explicitly approves execution.
- Metadata scans may query only database system catalogs. They must not read business rows, execute DDL/DML, consume messages, or fetch Elasticsearch documents.
- Do not return raw DDL, comments, raw default literals, credentials, production connection strings, or configuration bodies.
- Production actions remain server-side and read-only. Test environments may use approved read/write credentials, but this feature still performs read-only metadata queries.

## File Map

| File | Responsibility |
|---|---|
| `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureShardPattern.java` | Closed shard-pattern vocabulary. |
| `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureStructureStatus.java` | Closed structure-health vocabulary returned to the UI. |
| `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/LogicalTableNameClassifier.java` | Conservative suffix classification with no catalog or JDBC concerns. |
| `backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseTableStructureFingerprint.java` | Normalizes ordered column/index metadata and produces SHA-256 fingerprints. |
| `backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseResourceScanner.java` | Streams fixed system metadata queries, fingerprints tables, and confirms multi-member shard families. |
| `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/ScannedInfrastructureResource.java` | Carries physical identity plus scan-derived logical metadata. |
| `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceKeyFactory.java` | Generates the stable logical-family key from product/type/parent/logical name. |
| `backend/src/main/java/com/quotehub/admin/entity/InfrastructureResourceCatalog.java` | Maps the four additive catalog columns. |
| `backend/src/main/resources/mapper/InfrastructureResourceCatalogMapper.xml` | Persists logical metadata and groups/searches by logical family with legacy fallback. |
| `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceCatalogServiceImpl.java` | Validates and persists scan-derived logical metadata. |
| `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceLocatorServiceImpl.java` | Builds logical summaries, structure variants, physical locations, and filtered metrics. |
| `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceGroupVO.java` | Logical-family list model. |
| `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceStructureVariantVO.java` | Safe structure-variant detail model. |
| `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceLocationVO.java` | Adds physical/logical names and safe variant identity. |
| `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceDetailVO.java` | Returns summary, variants, physical locations, and source states. |
| `backend/src/main/java/com/quotehub/admin/vo/InfrastructureTableMetadataVO.java` | Safe on-demand column/index metadata for one authorized structure variant. |
| `scripts/sql/20260729_infrastructure_logical_resource_catalog.sql` | Reviewed additive DDL only; never auto-executed. |
| `frontend/src/api/infrastructure.ts` | Typed logical-family and detail contracts. |
| `frontend/src/pages/infrastructure/resourceLocatorView.ts` | Pure status, structure, count, and detail projection helpers. |
| `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx` | Productized search, metrics, results, detail tabs, and progressive states. |
| `frontend/src/pages/infrastructure/infrastructure.css` | Stable workbench layout, responsive detail, and table-internal scrolling. |
| Parser and connection-center files listed in Tasks 9-10 | Exact reason codes, failure KPI, and full-refresh snapshot behavior. |

### Task 1: Conservative Logical Table Name Classification

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureShardPattern.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/LogicalTableNameClassifier.java`
- Create: `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/LogicalTableNameClassifierTest.java`

- [ ] **Step 1: Write the failing name-classifier tests**

```java
class LogicalTableNameClassifierTest {
    private final LogicalTableNameClassifier classifier = new LogicalTableNameClassifier();

    @ParameterizedTest
    @CsvSource({
            "orders_00,orders,NUMERIC_SLOT",
            "orders_0001,orders,NUMERIC_SLOT",
            "orders_202601,orders,MONTH",
            "orders_2026_01,orders,MONTH",
            "orders_20260131,orders,DAY",
            "orders_2026_01_31,orders,DAY"
    })
    void classifiesSupportedSuffixes(String physical, String logical, String pattern) {
        LogicalTableNameClassifier.Match result = classifier.classify(physical);
        assertTrue(result.isCandidate());
        assertEquals(logical, result.getLogicalName());
        assertEquals(InfrastructureShardPattern.valueOf(pattern), result.getPattern());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "report2", "01_audit_result", "orders_a8f2", "orders_1",
            "orders_202613", "orders_20260230", "orders"
    })
    void keepsAmbiguousNamesPhysical(String physical) {
        LogicalTableNameClassifier.Match result = classifier.classify(physical);
        assertFalse(result.isCandidate());
        assertEquals(physical, result.getLogicalName());
        assertEquals(InfrastructureShardPattern.PHYSICAL_ONLY, result.getPattern());
    }
}
```

- [ ] **Step 2: Run the focused test and confirm RED**

Run from `backend`:

```powershell
mvn -q '-Dtest=LogicalTableNameClassifierTest' test
```

Expected: compilation fails because the classifier and enum do not exist.

- [ ] **Step 3: Implement the closed pattern enum and conservative classifier**

```java
public enum InfrastructureShardPattern {
    NUMERIC_SLOT, MONTH, DAY, PHYSICAL_ONLY
}
```

`LogicalTableNameClassifier#classify(String)` must apply patterns in `DAY`, `MONTH`, then `NUMERIC_SLOT` order, validate real calendar dates/months, require an underscore before every suffix, require a non-empty base ending in an alphanumeric character, and return an immutable `Match(logicalName, pattern, candidate)`. Numeric slots accept exactly 2 or 4 digits only after date/month patterns have been rejected; this keeps `orders_1` physical.

```java
public Match classify(String tableName) {
    String name = requireSafeName(tableName);
    Match day = matchDay(name);
    if (day != null) return day;
    Match month = matchMonth(name);
    if (month != null) return month;
    Matcher slot = NUMERIC_SLOT.matcher(name);
    if (slot.matches()) {
        return Match.candidate(slot.group(1), InfrastructureShardPattern.NUMERIC_SLOT);
    }
    return Match.physical(name);
}
```

- [ ] **Step 4: Run classifier tests and confirm GREEN**

```powershell
mvn -q '-Dtest=LogicalTableNameClassifierTest' test
```

Expected: all supported examples and every false-positive guard pass.

- [ ] **Step 5: Verification checkpoint**

Run `git diff --check` and inspect only the three Task 1 files. Do not stage or commit.

### Task 2: Stable Database Structure Fingerprints

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseTableStructureFingerprint.java`
- Create: `backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseTableStructureFingerprintTest.java`

- [ ] **Step 1: Write failing fingerprint tests**

```java
class DatabaseTableStructureFingerprintTest {
    @Test
    void signatureDependsOnlyOnOrderedStructuralMetadata() {
        String first = DatabaseTableStructureFingerprint.create()
                .column(1, "id", "bigint", null, 19, 0, false, false, true)
                .indexColumn("PRIMARY", true, true, 1, "id", null)
                .sha256();
        String second = DatabaseTableStructureFingerprint.create()
                .column(1, "id", "BIGINT", null, 19, 0, false, false, true)
                .indexColumn("PRIMARY", true, true, 1, "id", null)
                .sha256();
        assertEquals(first, second);
    }

    @Test
    void changesForColumnOrderNullabilityAndOrderedIndexes() {
        String baseline = DatabaseTableStructureFingerprint.create()
                .column(1, "id", "bigint", null, 19, 0, false, false, true)
                .column(2, "amount", "decimal", null, 18, 4, true, false, false)
                .indexColumn("PRIMARY", true, true, 1, "id", null).sha256();
        String reordered = DatabaseTableStructureFingerprint.create()
                .column(1, "amount", "decimal", null, 18, 4, true, false, false)
                .column(2, "id", "bigint", null, 19, 0, false, false, true)
                .indexColumn("PRIMARY", true, true, 1, "id", null).sha256();
        String nullable = DatabaseTableStructureFingerprint.create()
                .column(1, "id", "bigint", null, 19, 0, true, false, true)
                .column(2, "amount", "decimal", null, 18, 4, true, false, false)
                .indexColumn("PRIMARY", true, true, 1, "id", null).sha256();
        String anotherIndex = DatabaseTableStructureFingerprint.create()
                .column(1, "id", "bigint", null, 19, 0, false, false, true)
                .column(2, "amount", "decimal", null, 18, 4, true, false, false)
                .indexColumn("PRIMARY", true, true, 1, "amount", null).sha256();
        assertNotEquals(baseline, reordered);
        assertNotEquals(baseline, nullable);
        assertNotEquals(baseline, anotherIndex);
    }

    @Test
    void fingerprintIsLowercaseSha256AndToStringNeverLeaksMetadata() {
        DatabaseTableStructureFingerprint structure = DatabaseTableStructureFingerprint.create()
                .column(1, "secret_name", "varchar", 32L, null, null,
                        false, false, false);
        assertTrue(structure.sha256().matches("[0-9a-f]{64}"));
        assertFalse(structure.toString().contains("secret_name"));
    }
}
```

- [ ] **Step 2: Run the focused test and confirm RED**

```powershell
mvn -q '-Dtest=DatabaseTableStructureFingerprintTest' test
```

Expected: compilation fails because the fingerprint builder does not exist.

- [ ] **Step 3: Implement canonical signatures and SHA-256 output**

Create a package-private builder with these exact entry points:

```java
public final class DatabaseTableStructureFingerprint {
    public static DatabaseTableStructureFingerprint create();

    public DatabaseTableStructureFingerprint column(
            int position, String name, String normalizedType,
            Long length, Integer precision, Integer scale,
            boolean nullable, boolean generated, boolean autoIncrement);

    public DatabaseTableStructureFingerprint indexColumn(
            String indexName, boolean primary, boolean unique,
            int position, String columnIdentity, Integer prefixLength);

    public String sha256();
}
```

Canonicalize with length-prefixed UTF-8 tokens, sort columns by ordinal position and indexes by primary/unique/name/position, normalize type names with `Locale.ROOT`, and hash the canonical byte stream. Do not accept or retain table comments, column comments, database names, table names, statistics, raw defaults, or current auto-increment values. Override `toString()` to return only counts and the fingerprint prefix.

- [ ] **Step 4: Run fingerprint tests and confirm GREEN**

```powershell
mvn -q '-Dtest=DatabaseTableStructureFingerprintTest' test
```

Expected: deterministic SHA-256 tests pass and metadata does not appear in `toString()`.

- [ ] **Step 5: Verification checkpoint**

Run `git diff --check`; inspect that the new class imports only JDK APIs and contains no logging.

### Task 3: Stream MySQL/PostgreSQL Metadata and Confirm Families

**Files:**
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/ScannedInfrastructureResource.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseResourceScanner.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseResourceScannerTest.java`

- [ ] **Step 1: Add failing scanner tests for structure, grouping, and query safety**

Add proxy-result fixtures that return ordered tables, columns, and index rows, then assert:

```java
assertAll(
    () -> assertEquals("orders", byName("orders_00").getLogicalResourceName()),
    () -> assertEquals("orders", byName("orders_01").getLogicalResourceName()),
    () -> assertEquals(InfrastructureShardPattern.NUMERIC_SLOT,
            byName("orders_00").getShardPattern()),
    () -> assertEquals(byName("orders_00").getStructureFingerprint(),
            byName("orders_01").getStructureFingerprint()),
    () -> assertEquals("orders_02", byName("orders_02").getLogicalResourceName())
);
```

Use `orders_02` with a different fingerprint to prove it is not declared structure-consistent. Add negative assertions that every executed SQL starts with `SELECT`, targets `information_schema` or `pg_catalog`, and never contains `SHOW CREATE`, `INSERT`, `UPDATE`, `DELETE`, `ALTER`, `DROP`, or a business table in a `FROM` clause. Assert a fixed query count per database source so a table-count increase cannot create N+1 calls.

- [ ] **Step 2: Run scanner tests and confirm RED**

```powershell
mvn -q '-Dtest=DatabaseResourceScannerTest' test
```

Expected: tests fail because scanned resources have no logical metadata and the scanner does not read column/index metadata.

- [ ] **Step 3: Extend the scanned-resource model**

Add immutable builder fields:

```java
String logicalResourceName;
String structureFingerprint;
InfrastructureShardPattern shardPattern;
```

The constructor must default `logicalResourceName` to `resourceName`, `structureFingerprint` to `null`, and `shardPattern` to `PHYSICAL_ONLY`, preserving every non-database scanner.

- [ ] **Step 4: Add fixed ordered metadata SQL**

Add `MYSQL_COLUMNS_SQL`, `MYSQL_INDEXES_SQL`, `POSTGRES_COLUMNS_SQL`, and `POSTGRES_INDEXES_SQL`. Each query must filter system schemas and order by `schema/table/ordinal`. PostgreSQL index rows may use `pg_get_indexdef(indexrelid, ordinal, true)` only as an in-memory signature token for expression indexes; never store or log that token.

- [ ] **Step 5: Implement bounded streaming aggregation**

Use `PreparedStatement#setFetchSize` and consume each ordered result once into a map keyed by `schema + '\u0000' + table`. Build fingerprints only from the metadata signatures, then classify names within the same parent path. Confirm a logical family only when at least two members share the same candidate base and suffix pattern; assign the candidate logical name to all family members, including members with a different fingerprint so later code can report `STRUCTURE_DRIFT`. Singleton candidates remain `PHYSICAL_ONLY` with their physical name.

- [ ] **Step 6: Run scanner and identity regressions**

```powershell
mvn -q '-Dtest=DatabaseResourceScannerTest,InfrastructureResourceIdentityValidatorTest,InfrastructureResourceCatalogServiceImplTest' test
```

Expected: all tests pass; query count remains constant and no business-row query appears.

- [ ] **Step 7: Verification checkpoint**

Inspect `DatabaseResourceScanner` for exactly the fixed metadata queries and no per-table query loop. Run `git diff --check`; do not stage or commit.

### Task 4: Additive Catalog Schema and Persistence Contract

**Files:**
- Create: `scripts/sql/20260729_infrastructure_logical_resource_catalog.sql`
- Modify: `backend/src/main/java/com/quotehub/admin/entity/InfrastructureResourceCatalog.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceKeyFactory.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceCatalogServiceImpl.java`
- Modify: `backend/src/main/java/com/quotehub/admin/mapper/InfrastructureResourceCatalogMapper.java`
- Modify: `backend/src/main/resources/mapper/InfrastructureResourceCatalogMapper.xml`
- Modify: `backend/src/test/java/com/quotehub/admin/mapper/InfrastructureResourceMapperContractTest.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceCatalogServiceImplTest.java`

- [ ] **Step 1: Re-read the live schema without opening `.env`**

```powershell
& 'C:\Program Files\Python311\python.exe' scripts/db_tool.py schema infra_resource_catalog
```

Expected: the four logical fields are absent before DDL. Capture only column names/types in working notes; do not expose connection configuration.

- [ ] **Step 2: Write failing mapper and service contract tests**

Assert the result map, base columns, insert, and duplicate-key update all include the four new fields. Assert catalog conversion produces a 64-character logical-family key that is identical across environments/providers for the same `productType + resourceType + parentPath + logicalResourceName`, but differs for another parent path.

```java
assertEquals(first.getLogicalFamilyKey(), sameFamilyOtherEnvironment.getLogicalFamilyKey());
assertNotEquals(first.getLogicalFamilyKey(), anotherSchema.getLogicalFamilyKey());
assertEquals("orders", first.getLogicalResourceName());
assertTrue(first.getStructureFingerprint().matches("[0-9a-f]{64}"));
```

- [ ] **Step 3: Run persistence tests and confirm RED**

```powershell
mvn -q '-Dtest=InfrastructureResourceMapperContractTest,InfrastructureResourceCatalogServiceImplTest' test
```

Expected: tests fail because the entity/mapper do not persist logical metadata.

- [ ] **Step 4: Create the reviewed additive DDL file**

```sql
ALTER TABLE infra_resource_catalog
  ADD COLUMN logical_resource_name VARCHAR(256) NULL AFTER resource_name,
  ADD COLUMN logical_family_key CHAR(64) NULL AFTER logical_resource_name,
  ADD COLUMN structure_fingerprint CHAR(64) NULL AFTER logical_family_key,
  ADD COLUMN shard_pattern VARCHAR(32) NULL AFTER structure_fingerprint,
  ADD INDEX idx_infra_resource_logical_family
    (catalog_origin, active, product_type, resource_type, logical_family_key),
  ADD INDEX idx_infra_resource_logical_name
    (catalog_origin, active, logical_resource_name);
```

Do not add a data backfill. Do not execute this file during this task.

- [ ] **Step 5: Persist validated logical metadata with safe legacy fallback**

Add entity properties with the exact names in the DDL. Add `InfrastructureResourceKeyFactory#logicalFamilyKey(productType, resourceType, parentPath, logicalResourceName)` using the existing length-prefixed SHA-256 convention. In `toEntity`, set logical name/family/fingerprint/pattern only after validating names, enum membership, and lowercase 64-character hashes. Old selected rows with null logical fields are valid and must remain independently addressable.

- [ ] **Step 6: Run persistence contracts and confirm GREEN**

```powershell
mvn -q '-Dtest=InfrastructureResourceMapperContractTest,InfrastructureResourceCatalogServiceImplTest' test
```

Expected: mapper/service tests pass without connecting to the live database.

- [ ] **Step 7: DDL approval gate**

Show the user the schema delta, index impact, and rollback SQL (`DROP INDEX` then `DROP COLUMN` in reverse order). Stop before execution unless the user explicitly authorizes `db_tool.py sql ... --execute` for this exact DDL.

### Task 5: Logical Search, Legacy Fallback, and Structure Variants

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureStructureStatus.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceStructureVariantVO.java`
- Modify: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceGroupVO.java`
- Modify: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceLocationVO.java`
- Modify: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceDetailVO.java`
- Modify: `backend/src/main/java/com/quotehub/admin/mapper/InfrastructureResourceCatalogMapper.java`
- Modify: `backend/src/main/resources/mapper/InfrastructureResourceCatalogMapper.xml`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceLocatorServiceImpl.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceLocatorServiceImplTest.java`
- Modify: `backend/src/test/java/com/quotehub/admin/mapper/InfrastructureResourceMapperContractTest.java`

- [ ] **Step 1: Write failing logical-search and detail tests**

Cover these exact outcomes:

```java
assertEquals(1, search("orders").getRecords().size());
assertEquals(32, family.getPhysicalResourceCount());
assertEquals(2, family.getStructureVariantCount());
assertEquals(InfrastructureStructureStatus.STRUCTURE_DRIFT, family.getStructureStatus());
assertEquals(Arrays.asList(NUMERIC_SLOT), family.getShardPatterns());
assertEquals(2, detail.getStructureVariants().size());
assertTrue(detail.getLocations().stream()
        .anyMatch(row -> "orders_17".equals(row.getPhysicalResourceName())));
```

Also prove that a keyword matching only `orders_17` returns the `orders` family; different `parentPath` rows do not merge; and null `logicalFamilyKey` rows each form their own group with `UNFINGERPRINTED` status.

- [ ] **Step 2: Run locator tests and confirm RED**

```powershell
mvn -q '-Dtest=InfrastructureResourceLocatorServiceImplTest,InfrastructureResourceMapperContractTest' test
```

Expected: tests fail because grouping is still physical and detail has no variant model.

- [ ] **Step 3: Change mapper grouping without losing physical traceability**

Search keywords must match `(logical_resource_name LIKE ... OR resource_name LIKE ...)`. Group by `COALESCE(logical_family_key, resource_key)` so old rows cannot merge. The representative row remains a physical row. Replace `selectGroupLocations(product,type,name,parent)` with:

```java
List<InfrastructureResourceCatalog> selectLogicalFamilyLocations(
        InfrastructureCatalogOrigin origin,
        String logicalFamilyKey,
        String resourceKey);
```

The XML uses `<choose>`: query `logical_family_key` when present, otherwise query the exact representative `resource_key`.

- [ ] **Step 4: Build safe summaries and variants**

`InfrastructureResourceGroupVO` adds `logicalResourceName`, `physicalResourceCount`, `structureVariantCount`, `InfrastructureStructureStatus structureStatus`, `List<InfrastructureShardPattern> shardPatterns`, and `databaseCount`. `InfrastructureResourceLocationVO` adds `physicalResourceName`, `logicalResourceName`, `structureVariantId`, and `shardPattern`. Variant IDs are the first 12 hexadecimal characters of the fingerprint; missing fingerprints use `unfingerprinted` and never expose metadata text.

Structure status rules are exact:

```java
if (resourceType != TABLE) return NOT_APPLICABLE;
if (any fingerprint is null) return UNFINGERPRINTED;
if (distinct fingerprints > 1) return STRUCTURE_DRIFT;
return CONSISTENT;
```

- [ ] **Step 5: Run logical locator tests and confirm GREEN**

```powershell
mvn -q '-Dtest=InfrastructureResourceLocatorServiceImplTest,InfrastructureResourceMapperContractTest,InfrastructureResourceLocatorControllerTest' test
```

Expected: logical pagination, physical-name search, legacy fallback, parent-path isolation, and structure variants pass.

- [ ] **Step 6: Verification checkpoint**

Inspect SQL grouping and count queries side by side; both must use the same logical identity expression and trusted-location filter. Run `git diff --check`.

### Task 6: On-Demand Table Column and Index Metadata

**Files:**
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/InfrastructureResourceScanner.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseResourceScanner.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureTableMetadataVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureTableColumnVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureTableIndexVO.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/InfrastructureResourceLocatorService.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceLocatorServiceImpl.java`
- Modify: `backend/src/main/java/com/quotehub/admin/controller/InfrastructureResourceLocatorController.java`
- Modify: focused scanner/service/controller tests

- [ ] **Step 1: Write failing authorization and metadata-response tests**

Cover an authorized TABLE variant, non-TABLE rejection, unknown/wrong-family variant rejection, production read-only policy, and a source failure that leaves directory detail usable. Assert the safe response includes column/index ordering but cannot serialize raw defaults, comments, DDL, index expressions, endpoint, username, or password fields.

```java
InfrastructureTableMetadataVO metadata = service.tableMetadata(
        representativeResourceKey, "a1b2c3d4e5f6", access);
assertEquals("orders_00", metadata.getPhysicalResourceName());
assertEquals("id", metadata.getColumns().get(0).getName());
assertEquals(1, metadata.getColumns().get(0).getPrimaryKeyPosition());
assertEquals(Arrays.asList("tenant_id", "created_at"),
        metadata.getIndexes().get(0).getColumns());
assertFalse(objectMapper.writeValueAsString(metadata).matches(
        ".*(default|comment|ddl|expression|endpoint|username|password).*"));
```

- [ ] **Step 2: Run focused tests and confirm RED**

```powershell
mvn -q '-Dtest=DatabaseResourceScannerTest,InfrastructureResourceLocatorServiceImplTest,InfrastructureResourceLocatorControllerTest' test
```

Expected: tests fail because the metadata reader, service method, endpoint, and safe VOs do not exist.

- [ ] **Step 3: Add exact-table system metadata queries**

Extend the scanner interface with an optional table-metadata method and implement it only in `DatabaseResourceScanner`. Use prepared statements with bound `schema` and `table` for MySQL/PostgreSQL columns, primary keys, and indexes. Reuse the same normalization semantics as the scan-time fingerprint. Query only `information_schema`/`pg_catalog`; never issue `SHOW CREATE`, never select from the target business table, and never return the PostgreSQL expression token used internally for fingerprinting.

- [ ] **Step 4: Enforce family, variant, and scope authorization**

`InfrastructureResourceLocatorServiceImpl#tableMetadata(resourceKey, structureVariantId, access)` must load the representative, resolve only authorized logical-family locations, select a TABLE row whose fingerprint begins with the exact 12-character lowercase variant ID, rerun production-location policy, and call the registered database scanner. A short ID collision inside the family fails closed instead of choosing arbitrarily.

- [ ] **Step 5: Expose one read-only detail endpoint**

Add `GET /api/infrastructure/resource-locator/{resourceKey}/table-metadata?structureVariantId=...`. Return `Result<InfrastructureTableMetadataVO>`, apply `@AuditLog(module = "基础设施资源定位", action = "查看表元信息")`, and retain the infrastructure no-store response policy.

- [ ] **Step 6: Run metadata security and behavior regressions**

```powershell
mvn -q '-Dtest=DatabaseResourceScannerTest,InfrastructureResourceLocatorServiceImplTest,InfrastructureResourceLocatorControllerTest,InfrastructureNoStoreSecurityIntegrationTest' test
```

Expected: authorized metadata is ordered and safe; cross-family, ambiguous variant, non-TABLE, and production-policy bypass attempts fail closed.

- [ ] **Step 7: Verification checkpoint**

Search the response VOs and controller JSON contract for raw-default/comment/DDL/expression/connection fields. Inspect every metadata SQL for bound identity predicates and system-catalog-only `FROM` clauses.

### Task 7: Productized Frontend Contracts and Pure View Logic

**Files:**
- Modify: `frontend/src/api/infrastructure.ts`
- Modify: `frontend/src/pages/infrastructure/resourceLocatorView.ts`
- Modify: `frontend/tests/resourceLocatorView.test.ts`
- Modify: `frontend/tests/infrastructureApiContract.test.ts`

- [ ] **Step 1: Write failing TypeScript behavior tests**

```typescript
test('presents logical shard and drift status without hiding physical scale', () => {
  assert.deepEqual(resourceFamilyPresentation({
    resourceType: 'TABLE', logicalResourceName: 'orders',
    physicalResourceCount: 32, structureVariantCount: 2,
    structureStatus: 'STRUCTURE_DRIFT', shardPatterns: ['NUMERIC_SLOT'],
  }), {
    title: 'orders', memberLabel: '32 个物理分片',
    structureLabel: '2 个结构变体', structureTone: 'warning',
  });
});

test('does not call a singleton table a shard family', () => {
  assert.equal(resourceFamilyPresentation({
    resourceType: 'TABLE', logicalResourceName: 'users',
    physicalResourceCount: 1, structureVariantCount: 1,
    structureStatus: 'CONSISTENT', shardPatterns: ['PHYSICAL_ONLY'],
  }).memberLabel, '单表');
});

test('distinguishes no scan from no match', () => {
  assert.equal(emptyResourceState(false, false).kind, 'catalog-empty');
  assert.equal(emptyResourceState(true, true).kind, 'no-match');
});
```

- [ ] **Step 2: Run frontend tests and confirm RED**

Run from `frontend`:

```powershell
node --test --experimental-strip-types tests/resourceLocatorView.test.ts tests/infrastructureApiContract.test.ts
```

Expected: imports or assertions fail because the new fields/helpers do not exist.

- [ ] **Step 3: Add exact API unions and pure projections**

Add `InfrastructureShardPattern`, `InfrastructureStructureStatus`, `InfrastructureResourceStructureVariantVO`, and the new group/location/detail fields matching Task 5 exactly. Add pure helpers `resourceFamilyPresentation`, `structureStatusPresentation`, `resourceOverview`, and `emptyResourceState`. Their outputs must be display-only text/tone values and must never reconstruct URLs, credentials, DDL, or connection templates.

Also add `InfrastructureTableMetadataVO`, `InfrastructureTableColumnVO`, and `InfrastructureTableIndexVO` matching Task 6, plus `getInfrastructureTableMetadata(resourceKey, structureVariantId)`. The API contract test must assert a URL-encoded resource key and query parameter and must reject any type field named `default`, `comment`, `ddl`, `expression`, `endpoint`, `username`, or `password`.

- [ ] **Step 4: Run frontend view/API tests and confirm GREEN**

```powershell
node --test --experimental-strip-types tests/resourceLocatorView.test.ts tests/infrastructureApiContract.test.ts
```

Expected: all view and API contract tests pass.

- [ ] **Step 5: Verification checkpoint**

Run `npm run build`; expected `tsc -b` and Vite build to succeed without widening API fields to `string` or `any`.

### Task 8: Resource Locator Workbench Layout and Detail Drilldown

**Files:**
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`
- Modify: `frontend/src/pages/infrastructure/infrastructure.css`
- Modify: `frontend/tests/resourceLocatorPageContract.test.ts`

- [ ] **Step 1: Write failing page-contract tests**

Assert source text contains a stable loading skeleton, overview metrics, structure-status filter, one row action, detail drilldown tabs, physical-name display, on-demand field/index tables, and internal table scrolling. Assert it does not render raw fingerprints or multiple copy buttons in each table row.

```typescript
assert.match(source, /Skeleton/);
assert.match(source, /逻辑资源/);
assert.match(source, /物理资源/);
assert.match(source, /结构漂移/);
assert.match(source, /定位概览/);
assert.match(source, /结构变体/);
assert.match(source, /物理分片/);
assert.match(source, /字段结构/);
assert.match(source, /索引/);
assert.match(source, /scroll:\s*\{[^}]*x:[^}]*y:/s);
assert.doesNotMatch(source, /structureFingerprint/);
```

- [ ] **Step 2: Run page contract and confirm RED**

```powershell
node --test --experimental-strip-types tests/resourceLocatorPageContract.test.ts
```

Expected: missing overview, drift filter, or detail-tab assertions fail.

- [ ] **Step 3: Implement the first-screen workbench**

Use one unframed `.page-panel` with: a compact heading/status row; prominent search input; environment/product/resource/structure filters; active-filter reset; a four-metric overview band; and a results table. TABLE rows show logical name, physical-member label, variant status, environment coverage, and one `查看定位` action. Non-TABLE rows retain Topic/Group/Index semantics. Do not add nested cards or decorative gradients.

- [ ] **Step 4: Implement the detail drawer**

Render `定位概览`, `结构变体`, `物理分片`, and `来源与审计` tabs. The shard table filters by environment/instance/variant and copies only a user-selected safe identifier from an overflow menu. Selecting a structure variant starts `getInfrastructureTableMetadata` with an incrementing request token; show an independent skeleton, ignore stale responses, and render searchable `字段结构` and ordered `索引` subviews. A metadata failure stays local to those subviews and does not clear the family summary or physical members. Keep console navigation and read-only verification actions in the overview toolbar. No password, token, raw DDL, field default, comment, index expression, full JDBC URL, or production connection string may appear.

- [ ] **Step 5: Stabilize desktop and narrow layouts**

Use CSS variables only. Configure the main table with `scroll={{ x: 1280, y: 'calc(100vh - 390px)' }}` and a stable minimum body height. At widths below 900px, stack the heading/filters but retain horizontal table scrolling; the drawer uses `min(920px, 100vw)` and its inner tables scroll independently. Keep card radii at 8px or less.

- [ ] **Step 6: Run frontend regression and build**

```powershell
node --test --experimental-strip-types tests/resourceLocatorView.test.ts tests/resourceLocatorPageContract.test.ts tests/infrastructureApiContract.test.ts
npm run build
```

Expected: all focused tests and production build pass; TypeScript reports no contract drift.

- [ ] **Step 7: Verification checkpoint**

Scan `infrastructure.css` for hard-coded page colors and replace any new ones with existing `--qh-*` variables or Ant tokens. Run `git diff --check`.

### Task 9: Refresh Progress and Source Lifecycle States

**Files:**
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureResourceRefreshProgress.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/DatabaseResourceScanner.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionCoordinator.java`
- Modify: `frontend/src/pages/infrastructure/connectionProgress.ts`
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`
- Modify: `frontend/src/pages/infrastructure/resourceLocatorView.ts`
- Modify: corresponding backend/frontend focused tests

- [ ] **Step 1: Write failing progress and retired-source tests**

Require stages `READ_TABLES`, `READ_COLUMNS`, `READ_INDEXES`, `BUILD_FINGERPRINTS`, `RECONCILE_CATALOG`, with processed/total table counts. Add reason presentation for `SOURCE_RETIRED_OR_UNAVAILABLE` that says the source is no longer reachable and does not ask for missing credentials.

- [ ] **Step 2: Run focused tests and confirm RED**

```powershell
mvn -q '-Dtest=DatabaseResourceScannerTest,InfrastructureConnectionCoordinatorTest' test
cd ..\frontend
node --test --experimental-strip-types tests/connectionProgress.test.ts tests/resourceLocatorView.test.ts
```

Expected: stage/count and retired-source assertions fail.

- [ ] **Step 3: Emit bounded progress without flooding WebSocket**

Extend the progress value with `processedResources` and `totalResources`. Emit on stage changes and at most every 250 processed tables; keep the existing shared `INFRA_CONNECTION_PROGRESS` event. A failed source retains the last successful catalog and records a safe reason code. Map repeated unreachable known-retired QA sources to `SOURCE_RETIRED_OR_UNAVAILABLE` only when registration metadata marks them unavailable; do not infer retirement from one timeout.

- [ ] **Step 4: Render actionable progress and partial results**

Show the current stage, processed/total count, elapsed time, source label, success count, and failure count. On partial completion, retain the result table and list safe source outcomes in the modal; do not replace usable data with a full-page error.

- [ ] **Step 5: Run progress regressions**

```powershell
cd ..\backend
mvn -q '-Dtest=DatabaseResourceScannerTest,InfrastructureConnectionCoordinatorTest' test
cd ..\frontend
node --test --experimental-strip-types tests/connectionProgress.test.ts tests/resourceLocatorView.test.ts tests/resourceLocatorPageContract.test.ts
```

Expected: stages are monotonic, event volume is bounded, and partial/retired copy is distinct.

### Task 10: Finish Parser-Specific Failure Classification

**Files:**
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/RocketMqConnectionParser.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/MilvusConnectionParser.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/ServiceIntegrationConnectionParser.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/DatabaseConnectionParser.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/ElasticsearchConnectionParser.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/InfrastructureConnectionParseException.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/InfrastructureConnectionParserRegistry.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureParsingTest.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/AdditionalConnectionParsingTest.java`

- [ ] **Step 1: Add one failing fixture per remaining real Data ID shape**

Use synthetic values with the exact observed field names only. Add reason-code assertions for:

| Parser | Exact distinctions |
|---|---|
| RocketMQ | `ROCKETMQ_NAMESERVER_EMPTY`, `ROCKETMQ_NAMESERVER_FORMAT_UNSUPPORTED` |
| Milvus | `MILVUS_HOST_EMPTY`, `MILVUS_PROXY_PORT_INVALID`, `MILVUS_ACCOUNT_EMPTY`, `MILVUS_CREDENTIAL_EMPTY` |
| DingTalk | `DINGTALK_TOKEN_EMPTY` |
| Canal | `CANAL_ENDPOINT_EMPTY`, `CANAL_PORT_INVALID` |
| KettlePack | `KETTLEPACK_ENDPOINT_EMPTY`, `KETTLEPACK_EXTERNAL_REFERENCE` |
| Oracle | `ORACLE_ENDPOINT_EMPTY`, `ORACLE_SERVICE_NAME_EMPTY` |
| SQL Server | `SQLSERVER_ENDPOINT_EMPTY`, `SQLSERVER_DATABASE_EMPTY` |
| Elasticsearch | `ELASTICSEARCH_ENDPOINT_EMPTY`, `ELASTICSEARCH_ENDPOINT_FORMAT_UNSUPPORTED` |
| OSS | `OSS_ENDPOINT_EMPTY`, `OSS_BUCKET_EMPTY` |

For OSS, accept lowercase `accesskeyid/accesskeysecret` aliases only as credential aliases; a record with only those fields must still fail with endpoint/bucket reason and must not become a usable connection.

- [ ] **Step 2: Run parsing tests and confirm RED**

```powershell
mvn -q '-Dtest=InfrastructureParsingTest,AdditionalConnectionParsingTest' test
```

Expected: at least one new fixture receives a generic reason or the wrong parser-specific reason.

- [ ] **Step 3: Implement minimum parser changes**

At each parser boundary, distinguish absent key, empty value, malformed endpoint/port, and external-reference value before building a resolved connection. Throw only allowlisted reason codes through `InfrastructureConnectionParseException`; observed field names remain filtered by the existing safe-name validator. Never include field values in exceptions, logs, `toString()`, or API output.

- [ ] **Step 4: Run parsing/service regressions**

```powershell
mvn -q '-Dtest=InfrastructureParsingTest,AdditionalConnectionParsingTest,InfrastructureConnectionServiceImplTest' test
```

Expected: all parser fixtures pass, and registry/service reason propagation remains intact.

- [ ] **Step 5: Verification checkpoint**

Search the diff for synthetic or real credential values, URLs, config bodies, and unrestricted exception messages. Only safe reason codes and field names may appear.

### Task 11: Align Parse KPI and Full-Refresh Snapshot Semantics

**Files:**
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImpl.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCache.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionServiceImplTest.java`
- Modify: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCacheTest.java`
- Modify: `frontend/src/pages/infrastructure/connectionsView.ts`
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- Modify: `frontend/tests/connectionsView.test.ts`
- Modify: `frontend/tests/connectionsPageContract.test.ts`

- [ ] **Step 1: Write failing KPI and filtered-refresh tests**

Backend: a refresh requested while the UI filter is `RABBITMQ + qa` must rebuild/publish the all-source snapshot, while the response may apply the request filter. Frontend: the parse-failure KPI must equal `records.filter(record => record.parseStatus === 'ERROR').length` for the represented snapshot and must label restored stale rows separately from new parse errors.

- [ ] **Step 2: Run focused tests and confirm RED**

```powershell
mvn -q '-Dtest=InfrastructureConnectionServiceImplTest,InfrastructureConnectionSnapshotCacheTest' test
cd ..\frontend
node --test --experimental-strip-types tests/connectionsView.test.ts tests/connectionsPageContract.test.ts
```

Expected: filtered-refresh snapshot or KPI assertions fail.

- [ ] **Step 3: Separate refresh scope from response projection**

Normalize refresh discovery with an empty product/environment/search filter, publish only the resulting complete snapshot, then apply the caller query to the returned list. Never replace the global snapshot with a filtered subset. Count parse failures from final row `parseStatus`, not source failure totals or raw exception counts.

- [ ] **Step 4: Render diagnostic status without “待补全” overuse**

Map parser reason codes to precise user actions: empty/malformed fields say the source configuration is incomplete; external references say the value is managed elsewhere; retired sources say unavailable; stale restored rows say the last successful result is retained. Do not imply missing credentials when the endpoint is absent or the middleware is retired.

- [ ] **Step 5: Run connection-center regressions**

```powershell
cd ..\backend
mvn -q '-Dtest=InfrastructureConnectionServiceImplTest,InfrastructureConnectionSnapshotCacheTest,InfrastructureParsingTest,AdditionalConnectionParsingTest' test
cd ..\frontend
node --test --experimental-strip-types tests/connectionsView.test.ts tests/connectionsPageContract.test.ts tests/connectionProgress.test.ts
npm run build
```

Expected: KPI, refresh, diagnostics, and build all pass.

### Task 12: Controlled DDL Execution and Real Catalog Refresh

**Files:**
- Use: `scripts/db_tool.py`
- Use: `scripts/sql/20260729_infrastructure_logical_resource_catalog.sql`
- No application source edits unless preflight exposes a schema mismatch.

- [ ] **Step 1: Re-run schema and index preflight**

```powershell
& 'C:\Program Files\Python311\python.exe' scripts/db_tool.py schema infra_resource_catalog
& 'C:\Program Files\Python311\python.exe' scripts/db_tool.py sql "SELECT COUNT(*) AS total_rows, SUM(active = 1) AS active_rows FROM infra_resource_catalog" --format json
```

Expected: schema still matches the reviewed precondition and the query returns counts without secrets.

- [ ] **Step 2: Obtain explicit user approval for the exact DDL**

Present the additive columns/indexes, expected lock/space impact, and rollback. Do not interpret earlier general permission as approval for this exact DDL.

- [ ] **Step 3: Execute only after approval**

Use `db_tool.py sql` with the exact reviewed ALTER and `--execute`. Do not run any backfill UPDATE.

- [ ] **Step 4: Verify schema and legacy behavior**

Re-run `schema infra_resource_catalog`; query only null/non-null counts for the four fields. Before refresh, old rows must remain searchable as physical-only resources.

- [ ] **Step 5: Restart backend and run a controlled real refresh**

Start the backend with the repository's dev configuration, keep concurrency at existing bounded values, refresh one non-production database source first, inspect progress, then refresh the remaining approved sources serially. Production refresh remains read-only and runs only through the configured Provider policy.

- [ ] **Step 6: Validate catalog results with safe aggregate SQL**

Query counts grouped by `shard_pattern` and counts of logical families with more than one distinct fingerprint. Do not select raw connection fields, safe-attribute JSON, or any secret-bearing configuration.

### Task 13: Full Regression and Real Browser E2E

**Files:**
- No new files unless a failing acceptance criterion needs a focused regression test.

- [ ] **Step 1: Run focused backend suites**

```powershell
cd backend
mvn -q '-Dtest=LogicalTableNameClassifierTest,DatabaseTableStructureFingerprintTest,DatabaseResourceScannerTest,InfrastructureResourceCatalogServiceImplTest,InfrastructureResourceLocatorServiceImplTest,InfrastructureResourceLocatorControllerTest,InfrastructureResourceMapperContractTest,InfrastructureParsingTest,AdditionalConnectionParsingTest,InfrastructureConnectionServiceImplTest,InfrastructureConnectionSnapshotCacheTest' test
```

Expected: all focused tests pass.

- [ ] **Step 2: Run complete backend verification**

```powershell
mvn -q test
mvn -q -DskipTests compile
```

Expected: full test suite and compile pass. Record any unrelated pre-existing failure with its exact test name; do not claim completion around it.

- [ ] **Step 3: Run complete frontend verification**

```powershell
cd ..\frontend
node --test --experimental-strip-types tests/*.test.ts
npm run build
```

Expected: all Node tests, TypeScript build, and Vite production build pass.

- [ ] **Step 4: Start/reuse dev servers on fixed ports**

Backend must use port `7788` with context path `/quotehub`; frontend must use strict port `5173`. Confirm `/quotehub/api/app/version` is reachable through the frontend proxy without exposing configuration.

- [ ] **Step 5: Browser-check ordinary and sharded tables against real catalog data**

Using the in-app browser, log in with the existing local test session, search a known ordinary table, three known shard families, and two non-merge counterexamples. For each shard family, compare main-row physical count with drawer rows and confirm structure-consistent/drift labels match safe catalog aggregates.

- [ ] **Step 6: Browser-check non-table resources and connection diagnostics**

Search a real Topic and Consumer Group, open details, verify console-link affordances, then run the connection-center full refresh. Confirm every remaining parse error has a parser-specific reason or a clearly retired/unavailable source state; no row falls back to an unexplained `UNKNOWN`/generic “待补全” when recognized fields are present.

- [ ] **Step 7: Browser-check product states and interaction behavior**

At desktop and narrow viewport sizes verify skeleton, no-match, catalog-empty, partial-source failure, refresh progress, drift detail, row keyboard focus, drawer tabs, and safe copy action. Scroll the main table and assert `window.scrollY === 0`; confirm `.ant-table-body` has `overflow-y: auto` or `scroll`. Check all four themes for readable contrast and no overlapping headers/text.

- [ ] **Step 8: Security and diff verification**

```powershell
git diff --check
git status --short --branch
```

Search changed source/test/docs for credential literals, raw DDL responses, production connection strings, and accidental `.env` references. Do not stage or commit. Report exact test counts, browser scenarios, remaining intentionally unavailable sources, and the current dirty worktree state.

## Plan Self-Review

- Spec coverage: Tasks 1-5 cover conservative naming, structure fingerprinting, parent-path isolation, physical traceability, structure drift, legacy fallback, and logical pagination. Task 6 adds authorized on-demand column/index metadata without raw DDL. Tasks 7-9 cover first-screen information architecture, detail drilldown, progressive/partial states, scrolling, responsive behavior, and source retirement. Tasks 10-11 cover every named parser family, KPI consistency, and full-refresh snapshot semantics. Tasks 12-13 cover explicit DDL approval, real refresh, regression, security, and real browser E2E.
- Placeholder scan: the plan contains no unresolved marker, deferred implementation, generic error-handling instruction, or unspecified test step. Every task names exact files, commands, failure expectations, implementation behavior, and pass criteria.
- Type consistency: `InfrastructureShardPattern`, `InfrastructureStructureStatus`, `logicalResourceName`, `logicalFamilyKey`, `structureFingerprint`, `physicalResourceCount`, `structureVariantCount`, `structureVariants`, `physicalResourceName`, and `structureVariantId` use the same names across entity, mapper, service, VO, TypeScript, and tests.
- Safety review: raw DDL/default/comment text is never persisted or returned; physical `resource_key` remains authoritative; production remains server-side read-only; old rows cannot be guessed into families; DDL execution has an explicit user approval gate.
- Execution mode: inline, serial, and checkpointed. No subagent, staging, commit, merge, push, branch switch, or destructive worktree command is permitted.

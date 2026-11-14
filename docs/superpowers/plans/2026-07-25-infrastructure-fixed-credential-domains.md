# Infrastructure Fixed Credential Domains Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add fixed TEST/PROD Aliyun credential domains, query-only Provider guards, and REAL/E2E catalog isolation so normal QuoteHub searches use real Provider data without exposing any credential or write-capable account.

**Architecture:** The backend derives the cloud credential domain from the trusted business environment and passes it through every Aliyun gateway call; callers never choose a credential alias. A runtime origin component fixes normal application processes to `REAL` and the dedicated `e2e` profile to `E2E`; the origin is persisted and included in every catalog and scan-state Mapper predicate. The resource locator exposes only the safe origin label, while credentials remain server-only and never enter DTOs, persistence, logging, or connection reveal/copy flows.

**Tech Stack:** Java 8, Spring Boot 2.7, Aliyun Tea SDK, MyBatis, MySQL, JUnit 5, Mockito, React 19, TypeScript, Ant Design 6, Node test runner, Vite.

---

## File Structure

### New Backend Files

- `backend/src/main/java/com/quotehub/admin/service/infrastructure/security/AliyunCredentialDomain.java`: exact business-environment to TEST/PROD mapping.
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/security/InfrastructureAliyunCredentialProvider.java`: narrow SDK credential factory contract.
- `backend/src/main/java/com/quotehub/admin/config/InfrastructureAliyunCredentialProperties.java`: protected TEST/PROD binding with safe `toString()` and no plaintext getters.
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCatalogOrigin.java`: `REAL` / `E2E` persistence enum.
- `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCatalogRuntime.java`: active-profile-derived origin and real-Provider action gate.
- `backend/src/test/java/com/quotehub/admin/service/infrastructure/security/AliyunCredentialDomainTest.java`: exact mapping and fail-close tests.
- `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCatalogRuntimeTest.java`: normal/e2e runtime behavior tests.
- `backend/src/test/java/com/quotehub/admin/mapper/InfrastructureCatalogOriginMigrationContractTest.java`: incremental DDL safety contract.

### New SQL Artifact

- `scripts/sql/20260725_infrastructure_catalog_origin.sql`: additive nullable columns, exact-key backfill instructions, NOT NULL conversion, and origin-leading indexes; no destructive row deletion.

### Existing Backend Files

- `InfrastructureProperties.java` and `application.yml`: bounded catalog configuration and protected credential placeholders.
- `MseNacosGateway.java`, `AliyunMseNacosGateway.java`, `DefaultInfrastructureConnectionResolver.java`: explicit TEST-domain MSE access and domain-aware client cache.
- `AliyunCloudInventoryGateway.java`, `DefaultAliyunCloudInventoryGateway.java`, `AliyunCloudInventoryProvider.java`: environment-derived domain, operation guard, and domain/product/region cache key.
- `DatabaseResourceScanner.java`, `KafkaResourceScanner.java`, `RocketMqResourceScanner.java`, `ElasticsearchResourceScanner.java`, `RedisMetadataScanner.java`: pass the trusted source environment into cloud query calls.
- `InfrastructureResourceCatalog.java`, `InfrastructureResourceScanState.java`, both Mapper interfaces/XML files, `InfrastructureCatalogQuery.java`, `InfrastructureResourceCatalogServiceImpl.java`: persist and predicate on `catalog_origin`.
- `InfrastructureResourceLocatorServiceImpl.java`, `InfrastructureResourceScanScheduler.java`, `InfrastructureResourceOptionsVO.java`: fixed runtime origin, E2E action gate, and safe origin response.
- Existing gateway, Provider, scanner, catalog, locator, mapper, controller, and no-store tests: update signatures and assert isolation.

### Existing Frontend Files

- `frontend/src/api/infrastructure.ts`: add the safe `catalogOrigin` response type only; no request-side selector.
- `frontend/src/pages/infrastructure/resourceLocatorView.ts`: map REAL/E2E to explicit status text.
- `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`: show the fixed source badge in the heading.
- `frontend/tests/resourceLocatorView.test.ts`: assert the safe source labels.

---

### Task 1: Fixed Credential Domain and Secret-Safe Configuration

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/security/AliyunCredentialDomain.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/security/InfrastructureAliyunCredentialProvider.java`
- Create: `backend/src/main/java/com/quotehub/admin/config/InfrastructureAliyunCredentialProperties.java`
- Create: `backend/src/test/java/com/quotehub/admin/service/infrastructure/security/AliyunCredentialDomainTest.java`
- Modify: `backend/src/test/java/com/quotehub/admin/config/InfrastructurePropertiesSecretSafetyTest.java`
- Modify: `backend/src/main/resources/application.yml`

- [ ] **Step 1: Write the failing domain and secret-safety tests**

Add tests covering exact canonical values and no fallback:

```java
assertEquals(AliyunCredentialDomain.TEST, AliyunCredentialDomain.forEnvironment("dev"));
assertEquals(AliyunCredentialDomain.TEST, AliyunCredentialDomain.forEnvironment("qa"));
assertEquals(AliyunCredentialDomain.TEST, AliyunCredentialDomain.forEnvironment("uat"));
assertEquals(AliyunCredentialDomain.PROD, AliyunCredentialDomain.forEnvironment("prod"));
assertThrows(InfrastructureCatalogException.class,
        () -> AliyunCredentialDomain.forEnvironment("production"));
```

Extend the configuration safety test with synthetic values and reflection assertions:

```java
InfrastructureAliyunCredentialProperties properties =
        new InfrastructureAliyunCredentialProperties();
properties.getTest().setEnabled(true);
properties.getTest().setAccessKeyId("synthetic-test-id");
properties.getTest().setAccessKeySecret("synthetic-test-secret");
assertFalse(properties.toString().contains("synthetic-test-id"));
assertFalse(properties.toString().contains("synthetic-test-secret"));
assertNoPlaintextGetter(InfrastructureAliyunCredentialProperties.Domain.class,
        "getAccessKeyId", "getAccessKeySecret");
```

- [ ] **Step 2: Run the focused tests and verify RED**

Run:

```powershell
cd backend
mvn -q '-Dtest=AliyunCredentialDomainTest,InfrastructurePropertiesSecretSafetyTest' test
```

Expected: FAIL because the new domain and properties classes do not exist.

- [ ] **Step 3: Implement the minimal domain and provider contract**

Use an enum that accepts only trusted canonical values:

```java
public enum AliyunCredentialDomain {
    TEST, PROD;

    public static AliyunCredentialDomain forEnvironment(String environment) {
        if ("dev".equals(environment) || "qa".equals(environment)
                || "uat".equals(environment)) {
            return TEST;
        }
        if ("prod".equals(environment)) {
            return PROD;
        }
        throw new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
    }
}
```

The credential contract exposes only an SDK object:

```java
public interface InfrastructureAliyunCredentialProvider {
    com.aliyun.credentials.Client create(AliyunCredentialDomain domain);
}
```

`InfrastructureAliyunCredentialProperties` is a `@Component`, `@Profile("!e2e")`, and `@ConfigurationProperties(prefix = "quotehub.infrastructure.credential-domains")`. It has fixed `test` and `prod` nested `Domain` values, explicit setters for binding, `isConfigured()`, and `createCredential()` using:

```java
new com.aliyun.credentials.Client(new com.aliyun.credentials.models.Config()
        .setType("access_key")
        .setAccessKeyId(accessKeyId)
        .setAccessKeySecret(accessKeySecret));
```

Its `toString()` returns configuration booleans only. Add a second `@Component`, `@Profile("e2e")` implementation of `InfrastructureAliyunCredentialProvider` in the same file or a focused package-private class that always throws `SOURCE_DISABLED`; this ensures an E2E process never binds real credential values.

- [ ] **Step 4: Add environment-variable placeholders without values**

Add only these keys below `quotehub.infrastructure`:

```yaml
credential-domains:
  test:
    enabled: ${QUOTEHUB_INFRA_ALIYUN_TEST_ENABLED:false}
    access-key-id: ${QUOTEHUB_INFRA_ALIYUN_TEST_ACCESS_KEY_ID:}
    access-key-secret: ${QUOTEHUB_INFRA_ALIYUN_TEST_ACCESS_KEY_SECRET:}
  prod:
    enabled: ${QUOTEHUB_INFRA_ALIYUN_PROD_ENABLED:false}
    access-key-id: ${QUOTEHUB_INFRA_ALIYUN_PROD_ACCESS_KEY_ID:}
    access-key-secret: ${QUOTEHUB_INFRA_ALIYUN_PROD_ACCESS_KEY_SECRET:}
```

Do not read or modify `.env`.

- [ ] **Step 5: Run focused tests and compile**

Run:

```powershell
cd backend
mvn -q '-Dtest=AliyunCredentialDomainTest,InfrastructurePropertiesSecretSafetyTest' test
mvn -q -DskipTests compile
```

Expected: both commands exit 0.

- [ ] **Step 6: Commit Task 1**

```powershell
git add backend/src/main/java/com/quotehub/admin/service/infrastructure/security `
  backend/src/main/java/com/quotehub/admin/config/InfrastructureAliyunCredentialProperties.java `
  backend/src/test/java/com/quotehub/admin/service/infrastructure/security `
  backend/src/test/java/com/quotehub/admin/config/InfrastructurePropertiesSecretSafetyTest.java `
  backend/src/main/resources/application.yml
git commit -m "feat: add fixed infrastructure credential domains"
```

### Task 2: Domain-Aware Query-Only Aliyun Gateways

**Files:**
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/AliyunCloudInventoryGateway.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/DefaultAliyunCloudInventoryGateway.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/provider/AliyunCloudInventoryProvider.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/MseNacosGateway.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/AliyunMseNacosGateway.java`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/DefaultInfrastructureConnectionResolver.java`
- Modify: all five cloud-backed scanner files under `backend/src/main/java/com/quotehub/admin/service/infrastructure/scanner/`
- Modify: corresponding gateway, Provider, resolver, and scanner tests.

- [ ] **Step 1: Write failing cache-isolation and fail-close tests**

In `DefaultAliyunCloudInventoryGatewayTest`, record the domain passed to the credential factory and assert that identical product/Region calls in different environments build distinct clients:

```java
gateway.listInstances("uat", "cn-test", InfrastructureProductType.RDS);
gateway.listInstances("prod", "cn-test", InfrastructureProductType.RDS);
assertEquals(Arrays.asList(AliyunCredentialDomain.TEST, AliyunCredentialDomain.PROD),
        credentialProvider.createdDomains);
assertEquals(2, clientFactory.rdsCreates);
```

Assert an invalid environment fails before credential or SDK client creation. In `AliyunMseNacosGatewayTest`, call with `AliyunCredentialDomain.PROD` and assert the `ClientFactory` is untouched.

Add interface-shape assertions that no gateway method accepts action, endpoint, credential string, username, password, token, or connection string parameters.

- [ ] **Step 2: Run gateway tests and verify RED**

```powershell
cd backend
mvn -q '-Dtest=DefaultAliyunCloudInventoryGatewayTest,AliyunMseNacosGatewayTest' test
```

Expected: FAIL on old signatures and shared cache behavior.

- [ ] **Step 3: Change cloud gateway signatures to accept trusted environment**

Every cloud method receives `String environment` first, for example:

```java
List<CloudInfrastructureInstance> listInstances(
        String environment, String regionId, InfrastructureProductType productType);
Optional<CloudNamedResource> findKafkaTopic(
        String environment, String regionId, String instanceId, String topicName);
```

`DefaultAliyunCloudInventoryGateway` derives `AliyunCredentialDomain.forEnvironment(environment)` internally. Its cache key is:

```java
new ClientKey(domain, productType, region)
```

`SdkClientFactory.buildConfig` receives a credential from `InfrastructureAliyunCredentialProvider`; remove both default `new com.aliyun.credentials.Client()` calls from the infrastructure module.

- [ ] **Step 4: Add a closed query-operation guard**

Use a private enum or focused package-private enum containing only:

```java
LIST_INSTANCES, FIND_INSTANCE,
LIST_KAFKA_TOPICS, LIST_KAFKA_GROUPS, FIND_KAFKA_TOPIC, FIND_KAFKA_GROUP,
LIST_ROCKETMQ_TOPICS, LIST_ROCKETMQ_GROUPS, FIND_ROCKETMQ_TOPIC, FIND_ROCKETMQ_GROUP
```

Each public gateway method calls `requireQueryOperation(productType, operation)` before retrieving a client. There is no generic action dispatch method and no RAM SDK dependency.

- [ ] **Step 5: Make MSE explicitly TEST-only**

Add `AliyunCredentialDomain domain` as the first argument of every `MseNacosGateway` method. `AliyunMseNacosGateway` executes:

```java
if (domain != AliyunCredentialDomain.TEST) {
    throw new BizException(READ_FAILURE_MESSAGE);
}
```

before cache lookup. Change its cache key to `domain + region`; `DefaultInfrastructureConnectionResolver` always passes `AliyunCredentialDomain.TEST` after its existing non-production policy checks.

- [ ] **Step 6: Propagate the trusted environment through providers and scanners**

`AliyunCloudInventoryProvider` passes `registration.environment`. Each cloud-backed scanner passes `source.getEnvironment()` for list/find calls. Update all recording fake gateways and Mockito stubs to the new signatures. Add assertions that prod sources record `PROD` and test sources record `TEST`.

- [ ] **Step 7: Run all affected Provider/scanner tests**

```powershell
cd backend
mvn -q '-Dtest=DefaultAliyunCloudInventoryGatewayTest,AliyunMseNacosGatewayTest,DefaultInfrastructureConnectionResolverTest,AliyunCloudInventoryProviderTest,DatabaseResourceScannerTest,KafkaResourceScannerTest,RocketMqResourceScannerTest,ElasticsearchResourceScannerTest,RedisMetadataScannerTest' test
```

Expected: exit 0 with no default credential construction remaining under `service/infrastructure`.

- [ ] **Step 8: Commit Task 2**

```powershell
git add backend/src/main/java/com/quotehub/admin/service/infrastructure `
  backend/src/test/java/com/quotehub/admin/service/infrastructure
git commit -m "feat: isolate infrastructure provider credential domains"
```

### Task 3: REAL/E2E Catalog Persistence Isolation

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCatalogOrigin.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCatalogRuntime.java`
- Create: `backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog/InfrastructureCatalogRuntimeTest.java`
- Modify: both infrastructure entity classes.
- Modify: both infrastructure Mapper interfaces and XML files.
- Modify: `InfrastructureCatalogQuery.java`.
- Modify: `InfrastructureResourceCatalogServiceImpl.java` and its tests.
- Modify: `InfrastructureResourceMapperContractTest.java`.

- [ ] **Step 1: Write failing runtime and Mapper contract tests**

Runtime tests use `MockEnvironment`:

```java
assertEquals(InfrastructureCatalogOrigin.REAL,
        new InfrastructureCatalogRuntime(new MockEnvironment()).origin());
MockEnvironment e2eEnvironment = new MockEnvironment();
e2eEnvironment.setActiveProfiles("e2e");
assertEquals(InfrastructureCatalogOrigin.E2E,
        new InfrastructureCatalogRuntime(e2eEnvironment).origin());
assertThrows(InfrastructureCatalogException.class,
        () -> e2eRuntime.requireRealProviderAction());
```

Mapper contract tests assert `catalog_origin` appears in both result maps, base columns, inserts, and every select/update predicate. They also assert Mapper signatures include `origin`:

```java
selectActiveBySourceKey(origin, sourceKey)
selectByResourceKey(origin, resourceKey)
selectBySourceKeys(origin, sourceKeys)
```

- [ ] **Step 2: Run focused tests and verify RED**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureCatalogRuntimeTest,InfrastructureResourceMapperContractTest,InfrastructureResourceCatalogServiceImplTest' test
```

Expected: FAIL because origin is absent.

- [ ] **Step 3: Implement fixed runtime origin**

`InfrastructureCatalogRuntime` uses Spring `Environment#getActiveProfiles()` rather than a request or mutable property:

```java
this.origin = Arrays.asList(environment.getActiveProfiles()).contains("e2e")
        ? InfrastructureCatalogOrigin.E2E : InfrastructureCatalogOrigin.REAL;
```

`requireRealProviderAction()` throws `SOURCE_DISABLED` unless origin is REAL.

- [ ] **Step 4: Add origin to entities, immutable query, and every Mapper call**

Add `InfrastructureCatalogOrigin catalogOrigin` to both entities and `InfrastructureCatalogQuery`. Mapper methods carry explicit origin parameters for every read/update that does not receive an entity or query containing it. Example:

```java
InfrastructureResourceCatalog selectByResourceKey(
        @Param("origin") InfrastructureCatalogOrigin origin,
        @Param("resourceKey") String resourceKey);
```

XML predicates use exact equality:

```xml
and catalog_origin = #{origin}
```

The search query uses `query.catalogOrigin`; empty/missing origin must not produce an all-origin query.

- [ ] **Step 5: Inject runtime origin into catalog reconciliation**

`InfrastructureResourceCatalogServiceImpl` receives `InfrastructureCatalogRuntime`. It sets `catalogOrigin` on every catalog row and scan-state row and passes `runtime.origin()` to every ownership, missing, reset, deactivate, and verification Mapper call. Unit tests capture rows/states and assert REAL and E2E never cross-call.

- [ ] **Step 6: Run catalog tests and mapper XML parse tests**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureCatalogRuntimeTest,InfrastructureResourceMapperContractTest,InfrastructureResourceCatalogServiceImplTest' test
```

Expected: exit 0.

- [ ] **Step 7: Commit Task 3**

```powershell
git add backend/src/main/java/com/quotehub/admin/entity `
  backend/src/main/java/com/quotehub/admin/mapper `
  backend/src/main/java/com/quotehub/admin/service/infrastructure/catalog `
  backend/src/main/resources/mapper `
  backend/src/test/java/com/quotehub/admin/mapper `
  backend/src/test/java/com/quotehub/admin/service/infrastructure/catalog
git commit -m "feat: isolate real and e2e infrastructure catalogs"
```

### Task 4: Locator Runtime Gate and Safe Origin UI

**Files:**
- Modify: `InfrastructureResourceLocatorServiceImpl.java` and test.
- Modify: `InfrastructureResourceScanScheduler.java` and test.
- Modify: `InfrastructureResourceOptionsVO.java` and controller/no-store tests.
- Modify: `frontend/src/api/infrastructure.ts`.
- Modify: `frontend/src/pages/infrastructure/resourceLocatorView.ts`.
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`.
- Modify: `frontend/tests/resourceLocatorView.test.ts`.

- [ ] **Step 1: Write failing backend isolation tests**

Update locator mocks to require origin. Assert:

```java
assertEquals(InfrastructureCatalogOrigin.REAL, options.getCatalogOrigin());
verify(catalogMapper).selectByResourceKey(InfrastructureCatalogOrigin.REAL, resourceKey);
verify(scanStateMapper).selectBySourceKeys(
        eq(InfrastructureCatalogOrigin.REAL), anyList());
```

Construct the service with an E2E runtime and assert `liveSearch`, `refresh`, and `consoleLink` fail before Provider/link-builder interaction. Scheduler tests assert E2E runtime produces no Provider calls.

- [ ] **Step 2: Run backend tests and verify RED**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureResourceLocatorServiceImplTest,InfrastructureResourceScanSchedulerTest,InfrastructureResourceLocatorControllerTest,InfrastructureNoStoreSecurityIntegrationTest' test
```

Expected: FAIL on old constructor/Mapper calls and missing VO field.

- [ ] **Step 3: Apply one fixed origin to the complete locator flow**

Inject `InfrastructureCatalogRuntime` and set `.catalogOrigin(runtime.origin())` on every `InfrastructureCatalogQuery`. Pass the same origin to detail, group location, scan state, verification, latest-time, and console-link reads. Call `runtime.requireRealProviderAction()` before live Provider actions. Return the safe origin in options:

```java
new InfrastructureResourceOptionsVO(
        environments, products, resourceTypes,
        environments.contains("prod"), updatedAt, runtime.origin())
```

- [ ] **Step 4: Add safe frontend origin text with no selector**

Add:

```ts
export type InfrastructureCatalogOrigin = 'REAL' | 'E2E';
export const catalogOriginLabel = (origin: InfrastructureCatalogOrigin) => (
  origin === 'REAL' ? '真实 Provider 目录' : '自动化 E2E 目录'
);
```

Render one heading `Tag` using `options.catalogOrigin`. Do not add an origin filter, request parameter, localStorage value, or URL parameter.

- [ ] **Step 5: Run frontend tests and build**

```powershell
cd frontend
node --test tests/resourceLocatorView.test.ts tests/infrastructureQuery.test.ts
npm run build
```

Expected: tests pass and Vite build exits 0.

- [ ] **Step 6: Run backend tests and commit Task 4**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureResourceLocatorServiceImplTest,InfrastructureResourceScanSchedulerTest,InfrastructureResourceLocatorControllerTest,InfrastructureNoStoreSecurityIntegrationTest' test
cd ..
git add backend frontend
git commit -m "feat: expose real infrastructure catalog status"
```

### Task 5: Incremental Database Migration

**Files:**
- Create: `scripts/sql/20260725_infrastructure_catalog_origin.sql`
- Create: `backend/src/test/java/com/quotehub/admin/mapper/InfrastructureCatalogOriginMigrationContractTest.java`

- [ ] **Step 1: Write a failing SQL safety contract**

The test reads the SQL artifact and asserts it contains both origin columns, both composite unique indexes, origin-leading read indexes, and no `DELETE`, `TRUNCATE`, `DROP TABLE`, credential text, or embedded catalog keys.

- [ ] **Step 2: Run the contract and verify RED**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureCatalogOriginMigrationContractTest' test
```

Expected: FAIL because the SQL file does not exist.

- [ ] **Step 3: Add the incremental SQL artifact**

The artifact contains executable DDL sections and a documented exact-key backfill slot. Core DDL:

```sql
ALTER TABLE infra_resource_catalog
  ADD COLUMN catalog_origin varchar(16) CHARACTER SET ascii COLLATE ascii_bin NULL AFTER id;
ALTER TABLE infra_resource_scan_state
  ADD COLUMN catalog_origin varchar(16) CHARACTER SET ascii COLLATE ascii_bin NULL AFTER id;

ALTER TABLE infra_resource_catalog
  DROP INDEX uk_infra_resource_catalog_resource_key,
  DROP INDEX idx_infra_resource_catalog_source_key,
  DROP INDEX idx_infra_resource_catalog_group,
  DROP INDEX idx_infra_resource_catalog_environment,
  MODIFY catalog_origin varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  ADD UNIQUE KEY uk_infra_resource_catalog_origin_resource (catalog_origin, resource_key),
  ADD KEY idx_infra_resource_catalog_origin_source (catalog_origin, source_key),
  ADD KEY idx_infra_resource_catalog_origin_group
    (catalog_origin, product_type, resource_type, resource_name(191), parent_path(191)),
  ADD KEY idx_infra_resource_catalog_origin_environment
    (catalog_origin, environment, product_type, resource_type);

ALTER TABLE infra_resource_scan_state
  DROP INDEX uk_infra_resource_scan_state_source_key,
  MODIFY catalog_origin varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  ADD UNIQUE KEY uk_infra_resource_scan_state_origin_source (catalog_origin, source_key);
```

The backfill itself is executed through `db_tool.py` with exact `resource_key` and `source_key` parameter lists captured immediately before migration, not hardcoded into Git.

- [ ] **Step 4: Recheck current schema and seed evidence**

```powershell
& 'C:\Program Files\Python311\python.exe' scripts/db_tool.py schema infra_resource_catalog
& 'C:\Program Files\Python311\python.exe' scripts/db_tool.py schema infra_resource_scan_state
& 'C:\Program Files\Python311\python.exe' scripts/db_tool.py sql `
  "SELECT COUNT(*) AS cnt, MIN(last_seen_at) AS min_seen, MAX(last_seen_at) AS max_seen FROM infra_resource_catalog" --format json
```

Abort migration if a successful REAL refresh is present or row counts changed unexpectedly during the stopped-writer window.

- [ ] **Step 5: Execute DDL and exact-key backfill with preflight**

For every `UPDATE`, first run without `--execute`, verify `affected_rows`, then rerun with `--execute`. DDL requires explicit `--execute`. Do not open `.env`; `db_tool.py` loads it internally.

After execution verify:

```sql
SELECT catalog_origin, COUNT(*) FROM infra_resource_catalog GROUP BY catalog_origin;
SELECT catalog_origin, COUNT(*) FROM infra_resource_scan_state GROUP BY catalog_origin;
SELECT COUNT(*) FROM infra_resource_catalog WHERE catalog_origin IS NULL;
SELECT COUNT(*) FROM infra_resource_scan_state WHERE catalog_origin IS NULL;
```

Expected before real refresh: all retained seed records are `E2E`, null counts are zero.

- [ ] **Step 6: Run contract test and commit Task 5**

```powershell
cd backend
mvn -q '-Dtest=InfrastructureCatalogOriginMigrationContractTest,InfrastructureResourceMapperContractTest' test
cd ..
git add scripts/sql/20260725_infrastructure_catalog_origin.sql `
  backend/src/test/java/com/quotehub/admin/mapper/InfrastructureCatalogOriginMigrationContractTest.java
git commit -m "chore: add infrastructure catalog origin migration"
```

### Task 6: Full Verification and Real Provider Browser Acceptance

**Files:**
- No planned feature files; only surgical fixes discovered by verification.

- [ ] **Step 1: Run the full backend suite and compile**

```powershell
cd backend
mvn test
mvn compile
```

Expected: zero failed tests and both commands exit 0.

- [ ] **Step 2: Run frontend tests and production build**

```powershell
cd frontend
node --test tests/*.test.ts
npm run build
```

Expected: all Node tests pass and Vite build exits 0.

- [ ] **Step 3: Run security/static checks**

Verify no default credential construction or credential-bearing DTO fields remain:

```powershell
rg -n "new com\.aliyun\.credentials\.Client\(\)" backend/src/main/java/com/quotehub/admin/service/infrastructure
rg -n -i "accessKey|access-key|password|secret|token|authorization|connectionString" `
  backend/src/main/java/com/quotehub/admin/dto backend/src/main/java/com/quotehub/admin/vo
git diff --check
```

Expected: the first command has no matches; DTO/VO matches are reviewed and no infrastructure response/request exposes a credential.

- [ ] **Step 4: Start backend with dev Profile and frontend on fixed port**

Use the repository commands without printing protected environment values:

```powershell
cd backend
mvn spring-boot:run '-Dspring-boot.run.profiles=dev'

cd frontend
npm run dev -- --host 127.0.0.1
```

Expected: backend `7788/quotehub`, frontend `5173`; do not allow Vite to drift to another port.

- [ ] **Step 5: Produce a REAL Provider success before browser acceptance**

Using the normal UI/API and one approved source at a time:

1. Refresh TEST-domain MSE/Nacos for a registered dev/qa/uat source.
2. Refresh PROD-domain RDS or PolarDB instance metadata.
3. Confirm successful audit and `catalog_origin = REAL` rows with `db_tool.py`.
4. If production table-level discovery lacks a verified database readonly account, confirm `READONLY_CREDENTIAL_REQUIRED`; never substitute another account.

If protected credentials are absent, expired, or unrotated, report that exact blocker and do not use credentials pasted in chat.

- [ ] **Step 6: Verify every locator workflow in the in-app browser**

Follow the current `browser:control-in-app-browser` skill. Immediately before every click, fill, key press, navigation, refresh, hover, or state-changing action, take a fresh DOM snapshot. Verify:

- heading shows “真实 Provider 目录”;
- E2E seed names are absent;
- real instance and resource searches return REAL data;
- filters, pagination, detail Drawer, scan state, refresh, verify, and safe console links work;
- production responses show metadata only and never reveal/copy credentials;
- table scroll remains internal and `window.scrollY` stays zero;
- desktop and mobile screenshots contain no overlap.

Do not inspect cookies, JWT, localStorage, sessionStorage, saved passwords, or login fields.

- [ ] **Step 7: Verify audit/database evidence without secrets**

Query only action, URL, status, safe error code, time, origin, and counts. Do not query or print `safe_attributes` during secret verification. Acceptance requires Provider success, REAL persistence, browser visibility, successful audit, and no credential-bearing field in responses/logs/persistence.

- [ ] **Step 8: Final diff review and commit any verification-only fixes**

```powershell
git status --short --branch
git diff --check
git diff --stat master...HEAD
git log --oneline --decorate -10
```

Do not merge to `master`. Keep the dev servers running for user validation and report their URLs and PIDs.

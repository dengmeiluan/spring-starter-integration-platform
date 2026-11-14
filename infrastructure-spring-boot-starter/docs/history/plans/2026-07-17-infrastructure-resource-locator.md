# Infrastructure Resource Locator Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a cross-environment resource locator that instantly searches a non-secret local catalog and can safely verify databases, tables, indices, topics, Consumer Groups, queues, collections, and buckets against selected test instances.

**Architecture:** Reuse the completed infrastructure connection resolver, add product-specific read-only scanners, and reconcile their whitelisted metadata into two MyBatis tables. Serve fast catalog search over HTTP; require a separate permission for bounded live verification, live search, and manual refresh, with hard concurrency/time limits and independent audit records.

**Tech Stack:** Java 8, Spring Boot 2.7.18, MyBatis, MySQL catalog storage, JDBC, Kafka AdminClient, RocketMQ Admin, MongoDB driver, ClickHouse JDBC, MinIO SDK, Spring RestTemplate, React 19, TypeScript 5.9, Ant Design 6, Node 24 test runner

**Prerequisite:** Complete `docs/superpowers/plans/2026-07-17-infrastructure-connections.md` first. This plan depends on the exact `InfrastructureConnectionResolver.discoverSources(InfrastructureConnectionQuery)` / `withResolvedConnection(SourceLocator, Function)` callback contract, `SourceLocator` fields (including `regionId` and cloud `instanceId`), typed parsers, production rejection, and the MSE/Nacos gateway; it must not reimplement or directly call any of them.

---

## File Map

### Dependencies

- Modify `backend/pom.xml`: Kafka, RocketMQ, MongoDB, ClickHouse, and MinIO clients.
- Modify `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureTypeDetector.java`: register resource-locator product prefixes.
- Create `ClickHouseConnectionParser`, `MongoConnectionParser`, `RabbitMqConnectionParser`, and `MinioConnectionParser` under `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/`.

### Persistence

- Create `backend/src/main/java/com/quotehub/admin/entity/InfrastructureResourceCatalog.java`.
- Create `backend/src/main/java/com/quotehub/admin/entity/InfrastructureResourceScanState.java`.
- Create `backend/src/main/java/com/quotehub/admin/mapper/InfrastructureResourceCatalogMapper.java`.
- Create `backend/src/main/java/com/quotehub/admin/mapper/InfrastructureResourceScanStateMapper.java`.
- Create `backend/src/main/resources/mapper/InfrastructureResourceCatalogMapper.xml`.
- Create `backend/src/main/resources/mapper/InfrastructureResourceScanStateMapper.xml`.
- Do not create a tracked SQL file; produce reviewed incremental DDL in the user handoff after live schema context is re-read.

### Scanner layer

- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureResourceScanner.java`.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureResourceCandidate.java`.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureResourceScanResult.java`.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureResourceQuery.java`.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureResourceType.java`.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureMatchMode.java`.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureScanStatus.java`.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureResourceScannerRegistry.java`.
- Create `MySqlResourceScanner`, `PostgreSqlResourceScanner`, `ClickHouseResourceScanner`, `MongoResourceScanner`, `ElasticsearchResourceScanner`, `KafkaResourceScanner`, `RocketMqResourceScanner`, `RabbitMqResourceScanner`, and `MinioResourceScanner` under the same package.
- Create package-local client adapter interfaces beside the Kafka, RocketMQ, MongoDB, Elasticsearch, RabbitMQ, and MinIO scanners so unit tests never open a real connection.

### Catalog, scheduling, and API

- Create `backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceSearchQuery.java`.
- Create `backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceVerifyRequest.java`.
- Create `backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceLiveSearchRequest.java`.
- Create `backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceRefreshRequest.java`.
- Create `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceGroupVO.java`.
- Create `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourcePositionVO.java`.
- Create `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceOptionsVO.java`.
- Create `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceVerifyVO.java`.
- Create `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceRefreshVO.java`.
- Create `backend/src/main/java/com/quotehub/admin/service/InfrastructureResourceCatalogService.java`.
- Create `backend/src/main/java/com/quotehub/admin/service/InfrastructureResourceScanService.java`.
- Create `backend/src/main/java/com/quotehub/admin/service/impl/InfrastructureResourceCatalogServiceImpl.java`.
- Create `backend/src/main/java/com/quotehub/admin/service/impl/InfrastructureResourceScanServiceImpl.java`.
- Create `backend/src/main/java/com/quotehub/admin/service/impl/InfrastructureResourceVerifyService.java`.
- Create `backend/src/main/java/com/quotehub/admin/scheduling/InfrastructureResourceScanScheduler.java`.
- Create `backend/src/main/java/com/quotehub/admin/controller/InfrastructureResourceLocatorController.java`.

### Frontend

- Extend `frontend/src/api/infrastructure.ts` with resource locator types/calls.
- Create `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`.
- Create `frontend/src/pages/infrastructure/resourceLocator.ts`: pure result grouping/status helpers.
- Create `frontend/tests/resourceLocator.test.ts`.
- Modify `frontend/src/router/index.tsx`.
- Extend `frontend/src/pages/infrastructure/infrastructure.css`.

## Task 1: Add scanner clients and the missing typed connection parsers

**Files:**
- Modify: `backend/pom.xml`
- Modify: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureTypeDetector.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/ClickHouseConnectionParser.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/MongoConnectionParser.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/RabbitMqConnectionParser.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/MinioConnectionParser.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/ResourceLocatorConnectionParsingTest.java`

- [ ] **Step 1: Add Java 8-compatible clients**

Add:

```xml
<dependency>
    <groupId>org.apache.kafka</groupId>
    <artifactId>kafka-clients</artifactId>
    <version>3.7.2</version>
</dependency>
<dependency>
    <groupId>org.apache.rocketmq</groupId>
    <artifactId>rocketmq-tools</artifactId>
    <version>5.3.2</version>
</dependency>
<dependency>
    <groupId>org.mongodb</groupId>
    <artifactId>mongodb-driver-sync</artifactId>
    <version>4.11.2</version>
</dependency>
<dependency>
    <groupId>com.clickhouse</groupId>
    <artifactId>clickhouse-jdbc</artifactId>
    <version>0.6.5</version>
</dependency>
<dependency>
    <groupId>io.minio</groupId>
    <artifactId>minio</artifactId>
    <version>8.5.17</version>
</dependency>
```

Elasticsearch and RabbitMQ scanners use the existing `RestTemplate`; do not add heavyweight product clients for metadata-only GET calls.

- [ ] **Step 2: Write parser tests before adding the parsers**

Use synthetic configuration only and assert these exact boundaries:

```java
@Test
void parsesClickHouseWithoutExposingPassword() {
    try (ResolvedInfrastructureConnection resolved = parse(
            "CLICKHOUSE", "clickhouse_demo_conn.properties",
            "url=jdbc:clickhouse://clickhouse.test:8123/demo\nusername=demo\npassword=synthetic")) {
        assertEquals("clickhouse.test:8123 / demo", resolved.getEndpointSummary());
        assertFalse(resolved.toMaskedView().toString().contains("synthetic"));
    }
}

@Test
void parsesMongoCredentialOutOfUri() {
    try (ResolvedInfrastructureConnection resolved = parse(
            "MONGODB", "mongo_demo_conn.properties",
            "uri=mongodb://demo:synthetic@mongo.test:27017/app")) {
        assertEquals("demo", resolved.getPrincipalSummary());
        assertFalse(resolved.getSafeFields().toString().contains("synthetic"));
    }
}

@Test
void rabbitRequiresASeparateManagementEndpoint() {
    assertThrows(BizException.class, () -> parse(
            "RABBITMQ", "rabbitmq_demo_conn.properties",
            "host=rabbit.test\nport=5672\nusername=demo\npassword=synthetic"));
}

@Test
void parsesMinioWithoutPuttingSecretKeyInSafeFields() {
    try (ResolvedInfrastructureConnection resolved = parse(
            "MINIO", "minio_demo_conn.properties",
            "endpoint=https://minio.test\naccessKey=demo\nsecretKey=synthetic")) {
        assertEquals("demo", resolved.getPrincipalSummary());
        assertFalse(resolved.getSafeFields().toString().contains("synthetic"));
    }
}

private ResolvedInfrastructureConnection parse(
        String productType, String dataId, String content) {
    SourceLocator source = new SourceLocator(
            "connection-1", "source-key-1", "cn-test", "cluster-1",
            "uat2-config-nacos", "namespace-uat", "uat", "public",
            dataId, "properties",
            productType.equals("RABBITMQ") ? "MESSAGE_QUEUE"
                    : productType.equals("MINIO") ? "OBJECT_STORAGE" : "DATABASE",
            productType);
    return registry.parse(source, decoder.decode("properties", content));
}
```

Run `mvn -q '-Dtest=ResourceLocatorConnectionParsingTest' test` and expect RED because the four parsers and prefixes do not exist.

- [ ] **Step 3: Implement exact prefixes and field allowlists**

Add exact detector prefixes `clickhouse_ -> CLICKHOUSE`, `mongo_` / `mongodb_ -> MONGODB`, `rabbit_` / `rabbitmq_ -> RABBITMQ`, and `minio_ -> MINIO`. The four parsers register those exact product types and use these normalized keys only:

```text
ClickHouse: url, jdbcurl, host, port, database, username, password, protocol
MongoDB: uri, hosts, replicaset, database, username, password, authsource
RabbitMQ: host, port, virtualhost, username, password, managementurl
MinIO: endpoint, bucket, accesskey, secretkey, sessiontoken, secure
```

MongoDB decomposes authenticated URIs before any safe field is created. RabbitMQ fails parsing for resource-location use when `managementurl` is absent; it never derives the HTTP management port from the AMQP port. MinIO's AccessKey is a principal summary, while SecretKey and session token remain secret fields. None of the parsers accepts or returns unknown keys.

- [ ] **Step 4: Resolve dependencies, run parser tests, and inspect the tree**

```powershell
mvn -q -DskipTests compile
mvn -q '-Dtest=ResourceLocatorConnectionParsingTest' test
mvn -q dependency:tree '-Dincludes=org.apache.kafka:*,org.apache.rocketmq:*,org.mongodb:*,com.clickhouse:*,io.minio:*'
```

Expected: Java 8 compile succeeds and the dependency tree contains no extra SLF4J binding. Do not change Spring Boot's managed logging versions.

- [ ] **Step 5: Commit dependencies and typed parsers**

```powershell
git add backend/pom.xml backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureTypeDetector.java backend/src/main/java/com/quotehub/admin/service/infrastructure/parser backend/src/test/java/com/quotehub/admin/service/infrastructure/ResourceLocatorConnectionParsingTest.java
git commit -m "feat: add resource locator connection types"
```

## Task 2: Establish current database context and catalog DDL checkpoint

**Files:**
- No repository SQL file.

- [ ] **Step 1: Read current table conventions**

Run from repository root without opening `.env`:

```powershell
& .\scripts\.venv\Scripts\python.exe scripts\db_tool.py tables
& .\scripts\.venv\Scripts\python.exe scripts\db_tool.py schema sys_audit_log
& .\scripts\.venv\Scripts\python.exe scripts\db_tool.py schema db_monitor_snapshot
```

Expected: current charset, timestamp, primary-key, JSON/text, and index conventions. Treat output as current fact; do not use archived OpenSpec SQL.

- [ ] **Step 2: Produce incremental DDL for manual execution**

Provide two `CREATE TABLE` statements in the user handoff for:

- `infra_resource_catalog`
- `infra_resource_scan_state`

Required catalog columns are exactly those in the approved spec, including `region_id`, cloud `instance_id`, and `namespace_id`; required scan-state columns are the same source identity, status, last success/attempt, duration, count, safe error, and timestamps. Both tables use auto-increment `id`; inserts never specify it.

Do not execute DDL. Pause until the user confirms manual execution.

- [ ] **Step 3: Verify the user-applied schema read-only**

After confirmation:

```powershell
& .\scripts\.venv\Scripts\python.exe scripts\db_tool.py schema infra_resource_catalog
& .\scripts\.venv\Scripts\python.exe scripts\db_tool.py schema infra_resource_scan_state
```

Expected: unique keys and indexes match the handoff; no secret column exists.

## Task 3: Implement persistence mappings and atomic reconciliation

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/entity/InfrastructureResourceCatalog.java`
- Create: `backend/src/main/java/com/quotehub/admin/entity/InfrastructureResourceScanState.java`
- Create: `backend/src/main/java/com/quotehub/admin/mapper/InfrastructureResourceCatalogMapper.java`
- Create: `backend/src/main/java/com/quotehub/admin/mapper/InfrastructureResourceScanStateMapper.java`
- Create: `backend/src/main/resources/mapper/InfrastructureResourceCatalogMapper.xml`
- Create: `backend/src/main/resources/mapper/InfrastructureResourceScanStateMapper.xml`
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceSearchQuery.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureResourceCandidate.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureScanStatus.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureResourceType.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureMatchMode.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/InfrastructureResourceCatalogService.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/impl/InfrastructureResourceCatalogServiceImpl.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceGroupVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourcePositionVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceOptionsVO.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/impl/InfrastructureResourceCatalogServiceImplTest.java`

- [ ] **Step 1: Define entity fields**

`InfrastructureResourceCatalog` contains:

```java
Long id;
String resourceKey;
String environment;
String regionId;
String category;
String productType;
String resourceType;
String resourceName;
String parentPath;
String instanceName;
String instanceId;
String namespaceId;
String namespace;
String groupName;
String dataId;
String connectionSourceKey;
String safeAttributes;
Integer active;
LocalDateTime firstSeenAt;
LocalDateTime lastSeenAt;
LocalDateTime lastVerifiedAt;
LocalDateTime createTime;
LocalDateTime updateTime;
```

`InfrastructureResourceScanState` contains the source fields plus `InfrastructureScanStatus status`, `lastSuccessTime`, `lastAttemptTime`, `durationMs`, `resourceCount`, `errorMessage`, and timestamps. Persist the enum by its exact `SUCCESS`, `PARTIAL`, or `FAILED` name.

Define the candidate and status contracts before writing the service test:

```java
@Value
public class InfrastructureResourceCandidate {
    String resourceType;
    String resourceName;
    String parentPath;
    Map<String, String> safeAttributes;
}

public enum InfrastructureScanStatus {
    SUCCESS, PARTIAL, FAILED
}

public enum InfrastructureResourceType {
    DATABASE, SCHEMA, TABLE, INDEX, ALIAS, DATA_STREAM, TOPIC,
    CONSUMER_GROUP, VIRTUAL_HOST, EXCHANGE, QUEUE, COLLECTION, BUCKET
}

public enum InfrastructureMatchMode {
    EXACT, PREFIX, CONTAINS
}
```

`InfrastructureResourceSearchQuery` extends `PageQuery` and contains keyword (maximum 128 characters), optional resource type, product types, environments, match mode defaulting to `CONTAINS`, and `verifiedOnly`. Its setter caps `pageSize` at 100. The service rejects blank keyword combined with all-empty filters and rejects result-group counts above 500 with `BizException("结果过多，请增加筛选条件")`.

- [ ] **Step 2: Write reconciliation service tests with mocked mappers**

Use a fixed `SourceLocator` containing only synthetic `cn-test`, `cluster-1`, `uat2-config-nacos`, `uat`, `public`, and `mysql_demo_conn.properties` values. Implement these four complete assertions with Mockito captors:

```java
private final SourceLocator source = new SourceLocator(
        "connection-1",
        "source-key-1",
        "cn-test",
        "cluster-1",
        "uat2-config-nacos",
        "namespace-uat",
        "uat",
        "public",
        "mysql_demo_conn.properties",
        "properties",
        "DATABASE",
        "MYSQL");
private final LocalDateTime finishedAt = LocalDateTime.of(2026, 7, 17, 10, 0);

@Test
void successfulScanUpsertsCurrentAndDeactivatesMissingForOneSource() {
    InfrastructureResourceCandidate candidate = new InfrastructureResourceCandidate(
            "TABLE", "orders", "demo", Collections.singletonMap("tableType", "BASE TABLE"));

    service.reconcileSuccess(source, Collections.singletonList(candidate), finishedAt, 120L);

    ArgumentCaptor<List<InfrastructureResourceCatalog>> rows = ArgumentCaptor.forClass(List.class);
    verify(catalogMapper).upsertBatch(rows.capture());
    assertEquals(1, rows.getValue().size());
    assertEquals("orders", rows.getValue().get(0).getResourceName());
    verify(catalogMapper).deactivateMissing(
            eq(source.getConnectionSourceKey()),
            eq(Collections.singletonList(rows.getValue().get(0).getResourceKey())));
    verify(scanStateMapper).upsert(argThat(state ->
            state.getStatus() == InfrastructureScanStatus.SUCCESS
                    && state.getResourceCount() == 1));
}

@Test
void failedScanUpdatesStateButNeverDeactivatesCatalogRows() {
    service.recordFailure(source, finishedAt, 120L, "连接超时");
    verifyNoInteractions(catalogMapper);
    verify(scanStateMapper).upsert(argThat(state ->
            state.getStatus() == InfrastructureScanStatus.FAILED
                    && "连接超时".equals(state.getErrorMessage())));
}

@Test
void partialScanNeverDeactivatesCatalogRows() {
    service.recordPartial(source, finishedAt, 120L, 2, "部分元数据不可用");
    verifyNoInteractions(catalogMapper);
    verify(scanStateMapper).upsert(argThat(state ->
            state.getStatus() == InfrastructureScanStatus.PARTIAL
                    && state.getResourceCount() == 2));
}

@Test
void safeAttributesRejectForbiddenKeys() {
    InfrastructureResourceCandidate candidate = new InfrastructureResourceCandidate(
            "TABLE", "orders", "demo", Collections.singletonMap("Password", "synthetic"));
    assertThrows(BizException.class, () -> service.reconcileSuccess(
            source, Collections.singletonList(candidate), finishedAt, 120L));
    verifyNoInteractions(catalogMapper, scanStateMapper);
}
```

Forbidden safe-attribute keys are `password`, `secret`, `token`, `apiKey`, `credential`, and `content` case-insensitively. Add one parameterized case for each key; the code above is the non-parameterized minimum assertion shape.

- [ ] **Step 3: Run test and verify RED**

```powershell
mvn -q '-Dtest=InfrastructureResourceCatalogServiceImplTest' test
```

- [ ] **Step 4: Implement mapper operations**

Catalog mapper operations:

```java
List<InfrastructureResourceCatalog> searchPagePositions(InfrastructureResourceSearchQuery query);
long countGroupKeys(InfrastructureResourceSearchQuery query);
List<InfrastructureResourceCatalog> selectActiveByResourceKeys(
        @Param("resourceKeys") List<String> resourceKeys);
int upsertBatch(@Param("items") List<InfrastructureResourceCatalog> items);
int deactivateMissing(@Param("sourceKey") String sourceKey,
                      @Param("resourceKeys") List<String> resourceKeys);
int deactivateAllBySource(@Param("sourceKey") String sourceKey);
int markVerified(@Param("resourceKey") String resourceKey,
                 @Param("verifiedAt") LocalDateTime verifiedAt);
```

`searchPagePositions` uses an inner query that groups and pages by `resource_type + resource_name + parent_path`, then joins those keys back to `active=1` rows so the service receives every position for only the current page of groups; do not page raw positions and group them afterward. Scan-state mapper operations are exactly `selectBySourceKey(String sourceKey)` and `upsert(InfrastructureResourceScanState state)`.

All search text uses bound parameters. Escape literal `%`, `_`, and `\\` for LIKE and add `ESCAPE '\\'`; exact, prefix, and contains modes must be separate mapper branches.

- [ ] **Step 5: Implement transactional reconciliation**

`reconcileSuccess(source, candidates, finishedAt, durationMs)` validates every safe-attribute key, computes stable SHA-256 resource keys from environment, Region, cloud instance ID, namespace ID, Data ID, resource type, parent path, and resource name, upserts current rows, deactivates missing rows for that source, and writes success state in one transaction. Call `deactivateAllBySource` when the successful result is empty; never emit an empty `NOT IN` clause.

`recordPartial` and `recordFailure` update only scan state. They never call either deactivation method.

Use this catalog-service contract so later tasks do not invent a second search path:

```java
public interface InfrastructureResourceCatalogService {
    PageResult<InfrastructureResourceGroupVO> search(InfrastructureResourceSearchQuery query);
    InfrastructureResourceOptionsVO options();
    List<InfrastructureResourceCatalog> findActiveByResourceKeys(List<String> resourceKeys);
    void markVerified(Collection<String> resourceKeys, LocalDateTime verifiedAt);
    void reconcileSuccess(SourceLocator source,
                          List<InfrastructureResourceCandidate> candidates,
                          LocalDateTime finishedAt,
                          long durationMs);
    void recordPartial(SourceLocator source,
                       LocalDateTime finishedAt,
                       long durationMs,
                       int resourceCount,
                       String safeError);
    void recordFailure(SourceLocator source,
                       LocalDateTime finishedAt,
                       long durationMs,
                       String safeError);
}
```

`InfrastructureResourcePositionVO` contains resourceKey, environment, Region, product, instance name/ID, Namespace, Group, Data ID, catalog and verification timestamps, scan status, safe error, and safe attributes. `InfrastructureResourceGroupVO` contains the group key, resource type/name/parent path, and all position VOs. `InfrastructureResourceOptionsVO` contains only the allowed environments, products, resource types, categories, and match modes.

- [ ] **Step 6: Run tests and compile**

```powershell
mvn -q '-Dtest=InfrastructureResourceCatalogServiceImplTest' test
mvn -q -DskipTests compile
```

- [ ] **Step 7: Commit persistence layer**

```powershell
git add backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceSearchQuery.java backend/src/main/java/com/quotehub/admin/entity backend/src/main/java/com/quotehub/admin/mapper backend/src/main/resources/mapper backend/src/main/java/com/quotehub/admin/service/InfrastructureResourceCatalogService.java backend/src/main/java/com/quotehub/admin/service/impl/InfrastructureResourceCatalogServiceImpl.java backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureMatchMode.java backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureResourceCandidate.java backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureResourceType.java backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureScanStatus.java backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceGroupVO.java backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceOptionsVO.java backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourcePositionVO.java backend/src/test/java/com/quotehub/admin/service/impl/InfrastructureResourceCatalogServiceImplTest.java
git commit -m "feat: add infrastructure resource catalog"
```

## Task 4: Define scanner contract and JDBC scanners

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureResourceScanner.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureResourceQuery.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureResourceScanResult.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/InfrastructureResourceScannerRegistry.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/MySqlResourceScanner.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/PostgreSqlResourceScanner.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/ClickHouseResourceScanner.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/resource/JdbcResourceScannerTest.java`

- [ ] **Step 1: Define scanner contract**

```java
public interface InfrastructureResourceScanner {
    Set<String> productTypes();
    Set<String> resourceTypes();
    Set<String> safeAttributeKeys();
    InfrastructureResourceScanResult scan(ResolvedInfrastructureConnection connection);
    List<InfrastructureResourceCandidate> verify(
            ResolvedInfrastructureConnection connection,
            InfrastructureResourceQuery query);
    String sanitizeError(Throwable error);
}

@Value
public class InfrastructureResourceQuery {
    @NonNull InfrastructureResourceType resourceType;
    @NonNull String keyword;
    @NonNull InfrastructureMatchMode matchMode;
}

@Value
public class InfrastructureResourceScanResult {
    @NonNull InfrastructureScanStatus status;
    @NonNull List<InfrastructureResourceCandidate> candidates;
    String safeError;

    public InfrastructureResourceScanResult(
            InfrastructureScanStatus status,
            List<InfrastructureResourceCandidate> candidates,
            String safeError) {
        if (status == InfrastructureScanStatus.FAILED) {
            throw new IllegalArgumentException("失败扫描通过异常路径记录");
        }
        this.status = Objects.requireNonNull(status, "status");
        this.candidates = Collections.unmodifiableList(
                new ArrayList<>(Objects.requireNonNull(candidates, "candidates")));
        this.safeError = safeError;
    }
}
```

`InfrastructureResourceCandidate` fields are `resourceType`, `resourceName`, `parentPath`, and `Map<String,String> safeAttributes`. It cannot contain a connection object or secret.

`InfrastructureResourceType` contains exactly `DATABASE`, `SCHEMA`, `TABLE`, `INDEX`, `ALIAS`, `DATA_STREAM`, `TOPIC`, `CONSUMER_GROUP`, `VIRTUAL_HOST`, `EXCHANGE`, `QUEUE`, `COLLECTION`, and `BUCKET`. `InfrastructureMatchMode` contains exactly `EXACT`, `PREFIX`, and `CONTAINS`; regex is not represented by any request enum.

`InfrastructureResourceScannerRegistry` expands each scanner's `productTypes()` into one exact product-to-scanner map and rejects duplicate registration at startup. MySQL registers `MYSQL` and `POLARDB_MYSQL`; PostgreSQL registers `POSTGRESQL` and `POLARDB_POSTGRESQL`; ClickHouse registers `CLICKHOUSE`. `resourceTypes()` is the allowlist used by live search to discard incompatible connections before resolving them. A complete scan returns `SUCCESS`; a scanner that can safely retain some metadata after one fixed sub-query fails returns `PARTIAL` plus a fixed safe error. `FAILED` is represented by throwing and is recorded by the scan service. Before any candidate reaches a VO or the catalog service, the scan/verify service rejects a `safeAttributes` key not present in that scanner's immutable `safeAttributeKeys()` set. The catalog service independently rejects globally forbidden credential/content key names as a second boundary. `sanitizeError` maps known timeout, authentication, authorization, and unavailable failures to fixed Chinese summaries and returns `"元数据扫描失败"` for everything else; it never includes `Throwable.getMessage()` verbatim.

- [ ] **Step 2: Write JDBC scanner tests first**

Use mocked `Connection`, `PreparedStatement`, and `ResultSet`. Assert fixed SQL, parameter binding for verify, excluded system schemas, and no business-row query.

Expected MySQL query begins:

```sql
SELECT table_schema, table_name
FROM information_schema.tables
WHERE table_schema NOT IN ('information_schema','mysql','performance_schema','sys')
  AND table_type = 'BASE TABLE'
```

MySQL emits one `DATABASE` candidate per distinct non-system `table_schema` and one `TABLE` candidate per base table. PostgreSQL emits the configured `DATABASE`, distinct non-system `SCHEMA` values, and `TABLE` candidates from `information_schema.tables`, excluding `pg_catalog` and `information_schema`. ClickHouse reads both `system.databases` and `system.tables`, excludes `system`, and emits `DATABASE` and `TABLE` candidates. Tests assert these resource types and parent paths, not just row counts.

- [ ] **Step 3: Run tests and verify RED**

```powershell
mvn -q '-Dtest=JdbcResourceScannerTest' test
```

- [ ] **Step 4: Implement scanners with DriverManager and hard timeouts**

Use only attributes supplied by the callback-scoped `ResolvedInfrastructureConnection`, add product-specific connection/query timeouts, and close every `Connection`, `PreparedStatement`, and `ResultSet` in try-with-resources. Scanners never receive `MseNacosGateway` or `ConfigDocumentDecoder` and never read Nacos themselves.

`verify` binds exact/prefix/contains values; it never concatenates user input into SQL.

- [ ] **Step 5: Run tests and commit**

```powershell
mvn -q '-Dtest=JdbcResourceScannerTest' test
git add backend/src/main/java/com/quotehub/admin/service/infrastructure/resource backend/src/test/java/com/quotehub/admin/service/infrastructure/resource/JdbcResourceScannerTest.java
git commit -m "feat: scan database resource metadata"
```

## Task 5: Implement Kafka and RocketMQ Topic/Consumer scanners

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/KafkaResourceScanner.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/RocketMqResourceScanner.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/resource/MessagingResourceScannerTest.java`

- [ ] **Step 1: Write messaging scanner tests behind tiny client adapters**

Define package-private adapters so tests do not connect:

```java
interface KafkaMetadataClient extends AutoCloseable {
    Set<String> listTopics();
    Map<String, KafkaGroupSummary> listConsumerGroups();
}

interface RocketMqMetadataClient extends AutoCloseable {
    Set<String> listTopics();
    Map<String, RocketMqGroupSummary> listConsumerGroups();
}

@Value class KafkaGroupSummary {
    String state;
    int memberCount;
    Set<String> subscribedTopics;
}

@Value class RocketMqGroupSummary {
    boolean exists;
    int onlineMemberCount;
    Set<String> subscribedTopics;
}
```

Tests must assert:

- Topic candidates contain no message content.
- Consumer Group `EMPTY` is returned as existing with zero members.
- Unknown Group returns no candidate.
- Kafka internal topics are excluded unless an explicit safe configuration enables them; default is exclude.
- Client close is invoked on success and failure.

- [ ] **Step 2: Run tests and verify RED**

```powershell
mvn -q '-Dtest=MessagingResourceScannerTest' test
```

- [ ] **Step 3: Implement Kafka AdminClient adapter**

Build properties from the typed resolved connection only. Set request, default API, and close timeouts. Use `listTopics`, `listConsumerGroups`, and `describeConsumerGroups`. Safe attributes are state, member count, and subscription-topic count; do not include member hosts or client IDs.

- [ ] **Step 4: Implement RocketMQ admin adapter**

Use `DefaultMQAdminExt` with the resolved NameServer and approved authentication hook when the parsed config supplies it. Start only inside try/finally, list Topic and consumer-group metadata, then always call `shutdown`.

Do not invoke message view, consume stats containing message bodies, topic creation, deletion, or update APIs.

- [ ] **Step 5: Run tests and commit**

```powershell
mvn -q '-Dtest=MessagingResourceScannerTest' test
git add backend/src/main/java/com/quotehub/admin/service/infrastructure/resource backend/src/test/java/com/quotehub/admin/service/infrastructure/resource/MessagingResourceScannerTest.java
git commit -m "feat: locate messaging topics and consumer groups"
```

## Task 6: Implement remaining metadata scanners

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/ElasticsearchResourceScanner.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/MongoResourceScanner.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/RabbitMqResourceScanner.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/resource/MinioResourceScanner.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/resource/NonJdbcResourceScannerTest.java`

- [ ] **Step 1: Write scanner tests using local adapters/mocked HTTP**

Test exact allowed operations:

- Elasticsearch: Index, Alias, Data Stream metadata; no `_search`, `_mget`, or `_source` request.
- MongoDB: database/collection names only; no `find`.
- RabbitMQ: Virtual Host, Exchange, Queue; no message get/publish endpoint.
- MinIO: Bucket names only; no object listing.

Each test injects a fake adapter returning synthetic names and asserts no forbidden value enters `safeAttributes`.

- [ ] **Step 2: Run tests and verify RED**

```powershell
mvn -q '-Dtest=NonJdbcResourceScannerTest' test
```

- [ ] **Step 3: Implement Elasticsearch and RabbitMQ with RestTemplate**

Construct base URLs only from the resolved connection. Elasticsearch uses fixed `/_cat/indices?format=json&h=index,status`, `/_alias`, and `/_data_stream` metadata requests; RabbitMQ uses fixed `/api/vhosts`, `/api/exchanges`, and `/api/queues` requests against the separately parsed management URL. Build all URIs with `UriComponentsBuilder`; verify filters returned metadata in memory and never appends a raw keyword to a path. Set connect/read timeouts to the configured per-target limit. Authentication headers are created inside the resolver callback and never logged or returned.

- [ ] **Step 4: Implement MongoDB and MinIO adapters**

MongoDB uses `listDatabaseNames`, then `getDatabase(name).listCollectionNames`, and never calls `find`, `aggregate`, or a document command. MinIO uses `listBuckets` only and never calls `listObjects`, `getObject`, or `statObject`. Close clients where supported and drop credentials after each resolver callback returns.

- [ ] **Step 5: Run tests and commit**

```powershell
mvn -q '-Dtest=NonJdbcResourceScannerTest' test
git add backend/src/main/java/com/quotehub/admin/service/infrastructure/resource backend/src/test/java/com/quotehub/admin/service/infrastructure/resource/NonJdbcResourceScannerTest.java
git commit -m "feat: scan search storage and queue metadata"
```

## Task 7: Add scheduled catalog collection

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/scheduling/InfrastructureResourceScanScheduler.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/InfrastructureResourceScanService.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/impl/InfrastructureResourceScanServiceImpl.java`
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceRefreshRequest.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceRefreshVO.java`
- Test: `backend/src/test/java/com/quotehub/admin/scheduling/InfrastructureResourceScanSchedulerTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/impl/InfrastructureResourceScanServiceImplTest.java`
- Modify: `backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java`
- Modify: `backend/src/main/resources/application.yml`
- Modify: `.env.example`

- [ ] **Step 1: Add fixed-delay properties**

Add defaults:

```java
private long staticResourceScanDelayMs = 300_000L;
private long dynamicResourceScanDelayMs = 120_000L;
private long consumerGroupScanDelayMs = 60_000L;
private int scanConcurrency = 4;
private int connectionTimeoutSeconds = 5;
private int totalTimeoutSeconds = 30;
private int liveSearchConnectionLimit = 20;
```

Bind them under the existing `quotehub.infrastructure` block:

```yaml
    static-resource-scan-delay-ms: ${QUOTEHUB_INFRA_STATIC_SCAN_DELAY_MS:300000}
    dynamic-resource-scan-delay-ms: ${QUOTEHUB_INFRA_DYNAMIC_SCAN_DELAY_MS:120000}
    consumer-group-scan-delay-ms: ${QUOTEHUB_INFRA_CONSUMER_SCAN_DELAY_MS:60000}
    scan-concurrency: ${QUOTEHUB_INFRA_SCAN_CONCURRENCY:4}
    connection-timeout-seconds: ${QUOTEHUB_INFRA_TARGET_TIMEOUT_SECONDS:5}
    total-timeout-seconds: ${QUOTEHUB_INFRA_TOTAL_TIMEOUT_SECONDS:30}
    live-search-connection-limit: ${QUOTEHUB_INFRA_LIVE_CONNECTION_LIMIT:20}
```

Add the same variable names and safe default values to `.env.example`; do not add them to or read the real `.env`.

- [ ] **Step 2: Write scan-service and scheduler tests**

Assert:

- a `ConcurrentHashMap<String, AtomicBoolean>` in `InfrastructureResourceScanServiceImpl`, keyed by `connectionSourceKey`, prevents overlapping scans of the same source across scheduled and manual runs
- disabled feature produces zero resolver/scanner calls
- each source is reconciled independently
- one source failure records failure and later sources continue
- only successful complete scans call `reconcileSuccess`
- every scanner invocation occurs inside `resolver.withResolvedConnection(source, resolved -> scanner.scan(resolved))`

- [ ] **Step 3: Implement the shared bounded scan service**

Use this interface:

```java
public interface InfrastructureResourceScanService {
    void scanScheduled(Set<String> resourceTypes);
    InfrastructureResourceRefreshVO refresh(InfrastructureResourceRefreshRequest request);
}
```

Both methods normalize their requested resource types, discover safe sources through the resolver, discard unsupported products before resolution, acquire the per-source lock, and call `resolver.withResolvedConnection(source, resolved -> scanner.scan(resolved))`. `refresh` accepts only environments, product types, and resource types and returns attempted/succeeded/partial/failed/skipped counts plus safe target statuses; it never accepts an address or credential.

After validating candidate resource types and safe-attribute keys, a `SUCCESS` result calls `catalogService.reconcileSuccess`; a `PARTIAL` result calls `catalogService.recordPartial` with the partial count and safe error and never deactivates catalog rows; an exception calls `catalogService.recordFailure` with `scanner.sanitizeError(error)`. Continue with later sources in all three cases.

- [ ] **Step 4: Implement the three thin schedules**

Use three schedules: static database/schema/table/bucket resources at `${quotehub.infrastructure.static-resource-scan-delay-ms:300000}`, Topic/Queue/Index/Alias/Data Stream resources at `${quotehub.infrastructure.dynamic-resource-scan-delay-ms:120000}`, and Consumer Groups at `${quotehub.infrastructure.consumer-group-scan-delay-ms:60000}`. `InfrastructureResourceScanServiceImpl` uses a fixed thread pool sized from configuration, submits at most one task per unlocked source, releases the source lock in `finally`, and shuts down only the temporary per-run executor.

The scheduler itself only calls `scanService.scanScheduled(STATIC_TYPES)`, `scanService.scanScheduled(DYNAMIC_TYPES)`, or `scanService.scanScheduled(CONSUMER_GROUP_TYPES)`. Resolver access, source locking, executor creation, reconciliation, and error sanitization stay in `InfrastructureResourceScanServiceImpl` so manual refresh cannot bypass the same limits.

Do not log connection URLs or secrets. Log safe source key, product, duration, and result count.

- [ ] **Step 5: Run tests and commit**

```powershell
mvn -q '-Dtest=InfrastructureResourceScanServiceImplTest,InfrastructureResourceScanSchedulerTest' test
git add .env.example backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceRefreshRequest.java backend/src/main/java/com/quotehub/admin/scheduling/InfrastructureResourceScanScheduler.java backend/src/main/java/com/quotehub/admin/service/InfrastructureResourceScanService.java backend/src/main/java/com/quotehub/admin/service/impl/InfrastructureResourceScanServiceImpl.java backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceRefreshVO.java backend/src/test/java/com/quotehub/admin/service/impl/InfrastructureResourceScanServiceImplTest.java backend/src/test/java/com/quotehub/admin/scheduling/InfrastructureResourceScanSchedulerTest.java backend/src/main/resources/application.yml
git commit -m "feat: schedule infrastructure resource catalog scans"
```

## Task 8: Implement bounded verification and live search

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceVerifyRequest.java`
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureResourceLiveSearchRequest.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceVerifyVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/impl/InfrastructureResourceVerifyService.java`
- Test: `InfrastructureResourceVerifyServiceTest.java`

- [ ] **Step 1: Write boundary tests first**

Cover:

- exact selected-position verification calls one source
- grouped verification calls only current candidates
- empty-catalog live search filters scanners by resource type/product
- more than 20 candidates throws `BizException`
- concurrency never exceeds 4
- per-source timeout returns partial result
- total timeout returns completed results plus safe timeout statuses
- every scanner call is inside `resolver.withResolvedConnection`, and no `ResolvedInfrastructureConnection` is stored in a field, collection, future result, VO, or exception

Use these request contracts:

```java
@Data
public class InfrastructureResourceVerifyRequest {
    @NotEmpty
    @Size(max = 20)
    private List<String> resourceKeys;
}

@Data
public class InfrastructureResourceLiveSearchRequest {
    @NotBlank
    @Size(max = 128)
    private String keyword;
    @NotNull
    private InfrastructureResourceType resourceType;
    @NotNull
    private InfrastructureMatchMode matchMode = InfrastructureMatchMode.CONTAINS;
    @Size(max = 12)
    private List<String> productTypes = new ArrayList<>();
    @Size(max = 3)
    private List<String> environments = new ArrayList<>();
}

@Data
public class InfrastructureResourceRefreshRequest {
    @Size(max = 12)
    private List<String> productTypes = new ArrayList<>();
    @Size(max = 3)
    private List<String> environments = new ArrayList<>();
    @Size(max = 13)
    private List<InfrastructureResourceType> resourceTypes = new ArrayList<>();
}
```

`InfrastructureResourceVerifyVO` contains completed position VOs plus attempted, succeeded, missing, failed, and timed-out counts, `partial`, `startedAt`, and `completedAt`. Per-target failures contain only connectionSourceKey, status, and a safe error code; they do not contain a raw exception or endpoint.

- [ ] **Step 2: Run test and verify RED**

```powershell
mvn -q '-Dtest=InfrastructureResourceVerifyServiceTest' test
```

- [ ] **Step 3: Implement service**

Use `ExecutorCompletionService` with the configured fixed pool. Compute an absolute total deadline, collect each completed task with `completionService.poll(remaining, MILLISECONDS)`, cancel all unfinished futures at the deadline, and always shut down the executor. Each submitted callable invokes `resolver.withResolvedConnection(source, resolved -> scanner.verify(resolved, query))`; it returns only candidates or a safe target status, never the resolved connection.

Never accept address, URL, username, password, Broker, NameServer, AccessKey, or SecretKey from the request DTO. Verification first loads active catalog rows by `resourceKey`, reconstructs a `SourceLocator` only from stored safe source columns, and repeats policy inside the resolver. Live search calls `resolver.discoverSources` with only the allowed environment/product filters and rejects more than 20 compatible sources before creating executor tasks.

- [ ] **Step 4: Run tests and commit**

```powershell
mvn -q '-Dtest=InfrastructureResourceVerifyServiceTest' test
git add backend/src/main/java/com/quotehub/admin/dto backend/src/main/java/com/quotehub/admin/vo backend/src/main/java/com/quotehub/admin/service/impl/InfrastructureResourceVerifyService.java backend/src/test/java/com/quotehub/admin/service/impl/InfrastructureResourceVerifyServiceTest.java
git commit -m "feat: add bounded infrastructure resource verification"
```

## Task 9: Expose protected resource locator APIs

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/controller/InfrastructureResourceLocatorController.java`
- Test: `backend/src/test/java/com/quotehub/admin/controller/InfrastructureResourceLocatorControllerTest.java`

- [ ] **Step 1: Write MockMvc tests**

Cover:

```java
GET /api/infrastructure/resource-locator/options -> infra:resource-locator:view
GET /api/infrastructure/resource-locator/search -> infra:resource-locator:view
POST /api/infrastructure/resource-locator/verify -> infra:resource-locator:config
POST /api/infrastructure/resource-locator/live-search -> infra:resource-locator:config
POST /api/infrastructure/resource-locator/refresh -> infra:resource-locator:config
```

Post an authorized live-search body that includes extra `url`, `host`, `password`, and `secret` properties and assert the captured `InfrastructureResourceLiveSearchRequest` passed to the service contains only keyword, resource type, product types, allowed environments, and match mode. QuoteHub's global Jackson settings may ignore unknown properties; the security boundary is the DTO's closed field set plus the resolver's source selection, not a claim that every unknown JSON property is rejected.

- [ ] **Step 2: Implement controller annotations**

Use these exact mappings, permissions, and actions:

```java
@GetMapping("/options")
@PreAuthorize("hasAuthority('infra:resource-locator:view')")

@GetMapping("/search")
@PreAuthorize("hasAuthority('infra:resource-locator:view')")
@AuditLog(module = "基础设施", action = "查询资源目录")

@PostMapping("/verify")
@PreAuthorize("hasAuthority('infra:resource-locator:config')")
@AuditLog(module = "基础设施", action = "实时确认资源")

@PostMapping("/live-search")
@PreAuthorize("hasAuthority('infra:resource-locator:config')")
@AuditLog(module = "基础设施", action = "实时搜索资源")

@PostMapping("/refresh")
@PreAuthorize("hasAuthority('infra:resource-locator:config')")
@AuditLog(module = "基础设施", action = "刷新资源目录")
```

Search returns `Result<PageResult<InfrastructureResourceGroupVO>>`, options returns `Result<InfrastructureResourceOptionsVO>`, verify/live-search returns `Result<InfrastructureResourceVerifyVO>`, and refresh returns `Result<InfrastructureResourceRefreshVO>`. Do not return raw scanner candidates or exceptions.

The Controller injects exactly `InfrastructureResourceCatalogService`, `InfrastructureResourceVerifyService`, and `InfrastructureResourceScanService`: options/search delegate to the catalog service, verify/live-search delegate to the verify service, and refresh delegates to the shared scan service. The Controller never receives a resolver, scanner, product client, or source locator.

- [ ] **Step 3: Run tests and commit**

```powershell
mvn -q '-Dtest=InfrastructureResourceLocatorControllerTest' test
git add backend/src/main/java/com/quotehub/admin/controller/InfrastructureResourceLocatorController.java backend/src/test/java/com/quotehub/admin/controller/InfrastructureResourceLocatorControllerTest.java
git commit -m "feat: expose infrastructure resource locator APIs"
```

## Task 10: Build frontend resource locator

**Files:**
- Modify: `frontend/src/api/infrastructure.ts`
- Create: `frontend/src/pages/infrastructure/resourceLocator.ts`
- Create: `frontend/tests/resourceLocator.test.ts`
- Create: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`
- Modify: `frontend/src/router/index.tsx`
- Modify: `frontend/src/pages/infrastructure/infrastructure.css`

- [ ] **Step 1: Write pure grouping/status tests**

```typescript
import assert from 'node:assert/strict';
import test from 'node:test';
import {
  groupResourcePositions,
  resourceStatus,
  type InfrastructureResourcePosition,
} from '../src/pages/infrastructure/resourceLocator.ts';

const tablePositions: InfrastructureResourcePosition[] = [
  {
    resourceKey: 'uat-key', resourceType: 'TABLE', resourceName: 'orders', parentPath: 'demo',
    environment: 'uat', productType: 'MYSQL', instanceName: 'uat-db', status: 'CATALOG',
    instanceId: 'uat-instance', namespace: 'uat', group: 'public',
    dataId: 'mysql_demo_conn.properties', lastSeenAt: '2026-07-17T10:00:00',
    lastVerifiedAt: null, safeError: null, safeAttributes: {},
  },
  {
    resourceKey: 'qa-key', resourceType: 'TABLE', resourceName: 'orders', parentPath: 'demo',
    environment: 'qa', productType: 'MYSQL', instanceName: 'qa-db', status: 'VERIFIED',
    instanceId: 'qa-instance', namespace: 'qa', group: 'public',
    dataId: 'mysql_demo_conn.properties', lastSeenAt: '2026-07-17T10:00:00',
    lastVerifiedAt: '2026-07-17T10:01:00', safeError: null, safeAttributes: {},
  },
];

test('groups identical resources while preserving environment positions', () => {
  const groups = groupResourcePositions(tablePositions);
  assert.equal(groups.length, 1);
  assert.deepEqual(groups[0].positions.map((item) => item.environment).sort(), ['qa', 'uat']);
});

test('maps every backend status without treating it as a boolean', () => {
  assert.equal(resourceStatus({ ...tablePositions[0], status: 'CATALOG' }), 'CATALOG');
  assert.equal(resourceStatus({ ...tablePositions[0], status: 'VERIFIED' }), 'VERIFIED');
  assert.equal(resourceStatus({ ...tablePositions[0], status: 'STALE' }), 'STALE');
  assert.equal(resourceStatus({ ...tablePositions[0], status: 'UNREACHABLE' }), 'UNREACHABLE');
  assert.equal(resourceStatus({ ...tablePositions[0], status: 'UNSUPPORTED' }), 'UNSUPPORTED');
});

test('consumer group with zero members is still an existing resource', () => {
  const position: InfrastructureResourcePosition = {
    resourceKey: 'group-key', resourceType: 'CONSUMER_GROUP', resourceName: 'demo-group',
    parentPath: '', environment: 'uat', productType: 'KAFKA', instanceName: 'uat-kafka',
    instanceId: 'kafka-instance', namespace: 'uat', group: 'public',
    dataId: 'kafka_demo_conn.properties', lastSeenAt: '2026-07-17T10:00:00',
    lastVerifiedAt: '2026-07-17T10:01:00', safeError: null,
    status: 'VERIFIED', safeAttributes: { exists: 'true', memberCount: '0' },
  };
  const grouped = groupResourcePositions([position]);
  assert.equal(grouped[0].positions[0].safeAttributes.exists, 'true');
  assert.equal(grouped[0].positions[0].safeAttributes.memberCount, '0');
});
```

Fixtures contain synthetic resource names and no credentials.

- [ ] **Step 2: Run tests and verify RED**

```powershell
node --test tests/resourceLocator.test.ts
```

- [ ] **Step 3: Implement API types and pure helpers**

API functions:

```typescript
getResourceLocatorOptions()
searchInfrastructureResources(params)
verifyInfrastructureResource(payload)
liveSearchInfrastructureResources(payload)
refreshInfrastructureResourceCatalog(payload)
```

The frontend type contains no connection secret fields.

Implement these exact helper contracts. The grouping key preserves `resourceType`, `resourceName`, and `parentPath`; it does not include environment or instance because those remain in `positions`:

```typescript
export type ResourcePositionStatus =
  | 'CATALOG' | 'VERIFIED' | 'STALE' | 'UNREACHABLE' | 'UNSUPPORTED';

export interface InfrastructureResourcePosition {
  resourceKey: string;
  resourceType: string;
  resourceName: string;
  parentPath: string;
  environment: string;
  productType: string;
  instanceName: string;
  instanceId: string;
  namespace: string;
  group: string;
  dataId: string;
  lastSeenAt: string;
  lastVerifiedAt: string | null;
  safeError: string | null;
  status: ResourcePositionStatus;
  safeAttributes: Record<string, string>;
}

export interface InfrastructureResourceGroup {
  groupKey: string;
  resourceType: string;
  resourceName: string;
  parentPath: string;
  positions: InfrastructureResourcePosition[];
}

export function groupResourcePositions(
  positions: InfrastructureResourcePosition[],
): InfrastructureResourceGroup[] {
  const groups = new Map<string, InfrastructureResourceGroup>();
  for (const position of positions) {
    const groupKey = JSON.stringify([
      position.resourceType,
      position.resourceName,
      position.parentPath,
    ]);
    const existing = groups.get(groupKey);
    if (existing) {
      existing.positions.push(position);
      continue;
    }
    groups.set(groupKey, {
      groupKey,
      resourceType: position.resourceType,
      resourceName: position.resourceName,
      parentPath: position.parentPath,
      positions: [position],
    });
  }
  return [...groups.values()];
}

export function resourceStatus(
  position: InfrastructureResourcePosition,
): ResourcePositionStatus {
  return position.status;
}
```

- [ ] **Step 4: Build the page**

Render:

- `.page-panel` root
- directory update/production exclusion notice
- search input and resource/product/environment/match-mode filters
- five summary cards
- grouped `Table` with expandable positions
- status tags for catalog, verified, stale, unreachable, unsupported
- `PermissionButton permission="infra:resource-locator:config"` for verify, live search, refresh
- `scroll={{ x: 1500, y: 'calc(100vh - 390px)' }}`

Do not trigger live search on typing or empty results automatically. The user must press the explicit action after the page explains candidate and timeout limits.

- [ ] **Step 5: Register route and run frontend checks**

Add:

```typescript
'infrastructure/resource-locator': ResourceLocatorPage,
```

Run:

```powershell
node --test tests/*.test.ts
npm run build
```

- [ ] **Step 6: Commit frontend page**

```powershell
git add frontend/src/api/infrastructure.ts frontend/src/pages/infrastructure frontend/tests/resourceLocator.test.ts frontend/src/router/index.tsx
git commit -m "feat: add infrastructure resource locator page"
```

## Task 11: Menu SQL handoff and final verification

**Files:**
- No tracked SQL file.

- [ ] **Step 1: Refresh menu context again**

```powershell
& .\scripts\.venv\Scripts\python.exe scripts\export_menu_context.py --compact
```

- [ ] **Step 2: Produce manual resource-locator menu SQL**

The SQL must create type=1 `/infrastructure/resource-locator`, component `infrastructure/resource-locator`, permission `infra:resource-locator:view`, plus type=2 `infra:resource-locator:config`. Resolve `/infrastructure` by path, omit auto-increment IDs, use current sibling sort, do not execute, and do not grant roles automatically.

- [ ] **Step 3: Run all automated verification**

```powershell
cd backend
mvn -q test
mvn -q -DskipTests compile
cd ..\frontend
node --test tests/*.test.ts
npm run build
```

Expected: all pass.

- [ ] **Step 4: Browser verification**

With backend profile `dev` and frontend port 5173:

- search a synthetic/current UAT table, Topic, and Consumer Group
- confirm directory results show environment, product, instance, parent, Data ID, and timestamps
- confirm Group with zero members is shown as existing
- confirm view-only users cannot live-scan
- confirm `prd` is absent from options and rejected if manually requested
- confirm one unreachable instance does not hide successful results
- confirm table body scrolls while `window.scrollY === 0`
- check four themes
- check audit records for verify/live search/refresh

- [ ] **Step 5: Security and data-boundary review**

Run targeted searches:

```powershell
rg -n "KEYS \\*|_search|listObjects|messageBody|SELECT \\* FROM [^i]|password|secretKey|accessKey" backend/src/main/java/com/quotehub/admin/service/infrastructure/resource frontend/src/pages/infrastructure
```

Expected: no forbidden data operation and no credential field in resource VOs/frontend. Legitimate in-memory credential setup lines are reviewed individually and never logged or persisted.

- [ ] **Step 6: Commit verification fixes only if needed**

```powershell
git commit -m "fix: complete infrastructure resource locator verification"
```

Never stage root `.env`, `.env.*`, `.superpowers/`, `release-work/`, or unrelated user files.

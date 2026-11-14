# Infrastructure Connections Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a backend-mediated infrastructure connection center that discovers approved test-environment connection configs from Alibaba Cloud MSE/Nacos, returns only typed and masked metadata, and audits every short-lived secret reveal or copy.

**Architecture:** Add a narrow MSE gateway, a fail-closed policy, and product-specific parsers behind `InfrastructureConnectionService`; cache only masked records and source locators, then re-fetch one Nacos config for every secret action. Expose four permission-protected HTTP endpoints and render them in a React page with internal table scrolling and a type-specific detail drawer.

**Tech Stack:** Java 8, Spring Boot 2.7.18, Spring Security, Alibaba Cloud MSE SDK `7.24.0`, Alibaba credentials default provider chain, Jackson/YAML, React 19, TypeScript 5.9, Ant Design 6, Node 24 test runner

---

## File Map

### Backend dependencies and configuration

- Modify `backend/pom.xml`: add MSE, YAML, backend test, and security-test dependencies.
- Modify `.env.example`: document non-secret infrastructure feature and whitelist keys.
- Modify `backend/src/main/resources/application.yml`: bind placeholders only; do not copy any real endpoint or credential.
- Create `backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java`: feature switch, allowed regions/instances/namespaces/groups, cache and reveal durations.

### Backend connection discovery

- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/MseNacosGateway.java`: cloud API boundary.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/AliyunMseNacosGateway.java`: Alibaba SDK implementation.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionPolicy.java`: all allowlist and production rejection checks.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/ConfigDocumentDecoder.java`: flatten properties, JSON, YAML, and YML into normalized keys.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureTypeDetector.java`: map approved Data ID prefixes to product/category.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureSecretClassifier.java`: classify plain, encrypted, external-reference, missing, and unavailable secret values.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionResolver.java`: backend-only discovery and short-lived resolved-connection callback used by both pages.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/DefaultInfrastructureConnectionResolver.java`: the only service allowed to combine the MSE gateway, policy, decoder, and parser registry.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCache.java`: cache only masked snapshots and source locators.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/SourceLocator.java`: non-secret source identity including Region and cloud instance ID.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/ResolvedInfrastructureConnection.java`: callback-scoped parser result; never returned by a Controller or cached.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/SecretState.java`: secret availability classification.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/InfrastructureConnectionParser.java`: parser contract.
- Create `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/InfrastructureConnectionParserRegistry.java`: exact parser lookup.
- Create `DatabaseConnectionParser`, `RedisConnectionParser`, `ElasticsearchConnectionParser`, `KafkaConnectionParser`, and `RocketMqConnectionParser` under the same parser package. The database parser explicitly registers `MYSQL`, `POLARDB_MYSQL`, `POSTGRESQL`, and `POLARDB_POSTGRESQL`; it is not a generic unknown-type fallback.

### Backend API

- Create `backend/src/main/java/com/quotehub/admin/dto/InfrastructureConnectionQuery.java`.
- Create `backend/src/main/java/com/quotehub/admin/dto/InfrastructureSecretRevealRequest.java`.
- Create `backend/src/main/java/com/quotehub/admin/dto/InfrastructureSecretCopyRequest.java`.
- Create `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionVO.java`.
- Create `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionOptionsVO.java`.
- Create `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionListVO.java`.
- Create `backend/src/main/java/com/quotehub/admin/vo/InfrastructureSecretVO.java`.
- Create `backend/src/main/java/com/quotehub/admin/service/InfrastructureConnectionService.java`.
- Create `backend/src/main/java/com/quotehub/admin/service/impl/InfrastructureConnectionServiceImpl.java`.
- Create `backend/src/main/java/com/quotehub/admin/controller/InfrastructureConnectionController.java`.
- Modify `backend/src/main/java/com/quotehub/admin/common/AuditModuleResolver.java`: map `/api/infrastructure` to `基础设施`.

### Frontend

- Create `frontend/src/api/infrastructure.ts`: typed backend calls.
- Create `frontend/src/pages/infrastructure/secretVisibility.ts`: pure expiry and masking helpers.
- Create `frontend/tests/secretVisibility.test.ts`: expiry/masking tests.
- Create `frontend/src/pages/infrastructure/ConnectionsPage.tsx`: connection center page.
- Create `frontend/src/pages/infrastructure/infrastructure.css`: page-only layout using theme variables.
- Modify `frontend/src/router/index.tsx`: register `infrastructure/connections`.

### Backend tests

- Create tests mirroring the new classes under `backend/src/test/java/com/quotehub/admin/`.

## Task 1: Add SDK and test foundations

**Files:**
- Modify: `backend/pom.xml`

- [ ] **Step 1: Add backend test dependencies**

Add these dependencies before the closing `</dependencies>`:

```xml
<dependency>
    <groupId>com.aliyun</groupId>
    <artifactId>mse20190531</artifactId>
    <version>7.24.0</version>
</dependency>
<dependency>
    <groupId>com.fasterxml.jackson.dataformat</groupId>
    <artifactId>jackson-dataformat-yaml</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-test</artifactId>
    <scope>test</scope>
</dependency>
<dependency>
    <groupId>org.springframework.security</groupId>
    <artifactId>spring-security-test</artifactId>
    <scope>test</scope>
</dependency>
```

- [ ] **Step 2: Verify dependency resolution and Java 8 compilation**

Run from `backend`:

```powershell
mvn -q -DskipTests compile
```

Expected: `BUILD SUCCESS`; no unsupported class-version error from MSE `7.24.0`.

- [ ] **Step 3: Inspect dependency conflicts**

Run:

```powershell
mvn -q dependency:tree '-Dincludes=com.aliyun:*,com.fasterxml.jackson.dataformat:*'
```

Expected: one `mse20190531` line and one effective YAML module; no duplicate Spring Boot version is introduced.

- [ ] **Step 4: Commit dependency foundation**

```powershell
git add backend/pom.xml
git commit -m "build: add infrastructure discovery dependencies"
```

## Task 2: Implement fail-closed configuration and policy

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionPolicy.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionPolicyTest.java`
- Modify: `.env.example`
- Modify: `backend/src/main/resources/application.yml`

- [ ] **Step 1: Write policy tests first**

Create `InfrastructureConnectionPolicyTest.java`:

```java
package com.quotehub.admin.service.infrastructure;

import com.quotehub.admin.common.BizException;
import com.quotehub.admin.config.InfrastructureProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InfrastructureConnectionPolicyTest {
    private InfrastructureConnectionPolicy policy;

    @BeforeEach
    void setUp() {
        InfrastructureProperties properties = new InfrastructureProperties();
        properties.setRegions(Collections.singletonList("cn-test"));
        properties.setInstances(Collections.singletonList("uat2-config-nacos"));
        properties.setNamespaces(Arrays.asList("dev", "qa", "uat"));
        properties.setGroups(Collections.singletonList("public"));
        policy = new InfrastructureConnectionPolicy(properties);
    }

    @Test
    void acceptsConfiguredTestScope() {
        assertDoesNotThrow(() -> policy.requireAllowed(
                "cn-test", "uat2-config-nacos", "uat", "public"));
    }

    @Test
    void rejectsProductionRegardlessOfAllowlist() {
        assertThrows(BizException.class, () -> policy.requireAllowed(
                "cn-test", "prd-config-nacos", "prd", "public"));
        assertThrows(BizException.class, () -> policy.requireAllowed(
                "prd-region", "uat2-config-nacos", "uat", "public"));
        assertThrows(BizException.class, () -> policy.requireAllowed(
                "cn-test", "uat2-config-nacos", "uat", "prd-group"));
        assertThrows(BizException.class, () ->
                policy.requireConnectionDataId("mysql_prd_conn.properties"));
    }

    @Test
    void rejectsUnknownInstanceNamespaceAndGroup() {
        assertThrows(BizException.class, () -> policy.requireAllowed(
                "cn-test", "other", "uat", "public"));
        assertThrows(BizException.class, () -> policy.requireAllowed(
                "cn-test", "uat2-config-nacos", "other", "public"));
        assertThrows(BizException.class, () -> policy.requireAllowed(
                "cn-test", "uat2-config-nacos", "uat", "DEFAULT_GROUP"));
    }

    @Test
    void onlyAcceptsConnectionFileNames() {
        assertDoesNotThrow(() -> policy.requireConnectionDataId("mysql_trade_conn.properties"));
        assertDoesNotThrow(() -> policy.requireConnectionDataId("kafka_trade_conn.yaml"));
        assertThrows(BizException.class, () -> policy.requireConnectionDataId("application.properties"));
        assertThrows(BizException.class, () -> policy.requireConnectionDataId("redis_password.json"));
    }
}
```

- [ ] **Step 2: Run the policy test and verify RED**

```powershell
mvn -q '-Dtest=InfrastructureConnectionPolicyTest' test
```

Expected: compilation fails because the properties and policy classes do not exist.

- [ ] **Step 3: Implement configuration properties**

Create `InfrastructureProperties.java` with this exact public contract:

```java
package com.quotehub.admin.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Data
@Component
@ConfigurationProperties(prefix = "quotehub.infrastructure")
public class InfrastructureProperties {
    private boolean enabled = false;
    private List<String> regions = new ArrayList<>();
    private List<String> instances = new ArrayList<>();
    private List<String> namespaces = new ArrayList<>(Arrays.asList("dev", "qa", "uat"));
    private List<String> groups = new ArrayList<>(Arrays.asList("public"));
    private int cacheSeconds = 60;
    private int revealSeconds = 30;
    private int pageSize = 100;
    private int requestTimeoutSeconds = 10;
}
```

- [ ] **Step 4: Implement the policy**

Create `InfrastructureConnectionPolicy.java`:

```java
package com.quotehub.admin.service.infrastructure;

import com.quotehub.admin.common.BizException;
import com.quotehub.admin.config.InfrastructureProperties;

import java.util.Locale;
import java.util.regex.Pattern;

@org.springframework.stereotype.Component
public class InfrastructureConnectionPolicy {
    private static final Pattern CONNECTION_FILE = Pattern.compile(
            "^[A-Za-z0-9._-]+_conn\\.(properties|yaml|yml|json)$",
            Pattern.CASE_INSENSITIVE);

    private final InfrastructureProperties properties;

    public InfrastructureConnectionPolicy(InfrastructureProperties properties) {
        this.properties = properties;
    }

    public void requireEnabled() {
        if (!properties.isEnabled()) {
            throw new BizException("基础设施连接功能未启用");
        }
    }

    public void requireAllowed(String region, String instance, String namespace, String group) {
        rejectProduction(region);
        rejectProduction(instance);
        rejectProduction(namespace);
        rejectProduction(group);
        if (!properties.getRegions().contains(region)
                || !properties.getInstances().contains(instance)
                || !properties.getNamespaces().contains(namespace)
                || !properties.getGroups().contains(group)) {
            throw new BizException("请求的基础设施范围不在测试环境白名单内");
        }
    }

    public void requireConnectionDataId(String dataId) {
        rejectProduction(dataId);
        if (dataId == null || !CONNECTION_FILE.matcher(dataId).matches()) {
            throw new BizException("配置不是允许的连接配置");
        }
    }

    private void rejectProduction(String value) {
        if (value != null && value.toLowerCase(Locale.ROOT).contains("prd")) {
            throw new BizException("禁止访问生产环境基础设施");
        }
    }
}
```

`InfrastructureConnectionPolicy` is registered only through `@Component`; do not add a second `@Bean` definition.

- [ ] **Step 5: Add placeholder-only configuration**

Append to `.env.example`:

```dotenv
QUOTEHUB_INFRA_ENABLED=false
QUOTEHUB_MSE_REGIONS=
QUOTEHUB_MSE_INSTANCES=uat2-config-nacos
QUOTEHUB_MSE_NAMESPACES=dev,qa,uat
QUOTEHUB_MSE_GROUPS=public
```

Append under the existing top-level `quotehub:` block in `application.yml` without touching adjacent real datasource settings:

```yaml
  infrastructure:
    enabled: ${QUOTEHUB_INFRA_ENABLED:false}
    regions: ${QUOTEHUB_MSE_REGIONS:}
    instances: ${QUOTEHUB_MSE_INSTANCES:uat2-config-nacos}
    namespaces: ${QUOTEHUB_MSE_NAMESPACES:dev,qa,uat}
    groups: ${QUOTEHUB_MSE_GROUPS:public}
    cache-seconds: 60
    reveal-seconds: 30
    page-size: 100
    request-timeout-seconds: 10
```

- [ ] **Step 6: Run tests and compile**

```powershell
mvn -q '-Dtest=InfrastructureConnectionPolicyTest' test
mvn -q -DskipTests compile
```

Expected: both commands succeed.

- [ ] **Step 7: Commit policy and configuration**

```powershell
git add backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionPolicy.java backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionPolicyTest.java backend/src/main/resources/application.yml .env.example
git commit -m "feat: add infrastructure connection policy"
```

## Task 3: Add the MSE/Nacos gateway

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/MseNacosGateway.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/AliyunMseNacosGateway.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/MseCluster.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/MseNamespace.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/NacosConfigMetadata.java`

- [ ] **Step 1: Define the gateway contract and immutable-enough DTOs**

Use Lombok `@Value` DTOs with these constructors:

```java
public interface MseNacosGateway {
    List<MseCluster> listClusters(String regionId, int pageNum, int pageSize);
    List<MseNamespace> listNamespaces(String regionId, String instanceId);
    List<NacosConfigMetadata> listConfigs(String regionId, String instanceId,
                                          String namespaceId, String group,
                                          int pageNum, int pageSize);
    String getConfigContent(String regionId, String instanceId, String namespaceId,
                            String group, String dataId);
}
```

DTO fields:

```java
@Value public class MseCluster { String instanceId; String name; String regionId; }
@Value public class MseNamespace { String namespaceId; String showName; }
@Value public class NacosConfigMetadata { String dataId; String group; String format; }
```

- [ ] **Step 2: Implement default-credential MSE clients**

In `AliyunMseNacosGateway`, create one SDK client per Region with:

```java
private Client createClient(String regionId) throws Exception {
    com.aliyun.credentials.Client credential = new com.aliyun.credentials.Client();
    Config config = new Config()
            .setCredential(credential)
            .setRegionId(regionId)
            .setConnectTimeout(properties.getRequestTimeoutSeconds() * 1000)
            .setReadTimeout(properties.getRequestTimeoutSeconds() * 1000);
    return new Client(config);
}
```

Use the verified SDK calls and request fields:

```java
client.listClusters(new ListClustersRequest()
        .setRegionId(regionId)
        .setPageNum(pageNum)
        .setPageSize(pageSize));

client.listEngineNamespaces(new ListEngineNamespacesRequest()
        .setInstanceId(instanceId));

client.listNacosConfigs(new ListNacosConfigsRequest()
        .setRegionId(regionId)
        .setInstanceId(instanceId)
        .setNamespaceId(namespaceId)
        .setGroup(group)
        .setPageNum(pageNum)
        .setPageSize(pageSize));

client.getNacosConfig(new GetNacosConfigRequest()
        .setInstanceId(instanceId)
        .setNamespaceId(namespaceId)
        .setGroup(group)
        .setDataId(dataId));
```

Map only instance ID/name, namespace ID/show name, Data ID/group and format derived from the lower-case Data ID suffix, and the single requested content. Do not log generated request or response objects. Convert SDK failures to `BizException("读取测试环境 MSE/Nacos 失败")`; log only safe action, Region, instance ID, and Alibaba request ID when available.

- [ ] **Step 3: Verify SDK compilation without cloud credentials**

```powershell
mvn -q -DskipTests compile
```

Expected: compilation succeeds; no API call runs during Spring bean construction.

- [ ] **Step 4: Commit the gateway**

```powershell
git add backend/src/main/java/com/quotehub/admin/service/infrastructure
git commit -m "feat: add MSE Nacos discovery gateway"
```

## Task 4: Decode and parse typed connection configs

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/ConfigDocumentDecoder.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureTypeDetector.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureSecretClassifier.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/SourceLocator.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/ResolvedInfrastructureConnection.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/SecretState.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/InfrastructureConnectionParser.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/InfrastructureConnectionParserRegistry.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/DatabaseConnectionParser.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/RedisConnectionParser.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/ElasticsearchConnectionParser.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/KafkaConnectionParser.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/parser/RocketMqConnectionParser.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionVO.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureParsingTest.java`

- [ ] **Step 1: Write parsing tests first**

Cover these synthetic values only; never use a real password or endpoint:

```java
private SourceLocator source(String productType, String dataId, String format) {
    return new SourceLocator(
            "connection-1", "source-key-1", "cn-test", "cluster-1",
            "uat2-config-nacos", "namespace-uat", "uat", "public", dataId, format,
            productType.equals("REDIS") ? "CACHE"
                    : productType.equals("ELASTICSEARCH") ? "SEARCH"
                    : productType.equals("KAFKA") || productType.equals("ROCKETMQ")
                    ? "MESSAGE_QUEUE" : "DATABASE",
            productType);
}

@Test
void parsesDatabaseAndMasksPassword() {
    SourceLocator source = source("MYSQL", "mysql_demo_conn.properties", "properties");
    try (ResolvedInfrastructureConnection parsed = registry.parse(source, decoder.decode(
            source.getConfigFormat(),
            "url=jdbc:mysql://db.test:3306/demo\nusername=demo_user\npassword=fake-secret"))) {
        assertEquals("MYSQL", parsed.getProductType());
        assertEquals("db.test:3306 / demo", parsed.getEndpointSummary());
        assertEquals("demo_user", parsed.getPrincipalSummary());
        assertFalse(parsed.toMaskedView().toString().contains("fake-secret"));
    }
}

@Test
void parsesKafkaSecurityFields() {
    SourceLocator source = source("KAFKA", "kafka_demo_conn.yaml", "yaml");
    try (ResolvedInfrastructureConnection parsed = registry.parse(source, decoder.decode(
            source.getConfigFormat(),
            "bootstrapServers: kafka.test:9092\nsecurityProtocol: SASL_SSL\nusername: demo\npassword: fake-secret"))) {
        assertEquals("KAFKA", parsed.getProductType());
        assertEquals("SASL_SSL", parsed.getSafeFields().get("securityProtocol"));
    }
}

@Test
void refusesUnknownProductContent() {
    assertFalse(detector.detect("custom_demo_conn.properties").isPresent());
}

@Test
void recognizesEncryptedAndExternalSecretStates() {
    assertEquals(SecretState.ENCRYPTED, secretClassifier.classify("ENC(fake)"));
    assertEquals(SecretState.EXTERNAL_REFERENCE, secretClassifier.classify("${DEMO_PASSWORD}"));
}
```

- [ ] **Step 2: Run tests and verify RED**

```powershell
mvn -q '-Dtest=InfrastructureParsingTest' test
```

Expected: compilation fails because parsing classes do not exist.

- [ ] **Step 3: Implement decoder and exact type detector**

`ConfigDocumentDecoder.decode(format, content)` must flatten nested JSON/YAML to dot keys and load `.properties` with `Properties.load(new StringReader(content))`. Normalize keys to lower case without deleting punctuation. Reject content over `1_048_576` UTF-8 bytes, non-scalar JSON/YAML leaf values, and duplicate flattened keys with safe `BizException` messages that do not contain content or a value.

`InfrastructureTypeDetector` maps prefixes only:

```java
mysql_ -> MYSQL
polar_ -> POLARDB_MYSQL
postgres_ / pg_ -> POSTGRESQL
polarpg_ -> POLARDB_POSTGRESQL
redis_ -> REDIS
es_ / elasticsearch_ -> ELASTICSEARCH
kafka_ -> KAFKA
rocketmq_ / mq_ -> ROCKETMQ
```

`InfrastructureTypeDetector.detect(String dataId)` returns `Optional<String>` containing the exact product type above. Unknown prefixes return `Optional.empty()` before the body is fetched or decoded.

- [ ] **Step 4: Implement parser contract and registry**

The parser contract must expose:

```java
public interface InfrastructureConnectionParser {
    Set<String> productTypes();
    ResolvedInfrastructureConnection parse(SourceLocator source, Map<String, String> values);
}
```

`InfrastructureConnectionParserRegistry` exposes `parse(SourceLocator source, Map<String,String> values)`. It expands every parser's `productTypes()` into an immutable exact lookup map and fails application startup on duplicate registrations. Lookup throws `BizException("该基础设施类型尚未适配")` for a missing product type. `DatabaseConnectionParser.productTypes()` returns exactly `MYSQL`, `POLARDB_MYSQL`, `POSTGRESQL`, and `POLARDB_POSTGRESQL`; the other four parsers each return one product type.

- [ ] **Step 5: Implement product-specific allowlists**

Use these initial normalized-key allowlists; a key outside them is ignored even if it contains a suggestive word:

```text
Database URL: url, jdbcurl, datasource.url, spring.datasource.url
Database username: username, user, datasource.username, spring.datasource.username
Database password: password, datasource.password, spring.datasource.password
Redis: host, port, database, db, username, password, ssl, url, spring.redis.*
Elasticsearch: uris, nodes, hosts, scheme, protocol, username, password, apikey
Kafka: bootstrap.servers, bootstrapservers, security.protocol, securityprotocol,
       sasl.mechanism, saslmechanism, sasl.jaas.config, username, password
RocketMQ: namesrvaddr, nameserver, namespace, accesskey, secretkey, token
```

For `spring.redis.*`, accept only `spring.redis.host`, `port`, `database`, `username`, `password`, `ssl`, and `url`; the wildcard above is documentation shorthand, not a prefix-based return rule. Database parsers accept only JDBC schemes matching their detected product. Kafka JAAS parsing extracts only the registered username/password options and never returns the raw JAAS string. Authenticated Redis/Elasticsearch URLs are decomposed into safe endpoint and separate secret fields before any VO is created.

Each parser builds a `ResolvedInfrastructureConnection` with a `LinkedHashMap<String,String>` of safe fields, a separate mutable secret map, and a fixed copy-format map. `toMaskedView()` omits both secret-bearing maps entirely. `reveal(field)` and `copy(format)` perform exact map lookup and reject unknown keys; no parser accepts templates.

Use this resolved-connection shape. `getProductType()` delegates to `source.getProductType()` and `toMaskedView()` copies `safeFields` into the VO's `detailFields`:

```java
@Getter
@RequiredArgsConstructor
public final class ResolvedInfrastructureConnection implements AutoCloseable {
    private final SourceLocator source;
    private final String displayName;
    private final String endpointSummary;
    private final String principalSummary;
    private final SecretState secretState;
    private final String parseStatus;
    private final String warning;
    private final Map<String, String> safeFields;
    private final Map<String, String> secretFields;
    private final Map<String, String> copyPayloads;

    public String getProductType() {
        return source.getProductType();
    }

    public String reveal(String field) {
        String value = secretFields.get(field);
        if (value == null) throw new BizException("秘密字段不可用");
        return value;
    }

    public String copy(String format) {
        String value = copyPayloads.get(format);
        if (value == null) throw new BizException("复制格式不受支持");
        return value;
    }

    public InfrastructureConnectionVO toMaskedView() {
        return InfrastructureConnectionVO.builder()
                .connectionId(source.getConnectionId())
                .regionId(source.getRegionId())
                .instanceId(source.getInstanceId())
                .instanceName(source.getInstanceName())
                .namespace(source.getNamespace())
                .group(source.getGroup())
                .dataId(source.getDataId())
                .configFormat(source.getConfigFormat())
                .category(source.getCategory())
                .productType(source.getProductType())
                .displayName(displayName)
                .endpointSummary(endpointSummary)
                .principalSummary(principalSummary)
                .secretState(secretState.name())
                .parseStatus(parseStatus)
                .warning(warning)
                .detailFields(Collections.unmodifiableMap(
                        new LinkedHashMap<>(safeFields)))
                .build();
    }

    @Override
    public void close() {
        secretFields.clear();
        copyPayloads.clear();
    }
}

public enum SecretState {
    AVAILABLE, MISSING, ENCRYPTED, EXTERNAL_REFERENCE, UNSUPPORTED
}
```

`ResolvedInfrastructureConnection.close()` clears its mutable secret and copy maps. It is still callback-scoped because Java `String` objects cannot be reliably zeroed; it must never be cached, logged, serialized, stored in an exception, or returned by a Controller.

- [ ] **Step 6: Run parsing tests**

```powershell
mvn -q '-Dtest=InfrastructureParsingTest' test
```

Expected: PASS for database, Redis, Elasticsearch, Kafka, RocketMQ, unknown type, and secret-state cases.

- [ ] **Step 7: Commit parsing layer**

```powershell
git add backend/src/main/java/com/quotehub/admin/service/infrastructure backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionVO.java backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureParsingTest.java
git commit -m "feat: parse typed infrastructure connections"
```

## Task 5: Build the shared resolver, masked snapshot cache, and one-shot secret service

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureConnectionQuery.java`
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureSecretRevealRequest.java`
- Create: `backend/src/main/java/com/quotehub/admin/dto/InfrastructureSecretCopyRequest.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionOptionsVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureConnectionListVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureSecretVO.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/model/ResolvedInfrastructureConnection.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionResolver.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/DefaultInfrastructureConnectionResolver.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCache.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/InfrastructureConnectionService.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/impl/InfrastructureConnectionServiceImpl.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureConnectionSnapshotCacheTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/DefaultInfrastructureConnectionResolverTest.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/impl/InfrastructureConnectionServiceImplTest.java`

- [ ] **Step 1: Write resolver, cache, and service tests around an in-memory fake gateway**

Wire the fake gateway into the real `DefaultInfrastructureConnectionResolver`, then wire that resolver into the service. The service never receives the gateway. The fake gateway counts content reads and returns synthetic configs. Assert:

```java
assertEquals(1, result.getRecords().size());
assertFalse(result.toString().contains("fake-secret"));
assertEquals(1, fakeGateway.contentReadCount());

InfrastructureSecretVO revealed = service.reveal(connectionId, "password");
assertEquals("fake-secret", revealed.getValue());
assertEquals(2, fakeGateway.contentReadCount());

InfrastructureSecretVO copied = service.copy(connectionId, "USERNAME_PASSWORD");
assertEquals(3, fakeGateway.contentReadCount());
```

Also assert an unknown-prefix Data ID appears as `UNKNOWN/UNSUPPORTED` without incrementing content-read count.

- [ ] **Step 2: Run service test and verify RED**

```powershell
mvn -q '-Dtest=InfrastructureConnectionServiceImplTest' test
```

- [ ] **Step 3: Define the backend-only resolver contract and source models**

`SourceLocator` is immutable and contains only:

```java
String connectionId;
String connectionSourceKey;
String regionId;
String instanceId;
String instanceName;
String namespaceId;
String namespace;
String group;
String dataId;
String configFormat;
String category;
String productType;
```

`namespaceId` is the cloud API identifier used for Nacos calls; `namespace` is the approved display/environment name such as `uat`. Neither `SourceLocator` nor its `toString()` may contain configuration content, URL credentials, username, password, token, AccessKey, or SecretKey. `connectionId` identifies a current masked-list row; `connectionSourceKey` is the stable SHA-256 identity used by the resource catalog.

Define the request and response contracts exactly:

```java
@Data
public class InfrastructureConnectionQuery {
    private List<String> regions = new ArrayList<>();
    private List<String> instances = new ArrayList<>();
    private List<String> namespaces = new ArrayList<>();
    private List<String> groups = new ArrayList<>();
    private List<String> categories = new ArrayList<>();
    private List<String> productTypes = new ArrayList<>();
    private String keyword;
}

@Data
public class InfrastructureSecretRevealRequest {
    @NotBlank private String field;
}

@Data
public class InfrastructureSecretCopyRequest {
    @NotBlank private String format;
}
```

Annotate `InfrastructureConnectionVO` with Lombok `@Value` and `@Builder`; it contains exactly the approved list fields: `connectionId`, `regionId`, `instanceId`, `instanceName`, `namespace`, `group`, `dataId`, `configFormat`, `category`, `productType`, `displayName`, `endpointSummary`, `principalSummary`, `secretState`, `parseStatus`, `warning`, and `Map<String,String> detailFields`. `InfrastructureConnectionOptionsVO` contains allowed Regions, instances, namespaces, groups, categories, and product types. `InfrastructureConnectionListVO` contains `List<InfrastructureConnectionVO> records`, `InfrastructureConnectionOptionsVO options`, safe warning strings, `cacheExpiresAt`, and `fromCache`. `InfrastructureSecretVO` contains only `value` and `expiresAt`.

Use this exact resolver boundary:

```java
public interface InfrastructureConnectionResolver {
    List<SourceLocator> discoverSources(InfrastructureConnectionQuery query);

    <T> T withResolvedConnection(
            SourceLocator source,
            Function<ResolvedInfrastructureConnection, T> callback);
}
```

`DefaultInfrastructureConnectionResolver` is the only implementation. `discoverSources` uses the MSE gateway, matches the configured namespace against `MseNamespace.showName`, stores `MseNamespace.namespaceId` separately, applies policy to the display/environment name, and returns unknown types as locators without fetching their content. `withResolvedConnection` repeats the full policy, rejects `UNKNOWN`, fetches exactly one config with `namespaceId`, decodes it, selects the exact parser, invokes the callback synchronously, and clears all mutable secret buffers in `finally`. It never caches or returns `ResolvedInfrastructureConnection` outside the callback.

- [ ] **Step 4: Test and implement the focused snapshot cache**

Use a `ConcurrentHashMap<DiscoveryKey, CachedSnapshot>`; `CachedSnapshot` contains only:

- masked `InfrastructureConnectionVO` records
- `connectionId -> SourceLocator`
- expiry timestamp

It must not contain config content, parsed secret maps, password, SecretKey, Token, API Key, or authenticated URL.

`InfrastructureConnectionSnapshotCacheTest` constructs a `CachedSnapshot` with one masked VO and one `SourceLocator`, stores it, reads it before expiry, and verifies expiry/invalidation. Assert the retrieved snapshot string does not contain the synthetic parser secret. Test this class directly; do not add reflective cache access or any test-only method to `InfrastructureConnectionService`.

Use this cache API; `DiscoveryKey` and `CachedSnapshot` are package-private immutable nested value classes in the cache file:

```java
Optional<CachedSnapshot> get(DiscoveryKey key, Instant now);
void put(DiscoveryKey key, CachedSnapshot snapshot);
Optional<SourceLocator> findLocator(String connectionId, Instant now);
void invalidate(DiscoveryKey key);
void invalidateAll();
```

`DiscoveryKey` contains normalized, sorted Region, instance, namespace, Group, category, and product filters. `CachedSnapshot` contains the masked `InfrastructureConnectionListVO`, an unmodifiable `Map<String,SourceLocator>`, and `Instant expiresAt`. `findLocator` removes expired snapshots before searching and never returns a locator from an expired snapshot.

- [ ] **Step 5: Implement the service over the resolver and cache**

Use this public service contract:

```java
public interface InfrastructureConnectionService {
    InfrastructureConnectionListVO list(InfrastructureConnectionQuery query);
    InfrastructureConnectionListVO refresh(InfrastructureConnectionQuery query);
    InfrastructureSecretVO reveal(String connectionId, String field);
    InfrastructureSecretVO copy(String connectionId, String format);
}
```

Resolver discovery order:

1. require feature enabled
2. list allowed clusters
3. exact-match allowed instance names
4. list allowed namespaces
5. page all config metadata
6. filter file name and known type before content fetch
7. return safe `SourceLocator` values

Service list order:

1. read an unexpired masked snapshot
2. otherwise call `resolver.discoverSources(query)`
3. resolve known sources one at a time and immediately convert them to masked VOs
4. convert unknown sources directly to metadata-only `UNKNOWN/UNSUPPORTED` VOs
5. cache only the resulting list and locators
6. discard every resolved object when its resolver callback exits

For each known source, discovery calls `resolver.withResolvedConnection(source, resolved -> resolved.toMaskedView())`; unknown sources are converted directly to `UNKNOWN/UNSUPPORTED` views without resolving. `reveal` and `copy` locate `SourceLocator` only from the unexpired snapshot, then call `resolver.withResolvedConnection` for exactly one fresh fetch. Set `expiresAt = now + revealSeconds`. The connection service must not call `MseNacosGateway`, `ConfigDocumentDecoder`, or a parser directly.

- [ ] **Step 6: Run resolver, cache, service, and full backend tests**

```powershell
mvn -q '-Dtest=DefaultInfrastructureConnectionResolverTest,InfrastructureConnectionSnapshotCacheTest,InfrastructureConnectionServiceImplTest' test
mvn -q test
```

Expected: PASS; no test logs contain `fake-secret`.

- [ ] **Step 7: Commit service layer**

```powershell
git add backend/src/main/java/com/quotehub/admin/dto backend/src/main/java/com/quotehub/admin/vo backend/src/main/java/com/quotehub/admin/service backend/src/test/java/com/quotehub/admin/service/infrastructure backend/src/test/java/com/quotehub/admin/service/impl/InfrastructureConnectionServiceImplTest.java
git commit -m "feat: add masked infrastructure connection service"
```

## Task 6: Add protected and audited HTTP endpoints

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/controller/InfrastructureConnectionController.java`
- Modify: `backend/src/main/java/com/quotehub/admin/common/AuditModuleResolver.java`
- Test: `backend/src/test/java/com/quotehub/admin/controller/InfrastructureConnectionControllerTest.java`

- [ ] **Step 1: Write MockMvc permission and no-store tests**

Use `@WebMvcTest(InfrastructureConnectionController.class)`, `@MockBean InfrastructureConnectionService`, and `spring-security-test`. Cover:

```java
mockMvc.perform(get("/api/infrastructure/connections"))
        .andExpect(status().isUnauthorized());

mockMvc.perform(get("/api/infrastructure/connections")
        .with(user("viewer").authorities(() -> "infra:connection:view")))
        .andExpect(status().isOk());

mockMvc.perform(post("/api/infrastructure/connections/id/secret/reveal")
        .with(user("viewer").authorities(() -> "infra:connection:view"))
        .with(csrf())
        .contentType(APPLICATION_JSON)
        .content("{\"field\":\"password\"}"))
        .andExpect(status().isForbidden());

mockMvc.perform(post("/api/infrastructure/connections/id/secret/reveal")
        .with(user("operator").authorities(() -> "infra:connection:config"))
        .with(csrf())
        .contentType(APPLICATION_JSON)
        .content("{\"field\":\"password\"}"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", containsString("no-store")));
```

- [ ] **Step 2: Implement controller methods**

Use these mappings and annotations:

```java
@GetMapping
@PreAuthorize("hasAuthority('infra:connection:view')")
@AuditLog(module = "基础设施", action = "查询连接")

@PostMapping("/refresh")
@PreAuthorize("hasAuthority('infra:connection:view')")
@AuditLog(module = "基础设施", action = "刷新连接")

@PostMapping("/{connectionId}/secret/reveal")
@PreAuthorize("hasAuthority('infra:connection:config')")
@AuditLog(module = "基础设施", action = "显示秘密")

@PostMapping("/{connectionId}/secret/copy")
@PreAuthorize("hasAuthority('infra:connection:config')")
@AuditLog(module = "基础设施", action = "复制连接参数")
```

Return secret responses through `ResponseEntity<Result<InfrastructureSecretVO>>` with:

```java
.cacheControl(CacheControl.noStore())
.header("Pragma", "no-cache")
```

Add `MODULE_MAP.put("/api/infrastructure", "基础设施");` before broader path entries.

- [ ] **Step 3: Run controller tests**

```powershell
mvn -q '-Dtest=InfrastructureConnectionControllerTest' test
```

Expected: unauthorized, forbidden, allowed, and no-store assertions pass.

- [ ] **Step 4: Commit HTTP layer**

```powershell
git add backend/src/main/java/com/quotehub/admin/controller/InfrastructureConnectionController.java backend/src/main/java/com/quotehub/admin/common/AuditModuleResolver.java backend/src/test/java/com/quotehub/admin/controller/InfrastructureConnectionControllerTest.java
git commit -m "feat: expose audited infrastructure connection APIs"
```

## Task 7: Build frontend API and secret lifecycle helpers

**Files:**
- Create: `frontend/src/api/infrastructure.ts`
- Create: `frontend/src/pages/infrastructure/secretVisibility.ts`
- Create: `frontend/tests/secretVisibility.test.ts`

- [ ] **Step 1: Write helper tests first**

```typescript
import assert from 'node:assert/strict';
import test from 'node:test';
import { isSecretExpired, maskSecret, remainingSeconds } from '../src/pages/infrastructure/secretVisibility.ts';

test('masks every non-empty secret without exposing its length', () => {
  assert.equal(maskSecret('abc'), '••••••••');
  assert.equal(maskSecret('a-very-long-secret'), '••••••••');
});

test('expires at the backend timestamp', () => {
  assert.equal(isSecretExpired('2026-07-17T10:00:00Z', Date.parse('2026-07-17T10:00:01Z')), true);
  assert.equal(remainingSeconds('2026-07-17T10:00:30Z', Date.parse('2026-07-17T10:00:00Z')), 30);
});
```

- [ ] **Step 2: Verify RED**

```powershell
node --test tests/secretVisibility.test.ts
```

- [ ] **Step 3: Implement pure helpers**

```typescript
export const MASKED_SECRET = '••••••••';

export function maskSecret(value?: string | null) {
  return value ? MASKED_SECRET : '';
}

export function isSecretExpired(expiresAt: string, now = Date.now()) {
  return Date.parse(expiresAt) <= now;
}

export function remainingSeconds(expiresAt: string, now = Date.now()) {
  return Math.max(0, Math.ceil((Date.parse(expiresAt) - now) / 1000));
}
```

- [ ] **Step 4: Add typed API calls**

`infrastructure.ts` must use the shared `request` instance and expose:

```typescript
listInfrastructureConnections(params)
refreshInfrastructureConnections(params)
revealInfrastructureSecret(connectionId, field)
copyInfrastructureSecret(connectionId, format)
```

The list type has no `password`, `secret`, `token`, `content`, or raw URL field. The secret response type is `{ value: string; expiresAt: string }`.

- [ ] **Step 5: Run helper tests**

```powershell
node --test tests/secretVisibility.test.ts
```

- [ ] **Step 6: Commit frontend foundation**

```powershell
git add frontend/src/api/infrastructure.ts frontend/src/pages/infrastructure/secretVisibility.ts frontend/tests/secretVisibility.test.ts
git commit -m "feat: add infrastructure frontend API"
```

## Task 8: Build the connection center page and dynamic route

**Files:**
- Create: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- Create: `frontend/src/pages/infrastructure/infrastructure.css`
- Modify: `frontend/src/router/index.tsx`

- [ ] **Step 1: Register the route component**

Import `ConnectionsPage` and add:

```typescript
'infrastructure/connections': ConnectionsPage,
```

to `componentMap`.

- [ ] **Step 2: Implement the approved layout**

The page must render:

- `.page-panel` root
- title and five summary cards
- `.toolbar` / `.toolbar-search` filters for instance, namespace, category, product, keyword
- category tags
- Ant Design `Table` with `scroll={{ x: 1450, y: 'calc(100vh - 390px)' }}`
- right-side `Drawer` with safe fields
- `PermissionButton permission="infra:connection:config"` for reveal/copy actions

Use `useEffect` cleanup to clear all revealed values and timers. Copy always calls `copyInfrastructureSecret`, even when a value is currently visible. After `navigator.clipboard.writeText`, drop the returned value and show the clipboard warning from the spec.

- [ ] **Step 3: Add page-only styles**

Use only `var(--qh-panel-bg)`, `var(--qh-border)`, `var(--qh-text)`, `var(--qh-muted-bg)`, Ant Design tokens, and `[data-theme="obsidian"]` overrides. Do not add hard-coded production theme colors.

- [ ] **Step 4: Build frontend**

```powershell
npm run build
```

Expected: TypeScript and Vite succeed; no componentMap missing import.

- [ ] **Step 5: Commit page**

```powershell
git add frontend/src/pages/infrastructure frontend/src/router/index.tsx
git commit -m "feat: add infrastructure connection center page"
```

## Task 9: Menu context, SQL handoff, and end-to-end verification

**Files:**
- No SQL file is created.
- Verify all files changed by Tasks 1-8.

- [ ] **Step 1: Refresh current menu context**

Run from repository root:

```powershell
& .\scripts\.venv\Scripts\python.exe scripts\export_menu_context.py --compact
```

Expected: current `sys_menu` schema, root menu sorts, paths, permissions, buttons, and role bindings. Do not use the July 17 snapshot if current output differs.

- [ ] **Step 2: Produce manual, idempotent menu SQL in the user handoff**

The SQL must:

- create type=0 `/infrastructure` only when absent
- create type=1 `/infrastructure/connections`, component `infrastructure/connections`, permission `infra:connection:view`
- create type=2 `infra:connection:config` under the page
- omit every auto-increment ID
- resolve parent IDs by stable paths
- use the current root sort context
- omit role grants unless the user separately requests them
- not be executed by the agent

- [ ] **Step 3: Run backend tests and compile**

```powershell
cd backend
mvn -q test
mvn -q -DskipTests compile
```

Expected: both succeed.

- [ ] **Step 4: Run frontend tests and build**

```powershell
cd frontend
node --test tests/*.test.ts
npm run build
```

Expected: tests and build succeed.

- [ ] **Step 5: Security grep**

From repository root:

```powershell
rg -n "AccessKeySecret|fake-secret|password=.*[^}]|content.*InfrastructureConnectionVO" backend/src frontend/src
```

Expected: no real secret, no test secret in production source, and no raw Nacos content field in frontend/list VO.

- [ ] **Step 6: Start dev services and verify in browser**

Start backend with dev profile and frontend on strict port 5173. Verify:

- `window.scrollY === 0` while table body scrolls
- four themes render readable table and drawer
- view-only users see no secret controls
- secret reveal clears after 30 seconds
- every copy makes a fresh network request
- response headers contain `Cache-Control: no-store`
- audit page records separate reveal and copy actions
- any `prd` request fails

- [ ] **Step 7: Commit verification-only fixes if required**

Stage only files directly changed to fix failed verification and commit:

```powershell
git commit -m "fix: complete infrastructure connection verification"
```

Do not stage root `.env`, `.env.*`, `.superpowers/`, `release-work/`, or unrelated user files.

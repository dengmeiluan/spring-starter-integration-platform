package io.github.dengmeiluan.infra.catalog;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.common.BizException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import java.text.Normalizer;
import java.time.Instant;
import java.util.Collections;
import java.util.function.Consumer;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * ResourceIdentityTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureResourceIdentityValidatorTest
 * @see InfrastructureResourceKeyFactoryTest
 * @see SafeResourceAttributeValidatorTest
 * @see InfrastructureCommentTextTest
 */
@Suite
@SelectClasses({ResourceIdentityTests.InfrastructureResourceIdentityValidatorTest.class, ResourceIdentityTests.InfrastructureResourceKeyFactoryTest.class, ResourceIdentityTests.SafeResourceAttributeValidatorTest.class, ResourceIdentityTests.InfrastructureCommentTextTest.class})
public final class ResourceIdentityTests {
    private ResourceIdentityTests() {
    }

    // ──── InfrastructureResourceIdentityValidatorTest ────

    static class InfrastructureResourceIdentityValidatorTest {

        private static final String SYNTHETIC_CREDENTIAL =
                "credential=synthetic-readonly-password";

        private final InfrastructureResourceIdentityValidator validator =
                new InfrastructureResourceIdentityValidator();

        @ParameterizedTest(name = "{0}")
        @MethodSource("invalidSourceCases")
        void rejectsInvalidSourceIdentity(String description, Consumer<InfrastructureSource.InfrastructureSourceBuilder> mutation) {
            InfrastructureSource.InfrastructureSourceBuilder builder = validNacosSourceBuilder();
            mutation.accept(builder);

            assertThrows(BizException.class, () -> validator.validateSource(builder.build()));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("invalidResourceCases")
        void rejectsInvalidResourceIdentity(
                String description,
                InfrastructureResourceType resourceType,
                String resourceName,
                String parentPath) {
            ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                    .resourceType(resourceType)
                    .resourceName(resourceName)
                    .parentPath(parentPath)
                    .safeAttributes(Collections.emptyMap())
                    .build();

            assertThrows(BizException.class, () -> validator.validateResource(resource));
        }

        @Test
        void acceptsMaximumClosedIdentityLengths() {
            InfrastructureSource source = validNacosSourceBuilder()
                    .environment("uat")
                    .regionId(repeat('r', 64))
                    .instanceId(repeat('i', 256))
                    .clusterAlias(repeat('c', 256))
                    .namespaceId(repeat('n', 256))
                    .namespaceName(repeat('d', 256))
                    .group(repeat('g', 256))
                    .dataId(repeat('x', 256))
                    .build();
            ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                    .resourceType(InfrastructureResourceType.TABLE)
                    .resourceName(repeat('t', 512))
                    .parentPath(repeat('p', 1024))
                    .safeAttributes(Collections.emptyMap())
                    .build();

            validator.validateSource(source);
            validator.validateResource(resource);
        }

        @Test
        void namespaceNameIsNfcTrimmedButCaseSensitiveAndMustMatchRegistration() {
            String decomposed = Normalizer.normalize("Caf\u00e9", Normalizer.Form.NFD);

            assertEquals("Caf\u00e9", validator.validateNamespaceName(" Caf\u00e9 ", decomposed));
            assertThrows(BizException.class,
                    () -> validator.validateNamespaceName("Caf\u00e9", "caf\u00e9"));
            assertThrows(BizException.class,
                    () -> validator.validateNamespaceName("Caf\u00e9", "different"));
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "", " ", "line\rbreak", "line\nbreak", "bad\u0000name",
                "https://catalog.invalid/path", "user:pass@catalog.invalid", "password=synthetic",
                " https://catalog.invalid/path ", " user:pass@catalog.invalid ", " token=synthetic "
        })
        void rejectsUnsafeNamespaceDisplayNames(String value) {
            assertThrows(BizException.class, () -> validator.validateNamespaceName(value, null));
        }

        @Test
        void unknownProductValuesFailClosedWithFixedError() {
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> InfrastructureProductType.require("unknown-product"));

            assertEquals(InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE, exception.getErrorCode());
            assertEquals(exception.getErrorCode().getSafeMessage(), exception.getMessage());
        }

        @ParameterizedTest
        @MethodSource("unsafeErrorSummaries")
        void scanBatchRejectsCallerControlledErrorSummaries(String errorSummary) {
            assertThrows(BizException.class, () -> InfrastructureScanBatch.builder()
                    .status(InfrastructureScanStatus.FAILED)
                    .resources(Collections.emptyList())
                    .errorCode(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED)
                    .errorSummary(errorSummary)
                    .attemptedAt(Instant.EPOCH)
                    .build());
        }

        @Test
        void scanBatchToStringOmitsSummaryAndResourceDetails() {
            ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                    .resourceType(InfrastructureResourceType.TABLE)
                    .resourceName("synthetic-resource-name")
                    .parentPath("synthetic-parent")
                    .safeAttributes(Collections.singletonMap("displayName", "synthetic-safe-attribute"))
                    .build();
            InfrastructureCatalogErrorCode errorCode = InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
            InfrastructureScanBatch batch = InfrastructureScanBatch.builder()
                    .status(InfrastructureScanStatus.PARTIAL)
                    .resources(Collections.singletonList(resource))
                    .errorCode(errorCode)
                    .errorSummary(errorCode.getSafeMessage())
                    .attemptedAt(Instant.EPOCH)
                    .durationMillis(1L)
                    .build();

            assertFalse(batch.toString().contains(errorCode.getSafeMessage()));
            assertFalse(batch.toString().contains("synthetic-resource-name"));
            assertFalse(batch.toString().contains("synthetic-safe-attribute"));
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("credentialIdentityCases")
        void credentialKeywordFailsWithFixedSafeError(
                String description, Consumer<InfrastructureResourceIdentityValidator> validation) {
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class, () -> validation.accept(validator));

            assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST, exception.getErrorCode());
            assertEquals(exception.getErrorCode().getSafeMessage(), exception.getMessage());
            assertFalse(exception.toString().contains("synthetic-readonly-password"));
        }

        private static Stream<Arguments> invalidSourceCases() {
            return Stream.of(
                    Arguments.of("null provider", mutation(builder -> builder.providerType(null))),
                    Arguments.of("null product", mutation(builder -> builder.productType(null))),
                    Arguments.of("blank environment", mutation(builder -> builder.environment(" "))),
                    Arguments.of("environment too long", mutation(builder -> builder.environment(repeat('e', 33)))),
                    Arguments.of("Region too long", mutation(builder -> builder.regionId(repeat('r', 65)))),
                    Arguments.of("instance too long", mutation(builder -> builder.instanceId(repeat('i', 257)))),
                    Arguments.of("cluster too long", mutation(builder -> builder.clusterAlias(repeat('c', 257)))),
                    Arguments.of("Namespace coordinate too long", mutation(builder -> builder.namespaceId(repeat('n', 257)))),
                    Arguments.of("Namespace display too long", mutation(builder -> builder.namespaceName(repeat('d', 257)))),
                    Arguments.of("Group too long", mutation(builder -> builder.group(repeat('g', 257)))),
                    Arguments.of("Data ID too long", mutation(builder -> builder.dataId(repeat('x', 257)))),
                    Arguments.of("control", mutation(builder -> builder.instanceId("bad\u0001id"))),
                    Arguments.of("CRLF", mutation(builder -> builder.dataId("bad\r\nid"))),
                    Arguments.of("URL", mutation(builder -> builder.namespaceId("https://catalog.invalid"))),
                    Arguments.of("userinfo", mutation(builder -> builder.group("user:pass@host"))),
                    Arguments.of("credential shaped", mutation(builder -> builder.dataId("token=synthetic"))),
                    Arguments.of("whitespace URL", mutation(builder -> builder.namespaceId(" https://catalog.invalid "))),
                    Arguments.of("whitespace userinfo", mutation(builder -> builder.group(" user:pass@host "))),
                    Arguments.of("whitespace credential", mutation(builder -> builder.dataId(" token=synthetic "))),
                    Arguments.of("Group wildcard", mutation(builder -> builder.group("DATABASE_*"))),
                    Arguments.of("Data ID wildcard", mutation(builder -> builder.dataId("database-?"))));
        }

        private static Stream<Arguments> invalidResourceCases() {
            return Stream.of(
                    Arguments.of("unknown enum", null, "table-a", "schema-a"),
                    Arguments.of("blank name", InfrastructureResourceType.TABLE, " ", "schema-a"),
                    Arguments.of("name too long", InfrastructureResourceType.TABLE, repeat('t', 513), "schema-a"),
                    Arguments.of("parent too long", InfrastructureResourceType.TABLE, "table-a", repeat('p', 1025)),
                    Arguments.of("control", InfrastructureResourceType.TABLE, "bad\u0001table", "schema-a"),
                    Arguments.of("CRLF", InfrastructureResourceType.TABLE, "table-a", "bad\r\npath"),
                    Arguments.of("URL", InfrastructureResourceType.TABLE, "https://catalog.invalid", "schema-a"),
                    Arguments.of("userinfo", InfrastructureResourceType.TABLE, "user:pass@host", "schema-a"),
                    Arguments.of("credential", InfrastructureResourceType.TABLE, "password=synthetic", "schema-a"),
                    Arguments.of("whitespace URL", InfrastructureResourceType.TABLE,
                            " https://catalog.invalid ", "schema-a"),
                    Arguments.of("whitespace userinfo", InfrastructureResourceType.TABLE,
                            " user:pass@host ", "schema-a"),
                    Arguments.of("whitespace credential", InfrastructureResourceType.TABLE,
                            " password=synthetic ", "schema-a"));
        }

        private static Stream<String> unsafeErrorSummaries() {
            return Stream.of(
                    "synthetic-readonly-password",
                    "username=synthetic-user",
                    "user:pass@catalog.invalid",
                    "Bearer synthetic-token",
                    new IllegalStateException("synthetic transport failure").toString());
        }

        private static Stream<Arguments> credentialIdentityCases() {
            return Stream.of(
                    Arguments.of("resource name credential", identityValidation(validation -> validation.validateResource(
                            resource(SYNTHETIC_CREDENTIAL, "schema-a")))),
                    Arguments.of("parent path credential", identityValidation(validation -> validation.validateResource(
                            resource("table-a", SYNTHETIC_CREDENTIAL)))),
                    Arguments.of("Nacos Group credential", identityValidation(validation -> validation.validateSource(
                            validNacosSourceBuilder().group(SYNTHETIC_CREDENTIAL).build()))),
                    Arguments.of("Nacos Data ID credential", identityValidation(validation -> validation.validateSource(
                            validNacosSourceBuilder().dataId(SYNTHETIC_CREDENTIAL).build()))));
        }

        private static Consumer<InfrastructureResourceIdentityValidator> identityValidation(
                Consumer<InfrastructureResourceIdentityValidator> validation) {
            return validation;
        }

        private static ScannedInfrastructureResource resource(String resourceName, String parentPath) {
            return ScannedInfrastructureResource.builder()
                    .resourceType(InfrastructureResourceType.TABLE)
                    .resourceName(resourceName)
                    .parentPath(parentPath)
                    .safeAttributes(Collections.emptyMap())
                    .build();
        }

        private static InfrastructureSource.InfrastructureSourceBuilder validNacosSourceBuilder() {
            return InfrastructureSource.builder()
                    .providerType(InfrastructureProviderType.NACOS)
                    .environment("uat")
                    .regionId("cn-test-1")
                    .productType(InfrastructureProductType.MYSQL)
                    .registrationAlias("trusted-nacos")
                    .instanceId("mse-stable-a")
                    .instanceName("Database A")
                    .clusterAlias("mse-stable-a")
                    .namespaceId("namespace-a")
                    .namespaceName("Namespace A")
                    .group("DATABASE_GROUP")
                    .dataId("database-a")
                    .safeAttributes(Collections.singletonMap("displayName", "Database A"));
        }

        private static Consumer<InfrastructureSource.InfrastructureSourceBuilder> mutation(
                Consumer<InfrastructureSource.InfrastructureSourceBuilder> mutation) {
            return mutation;
        }

        private static String repeat(char value, int length) {
            StringBuilder result = new StringBuilder(length);
            for (int index = 0; index < length; index++) {
                result.append(value);
            }
            return result.toString();
        }

        @Test
        void topicAndConsumerGroupMayCarryConfirmedShardPatterns() {
            ScannedInfrastructureResource topic = ScannedInfrastructureResource.builder()
                    .resourceType(InfrastructureResourceType.TOPIC)
                    .resourceName("bond_price_mix_trade_flow_2023_03")
                    .logicalResourceName("bond_price_mix_trade_flow")
                    .shardPattern(InfrastructureShardPattern.MONTH)
                    .safeAttributes(Collections.emptyMap())
                    .build();
            validator.validateLogicalMetadata(topic);

            ScannedInfrastructureResource group = ScannedInfrastructureResource.builder()
                    .resourceType(InfrastructureResourceType.CONSUMER_GROUP)
                    .resourceName("bond_price_consumer_group-bond_price_mix_trade_flow_2023_03")
                    .logicalResourceName(
                            "bond_price_consumer_group-bond_price_mix_trade_flow")
                    .shardPattern(InfrastructureShardPattern.MONTH)
                    .safeAttributes(Collections.emptyMap())
                    .build();
            validator.validateLogicalMetadata(group);
        }

        @Test
        void nonTableMiddlewareStillRejectsShardPatterns() {
            ScannedInfrastructureResource index = ScannedInfrastructureResource.builder()
                    .resourceType(InfrastructureResourceType.INDEX)
                    .resourceName("log-2026.09")
                    .logicalResourceName("log")
                    .shardPattern(InfrastructureShardPattern.MONTH)
                    .safeAttributes(Collections.emptyMap())
                    .build();
            assertThrows(BizException.class,
                    () -> validator.validateLogicalMetadata(index));
        }
    }


    // ──── InfrastructureResourceKeyFactoryTest ────

    static class InfrastructureResourceKeyFactoryTest {

        private final InfrastructureResourceKeyFactory factory = new InfrastructureResourceKeyFactory();

        @Test
        void sourceAndResourceKeysIgnoreMutableDisplayAndEnvironmentFields() {
            InfrastructureSource first = aliyunSource("instance-a", "display-a", "uat");
            InfrastructureSource renamed = aliyunSource("instance-a", "display-b", "qa");

            assertEquals(factory.sourceKey(first), factory.sourceKey(renamed));
            assertEquals(
                    factory.resourceKey(first, resource(InfrastructureResourceType.TOPIC, "order-events", "")),
                    factory.resourceKey(renamed, resource(InfrastructureResourceType.TOPIC, "order-events", "")));
        }

        @Test
        void resourceKeysPreserveCaseSensitiveResourceIdentity() {
            InfrastructureSource source = aliyunSource("instance-a", "display-a", "uat");

            assertNotEquals(
                    factory.resourceKey(source, resource(InfrastructureResourceType.TOPIC, "OrderEvents", "")),
                    factory.resourceKey(source, resource(InfrastructureResourceType.TOPIC, "orderevents", "")));
            assertNotEquals(
                    factory.resourceKey(source, resource(InfrastructureResourceType.TABLE, "QuotedTable", "Public")),
                    factory.resourceKey(source, resource(InfrastructureResourceType.TABLE, "quotedtable", "public")));
        }

        @Test
        void resourceKeysNormalizeUnicodeNfcAndTrimWithoutChangingCase() {
            InfrastructureSource source = aliyunSource("instance-a", "display-a", "uat");
            String decomposed = Normalizer.normalize("Caf\u00e9", Normalizer.Form.NFD);

            assertEquals(
                    factory.resourceKey(source, resource(InfrastructureResourceType.TABLE, " Caf\u00e9 ", " Public ")),
                    factory.resourceKey(source, resource(InfrastructureResourceType.TABLE, decomposed, "Public")));
            assertNotEquals(
                    factory.resourceKey(source, resource(InfrastructureResourceType.TABLE, "Caf\u00e9", "Public")),
                    factory.resourceKey(source, resource(InfrastructureResourceType.TABLE, "caf\u00e9", "Public")));
        }

        @ParameterizedTest
        @MethodSource("instanceSources")
        void instanceIdentityUsesStableIdAndNeverDisplayName(
                InfrastructureSource source,
                InfrastructureSource renamed,
                InfrastructureSource changedIdentity,
                String stableResourceName) {
            ScannedInfrastructureResource instance = ScannedInfrastructureResource.builder()
                    .resourceType(InfrastructureResourceType.INSTANCE)
                    .resourceName(stableResourceName)
                    .parentPath("")
                    .safeAttributes(Collections.singletonMap("displayName", source.getInstanceName()))
                    .build();
            ScannedInfrastructureResource renamedInstance = ScannedInfrastructureResource.builder()
                    .resourceType(InfrastructureResourceType.INSTANCE)
                    .resourceName(stableResourceName)
                    .parentPath("")
                    .safeAttributes(Collections.singletonMap("displayName", renamed.getInstanceName()))
                    .build();
            String changedResourceName = changedIdentity.getProviderType() == InfrastructureProviderType.SELF_HOSTED
                    ? changedIdentity.getClusterAlias() : changedIdentity.getInstanceId();

            assertNotEquals(source.getInstanceName(), instance.getResourceName());
            assertEquals(factory.sourceKey(source), factory.sourceKey(renamed));
            assertEquals(factory.resourceKey(source, instance), factory.resourceKey(renamed, renamedInstance));
            assertNotEquals(factory.sourceKey(source), factory.sourceKey(changedIdentity));
            assertNotEquals(
                    factory.resourceKey(source, instance),
                    factory.resourceKey(changedIdentity,
                            resource(InfrastructureResourceType.INSTANCE, changedResourceName, "")));
        }

        @Test
        void keysAreLowercaseSha256Hex() {
            String sourceKey = factory.sourceKey(aliyunSource("instance-a", "display-a", "uat"));
            assertTrue(sourceKey.matches("[0-9a-f]{64}"));
        }

        @Test
        void logicalFamilyKeyIsStableAcrossProvidersSourcesAndEnvironments() {
            String first = factory.logicalFamilyKey(
                    InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                    "trade", "orders");
            String sameLogicalIdentity = factory.logicalFamilyKey(
                    InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                    "trade", "orders");

            assertEquals(first, sameLogicalIdentity);
            assertTrue(first.matches("[0-9a-f]{64}"));
        }

        @Test
        void logicalFamilyKeySeparatesEveryLogicalIdentityComponent() {
            String baseline = factory.logicalFamilyKey(
                    InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                    "trade", "orders");

            assertNotEquals(baseline, factory.logicalFamilyKey(
                    InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.TABLE,
                    "trade", "orders"));
            assertNotEquals(baseline, factory.logicalFamilyKey(
                    InfrastructureProductType.MYSQL, InfrastructureResourceType.DATABASE,
                    "trade", "orders"));
            assertNotEquals(baseline, factory.logicalFamilyKey(
                    InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                    "archive", "orders"));
            assertNotEquals(baseline, factory.logicalFamilyKey(
                    InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                    "trade", "payments"));
        }

        private static Stream<Arguments> instanceSources() {
            return Stream.of(
                    Arguments.of(
                            aliyunSource("rds-stable-a", "RDS Display A", "uat"),
                            aliyunSource("rds-stable-a", "RDS Display B", "uat"),
                            aliyunSource("rds-stable-b", "RDS Display A", "uat"),
                            "rds-stable-a"),
                    Arguments.of(
                            nacosDatabaseSource("mse-stable-a", "Database A"),
                            nacosDatabaseSource("mse-stable-a", "Database B"),
                            nacosDatabaseSource("mse-stable-b", "Database A"),
                            "mse-stable-a"),
                    Arguments.of(
                            selfHostedSource("rocket-cluster-a", "Rocket A"),
                            selfHostedSource("rocket-cluster-a", "Rocket B"),
                            selfHostedSource("rocket-cluster-b", "Rocket A"),
                            "rocket-cluster-a"));
        }

        private static InfrastructureSource aliyunSource(String instanceId, String instanceName, String environment) {
            return InfrastructureSource.builder()
                    .providerType(InfrastructureProviderType.ALIYUN)
                    .environment(environment)
                    .regionId("CN-Test-1")
                    .productType(InfrastructureProductType.RDS)
                    .registrationAlias("trusted-rds")
                    .instanceId(instanceId)
                    .instanceName(instanceName)
                    .safeAttributes(Collections.singletonMap("displayName", instanceName))
                    .build();
        }

        private static InfrastructureSource nacosDatabaseSource(String instanceId, String instanceName) {
            return InfrastructureSource.builder()
                    .providerType(InfrastructureProviderType.NACOS)
                    .environment("uat")
                    .regionId("CN-Test-1")
                    .productType(InfrastructureProductType.MYSQL)
                    .registrationAlias("trusted-nacos")
                    .instanceId(instanceId)
                    .instanceName(instanceName)
                    .namespaceId("namespace-a")
                    .namespaceName("Namespace A")
                    .group("DATABASE_GROUP")
                    .dataId("database-a")
                    .safeAttributes(Collections.singletonMap("displayName", instanceName))
                    .build();
        }

        @Test
        void nacosConnectionSourceKeyMatchesScanSideSourceKeyForSameCoordinates() {
            // 2.0.53 第八轮契约锁：快照发布写入的 connection_source_key 必须与扫描侧
            // sourceKey 同键空间——此前发布路径用连接解析器旧摘要，两套键空间零交集，
            // 连接→资源计数读侧 JOIN 恒空（298 条连接 resourceCount 全 null 实测根因）。
            // 另：快照记录坐标可能不全（group/dataId 为 null），canonical 必须吞掉 null。
            InfrastructureResourceKeyFactory factory = new InfrastructureResourceKeyFactory();
            InfrastructureSource source = nacosDatabaseSource("instance-a", "display-a");

            String canonical = factory.nacosConnectionSourceKey(
                    source.getRegionId(), source.getInstanceId(),
                    source.getNamespaceId(), source.getGroup(), source.getDataId());

            assertEquals(factory.sourceKey(source), canonical);
            assertNotEquals(canonical, factory.nacosConnectionSourceKey(
                    source.getRegionId(), source.getInstanceId(),
                    "other-namespace", source.getGroup(), source.getDataId()));
            assertNotEquals("", factory.nacosConnectionSourceKey(
                    "region", "instance", null, null, null));
        }

        private static InfrastructureSource selfHostedSource(String clusterAlias, String instanceName) {
            return InfrastructureSource.builder()
                    .providerType(InfrastructureProviderType.SELF_HOSTED)
                    .environment("prod")
                    .regionId("on-premise")
                    .productType(InfrastructureProductType.ROCKETMQ)
                    .registrationAlias(clusterAlias)
                    .instanceId("backend-instance-a")
                    .instanceName(instanceName)
                    .clusterAlias(clusterAlias)
                    .safeAttributes(Collections.singletonMap("displayName", instanceName))
                    .build();
        }

        private static ScannedInfrastructureResource resource(
                InfrastructureResourceType type, String name, String parentPath) {
            return ScannedInfrastructureResource.builder()
                    .resourceType(type)
                    .resourceName(name)
                    .parentPath(parentPath)
                    .safeAttributes(Collections.emptyMap())
                    .build();
        }
    }


    // ──── SafeResourceAttributeValidatorTest ────

    static class SafeResourceAttributeValidatorTest {

        private final SafeResourceAttributeValidator validator = new SafeResourceAttributeValidator();

        @ParameterizedTest
        @MethodSource("allRegisteredTuples")
        void allowsEveryRegisteredTypedAttributeTuple(
                InfrastructureProductType productType,
                InfrastructureResourceType resourceType,
                Map<String, ?> attributes) {
            Map<String, String> safe = validator.validate(productType, resourceType, attributes);

            assertEquals(attributes.size(), safe.size());
            assertThrows(UnsupportedOperationException.class, () -> safe.put("extra", "value"));
        }

        @Test
        void rejectsUnknownOrSecretAttributes() {
            assertThrows(BizException.class, () -> validator.validate(
                    InfrastructureProductType.KAFKA,
                    InfrastructureResourceType.TOPIC,
                    Collections.singletonMap("password", "synthetic-secret")));
            assertThrows(BizException.class, () -> validator.validate(
                    InfrastructureProductType.REDIS,
                    InfrastructureResourceType.INSTANCE,
                    Collections.singletonMap("unknown", "value")));
        }

        @ParameterizedTest
        @MethodSource("invalidTypedValues")
        void rejectsInvalidTypedValues(
                InfrastructureProductType productType,
                InfrastructureResourceType resourceType,
                String field,
                Object value) {
            assertThrows(BizException.class, () -> validator.validate(
                    productType, resourceType, Collections.singletonMap(field, value)));
        }

        @Test
        void displayNameIsAllowedOnlyForExplicitInstanceTuples() {
            assertThrows(BizException.class, () -> validator.validate(
                    InfrastructureProductType.KAFKA,
                    InfrastructureResourceType.TOPIC,
                    Collections.singletonMap("displayName", "Topic Display")));
        }

        @Test
        void normalizesDisplayNameToNfcAndTrimWithoutChangingCase() {
            Map<String, String> safe = validator.validate(
                    InfrastructureProductType.MYSQL,
                    InfrastructureResourceType.INSTANCE,
                    Collections.singletonMap("displayName", " Caf\u0065\u0301 "));

            assertEquals("Caf\u00e9", safe.get("displayName"));
        }

        @Test
        void normalizesEverySafeStringBeforeValidationAndReturn() {
            Map<String, String> safe = validator.validate(
                    InfrastructureProductType.KAFKA,
                    InfrastructureResourceType.INSTANCE,
                    Collections.singletonMap("version", " 3.8.0 "));

            assertEquals("3.8.0", safe.get("version"));
        }

        private static Stream<Arguments> invalidTypedValues() {
            return Stream.of(
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC,
                            "partitionCount", "-1"),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC,
                            "partitionCount", "01"),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC,
                            "partitionCount", "999999999999999999999999"),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                            "status", "not-a-status"),
                    Arguments.of(InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                            "relationKind", "INDEX"),
                    Arguments.of(InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                            "estimatedRows", "-1"),
                    Arguments.of(InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.TABLE,
                            "estimatedRows", "1.5"),
                    Arguments.of(InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                            "engine", "not an engine!!"),
                    Arguments.of(InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.INDEX,
                            "health", "blue"),
                    Arguments.of(InfrastructureProductType.REDIS, InfrastructureResourceType.INSTANCE,
                            "securityState", "maybe"),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                            "version", repeat('v', 513)),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                            "version", "https://catalog.invalid/version"),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                            "version", "user:pass@catalog.invalid"),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                            "version", "token=synthetic"),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                            "displayName", " https://catalog.invalid/version "),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                            "displayName", " user:pass@catalog.invalid "),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                            "displayName", " token=synthetic "),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                            "displayName", " credential=synthetic-readonly-password "),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                            "version", "bad\r\nvalue"),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                            "version", Collections.singletonMap("rawSdkObject", "value")),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                            "version", new Object()),
                    Arguments.of(InfrastructureProductType.REDIS, InfrastructureResourceType.INSTANCE,
                            "capacity", "-1GB"),
                    Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                            "specification", "../../unsafe"));
        }

        private static Stream<Arguments> allRegisteredTuples() {
            return Stream.of(
                    tuple(InfrastructureProductType.MYSQL, InfrastructureResourceType.INSTANCE,
                            attrs("displayName", "mysql-a")),
                    tuple(InfrastructureProductType.MYSQL, InfrastructureResourceType.DATABASE, attrs()),
                    // 元信息增强（用户拍板）：TABLE 目录行携带关系种类/预估行数/引擎/表注释/创建时间。
                    tuple(InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                            attrs("relationKind", "TABLE", "estimatedRows", "128000",
                                    "engine", "InnoDB", "tableComment", "订单主表",
                                    "createdAt", "2026-08-01 10:00:00")),
                    tuple(InfrastructureProductType.POLARDB_MYSQL, InfrastructureResourceType.INSTANCE,
                            attrs("displayName", "polardb-mysql-a")),
                    tuple(InfrastructureProductType.POLARDB_MYSQL, InfrastructureResourceType.DATABASE, attrs()),
                    tuple(InfrastructureProductType.POLARDB_MYSQL, InfrastructureResourceType.TABLE,
                            attrs("relationKind", "VIEW", "tableComment", "视图注释")),
                    tuple(InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.INSTANCE,
                            attrs("displayName", "postgres-a")),
                    tuple(InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.DATABASE, attrs()),
                    tuple(InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.SCHEMA, attrs()),
                    tuple(InfrastructureProductType.POSTGRESQL, InfrastructureResourceType.TABLE,
                            attrs("relationKind", "MATERIALIZED_VIEW", "estimatedRows", "777")),
                    tuple(InfrastructureProductType.POLARDB_POSTGRESQL, InfrastructureResourceType.INSTANCE,
                            attrs("displayName", "polardb-postgres-a")),
                    tuple(InfrastructureProductType.POLARDB_POSTGRESQL, InfrastructureResourceType.DATABASE, attrs()),
                    tuple(InfrastructureProductType.POLARDB_POSTGRESQL, InfrastructureResourceType.SCHEMA, attrs()),
                    tuple(InfrastructureProductType.POLARDB_POSTGRESQL, InfrastructureResourceType.TABLE,
                            attrs("relationKind", "PARTITIONED_TABLE", "estimatedRows", "0")),
                    tuple(InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                            attrs("displayName", "kafka-a", "status", "RUNNING", "version", "3.8.0",
                                    "specification", "standard_2c4g")),
                    tuple(InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC,
                            attrs("partitionCount", "12", "replicaCount", "3")),
                    tuple(InfrastructureProductType.KAFKA, InfrastructureResourceType.CONSUMER_GROUP,
                            attrs("state", "STABLE", "memberCount", "2", "subscriptionCount", "4")),
                    tuple(InfrastructureProductType.ROCKETMQ, InfrastructureResourceType.INSTANCE,
                            attrs("displayName", "rocketmq-a", "status", "RUNNING", "version", "5.2.0",
                                    "specification", "standard_2c4g")),
                    tuple(InfrastructureProductType.ROCKETMQ, InfrastructureResourceType.TOPIC, attrs()),
                    tuple(InfrastructureProductType.ROCKETMQ, InfrastructureResourceType.CONSUMER_GROUP,
                            attrs("state", "ONLINE", "subscriptionCount", "4")),
                    tuple(InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.INSTANCE,
                            attrs("displayName", "es-a", "status", "RUNNING", "version", "8.15.0",
                                    "specification", "standard_2c4g")),
                    tuple(InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.INDEX,
                            attrs("health", "GREEN", "primaryShards", "3", "replicaShards", "1")),
                    tuple(InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.ALIAS,
                            attrs("indexCount", "2")),
                    tuple(InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.DATA_STREAM,
                            attrs("generation", "7", "backingIndexCount", "7")),
                    tuple(InfrastructureProductType.REDIS, InfrastructureResourceType.INSTANCE,
                            attrs("displayName", "redis-a", "version", "7.2", "specification", "standard_2c4g",
                                    "capacity", "16GB", "securityState", "ENABLED")),
                    tuple(InfrastructureProductType.RDS, InfrastructureResourceType.INSTANCE,
                            attrs("displayName", "rds-a", "engine", "MYSQL", "engineVersion", "8.0",
                                    "status", "RUNNING", "instanceClass", "rds.mysql.s2.large")),
                    tuple(InfrastructureProductType.POLARDB, InfrastructureResourceType.INSTANCE,
                            attrs("displayName", "polardb-a", "engine", "MYSQL", "engineVersion", "8.0",
                                    "status", "RUNNING", "dbType", "MYSQL")));
        }

        private static Arguments tuple(
                InfrastructureProductType productType,
                InfrastructureResourceType resourceType,
                Map<String, ?> attributes) {
            return Arguments.of(productType, resourceType, attributes);
        }

        private static Map<String, Object> attrs(String... values) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (int index = 0; index < values.length; index += 2) {
                result.put(values[index], values[index + 1]);
            }
            return result;
        }

        private static String repeat(char value, int length) {
            StringBuilder result = new StringBuilder(length);
            for (int index = 0; index < length; index++) {
                result.append(value);
            }
            return result.toString();
        }
    }


    // ──── InfrastructureCommentTextTest ────

    static class InfrastructureCommentTextTest {

        @Test
        void sanitizeReturnsNullForBlankInput() {
            assertNull(InfrastructureCommentText.sanitize(
                    null, InfrastructureCommentText.MAX_COMMENT_LENGTH));
            assertNull(InfrastructureCommentText.sanitize(
                    "", InfrastructureCommentText.MAX_COMMENT_LENGTH));
            assertNull(InfrastructureCommentText.sanitize(
                    "   ", InfrastructureCommentText.MAX_COMMENT_LENGTH));
        }

        @Test
        void sanitizeStripsIsoControlCharacters() {
            assertEquals("a b c d", InfrastructureCommentText.sanitize(
                    "a\u0000b\tc\nd", InfrastructureCommentText.MAX_COMMENT_LENGTH));
            assertEquals("order table", InfrastructureCommentText.sanitize(
                    "  order \r\n table  ", InfrastructureCommentText.MAX_COMMENT_LENGTH));
        }

        @Test
        void sanitizeRejectsCredentialShapedComment() {
            assertNull(InfrastructureCommentText.sanitize(
                    "password=abc123", InfrastructureCommentText.MAX_COMMENT_LENGTH));
        }

        @Test
        void sanitizeTruncatesBeyondMaxLength() {
            StringBuilder raw = new StringBuilder();
            for (int index = 0; index < 600; index++) {
                raw.append('a');
            }

            String sanitized = InfrastructureCommentText.sanitize(
                    raw.toString(), InfrastructureCommentText.MAX_COMMENT_LENGTH);

            assertEquals(InfrastructureCommentText.MAX_COMMENT_LENGTH, sanitized.length());
        }
    }

}

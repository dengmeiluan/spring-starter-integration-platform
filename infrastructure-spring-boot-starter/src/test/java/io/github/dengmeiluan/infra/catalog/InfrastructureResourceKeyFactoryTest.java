package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.text.Normalizer;
import java.util.Collections;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureResourceKeyFactoryTest {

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

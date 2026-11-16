package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.MilvusCatalogDataPlane;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.catalog.ScannedInfrastructureResource;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InfrastructureMilvusResourceScannerTest {

    @Test
    void nacosDeepScanEnumeratesCollectionsViaReadOnlyRestApi() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        MilvusCatalogDataPlane dataPlane = mock(MilvusCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(milvusConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listCollectionsDetailed(anyString(), anyString(), any(char[].class), anyInt()))
                .thenAnswer(invocation -> java.util.Arrays.asList(
                        row("research_report_0605", "153", "768"),
                        row("announcement", "12", "384")));
        InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureScanBatch deep = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.COLLECTION));

        assertEquals(InfrastructureScanStatus.SUCCESS, deep.getStatus());
        assertEquals(3, deep.getResources().size());
        assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "mse-milvus", null);
        assertResource(deep.getResources().get(1), InfrastructureResourceType.COLLECTION,
                "research_report_0605", null);
        assertResource(deep.getResources().get(2), InfrastructureResourceType.COLLECTION,
                "announcement", null);
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void nacosDeepScanFailsClosedWhenResolverHasNoConnection() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        MilvusCatalogDataPlane dataPlane = mock(MilvusCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(null);
        });
        InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureScanBatch deep = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.COLLECTION));

        assertEquals(InfrastructureScanStatus.PARTIAL, deep.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, deep.getErrorCode());
        assertEquals(1, deep.getResources().size());
    }

    @Test
    void aliyunEmitsInstanceAndFailsCollectionClosedWithoutFabricatedApis() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
        InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy());

        InfrastructureScanBatch deep = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.COLLECTION));

        assertEquals(InfrastructureScanStatus.PARTIAL, deep.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, deep.getErrorCode());
        assertEquals(1, deep.getResources().size());
        assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "milvus-case", null);
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void unsupportedSelfHostedSourceFailsWithoutGatewayCalls() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureSource source = source(InfrastructureProviderType.SELF_HOSTED);
        InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy());

        InfrastructureScanBatch batch = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));

        assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, batch.getErrorCode());
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void policyErrorFailsScanBeforeAnyGatewayCall() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureResourcePolicy policy = policy();
        doThrow(
                new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN))
                .when(policy).requireScheduledScan(any(), anySet());
        InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy);

        InfrastructureScanBatch batch = scanner.scan(
                source(InfrastructureProviderType.NACOS),
                Collections.singleton(InfrastructureResourceType.INSTANCE));

        assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN, batch.getErrorCode());
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void disabledProvidersFailEveryExactVerificationWithoutGatewayCalls() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy());
        for (InfrastructureProviderType provider : Arrays.asList(
                InfrastructureProviderType.SELF_HOSTED)) {
            InfrastructureSource source = source(provider);
            InfrastructureVerificationResult result = scanner.verify(
                    source, target(InfrastructureResourceType.COLLECTION, "research", null),
                    InfrastructureVerifyScope.RESOURCE_ONLY);
            assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, result.getErrorCode());
        }
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void aliyunExactCollectionVerificationFailsClosedWithoutGatewayCalls() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy());
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        InfrastructureVerificationResult result = scanner.verify(
                source, target(InfrastructureResourceType.COLLECTION, "research", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, result.getErrorCode());
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void nacosExactCollectionVerificationQueriesTheDataPlane() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        MilvusCatalogDataPlane dataPlane = mock(MilvusCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(milvusConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listCollections(anyString(), anyString(), any(char[].class), anyInt()))
                .thenReturn(Collections.singletonList("announcement"));
        InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureVerificationResult found = scanner.verify(
                source, target(InfrastructureResourceType.COLLECTION, "announcement", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.FOUND, found.getStatus());

        InfrastructureVerificationResult missing = scanner.verify(
                source, target(InfrastructureResourceType.COLLECTION, "missing", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.NOT_FOUND, missing.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, missing.getErrorCode());
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void invalidSourceAndRequestsFailBeforePolicyOrGateway() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy());
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST, () ->
                scanner.scan(null, Collections.singleton(InfrastructureResourceType.INSTANCE)));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST, () ->
                scanner.scan(source(InfrastructureProviderType.NACOS),
                        Collections.emptySet()));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST, () ->
                scanner.scan(source(InfrastructureProviderType.NACOS),
                        Collections.singleton(InfrastructureResourceType.QUEUE)));
        assertEquals(0, gateway.totalCalls());
    }

    private static InfrastructureMilvusResourceScanner scanner(
            RecordingGateway gateway, InfrastructureResourcePolicy policy) {
        return new InfrastructureMilvusResourceScanner(gateway, policy,
                mock(InfrastructureConnectionResolver.class),
                mock(MilvusCatalogDataPlane.class),
                new InfrastructureModuleProperties());
    }

    private static InfrastructureMilvusResourceScanner scanner(
            RecordingGateway gateway,
            InfrastructureResourcePolicy policy,
            InfrastructureConnectionResolver resolver,
            MilvusCatalogDataPlane dataPlane) {
        return new InfrastructureMilvusResourceScanner(gateway, policy, resolver, dataPlane,
                new InfrastructureModuleProperties());
    }

    private static ResolvedInfrastructureConnection milvusConnection(SourceLocator locator) {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("host", "milvus.example.invalid:19530");
        safe.put("endpointHost", "milvus.example.invalid");
        safe.put("port", "19530");
        safe.put("proxyPort", "19530");
        safe.put("rwUser", "root");
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("rw_passwd", "synthetic-readonly-password");
        return new ResolvedInfrastructureConnection(
                locator, "Milvus test connection", "milvus.example.invalid:19530",
                "root", SecretState.AVAILABLE, "SUCCESS", null,
                safe, secrets, Collections.emptyMap());
    }

    private static InfrastructureResourcePolicy policy() {
        return mock(InfrastructureResourcePolicy.class);
    }

    private static InfrastructureVerificationTarget target(
            InfrastructureResourceType type, String name, String resourceKey) {
        return InfrastructureVerificationTarget.builder()
                .resourceKey(resourceKey)
                .productType(InfrastructureProductType.MILVUS)
                .resourceType(type)
                .resourceName(name)
                .build();
    }

    private static InfrastructureSource source(InfrastructureProviderType provider) {
        Map<String, String> safe = attrs("displayName", "Milvus Cluster",
                "status", "RUNNING", "version", "2.3.0", "specification", "standard");
        InfrastructureSource source;
        if (provider == InfrastructureProviderType.ALIYUN) {
            source = InfrastructureSource.builder()
                    .providerType(provider).environment("uat").regionId("cn-test")
                    .productType(InfrastructureProductType.MILVUS).registrationAlias("milvus-a")
                    .instanceId("milvus-case").instanceName("Milvus Cluster")
                    .safeAttributes(safe).build();
        } else if (provider == InfrastructureProviderType.NACOS) {
            source = InfrastructureSource.builder()
                    .providerType(provider).environment("dev").regionId("cn-test")
                    .productType(InfrastructureProductType.MILVUS).registrationAlias("milvus-nacos")
                    .instanceId("mse-milvus").instanceName("Milvus Cluster")
                    .namespaceId("public").namespaceName("public")
                    .group("DEFAULT_GROUP").dataId("milvus.yml")
                    .connectionLocator(new SourceLocator(
                            "connection-m", "locator-source-m", "cn-test", "mse-milvus",
                            "Milvus Cluster", "public", "public", "DEFAULT_GROUP",
                            "milvus.yml", "properties", "VECTOR_DATABASE", "MILVUS"))
                    .safeAttributes(safe).build();
        } else {
            source = InfrastructureSource.builder()
                    .providerType(provider).environment("uat").regionId("internal")
                    .productType(InfrastructureProductType.MILVUS).registrationAlias("milvus-self")
                    .instanceId("self-milvus").instanceName("Milvus Cluster")
                    .clusterAlias("milvus-self").safeAttributes(safe).build();
        }
        return copy(source, new InfrastructureResourceKeyFactory().sourceKey(source), safe);
    }

    private static InfrastructureSource copy(
            InfrastructureSource source, String sourceKey, Map<String, String> safeAttributes) {
        return InfrastructureSource.builder()
                .sourceKey(sourceKey).providerType(source.getProviderType())
                .environment(source.getEnvironment()).regionId(source.getRegionId())
                .productType(source.getProductType()).registrationAlias(source.getRegistrationAlias())
                .instanceId(source.getInstanceId()).instanceName(source.getInstanceName())
                .clusterAlias(source.getClusterAlias()).namespaceId(source.getNamespaceId())
                .namespaceName(source.getNamespaceName()).group(source.getGroup())
                .dataId(source.getDataId()).connectionLocator(source.getConnectionLocator())
                .safeAttributes(safeAttributes).build();
    }

    private static Map<String, String> attrs(String... values) {
        Map<String, String> result = new LinkedHashMap<>();
        for (int index = 0; index < values.length; index += 2) {
            result.put(values[index], values[index + 1]);
        }
        return result;
    }

    private static void assertResource(ScannedInfrastructureResource resource,
                                       InfrastructureResourceType type,
                                       String name,
                                       String parent) {
        assertNotNull(resource);
        assertEquals(type, resource.getResourceType());
        assertEquals(name, resource.getResourceName());
        assertEquals(parent, resource.getParentPath());
    }

    private static void assertError(
            InfrastructureCatalogErrorCode expected, Runnable operation) {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class, operation::run);
        assertEquals(expected, exception.getErrorCode());
    }

    private static final class RecordingGateway implements AliyunCloudInventoryGateway {
        private int findInstanceCalls;

        @Override
        public List<CloudInfrastructureInstance> listInstances(
                String environment, String regionId, InfrastructureProductType productType) {
            throw new AssertionError("Milvus scanner must not list instances");
        }

        @Override
        public java.util.Optional<CloudInfrastructureInstance> findInstance(
                String environment, String regionId,
                InfrastructureProductType productType, String instanceId) {
            findInstanceCalls++;
            throw new AssertionError("Milvus scanner must not query the cloud gateway");
        }

        @Override
        public List<CloudNamedResource> listKafkaTopics(
                String environment, String regionId, String instanceId) {
            throw new AssertionError("Milvus scanner must not call Kafka APIs");
        }

        @Override
        public List<CloudNamedResource> listKafkaConsumerGroups(
                String environment, String regionId, String instanceId) {
            throw new AssertionError("Milvus scanner must not call Kafka APIs");
        }

        @Override
        public java.util.Optional<CloudNamedResource> findKafkaTopic(
                String environment, String regionId, String instanceId, String topicName) {
            throw new AssertionError("Milvus scanner must not call Kafka APIs");
        }

        @Override
        public java.util.Optional<CloudNamedResource> findKafkaConsumerGroup(
                String environment, String regionId, String instanceId, String groupName) {
            throw new AssertionError("Milvus scanner must not call Kafka APIs");
        }

        @Override
        public List<CloudNamedResource> listRocketMqTopics(
                String environment, String regionId, String instanceId) {
            throw new AssertionError("Milvus scanner must not call RocketMQ APIs");
        }

        @Override
        public List<CloudNamedResource> listRocketMqConsumerGroups(
                String environment, String regionId, String instanceId) {
            throw new AssertionError("Milvus scanner must not call RocketMQ APIs");
        }

        @Override
        public java.util.Optional<CloudNamedResource> findRocketMqTopic(
                String environment, String regionId, String instanceId, String topicName) {
            throw new AssertionError("Milvus scanner must not call RocketMQ APIs");
        }

        @Override
        public java.util.Optional<CloudNamedResource> findRocketMqConsumerGroup(
                String environment, String regionId, String instanceId, String groupName) {
            throw new AssertionError("Milvus scanner must not call RocketMQ APIs");
        }

        private int totalCalls() {
            return findInstanceCalls;
        }
    }

    /** 详列行构造助手（2026-09-02 rowCount/dimension 回填回归锁）。 */
    private static java.util.Map<String, String> row(
            String name, String rowCount, String dimension) {
        java.util.Map<String, String> r = new java.util.LinkedHashMap<>();
        r.put("name", name);
        r.put("rowCount", rowCount);
        r.put("dimension", dimension);
        return r;
    }
}

package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.RabbitMqCatalogDataPlane;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InfrastructureRabbitMqResourceScannerTest {

    @Test
    void nacosDeepScanEnumeratesQueuesViaReadOnlyManagementApi() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        RabbitMqCatalogDataPlane dataPlane = mock(RabbitMqCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(rabbitConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listQueues(anyString(), anyString(), anyString(),
                any(char[].class), anyInt()))
                .thenReturn(Arrays.asList("orders", "payments"));
        InfrastructureRabbitMqResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureScanBatch deep = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.QUEUE));

        assertEquals(InfrastructureScanStatus.SUCCESS, deep.getStatus());
        assertEquals(3, deep.getResources().size());
        assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "mse-rabbit", null);
        assertResource(deep.getResources().get(1), InfrastructureResourceType.QUEUE,
                "orders", null);
        assertResource(deep.getResources().get(2), InfrastructureResourceType.QUEUE,
                "payments", null);
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void nacosDeepScanEnumeratesExchangesViaReadOnlyManagementApi() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        RabbitMqCatalogDataPlane dataPlane = mock(RabbitMqCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(rabbitConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listExchanges(anyString(), anyString(), anyString(),
                any(char[].class), anyInt()))
                .thenReturn(Collections.singletonList("amq.topic"));
        InfrastructureRabbitMqResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureScanBatch deep = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.EXCHANGE));

        assertEquals(InfrastructureScanStatus.SUCCESS, deep.getStatus());
        assertEquals(2, deep.getResources().size());
        assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "mse-rabbit", null);
        assertResource(deep.getResources().get(1), InfrastructureResourceType.EXCHANGE,
                "amq.topic", null);
    }

    @Test
    void nacosDeepScanSkipsTencentTdmqManagementApiAndKeepsInstanceOnly() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        RabbitMqCatalogDataPlane dataPlane = mock(RabbitMqCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            Map<String, String> safe = new LinkedHashMap<>();
            safe.put("host", "amqp-zpqokqwp-sh-j23x50ee-02k7bjq1-d.amqp.tencenttdmq.com");
            safe.put("port", "5672");
            safe.put("ssl", "false");
            safe.put("username", "dm");
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put("password", "synthetic");
            return callback.apply(new ResolvedInfrastructureConnection(
                    source.getConnectionLocator(), "TDMQ", "amqp.tdmq:5672",
                    "dm", SecretState.AVAILABLE, "SUCCESS", null,
                    safe, secrets, Collections.emptyMap()));
        });
        InfrastructureRabbitMqResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureScanBatch deep = scanner.scan(source,
                new LinkedHashSet<>(Arrays.asList(
                        InfrastructureResourceType.QUEUE,
                        InfrastructureResourceType.EXCHANGE)));

        assertEquals(InfrastructureScanStatus.PARTIAL, deep.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, deep.getErrorCode());
        assertEquals(1, deep.getResources().size());
        assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "mse-rabbit", null);
        verify(dataPlane, never()).listQueues(anyString(), anyString(), anyString(),
                any(char[].class), anyInt());
        verify(dataPlane, never()).listExchanges(anyString(), anyString(), anyString(),
                any(char[].class), anyInt());
    }

    @Test
    void nacosDeepScanFailsClosedWhenResolverHasNoConnection() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        RabbitMqCatalogDataPlane dataPlane = mock(RabbitMqCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(null);
        });
        InfrastructureRabbitMqResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureScanBatch deep = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.QUEUE));

        assertEquals(InfrastructureScanStatus.PARTIAL, deep.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, deep.getErrorCode());
        assertEquals(1, deep.getResources().size());
        verifyNoInteractions(dataPlane);
    }

    @Test
    void aliyunEmitsInstanceAndFailsQueueAndExchangeClosedWithoutFabricatedApis() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
        InfrastructureRabbitMqResourceScanner scanner = scanner(gateway, policy());

        InfrastructureScanBatch instance = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(InfrastructureScanStatus.SUCCESS, instance.getStatus());
        assertEquals(1, instance.getResources().size());
        assertResource(instance.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "amqp-case", null);

        for (InfrastructureResourceType type : Arrays.asList(
                InfrastructureResourceType.QUEUE,
                InfrastructureResourceType.EXCHANGE)) {
            InfrastructureScanBatch deep = scanner.scan(source, Collections.singleton(type));
            assertEquals(InfrastructureScanStatus.PARTIAL, deep.getStatus(), type.name());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                    deep.getErrorCode(), type.name());
            assertEquals(1, deep.getResources().size(), type.name());
            assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                    "amqp-case", null);
        }
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void unsupportedSelfHostedSourceFailsWithoutGatewayCalls() {
        RecordingGateway gateway = new RecordingGateway();

        InfrastructureScanBatch batch = scanner(gateway, policy()).scan(
                source(InfrastructureProviderType.SELF_HOSTED),
                Collections.singleton(InfrastructureResourceType.INSTANCE));

        assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, batch.getErrorCode());
        assertTrue(batch.getResources().isEmpty());
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void policyErrorFailsScanBeforeAnyGatewayCall() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureResourcePolicy policy = policy();
        doThrow(
                new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN))
                .when(policy).requireScheduledScan(any(), anySet());

        InfrastructureScanBatch batch = scanner(gateway, policy).scan(
                source(InfrastructureProviderType.ALIYUN),
                Collections.singleton(InfrastructureResourceType.INSTANCE));

        assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN, batch.getErrorCode());
        assertTrue(batch.getResources().isEmpty());
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void disabledProvidersFailEveryExactVerificationWithoutGatewayCalls() {
        for (InfrastructureProviderType provider : Arrays.asList(
                InfrastructureProviderType.SELF_HOSTED)) {
            for (InfrastructureResourceType type : Arrays.asList(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.QUEUE,
                    InfrastructureResourceType.EXCHANGE)) {
                RecordingGateway gateway = new RecordingGateway();
                String name = type == InfrastructureResourceType.INSTANCE
                        ? source(provider).getInstanceId() : "orders";
                InfrastructureVerificationResult result = scanner(gateway, policy()).verify(
                        source(provider), target(type, name, null),
                        InfrastructureVerifyScope.RESOURCE_ONLY);
                String context = provider.name() + '/' + type.name();
                assertEquals(InfrastructureVerificationStatus.FAILED,
                        result.getStatus(), context);
                assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                        result.getErrorCode(), context);
                assertEquals(0, gateway.totalCalls(), context);
            }
        }
    }

    @Test
    void aliyunExactQueueAndExchangeVerificationFailsClosedWithoutGatewayCalls() {
        for (InfrastructureResourceType type : Arrays.asList(
                InfrastructureResourceType.QUEUE,
                InfrastructureResourceType.EXCHANGE)) {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureVerificationResult result = scanner(gateway, policy()).verify(
                    source(InfrastructureProviderType.ALIYUN), target(type, "orders", null),
                    InfrastructureVerifyScope.RESOURCE_ONLY);
            assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus(),
                    type.name());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                    result.getErrorCode(), type.name());
            assertEquals(0, gateway.totalCalls(), type.name());
        }
    }

    @Test
    void aliyunExactInstanceVerificationFailsClosedThroughGenericFindInstance() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        InfrastructureVerificationResult result = scanner(gateway, policy()).verify(
                source, target(InfrastructureResourceType.INSTANCE,
                        source.getInstanceId(), null),
                InfrastructureVerifyScope.RESOURCE_ONLY);

        // The typed gateway has no RabbitMQ instance inventory either: the generic
        // findInstance(...) rejects RABBITMQ with SOURCE_DISABLED and the scanner
        // must surface that code unchanged instead of inventing a FOUND row.
        assertEquals(InfrastructureVerificationStatus.PARTIAL, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, result.getErrorCode());
        assertEquals("cn-test", gateway.lastRegion);
        assertEquals("amqp-case", gateway.lastInstanceId);
        assertEquals(InfrastructureProductType.RABBITMQ, gateway.lastProduct);
        assertEquals(1, gateway.findInstanceCalls);
        assertEquals(1, gateway.totalCalls());
    }

    @Test
    void invalidSourceAndRequestsFailBeforePolicyOrGateway() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureResourcePolicy policy = policy();
        InfrastructureSource valid = source(InfrastructureProviderType.ALIYUN);
        InfrastructureSource unsafe = copy(valid, valid.getSourceKey(),
                Collections.singletonMap("endpoint", "https://private.invalid"));
        InfrastructureSource tamperedSourceKey = copy(
                valid, valid.getSourceKey() + "tampered", valid.getSafeAttributes());

        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, policy).scan(unsafe,
                        Collections.singleton(InfrastructureResourceType.INSTANCE)));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, policy).scan(tamperedSourceKey,
                        Collections.singleton(InfrastructureResourceType.INSTANCE)));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, policy).scan(valid, null));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, policy).scan(valid, Collections.singleton(null)));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, policy).scan(valid, Collections.emptySet()));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, policy).scan(valid,
                        Collections.singleton(InfrastructureResourceType.TABLE)));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, policy).verify(valid,
                        target(InfrastructureResourceType.QUEUE, "orders", null),
                        InfrastructureVerifyScope.ALL_LOCATIONS));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, policy).verify(valid,
                        InfrastructureVerificationTarget.builder()
                                .productType(InfrastructureProductType.KAFKA)
                                .resourceType(InfrastructureResourceType.QUEUE)
                                .resourceName("orders").build(),
                        InfrastructureVerifyScope.RESOURCE_ONLY));
        verifyNoInteractions(policy);
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void nacosVerifyFindsExistingQueueViaReadOnlyManagementApi() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        RabbitMqCatalogDataPlane dataPlane = mock(RabbitMqCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(rabbitConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listQueues(anyString(), anyString(), anyString(),
                any(char[].class), anyInt()))
                .thenReturn(Arrays.asList("orders", "payments"));
        InfrastructureRabbitMqResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureVerificationResult result = scanner.verify(source,
                target(InfrastructureResourceType.QUEUE, "orders", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        assertNotNull(result.getResource());
        assertEquals("orders", result.getResource().getResourceName());
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void nacosVerifyReportsMissingExchangeAsNotFoundWithoutGatewayCalls() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        RabbitMqCatalogDataPlane dataPlane = mock(RabbitMqCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(rabbitConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listExchanges(anyString(), anyString(), anyString(),
                any(char[].class), anyInt()))
                .thenReturn(Collections.singletonList("amq.direct"));
        InfrastructureRabbitMqResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureVerificationResult result = scanner.verify(source,
                target(InfrastructureResourceType.EXCHANGE, "missing-exchange", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.NOT_FOUND, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, result.getErrorCode());
        assertEquals(0, gateway.totalCalls());
    }

    private static InfrastructureRabbitMqResourceScanner scanner(
            RecordingGateway gateway, InfrastructureResourcePolicy policy) {
        return new InfrastructureRabbitMqResourceScanner(gateway, policy,
                mock(InfrastructureConnectionResolver.class),
                mock(RabbitMqCatalogDataPlane.class),
                new InfrastructureModuleProperties());
    }

    private static InfrastructureRabbitMqResourceScanner scanner(
            RecordingGateway gateway,
            InfrastructureResourcePolicy policy,
            InfrastructureConnectionResolver resolver,
            RabbitMqCatalogDataPlane dataPlane) {
        return new InfrastructureRabbitMqResourceScanner(gateway, policy, resolver, dataPlane,
                new InfrastructureModuleProperties());
    }

    private static ResolvedInfrastructureConnection rabbitConnection(SourceLocator locator) {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("host", "rabbit.example.invalid");
        safe.put("port", "5672");
        safe.put("ssl", "false");
        safe.put("username", "admin");
        safe.put("virtualHost", "/");
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("password", "synthetic-readonly-password");
        return new ResolvedInfrastructureConnection(
                locator, "RabbitMQ test connection", "rabbit.example.invalid:5672",
                "admin", SecretState.AVAILABLE, "SUCCESS", null,
                safe, secrets, Collections.emptyMap());
    }

    private static InfrastructureResourcePolicy policy() {
        return mock(InfrastructureResourcePolicy.class);
    }

    private static InfrastructureVerificationTarget target(
            InfrastructureResourceType type, String name, String resourceKey) {
        return InfrastructureVerificationTarget.builder()
                .resourceKey(resourceKey)
                .productType(InfrastructureProductType.RABBITMQ)
                .resourceType(type)
                .resourceName(name)
                .build();
    }

    private static InfrastructureSource source(InfrastructureProviderType provider) {
        Map<String, String> safe = attrs("displayName", "RabbitMQ Cluster",
                "status", "RUNNING", "version", "3.12.0", "specification", "standard");
        InfrastructureSource source;
        if (provider == InfrastructureProviderType.ALIYUN) {
            source = InfrastructureSource.builder()
                    .providerType(provider).environment("uat").regionId("cn-test")
                    .productType(InfrastructureProductType.RABBITMQ).registrationAlias("rabbit-a")
                    .instanceId("amqp-case").instanceName("RabbitMQ Cluster")
                    .safeAttributes(safe).build();
        } else if (provider == InfrastructureProviderType.NACOS) {
            source = InfrastructureSource.builder()
                    .providerType(provider).environment("dev").regionId("cn-test")
                    .productType(InfrastructureProductType.RABBITMQ).registrationAlias("rabbit-nacos")
                    .instanceId("mse-rabbit").instanceName("RabbitMQ Cluster")
                    .namespaceId("public").namespaceName("public")
                    .group("DEFAULT_GROUP").dataId("rabbitmq.yml")
                    .connectionLocator(new SourceLocator(
                            "connection-a", "locator-source-a", "cn-test", "mse-rabbit",
                            "RabbitMQ Cluster", "public", "public", "DEFAULT_GROUP",
                            "rabbitmq.yml", "properties", "MESSAGING", "RABBITMQ"))
                    .safeAttributes(safe).build();
        } else {
            source = InfrastructureSource.builder()
                    .providerType(provider).environment("uat").regionId("internal")
                    .productType(InfrastructureProductType.RABBITMQ).registrationAlias("rabbit-self")
                    .instanceId("self-rabbit").instanceName("RabbitMQ Cluster")
                    .clusterAlias("rabbit-self").safeAttributes(safe).build();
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
        private String lastRegion;
        private String lastInstanceId;
        private InfrastructureProductType lastProduct;
        private RuntimeException findInstanceFailure = new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_DISABLED);

        @Override
        public List<CloudInfrastructureInstance> listInstances(
                String environment, String regionId, InfrastructureProductType productType) {
            throw new AssertionError("RabbitMQ scanner must not list instances");
        }

        @Override
        public Optional<CloudInfrastructureInstance> findInstance(
                String environment, String regionId, InfrastructureProductType productType,
                String instanceId) {
            findInstanceCalls++;
            lastRegion = regionId;
            lastProduct = productType;
            lastInstanceId = instanceId;
            throw findInstanceFailure;
        }

        @Override
        public List<CloudNamedResource> listKafkaTopics(String environment, String regionId,
                                                        String instanceId) {
            throw new AssertionError("RabbitMQ scanner must not call Kafka APIs");
        }

        @Override
        public List<CloudNamedResource> listKafkaConsumerGroups(String environment, String regionId,
                                                                String instanceId) {
            throw new AssertionError("RabbitMQ scanner must not call Kafka APIs");
        }

        @Override
        public Optional<CloudNamedResource> findKafkaTopic(
                String environment, String regionId, String instanceId, String topicName) {
            throw new AssertionError("RabbitMQ scanner must not call Kafka APIs");
        }

        @Override
        public Optional<CloudNamedResource> findKafkaConsumerGroup(
                String environment, String regionId, String instanceId, String groupName) {
            throw new AssertionError("RabbitMQ scanner must not call Kafka APIs");
        }

        @Override
        public List<CloudNamedResource> listRocketMqTopics(String environment, String regionId,
                                                           String instanceId) {
            throw new AssertionError("RabbitMQ scanner must not call RocketMQ APIs");
        }

        @Override
        public List<CloudNamedResource> listRocketMqConsumerGroups(String environment, String regionId,
                                                                   String instanceId) {
            throw new AssertionError("RabbitMQ scanner must not call RocketMQ APIs");
        }

        @Override
        public Optional<CloudNamedResource> findRocketMqTopic(
                String environment, String regionId, String instanceId, String topicName) {
            throw new AssertionError("RabbitMQ scanner must not call RocketMQ APIs");
        }

        @Override
        public Optional<CloudNamedResource> findRocketMqConsumerGroup(
                String environment, String regionId, String instanceId, String groupName) {
            throw new AssertionError("RabbitMQ scanner must not call RocketMQ APIs");
        }

        private int totalCalls() {
            return findInstanceCalls;
        }
    }
}

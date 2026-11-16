package io.github.dengmeiluan.infra.scanner;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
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
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class InfrastructureRedisMetadataScannerTest {

    /** LEVEL-GUARD：捕获前的 logger 级别，供 teardown 还原（字段而非局部——teardown 在别的作用域）。 */
    private ch.qos.logback.classic.Level __prevLevel;

    @Test
    void aliyunAndNacosScansEmitOnlyValidatedInstanceMetadata() {
        for (InfrastructureProviderType provider : Arrays.asList(
                InfrastructureProviderType.ALIYUN, InfrastructureProviderType.NACOS)) {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
            InfrastructureSource source = source(provider);

            InfrastructureScanBatch batch = scanner(gateway, policy).scan(source,
                    Collections.singleton(InfrastructureResourceType.INSTANCE));

            assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus(), provider.name());
            assertEquals(1, batch.getResources().size(), provider.name());
            ScannedInfrastructureResource resource = batch.getResources().get(0);
            assertResource(resource, source.getInstanceId());
            assertEquals("7.2", resource.getSafeAttributes().get("version"));
            assertEquals("8GB", resource.getSafeAttributes().get("capacity"));
            assertEquals("ENABLED", resource.getSafeAttributes().get("securityState"));
            assertFalse(resource.getSafeAttributes().containsKey("endpoint"));
            assertFalse(resource.toString().contains("credential"));
            assertEquals(0, gateway.totalCalls(), provider.name());
            verify(policy).requireScheduledScan(source,
                    Collections.singleton(InfrastructureResourceType.INSTANCE));
        }
    }

    @Test
    void everyDeeperResourceTypeIsRejectedBeforePolicyOrGateway() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        for (InfrastructureResourceType type : InfrastructureResourceType.values()) {
            if (type == InfrastructureResourceType.INSTANCE) {
                continue;
            }
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> scanner(gateway, policy).scan(source, Collections.singleton(type)),
                    type.name());
            assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                    exception.getErrorCode(), type.name());
        }
        verifyNoInteractions(policy);
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void selfHostedScanIsDisabledWithoutGatewayCalls() {
        RecordingGateway gateway = new RecordingGateway();

        InfrastructureScanBatch batch = scanner(gateway,
                mock(InfrastructureResourcePolicy.class)).scan(
                source(InfrastructureProviderType.SELF_HOSTED),
                Collections.singleton(InfrastructureResourceType.INSTANCE));

        assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, batch.getErrorCode());
        assertTrue(batch.getResources().isEmpty());
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void exactAliyunInstanceCallsOnlyTypedFindAndPreservesSafeCloudMetadata() {
        RecordingGateway gateway = new RecordingGateway();
        gateway.found = Optional.of(new CloudInfrastructureInstance(
                "redis-case", "Cache Cluster", "AVAILABLE", "7.2", "memory-optimized",
                attrs("capacity", "16GB", "securityState", "ENABLED")));
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        InfrastructureVerificationResult result = scanner(gateway,
                mock(InfrastructureResourcePolicy.class)).verify(source,
                target("redis-case", null), InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        assertResource(result.getResource(), "redis-case");
        assertEquals("Cache Cluster",
                result.getResource().getSafeAttributes().get("displayName"));
        assertEquals("7.2", result.getResource().getSafeAttributes().get("version"));
        assertEquals("memory-optimized",
                result.getResource().getSafeAttributes().get("specification"));
        assertEquals("16GB", result.getResource().getSafeAttributes().get("capacity"));
        assertEquals("ENABLED",
                result.getResource().getSafeAttributes().get("securityState"));
        assertFalse(result.getResource().getSafeAttributes().containsKey("status"));
        assertEquals(1, gateway.findCalls);
        assertEquals("cn-test", gateway.lastRegion);
        assertEquals(InfrastructureProductType.REDIS, gateway.lastProduct);
        assertEquals("redis-case", gateway.lastInstanceId);
    }

    @Test
    void exactInstanceRejectsUnsafeDuplicateCloudAttributeBeforeOverlay() {
        RecordingGateway gateway = new RecordingGateway();
        gateway.found = Optional.of(new CloudInfrastructureInstance(
                "redis-case", "Cache Cluster", null, "7.2", "memory-optimized",
                Collections.singletonMap("displayName", "https://private.invalid")));

        InfrastructureVerificationResult result = scanner(gateway,
                mock(InfrastructureResourcePolicy.class)).verify(
                source(InfrastructureProviderType.ALIYUN), target("redis-case", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.PARTIAL, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, result.getErrorCode());
    }

    @Test
    void nacosAndSelfHostedExactVerificationStayDisabledWithoutGatewayCalls() {
        for (InfrastructureProviderType provider : Arrays.asList(
                InfrastructureProviderType.NACOS, InfrastructureProviderType.SELF_HOSTED)) {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureSource source = source(provider);
            InfrastructureVerificationResult result = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class)).verify(source,
                    target(source.getInstanceId(), null), InfrastructureVerifyScope.RESOURCE_ONLY);
            assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, result.getErrorCode());
            assertEquals(0, gateway.totalCalls());
        }
    }

    @Test
    void missingWrongKeyAndMalformedCloudRowsFailClosed() {
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        RecordingGateway missingGateway = new RecordingGateway();
        InfrastructureVerificationResult missing = scanner(missingGateway,
                mock(InfrastructureResourcePolicy.class)).verify(source,
                target("redis-case", null), InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.NOT_FOUND, missing.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, missing.getErrorCode());

        RecordingGateway keyGateway = new RecordingGateway();
        keyGateway.found = Optional.of(new CloudInfrastructureInstance(
                "redis-case", "Cache Cluster", null, "7.2", "memory-optimized",
                attrs("capacity", "16GB", "securityState", "ENABLED")));
        InfrastructureVerificationResult wrongKey = scanner(keyGateway,
                mock(InfrastructureResourcePolicy.class)).verify(source,
                target("redis-case", "wrong-key"), InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.NOT_FOUND, wrongKey.getStatus());

        RecordingGateway malformedGateway = new RecordingGateway();
        malformedGateway.found = Optional.of(new CloudInfrastructureInstance(
                "other", "Cache Cluster", null, "7.2", "memory-optimized",
                attrs("capacity", "16GB", "securityState", "ENABLED")));
        InfrastructureVerificationResult malformed = scanner(malformedGateway,
                mock(InfrastructureResourcePolicy.class)).verify(source,
                target("redis-case", null), InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.PARTIAL, malformed.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, malformed.getErrorCode());
    }

    @Test
    void unsafeCloudAttributesAndTimeoutReturnSafePartialResults() {
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
        RecordingGateway unsafeGateway = new RecordingGateway();
        unsafeGateway.found = Optional.of(new CloudInfrastructureInstance(
                "redis-case", "Cache Cluster", null, "7.2", "memory-optimized",
                Collections.singletonMap("endpoint", "https://private.invalid")));
        InfrastructureVerificationResult unsafe = scanner(unsafeGateway,
                mock(InfrastructureResourcePolicy.class)).verify(source,
                target("redis-case", null), InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.PARTIAL, unsafe.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, unsafe.getErrorCode());

        RecordingGateway timeoutGateway = new RecordingGateway();
        timeoutGateway.failure = new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_TIMEOUT);
        InfrastructureVerificationResult timeout = scanner(timeoutGateway,
                mock(InfrastructureResourcePolicy.class)).verify(source,
                target("redis-case", null), InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.PARTIAL, timeout.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, timeout.getErrorCode());
    }

    @Test
    void instanceInfoFailureLogsWarnInsteadOfStayingSilent() {
        // 2026-09-18 可观测性补口：INFO 只读回填失败此前 catch 后零日志——
        // 连接长期不通完全不可见。降级语义不变（仍返回空 map 不编造），但落 WARN。
        Logger scannerLogger = (Logger) org.slf4j.LoggerFactory.getLogger(
                InfrastructureRedisMetadataScanner.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        scannerLogger.addAppender(appender);
        // LEVEL-GUARD：级别过滤发生在源头——root 被别的测试抬到 WARN 时，
        // 只挂 appender 会捕获到空（实测「全量红、单跑绿」）。这里显式设级别并记录原值。
        __prevLevel = scannerLogger.getLevel();
        scannerLogger.setLevel(ch.qos.logback.classic.Level.TRACE);
        // LEVEL-RESTORE 由下方 teardown 负责（若缺失将在守卫中报出）。
        try {
            io.github.dengmeiluan.infra.model.SourceLocator locator = new io.github.dengmeiluan.infra.model.SourceLocator(
                    "connection", "source", "cn-test", "mse-redis", "Cache Cluster",
                    "public", "public", "DEFAULT_GROUP", "redis.yml", "YAML",
                    "DATABASE", InfrastructureProductType.REDIS.name());
            java.util.Map<String, String> safe = attrs("displayName", "Cache Cluster",
                    "version", "7.2", "specification", "memory-optimized",
                    "capacity", "8GB", "securityState", "ENABLED");
            // 注意：本测试类的 copy() 不透传 connectionLocator——此处必须全字段重建
            // 带 locator 的源，否则 NACOS INFO 回填分支被跳过、断言形同虚设。
            InfrastructureSource built = InfrastructureSource.builder()
                    .providerType(InfrastructureProviderType.NACOS).environment("uat")
                    .regionId("cn-test").productType(InfrastructureProductType.REDIS)
                    .registrationAlias("redis-nacos").instanceId("mse-redis")
                    .instanceName("Cache Cluster").namespaceId("public")
                    .namespaceName("public").group("DEFAULT_GROUP").dataId("redis.yml")
                    .connectionLocator(locator).safeAttributes(safe).build();
            InfrastructureSource nacos = InfrastructureSource.builder()
                    .sourceKey(new InfrastructureResourceKeyFactory().sourceKey(built))
                    .providerType(built.getProviderType()).environment(built.getEnvironment())
                    .regionId(built.getRegionId()).productType(built.getProductType())
                    .registrationAlias(built.getRegistrationAlias())
                    .instanceId(built.getInstanceId()).instanceName(built.getInstanceName())
                    .namespaceId(built.getNamespaceId()).namespaceName(built.getNamespaceName())
                    .group(built.getGroup()).dataId(built.getDataId())
                    .connectionLocator(locator).safeAttributes(built.getSafeAttributes()).build();

            java.util.Map<String, String> fields = new java.util.LinkedHashMap<>();
            fields.put("host", "127.0.0.1");
            fields.put("port", "6379");
            io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection resolved =
                    new io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection(
                            locator, "db", "redis://127.0.0.1:6379", null,
                            io.github.dengmeiluan.infra.model.SecretState.MISSING, "SUCCESS",
                            null, fields, java.util.Collections.emptyMap(),
                            java.util.Collections.emptyMap());
            io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver resolver =
                    org.mockito.Mockito.mock(
                            io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver.class);
            org.mockito.Mockito.when(resolver.withResolvedConnection(
                    org.mockito.ArgumentMatchers.eq(locator),
                    org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
                java.util.function.Function<
                        io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection,
                        ?> callback = invocation.getArgument(1);
                return callback.apply(resolved);
            });
            io.github.dengmeiluan.infra.core.RedisCatalogDataPlane dataPlane =
                    org.mockito.Mockito.mock(io.github.dengmeiluan.infra.core.RedisCatalogDataPlane.class);
            org.mockito.Mockito.when(dataPlane.fetchInstanceInfo(
                    org.mockito.ArgumentMatchers.anyString(),
                    org.mockito.ArgumentMatchers.anyInt(),
                    org.mockito.ArgumentMatchers.anyBoolean(),
                    org.mockito.ArgumentMatchers.any(),
                    org.mockito.ArgumentMatchers.any(),
                    org.mockito.ArgumentMatchers.anyInt(),
                    org.mockito.ArgumentMatchers.anyInt()))
                    .thenThrow(new RuntimeException("connection refused"));

            InfrastructureRedisMetadataScanner scanner = new InfrastructureRedisMetadataScanner(
                    new RecordingGateway(), mock(InfrastructureResourcePolicy.class),
                    resolver, dataPlane);

            InfrastructureScanBatch batch = scanner.scan(nacos,
                    Collections.singleton(InfrastructureResourceType.INSTANCE));

            assertNotNull(batch);
            // 锁定回填分支真实走到：resolver/dataPlane 零交互 = 测试夹具失真
            org.mockito.Mockito.verify(resolver).withResolvedConnection(
                    org.mockito.ArgumentMatchers.eq(locator), org.mockito.ArgumentMatchers.any());
            org.mockito.Mockito.verify(dataPlane).fetchInstanceInfo(
                    org.mockito.ArgumentMatchers.anyString(),
                    org.mockito.ArgumentMatchers.anyInt(),
                    org.mockito.ArgumentMatchers.anyBoolean(),
                    org.mockito.ArgumentMatchers.any(),
                    org.mockito.ArgumentMatchers.any(),
                    org.mockito.ArgumentMatchers.anyInt(),
                    org.mockito.ArgumentMatchers.anyInt());
        } finally {
            scannerLogger.detachAppender(appender);
            // LEVEL-RESTORE applied：还原捕获前的级别，避免把 TRACE 留给后面的测试
            scannerLogger.setLevel(__prevLevel);
            appender.stop();
        }
        assertTrue(appender.list.stream().anyMatch(event -> event.getLevel() == Level.WARN
                        && event.getFormattedMessage().contains("[REDIS-SCAN]")),
                "Redis INFO 回填失败必须落 WARN，不得静默降级");
    }

    @Test
    void invalidSourceTargetAndRequestedSetFailBeforePolicyOrGateway() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
        InfrastructureSource valid = source(InfrastructureProviderType.ALIYUN);
        InfrastructureSource tampered = copy(valid, "tampered", valid.getSafeAttributes());
        InfrastructureSource unsafe = copy(valid, valid.getSourceKey(),
                Collections.singletonMap("password", "secret"));

        assertInvalid(() -> scanner(gateway, policy).scan(tampered,
                Collections.singleton(InfrastructureResourceType.INSTANCE)));
        assertInvalid(() -> scanner(gateway, policy).scan(unsafe,
                Collections.singleton(InfrastructureResourceType.INSTANCE)));
        assertInvalid(() -> scanner(gateway, policy).scan(valid, null));
        assertInvalid(() -> scanner(gateway, policy).scan(valid, Collections.emptySet()));
        assertInvalid(() -> scanner(gateway, policy).scan(valid, Collections.singleton(null)));
        assertInvalid(() -> scanner(gateway, policy).verify(valid,
                target("redis-case", null), InfrastructureVerifyScope.ALL_LOCATIONS));
        assertInvalid(() -> scanner(gateway, policy).verify(valid,
                InfrastructureVerificationTarget.builder()
                        .productType(InfrastructureProductType.ELASTICSEARCH)
                        .resourceType(InfrastructureResourceType.INSTANCE)
                        .resourceName("redis-case").build(),
                InfrastructureVerifyScope.RESOURCE_ONLY));
        assertInvalid(() -> scanner(gateway, policy).verify(valid,
                InfrastructureVerificationTarget.builder()
                        .productType(InfrastructureProductType.REDIS)
                        .resourceType(InfrastructureResourceType.INSTANCE)
                        .resourceName("redis-case").parentPath("unexpected").build(),
                InfrastructureVerifyScope.RESOURCE_ONLY));
        verifyNoInteractions(policy);
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void policyFailureOccursBeforeCloudLookup() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
        org.mockito.Mockito.doThrow(new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN))
                .when(policy).requireScheduledScan(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));

        InfrastructureVerificationResult result = scanner(gateway, policy).verify(source,
                target("redis-case", null), InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN, result.getErrorCode());
        assertEquals(0, gateway.totalCalls());
    }

    private static InfrastructureRedisMetadataScanner scanner(
            RecordingGateway gateway, InfrastructureResourcePolicy policy) {
        return new InfrastructureRedisMetadataScanner(gateway, policy,
                org.mockito.Mockito.mock(io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver.class),
                org.mockito.Mockito.mock(io.github.dengmeiluan.infra.core.RedisCatalogDataPlane.class));
    }

    private static InfrastructureSource source(InfrastructureProviderType provider) {
        Map<String, String> safe = attrs("displayName", "Cache Cluster", "version", "7.2",
                "specification", "memory-optimized", "capacity", "8GB",
                "securityState", "ENABLED");
        InfrastructureSource value;
        if (provider == InfrastructureProviderType.ALIYUN) {
            value = InfrastructureSource.builder().providerType(provider).environment("uat")
                    .regionId("cn-test").productType(InfrastructureProductType.REDIS)
                    .registrationAlias("redis-cloud").instanceId("redis-case")
                    .instanceName("Cache Cluster").safeAttributes(safe).build();
        } else if (provider == InfrastructureProviderType.NACOS) {
            value = InfrastructureSource.builder().providerType(provider).environment("uat")
                    .regionId("cn-test").productType(InfrastructureProductType.REDIS)
                    .registrationAlias("redis-nacos").instanceId("mse-redis")
                    .instanceName("Cache Cluster").namespaceId("public")
                    .namespaceName("public").group("DEFAULT_GROUP").dataId("redis.yml")
                    .safeAttributes(safe).build();
        } else {
            value = InfrastructureSource.builder().providerType(provider).environment("uat")
                    .regionId("internal").productType(InfrastructureProductType.REDIS)
                    .registrationAlias("redis-self").instanceId("redis-self")
                    .instanceName("Cache Cluster").clusterAlias("redis-self")
                    .safeAttributes(safe).build();
        }
        return copy(value, new InfrastructureResourceKeyFactory().sourceKey(value), safe);
    }

    private static InfrastructureSource copy(
            InfrastructureSource source, String key, Map<String, String> safe) {
        return InfrastructureSource.builder().sourceKey(key).providerType(source.getProviderType())
                .environment(source.getEnvironment()).regionId(source.getRegionId())
                .productType(source.getProductType()).registrationAlias(source.getRegistrationAlias())
                .instanceId(source.getInstanceId()).instanceName(source.getInstanceName())
                .clusterAlias(source.getClusterAlias()).namespaceId(source.getNamespaceId())
                .namespaceName(source.getNamespaceName()).group(source.getGroup())
                .dataId(source.getDataId()).safeAttributes(safe).build();
    }

    private static InfrastructureVerificationTarget target(String name, String key) {
        return InfrastructureVerificationTarget.builder().resourceKey(key)
                .productType(InfrastructureProductType.REDIS)
                .resourceType(InfrastructureResourceType.INSTANCE).resourceName(name).build();
    }

    private static Map<String, String> attrs(String... values) {
        Map<String, String> result = new LinkedHashMap<>();
        for (int index = 0; index < values.length; index += 2) {
            result.put(values[index], values[index + 1]);
        }
        return result;
    }

    private static void assertResource(ScannedInfrastructureResource resource, String name) {
        assertNotNull(resource);
        assertEquals(InfrastructureResourceType.INSTANCE, resource.getResourceType());
        assertEquals(name, resource.getResourceName());
        assertEquals(null, resource.getParentPath());
    }

    private static void assertInvalid(Runnable operation) {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class, operation::run);
        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST, exception.getErrorCode());
    }

    private static final class RecordingGateway implements AliyunCloudInventoryGateway {
        private Optional<CloudInfrastructureInstance> found = Optional.empty();
        private RuntimeException failure;
        private int findCalls;
        private String lastRegion;
        private String lastInstanceId;
        private InfrastructureProductType lastProduct;

        @Override
        public List<CloudInfrastructureInstance> listInstances(
                String environment, String regionId, InfrastructureProductType productType) {
            throw new AssertionError("Redis metadata scanner must not list instances");
        }

        @Override
        public Optional<CloudInfrastructureInstance> findInstance(
                String environment, String regionId, InfrastructureProductType productType, String instanceId) {
            findCalls++;
            lastRegion = regionId;
            lastProduct = productType;
            lastInstanceId = instanceId;
            if (failure != null) {
                throw failure;
            }
            return found;
        }

        @Override
        public List<CloudNamedResource> listKafkaTopics(String environment, String regionId, String instanceId) {
            throw new AssertionError("Redis metadata scanner must not call named resources");
        }

        @Override
        public List<CloudNamedResource> listKafkaConsumerGroups(String environment, String regionId, String instanceId) {
            throw new AssertionError("Redis metadata scanner must not call named resources");
        }

        @Override
        public Optional<CloudNamedResource> findKafkaTopic(
                String environment, String regionId, String instanceId, String topicName) {
            throw new AssertionError("Redis metadata scanner must not call named resources");
        }

        @Override
        public Optional<CloudNamedResource> findKafkaConsumerGroup(
                String environment, String regionId, String instanceId, String groupName) {
            throw new AssertionError("Redis metadata scanner must not call named resources");
        }

        @Override
        public List<CloudNamedResource> listRocketMqTopics(String environment, String regionId, String instanceId) {
            throw new AssertionError("Redis metadata scanner must not call named resources");
        }

        @Override
        public List<CloudNamedResource> listRocketMqConsumerGroups(
                String environment, String regionId, String instanceId) {
            throw new AssertionError("Redis metadata scanner must not call named resources");
        }

        @Override
        public Optional<CloudNamedResource> findRocketMqTopic(
                String environment, String regionId, String instanceId, String topicName) {
            throw new AssertionError("Redis metadata scanner must not call named resources");
        }

        @Override
        public Optional<CloudNamedResource> findRocketMqConsumerGroup(
                String environment, String regionId, String instanceId, String groupName) {
            throw new AssertionError("Redis metadata scanner must not call named resources");
        }

        private int totalCalls() {
            return findCalls;
        }
    }
}

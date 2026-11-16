package io.github.dengmeiluan.infra.scanner;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.config.SelfHostedRocketMqClusterRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.RocketMqCatalogDataPlane;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceIdentityValidator;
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
import io.github.dengmeiluan.infra.provider.InfrastructureSelfHostedRocketMqCredentialGuard;
import io.github.dengmeiluan.infra.provider.SelfHostedRocketMqGateway;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InfrastructureRocketMqResourceScannerTest {

    /** LEVEL-GUARD：捕获前的 logger 级别，供 teardown 还原（字段而非局部——teardown 在别的作用域）。 */
    private ch.qos.logback.classic.Level __prevLevel;

    @Test
    void topicRoleIsDerivedFromRetryAndDlqNamingConventionWithoutExtraCalls() {
        RecordingCloudGateway gateway = new RecordingCloudGateway();
        gateway.topics = Arrays.asList(
                named("Order.Events", Collections.emptyMap()),
                named("%RETRY%GID_order", Collections.emptyMap()),
                named("%DLQ%GID_order", Collections.emptyMap()));
        gateway.groups = Collections.emptyList();
        InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        InfrastructureScanBatch batch = scanner(gateway, new RecordingSelfHostedGateway(), policy)
                .scan(source, set(InfrastructureResourceType.TOPIC));

        Map<String, Map<String, String>> byName = new LinkedHashMap<>();
        for (ScannedInfrastructureResource each : batch.getResources()) {
            if (each.getResourceType() == InfrastructureResourceType.TOPIC) {
                byName.put(each.getResourceName(), each.getSafeAttributes());
            }
        }
        assertEquals("NORMAL", byName.get("Order.Events").get("topicRole"));
        assertNull(byName.get("Order.Events").get("linkedGroup"));
        assertEquals("RETRY", byName.get("%RETRY%GID_order").get("topicRole"));
        assertEquals("GID_order", byName.get("%RETRY%GID_order").get("linkedGroup"));
        assertEquals("DLQ", byName.get("%DLQ%GID_order").get("topicRole"));
        assertEquals("GID_order", byName.get("%DLQ%GID_order").get("linkedGroup"));
        assertEquals(0, gateway.findCalls());
    }

    @Test
    void aliyunScanCallsOnlyRequestedTypedListsAndPreservesValidatedRows() {
        RecordingCloudGateway gateway = new RecordingCloudGateway();
        gateway.topics = Arrays.asList(
                named("Order.Events", Collections.emptyMap()),
                named("Order.Events", attrs("unexpected", "value")));
        gateway.groups = Collections.singletonList(named("Order.Group",
                attrs("state", "OFFLINE", "subscriptionCount", "0")));
        InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        InfrastructureScanBatch batch = scanner(gateway, new RecordingSelfHostedGateway(), policy)
                .scan(source, set(InfrastructureResourceType.TOPIC,
                        InfrastructureResourceType.CONSUMER_GROUP));

        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, batch.getErrorCode());
        assertEquals(3, batch.getResources().size());
        assertResource(batch.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "rocket-case", null);
        assertResource(batch.getResources().get(1), InfrastructureResourceType.TOPIC,
                "Order.Events", null);
        assertEquals("NORMAL",
                batch.getResources().get(1).getSafeAttributes().get("topicRole"));
        assertNull(batch.getResources().get(1).getSafeAttributes().get("linkedGroup"));
        assertResource(batch.getResources().get(2), InfrastructureResourceType.CONSUMER_GROUP,
                "Order.Group", null);
        assertEquals("OFFLINE", batch.getResources().get(2).getSafeAttributes().get("state"));
        assertEquals("0", batch.getResources().get(2).getSafeAttributes().get("subscriptionCount"));
        assertEquals(1, gateway.listTopicCalls);
        assertEquals(1, gateway.listGroupCalls);
        assertEquals(0, gateway.findCalls());
        verify(policy).requireScheduledScan(source,
                set(InfrastructureResourceType.INSTANCE, InfrastructureResourceType.TOPIC,
                        InfrastructureResourceType.CONSUMER_GROUP));
    }

    @Test
    void aliyunInstanceOnlyScanDoesNotCallAList() {
        RecordingCloudGateway gateway = new RecordingCloudGateway();
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        InfrastructureScanBatch batch = scanner(gateway, new RecordingSelfHostedGateway(),
                mock(InfrastructureResourcePolicy.class)).scan(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(1, batch.getResources().size());
        assertEquals(0, gateway.listTopicCalls + gateway.listGroupCalls);
    }

    @Test
    void selfHostedDeepScanUsesOnlyRequestedListOperations() {
        RecordingSelfHostedGateway gateway = new RecordingSelfHostedGateway();
        gateway.topics = Arrays.asList("orders", "orders", "payments");
        gateway.groups = Collections.singletonList("consumers");
        InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
        InfrastructureSource source = source(InfrastructureProviderType.SELF_HOSTED);

        InfrastructureScanBatch batch = scanner(new RecordingCloudGateway(), gateway, policy).scan(
                source, set(InfrastructureResourceType.TOPIC, InfrastructureResourceType.CONSUMER_GROUP));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(4, batch.getResources().size());
        assertResource(batch.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "rocket-a", null);
        assertResource(batch.getResources().get(1), InfrastructureResourceType.TOPIC,
                "orders", null);
        assertResource(batch.getResources().get(2), InfrastructureResourceType.TOPIC,
                "payments", null);
        assertResource(batch.getResources().get(3), InfrastructureResourceType.CONSUMER_GROUP,
                "consumers", null);
        assertEquals(1, gateway.listTopicCalls);
        assertEquals(1, gateway.listGroupCalls);
        assertEquals(0, gateway.totalCalls() - gateway.listTopicCalls - gateway.listGroupCalls);
        verify(policy).requireScheduledScan(source,
                set(InfrastructureResourceType.INSTANCE, InfrastructureResourceType.TOPIC,
                        InfrastructureResourceType.CONSUMER_GROUP));
    }

    @Test
    void selfHostedInstanceOnlyAndSingleTypeScansAvoidUnrequestedCalls() {
        InfrastructureSource source = source(InfrastructureProviderType.SELF_HOSTED);

        RecordingSelfHostedGateway instanceGateway = new RecordingSelfHostedGateway();
        InfrastructureScanBatch instance = scanner(new RecordingCloudGateway(), instanceGateway,
                mock(InfrastructureResourcePolicy.class)).scan(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(InfrastructureScanStatus.SUCCESS, instance.getStatus());
        assertEquals(0, instanceGateway.totalCalls());

        RecordingSelfHostedGateway topicGateway = new RecordingSelfHostedGateway();
        InfrastructureScanBatch topic = scanner(new RecordingCloudGateway(), topicGateway,
                mock(InfrastructureResourcePolicy.class)).scan(source,
                Collections.singleton(InfrastructureResourceType.TOPIC));
        assertEquals(InfrastructureScanStatus.SUCCESS, topic.getStatus());
        assertEquals(1, topicGateway.listTopicCalls);
        assertEquals(0, topicGateway.listGroupCalls);

        RecordingSelfHostedGateway groupGateway = new RecordingSelfHostedGateway();
        InfrastructureScanBatch group = scanner(new RecordingCloudGateway(), groupGateway,
                mock(InfrastructureResourcePolicy.class)).scan(source,
                Collections.singleton(InfrastructureResourceType.CONSUMER_GROUP));
        assertEquals(InfrastructureScanStatus.SUCCESS, group.getStatus());
        assertEquals(0, groupGateway.listTopicCalls);
        assertEquals(1, groupGateway.listGroupCalls);
    }

    @Test
    void nacosDeepScanEnumeratesTopicsViaReadOnlyNameServer() {
        RecordingCloudGateway cloud = new RecordingCloudGateway();
        RecordingSelfHostedGateway selfHosted = new RecordingSelfHostedGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        RocketMqCatalogDataPlane dataPlane = mock(RocketMqCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(rocketConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listTopicsDetailed(anyString(), anyInt()))
                .thenAnswer(invocation -> {
                    java.util.Map<String, String> orders = new java.util.LinkedHashMap<>();
                    orders.put("topic", "orders");
                    orders.put("queueNum", "8");
                    java.util.Map<String, String> payments = new java.util.LinkedHashMap<>();
                    payments.put("topic", "payments");
                    payments.put("queueNum", "4");
                    return java.util.Arrays.asList(orders, payments);
                });
        InfrastructureRocketMqResourceScanner scanner = scanner(cloud, selfHosted,
                mock(InfrastructureResourcePolicy.class), resolver, dataPlane);

        InfrastructureScanBatch instance = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(InfrastructureScanStatus.SUCCESS, instance.getStatus());
        assertEquals(1, instance.getResources().size());

        InfrastructureScanBatch deep = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.TOPIC));
        assertEquals(InfrastructureScanStatus.SUCCESS, deep.getStatus());
        assertEquals(3, deep.getResources().size());
        assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "mse-rocket", null);
        assertResource(deep.getResources().get(1), InfrastructureResourceType.TOPIC,
                "orders", null);
        assertResource(deep.getResources().get(2), InfrastructureResourceType.TOPIC,
                "payments", null);
        // 2026-09-02 queueNum 回填回归锁：路由合计写进 safe_attributes
        assertEquals("8", deep.getResources().get(1).getSafeAttributes().get("queueNum"));
        assertEquals("4", deep.getResources().get(2).getSafeAttributes().get("queueNum"));
        assertEquals(0, cloud.totalCalls() + selfHosted.totalCalls());
    }

    @Test
    void nacosDeepScanCollectsConsumerGroupsWithOnlineState() {
        // 2026-09-02 消费者元信息回填回归锁：topic→消费组聚合 + 在线状态/订阅数
        RecordingCloudGateway cloud = new RecordingCloudGateway();
        RecordingSelfHostedGateway selfHosted = new RecordingSelfHostedGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        RocketMqCatalogDataPlane dataPlane = mock(RocketMqCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(rocketConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listConsumerGroupsDetailed(anyString(), anyInt()))
                .thenAnswer(invocation -> java.util.Arrays.asList(
                        consumerGroup("orders_consumer", "ONLINE", 3),
                        consumerGroup("idle_consumer", "OFFLINE", 1)));
        InfrastructureRocketMqResourceScanner scanner = scanner(cloud, selfHosted,
                mock(InfrastructureResourcePolicy.class), resolver, dataPlane);

        InfrastructureScanBatch deep = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.CONSUMER_GROUP));

        assertEquals(InfrastructureScanStatus.SUCCESS, deep.getStatus());
        assertEquals(3, deep.getResources().size());
        assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "mse-rocket", null);
        assertEquals("ONLINE", deep.getResources().get(1)
                .getSafeAttributes().get("state"));
        assertEquals("3", deep.getResources().get(1)
                .getSafeAttributes().get("subscriptionCount"));
        assertEquals("OFFLINE", deep.getResources().get(2)
                .getSafeAttributes().get("state"));
        assertEquals(0, cloud.totalCalls() + selfHosted.totalCalls());
    }

    private static java.util.Map<String, String> consumerGroup(
            String name, String state, int subscriptions) {
        java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
        row.put("group", name);
        row.put("state", state);
        row.put("subscriptionCount", String.valueOf(subscriptions));
        return row;
    }

    @Test
    void nacosDeepScanFailsClosedWhenResolverHasNoConnection() {
        RecordingCloudGateway cloud = new RecordingCloudGateway();
        RecordingSelfHostedGateway selfHosted = new RecordingSelfHostedGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        RocketMqCatalogDataPlane dataPlane = mock(RocketMqCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(null);
        });
        InfrastructureRocketMqResourceScanner scanner = scanner(cloud, selfHosted,
                mock(InfrastructureResourcePolicy.class), resolver, dataPlane);

        InfrastructureScanBatch deep = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.TOPIC));
        assertEquals(InfrastructureScanStatus.PARTIAL, deep.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, deep.getErrorCode());
        assertEquals(1, deep.getResources().size());
        assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "mse-rocket", null);
        verifyNoInteractions(dataPlane);
    }

    @Test
    void exactAliyunNamedVerificationUsesCasePreservedTypedFindOnly() {
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
        RecordingCloudGateway topicGateway = new RecordingCloudGateway();
        topicGateway.foundTopic = Optional.of(named("Order.Events", Collections.emptyMap()));
        InfrastructureVerificationResult topic = scanner(topicGateway,
                new RecordingSelfHostedGateway(), mock(InfrastructureResourcePolicy.class)).verify(
                source, target(InfrastructureResourceType.TOPIC, "Order.Events", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.FOUND, topic.getStatus());
        assertEquals("Order.Events", topicGateway.lastTopicName);
        assertEquals(1, topicGateway.findTopicCalls);
        assertEquals(0, topicGateway.listTopicCalls + topicGateway.listGroupCalls
                + topicGateway.findGroupCalls + topicGateway.findInstanceCalls);

        RecordingCloudGateway groupGateway = new RecordingCloudGateway();
        groupGateway.foundGroup = Optional.of(named("Order.Group",
                attrs("state", "ONLINE", "subscriptionCount", "0")));
        InfrastructureVerificationResult group = scanner(groupGateway,
                new RecordingSelfHostedGateway(), mock(InfrastructureResourcePolicy.class)).verify(
                source, target(InfrastructureResourceType.CONSUMER_GROUP, "Order.Group", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.FOUND, group.getStatus());
        assertEquals("Order.Group", groupGateway.lastGroupName);
        assertEquals(1, groupGateway.findGroupCalls);
        assertEquals(0, groupGateway.listTopicCalls + groupGateway.listGroupCalls
                + groupGateway.findTopicCalls + groupGateway.findInstanceCalls);
    }

    @Test
    void exactAliyunInstanceUsesFindInstanceWithRocketMqOnly() {
        RecordingCloudGateway gateway = new RecordingCloudGateway();
        gateway.foundInstance = Optional.of(new CloudInfrastructureInstance(
                "rocket-case", "Rocket Cluster", "RUNNING", "5.0", "standard",
                Collections.emptyMap()));
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        InfrastructureVerificationResult result = scanner(gateway,
                new RecordingSelfHostedGateway(), mock(InfrastructureResourcePolicy.class)).verify(
                source, target(InfrastructureResourceType.INSTANCE, "rocket-case", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        assertEquals("cn-test", gateway.lastRegion);
        assertEquals("rocket-case", gateway.lastInstanceId);
        assertEquals(InfrastructureProductType.ROCKETMQ, gateway.lastProduct);
        assertEquals(1, gateway.findInstanceCalls);
        assertEquals(0, gateway.listTopicCalls + gateway.listGroupCalls
                + gateway.findTopicCalls + gateway.findGroupCalls);
    }

    @Test
    void rejectedPolicyBlocksEveryAliyunExactFindBeforeGatewayCalls() {
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
        for (InfrastructureResourceType type : Arrays.asList(
                InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC,
                InfrastructureResourceType.CONSUMER_GROUP)) {
            RecordingCloudGateway cloud = new RecordingCloudGateway();
            RecordingSelfHostedGateway selfHosted = new RecordingSelfHostedGateway();
            InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
            org.mockito.Mockito.doThrow(new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN)).when(policy)
                    .requireScheduledScan(source, Collections.singleton(type));

            String name = type == InfrastructureResourceType.INSTANCE
                    ? source.getInstanceId() : "orders";
            InfrastructureVerificationResult result = scanner(cloud, selfHosted, policy).verify(
                    source, target(type, name, null), InfrastructureVerifyScope.RESOURCE_ONLY);

            assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus(), type.name());
            assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                    result.getErrorCode(), type.name());
            assertEquals(0, cloud.totalCalls(), type.name());
            assertEquals(0, selfHosted.totalCalls(), type.name());
        }
    }

    @Test
    void exactInstanceRejectsUnsafeDuplicateCloudAttributeBeforeOverlay() {
        RecordingCloudGateway gateway = new RecordingCloudGateway();
        gateway.foundInstance = Optional.of(new CloudInfrastructureInstance(
                "rocket-case", "Rocket Cluster", "RUNNING", "5.0", "standard",
                Collections.singletonMap("displayName", "https://private.invalid")));

        InfrastructureVerificationResult result = scanner(gateway,
                new RecordingSelfHostedGateway(), mock(InfrastructureResourcePolicy.class)).verify(
                source(InfrastructureProviderType.ALIYUN),
                target(InfrastructureResourceType.INSTANCE, "rocket-case", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.PARTIAL, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, result.getErrorCode());
    }

    @Test
    void selfHostedAndNacosExactVerificationIsDisabledWithoutListCalls() {
        for (InfrastructureProviderType provider : Arrays.asList(
                InfrastructureProviderType.SELF_HOSTED)) {
            for (InfrastructureResourceType type : Arrays.asList(
                    InfrastructureResourceType.INSTANCE, InfrastructureResourceType.TOPIC,
                    InfrastructureResourceType.CONSUMER_GROUP)) {
                RecordingCloudGateway cloud = new RecordingCloudGateway();
                RecordingSelfHostedGateway selfHosted = new RecordingSelfHostedGateway();
                String name = type == InfrastructureResourceType.INSTANCE
                        ? source(provider).getInstanceId() : "orders";
                InfrastructureVerificationResult result = scanner(cloud, selfHosted,
                        mock(InfrastructureResourcePolicy.class)).verify(source(provider),
                        target(type, name, null), InfrastructureVerifyScope.RESOURCE_ONLY);
                String context = provider.name() + "/" + type.name();
                assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus(), context);
                assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                        result.getErrorCode(), context);
                assertEquals(0, cloud.totalCalls() + selfHosted.totalCalls(), context);
            }
        }
    }

    @Test
    void timeoutPreservesSafeInstanceAndUsesFixedPartialCode() {
        RecordingCloudGateway gateway = new RecordingCloudGateway();
        gateway.topicFailure = new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_TIMEOUT);

        InfrastructureScanBatch batch = scanner(gateway, new RecordingSelfHostedGateway(),
                mock(InfrastructureResourcePolicy.class)).scan(source(InfrastructureProviderType.ALIYUN),
                Collections.singleton(InfrastructureResourceType.TOPIC));

        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, batch.getErrorCode());
        assertEquals(1, batch.getResources().size());
        assertEquals("rocket-case", batch.getResources().get(0).getResourceName());
    }

    @Test
    void enumerationFailureLogsWarnInsteadOfStayingSilent() {
        // 2026-09-18 可观测性补口：枚举失败（含不可达/超时）此前 catch 后零日志——
        // 与 DB/ES/Milvus/RabbitMQ 降噪批同口径：WARN 带上下文，不再静默降级。
        Logger scannerLogger = (Logger) org.slf4j.LoggerFactory.getLogger(
                InfrastructureRocketMqResourceScanner.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        scannerLogger.addAppender(appender);
        // LEVEL-GUARD：级别过滤发生在源头——root 被别的测试抬到 WARN 时，
        // 只挂 appender 会捕获到空（实测「全量红、单跑绿」）。这里显式设级别并记录原值。
        __prevLevel = scannerLogger.getLevel();
        scannerLogger.setLevel(ch.qos.logback.classic.Level.TRACE);
        // LEVEL-RESTORE 由下方 teardown 负责（若缺失将在守卫中报出）。
        try {
            RecordingCloudGateway gateway = new RecordingCloudGateway();
            gateway.topicFailure = new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_TIMEOUT);

            InfrastructureScanBatch batch = scanner(gateway, new RecordingSelfHostedGateway(),
                    mock(InfrastructureResourcePolicy.class)).scan(
                    source(InfrastructureProviderType.ALIYUN),
                    Collections.singleton(InfrastructureResourceType.TOPIC));

            assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        } finally {
            scannerLogger.detachAppender(appender);
            // LEVEL-RESTORE applied：还原捕获前的级别，避免把 TRACE 留给后面的测试
            scannerLogger.setLevel(__prevLevel);
            appender.stop();
        }
        assertTrue(appender.list.stream().anyMatch(event -> event.getLevel() == Level.WARN
                        && event.getFormattedMessage().contains("[ROCKETMQ-SCAN]")),
                "RocketMQ 枚举失败必须落 WARN，不得静默降级");
    }

    @Test
    void invalidRowsNeverPolluteResultsAndFirstDuplicateWins() {
        RecordingCloudGateway gateway = new RecordingCloudGateway();
        gateway.groups = Arrays.asList(
                named("orders", attrs("state", "ONLINE", "subscriptionCount", "1")),
                named("orders", attrs("state", "OFFLINE", "subscriptionCount", "9")),
                named("bad", attrs("state", "INVALID", "subscriptionCount", "1")));

        InfrastructureScanBatch batch = scanner(gateway, new RecordingSelfHostedGateway(),
                mock(InfrastructureResourcePolicy.class)).scan(source(InfrastructureProviderType.ALIYUN),
                Collections.singleton(InfrastructureResourceType.CONSUMER_GROUP));

        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(2, batch.getResources().size());
        assertEquals("orders", batch.getResources().get(1).getResourceName());
        assertEquals("ONLINE", batch.getResources().get(1).getSafeAttributes().get("state"));
        assertFalse(batch.toString().contains("INVALID"));
    }

    @Test
    void invalidRequestsAndSourceIdentityFailBeforePolicyOrGateway() {
        RecordingCloudGateway gateway = new RecordingCloudGateway();
        RecordingSelfHostedGateway selfHosted = new RecordingSelfHostedGateway();
        InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
        InfrastructureSource valid = source(InfrastructureProviderType.ALIYUN);
        InfrastructureSource unsafe = copy(valid, valid.getSourceKey(),
                Collections.singletonMap("endpoint", "https://private.invalid"));
        InfrastructureSource tampered = copy(valid, "tampered", valid.getSafeAttributes());

        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, selfHosted, policy).scan(unsafe,
                        Collections.singleton(InfrastructureResourceType.INSTANCE)));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, selfHosted, policy).scan(tampered,
                        Collections.singleton(InfrastructureResourceType.INSTANCE)));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, selfHosted, policy).scan(valid, null));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, selfHosted, policy).scan(valid, Collections.emptySet()));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, selfHosted, policy).scan(valid,
                        Collections.singleton(InfrastructureResourceType.TABLE)));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, selfHosted, policy).verify(valid,
                        target(InfrastructureResourceType.TOPIC, "orders", null),
                        InfrastructureVerifyScope.ALL_LOCATIONS));
        verifyNoInteractions(policy);
        assertEquals(0, gateway.totalCalls() + selfHosted.totalCalls());
    }

    @Test
    void wrongResourceKeyIsNotFound() {
        RecordingCloudGateway gateway = new RecordingCloudGateway();
        gateway.foundTopic = Optional.of(named("orders", Collections.emptyMap()));
        InfrastructureVerificationResult result = scanner(gateway,
                new RecordingSelfHostedGateway(), mock(InfrastructureResourcePolicy.class)).verify(
                source(InfrastructureProviderType.ALIYUN),
                target(InfrastructureResourceType.TOPIC, "orders", "wrong-key"),
                InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.NOT_FOUND, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, result.getErrorCode());
    }

    @Test
    void realSelfHostedPolicyRejectsEveryPrerequisiteBeforeEitherList() {
        for (String environment : Arrays.asList("dev", "qa", "uat", "prod")) {
            for (String failure : Arrays.asList("catalog", "global", "username", "password",
                    "registration", "https")) {
                PolicyFixture fixture = policyFixture(environment);
                mutate(fixture, failure);
                RecordingSelfHostedGateway gateway = new RecordingSelfHostedGateway();
                InfrastructureScanBatch batch = scanner(new RecordingCloudGateway(), gateway,
                        fixture.policy).scan(source(InfrastructureProviderType.SELF_HOSTED, environment),
                        Collections.singleton(InfrastructureResourceType.TOPIC));
                assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus(),
                        environment + "/" + failure);
                assertEquals(0, gateway.totalCalls(), environment + "/" + failure);
            }
        }
    }

    @Test
    void realProductionPolicyRejectsMissingProductOrDeepAllowlistBeforeLists() {
        for (String failure : Arrays.asList("production", "product", "deep")) {
            PolicyFixture fixture = policyFixture("prod");
            if ("production".equals(failure)) {
                fixture.infrastructure.getResourceCatalog().setProductionEnabled(false);
            } else if ("product".equals(failure)) {
                fixture.infrastructure.getResourceCatalog().setProductionProducts(
                        Collections.emptyList());
            } else {
                fixture.infrastructure.getResourceCatalog().setProductionDeepScanProducts(
                        Collections.emptyList());
            }
            RecordingSelfHostedGateway gateway = new RecordingSelfHostedGateway();
            InfrastructureScanBatch batch = scanner(new RecordingCloudGateway(), gateway,
                    fixture.policy).scan(source(InfrastructureProviderType.SELF_HOSTED, "prod"),
                    Collections.singleton(InfrastructureResourceType.CONSUMER_GROUP));
            assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus(), failure);
            assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                    batch.getErrorCode(), failure);
            assertEquals(0, gateway.totalCalls(), failure);
        }
    }

    @Test
    void confirmsTopicAndGroupShardFamiliesInsideScanBucket() {
        RecordingCloudGateway gateway = new RecordingCloudGateway();
        gateway.topics = Arrays.asList(
                named("bond_price_mix_trade_flow_2023_01", Collections.emptyMap()),
                named("bond_price_mix_trade_flow_2023_02", Collections.emptyMap()),
                named("%RETRY%GID_order", Collections.emptyMap()),
                named("%DLQ%GID_order", Collections.emptyMap()));
        gateway.groups = Arrays.asList(
                named("cg-mix_trade_flow_2023_01", Collections.emptyMap()),
                named("cg-mix_trade_flow_2023_02", Collections.emptyMap()));
        InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        InfrastructureScanBatch batch = scanner(gateway, new RecordingSelfHostedGateway(), policy)
                .scan(source, set(InfrastructureResourceType.TOPIC,
                        InfrastructureResourceType.CONSUMER_GROUP));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        Map<String, ScannedInfrastructureResource> topicsByName = new LinkedHashMap<>();
        Map<String, ScannedInfrastructureResource> groupsByName = new LinkedHashMap<>();
        for (ScannedInfrastructureResource resource : batch.getResources()) {
            if (resource.getResourceType() == InfrastructureResourceType.TOPIC) {
                topicsByName.put(resource.getResourceName(), resource);
            } else if (resource.getResourceType() == InfrastructureResourceType.CONSUMER_GROUP) {
                groupsByName.put(resource.getResourceName(), resource);
            }
        }
        ScannedInfrastructureResource topicFirst =
                topicsByName.get("bond_price_mix_trade_flow_2023_01");
        assertEquals("bond_price_mix_trade_flow", topicFirst.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.MONTH, topicFirst.getShardPattern());
        ScannedInfrastructureResource topicSecond =
                topicsByName.get("bond_price_mix_trade_flow_2023_02");
        assertEquals("bond_price_mix_trade_flow", topicSecond.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.MONTH, topicSecond.getShardPattern());
        ScannedInfrastructureResource retry = topicsByName.get("%RETRY%GID_order");
        assertEquals("%RETRY%GID_order", retry.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.PHYSICAL_ONLY, retry.getShardPattern());
        ScannedInfrastructureResource groupFirst =
                groupsByName.get("cg-mix_trade_flow_2023_01");
        assertEquals("cg-mix_trade_flow", groupFirst.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.MONTH, groupFirst.getShardPattern());
        ScannedInfrastructureResource groupSecond =
                groupsByName.get("cg-mix_trade_flow_2023_02");
        assertEquals("cg-mix_trade_flow", groupSecond.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.MONTH, groupSecond.getShardPattern());
    }

    private static InfrastructureRocketMqResourceScanner scanner(
            RecordingCloudGateway cloud, RecordingSelfHostedGateway selfHosted,
            InfrastructureResourcePolicy policy) {
        return new InfrastructureRocketMqResourceScanner(cloud, selfHosted, policy,
                mock(InfrastructureConnectionResolver.class),
                mock(RocketMqCatalogDataPlane.class),
                new InfrastructureModuleProperties());
    }

    private static InfrastructureRocketMqResourceScanner scanner(
            RecordingCloudGateway cloud,
            RecordingSelfHostedGateway selfHosted,
            InfrastructureResourcePolicy policy,
            InfrastructureConnectionResolver resolver,
            RocketMqCatalogDataPlane dataPlane) {
        return new InfrastructureRocketMqResourceScanner(cloud, selfHosted, policy,
                resolver, dataPlane, new InfrastructureModuleProperties());
    }

    private static InfrastructureSource source(InfrastructureProviderType provider) {
        return source(provider, provider == InfrastructureProviderType.SELF_HOSTED ? "uat" : "uat");
    }

    private static InfrastructureSource source(
            InfrastructureProviderType provider, String environment) {
        Map<String, String> safe = attrs("displayName", "Rocket Cluster", "status", "RUNNING",
                "version", "5.0", "specification", "standard");
        InfrastructureSource value;
        if (provider == InfrastructureProviderType.ALIYUN) {
            value = InfrastructureSource.builder().providerType(provider).environment(environment)
                    .regionId("cn-test").productType(InfrastructureProductType.ROCKETMQ)
                    .registrationAlias("rocket-cloud").instanceId("rocket-case")
                    .instanceName("Rocket Cluster").safeAttributes(safe).build();
        } else if (provider == InfrastructureProviderType.NACOS) {
            value = InfrastructureSource.builder().providerType(provider).environment(environment)
                    .regionId("cn-test").productType(InfrastructureProductType.ROCKETMQ)
                    .registrationAlias("rocket-nacos").instanceId("mse-rocket")
                    .instanceName("Rocket Cluster").namespaceId("public")
                    .namespaceName("public").group("DEFAULT_GROUP").dataId("rocket.yml")
                    .connectionLocator(new SourceLocator(
                            "connection-a", "locator-source-a", "cn-test", "mse-rocket",
                            "Rocket Cluster", "public", "public", "DEFAULT_GROUP",
                            "rocket.yml", "properties", "MESSAGING", "ROCKETMQ"))
                    .safeAttributes(safe).build();
        } else {
            value = InfrastructureSource.builder().providerType(provider).environment(environment)
                    .regionId("on-premise").productType(InfrastructureProductType.ROCKETMQ)
                    .registrationAlias("rocket-a").instanceId("rocket-a")
                    .instanceName("Rocket Cluster").clusterAlias("rocket-a")
                    .safeAttributes(safe).build();
        }
        return copy(value, new InfrastructureResourceKeyFactory().sourceKey(value), safe);
    }

    @Test
    void nacosVerifyFindsExistingTopicViaReadOnlyNameServer() {
        RecordingCloudGateway cloud = new RecordingCloudGateway();
        RecordingSelfHostedGateway selfHosted = new RecordingSelfHostedGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        RocketMqCatalogDataPlane dataPlane = mock(RocketMqCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(rocketConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listTopics(anyString(), anyInt()))
                .thenReturn(Arrays.asList("orders", "payments"));
        InfrastructureRocketMqResourceScanner scanner = scanner(cloud, selfHosted,
                mock(InfrastructureResourcePolicy.class), resolver, dataPlane);

        InfrastructureVerificationResult result = scanner.verify(source,
                target(InfrastructureResourceType.TOPIC, "orders", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        assertNotNull(result.getResource());
        assertEquals("orders", result.getResource().getResourceName());
        assertEquals(0, cloud.totalCalls() + selfHosted.totalCalls());
    }

    @Test
    void nacosVerifyReportsMissingTopicAsNotFoundWithoutGatewayCalls() {
        RecordingCloudGateway cloud = new RecordingCloudGateway();
        RecordingSelfHostedGateway selfHosted = new RecordingSelfHostedGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        RocketMqCatalogDataPlane dataPlane = mock(RocketMqCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(rocketConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listTopics(anyString(), anyInt()))
                .thenReturn(Collections.singletonList("payments"));
        InfrastructureRocketMqResourceScanner scanner = scanner(cloud, selfHosted,
                mock(InfrastructureResourcePolicy.class), resolver, dataPlane);

        InfrastructureVerificationResult result = scanner.verify(source,
                target(InfrastructureResourceType.TOPIC, "missing-topic", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.NOT_FOUND, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, result.getErrorCode());
        assertEquals(0, cloud.totalCalls() + selfHosted.totalCalls());
    }

    private static ResolvedInfrastructureConnection rocketConnection(SourceLocator locator) {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("namesrvaddr", "10.0.0.1:9876;10.0.0.2:9876");
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("secretKey", "synthetic-secret-key");
        return new ResolvedInfrastructureConnection(
                locator, "RocketMQ test connection", "10.0.0.1:9876", null,
                SecretState.AVAILABLE, "SUCCESS", null,
                safe, secrets, Collections.emptyMap());
    }

    private static InfrastructureVerificationTarget target(
            InfrastructureResourceType type, String name, String key) {
        return InfrastructureVerificationTarget.builder().resourceKey(key)
                .productType(InfrastructureProductType.ROCKETMQ).resourceType(type)
                .resourceName(name).build();
    }

    private static InfrastructureSource copy(
            InfrastructureSource source, String key, Map<String, String> attrs) {
        return InfrastructureSource.builder().sourceKey(key).providerType(source.getProviderType())
                .environment(source.getEnvironment()).regionId(source.getRegionId())
                .productType(source.getProductType()).registrationAlias(source.getRegistrationAlias())
                .instanceId(source.getInstanceId()).instanceName(source.getInstanceName())
                .clusterAlias(source.getClusterAlias()).namespaceId(source.getNamespaceId())
                .namespaceName(source.getNamespaceName()).group(source.getGroup())
                .dataId(source.getDataId()).connectionLocator(source.getConnectionLocator())
                .safeAttributes(attrs).build();
    }

    private static Map<String, String> attrs(String... values) {
        Map<String, String> result = new LinkedHashMap<>();
        for (int index = 0; index < values.length; index += 2) {
            result.put(values[index], values[index + 1]);
        }
        return result;
    }

    private static Set<InfrastructureResourceType> set(InfrastructureResourceType... values) {
        return new LinkedHashSet<>(Arrays.asList(values));
    }

    private static CloudNamedResource named(String name, Map<String, String> attributes) {
        return new CloudNamedResource(name, attributes);
    }

    private static void assertResource(ScannedInfrastructureResource resource,
                                       InfrastructureResourceType type,
                                       String name, String parent) {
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

    private static PolicyFixture policyFixture(String environment) {
        InfrastructureModuleProperties infrastructure = new InfrastructureModuleProperties();
        InfrastructureModuleProperties.ResourceCatalog catalog = infrastructure.getResourceCatalog();
        catalog.setEnabled(true);
        catalog.setProductionEnabled(true);
        catalog.setProductionProducts(Collections.singletonList("ROCKETMQ"));
        catalog.setProductionDeepScanProducts(Collections.singletonList("ROCKETMQ"));
        catalog.setAliyunRegions(Collections.singletonList("cn-test"));

        InfrastructureSelfHostedRocketMqProperties selfHosted = new InfrastructureSelfHostedRocketMqProperties();
        selfHosted.setEnabled(true);
        selfHosted.setUsername("synthetic-readonly-user");
        selfHosted.setPassword("synthetic-readonly-password");
        SelfHostedRocketMqClusterRegistration registration = new SelfHostedRocketMqClusterRegistration();
        registration.setEnabled(true);
        registration.setEnvironment(environment);
        registration.setRegionId("on-premise");
        registration.setInstanceId("rocket-a");
        registration.setBaseUri("https://rocket.invalid/dashboard");
        selfHosted.setClusters(Collections.singletonMap("rocket-a", registration));
        return new PolicyFixture(infrastructure, selfHosted,
                new InfrastructureResourcePolicy(infrastructure, selfHosted,
                        new InfrastructureSelfHostedRocketMqCredentialGuard(selfHosted)));
    }

    private static void mutate(PolicyFixture fixture, String failure) {
        if ("catalog".equals(failure)) {
            fixture.infrastructure.getResourceCatalog().setEnabled(false);
        } else if ("global".equals(failure)) {
            fixture.selfHosted.setEnabled(false);
        } else if ("username".equals(failure)) {
            fixture.selfHosted.setUsername(" ");
        } else if ("password".equals(failure)) {
            fixture.selfHosted.setPassword(" ");
        } else if ("registration".equals(failure)) {
            fixture.selfHosted.getClusters().get("rocket-a").setEnabled(false);
        } else if ("https".equals(failure)) {
            fixture.selfHosted.getClusters().get("rocket-a").setBaseUri("http://rocket.invalid");
        }
    }

    private static final class PolicyFixture {
        private final InfrastructureModuleProperties infrastructure;
        private final InfrastructureSelfHostedRocketMqProperties selfHosted;
        private final InfrastructureResourcePolicy policy;

        private PolicyFixture(InfrastructureModuleProperties infrastructure,
                              InfrastructureSelfHostedRocketMqProperties selfHosted,
                              InfrastructureResourcePolicy policy) {
            this.infrastructure = infrastructure;
            this.selfHosted = selfHosted;
            this.policy = policy;
        }
    }

    private static final class RecordingCloudGateway implements AliyunCloudInventoryGateway {
        private List<CloudNamedResource> topics = new ArrayList<>();
        private List<CloudNamedResource> groups = new ArrayList<>();
        private Optional<CloudInfrastructureInstance> foundInstance = Optional.empty();
        private Optional<CloudNamedResource> foundTopic = Optional.empty();
        private Optional<CloudNamedResource> foundGroup = Optional.empty();
        private RuntimeException topicFailure;
        private RuntimeException groupFailure;
        private int listTopicCalls;
        private int listGroupCalls;
        private int findInstanceCalls;
        private int findTopicCalls;
        private int findGroupCalls;
        private String lastRegion;
        private String lastInstanceId;
        private String lastTopicName;
        private String lastGroupName;
        private InfrastructureProductType lastProduct;

        @Override
        public List<CloudInfrastructureInstance> listInstances(
                String environment, String regionId, InfrastructureProductType productType) {
            throw new AssertionError("RocketMQ scanner must not discover instances");
        }

        @Override
        public Optional<CloudInfrastructureInstance> findInstance(
                String environment, String regionId, InfrastructureProductType productType, String instanceId) {
            findInstanceCalls++;
            lastRegion = regionId;
            lastProduct = productType;
            lastInstanceId = instanceId;
            return foundInstance;
        }

        @Override
        public List<CloudNamedResource> listKafkaTopics(String environment, String regionId, String instanceId) {
            throw new AssertionError("RocketMQ scanner must not call Kafka");
        }

        @Override
        public List<CloudNamedResource> listKafkaConsumerGroups(String environment, String regionId, String instanceId) {
            throw new AssertionError("RocketMQ scanner must not call Kafka");
        }

        @Override
        public Optional<CloudNamedResource> findKafkaTopic(
                String environment, String regionId, String instanceId, String topicName) {
            throw new AssertionError("RocketMQ scanner must not call Kafka");
        }

        @Override
        public Optional<CloudNamedResource> findKafkaConsumerGroup(
                String environment, String regionId, String instanceId, String groupName) {
            throw new AssertionError("RocketMQ scanner must not call Kafka");
        }

        @Override
        public List<CloudNamedResource> listRocketMqTopics(String environment, String regionId, String instanceId) {
            listTopicCalls++;
            lastRegion = regionId;
            lastInstanceId = instanceId;
            if (topicFailure != null) {
                throw topicFailure;
            }
            return topics;
        }

        @Override
        public List<CloudNamedResource> listRocketMqConsumerGroups(
                String environment, String regionId, String instanceId) {
            listGroupCalls++;
            lastRegion = regionId;
            lastInstanceId = instanceId;
            if (groupFailure != null) {
                throw groupFailure;
            }
            return groups;
        }

        @Override
        public Optional<CloudNamedResource> findRocketMqTopic(
                String environment, String regionId, String instanceId, String topicName) {
            findTopicCalls++;
            lastRegion = regionId;
            lastInstanceId = instanceId;
            lastTopicName = topicName;
            return foundTopic;
        }

        @Override
        public Optional<CloudNamedResource> findRocketMqConsumerGroup(
                String environment, String regionId, String instanceId, String groupName) {
            findGroupCalls++;
            lastRegion = regionId;
            lastInstanceId = instanceId;
            lastGroupName = groupName;
            return foundGroup;
        }

        private int findCalls() {
            return findInstanceCalls + findTopicCalls + findGroupCalls;
        }

        private int totalCalls() {
            return listTopicCalls + listGroupCalls + findCalls();
        }
    }

    private static final class RecordingSelfHostedGateway implements SelfHostedRocketMqGateway {
        private List<String> topics = new ArrayList<>();
        private List<String> groups = new ArrayList<>();
        private RuntimeException topicFailure;
        private RuntimeException groupFailure;
        private int listTopicCalls;
        private int listGroupCalls;

        @Override
        public List<String> listTopics(String clusterAlias) {
            listTopicCalls++;
            if (topicFailure != null) {
                throw topicFailure;
            }
            return topics;
        }

        @Override
        public List<String> listConsumerGroups(String clusterAlias) {
            listGroupCalls++;
            if (groupFailure != null) {
                throw groupFailure;
            }
            return groups;
        }

        private int totalCalls() {
            return listTopicCalls + listGroupCalls;
        }
    }
}

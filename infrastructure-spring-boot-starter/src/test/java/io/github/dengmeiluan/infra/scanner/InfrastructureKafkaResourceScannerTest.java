package io.github.dengmeiluan.infra.scanner;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.KafkaCatalogDataPlane;
import io.github.dengmeiluan.infra.core.KafkaTopicMetadata;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern;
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
import io.github.dengmeiluan.infra.provider.InfrastructureSelfHostedRocketMqCredentialGuard;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InfrastructureKafkaResourceScannerTest {

    /** LEVEL-GUARD：捕获前的 logger 级别，供 teardown 还原（字段而非局部——teardown 在别的作用域）。 */
    private ch.qos.logback.classic.Level __prevLevel;

    @Test
    void aliyunScanMapsTopicAndZeroMemberGroupUsingOnlyRequestedTypedLists() {
        RecordingGateway gateway = new RecordingGateway();
        gateway.topics = Collections.singletonList(named("OrderEvents",
                attrs("partitionCount", "12", "replicaCount", "3")));
        gateway.groups = Collections.singletonList(named("OrderConsumer",
                attrs("state", "EMPTY", "memberCount", "0", "subscriptionCount", "2")));
        InfrastructureResourcePolicy policy = policy();
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        InfrastructureScanBatch batch = scanner(gateway, policy).scan(source,
                set(InfrastructureResourceType.TOPIC, InfrastructureResourceType.CONSUMER_GROUP));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(3, batch.getResources().size());
        assertResource(batch.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "alikafka-case", null);
        ScannedInfrastructureResource topic = batch.getResources().get(1);
        assertResource(topic, InfrastructureResourceType.TOPIC, "OrderEvents", null);
        assertEquals("12", topic.getSafeAttributes().get("partitionCount"));
        assertEquals("3", topic.getSafeAttributes().get("replicaCount"));
        ScannedInfrastructureResource group = batch.getResources().get(2);
        assertResource(group, InfrastructureResourceType.CONSUMER_GROUP, "OrderConsumer", null);
        assertEquals("EMPTY", group.getSafeAttributes().get("state"));
        assertEquals("0", group.getSafeAttributes().get("memberCount"));
        assertEquals("2", group.getSafeAttributes().get("subscriptionCount"));
        assertEquals(1, gateway.listTopicCalls);
        assertEquals(1, gateway.listGroupCalls);
        assertEquals(0, gateway.findCalls());
        verify(policy).requireScheduledScan(source, set(InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.TOPIC, InfrastructureResourceType.CONSUMER_GROUP));
    }

    @Test
    void instanceAndSingleTypeScansDoNotCallUnrequestedLists() {
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        RecordingGateway instanceGateway = new RecordingGateway();
        InfrastructureScanBatch instance = scanner(instanceGateway, policy()).scan(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(InfrastructureScanStatus.SUCCESS, instance.getStatus());
        assertEquals(1, instance.getResources().size());
        assertEquals(0, instanceGateway.listTopicCalls + instanceGateway.listGroupCalls);

        RecordingGateway topicGateway = new RecordingGateway();
        topicGateway.topics = Collections.singletonList(named("TopicOnly",
                attrs("partitionCount", "1", "replicaCount", "1")));
        InfrastructureScanBatch topic = scanner(topicGateway, policy()).scan(source,
                Collections.singleton(InfrastructureResourceType.TOPIC));
        assertEquals(InfrastructureScanStatus.SUCCESS, topic.getStatus());
        assertEquals(1, topicGateway.listTopicCalls);
        assertEquals(0, topicGateway.listGroupCalls);

        RecordingGateway groupGateway = new RecordingGateway();
        groupGateway.groups = Collections.singletonList(named("GroupOnly",
                attrs("state", "STABLE", "memberCount", "1", "subscriptionCount", "1")));
        InfrastructureScanBatch group = scanner(groupGateway, policy()).scan(source,
                Collections.singleton(InfrastructureResourceType.CONSUMER_GROUP));
        assertEquals(InfrastructureScanStatus.SUCCESS, group.getStatus());
        assertEquals(0, groupGateway.listTopicCalls);
        assertEquals(1, groupGateway.listGroupCalls);
    }

    @Test
    void nacosDeepScanEnumeratesTopicsViaReadOnlyDataPlane() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        KafkaCatalogDataPlane dataPlane = mock(KafkaCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(kafkaConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listTopics(anyString(), anyString(), anyString(), any(),
                any(char[].class), anyInt(), anyInt()))
                .thenReturn(Arrays.asList("orders", "payments"));
        InfrastructureKafkaResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureScanBatch deep = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.TOPIC));

        assertEquals(InfrastructureScanStatus.SUCCESS, deep.getStatus());
        assertEquals(3, deep.getResources().size());
        assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "mse-kafka", null);
        assertResource(deep.getResources().get(1), InfrastructureResourceType.TOPIC,
                "orders", null);
        assertResource(deep.getResources().get(2), InfrastructureResourceType.TOPIC,
                "payments", null);
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void nacosDeepScanEnrichesTopicsWithPartitionMetadata() {
        // 元信息增强（用户拍板）：白名单早已预留 partitionCount/replicaCount，
        // describeTopics 一次批量只读调用填上；meta 里没有的 topic 保持名字级收录。
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        KafkaCatalogDataPlane dataPlane = mock(KafkaCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(kafkaConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listTopics(anyString(), anyString(), anyString(), any(),
                any(char[].class), anyInt(), anyInt()))
                .thenReturn(Arrays.asList("orders", "payments"));
        when(dataPlane.describeTopicMetadata(anyString(), anyString(), anyString(), any(),
                any(char[].class), anyInt(), anyInt()))
                .thenReturn(Collections.singletonMap("orders", new KafkaTopicMetadata(12, 3)));
        InfrastructureKafkaResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureScanBatch deep = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.TOPIC));

        assertEquals(InfrastructureScanStatus.SUCCESS, deep.getStatus());
        ScannedInfrastructureResource orders = deep.getResources().stream()
                .filter(value -> "orders".equals(value.getResourceName()))
                .findFirst().orElseThrow(() -> new AssertionError("missing orders topic"));
        assertEquals("12", orders.getSafeAttributes().get("partitionCount"));
        assertEquals("3", orders.getSafeAttributes().get("replicaCount"));
        ScannedInfrastructureResource payments = deep.getResources().stream()
                .filter(value -> "payments".equals(value.getResourceName()))
                .findFirst().orElseThrow(() -> new AssertionError("missing payments topic"));
        assertTrue(payments.getSafeAttributes().isEmpty());
    }

    @Test
    void nacosDeepScanKeepsTopicNamesWhenMetadataDescribeFails() {
        // describe 增强失败（ACL 收窄/超时/老 broker）必须降级为名字级收录，不得拖垮扫描。
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        KafkaCatalogDataPlane dataPlane = mock(KafkaCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(kafkaConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listTopics(anyString(), anyString(), anyString(), any(),
                any(char[].class), anyInt(), anyInt()))
                .thenReturn(Collections.singletonList("orders"));
        when(dataPlane.describeTopicMetadata(anyString(), anyString(), anyString(), any(),
                any(char[].class), anyInt(), anyInt()))
                .thenThrow(new IllegalStateException("synthetic describe failure"));
        InfrastructureKafkaResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureScanBatch deep = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.TOPIC));

        assertEquals(InfrastructureScanStatus.SUCCESS, deep.getStatus());
        ScannedInfrastructureResource orders = deep.getResources().stream()
                .filter(value -> "orders".equals(value.getResourceName()))
                .findFirst().orElseThrow(() -> new AssertionError("missing orders topic"));
        assertTrue(orders.getSafeAttributes().isEmpty());
    }

    @Test
    void nacosDeepScanEnumeratesConsumerGroupsViaReadOnlyDataPlane() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        KafkaCatalogDataPlane dataPlane = mock(KafkaCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(kafkaConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listConsumerGroups(anyString(), anyString(), anyString(), any(),
                any(char[].class), anyInt(), anyInt()))
                .thenReturn(Collections.singletonList("orders-consumer"));
        InfrastructureKafkaResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureScanBatch deep = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.CONSUMER_GROUP));

        assertEquals(InfrastructureScanStatus.SUCCESS, deep.getStatus());
        assertEquals(2, deep.getResources().size());
        assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "mse-kafka", null);
        assertResource(deep.getResources().get(1), InfrastructureResourceType.CONSUMER_GROUP,
                "orders-consumer", null);
    }

    @Test
    void nacosDeepScanFailsClosedWhenResolverHasNoConnection() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        KafkaCatalogDataPlane dataPlane = mock(KafkaCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(null);
        });
        InfrastructureKafkaResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureScanBatch deep = scanner.scan(source,
                Collections.singleton(InfrastructureResourceType.TOPIC));

        assertEquals(InfrastructureScanStatus.PARTIAL, deep.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, deep.getErrorCode());
        assertEquals(1, deep.getResources().size());
        assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "mse-kafka", null);
        verifyNoInteractions(dataPlane);
    }


    @Test
    void nacosVerifyFindsExistingTopicViaReadOnlyDataPlane() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        KafkaCatalogDataPlane dataPlane = mock(KafkaCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(kafkaConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listTopics(anyString(), anyString(), anyString(), any(),
                any(char[].class), anyInt(), anyInt()))
                .thenReturn(Arrays.asList("orders", "payments"));
        InfrastructureKafkaResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureVerificationResult result = scanner.verify(source,
                target(InfrastructureResourceType.TOPIC, "orders", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        assertNotNull(result.getResource());
        assertEquals("orders", result.getResource().getResourceName());
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void nacosVerifyReportsMissingTopicAsNotFoundWithoutCloudCalls() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        KafkaCatalogDataPlane dataPlane = mock(KafkaCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(kafkaConnection(source.getConnectionLocator()));
        });
        when(dataPlane.listTopics(anyString(), anyString(), anyString(), any(),
                any(char[].class), anyInt(), anyInt()))
                .thenReturn(Collections.singletonList("payments"));
        InfrastructureKafkaResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureVerificationResult result = scanner.verify(source,
                target(InfrastructureResourceType.TOPIC, "missing-topic", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.NOT_FOUND, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, result.getErrorCode());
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
    void productionProductAllowlistStopsAllDeepCallsWhenKafkaIsAbsent() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureSource source = productionSource();

        InfrastructureScanBatch batch = scanner(gateway,
                productionPolicy(false, true)).scan(source,
                set(InfrastructureResourceType.TOPIC,
                        InfrastructureResourceType.CONSUMER_GROUP));

        assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN, batch.getErrorCode());
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void productionDeepScanAllowlistStopsAllDeepCallsWhenKafkaIsAbsent() {
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureSource source = productionSource();

        InfrastructureScanBatch batch = scanner(gateway,
                productionPolicy(true, false)).scan(source,
                set(InfrastructureResourceType.TOPIC,
                        InfrastructureResourceType.CONSUMER_GROUP));

        assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN, batch.getErrorCode());
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void fullyPermittedProductionScanCallsOnlyRequestedTypedList() {
        RecordingGateway gateway = new RecordingGateway();
        gateway.topics = Collections.singletonList(named("prod-orders",
                attrs("partitionCount", "6", "replicaCount", "3")));

        InfrastructureScanBatch batch = scanner(gateway,
                productionPolicy(true, true)).scan(productionSource(),
                Collections.singleton(InfrastructureResourceType.TOPIC));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(2, batch.getResources().size());
        assertEquals(1, gateway.listTopicCalls);
        assertEquals(0, gateway.listGroupCalls + gateway.findCalls());
    }

    @Test
    void timeoutReturnsPartialAndPreservesSafeInstance() {
        RecordingGateway gateway = new RecordingGateway();
        gateway.topicFailure = new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_TIMEOUT);

        InfrastructureScanBatch batch = scanner(gateway, policy()).scan(
                source(InfrastructureProviderType.ALIYUN),
                Collections.singleton(InfrastructureResourceType.TOPIC));

        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, batch.getErrorCode());
        assertEquals(1, batch.getResources().size());
        assertEquals("alikafka-case", batch.getResources().get(0).getResourceName());
        assertFalse(batch.toString().contains("endpoint"));
    }

    @Test
    void enumerationFailureLogsWarnInsteadOfStayingSilent() {
        // 2026-09-18 可观测性补口：枚举失败（含不可达/超时）此前 catch 后零日志——
        // 连接长期不通完全不可见。与 DB/ES/Milvus/RabbitMQ 降噪批同口径：WARN 带上下文。
        Logger scannerLogger = (Logger) org.slf4j.LoggerFactory.getLogger(
                InfrastructureKafkaResourceScanner.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        scannerLogger.addAppender(appender);
        // LEVEL-GUARD：级别过滤发生在源头——root 被别的测试抬到 WARN 时，
        // 只挂 appender 会捕获到空（实测「全量红、单跑绿」）。这里显式设级别并记录原值。
        __prevLevel = scannerLogger.getLevel();
        scannerLogger.setLevel(ch.qos.logback.classic.Level.TRACE);
        // LEVEL-RESTORE 由下方 teardown 负责（若缺失将在守卫中报出）。
        try {
            RecordingGateway gateway = new RecordingGateway();
            gateway.topicFailure = new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_TIMEOUT);

            InfrastructureScanBatch batch = scanner(gateway, policy()).scan(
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
                        && event.getFormattedMessage().contains("[KAFKA-SCAN]")),
                "Kafka 枚举失败必须落 WARN，不得静默降级");
    }

    @Test
    void exactTopicAndGroupUseOnlyCasePreservedFindOperations() {
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        RecordingGateway topicGateway = new RecordingGateway();
        topicGateway.foundTopic = Optional.of(named("Order.Events",
                attrs("partitionCount", "6", "replicaCount", "2")));
        InfrastructureVerificationTarget topicTarget = target(
                InfrastructureResourceType.TOPIC, "Order.Events", null);
        InfrastructureVerificationResult topic = scanner(topicGateway, policy()).verify(
                source, topicTarget, InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.FOUND, topic.getStatus());
        assertEquals("Order.Events", topicGateway.lastTopicName);
        assertEquals(1, topicGateway.findTopicCalls);
        assertEquals(0, topicGateway.listTopicCalls + topicGateway.listGroupCalls
                + topicGateway.findGroupCalls + topicGateway.findInstanceCalls);

        RecordingGateway groupGateway = new RecordingGateway();
        groupGateway.foundGroup = Optional.of(named("Order.Group",
                attrs("state", "EMPTY", "memberCount", "0", "subscriptionCount", "0")));
        InfrastructureVerificationTarget groupTarget = target(
                InfrastructureResourceType.CONSUMER_GROUP, "Order.Group", null);
        InfrastructureVerificationResult group = scanner(groupGateway, policy()).verify(
                source, groupTarget, InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.FOUND, group.getStatus());
        assertEquals("0", group.getResource().getSafeAttributes().get("memberCount"));
        assertEquals("Order.Group", groupGateway.lastGroupName);
        assertEquals(1, groupGateway.findGroupCalls);
        assertEquals(0, groupGateway.listTopicCalls + groupGateway.listGroupCalls
                + groupGateway.findTopicCalls + groupGateway.findInstanceCalls);
    }

    @Test
    void exactInstanceUsesFindInstanceOnly() {
        RecordingGateway gateway = new RecordingGateway();
        gateway.foundInstance = Optional.of(new CloudInfrastructureInstance(
                "alikafka-case", "Kafka", "RUNNING", "3.6", "serverless",
                Collections.emptyMap()));
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        InfrastructureVerificationResult result = scanner(gateway, policy()).verify(source,
                target(InfrastructureResourceType.INSTANCE, "alikafka-case", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
        assertEquals("cn-test", gateway.lastRegion);
        assertEquals("alikafka-case", gateway.lastInstanceId);
        assertEquals(InfrastructureProductType.KAFKA, gateway.lastProduct);
        assertEquals(1, gateway.findInstanceCalls);
        assertEquals(0, gateway.listTopicCalls + gateway.listGroupCalls
                + gateway.findTopicCalls + gateway.findGroupCalls);
    }

    @Test
    void missingGroupIsNotFoundButExistingZeroMemberGroupIsFound() {
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
        InfrastructureVerificationTarget target = target(
                InfrastructureResourceType.CONSUMER_GROUP, "empty-group", null);

        RecordingGateway missingGateway = new RecordingGateway();
        InfrastructureVerificationResult missing = scanner(missingGateway, policy()).verify(
                source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.NOT_FOUND, missing.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, missing.getErrorCode());

        RecordingGateway foundGateway = new RecordingGateway();
        foundGateway.foundGroup = Optional.of(named("empty-group",
                attrs("state", "EMPTY", "memberCount", "0", "subscriptionCount", "0")));
        InfrastructureVerificationResult found = scanner(foundGateway, policy()).verify(
                source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.FOUND, found.getStatus());
        assertEquals("0", found.getResource().getSafeAttributes().get("memberCount"));
    }

    @Test
    void wrongResourceKeyReturnsNotFound() {
        RecordingGateway gateway = new RecordingGateway();
        gateway.foundTopic = Optional.of(named("orders",
                attrs("partitionCount", "3", "replicaCount", "2")));
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        InfrastructureVerificationResult result = scanner(gateway, policy()).verify(source,
                target(InfrastructureResourceType.TOPIC, "orders", "wrong-key"),
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.NOT_FOUND, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, result.getErrorCode());
    }

    @Test
    void disabledProvidersFailEveryExactVerificationWithoutGatewayCalls() {
        for (InfrastructureProviderType provider : Arrays.asList(
                InfrastructureProviderType.SELF_HOSTED)) {
            for (InfrastructureResourceType type : Arrays.asList(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.TOPIC,
                    InfrastructureResourceType.CONSUMER_GROUP)) {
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
                        target(InfrastructureResourceType.TOPIC, "orders", null),
                        InfrastructureVerifyScope.ALL_LOCATIONS));
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner(gateway, policy).verify(valid,
                        InfrastructureVerificationTarget.builder()
                                .productType(InfrastructureProductType.KAFKA)
                                .resourceType(InfrastructureResourceType.TOPIC)
                                .resourceName("orders").parentPath("fake-parent").build(),
                        InfrastructureVerifyScope.RESOURCE_ONLY));
        verifyNoInteractions(policy);
        assertEquals(0, gateway.totalCalls());
    }

    @Test
    void duplicateRowsKeepFirstValidAttributes() {
        RecordingGateway gateway = new RecordingGateway();
        gateway.topics = Arrays.asList(
                named("orders", attrs("partitionCount", "3", "replicaCount", "2")),
                named("orders", attrs("partitionCount", "99", "replicaCount", "9")));

        InfrastructureScanBatch batch = scanner(gateway, policy()).scan(
                source(InfrastructureProviderType.ALIYUN),
                Collections.singleton(InfrastructureResourceType.TOPIC));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(2, batch.getResources().size());
        assertEquals(1L, batch.getResources().stream()
                .filter(resource -> resource.getResourceType() == InfrastructureResourceType.TOPIC)
                .count());
        ScannedInfrastructureResource topic = batch.getResources().get(1);
        assertEquals("orders", topic.getResourceName());
        assertEquals("3", topic.getSafeAttributes().get("partitionCount"));
        assertEquals("2", topic.getSafeAttributes().get("replicaCount"));
    }

    @Test
    void nullGatewayListAndRowReturnPartialWithoutInvalidPollution() {
        RecordingGateway nullListGateway = new RecordingGateway();
        nullListGateway.topics = null;
        InfrastructureScanBatch nullList = scanner(nullListGateway, policy()).scan(
                source(InfrastructureProviderType.ALIYUN),
                Collections.singleton(InfrastructureResourceType.TOPIC));
        assertPartialWithSafeInstanceOnly(nullList);

        RecordingGateway nullRowGateway = new RecordingGateway();
        nullRowGateway.topics = Collections.singletonList(null);
        InfrastructureScanBatch nullRow = scanner(nullRowGateway, policy()).scan(
                source(InfrastructureProviderType.ALIYUN),
                Collections.singleton(InfrastructureResourceType.TOPIC));
        assertPartialWithSafeInstanceOnly(nullRow);
    }

    @Test
    void invalidTopicAndConsumerGroupAttributesReturnPartialWithoutInvalidPollution() {
        RecordingGateway topicGateway = new RecordingGateway();
        topicGateway.topics = Collections.singletonList(named("bad-topic",
                attrs("partitionCount", "many", "replicaCount", "2")));
        InfrastructureScanBatch topic = scanner(topicGateway, policy()).scan(
                source(InfrastructureProviderType.ALIYUN),
                Collections.singleton(InfrastructureResourceType.TOPIC));
        assertPartialWithSafeInstanceOnly(topic);

        RecordingGateway groupGateway = new RecordingGateway();
        groupGateway.groups = Collections.singletonList(named("bad-group",
                attrs("state", "INVALID", "memberCount", "1", "subscriptionCount", "1")));
        InfrastructureScanBatch group = scanner(groupGateway, policy()).scan(
                source(InfrastructureProviderType.ALIYUN),
                Collections.singleton(InfrastructureResourceType.CONSUMER_GROUP));
        assertPartialWithSafeInstanceOnly(group);
    }

    @Test
    void malformedExactFindRowReturnsPartialWithoutResource() {
        RecordingGateway gateway = new RecordingGateway();
        gateway.foundTopic = Optional.of(named("orders",
                attrs("partitionCount", "many", "replicaCount", "2")));

        InfrastructureVerificationResult result = scanner(gateway, policy()).verify(
                source(InfrastructureProviderType.ALIYUN),
                target(InfrastructureResourceType.TOPIC, "orders", null),
                InfrastructureVerifyScope.RESOURCE_ONLY);

        assertEquals(InfrastructureVerificationStatus.PARTIAL, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, result.getErrorCode());
        assertNull(result.getResource());
        assertEquals(1, gateway.findTopicCalls);
        assertEquals(1, gateway.totalCalls());
    }

    @Test
    void duplicateAndInvalidGatewayRowsNeverPollutePartialResult() {
        RecordingGateway gateway = new RecordingGateway();
        CloudNamedResource valid = named("orders",
                attrs("partitionCount", "3", "replicaCount", "2"));
        gateway.topics = Arrays.asList(valid, valid,
                named("https://private.invalid/topic",
                        attrs("partitionCount", "1", "replicaCount", "1")));

        InfrastructureScanBatch batch = scanner(gateway, policy()).scan(
                source(InfrastructureProviderType.ALIYUN),
                Collections.singleton(InfrastructureResourceType.TOPIC));

        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, batch.getErrorCode());
        assertEquals(2, batch.getResources().size());
        assertEquals("alikafka-case", batch.getResources().get(0).getResourceName());
        assertEquals("orders", batch.getResources().get(1).getResourceName());
        assertFalse(batch.getResources().toString().contains("private.invalid"));
    }

    private static InfrastructureKafkaResourceScanner scanner(
            RecordingGateway gateway, InfrastructureResourcePolicy policy) {
        return new InfrastructureKafkaResourceScanner(gateway, policy,
                mock(InfrastructureConnectionResolver.class),
                mock(KafkaCatalogDataPlane.class),
                new InfrastructureModuleProperties());
    }

    private static InfrastructureKafkaResourceScanner scanner(
            RecordingGateway gateway,
            InfrastructureResourcePolicy policy,
            InfrastructureConnectionResolver resolver,
            KafkaCatalogDataPlane dataPlane) {
        return new InfrastructureKafkaResourceScanner(gateway, policy, resolver, dataPlane,
                new InfrastructureModuleProperties());
    }

    private static ResolvedInfrastructureConnection kafkaConnection(SourceLocator locator) {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("bootstrap.servers", "broker-a:9092");
        safe.put("security.protocol", "SASL_PLAINTEXT");
        safe.put("sasl.mechanism", "PLAIN");
        safe.put("username", "reader");
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("password", "synthetic-readonly-password");
        return new ResolvedInfrastructureConnection(
                locator, "Kafka test connection", "broker-a:9092", "reader",
                SecretState.AVAILABLE, "SUCCESS", null,
                safe, secrets, Collections.emptyMap());
    }

    private static InfrastructureResourcePolicy policy() {
        return mock(InfrastructureResourcePolicy.class);
    }

    private static InfrastructureResourcePolicy productionPolicy(
            boolean kafkaAllowed, boolean kafkaDeepScanAllowed) {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        catalog.setEnabled(true);
        catalog.setProductionEnabled(true);
        catalog.setProductionProducts(kafkaAllowed
                ? Collections.singletonList("KAFKA") : Collections.emptyList());
        catalog.setProductionDeepScanProducts(kafkaDeepScanAllowed
                ? Collections.singletonList("KAFKA") : Collections.emptyList());
        catalog.setAliyunRegions(Collections.singletonList("cn-test"));

        AliyunCatalogSourceRegistration registration = new AliyunCatalogSourceRegistration();
        registration.setEnabled(true);
        registration.setEnvironment("prod");
        registration.setRegionId("cn-test");
        registration.setProductType(InfrastructureProductType.KAFKA);
        registration.setInstanceIds(Collections.singleton("alikafka-case"));
        catalog.setAliyunSources(Collections.singletonMap("kafka-a", registration));

        InfrastructureSelfHostedRocketMqProperties selfHosted = new InfrastructureSelfHostedRocketMqProperties();
        return new InfrastructureResourcePolicy(properties, selfHosted,
                new InfrastructureSelfHostedRocketMqCredentialGuard(selfHosted));
    }

    private static InfrastructureVerificationTarget target(
            InfrastructureResourceType type, String name, String resourceKey) {
        return InfrastructureVerificationTarget.builder()
                .resourceKey(resourceKey)
                .productType(InfrastructureProductType.KAFKA)
                .resourceType(type)
                .resourceName(name)
                .build();
    }

    @Test
    void confirmsTopicAndGroupShardFamiliesInsideScanBucket() {
        RecordingGateway gateway = new RecordingGateway();
        gateway.topics = Arrays.asList(
                named("bond_price_mix_trade_flow_2023_01", attrs("partitionCount", "1")),
                named("bond_price_mix_trade_flow_2023_02", attrs("partitionCount", "1")),
                named("one_off_2023_01", attrs()));
        gateway.groups = Arrays.asList(
                named("cg-mix_trade_flow_2023_01", attrs()),
                named("cg-mix_trade_flow_2023_02", attrs()));
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

        InfrastructureScanBatch batch = scanner(gateway, policy()).scan(source,
                set(InfrastructureResourceType.TOPIC, InfrastructureResourceType.CONSUMER_GROUP));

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
        assertEquals("1", topicFirst.getSafeAttributes().get("partitionCount"));
        ScannedInfrastructureResource isolated = topicsByName.get("one_off_2023_01");
        assertEquals("one_off_2023_01", isolated.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.PHYSICAL_ONLY, isolated.getShardPattern());
        ScannedInfrastructureResource groupFirst =
                groupsByName.get("cg-mix_trade_flow_2023_01");
        assertEquals("cg-mix_trade_flow", groupFirst.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.MONTH, groupFirst.getShardPattern());
        ScannedInfrastructureResource groupSecond =
                groupsByName.get("cg-mix_trade_flow_2023_02");
        assertEquals("cg-mix_trade_flow", groupSecond.getLogicalResourceName());
        assertEquals(InfrastructureShardPattern.MONTH, groupSecond.getShardPattern());
    }

    private static InfrastructureSource source(InfrastructureProviderType provider) {
        InfrastructureSource source;
        Map<String, String> safe = attrs("displayName", "Kafka Cluster",
                "status", "RUNNING", "version", "3.6", "specification", "serverless");
        if (provider == InfrastructureProviderType.ALIYUN) {
            source = InfrastructureSource.builder()
                    .providerType(provider).environment("uat").regionId("cn-test")
                    .productType(InfrastructureProductType.KAFKA).registrationAlias("kafka-a")
                    .instanceId("alikafka-case").instanceName("Kafka Cluster")
                    .safeAttributes(safe).build();
        } else if (provider == InfrastructureProviderType.NACOS) {
            source = InfrastructureSource.builder()
                    .providerType(provider).environment("dev").regionId("cn-test")
                    .productType(InfrastructureProductType.KAFKA).registrationAlias("kafka-nacos")
                    .instanceId("mse-kafka").instanceName("Kafka Cluster")
                    .namespaceId("public").namespaceName("public")
                    .group("DEFAULT_GROUP").dataId("kafka.yml")
                    .connectionLocator(new SourceLocator(
                            "connection-a", "locator-source-a", "cn-test", "mse-kafka",
                            "Kafka Cluster", "public", "public", "DEFAULT_GROUP",
                            "kafka.yml", "properties", "MESSAGING", "KAFKA"))
                    .safeAttributes(safe).build();
        } else {
            source = InfrastructureSource.builder()
                    .providerType(provider).environment("uat").regionId("internal")
                    .productType(InfrastructureProductType.KAFKA).registrationAlias("kafka-self")
                    .instanceId("self-kafka").instanceName("Kafka Cluster")
                    .clusterAlias("kafka-self").safeAttributes(safe).build();
        }
        return copy(source, new InfrastructureResourceKeyFactory().sourceKey(source), safe);
    }

    private static InfrastructureSource productionSource() {
        Map<String, String> safe = attrs("displayName", "Kafka Cluster",
                "status", "RUNNING", "version", "3.6", "specification", "serverless");
        InfrastructureSource source = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.ALIYUN).environment("prod")
                .regionId("cn-test").productType(InfrastructureProductType.KAFKA)
                .registrationAlias("kafka-a").instanceId("alikafka-case")
                .instanceName("Kafka Cluster").safeAttributes(safe).build();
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

    private static CloudNamedResource named(String name, Map<String, String> attributes) {
        return new CloudNamedResource(name, attributes);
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

    private static void assertResource(ScannedInfrastructureResource resource,
                                       InfrastructureResourceType type,
                                       String name,
                                       String parent) {
        assertNotNull(resource);
        assertEquals(type, resource.getResourceType());
        assertEquals(name, resource.getResourceName());
        assertEquals(parent, resource.getParentPath());
    }

    private static void assertPartialWithSafeInstanceOnly(InfrastructureScanBatch batch) {
        assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, batch.getErrorCode());
        assertEquals(1, batch.getResources().size());
        assertResource(batch.getResources().get(0), InfrastructureResourceType.INSTANCE,
                "alikafka-case", null);
    }

    private static void assertError(
            InfrastructureCatalogErrorCode expected, Runnable operation) {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class, operation::run);
        assertEquals(expected, exception.getErrorCode());
    }

    @Test
    void topicConfigsRenderWhitelistedKeyValueText() {
        // 1.0.5 定义区：describeConfigs 结果按白名单整形成等宽 KV 文本；
        // 非白名单键不得外泄（含敏感/噪声键）
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        KafkaCatalogDataPlane dataPlane = mock(KafkaCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(kafkaConnection(source.getConnectionLocator()));
        });
        Map<String, String> configs = new LinkedHashMap<>();
        configs.put("retention.ms", "604800000");
        configs.put("cleanup.policy", "compact");
        configs.put("sasl.jaas.config", "sensitive-material");
        configs.put("internal.unlisted", "x");
        when(dataPlane.describeTopicConfigs(anyString(), anyString(), anyString(), any(),
                any(char[].class), anyInt(), anyInt(), eq("orders")))
                .thenReturn(configs);
        InfrastructureKafkaResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureResourceDefinitionVO definition = scanner.topicConfigs(
                source, target(InfrastructureResourceType.TOPIC, "orders",
                        String.join("", Collections.nCopies(64, "a"))));

        String text = definition.getDefinitionText();
        assertTrue(text.contains("retention.ms = 604800000"), text);
        assertTrue(text.contains("cleanup.policy = compact"), text);
        assertFalse(text.contains("sasl.jaas.config"), text);
        assertFalse(text.contains("internal.unlisted"), text);
    }

    @Test
    void topicConfigsRejectsNonTopicTargets() {
        InfrastructureKafkaResourceScanner scanner = scanner(new RecordingGateway(), policy());
        assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> scanner.topicConfigs(
                        source(InfrastructureProviderType.NACOS),
                        target(InfrastructureResourceType.INSTANCE, "broker",
                                String.join("", Collections.nCopies(64, "a")))));
    }

    @Test
    void topicConfigsFailClosedWhenBrokerDescribeFails() {
        // broker 不可达/ACL 拒绝 → dataPlane fail-closed 空 map → definitionText 为空串（非异常）
        RecordingGateway gateway = new RecordingGateway();
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        KafkaCatalogDataPlane dataPlane = mock(KafkaCatalogDataPlane.class);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
            Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
            return callback.apply(kafkaConnection(source.getConnectionLocator()));
        });
        when(dataPlane.describeTopicConfigs(anyString(), anyString(), anyString(), any(),
                any(char[].class), anyInt(), anyInt(), anyString()))
                .thenReturn(Collections.emptyMap());
        InfrastructureKafkaResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

        InfrastructureResourceDefinitionVO definition = scanner.topicConfigs(
                source, target(InfrastructureResourceType.TOPIC, "orders",
                        String.join("", Collections.nCopies(64, "a"))));

        assertEquals("", definition.getDefinitionText());
    }

    private static final class RecordingGateway implements AliyunCloudInventoryGateway {
        private List<CloudNamedResource> topics = new ArrayList<>();
        private List<CloudNamedResource> groups = new ArrayList<>();
        private Optional<CloudInfrastructureInstance> foundInstance = Optional.empty();
        private Optional<CloudNamedResource> foundTopic = Optional.empty();
        private Optional<CloudNamedResource> foundGroup = Optional.empty();
        private RuntimeException topicFailure;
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
            throw new AssertionError("Kafka scanner must not list instances");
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
            listTopicCalls++;
            lastRegion = regionId;
            lastInstanceId = instanceId;
            if (topicFailure != null) {
                throw topicFailure;
            }
            return topics;
        }

        @Override
        public List<CloudNamedResource> listKafkaConsumerGroups(String environment, String regionId, String instanceId) {
            listGroupCalls++;
            lastRegion = regionId;
            lastInstanceId = instanceId;
            return groups;
        }

        @Override
        public Optional<CloudNamedResource> findKafkaTopic(
                String environment, String regionId, String instanceId, String topicName) {
            findTopicCalls++;
            lastRegion = regionId;
            lastInstanceId = instanceId;
            lastTopicName = topicName;
            return foundTopic;
        }

        @Override
        public Optional<CloudNamedResource> findKafkaConsumerGroup(
                String environment, String regionId, String instanceId, String groupName) {
            findGroupCalls++;
            lastRegion = regionId;
            lastInstanceId = instanceId;
            lastGroupName = groupName;
            return foundGroup;
        }

        @Override
        public List<CloudNamedResource> listRocketMqTopics(String environment, String regionId, String instanceId) {
            throw new AssertionError("Kafka scanner must not call RocketMQ");
        }

        @Override
        public List<CloudNamedResource> listRocketMqConsumerGroups(String environment, String regionId, String instanceId) {
            throw new AssertionError("Kafka scanner must not call RocketMQ");
        }

        @Override
        public Optional<CloudNamedResource> findRocketMqTopic(
                String environment, String regionId, String instanceId, String topicName) {
            throw new AssertionError("Kafka scanner must not call RocketMQ");
        }

        @Override
        public Optional<CloudNamedResource> findRocketMqConsumerGroup(
                String environment, String regionId, String instanceId, String groupName) {
            throw new AssertionError("Kafka scanner must not call RocketMQ");
        }

        private int findCalls() {
            return findInstanceCalls + findTopicCalls + findGroupCalls;
        }

        private int totalCalls() {
            return listTopicCalls + listGroupCalls + findCalls();
        }
    }
}

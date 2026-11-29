package io.github.dengmeiluan.infra.scanner;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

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
import io.github.dengmeiluan.infra.config.SelfHostedRocketMqClusterRegistration;
import io.github.dengmeiluan.infra.core.RocketMqCatalogDataPlane;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceIdentityValidator;
import io.github.dengmeiluan.infra.provider.SelfHostedRocketMqGateway;
import java.util.EnumSet;
import io.github.dengmeiluan.infra.core.RabbitMqCatalogDataPlane;
import io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;

/**
 * MqResourceScannerTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureKafkaResourceScannerTest
 * @see InfrastructureRocketMqResourceScannerTest
 * @see InfrastructureRabbitMqResourceScannerTest
 */
@Suite
@SelectClasses({MqResourceScannerTests.InfrastructureKafkaResourceScannerTest.class, MqResourceScannerTests.InfrastructureRocketMqResourceScannerTest.class, MqResourceScannerTests.InfrastructureRabbitMqResourceScannerTest.class})
public final class MqResourceScannerTests {
    private MqResourceScannerTests() {
    }

    // ──── InfrastructureKafkaResourceScannerTest ────

    static class InfrastructureKafkaResourceScannerTest {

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
            // 2026-11-28：Kafka 云来源同样写承载坐标（此前白名单放开了但扫描器没写，属缺口）。
            assertEquals("aliyun", topic.getSafeAttributes().get("carrierProvider"));
            assertEquals("alikafka-case", topic.getSafeAttributes().get("carrierInstanceId"));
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


    // ──── InfrastructureRocketMqResourceScannerTest ────

    static class InfrastructureRocketMqResourceScannerTest {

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
        void aliyunTopicConfigReadsCloudDetailInsteadOfFailing() {
            // 2026-11-29 2.0.378：云端 Topic「配置」曾返回 503 SOURCE_PARTIAL
            // （topicConfigs 一律要求 NACOS namesrv）；云来源必须走 getTopic。
            RecordingCloudGateway gateway = new RecordingCloudGateway();
            gateway.foundTopic = Optional.of(named("orders", attrs(
                    "messageType", "NORMAL", "maxSendTps", "5000")));
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
            InfrastructureVerificationTarget target =
                    InfrastructureVerificationTarget.builder()
                            .resourceKey("k")
                            .productType(InfrastructureProductType.ROCKETMQ)
                            .resourceType(InfrastructureResourceType.TOPIC)
                            .resourceName("orders")
                            .parentPath(null)
                            .build();

            InfrastructureResourceDefinitionVO definition = scanner(gateway,
                    new RecordingSelfHostedGateway(), mock(InfrastructureResourcePolicy.class))
                    .topicConfigs(source, target);

            assertEquals(1, gateway.findTopicCalls);
            assertTrue(definition.getDefinitionText().contains("messageType=NORMAL"));
            assertTrue(definition.getDefinitionText().contains("maxSendTps=5000"));

            gateway.foundTopic = Optional.empty();
            InfrastructureCatalogException missing =
                    org.junit.jupiter.api.Assertions.assertThrows(
                            InfrastructureCatalogException.class,
                            () -> scanner(gateway, new RecordingSelfHostedGateway(),
                                    mock(InfrastructureResourcePolicy.class))
                                    .topicConfigs(source, target));
            assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND,
                    missing.getErrorCode());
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
            // 2026-11-28：云盘点来源的 topic/消费组同样带承载坐标（与队列同一套语义），
            // 否则位置只回答「登记在哪个 Nacos 实例」，答不出「落在哪个云实例」。
            assertEquals("aliyun", topicFirst.getSafeAttributes().get("carrierProvider"));
            assertEquals("rocket-case", topicFirst.getSafeAttributes().get("carrierInstanceId"));
            assertEquals("cn-test", topicFirst.getSafeAttributes().get("carrierRegionId"));
            assertEquals("rocket-case",
                    groupsByName.get("cg-mix_trade_flow_2023_01").getSafeAttributes().get("carrierInstanceId"));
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


    // ──── InfrastructureRabbitMqResourceScannerTest ────

    static class InfrastructureRabbitMqResourceScannerTest {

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

            // 2026-11-28：未装配云名单时，TDMQ 不再是「强制 DISABLED」——路由回落标准
            // management 分支（替身返回空队列），只留实例行、批次 SUCCESS；关键是**不臆造队列**。
            assertEquals(InfrastructureScanStatus.SUCCESS, deep.getStatus());
            assertNull(deep.getErrorCode());
            assertEquals(1, deep.getResources().size());
            assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                    "mse-rabbit", null);
            verify(dataPlane, never()).listQueues(anyString(), anyString(), anyString(),
                    any(char[].class), anyInt());
            verify(dataPlane, never()).listExchanges(anyString(), anyString(), anyString(),
                    any(char[].class), anyInt());
        }

        @Test
        void tdmqInstanceIdComesFromHostHeadNotRegistryInstance() {
            // 生产实证的两种主机：带地域后缀 / 不带
            assertEquals("amqp-5xbxzjrj", InfrastructureRabbitMqResourceScanner.tdmqInstanceId(
                    "amqp-5xbxzjrj-sh-j23x50ee-02k7bjq1-d.amqp.tencenttdmq.com"));
            assertEquals("amqp-zpqokqwp", InfrastructureRabbitMqResourceScanner.tdmqInstanceId(
                    "amqp-zpqokqwp-sh-j23x50ee-02k7bjq1-d.amqp.tencenttdmq.com"));
            // 负样本：非 amqp-* / 无段 / 空
            assertNull(InfrastructureRabbitMqResourceScanner.tdmqInstanceId(
                    "rabbit.example.invalid"));
            assertNull(InfrastructureRabbitMqResourceScanner.tdmqInstanceId("amqp-bare"));
            assertNull(InfrastructureRabbitMqResourceScanner.tdmqInstanceId(null));
        }

        @Test
        void carrierRegionComesFromHostNotRegistryRegion() {
            // 登记地域常是 cn-test/on-premise；云实例真实地域在主机里，取错会让位置更假。
            assertEquals("cn-shanghai", InfrastructureRabbitMqResourceScanner.cloudRegionFromHost(
                    "amqp-cn-zvp2ct6pk004.mq-amqp.cn-shanghai-867405-a-internal.aliyuncs.com"));
            assertEquals("cn-hangzhou", InfrastructureRabbitMqResourceScanner.cloudRegionFromHost(
                    "amqp-cn-abc123.mq-amqp.cn-hangzhou-111111-a-internal.aliyuncs.com"));
            // 腾讯 TDMQ 只有 sh 缩写，无 cn- 段 → cloudRegionFromHost 不认（由 tencentRegionFromHost 换算）
            assertNull(InfrastructureRabbitMqResourceScanner.cloudRegionFromHost(
                    "amqp-zpqokqwp-sh-j23x50ee-02k7bjq1-d.amqp.tencenttdmq.com"));
            assertNull(InfrastructureRabbitMqResourceScanner.cloudRegionFromHost("rabbit.example.invalid"));
            assertNull(InfrastructureRabbitMqResourceScanner.cloudRegionFromHost(null));
        }

        /**
         * 2026-11-28 生产实证：腾讯 OpenAPI 不认短码 {@code sh}（回 InvalidParameterValue），
         * 也不认登记地域 {@code cn-shanghai}（阿里云口径，回 X-TC-Region invalid）。
         * 主机短码必须换算成 {@code ap-shanghai}，否则专享版 RabbitMQ 队列恒 0。
         */
        @Test
        void tencentRegionIsMappedFromHostShortCode() {
            assertEquals("ap-shanghai", InfrastructureRabbitMqResourceScanner.tencentRegionFromHost(
                    "amqp-5xbxzjrj-sh-j23x50ee-02k7bjq1-d.amqp.tencenttdmq.com"));
            assertEquals("ap-shanghai", InfrastructureRabbitMqResourceScanner.tencentRegionFromHost(
                    "amqps-zpqokqwp-sh-x.amqp.tencenttdmq.com"));
            assertEquals("ap-guangzhou", InfrastructureRabbitMqResourceScanner.tencentRegionFromHost(
                    "amqp-abcdefgh-gz-x.amqp.tencenttdmq.com"));
            // 阿里云 AMQP 主机不归此函数管（由 cloudRegionFromHost 处理）；未知短码/畸形 → null（不猜）
            assertNull(InfrastructureRabbitMqResourceScanner.tencentRegionFromHost(
                    "amqp-cn-zvp2ct6pk004.mq-amqp.cn-shanghai-867405-a-internal.aliyuncs.com"));
            assertNull(InfrastructureRabbitMqResourceScanner.tencentRegionFromHost("amqp-abcdefgh-zz-x.amqp.tencenttdmq.com"));
            assertNull(InfrastructureRabbitMqResourceScanner.tencentRegionFromHost("amqp-bare"));
            assertNull(InfrastructureRabbitMqResourceScanner.tencentRegionFromHost(null));
        }

        @Test
        void cloudRegionForCallPrefersHostOverRegistryRegion() {
            // 阿里云：主机 cn-shanghai 优先于登记 cn-test
            assertEquals("cn-shanghai", InfrastructureRabbitMqResourceScanner.cloudRegionForCall("cn-test",
                    "amqp-cn-zvp2ct6pk004.mq-amqp.cn-shanghai-867405-a-internal.aliyuncs.com"));
            // 腾讯：主机 sh → ap-shanghai（优先于登记 cn-shanghai）
            assertEquals("ap-shanghai", InfrastructureRabbitMqResourceScanner.cloudRegionForCall("cn-shanghai",
                    "amqp-5xbxzjrj-sh-j23x50ee-02k7bjq1-d.amqp.tencenttdmq.com"));
            // 主机推导不出时退回登记地域（不静默丢成空）
            assertEquals("cn-shanghai", InfrastructureRabbitMqResourceScanner.cloudRegionForCall("cn-shanghai",
                    "rabbit.example.invalid"));
        }

        /**
         * 2026-11-28：TDMQ 主机**不再整段让位**。旧实现这里恒 SOURCE_DISABLED、目录 QUEUE=0；
         * 云名单返回队列名后必须成为 QUEUE 行、批次 SUCCESS，且仍不触碰 management HTTP 面。
         */
        @Test
        void nacosDeepScanTdmqEnumeratesQueuesThroughCloudInventory() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            RabbitMqCatalogDataPlane dataPlane = mock(RabbitMqCatalogDataPlane.class);
            io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory cloudInventory =
                    mock(io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory.class);
            // 云实例 id 必须来自主机首段（amqp-zpqokqwp），不是登记实例 mse-*；
            // region 必须是主机短码换算的 ap-shanghai（登记地域 cn-shanghai 对腾讯 API 非法）。
            // 入参四项都钉死：环境随 source、实例取自主机首段、vhost 透传、region 由主机推导——防未来静默漂移。
            // source(provider) 的默认环境是 dev（见 source() 构造），不是 uat。
            when(cloudInventory.listQueues(eq("dev"), eq("ap-shanghai"), eq("amqp-zpqokqwp"), eq("/")))
                    .thenReturn(Arrays.asList("order-created", "order-paid"));
            InfrastructureSource source = source(InfrastructureProviderType.NACOS);
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
                Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
                Map<String, String> safe = new LinkedHashMap<>();
                safe.put("host", "amqp-zpqokqwp-sh-j23x50ee-02k7bjq1-d.amqp.tencenttdmq.com");
                safe.put("port", "5672");
                safe.put("ssl", "false");
                safe.put("username", "dm");
                safe.put("virtualHost", "/");
                Map<String, String> secrets = new LinkedHashMap<>();
                secrets.put("password", "synthetic");
                return callback.apply(new ResolvedInfrastructureConnection(
                        source.getConnectionLocator(), "TDMQ", "amqp.tdmq:5672",
                        "dm", SecretState.AVAILABLE, "SUCCESS", null,
                        safe, secrets, Collections.emptyMap()));
            });
            org.springframework.beans.factory.support.DefaultListableBeanFactory factory =
                    new org.springframework.beans.factory.support.DefaultListableBeanFactory();
            // 路由按 hosts() 声明：该 stub 只认 TDMQ 主机
            when(cloudInventory.supports(anyString())).thenAnswer(inv ->
                    inv.getArgument(0, String.class).contains(".amqp.tencenttdmq.com"));
            factory.registerSingleton("infraCloudQueueTestStub", cloudInventory);
            InfrastructureRabbitMqResourceScanner scanner = new InfrastructureRabbitMqResourceScanner(
                    gateway, policy(), resolver, dataPlane, new InfrastructureModuleProperties(),
                    factory.getBeanProvider(io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory.class));

            InfrastructureScanBatch deep = scanner.scan(source,
                    new LinkedHashSet<>(Collections.singletonList(InfrastructureResourceType.QUEUE)));

            assertEquals(InfrastructureScanStatus.SUCCESS, deep.getStatus());
            assertEquals(3, deep.getResources().size());
            assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                    "mse-rabbit", null);
            assertResource(deep.getResources().get(1), InfrastructureResourceType.QUEUE,
                    "order-created", null);
            assertResource(deep.getResources().get(2), InfrastructureResourceType.QUEUE,
                    "order-paid", null);
            verify(dataPlane, never()).listQueues(anyString(), anyString(), anyString(),
                    any(char[].class), anyInt());
        }

        /**
         * 2026-11-28：阿里云 AMQP（{@code .mq-amqp.……aliyuncs.com}）同样是云托管、无 15672。
         * 生产实测云 API 能列真实队列（area_news_content_queue 等），此处验证这条路径
         * 把队列变成 QUEUE 行，且云实例 id 取主机首段、不碰 management HTTP。
         */
        @Test
        void nacosDeepScanAliyunAmqpEnumeratesQueuesThroughCloudInventory() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            RabbitMqCatalogDataPlane dataPlane = mock(RabbitMqCatalogDataPlane.class);
            io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory cloudInventory =
                    mock(io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory.class);
            when(cloudInventory.supports(anyString())).thenAnswer(inv ->
                    inv.getArgument(0, String.class).contains(".mq-amqp."));
            // 深扫只对有 connectionLocator 的源生效（ALIYUN 盘点源不带 locator），
            // 故用 NACOS 源 + 阿里云 AMQP 主机来验证「云托管 host → 云 API 列队列」这一段。
            when(cloudInventory.listQueues(anyString(), anyString(), anyString(), any()))
                    .thenReturn(Arrays.asList("area_news_content_queue", "blockuser"));
            InfrastructureSource source = source(InfrastructureProviderType.NACOS);
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
                Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
                Map<String, String> safe = new LinkedHashMap<>();
                safe.put("host", "amqp-cn-zvp2ct6pk004.mq-amqp.cn-shanghai-867405-a-internal.aliyuncs.com");
                safe.put("port", "5672");
                safe.put("ssl", "false");
                safe.put("username", "MjphbXFwLWNuLXp2cDJjdDZwazAwNDpMVEFJNQ==");
                Map<String, String> secrets = new LinkedHashMap<>();
                secrets.put("password", "synthetic");
                return callback.apply(new ResolvedInfrastructureConnection(
                        source.getConnectionLocator(), "AMQP", "amqp.mq-amqp:5672",
                        "amqp", SecretState.AVAILABLE, "SUCCESS", null,
                        safe, secrets, Collections.emptyMap()));
            });
            org.springframework.beans.factory.support.DefaultListableBeanFactory factory =
                    new org.springframework.beans.factory.support.DefaultListableBeanFactory();
            factory.registerSingleton("infraAmqpQueueTestStub", cloudInventory);
            InfrastructureRabbitMqResourceScanner scanner = new InfrastructureRabbitMqResourceScanner(
                    gateway, policy(), resolver, dataPlane, new InfrastructureModuleProperties(),
                    factory.getBeanProvider(io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory.class));

            InfrastructureScanBatch batch = scanner.scan(source,
                    new LinkedHashSet<>(Collections.singletonList(InfrastructureResourceType.QUEUE)));

            assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus(), "云队列非空 → SUCCESS");
            assertTrue(batch.getResources().stream().anyMatch(r ->
                            r.getResourceType() == InfrastructureResourceType.QUEUE
                                    && "area_news_content_queue".equals(r.getResourceName())),
                    "生产实测队列名必须成为 QUEUE 行");
            // 承载坐标：目录行 provider/instance 是登记侧（Nacos），真正承载队列的云实例另记
            // carrier* 键——否则「位置」会指向配置中心而非 MQ 实例，元数据归属是错的。
            io.github.dengmeiluan.infra.catalog.ScannedInfrastructureResource queueRow =
                    batch.getResources().stream()
                            .filter(r -> r.getResourceType() == InfrastructureResourceType.QUEUE
                                    && "area_news_content_queue".equals(r.getResourceName()))
                            .findFirst().orElseThrow(AssertionError::new);
            assertEquals("aliyun", queueRow.getSafeAttributes().get("carrierProvider"));
            assertEquals("amqp-cn-zvp2ct6pk004", queueRow.getSafeAttributes().get("carrierInstanceId"));
            assertEquals("cn-shanghai", queueRow.getSafeAttributes().get("carrierRegionId"));
            verify(dataPlane, never()).listQueues(anyString(), anyString(), anyString(),
                    any(char[].class), anyInt());
        }

        /** 2026-11-29：阿里云云托管 NACOS 源的 EXCHANGE 深扫——ListExchanges 结果带 carrier 入库。 */
        @Test
        void nacosDeepScanAliyunAmqpEnumeratesExchangesThroughCloudInventory() {
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            RabbitMqCatalogDataPlane dataPlane = mock(RabbitMqCatalogDataPlane.class);
            RabbitMqCloudQueueInventory cloudInventory = mock(RabbitMqCloudQueueInventory.class);
            when(cloudInventory.supports(anyString())).thenAnswer(inv ->
                    inv.getArgument(0, String.class).contains(".mq-amqp."));
            when(cloudInventory.listExchanges(anyString(), anyString(), anyString(), any()))
                    .thenReturn(Arrays.asList("bond_deal_data_exchange", "amq.direct"));
            InfrastructureSource source = source(InfrastructureProviderType.NACOS);
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
                Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
                Map<String, String> safe = new LinkedHashMap<>();
                safe.put("host", "amqp-cn-zvp2ct6pk004.mq-amqp.cn-shanghai-867405-a-internal.aliyuncs.com");
                safe.put("port", "5672");
                safe.put("ssl", "false");
                safe.put("username", "MjphbXFwLWNuLXp2cDJjdDZwazAwNDpMVEFJNQ==");
                Map<String, String> secrets = new LinkedHashMap<>();
                secrets.put("password", "synthetic");
                return callback.apply(new ResolvedInfrastructureConnection(
                        source.getConnectionLocator(), "AMQP", "amqp.mq-amqp:5672",
                        "amqp", SecretState.AVAILABLE, "SUCCESS", null,
                        safe, secrets, Collections.emptyMap()));
            });
            org.springframework.beans.factory.support.DefaultListableBeanFactory factory =
                    new org.springframework.beans.factory.support.DefaultListableBeanFactory();
            factory.registerSingleton("infraAmqpExchangeTestStub", cloudInventory);
            InfrastructureRabbitMqResourceScanner scanner = new InfrastructureRabbitMqResourceScanner(
                    new RecordingGateway(), policy(), resolver, dataPlane,
                    new InfrastructureModuleProperties(),
                    factory.getBeanProvider(RabbitMqCloudQueueInventory.class));

            InfrastructureScanBatch batch = scanner.scan(source,
                    new LinkedHashSet<>(Collections.singletonList(InfrastructureResourceType.EXCHANGE)));

            assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus(), "云交换机非空 → SUCCESS");
            ScannedInfrastructureResource exchangeRow = batch.getResources().stream()
                    .filter(r -> r.getResourceType() == InfrastructureResourceType.EXCHANGE
                            && "bond_deal_data_exchange".equals(r.getResourceName()))
                    .findFirst().orElseThrow(AssertionError::new);
            assertEquals("aliyun", exchangeRow.getSafeAttributes().get("carrierProvider"));
            assertEquals("amqp-cn-zvp2ct6pk004", exchangeRow.getSafeAttributes().get("carrierInstanceId"));
            assertEquals("cn-shanghai", exchangeRow.getSafeAttributes().get("carrierRegionId"));
            verify(cloudInventory, never()).listQueues(anyString(), anyString(), anyString(), any());
            verify(dataPlane, never()).listQueues(anyString(), anyString(), anyString(),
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

            // 2026-11-28 语义变更：QUEUE 改走云名单（该测试实例 amqp-case 非已知云 MQ id →
            // PARTIAL，仍不臆造队列）；EXCHANGE 云侧无读接口 → 成功但如实缺席。
            InfrastructureScanBatch queueDeep = scanner.scan(source,
                    Collections.singleton(InfrastructureResourceType.QUEUE));
            assertEquals(InfrastructureScanStatus.PARTIAL, queueDeep.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, queueDeep.getErrorCode());
            assertEquals(1, queueDeep.getResources().size());
            assertResource(queueDeep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                    "amqp-case", null);

            InfrastructureScanBatch exchangeDeep = scanner.scan(source,
                    Collections.singleton(InfrastructureResourceType.EXCHANGE));
            assertEquals(InfrastructureScanStatus.SUCCESS, exchangeDeep.getStatus());
            assertEquals(1, exchangeDeep.getResources().size(), "只有实例行，不臆造交换机");
            assertEquals(0, gateway.totalCalls());
        }

        /**
         * 2026-11-28：云盘点来源（ALIYUN provider）的 QUEUE 深扫改走云名单——此前恒
         * SOURCE_DISABLED，导致「登记了阿里云盘点来源」时队列永远入不了库。
         */
        @Test
        void aliyunInventorySourceEnumeratesQueuesThroughCloudInventory() {
            RecordingGateway gateway = new RecordingGateway();
            RabbitMqCloudQueueInventory inventory = mock(RabbitMqCloudQueueInventory.class);
            // 云盘点来源的 instanceId 本身就是云实例 id
            when(inventory.supports(anyString())).thenAnswer(inv ->
                    inv.getArgument(0, String.class).startsWith("amqp-cn-"));
            when(inventory.listQueues(anyString(), anyString(), anyString(), any()))
                    .thenReturn(Arrays.asList("order.created", "order.paid"));
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
            // 云盘点来源：instanceId 就是云实例 id（不是连接登记实例）
            InfrastructureSource probe = InfrastructureSource.builder()
                    .providerType(InfrastructureProviderType.ALIYUN)
                    .environment("uat").regionId("cn-shanghai")
                    .productType(InfrastructureProductType.RABBITMQ)
                    .registrationAlias("aliyun-uat")
                    .instanceId("amqp-cn-zvp2ct6pk004")
                    .instanceName("amqp-cn-zvp2ct6pk004")
                    .safeAttributes(source.getSafeAttributes())
                    .build();
            InfrastructureSource inventorySource = copy(probe,
                    new InfrastructureResourceKeyFactory().sourceKey(probe),
                    source.getSafeAttributes());
            org.springframework.beans.factory.support.DefaultListableBeanFactory factory =
                    new org.springframework.beans.factory.support.DefaultListableBeanFactory();
            factory.registerSingleton("infraAmqpInventoryStub", inventory);
            InfrastructureRabbitMqResourceScanner scanner = new InfrastructureRabbitMqResourceScanner(
                    gateway, policy(), mock(InfrastructureConnectionResolver.class),
                    mock(RabbitMqCatalogDataPlane.class),
                    new InfrastructureModuleProperties(),
                    factory.getBeanProvider(RabbitMqCloudQueueInventory.class));

            InfrastructureScanBatch batch = scanner.scan(inventorySource,
                    new LinkedHashSet<>(Collections.singletonList(InfrastructureResourceType.QUEUE)));

            assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus(), "云名单非空 → SUCCESS");
            ScannedInfrastructureResource queue = batch.getResources().stream()
                    .filter(r -> r.getResourceType() == InfrastructureResourceType.QUEUE
                            && "order.created".equals(r.getResourceName()))
                    .findFirst().orElseThrow(AssertionError::new);
            assertEquals("aliyun", queue.getSafeAttributes().get("carrierProvider"));
            assertEquals("amqp-cn-zvp2ct6pk004", queue.getSafeAttributes().get("carrierInstanceId"));
            assertEquals("cn-shanghai", queue.getSafeAttributes().get("carrierRegionId"));
            // 云盘点路径不触任何 RabbitMQ 管理 HTTP
            assertEquals(0, gateway.totalCalls());
        }

        /** 2026-11-29：阿里云 {@code ListExchanges} 是官方只读接口——交换机名单可入库并带 carrier 坐标。 */
        @Test
        void aliyunInventorySourceEnumeratesExchangesThroughCloudInventory() {
            RabbitMqCloudQueueInventory inventory = mock(RabbitMqCloudQueueInventory.class);
            when(inventory.supports(anyString())).thenReturn(true);
            when(inventory.listExchanges(anyString(), anyString(), anyString(), any()))
                    .thenReturn(Arrays.asList("order.exchange", "dlx.exchange"));
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
            InfrastructureSource probe = InfrastructureSource.builder()
                    .providerType(InfrastructureProviderType.ALIYUN)
                    .environment("uat").regionId("cn-shanghai")
                    .productType(InfrastructureProductType.RABBITMQ)
                    .registrationAlias("aliyun-uat")
                    .instanceId("amqp-cn-zvp2ct6pk004")
                    .instanceName("amqp-cn-zvp2ct6pk004")
                    .safeAttributes(source.getSafeAttributes())
                    .build();
            InfrastructureSource inventorySource = copy(probe,
                    new InfrastructureResourceKeyFactory().sourceKey(probe),
                    source.getSafeAttributes());
            org.springframework.beans.factory.support.DefaultListableBeanFactory factory =
                    new org.springframework.beans.factory.support.DefaultListableBeanFactory();
            factory.registerSingleton("infraAmqpInventoryStub", inventory);
            InfrastructureRabbitMqResourceScanner scanner = new InfrastructureRabbitMqResourceScanner(
                    new RecordingGateway(), policy(), mock(InfrastructureConnectionResolver.class),
                    mock(RabbitMqCatalogDataPlane.class),
                    new InfrastructureModuleProperties(),
                    factory.getBeanProvider(RabbitMqCloudQueueInventory.class));

            InfrastructureScanBatch batch = scanner.scan(inventorySource,
                    new LinkedHashSet<>(Collections.singletonList(InfrastructureResourceType.EXCHANGE)));

            assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus(), "交换机名单非空 → SUCCESS");
            ScannedInfrastructureResource exchange = batch.getResources().stream()
                    .filter(r -> r.getResourceType() == InfrastructureResourceType.EXCHANGE
                            && "order.exchange".equals(r.getResourceName()))
                    .findFirst().orElseThrow(AssertionError::new);
            assertEquals("aliyun", exchange.getSafeAttributes().get("carrierProvider"));
            assertEquals("amqp-cn-zvp2ct6pk004", exchange.getSafeAttributes().get("carrierInstanceId"));
            assertEquals("cn-shanghai", exchange.getSafeAttributes().get("carrierRegionId"));
        }

        /** 只要求 EXCHANGE：云 OpenAPI 无交换机读接口 → 成功但如实缺席（不臆造、不报错）。 */
        @Test
        void aliyunInventorySourceReportsExchangeAbsenceAsSuccess() {
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
            InfrastructureRabbitMqResourceScanner scanner = scanner(new RecordingGateway(), policy());

            InfrastructureScanBatch batch = scanner.scan(source,
                    Collections.singleton(InfrastructureResourceType.EXCHANGE));

            assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
            assertEquals(1, batch.getResources().size(), "只有实例行，不臆造交换机");
        }

        /** 云实例 id 不是已知云 MQ 形态（如 mse-* 误配为 ALIYUN）→ PARTIAL，不静默成功。 */
        @Test
        void aliyunInventorySourceWithNonCloudInstanceFailsPartial() {
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
            InfrastructureRabbitMqResourceScanner scanner = scanner(new RecordingGateway(), policy());

            InfrastructureScanBatch batch = scanner.scan(source,
                    Collections.singleton(InfrastructureResourceType.QUEUE));

            assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, batch.getErrorCode());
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

}

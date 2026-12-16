package io.github.dengmeiluan.infra.provider;

import com.aliyun.teaopenapi.models.Config;
import com.aliyun.tea.TeaException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import io.github.dengmeiluan.infra.security.InfrastructureAliyunCredentialProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import io.github.dengmeiluan.testing.LogCapture;

import java.net.SocketTimeoutException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultInfrastructureAliyunCloudInventoryGatewayTest {

    private InfrastructureModuleProperties properties;
    private RecordingCredentialProvider credentialProvider;
    private RecordingFactory factory;
    private DefaultInfrastructureAliyunCloudInventoryGateway gateway;

    @BeforeEach
    void setUp() {
        properties = new InfrastructureModuleProperties();
        properties.setPageSize(2);
        properties.setRequestTimeoutSeconds(7);
        properties.getResourceCatalog().setEnabled(true);
        properties.getResourceCatalog().setAliyunRegions(
                Collections.singletonList("cn-hangzhou"));
        properties.getResourceCatalog().setMaxResourcesPerSource(5);
        credentialProvider = new RecordingCredentialProvider();
        factory = new RecordingFactory();
        gateway = new DefaultInfrastructureAliyunCloudInventoryGateway(
                properties, credentialProvider, factory);
    }

    @Test
    void isolatesClientsForIdenticalProductAndRegionAcrossCredentialDomains() {
        gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.KAFKA);
        gateway.listInstances("prod", "cn-hangzhou", InfrastructureProductType.KAFKA);

        assertEquals(Arrays.asList(
                AliyunCredentialDomain.TEST, AliyunCredentialDomain.PROD),
                credentialProvider.createdDomains);
        assertEquals(2, factory.createdClients.get());
    }

    @Test
    void rejectsInvalidEnvironmentBeforeCredentialOrClientCreation() {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> gateway.listInstances(
                        "production", "cn-hangzhou", InfrastructureProductType.RDS));

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                exception.getErrorCode());
        assertTrue(credentialProvider.createdDomains.isEmpty());
        assertEquals(0, factory.createdClients.get());
    }

    @Test
    void configuredRegionsUseCanonicalMembership() {
        properties.getResourceCatalog().setAliyunRegions(
                Collections.singletonList(" CN-HANGZHOU "));

        List<CloudInfrastructureInstance> result = assertDoesNotThrow(
                () -> gateway.listInstances("uat",
                        "cn-hangzhou", InfrastructureProductType.KAFKA));

        assertTrue(result.isEmpty());
        assertEquals(1, factory.kafkaInstanceCalls.get());
        assertEquals("cn-hangzhou",
                factory.kafkaInstanceRequests.get(0).getRegionId());
    }

    @Test
    void paginatesRdsAndMapsOnlyTypedSafeModel() {
        factory.rdsPages.add(page(1, 2, Arrays.asList(
                rawInstance("rds-1", "Primary", "RUNNING", "8.0", "rds.mysql.s1",
                        attrs("engine", "MYSQL"))), 2));
        factory.rdsPages.add(page(2, 1, Collections.singletonList(
                rawInstance("rds-2", "Replica", "STOPPED", "5.7", "rds.mysql.s1",
                        attrs("engine", "MYSQL"))), 2));

        List<CloudInfrastructureInstance> result = gateway.listInstances("uat",
                "cn-hangzhou", InfrastructureProductType.RDS);

        assertEquals(Arrays.asList("rds-1", "rds-2"), ids(result));
        assertEquals(Arrays.asList(1, 2), factory.rdsRequestsPageNumbers());
        assertEquals("RUNNING", result.get(0).getStatus());
        assertEquals("8.0", result.get(0).getVersion());
        assertEquals("rds.mysql.s1", result.get(0).getSpecification());
        assertFalse(result.get(0).getClass().getName().startsWith("com.aliyun."));
    }

    @Test
    void rejectsRepeatedPageBeforeAnUnboundedLoop() {
        factory.rdsPages.add(page(1, 1, Collections.singletonList(
                rawInstance("rds-1", "Primary", "RUNNING", "8.0", "rds.mysql.s1",
                        attrs("engine", "MYSQL"))), 2));
        factory.rdsPages.add(page(2, 1, Collections.singletonList(
                rawInstance("rds-1", "Primary", "RUNNING", "8.0", "rds.mysql.s1",
                        attrs("engine", "MYSQL"))), 2));

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.RDS));

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                exception.getErrorCode());
        assertEquals(2, factory.rdsCalls.get());
    }

    @Test
    void rejectsReorderedAndPartiallyOverlappingInstancePages() {
        DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance first = rawInstance(
                "rds-1", "First", "RUNNING", "8.0", "rds.mysql.s1",
                attrs("engine", "MYSQL"));
        DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance second = rawInstance(
                "rds-2", "Second", "RUNNING", "8.0", "rds.mysql.s1",
                attrs("engine", "MYSQL"));
        DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance third = rawInstance(
                "rds-3", "Third", "RUNNING", "8.0", "rds.mysql.s1",
                attrs("engine", "MYSQL"));

        assertAll(
                () -> assertRdsListPartial(
                        page(1, 2, Arrays.asList(first, second), 4),
                        page(2, 2, Arrays.asList(second, first), 4)),
                () -> assertRdsListPartial(
                        page(1, 2, Arrays.asList(first, second), 4),
                        page(2, 2, Arrays.asList(second, third), 4)));
    }

    @Test
    void rejectsNullBlankAndOverlappingNamedIdentitiesAcrossPages() {
        DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource first =
                rawNamed("orders", Collections.emptyMap());
        DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource second =
                rawNamed("payments", Collections.emptyMap());
        DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource third =
                rawNamed("settlement", Collections.emptyMap());

        assertAll(
                () -> assertKafkaTopicListPartial(page(
                        1, 1, Collections.singletonList(
                                rawNamed(null, Collections.emptyMap())), 1)),
                () -> assertKafkaTopicListPartial(page(
                        1, 1, Collections.singletonList(
                                rawNamed("   ", Collections.emptyMap())), 1)),
                () -> assertKafkaTopicListPartial(
                        page(1, 2, Arrays.asList(first, second), 4),
                        page(2, 2, Arrays.asList(second, third), 4)));
    }

    @Test
    void enforcesTotalItemCapBeforeDownloadingAnOversizedInventory() {
        factory.rdsPages.add(page(1, 2, Collections.singletonList(
                rawInstance("rds-1", "Primary", "RUNNING", "8.0", "rds.mysql.s1",
                        attrs("engine", "MYSQL"))), 6));

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.RDS));

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                exception.getErrorCode());
        assertEquals(1, factory.rdsCalls.get());
    }

    @Test
    void stopsBeforeRequestingPageBeyondFixedMaximum() {
        properties.setPageSize(1);
        properties.getResourceCatalog().setMaxResourcesPerSource(10_000);
        for (int pageNumber = 1; pageNumber <= 100; pageNumber++) {
            factory.rdsPages.add(page(pageNumber, 1, Collections.singletonList(
                    rawInstance("rds-" + pageNumber, "RDS " + pageNumber,
                            "RUNNING", "8.0", "rds.mysql.s1",
                            attrs("engine", "MYSQL"))), 101));
        }

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> gateway.listInstances("uat",
                        "cn-hangzhou", InfrastructureProductType.RDS));

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                exception.getErrorCode());
        assertEquals(100, factory.rdsCalls.get());
        assertEquals(100, factory.rdsRequests.size());
    }

    @Test
    void exactFindUsesOneFilteredRequestAndNeverUsesGatewayListMethod() {
        factory.rdsPages.add(page(1, 1, Collections.singletonList(
                rawInstance("rds-1", "Primary", "RUNNING", "8.0", "rds.mysql.s1",
                        attrs("engine", "MYSQL"))), 1));

        Optional<CloudInfrastructureInstance> result = gateway.findInstance("uat",
                "cn-hangzhou", InfrastructureProductType.RDS, "rds-1");

        assertTrue(result.isPresent());
        assertEquals("rds-1", result.get().getInstanceId());
        assertEquals(1, factory.rdsCalls.get());
        assertEquals("rds-1", factory.rdsRequests.get(0).getInstanceId());
        assertEquals(1, factory.rdsRequests.get(0).getPageSize());
        assertEquals(1, factory.rdsRequests.get(0).getPageNumber());
    }

    @Test
    void exactKafkaAndRocketNamedLookupsCarryTheTypedIdentityFilter() {
        factory.kafkaTopicPages.add(page(1, 1, Collections.singletonList(
                rawNamed("orders", attrs("partitionCount", "3", "replicaCount", "2"))), 1));
        factory.kafkaConsumerPages.add(page(1, 1, Collections.singletonList(
                rawNamed("orders-group", attrs("state", "STABLE", "memberCount", "2",
                        "subscriptionCount", "1"))), 1));
        factory.rocketTopicPages.add(Collections.singletonList(
                rawNamed("payments", Collections.emptyMap())));
        factory.rocketGroupPages.add(Collections.singletonList(
                rawNamed("payments-group", Collections.emptyMap())));

        assertEquals("orders", gateway.findKafkaTopic("uat",
                "cn-hangzhou", "kafka-1", "orders").get().getName());
        assertEquals("orders-group", gateway.findKafkaConsumerGroup("uat",
                "cn-hangzhou", "kafka-1", "orders-group").get().getName());
        assertEquals("payments", gateway.findRocketMqTopic("uat",
                "cn-hangzhou", "rocket-1", "payments").get().getName());
        assertEquals("payments-group", gateway.findRocketMqConsumerGroup("uat",
                "cn-hangzhou", "rocket-1", "payments-group").get().getName());

        assertEquals("orders", factory.kafkaTopicRequests.get(0).getFilter());
        assertEquals("orders-group", factory.kafkaConsumerRequests.get(0).getFilter());
        assertEquals("payments", factory.rocketTopicRequests.get(0).getFilter());
        assertEquals("payments-group", factory.rocketGroupRequests.get(0).getFilter());
        assertEquals(1, factory.kafkaTopicRequests.get(0).getPageSize());
        assertEquals(1, factory.kafkaConsumerRequests.get(0).getPageSize());
    }

    @Test
    void exactKafkaInstanceRejectsExtraneousResponseWithoutUnfilteredListCall() {
        factory.kafkaInstances.add(rawInstance(
                "kafka-1", "Kafka", "RUNNING", "3.6", "standard",
                attrs("status", "RUNNING", "specification", "standard")));
        factory.kafkaInstances.add(rawInstance(
                "kafka-other", "Other", "RUNNING", "3.6", "standard",
                attrs("status", "RUNNING", "specification", "standard")));

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> gateway.findInstance("uat",
                        "cn-hangzhou", InfrastructureProductType.KAFKA, "kafka-1"));

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                exception.getErrorCode());
        assertEquals(1, factory.kafkaInstanceCalls.get());
        assertEquals(1, factory.kafkaInstanceRequests.size());
        assertEquals("kafka-1", factory.kafkaInstanceRequests.get(0).getInstanceId());
        assertEquals(1, factory.kafkaInstanceRequests.get(0).getPageSize());
    }

    @Test
    void exactRocketMqTopicRejectsExtraneousResponseWithoutUnfilteredListCall() {
        factory.rocketTopicPages.add(Arrays.asList(
                rawNamed("payments", Collections.emptyMap()),
                rawNamed("payments-other", Collections.emptyMap())));

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> gateway.findRocketMqTopic("uat",
                        "cn-hangzhou", "rocket-1", "payments"));

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                exception.getErrorCode());
        assertEquals(1, factory.rocketTopicCalls.get());
        assertEquals(1, factory.rocketTopicRequests.size());
        assertEquals("payments", factory.rocketTopicRequests.get(0).getFilter());
    }

    @Test
    void exactRocketMqGroupRejectsExtraneousResponseWithoutUnfilteredListCall() {
        factory.rocketGroupPages.add(Arrays.asList(
                rawNamed("payments-group", Collections.emptyMap()),
                rawNamed("payments-group-other", Collections.emptyMap())));

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> gateway.findRocketMqConsumerGroup("uat",
                        "cn-hangzhou", "rocket-1", "payments-group"));

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                exception.getErrorCode());
        assertEquals(1, factory.rocketGroupCalls.get());
        assertEquals(1, factory.rocketGroupRequests.size());
        assertEquals("payments-group", factory.rocketGroupRequests.get(0).getFilter());
    }

    @Test
    void unsupportedRocketMqInstanceFindFailsClosedWithoutCallingSdk() {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> gateway.findInstance("uat",
                        "cn-hangzhou", InfrastructureProductType.ROCKETMQ, "rocket-1"));

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                exception.getErrorCode());
        assertEquals(0, factory.rocketInstanceCalls.get());
    }

    @Test
    void exactLookupRejectsMultiIdentityDelimiterBeforeSdkCall() {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> gateway.findInstance("uat",
                        "cn-hangzhou", InfrastructureProductType.RDS,
                        "rds-1,rds-2"));

        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                exception.getErrorCode());
        assertEquals(0, factory.rdsCalls.get());
        assertEquals(0, factory.createdClients.get());
    }

    @Test
    void validatesExactRegionAndProductAllowlistBeforeAnyClientCreation() {
        assertThrows(InfrastructureCatalogException.class,
                () -> gateway.listInstances("uat", "cn-beijing", InfrastructureProductType.RDS));
        assertThrows(InfrastructureCatalogException.class,
                () -> gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.MYSQL));
        assertEquals(0, factory.createdClients.get());
    }

    @Test
    void cachesClientsPerProductAndRegionAndConvertsTimeoutToMilliseconds() {
        factory.rdsPages.add(page(1, 0, Collections.emptyList(), 0));
        factory.rdsPages.add(page(1, 0, Collections.emptyList(), 0));
        factory.kafkaInstances.add(rawInstance("kafka-1", "Kafka", "RUNNING", "3.6", "standard",
                attrs("status", "RUNNING", "specification", "standard")));

        gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.RDS);
        gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.RDS);
        gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.KAFKA);

        assertEquals(2, factory.createdClients.get());
        assertEquals(7000, factory.configs.get(0).getConnectTimeout());
        assertEquals(7000, factory.configs.get(0).getReadTimeout());
    }

    @Test
    void mapsTimeoutToSafeCatalogErrorWithoutRawException() {
        factory.rdsFailure = new SocketTimeoutException("access key and endpoint must not escape");

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.RDS));

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT,
                exception.getErrorCode());
        assertFalse(exception.getMessage().contains("access key"));
        assertFalse(exception.getMessage().contains("endpoint"));
    }

    @Test
    void logsOnlyValidatedRequestIdWithoutRawExceptionDetails() {
        TeaException safe = new TeaException();
        safe.setMessage("AccessKey and endpoint details must not escape");
        safe.setData(Collections.<String, Object>singletonMap(
                "RequestId", "request-123"));
        factory.rdsFailure = safe;

        try (LogCapture logs = LogCapture.of(DefaultInfrastructureAliyunCloudInventoryGateway.class)) {
            assertThrows(InfrastructureCatalogException.class,
                    () -> gateway.listInstances("uat",
                            "cn-hangzhou", InfrastructureProductType.RDS));

            TeaException unsafe = new TeaException();
            unsafe.setMessage("credential details must not escape");
            unsafe.setData(Collections.<String, Object>singletonMap(
                    "requestId", "bad\nrequest"));
            factory.rdsFailure = unsafe;
            assertThrows(InfrastructureCatalogException.class,
                    () -> gateway.listInstances("uat",
                            "cn-hangzhou", InfrastructureProductType.RDS));

            assertEquals(Arrays.asList(
                    "Aliyun inventory read failed method=describeDBInstances requestId=request-123",
                    "Aliyun inventory read failed method=describeDBInstances requestId=unavailable"),
                    logs.messages());
            assertTrue(logs.events().stream()
                    .allMatch(event -> event.getThrowableProxy() == null));
            assertTrue(logs.messages().stream()
                    .noneMatch(message -> message.contains("AccessKey")
                            || message.contains("credential")
                            || message.contains("endpoint")));
        }
    }

    @Test
    void sdkRequestBuildersUsePinnedTypedReadModels() {
        DefaultInfrastructureAliyunCloudInventoryGateway.InstanceRequest instance =
                new DefaultInfrastructureAliyunCloudInventoryGateway.InstanceRequest(
                        "cn-hangzhou", "instance-1", 3, 17);
        DefaultInfrastructureAliyunCloudInventoryGateway.NamedRequest named =
                new DefaultInfrastructureAliyunCloudInventoryGateway.NamedRequest(
                        "cn-hangzhou", "instance-1", "resource-1", 4, 19);

        com.aliyun.rds20140815.models.DescribeDBInstancesRequest rds =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                        .buildRdsRequest(instance);
        assertEquals("cn-hangzhou", rds.getRegionId());
        assertEquals("instance-1", rds.getDBInstanceId());
        assertEquals(3, rds.getPageNumber());
        assertEquals(17, rds.getPageSize());

        com.aliyun.polardb20170801.models.DescribeDBClustersRequest polar =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                        .buildPolarRequest(instance);
        assertEquals("cn-hangzhou", polar.getRegionId());
        assertEquals("instance-1", polar.getDBClusterIds());
        assertEquals(3, polar.getPageNumber());
        assertEquals(17, polar.getPageSize());

        com.aliyun.alikafka20190916.models.GetInstanceListRequest kafkaInstance =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                        .buildKafkaInstanceRequest(instance);
        assertEquals("cn-hangzhou", kafkaInstance.getRegionId());
        assertEquals(Collections.singletonList("instance-1"),
                kafkaInstance.getInstanceId());

        com.aliyun.alikafka20190916.models.GetTopicListRequest kafkaTopic =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                        .buildKafkaTopicRequest(named);
        assertEquals("cn-hangzhou", kafkaTopic.getRegionId());
        assertEquals("instance-1", kafkaTopic.getInstanceId());
        assertEquals("resource-1", kafkaTopic.getTopic());
        assertEquals("4", kafkaTopic.getCurrentPage());
        assertEquals("19", kafkaTopic.getPageSize());

        com.aliyun.alikafka20190916.models.GetConsumerListRequest kafkaConsumer =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                        .buildKafkaConsumerRequest(named);
        assertEquals("cn-hangzhou", kafkaConsumer.getRegionId());
        assertEquals("instance-1", kafkaConsumer.getInstanceId());
        assertEquals("resource-1", kafkaConsumer.getConsumerId());
        assertEquals(4, kafkaConsumer.getCurrentPage());
        assertEquals(19, kafkaConsumer.getPageSize());

        com.aliyun.ons20190214.models.OnsInstanceInServiceListRequest rocketInstance =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                        .buildRocketInstanceRequest(instance);
        assertEquals(Boolean.FALSE, rocketInstance.getNeedResourceInfo());
        com.aliyun.ons20190214.models.OnsTopicListRequest rocketTopic =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                        .buildRocketTopicRequest(named);
        assertEquals("instance-1", rocketTopic.getInstanceId());
        assertEquals("resource-1", rocketTopic.getTopic());
        com.aliyun.ons20190214.models.OnsGroupListRequest rocketGroup =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                        .buildRocketGroupRequest(named);
        assertEquals("instance-1", rocketGroup.getInstanceId());
        assertEquals("resource-1", rocketGroup.getGroupId());

        com.aliyun.elasticsearch20170613.models.ListInstanceRequest elasticsearch =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                        .buildElasticsearchRequest(instance);
        assertEquals("instance-1", elasticsearch.getInstanceId());
        assertEquals(3, elasticsearch.getPage());
        assertEquals(17, elasticsearch.getSize());

        com.aliyun.r_kvstore20150101.models.DescribeInstancesRequest redis =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                        .buildRedisRequest(instance);
        assertEquals("cn-hangzhou", redis.getRegionId());
        assertEquals("instance-1", redis.getInstanceIds());
        assertEquals(3, redis.getPageNumber());
        assertEquals(17, redis.getPageSize());
    }

    @Test
    void sdkConfigUsesCredentialChainWithoutInlineSecretsOrEndpoint() throws Exception {
        Config config = DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                .buildConfig(new RecordingCredentialProvider().create(
                                AliyunCredentialDomain.TEST),
                        "cn-hangzhou", 7);

        assertNotNull(config.getCredential());
        assertNull(config.getAccessKeyId());
        assertNull(config.getAccessKeySecret());
        assertNull(config.getSecurityToken());
        assertNull(config.getType());
        assertNull(config.getEndpoint());
        assertEquals("cn-hangzhou", config.getRegionId());
        assertEquals(7000, config.getConnectTimeout());
        assertEquals(7000, config.getReadTimeout());
    }

    @Test
    void sdkResponseMappersUsePinnedTypedModelsOffline() {
        DefaultInfrastructureAliyunCloudInventoryGateway.InstanceRequest instanceRequest =
                new DefaultInfrastructureAliyunCloudInventoryGateway.InstanceRequest(
                        "cn-hangzhou", null, 1, 10);
        DefaultInfrastructureAliyunCloudInventoryGateway.NamedRequest namedRequest =
                new DefaultInfrastructureAliyunCloudInventoryGateway.NamedRequest(
                        "cn-hangzhou", "instance-1", null, 1, 10);

        DefaultInfrastructureAliyunCloudInventoryGateway.Page<
                DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance> rds =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory.mapRds(
                        rdsSdkResponse(1), instanceRequest);
        assertEquals(1, rds.getTotal());
        assertEquals("rds-1", rds.getItems().get(0).getInstanceId());
        assertEquals("MYSQL", rds.getItems().get(0).getAttributes().get("engine"));
        assertEquals("8.0", rds.getItems().get(0).getVersion());

        DefaultInfrastructureAliyunCloudInventoryGateway.Page<
                DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance> polar =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory.mapPolar(
                        polarSdkResponse("MySQL", 1), instanceRequest);
        assertEquals("polar-1", polar.getItems().get(0).getInstanceId());
        assertEquals("8.0", polar.getItems().get(0).getVersion());
        assertEquals("polar.mysql.x4.large",
                polar.getItems().get(0).getSpecification());

        List<DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance> kafka =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                        .mapKafkaInstances(kafkaInstanceSdkResponse(
                                true, "kafka-request", 2, 5));
        assertEquals("kafka-1", kafka.get(0).getInstanceId());
        assertEquals("professional", kafka.get(0).getSpecification());

        DefaultInfrastructureAliyunCloudInventoryGateway.Page<
                DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource> kafkaTopic =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory.mapKafkaTopics(
                        kafkaTopicSdkResponse(true, "topic-request", 1), namedRequest);
        assertEquals("orders", kafkaTopic.getItems().get(0).getName());
        assertEquals("3", kafkaTopic.getItems().get(0)
                .getAttributes().get("partitionCount"));

        DefaultInfrastructureAliyunCloudInventoryGateway.Page<
                DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource> kafkaConsumer =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory.mapKafkaConsumers(
                        kafkaConsumerSdkResponse(true, "consumer-request", 1L),
                        namedRequest);
        assertEquals("orders-group", kafkaConsumer.getItems().get(0).getName());

        List<DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance> rocket =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory.mapRocketInstances(
                        rocketInstanceSdkResponse(5));
        assertEquals("rocket-1", rocket.get(0).getInstanceId());
        assertEquals("1", rocket.get(0).getSpecification());
        assertEquals("payments",
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                        .mapRocketTopics(rocketTopicSdkResponse()).get(0).getName());
        assertEquals("payments-group",
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                        .mapRocketGroups(rocketGroupSdkResponse()).get(0).getName());

        DefaultInfrastructureAliyunCloudInventoryGateway.Page<
                DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance> elasticsearch =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory.mapElasticsearch(
                        elasticsearchSdkResponse(1), instanceRequest);
        assertEquals("es-1", elasticsearch.getItems().get(0).getInstanceId());
        assertEquals("8.15.0", elasticsearch.getItems().get(0).getVersion());
        assertEquals("elasticsearch.sn2ne.large",
                elasticsearch.getItems().get(0).getSpecification());

        DefaultInfrastructureAliyunCloudInventoryGateway.Page<
                DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance> redis =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory.mapRedis(
                        redisSdkResponse(1), instanceRequest);
        assertEquals("redis-1", redis.getItems().get(0).getInstanceId());
        assertEquals("1024MB", redis.getItems().get(0)
                .getAttributes().get("capacity"));
    }

    @Test
    void polarDbEngineComesFromMySqlDbType() {
        assertPolarDbTypeMapping("MySQL", "MYSQL");
    }

    @Test
    void polarDbEngineComesFromPostgreSqlDbType() {
        assertPolarDbTypeMapping("PostgreSQL", "POSTGRESQL");
    }

    @Test
    void polarDbListPageSizeUsesOnlyDocumentedValues() {
        int[][] cases = {
                {1, 30}, {30, 30}, {31, 50},
                {50, 50}, {51, 100}, {100, 100}
        };
        for (int[] current : cases) {
            InfrastructureModuleProperties currentProperties = new InfrastructureModuleProperties();
            currentProperties.setPageSize(current[0]);
            currentProperties.getResourceCatalog().setEnabled(true);
            currentProperties.getResourceCatalog().setAliyunRegions(
                    Collections.singletonList("cn-hangzhou"));
            RecordingFactory currentFactory = new RecordingFactory();
            currentFactory.polarPages.add(page(
                    1, current[1], Collections.emptyList(), 0));

            new DefaultInfrastructureAliyunCloudInventoryGateway(
                    currentProperties, new RecordingCredentialProvider(), currentFactory)
                    .listInstances("uat", "cn-hangzhou",
                            InfrastructureProductType.POLARDB);

            assertEquals(current[1],
                    currentFactory.polarRequests.get(0).getPageSize());
        }
    }

    @Test
    void polarDbExactAndRedisPageSizesRespectProductContracts() {
        properties.setPageSize(100);
        factory.polarPages.add(page(1, 30, Collections.singletonList(
                rawInstance("polar-1", "PolarDB", "RUNNING", "8.0",
                        "polar.mysql.x4.large", attrs("engine", "MYSQL"))), 1));
        factory.redisPages.add(page(1, 50, Collections.emptyList(), 0));
        factory.redisPages.add(page(1, 1, Collections.singletonList(
                rawInstance("redis-1", "Redis", "RUNNING", "7.0",
                        "redis.master.small.default", attrs("capacity", "1024MB"))), 1));

        assertTrue(gateway.findInstance("uat",
                "cn-hangzhou", InfrastructureProductType.POLARDB, "polar-1").isPresent());
        gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.REDIS);
        assertTrue(gateway.findInstance("uat",
                "cn-hangzhou", InfrastructureProductType.REDIS, "redis-1").isPresent());

        assertEquals(30, factory.polarRequests.get(0).getPageSize());
        assertEquals(50, factory.redisRequests.get(0).getPageSize());
        assertEquals(1, factory.redisRequests.get(1).getPageSize());
    }

    @Test
    void kafkaViewStatusUsesClosedMappingWithoutLegacyFallback() {
        Object[][] cases = {
                {0, "CREATING"}, {1, "CREATING"}, {2, "RUNNING"},
                {3, "STOPPED"}, {4, "UNKNOWN"},
                {5, "UNAVAILABLE"}, {6, "UNAVAILABLE"},
                {7, "UPDATING"}, {8, "UPDATING"},
                {21, "UPDATING"}, {22, "UPDATING"},
                {23, "UNKNOWN"}, {24, "UNKNOWN"}, {30, "UPDATING"},
                {36, "FAILED"}, {101, "FAILED"},
                {102, "FAILED"}, {103, "FAILED"},
                {999, "UNKNOWN"}
        };
        for (Object[] current : cases) {
            assertEquals(current[1], kafkaStatus((Integer) current[0], 5),
                    "view status " + current[0]);
        }
    }

    @Test
    void kafkaLegacyStatusUsesClosedMappingOnlyWhenViewIsMissing() {
        Object[][] cases = {
                {0, "CREATING"}, {1, "CREATING"},
                {2, "CREATING"}, {3, "CREATING"},
                {5, "RUNNING"}, {6, "UPDATING"},
                {8, "UPDATING"}, {11, "UPDATING"},
                {30, "UPDATING"}, {10, "UNAVAILABLE"},
                {15, "UNAVAILABLE"}, {7, "UNKNOWN"},
                {9, "UNKNOWN"}, {999, "UNKNOWN"}, {null, "UNKNOWN"}
        };
        for (Object[] current : cases) {
            assertEquals(current[1], kafkaStatus(null, (Integer) current[0]),
                    "legacy status " + current[0]);
        }
    }

    @Test
    void rocketMqStatusUsesClosedMapping() {
        Object[][] cases = {
                {0, "CREATING"}, {2, "UNKNOWN"},
                {5, "RUNNING"}, {7, "UPDATING"},
                {999, "UNKNOWN"}, {null, "UNKNOWN"}
        };
        for (Object[] current : cases) {
            assertEquals(current[1], rocketStatus((Integer) current[0]),
                    "RocketMQ status " + current[0]);
        }
    }

    @Test
    void realSdkNullAndKafkaFailureResponsesUseFixedErrorsAndSafeRequestIds() {
        RealSdkResponseFactory responses = new RealSdkResponseFactory();
        DefaultInfrastructureAliyunCloudInventoryGateway realMapperGateway =
                new DefaultInfrastructureAliyunCloudInventoryGateway(
                        properties, new RecordingCredentialProvider(), responses);

        try (LogCapture logs = LogCapture.of(DefaultInfrastructureAliyunCloudInventoryGateway.class)) {
            responses.rdsResponse = null;
            assertFixedDiscoveryFailure(() -> realMapperGateway.listInstances("uat",
                    "cn-hangzhou", InfrastructureProductType.RDS));

            responses.rdsResponse =
                    new com.aliyun.rds20140815.models.DescribeDBInstancesResponse();
            assertFixedDiscoveryFailure(() -> realMapperGateway.listInstances("uat",
                    "cn-hangzhou", InfrastructureProductType.RDS));

            responses.kafkaResponse = kafkaInstanceSdkResponse(
                    false, "request-123", 2, 5);
            assertFixedDiscoveryFailure(() -> realMapperGateway.listInstances("uat",
                    "cn-hangzhou", InfrastructureProductType.KAFKA));

            responses.kafkaResponse = kafkaInstanceSdkResponse(
                    false, "bad\nrequest", 2, 5);
            assertFixedDiscoveryFailure(() -> realMapperGateway.listInstances("uat",
                    "cn-hangzhou", InfrastructureProductType.KAFKA));

            assertEquals(Arrays.asList(
                    "Aliyun inventory read failed method=describeDBInstances requestId=unavailable",
                    "Aliyun inventory read failed method=describeDBInstances requestId=unavailable",
                    "Aliyun inventory read failed method=getInstanceList requestId=request-123",
                    "Aliyun inventory read failed method=getInstanceList requestId=unavailable"),
                    logs.messages());
            assertTrue(logs.events().stream()
                    .allMatch(event -> event.getThrowableProxy() == null));
        }
    }

    @Test
    void missingTotalsFromRealSdkModelsFailClosedAsSourcePartial() {
        RealSdkResponseFactory responses = new RealSdkResponseFactory();
        responses.rdsResponse = rdsSdkResponse(null);
        responses.polarResponse = polarSdkResponse("MySQL", null);
        responses.kafkaTopicResponse = kafkaTopicSdkResponse(
                true, "topic-request", null);
        responses.kafkaConsumerResponse = kafkaConsumerSdkResponse(
                true, "consumer-request", null);
        responses.elasticsearchResponse = elasticsearchSdkResponse(null);
        responses.redisResponse = redisSdkResponse(null);
        DefaultInfrastructureAliyunCloudInventoryGateway realMapperGateway =
                new DefaultInfrastructureAliyunCloudInventoryGateway(
                        properties, new RecordingCredentialProvider(), responses);

        assertAll(
                () -> assertSourcePartial(() -> realMapperGateway.listInstances("uat",
                        "cn-hangzhou", InfrastructureProductType.RDS)),
                () -> assertSourcePartial(() -> realMapperGateway.listInstances("uat",
                        "cn-hangzhou", InfrastructureProductType.POLARDB)),
                () -> assertSourcePartial(() -> realMapperGateway.listKafkaTopics("uat",
                        "cn-hangzhou", "kafka-1")),
                () -> assertSourcePartial(() -> realMapperGateway
                        .listKafkaConsumerGroups("uat", "cn-hangzhou", "kafka-1")),
                () -> assertSourcePartial(() -> realMapperGateway.listInstances("uat",
                        "cn-hangzhou", InfrastructureProductType.ELASTICSEARCH)),
                () -> assertSourcePartial(() -> realMapperGateway.listInstances("uat",
                        "cn-hangzhou", InfrastructureProductType.REDIS)));
    }

    @Test
    void exactPagedLookupRequiresConsistentTotalItemsAndIdentity() {
        DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance target = rawInstance(
                "rds-1", "Primary", "RUNNING", "8.0", "rds.mysql.s1",
                attrs("engine", "MYSQL"));
        DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance other = rawInstance(
                "rds-other", "Other", "RUNNING", "8.0", "rds.mysql.s1",
                attrs("engine", "MYSQL"));

        assertFalse(findRdsWithPage(page(
                1, 1, Collections.emptyList(), 0)).isPresent());
        assertTrue(findRdsWithPage(page(
                1, 1, Collections.singletonList(target), 1)).isPresent());

        RealSdkResponseFactory missingTotal = new RealSdkResponseFactory();
        missingTotal.rdsResponse = rdsSdkResponse(null);
        DefaultInfrastructureAliyunCloudInventoryGateway missingTotalGateway =
                new DefaultInfrastructureAliyunCloudInventoryGateway(
                        properties, new RecordingCredentialProvider(), missingTotal);

        assertAll(
                () -> assertSourcePartial(() -> findRdsWithPage(page(
                        1, 1, Collections.emptyList(), 1))),
                () -> assertSourcePartial(() -> findRdsWithPage(page(
                        1, 1, Collections.singletonList(target), 0))),
                () -> assertSourcePartial(() -> findRdsWithPage(page(
                        1, 1, Collections.emptyList(), -1))),
                () -> assertSourcePartial(() -> findRdsWithPage(page(
                        1, 1, Arrays.asList(target, other), 2))),
                () -> assertSourcePartial(() -> findRdsWithPage(page(
                        1, 1, Collections.singletonList(null), 1))),
                () -> assertSourcePartial(() -> findRdsWithPage(page(
                        1, 1, Collections.singletonList(other), 1))),
                () -> assertSourcePartial(() -> missingTotalGateway.findInstance("uat",
                        "cn-hangzhou", InfrastructureProductType.RDS, "rds-1")));
    }

    @Test
    void rocketMq5PaginationWalksEveryPageAndDeduplicates() throws Exception {
        // 2026-11-29 产线实证：云 RocketMQ5 枚举只取第一页 100 —— 实例
        // rmq-cn-7xh4fg7fk0b 云上 122 topic/281 group，目录仅各 100。
        String page1 = rocketMq5PageJson("topicName", "t", 0, 100);
        String page2 = rocketMq5PageJson("topicName", "t", 100, 22);
        int[] calls = new int[1];
        java.util.List<io.github.dengmeiluan.infra.provider.model.CloudNamedResource> all =
                DefaultInfrastructureAliyunCloudInventoryGateway.collectRocketMq5Pages(page -> {
                    calls[0]++;
                    return page == 1 ? page1 : page2;
                }, "topicName");
        assertEquals(122, all.size(), "两页 100+22 必须全部取回");
        assertEquals(2, calls[0], "第二页不满 100 即停");

        // 重复项（翻页期间新增导致的重叠）按名称去重。
        java.util.List<io.github.dengmeiluan.infra.provider.model.CloudNamedResource> dup =
                DefaultInfrastructureAliyunCloudInventoryGateway.collectRocketMq5Pages(
                        page -> page == 1
                                ? rocketMq5PageJson("topicName", "x", 0, 100)
                                : rocketMq5PageJson("topicName", "x", 99, 1),
                        "topicName");
        assertEquals(100, dup.size());
    }

    @Test
    void rocketMq5DetailFlattensScalarAttributes() throws Exception {
        String json = "{\"data\":{\"topicName\":\"t1\",\"messageType\":\"FIFO\","
                + "\"status\":\"RUNNING\",\"remark\":null,\"nested\":{\"x\":1}}}";
        java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource> found =
                DefaultInfrastructureAliyunCloudInventoryGateway.parseRocketMq5Detail(
                        json, "t1", "topicName");
        assertTrue(found.isPresent());
        assertEquals("FIFO", found.get().getAttributes().get("messageType"));
        assertFalse(found.get().getAttributes().containsKey("remark"), "null 属性不落空值");
        assertFalse(found.get().getAttributes().containsKey("nested"), "非标量不展平");
        assertFalse(DefaultInfrastructureAliyunCloudInventoryGateway.parseRocketMq5Detail(
                json, "other", "topicName").isPresent());
    }

    private static String rocketMq5PageJson(String field, String prefix, int from, int count) {
        StringBuilder json = new StringBuilder("{\"data\":{\"list\":[");
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append("{\"").append(field).append("\":\"")
                    .append(prefix).append(from + i).append("\"}");
        }
        return json.append("]}}").toString();
    }

    @Test
    void invokesOnlyTheApprovedTypedReadMethods() {
        factory.rdsPages.add(page(1, 0, Collections.emptyList(), 0));
        factory.polarPages.add(page(1, 0, Collections.emptyList(), 0));
        factory.kafkaInstances.add(rawInstance("kafka-1", "Kafka", "RUNNING", "3.6", "standard",
                attrs("status", "RUNNING", "specification", "standard")));
        factory.kafkaTopicPages.add(page(1, 0, Collections.emptyList(), 0));
        factory.kafkaConsumerPages.add(page(1, 0, Collections.emptyList(), 0));
        factory.rocketInstances.add(rawInstance("rocket-1", "Rocket", "RUNNING", "1", "standard",
                attrs("status", "RUNNING", "specification", "standard")));
        factory.rocketTopicPages.add(Collections.emptyList());
        factory.rocketGroupPages.add(Collections.emptyList());
        factory.esPages.add(page(1, 0, Collections.emptyList(), 0));
        factory.redisPages.add(page(1, 0, Collections.emptyList(), 0));

        gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.RDS);
        gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.POLARDB);
        gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.KAFKA);
        gateway.listKafkaTopics("uat", "cn-hangzhou", "kafka-1");
        gateway.listKafkaConsumerGroups("uat", "cn-hangzhou", "kafka-1");
        gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.ROCKETMQ);
        gateway.listRocketMqTopics("uat", "cn-hangzhou", "rocket-1");
        gateway.listRocketMqConsumerGroups("uat", "cn-hangzhou", "rocket-1");
        gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.ELASTICSEARCH);
        gateway.listInstances("uat", "cn-hangzhou", InfrastructureProductType.REDIS);

        assertEquals(1, factory.rdsCalls.get());
        assertEquals(1, factory.polarCalls.get());
        assertEquals(1, factory.kafkaInstanceCalls.get());
        assertEquals(1, factory.kafkaTopicCalls.get());
        assertEquals(1, factory.kafkaConsumerCalls.get());
        assertEquals(1, factory.rocketInstanceCalls.get());
        assertEquals(1, factory.rocketTopicCalls.get());
        assertEquals(1, factory.rocketGroupCalls.get());
        assertEquals(1, factory.esCalls.get());
        assertEquals(1, factory.redisCalls.get());
    }

    @Test
    void publicGatewaySurfaceHasNoGenericOrMutatingOperation() throws Exception {
        for (Method method : AliyunCloudInventoryGateway.class.getMethods()) {
            String name = method.getName().toLowerCase();
            assertFalse(name.contains("action") || name.contains("endpoint")
                    || name.contains("create") || name.contains("update")
                    || name.contains("delete") || name.contains("restart")
                    || name.contains("scale") || name.contains("send"));
            assertTrue(Modifier.isPublic(method.getModifiers()));
        }
        assertNotNull(AliyunCloudInventoryGateway.class.getMethod(
                "listInstances", String.class, String.class,
                InfrastructureProductType.class));
        assertNotNull(AliyunCloudInventoryGateway.class.getMethod(
                "findKafkaTopic", String.class, String.class,
                String.class, String.class));
    }

    private static com.aliyun.rds20140815.models.DescribeDBInstancesResponse
    rdsSdkResponse(Integer total) {
        com.aliyun.rds20140815.models.DescribeDBInstancesResponseBody
                .DescribeDBInstancesResponseBodyItemsDBInstance item =
                new com.aliyun.rds20140815.models.DescribeDBInstancesResponseBody
                        .DescribeDBInstancesResponseBodyItemsDBInstance()
                        .setDBInstanceId("rds-1")
                        .setDBInstanceDescription("Primary RDS")
                        .setDBInstanceStatus("Running")
                        .setEngine("MySQL")
                        .setEngineVersion("8.0")
                        .setDBInstanceClass("rds.mysql.s1");
        com.aliyun.rds20140815.models.DescribeDBInstancesResponseBody
                .DescribeDBInstancesResponseBodyItems items =
                new com.aliyun.rds20140815.models.DescribeDBInstancesResponseBody
                        .DescribeDBInstancesResponseBodyItems()
                        .setDBInstance(Collections.singletonList(item));
        com.aliyun.rds20140815.models.DescribeDBInstancesResponseBody body =
                new com.aliyun.rds20140815.models.DescribeDBInstancesResponseBody()
                        .setRequestId("rds-request")
                        .setPageNumber(1)
                        .setPageRecordCount(1)
                        .setTotalRecordCount(total)
                        .setItems(items);
        return new com.aliyun.rds20140815.models.DescribeDBInstancesResponse()
                .setStatusCode(200)
                .setBody(body);
    }

    private static com.aliyun.polardb20170801.models.DescribeDBClustersResponse
    polarSdkResponse(String dbType, Integer total) {
        com.aliyun.polardb20170801.models.DescribeDBClustersResponseBody
                .DescribeDBClustersResponseBodyItemsDBCluster item =
                new com.aliyun.polardb20170801.models.DescribeDBClustersResponseBody
                        .DescribeDBClustersResponseBodyItemsDBCluster()
                        .setDBClusterId("polar-1")
                        .setDBClusterDescription("PolarDB")
                        .setDBClusterStatus("Running")
                        .setEngine("POLARDB")
                        .setDBType(dbType)
                        .setDBVersion("8.0")
                        .setDBNodeClass("polar.mysql.x4.large");
        com.aliyun.polardb20170801.models.DescribeDBClustersResponseBody
                .DescribeDBClustersResponseBodyItems items =
                new com.aliyun.polardb20170801.models.DescribeDBClustersResponseBody
                        .DescribeDBClustersResponseBodyItems()
                        .setDBCluster(Collections.singletonList(item));
        com.aliyun.polardb20170801.models.DescribeDBClustersResponseBody body =
                new com.aliyun.polardb20170801.models.DescribeDBClustersResponseBody()
                        .setRequestId("polar-request")
                        .setPageNumber(1)
                        .setPageRecordCount(1)
                        .setTotalRecordCount(total)
                        .setItems(items);
        return new com.aliyun.polardb20170801.models.DescribeDBClustersResponse()
                .setStatusCode(200)
                .setBody(body);
    }

    private static com.aliyun.alikafka20190916.models.GetInstanceListResponse
    kafkaInstanceSdkResponse(
            Boolean success, String requestId, Integer viewStatus, Integer legacyStatus) {
        com.aliyun.alikafka20190916.models.GetInstanceListResponseBody
                .GetInstanceListResponseBodyInstanceListInstanceVO item =
                new com.aliyun.alikafka20190916.models.GetInstanceListResponseBody
                        .GetInstanceListResponseBodyInstanceListInstanceVO()
                        .setInstanceId("kafka-1")
                        .setName("Kafka")
                        .setViewInstanceStatusCode(viewStatus)
                        .setServiceStatus(legacyStatus)
                        .setSpecType("professional")
                        .setIoMaxSpec("alikafka.hw.2xlarge");
        com.aliyun.alikafka20190916.models.GetInstanceListResponseBody
                .GetInstanceListResponseBodyInstanceList instanceList =
                new com.aliyun.alikafka20190916.models.GetInstanceListResponseBody
                        .GetInstanceListResponseBodyInstanceList()
                        .setInstanceVO(Collections.singletonList(item));
        com.aliyun.alikafka20190916.models.GetInstanceListResponseBody body =
                new com.aliyun.alikafka20190916.models.GetInstanceListResponseBody()
                        .setCode(200)
                        .setSuccess(success)
                        .setRequestId(requestId)
                        .setInstanceList(instanceList);
        return new com.aliyun.alikafka20190916.models.GetInstanceListResponse()
                .setStatusCode(200)
                .setBody(body);
    }

    private static com.aliyun.alikafka20190916.models.GetTopicListResponse
    kafkaTopicSdkResponse(Boolean success, String requestId, Integer total) {
        com.aliyun.alikafka20190916.models.GetTopicListResponseBody
                .GetTopicListResponseBodyTopicListTopicVO item =
                new com.aliyun.alikafka20190916.models.GetTopicListResponseBody
                        .GetTopicListResponseBodyTopicListTopicVO()
                        .setTopic("orders")
                        .setPartitionNum(3);
        com.aliyun.alikafka20190916.models.GetTopicListResponseBody
                .GetTopicListResponseBodyTopicList topicList =
                new com.aliyun.alikafka20190916.models.GetTopicListResponseBody
                        .GetTopicListResponseBodyTopicList()
                        .setTopicVO(Collections.singletonList(item));
        com.aliyun.alikafka20190916.models.GetTopicListResponseBody body =
                new com.aliyun.alikafka20190916.models.GetTopicListResponseBody()
                        .setCode(200)
                        .setSuccess(success)
                        .setRequestId(requestId)
                        .setCurrentPage(1)
                        .setPageSize(10)
                        .setTotal(total)
                        .setTopicList(topicList);
        return new com.aliyun.alikafka20190916.models.GetTopicListResponse()
                .setStatusCode(200)
                .setBody(body);
    }

    private static com.aliyun.alikafka20190916.models.GetConsumerListResponse
    kafkaConsumerSdkResponse(Boolean success, String requestId, Long total) {
        com.aliyun.alikafka20190916.models.GetConsumerListResponseBody
                .GetConsumerListResponseBodyConsumerListConsumerVO item =
                new com.aliyun.alikafka20190916.models.GetConsumerListResponseBody
                        .GetConsumerListResponseBodyConsumerListConsumerVO()
                        .setConsumerId("orders-group");
        com.aliyun.alikafka20190916.models.GetConsumerListResponseBody
                .GetConsumerListResponseBodyConsumerList consumerList =
                new com.aliyun.alikafka20190916.models.GetConsumerListResponseBody
                        .GetConsumerListResponseBodyConsumerList()
                        .setConsumerVO(Collections.singletonList(item));
        com.aliyun.alikafka20190916.models.GetConsumerListResponseBody body =
                new com.aliyun.alikafka20190916.models.GetConsumerListResponseBody()
                        .setCode(200)
                        .setSuccess(success)
                        .setRequestId(requestId)
                        .setCurrentPage(1)
                        .setPageSize(10)
                        .setTotal(total)
                        .setConsumerList(consumerList);
        return new com.aliyun.alikafka20190916.models.GetConsumerListResponse()
                .setStatusCode(200)
                .setBody(body);
    }

    private static com.aliyun.ons20190214.models.OnsInstanceInServiceListResponse
    rocketInstanceSdkResponse(Integer status) {
        com.aliyun.ons20190214.models.OnsInstanceInServiceListResponseBody
                .OnsInstanceInServiceListResponseBodyDataInstanceVO item =
                new com.aliyun.ons20190214.models.OnsInstanceInServiceListResponseBody
                        .OnsInstanceInServiceListResponseBodyDataInstanceVO()
                        .setInstanceId("rocket-1")
                        .setInstanceName("RocketMQ")
                        .setInstanceStatus(status)
                        .setInstanceType(1);
        com.aliyun.ons20190214.models.OnsInstanceInServiceListResponseBody
                .OnsInstanceInServiceListResponseBodyData data =
                new com.aliyun.ons20190214.models.OnsInstanceInServiceListResponseBody
                        .OnsInstanceInServiceListResponseBodyData()
                        .setInstanceVO(Collections.singletonList(item));
        com.aliyun.ons20190214.models.OnsInstanceInServiceListResponseBody body =
                new com.aliyun.ons20190214.models.OnsInstanceInServiceListResponseBody()
                        .setRequestId("rocket-instance-request")
                        .setData(data);
        return new com.aliyun.ons20190214.models.OnsInstanceInServiceListResponse()
                .setStatusCode(200)
                .setBody(body);
    }

    private static com.aliyun.ons20190214.models.OnsTopicListResponse
    rocketTopicSdkResponse() {
        com.aliyun.ons20190214.models.OnsTopicListResponseBody
                .OnsTopicListResponseBodyDataPublishInfoDo item =
                new com.aliyun.ons20190214.models.OnsTopicListResponseBody
                        .OnsTopicListResponseBodyDataPublishInfoDo()
                        .setTopic("payments");
        com.aliyun.ons20190214.models.OnsTopicListResponseBody
                .OnsTopicListResponseBodyData data =
                new com.aliyun.ons20190214.models.OnsTopicListResponseBody
                        .OnsTopicListResponseBodyData()
                        .setPublishInfoDo(Collections.singletonList(item));
        com.aliyun.ons20190214.models.OnsTopicListResponseBody body =
                new com.aliyun.ons20190214.models.OnsTopicListResponseBody()
                        .setRequestId("rocket-topic-request")
                        .setData(data);
        return new com.aliyun.ons20190214.models.OnsTopicListResponse()
                .setStatusCode(200)
                .setBody(body);
    }

    private static com.aliyun.ons20190214.models.OnsGroupListResponse
    rocketGroupSdkResponse() {
        com.aliyun.ons20190214.models.OnsGroupListResponseBody
                .OnsGroupListResponseBodyDataSubscribeInfoDo item =
                new com.aliyun.ons20190214.models.OnsGroupListResponseBody
                        .OnsGroupListResponseBodyDataSubscribeInfoDo()
                        .setGroupId("payments-group");
        com.aliyun.ons20190214.models.OnsGroupListResponseBody
                .OnsGroupListResponseBodyData data =
                new com.aliyun.ons20190214.models.OnsGroupListResponseBody
                        .OnsGroupListResponseBodyData()
                        .setSubscribeInfoDo(Collections.singletonList(item));
        com.aliyun.ons20190214.models.OnsGroupListResponseBody body =
                new com.aliyun.ons20190214.models.OnsGroupListResponseBody()
                        .setRequestId("rocket-group-request")
                        .setData(data);
        return new com.aliyun.ons20190214.models.OnsGroupListResponse()
                .setStatusCode(200)
                .setBody(body);
    }

    private static com.aliyun.elasticsearch20170613.models.ListInstanceResponse
    elasticsearchSdkResponse(Integer total) {
        com.aliyun.elasticsearch20170613.models.ListInstanceResponseBody
                .ListInstanceResponseBodyResultNodeSpec nodeSpec =
                new com.aliyun.elasticsearch20170613.models.ListInstanceResponseBody
                        .ListInstanceResponseBodyResultNodeSpec()
                        .setSpec("elasticsearch.sn2ne.large");
        com.aliyun.elasticsearch20170613.models.ListInstanceResponseBody
                .ListInstanceResponseBodyResult item =
                new com.aliyun.elasticsearch20170613.models.ListInstanceResponseBody
                        .ListInstanceResponseBodyResult()
                        .setInstanceId("es-1")
                        .setDescription("Elasticsearch")
                        .setStatus("active")
                        .setEsVersion("8.15.0")
                        .setNodeSpec(nodeSpec);
        com.aliyun.elasticsearch20170613.models.ListInstanceResponseBody
                .ListInstanceResponseBodyHeaders headers =
                new com.aliyun.elasticsearch20170613.models.ListInstanceResponseBody
                        .ListInstanceResponseBodyHeaders()
                        .setXTotalCount(total);
        com.aliyun.elasticsearch20170613.models.ListInstanceResponseBody body =
                new com.aliyun.elasticsearch20170613.models.ListInstanceResponseBody()
                        .setRequestId("es-request")
                        .setHeaders(headers)
                        .setResult(Collections.singletonList(item));
        return new com.aliyun.elasticsearch20170613.models.ListInstanceResponse()
                .setStatusCode(200)
                .setBody(body);
    }

    private static com.aliyun.r_kvstore20150101.models.DescribeInstancesResponse
    redisSdkResponse(Integer total) {
        com.aliyun.r_kvstore20150101.models.DescribeInstancesResponseBody
                .DescribeInstancesResponseBodyInstancesKVStoreInstance item =
                new com.aliyun.r_kvstore20150101.models.DescribeInstancesResponseBody
                        .DescribeInstancesResponseBodyInstancesKVStoreInstance()
                        .setInstanceId("redis-1")
                        .setInstanceName("Redis")
                        .setInstanceStatus("Normal")
                        .setEngineVersion("7.0")
                        .setInstanceClass("redis.master.small.default")
                        .setCapacity(1024L);
        com.aliyun.r_kvstore20150101.models.DescribeInstancesResponseBody
                .DescribeInstancesResponseBodyInstances instances =
                new com.aliyun.r_kvstore20150101.models.DescribeInstancesResponseBody
                        .DescribeInstancesResponseBodyInstances()
                        .setKVStoreInstance(Collections.singletonList(item));
        com.aliyun.r_kvstore20150101.models.DescribeInstancesResponseBody body =
                new com.aliyun.r_kvstore20150101.models.DescribeInstancesResponseBody()
                        .setRequestId("redis-request")
                        .setPageNumber(1)
                        .setPageSize(10)
                        .setTotalCount(total)
                        .setInstances(instances);
        return new com.aliyun.r_kvstore20150101.models.DescribeInstancesResponse()
                .setStatusCode(200)
                .setBody(body);
    }

    private static void assertFixedDiscoveryFailure(
            org.junit.jupiter.api.function.Executable executable) {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class, executable);
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                exception.getErrorCode());
        assertFalse(exception.getMessage().contains("request-123"));
        assertFalse(exception.getMessage().contains("bad"));
    }

    private static void assertSourcePartial(
            org.junit.jupiter.api.function.Executable executable) {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class, executable);
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                exception.getErrorCode());
    }

    private Optional<CloudInfrastructureInstance> findRdsWithPage(
            DefaultInfrastructureAliyunCloudInventoryGateway.Page<
                    DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance> response) {
        RecordingFactory currentFactory = new RecordingFactory();
        currentFactory.rdsPages.add(response);
        return new DefaultInfrastructureAliyunCloudInventoryGateway(
                properties, new RecordingCredentialProvider(), currentFactory)
                .findInstance("uat", "cn-hangzhou",
                        InfrastructureProductType.RDS, "rds-1");
    }

    @SafeVarargs
    private final void assertRdsListPartial(
            DefaultInfrastructureAliyunCloudInventoryGateway.Page<
                    DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance>... responses) {
        RecordingFactory currentFactory = new RecordingFactory();
        currentFactory.rdsPages.addAll(Arrays.asList(responses));
        assertSourcePartial(() -> new DefaultInfrastructureAliyunCloudInventoryGateway(
                properties, new RecordingCredentialProvider(), currentFactory)
                .listInstances("uat", "cn-hangzhou", InfrastructureProductType.RDS));
    }

    @SafeVarargs
    private final void assertKafkaTopicListPartial(
            DefaultInfrastructureAliyunCloudInventoryGateway.Page<
                    DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource>... responses) {
        RecordingFactory currentFactory = new RecordingFactory();
        currentFactory.kafkaTopicPages.addAll(Arrays.asList(responses));
        assertSourcePartial(() -> new DefaultInfrastructureAliyunCloudInventoryGateway(
                properties, new RecordingCredentialProvider(), currentFactory)
                .listKafkaTopics("uat", "cn-hangzhou", "kafka-1"));
    }

    private static void assertPolarDbTypeMapping(
            String dbType, String expected) {
        DefaultInfrastructureAliyunCloudInventoryGateway.Page<
                DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance> page =
                DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory.mapPolar(
                        polarSdkResponse(dbType, 1),
                        new DefaultInfrastructureAliyunCloudInventoryGateway.InstanceRequest(
                                "cn-hangzhou", null, 1, 30));

        assertEquals(expected,
                page.getItems().get(0).getAttributes().get("engine"));
        assertEquals(expected,
                page.getItems().get(0).getAttributes().get("dbType"));
    }

    private static String kafkaStatus(Integer viewStatus, Integer legacyStatus) {
        return DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                .mapKafkaInstances(kafkaInstanceSdkResponse(
                        true, "kafka-request", viewStatus, legacyStatus))
                .get(0).getStatus();
    }

    private static String rocketStatus(Integer status) {
        return DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                .mapRocketInstances(rocketInstanceSdkResponse(status))
                .get(0).getStatus();
    }

    private static List<String> ids(List<CloudInfrastructureInstance> instances) {
        List<String> result = new ArrayList<>();
        for (CloudInfrastructureInstance instance : instances) {
            result.add(instance.getInstanceId());
        }
        return result;
    }

    private static Map<String, String> attrs(String... values) {
        Map<String, String> result = new HashMap<>();
        for (int index = 0; index < values.length; index += 2) {
            result.put(values[index], values[index + 1]);
        }
        return result;
    }

    private static DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance rawInstance(
            String id, String name, String status, String version,
            String specification, Map<String, String> attributes) {
        return new DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance(
                id, name, status, version, specification, attributes);
    }

    private static DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource rawNamed(
            String name, Map<String, String> attributes) {
        return new DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource(name, attributes);
    }

    private static <T> DefaultInfrastructureAliyunCloudInventoryGateway.Page<T> page(
            int page, int pageSize, List<T> items, int total) {
        return new DefaultInfrastructureAliyunCloudInventoryGateway.Page<>(page, pageSize, items, total);
    }

    private static final class RealSdkResponseFactory
            implements DefaultInfrastructureAliyunCloudInventoryGateway.ClientFactory {
        private com.aliyun.rds20140815.models.DescribeDBInstancesResponse rdsResponse;
        private com.aliyun.polardb20170801.models.DescribeDBClustersResponse polarResponse;
        private com.aliyun.alikafka20190916.models.GetInstanceListResponse kafkaResponse;
        private com.aliyun.alikafka20190916.models.GetTopicListResponse kafkaTopicResponse;
        private com.aliyun.alikafka20190916.models.GetConsumerListResponse kafkaConsumerResponse;
        private com.aliyun.elasticsearch20170613.models.ListInstanceResponse
                elasticsearchResponse;
        private com.aliyun.r_kvstore20150101.models.DescribeInstancesResponse redisResponse;

        @Override
        public DefaultInfrastructureAliyunCloudInventoryGateway.RdsClient createRds(Config config) {
            return request -> DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                    .mapRds(rdsResponse, request);
        }

        @Override
        public DefaultInfrastructureAliyunCloudInventoryGateway.PolarClient createPolar(Config config) {
            return request -> DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                    .mapPolar(polarResponse, request);
        }

        @Override
        public DefaultInfrastructureAliyunCloudInventoryGateway.KafkaClient createKafka(Config config) {
            return new DefaultInfrastructureAliyunCloudInventoryGateway.KafkaClient() {
                @Override
                public List<DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance> getInstanceList(
                        DefaultInfrastructureAliyunCloudInventoryGateway.InstanceRequest request) {
                    return DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                            .mapKafkaInstances(kafkaResponse);
                }

                @Override
                public DefaultInfrastructureAliyunCloudInventoryGateway.Page<
                        DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource> getTopicList(
                        DefaultInfrastructureAliyunCloudInventoryGateway.NamedRequest request) {
                    return DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                            .mapKafkaTopics(kafkaTopicResponse, request);
                }

                @Override
                public DefaultInfrastructureAliyunCloudInventoryGateway.Page<
                        DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource> getConsumerList(
                        DefaultInfrastructureAliyunCloudInventoryGateway.NamedRequest request) {
                    return DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                            .mapKafkaConsumers(kafkaConsumerResponse, request);
                }
            };
        }

        @Override
        public DefaultInfrastructureAliyunCloudInventoryGateway.RocketClient createRocket(Config config) {
            throw new AssertionError("unexpected RocketMQ client creation");
        }

        @Override
        public DefaultInfrastructureAliyunCloudInventoryGateway.EsClient createElasticsearch(Config config) {
            return request -> DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                    .mapElasticsearch(elasticsearchResponse, request);
        }

        @Override
        public DefaultInfrastructureAliyunCloudInventoryGateway.RedisClient createRedis(Config config) {
            return request -> DefaultInfrastructureAliyunCloudInventoryGateway.SdkClientFactory
                    .mapRedis(redisResponse, request);
        }
    }

    private static final class RecordingFactory
            implements DefaultInfrastructureAliyunCloudInventoryGateway.ClientFactory {
        private final AtomicInteger createdClients = new AtomicInteger();
        private final List<Config> configs = new ArrayList<>();
        private final AtomicInteger rdsCalls = new AtomicInteger();
        private final AtomicInteger polarCalls = new AtomicInteger();
        private final AtomicInteger kafkaInstanceCalls = new AtomicInteger();
        private final AtomicInteger kafkaTopicCalls = new AtomicInteger();
        private final AtomicInteger kafkaConsumerCalls = new AtomicInteger();
        private final AtomicInteger rocketInstanceCalls = new AtomicInteger();
        private final AtomicInteger rocketTopicCalls = new AtomicInteger();
        private final AtomicInteger rocketGroupCalls = new AtomicInteger();
        private final AtomicInteger esCalls = new AtomicInteger();
        private final AtomicInteger redisCalls = new AtomicInteger();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.InstanceRequest> rdsRequests = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.InstanceRequest> polarRequests = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.InstanceRequest> kafkaInstanceRequests = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.NamedRequest> kafkaTopicRequests = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.NamedRequest> kafkaConsumerRequests = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.NamedRequest> rocketTopicRequests = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.NamedRequest> rocketGroupRequests = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.InstanceRequest> redisRequests = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.Page<DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance>> rdsPages = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.Page<DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance>> polarPages = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.Page<DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource>> kafkaTopicPages = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.Page<DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource>> kafkaConsumerPages = new ArrayList<>();
        private final List<List<DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource>> rocketTopicPages = new ArrayList<>();
        private final List<List<DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource>> rocketGroupPages = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.Page<DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance>> esPages = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.Page<DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance>> redisPages = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance> kafkaInstances = new ArrayList<>();
        private final List<DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance> rocketInstances = new ArrayList<>();
        private Exception rdsFailure;

        @Override
        public DefaultInfrastructureAliyunCloudInventoryGateway.RdsClient createRds(Config config) {
            record(config);
            return request -> {
                rdsCalls.incrementAndGet();
                rdsRequests.add(request);
                if (rdsFailure != null) {
                    throw rdsFailure;
                }
                int index = Math.min(rdsCalls.get() - 1, rdsPages.size() - 1);
                return rdsPages.get(index);
            };
        }

        @Override
        public DefaultInfrastructureAliyunCloudInventoryGateway.PolarClient createPolar(Config config) {
            record(config);
            return request -> {
                polarCalls.incrementAndGet();
                polarRequests.add(request);
                int index = Math.min(polarCalls.get() - 1, polarPages.size() - 1);
                return polarPages.get(index);
            };
        }

        @Override
        public DefaultInfrastructureAliyunCloudInventoryGateway.KafkaClient createKafka(Config config) {
            record(config);
            return new DefaultInfrastructureAliyunCloudInventoryGateway.KafkaClient() {
                @Override
                public List<DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance> getInstanceList(
                        DefaultInfrastructureAliyunCloudInventoryGateway.InstanceRequest request) {
                    kafkaInstanceCalls.incrementAndGet();
                    kafkaInstanceRequests.add(request);
                    return kafkaInstances;
                }

                @Override
                public DefaultInfrastructureAliyunCloudInventoryGateway.Page<DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource> getTopicList(
                        DefaultInfrastructureAliyunCloudInventoryGateway.NamedRequest request) {
                    kafkaTopicCalls.incrementAndGet();
                    kafkaTopicRequests.add(request);
                    int index = Math.min(kafkaTopicCalls.get() - 1, kafkaTopicPages.size() - 1);
                    return kafkaTopicPages.get(index);
                }

                @Override
                public DefaultInfrastructureAliyunCloudInventoryGateway.Page<DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource> getConsumerList(
                        DefaultInfrastructureAliyunCloudInventoryGateway.NamedRequest request) {
                    kafkaConsumerCalls.incrementAndGet();
                    kafkaConsumerRequests.add(request);
                    int index = Math.min(kafkaConsumerCalls.get() - 1, kafkaConsumerPages.size() - 1);
                    return kafkaConsumerPages.get(index);
                }
            };
        }

        @Override
        public DefaultInfrastructureAliyunCloudInventoryGateway.RocketClient createRocket(Config config) {
            record(config);
            return new DefaultInfrastructureAliyunCloudInventoryGateway.RocketClient() {
                @Override
                public List<DefaultInfrastructureAliyunCloudInventoryGateway.RawInstance> onsInstanceInServiceList(
                        DefaultInfrastructureAliyunCloudInventoryGateway.InstanceRequest request) {
                    rocketInstanceCalls.incrementAndGet();
                    return rocketInstances;
                }

                @Override
                public List<DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource> onsTopicList(
                        DefaultInfrastructureAliyunCloudInventoryGateway.NamedRequest request) {
                    rocketTopicCalls.incrementAndGet();
                    rocketTopicRequests.add(request);
                    return rocketTopicPages.get(Math.min(rocketTopicCalls.get() - 1,
                            rocketTopicPages.size() - 1));
                }

                @Override
                public List<DefaultInfrastructureAliyunCloudInventoryGateway.RawNamedResource> onsGroupList(
                        DefaultInfrastructureAliyunCloudInventoryGateway.NamedRequest request) {
                    rocketGroupCalls.incrementAndGet();
                    rocketGroupRequests.add(request);
                    return rocketGroupPages.get(Math.min(rocketGroupCalls.get() - 1,
                            rocketGroupPages.size() - 1));
                }
            };
        }

        @Override
        public DefaultInfrastructureAliyunCloudInventoryGateway.EsClient createElasticsearch(Config config) {
            record(config);
            return request -> {
                esCalls.incrementAndGet();
                return esPages.get(Math.min(esCalls.get() - 1, esPages.size() - 1));
            };
        }

        @Override
        public DefaultInfrastructureAliyunCloudInventoryGateway.RedisClient createRedis(Config config) {
            record(config);
            return request -> {
                redisCalls.incrementAndGet();
                redisRequests.add(request);
                return redisPages.get(Math.min(redisCalls.get() - 1, redisPages.size() - 1));
            };
        }

        private void record(Config config) {
            createdClients.incrementAndGet();
            configs.add(config);
        }

        private List<Integer> rdsRequestsPageNumbers() {
            List<Integer> result = new ArrayList<>();
            for (DefaultInfrastructureAliyunCloudInventoryGateway.InstanceRequest request : rdsRequests) {
                result.add(request.getPageNumber());
            }
            return result;
        }
    }

    private static final class RecordingCredentialProvider
            implements InfrastructureAliyunCredentialProvider {
        private final List<AliyunCredentialDomain> createdDomains = new ArrayList<>();

        @Override
        public com.aliyun.credentials.Client create(AliyunCredentialDomain domain) {
            createdDomains.add(domain);
            try {
                return new com.aliyun.credentials.Client(
                        new com.aliyun.credentials.models.Config()
                                .setType("access_key")
                                .setAccessKeyId("synthetic-id")
                                .setAccessKeySecret("synthetic-secret"));
            } catch (Exception exception) {
                throw new AssertionError(exception);
            }
        }
    }

}

package io.github.dengmeiluan.infra.core;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import java.util.Arrays;
import org.apache.rocketmq.common.protocol.body.TopicList;
import org.apache.rocketmq.tools.admin.DefaultMQAdminExt;
import java.util.LinkedHashSet;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * MiddlewareDataPlaneTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see KafkaCatalogDataPlaneTest
 * @see DefaultInfrastructureRabbitMqCatalogDataPlaneTest
 * @see DefaultInfrastructureElasticsearchCatalogDataPlaneTest
 * @see DefaultInfrastructureRocketMqCatalogDataPlaneTest
 */
@Suite
@SelectClasses({MiddlewareDataPlaneTests.KafkaCatalogDataPlaneTest.class, MiddlewareDataPlaneTests.DefaultInfrastructureRabbitMqCatalogDataPlaneTest.class, MiddlewareDataPlaneTests.DefaultInfrastructureElasticsearchCatalogDataPlaneTest.class, MiddlewareDataPlaneTests.DefaultInfrastructureRocketMqCatalogDataPlaneTest.class})
public final class MiddlewareDataPlaneTests {
    private MiddlewareDataPlaneTests() {
    }

    // ──── KafkaCatalogDataPlaneTest ────

    static class KafkaCatalogDataPlaneTest {

        private final InfrastructureKafkaAdminReadOnlyProbe probe = new InfrastructureKafkaAdminReadOnlyProbe();

        @Test
        void listTopicsFailsClosedWhenBootstrapServersAreMissing() {
            List<String> topics = probe.listTopics(
                    null, "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 3, 5);
            assertNotNull(topics);
            assertTrue(topics.isEmpty());
        }

        @Test
        void listTopicsFailsClosedForBlankBootstrapServers() {
            List<String> topics = probe.listTopics(
                    "   ", "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 3, 5);
            assertNotNull(topics);
            assertTrue(topics.isEmpty());
        }

        @Test
        void listTopicsFailsClosedWhenSaslCredentialsAreMissing() {
            List<String> topics = probe.listTopics(
                    "broker-a:9092", "SASL_PLAINTEXT", "PLAIN", null, null, 3, 5);
            assertNotNull(topics);
            assertTrue(topics.isEmpty());
        }

        @Test
        void listConsumerGroupsFailsClosedWhenBootstrapServersAreMissing() {
            List<String> groups = probe.listConsumerGroups(
                    null, "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 3, 5);
            assertNotNull(groups);
            assertTrue(groups.isEmpty());
        }

        @Test
        void listConsumerGroupsFailsClosedWhenSaslCredentialsAreMissing() {
            List<String> groups = probe.listConsumerGroups(
                    "broker-a:9092", "SASL_SSL", "SCRAM-SHA-256", "", new char[0], 3, 5);
            assertNotNull(groups);
            assertTrue(groups.isEmpty());
        }

        @Test
        void topicPanelFailsClosedWhenBootstrapServersAreMissing() {
            KafkaTopicPanelSnapshot snapshot = probe.describeTopicPanel(
                    null, "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 3, 5,
                    "orders-events", 50);
            assertNotNull(snapshot);
            assertTrue(snapshot.getPartitions().isEmpty());
            assertTrue(snapshot.getGroups().isEmpty());
            assertTrue(snapshot.getConfigs().isEmpty());
            assertFalse(snapshot.isGroupsTruncated());
        }

        @Test
        void topicPanelFailsClosedForBlankTopic() {
            KafkaTopicPanelSnapshot snapshot = probe.describeTopicPanel(
                    "broker-a:9092", "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 3, 5,
                    "  ", 50);
            assertNotNull(snapshot);
            assertTrue(snapshot.getPartitions().isEmpty());
        }

        @Test
        void topicPanelFailsClosedWhenSaslCredentialsAreMissing() {
            KafkaTopicPanelSnapshot snapshot = probe.describeTopicPanel(
                    "broker-a:9092", "SASL_SSL", "SCRAM-SHA-256", "user", new char[0],
                    3, 5, "orders-events", 50);
            assertNotNull(snapshot);
            assertTrue(snapshot.getPartitions().isEmpty());
        }

        @Test
        void consumerGroupPanelFailsClosedWhenBootstrapServersAreMissing() {
            KafkaConsumerGroupPanelSnapshot snapshot = probe.describeConsumerGroupPanel(
                    null, "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 3, 5,
                    "billing-svc", 100);
            assertNotNull(snapshot);
            assertTrue(snapshot.isEmpty());
            assertTrue(snapshot.getPartitions().isEmpty());
            assertFalse(snapshot.isPartitionsTruncated());
        }

        @Test
        void consumerGroupPanelFailsClosedForBlankGroupId() {
            KafkaConsumerGroupPanelSnapshot snapshot = probe.describeConsumerGroupPanel(
                    "broker-a:9092", "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 3, 5,
                    "  ", 100);
            assertNotNull(snapshot);
            assertTrue(snapshot.isEmpty());
        }

    }


    // ──── DefaultInfrastructureRabbitMqCatalogDataPlaneTest ────

    static class DefaultInfrastructureRabbitMqCatalogDataPlaneTest {

        private RestTemplate restTemplate;
        private MockRestServiceServer server;
        private DefaultInfrastructureRabbitMqCatalogDataPlane dataPlane;

        @BeforeEach
        void setUp() {
            restTemplate = new RestTemplate();
            server = MockRestServiceServer.bindTo(restTemplate).build();
            dataPlane = new DefaultInfrastructureRabbitMqCatalogDataPlane(restTemplate);
        }

        @Test
        void listQueuesFailsClosedWhenBaseUriIsMissing() {
            assertTrue(dataPlane.listQueues(null, "/", "admin", new char[]{'p'}, 5).isEmpty());
        }

        @Test
        void listQueuesFailsClosedWhenCredentialsAreMissing() {
            assertTrue(dataPlane.listQueues(
                    "http://rabbit.example.invalid:15672", "/", null, null, 5).isEmpty());
        }

        @Test
        void listQueuesFailsClosedOnServerError() {
            server.expect(requestTo("http://rabbit.example.invalid:15672/api/queues/%2F"))
                    .andExpect(method(HttpMethod.GET))
                    .andRespond(withServerError());

            List<String> queues = dataPlane.listQueues(
                    "http://rabbit.example.invalid:15672", "/", "admin", new char[]{'p'}, 5);
            assertNotNull(queues);
            assertTrue(queues.isEmpty());
        }

        @Test
        void listQueuesParsesNamesAndFiltersByVirtualHost() {
            server.expect(requestTo("http://rabbit.example.invalid:15672/api/queues/%2F"))
                    .andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess(
                            "[{\"name\":\"orders\",\"vhost\":\"/\"},"
                                    + "{\"name\":\"payments\",\"vhost\":\"/\"},"
                                    + "{\"name\":\"other-vhost-queue\",\"vhost\":\"/shared\"}]",
                            MediaType.APPLICATION_JSON));

            List<String> queues = dataPlane.listQueues(
                    "http://rabbit.example.invalid:15672", "/", "admin", new char[]{'p'}, 5);
            assertEquals(java.util.Arrays.asList("orders", "payments"), queues);
        }

        @Test
        void listQueuesRequestsEncodedVhostPathForNamedVirtualHosts() {
            server.expect(requestTo(
                    "http://rabbit.example.invalid:15672/api/queues/%2Fshared"))
                    .andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess(
                            "[{\"name\":\"orders\",\"vhost\":\"/shared\"},"
                                    + "{\"name\":\"foreign\",\"vhost\":\"/\"}]",
                            MediaType.APPLICATION_JSON));

            List<String> queues = dataPlane.listQueues(
                    "http://rabbit.example.invalid:15672", "/shared", "admin",
                    new char[]{'p'}, 5);
            assertEquals(java.util.Arrays.asList("orders"), queues);
        }

        @Test
        void listQueuesFallsBackToDefaultVhostWhenVirtualHostIsBlank() {
            server.expect(requestTo(
                    "http://rabbit.example.invalid:15672/api/queues/%2F"))
                    .andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess(
                            "[{\"name\":\"orders\",\"vhost\":\"/\"}]",
                            MediaType.APPLICATION_JSON));

            List<String> queues = dataPlane.listQueues(
                    "http://rabbit.example.invalid:15672", null, "admin",
                    new char[]{'p'}, 5);
            assertEquals(java.util.Arrays.asList("orders"), queues);
        }

        @Test
        void listExchangesParsesNamesForTheDefaultVirtualHost() {
            server.expect(requestTo("http://rabbit.example.invalid:15672/api/exchanges/%2F"))
                    .andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess(
                            "[{\"name\":\"amq.direct\",\"vhost\":\"/\"},"
                                    + "{\"name\":\"amq.topic\",\"vhost\":\"/\"}]",
                            MediaType.APPLICATION_JSON));

            List<String> exchanges = dataPlane.listExchanges(
                    "http://rabbit.example.invalid:15672", "/", "admin", new char[]{'p'}, 5);
            assertEquals(java.util.Arrays.asList("amq.direct", "amq.topic"), exchanges);
        }

        @Test
        void rejectsNonHttpBaseUris() {
            assertTrue(dataPlane.listQueues(
                    "ftp://rabbit.example.invalid:21", "/", "admin", new char[]{'p'}, 5).isEmpty());
            assertTrue(dataPlane.listQueues(
                    "http://rabbit.example.invalid:15672?x=1", "/", "admin", new char[]{'p'}, 5).isEmpty());
        }
    }


    // ──── DefaultInfrastructureElasticsearchCatalogDataPlaneTest ────

    static class DefaultInfrastructureElasticsearchCatalogDataPlaneTest {

        private RestTemplate restTemplate;
        private MockRestServiceServer server;
        private DefaultInfrastructureElasticsearchCatalogDataPlane dataPlane;

        @BeforeEach
        void setUp() {
            restTemplate = new RestTemplate();
            server = MockRestServiceServer.bindTo(restTemplate).build();
            dataPlane = new DefaultInfrastructureElasticsearchCatalogDataPlane(restTemplate);
        }

        @Test
        void listIndicesFailsClosedWhenBaseUriIsMissing() {
            assertTrue(dataPlane.listIndices(null, "user", new char[]{'p'}, 5).isEmpty());
            assertTrue(dataPlane.listIndices(
                    "ftp://es.invalid:21", "user", new char[]{'p'}, 5).isEmpty());
        }

        @Test
        void listIndicesParsesNamesFromCatResponse() {
            server.expect(requestTo("https://es.example.invalid:9200/_cat/indices?format=json&h=index&expand_wildcards=all"))
                    .andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess(
                            "[{\"index\":\"orders-2026\"},{\"index\":\"payments-2026\"},"
                                    + "{\"index\":\".kibana\"}]",
                            MediaType.APPLICATION_JSON));

            List<String> indices = dataPlane.listIndices(
                    "https://es.example.invalid:9200", "user", new char[]{'p'}, 5);
            assertEquals(Arrays.asList(".kibana", "orders-2026", "payments-2026"), indices);
        }

        @Test
        void listAliasesParsesAliasNames() {
            server.expect(requestTo("https://es.example.invalid:9200/_cat/aliases?format=json&h=alias"))
                    .andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess(
                            "[{\"alias\":\"orders-read\"},{\"alias\":\"orders-write\"}]",
                            MediaType.APPLICATION_JSON));

            List<String> aliases = dataPlane.listAliases(
                    "https://es.example.invalid:9200", "user", new char[]{'p'}, 5);
            assertEquals(Arrays.asList("orders-read", "orders-write"), aliases);
        }

        @Test
        void listDataStreamsParsesNames() {
            server.expect(requestTo("https://es.example.invalid:9200/_cat/data_streams?format=json&h=name"))
                    .andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess(
                            "[{\"name\":\"logs-nginx\"},{\"name\":\"metrics-app\"}]",
                            MediaType.APPLICATION_JSON));

            List<String> streams = dataPlane.listDataStreams(
                    "https://es.example.invalid:9200", "user", new char[]{'p'}, 5);
            assertEquals(Arrays.asList("logs-nginx", "metrics-app"), streams);
        }

        @Test
        void listIndicesFailsClosedOnServerError() {
            server.expect(requestTo("https://es.example.invalid:9200/_cat/indices?format=json&h=index&expand_wildcards=all"))
                    .andExpect(method(HttpMethod.GET))
                    .andRespond(withServerError());

            List<String> indices = dataPlane.listIndices(
                    "https://es.example.invalid:9200", "user", new char[]{'p'}, 5);
            assertNotNull(indices);
            assertTrue(indices.isEmpty());
        }
    }


    // ──── DefaultInfrastructureRocketMqCatalogDataPlaneTest ────

    static class DefaultInfrastructureRocketMqCatalogDataPlaneTest {

        @Test
        void listTopicsFailsClosedWhenNamesrvIsMissing() {
            DefaultInfrastructureRocketMqCatalogDataPlane dataPlane = new DefaultInfrastructureRocketMqCatalogDataPlane();
            assertTrue(dataPlane.listTopics(null, 5).isEmpty());
            assertTrue(dataPlane.listTopics("   ", 5).isEmpty());
        }

        @Test
        void listTopicsParsesNamesAndFiltersInternalTopics() throws Exception {
            DefaultMQAdminExt admin = mock(DefaultMQAdminExt.class);
            TopicList topics = mock(TopicList.class);
            when(topics.getTopicList()).thenReturn(new LinkedHashSet<>(Arrays.asList(
                    "orders", "payments", "%RETRY%orders", "%DLQ%orders")));
            when(admin.fetchAllTopicList()).thenReturn(topics);
            DefaultInfrastructureRocketMqCatalogDataPlane dataPlane =
                    new DefaultInfrastructureRocketMqCatalogDataPlane() {
                        @Override
                        DefaultMQAdminExt newAdmin(String namesrvAddr) {
                            return admin;
                        }
                    };

            assertEquals(Arrays.asList("orders", "payments"),
                    dataPlane.listTopics("10.0.0.1:9876", 5));
        }

        @Test
        void listConsumerGroupsStaysClosedUntilAnEnumerationApiLands() {
            DefaultInfrastructureRocketMqCatalogDataPlane dataPlane = new DefaultInfrastructureRocketMqCatalogDataPlane();
            assertNotNull(dataPlane.listConsumerGroups("10.0.0.1:9876", 5));
            assertTrue(dataPlane.listConsumerGroups("10.0.0.1:9876", 5).isEmpty());
        }

        @Test
        void listTopicsFailsClosedOnQueryFailure() throws Exception {
            DefaultMQAdminExt admin = mock(DefaultMQAdminExt.class);
            doThrow(new RuntimeException("namesrv unreachable"))
                    .when(admin).fetchAllTopicList();
            DefaultInfrastructureRocketMqCatalogDataPlane dataPlane =
                    new DefaultInfrastructureRocketMqCatalogDataPlane() {
                        @Override
                        DefaultMQAdminExt newAdmin(String namesrvAddr) {
                            return admin;
                        }
                    };

            assertNotNull(dataPlane.listTopics("10.0.0.1:9876", 5));
            assertTrue(dataPlane.listTopics("10.0.0.1:9876", 5).isEmpty());
        }

        @Test
        void listTopicsFailsClosedOnStartFailure() throws Exception {
            DefaultMQAdminExt admin = mock(DefaultMQAdminExt.class);
            doThrow(new RuntimeException("start failed")).when(admin).start();
            DefaultInfrastructureRocketMqCatalogDataPlane dataPlane =
                    new DefaultInfrastructureRocketMqCatalogDataPlane() {
                        @Override
                        DefaultMQAdminExt newAdmin(String namesrvAddr) {
                            return admin;
                        }
                    };

            assertTrue(dataPlane.listTopics("10.0.0.1:9876", 5).isEmpty());
        }
    }

}

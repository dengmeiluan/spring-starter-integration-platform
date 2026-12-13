package io.github.dengmeiluan.infra.core;

import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.common.protocol.body.Connection;
import org.apache.rocketmq.common.protocol.body.ConsumerConnection;
import org.apache.rocketmq.remoting.RPCHook;
import org.apache.rocketmq.tools.admin.DefaultMQAdminExt;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * 验证 ES P0-5 Alias Bug 修复/2MB 上限/多节点 Failover、RabbitMQ 512KB/columns/consumers/bindings、
 * 以及 RocketMQ 探针在 consumeStats 异常时仍保底返回在线客户端 IP。
 */
class EsRabbitMqProbeUpgradeTest {

    @Test
    void esListAliasesForIndexCallsGetIndexAliasEndpointAndSupportsMultiNodeFailoverAnd2Mb() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        DefaultInfrastructureElasticsearchCatalogDataPlane dataPlane =
                new DefaultInfrastructureElasticsearchCatalogDataPlane(restTemplate);

        // P0-5: 走 GET /{index}/_alias 且多节点 failover（node1 500 -> node2 200）
        server.expect(requestTo("https://es-node1.invalid:9200/orders-2026/_alias"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withServerError());
        server.expect(requestTo("https://es-node2.invalid:9200/orders-2026/_alias"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "{\"orders-2026\":{\"aliases\":{\"orders-write\":{},\"orders-read\":{}}}}",
                        MediaType.APPLICATION_JSON));

        List<Map<String, String>> aliases = dataPlane.listAliasesForIndex(
                "https://es-node1.invalid:9200,https://es-node2.invalid:9200",
                "reader", new char[]{'p'}, 3, "orders-2026");
        assertEquals(2, aliases.size());
        assertEquals("orders-read", aliases.get(0).get("alias"));
        assertEquals("orders-2026", aliases.get(0).get("index"));
        assertEquals("orders-write", aliases.get(1).get("alias"));
        server.verify();
        server.reset();

        // > 128KB（200KB）响应在 2MB 上限下正常解析
        StringBuilder largePayload = new StringBuilder("[");
        for (int i = 0; i < 2000; i++) {
            if (i > 0) {
                largePayload.append(',');
            }
            largePayload.append("{\"index\":\"idx-").append(String.format("%04d", i))
                    .append("-padding-01234567890123456789012345678901234567890123456789\"}");
        }
        largePayload.append(']');
        assertTrue(largePayload.length() > 128 * 1024);

        server.expect(requestTo("https://es-node1.invalid:9200/_cat/indices?format=json&h=index&expand_wildcards=all"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(largePayload.toString(), MediaType.APPLICATION_JSON));
        List<String> indices = dataPlane.listIndices(
                "https://es-node1.invalid:9200", "reader", new char[]{'p'}, 3);
        assertEquals(2000, indices.size());
        server.verify();
    }

    @Test
    void rabbitMqDataPlaneParsesConsumerDetailsQueueBindingsAnd512KbQueueList() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        DefaultInfrastructureRabbitMqCatalogDataPlane dataPlane =
                new DefaultInfrastructureRabbitMqCatalogDataPlane(restTemplate);

        // 1) >64KB 队列清单（带 ?columns=name,vhost）在 512KB 上限下正常解析
        StringBuilder bigQueues = new StringBuilder("[");
        for (int i = 0; i < 1200; i++) {
            if (i > 0) {
                bigQueues.append(',');
            }
            bigQueues.append("{\"name\":\"queue-item-padding-").append(String.format("%04d", i))
                    .append("-abcdefghijklmnopqrstuvwxyz\",\"vhost\":\"/\"}");
        }
        bigQueues.append(']');
        assertTrue(bigQueues.length() > 64 * 1024);
        server.expect(requestTo("http://rabbit.invalid:15672/api/queues/%2F?columns=name,vhost"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(bigQueues.toString(), MediaType.APPLICATION_JSON));
        List<String> queues = dataPlane.listQueues("http://rabbit.invalid:15672", "/", "admin", new char[]{'p'}, 3);
        assertEquals(1200, queues.size());
        server.verify();
        server.reset();

        // 2) getQueueDetailSnapshot 同时解析 KV 与 consumer_details
        server.expect(requestTo("http://rabbit.invalid:15672/api/queues/%2F/orders.q"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "{\"name\":\"orders.q\",\"type\":\"classic\",\"state\":\"running\",\"consumers\":1,"
                                + "\"messages\":5,\"consumer_details\":[{\"consumer_tag\":\"ctag-1\","
                                + "\"prefetch_count\":10,\"ack_required\":true,\"active\":true,"
                                + "\"channel_details\":{\"peer_host\":\"10.1.2.3\",\"peer_port\":54321}}]}",
                        MediaType.APPLICATION_JSON));
        RabbitMqCatalogDataPlane.QueueDetailSnapshot snap = dataPlane.getQueueDetailSnapshot(
                "http://rabbit.invalid:15672", "/", "admin", new char[]{'p'}, 3, "orders.q");
        assertNotNull(snap.getDetail());
        assertEquals("5", snap.getDetail().get("messages"));
        assertEquals(1, snap.getConsumers().size());
        assertEquals("10.1.2.3", snap.getConsumers().get(0).get("peer_host"));
        assertEquals("10", snap.getConsumers().get(0).get("prefetch_count"));
        server.verify();
        server.reset();

        // 3) listQueueBindings
        server.expect(requestTo("http://rabbit.invalid:15672/api/queues/%2F/orders.q/bindings"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "[{\"source\":\"orders.ex\",\"routing_key\":\"order.created\",\"properties_key\":\"order.created\"}]",
                        MediaType.APPLICATION_JSON));
        List<Map<String, String>> bindings = dataPlane.listQueueBindings(
                "http://rabbit.invalid:15672", "/", "admin", new char[]{'p'}, 3, "orders.q");
        assertEquals(1, bindings.size());
        assertEquals("orders.ex", bindings.get(0).get("source"));
        assertEquals("order.created", bindings.get(0).get("routing_key"));
        server.verify();
    }

    @Test
    void rocketMqProbeStillReturnsOnlineClientIpsWhenConsumeStatsThrows() throws Exception {
        DefaultMQAdminExt admin = mock(DefaultMQAdminExt.class);
        when(admin.examineConsumeStats("grp-live", null))
                .thenThrow(new MQClientException(206, "consume stats not exist"));
        Connection client = new Connection();
        client.setClientAddr("10.8.8.9:43210");
        client.setClientId("10.8.8.9@999");
        ConsumerConnection cc = new ConsumerConnection();
        HashSet<Connection> set = new HashSet<Connection>();
        set.add(client);
        cc.setConnectionSet(set);
        when(admin.examineConsumerConnectionInfo("grp-live")).thenReturn(cc);

        DefaultInfrastructureRocketMqTopicPanelProbe probe = new DefaultInfrastructureRocketMqTopicPanelProbe() {
            @Override
            DefaultMQAdminExt newAdmin(RPCHook rpcHook, String firstNamesrv, String instancePrefix) {
                return admin;
            }
        };
        RocketMqTopicPanelProbe.GroupPanelData data = probe.collectGroup(
                "127.0.0.1:9876", null, null, null, "grp-live", 100);
        assertTrue(data.isStatsNotExist());
        assertEquals(1, data.getConnectionRows().size(),
                "examineConsumeStats 抛错时仍必须拉取 examineConsumerConnectionInfo 保留在线客户端 IP");
        assertEquals("10.8.8.9:43210", data.getConnectionRows().get(0).get("clientAddr"));
    }
}

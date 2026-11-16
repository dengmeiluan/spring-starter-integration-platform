package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class DefaultInfrastructureRabbitMqCatalogDataPlaneTest {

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

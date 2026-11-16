package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class DefaultInfrastructureElasticsearchCatalogDataPlaneTest {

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

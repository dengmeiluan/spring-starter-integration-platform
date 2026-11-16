package io.github.dengmeiluan.infra.core;

import com.aliyun.credentials.models.Config;
import com.alibaba.nacos.client.auth.ram.utils.SpasAdapter;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import io.github.dengmeiluan.infra.security.InfrastructureAliyunCredentialProvider;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import io.github.dengmeiluan.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultInfrastructureNacosDataPlaneClientTest {

    private static final String INSTANCE_ID = "mse-a1b2c3d4";
    private static final String SERVER_ADDRESS =
            INSTANCE_ID + "-nacos-ans.mse.aliyuncs.com:8848";
    private static final String ACCESS_KEY = "synthetic-access-key";
    private static final String SECRET_KEY = "synthetic-secret-key";
    private static final String PROD_ACCESS_KEY = "synthetic-prod-access-key";
    private static final String PROD_SECRET_KEY = "synthetic-prod-secret-key";

    private LogCapture logs;

    @BeforeEach
    void startLogCapture() {
        logs = LogCapture.of(DefaultInfrastructureNacosDataPlaneClient.class);
    }

    @AfterEach
    void stopLogCapture() {
        logs.close();
    }

    @Test
    void listUsesSignedNoProxyGetAndReturnsMetadataWithoutConfigurationContent() {
        String secretContent = "password=synthetic-database-password";
        RecordingConnectionFactory connections = new RecordingConnectionFactory(200,
                "{\"totalCount\":3,\"pageNumber\":1,\"pagesAvailable\":1,"
                        + "\"pageItems\":["
                        + "{\"dataId\":\"mysql_demo_conn.properties\","
                        + "\"group\":\"public\",\"type\":\"properties\","
                        + "\"content\":\"" + secretContent + "\"},"
                        + "{\"dataId\":\"redis_cache_conn.yaml\","
                        + "\"group\":\"public\",\"type\":\"yaml\","
                        + "\"content\":\"host=redis.internal\"},"
                        + "{\"dataId\":\"ordinary.properties\","
                        + "\"group\":\"public\",\"type\":\"properties\","
                        + "\"content\":\"should-not-be-returned\"}]}\n");
        RecordingCredentialProvider credentials = new RecordingCredentialProvider();
        DefaultInfrastructureNacosDataPlaneClient client = client(credentials, connections);

        List<NacosConfigMetadata> result = client.listConfigs(
                SERVER_ADDRESS, INSTANCE_ID, "qa", "public", 1, 100);

        assertEquals(Arrays.asList(
                new NacosConfigMetadata(
                        "mysql_demo_conn.properties", "public", "properties"),
                new NacosConfigMetadata(
                        "redis_cache_conn.yaml", "public", "yaml")), result);
        assertEquals(1, credentials.createCount);
        assertSame(AliyunCredentialDomain.TEST, credentials.lastDomain);
        assertEquals(1, connections.openCount);
        assertSame(Proxy.NO_PROXY, connections.proxy);
        assertEquals("GET", connections.connection.getRequestMethod());
        assertFalse(connections.connection.getInstanceFollowRedirects());
        assertTrue(connections.connection.getConnectTimeout() > 0);
        assertTrue(connections.connection.getReadTimeout() > 0);
        assertEquals("/nacos/v1/cs/configs", connections.url.getPath());
        assertEquals("blur", query(connections.url).get("search"));
        assertEquals("*_conn.*", query(connections.url).get("dataId"));
        assertEquals("public", query(connections.url).get("group"));
        assertEquals("qa", query(connections.url).get("tenant"));
        assertEquals("1", query(connections.url).get("pageNo"));
        assertEquals("100", query(connections.url).get("pageSize"));
        assertEquals(ACCESS_KEY,
                connections.connection.getRequestProperty("Spas-AccessKey"));
        assertNotNull(connections.connection.getRequestProperty("Spas-Signature"));
        assertTrue(connections.connection.getRequestProperty("Timestamp").matches("\\d+"));
        assertFalse(result.toString().contains(secretContent));
    }

    @Test
    void wildcardListUsesEmptyRequestGroupButSignsWildcardResource() {
        String secretContent = "password=must-not-be-returned";
        RecordingConnectionFactory connections = new RecordingConnectionFactory(200,
                "{\"pageItems\":["
                        + "{\"dataId\":\"mysql_demo_conn.properties\","
                        + "\"group\":\"team-a\",\"content\":\"" + secretContent + "\"},"
                        + "{\"dataId\":\"redis_cache_conn.yaml\","
                        + "\"group\":\"team-b\",\"content\":\"host=redis.internal\"}]}");
        DefaultInfrastructureNacosDataPlaneClient client = client(
                new RecordingCredentialProvider(), connections);

        List<NacosConfigMetadata> result = client.listConfigs(
                SERVER_ADDRESS, INSTANCE_ID, "qa", "*", 1, 100);

        assertEquals(Arrays.asList(
                new NacosConfigMetadata(
                        "mysql_demo_conn.properties", "team-a", "properties"),
                new NacosConfigMetadata(
                        "redis_cache_conn.yaml", "team-b", "yaml")), result);
        assertEquals("", query(connections.url).get("group"));
        assertFalse(connections.url.getQuery().contains("group=*"));
        String timestamp = connections.connection.getRequestProperty("Timestamp");
        assertEquals(
                SpasAdapter.signWithHmacSha1Encrypt(
                        "qa+*+" + timestamp, SECRET_KEY),
                connections.connection.getRequestProperty("Spas-Signature"));
        assertFalse(result.toString().contains(secretContent));
    }

    @Test
    void listLogsOnlySafeOutcomeCategoryAndMetadataCount() {
        RecordingConnectionFactory connections = new RecordingConnectionFactory(200,
                "{\"pageItems\":[]}");
        DefaultInfrastructureNacosDataPlaneClient client = client(
                new RecordingCredentialProvider(), connections);

        client.listConfigs(
                SERVER_ADDRESS, INSTANCE_ID, "qa", "public", 1, 100);

        String logs = this.logs.text();
        assertTrue(logs.contains("Nacos data plane list completed"));
        assertTrue(logs.contains("statusClass=HTTP_2XX"));
        assertTrue(logs.contains("metadataCount=0"));
        assertFalse(logs.contains(INSTANCE_ID));
        assertFalse(logs.contains("namespace=qa"));
        assertFalse(logs.contains("group=public"));
        assertFalse(logs.contains("page=1"));
        assertFalse(logs.contains("statusCode=200"));
        assertFalse(logs.contains(SERVER_ADDRESS));
        assertFalse(logs.contains(ACCESS_KEY));
        assertFalse(logs.contains(SECRET_KEY));
    }

    @Test
    void exactConfigReadUsesSignedGetAndReturnsOnlyBoundedContent() {
        String content = "url=jdbc:mysql://db.internal/demo\nusername=readonly\n";
        RecordingConnectionFactory connections = new RecordingConnectionFactory(200, content);
        DefaultInfrastructureNacosDataPlaneClient client = client(
                new RecordingCredentialProvider(), connections);

        String result = client.getConfigContent(
                SERVER_ADDRESS, INSTANCE_ID, "uat", "public",
                "mysql_demo_conn.properties");

        assertEquals(content, result);
        assertEquals("GET", connections.connection.getRequestMethod());
        assertEquals("/nacos/v1/cs/configs", connections.url.getPath());
        assertEquals("mysql_demo_conn.properties", query(connections.url).get("dataId"));
        assertEquals("public", query(connections.url).get("group"));
        assertEquals("uat", query(connections.url).get("tenant"));
        assertFalse(query(connections.url).containsKey("search"));
        assertNotNull(connections.connection.getRequestProperty("Spas-Signature"));
    }

    @Test
    void registeredAliyunQaNamespaceCanReachDataPlane() {
        RecordingConnectionFactory connections = new RecordingConnectionFactory(
                200, "{\"pageItems\":[]}");
        DefaultInfrastructureNacosDataPlaneClient client = client(
                new RecordingCredentialProvider(), connections);

        client.listConfigs(
                SERVER_ADDRESS, INSTANCE_ID, "qa-spider", "public", 1, 100);

        assertEquals("qa-spider", query(connections.url).get("tenant"));
        assertEquals(1, connections.openCount);
    }

    @Test
    void exactConfigReadRejectsWildcardGroupBeforeCredentialOrNetworkAccess() {
        RecordingConnectionFactory connections = new RecordingConnectionFactory(200, "ignored");
        RecordingCredentialProvider credentials = new RecordingCredentialProvider();
        DefaultInfrastructureNacosDataPlaneClient client = client(credentials, connections);

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> client.getConfigContent(
                        SERVER_ADDRESS, INSTANCE_ID, "uat", "*",
                        "mysql_demo_conn.properties"));

        assertSafe(exception, InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        assertEquals(0, credentials.createCount);
        assertEquals(0, connections.openCount);
    }

    @Test
    void mismatchedEndpointIsRejectedBeforeCredentialOrNetworkAccess() {
        RecordingConnectionFactory connections = new RecordingConnectionFactory(
                200, "{\"pageItems\":[]}");
        RecordingCredentialProvider credentials = new RecordingCredentialProvider();
        DefaultInfrastructureNacosDataPlaneClient client = client(credentials, connections);

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> client.listConfigs(
                        "mse-other999-nacos-ans.mse.aliyuncs.com:8848",
                        INSTANCE_ID, "qa", "public", 1, 100));

        assertSafe(exception, InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        assertEquals(0, credentials.createCount);
        assertEquals(0, connections.openCount);
    }

    @Test
    void productionNamespaceUsesOnlyTheProductionCredentialDomain() {
        RecordingConnectionFactory connections = new RecordingConnectionFactory(
                200, "{\"pageItems\":[]}");
        RecordingCredentialProvider credentials = new RecordingCredentialProvider();
        DefaultInfrastructureNacosDataPlaneClient client = client(credentials, connections);

        client.listConfigs(
                AliyunCredentialDomain.PROD,
                SERVER_ADDRESS, INSTANCE_ID, "prd", "public", 1, 100);

        assertSame(AliyunCredentialDomain.PROD, credentials.lastDomain);
        assertEquals(1, connections.openCount);
    }

    @Test
    void productionDomainAcceptsASafeRegisteredBusinessNamespaceIdentifier() {
        RecordingConnectionFactory connections = new RecordingConnectionFactory(
                200, "{\"pageItems\":[]}");
        RecordingCredentialProvider credentials = new RecordingCredentialProvider();
        DefaultInfrastructureNacosDataPlaneClient client = client(credentials, connections);

        client.listConfigs(
                AliyunCredentialDomain.PROD,
                SERVER_ADDRESS, INSTANCE_ID, "business-space-42", "public", 1, 100);

        assertSame(AliyunCredentialDomain.PROD, credentials.lastDomain);
        assertEquals("business-space-42", query(connections.url).get("tenant"));
        assertEquals(1, connections.openCount);
    }

    @Test
    void nonOkResponseFailsSafelyWithoutReadingProviderBody() {
        RecordingConnectionFactory connections = new RecordingConnectionFactory(403, "") {
            @Override
            FakeHttpURLConnection connection(URL url) {
                return new FakeHttpURLConnection(url, 403, new byte[0]) {
                    @Override
                    public InputStream getInputStream() {
                        throw new AssertionError("non-200 response body must not be read");
                    }
                };
            }
        };
        DefaultInfrastructureNacosDataPlaneClient client = client(
                new RecordingCredentialProvider(), connections);

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> client.listConfigs(
                        SERVER_ADDRESS, INSTANCE_ID, "qa", "public", 1, 100));

        assertSafe(exception, InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED);
        assertFalse(exception.toString().contains(SERVER_ADDRESS));
        assertFalse(exception.toString().contains(ACCESS_KEY));
        assertFalse(exception.toString().contains(SECRET_KEY));
        String logs = this.logs.text();
        assertTrue(logs.contains("Nacos data plane list failed"));
        assertTrue(logs.contains("reasonCode=SOURCE_DISCOVERY_FAILED"));
        assertTrue(logs.contains("statusClass=HTTP_4XX"));
        assertTrue(logs.contains("outcome=ACCESS_DENIED"));
        assertFalse(logs.contains(INSTANCE_ID));
        assertFalse(logs.contains("namespace=qa"));
        assertFalse(logs.contains("group=public"));
        assertFalse(logs.contains("page=1"));
        assertFalse(logs.contains("statusCode=403"));
        assertFalse(logs.contains(SERVER_ADDRESS));
        assertFalse(logs.contains(ACCESS_KEY));
        assertFalse(logs.contains(SECRET_KEY));
    }

    @Test
    void malformedListResponseLogsSafeProtocolFailure() {
        RecordingConnectionFactory connections = new RecordingConnectionFactory(
                200, "{\"pageItems\":");
        DefaultInfrastructureNacosDataPlaneClient client = client(
                new RecordingCredentialProvider(), connections);

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> client.listConfigs(
                        SERVER_ADDRESS, INSTANCE_ID, "qa", "public", 1, 100));

        assertSafe(exception, InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED);
        String logs = this.logs.text();
        assertTrue(logs.contains("Nacos data plane list failed"));
        assertTrue(logs.contains("reasonCode=SOURCE_DISCOVERY_FAILED"));
        assertTrue(logs.contains("statusClass=HTTP_2XX"));
        assertTrue(logs.contains("outcome=INVALID_RESPONSE"));
        assertFalse(logs.contains(INSTANCE_ID));
        assertFalse(logs.contains("namespace=qa"));
        assertFalse(logs.contains("group=public"));
        assertFalse(logs.contains("page=1"));
        assertFalse(logs.contains("statusCode=200"));
        assertFalse(logs.contains(SERVER_ADDRESS));
        assertFalse(logs.contains(ACCESS_KEY));
        assertFalse(logs.contains(SECRET_KEY));
    }

    @Test
    void sourcesDifferingOnlyByCredentialDomainNeverShareClientOrCredentials() {
        // ENV-07: two source registrations that differ only in credential
        // domain must never share a cached client — each request opens its
        // own connection signed with credentials fetched for its own domain.
        RecordingConnectionFactory connections = new RecordingConnectionFactory(
                200, "{\"pageItems\":[]}");
        RecordingCredentialProvider credentials = new RecordingCredentialProvider();
        DefaultInfrastructureNacosDataPlaneClient client = client(credentials, connections);

        client.listConfigs(AliyunCredentialDomain.TEST,
                SERVER_ADDRESS, INSTANCE_ID, "qa", "public", 1, 100);
        client.listConfigs(AliyunCredentialDomain.PROD,
                SERVER_ADDRESS, INSTANCE_ID, "prd", "public", 1, 100);

        assertEquals(2, connections.openCount);
        assertNotSame(connections.opened.get(0), connections.opened.get(1));
        assertEquals(2, credentials.createCount);
        assertEquals(Arrays.asList(
                AliyunCredentialDomain.TEST, AliyunCredentialDomain.PROD),
                credentials.domains);
        assertEquals(ACCESS_KEY,
                connections.opened.get(0).getRequestProperty("Spas-AccessKey"));
        assertEquals(PROD_ACCESS_KEY,
                connections.opened.get(1).getRequestProperty("Spas-AccessKey"));
    }

    @Test
    void prodDomainRequestNeverReusesTestDomainClientOrCredentials() {
        // ENV-05: after a TEST-domain call, an aliyun-prod request must be
        // signed with freshly fetched PROD credentials — never TEST leftovers.
        RecordingConnectionFactory connections = new RecordingConnectionFactory(
                200, "{\"pageItems\":[]}");
        RecordingCredentialProvider credentials = new RecordingCredentialProvider();
        DefaultInfrastructureNacosDataPlaneClient client = client(credentials, connections);

        client.listConfigs(
                SERVER_ADDRESS, INSTANCE_ID, "qa", "public", 1, 100);
        client.listConfigs(AliyunCredentialDomain.PROD,
                SERVER_ADDRESS, INSTANCE_ID, "prd", "public", 1, 100);

        assertSame(AliyunCredentialDomain.PROD, credentials.lastDomain);
        FakeHttpURLConnection prodConnection = connections.opened.get(1);
        assertEquals(PROD_ACCESS_KEY,
                prodConnection.getRequestProperty("Spas-AccessKey"));
        assertFalse(ACCESS_KEY.equals(
                prodConnection.getRequestProperty("Spas-AccessKey")));
        String timestamp = prodConnection.getRequestProperty("Timestamp");
        assertEquals(
                SpasAdapter.signWithHmacSha1Encrypt(
                        "prd+public+" + timestamp, PROD_SECRET_KEY),
                prodConnection.getRequestProperty("Spas-Signature"));
    }

    private DefaultInfrastructureNacosDataPlaneClient client(
            RecordingCredentialProvider credentials,
            RecordingConnectionFactory connections) {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setRequestTimeoutSeconds(3);
        return new DefaultInfrastructureNacosDataPlaneClient(properties, credentials, connections);
    }

    private static Map<String, String> query(URL url) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String item : url.getQuery().split("&")) {
            String[] pair = item.split("=", 2);
            result.put(decode(pair[0]), pair.length == 1 ? "" : decode(pair[1]));
        }
        return result;
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private static void assertSafe(
            InfrastructureCatalogException exception,
            InfrastructureCatalogErrorCode expected) {
        assertEquals(expected, exception.getErrorCode());
        assertEquals(expected.getSafeMessage(), exception.getMessage());
    }


    private static final class RecordingCredentialProvider
            implements InfrastructureAliyunCredentialProvider {
        private int createCount;
        private AliyunCredentialDomain lastDomain;
        private final List<AliyunCredentialDomain> domains = new java.util.ArrayList<>();

        @Override
        public com.aliyun.credentials.Client create(AliyunCredentialDomain domain) {
            createCount++;
            lastDomain = domain;
            domains.add(domain);
            boolean production = domain == AliyunCredentialDomain.PROD;
            return new com.aliyun.credentials.Client(new Config()
                    .setType("access_key")
                    .setAccessKeyId(production ? PROD_ACCESS_KEY : ACCESS_KEY)
                    .setAccessKeySecret(production ? PROD_SECRET_KEY : SECRET_KEY));
        }
    }

    private static class RecordingConnectionFactory
            implements DefaultInfrastructureNacosDataPlaneClient.ConnectionFactory {
        private final int statusCode;
        private final byte[] body;
        private int openCount;
        private URL url;
        private Proxy proxy;
        private FakeHttpURLConnection connection;
        private final List<FakeHttpURLConnection> opened = new java.util.ArrayList<>();

        private RecordingConnectionFactory(int statusCode, String body) {
            this.statusCode = statusCode;
            this.body = body.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public HttpURLConnection open(URL url, Proxy proxy) {
            openCount++;
            this.url = url;
            this.proxy = proxy;
            this.connection = connection(url);
            opened.add(connection);
            return connection;
        }

        FakeHttpURLConnection connection(URL url) {
            return new FakeHttpURLConnection(url, statusCode, body);
        }
    }

    private static class FakeHttpURLConnection extends HttpURLConnection {
        private final int statusCode;
        private final byte[] body;

        private FakeHttpURLConnection(URL url, int statusCode, byte[] body) {
            super(url);
            this.statusCode = statusCode;
            this.body = body;
        }

        @Override
        public int getResponseCode() {
            return statusCode;
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(body);
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }

        @Override
        public void disconnect() {
        }

        @Override
        public boolean usingProxy() {
            return false;
        }

        @Override
        public void connect() throws IOException {
        }
    }
}

package io.github.dengmeiluan.infra.core;

import com.aliyun.credentials.models.Config;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.NacosConfigListenerItem;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import io.github.dengmeiluan.infra.security.InfrastructureAliyunCredentialProvider;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Nacos v1 监听端点（/nacos/v1/cs/listener，2026-11-20）的数据面行为锁：
 * <ul>
 *   <li>GET 打签名请求、查询参数 dataId/group/tenant；</li>
 *   <li>GET 405 → 同参数转 POST 表单体重试**一次**（部分部署只收 POST）；</li>
 *   <li>其余非 200 / 响应形态不对（HTML、缺 listeners 字段）一律
 *       LISTENER_NOT_AVAILABLE——绝不把「端点不存在」伪装成「没有监听者」的空列表；</li>
 *   <li>字段防御性解析：ip/clientIp/appIP、appName/app、agent/userAgent 命名漂移归一，
 *       缺失保留 null。</li>
 * </ul>
 * 自包含替身（不复用 NacosDataPlaneTests 的私有 fake）：POST 重试路径需要捕获
 * 表单体与请求方法，替身能力与那边不同，硬塞进去会让两个测试类互相牵制。
 */
class NacosDataPlaneListenerTests {

    private static final String INSTANCE_ID = "mse-a1b2c3d4";
    private static final String SERVER_ADDRESS =
            INSTANCE_ID + "-nacos-ans.mse.aliyuncs.com:8848";

    private static final String LISTENERS_JSON =
            "{\"listeners\":["
                    + "{\"ip\":\"10.0.0.1\",\"appName\":\"orders\","
                    + "\"agent\":\"Nacos-Java-Client:v2.1.0\",\"md5\":\"a1b2c3\","
                    + "\"status\":\"RUNNING\"},"
                    + "{\"clientIp\":\"10.0.0.2\",\"app\":\"pay\","
                    + "\"userAgent\":\"Nacos-Go\",\"extra\":\"ignored\"}]}";

    @Test
    void listenerQueryUsesSignedGetAndParsesListenersWithAliasTolerance() {
        RecordingConnectionFactory connections =
                new RecordingConnectionFactory(new int[] {200}, new String[] {LISTENERS_JSON});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        List<NacosConfigListenerItem> listeners = client.listConfigListeners(
                AliyunCredentialDomain.TEST,
                SERVER_ADDRESS, INSTANCE_ID, "qa", "DEFAULT_GROUP", "app.properties");

        assertEquals(Arrays.asList(
                new NacosConfigListenerItem("10.0.0.1", "orders",
                        "Nacos-Java-Client:v2.1.0", "a1b2c3", "RUNNING"),
                // 命名漂移归一：clientIp/app/userAgent 也收；未回填字段（md5/status）保留 null
                new NacosConfigListenerItem("10.0.0.2", "pay", "Nacos-Go", null, null)),
                listeners);
        assertEquals(1, connections.openCount, "200 直接返回，不再 POST 重试");
        assertEquals("GET", connections.lastMethod);
        assertEquals("/nacos/v1/cs/listener", connections.lastUrl.getPath());
        assertEquals("app.properties", query(connections.lastUrl).get("dataId"));
        assertEquals("DEFAULT_GROUP", query(connections.lastUrl).get("group"));
        assertEquals("qa", query(connections.lastUrl).get("tenant"));
        assertNotNull(connections.lastSpasSignature, "签名头必须随请求下发");
    }

    @Test
    void listenerQueryFallsBackToPostWithSameParametersWhenGetIs405() {
        RecordingConnectionFactory connections = new RecordingConnectionFactory(
                new int[] {405, 200}, new String[] {"", LISTENERS_JSON});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        List<NacosConfigListenerItem> listeners = client.listConfigListeners(
                SERVER_ADDRESS, INSTANCE_ID, "qa", "DEFAULT_GROUP", "app.properties");

        assertEquals(2, listeners.size(), "POST 重试成功后正常返回");
        assertEquals(2, connections.openCount);
        assertEquals("POST", connections.lastMethod);
        assertNotNull(connections.lastPostBody, "POST 参数必须走表单体");
        Map<String, String> body = form(new String(connections.lastPostBody, StandardCharsets.UTF_8));
        assertEquals("app.properties", body.get("dataId"));
        assertEquals("DEFAULT_GROUP", body.get("group"));
        assertEquals("qa", body.get("tenant"));
    }

    @Test
    void listenerQueryNonOkMeansListenerNotAvailableWithoutPostRetry() {
        // 404 = 端点不存在（能力缺失），不是形态问题：重试 POST 也是徒劳
        RecordingConnectionFactory connections =
                new RecordingConnectionFactory(new int[] {404}, new String[] {""});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> client.listConfigListeners(
                        SERVER_ADDRESS, INSTANCE_ID, "qa", "DEFAULT_GROUP", "app.properties"));

        assertEquals(InfrastructureConfigCenterErrorCode.LISTENER_NOT_AVAILABLE,
                exception.getErrorCode());
        assertEquals(1, connections.openCount, "404 不做 POST 重试");
        assertFalse(exception.toString().contains(SERVER_ADDRESS));
    }

    @Test
    void listenerQueryMalformedResponseMeansListenerNotAvailable() {
        // 200 但给的不是监听者形态（如网关把未认证请求落到登录页 HTML）＝不可用
        RecordingConnectionFactory connections = new RecordingConnectionFactory(
                new int[] {200}, new String[] {"<html>login</html>"});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> client.listConfigListeners(
                        SERVER_ADDRESS, INSTANCE_ID, "qa", "DEFAULT_GROUP", "app.properties"));

        assertEquals(InfrastructureConfigCenterErrorCode.LISTENER_NOT_AVAILABLE,
                exception.getErrorCode());
    }

    @Test
    void listenerQueryObjectWithoutListenersFieldMeansNotAvailable() {
        // 200 的 JSON 但没有 listeners 字段（如返回了 IP 维度形态）：形态不符＝不可用，
        // 绝不解读成「没有实例在监听」
        RecordingConnectionFactory connections = new RecordingConnectionFactory(
                new int[] {200}, new String[] {"{\"collectStatus\":200}"});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> client.listConfigListeners(
                        SERVER_ADDRESS, INSTANCE_ID, "qa", "DEFAULT_GROUP", "app.properties"));

        assertEquals(InfrastructureConfigCenterErrorCode.LISTENER_NOT_AVAILABLE,
                exception.getErrorCode());
    }

    // ── 替身 ──────────────────────────────────────────────────────────────

    private static DefaultInfrastructureNacosDataPlaneClient client(
            RecordingConnectionFactory connections) {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setRequestTimeoutSeconds(3);
        return new DefaultInfrastructureNacosDataPlaneClient(
                properties, new SyntheticCredentialProvider(), connections);
    }

    /** 与 NacosDataPlaneTests 同款的离线凭据（RAM 签名是本地 HMAC，无网络）。 */
    private static final class SyntheticCredentialProvider
            implements InfrastructureAliyunCredentialProvider {
        @Override
        public com.aliyun.credentials.Client create(AliyunCredentialDomain domain) {
            return new com.aliyun.credentials.Client(new Config()
                    .setType("access_key")
                    .setAccessKeyId("synthetic-access-key")
                    .setAccessKeySecret("synthetic-secret-key"));
        }
    }

    /** 逐次返回预置状态码/报文；记录最后一次请求的方法、URL 与 POST 表单体。 */
    private static final class RecordingConnectionFactory
            implements DefaultInfrastructureNacosDataPlaneClient.ConnectionFactory {
        private final int[] statusCodes;
        private final String[] bodies;
        private int openCount;
        private String lastMethod;
        private URL lastUrl;
        private String lastSpasSignature;
        private byte[] lastPostBody;

        private RecordingConnectionFactory(int[] statusCodes, String[] bodies) {
            this.statusCodes = statusCodes;
            this.bodies = bodies;
        }

        @Override
        public HttpURLConnection open(URL url, Proxy proxy) {
            int index = Math.min(openCount, statusCodes.length - 1);
            openCount++;
            lastUrl = url;
            FakeHttpURLConnection connection =
                    new FakeHttpURLConnection(url, statusCodes[index],
                            bodies[index].getBytes(StandardCharsets.UTF_8));
            connection.stateListener = new Runnable() {
                @Override
                public void run() {
                    lastMethod = connection.getRequestMethod();
                    lastSpasSignature = connection.getRequestProperty("Spas-Signature");
                    if (connection.capturedOutput != null) {
                        lastPostBody = connection.capturedOutput.toByteArray();
                    }
                }
            };
            return connection;
        }
    }

    /** 支持捕获 POST 表单体的假连接（方法/头由 HttpURLConnection 自带状态承载）。 */
    private static final class FakeHttpURLConnection extends HttpURLConnection {
        private final int statusCode;
        private final byte[] body;
        private ByteArrayOutputStream capturedOutput;
        private Runnable stateListener;

        private FakeHttpURLConnection(URL url, int statusCode, byte[] body) {
            super(url);
            this.statusCode = statusCode;
            this.body = body;
        }

        @Override
        public int getResponseCode() {
            if (stateListener != null) {
                stateListener.run();
            }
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
        public OutputStream getOutputStream() {
            if (capturedOutput == null) {
                capturedOutput = new ByteArrayOutputStream();
            }
            return capturedOutput;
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

    private static Map<String, String> query(URL url) {
        return form(url.getQuery());
    }

    private static Map<String, String> form(String raw) {
        Map<String, String> result = new LinkedHashMap<String, String>();
        for (String item : raw.split("&")) {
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
}

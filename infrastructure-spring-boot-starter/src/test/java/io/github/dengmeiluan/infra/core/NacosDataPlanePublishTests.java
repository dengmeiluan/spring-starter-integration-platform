package io.github.dengmeiluan.infra.core;

import com.aliyun.credentials.models.Config;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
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
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Nacos v1 配置发布（POST /nacos/v1/cs/configs，2026-11-21 配置写路径）的数据面行为锁：
 * <ul>
 *   <li>POST 签名请求（Spas 头在场），表单体携带
 *       dataId/group/tenant/content/type/casMd5 六参；</li>
 *   <li>响应体 {@code true} → 成功；{@code false} → PUBLISH_CONFLICT（casMd5 未命中，
 *       远端已被别人改——正确动作是「刷新后重试」，与「拒发」必须可区分）；</li>
 *   <li>HTTP 400 → PUBLISH_REJECTED（该数据面不认识 casMd5 参数——fail-closed，
 *       <b>绝不</b>去掉 casMd5 裸发重试，那等于无锁覆盖写）且只发一次；</li>
 *   <li>其余非 2xx（含 403 无权限）→ PUBLISH_REJECTED；</li>
 *   <li>无 casMd5（调用方想裸发）→ 本地直接拒绝（SOURCE_REGISTRATION_INVALID），
 *       根本不碰网络。</li>
 * </ul>
 * 自包含替身（判例同 NacosDataPlaneListenerTests）：POST 表单体/请求方法/签名头都要捕获。
 */
class NacosDataPlanePublishTests {

    private static final String INSTANCE_ID = "mse-a1b2c3d4";
    private static final String SERVER_ADDRESS =
            INSTANCE_ID + "-nacos-ans.mse.aliyuncs.com:8848";
    private static final String CAS_MD5 = "0a1b2c3d4e5f60718293a4b5c6d7e8f9";
    private static final String NEW_CONTENT = "db.url=jdbc:mysql://host:3306/db\ndb.password=fresh-secret\n";

    @Test
    void publishPostsSignedFormWithAllCasParameters() {
        RecordingConnectionFactory connections =
                new RecordingConnectionFactory(new int[] {200}, new String[] {"true"});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        // 走 default 重载（domain=TEST）——与既有读方法同一套委托形态
        String response = client.publishConfig(
                SERVER_ADDRESS, INSTANCE_ID, "qa", "DEFAULT_GROUP",
                "app.properties", NEW_CONTENT, "properties", CAS_MD5);

        assertEquals("true", response);
        assertEquals(1, connections.openCount);
        assertEquals("POST", connections.lastMethod);
        assertEquals("/nacos/v1/cs/configs", connections.lastUrl.getPath(),
                "发布打的是 Nacos v1 配置端点（与读取同一个 CONFIG_PATH）");
        assertNotNull(connections.lastSpasSignature, "签名头必须随发布请求下发（写请求更不能裸发）");
        assertNotNull(connections.lastPostBody, "发布参数必须走表单体");
        Map<String, String> form = form(new String(connections.lastPostBody, StandardCharsets.UTF_8));
        assertEquals("app.properties", form.get("dataId"));
        assertEquals("DEFAULT_GROUP", form.get("group"));
        assertEquals("qa", form.get("tenant"), "tenant 参数承载的是 namespaceId");
        assertEquals(NEW_CONTENT, form.get("content"));
        assertEquals("properties", form.get("type"));
        assertEquals(CAS_MD5, form.get("casMd5"));
    }

    @Test
    void publishFalseResponseMeansConflictAndNeverEchoesContent() {
        RecordingConnectionFactory connections =
                new RecordingConnectionFactory(new int[] {200}, new String[] {"false"});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> client.publishConfig(
                        AliyunCredentialDomain.TEST, SERVER_ADDRESS, INSTANCE_ID, "qa",
                        "DEFAULT_GROUP", "app.properties", NEW_CONTENT, "properties", CAS_MD5));

        assertEquals(InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT,
                exception.getErrorCode(), "false = casMd5 未命中：冲突（刷新重试），不是拒发");
        assertEquals(1, connections.openCount);
        assertFalseContentAbsent(exception);
    }

    @Test
    void publish400MeansCasUnsupportedAndIsNeverRetriedWithoutCas() {
        RecordingConnectionFactory connections =
                new RecordingConnectionFactory(new int[] {400}, new String[] {""});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> client.publishConfig(
                        AliyunCredentialDomain.TEST, SERVER_ADDRESS, INSTANCE_ID, "qa",
                        "DEFAULT_GROUP", "app.properties", NEW_CONTENT, "properties", CAS_MD5));

        assertEquals(InfrastructureConfigCenterErrorCode.PUBLISH_REJECTED, exception.getErrorCode());
        assertEquals(1, connections.openCount,
                "400 = 数据面不认识 casMd5——fail-closed 直接拒发，绝不裸发重试");
    }

    @Test
    void publishForbiddenSurfacesAsRejected() {
        // 无 token/无权限的典型形态就是 403：与其它非 2xx 一样如实拒发，不重试
        RecordingConnectionFactory connections =
                new RecordingConnectionFactory(new int[] {403}, new String[] {""});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> client.publishConfig(
                        AliyunCredentialDomain.TEST, SERVER_ADDRESS, INSTANCE_ID, "qa",
                        "DEFAULT_GROUP", "app.properties", NEW_CONTENT, "properties", CAS_MD5));

        assertEquals(InfrastructureConfigCenterErrorCode.PUBLISH_REJECTED, exception.getErrorCode());
        assertEquals(1, connections.openCount);
        assertTrue(exception.toString().indexOf(SERVER_ADDRESS) < 0,
                "异常不得回显数据面地址（安全文案纪律同读路径）");
    }

    @Test
    void publishWithoutCasMd5IsRefusedBeforeTouchingTheNetwork() {
        RecordingConnectionFactory connections =
                new RecordingConnectionFactory(new int[] {200}, new String[] {"true"});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        // casMd5 缺失 = 调用方想裸发（无锁覆盖写）：本地拒绝，零网络请求
        assertThrows(InfrastructureCatalogException.class,
                () -> client.publishConfig(
                        AliyunCredentialDomain.TEST, SERVER_ADDRESS, INSTANCE_ID, "qa",
                        "DEFAULT_GROUP", "app.properties", NEW_CONTENT, "properties", "  "));
        assertEquals(0, connections.openCount);
    }

    private static void assertFalseContentAbsent(Throwable exception) {
        assertTrue(exception.toString().indexOf("fresh-secret") < 0,
                "异常串绝不携带发布内容（可能就是新口令本身）");
    }

    // ── 替身（判例同 NacosDataPlaneListenerTests，自包含不共享）───────────────

    private static DefaultInfrastructureNacosDataPlaneClient client(
            RecordingConnectionFactory connections) {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setRequestTimeoutSeconds(3);
        return new DefaultInfrastructureNacosDataPlaneClient(
                properties, new SyntheticCredentialProvider(), connections);
    }

    /** 离线凭据（RAM 签名是本地 HMAC，无网络）。 */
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

    /** 逐次返回预置状态码/报文；记录最后一次请求的方法、URL、签名头与 POST 表单体。 */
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

    /** 支持捕获 POST 表单体的假连接。 */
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

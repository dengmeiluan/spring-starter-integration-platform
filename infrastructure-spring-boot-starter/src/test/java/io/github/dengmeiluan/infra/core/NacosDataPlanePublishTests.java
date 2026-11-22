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

    /*
     * ── 灰度（beta）发布（2026-11-22 betaIps 全链）───────────────────────────
     * v1 源码实核（1.4.8/2.0.4 ConfigController）：betaIps 走 **HTTP 请求头**
     * （request.getHeader("betaIps")），不是表单参数——写错通道会被数据面读成 null
     * 静默退化成正式全量发布，这是灰度最怕的事故形态，两头都要锁死：
     * 头在场 + 表单体里没有 betaIps 键。
     */

    @Test
    void betaPublishSendsBetaIpsAsHeaderNotFormParam() {
        RecordingConnectionFactory connections =
                new RecordingConnectionFactory(new int[] {200}, new String[] {"true"});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        String response = client.publishConfig(
                AliyunCredentialDomain.TEST, SERVER_ADDRESS, INSTANCE_ID, "qa",
                "DEFAULT_GROUP", "app.properties", NEW_CONTENT, "properties", CAS_MD5,
                " 10.0.0.1 , 10.0.0.2 ,10.0.0.1 ");

        assertEquals("true", response);
        assertEquals(1, connections.openCount);
        assertEquals("10.0.0.1,10.0.0.2", connections.lastBetaIpsHeader,
                "betaIps 必须走请求头（v1 服务端 getHeader 取值），且 trim+去重归一");
        Map<String, String> form = form(new String(connections.lastPostBody, StandardCharsets.UTF_8));
        assertTrue(form.get("betaIps") == null,
                "表单体绝不能出现 betaIps 键——v1 不认表单形态，混进去只会制造「以为在灰度」的错觉");
        assertEquals(CAS_MD5, form.get("casMd5"), "灰度与正式发布共用同一份 CAS 表单体");
    }

    @Test
    void blankBetaIpsKeepsFormalShapeWithoutHeader() {
        RecordingConnectionFactory connections =
                new RecordingConnectionFactory(new int[] {200}, new String[] {"true"});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        client.publishConfig(
                AliyunCredentialDomain.TEST, SERVER_ADDRESS, INSTANCE_ID, "qa",
                "DEFAULT_GROUP", "app.properties", NEW_CONTENT, "properties", CAS_MD5, "   ");

        assertEquals(1, connections.openCount);
        assertTrue(connections.lastBetaIpsHeader == null,
                "空白 betaIps = 正式发布（无 betaIps 头，既有语义零变化）");
    }

    @Test
    void malformedBetaIpsIsRefusedBeforeTouchingTheNetwork() {
        RecordingConnectionFactory connections =
                new RecordingConnectionFactory(new int[] {200}, new String[] {"true"});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        for (String malformed : new String[]{"10.0.0.999", "10.0.0.a", "10.0.0.1,", "10.0.0"}) {
            assertThrows(InfrastructureCatalogException.class,
                    () -> client.publishConfig(
                            AliyunCredentialDomain.TEST, SERVER_ADDRESS, INSTANCE_ID, "qa",
                            "DEFAULT_GROUP", "app.properties", NEW_CONTENT, "properties",
                            CAS_MD5, malformed),
                    "客户端兜底校验必须拦下：" + malformed);
        }
        // 超上限（21 条）同判：fail-closed 拒发而不是静默截断
        StringBuilder ips = new StringBuilder();
        for (int i = 1; i <= 21; i++) {
            ips.append(i > 1 ? "," : "").append("10.0.0.").append(i);
        }
        assertThrows(InfrastructureCatalogException.class,
                () -> client.publishConfig(
                        AliyunCredentialDomain.TEST, SERVER_ADDRESS, INSTANCE_ID, "qa",
                        "DEFAULT_GROUP", "app.properties", NEW_CONTENT, "properties",
                        CAS_MD5, ips.toString()));
        assertEquals(0, connections.openCount, "形态非法零网络请求（纵深第二道）");
    }

    /** 接口 default 重载的 fail-closed 判例：未覆写 beta 形态的自替实现不得静默全量发。 */
    @Test
    void interfaceDefaultOverloadRefusesBetaWhenNotOverridden() {
        NacosDataPlaneClient bare = new NacosDataPlaneClient() {
            @Override
            public java.util.List<io.github.dengmeiluan.infra.model.NacosConfigMetadata> listConfigs(
                    AliyunCredentialDomain domain, String serverAddress, String instanceId,
                    String namespaceId, String group, int pageNum, int pageSize) {
                throw new UnsupportedOperationException();
            }

            @Override
            public String getConfigContent(
                    AliyunCredentialDomain domain, String serverAddress, String instanceId,
                    String namespaceId, String group, String dataId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public java.util.List<io.github.dengmeiluan.infra.model.NacosConfigMetadata> browseConfigs(
                    AliyunCredentialDomain domain, String serverAddress, String instanceId,
                    String namespaceId, String group, String dataIdPattern,
                    int pageNum, int pageSize) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ConfigPage browseConfigPage(
                    AliyunCredentialDomain domain, String serverAddress, String instanceId,
                    String namespaceId, String group, String dataIdPattern,
                    int pageNum, int pageSize) {
                throw new UnsupportedOperationException();
            }

            @Override
            public String readConfig(
                    AliyunCredentialDomain domain, String serverAddress, String instanceId,
                    String namespaceId, String group, String dataId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public String publishConfig(
                    AliyunCredentialDomain domain, String serverAddress, String instanceId,
                    String namespaceId, String group, String dataId,
                    String content, String type, String casMd5) {
                return "true";
            }

            @Override
            public String deleteConfig(
                    AliyunCredentialDomain domain, String serverAddress, String instanceId,
                    String namespaceId, String group, String dataId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public java.util.List<io.github.dengmeiluan.infra.model.NacosConfigHistoryItem> listConfigHistory(
                    AliyunCredentialDomain domain, String serverAddress, String instanceId,
                    String namespaceId, String group, String dataId, int pageNum, int pageSize) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ConfigHistoryPage listConfigHistoryPage(
                    AliyunCredentialDomain domain, String serverAddress, String instanceId,
                    String namespaceId, String group, String dataId, int pageNum, int pageSize) {
                throw new UnsupportedOperationException();
            }

            @Override
            public String getConfigHistoryContent(
                    AliyunCredentialDomain domain, String serverAddress, String instanceId,
                    String namespaceId, String group, String dataId, long nid) {
                throw new UnsupportedOperationException();
            }

            @Override
            public java.util.List<io.github.dengmeiluan.infra.model.NacosConfigListenerItem> listConfigListeners(
                    AliyunCredentialDomain domain, String serverAddress, String instanceId,
                    String namespaceId, String group, String dataId) {
                throw new UnsupportedOperationException();
            }
        };
        // 空白 betaIps：default 委托 9 参旧签名（既有实现零破坏）
        assertEquals("true", bare.publishConfig(
                AliyunCredentialDomain.TEST, SERVER_ADDRESS, INSTANCE_ID, "qa",
                "DEFAULT_GROUP", "app.properties", NEW_CONTENT, "properties", CAS_MD5, null));
        // 非空 betaIps：default fail-closed 拒（绝不能丢掉 betaIps 退化成正式全量发）
        assertThrows(InfrastructureConfigCenterException.class,
                () -> bare.publishConfig(
                        AliyunCredentialDomain.TEST, SERVER_ADDRESS, INSTANCE_ID, "qa",
                        "DEFAULT_GROUP", "app.properties", NEW_CONTENT, "properties",
                        CAS_MD5, "10.0.0.1"));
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
        private String lastBetaIpsHeader;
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
                    lastBetaIpsHeader = connection.getRequestProperty("betaIps");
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

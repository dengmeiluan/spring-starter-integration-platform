package io.github.dengmeiluan.infra.core;

import com.aliyun.credentials.models.Config;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import io.github.dengmeiluan.infra.security.InfrastructureAliyunCredentialProvider;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Nacos v1 配置删除（DELETE /nacos/v1/cs/configs，2026-11-21 波10 DELETE 链）的数据面
 * 行为锁：
 * <ul>
 *   <li>HTTP <b>DELETE</b> 打同一个 CONFIG_PATH，坐标走 query 三参
 *       （dataId/group/tenant），签名头（Spas）随行——写请求更不能裸发；</li>
 *   <li>响应体 {@code true} → 成功（Nacos v1 DELETE 幂等：配置已不存在也回 true）；</li>
 *   <li>响应体 {@code false} / 其余非 2xx（含 403 无权限）/ 形态不对 →
 *       {@code DELETE_REJECTED}——删除面没有「冲突」家族（无 casMd5 可比对），
 *       一切失败都是「数据面拒删」，绝不静默当成功（那会让「没删掉」被读成「删掉了」）。</li>
 * </ul>
 * 自包含替身（判例同 NacosDataPlanePublishTests：方法/URL/query/签名头都要捕获）。
 */
public class NacosDataPlaneDeleteTests {

    private static final String INSTANCE_ID = "mse-a1b2c3d4";
    private static final String SERVER_ADDRESS =
            INSTANCE_ID + "-nacos-ans.mse.aliyuncs.com:8848";

    @Test
    public void deleteSendsSignedDeleteWithCoordinateQueryParameters() {
        RecordingConnectionFactory connections =
                new RecordingConnectionFactory(new int[] {200}, new String[] {"true"});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        String response = client.deleteConfig(
                SERVER_ADDRESS, INSTANCE_ID, "qa", "DEFAULT_GROUP", "app.properties");

        assertEquals("true", response);
        assertEquals("只发一次", 1, connections.openCount);
        assertEquals("DELETE 动词必须如实（Nacos v1 按 method 分派增删改查）",
                "DELETE", connections.lastMethod);
        assertEquals("删除打的是 Nacos v1 配置端点（与读/发共用 CONFIG_PATH）",
                "/nacos/v1/cs/configs", connections.lastUrl.getPath());
        assertNotNull("签名头必须随删除请求下发（写请求更不能裸发）",
                connections.lastSpasSignature);
        java.util.Map<String, String> query = query(connections.lastUrl);
        assertEquals("app.properties", query.get("dataId"));
        assertEquals("DEFAULT_GROUP", query.get("group"));
        assertEquals("tenant 参数承载的是 namespaceId", "qa", query.get("tenant"));
    }

    @Test
    public void falseResponseMeansRejectedNotSilentSuccess() {
        RecordingConnectionFactory connections =
                new RecordingConnectionFactory(new int[] {200}, new String[] {"false"});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> client.deleteConfig(AliyunCredentialDomain.TEST, SERVER_ADDRESS,
                        INSTANCE_ID, "qa", "DEFAULT_GROUP", "app.properties"));

        assertEquals("false=数据面拒删：如实抛错，绝不静默当成功",
                InfrastructureConfigCenterErrorCode.DELETE_REJECTED, exception.getErrorCode());
        assertEquals(1, connections.openCount);
    }

    @Test
    public void forbiddenSurfacesAsRejectedWithoutEchoingDataPlaneAddress() {
        RecordingConnectionFactory connections =
                new RecordingConnectionFactory(new int[] {403}, new String[] {""});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> client.deleteConfig(AliyunCredentialDomain.TEST, SERVER_ADDRESS,
                        INSTANCE_ID, "qa", "DEFAULT_GROUP", "app.properties"));

        assertEquals(InfrastructureConfigCenterErrorCode.DELETE_REJECTED, exception.getErrorCode());
        assertEquals("403 无删权限：不重试（与发布链 403 判例同款）", 1, connections.openCount);
        assertTrue("异常不得回显数据面地址（安全文案纪律同读/发路径）",
                exception.toString().indexOf(SERVER_ADDRESS) < 0);
    }

    @Test
    public void nonTrueBodyOn2xxMeansRejected() {
        // 网关把请求落到登录页 HTML 之类的形态：不猜成功——「没删掉」被读成「删掉了」是事故
        RecordingConnectionFactory connections = new RecordingConnectionFactory(
                new int[] {200}, new String[] {"<html>login</html>"});
        DefaultInfrastructureNacosDataPlaneClient client = client(connections);

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> client.deleteConfig(AliyunCredentialDomain.TEST, SERVER_ADDRESS,
                        INSTANCE_ID, "qa", "DEFAULT_GROUP", "app.properties"));

        assertEquals(InfrastructureConfigCenterErrorCode.DELETE_REJECTED, exception.getErrorCode());
    }

    // ── 替身（判例同 NacosDataPlanePublishTests，自包含不共享）───────────────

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

    /** 逐次返回预置状态码/报文；记录最后一次请求的方法、URL 与签名头。 */
    private static final class RecordingConnectionFactory
            implements DefaultInfrastructureNacosDataPlaneClient.ConnectionFactory {
        private final int[] statusCodes;
        private final String[] bodies;
        private int openCount;
        private String lastMethod;
        private URL lastUrl;
        private String lastSpasSignature;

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
                }
            };
            return connection;
        }
    }

    /** 只读假连接（DELETE 坐标走 query，无表单体要捕获）。 */
    private static final class FakeHttpURLConnection extends HttpURLConnection {
        private final int statusCode;
        private final byte[] body;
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
            return new ByteArrayOutputStream();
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

    private static java.util.Map<String, String> query(URL url) {
        java.util.Map<String, String> result = new java.util.LinkedHashMap<String, String>();
        String raw = url.getQuery();
        if (raw == null || raw.isEmpty()) {
            return result;
        }
        for (String item : raw.split("&")) {
            String[] pair = item.split("=", 2);
            try {
                result.put(java.net.URLDecoder.decode(pair[0], StandardCharsets.UTF_8.name()),
                        pair.length == 1 ? "" : java.net.URLDecoder.decode(pair[1],
                                StandardCharsets.UTF_8.name()));
            } catch (Exception exception) {
                throw new AssertionError(exception);
            }
        }
        return result;
    }
}

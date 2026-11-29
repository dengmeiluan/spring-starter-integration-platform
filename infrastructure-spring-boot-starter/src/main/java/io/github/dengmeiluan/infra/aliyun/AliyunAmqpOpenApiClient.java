package io.github.dengmeiluan.infra.aliyun;

import java.io.IOException;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 阿里云 AMQP（RabbitMQ）OpenAPI 只读客户端（2019-12-12，RPC 风格）。
 *
 * <p>覆盖 ListInstances / ListVirtualHosts / ListQueues 三个只读动作；无任何写动作。
 * 用于「控制台/中间件直连不可达时」的云侧元数据取证。</p>
 */
public final class AliyunAmqpOpenApiClient {

    public static final String API_VERSION = "2019-12-12";

    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");

    private final String accessKeyId;
    private final String accessKeySecret;
    private final String regionId;
    private final AliyunOpenApiHttpClient http;
    private final String endpointOverride;

    public AliyunAmqpOpenApiClient(String accessKeyId, String accessKeySecret, String regionId) {
        this(accessKeyId, accessKeySecret, regionId, new AliyunOpenApiHttpClient(), null);
    }

    public AliyunAmqpOpenApiClient(String accessKeyId, String accessKeySecret, String regionId,
                                   AliyunOpenApiHttpClient http, String endpointOverride) {
        this.accessKeyId = accessKeyId;
        this.accessKeySecret = accessKeySecret;
        this.regionId = regionId;
        this.http = http;
        this.endpointOverride = endpointOverride;
    }

    public String listInstances(int currentPage, int pageSize) throws IOException {
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put("CurrentPage", String.valueOf(currentPage));
        params.put("PageSize", String.valueOf(pageSize));
        return call("ListInstances", params);
    }

    public String listVirtualHosts(String instanceId, int currentPage, int pageSize) throws IOException {
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put("InstanceId", instanceId);
        params.put("CurrentPage", String.valueOf(currentPage));
        params.put("PageSize", String.valueOf(pageSize));
        return call("ListVirtualHosts", params);
    }

    public String listQueues(String instanceId, String virtualHost, int currentPage, int pageSize) throws IOException {
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put("InstanceId", instanceId);
        if (virtualHost != null && !virtualHost.isEmpty()) {
            params.put("VirtualHost", virtualHost);
        }
        params.put("CurrentPage", String.valueOf(currentPage));
        params.put("PageSize", String.valueOf(pageSize));
        return call("ListQueues", params);
    }

    /** 交换机名单（2026-11-29）：与 ListQueues 同参数形态的官方只读动作。 */
    public String listExchanges(String instanceId, String virtualHost, int currentPage, int pageSize)
            throws IOException {
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put("InstanceId", instanceId);
        if (virtualHost != null && !virtualHost.isEmpty()) {
            params.put("VirtualHost", virtualHost);
        }
        params.put("CurrentPage", String.valueOf(currentPage));
        params.put("PageSize", String.valueOf(pageSize));
        return call("ListExchanges", params);
    }

    String signedUrl(String action, Map<String, String> actionParams) {
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put("Action", action);
        params.put("Version", API_VERSION);
        params.put("Format", "JSON");
        params.put("AccessKeyId", accessKeyId);
        params.put("SignatureMethod", "HMAC-SHA1");
        params.put("SignatureVersion", "1.0");
        params.put("SignatureNonce", UUID.randomUUID().toString());
        params.put("Timestamp", ZonedDateTime.now(ZoneOffset.UTC).format(TIMESTAMP));
        params.putAll(actionParams);
        String signature = AliyunOpenApiSigners.rpcV1Signature(accessKeySecret, "GET", params);
        StringBuilder url = new StringBuilder(endpoint()).append("/?");
        url.append(AliyunOpenApiSigners.rpcCanonicalQuery(params));
        url.append("&Signature=").append(AliyunOpenApiSigners.percentEncode(signature));
        return url.toString();
    }

    private String call(String action, Map<String, String> actionParams) throws IOException {
        return http.get(signedUrl(action, actionParams), null);
    }

    private String endpoint() {
        if (endpointOverride != null && !endpointOverride.isEmpty()) {
            return endpointOverride;
        }
        return "https://amqp-open." + regionId + ".aliyuncs.com";
    }
}

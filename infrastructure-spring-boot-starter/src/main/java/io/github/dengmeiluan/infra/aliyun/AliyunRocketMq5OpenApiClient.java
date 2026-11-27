package io.github.dengmeiluan.infra.aliyun;

import java.io.IOException;
import java.net.URLEncoder;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 阿里云 RocketMQ 5.0 OpenAPI 只读客户端（2022-08-01，ROA + ACS3-HMAC-SHA256）。
 *
 * <p>覆盖 GET /instances、GET /instances/{id}/topics、GET /instances/{id}/consumerGroups。
 * 定位：MSE RocketMQ 5.0 实例在直连集群查询不可达时，用云侧 OpenAPI 取证（只读）。</p>
 *
 * <p>签名与发送必须使用同一组 x-acs-date / nonce —— 分两次生成会让签名对不上。</p>
 */
public final class AliyunRocketMq5OpenApiClient {

    public static final String API_VERSION = "2022-08-01";

    /** signedUrl 的两段分隔符（URL 与授权头）。 */
    static final String SEP = String.valueOf((char) 10) + "AUTH:";

    private static final DateTimeFormatter ACS_DATE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");

    private final String accessKeyId;
    private final String accessKeySecret;
    private final String regionId;
    private final AliyunOpenApiHttpClient http;
    private final String endpointOverride;

    public AliyunRocketMq5OpenApiClient(String accessKeyId, String accessKeySecret, String regionId) {
        this(accessKeyId, accessKeySecret, regionId, new AliyunOpenApiHttpClient(), null);
    }

    public AliyunRocketMq5OpenApiClient(String accessKeyId, String accessKeySecret, String regionId,
                                        AliyunOpenApiHttpClient http, String endpointOverride) {
        this.accessKeyId = accessKeyId;
        this.accessKeySecret = accessKeySecret;
        this.regionId = regionId;
        this.http = http;
        this.endpointOverride = endpointOverride;
    }

    public String listInstances(int pageNumber, int pageSize) throws IOException {
        return call("/instances", paging(pageNumber, pageSize));
    }

    public String listTopics(String instanceId, int pageNumber, int pageSize) throws IOException {
        return call("/instances/" + encodePathSegment(instanceId) + "/topics", paging(pageNumber, pageSize));
    }

    public String listConsumerGroups(String instanceId, int pageNumber, int pageSize) throws IOException {
        return call("/instances/" + encodePathSegment(instanceId) + "/consumerGroups", paging(pageNumber, pageSize));
    }

    /** 测试可见：返回「URL
AUTH:授权头」两段式，便于在无网络时断言 URL/签名形态。 */
    String signedUrl(String path, Map<String, String> query) {
        String host = host();
        String canonicalQuery = canonicalQuery(query);
        String payloadHash = AliyunOpenApiSigners.sha256Hex(new byte[0]);
        ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
        String acsDate = now.format(ACS_DATE);

        Map<String, String> signHeaders = new LinkedHashMap<String, String>();
        signHeaders.put("host", host);
        signHeaders.put("x-acs-version", API_VERSION);
        signHeaders.put("x-acs-date", acsDate);
        signHeaders.put("x-acs-signature-nonce", UUID.randomUUID().toString());
        signHeaders.put("x-acs-content-sha256", payloadHash);
        signHeaders.put("content-type", "application/json");

        String canonicalRequest = AliyunOpenApiSigners.acs3CanonicalRequest(
                "GET", path, canonicalQuery, signHeaders, payloadHash);
        String signature = AliyunOpenApiSigners.acs3Signature(accessKeySecret, canonicalRequest);
        String signedHeaders = sortedHeaderNames(signHeaders);
        String authorization = "ACS3-HMAC-SHA256 Credential=" + accessKeyId + "/"
                + now.format(DateTimeFormatter.ISO_LOCAL_DATE) + "/"
                + regionId + "/rocketmq/aliyun_v3_request,SignedHeaders=" + signedHeaders
                + ",Signature=" + signature;

        String url = "https://" + host + path + (canonicalQuery.isEmpty() ? "" : "?" + canonicalQuery);
        return url + SEP + authorization;
    }

    private String call(String path, Map<String, String> query) throws IOException {
        String combined = signedUrl(path, query);
        int split = combined.indexOf(SEP);
        String url = combined.substring(0, split);
        String authorization = combined.substring(split + SEP.length());
        Map<String, String> sendHeaders = new LinkedHashMap<String, String>();
        sendHeaders.put("Authorization", authorization);
        sendHeaders.put("x-acs-version", API_VERSION);
        sendHeaders.put("x-acs-content-sha256", AliyunOpenApiSigners.sha256Hex(new byte[0]));
        sendHeaders.put("content-type", "application/json");
        // 注意：date/nonce 已固化在 AUTH 里，这里不再重生成（否则签名对不上）。
        return http.get(url, sendHeaders);
    }

    private static Map<String, String> paging(int pageNumber, int pageSize) {
        Map<String, String> query = new LinkedHashMap<String, String>();
        query.put("pageNumber", String.valueOf(pageNumber));
        query.put("pageSize", String.valueOf(pageSize));
        return query;
    }

    private static String canonicalQuery(Map<String, String> query) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : new TreeMap<String, String>(query).entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(AliyunOpenApiSigners.percentEncode(entry.getKey()))
                    .append('=')
                    .append(AliyunOpenApiSigners.percentEncode(entry.getValue()));
        }
        return sb.toString();
    }

    private static String sortedHeaderNames(Map<String, String> headers) {
        StringBuilder sb = new StringBuilder();
        for (String name : new TreeMap<String, String>(headers).keySet()) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(name);
        }
        return sb.toString();
    }

    private static String encodePathSegment(String segment) throws IOException {
        return URLEncoder.encode(segment == null ? "" : segment, "UTF-8").replace("+", "%20");
    }

    private String host() {
        if (endpointOverride != null && !endpointOverride.isEmpty()) {
            return endpointOverride;
        }
        return "rocketmq." + regionId + ".aliyuncs.com";
    }
}

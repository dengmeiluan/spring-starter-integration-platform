package io.github.dengmeiluan.infra.aliyun;

import com.aliyuncs.CommonRequest;
import com.aliyuncs.CommonResponse;
import com.aliyuncs.DefaultAcsClient;
import com.aliyuncs.IAcsClient;
import com.aliyuncs.http.MethodType;
import com.aliyuncs.http.ProtocolType;
import com.aliyuncs.profile.DefaultProfile;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 阿里云云监控（CMS）只读封装：AMQP（RabbitMQ）队列的「消息堆积量 / 消费者数量」。
 *
 * <p>2026-11-30 E 项：AMQP ListQueues 只回元数据，不回消息数/消费者数；官方云监控
 * 对 Queue 维度提供 {@code InstanceVhostQueueMessageAccum}（Maximum）与
 * {@code InstanceVhostQueueConsumers}（Value），命名空间 {@code acs_amqp}，
 * 维度 userId/regionId/instanceId/vhostName/queueName。</p>
 *
 * <p>实测（生产 AK）：不带 queueName 维度查询会返回该 vhost 下**所有队列**的数据点，
 * 因此一次 CMS 调用即可覆盖整页队列，无需逐队列打点。userId 由 STS
 * GetCallerIdentity 取得（按 AK 缓存 6h）。只读，永不含凭据。</p>
 */
public final class AliyunCmsQueueMetricsClient {

    private static final String CMS_DOMAIN = "metrics.cn-hangzhou.aliyuncs.com";
    private static final String CMS_VERSION = "2019-01-01";
    private static final String STS_DOMAIN = "sts.aliyuncs.com";
    private static final String STS_VERSION = "2015-04-01";
    private static final String NAMESPACE = "acs_amqp";
    private static final String METRIC_MESSAGES = "InstanceVhostQueueMessageAccum";
    private static final String METRIC_CONSUMERS = "InstanceVhostQueueConsumers";
    private static final long RESULT_TTL_MS = 30_000L;
    private static final long ACCOUNT_TTL_MS = 6 * 3600_000L;

    private static final Map<String, CachedAccount> ACCOUNT_CACHE = new ConcurrentHashMap<String, CachedAccount>();
    private static final Map<String, CachedResult> RESULT_CACHE = new ConcurrentHashMap<String, CachedResult>();

    private final IAcsClient client;
    private final String accessKeyId;
    private final ObjectMapper mapper;

    public AliyunCmsQueueMetricsClient(String accessKeyId, String accessKeySecret, ObjectMapper mapper) {
        this.accessKeyId = accessKeyId;
        this.mapper = mapper;
        this.client = new DefaultAcsClient(DefaultProfile.getProfile("cn-hangzhou", accessKeyId, accessKeySecret));
    }

    /**
     * @return {"metrics": {queueName: {messages, consumers, timestamp}}, "windowMinutes": n, "fetchedAt": ms}
     */
    public Map<String, Object> queueMetrics(String regionId, String instanceId, String vhost, int windowMinutes)
            throws Exception {
        String cacheKey = akTag(accessKeyId) + "|" + regionId + "|" + instanceId + "|" + vhost;
        CachedResult cached = RESULT_CACHE.get(cacheKey);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.at < RESULT_TTL_MS) {
            return cached.value;
        }
        String accountId = accountId();
        int window = windowMinutes <= 0 ? 15 : windowMinutes;
        Map<String, String> dims = new LinkedHashMap<String, String>();
        dims.put("userId", accountId);
        dims.put("regionId", regionId);
        dims.put("instanceId", instanceId);
        dims.put("vhostName", vhost == null || vhost.isEmpty() ? "/" : vhost);
        List<Map<String, Object>> accum = describe(METRIC_MESSAGES, dims, window);
        List<Map<String, Object>> consumers = describe(METRIC_CONSUMERS, dims, window);
        Map<String, Map<String, Object>> messages = latestByQueue(accum, "Maximum");
        Map<String, Map<String, Object>> consumerCounts = latestByQueue(consumers, "Value");
        Map<String, Object> metrics = new LinkedHashMap<String, Object>();
        List<String> names = new ArrayList<String>();
        names.addAll(messages.keySet());
        for (String name : consumerCounts.keySet()) {
            if (!names.contains(name)) {
                names.add(name);
            }
        }
        Collections.sort(names);
        for (String name : names) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            Map<String, Object> a = messages.get(name);
            Map<String, Object> c = consumerCounts.get(name);
            if (a != null) {
                m.put("messages", a.get("value"));
                m.put("messagesAt", a.get("timestamp"));
            }
            if (c != null) {
                m.put("consumers", c.get("value"));
                m.put("consumersAt", c.get("timestamp"));
            }
            metrics.put(name, m);
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("metrics", metrics);
        out.put("windowMinutes", window);
        out.put("fetchedAt", now);
        out.put("metricNames", METRIC_MESSAGES + "," + METRIC_CONSUMERS);
        RESULT_CACHE.put(cacheKey, new CachedResult(now, out));
        return out;
    }

    private List<Map<String, Object>> describe(String metricName, Map<String, String> dims, int windowMinutes)
            throws Exception {
        CommonRequest request = new CommonRequest();
        request.setProtocol(ProtocolType.HTTPS);
        request.setMethod(MethodType.GET);
        request.setDomain(CMS_DOMAIN);
        request.setVersion(CMS_VERSION);
        request.setAction("DescribeMetricList");
        request.putQueryParameter("Namespace", NAMESPACE);
        request.putQueryParameter("MetricName", metricName);
        request.putQueryParameter("Dimensions", mapper.writeValueAsString(dims));
        long end = System.currentTimeMillis();
        long start = end - windowMinutes * 60_000L;
        request.putQueryParameter("StartTime", String.valueOf(start));
        request.putQueryParameter("EndTime", String.valueOf(end));
        request.putQueryParameter("Period", "60");
        request.putQueryParameter("Length", "1000");
        CommonResponse response = client.getCommonResponse(request);
        int status = response.getHttpStatus();
        if (status < 200 || status >= 300) {
            throw new IllegalStateException("CMS DescribeMetricList HTTP " + status + "：" + abbreviate(response.getData()));
        }
        Map<?, ?> root = mapper.readValue(response.getData(), Map.class);
        Object points = root.get("Datapoints");
        if (points instanceof String) {
            points = mapper.readValue((String) points, List.class);
        }
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (points instanceof List) {
            for (Object item : (List<?>) points) {
                if (item instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> row = (Map<String, Object>) item;
                    out.add(row);
                }
            }
        }
        return out;
    }

    /** 每个队列取时间戳最新的一条（Value/Maximum）；无 queueName 的行跳过。 */
    static Map<String, Map<String, Object>> latestByQueue(List<Map<String, Object>> points, String valueKey) {
        Map<String, Map<String, Object>> latest = new LinkedHashMap<String, Map<String, Object>>();
        for (Map<String, Object> point : points) {
            Object queue = point.get("queueName");
            if (queue == null || String.valueOf(queue).trim().isEmpty()) {
                continue;
            }
            String name = String.valueOf(queue);
            long ts = number(point.get("timestamp"));
            Map<String, Object> prev = latest.get(name);
            if (prev != null && number(prev.get("timestamp")) >= ts) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<String, Object>();
            entry.put("value", point.get(valueKey));
            entry.put("timestamp", ts);
            latest.put(name, entry);
        }
        return latest;
    }

    private String accountId() throws Exception {
        String tag = akTag(accessKeyId);
        CachedAccount cached = ACCOUNT_CACHE.get(tag);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.at < ACCOUNT_TTL_MS) {
            return cached.accountId;
        }
        CommonRequest request = new CommonRequest();
        request.setProtocol(ProtocolType.HTTPS);
        request.setMethod(MethodType.POST);
        request.setDomain(STS_DOMAIN);
        request.setVersion(STS_VERSION);
        request.setAction("GetCallerIdentity");
        CommonResponse response = client.getCommonResponse(request);
        int status = response.getHttpStatus();
        if (status < 200 || status >= 300) {
            throw new IllegalStateException("STS GetCallerIdentity HTTP " + status + "：" + abbreviate(response.getData()));
        }
        Map<?, ?> root = mapper.readValue(response.getData(), Map.class);
        Object account = root.get("AccountId");
        if (account == null || String.valueOf(account).trim().isEmpty()) {
            throw new IllegalStateException("STS GetCallerIdentity 未返回 AccountId");
        }
        String value = String.valueOf(account);
        ACCOUNT_CACHE.put(tag, new CachedAccount(now, value));
        return value;
    }

    /** 只用于缓存键/日志关联；不可反解。 */
    private static String akTag(String accessKeyId) {
        return Integer.toHexString(accessKeyId == null ? 0 : accessKeyId.hashCode());
    }

    private static long number(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (RuntimeException e) {
            return 0L;
        }
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 240 ? text : text.substring(0, 240) + "…";
    }

    private static final class CachedAccount {
        final long at;
        final String accountId;

        CachedAccount(long at, String accountId) {
            this.at = at;
            this.accountId = accountId;
        }
    }

    private static final class CachedResult {
        final long at;
        final Map<String, Object> value;

        CachedResult(long at, Map<String, Object> value) {
            this.at = at;
            this.value = value;
        }
    }
}

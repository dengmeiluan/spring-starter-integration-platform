package io.github.dengmeiluan.infra.cloud;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Topic → 云实例「反查定位」（2026-11-27）。
 *
 * <p>背景：资源目录里的 TOPIC 往往是从 Nacos 配置文本里识别出来的，位置只记了配置实例
 * （mse-*），并不等于承载它的 MQ 实例。用户诉求「拿到 topic 打开面板看实时位点」因此落空
 * （ALL 候选打在 Nacos 实例上必然全失败）。本定位器用云 OpenAPI 反查：在某地域的候选
 * 产品实例上逐个试 `topic-detail`，命中即返回 {provider, product, region, instanceId}。</p>
 *
 * <p>约束：全部只读；实例清单与命中结果都带 TTL 缓存（冷启动一次全量扫描后即近零成本）；
 * 并行 6 路、整体预算 {@link #DEADLINE_MS}，超时返回 NOT_FOUND（带 scanned 证据），
 * 绝不无限等待，避免把生产中间件/云 API 拖成 2s+ 页面。</p>
 */
@Component
public class InfrastructureCloudTopicLocator {

    static final long DEADLINE_MS = 2200L;
    private static final long INSTANCE_TTL_MS = 300_000L;
    private static final long HIT_TTL_MS = 120_000L;
    private static final long MISS_TTL_MS = 30_000L;
    private static final int PARALLEL = 6;

    private static final List<String> PRODUCTS = Collections.unmodifiableList(
            Arrays.asList("ALIKAFKA", "ROCKETMQ5", "ONS"));

    private final ObjectProvider<InfrastructureCloudMetadataService> cloudProvider;
    private final Map<String, Instances> instanceCache = new ConcurrentHashMap<String, Instances>();
    private final Map<String, Hit> hitCache = new ConcurrentHashMap<String, Hit>();
    private final AtomicLong generation = new AtomicLong();
    private final ExecutorService pool = Executors.newFixedThreadPool(PARALLEL, runnable -> {
        Thread thread = new Thread(runnable, "infra-topic-locator");
        thread.setDaemon(true);
        return thread;
    });

    public InfrastructureCloudTopicLocator(ObjectProvider<InfrastructureCloudMetadataService> cloudProvider) {
        this.cloudProvider = cloudProvider;
    }

    /** 定位结果；found=false 时 scanned 是「参与尝试的实例数」，用于区分「确定不存在」与「预算内没扫完」。 */
    public Map<String, Object> locate(String topic, String preferredRegion) {
        return locateWith(topic, preferredRegion, "topic-detail", "topic");
    }

    /**
     * 消费组反查（同一套有界并行+缓存）：resourceKey 语义是 CONSUMER_GROUP 时按组名找承载实例，
     * 命中后 consumer-detail 即可拿位点；组名与 topic 名通常不同，不能复用 topic 反查。
     */
    public Map<String, Object> locateConsumer(String groupId, String preferredRegion) {
        return locateWith(groupId, preferredRegion, "consumer-detail", "consumer-group");
    }

    private Map<String, Object> locateWith(String rawName, String preferredRegion, String operation, String kind) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("topic", rawName);
        if (rawName == null || rawName.trim().isEmpty()) {
            out.put("found", Boolean.FALSE);
            out.put("code", "TOPIC_REQUIRED");
            return out;
        }
        InfrastructureCloudMetadataService cloud = cloudProvider.getIfAvailable();
        if (cloud == null) {
            out.put("found", Boolean.FALSE);
            out.put("code", "CLOUD_SERVICE_NOT_ASSEMBLED");
            return out;
        }
        String name = rawName.trim();
        String cacheKey = kind + "|" + name + "|"
                + (preferredRegion == null ? "" : preferredRegion.trim().toLowerCase(Locale.ROOT));
        Hit cached = hitCache.get(cacheKey);
        if (cached != null && !cached.isExpired()) {
            return cached.toMap();
        }
        long started = System.currentTimeMillis();
        long deadline = started + DEADLINE_MS;
        int scanned = 0;
        boolean timedOut = false;
        for (String region : regions(preferredRegion)) {
            for (String product : PRODUCTS) {
                List<String> instances = instances(cloud, region, product, deadline);
                List<Future<Map<String, Object>>> futures = new ArrayList<Future<Map<String, Object>>>();
                for (final String instanceId : instances) {
                    futures.add(pool.submit(() -> tryOne(cloud, region, product, instanceId, name, operation)));
                }
                for (Future<Map<String, Object>> future : futures) {
                    long remaining = deadline - System.currentTimeMillis();
                    if (remaining <= 0) {
                        timedOut = true;
                        break;
                    }
                    scanned++;
                    try {
                        Map<String, Object> hit = future.get(remaining, TimeUnit.MILLISECONDS);
                        if (hit != null) {
                            Map<String, Object> result = success(hit, region, product, name, scanned, started);
                            hitCache.put(cacheKey, new Hit(result, System.currentTimeMillis() + HIT_TTL_MS));
                            return result;
                        }
                    } catch (Exception ignored) {
                        // 单个实例超时/报错不致命：继续下一个
                    }
                }
                if (timedOut) {
                    break;
                }
            }
            if (timedOut) {
                break;
            }
        }
        Map<String, Object> miss = new LinkedHashMap<String, Object>();
        miss.put("topic", name);
        miss.put("found", Boolean.FALSE);
        miss.put("code", timedOut ? "TOPIC_LOCATE_BUDGET_EXCEEDED"
                : ("consumer-group".equals(kind) ? "CONSUMER_GROUP_NOT_FOUND" : "TOPIC_NOT_FOUND"));
        miss.put("scanned", scanned);
        miss.put("ms", System.currentTimeMillis() - started);
        hitCache.put(cacheKey, new Hit(miss, System.currentTimeMillis() + MISS_TTL_MS));
        return miss;
    }

    /** 清空缓存（连接/凭据变更后由调用方触发；返回被清条目数）。 */
    public int invalidate() {
        int size = instanceCache.size() + hitCache.size();
        instanceCache.clear();
        hitCache.clear();
        generation.incrementAndGet();
        return size;
    }

    private List<String> regions(String preferred) {
        Set<String> regions = new LinkedHashSet<String>();
        if (preferred != null && !preferred.trim().isEmpty()) {
            regions.add(preferred.trim().toLowerCase(Locale.ROOT));
        }
        String configured = System.getProperty("infra.cloud.topic-locator.regions", "cn-shanghai");
        for (String region : configured.split(",")) {
            if (!region.trim().isEmpty()) {
                regions.add(region.trim().toLowerCase(Locale.ROOT));
            }
        }
        return new ArrayList<String>(regions);
    }

    private List<String> instances(InfrastructureCloudMetadataService cloud, String region, String product,
                                   long deadline) {
        String key = region + "|" + product;
        Instances cached = instanceCache.get(key);
        if (cached != null && cached.expiresAt > System.currentTimeMillis()) {
            return cached.ids;
        }
        if (deadline - System.currentTimeMillis() <= 0) {
            return Collections.emptyList();
        }
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("region", region);
        args.put("limit", 100);
        args.put("offset", 0);
        List<String> ids = Collections.emptyList();
        try {
            Map<String, Object> result = cloud.query("aliyun", product, "instances", args);
            if (result.get("code") == null && !InfrastructureResourceCloudDetailService.hasErrorEnvelope(result)) {
                ids = collectInstanceIds(result.get("result"));
            }
        } catch (IllegalArgumentException ignored) {
            // 该产品不支持 instances（如 ONS 参数形态），按空清单处理
        }
        instanceCache.put(key, new Instances(ids, System.currentTimeMillis() + INSTANCE_TTL_MS));
        return ids;
    }

    /** 命中判定用 detail 直接问（1 实例 1 次调用），不拉全量清单。 */
    private Map<String, Object> tryOne(InfrastructureCloudMetadataService cloud, String region, String product,
                                       String instanceId, String name, String operation) {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("region", region);
        args.put("instanceId", instanceId);
        args.put("consumer-detail".equals(operation) ? "groupId" : "topic", name);
        try {
            Map<String, Object> result = cloud.query("aliyun", product, operation, args);
            if (result.get("code") != null || result.get("available") == Boolean.FALSE) {
                return null;
            }
            if (InfrastructureResourceCloudDetailService.hasErrorEnvelope(result)) {
                return null;
            }
            Object payload = result.get("result");
            if (payload == null) {
                return null;
            }
            Map<String, Object> hit = new LinkedHashMap<String, Object>();
            hit.put("instanceId", instanceId);
            hit.put("product", product);
            hit.put("region", region);
            return hit;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static Map<String, Object> success(Map<String, Object> hit, String region, String product,
                                               String topic, int scanned, long started) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("topic", topic);
        out.put("found", Boolean.TRUE);
        out.put("provider", "aliyun");
        out.put("product", product);
        out.put("region", region);
        out.put("instanceId", hit.get("instanceId"));
        out.put("scanned", scanned);
        out.put("ms", System.currentTimeMillis() - started);
        return out;
    }

    /** 递归收集实例 id：各家 tea 模型的 JSON 键大小写不一（InstanceId / instanceId）。 */
    static List<String> collectInstanceIds(Object node) {
        Set<String> ids = new LinkedHashSet<String>();
        walk(node, ids);
        return new ArrayList<String>(ids);
    }

    private static void walk(Object node, Set<String> ids) {
        if (node instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) node).entrySet()) {
                String key = String.valueOf(entry.getKey());
                Object value = entry.getValue();
                if (("instanceid".equals(key.toLowerCase(Locale.ROOT))) && value instanceof String
                        && !((String) value).trim().isEmpty()) {
                    ids.add(((String) value).trim());
                }
                walk(value, ids);
            }
            return;
        }
        if (node instanceof List) {
            for (Object item : (List<?>) node) {
                walk(item, ids);
            }
        }
    }

    private static final class Instances {
        final List<String> ids;
        final long expiresAt;

        Instances(List<String> ids, long expiresAt) {
            this.ids = ids;
            this.expiresAt = expiresAt;
        }
    }

    private static final class Hit {
        final Map<String, Object> payload;
        final long expiresAt;

        Hit(Map<String, Object> payload, long expiresAt) {
            this.payload = payload;
            this.expiresAt = expiresAt;
        }

        boolean isExpired() {
            return System.currentTimeMillis() > expiresAt;
        }

        Map<String, Object> toMap() {
            return new LinkedHashMap<String, Object>(payload);
        }
    }
}

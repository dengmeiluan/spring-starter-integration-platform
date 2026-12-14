package io.github.dengmeiluan.infra.cloud;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import jakarta.annotation.PreDestroy;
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

    static final long DEADLINE_MS = 1750L;
    private static final long INSTANCE_TTL_MS = 300_000L;
    private static final long HIT_TTL_MS = 120_000L;
    private static final long MISS_TTL_MS = 30_000L;
    private static final int PARALLEL = 6;

    /**
     * 2026-11-28：反查候选补腾讯云。此前只跑 aliyun 的 ALIKAFKA/ROCKETMQ5/ONS，
     * 腾讯云承载的 Topic/消费组（TROCKET/CKAFKA）永远定位不到——表现为
     * 「腾讯云 MQ 资源打开抽屉没有实时数据」。产品与厂商绑定：同一个 product 名
     * 在不同厂商下语义不同（如 KAFKA 在阿里叫 ALIKAFKA、腾讯叫 CKAFKA）。
     */
    static final Map<String, List<String>> PRODUCTS_BY_PROVIDER;

    static {
        Map<String, List<String>> map = new LinkedHashMap<String, List<String>>();
        map.put("aliyun", Collections.unmodifiableList(
                Arrays.asList("ALIKAFKA", "ROCKETMQ5", "ONS")));
        map.put("tencent", Collections.unmodifiableList(
                Arrays.asList("TROCKET", "CKAFKA")));
        PRODUCTS_BY_PROVIDER = Collections.unmodifiableMap(map);
    }

    private final ObjectProvider<InfrastructureCloudMetadataService> cloudProvider;
    private final Cache<String, Instances> instanceCache = Caffeine.newBuilder()
            .maximumSize(2048)
            .expireAfterWrite(INSTANCE_TTL_MS, TimeUnit.MILLISECONDS)
            .build();
    private final Cache<String, Map<String, String>> instanceNames = Caffeine.newBuilder()
            .maximumSize(2048)
            .expireAfterWrite(INSTANCE_TTL_MS, TimeUnit.MILLISECONDS)
            .build();
    private final Cache<String, Map<String, String>> instanceEnvTags = Caffeine.newBuilder()
            .maximumSize(2048)
            .expireAfterWrite(INSTANCE_TTL_MS, TimeUnit.MILLISECONDS)
            .build();
    private final Cache<String, Hit> hitCache = Caffeine.newBuilder()
            .maximumSize(4096)
            .expireAfterWrite(HIT_TTL_MS, TimeUnit.MILLISECONDS)
            .build();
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
        return locateWith(topic, preferredRegion, "topic-detail", "topic", null, null);
    }

    /**
     * 环境限定的定位（2026-11-30 用户实报）：资源位置只记 Nacos（mse-*）时，用
     * **命名空间/环境**推断承载它的云实例——只试实例名带该环境线索的实例
     * （prd-rmq-* / qa2-rmq-5-tx / uat2-*）。productFamily 收窄候选产品，
     * 防止 ROCKETMQ 资源被同名 Kafka 组「命中」（生产实测：ROCKETMQ 组被定位到
     * alikafka_pre-*，属错误产品的数据冒充）。
     */
    public Map<String, Object> locate(String topic, String preferredRegion, String environment,
                                      String productFamily) {
        return locateWith(topic, preferredRegion, "topic-detail", "topic", environment, productFamily);
    }

    /**
     * 消费组反查（同一套有界并行+缓存）：resourceKey 语义是 CONSUMER_GROUP 时按组名找承载实例，
     * 命中后 consumer-detail 即可拿位点；组名与 topic 名通常不同，不能复用 topic 反查。
     */
    public Map<String, Object> locateConsumer(String groupId, String preferredRegion) {
        return locateWith(groupId, preferredRegion, "consumer-detail", "consumer-group", null, null);
    }

    public Map<String, Object> locateConsumer(String groupId, String preferredRegion, String environment,
                                              String productFamily) {
        return locateWith(groupId, preferredRegion, "consumer-detail", "consumer-group", environment, productFamily);
    }

    private Map<String, Object> locateWith(String rawName, String preferredRegion, String operation, String kind) {
        return locateWith(rawName, preferredRegion, operation, kind, null, null);
    }

    private Map<String, Object> locateWith(String rawName, String preferredRegion, String operation, String kind,
                                           String environment, String productFamily) {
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
                + (preferredRegion == null ? "" : preferredRegion.trim().toLowerCase(Locale.ROOT))
                + "|" + (environment == null ? "" : environment.trim().toLowerCase(Locale.ROOT))
                + "|" + (productFamily == null ? "" : productFamily.trim().toUpperCase(Locale.ROOT));
        Hit cached = hitCache.getIfPresent(cacheKey);
        if (cached != null && !cached.isExpired()) {
            return cached.toMap();
        }
        long started = System.currentTimeMillis();
        long deadline = Math.min(started + DEADLINE_MS, InfrastructureCancelContext.deadlineMillis());
        int scanned = 0;
        boolean timedOut = false;
        String env = environment == null ? "" : environment.trim().toLowerCase(Locale.ROOT);
        for (String[] target : targets(preferredRegion)) {
            InfrastructureCancelContext.checkCancelled();
            final String provider = target[0];
            final String region = target[1];
            for (String product : products(provider, productFamily)) {
                InfrastructureCancelContext.checkCancelled();
                List<String> instances = environmentScoped(cloud, provider, region, product, env, deadline);
                List<Future<Map<String, Object>>> futures = new ArrayList<Future<Map<String, Object>>>();
                for (final String instanceId : instances) {
                    futures.add(pool.submit(InfrastructureCancelContext.wrapCallable(
                            () -> tryOne(cloud, provider, region, product, instanceId, name, operation))));
                }
                try {
                    for (Future<Map<String, Object>> future : futures) {
                        InfrastructureCancelContext.checkCancelled();
                        long remaining = deadline - System.currentTimeMillis();
                        if (remaining <= 0) {
                            timedOut = true;
                            break;
                        }
                        scanned++;
                        try {
                            Map<String, Object> hit = future.get(remaining, TimeUnit.MILLISECONDS);
                            if (hit != null) {
                                Map<String, Object> result = success(hit, provider, region, product, name, scanned, started);
                                hitCache.put(cacheKey, new Hit(result, System.currentTimeMillis() + HIT_TTL_MS));
                                return result;
                            }
                        } catch (Exception ignored) {
                            // 单个实例超时/报错不致命：继续下一个
                        }
                    }
                } finally {
                    for (Future<Map<String, Object>> future : futures) {
                        if (!future.isDone()) {
                            future.cancel(true);
                        }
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
        if (!env.isEmpty()) {
            miss.put("environment", env);
        }
        if (productFamily != null && !productFamily.trim().isEmpty()) {
            miss.put("productFamily", productFamily.trim().toUpperCase(Locale.ROOT));
        }
        // 「为什么没定位到」要有证据：把该环境参与判定的实例名/环境标签带回（最多 12 条）。
        List<Map<String, Object>> evidence = new ArrayList<Map<String, Object>>();
        for (String[] target : targets(preferredRegion)) {
            for (String product : products(target[0], productFamily)) {
                Map<String, Object> row = instanceEvidence(target[0], target[1], product);
                if (row != null) {
                    evidence.add(row);
                }
            }
        }
        if (!evidence.isEmpty()) {
            miss.put("instanceEvidence", evidence);
        }
        hitCache.put(cacheKey, new Hit(miss, System.currentTimeMillis() + MISS_TTL_MS));
        return miss;
    }

    /** 清空缓存（连接/凭据变更后由调用方触发；返回被清条目数）。 */
    public int invalidate() {
        int size = Math.toIntExact(instanceCache.estimatedSize() + hitCache.estimatedSize());
        instanceCache.invalidateAll();
        instanceNames.invalidateAll();
        instanceEnvTags.invalidateAll();
        hitCache.invalidateAll();
        generation.incrementAndGet();
        return size;
    }

    @PreDestroy
    void close() {
        pool.shutdownNow();
        invalidate();
    }

    /**
     * (provider, region) 候选。优先用资源自身 region（cn-* 归阿里、ap-* 归腾讯），
     * 再补各厂商配置的默认区——两家的地域命名不同，不能拿同一个字符串两边都试。
     */
    List<String[]> targets(String preferred) {
        List<String[]> out = new ArrayList<String[]>();
        String pref = preferred == null ? "" : preferred.trim().toLowerCase(Locale.ROOT);
        if (!pref.isEmpty()) {
            if (pref.startsWith("cn-")) {
                out.add(new String[]{"aliyun", pref});
            } else if (pref.startsWith("ap-")) {
                out.add(new String[]{"tencent", pref});
            }
        }
        for (String[] pair : new String[][]{
                {"aliyun", "infra.cloud.topic-locator.regions", "cn-shanghai"},
                {"tencent", "infra.cloud.topic-locator.tencent-regions", "ap-shanghai"}}) {
            for (String region : System.getProperty(pair[1], pair[2]).split(",")) {
                String r = region.trim().toLowerCase(Locale.ROOT);
                if (r.isEmpty()) {
                    continue;
                }
                boolean exists = false;
                for (String[] existing : out) {
                    if (existing[0].equals(pair[0]) && existing[1].equals(r)) {
                        exists = true;
                        break;
                    }
                }
                if (!exists) {
                    out.add(new String[]{pair[0], r});
                }
            }
        }
        return out;
    }

    private List<String> instances(InfrastructureCloudMetadataService cloud, String provider, String region,
                                   String product, long deadline) {
        String key = provider + "|" + region + "|" + product;
        Instances cached = instanceCache.getIfPresent(key);
        if (cached != null) {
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
            Map<String, Object> result = cloud.query(provider, product, "instances", args);
            if (result.get("code") == null && !InfrastructureResourceCloudDetailService.hasErrorEnvelope(result)) {
                ids = collectInstanceIds(result.get("result"));
                instanceNames.put(key, collectInstanceNames(result.get("result")));
                instanceEnvTags.put(key, collectEnvTags(result.get("result")));
            }
        } catch (IllegalArgumentException ignored) {
            // 该产品不支持 instances（如 ONS 参数形态），按空清单处理
        }
        instanceCache.put(key, new Instances(ids, System.currentTimeMillis() + INSTANCE_TTL_MS));
        return ids;
    }

    /**
     * 环境限定的实例候选（2026-11-30 用户实报「按 Nacos 命名空间推断实例」）：
     * 资源位置只记 mse-*（Nacos），但命名空间 prd/qa/uat 已指明环境；云实例清单里
     * 环境证据（实例名 prd-rmq-* / qa2-* / uat2-*，或标签 rmq.env=prd）匹配的一律优先。
     *
     * <p>有证据却无一匹配 → 返回空：该环境在这家云没有承载实例。宁可不定位，
     * 也不拿另一环境的实例顶替——这正是「prod/qa 混用」要根除的行为。</p>
     */
    private List<String> environmentScoped(InfrastructureCloudMetadataService cloud, String provider,
                                           String region, String product, String env, long deadline) {
        List<String> ids = instances(cloud, provider, region, product, deadline);
        if (env.isEmpty() || ids.isEmpty()) {
            return ids;
        }
        String key = provider + "|" + region + "|" + product;
        Map<String, String> names = instanceNames.getIfPresent(key);
        Map<String, String> envTags = instanceEnvTags.getIfPresent(key);
        boolean hasEvidence = (names != null && !names.isEmpty()) || (envTags != null && !envTags.isEmpty());
        if (!hasEvidence) {
            return ids;
        }
        List<String> matched = new ArrayList<String>();
        for (String id : ids) {
            String tagEnv = envTags == null ? null : envTags.get(id);
            String normalized = InfrastructureResourceCloudDetailService.normalizeEnvironment(tagEnv);
            if (!env.equals(normalized)) {
                String instanceName = names == null ? null : names.get(id);
                normalized = InfrastructureResourceCloudDetailService.normalizeEnvironment(
                        hintOf(instanceName));
            }
            if (env.equals(normalized)) {
                matched.add(id);
            }
        }
        return matched;
    }

    private static String hintOf(String instanceName) {
        return instanceName == null ? null
                : InfrastructureResourceCloudDetailService.environmentHintOf(instanceName);
    }

    /** 定位证据：参与判定的实例名与环境标签（最多 12 条），供 UI 说清「为何没定位到」。 */
    private Map<String, Object> instanceEvidence(String provider, String region, String product) {
        String key = provider + "|" + region + "|" + product;
        Map<String, String> names = instanceNames.getIfPresent(key);
        if (names == null || names.isEmpty()) {
            return null;
        }
        Map<String, String> envTags = instanceEnvTags.getIfPresent(key);
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        for (Map.Entry<String, String> entry : names.entrySet()) {
            if (rows.size() >= 12) {
                break;
            }
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("instanceId", entry.getKey());
            row.put("instanceName", entry.getValue());
            String tagEnv = envTags == null ? null : envTags.get(entry.getKey());
            if (tagEnv != null) {
                row.put("envTag", tagEnv);
            }
            rows.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("product", product);
        out.put("region", region);
        out.put("instances", rows);
        return out;
    }

    /** 实例清单里收集 id→name（各家键大小写不一：InstanceId/instanceId、InstanceName/instanceName）。 */
    static Map<String, String> collectInstanceNames(Object node) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        walkNames(node, out);
        return out;
    }

    private static void walkNames(Object node, Map<String, String> out) {
        if (node instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) node;
            String id = null;
            String name = null;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey()).toLowerCase(Locale.ROOT);
                Object value = entry.getValue();
                if (!(value instanceof String)) {
                    continue;
                }
                if ("instanceid".equals(key)) {
                    id = ((String) value).trim();
                } else if ("instancename".equals(key)) {
                    name = ((String) value).trim();
                }
            }
            if (id != null && !id.isEmpty() && name != null && !name.isEmpty()) {
                out.put(id, name);
            }
            for (Object value : map.values()) {
                walkNames(value, out);
            }
            return;
        }
        if (node instanceof List) {
            for (Object item : (List<?>) node) {
                walkNames(item, out);
            }
        }
    }

    /** 实例清单里收集 id→环境标签（阿里云 rmq.env=prd；键大小写不敏感）。 */
    static Map<String, String> collectEnvTags(Object node) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        walkEnvTags(node, out);
        return out;
    }

    private static void walkEnvTags(Object node, Map<String, String> out) {
        if (node instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) node;
            String id = null;
            String env = null;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey()).toLowerCase(Locale.ROOT);
                Object value = entry.getValue();
                if ("instanceid".equals(key) && value instanceof String) {
                    id = ((String) value).trim();
                } else if ("tags".equals(key) && value instanceof List) {
                    for (Object tag : (List<?>) value) {
                        if (!(tag instanceof Map)) {
                            continue;
                        }
                        Object tagKey = ((Map<?, ?>) tag).get("key");
                        Object tagValue = ((Map<?, ?>) tag).get("value");
                        if (tagKey != null && tagValue != null
                                && String.valueOf(tagKey).toLowerCase(Locale.ROOT).contains("env")) {
                            env = String.valueOf(tagValue).trim();
                        }
                    }
                }
            }
            if (id != null && !id.isEmpty() && env != null && !env.isEmpty()) {
                out.put(id, env);
            }
            for (Object value : map.values()) {
                walkEnvTags(value, out);
            }
            return;
        }
        if (node instanceof List) {
            for (Object item : (List<?>) node) {
                walkEnvTags(item, out);
            }
        }
    }

    /** 产品族收窄：ROCKETMQ / KAFKA / RABBITMQ 只试对应产品，避免跨产品同名命中。 */    static List<String> products(String provider, String productFamily) {
        List<String> all = PRODUCTS_BY_PROVIDER.get(provider);
        if (productFamily == null || productFamily.trim().isEmpty() || all == null) {
            return all;
        }
        String family = productFamily.trim().toUpperCase(Locale.ROOT);
        List<String> allowed;
        if ("ROCKETMQ".equals(family)) {
            allowed = "aliyun".equals(provider)
                    ? Arrays.asList("ROCKETMQ5", "ONS") : Arrays.asList("TROCKET");
        } else if ("KAFKA".equals(family)) {
            allowed = "aliyun".equals(provider) ? Arrays.asList("ALIKAFKA") : Arrays.asList("CKAFKA");
        } else if ("RABBITMQ".equals(family)) {
            allowed = "aliyun".equals(provider) ? Arrays.asList("AMQP") : Arrays.asList("TRABBIT");
        } else {
            return all;
        }
        List<String> filtered = new ArrayList<String>();
        for (String product : all) {
            if (allowed.contains(product)) {
                filtered.add(product);
            }
        }
        return filtered.isEmpty() ? all : filtered;
    }

    /** 命中判定用 detail 直接问（1 实例 1 次调用），不拉全量清单。 */
    private Map<String, Object> tryOne(InfrastructureCloudMetadataService cloud, String provider, String region,
                                       String product, String instanceId, String name, String operation) {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("region", region);
        args.put("instanceId", instanceId);
        args.put("consumer-detail".equals(operation) ? "groupId" : "topic", name);
        try {
            Map<String, Object> result = cloud.query(provider, product, operation, args);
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

    private static Map<String, Object> success(Map<String, Object> hit, String provider, String region,
                                               String product, String topic, int scanned, long started) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("topic", topic);
        out.put("found", Boolean.TRUE);
        out.put("provider", provider);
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

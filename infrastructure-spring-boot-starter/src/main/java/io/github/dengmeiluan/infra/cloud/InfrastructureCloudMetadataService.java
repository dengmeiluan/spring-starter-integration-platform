package io.github.dengmeiluan.infra.cloud;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.aliyun.AliyunAmqpSdkClient;
import io.github.dengmeiluan.infra.aliyun.AliyunCmsQueueMetricsClient;
import io.github.dengmeiluan.infra.aliyun.AliyunKafkaSdkClient;
import io.github.dengmeiluan.infra.aliyun.AliyunOnsSdkClient;
import io.github.dengmeiluan.infra.aliyun.AliyunRocketMq5SdkClient;
import io.github.dengmeiluan.infra.aliyun.AliyunVervericaSdkClient;
import io.github.dengmeiluan.infra.config.InfrastructureCloudApiProperties;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.tencent.TencentOpenApiClient;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.RemovalCause;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 云 OpenAPI 只读兜底取证（2026-11-27）。
 *
 * <p>定位：当控制台不可达 / 中间件直连失败（SOURCE_PARTIAL、TIMEOUT、UNREACHABLE）时，
 * 用云厂商 OpenAPI 拿「实例/Topic/消费组/队列」等元数据。**只有只读动作**，无任何写路径。</p>
 *
 * <p>凭据：{@code infrastructure.cloud-api.<aliyun|tencent>.(test|prod)}，按环境取域
 * （prod/prd → prod，其余 → test）。未配置时结构化返回 {@code available:false}（不是报错，
 * 也不是空列表——三条语义必须分开）。</p>
 */
@Component
public class InfrastructureCloudMetadataService {

    public static final String PROVIDER_ALIYUN = "aliyun";
    public static final String PROVIDER_TENCENT = "tencent";

    private static final Pattern REGION = Pattern.compile("^[a-z][a-z0-9-]{2,40}$");
    private static final Pattern INSTANCE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$");
    /**
     * 2026-11-30：原上限 200 与调用方分页冲突——腾讯 CKAFKA 单实例 998 topic / 1632 组、
     * TRABBIT 400 队列，reader 按 100/页翻到 offset=300 即被 400 拒绝，异常被吞后只入
     * 前 300 条（生产实测 catalog=171..300 vs cloud=998）。offset 是只读游标，
     * 放到 5000（reader MAX_PAGES×PAGE_SIZE 的最大可达值）即可覆盖现有规模。
     */
    private static final int MAX_PAGE = 5000;
    private static final int TROCKET_CLIENT_CAP = 10;
    static final long TROCKET_GROUP_TOPICS_DEADLINE_MS = 1500L;
    static final long QUERY_CACHE_TTL_MS = 20_000L;
    private static final int MAX_QUERY_CACHE_ENTRIES = 512;
    private static final int MAX_CLIENT_CACHE_ENTRIES = 64;
    private final InfrastructureCloudApiProperties properties;
    private final ObjectMapper objectMapper;
    private final Cache<String, Map<String, Object>> queryCache = Caffeine.newBuilder()
            .maximumSize(MAX_QUERY_CACHE_ENTRIES)
            .expireAfterWrite(QUERY_CACHE_TTL_MS, TimeUnit.MILLISECONDS)
            .build();
    private final Cache<String, Object> sdkClientCache = Caffeine.newBuilder()
            .maximumSize(MAX_CLIENT_CACHE_ENTRIES)
            .expireAfterWrite(30, TimeUnit.MINUTES)
            .removalListener((String key, Object client, RemovalCause cause) -> closeClientQuietly(client))
            .build();
    private final ExecutorService trocketFanoutPool = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("infra-trocket-group-topics-", 0).factory());

    public InfrastructureCloudMetadataService(InfrastructureCloudApiProperties properties,
                                              ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    /** 四个域的配置态（只回布尔与提示，不含任何密钥）。 */
    public Map<String, Object> availability() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("aliyun", domainState(properties.getAliyun().getTest(), properties.getAliyun().getProd()));
        out.put("tencent", domainState(properties.getTencent().getTest(), properties.getTencent().getProd()));
        out.put("products", new LinkedHashMap<String, Object>() {{
            put(PROVIDER_ALIYUN, new String[]{"ROCKETMQ5", "ONS", "AMQP", "ALIKAFKA", "VERVERICA"});
            put(PROVIDER_TENCENT, new String[]{"TROCKET", "CKAFKA", "TRABBIT"});
        }});
        return out;
    }

    private static Map<String, Object> domainState(InfrastructureCloudApiProperties.Credential test,
                                                   InfrastructureCloudApiProperties.Credential prod) {
        Map<String, Object> d = new LinkedHashMap<String, Object>();
        d.put("testConfigured", test.isConfigured());
        d.put("prodConfigured", prod.isConfigured());
        return d;
    }

    /**
     * 只读查询入口。参数键：region（必填）、instanceId（部分操作必填）、virtualHost（AMQP 队列可选）、
     * limit/offset（默认 20/0，上限 200）。
     */
    public Map<String, Object> query(String provider, String product, String operation, Map<String, Object> args) {
        String p = lower(provider);
        String prod = upper(product);
        String op = lower(operation);
        String environment = str(args, "environment");
        String cloudAccountEnv = str(args, "cloudAccountEnv");
        String region = requireRegion(str(args, "region"));
        int limit = boundedInt(args, "limit", 20);
        int offset = Math.max(0, boundedInt(args, "offset", 0));
        String instanceId = str(args, "instanceId");
        String workspace = str(args, "workspace");
        String namespace = str(args, "namespace");
        String deploymentId = str(args, "deploymentId");
        String jobId = str(args, "jobId");
        // 参数校验先于凭据门：未配置域时也要把「缺 instanceId / region 非法」如实报出来，
        // 否则用户配置完凭据才发现参数错了，两轮试错。
        boolean needsInstance = "topics".equals(op) || "consumer-groups".equals(op)
                || "queues".equals(op) || "virtual-hosts".equals(op) || "consumers".equals(op)
                || "queue-metrics".equals(op) || "consumer-connections".equals(op)
                || "consumer-client-topics".equals(op) || "consumer-subscriptions".equals(op)
                || "topic-detail".equals(op) || "topic-subscriptions".equals(op)
                || "consumer-detail".equals(op)
                || "consumer-lag".equals(op) || "consumer-members".equals(op);
        if (needsInstance) {
            instanceId = requireInstance(instanceId);
        }
        // 组/主题参数同属「先校验后凭据门」：未配置凭据时也要如实报缺参，否则用户配完
        // AK/SK 才发现参数不全，白跑一轮。
        if ("consumer-detail".equals(op) || "consumer-lag".equals(op)
                || "consumer-members".equals(op) || "consumer-connections".equals(op)
                || "consumer-client-topics".equals(op) || "consumer-subscriptions".equals(op)) {
            requireGroup(str(args, "groupId"));
        }
        if ("topic-detail".equals(op) || "topic-subscriptions".equals(op)) {
            requireTopic(str(args, "topic"));
        }
        // Ververica（Flink）无 instanceId 概念，定位靠 workspace；缺参同样先于凭据门报出。
        if (PROVIDER_ALIYUN.equals(p) && "VERVERICA".equals(prod)
                && ("deployments".equals(op) || "jobs".equals(op)
                || "deployment-detail".equals(op) || "job-detail".equals(op))) {
            workspace = requireText(workspace, "workspace", "Ververica 读动作需要 workspace（工作空间名）");
            namespace = requireText(namespace, "namespace",
                    "Ververica 读动作需要 namespace（项目空间；官方 API 必填）");
            if ("deployment-detail".equals(op)) {
                requireText(deploymentId, "deploymentId", "deployment-detail 需要 deploymentId");
            }
            if ("job-detail".equals(op)) {
                requireText(jobId, "jobId", "job-detail 需要 jobId");
            }
        }

        InfrastructureCloudApiProperties.Credential credential = credential(p, environment, cloudAccountEnv);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("provider", p);
        out.put("product", prod);
        out.put("operation", op);
        out.put("environment", environment == null ? "" : environment);
        out.put("region", region);
        if (!credential.isConfigured()) {
            out.put("available", Boolean.FALSE);
            out.put("code", "CLOUD_API_NOT_CONFIGURED");
            out.put("hint", "该域的云 OpenAPI 凭据未配置（infrastructure.cloud-api." + p
                    + ".test|prod.enabled/access-key-id/access-key-secret）；"
                    + "未配置时本端点不发起任何云调用");
            return out;
        }
        String virtualHost = str(args, "virtualHost");
        String topic = str(args, "topic");
        String groupId = str(args, "groupId");
        String nextToken = str(args, "nextToken");
        String cacheKey = buildQueryCacheKey(p, prod, op, credential, region, instanceId, virtualHost,
                topic, groupId, workspace, namespace, deploymentId, jobId, nextToken, limit, offset);
        long now = System.currentTimeMillis();
        Map<String, Object> cached = queryCache.getIfPresent(cacheKey);
        if (cached != null) {
            return new LinkedHashMap<String, Object>(cached);
        }
        out.put("available", Boolean.TRUE);
        Object result;
        try {
            InfrastructureCancelContext.checkCancelled();
            result = dispatch(p, prod, op, region, instanceId, virtualHost,
                    topic, groupId, workspace, namespace,
                    deploymentId, jobId, nextToken, limit, offset, credential);
        } catch (Exception e) {
            out.put("available", Boolean.TRUE);
            out.put("code", "CLOUD_API_FAILED");
            out.put("message", abbreviate(e.getMessage()));
            return out;
        }
        out.put("result", result);
        if (!isErrorPayload(result)) {
            cacheQueryResult(cacheKey, out, now);
        }
        return new LinkedHashMap<String, Object>(out);
    }

    /**
     * TROCKET 组→订阅 Topic：ListClients(20) → 在总截止时间（{@link #TROCKET_GROUP_TOPICS_DEADLINE_MS}）内
     * 有界并行拉取每个 ClientId 的 DescribeConsumerClient.TopicList（最多 10 个客户端），
     * 超预算立即收尾并置 {@code truncated=true}。
     */
    private Map<String, Object> trocketGroupTopics(final TencentOpenApiClient client, final String instanceId,
                                                   final String groupId) throws IOException {
        InfrastructureCancelContext.checkCancelled();
        long deadline = Math.min(
                System.currentTimeMillis() + TROCKET_GROUP_TOPICS_DEADLINE_MS,
                InfrastructureCancelContext.deadlineMillis());
        String listJson = client.describeTrocketConsumerClients(instanceId, groupId, 20, 0);
        Map<?, ?> listRoot = objectMapper.readValue(listJson, Map.class);
        Map<?, ?> listResp = asMap(listRoot.get("Response"), listRoot);
        Object data = listResp.get("Data");
        List<String> clientIds = new ArrayList<String>();
        boolean truncated = false;
        if (data instanceof List) {
            for (Object item : (List<?>) data) {
                if (!(item instanceof Map)) {
                    continue;
                }
                Object clientId = ((Map<?, ?>) item).get("ClientId");
                if (clientId == null) {
                    continue;
                }
                if (clientIds.size() >= TROCKET_CLIENT_CAP) {
                    truncated = true;
                    break;
                }
                clientIds.add(String.valueOf(clientId));
            }
        }
        List<Future<String>> futures = new ArrayList<Future<String>>(clientIds.size());
        for (final String cid : clientIds) {
            futures.add(trocketFanoutPool.submit(InfrastructureCancelContext.wrapCallable(
                    new Callable<String>() {
                        @Override
                        public String call() throws Exception {
                            InfrastructureCancelContext.checkCancelled();
                            return client.describeTrocketConsumerClient(instanceId, groupId, cid);
                        }
                    })));
        }
        Map<String, Map<String, Object>> byTopic = new LinkedHashMap<String, Map<String, Object>>();
        int scanned = 0;
        try {
            for (Future<String> future : futures) {
                InfrastructureCancelContext.checkCancelled();
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0L) {
                    truncated = true;
                    break;
                }
                String detailJson;
                try {
                    detailJson = future.get(remaining, TimeUnit.MILLISECONDS);
                } catch (java.util.concurrent.TimeoutException timeout) {
                    truncated = true;
                    break;
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    truncated = true;
                    break;
                } catch (java.util.concurrent.ExecutionException ignored) {
                    // 单个客户端详情失败不阻断其余客户端
                    continue;
                }
                scanned++;
                Map<?, ?> detailRoot = objectMapper.readValue(detailJson, Map.class);
                Map<?, ?> detailResp = asMap(detailRoot.get("Response"), detailRoot);
                Object topicList = detailResp.get("TopicList");
                if (!(topicList instanceof List)) {
                    continue;
                }
                for (Object topicNode : (List<?>) topicList) {
                    if (!(topicNode instanceof Map)) {
                        continue;
                    }
                    Map<?, ?> topic = (Map<?, ?>) topicNode;
                    Object name = topic.get("Topic");
                    if (name == null) {
                        continue;
                    }
                    String key = String.valueOf(name);
                    Map<String, Object> row = byTopic.get(key);
                    if (row == null) {
                        row = new LinkedHashMap<String, Object>();
                        row.put("TopicName", key);
                        row.put("ConsumerLag", topic.get("ConsumerLag"));
                        row.put("QueueNum", topic.get("QueueNum"));
                        row.put("SubString", topic.get("SubString"));
                        row.put("LastUpdateTime", topic.get("LastUpdateTime"));
                        byTopic.put(key, row);
                    } else {
                        Object lag = topic.get("ConsumerLag");
                        Object current = row.get("ConsumerLag");
                        if (lag instanceof Number && (!(current instanceof Number)
                                || ((Number) lag).longValue() > ((Number) current).longValue())) {
                            row.put("ConsumerLag", lag);
                        }
                    }
                }
            }
        } finally {
            for (Future<String> future : futures) {
                if (!future.isDone()) {
                    future.cancel(true);
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("topics", new ArrayList<Map<String, Object>>(byTopic.values()));
        out.put("clientsScanned", scanned);
        out.put("truncated", truncated);
        return out;
    }

    private static Map<?, ?> asMap(Object value, Map<?, ?> fallback) {
        return value instanceof Map ? (Map<?, ?>) value : fallback;
    }

    Object dispatch(String provider, String product, String operation, String region,
                    String instanceId, String virtualHost, String topic, String groupId,
                    String workspace, String namespace, String deploymentId, String jobId,
                    String nextToken, int limit, int offset,
                    InfrastructureCloudApiProperties.Credential credential) throws Exception {
        if (PROVIDER_ALIYUN.equals(provider)) {
            if ("VERVERICA".equals(product)) {
                AliyunVervericaSdkClient client = ververicaClient(region, credential);
                if ("deployments".equals(operation)) {
                    return parse(client.listDeployments(workspace, namespace, page(limit, offset), sdkPageSize(limit)));
                }
                if ("jobs".equals(operation)) {
                    return parse(client.listJobs(workspace, namespace, deploymentId, page(limit, offset), sdkPageSize(limit)));
                }
                if ("deployment-detail".equals(operation)) {
                    return parse(client.getDeployment(workspace, namespace, deploymentId));
                }
                if ("job-detail".equals(operation)) {
                    return parse(client.getJob(workspace, namespace, jobId));
                }
                throw new IllegalArgumentException("VERVERICA 只支持 deployments/jobs/deployment-detail/job-detail");
            }
            if ("ROCKETMQ5".equals(product)) {
                AliyunRocketMq5SdkClient client = rocketMq5Client(region, credential);
                if ("instances".equals(operation)) return parse(client.listInstances(page(limit, offset), sdkPageSize(limit)));
                String id = requireInstance(instanceId);
                if ("topics".equals(operation)) return parse(client.listTopics(id, page(limit, offset), sdkPageSize(limit)));
                if ("consumer-groups".equals(operation)) return parse(client.listConsumerGroups(id, page(limit, offset), sdkPageSize(limit)));
                if ("topic-detail".equals(operation)) return parse(client.topicDetail(id, requireTopic(topic)));
                if ("topic-subscriptions".equals(operation)) return parse(client.listTopicSubscriptions(id, requireTopic(topic)));
                if ("consumer-detail".equals(operation)) return parse(client.consumerDetail(id, requireGroup(groupId)));
                if ("consumer-lag".equals(operation)) return parse(client.consumerLag(id, requireGroup(groupId), topic));
                if ("consumer-subscriptions".equals(operation)) return parse(client.listConsumerGroupSubscriptions(id, requireGroup(groupId), topic));
                // 2026-11-30：消费者客户端连接（ListConsumerConnections）——clientId/客户端 IP/语言/版本。
                if ("consumer-connections".equals(operation)) {
                    return parse(client.listConsumerConnections(id, requireGroup(groupId)));
                }
            }
            if ("AMQP".equals(product)) {
                AliyunAmqpSdkClient client = amqpClient(region, credential);
                if ("instances".equals(operation)) return parse(client.listInstances(limit));
                String id = requireInstance(instanceId);
                if ("virtual-hosts".equals(operation)) return parse(client.listVirtualHosts(id, limit));
                // 2026-11-28 生产实测：AMQP ListQueues 强制要求 VirtualHost（缺 = MissingVirtualHost），
                // 而资源级 cloud-detail 只有实例与队列名、没有 vhost 入参——默认 "/"（AMQP 的默认 vhost）。
                if ("queues".equals(operation)) return parse(client.listQueues(id, vhostOrDefault(virtualHost), limit, nextToken));
                // 2026-11-30 E 项：队列指标走云监控（ListQueues 不回消息数/消费者数）
                if ("queue-metrics".equals(operation)) {
                    return new AliyunCmsQueueMetricsClient(credential.getAccessKeyId(),
                            credential.getAccessKeySecret(), objectMapper)
                            .queueMetrics(region, id, vhostOrDefault(virtualHost), 15);
                }
                // 2026-11-29：ListExchanges 是官方只读接口（SDK ListExchangesRequest），
                // 此前「云 OpenAPI 无交换机读接口」的判断有误——交换机名单可入库。
                if ("exchanges".equals(operation)) return parse(client.listExchanges(id, vhostOrDefault(virtualHost), limit, nextToken));
            }
            if ("ONS".equals(product)) {
                AliyunOnsSdkClient client = onsClient(region, credential);
                if ("instances".equals(operation)) return parse(client.listInstances());
                String id = requireInstance(instanceId);
                if ("topics".equals(operation)) return parse(client.listTopics(id, topic));
                if ("consumer-groups".equals(operation)) return parse(client.listGroups(id, groupId));
                if ("topic-detail".equals(operation)) return parse(client.topicStatus(id, requireTopic(topic)));
                if ("topic-subscriptions".equals(operation)) return parse(client.topicSubDetail(id, requireTopic(topic)));
                if ("consumer-detail".equals(operation)) return parse(client.consumerDetail(id, requireGroup(groupId)));
                // ONS 的 consumerDetail 就是 OnsConsumerAccumulate(detail=true)——累积量即位点，
                // 与 RocketMQ5 GetConsumerGroupLag 同义；consumer-lag 是跨产品统一动作名。
                if ("consumer-lag".equals(operation)) return parse(client.consumerDetail(id, requireGroup(groupId)));
                // 2026-11-30 用户实报：ONS 消费组看不到消费者实例 IP。此前误判「ONS 无此接口」，
                // 实际 OnsConsumerGetConnection 返回 Data.ConnectionList.ConnectionDo[]（含 ClientAddr）。
                if ("consumer-connections".equals(operation)) {
                    return parse(client.consumerConnections(id, requireGroup(groupId)));
                }
            }
            if ("ALIKAFKA".equals(product)) {
                AliyunKafkaSdkClient client = kafkaClient(region, credential);
                if ("instances".equals(operation)) return parse(client.listInstances());
                String id = requireInstance(instanceId);
                if ("topics".equals(operation)) return parse(client.listTopics(id, topic, page(limit, offset), sdkPageSize(limit)));
                if ("consumer-groups".equals(operation)) return parse(client.listConsumers(id, groupId, page(limit, offset), sdkPageSize(limit)));
                if ("topic-detail".equals(operation)) return parse(client.topicStatus(id, requireTopic(topic)));
                if ("topic-subscriptions".equals(operation)) return parse(client.topicSubscribeStatus(id, requireTopic(topic)));
                if ("consumer-detail".equals(operation)) return parse(client.consumerDetail(id, requireGroup(groupId)));
                // ALIKAFKA 的 consumerDetail 就是 GetConsumerProgress——按 topic/分区回堆积量，同义。
                if ("consumer-lag".equals(operation)) return parse(client.consumerDetail(id, requireGroup(groupId)));
            }
            throw new IllegalArgumentException("aliyun 不支持 product=" + product + " operation=" + operation);
        }
        if (PROVIDER_TENCENT.equals(provider)) {
            if ("TROCKET".equals(product)) {
                TencentOpenApiClient client = TencentOpenApiClient.trocket(
                        credential.getAccessKeyId(), credential.getAccessKeySecret(), region);
                if ("instances".equals(operation)) return parse(client.call("DescribeInstanceList", paging(limit, offset)));
                String id = requireInstance(instanceId);
                if ("topics".equals(operation)) return parse(client.call("DescribeTopicList",
                        "{\"InstanceId\":\"" + esc(id) + "\",\"Limit\":" + limit + ",\"Offset\":" + offset + "}"));
                if ("consumer-groups".equals(operation)) return parse(client.call("DescribeConsumerGroupList",
                        "{\"InstanceId\":\"" + esc(id) + "\",\"Limit\":" + limit + ",\"Offset\":" + offset + "}"));
                if ("topic-detail".equals(operation)) return parse(client.describeTrocketTopic(id, requireTopic(topic)));
                if ("consumer-detail".equals(operation)) return parse(client.describeTrocketConsumerGroup(id, requireGroup(groupId)));
                // 腾讯侧组详情即含堆积；consumer-lag 与 consumer-detail 同参同源，跨产品动作名统一。
                if ("consumer-lag".equals(operation)) return parse(client.describeTrocketConsumerGroup(id, requireGroup(groupId)));
                // 2026-11-30：消费组下客户端连接（DescribeConsumerClientList）——ClientAddr 即客户端 IP。
                if ("consumer-connections".equals(operation)) {
                    return parse(client.describeTrocketConsumerClients(id, requireGroup(groupId), limit, offset));
                }
                // 2026-11-30：TROCKET DescribeConsumerGroup 不带订阅 Topic——逐个客户端
                // 调 DescribeConsumerClient（TopicList）聚合，组视图才有「订阅 Topic」。
                if ("consumer-client-topics".equals(operation)) {
                    return trocketGroupTopics(client, id, requireGroup(groupId));
                }
            }
            if ("CKAFKA".equals(product)) {
                TencentOpenApiClient client = TencentOpenApiClient.ckafka(
                        credential.getAccessKeyId(), credential.getAccessKeySecret(), region);
                if ("instances".equals(operation)) return parse(client.call("DescribeInstances", paging(limit, offset)));
                String id = requireInstance(instanceId);
                if ("topics".equals(operation)) return parse(client.describeCkafkaTopics(id, limit, offset));
                if ("consumer-groups".equals(operation)) return parse(client.describeCkafkaGroups(id, limit, offset));
                if ("topic-detail".equals(operation)) return parse(client.describeCkafkaTopicDetail(id, requireTopic(topic)));
                if ("consumer-detail".equals(operation)) return parse(client.describeCkafkaConsumerGroup(id, requireGroup(groupId)));
                // CKafka DescribeConsumerGroup 回 TopicList/Partition/Lag/Offset，consumer-lag 同源。
                if ("consumer-lag".equals(operation)) return parse(client.describeCkafkaConsumerGroup(id, requireGroup(groupId)));
                // 在线客户端成员走另一个官方接口 DescribeGroupInfo（597/40838，GroupList 必填）：
                // 只调 DescribeConsumerGroup 永远看不到 ClientId/ClientHost（控制台「客户端连接」表）。
                if ("consumer-members".equals(operation)) return parse(client.describeCkafkaGroupInfo(id, requireGroup(groupId)));
            }
            if ("TRABBIT".equals(product)) {
                TencentOpenApiClient client = TencentOpenApiClient.trabbit(
                        credential.getAccessKeyId(), credential.getAccessKeySecret(), region);
                if ("instances".equals(operation)) {
                    Object serverless = parse(client.listTrabbitServerlessInstances(limit, offset));
                    if (!instancesEmpty(serverless)) return serverless;
                    // 专享版(amqp-*)不在 Serverless 实例列表内(2026-11-30 生产：
                    // 账户有 amqp-825jjm79，Serverless 返回 0) → 走 TDMQ VIP 实例列表。
                    TencentOpenApiClient tdmq = TencentOpenApiClient.tdmq(
                            credential.getAccessKeyId(), credential.getAccessKeySecret(), region);
                    return parse(tdmq.describeTdmqRabbitMqVipInstances(limit, offset));
                }
                String id = requireInstance(instanceId);
                if ("virtual-hosts".equals(operation)) {
                    Object serverless = parse(client.describeTrabbitServerlessVirtualHosts(id, limit, offset));
                    if (!instanceUnknown(serverless)) return serverless;
                    TencentOpenApiClient tdmq = TencentOpenApiClient.tdmq(
                            credential.getAccessKeyId(), credential.getAccessKeySecret(), region);
                    return parse(tdmq.describeTdmqRabbitMqVirtualHosts(id, limit, offset));
                }
                if ("queues".equals(operation)) {
                    Object serverless = parse(client.describeTrabbitServerlessQueues(id, vhostOrDefault(virtualHost), limit, offset));
                    if (!instanceUnknown(serverless)) return serverless;
                    // 专享版(amqp-*)实例:trabbit(Serverless)API 回 "instance does not exist"
                    // (2026-11-28 生产实测)。改走 tdmq(2020-02-17)DescribeRabbitMQQueues,
                    // 响应同为 QueueInfoList[].QueueName,调用方无感。
                    TencentOpenApiClient tdmq = TencentOpenApiClient.tdmq(
                            credential.getAccessKeyId(), credential.getAccessKeySecret(), region);
                    return parse(tdmq.describeTdmqRabbitMqQueues(id, vhostOrDefault(virtualHost), limit, offset));
                }
                if ("consumers".equals(operation)) {
                    Object serverless = parse(client.describeTrabbitServerlessConsumers(id, vhostOrDefault(virtualHost), limit, offset));
                    if (!instanceUnknown(serverless)) return serverless;
                    TencentOpenApiClient tdmq = TencentOpenApiClient.tdmq(
                            credential.getAccessKeyId(), credential.getAccessKeySecret(), region);
                    return parse(tdmq.describeTdmqRabbitMqConsumers(id, vhostOrDefault(virtualHost), limit, offset));
                }
            }
            throw new IllegalArgumentException("tencent 不支持 product=" + product + " operation=" + operation);
        }
        throw new IllegalArgumentException("provider 只能是 aliyun 或 tencent");
    }

    InfrastructureCloudApiProperties.Credential credential(String provider, String environment, String cloudAccountEnv) {
        InfrastructureCloudApiProperties.DomainHolder holder = PROVIDER_ALIYUN.equals(provider)
                ? properties.getAliyun() : properties.getTencent();
        if (cloudAccountEnv != null && !cloudAccountEnv.trim().isEmpty()) {
            InfrastructureCloudApiProperties.Credential accountCred = holder.forEnvironment(cloudAccountEnv);
            if (accountCred.isConfigured()) {
                return accountCred;
            }
        }
        InfrastructureCloudApiProperties.Credential envCred = holder.forEnvironment(environment);
        if (envCred.isConfigured()) {
            return envCred;
        }
        // 单云账号托管多环境（qa/uat/dev/test 实例运行在 prod 账号下）：仅当运行时环境非 prod 且 prod 只读凭据已配置时回退
        if (!isProdDomain(environment) && holder.getProd().isConfigured()) {
            return holder.getProd();
        }
        return envCred;
    }

    private static boolean isProdDomain(String environment) {
        if (environment == null || environment.trim().isEmpty()) {
            return false;
        }
        String norm = environment.trim().toLowerCase(Locale.ROOT);
        return "prod".equals(norm) || "prd".equals(norm) || "production".equals(norm);
    }

    private AliyunRocketMq5SdkClient rocketMq5Client(String region,
                                                     InfrastructureCloudApiProperties.Credential credential) throws Exception {
        String key = clientCacheKey("ROCKETMQ5", region, credential);
        Object cached = sdkClientCache.getIfPresent(key);
        if (cached instanceof AliyunRocketMq5SdkClient) {
            return (AliyunRocketMq5SdkClient) cached;
        }
        AliyunRocketMq5SdkClient created = new AliyunRocketMq5SdkClient(
                credential.getAccessKeyId(), credential.getAccessKeySecret(), region, objectMapper);
        putClientCache(key, created);
        return created;
    }

    private AliyunOnsSdkClient onsClient(String region,
                                         InfrastructureCloudApiProperties.Credential credential) throws Exception {
        String key = clientCacheKey("ONS", region, credential);
        Object cached = sdkClientCache.getIfPresent(key);
        if (cached instanceof AliyunOnsSdkClient) {
            return (AliyunOnsSdkClient) cached;
        }
        AliyunOnsSdkClient created = new AliyunOnsSdkClient(
                credential.getAccessKeyId(), credential.getAccessKeySecret(), region, objectMapper);
        putClientCache(key, created);
        return created;
    }

    private AliyunKafkaSdkClient kafkaClient(String region,
                                             InfrastructureCloudApiProperties.Credential credential) throws Exception {
        String key = clientCacheKey("ALIKAFKA", region, credential);
        Object cached = sdkClientCache.getIfPresent(key);
        if (cached instanceof AliyunKafkaSdkClient) {
            return (AliyunKafkaSdkClient) cached;
        }
        AliyunKafkaSdkClient created = new AliyunKafkaSdkClient(
                credential.getAccessKeyId(), credential.getAccessKeySecret(), region, objectMapper);
        putClientCache(key, created);
        return created;
    }

    private AliyunAmqpSdkClient amqpClient(String region,
                                           InfrastructureCloudApiProperties.Credential credential) {
        String key = clientCacheKey("AMQP", region, credential);
        Object cached = sdkClientCache.getIfPresent(key);
        if (cached instanceof AliyunAmqpSdkClient) {
            return (AliyunAmqpSdkClient) cached;
        }
        AliyunAmqpSdkClient created = new AliyunAmqpSdkClient(
                credential.getAccessKeyId(), credential.getAccessKeySecret(), region, objectMapper);
        putClientCache(key, created);
        return created;
    }

    private AliyunVervericaSdkClient ververicaClient(String region,
                                                     InfrastructureCloudApiProperties.Credential credential) {
        String key = clientCacheKey("VERVERICA", region, credential);
        Object cached = sdkClientCache.getIfPresent(key);
        if (cached instanceof AliyunVervericaSdkClient) {
            return (AliyunVervericaSdkClient) cached;
        }
        AliyunVervericaSdkClient created = new AliyunVervericaSdkClient(
                credential.getAccessKeyId(), credential.getAccessKeySecret(), region, objectMapper);
        putClientCache(key, created);
        return created;
    }

    private void putClientCache(String key, Object client) {
        Object existing = sdkClientCache.asMap().putIfAbsent(key, client);
        if (existing != null && existing != client) {
            closeClientQuietly(client);
        }
    }

    private void cacheQueryResult(String cacheKey, Map<String, Object> result, long nowMillis) {
        queryCache.put(cacheKey, new LinkedHashMap<String, Object>(result));
    }

    @PreDestroy
    void close() {
        queryCache.invalidateAll();
        sdkClientCache.invalidateAll();
        trocketFanoutPool.shutdownNow();
    }

    private static void closeClientQuietly(Object client) {
        if (client == null) {
            return;
        }
        try {
            if (client instanceof AutoCloseable closeable) {
                closeable.close();
                return;
            }
            java.lang.reflect.Field field = client.getClass().getDeclaredField("client");
            field.setAccessible(true);
            Object delegate = field.get(client);
            if (delegate instanceof AutoCloseable closeable) {
                closeable.close();
            } else if (delegate != null) {
                java.lang.reflect.Method close = delegate.getClass().getMethod("close");
                close.invoke(delegate);
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // SDK close is best effort and must not break Caffeine maintenance threads.
        } catch (Exception ignored) {
            // Some SDK close methods declare checked exceptions.
        }
    }

    private static boolean isErrorPayload(Object parsed) {
        if (!(parsed instanceof Map)) {
            return false;
        }
        Map<?, ?> map = (Map<?, ?>) parsed;
        if (map.get("Error") instanceof Map && !((Map<?, ?>) map.get("Error")).isEmpty()) {
            return true;
        }
        Object response = map.get("Response");
        if (response instanceof Map && ((Map<?, ?>) response).get("Error") instanceof Map
                && !((Map<?, ?>) ((Map<?, ?>) response).get("Error")).isEmpty()) {
            return true;
        }
        return Boolean.FALSE.equals(map.get("success"));
    }

    private static String buildQueryCacheKey(String provider, String product, String operation,
                                             InfrastructureCloudApiProperties.Credential credential,
                                             String region, String instanceId, String virtualHost,
                                             String topic, String groupId, String workspace,
                                             String namespace, String deploymentId, String jobId,
                                             String nextToken, int limit, int offset) {
        return provider + "|" + product + "|" + operation + "|" + credentialFingerprint(credential)
                + "|" + safeKey(region) + "|" + safeKey(instanceId) + "|" + safeKey(virtualHost)
                + "|" + safeKey(topic) + "|" + safeKey(groupId) + "|" + safeKey(workspace)
                + "|" + safeKey(namespace) + "|" + safeKey(deploymentId) + "|" + safeKey(jobId)
                + "|" + safeKey(nextToken) + "|" + limit + "|" + offset;
    }

    private static String clientCacheKey(String product, String region,
                                         InfrastructureCloudApiProperties.Credential credential) {
        return product + "|" + safeKey(region) + "|" + credentialFingerprint(credential);
    }

    private static String credentialFingerprint(InfrastructureCloudApiProperties.Credential credential) {
        String material = safeKey(credential.getAccessKeyId()) + "\u0000" + safeKey(credential.getAccessKeySecret());
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(material.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(16);
            for (int i = 0; i < 8 && i < digest.length; i++) {
                hex.append(String.format("%02x", Integer.valueOf(digest[i] & 0xff)));
            }
            return hex.toString();
        } catch (Exception ignored) {
            return String.valueOf(material.hashCode());
        }
    }

    private static String safeKey(String value) {
        return value == null ? "" : value;
    }

    private Object parse(String json) {
        try {
            return objectMapper.readValue(json, Object.class);
        } catch (IOException e) {
            Map<String, Object> raw = new LinkedHashMap<String, Object>();
            raw.put("raw", abbreviate(json));
            return raw;
        }
    }

    private static String paging(int limit, int offset) {
        return "{\"Limit\":" + limit + ",\"Offset\":" + offset + "}";
    }

    /** 1 基页码：阿里云 tea SDK 用 pageNumber/pageSize，不接受 pageSize=0。 */
    private static int page(int limit, int offset) {
        return offset / Math.max(1, limit) + 1;
    }

    /** tea 分页产品（ROCKETMQ5/ALIKAFKA）整页大小：实测可接受区间 10–100，越界网关直接 400。 */
    private static int sdkPageSize(int limit) {
        return Math.max(10, Math.min(limit, 100));
    }

    private static String requireText(String value, String name, String message) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }

    private static String requireGroup(String groupId) {
        if (groupId == null || groupId.trim().isEmpty()) {            throw new IllegalArgumentException("consumer-detail 需要 groupId 参数（消费组 id）");
        }
        return groupId.trim();
    }

    private static String requireTopic(String topic) {
        if (topic == null || topic.trim().isEmpty()) {
            throw new IllegalArgumentException("topic-detail 需要 topic 参数（目标 Topic 名称）");
        }
        return topic.trim();
    }

    /** AMQP/TDMQ 的 vhost 缺省值：两家 OpenAPI 的 queues/consumers 都要求非空（默认 "/"）。 */
    static String vhostOrDefault(String virtualHost) {
        return virtualHost == null || virtualHost.trim().isEmpty() ? "/" : virtualHost.trim();
    }

    /** Serverless 实例列表为空（或调用失败）：Response.Instances 空 / TotalCount 0 / Error 非空。 */
    static boolean instancesEmpty(Object parsed) {
        if (!(parsed instanceof Map)) {
            return true;
        }
        Object response = ((Map<?, ?>) parsed).get("Response");
        if (!(response instanceof Map)) {
            return true;
        }
        Map<?, ?> responseMap = (Map<?, ?>) response;
        if (responseMap.get("Error") instanceof Map) {
            return true;
        }
        Object total = responseMap.get("TotalCount");
        if (total instanceof Number && ((Number) total).longValue() == 0L) {
            return true;
        }
        Object instances = responseMap.get("Instances");
        return !(instances instanceof java.util.List) || ((java.util.List<?>) instances).isEmpty();
    }

    static boolean instanceUnknown(Object parsed) {
        if (!(parsed instanceof Map)) {
            return false;
        }
        Object response = ((Map<?, ?>) parsed).get("Response");
        if (!(response instanceof Map)) {
            return false;
        }
        Object error = ((Map<?, ?>) response).get("Error");
        if (!(error instanceof Map)) {
            return false;
        }
        Object message = ((Map<?, ?>) error).get("Message");
        return message != null
                && String.valueOf(message).toLowerCase(Locale.ROOT).contains("instance does not exist");
    }

    private static String str(Map<String, Object> args, String key) {
        if (args == null) return null;
        Object v = args.get(key);
        return v == null ? null : String.valueOf(v).trim();
    }

    private static int boundedInt(Map<String, Object> args, String key, int fallback) {
        String raw = str(args, key);
        if (raw == null || raw.isEmpty()) return fallback;
        int v;
        try {
            v = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " 必须是整数");
        }
        if (v < 0 || v > MAX_PAGE) {
            throw new IllegalArgumentException(key + " 必须在 0.." + MAX_PAGE + " 之间");
        }
        return v;
    }

    private static String requireRegion(String region) {
        String v = region == null ? "" : region.trim().toLowerCase(Locale.ROOT);
        if (v.isEmpty() || !REGION.matcher(v).matches()) {
            throw new IllegalArgumentException("region 必填，形如 cn-shanghai / ap-shanghai（小写字母数字与连字符）");
        }
        return v;
    }

    private static String requireInstance(String instanceId) {
        String v = instanceId == null ? "" : instanceId.trim();
        if (v.isEmpty() || !INSTANCE.matcher(v).matches()) {
            throw new IllegalArgumentException("该操作需要合法 instanceId（字母数字与 ._:-，≤128）");
        }
        return v;
    }

    private static String esc(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String lower(String v) {
        return v == null ? "" : v.trim().toLowerCase(Locale.ROOT);
    }

    private static String upper(String v) {
        return v == null ? "" : v.trim().toUpperCase(Locale.ROOT);
    }

    private static String abbreviate(String message) {
        if (message == null) return "";
        return message.length() <= 300 ? message : message.substring(0, 300) + "…";
    }
}

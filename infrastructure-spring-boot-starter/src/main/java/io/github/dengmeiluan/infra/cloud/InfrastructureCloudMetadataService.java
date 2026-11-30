package io.github.dengmeiluan.infra.cloud;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.aliyun.AliyunAmqpSdkClient;
import io.github.dengmeiluan.infra.aliyun.AliyunCmsQueueMetricsClient;
import io.github.dengmeiluan.infra.aliyun.AliyunKafkaSdkClient;
import io.github.dengmeiluan.infra.aliyun.AliyunOnsSdkClient;
import io.github.dengmeiluan.infra.aliyun.AliyunRocketMq5SdkClient;
import io.github.dengmeiluan.infra.aliyun.AliyunVervericaSdkClient;
import io.github.dengmeiluan.infra.config.InfrastructureCloudApiProperties;
import io.github.dengmeiluan.infra.tencent.TencentOpenApiClient;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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

    private final InfrastructureCloudApiProperties properties;
    private final ObjectMapper objectMapper;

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
                || "consumer-client-topics".equals(op)
                || "topic-detail".equals(op) || "consumer-detail".equals(op)
                || "consumer-lag".equals(op) || "consumer-members".equals(op);
        if (needsInstance) {
            instanceId = requireInstance(instanceId);
        }
        // 组/主题参数同属「先校验后凭据门」：未配置凭据时也要如实报缺参，否则用户配完
        // AK/SK 才发现参数不全，白跑一轮。
        if ("consumer-detail".equals(op) || "consumer-lag".equals(op)
                || "consumer-members".equals(op) || "consumer-connections".equals(op)
                || "consumer-client-topics".equals(op)) {
            requireGroup(str(args, "groupId"));
        }
        if ("topic-detail".equals(op)) {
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

        InfrastructureCloudApiProperties.Credential credential = credential(p, environment);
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
        out.put("available", Boolean.TRUE);
        Object result;
        try {
            result = dispatch(p, prod, op, region, instanceId, str(args, "virtualHost"),
                    str(args, "topic"), str(args, "groupId"), workspace, namespace,
                    deploymentId, jobId, str(args, "nextToken"), limit, offset, credential);
        } catch (Exception e) {
            out.put("available", Boolean.TRUE);
            out.put("code", "CLOUD_API_FAILED");
            out.put("message", abbreviate(e.getMessage()));
            return out;
        }
        out.put("result", result);
        return out;
    }

    /** TROCKET 组→订阅 Topic：ListClients(20) → 每个 ClientId 的 DescribeConsumerClient.TopicList（最多 10 个客户端）。 */
    private Map<String, Object> trocketGroupTopics(TencentOpenApiClient client, String instanceId,
                                                   String groupId) throws IOException {
        String listJson = client.describeTrocketConsumerClients(instanceId, groupId, 20, 0);
        Map<?, ?> listRoot = objectMapper.readValue(listJson, Map.class);
        Map<?, ?> listResp = asMap(listRoot.get("Response"), listRoot);
        Object data = listResp.get("Data");
        Map<String, Map<String, Object>> byTopic = new LinkedHashMap<String, Map<String, Object>>();
        int scanned = 0;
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
                if (scanned >= 10) {
                    truncated = true;
                    break;
                }
                scanned++;
                String detailJson = client.describeTrocketConsumerClient(instanceId, groupId, String.valueOf(clientId));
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

    private Object dispatch(String provider, String product, String operation, String region,
                            String instanceId, String virtualHost, String topic, String groupId,
                            String workspace, String namespace, String deploymentId, String jobId,
                            String nextToken, int limit, int offset,
                            InfrastructureCloudApiProperties.Credential credential) throws Exception {
        if (PROVIDER_ALIYUN.equals(provider)) {
            if ("VERVERICA".equals(product)) {
                AliyunVervericaSdkClient client = new AliyunVervericaSdkClient(
                        credential.getAccessKeyId(), credential.getAccessKeySecret(), region, objectMapper);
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
                AliyunRocketMq5SdkClient client = new AliyunRocketMq5SdkClient(
                        credential.getAccessKeyId(), credential.getAccessKeySecret(), region, objectMapper);
                if ("instances".equals(operation)) return parse(client.listInstances(page(limit, offset), sdkPageSize(limit)));
                String id = requireInstance(instanceId);
                if ("topics".equals(operation)) return parse(client.listTopics(id, page(limit, offset), sdkPageSize(limit)));
                if ("consumer-groups".equals(operation)) return parse(client.listConsumerGroups(id, page(limit, offset), sdkPageSize(limit)));
                if ("topic-detail".equals(operation)) return parse(client.topicDetail(id, requireTopic(topic)));
                if ("consumer-detail".equals(operation)) return parse(client.consumerDetail(id, requireGroup(groupId)));
                if ("consumer-lag".equals(operation)) return parse(client.consumerLag(id, requireGroup(groupId), topic));
                // 2026-11-30：消费者客户端连接（ListConsumerConnections）——clientId/客户端 IP/语言/版本。
                if ("consumer-connections".equals(operation)) {
                    return parse(client.listConsumerConnections(id, requireGroup(groupId)));
                }
            }
            if ("AMQP".equals(product)) {
                AliyunAmqpSdkClient client = new AliyunAmqpSdkClient(
                        credential.getAccessKeyId(), credential.getAccessKeySecret(), region, objectMapper);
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
                AliyunOnsSdkClient client = new AliyunOnsSdkClient(
                        credential.getAccessKeyId(), credential.getAccessKeySecret(), region, objectMapper);
                if ("instances".equals(operation)) return parse(client.listInstances());
                String id = requireInstance(instanceId);
                if ("topics".equals(operation)) return parse(client.listTopics(id, topic));
                if ("consumer-groups".equals(operation)) return parse(client.listGroups(id, groupId));
                if ("topic-detail".equals(operation)) return parse(client.topicStatus(id, requireTopic(topic)));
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
                AliyunKafkaSdkClient client = new AliyunKafkaSdkClient(
                        credential.getAccessKeyId(), credential.getAccessKeySecret(), region, objectMapper);
                if ("instances".equals(operation)) return parse(client.listInstances());
                String id = requireInstance(instanceId);
                if ("topics".equals(operation)) return parse(client.listTopics(id, topic, page(limit, offset), sdkPageSize(limit)));
                if ("consumer-groups".equals(operation)) return parse(client.listConsumers(id, groupId, page(limit, offset), sdkPageSize(limit)));
                if ("topic-detail".equals(operation)) return parse(client.topicStatus(id, requireTopic(topic)));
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
                if ("virtual-hosts".equals(operation)) return parse(client.describeTrabbitServerlessVirtualHosts(id, limit, offset));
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
                if ("consumers".equals(operation)) return parse(client.describeTrabbitServerlessConsumers(id, vhostOrDefault(virtualHost), limit, offset));
            }
            throw new IllegalArgumentException("tencent 不支持 product=" + product + " operation=" + operation);
        }
        throw new IllegalArgumentException("provider 只能是 aliyun 或 tencent");
    }

    private InfrastructureCloudApiProperties.Credential credential(String provider, String environment) {
        InfrastructureCloudApiProperties.DomainHolder holder = PROVIDER_ALIYUN.equals(provider)
                ? properties.getAliyun() : properties.getTencent();
        return holder.forEnvironment(environment);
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

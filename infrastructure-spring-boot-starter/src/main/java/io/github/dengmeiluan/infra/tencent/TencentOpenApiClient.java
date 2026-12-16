package io.github.dengmeiluan.infra.tencent;

import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 腾讯云 API 3.0 只读客户端（2026-11-27）。
 *
 * <p>覆盖三类消息产品的 Describe* 查询（均为只读）：</p>
 * <ul>
 *   <li>TROCKET（2023-03-08）：DescribeConsumerGroupList —— 控制台/直连不可达时的消费组取证；</li>
 *   <li>trabbit（2023-04-18）：DescribeRabbitMQServerlessVirtualHost / Queues / Consumers；</li>
 *   <li>ckafka（2019-08-19）：DescribeTopicDetail / DescribeConsumerGroup 等读动作。</li>
 * </ul>
 * 连接 4s / 读 8s 有界；异常只回 HTTP 状态与响应体前 300 字符，<b>绝不回显签名材料</b>。
 */
public final class TencentOpenApiClient {

    public static final String SERVICE_TROCKET = "trocket";
    public static final String SERVICE_TRABBIT = "trabbit";
    public static final String SERVICE_CKAFKA = "ckafka";
    /** TDMQ 专享版(2020-02-17):DescribeRabbitMQQueues 能列 amqp-* 专享实例,Serverless API 看不到它们。 */
    public static final String SERVICE_TDMQ = "tdmq";

    private static final int CONNECT_TIMEOUT_MS = 4000;
    private static final int READ_TIMEOUT_MS = 8000;

    private final String secretId;
    private final String secretKey;
    private final String service;
    private final String version;
    private final String host;
    private final String region;

    public TencentOpenApiClient(String secretId, String secretKey, String service, String version,
                                String host, String region) {
        this.secretId = secretId;
        this.secretKey = secretKey;
        this.service = service;
        this.version = version;
        this.host = host;
        this.region = region;
    }

    public static TencentOpenApiClient trocket(String secretId, String secretKey, String region) {
        return new TencentOpenApiClient(secretId, secretKey, SERVICE_TROCKET, "2023-03-08",
                "trocket.tencentcloudapi.com", region);
    }

    public static TencentOpenApiClient trabbit(String secretId, String secretKey, String region) {
        return new TencentOpenApiClient(secretId, secretKey, SERVICE_TRABBIT, "2023-04-18",
                "trabbit.tencentcloudapi.com", region);
    }

    public static TencentOpenApiClient ckafka(String secretId, String secretKey, String region) {
        return new TencentOpenApiClient(secretId, secretKey, SERVICE_CKAFKA, "2019-08-19",
                "ckafka.tencentcloudapi.com", region);
    }

    public static TencentOpenApiClient tdmq(String secretId, String secretKey, String region) {
        return new TencentOpenApiClient(secretId, secretKey, SERVICE_TDMQ, "2020-02-17",
                "tdmq.tencentcloudapi.com", region);
    }

    public String describeTrocketConsumerGroups(String instanceId, int limit, int offset) throws IOException {
        return call("DescribeConsumerGroupList", json("InstanceId", instanceId, "Limit", limit, "Offset", offset));
    }

    public String listTrabbitServerlessInstances(int limit, int offset) throws IOException {
        return call("ListRabbitMQServerlessInstances", "{\"Limit\":" + limit + ",\"Offset\":" + offset + "}");
    }

    public String describeTrabbitServerlessConsumers(String instanceId, String virtualHost,
                                                     int limit, int offset) throws IOException {
        String payload = "{\"InstanceId\":\"" + escape(instanceId) + "\""
                + (virtualHost == null || virtualHost.isEmpty() ? ""
                    : ",\"VirtualHost\":\"" + escape(virtualHost) + "\"")
                + ",\"Limit\":" + limit + ",\"Offset\":" + offset + "}";
        return call("DescribeRabbitMQServerlessConsumers", payload);
    }

    public String describeTrabbitServerlessQueues(String instanceId, String virtualHost,
                                                  int limit, int offset) throws IOException {
        String payload = "{\"InstanceId\":\"" + escape(instanceId) + "\""
                + (virtualHost == null || virtualHost.isEmpty() ? ""
                    : ",\"VirtualHost\":\"" + escape(virtualHost) + "\"")
                + ",\"Limit\":" + limit + ",\"Offset\":" + offset + "}";
        return call("DescribeRabbitMQServerlessQueues", payload);
    }

    public String describeTrabbitServerlessVirtualHosts(String instanceId, int limit, int offset) throws IOException {
        return call("DescribeRabbitMQServerlessVirtualHost", "{\"InstanceId\":\"" + escape(instanceId) + "\""
                + ",\"Limit\":" + limit + ",\"Offset\":" + offset + "}");
    }

    /**
     * TDMQ 专享版 RabbitMQ(amqp-*)实例列表（2026-11-30，官方 API 1179/82205）。
     *
     * <p>trabbit(Serverless) {@code ListRabbitMQServerlessInstances} 对专享实例返回空，
     * 只走 Serverless 会让 RABBITMQ 来源盘点恒 0；专享实例从 tdmq(2020-02-17)
     * {@code DescribeRabbitMQVipInstances} 发现，响应同为 {@code Response.Instances[]}
     * （InstanceId/InstanceName/Status），调用方无感。</p>
     */
    public String describeTdmqRabbitMqVipInstances(int limit, int offset) throws IOException {
        return call("DescribeRabbitMQVipInstances",
                "{\"Limit\":" + limit + ",\"Offset\":" + offset + "}");
    }

    /**
     * TDMQ 专享版 RabbitMQ(amqp-*)队列列表(2026-11-28 生产实证)。
     *
     * <p>{@code trabbit}(Serverless)API 对专享实例一律回 "instance does not exist";
     * 专享实例要走 {@code tdmq}(2020-02-17)的 {@code DescribeRabbitMQQueues},
     * 响应用 {@code QueueInfoList[].QueueName}(与 Serverless 的 QueueName 键同名)。</p>
     */
    public String describeTdmqRabbitMqQueues(String instanceId, String virtualHost,
                                             int limit, int offset) throws IOException {
        String payload = "{\"InstanceId\":\"" + escape(instanceId) + "\""
                + (virtualHost == null || virtualHost.isEmpty() ? ""
                    : ",\"VirtualHost\":\"" + escape(virtualHost) + "\"")
                + ",\"Limit\":" + limit + ",\"Offset\":" + offset + "}";
        return call("DescribeRabbitMQQueues", payload);
    }

    /** TDMQ 专享版 RabbitMQ(amqp-*) VirtualHost 列表：trabbit(Serverless) 对专享实例报 instance does not exist 时的回退。 */
    public String describeTdmqRabbitMqVirtualHosts(String instanceId, int limit, int offset) throws IOException {
        return call("DescribeRabbitMQVirtualHosts", "{\"InstanceId\":\"" + escape(instanceId) + "\""
                + ",\"Limit\":" + limit + ",\"Offset\":" + offset + "}");
    }

    /** TDMQ 专享版 RabbitMQ(amqp-*) 消费者列表：trabbit(Serverless) 对专享实例报 instance does not exist 时的回退。 */
    public String describeTdmqRabbitMqConsumers(String instanceId, String virtualHost,
                                                int limit, int offset) throws IOException {
        String payload = "{\"InstanceId\":\"" + escape(instanceId) + "\""
                + (virtualHost == null || virtualHost.isEmpty() ? ""
                    : ",\"VirtualHost\":\"" + escape(virtualHost) + "\"")
                + ",\"Limit\":" + limit + ",\"Offset\":" + offset + "}";
        return call("DescribeRabbitMQConsumers", payload);
    }

    public String describeTrocketTopic(String instanceId, String topic) throws IOException {
        return call("DescribeTopic", "{\"InstanceId\":\"" + escape(instanceId) + "\""
                + ",\"Topic\":\"" + escape(topic) + "\"}");
    }

    /** 消费组下客户端连接列表（2026-11-30，5.x）：ClientId/ClientAddr/Language/Version/ConsumerLag。 */
    public String describeTrocketConsumerClients(String instanceId, String groupId, int limit, int offset) throws IOException {
        return call("DescribeConsumerClientList", "{\"InstanceId\":\"" + escape(instanceId)
                + "\",\"ConsumerGroup\":\"" + escape(groupId)
                + "\",\"Limit\":" + limit + ",\"Offset\":" + offset + "}");
    }

    /** 单个消费者客户端详情（2026-11-30）：TopicList 给该客户端订阅的 Topic 与堆积。 */
    public String describeTrocketConsumerClient(String instanceId, String groupId, String clientId) throws IOException {
        return call("DescribeConsumerClient", "{\"InstanceId\":\"" + escape(instanceId)
                + "\",\"ConsumerGroup\":\"" + escape(groupId)
                + "\",\"ClientId\":\"" + escape(clientId) + "\"}");
    }

    public String describeTrocketConsumerGroup(String instanceId, String groupId) throws IOException {
        return call("DescribeConsumerGroup", "{\"InstanceId\":\"" + escape(instanceId) + "\""
                + ",\"ConsumerGroup\":\"" + escape(groupId) + "\"}");
    }

    public String describeCkafkaGroups(String instanceId, int limit, int offset) throws IOException {
        return call("DescribeGroup", "{\"InstanceId\":\"" + escape(instanceId) + "\""
                + ",\"Limit\":" + limit + ",\"Offset\":" + offset + "}");
    }

    /**
     * CKafka 消费组在线成员（2026-11-30，官方 API 597/40838 DescribeGroupInfo）。
     *
     * <p>这是控制台「客户端连接」表的数据源：State / Protocol / Members[]
     * （MemberId / ClientId / ClientHost / Assignment.Topics[].Partitions）。
     * {@code DescribeConsumerGroup} 只给位点与订阅，两者是不同接口——只调前者
     * 永远看不到在线客户端（用户截图里质疑的正是这一点）。</p>
     */
    public String describeCkafkaGroupInfo(String instanceId, String groupName) throws IOException {
        return call("DescribeGroupInfo", "{\"InstanceId\":\"" + escape(instanceId) + "\""
                + ",\"GroupList\":[\"" + escape(groupName) + "\"]}");
    }

    public String describeCkafkaConsumerGroup(String instanceId, String groupName) throws IOException {
        return call("DescribeConsumerGroup", "{\"InstanceId\":\"" + escape(instanceId) + "\""
                + ",\"GroupName\":\"" + escape(groupName) + "\"}");
    }

    public String describeCkafkaTopics(String instanceId, int limit, int offset) throws IOException {
        return call("DescribeTopic", "{\"InstanceId\":\"" + escape(instanceId) + "\""
                + ",\"Limit\":" + limit + ",\"Offset\":" + offset + "}");
    }

    /** CKafka 单 topic 详情：官方 DescribeTopicDetail 的过滤参数是 SearchWord，不是 TopicName
     * （2026-11-30 生产实测 TopicName 回 UnknownParameter）。Limit=1 精确命中。 */
    public String describeCkafkaTopicDetail(String instanceId, String topicName) throws IOException {
        return call("DescribeTopicDetail", "{\"InstanceId\":\"" + escape(instanceId) + "\""
                + ",\"SearchWord\":\"" + escape(topicName) + "\",\"Limit\":1,\"Offset\":0}");
    }

    public String call(String action, String payloadJson) throws IOException {
        InfrastructureCancelContext.checkCancelled();
        long timestamp = Instant.now().getEpochSecond();
        String body = payloadJson == null ? "{}" : payloadJson;
        String authorization = TencentOpenApiSigners.authorization(
                secretId, secretKey, service, host, timestamp, action, body);
        int connectTimeout = InfrastructureCancelContext.boundTimeoutMillis(CONNECT_TIMEOUT_MS);
        int readTimeout = InfrastructureCancelContext.boundTimeoutMillis(READ_TIMEOUT_MS);
        HttpURLConnection connection = (HttpURLConnection) new URL("https://" + host + "/").openConnection();
        try (InfrastructureCancelContext.Scope ignored = InfrastructureCancelContext.registerHttpConnection(connection)) {
            connection.setConnectTimeout(connectTimeout);
            connection.setReadTimeout(readTimeout);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", TencentOpenApiSigners.contentType());
            connection.setRequestProperty("Host", host);
            connection.setRequestProperty("X-TC-Action", action);
            connection.setRequestProperty("X-TC-Version", version);
            connection.setRequestProperty("X-TC-Timestamp", String.valueOf(timestamp));
            if (region != null && !region.isEmpty()) {
                connection.setRequestProperty("X-TC-Region", region);
            }
            connection.setRequestProperty("Authorization", authorization);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int status = connection.getResponseCode();
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String response = readFully(stream);
            if (status >= 400) {
                throw new IOException("tencent-openapi HTTP " + status + ": " + abbreviate(response));
            }
            return response;
        } finally {
            connection.disconnect();
        }
    }

    public String host() {
        return host;
    }

    public String service() {
        return service;
    }

    public String version() {
        return version;
    }

    private static String json(String k1, String v1, String k2, int v2, String k3, int v3) {
        return "{\"" + k1 + "\":\"" + escape(v1) + "\",\"" + k2 + "\":" + v2 + ",\"" + k3 + "\":" + v3 + "}";
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String readFully(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = stream.read(chunk)) >= 0) {
                InfrastructureCancelContext.checkCancelled();
                buffer.write(chunk, 0, read);
            }
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            stream.close();
        }
    }

    private static String abbreviate(String body) {
        if (body == null) {
            return "";
        }
        return body.length() <= 300 ? body : body.substring(0, 300) + "…";
    }
}

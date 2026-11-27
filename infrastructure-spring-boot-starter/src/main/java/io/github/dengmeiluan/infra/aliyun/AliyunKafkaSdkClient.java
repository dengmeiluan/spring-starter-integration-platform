package io.github.dengmeiluan.infra.aliyun;

import com.aliyun.alikafka20190916.models.GetConsumerListRequest;
import com.aliyun.alikafka20190916.models.GetConsumerProgressRequest;
import com.aliyun.alikafka20190916.models.GetConsumerProgressResponse;
import com.aliyun.alikafka20190916.models.GetConsumerListResponse;
import com.aliyun.alikafka20190916.models.GetInstanceListRequest;
import com.aliyun.alikafka20190916.models.GetInstanceListResponse;
import com.aliyun.alikafka20190916.models.GetTopicListRequest;
import com.aliyun.alikafka20190916.models.GetTopicListResponse;
import com.aliyun.alikafka20190916.models.GetTopicStatusRequest;
import com.aliyun.alikafka20190916.models.GetTopicStatusResponse;
import com.aliyun.credentials.Client;
import com.aliyun.credentials.models.Config;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 阿里云 Kafka（alikafka, 2019-09-16）官方 tea 同步 SDK 只读封装。
 *
 * <p>2026-11-27 补齐 Kafka；端点 alikafka.&lt;region&gt;.aliyuncs.com。
 * 四个只读动作：实例清单 / Topic 清单 / 消费组清单 / Topic 分区状态；无任何写路径。</p>
 */
public final class AliyunKafkaSdkClient {

    private final com.aliyun.alikafka20190916.Client client;
    private final String region;
    private final ObjectMapper mapper;

    public AliyunKafkaSdkClient(String accessKeyId, String accessKeySecret, String region, ObjectMapper mapper) throws Exception {
        this.mapper = mapper;
        this.region = region;
        Client credential = new Client(new Config()
                .setType("access_key")
                .setAccessKeyId(accessKeyId)
                .setAccessKeySecret(accessKeySecret));
        com.aliyun.teaopenapi.models.Config clientConfig = new com.aliyun.teaopenapi.models.Config()
                .setCredential(credential)
                .setEndpoint("alikafka." + region + ".aliyuncs.com");
        this.client = new com.aliyun.alikafka20190916.Client(clientConfig);
    }

    public String listInstances() throws Exception {
        GetInstanceListResponse response = client.getInstanceList(
                new GetInstanceListRequest().setRegionId(region));
        return mapper.writeValueAsString(response.getBody());
    }

    public String listTopics(String instanceId, String topic, int page, int pageSize) throws Exception {
        GetTopicListRequest request = new GetTopicListRequest()
                .setInstanceId(instanceId)
                .setRegionId(region)
                .setCurrentPage(String.valueOf(page))
                .setPageSize(String.valueOf(pageSize));
        if (topic != null && !topic.isEmpty()) {
            request.setTopic(topic);
        }
        GetTopicListResponse response = client.getTopicList(request);
        return mapper.writeValueAsString(response.getBody());
    }

    public String listConsumers(String instanceId, String consumerId, int page, int pageSize) throws Exception {
        GetConsumerListRequest request = new GetConsumerListRequest()
                .setInstanceId(instanceId)
                .setRegionId(region)
                .setCurrentPage(page)
                .setPageSize(pageSize);
        if (consumerId != null && !consumerId.isEmpty()) {
            request.setConsumerId(consumerId);
        }
        GetConsumerListResponse response = client.getConsumerList(request);
        return mapper.writeValueAsString(response.getBody());
    }

    public String consumerDetail(String instanceId, String consumerId) throws Exception {
        GetConsumerProgressResponse response = client.getConsumerProgress(
                new GetConsumerProgressRequest().setInstanceId(instanceId).setRegionId(region).setConsumerId(consumerId));
        return mapper.writeValueAsString(response.getBody());
    }

    public String topicStatus(String instanceId, String topic) throws Exception {
        GetTopicStatusResponse response = client.getTopicStatus(
                new GetTopicStatusRequest().setInstanceId(instanceId).setRegionId(region).setTopic(topic));
        return mapper.writeValueAsString(response.getBody());
    }
}

package io.github.dengmeiluan.infra.aliyun;

import com.aliyun.credentials.Client;
import com.aliyun.credentials.models.Config;
import com.aliyun.rocketmq20220801.models.GetConsumerGroupLagRequest;
import com.aliyun.rocketmq20220801.models.GetConsumerGroupLagResponse;
import com.aliyun.rocketmq20220801.models.GetConsumerGroupResponse;
import com.aliyun.rocketmq20220801.models.GetTopicResponse;
import com.aliyun.rocketmq20220801.models.ListConsumerConnectionsRequest;
import com.aliyun.rocketmq20220801.models.ListConsumerConnectionsResponse;
import com.aliyun.rocketmq20220801.models.ListConsumerGroupsRequest;
import com.aliyun.rocketmq20220801.models.ListConsumerGroupsResponse;
import com.aliyun.rocketmq20220801.models.ListInstancesRequest;
import com.aliyun.rocketmq20220801.models.ListInstancesResponse;
import com.aliyun.rocketmq20220801.models.ListTopicsRequest;
import com.aliyun.rocketmq20220801.models.ListTopicsResponse;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 阿里云 RocketMQ 5.0 官方 tea 风格同步 SDK（com.aliyun:rocketmq20220801）只读封装。
 *
 * <p>2026-11-27 依据宿主 Go 参考实现逐行翻译：手写 ACS3 客户端在真实网关被判
 * InvalidAccessKeyId，而同 AK 官方 SDK 成功——请求封装交给 SDK，不再自行猜。
 * 端点与 Go 版一致：rocketmq.&lt;region&gt;.aliyuncs.com。只读三动作，无写路径。</p>
 */
public final class AliyunRocketMq5SdkClient {

    private final com.aliyun.rocketmq20220801.Client client;
    private final ObjectMapper mapper;

    public AliyunRocketMq5SdkClient(String accessKeyId, String accessKeySecret, String region, ObjectMapper mapper) throws Exception {
        this.mapper = mapper;
        Client credential = new Client(new Config()
                .setType("access_key")
                .setAccessKeyId(accessKeyId)
                .setAccessKeySecret(accessKeySecret));
        com.aliyun.teaopenapi.models.Config clientConfig = new com.aliyun.teaopenapi.models.Config()
                .setCredential(credential)
                .setEndpoint("rocketmq." + region + ".aliyuncs.com");
        this.client = new com.aliyun.rocketmq20220801.Client(clientConfig);
    }

    public String listInstances(int pageNumber, int pageSize) throws Exception {
        ListInstancesResponse response = client.listInstances(new ListInstancesRequest()
                .setPageNumber(pageNumber)
                .setPageSize(pageSize));
        return mapper.writeValueAsString(response.getBody());
    }

    public String listTopics(String instanceId, int pageNumber, int pageSize) throws Exception {
        ListTopicsResponse response = client.listTopics(instanceId, new ListTopicsRequest()
                .setPageNumber(pageNumber)
                .setPageSize(pageSize));
        return mapper.writeValueAsString(response.getBody());
    }

    public String topicDetail(String instanceId, String topic) throws Exception {
        GetTopicResponse response = client.getTopic(instanceId, topic);
        return mapper.writeValueAsString(response.getBody());
    }

    /** 消费者客户端连接（2026-11-30）：clientId/hostname(客户端 IP)/egressIp/language/version/messageModel。 */
    public String listConsumerConnections(String instanceId, String consumerGroupId) throws Exception {
        ListConsumerConnectionsResponse response = client.listConsumerConnections(instanceId, consumerGroupId,
                new ListConsumerConnectionsRequest());
        return mapper.writeValueAsString(response.getBody());
    }

    public String consumerDetail(String instanceId, String consumerGroupId) throws Exception {
        GetConsumerGroupResponse response = client.getConsumerGroup(instanceId, consumerGroupId);
        return mapper.writeValueAsString(response.getBody());
    }

    /** 实时位点：消费组相对 Topic 的堆积量（topicName 可空，空则由云侧按组聚合）。 */
    public String consumerLag(String instanceId, String consumerGroupId, String topicName) throws Exception {
        GetConsumerGroupLagRequest request = new GetConsumerGroupLagRequest();
        if (topicName != null && !topicName.trim().isEmpty()) {
            request.setTopicName(topicName.trim());
        }
        GetConsumerGroupLagResponse response = client.getConsumerGroupLag(instanceId, consumerGroupId, request);
        return mapper.writeValueAsString(response.getBody());
    }

    public String listConsumerGroups(String instanceId, int pageNumber, int pageSize) throws Exception {
        ListConsumerGroupsResponse response = client.listConsumerGroups(instanceId, new ListConsumerGroupsRequest()
                .setPageNumber(pageNumber)
                .setPageSize(pageSize));
        return mapper.writeValueAsString(response.getBody());
    }
}

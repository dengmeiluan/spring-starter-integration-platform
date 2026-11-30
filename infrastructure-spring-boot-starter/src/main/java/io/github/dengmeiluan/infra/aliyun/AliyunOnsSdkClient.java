package io.github.dengmeiluan.infra.aliyun;

import com.aliyun.credentials.Client;
import com.aliyun.credentials.models.Config;
import com.aliyun.ons20190214.models.OnsGroupListRequest;
import com.aliyun.ons20190214.models.OnsConsumerAccumulateRequest;
import com.aliyun.ons20190214.models.OnsConsumerAccumulateResponse;
import com.aliyun.ons20190214.models.OnsConsumerGetConnectionRequest;
import com.aliyun.ons20190214.models.OnsConsumerGetConnectionResponse;
import com.aliyun.ons20190214.models.OnsGroupListResponse;
import com.aliyun.ons20190214.models.OnsInstanceInServiceListRequest;
import com.aliyun.ons20190214.models.OnsInstanceInServiceListResponse;
import com.aliyun.ons20190214.models.OnsTopicListRequest;
import com.aliyun.ons20190214.models.OnsTopicListResponse;
import com.aliyun.ons20190214.models.OnsTopicStatusRequest;
import com.aliyun.ons20190214.models.OnsTopicStatusResponse;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 阿里云 ONS（RocketMQ 4.0）官方 tea 同步 SDK（com.aliyun:ons20190214, 2019-02-14）只读封装。
 *
 * <p>2026-11-27 补齐 RocketMQ 4.0；端点 ons.&lt;region&gt;.aliyuncs.com。
 * 四个只读动作：实例清单 / Topic 清单 / Group 清单 / Topic 状态；无任何写路径。</p>
 */
public final class AliyunOnsSdkClient {

    private final com.aliyun.ons20190214.Client client;
    private final ObjectMapper mapper;

    public AliyunOnsSdkClient(String accessKeyId, String accessKeySecret, String region, ObjectMapper mapper) throws Exception {
        this.mapper = mapper;
        Client credential = new Client(new Config()
                .setType("access_key")
                .setAccessKeyId(accessKeyId)
                .setAccessKeySecret(accessKeySecret));
        com.aliyun.teaopenapi.models.Config clientConfig = new com.aliyun.teaopenapi.models.Config()
                .setCredential(credential)
                .setEndpoint("ons." + region + ".aliyuncs.com");
        this.client = new com.aliyun.ons20190214.Client(clientConfig);
    }

    public String listInstances() throws Exception {
        OnsInstanceInServiceListResponse response = client.onsInstanceInServiceList(
                new OnsInstanceInServiceListRequest());
        return mapper.writeValueAsString(response.getBody());
    }

    public String listTopics(String instanceId, String topic) throws Exception {
        OnsTopicListRequest request = new OnsTopicListRequest().setInstanceId(instanceId);
        if (topic != null && !topic.isEmpty()) {
            request.setTopic(topic);
        }
        OnsTopicListResponse response = client.onsTopicList(request);
        return mapper.writeValueAsString(response.getBody());
    }

    public String listGroups(String instanceId, String groupId) throws Exception {
        OnsGroupListRequest request = new OnsGroupListRequest().setInstanceId(instanceId);
        if (groupId != null && !groupId.isEmpty()) {
            request.setGroupId(groupId);
        }
        OnsGroupListResponse response = client.onsGroupList(request);
        return mapper.writeValueAsString(response.getBody());
    }

    public String consumerDetail(String instanceId, String groupId) throws Exception {
        OnsConsumerAccumulateResponse response = client.onsConsumerAccumulate(
                new OnsConsumerAccumulateRequest().setInstanceId(instanceId).setGroupId(groupId).setDetail(true));
        return mapper.writeValueAsString(response.getBody());
    }

    /**
     * 消费者在线连接（2026-11-30 用户实报「看不到消费者实例 IP」）：
     * OnsConsumerGetConnection 返回 Data.ConnectionList.ConnectionDo[]
     * （ClientId / ClientAddr / Language / Version）。此前误判「ONS 不返回客户端 IP」，
     * 实际只是没接这个接口。只读。
     */
    public String consumerConnections(String instanceId, String groupId) throws Exception {
        OnsConsumerGetConnectionResponse response = client.onsConsumerGetConnection(
                new OnsConsumerGetConnectionRequest().setInstanceId(instanceId).setGroupId(groupId));
        return mapper.writeValueAsString(response.getBody());
    }

    public String topicStatus(String instanceId, String topic) throws Exception {
        OnsTopicStatusResponse response = client.onsTopicStatus(
                new OnsTopicStatusRequest().setInstanceId(instanceId).setTopic(topic));
        return mapper.writeValueAsString(response.getBody());
    }
}

package io.github.dengmeiluan.infra.aliyun;

import com.aliyun.credentials.Client;
import com.aliyun.credentials.models.Config;
import com.aliyun.ons20190214.models.OnsConsumerAccumulateRequest;
import com.aliyun.ons20190214.models.OnsConsumerAccumulateResponse;
import com.aliyun.ons20190214.models.OnsConsumerGetConnectionRequest;
import com.aliyun.ons20190214.models.OnsConsumerGetConnectionResponse;
import com.aliyun.ons20190214.models.OnsGroupListRequest;
import com.aliyun.ons20190214.models.OnsGroupListResponse;
import com.aliyun.ons20190214.models.OnsInstanceInServiceListRequest;
import com.aliyun.ons20190214.models.OnsInstanceInServiceListResponse;
import com.aliyun.ons20190214.models.OnsTopicListRequest;
import com.aliyun.ons20190214.models.OnsTopicListResponse;
import com.aliyun.ons20190214.models.OnsTopicStatusRequest;
import com.aliyun.ons20190214.models.OnsTopicStatusResponse;
import com.aliyun.ons20190214.models.OnsTopicSubDetailRequest;
import com.aliyun.ons20190214.models.OnsTopicSubDetailResponse;
import com.aliyun.teautil.models.RuntimeOptions;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;

/**
 * 阿里云 ONS（RocketMQ 4.0）官方 tea 同步 SDK（com.aliyun:ons20190214, 2019-02-14）只读封装。
 *
 * <p>2026-11-27 补齐 RocketMQ 4.0；端点 ons.&lt;region&gt;.aliyuncs.com。
 * 连接 1.5s / 读 3.5s 有界且受取消上下文约束；无任何写路径。</p>
 */
public final class AliyunOnsSdkClient {

    private static final int CONNECT_TIMEOUT_MS = 1500;
    private static final int READ_TIMEOUT_MS = 3500;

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
                .setEndpoint("ons." + region + ".aliyuncs.com")
                .setConnectTimeout(CONNECT_TIMEOUT_MS)
                .setReadTimeout(READ_TIMEOUT_MS);
        this.client = new com.aliyun.ons20190214.Client(clientConfig);
    }

    private static RuntimeOptions runtimeOptions() {
        InfrastructureCancelContext.checkCancelled();
        return new RuntimeOptions()
                .setConnectTimeout(InfrastructureCancelContext.boundTimeoutMillis(CONNECT_TIMEOUT_MS))
                .setReadTimeout(InfrastructureCancelContext.boundTimeoutMillis(READ_TIMEOUT_MS));
    }

    public String listInstances() throws Exception {
        OnsInstanceInServiceListResponse response = client.onsInstanceInServiceListWithOptions(
                new OnsInstanceInServiceListRequest(), runtimeOptions());
        return mapper.writeValueAsString(response.getBody());
    }

    public String listTopics(String instanceId, String topic) throws Exception {
        OnsTopicListRequest request = new OnsTopicListRequest().setInstanceId(instanceId);
        if (topic != null && !topic.isEmpty()) {
            request.setTopic(topic);
        }
        OnsTopicListResponse response = client.onsTopicListWithOptions(request, runtimeOptions());
        return mapper.writeValueAsString(response.getBody());
    }

    public String listGroups(String instanceId, String groupId) throws Exception {
        OnsGroupListRequest request = new OnsGroupListRequest().setInstanceId(instanceId);
        if (groupId != null && !groupId.isEmpty()) {
            request.setGroupId(groupId);
        }
        OnsGroupListResponse response = client.onsGroupListWithOptions(request, runtimeOptions());
        return mapper.writeValueAsString(response.getBody());
    }

    public String consumerDetail(String instanceId, String groupId) throws Exception {
        OnsConsumerAccumulateResponse response = client.onsConsumerAccumulateWithOptions(
                new OnsConsumerAccumulateRequest().setInstanceId(instanceId).setGroupId(groupId).setDetail(true),
                runtimeOptions());
        return mapper.writeValueAsString(response.getBody());
    }

    /**
     * 消费者在线连接（2026-11-30 用户实报「看不到消费者实例 IP」）：
     * OnsConsumerGetConnection 返回 Data.ConnectionList.ConnectionDo[]
     * （ClientId / ClientAddr / Language / Version）。只读。
     */
    public String consumerConnections(String instanceId, String groupId) throws Exception {
        OnsConsumerGetConnectionResponse response = client.onsConsumerGetConnectionWithOptions(
                new OnsConsumerGetConnectionRequest().setInstanceId(instanceId).setGroupId(groupId),
                runtimeOptions());
        return mapper.writeValueAsString(response.getBody());
    }

    public String topicStatus(String instanceId, String topic) throws Exception {
        OnsTopicStatusResponse response = client.onsTopicStatusWithOptions(
                new OnsTopicStatusRequest().setInstanceId(instanceId).setTopic(topic),
                runtimeOptions());
        return mapper.writeValueAsString(response.getBody());
    }

    /** Topic 订阅消费组明细（OnsTopicSubDetail）：返回 GroupId / MessageModel / Online / SubString。 */
    public String topicSubDetail(String instanceId, String topic) throws Exception {
        OnsTopicSubDetailResponse response = client.onsTopicSubDetailWithOptions(
                new OnsTopicSubDetailRequest().setInstanceId(instanceId).setTopic(topic),
                runtimeOptions());
        return mapper.writeValueAsString(response.getBody());
    }
}

package io.github.dengmeiluan.infra.aliyun;

import com.aliyuncs.AcsRequest;
import com.aliyuncs.DefaultAcsClient;
import com.aliyuncs.IAcsClient;
import com.aliyuncs.amqp_open.model.v20191212.ListExchangesRequest;
import com.aliyuncs.amqp_open.model.v20191212.ListExchangesResponse;
import com.aliyuncs.amqp_open.model.v20191212.ListInstancesRequest;
import com.aliyuncs.amqp_open.model.v20191212.ListInstancesResponse;
import com.aliyuncs.amqp_open.model.v20191212.ListQueuesRequest;
import com.aliyuncs.amqp_open.model.v20191212.ListQueuesResponse;
import com.aliyuncs.amqp_open.model.v20191212.ListVirtualHostsRequest;
import com.aliyuncs.amqp_open.model.v20191212.ListVirtualHostsResponse;
import com.aliyuncs.http.ProtocolType;
import com.aliyuncs.profile.DefaultProfile;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;

/**
 * 阿里云 AMQP（RabbitMQ）官方 V1 SDK（aliyun-java-sdk-amqp-open, 2019-12-12）只读封装。
 *
 * <p>2026-11-27 起运行时走官方 SDK（用户口径：能用官方 SDK 就用官方 SDK）。
 * 该版本接口用 NextToken/MaxResults 分页（不是 CurrentPage/PageSize）；
 * 四个只读动作：ListInstances / ListVirtualHosts / ListQueues / ListExchanges；
 * 连接 1.5s / 读 3.5s 有界且受取消上下文约束；无写路径。</p>
 */
public final class AliyunAmqpSdkClient {

    private static final int CONNECT_TIMEOUT_MS = 1500;
    private static final int READ_TIMEOUT_MS = 3500;

    private final IAcsClient client;
    private final String endpoint;
    private final ObjectMapper mapper;

    public AliyunAmqpSdkClient(String accessKeyId, String accessKeySecret, String regionId, ObjectMapper mapper) {
        this.mapper = mapper;
        this.endpoint = "amqp-open." + regionId + ".aliyuncs.com";
        this.client = new DefaultAcsClient(DefaultProfile.getProfile(regionId, accessKeyId, accessKeySecret));
    }

    private void prepareRequest(AcsRequest<?> request) {
        InfrastructureCancelContext.checkCancelled();
        request.setProtocol(ProtocolType.HTTPS);
        request.setSysEndpoint(endpoint);
        request.setSysConnectTimeout(InfrastructureCancelContext.boundTimeoutMillis(CONNECT_TIMEOUT_MS));
        request.setSysReadTimeout(InfrastructureCancelContext.boundTimeoutMillis(READ_TIMEOUT_MS));
    }

    public String listInstances(int maxResults) throws Exception {
        ListInstancesRequest request = new ListInstancesRequest();
        prepareRequest(request);
        request.setMaxResults(maxResults);
        ListInstancesResponse response = client.getAcsResponse(request);
        return mapper.writeValueAsString(response);
    }

    public String listVirtualHosts(String instanceId, int maxResults) throws Exception {
        ListVirtualHostsRequest request = new ListVirtualHostsRequest();
        prepareRequest(request);
        request.setInstanceId(instanceId);
        request.setMaxResults(maxResults);
        ListVirtualHostsResponse response = client.getAcsResponse(request);
        return mapper.writeValueAsString(response);
    }

    public String listQueues(String instanceId, String virtualHost, int maxResults) throws Exception {
        return listQueues(instanceId, virtualHost, maxResults, null);
    }

    /** NextToken 分页（2026-11-28）：生产实例队列 >200，不传 token 只看得到首 100。 */
    public String listQueues(String instanceId, String virtualHost, int maxResults, String nextToken)
            throws Exception {
        ListQueuesRequest request = new ListQueuesRequest();
        prepareRequest(request);
        request.setInstanceId(instanceId);
        if (virtualHost != null && !virtualHost.isEmpty()) {
            request.setVirtualHost(virtualHost);
        }
        request.setMaxResults(maxResults);
        if (nextToken != null && !nextToken.isEmpty()) {
            request.setNextToken(nextToken);
        }
        ListQueuesResponse response = client.getAcsResponse(request);
        return mapper.writeValueAsString(response);
    }

    /**
     * 交换机名单（2026-11-29）：{@code ListExchanges} 与 ListQueues 同款 NextToken 分页。
     */
    public String listExchanges(String instanceId, String virtualHost, int maxResults, String nextToken)
            throws Exception {
        ListExchangesRequest request = new ListExchangesRequest();
        prepareRequest(request);
        request.setInstanceId(instanceId);
        if (virtualHost != null && !virtualHost.isEmpty()) {
            request.setVirtualHost(virtualHost);
        }
        request.setMaxResults(maxResults);
        if (nextToken != null && !nextToken.isEmpty()) {
            request.setNextToken(nextToken);
        }
        ListExchangesResponse response = client.getAcsResponse(request);
        return mapper.writeValueAsString(response);
    }
}

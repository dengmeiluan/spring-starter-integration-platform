package io.github.dengmeiluan.infra.aliyun;

import com.aliyun.auth.credentials.Credential;
import com.aliyun.auth.credentials.provider.StaticCredentialProvider;
import com.aliyun.sdk.service.ververica20220718.AsyncClient;
import com.aliyun.sdk.service.ververica20220718.DefaultAsyncClientBuilder;
import com.aliyun.sdk.service.ververica20220718.models.GetDeploymentRequest;
import com.aliyun.sdk.service.ververica20220718.models.GetDeploymentResponse;
import com.aliyun.sdk.service.ververica20220718.models.GetJobRequest;
import com.aliyun.sdk.service.ververica20220718.models.GetJobResponse;
import com.aliyun.sdk.service.ververica20220718.models.ListDeploymentsRequest;
import com.aliyun.sdk.service.ververica20220718.models.ListDeploymentsResponse;
import com.aliyun.sdk.service.ververica20220718.models.ListJobsRequest;
import com.aliyun.sdk.service.ververica20220718.models.ListJobsResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 阿里云实时计算 Flink 版（Ververica, 2022-07-18）官方异步 SDK 只读封装。
 *
 * <p>2026-11-28 接入：端点 ververica.&lt;region&gt;.aliyuncs.com，四个只读动作——
 * Deployment 列表 / Job 列表 / Deployment 详情 / Job 详情；无任何写路径。
 * 用新的 POP 异步 SDK（{@code com.aliyun.sdk.service.ververica20220718}），
 * 每次调用 8s 有界；异常只回消息，绝不回显 AK/SK。</p>
 */
public final class AliyunVervericaSdkClient {

    private static final int READ_TIMEOUT_MS = 3500;

    private final AsyncClient client;
    private final ObjectMapper mapper;

    public AliyunVervericaSdkClient(String accessKeyId, String accessKeySecret, String region, ObjectMapper mapper) {
        this.mapper = mapper;
        StaticCredentialProvider provider = StaticCredentialProvider.create(Credential.builder()
                .accessKeyId(accessKeyId)
                .accessKeySecret(accessKeySecret)
                .build());
        this.client = new DefaultAsyncClientBuilder()
                .credentialsProvider(provider)
                .region(region)
                .build();
    }

    public String listDeployments(String workspace, String namespace, int pageIndex, int pageSize) throws Exception {
        ListDeploymentsRequest request = ListDeploymentsRequest.builder()
                .workspace(workspace)
                .namespace(namespace)
                .pageIndex(pageIndex)
                .pageSize(pageSize)
                .build();
        ListDeploymentsResponse response = await(client.listDeployments(request));
        return mapper.writeValueAsString(response.getBody());
    }

    public String listJobs(String workspace, String namespace, String deploymentId,
                           int pageIndex, int pageSize) throws Exception {
        ListJobsRequest.Builder builder = ListJobsRequest.builder()
                .workspace(workspace)
                .namespace(namespace)
                .pageIndex(pageIndex)
                .pageSize(pageSize);
        if (deploymentId != null && !deploymentId.trim().isEmpty()) {
            builder.deploymentId(deploymentId.trim());
        }
        ListJobsResponse response = await(client.listJobs(builder.build()));
        return mapper.writeValueAsString(response.getBody());
    }

    public String getDeployment(String workspace, String namespace, String deploymentId) throws Exception {
        GetDeploymentRequest request = GetDeploymentRequest.builder()
                .workspace(workspace)
                .namespace(namespace)
                .deploymentId(deploymentId)
                .build();
        GetDeploymentResponse response = await(client.getDeployment(request));
        return mapper.writeValueAsString(response.getBody());
    }

    public String getJob(String workspace, String namespace, String jobId) throws Exception {
        GetJobRequest request = GetJobRequest.builder()
                .workspace(workspace)
                .namespace(namespace)
                .jobId(jobId)
                .build();
        GetJobResponse response = await(client.getJob(request));
        return mapper.writeValueAsString(response.getBody());
    }

    private static <T> T await(final java.util.concurrent.CompletableFuture<T> future) throws Exception {
        InfrastructureCancelContext.checkCancelled();
        int timeoutMs = InfrastructureCancelContext.boundTimeoutMillis(READ_TIMEOUT_MS);
        try (InfrastructureCancelContext.Scope ignored = InfrastructureCancelContext.register(new Runnable() {
            @Override
            public void run() {
                future.cancel(true);
            }
        })) {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            future.cancel(true);
            throw new IllegalStateException("ververica 只读调用超时（" + timeoutMs + "ms）");
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            throw new IllegalStateException(cause.getClass().getSimpleName() + ": " + cause.getMessage());
        }
    }
}

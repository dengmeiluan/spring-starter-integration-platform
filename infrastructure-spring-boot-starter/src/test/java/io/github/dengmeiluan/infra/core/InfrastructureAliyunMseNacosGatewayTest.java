package io.github.dengmeiluan.infra.core;

import com.aliyun.mse20190531.Client;
import com.aliyun.mse20190531.models.GetNacosConfigRequest;
import com.aliyun.mse20190531.models.GetNacosConfigResponse;
import com.aliyun.mse20190531.models.GetNacosConfigResponseBody;
import com.aliyun.mse20190531.models.GetNacosConfigResponseBody.GetNacosConfigResponseBodyConfiguration;
import com.aliyun.mse20190531.models.ListClustersRequest;
import com.aliyun.mse20190531.models.ListClustersResponse;
import com.aliyun.mse20190531.models.ListClustersResponseBody;
import com.aliyun.mse20190531.models.ListClustersResponseBody.ListClustersResponseBodyData;
import com.aliyun.mse20190531.models.ListEngineNamespacesRequest;
import com.aliyun.mse20190531.models.ListEngineNamespacesResponse;
import com.aliyun.mse20190531.models.ListEngineNamespacesResponseBody;
import com.aliyun.mse20190531.models.ListEngineNamespacesResponseBody.ListEngineNamespacesResponseBodyData;
import com.aliyun.mse20190531.models.ListNacosConfigsRequest;
import com.aliyun.mse20190531.models.ListNacosConfigsResponse;
import com.aliyun.mse20190531.models.ListNacosConfigsResponseBody;
import com.aliyun.mse20190531.models.ListNacosConfigsResponseBody.ListNacosConfigsResponseBodyConfigurations;
import com.aliyun.tea.TeaException;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.MseCluster;
import io.github.dengmeiluan.infra.model.MseNamespace;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import io.github.dengmeiluan.testing.LogCapture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructureAliyunMseNacosGatewayTest {

    @Test
    void rejectsMissingCredentialDomainBeforeClientCreation() {
        AtomicInteger creations = new AtomicInteger();
        InfrastructureAliyunMseNacosGateway gateway = new InfrastructureAliyunMseNacosGateway(
                properties(), (domain, regionId) -> {
                    creations.incrementAndGet();
                    return mock(Client.class);
                });

        assertFixedFailure(() -> gateway.listClusters(
                null, "cn-test", 1, 10));
        assertEquals(0, creations.get());
    }

    @Test
    void productionDomainUsesASeparateClientFromTheTestDomain() throws Exception {
        Map<AliyunCredentialDomain, AtomicInteger> creations = new HashMap<>();
        Map<AliyunCredentialDomain, Client> createdClients = new HashMap<>();
        for (AliyunCredentialDomain domain : AliyunCredentialDomain.values()) {
            creations.put(domain, new AtomicInteger());
            Client client = mock(Client.class);
            when(client.listClusters(any(ListClustersRequest.class))).thenReturn(clusterResponse());
            createdClients.put(domain, client);
        }
        InfrastructureAliyunMseNacosGateway gateway = new InfrastructureAliyunMseNacosGateway(
                properties(), (domain, regionId) -> {
                    creations.get(domain).incrementAndGet();
                    return createdClients.get(domain);
                });

        gateway.listClusters(AliyunCredentialDomain.TEST, "cn-test", 1, 10);
        gateway.listClusters(AliyunCredentialDomain.PROD, "cn-test", 1, 10);
        gateway.listClusters(AliyunCredentialDomain.TEST, "cn-test", 2, 10);
        gateway.listClusters(AliyunCredentialDomain.PROD, "cn-test", 2, 10);

        assertEquals(1, creations.get(AliyunCredentialDomain.TEST).get());
        assertEquals(1, creations.get(AliyunCredentialDomain.PROD).get());
        verify(createdClients.get(AliyunCredentialDomain.TEST), times(2))
                .listClusters(any(ListClustersRequest.class));
        verify(createdClients.get(AliyunCredentialDomain.PROD), times(2))
                .listClusters(any(ListClustersRequest.class));
    }

    @Test
    void rejectsAllBusinessResponsesWhoseSuccessIsFalseOrNull() throws Exception {
        for (Boolean success : Arrays.asList(Boolean.FALSE, null)) {
            Client client = mock(Client.class);
            when(client.listClusters(any(ListClustersRequest.class))).thenReturn(new ListClustersResponse()
                    .setBody(new ListClustersResponseBody()
                            .setSuccess(success)
                            .setRequestId("cluster-request")
                            .setData(Collections.emptyList())));
            when(client.listEngineNamespaces(any(ListEngineNamespacesRequest.class)))
                    .thenReturn(new ListEngineNamespacesResponse()
                            .setBody(new ListEngineNamespacesResponseBody()
                                    .setSuccess(success)
                                    .setRequestId("namespace-request")
                                    .setData(Collections.emptyList())));
            when(client.listNacosConfigs(any(ListNacosConfigsRequest.class)))
                    .thenReturn(new ListNacosConfigsResponse()
                            .setBody(new ListNacosConfigsResponseBody()
                                    .setSuccess(success)
                                    .setRequestId("config-list-request")
                                    .setConfigurations(Collections.emptyList())));
            when(client.getNacosConfig(any(GetNacosConfigRequest.class)))
                    .thenReturn(new GetNacosConfigResponse()
                            .setBody(new GetNacosConfigResponseBody()
                                    .setSuccess(success)
                                    .setRequestId("config-request")
                                    .setConfiguration(new GetNacosConfigResponseBodyConfiguration()
                                            .setContent("content"))));
            InfrastructureAliyunMseNacosGateway gateway = gateway(client);

            assertFixedFailure(() -> gateway.listClusters(AliyunCredentialDomain.TEST, "cn-test", 1, 10));
            assertFixedFailure(() -> gateway.listNamespaces(AliyunCredentialDomain.TEST, "cn-test", "mse-a"));
            assertFixedFailure(() -> gateway.listConfigs(AliyunCredentialDomain.TEST,
                    "cn-test", "mse-a", "uat", "public", 1, 10));
            assertFixedFailure(() -> gateway.getConfigContent(AliyunCredentialDomain.TEST,
                    "cn-test", "mse-a", "uat", "public", "mysql_conn.properties"));
        }
    }

    @Test
    void convertsNullResponsesAndBodiesToFixedFailure() throws Exception {
        Client nullResponseClient = mock(Client.class);
        when(nullResponseClient.listClusters(any(ListClustersRequest.class))).thenReturn(null);
        when(nullResponseClient.listEngineNamespaces(any(ListEngineNamespacesRequest.class))).thenReturn(null);
        when(nullResponseClient.listNacosConfigs(any(ListNacosConfigsRequest.class))).thenReturn(null);
        when(nullResponseClient.getNacosConfig(any(GetNacosConfigRequest.class))).thenReturn(null);
        InfrastructureAliyunMseNacosGateway nullResponseGateway = gateway(nullResponseClient);

        assertFixedFailuresForAllOperations(nullResponseGateway);

        Client nullBodyClient = mock(Client.class);
        when(nullBodyClient.listClusters(any(ListClustersRequest.class))).thenReturn(new ListClustersResponse());
        when(nullBodyClient.listEngineNamespaces(any(ListEngineNamespacesRequest.class)))
                .thenReturn(new ListEngineNamespacesResponse());
        when(nullBodyClient.listNacosConfigs(any(ListNacosConfigsRequest.class)))
                .thenReturn(new ListNacosConfigsResponse());
        when(nullBodyClient.getNacosConfig(any(GetNacosConfigRequest.class)))
                .thenReturn(new GetNacosConfigResponse());
        InfrastructureAliyunMseNacosGateway nullBodyGateway = gateway(nullBodyClient);

        assertFixedFailuresForAllOperations(nullBodyGateway);
    }

    @Test
    void successfulNullListPayloadsMapToEmptyLists() throws Exception {
        Client client = mock(Client.class);
        when(client.listClusters(any(ListClustersRequest.class))).thenReturn(new ListClustersResponse()
                .setBody(new ListClustersResponseBody()
                        .setSuccess(true)
                        .setRequestId("cluster-request")));
        when(client.listEngineNamespaces(any(ListEngineNamespacesRequest.class)))
                .thenReturn(new ListEngineNamespacesResponse()
                        .setBody(new ListEngineNamespacesResponseBody()
                                .setSuccess(true)
                                .setRequestId("namespace-request")));
        when(client.listNacosConfigs(any(ListNacosConfigsRequest.class)))
                .thenReturn(new ListNacosConfigsResponse()
                        .setBody(new ListNacosConfigsResponseBody()
                                .setSuccess(true)
                                .setRequestId("config-list-request")));
        InfrastructureAliyunMseNacosGateway gateway = gateway(client);

        assertEquals(Collections.emptyList(), gateway.listClusters(AliyunCredentialDomain.TEST, "cn-test", 1, 10));
        assertEquals(Collections.emptyList(), gateway.listNamespaces(AliyunCredentialDomain.TEST, "cn-test", "mse-a"));
        assertEquals(Collections.emptyList(), gateway.listConfigs(AliyunCredentialDomain.TEST,
                "cn-test", "mse-a", "uat", "public", 1, 10));
    }

    @Test
    void rejectsSuccessfulConfigResponseWithoutConfiguration() throws Exception {
        Client client = mock(Client.class);
        when(client.getNacosConfig(any(GetNacosConfigRequest.class)))
                .thenReturn(new GetNacosConfigResponse()
                        .setBody(new GetNacosConfigResponseBody()
                                .setSuccess(true)
                                .setRequestId("config-request")));
        InfrastructureAliyunMseNacosGateway gateway = gateway(client);

        assertFixedFailure(() -> gateway.getConfigContent(AliyunCredentialDomain.TEST,
                "cn-test", "mse-a", "uat", "public", "mysql_conn.properties"));
    }

    @Test
    void logsOnlySafeContextAndValidatedResponseRequestIdsForAllActions() throws Exception {
        Client client = mock(Client.class);
        when(client.listClusters(any(ListClustersRequest.class))).thenReturn(new ListClustersResponse()
                .setBody(new ListClustersResponseBody()
                        .setSuccess(false)
                        .setRequestId("cluster-request")));
        when(client.listEngineNamespaces(any(ListEngineNamespacesRequest.class)))
                .thenReturn(new ListEngineNamespacesResponse()
                        .setBody(new ListEngineNamespacesResponseBody()
                                .setSuccess(false)
                                .setRequestId("namespace-request")));
        when(client.listNacosConfigs(any(ListNacosConfigsRequest.class)))
                .thenReturn(new ListNacosConfigsResponse()
                        .setBody(new ListNacosConfigsResponseBody()
                                .setSuccess(false)
                                .setRequestId("config-list-request")));
        when(client.getNacosConfig(any(GetNacosConfigRequest.class)))
                .thenReturn(new GetNacosConfigResponse()
                        .setBody(new GetNacosConfigResponseBody()
                                .setSuccess(false)
                                .setRequestId("config-request")));
        InfrastructureAliyunMseNacosGateway gateway = gateway(client);

        try (LogCapture logs = LogCapture.of(InfrastructureAliyunMseNacosGateway.class)) {
            assertFixedFailuresForAllOperations(gateway);

            assertEquals(Arrays.asList(
                    "MSE/Nacos read failed action=listClusters region=cn-test requestId=cluster-request",
                    "MSE/Nacos read failed action=listNamespaces region=cn-test "
                            + "instanceId=mse-a requestId=namespace-request",
                    "MSE/Nacos read failed action=listConfigs region=cn-test "
                            + "instanceId=mse-a requestId=config-list-request",
                    "MSE/Nacos read failed action=getConfigContent region=cn-test "
                            + "instanceId=mse-a requestId=config-request"), logs.messages());
            assertTrue(logs.events().stream().allMatch(event -> event.getLevel() == Level.WARN));
            assertTrue(logs.events().stream().allMatch(event -> event.getThrowableProxy() == null));
        }
    }

    @Test
    void logsValidatedRequestIdFromTeaExceptionDataWithoutExceptionDetails() throws Exception {
        Client client = mock(Client.class);
        TeaException teaException = new TeaException();
        teaException.setMessage("signature and credential details must not escape");
        teaException.setStatusCode(403);
        teaException.setCode("Forbidden.RAM");
        teaException.setData(Collections.singletonMap("RequestId", "sdk-request-123"));
        when(client.listClusters(any(ListClustersRequest.class))).thenThrow(teaException);
        InfrastructureAliyunMseNacosGateway gateway = gateway(client);

        try (LogCapture logs = LogCapture.of(InfrastructureAliyunMseNacosGateway.class)) {
            assertFixedFailure(() -> gateway.listClusters(AliyunCredentialDomain.TEST, "cn-test", 1, 10));

            assertEquals(Collections.singletonList(
                    "MSE/Nacos read failed action=listClusters region=cn-test "
                            + "statusCode=403 errorCode=Forbidden.RAM requestId=sdk-request-123"),
                    logs.messages());
            assertTrue(logs.events().get(0).getThrowableProxy() == null);
            assertTrue(!logs.messages().get(0).contains("signature"));
            assertTrue(!logs.messages().get(0).contains("credential"));
        }
    }

    @Test
    void replacesUnsafeRequestIdAndDiagnosticIdentifiersWithFixedPlaceholder() throws Exception {
        Client client = mock(Client.class);
        TeaException teaException = new TeaException();
        teaException.setMessage("content=secret-value");
        teaException.setData(Collections.singletonMap("requestId", "bad\ncontent=secret-value"));
        when(client.listEngineNamespaces(any(ListEngineNamespacesRequest.class))).thenThrow(teaException);
        InfrastructureAliyunMseNacosGateway gateway = gateway(client);

        try (LogCapture logs = LogCapture.of(InfrastructureAliyunMseNacosGateway.class)) {
            assertFixedFailure(() -> gateway.listNamespaces(AliyunCredentialDomain.TEST, "bad\nregion", "bad instance"));

            assertEquals(Collections.singletonList(
                    "MSE/Nacos read failed action=listNamespaces region=unavailable "
                            + "instanceId=unavailable requestId=unavailable"), logs.messages());
            assertTrue(logs.events().get(0).getThrowableProxy() == null);
            assertTrue(!logs.messages().get(0).contains("secret-value"));
        }
    }

    @Test
    void listClustersBuildsRequestAndMapsResponse() throws Exception {
        Client client = mock(Client.class);
        when(client.listClusters(any(ListClustersRequest.class))).thenReturn(clusterResponse(
                new ListClustersResponseBodyData()
                        .setInstanceId("mse-a")
                        .setClusterName("test-nacos")));
        InfrastructureAliyunMseNacosGateway gateway = gateway(client);

        List<MseCluster> result = gateway.listClusters(AliyunCredentialDomain.TEST, "cn-test", 2, 50);

        ArgumentCaptor<ListClustersRequest> captor = ArgumentCaptor.forClass(ListClustersRequest.class);
        verify(client).listClusters(captor.capture());
        assertEquals("cn-test", captor.getValue().getRegionId());
        assertEquals(Integer.valueOf(2), captor.getValue().getPageNum());
        assertEquals(Integer.valueOf(50), captor.getValue().getPageSize());
        assertEquals(Collections.singletonList(new MseCluster("mse-a", "test-nacos", "cn-test")), result);
    }

    @Test
    void listNamespacesBuildsRequestAndMapsResponse() throws Exception {
        Client client = mock(Client.class);
        when(client.listEngineNamespaces(any(ListEngineNamespacesRequest.class))).thenReturn(namespaceResponse(
                new ListEngineNamespacesResponseBodyData()
                        .setNamespace("uat")
                        .setNamespaceShowName("UAT environment")));
        InfrastructureAliyunMseNacosGateway gateway = gateway(client);

        List<MseNamespace> result = gateway.listNamespaces(AliyunCredentialDomain.TEST, "cn-test", "mse-a");

        ArgumentCaptor<ListEngineNamespacesRequest> captor =
                ArgumentCaptor.forClass(ListEngineNamespacesRequest.class);
        verify(client).listEngineNamespaces(captor.capture());
        assertEquals("mse-a", captor.getValue().getInstanceId());
        assertEquals(Collections.singletonList(new MseNamespace("uat", "UAT environment")), result);
    }

    @Test
    void listConfigsBuildsRequestMapsSuffixFormatsAndDoesNotFetchContent() throws Exception {
        Client client = mock(Client.class);
        when(client.listNacosConfigs(any(ListNacosConfigsRequest.class))).thenReturn(configResponse(Arrays.asList(
                config("mysql_conn.properties", "public"),
                config("redis_conn.YML", "public"),
                config("no-extension", "public"),
                config("empty-extension.", "public"),
                config(null, "public"))));
        InfrastructureAliyunMseNacosGateway gateway = gateway(client);

        List<NacosConfigMetadata> result = gateway.listConfigs(AliyunCredentialDomain.TEST,
                "cn-test", "mse-a", "uat", "public", 3, 25);

        ArgumentCaptor<ListNacosConfigsRequest> captor = ArgumentCaptor.forClass(ListNacosConfigsRequest.class);
        verify(client).listNacosConfigs(captor.capture());
        ListNacosConfigsRequest request = captor.getValue();
        assertEquals("cn-test", request.getRegionId());
        assertEquals("mse-a", request.getInstanceId());
        assertEquals("uat", request.getNamespaceId());
        assertEquals("public", request.getGroup());
        assertEquals(Integer.valueOf(3), request.getPageNum());
        assertEquals(Integer.valueOf(25), request.getPageSize());
        assertEquals(Arrays.asList(
                new NacosConfigMetadata("mysql_conn.properties", "public", "properties"),
                new NacosConfigMetadata("redis_conn.YML", "public", "yml"),
                new NacosConfigMetadata("no-extension", "public", ""),
                new NacosConfigMetadata("empty-extension.", "public", ""),
                new NacosConfigMetadata(null, "public", "")), result);
        verify(client, never()).getNacosConfig(any(GetNacosConfigRequest.class));
    }

    @Test
    void getConfigContentBuildsOneRequestAndReturnsOnlyContent() throws Exception {
        Client client = mock(Client.class);
        when(client.getNacosConfig(any(GetNacosConfigRequest.class))).thenReturn(contentResponse("secret-content"));
        InfrastructureAliyunMseNacosGateway gateway = gateway(client);

        String result = gateway.getConfigContent(AliyunCredentialDomain.TEST,
                "cn-test", "mse-a", "uat", "public", "mysql_conn.properties");

        ArgumentCaptor<GetNacosConfigRequest> captor = ArgumentCaptor.forClass(GetNacosConfigRequest.class);
        verify(client, times(1)).getNacosConfig(captor.capture());
        GetNacosConfigRequest request = captor.getValue();
        assertEquals("mse-a", request.getInstanceId());
        assertEquals("uat", request.getNamespaceId());
        assertEquals("public", request.getGroup());
        assertEquals("mysql_conn.properties", request.getDataId());
        assertEquals("secret-content", result);
    }

    @Test
    void clientCreationIsLazyAndReusesOneClientPerRegion() throws Exception {
        InfrastructureModuleProperties properties = properties();
        AtomicInteger creations = new AtomicInteger();
        Map<String, Client> createdClients = new HashMap<>();
        InfrastructureAliyunMseNacosGateway gateway = new InfrastructureAliyunMseNacosGateway(properties, (domain, regionId) -> {
            creations.incrementAndGet();
            Client client = mock(Client.class);
            when(client.listClusters(any(ListClustersRequest.class))).thenReturn(clusterResponse());
            createdClients.put(regionId, client);
            return client;
        });

        assertEquals(0, creations.get());
        assertTrue(createdClients.isEmpty());

        gateway.listClusters(AliyunCredentialDomain.TEST, "cn-a", 1, 10);
        gateway.listClusters(AliyunCredentialDomain.TEST, "cn-a", 2, 10);
        gateway.listClusters(AliyunCredentialDomain.TEST, "cn-b", 1, 10);

        assertEquals(2, creations.get());
        assertEquals(2, createdClients.size());
        verify(createdClients.get("cn-a"), times(2)).listClusters(any(ListClustersRequest.class));
        verify(createdClients.get("cn-b"), times(1)).listClusters(any(ListClustersRequest.class));
    }

    @Test
    void concurrentCallsCreateOneSharedClientPerRegionWithoutBlockingOtherRegions() throws Exception {
        int sameRegionCalls = 6;
        ExecutorService executor = Executors.newFixedThreadPool(sameRegionCalls + 1);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch regionFactoriesEntered = new CountDownLatch(2);
        CountDownLatch releaseFactories = new CountDownLatch(1);
        Map<String, AtomicInteger> factoryCalls = new ConcurrentHashMap<>();
        Map<String, Client> clients = new ConcurrentHashMap<>();
        for (String region : Arrays.asList("cn-a", "cn-b")) {
            factoryCalls.put(region, new AtomicInteger());
            Client client = mock(Client.class);
            when(client.listClusters(any(ListClustersRequest.class))).thenReturn(clusterResponse());
            clients.put(region, client);
        }
        InfrastructureAliyunMseNacosGateway gateway = new InfrastructureAliyunMseNacosGateway(properties(), (domain, regionId) -> {
            factoryCalls.get(regionId).incrementAndGet();
            regionFactoriesEntered.countDown();
            if (!releaseFactories.await(3, TimeUnit.SECONDS)) {
                throw new IllegalStateException("factory release timed out");
            }
            return clients.get(regionId);
        });
        List<Future<?>> futures = new java.util.ArrayList<>();

        try {
            for (int index = 0; index < sameRegionCalls; index++) {
                futures.add(executor.submit(() -> {
                    await(start);
                    gateway.listClusters(AliyunCredentialDomain.TEST, "cn-a", 1, 10);
                }));
            }
            futures.add(executor.submit(() -> {
                await(start);
                gateway.listClusters(AliyunCredentialDomain.TEST, "cn-b", 1, 10);
            }));

            start.countDown();
            boolean differentRegionsCreatedConcurrently = regionFactoriesEntered.await(2, TimeUnit.SECONDS);
            releaseFactories.countDown();
            for (Future<?> future : futures) {
                future.get(3, TimeUnit.SECONDS);
            }

            assertTrue(differentRegionsCreatedConcurrently,
                    "client creation for one Region must not block a different Region");
            assertEquals(1, factoryCalls.get("cn-a").get());
            assertEquals(1, factoryCalls.get("cn-b").get());
            verify(clients.get("cn-a"), times(sameRegionCalls))
                    .listClusters(any(ListClustersRequest.class));
            verify(clients.get("cn-b"), times(1)).listClusters(any(ListClustersRequest.class));
        } finally {
            releaseFactories.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS));
        }
    }

    @Test
    void convertsCredentialAndSdkRuntimeFailuresToFixedSafeMessage() throws Exception {
        InfrastructureAliyunMseNacosGateway credentialFailure = new InfrastructureAliyunMseNacosGateway(
                properties(), (domain, regionId) -> {
                    throw new Exception("credential details must not escape");
                });
        BizException credentialException = assertThrows(BizException.class,
                () -> credentialFailure.listClusters(AliyunCredentialDomain.TEST, "cn-test", 1, 10));
        assertEquals("读取 MSE/Nacos 失败", credentialException.getMessage());

        Client client = mock(Client.class);
        when(client.listClusters(any(ListClustersRequest.class)))
                .thenThrow(new RuntimeException("request signature must not escape"));
        InfrastructureAliyunMseNacosGateway sdkFailure = gateway(client);
        BizException sdkException = assertThrows(BizException.class,
                () -> sdkFailure.listClusters(AliyunCredentialDomain.TEST, "cn-test", 1, 10));
        assertEquals("读取 MSE/Nacos 失败", sdkException.getMessage());
    }

    private InfrastructureAliyunMseNacosGateway gateway(Client client) {
        return new InfrastructureAliyunMseNacosGateway(properties(), (domain, regionId) -> client);
    }

    private void assertFixedFailuresForAllOperations(InfrastructureAliyunMseNacosGateway gateway) {
        assertFixedFailure(() -> gateway.listClusters(AliyunCredentialDomain.TEST, "cn-test", 1, 10));
        assertFixedFailure(() -> gateway.listNamespaces(AliyunCredentialDomain.TEST, "cn-test", "mse-a"));
        assertFixedFailure(() -> gateway.listConfigs(AliyunCredentialDomain.TEST,
                "cn-test", "mse-a", "uat", "public", 1, 10));
        assertFixedFailure(() -> gateway.getConfigContent(AliyunCredentialDomain.TEST,
                "cn-test", "mse-a", "uat", "public", "mysql_conn.properties"));
    }

    private void assertFixedFailure(Executable operation) {
        BizException exception = assertThrows(BizException.class, operation);
        assertEquals("读取 MSE/Nacos 失败", exception.getMessage());
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(3, TimeUnit.SECONDS)) {
                throw new IllegalStateException("start timed out");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", exception);
        }
    }

    private InfrastructureModuleProperties properties() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setRequestTimeoutSeconds(7);
        return properties;
    }

    private ListClustersResponse clusterResponse(ListClustersResponseBodyData... data) {
        return new ListClustersResponse()
                .setStatusCode(200)
                .setHeaders(Collections.singletonMap("x-acs-request-id", "cluster-request"))
                .setBody(new ListClustersResponseBody()
                        .setSuccess(true)
                        .setRequestId("cluster-request")
                        .setHttpCode("200")
                        .setErrorCode("")
                        .setMessage("OK")
                        .setPageNumber(1)
                        .setPageSize(10)
                        .setTotalCount(data.length)
                        .setData(Arrays.asList(data)));
    }

    private ListEngineNamespacesResponse namespaceResponse(ListEngineNamespacesResponseBodyData... data) {
        return new ListEngineNamespacesResponse()
                .setStatusCode(200)
                .setHeaders(Collections.singletonMap("x-acs-request-id", "namespace-request"))
                .setBody(new ListEngineNamespacesResponseBody()
                        .setSuccess(true)
                        .setRequestId("namespace-request")
                        .setHttpCode("200")
                        .setErrorCode("")
                        .setMessage("OK")
                        .setPageNumber(1)
                        .setPageSize(10)
                        .setTotalCount(data.length)
                        .setData(Arrays.asList(data)));
    }

    private ListNacosConfigsResponse configResponse(List<ListNacosConfigsResponseBodyConfigurations> configs) {
        return new ListNacosConfigsResponse()
                .setStatusCode(200)
                .setHeaders(Collections.singletonMap("x-acs-request-id", "config-list-request"))
                .setBody(new ListNacosConfigsResponseBody()
                        .setSuccess(true)
                        .setRequestId("config-list-request")
                        .setHttpCode("200")
                        .setCode(200)
                        .setErrorCode("")
                        .setMessage("OK")
                        .setPageNumber(1)
                        .setPageSize(10)
                        .setTotalCount(configs.size())
                        .setConfigurations(configs));
    }

    private ListNacosConfigsResponseBodyConfigurations config(String dataId, String group) {
        return new ListNacosConfigsResponseBodyConfigurations()
                .setId("config-id")
                .setDataId(dataId)
                .setGroup(group)
                .setAppName("test-app")
                .setConfigTags("connection")
                .setDescription("test configuration");
    }

    private GetNacosConfigResponse contentResponse(String content) {
        return new GetNacosConfigResponse()
                .setStatusCode(200)
                .setHeaders(Collections.singletonMap("x-acs-request-id", "config-request"))
                .setBody(new GetNacosConfigResponseBody()
                        .setSuccess(true)
                        .setRequestId("config-request")
                        .setErrorCode("")
                        .setMessage("OK")
                        .setConfiguration(new GetNacosConfigResponseBodyConfiguration()
                                .setDataId("mysql_conn.properties")
                                .setGroup("public")
                                .setAppName("test-app")
                                .setBetaIps("")
                                .setContent(content)
                                .setDesc("test configuration")
                                .setEncryptedDataKey("")
                                .setGrayVersions(Collections.emptyList())
                                .setMd5("md5")
                                .setTags("connection")
                                .setType("properties")));
    }

}

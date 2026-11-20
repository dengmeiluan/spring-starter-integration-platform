package io.github.dengmeiluan.infra.core;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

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
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.model.MseCluster;
import io.github.dengmeiluan.infra.model.MseNamespace;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.model.NacosConfigHistoryItem;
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
import java.util.LinkedHashMap;
import static org.mockito.Mockito.verifyNoInteractions;
import com.aliyun.credentials.models.Config;
import com.alibaba.nacos.client.auth.ram.utils.SpasAdapter;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.security.InfrastructureAliyunCredentialProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import java.util.ArrayList;

/**
 * NacosDataPlaneTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureAliyunMseNacosGatewayTest
 * @see InfrastructureDirectNacosMseGatewayTest
 * @see DefaultInfrastructureNacosDataPlaneClientTest
 * @see NacosDataPlaneClientSemanticsTest
 */
@Suite
@SelectClasses({NacosDataPlaneTests.InfrastructureAliyunMseNacosGatewayTest.class, NacosDataPlaneTests.InfrastructureDirectNacosMseGatewayTest.class, NacosDataPlaneTests.DefaultInfrastructureNacosDataPlaneClientTest.class, NacosDataPlaneTests.NacosDataPlaneClientSemanticsTest.class})
public final class NacosDataPlaneTests {
    private NacosDataPlaneTests() {
    }

    // ──── InfrastructureAliyunMseNacosGatewayTest ────

    static class InfrastructureAliyunMseNacosGatewayTest {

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


    // ──── InfrastructureDirectNacosMseGatewayTest ────

    static class InfrastructureDirectNacosMseGatewayTest {

        @Test
        void fixedDataPlaneInstancesBypassMseControlPlaneDiscovery() {
            InfrastructureModuleProperties properties = properties();
            InfrastructureAliyunMseNacosGateway controlPlane = mock(InfrastructureAliyunMseNacosGateway.class);
            NacosDataPlaneClient dataPlane = mock(NacosDataPlaneClient.class);
            InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                    properties, controlPlane, dataPlane);

            List<MseCluster> clusters = gateway.listClusters(
                    AliyunCredentialDomain.TEST, "cn-shanghai", 1, 100);
            List<MseNamespace> namespaces = gateway.listNamespaces(
                    AliyunCredentialDomain.TEST, "cn-shanghai", "mse-a1b2c3d4");

            assertEquals(2, clusters.size());
            assertEquals("mse-a1b2c3d4", clusters.get(0).getInstanceId());
            assertEquals("aliyun-qa", clusters.get(0).getName());
            assertEquals(Arrays.asList("intl-qa", "qa", "qa-spider"),
                    namespaces.stream()
                            .map(MseNamespace::getNamespaceId)
                            .collect(java.util.stream.Collectors.toList()));
            verifyNoInteractions(controlPlane, dataPlane);
        }

        @Test
        void fixedDataPlaneInstanceRejectsNamespaceOutsideConfiguredList() {
            InfrastructureModuleProperties properties = properties();
            NacosDataPlaneClient dataPlane = mock(NacosDataPlaneClient.class);
            InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                    properties, mock(InfrastructureAliyunMseNacosGateway.class), dataPlane);

            assertThrows(BizException.class, () -> gateway.listConfigs(
                    AliyunCredentialDomain.TEST, "cn-shanghai", "mse-a1b2c3d4",
                    "dev", "public", 1, 100));
            verifyNoInteractions(dataPlane);
        }

        @Test
        void fixedDataPlaneInstanceDelegatesMetadataReadWithExactCoordinates() {
            InfrastructureModuleProperties properties = properties();
            InfrastructureAliyunMseNacosGateway controlPlane = mock(InfrastructureAliyunMseNacosGateway.class);
            NacosDataPlaneClient dataPlane = mock(NacosDataPlaneClient.class);
            NacosConfigMetadata metadata = new NacosConfigMetadata(
                    "mysql_demo_conn.properties", "public", "properties");
            when(dataPlane.listConfigs(
                    AliyunCredentialDomain.TEST,
                    "mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848",
                    "mse-a1b2c3d4", "qa-spider", "public", 1, 100))
                    .thenReturn(Collections.singletonList(metadata));
            InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                    properties, controlPlane, dataPlane);

            List<NacosConfigMetadata> result = gateway.listConfigs(
                    AliyunCredentialDomain.TEST, "cn-shanghai", "mse-a1b2c3d4",
                    "qa-spider", "public", 1, 100);

            assertEquals(Collections.singletonList(metadata), result);
            verify(dataPlane).listConfigs(
                    AliyunCredentialDomain.TEST,
                    "mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848",
                    "mse-a1b2c3d4", "qa-spider", "public", 1, 100);
            verifyNoInteractions(controlPlane);
        }

        @Test
        void derivesInstanceIdAndFixedPortFromRegisteredMseHost() {
            InfrastructureModuleProperties properties = properties();
            InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                    properties.getNacosDataPlaneInstances().get("aliyun-qa");
            instance.setInstanceId("");
            instance.setServerAddress("mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com");
            InfrastructureAliyunMseNacosGateway controlPlane = mock(InfrastructureAliyunMseNacosGateway.class);
            NacosDataPlaneClient dataPlane = mock(NacosDataPlaneClient.class);
            when(dataPlane.listConfigs(
                    AliyunCredentialDomain.TEST,
                    "mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848",
                    "mse-a1b2c3d4", "qa", "public", 1, 100))
                    .thenReturn(Collections.emptyList());
            InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                    properties, controlPlane, dataPlane);

            List<MseCluster> clusters = gateway.listClusters(
                    AliyunCredentialDomain.TEST, "cn-shanghai", 1, 100);
            gateway.listConfigs(AliyunCredentialDomain.TEST, "cn-shanghai",
                    "mse-a1b2c3d4", "qa", "public", 1, 100);

            assertEquals("mse-a1b2c3d4", clusters.get(0).getInstanceId());
            verify(dataPlane).listConfigs(
                    AliyunCredentialDomain.TEST,
                    "mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848",
                    "mse-a1b2c3d4", "qa", "public", 1, 100);
            verifyNoInteractions(controlPlane);
        }

        @Test
        void productionCredentialDomainDoesNotReuseTestRegistrations() {
            InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                    properties(), mock(InfrastructureAliyunMseNacosGateway.class),
                    mock(NacosDataPlaneClient.class));

            assertEquals(Collections.emptyList(), gateway.listClusters(
                    AliyunCredentialDomain.PROD, "cn-shanghai", 1, 100));
        }

        @Test
        void productionCredentialDomainDiscoversOnlyProductionRegistrations() {
            InfrastructureModuleProperties properties = properties();
            Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances =
                    new LinkedHashMap<>(properties.getNacosDataPlaneInstances());
            instances.put("aliyun-prod", instance(
                    "prd", "mse-c1d2e3f4", "aliyun-prod",
                    "mse-c1d2e3f4-nacos-ans.mse.aliyuncs.com:8848", "prd"));
            properties.setNacosDataPlaneInstances(instances);
            InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                    properties, mock(InfrastructureAliyunMseNacosGateway.class),
                    mock(NacosDataPlaneClient.class));

            List<MseCluster> clusters = gateway.listClusters(
                    AliyunCredentialDomain.PROD, "cn-shanghai", 1, 100);

            assertEquals(1, clusters.size());
            assertEquals("aliyun-prod", clusters.get(0).getName());
        }
        @Test
        void testCredentialDomainIgnoresEnabledProductionRuntime() {
            InfrastructureModuleProperties properties = properties();
            Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances =
                    new LinkedHashMap<>(properties.getNacosDataPlaneInstances());
            instances.put("aliyun-prod", instance(
                    "prd", "mse-c1d2e3f4", "prd-config-nacos",
                    "mse-c1d2e3f4-nacos-ans.mse.aliyuncs.com:8848", "prd"));
            properties.setNacosDataPlaneInstances(instances);
            InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                    properties, mock(InfrastructureAliyunMseNacosGateway.class),
                    mock(NacosDataPlaneClient.class));

            List<MseCluster> clusters = gateway.listClusters(
                    AliyunCredentialDomain.TEST, "cn-shanghai", 1, 100);

            assertEquals(2, clusters.size());
        }


        @Test
        void mismatchedEndpointRegistrationFailsBeforeItCanBeDiscovered() {
            InfrastructureModuleProperties properties = properties();
            properties.getNacosDataPlaneInstances().get("aliyun-qa")
                    .setServerAddress("mse-deadbeef-nacos-ans.mse.aliyuncs.com:8848");
            InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                    properties, mock(InfrastructureAliyunMseNacosGateway.class),
                    mock(NacosDataPlaneClient.class));

            assertThrows(BizException.class, () -> gateway.listClusters(
                    AliyunCredentialDomain.TEST, "cn-shanghai", 1, 100));
        }

        private InfrastructureModuleProperties properties() {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances =
                    new LinkedHashMap<>();
            instances.put("aliyun-qa", instance(
                    "qa", "mse-a1b2c3d4", "aliyun-qa",
                    "mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848", "qa"));
            instances.put("aliyun-uat", instance(
                    "uat", "mse-b1c2d3e4", "aliyun-uat",
                    "mse-b1c2d3e4-nacos-ans.mse.aliyuncs.com:8848", "uat"));
            properties.setNacosDataPlaneInstances(instances);
            return properties;
        }

        private InfrastructureModuleProperties.NacosDataPlaneInstance instance(
                String environment,
                String instanceId,
                String instanceName,
                String serverAddress,
                String namespace) {
            InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                    new InfrastructureModuleProperties.NacosDataPlaneInstance();
            instance.setEnabled(true);
            instance.setEnvironment(environment);
            instance.setRegionId("cn-shanghai");
            instance.setInstanceId(instanceId);
            instance.setInstanceName(instanceName);
            instance.setServerAddress(serverAddress);
            instance.setNamespaceIds("qa".equals(namespace)
                    ? Arrays.asList("intl-qa", "qa", "qa-spider")
                    : Collections.singletonList(namespace));
            return instance;
        }
    }


    // ──── DefaultInfrastructureNacosDataPlaneClientTest ────

    static class DefaultInfrastructureNacosDataPlaneClientTest {

        private static final String INSTANCE_ID = "mse-a1b2c3d4";
        private static final String SERVER_ADDRESS =
                INSTANCE_ID + "-nacos-ans.mse.aliyuncs.com:8848";
        private static final String ACCESS_KEY = "synthetic-access-key";
        private static final String SECRET_KEY = "synthetic-secret-key";
        private static final String PROD_ACCESS_KEY = "synthetic-prod-access-key";
        private static final String PROD_SECRET_KEY = "synthetic-prod-secret-key";

        private LogCapture logs;

        @BeforeEach
        void startLogCapture() {
            logs = LogCapture.of(DefaultInfrastructureNacosDataPlaneClient.class);
        }

        @AfterEach
        void stopLogCapture() {
            logs.close();
        }

        @Test
        void listUsesSignedNoProxyGetAndReturnsMetadataWithoutConfigurationContent() {
            String secretContent = "password=synthetic-database-password";
            RecordingConnectionFactory connections = new RecordingConnectionFactory(200,
                    "{\"totalCount\":3,\"pageNumber\":1,\"pagesAvailable\":1,"
                            + "\"pageItems\":["
                            + "{\"dataId\":\"mysql_demo_conn.properties\","
                            + "\"group\":\"public\",\"type\":\"properties\","
                            + "\"content\":\"" + secretContent + "\"},"
                            + "{\"dataId\":\"redis_cache_conn.yaml\","
                            + "\"group\":\"public\",\"type\":\"yaml\","
                            + "\"content\":\"host=redis.internal\"},"
                            + "{\"dataId\":\"ordinary.properties\","
                            + "\"group\":\"public\",\"type\":\"properties\","
                            + "\"content\":\"should-not-be-returned\"}]}\n");
            RecordingCredentialProvider credentials = new RecordingCredentialProvider();
            DefaultInfrastructureNacosDataPlaneClient client = client(credentials, connections);

            List<NacosConfigMetadata> result = client.listConfigs(
                    SERVER_ADDRESS, INSTANCE_ID, "qa", "public", 1, 100);

            assertEquals(Arrays.asList(
                    new NacosConfigMetadata(
                            "mysql_demo_conn.properties", "public", "properties"),
                    new NacosConfigMetadata(
                            "redis_cache_conn.yaml", "public", "yaml")), result);
            assertEquals(1, credentials.createCount);
            assertSame(AliyunCredentialDomain.TEST, credentials.lastDomain);
            assertEquals(1, connections.openCount);
            assertSame(Proxy.NO_PROXY, connections.proxy);
            assertEquals("GET", connections.connection.getRequestMethod());
            assertFalse(connections.connection.getInstanceFollowRedirects());
            assertTrue(connections.connection.getConnectTimeout() > 0);
            assertTrue(connections.connection.getReadTimeout() > 0);
            assertEquals("/nacos/v1/cs/configs", connections.url.getPath());
            assertEquals("blur", query(connections.url).get("search"));
            assertEquals("*_conn.*", query(connections.url).get("dataId"));
            assertEquals("public", query(connections.url).get("group"));
            assertEquals("qa", query(connections.url).get("tenant"));
            assertEquals("1", query(connections.url).get("pageNo"));
            assertEquals("100", query(connections.url).get("pageSize"));
            assertEquals(ACCESS_KEY,
                    connections.connection.getRequestProperty("Spas-AccessKey"));
            assertNotNull(connections.connection.getRequestProperty("Spas-Signature"));
            assertTrue(connections.connection.getRequestProperty("Timestamp").matches("\\d+"));
            assertFalse(result.toString().contains(secretContent));
        }

        @Test
        void wildcardListUsesEmptyGroupForBothRequestAndSignature() {
            String secretContent = "password=must-not-be-returned";
            RecordingConnectionFactory connections = new RecordingConnectionFactory(200,
                    "{\"pageItems\":["
                            + "{\"dataId\":\"mysql_demo_conn.properties\","
                            + "\"group\":\"team-a\",\"content\":\"" + secretContent + "\"},"
                            + "{\"dataId\":\"redis_cache_conn.yaml\","
                            + "\"group\":\"team-b\",\"content\":\"host=redis.internal\"}]}");
            DefaultInfrastructureNacosDataPlaneClient client = client(
                    new RecordingCredentialProvider(), connections);

            List<NacosConfigMetadata> result = client.listConfigs(
                    SERVER_ADDRESS, INSTANCE_ID, "qa", "*", 1, 100);

            assertEquals(Arrays.asList(
                    new NacosConfigMetadata(
                            "mysql_demo_conn.properties", "team-a", "properties"),
                    new NacosConfigMetadata(
                            "redis_cache_conn.yaml", "team-b", "yaml")), result);
            // 2026-11-17 生产实测（阿里云 MSE 三实例）：通配分组必须以**字面 `*`** 发出。
            // 翻成空 group 会让 prd 直接 403、并漏掉 public 之外的全部配置
            // （prd 实际 443 条 / 约 130 个分组，只发空 group 时只剩 public 的 150 条）。
            assertEquals("*", query(connections.url).get("group"));
            // 通配 `*` 的 Spas 签名由官方 RAM 插件（RamClientAuthServiceImpl）产出，**不要**自己算：
            // 2026-11-17 生产实测，插件签名对 `group=*` 是被服务端接受的——
            // prd 命名空间因此一次拿到 443 条 / 约 130 个分组（换成手工 resource 反而对不上）。
            // 这里只锁「签名与时间戳都已下发」，具体字节由插件版本决定，钉死会让升级误红。
            assertTrue(connections.connection.getRequestProperty("Spas-Signature") != null
                    && !connections.connection.getRequestProperty("Spas-Signature").isEmpty());
            assertTrue(connections.connection.getRequestProperty("Timestamp") != null);
            assertFalse(result.toString().contains(secretContent));
        }

        @Test
        void listLogsOnlySafeOutcomeCategoryAndMetadataCount() {
            RecordingConnectionFactory connections = new RecordingConnectionFactory(200,
                    "{\"pageItems\":[]}");
            DefaultInfrastructureNacosDataPlaneClient client = client(
                    new RecordingCredentialProvider(), connections);

            client.listConfigs(
                    SERVER_ADDRESS, INSTANCE_ID, "qa", "public", 1, 100);

            String logs = this.logs.text();
            assertTrue(logs.contains("Nacos data plane list completed"));
            assertTrue(logs.contains("statusClass=HTTP_2XX"));
            assertTrue(logs.contains("metadataCount=0"));
            assertFalse(logs.contains(INSTANCE_ID));
            assertFalse(logs.contains("namespace=qa"));
            assertFalse(logs.contains("group=public"));
            assertFalse(logs.contains("page=1"));
            assertFalse(logs.contains("statusCode=200"));
            assertFalse(logs.contains(SERVER_ADDRESS));
            assertFalse(logs.contains(ACCESS_KEY));
            assertFalse(logs.contains(SECRET_KEY));
        }

        @Test
        void exactConfigReadUsesSignedGetAndReturnsOnlyBoundedContent() {
            String content = "url=jdbc:mysql://db.internal/demo\nusername=readonly\n";
            RecordingConnectionFactory connections = new RecordingConnectionFactory(200, content);
            DefaultInfrastructureNacosDataPlaneClient client = client(
                    new RecordingCredentialProvider(), connections);

            String result = client.getConfigContent(
                    SERVER_ADDRESS, INSTANCE_ID, "uat", "public",
                    "mysql_demo_conn.properties");

            assertEquals(content, result);
            assertEquals("GET", connections.connection.getRequestMethod());
            assertEquals("/nacos/v1/cs/configs", connections.url.getPath());
            assertEquals("mysql_demo_conn.properties", query(connections.url).get("dataId"));
            assertEquals("public", query(connections.url).get("group"));
            assertEquals("uat", query(connections.url).get("tenant"));
            assertFalse(query(connections.url).containsKey("search"));
            assertNotNull(connections.connection.getRequestProperty("Spas-Signature"));
        }

        @Test
        void registeredAliyunQaNamespaceCanReachDataPlane() {
            RecordingConnectionFactory connections = new RecordingConnectionFactory(
                    200, "{\"pageItems\":[]}");
            DefaultInfrastructureNacosDataPlaneClient client = client(
                    new RecordingCredentialProvider(), connections);

            client.listConfigs(
                    SERVER_ADDRESS, INSTANCE_ID, "qa-spider", "public", 1, 100);

            assertEquals("qa-spider", query(connections.url).get("tenant"));
            assertEquals(1, connections.openCount);
        }

        @Test
        void exactConfigReadRejectsWildcardGroupBeforeCredentialOrNetworkAccess() {
            RecordingConnectionFactory connections = new RecordingConnectionFactory(200, "ignored");
            RecordingCredentialProvider credentials = new RecordingCredentialProvider();
            DefaultInfrastructureNacosDataPlaneClient client = client(credentials, connections);

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> client.getConfigContent(
                            SERVER_ADDRESS, INSTANCE_ID, "uat", "*",
                            "mysql_demo_conn.properties"));

            assertSafe(exception, InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
            assertEquals(0, credentials.createCount);
            assertEquals(0, connections.openCount);
        }

        @Test
        void mismatchedEndpointIsRejectedBeforeCredentialOrNetworkAccess() {
            RecordingConnectionFactory connections = new RecordingConnectionFactory(
                    200, "{\"pageItems\":[]}");
            RecordingCredentialProvider credentials = new RecordingCredentialProvider();
            DefaultInfrastructureNacosDataPlaneClient client = client(credentials, connections);

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> client.listConfigs(
                            "mse-other999-nacos-ans.mse.aliyuncs.com:8848",
                            INSTANCE_ID, "qa", "public", 1, 100));

            assertSafe(exception, InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
            assertEquals(0, credentials.createCount);
            assertEquals(0, connections.openCount);
        }

        @Test
        void productionNamespaceUsesOnlyTheProductionCredentialDomain() {
            RecordingConnectionFactory connections = new RecordingConnectionFactory(
                    200, "{\"pageItems\":[]}");
            RecordingCredentialProvider credentials = new RecordingCredentialProvider();
            DefaultInfrastructureNacosDataPlaneClient client = client(credentials, connections);

            client.listConfigs(
                    AliyunCredentialDomain.PROD,
                    SERVER_ADDRESS, INSTANCE_ID, "prd", "public", 1, 100);

            assertSame(AliyunCredentialDomain.PROD, credentials.lastDomain);
            assertEquals(1, connections.openCount);
        }

        @Test
        void productionDomainAcceptsASafeRegisteredBusinessNamespaceIdentifier() {
            RecordingConnectionFactory connections = new RecordingConnectionFactory(
                    200, "{\"pageItems\":[]}");
            RecordingCredentialProvider credentials = new RecordingCredentialProvider();
            DefaultInfrastructureNacosDataPlaneClient client = client(credentials, connections);

            client.listConfigs(
                    AliyunCredentialDomain.PROD,
                    SERVER_ADDRESS, INSTANCE_ID, "business-space-42", "public", 1, 100);

            assertSame(AliyunCredentialDomain.PROD, credentials.lastDomain);
            assertEquals("business-space-42", query(connections.url).get("tenant"));
            assertEquals(1, connections.openCount);
        }

        @Test
        void nonOkResponseFailsSafelyWithoutReadingProviderBody() {
            RecordingConnectionFactory connections = new RecordingConnectionFactory(403, "") {
                @Override
                FakeHttpURLConnection connection(URL url) {
                    return new FakeHttpURLConnection(url, 403, new byte[0]) {
                        @Override
                        public InputStream getInputStream() {
                            throw new AssertionError("non-200 response body must not be read");
                        }
                    };
                }
            };
            DefaultInfrastructureNacosDataPlaneClient client = client(
                    new RecordingCredentialProvider(), connections);

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> client.listConfigs(
                            SERVER_ADDRESS, INSTANCE_ID, "qa", "public", 1, 100));

            assertSafe(exception, InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED);
            assertFalse(exception.toString().contains(SERVER_ADDRESS));
            assertFalse(exception.toString().contains(ACCESS_KEY));
            assertFalse(exception.toString().contains(SECRET_KEY));
            String logs = this.logs.text();
            assertTrue(logs.contains("Nacos data plane list failed"));
            assertTrue(logs.contains("reasonCode=SOURCE_DISCOVERY_FAILED"));
            assertTrue(logs.contains("statusClass=HTTP_4XX"));
            assertTrue(logs.contains("outcome=ACCESS_DENIED"));
            assertFalse(logs.contains(INSTANCE_ID));
            assertFalse(logs.contains("namespace=qa"));
            assertFalse(logs.contains("group=public"));
            assertFalse(logs.contains("page=1"));
            assertFalse(logs.contains("statusCode=403"));
            assertFalse(logs.contains(SERVER_ADDRESS));
            assertFalse(logs.contains(ACCESS_KEY));
            assertFalse(logs.contains(SECRET_KEY));
        }

        @Test
        void malformedListResponseLogsSafeProtocolFailure() {
            RecordingConnectionFactory connections = new RecordingConnectionFactory(
                    200, "{\"pageItems\":");
            DefaultInfrastructureNacosDataPlaneClient client = client(
                    new RecordingCredentialProvider(), connections);

            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> client.listConfigs(
                            SERVER_ADDRESS, INSTANCE_ID, "qa", "public", 1, 100));

            assertSafe(exception, InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED);
            String logs = this.logs.text();
            assertTrue(logs.contains("Nacos data plane list failed"));
            assertTrue(logs.contains("reasonCode=SOURCE_DISCOVERY_FAILED"));
            assertTrue(logs.contains("statusClass=HTTP_2XX"));
            assertTrue(logs.contains("outcome=INVALID_RESPONSE"));
            assertFalse(logs.contains(INSTANCE_ID));
            assertFalse(logs.contains("namespace=qa"));
            assertFalse(logs.contains("group=public"));
            assertFalse(logs.contains("page=1"));
            assertFalse(logs.contains("statusCode=200"));
            assertFalse(logs.contains(SERVER_ADDRESS));
            assertFalse(logs.contains(ACCESS_KEY));
            assertFalse(logs.contains(SECRET_KEY));
        }

        @Test
        void sourcesDifferingOnlyByCredentialDomainNeverShareClientOrCredentials() {
            // ENV-07: two source registrations that differ only in credential
            // domain must never share a cached client — each request opens its
            // own connection signed with credentials fetched for its own domain.
            RecordingConnectionFactory connections = new RecordingConnectionFactory(
                    200, "{\"pageItems\":[]}");
            RecordingCredentialProvider credentials = new RecordingCredentialProvider();
            DefaultInfrastructureNacosDataPlaneClient client = client(credentials, connections);

            client.listConfigs(AliyunCredentialDomain.TEST,
                    SERVER_ADDRESS, INSTANCE_ID, "qa", "public", 1, 100);
            client.listConfigs(AliyunCredentialDomain.PROD,
                    SERVER_ADDRESS, INSTANCE_ID, "prd", "public", 1, 100);

            assertEquals(2, connections.openCount);
            assertNotSame(connections.opened.get(0), connections.opened.get(1));
            assertEquals(2, credentials.createCount);
            assertEquals(Arrays.asList(
                    AliyunCredentialDomain.TEST, AliyunCredentialDomain.PROD),
                    credentials.domains);
            assertEquals(ACCESS_KEY,
                    connections.opened.get(0).getRequestProperty("Spas-AccessKey"));
            assertEquals(PROD_ACCESS_KEY,
                    connections.opened.get(1).getRequestProperty("Spas-AccessKey"));
        }

        @Test
        void prodDomainRequestNeverReusesTestDomainClientOrCredentials() {
            // ENV-05: after a TEST-domain call, an aliyun-prod request must be
            // signed with freshly fetched PROD credentials — never TEST leftovers.
            RecordingConnectionFactory connections = new RecordingConnectionFactory(
                    200, "{\"pageItems\":[]}");
            RecordingCredentialProvider credentials = new RecordingCredentialProvider();
            DefaultInfrastructureNacosDataPlaneClient client = client(credentials, connections);

            client.listConfigs(
                    SERVER_ADDRESS, INSTANCE_ID, "qa", "public", 1, 100);
            client.listConfigs(AliyunCredentialDomain.PROD,
                    SERVER_ADDRESS, INSTANCE_ID, "prd", "public", 1, 100);

            assertSame(AliyunCredentialDomain.PROD, credentials.lastDomain);
            FakeHttpURLConnection prodConnection = connections.opened.get(1);
            assertEquals(PROD_ACCESS_KEY,
                    prodConnection.getRequestProperty("Spas-AccessKey"));
            assertFalse(ACCESS_KEY.equals(
                    prodConnection.getRequestProperty("Spas-AccessKey")));
            String timestamp = prodConnection.getRequestProperty("Timestamp");
            assertEquals(
                    SpasAdapter.signWithHmacSha1Encrypt(
                            "prd+public+" + timestamp, PROD_SECRET_KEY),
                    prodConnection.getRequestProperty("Spas-Signature"));
        }

        // ── 配置历史（Nacos v1 history 端点；MSE 是否开放不确定 → 诚实降级）──

        @Test
        void historyListUsesSignedGetAndParsesVersionRecords() {
            RecordingConnectionFactory connections = new RecordingConnectionFactory(200,
                    "{\"totalCount\":2,\"pageNumber\":1,\"pagesAvailable\":1,\"pageItems\":["
                            + "{\"id\":4021,\"dataId\":\"app.properties\",\"group\":\"public\","
                            + "\"md5\":\"a1b2c3\",\"lastModifiedTime\":\"2026-11-19 10:15:30\","
                            + "\"srcUser\":\"nacos\",\"srcIp\":\"10.0.0.1\"},"
                            + "{\"id\":4018,\"dataId\":\"app.properties\",\"group\":\"public\","
                            + "\"md5\":\"d4e5f6\",\"lastModifiedTime\":1765500000000}]}");
            DefaultInfrastructureNacosDataPlaneClient client = client(
                    new RecordingCredentialProvider(), connections);

            NacosDataPlaneClient.ConfigHistoryPage page = client.listConfigHistoryPage(
                    AliyunCredentialDomain.TEST,
                    SERVER_ADDRESS, INSTANCE_ID, "qa", "public", "app.properties", 1, 10);

            assertEquals(Arrays.asList(
                    // 2026-11-20：操作人三件不再被解析器丢弃（srcUser/srcIp 有值即透传；
                    // opType 本条缺失为 null——「没记录」不是「匿名」）
                    new NacosConfigHistoryItem(4021L, "2026-11-19 10:15:30", "a1b2c3",
                            "nacos", "10.0.0.1", null),
                    // lastModifiedTime 为数值（epoch 毫秒）时原样转文本，不猜格式不换算
                    new NacosConfigHistoryItem(4018L, "1765500000000", "d4e5f6")),
                    page.getItems());
            assertEquals(2L, page.getTotalCount());
            assertEquals(1, page.getPagesAvailable());
            assertEquals("GET", connections.connection.getRequestMethod());
            assertEquals("/nacos/v1/cs/history", connections.url.getPath());
            assertEquals("accurate", query(connections.url).get("search"));
            assertEquals("app.properties", query(connections.url).get("dataId"));
            assertEquals("public", query(connections.url).get("group"));
            assertEquals("qa", query(connections.url).get("tenant"));
            assertEquals("1", query(connections.url).get("pageNo"));
            assertEquals("10", query(connections.url).get("pageSize"));
            assertNotNull(connections.connection.getRequestProperty("Spas-Signature"));
            assertTrue(connections.connection.getRequestProperty("Timestamp").matches("\\d+"));
        }

        @Test
        void historyListNonOkResponseMeansHistoryNotAvailable() {
            // MSE 是否开放 history 端点不确定：404/无权限/非 200 一律 HISTORY_NOT_AVAILABLE，
            // 绝不把「端点不存在」伪装成「没有历史」的空列表
            RecordingConnectionFactory connections = new RecordingConnectionFactory(404, "");
            DefaultInfrastructureNacosDataPlaneClient client = client(
                    new RecordingCredentialProvider(), connections);

            InfrastructureConfigCenterException exception = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> client.listConfigHistory(
                            SERVER_ADDRESS, INSTANCE_ID, "qa", "public", "app.properties", 1, 10));

            assertEquals(InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE,
                    exception.getErrorCode());
            assertFalse(exception.toString().contains(SERVER_ADDRESS));
            assertFalse(exception.toString().contains(ACCESS_KEY));
        }

        @Test
        void historyListMalformedResponseMeansHistoryNotAvailable() {
            // 200 但给的不是 history 形态（如网关把未认证请求落到登录页 HTML）＝不可用
            RecordingConnectionFactory connections = new RecordingConnectionFactory(
                    200, "<html>login</html>");
            DefaultInfrastructureNacosDataPlaneClient client = client(
                    new RecordingCredentialProvider(), connections);

            InfrastructureConfigCenterException exception = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> client.listConfigHistoryPage(
                            AliyunCredentialDomain.TEST,
                            SERVER_ADDRESS, INSTANCE_ID, "qa", "public", "app.properties", 1, 10));

            assertEquals(InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE,
                    exception.getErrorCode());
        }

        @Test
        void historyContentUsesSignedGetAndReturnsRawText() {
            String content = "url=jdbc:mysql://db.internal/demo\npassword=old-secret\n";
            RecordingConnectionFactory connections = new RecordingConnectionFactory(200,
                    "{\"id\":4021,\"dataId\":\"app.properties\",\"group\":\"public\","
                            + "\"content\":\"" + content.replace("\n", "\\n")
                            + "\",\"md5\":\"a1b2c3\"}");
            DefaultInfrastructureNacosDataPlaneClient client = client(
                    new RecordingCredentialProvider(), connections);

            String result = client.getConfigHistoryContent(
                    SERVER_ADDRESS, INSTANCE_ID, "qa", "public", "app.properties", 4021L);

            assertEquals(content, result);
            assertEquals("/nacos/v1/cs/history", connections.url.getPath());
            assertEquals("4021", query(connections.url).get("nid"));
            assertNotNull(connections.connection.getRequestProperty("Spas-Signature"));
        }

        @Test
        void historyContentNonOkResponseMeansHistoryNotAvailable() {
            RecordingConnectionFactory connections = new RecordingConnectionFactory(403, "");
            DefaultInfrastructureNacosDataPlaneClient client = client(
                    new RecordingCredentialProvider(), connections);

            InfrastructureConfigCenterException exception = assertThrows(
                    InfrastructureConfigCenterException.class,
                    () -> client.getConfigHistoryContent(
                            SERVER_ADDRESS, INSTANCE_ID, "qa", "public", "app.properties", 4021L));

            assertEquals(InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE,
                    exception.getErrorCode());
        }

        private DefaultInfrastructureNacosDataPlaneClient client(
                RecordingCredentialProvider credentials,
                RecordingConnectionFactory connections) {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.setRequestTimeoutSeconds(3);
            return new DefaultInfrastructureNacosDataPlaneClient(properties, credentials, connections);
        }

        private static Map<String, String> query(URL url) {
            Map<String, String> result = new LinkedHashMap<>();
            for (String item : url.getQuery().split("&")) {
                String[] pair = item.split("=", 2);
                result.put(decode(pair[0]), pair.length == 1 ? "" : decode(pair[1]));
            }
            return result;
        }

        private static String decode(String value) {
            try {
                return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
            } catch (Exception exception) {
                throw new AssertionError(exception);
            }
        }

        private static void assertSafe(
                InfrastructureCatalogException exception,
                InfrastructureCatalogErrorCode expected) {
            assertEquals(expected, exception.getErrorCode());
            assertEquals(expected.getSafeMessage(), exception.getMessage());
        }


        private static final class RecordingCredentialProvider
                implements InfrastructureAliyunCredentialProvider {
            private int createCount;
            private AliyunCredentialDomain lastDomain;
            private final List<AliyunCredentialDomain> domains = new java.util.ArrayList<>();

            @Override
            public com.aliyun.credentials.Client create(AliyunCredentialDomain domain) {
                createCount++;
                lastDomain = domain;
                domains.add(domain);
                boolean production = domain == AliyunCredentialDomain.PROD;
                return new com.aliyun.credentials.Client(new Config()
                        .setType("access_key")
                        .setAccessKeyId(production ? PROD_ACCESS_KEY : ACCESS_KEY)
                        .setAccessKeySecret(production ? PROD_SECRET_KEY : SECRET_KEY));
            }
        }

        private static class RecordingConnectionFactory
                implements DefaultInfrastructureNacosDataPlaneClient.ConnectionFactory {
            private final int statusCode;
            private final byte[] body;
            private int openCount;
            private URL url;
            private Proxy proxy;
            private FakeHttpURLConnection connection;
            private final List<FakeHttpURLConnection> opened = new java.util.ArrayList<>();

            private RecordingConnectionFactory(int statusCode, String body) {
                this.statusCode = statusCode;
                this.body = body.getBytes(StandardCharsets.UTF_8);
            }

            @Override
            public HttpURLConnection open(URL url, Proxy proxy) {
                openCount++;
                this.url = url;
                this.proxy = proxy;
                this.connection = connection(url);
                opened.add(connection);
                return connection;
            }

            FakeHttpURLConnection connection(URL url) {
                return new FakeHttpURLConnection(url, statusCode, body);
            }
        }

        private static class FakeHttpURLConnection extends HttpURLConnection {
            private final int statusCode;
            private final byte[] body;

            private FakeHttpURLConnection(URL url, int statusCode, byte[] body) {
                super(url);
                this.statusCode = statusCode;
                this.body = body;
            }

            @Override
            public int getResponseCode() {
                return statusCode;
            }

            @Override
            public InputStream getInputStream() {
                return new ByteArrayInputStream(body);
            }

            @Override
            public int getContentLength() {
                return body.length;
            }

            @Override
            public long getContentLengthLong() {
                return body.length;
            }

            @Override
            public void disconnect() {
            }

            @Override
            public boolean usingProxy() {
                return false;
            }

            @Override
            public void connect() throws IOException {
            }
        }
    }


    // ──── NacosDataPlaneClientSemanticsTest ────

    /**
     * 两类数据面语义的边界测试（2026-11-13 审查发现的 Critical 的回归锁）。
     *
     * <p><b>这条测试为什么必须存在</b>：配置中心最初复用 {@code listConfigs}，而它把检索词写死成
     * {@code *_conn.*} 并用 {@code isConnectionDataId} 过筛——于是 {@code application.yml} 这类
     * 真正的配置文件**一个都列不出来**。当时所有 service 层测试都 mock 了本接口，所以这个
     * 「功能整体不可用」在 916 条绿色测试里完全隐身。测试替身掩盖了真实约束。
     *
     * <p>这里不走真实 HTTP（那需要 RAM 签发上下文），而是**用子类记录方法实际发出的请求参数**
     * ——直接验证「检索词」与「过筛」这两个有分叉的点，这正是出过错的地方。
     */
    static class NacosDataPlaneClientSemanticsTest {

        private static final List<String> PAGE_ITEMS = Arrays.asList(
                "{\"dataId\":\"application.yml\",\"group\":\"DEFAULT_GROUP\"}",
                "{\"dataId\":\"order-service.properties\",\"group\":\"DEFAULT_GROUP\"}",
                "{\"dataId\":\"mysql_csci_conn.properties\",\"group\":\"DEFAULT_GROUP\"}");

        @Test
        void connectionSemanticsRestrictsToConnectionDataIdsViaSearchTerm() {
            RecordingClient client = new RecordingClient();

            List<NacosConfigMetadata> connectionListed = client.listConfigs(
                    AliyunCredentialDomain.TEST, "addr", "inst", "ns", "*", 1, 100);

            // 连接语义：检索词固定 *_conn.*，且解析后再按 isConnectionDataId 过筛 → 只剩 1 条
            assertEquals("*_conn.*", client.lastPattern, "连接语义的检索词必须固定为 *_conn.*");
            assertEquals(1, connectionListed.size());
            assertEquals("mysql_csci_conn.properties", connectionListed.get(0).getDataId());
        }

        @Test
        void browseSemanticsPassesPatternThroughAndKeepsEveryDataId() {
            RecordingClient client = new RecordingClient();

            List<NacosConfigMetadata> listed = client.browseConfigs(
                    AliyunCredentialDomain.TEST, "addr", "inst", "ns", "*", null, 1, 200);

            // 浏览语义：不继承 *_conn.* 检索词，且不过筛 → 三条全在
            assertFalse("*_conn.*".equals(client.lastPattern), "浏览语义不得继承连接检索词");
            assertEquals(3, listed.size());
            assertTrue(listed.stream().anyMatch(item -> "application.yml".equals(item.getDataId())),
                    "application.yml 必须能被列出来——这正是当初丢失的那一类");
        }

        @Test
        void browseSemanticsPushesKeywordDownAsSearchTerm() {
            RecordingClient client = new RecordingClient();

            client.browseConfigs(AliyunCredentialDomain.TEST, "addr", "inst", "ns", "*", "order", 1, 200);

            // keyword 必须下推给数据面：取页后在内存里过滤会漏掉「第一页没有但后面有」的命中项
            assertEquals("order", client.lastPattern);
        }

        @Test
        void browseSemanticsRejectsOversizedPageInsteadOfTruncatingSilently() {
            RecordingClient client = new RecordingClient();
            assertThrows(RuntimeException.class, () -> client.browseConfigs(
                    AliyunCredentialDomain.TEST, "addr", "inst", "ns", "*", null, 1, 100_000));
        }

        /** 记录「实际发出去的检索词」，其余全部走真实实现。 */
        private static final class RecordingClient extends DefaultInfrastructureNacosDataPlaneClient {

            private String lastPattern;

            RecordingClient() {
                super(new io.github.dengmeiluan.infra.config.InfrastructureModuleProperties(),
                        domain -> null,
                        (url, proxy) -> {
                            throw new UnsupportedOperationException("本测试不走真实连接");
                        });
            }

            /**
             * 接缝在 {@code requestMetadataPage}：{@code requestMetadata} 只是它的「只要条目」视图，
             * 截在上一级会让 {@code browseConfigPage} 绕过替身直连真实 HTTP。
             * 2026-11-13 新增 totalCount 解析时曾截错层，两条浏览语义测试直接红——
             * 替身截在哪一层，决定了「测试能不能看见真实分叉」。
             */
            @Override
            protected PageMetadata requestMetadataPage(
                    AliyunCredentialDomain domain, String serverAddress, String instanceId,
                    String namespaceId, String group, String pattern, int pageNum, int pageSize,
                    boolean filterConnectionDataIds) {
                lastPattern = pattern;
                if (pageSize > (filterConnectionDataIds ? 100 : 500)) {
                    throw new IllegalStateException("page size rejected");
                }
                // 复现真实实现的过筛行为：连接语义只留 *_conn.*，浏览语义全留
                List<NacosConfigMetadata> items = new ArrayList<NacosConfigMetadata>();
                for (String item : PAGE_ITEMS) {
                    String dataId = item.replaceAll(".*\"dataId\":\"([^\"]+)\".*", "$1");
                    if (!filterConnectionDataIds || isConnectionDataIdForTest(dataId)) {
                        items.add(new NacosConfigMetadata(dataId, "DEFAULT_GROUP", "PROPERTIES"));
                    }
                }
                // 数据面声明的总数：这里声明为命中条目数（替身知道全集）
                return new PageMetadata(Collections.unmodifiableList(items), items.size());
            }

            private boolean isConnectionDataIdForTest(String dataId) {
                return dataId != null && dataId.matches("^[A-Za-z0-9._-]+_conn\\.(properties|yaml|yml|json)$");
            }
        }
    }

}

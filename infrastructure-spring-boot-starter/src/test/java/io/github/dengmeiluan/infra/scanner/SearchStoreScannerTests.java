package io.github.dengmeiluan.infra.scanner;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import ch.qos.logback.classic.spi.ILoggingEvent;
import io.github.dengmeiluan.testing.LogCapture;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.ElasticsearchCatalogDataPlane;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.catalog.ScannedInfrastructureResource;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.core.read.ListAppender;
import io.github.dengmeiluan.infra.core.MilvusCatalogDataPlane;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.doThrow;

/**
 * SearchStoreScannerTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureElasticsearchResourceScannerTest
 * @see InfrastructureRedisMetadataScannerTest
 * @see InfrastructureMilvusResourceScannerTest
 */
@Suite
@SelectClasses({SearchStoreScannerTests.InfrastructureElasticsearchResourceScannerTest.class, SearchStoreScannerTests.InfrastructureRedisMetadataScannerTest.class, SearchStoreScannerTests.InfrastructureMilvusResourceScannerTest.class})
public final class SearchStoreScannerTests {
    private SearchStoreScannerTests() {
    }

    // ──── InfrastructureElasticsearchResourceScannerTest ────

    static class InfrastructureElasticsearchResourceScannerTest {

        @Test
        void aliyunAndNacosInstanceScansUseValidatedSourceMetadataOnly() {
            for (InfrastructureProviderType provider : Arrays.asList(
                    InfrastructureProviderType.ALIYUN, InfrastructureProviderType.NACOS)) {
                RecordingGateway gateway = new RecordingGateway();
                InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
                InfrastructureSource source = source(provider);

                InfrastructureScanBatch batch = scanner(gateway, policy).scan(source,
                        Collections.singleton(InfrastructureResourceType.INSTANCE));

                assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus(), provider.name());
                assertEquals(1, batch.getResources().size(), provider.name());
                ScannedInfrastructureResource instance = batch.getResources().get(0);
                assertResource(instance, InfrastructureResourceType.INSTANCE,
                        source.getInstanceId());
                assertEquals("8.12", instance.getSafeAttributes().get("version"));
                assertFalse(instance.getSafeAttributes().containsKey("endpoint"));
                assertEquals(0, gateway.totalCalls(), provider.name());
                verify(policy).requireScheduledScan(source,
                        Collections.singleton(InfrastructureResourceType.INSTANCE));
            }
        }

        @Test
        void deepScanTypesRetainSafeInstanceButStayDisabledForAliyunWithoutGatewayCalls() {
            for (InfrastructureResourceType type : Arrays.asList(
                    InfrastructureResourceType.INDEX, InfrastructureResourceType.ALIAS,
                    InfrastructureResourceType.DATA_STREAM)) {
                RecordingGateway gateway = new RecordingGateway();
                InfrastructureScanBatch batch = scanner(gateway,
                        mock(InfrastructureResourcePolicy.class)).scan(
                        source(InfrastructureProviderType.ALIYUN), Collections.singleton(type));
                String context = "ALIYUN/" + type.name();
                assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus(), context);
                assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                        batch.getErrorCode(), context);
                assertEquals(1, batch.getResources().size(), context);
                assertEquals(0, gateway.totalCalls(), context);
            }
        }

        @Test
        void nacosDeepScanEnumeratesIndicesViaReadOnlyCatApi() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            ElasticsearchCatalogDataPlane dataPlane = mock(ElasticsearchCatalogDataPlane.class);
            InfrastructureSource source = source(InfrastructureProviderType.NACOS);
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
                Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
                return callback.apply(esConnection(source.getConnectionLocator()));
            });
            when(dataPlane.listIndices(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenReturn(Arrays.asList("orders-2026", "payments-2026"));
            // 2026-09-01 元信息增强：详列版本带健康/分片/文档数/存储/UUID
            java.util.Map<String, String> ordersDetail = new java.util.LinkedHashMap<>();
            ordersDetail.put("index", "orders-2026");
            ordersDetail.put("health", "green");
            ordersDetail.put("primaryShards", "1");
            ordersDetail.put("replicaShards", "1");
            ordersDetail.put("docsCount", "42");
            ordersDetail.put("storeSize", "1024");
            ordersDetail.put("uuid", "uuid-orders");
            when(dataPlane.listIndicesDetailed(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenReturn(Collections.singletonList(ordersDetail));
            when(dataPlane.listIndicesDetailed(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenAnswer(invocation -> {
                        java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                        row.put("index", "orders-2026");
                        row.put("health", "GREEN");
                        row.put("primaryShards", "1");
                        row.put("replicaShards", "1");
                        row.put("docsCount", "42");
                        row.put("storeSize", "1024");
                        row.put("uuid", "uuid-orders");
                        java.util.Map<String, String> second = new java.util.LinkedHashMap<>();
                        second.put("index", "payments-2026");
                        second.put("health", "YELLOW");
                        second.put("primaryShards", "1");
                        second.put("replicaShards", "0");
                        second.put("docsCount", "7");
                        second.put("storeSize", "512");
                        second.put("uuid", "uuid-payments");
                        return java.util.Arrays.asList(row, second);
                    });
            when(dataPlane.listAliases(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenReturn(Collections.singletonList("orders-read"));
            when(dataPlane.listAliasesDetailed(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenAnswer(invocation -> {
                        java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                        row.put("alias", "orders-read");
                        row.put("indexCount", "1");
                        return java.util.Collections.singletonList(row);
                    });
            when(dataPlane.listDataStreamsDetailed(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenAnswer(invocation -> {
                        java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                        row.put("name", "logs-nginx");
                        row.put("generation", "2");
                        row.put("backingIndexCount", "3");
                        return java.util.Collections.singletonList(row);
                    });
            when(dataPlane.listDataStreams(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenReturn(Collections.singletonList("logs-nginx"));
            InfrastructureElasticsearchResourceScanner scanner = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class), resolver, dataPlane);

            InfrastructureScanBatch deep = scanner.scan(source,
                    new LinkedHashSet<>(Arrays.asList(
                            InfrastructureResourceType.INDEX,
                            InfrastructureResourceType.ALIAS,
                            InfrastructureResourceType.DATA_STREAM)));

            assertEquals(InfrastructureScanStatus.SUCCESS, deep.getStatus());
            assertEquals(5, deep.getResources().size());
            assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                    "mse-es");
            // 2026-09-02 回归锁定：ALIAS/DATA_STREAM 的 name 键剥离后才过 validator，
            // 否则白名单拒绝→降级空属性（qa 产线 32 行 ALIAS safe_attributes={} 实证）
            assertEquals("1", deep.getResources().get(3).getSafeAttributes().get("indexCount"));
            assertEquals("2", deep.getResources().get(4).getSafeAttributes().get("generation"));
            assertEquals("3", deep.getResources().get(4).getSafeAttributes().get("backingIndexCount"));
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void nacosDeepScanSignatureSkipKeepsSingleInstanceRow() {
            // 2026-09-15 签名跳过缓存存的是上一轮含 INSTANCE 行的全量成果，命中时原样
            // addAll 会与本轮入口行同 type+name 重复，toEntities 按 resourceKey 去重即抛
            // INVALID_REQUEST——整批被拒（prod NACOS ES 目录 reconcile 持续失败实证）。
            // 锁定：第二轮（签名命中、不再详列）批次 INSTANCE 行唯一且全批无重复键。
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            ElasticsearchCatalogDataPlane dataPlane = mock(ElasticsearchCatalogDataPlane.class);
            InfrastructureSource source = source(InfrastructureProviderType.NACOS);
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
                Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
                return callback.apply(esConnection(source.getConnectionLocator()));
            });
            when(dataPlane.listIndices(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenReturn(Arrays.asList("orders-2026", "payments-2026"));
            when(dataPlane.listIndicesDetailed(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenAnswer(invocation -> {
                        java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                        row.put("index", "orders-2026");
                        row.put("health", "GREEN");
                        row.put("primaryShards", "1");
                        row.put("replicaShards", "1");
                        row.put("docsCount", "42");
                        row.put("storeSize", "1024");
                        row.put("uuid", "uuid-orders");
                        java.util.Map<String, String> second = new java.util.LinkedHashMap<>();
                        second.put("index", "payments-2026");
                        second.put("health", "YELLOW");
                        second.put("primaryShards", "1");
                        second.put("replicaShards", "0");
                        second.put("docsCount", "7");
                        second.put("storeSize", "512");
                        second.put("uuid", "uuid-payments");
                        return java.util.Arrays.asList(row, second);
                    });
            when(dataPlane.listAliases(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenReturn(Collections.singletonList("orders-read"));
            when(dataPlane.listAliasesDetailed(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenAnswer(invocation -> {
                        java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                        row.put("alias", "orders-read");
                        row.put("indexCount", "1");
                        return java.util.Collections.singletonList(row);
                    });
            when(dataPlane.listDataStreams(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenReturn(Collections.singletonList("logs-nginx"));
            when(dataPlane.listDataStreamsDetailed(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenAnswer(invocation -> {
                        java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                        row.put("name", "logs-nginx");
                        row.put("generation", "2");
                        row.put("backingIndexCount", "3");
                        return java.util.Collections.singletonList(row);
                    });
            InfrastructureElasticsearchResourceScanner scanner = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class), resolver, dataPlane);

            InfrastructureScanBatch first = scanner.scan(source,
                    new LinkedHashSet<>(Arrays.asList(
                            InfrastructureResourceType.INDEX,
                            InfrastructureResourceType.ALIAS,
                            InfrastructureResourceType.DATA_STREAM)));
            assertEquals(InfrastructureScanStatus.SUCCESS, first.getStatus());
            assertEquals(5, first.getResources().size());

            InfrastructureScanBatch second = scanner.scan(source,
                    new LinkedHashSet<>(Arrays.asList(
                            InfrastructureResourceType.INDEX,
                            InfrastructureResourceType.ALIAS,
                            InfrastructureResourceType.DATA_STREAM)));

            assertEquals(InfrastructureScanStatus.SUCCESS, second.getStatus());
            assertEquals(5, second.getResources().size());
            int instanceRows = 0;
            Set<String> keys = new java.util.HashSet<>();
            for (ScannedInfrastructureResource resource : second.getResources()) {
                if (resource.getResourceType() == InfrastructureResourceType.INSTANCE) {
                    instanceRows++;
                }
                assertTrue(keys.add(resource.getResourceType() + ":" + resource.getResourceName()),
                        "duplicate row " + resource.getResourceType() + ":" + resource.getResourceName());
            }
            assertEquals(1, instanceRows);
        }

        @Test
        void nacosDeepScanEmitsObservableLogChainWithoutSecrets() {
            // 缺陷 D 实锤：ES scanner 全程零日志（对照 InfrastructureRabbitMqResourceScanner 的
            // [RABBITMQ-DEEP-SCAN] 完整链），产线 R10 诊断因此多花了三轮取证。
            // 本测试锁定 [ES-SCAN] 入口、[ES-DEEP-SCAN] 逐类型计数与 finished 收尾，
            // 且任何日志行不得携带口令。
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            ElasticsearchCatalogDataPlane dataPlane = mock(ElasticsearchCatalogDataPlane.class);
            InfrastructureSource source = source(InfrastructureProviderType.NACOS);
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
                Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
                return callback.apply(esConnection(source.getConnectionLocator()));
            });
            when(dataPlane.listIndices(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenReturn(Arrays.asList("orders-2026", "payments-2026"));
            when(dataPlane.listIndicesDetailed(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenAnswer(invocation -> {
                        java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                        row.put("index", "orders-2026");
                        row.put("health", "GREEN");
                        row.put("primaryShards", "1");
                        row.put("replicaShards", "1");
                        row.put("docsCount", "42");
                        row.put("storeSize", "1024");
                        row.put("uuid", "uuid-orders");
                        java.util.Map<String, String> second = new java.util.LinkedHashMap<>();
                        second.put("index", "payments-2026");
                        second.put("health", "YELLOW");
                        second.put("primaryShards", "1");
                        second.put("replicaShards", "0");
                        second.put("docsCount", "7");
                        second.put("storeSize", "512");
                        second.put("uuid", "uuid-payments");
                        return java.util.Arrays.asList(row, second);
                    });
            when(dataPlane.listAliases(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenReturn(Collections.singletonList("orders-read"));
            when(dataPlane.listAliasesDetailed(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenAnswer(invocation -> {
                        java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                        row.put("alias", "orders-read");
                        row.put("indexCount", "1");
                        return java.util.Collections.singletonList(row);
                    });
            when(dataPlane.listDataStreamsDetailed(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenAnswer(invocation -> {
                        java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                        row.put("name", "logs-nginx");
                        row.put("generation", "2");
                        row.put("backingIndexCount", "3");
                        return java.util.Collections.singletonList(row);
                    });
            when(dataPlane.listDataStreams(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenReturn(Collections.singletonList("logs-nginx"));
            InfrastructureElasticsearchResourceScanner scanner = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class), resolver, dataPlane);

            // 2026-11-14：改用共享 LogCapture。原来手工 addAppender 没关 additivity，
            // 与别的测试同一个 logger 时两边互相污染——表现为「全量跑红、单跑绿」的随机红。
            InfrastructureScanBatch batch;
            java.util.List<String> messages;
            try (LogCapture capture = LogCapture.of(InfrastructureElasticsearchResourceScanner.class)) {
                batch = scanner.scan(source, new LinkedHashSet<>(Arrays.asList(
                        InfrastructureResourceType.INDEX, InfrastructureResourceType.ALIAS,
                        InfrastructureResourceType.DATA_STREAM)));
                messages = capture.messages();
            }

            assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
            assertTrue(messages.stream().anyMatch(m -> m.contains("[ES-SCAN] scan called")
                    && m.contains("provider=NACOS")), "entry log missing: " + messages);
            assertTrue(messages.stream().anyMatch(m -> m.contains("[ES-DEEP-SCAN]")
                    && m.contains("indicesDetailed=2")), "indices count log missing: " + messages);
            // 2026-09-01 元信息增强断言：详列的 health/分片/文档数必须进 safe_attributes
            ScannedInfrastructureResource detailed = null;
            for (ScannedInfrastructureResource resource : batch.getResources()) {
                if ("orders-2026".equals(resource.getResourceName())
                        && resource.getResourceType() == InfrastructureResourceType.INDEX) {
                    detailed = resource;
                    break;
                }
            }
            assertNotNull(detailed, "orders-2026 index resource missing");
            // _cat 输出小写 green——dataPlane 大写规范化后过 closed 规则
            assertEquals("GREEN", detailed.getSafeAttributes().get("health"));
            assertEquals("1", detailed.getSafeAttributes().get("primaryShards"));
            assertEquals("42", detailed.getSafeAttributes().get("docsCount"));
            assertTrue(messages.stream().anyMatch(m -> m.contains("[ES-DEEP-SCAN]")
                    && m.contains("aliasesDetailed=1")), "aliases count log missing: " + messages);
            assertTrue(messages.stream().anyMatch(m -> m.contains("[ES-DEEP-SCAN]")
                    && m.contains("dataStreamsDetailed=1")), "dataStreams count log missing: " + messages);
            assertTrue(messages.stream().anyMatch(m -> m.contains("[ES-DEEP-SCAN] finished")
                    && m.contains("resourceCount=5")), "finished log missing: " + messages);
            assertTrue(messages.stream().noneMatch(m -> m.contains("synthetic-readonly-password")),
                    "logs must never carry the password");
        }

        @Test
        void nacosDeepScanLogsWarnWhenResolvedConnectionMissing() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            ElasticsearchCatalogDataPlane dataPlane = mock(ElasticsearchCatalogDataPlane.class);
            InfrastructureSource source = source(InfrastructureProviderType.NACOS);
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
                Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
                return callback.apply(null);
            });
            InfrastructureElasticsearchResourceScanner scanner = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class), resolver, dataPlane);

            InfrastructureScanBatch batch;
            java.util.List<String> messages;
            try (LogCapture capture = LogCapture.of(InfrastructureElasticsearchResourceScanner.class)) {
                batch = scanner.scan(source,
                        Collections.singleton(InfrastructureResourceType.INDEX));
                messages = capture.messages();
            }

            assertEquals(InfrastructureScanStatus.PARTIAL, batch.getStatus());
            assertTrue(messages.stream().anyMatch(m -> m.contains("[ES-DEEP-SCAN]")
                    && m.contains("connection is NULL")), "warn log missing: " + messages);
        }

        @Test
        void nacosDeepScanFailsClosedWhenResolverHasNoConnection() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            ElasticsearchCatalogDataPlane dataPlane = mock(ElasticsearchCatalogDataPlane.class);
            InfrastructureSource source = source(InfrastructureProviderType.NACOS);
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
                Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
                return callback.apply(null);
            });
            InfrastructureElasticsearchResourceScanner scanner = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class), resolver, dataPlane);

            InfrastructureScanBatch deep = scanner.scan(source,
                    Collections.singleton(InfrastructureResourceType.INDEX));

            assertEquals(InfrastructureScanStatus.PARTIAL, deep.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, deep.getErrorCode());
            assertEquals(1, deep.getResources().size());
            verifyNoInteractions(dataPlane);
        }

        @Test
        void selfHostedScanIsDisabledWithoutGatewayCalls() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureScanBatch batch = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class)).scan(
                    source(InfrastructureProviderType.SELF_HOSTED),
                    Collections.singleton(InfrastructureResourceType.INSTANCE));

            assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, batch.getErrorCode());
            assertTrue(batch.getResources().isEmpty());
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void exactAliyunInstanceCallsOnlyTypedFindAndMapsSafeMetadata() {
            RecordingGateway gateway = new RecordingGateway();
            gateway.found = Optional.of(new CloudInfrastructureInstance(
                    "es-case", "Search Cluster", "AVAILABLE", "8.12", "two-zone",
                    Collections.emptyMap()));
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

            InfrastructureVerificationResult result = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class)).verify(source,
                    target(InfrastructureResourceType.INSTANCE, "es-case", null),
                    InfrastructureVerifyScope.RESOURCE_ONLY);

            assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
            assertResource(result.getResource(), InfrastructureResourceType.INSTANCE, "es-case");
            assertEquals("Search Cluster",
                    result.getResource().getSafeAttributes().get("displayName"));
            assertEquals("AVAILABLE", result.getResource().getSafeAttributes().get("status"));
            assertEquals("8.12", result.getResource().getSafeAttributes().get("version"));
            assertEquals("two-zone",
                    result.getResource().getSafeAttributes().get("specification"));
            assertEquals(1, gateway.findCalls);
            assertEquals("cn-test", gateway.lastRegion);
            assertEquals(InfrastructureProductType.ELASTICSEARCH, gateway.lastProduct);
            assertEquals("es-case", gateway.lastInstanceId);
        }

        @Test
        void rejectedPolicyBlocksAliyunExactInstanceBeforeFind() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
            org.mockito.Mockito.doThrow(new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN)).when(policy)
                    .requireScheduledScan(source,
                            Collections.singleton(InfrastructureResourceType.INSTANCE));

            InfrastructureVerificationResult result = scanner(gateway, policy).verify(source,
                    target(InfrastructureResourceType.INSTANCE, "es-case", null),
                    InfrastructureVerifyScope.RESOURCE_ONLY);

            assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN, result.getErrorCode());
            assertEquals(0, gateway.findCalls);
        }

        @Test
        void exactInstanceRejectsUnsafeDuplicateCloudAttributeBeforeOverlay() {
            RecordingGateway gateway = new RecordingGateway();
            gateway.found = Optional.of(new CloudInfrastructureInstance(
                    "es-case", "Search Cluster", "AVAILABLE", "8.12", "two-zone",
                    Collections.singletonMap("status", "BROKEN")));

            InfrastructureVerificationResult result = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class)).verify(
                    source(InfrastructureProviderType.ALIYUN),
                    target(InfrastructureResourceType.INSTANCE, "es-case", null),
                    InfrastructureVerifyScope.RESOURCE_ONLY);

            assertEquals(InfrastructureVerificationStatus.PARTIAL, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, result.getErrorCode());
        }

        @Test
        void everyDeepExactRouteIsDisabledWithoutGatewayCalls() {
            for (InfrastructureProviderType provider : InfrastructureProviderType.values()) {
                for (InfrastructureResourceType type : Arrays.asList(
                        InfrastructureResourceType.INDEX, InfrastructureResourceType.ALIAS,
                        InfrastructureResourceType.DATA_STREAM)) {
                    RecordingGateway gateway = new RecordingGateway();
                    InfrastructureVerificationResult result = scanner(gateway,
                            mock(InfrastructureResourcePolicy.class)).verify(source(provider),
                            target(type, "CasePreserved", null),
                            InfrastructureVerifyScope.RESOURCE_ONLY);
                    String context = provider.name() + "/" + type.name();
                    assertEquals(InfrastructureVerificationStatus.FAILED,
                            result.getStatus(), context);
                    assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                            result.getErrorCode(), context);
                    assertEquals(0, gateway.totalCalls(), context);
                }
            }
        }

        @Test
        void nacosAndSelfHostedExactInstanceAreDisabledWithoutGatewayCalls() {
            for (InfrastructureProviderType provider : Arrays.asList(
                    InfrastructureProviderType.NACOS, InfrastructureProviderType.SELF_HOSTED)) {
                RecordingGateway gateway = new RecordingGateway();
                InfrastructureVerificationResult result = scanner(gateway,
                        mock(InfrastructureResourcePolicy.class)).verify(source(provider),
                        target(InfrastructureResourceType.INSTANCE,
                                source(provider).getInstanceId(), null),
                        InfrastructureVerifyScope.RESOURCE_ONLY);
                assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus());
                assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, result.getErrorCode());
                assertEquals(0, gateway.totalCalls());
            }
        }

        @Test
        void exactMissingWrongKeyAndMalformedRowsFailClosed() {
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

            RecordingGateway missingGateway = new RecordingGateway();
            InfrastructureVerificationResult missing = scanner(missingGateway,
                    mock(InfrastructureResourcePolicy.class)).verify(source,
                    target(InfrastructureResourceType.INSTANCE, "es-case", null),
                    InfrastructureVerifyScope.RESOURCE_ONLY);
            assertEquals(InfrastructureVerificationStatus.NOT_FOUND, missing.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, missing.getErrorCode());

            RecordingGateway keyGateway = new RecordingGateway();
            keyGateway.found = Optional.of(new CloudInfrastructureInstance(
                    "es-case", "Search Cluster", "AVAILABLE", "8.12", "two-zone",
                    Collections.emptyMap()));
            InfrastructureVerificationResult wrongKey = scanner(keyGateway,
                    mock(InfrastructureResourcePolicy.class)).verify(source,
                    target(InfrastructureResourceType.INSTANCE, "es-case", "wrong-key"),
                    InfrastructureVerifyScope.RESOURCE_ONLY);
            assertEquals(InfrastructureVerificationStatus.NOT_FOUND, wrongKey.getStatus());

            RecordingGateway malformedGateway = new RecordingGateway();
            malformedGateway.found = Optional.of(new CloudInfrastructureInstance(
                    "other", "Search Cluster", "AVAILABLE", "8.12", "two-zone",
                    Collections.emptyMap()));
            InfrastructureVerificationResult malformed = scanner(malformedGateway,
                    mock(InfrastructureResourcePolicy.class)).verify(source,
                    target(InfrastructureResourceType.INSTANCE, "es-case", null),
                    InfrastructureVerifyScope.RESOURCE_ONLY);
            assertEquals(InfrastructureVerificationStatus.PARTIAL, malformed.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, malformed.getErrorCode());
        }

        @Test
        void timeoutMapsToSafePartialWithoutLeakingExceptionText() {
            RecordingGateway gateway = new RecordingGateway();
            gateway.failure = new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_TIMEOUT);

            InfrastructureVerificationResult result = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class)).verify(
                    source(InfrastructureProviderType.ALIYUN),
                    target(InfrastructureResourceType.INSTANCE, "es-case", null),
                    InfrastructureVerifyScope.RESOURCE_ONLY);

            assertEquals(InfrastructureVerificationStatus.PARTIAL, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, result.getErrorCode());
            assertFalse(result.toString().contains("private"));
        }

        @Test
        void invalidSourcesRequestsAndTargetsFailBeforePolicyOrGateway() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
            InfrastructureSource valid = source(InfrastructureProviderType.ALIYUN);
            InfrastructureSource tampered = copy(valid, "tampered", valid.getSafeAttributes());
            InfrastructureSource unsafe = copy(valid, valid.getSourceKey(),
                    Collections.singletonMap("endpoint", "https://private.invalid"));

            assertError(() -> scanner(gateway, policy).scan(tampered,
                    Collections.singleton(InfrastructureResourceType.INSTANCE)));
            assertError(() -> scanner(gateway, policy).scan(unsafe,
                    Collections.singleton(InfrastructureResourceType.INSTANCE)));
            assertError(() -> scanner(gateway, policy).scan(valid, null));
            assertError(() -> scanner(gateway, policy).scan(valid, Collections.emptySet()));
            assertError(() -> scanner(gateway, policy).scan(valid,
                    Collections.singleton(InfrastructureResourceType.TABLE)));
            assertError(() -> scanner(gateway, policy).verify(valid,
                    target(InfrastructureResourceType.INSTANCE, "es-case", null),
                    InfrastructureVerifyScope.ALL_LOCATIONS));
            assertError(() -> scanner(gateway, policy).verify(valid,
                    InfrastructureVerificationTarget.builder()
                            .productType(InfrastructureProductType.REDIS)
                            .resourceType(InfrastructureResourceType.INSTANCE)
                            .resourceName("es-case").build(),
                    InfrastructureVerifyScope.RESOURCE_ONLY));
            verifyNoInteractions(policy);
            assertEquals(0, gateway.totalCalls());
        }

        private static InfrastructureElasticsearchResourceScanner scanner(
                RecordingGateway gateway, InfrastructureResourcePolicy policy) {
            return new InfrastructureElasticsearchResourceScanner(gateway, policy,
                    mock(InfrastructureConnectionResolver.class),
                    mock(ElasticsearchCatalogDataPlane.class),
                    new InfrastructureModuleProperties());
        }

        private static InfrastructureElasticsearchResourceScanner scanner(
                RecordingGateway gateway,
                InfrastructureResourcePolicy policy,
                InfrastructureConnectionResolver resolver,
                ElasticsearchCatalogDataPlane dataPlane) {
            return new InfrastructureElasticsearchResourceScanner(gateway, policy, resolver, dataPlane,
                    new InfrastructureModuleProperties());
        }

        private static ResolvedInfrastructureConnection esConnection(SourceLocator locator) {
            Map<String, String> safe = new LinkedHashMap<>();
            safe.put("uris", "https://es.example.invalid:9200");
            safe.put("scheme", "https");
            safe.put("username", "reader");
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put("password", "synthetic-readonly-password");
            return new ResolvedInfrastructureConnection(
                    locator, "ES test connection", "https://es.example.invalid:9200",
                    "reader", SecretState.AVAILABLE, "SUCCESS", null,
                    safe, secrets, Collections.emptyMap());
        }

        private static InfrastructureSource source(InfrastructureProviderType provider) {
            Map<String, String> safe = attrs("displayName", "Search Cluster", "status", "AVAILABLE",
                    "version", "8.12", "specification", "two-zone");
            InfrastructureSource value;
            if (provider == InfrastructureProviderType.ALIYUN) {
                value = InfrastructureSource.builder().providerType(provider).environment("uat")
                        .regionId("cn-test").productType(InfrastructureProductType.ELASTICSEARCH)
                        .registrationAlias("es-cloud").instanceId("es-case")
                        .instanceName("Search Cluster").safeAttributes(safe).build();
            } else if (provider == InfrastructureProviderType.NACOS) {
                value = InfrastructureSource.builder().providerType(provider).environment("uat")
                        .regionId("cn-test").productType(InfrastructureProductType.ELASTICSEARCH)
                        .registrationAlias("es-nacos").instanceId("mse-es")
                        .instanceName("Search Cluster").namespaceId("public")
                        .namespaceName("public").group("DEFAULT_GROUP").dataId("es.yml")
                        .connectionLocator(new SourceLocator(
                                "connection-a", "locator-source-a", "cn-test", "mse-es",
                                "Search Cluster", "public", "public", "DEFAULT_GROUP",
                                "es.yml", "properties", "SEARCH", "ELASTICSEARCH"))
                        .safeAttributes(safe).build();
            } else {
                value = InfrastructureSource.builder().providerType(provider).environment("uat")
                        .regionId("internal").productType(InfrastructureProductType.ELASTICSEARCH)
                        .registrationAlias("es-self").instanceId("es-self")
                        .instanceName("Search Cluster").clusterAlias("es-self")
                        .safeAttributes(safe).build();
            }
            return copy(value, new InfrastructureResourceKeyFactory().sourceKey(value), safe);
        }

        private static InfrastructureSource copy(
                InfrastructureSource source, String key, Map<String, String> safe) {
            return InfrastructureSource.builder().sourceKey(key).providerType(source.getProviderType())
                    .environment(source.getEnvironment()).regionId(source.getRegionId())
                    .productType(source.getProductType()).registrationAlias(source.getRegistrationAlias())
                    .instanceId(source.getInstanceId()).instanceName(source.getInstanceName())
                    .clusterAlias(source.getClusterAlias()).namespaceId(source.getNamespaceId())
                    .namespaceName(source.getNamespaceName()).group(source.getGroup())
                    .dataId(source.getDataId()).connectionLocator(source.getConnectionLocator())
                    .safeAttributes(safe).build();
        }

        private static InfrastructureVerificationTarget target(
                InfrastructureResourceType type, String name, String key) {
            return InfrastructureVerificationTarget.builder().resourceKey(key)
                    .productType(InfrastructureProductType.ELASTICSEARCH)
                    .resourceType(type).resourceName(name).build();
        }

        private static Map<String, String> attrs(String... values) {
            Map<String, String> result = new LinkedHashMap<>();
            for (int index = 0; index < values.length; index += 2) {
                result.put(values[index], values[index + 1]);
            }
            return result;
        }

        private static void assertResource(
                ScannedInfrastructureResource resource,
                InfrastructureResourceType type, String name) {
            assertNotNull(resource);
            assertEquals(type, resource.getResourceType());
            assertEquals(name, resource.getResourceName());
            assertEquals(null, resource.getParentPath());
        }

        private static void assertError(Runnable operation) {
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class, operation::run);
            assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST, exception.getErrorCode());
        }

        @Test
        void indexMappingReturnsFormattedDefinitionWithMappingsAndSettings() {
            // 1.0.19 定义区升级：ES 索引定义 = mappings + settings（用户实测：mapping 要格式化、settings 缺失）
            // 服务端 pretty-print（前端零成本等宽展示）；单一 GET /{index} 提取双子树
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            ElasticsearchCatalogDataPlane dataPlane = mock(ElasticsearchCatalogDataPlane.class);
            InfrastructureSource source = source(InfrastructureProviderType.NACOS);
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
                Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
                return callback.apply(esConnection(source.getConnectionLocator()));
            });
            String pretty = "{\n  \"mappings\" : {\"properties\":{}},\n  \"settings\" : {\"index\":{}}\n}";
            when(dataPlane.getIndexDefinition(anyString(), any(), any(char[].class), anyInt(), eq("orders-2026")))
                    .thenReturn(pretty);
            InfrastructureElasticsearchResourceScanner scanner = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class), resolver, dataPlane);

            io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO definition =
                    scanner.indexMapping(source, target(
                            InfrastructureResourceType.INDEX, "orders-2026",
                            String.join("", Collections.nCopies(64, "a"))));

            assertEquals(pretty, definition.getDefinitionText());
        }

        @Test
        void indexMappingRejectsNonIndexTargets() {
            InfrastructureElasticsearchResourceScanner scanner = scanner(new RecordingGateway(),
                    mock(InfrastructureResourcePolicy.class));
            assertError(() -> scanner.indexMapping(
                    source(InfrastructureProviderType.NACOS),
                    target(InfrastructureResourceType.INSTANCE, "mse-es",
                            String.join("", Collections.nCopies(64, "a")))));
        }

        @Test
        void indexMappingFailClosedToEmptyTextWhenClusterUnreachable() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            ElasticsearchCatalogDataPlane dataPlane = mock(ElasticsearchCatalogDataPlane.class);
            InfrastructureSource source = source(InfrastructureProviderType.NACOS);
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
                Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
                return callback.apply(esConnection(source.getConnectionLocator()));
            });
            when(dataPlane.getIndexDefinition(anyString(), any(), any(char[].class), anyInt(), anyString()))
                    .thenReturn(null);
            InfrastructureElasticsearchResourceScanner scanner = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class), resolver, dataPlane);

            io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO definition =
                    scanner.indexMapping(source, target(
                            InfrastructureResourceType.INDEX, "orders-2026",
                            String.join("", Collections.nCopies(64, "a"))));

            assertEquals("", definition.getDefinitionText());
        }

        private static final class RecordingGateway implements AliyunCloudInventoryGateway {
            private Optional<CloudInfrastructureInstance> found = Optional.empty();
            private RuntimeException failure;
            private int findCalls;
            private String lastRegion;
            private String lastInstanceId;
            private InfrastructureProductType lastProduct;

            @Override
            public List<CloudInfrastructureInstance> listInstances(
                    String environment, String regionId, InfrastructureProductType productType) {
                throw new AssertionError("Elasticsearch scanner must not list instances");
            }

            @Override
            public Optional<CloudInfrastructureInstance> findInstance(
                    String environment, String regionId, InfrastructureProductType productType, String instanceId) {
                findCalls++;
                lastRegion = regionId;
                lastProduct = productType;
                lastInstanceId = instanceId;
                if (failure != null) {
                    throw failure;
                }
                return found;
            }

            @Override
            public List<CloudNamedResource> listKafkaTopics(String environment, String regionId, String instanceId) {
                throw new AssertionError("Elasticsearch scanner must not call named-resource lists");
            }

            @Override
            public List<CloudNamedResource> listKafkaConsumerGroups(String environment, String regionId, String instanceId) {
                throw new AssertionError("Elasticsearch scanner must not call named-resource lists");
            }

            @Override
            public Optional<CloudNamedResource> findKafkaTopic(
                    String environment, String regionId, String instanceId, String topicName) {
                throw new AssertionError("Elasticsearch scanner must not call named-resource finders");
            }

            @Override
            public Optional<CloudNamedResource> findKafkaConsumerGroup(
                    String environment, String regionId, String instanceId, String groupName) {
                throw new AssertionError("Elasticsearch scanner must not call named-resource finders");
            }

            @Override
            public List<CloudNamedResource> listRocketMqTopics(String environment, String regionId, String instanceId) {
                throw new AssertionError("Elasticsearch scanner must not call named-resource lists");
            }

            @Override
            public List<CloudNamedResource> listRocketMqConsumerGroups(
                    String environment, String regionId, String instanceId) {
                throw new AssertionError("Elasticsearch scanner must not call named-resource lists");
            }

            @Override
            public Optional<CloudNamedResource> findRocketMqTopic(
                    String environment, String regionId, String instanceId, String topicName) {
                throw new AssertionError("Elasticsearch scanner must not call named-resource finders");
            }

            @Override
            public Optional<CloudNamedResource> findRocketMqConsumerGroup(
                    String environment, String regionId, String instanceId, String groupName) {
                throw new AssertionError("Elasticsearch scanner must not call named-resource finders");
            }

            private int totalCalls() {
                return findCalls;
            }
        }
    }


    // ──── InfrastructureRedisMetadataScannerTest ────

    static class InfrastructureRedisMetadataScannerTest {

        /** LEVEL-GUARD：捕获前的 logger 级别，供 teardown 还原（字段而非局部——teardown 在别的作用域）。 */
        private ch.qos.logback.classic.Level __prevLevel;

        @Test
        void aliyunAndNacosScansEmitOnlyValidatedInstanceMetadata() {
            for (InfrastructureProviderType provider : Arrays.asList(
                    InfrastructureProviderType.ALIYUN, InfrastructureProviderType.NACOS)) {
                RecordingGateway gateway = new RecordingGateway();
                InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
                InfrastructureSource source = source(provider);

                InfrastructureScanBatch batch = scanner(gateway, policy).scan(source,
                        Collections.singleton(InfrastructureResourceType.INSTANCE));

                assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus(), provider.name());
                assertEquals(1, batch.getResources().size(), provider.name());
                ScannedInfrastructureResource resource = batch.getResources().get(0);
                assertResource(resource, source.getInstanceId());
                assertEquals("7.2", resource.getSafeAttributes().get("version"));
                assertEquals("8GB", resource.getSafeAttributes().get("capacity"));
                assertEquals("ENABLED", resource.getSafeAttributes().get("securityState"));
                assertFalse(resource.getSafeAttributes().containsKey("endpoint"));
                assertFalse(resource.toString().contains("credential"));
                assertEquals(0, gateway.totalCalls(), provider.name());
                verify(policy).requireScheduledScan(source,
                        Collections.singleton(InfrastructureResourceType.INSTANCE));
            }
        }

        @Test
        void everyDeeperResourceTypeIsRejectedBeforePolicyOrGateway() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

            for (InfrastructureResourceType type : InfrastructureResourceType.values()) {
                if (type == InfrastructureResourceType.INSTANCE) {
                    continue;
                }
                InfrastructureCatalogException exception = assertThrows(
                        InfrastructureCatalogException.class,
                        () -> scanner(gateway, policy).scan(source, Collections.singleton(type)),
                        type.name());
                assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                        exception.getErrorCode(), type.name());
            }
            verifyNoInteractions(policy);
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void selfHostedScanIsDisabledWithoutGatewayCalls() {
            RecordingGateway gateway = new RecordingGateway();

            InfrastructureScanBatch batch = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class)).scan(
                    source(InfrastructureProviderType.SELF_HOSTED),
                    Collections.singleton(InfrastructureResourceType.INSTANCE));

            assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, batch.getErrorCode());
            assertTrue(batch.getResources().isEmpty());
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void exactAliyunInstanceCallsOnlyTypedFindAndPreservesSafeCloudMetadata() {
            RecordingGateway gateway = new RecordingGateway();
            gateway.found = Optional.of(new CloudInfrastructureInstance(
                    "redis-case", "Cache Cluster", "AVAILABLE", "7.2", "memory-optimized",
                    attrs("capacity", "16GB", "securityState", "ENABLED")));
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

            InfrastructureVerificationResult result = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class)).verify(source,
                    target("redis-case", null), InfrastructureVerifyScope.RESOURCE_ONLY);

            assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus());
            assertResource(result.getResource(), "redis-case");
            assertEquals("Cache Cluster",
                    result.getResource().getSafeAttributes().get("displayName"));
            assertEquals("7.2", result.getResource().getSafeAttributes().get("version"));
            assertEquals("memory-optimized",
                    result.getResource().getSafeAttributes().get("specification"));
            assertEquals("16GB", result.getResource().getSafeAttributes().get("capacity"));
            assertEquals("ENABLED",
                    result.getResource().getSafeAttributes().get("securityState"));
            assertFalse(result.getResource().getSafeAttributes().containsKey("status"));
            assertEquals(1, gateway.findCalls);
            assertEquals("cn-test", gateway.lastRegion);
            assertEquals(InfrastructureProductType.REDIS, gateway.lastProduct);
            assertEquals("redis-case", gateway.lastInstanceId);
        }

        @Test
        void exactInstanceRejectsUnsafeDuplicateCloudAttributeBeforeOverlay() {
            RecordingGateway gateway = new RecordingGateway();
            gateway.found = Optional.of(new CloudInfrastructureInstance(
                    "redis-case", "Cache Cluster", null, "7.2", "memory-optimized",
                    Collections.singletonMap("displayName", "https://private.invalid")));

            InfrastructureVerificationResult result = scanner(gateway,
                    mock(InfrastructureResourcePolicy.class)).verify(
                    source(InfrastructureProviderType.ALIYUN), target("redis-case", null),
                    InfrastructureVerifyScope.RESOURCE_ONLY);

            assertEquals(InfrastructureVerificationStatus.PARTIAL, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, result.getErrorCode());
        }

        @Test
        void nacosAndSelfHostedExactVerificationStayDisabledWithoutGatewayCalls() {
            for (InfrastructureProviderType provider : Arrays.asList(
                    InfrastructureProviderType.NACOS, InfrastructureProviderType.SELF_HOSTED)) {
                RecordingGateway gateway = new RecordingGateway();
                InfrastructureSource source = source(provider);
                InfrastructureVerificationResult result = scanner(gateway,
                        mock(InfrastructureResourcePolicy.class)).verify(source,
                        target(source.getInstanceId(), null), InfrastructureVerifyScope.RESOURCE_ONLY);
                assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus());
                assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, result.getErrorCode());
                assertEquals(0, gateway.totalCalls());
            }
        }

        @Test
        void missingWrongKeyAndMalformedCloudRowsFailClosed() {
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

            RecordingGateway missingGateway = new RecordingGateway();
            InfrastructureVerificationResult missing = scanner(missingGateway,
                    mock(InfrastructureResourcePolicy.class)).verify(source,
                    target("redis-case", null), InfrastructureVerifyScope.RESOURCE_ONLY);
            assertEquals(InfrastructureVerificationStatus.NOT_FOUND, missing.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, missing.getErrorCode());

            RecordingGateway keyGateway = new RecordingGateway();
            keyGateway.found = Optional.of(new CloudInfrastructureInstance(
                    "redis-case", "Cache Cluster", null, "7.2", "memory-optimized",
                    attrs("capacity", "16GB", "securityState", "ENABLED")));
            InfrastructureVerificationResult wrongKey = scanner(keyGateway,
                    mock(InfrastructureResourcePolicy.class)).verify(source,
                    target("redis-case", "wrong-key"), InfrastructureVerifyScope.RESOURCE_ONLY);
            assertEquals(InfrastructureVerificationStatus.NOT_FOUND, wrongKey.getStatus());

            RecordingGateway malformedGateway = new RecordingGateway();
            malformedGateway.found = Optional.of(new CloudInfrastructureInstance(
                    "other", "Cache Cluster", null, "7.2", "memory-optimized",
                    attrs("capacity", "16GB", "securityState", "ENABLED")));
            InfrastructureVerificationResult malformed = scanner(malformedGateway,
                    mock(InfrastructureResourcePolicy.class)).verify(source,
                    target("redis-case", null), InfrastructureVerifyScope.RESOURCE_ONLY);
            assertEquals(InfrastructureVerificationStatus.PARTIAL, malformed.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, malformed.getErrorCode());
        }

        @Test
        void unsafeCloudAttributesAndTimeoutReturnSafePartialResults() {
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
            RecordingGateway unsafeGateway = new RecordingGateway();
            unsafeGateway.found = Optional.of(new CloudInfrastructureInstance(
                    "redis-case", "Cache Cluster", null, "7.2", "memory-optimized",
                    Collections.singletonMap("endpoint", "https://private.invalid")));
            InfrastructureVerificationResult unsafe = scanner(unsafeGateway,
                    mock(InfrastructureResourcePolicy.class)).verify(source,
                    target("redis-case", null), InfrastructureVerifyScope.RESOURCE_ONLY);
            assertEquals(InfrastructureVerificationStatus.PARTIAL, unsafe.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, unsafe.getErrorCode());

            RecordingGateway timeoutGateway = new RecordingGateway();
            timeoutGateway.failure = new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_TIMEOUT);
            InfrastructureVerificationResult timeout = scanner(timeoutGateway,
                    mock(InfrastructureResourcePolicy.class)).verify(source,
                    target("redis-case", null), InfrastructureVerifyScope.RESOURCE_ONLY);
            assertEquals(InfrastructureVerificationStatus.PARTIAL, timeout.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, timeout.getErrorCode());
        }

        @Test
        void instanceInfoFailureLogsWarnInsteadOfStayingSilent() {
            // 2026-09-18 可观测性补口：INFO 只读回填失败此前 catch 后零日志——
            // 连接长期不通完全不可见。降级语义不变（仍返回空 map 不编造），但落 WARN。
            Logger scannerLogger = (Logger) org.slf4j.LoggerFactory.getLogger(
                    InfrastructureRedisMetadataScanner.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            scannerLogger.addAppender(appender);
            // LEVEL-GUARD：级别过滤发生在源头——root 被别的测试抬到 WARN 时，
            // 只挂 appender 会捕获到空（实测「全量红、单跑绿」）。这里显式设级别并记录原值。
            __prevLevel = scannerLogger.getLevel();
            scannerLogger.setLevel(ch.qos.logback.classic.Level.TRACE);
            // LEVEL-RESTORE 由下方 teardown 负责（若缺失将在守卫中报出）。
            try {
                io.github.dengmeiluan.infra.model.SourceLocator locator = new io.github.dengmeiluan.infra.model.SourceLocator(
                        "connection", "source", "cn-test", "mse-redis", "Cache Cluster",
                        "public", "public", "DEFAULT_GROUP", "redis.yml", "YAML",
                        "DATABASE", InfrastructureProductType.REDIS.name());
                java.util.Map<String, String> safe = attrs("displayName", "Cache Cluster",
                        "version", "7.2", "specification", "memory-optimized",
                        "capacity", "8GB", "securityState", "ENABLED");
                // 注意：本测试类的 copy() 不透传 connectionLocator——此处必须全字段重建
                // 带 locator 的源，否则 NACOS INFO 回填分支被跳过、断言形同虚设。
                InfrastructureSource built = InfrastructureSource.builder()
                        .providerType(InfrastructureProviderType.NACOS).environment("uat")
                        .regionId("cn-test").productType(InfrastructureProductType.REDIS)
                        .registrationAlias("redis-nacos").instanceId("mse-redis")
                        .instanceName("Cache Cluster").namespaceId("public")
                        .namespaceName("public").group("DEFAULT_GROUP").dataId("redis.yml")
                        .connectionLocator(locator).safeAttributes(safe).build();
                InfrastructureSource nacos = InfrastructureSource.builder()
                        .sourceKey(new InfrastructureResourceKeyFactory().sourceKey(built))
                        .providerType(built.getProviderType()).environment(built.getEnvironment())
                        .regionId(built.getRegionId()).productType(built.getProductType())
                        .registrationAlias(built.getRegistrationAlias())
                        .instanceId(built.getInstanceId()).instanceName(built.getInstanceName())
                        .namespaceId(built.getNamespaceId()).namespaceName(built.getNamespaceName())
                        .group(built.getGroup()).dataId(built.getDataId())
                        .connectionLocator(locator).safeAttributes(built.getSafeAttributes()).build();

                java.util.Map<String, String> fields = new java.util.LinkedHashMap<>();
                fields.put("host", "127.0.0.1");
                fields.put("port", "6379");
                io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection resolved =
                        new io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection(
                                locator, "db", "redis://127.0.0.1:6379", null,
                                io.github.dengmeiluan.infra.model.SecretState.MISSING, "SUCCESS",
                                null, fields, java.util.Collections.emptyMap(),
                                java.util.Collections.emptyMap());
                io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver resolver =
                        org.mockito.Mockito.mock(
                                io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver.class);
                org.mockito.Mockito.when(resolver.withResolvedConnection(
                        org.mockito.ArgumentMatchers.eq(locator),
                        org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
                    java.util.function.Function<
                            io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection,
                            ?> callback = invocation.getArgument(1);
                    return callback.apply(resolved);
                });
                io.github.dengmeiluan.infra.core.RedisCatalogDataPlane dataPlane =
                        org.mockito.Mockito.mock(io.github.dengmeiluan.infra.core.RedisCatalogDataPlane.class);
                org.mockito.Mockito.when(dataPlane.fetchInstanceInfo(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyInt(),
                        org.mockito.ArgumentMatchers.anyBoolean(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyInt(),
                        org.mockito.ArgumentMatchers.anyInt()))
                        .thenThrow(new RuntimeException("connection refused"));

                InfrastructureRedisMetadataScanner scanner = new InfrastructureRedisMetadataScanner(
                        new RecordingGateway(), mock(InfrastructureResourcePolicy.class),
                        resolver, dataPlane);

                InfrastructureScanBatch batch = scanner.scan(nacos,
                        Collections.singleton(InfrastructureResourceType.INSTANCE));

                assertNotNull(batch);
                // 锁定回填分支真实走到：resolver/dataPlane 零交互 = 测试夹具失真
                org.mockito.Mockito.verify(resolver).withResolvedConnection(
                        org.mockito.ArgumentMatchers.eq(locator), org.mockito.ArgumentMatchers.any());
                org.mockito.Mockito.verify(dataPlane).fetchInstanceInfo(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyInt(),
                        org.mockito.ArgumentMatchers.anyBoolean(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyInt(),
                        org.mockito.ArgumentMatchers.anyInt());
            } finally {
                scannerLogger.detachAppender(appender);
                // LEVEL-RESTORE applied：还原捕获前的级别，避免把 TRACE 留给后面的测试
                scannerLogger.setLevel(__prevLevel);
                appender.stop();
            }
            assertTrue(appender.list.stream().anyMatch(event -> event.getLevel() == Level.WARN
                            && event.getFormattedMessage().contains("[REDIS-SCAN]")),
                    "Redis INFO 回填失败必须落 WARN，不得静默降级");
        }

        @Test
        void invalidSourceTargetAndRequestedSetFailBeforePolicyOrGateway() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
            InfrastructureSource valid = source(InfrastructureProviderType.ALIYUN);
            InfrastructureSource tampered = copy(valid, "tampered", valid.getSafeAttributes());
            InfrastructureSource unsafe = copy(valid, valid.getSourceKey(),
                    Collections.singletonMap("password", "secret"));

            assertInvalid(() -> scanner(gateway, policy).scan(tampered,
                    Collections.singleton(InfrastructureResourceType.INSTANCE)));
            assertInvalid(() -> scanner(gateway, policy).scan(unsafe,
                    Collections.singleton(InfrastructureResourceType.INSTANCE)));
            assertInvalid(() -> scanner(gateway, policy).scan(valid, null));
            assertInvalid(() -> scanner(gateway, policy).scan(valid, Collections.emptySet()));
            assertInvalid(() -> scanner(gateway, policy).scan(valid, Collections.singleton(null)));
            assertInvalid(() -> scanner(gateway, policy).verify(valid,
                    target("redis-case", null), InfrastructureVerifyScope.ALL_LOCATIONS));
            assertInvalid(() -> scanner(gateway, policy).verify(valid,
                    InfrastructureVerificationTarget.builder()
                            .productType(InfrastructureProductType.ELASTICSEARCH)
                            .resourceType(InfrastructureResourceType.INSTANCE)
                            .resourceName("redis-case").build(),
                    InfrastructureVerifyScope.RESOURCE_ONLY));
            assertInvalid(() -> scanner(gateway, policy).verify(valid,
                    InfrastructureVerificationTarget.builder()
                            .productType(InfrastructureProductType.REDIS)
                            .resourceType(InfrastructureResourceType.INSTANCE)
                            .resourceName("redis-case").parentPath("unexpected").build(),
                    InfrastructureVerifyScope.RESOURCE_ONLY));
            verifyNoInteractions(policy);
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void policyFailureOccursBeforeCloudLookup() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
            org.mockito.Mockito.doThrow(new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN))
                    .when(policy).requireScheduledScan(source,
                    Collections.singleton(InfrastructureResourceType.INSTANCE));

            InfrastructureVerificationResult result = scanner(gateway, policy).verify(source,
                    target("redis-case", null), InfrastructureVerifyScope.RESOURCE_ONLY);

            assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN, result.getErrorCode());
            assertEquals(0, gateway.totalCalls());
        }

        private static InfrastructureRedisMetadataScanner scanner(
                RecordingGateway gateway, InfrastructureResourcePolicy policy) {
            return new InfrastructureRedisMetadataScanner(gateway, policy,
                    org.mockito.Mockito.mock(io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver.class),
                    org.mockito.Mockito.mock(io.github.dengmeiluan.infra.core.RedisCatalogDataPlane.class));
        }

        private static InfrastructureSource source(InfrastructureProviderType provider) {
            Map<String, String> safe = attrs("displayName", "Cache Cluster", "version", "7.2",
                    "specification", "memory-optimized", "capacity", "8GB",
                    "securityState", "ENABLED");
            InfrastructureSource value;
            if (provider == InfrastructureProviderType.ALIYUN) {
                value = InfrastructureSource.builder().providerType(provider).environment("uat")
                        .regionId("cn-test").productType(InfrastructureProductType.REDIS)
                        .registrationAlias("redis-cloud").instanceId("redis-case")
                        .instanceName("Cache Cluster").safeAttributes(safe).build();
            } else if (provider == InfrastructureProviderType.NACOS) {
                value = InfrastructureSource.builder().providerType(provider).environment("uat")
                        .regionId("cn-test").productType(InfrastructureProductType.REDIS)
                        .registrationAlias("redis-nacos").instanceId("mse-redis")
                        .instanceName("Cache Cluster").namespaceId("public")
                        .namespaceName("public").group("DEFAULT_GROUP").dataId("redis.yml")
                        .safeAttributes(safe).build();
            } else {
                value = InfrastructureSource.builder().providerType(provider).environment("uat")
                        .regionId("internal").productType(InfrastructureProductType.REDIS)
                        .registrationAlias("redis-self").instanceId("redis-self")
                        .instanceName("Cache Cluster").clusterAlias("redis-self")
                        .safeAttributes(safe).build();
            }
            return copy(value, new InfrastructureResourceKeyFactory().sourceKey(value), safe);
        }

        private static InfrastructureSource copy(
                InfrastructureSource source, String key, Map<String, String> safe) {
            return InfrastructureSource.builder().sourceKey(key).providerType(source.getProviderType())
                    .environment(source.getEnvironment()).regionId(source.getRegionId())
                    .productType(source.getProductType()).registrationAlias(source.getRegistrationAlias())
                    .instanceId(source.getInstanceId()).instanceName(source.getInstanceName())
                    .clusterAlias(source.getClusterAlias()).namespaceId(source.getNamespaceId())
                    .namespaceName(source.getNamespaceName()).group(source.getGroup())
                    .dataId(source.getDataId()).safeAttributes(safe).build();
        }

        private static InfrastructureVerificationTarget target(String name, String key) {
            return InfrastructureVerificationTarget.builder().resourceKey(key)
                    .productType(InfrastructureProductType.REDIS)
                    .resourceType(InfrastructureResourceType.INSTANCE).resourceName(name).build();
        }

        private static Map<String, String> attrs(String... values) {
            Map<String, String> result = new LinkedHashMap<>();
            for (int index = 0; index < values.length; index += 2) {
                result.put(values[index], values[index + 1]);
            }
            return result;
        }

        private static void assertResource(ScannedInfrastructureResource resource, String name) {
            assertNotNull(resource);
            assertEquals(InfrastructureResourceType.INSTANCE, resource.getResourceType());
            assertEquals(name, resource.getResourceName());
            assertEquals(null, resource.getParentPath());
        }

        private static void assertInvalid(Runnable operation) {
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class, operation::run);
            assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST, exception.getErrorCode());
        }

        private static final class RecordingGateway implements AliyunCloudInventoryGateway {
            private Optional<CloudInfrastructureInstance> found = Optional.empty();
            private RuntimeException failure;
            private int findCalls;
            private String lastRegion;
            private String lastInstanceId;
            private InfrastructureProductType lastProduct;

            @Override
            public List<CloudInfrastructureInstance> listInstances(
                    String environment, String regionId, InfrastructureProductType productType) {
                throw new AssertionError("Redis metadata scanner must not list instances");
            }

            @Override
            public Optional<CloudInfrastructureInstance> findInstance(
                    String environment, String regionId, InfrastructureProductType productType, String instanceId) {
                findCalls++;
                lastRegion = regionId;
                lastProduct = productType;
                lastInstanceId = instanceId;
                if (failure != null) {
                    throw failure;
                }
                return found;
            }

            @Override
            public List<CloudNamedResource> listKafkaTopics(String environment, String regionId, String instanceId) {
                throw new AssertionError("Redis metadata scanner must not call named resources");
            }

            @Override
            public List<CloudNamedResource> listKafkaConsumerGroups(String environment, String regionId, String instanceId) {
                throw new AssertionError("Redis metadata scanner must not call named resources");
            }

            @Override
            public Optional<CloudNamedResource> findKafkaTopic(
                    String environment, String regionId, String instanceId, String topicName) {
                throw new AssertionError("Redis metadata scanner must not call named resources");
            }

            @Override
            public Optional<CloudNamedResource> findKafkaConsumerGroup(
                    String environment, String regionId, String instanceId, String groupName) {
                throw new AssertionError("Redis metadata scanner must not call named resources");
            }

            @Override
            public List<CloudNamedResource> listRocketMqTopics(String environment, String regionId, String instanceId) {
                throw new AssertionError("Redis metadata scanner must not call named resources");
            }

            @Override
            public List<CloudNamedResource> listRocketMqConsumerGroups(
                    String environment, String regionId, String instanceId) {
                throw new AssertionError("Redis metadata scanner must not call named resources");
            }

            @Override
            public Optional<CloudNamedResource> findRocketMqTopic(
                    String environment, String regionId, String instanceId, String topicName) {
                throw new AssertionError("Redis metadata scanner must not call named resources");
            }

            @Override
            public Optional<CloudNamedResource> findRocketMqConsumerGroup(
                    String environment, String regionId, String instanceId, String groupName) {
                throw new AssertionError("Redis metadata scanner must not call named resources");
            }

            private int totalCalls() {
                return findCalls;
            }
        }
    }


    // ──── InfrastructureMilvusResourceScannerTest ────

    static class InfrastructureMilvusResourceScannerTest {

        @Test
        void nacosDeepScanEnumeratesCollectionsViaReadOnlyRestApi() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            MilvusCatalogDataPlane dataPlane = mock(MilvusCatalogDataPlane.class);
            InfrastructureSource source = source(InfrastructureProviderType.NACOS);
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
                Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
                return callback.apply(milvusConnection(source.getConnectionLocator()));
            });
            when(dataPlane.listCollectionsDetailed(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenAnswer(invocation -> java.util.Arrays.asList(
                            row("research_report_0605", "153", "768"),
                            row("announcement", "12", "384")));
            InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

            InfrastructureScanBatch deep = scanner.scan(source,
                    Collections.singleton(InfrastructureResourceType.COLLECTION));

            assertEquals(InfrastructureScanStatus.SUCCESS, deep.getStatus());
            assertEquals(3, deep.getResources().size());
            assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                    "mse-milvus", null);
            assertResource(deep.getResources().get(1), InfrastructureResourceType.COLLECTION,
                    "research_report_0605", null);
            assertResource(deep.getResources().get(2), InfrastructureResourceType.COLLECTION,
                    "announcement", null);
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void nacosDeepScanFailsClosedWhenResolverHasNoConnection() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            MilvusCatalogDataPlane dataPlane = mock(MilvusCatalogDataPlane.class);
            InfrastructureSource source = source(InfrastructureProviderType.NACOS);
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
                Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
                return callback.apply(null);
            });
            InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

            InfrastructureScanBatch deep = scanner.scan(source,
                    Collections.singleton(InfrastructureResourceType.COLLECTION));

            assertEquals(InfrastructureScanStatus.PARTIAL, deep.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, deep.getErrorCode());
            assertEquals(1, deep.getResources().size());
        }

        @Test
        void aliyunEmitsInstanceAndFailsCollectionClosedWithoutFabricatedApis() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);
            InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy());

            InfrastructureScanBatch deep = scanner.scan(source,
                    Collections.singleton(InfrastructureResourceType.COLLECTION));

            assertEquals(InfrastructureScanStatus.PARTIAL, deep.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, deep.getErrorCode());
            assertEquals(1, deep.getResources().size());
            assertResource(deep.getResources().get(0), InfrastructureResourceType.INSTANCE,
                    "milvus-case", null);
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void unsupportedSelfHostedSourceFailsWithoutGatewayCalls() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureSource source = source(InfrastructureProviderType.SELF_HOSTED);
            InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy());

            InfrastructureScanBatch batch = scanner.scan(source,
                    Collections.singleton(InfrastructureResourceType.INSTANCE));

            assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, batch.getErrorCode());
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void policyErrorFailsScanBeforeAnyGatewayCall() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureResourcePolicy policy = policy();
            doThrow(
                    new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN))
                    .when(policy).requireScheduledScan(any(), anySet());
            InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy);

            InfrastructureScanBatch batch = scanner.scan(
                    source(InfrastructureProviderType.NACOS),
                    Collections.singleton(InfrastructureResourceType.INSTANCE));

            assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN, batch.getErrorCode());
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void disabledProvidersFailEveryExactVerificationWithoutGatewayCalls() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy());
            for (InfrastructureProviderType provider : Arrays.asList(
                    InfrastructureProviderType.SELF_HOSTED)) {
                InfrastructureSource source = source(provider);
                InfrastructureVerificationResult result = scanner.verify(
                        source, target(InfrastructureResourceType.COLLECTION, "research", null),
                        InfrastructureVerifyScope.RESOURCE_ONLY);
                assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus());
                assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, result.getErrorCode());
            }
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void aliyunExactCollectionVerificationFailsClosedWithoutGatewayCalls() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy());
            InfrastructureSource source = source(InfrastructureProviderType.ALIYUN);

            InfrastructureVerificationResult result = scanner.verify(
                    source, target(InfrastructureResourceType.COLLECTION, "research", null),
                    InfrastructureVerifyScope.RESOURCE_ONLY);

            assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, result.getErrorCode());
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void nacosExactCollectionVerificationQueriesTheDataPlane() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            MilvusCatalogDataPlane dataPlane = mock(MilvusCatalogDataPlane.class);
            InfrastructureSource source = source(InfrastructureProviderType.NACOS);
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
                Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
                return callback.apply(milvusConnection(source.getConnectionLocator()));
            });
            when(dataPlane.listCollections(anyString(), anyString(), any(char[].class), anyInt()))
                    .thenReturn(Collections.singletonList("announcement"));
            InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy(), resolver, dataPlane);

            InfrastructureVerificationResult found = scanner.verify(
                    source, target(InfrastructureResourceType.COLLECTION, "announcement", null),
                    InfrastructureVerifyScope.RESOURCE_ONLY);
            assertEquals(InfrastructureVerificationStatus.FOUND, found.getStatus());

            InfrastructureVerificationResult missing = scanner.verify(
                    source, target(InfrastructureResourceType.COLLECTION, "missing", null),
                    InfrastructureVerifyScope.RESOURCE_ONLY);
            assertEquals(InfrastructureVerificationStatus.NOT_FOUND, missing.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, missing.getErrorCode());
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void invalidSourceAndRequestsFailBeforePolicyOrGateway() {
            RecordingGateway gateway = new RecordingGateway();
            InfrastructureMilvusResourceScanner scanner = scanner(gateway, policy());
            assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST, () ->
                    scanner.scan(null, Collections.singleton(InfrastructureResourceType.INSTANCE)));
            assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST, () ->
                    scanner.scan(source(InfrastructureProviderType.NACOS),
                            Collections.emptySet()));
            assertError(InfrastructureCatalogErrorCode.INVALID_REQUEST, () ->
                    scanner.scan(source(InfrastructureProviderType.NACOS),
                            Collections.singleton(InfrastructureResourceType.QUEUE)));
            assertEquals(0, gateway.totalCalls());
        }

        private static InfrastructureMilvusResourceScanner scanner(
                RecordingGateway gateway, InfrastructureResourcePolicy policy) {
            return new InfrastructureMilvusResourceScanner(gateway, policy,
                    mock(InfrastructureConnectionResolver.class),
                    mock(MilvusCatalogDataPlane.class),
                    new InfrastructureModuleProperties());
        }

        private static InfrastructureMilvusResourceScanner scanner(
                RecordingGateway gateway,
                InfrastructureResourcePolicy policy,
                InfrastructureConnectionResolver resolver,
                MilvusCatalogDataPlane dataPlane) {
            return new InfrastructureMilvusResourceScanner(gateway, policy, resolver, dataPlane,
                    new InfrastructureModuleProperties());
        }

        private static ResolvedInfrastructureConnection milvusConnection(SourceLocator locator) {
            Map<String, String> safe = new LinkedHashMap<>();
            safe.put("host", "milvus.example.invalid:19530");
            safe.put("endpointHost", "milvus.example.invalid");
            safe.put("port", "19530");
            safe.put("proxyPort", "19530");
            safe.put("rwUser", "root");
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put("rw_passwd", "synthetic-readonly-password");
            return new ResolvedInfrastructureConnection(
                    locator, "Milvus test connection", "milvus.example.invalid:19530",
                    "root", SecretState.AVAILABLE, "SUCCESS", null,
                    safe, secrets, Collections.emptyMap());
        }

        private static InfrastructureResourcePolicy policy() {
            return mock(InfrastructureResourcePolicy.class);
        }

        private static InfrastructureVerificationTarget target(
                InfrastructureResourceType type, String name, String resourceKey) {
            return InfrastructureVerificationTarget.builder()
                    .resourceKey(resourceKey)
                    .productType(InfrastructureProductType.MILVUS)
                    .resourceType(type)
                    .resourceName(name)
                    .build();
        }

        private static InfrastructureSource source(InfrastructureProviderType provider) {
            Map<String, String> safe = attrs("displayName", "Milvus Cluster",
                    "status", "RUNNING", "version", "2.3.0", "specification", "standard");
            InfrastructureSource source;
            if (provider == InfrastructureProviderType.ALIYUN) {
                source = InfrastructureSource.builder()
                        .providerType(provider).environment("uat").regionId("cn-test")
                        .productType(InfrastructureProductType.MILVUS).registrationAlias("milvus-a")
                        .instanceId("milvus-case").instanceName("Milvus Cluster")
                        .safeAttributes(safe).build();
            } else if (provider == InfrastructureProviderType.NACOS) {
                source = InfrastructureSource.builder()
                        .providerType(provider).environment("dev").regionId("cn-test")
                        .productType(InfrastructureProductType.MILVUS).registrationAlias("milvus-nacos")
                        .instanceId("mse-milvus").instanceName("Milvus Cluster")
                        .namespaceId("public").namespaceName("public")
                        .group("DEFAULT_GROUP").dataId("milvus.yml")
                        .connectionLocator(new SourceLocator(
                                "connection-m", "locator-source-m", "cn-test", "mse-milvus",
                                "Milvus Cluster", "public", "public", "DEFAULT_GROUP",
                                "milvus.yml", "properties", "VECTOR_DATABASE", "MILVUS"))
                        .safeAttributes(safe).build();
            } else {
                source = InfrastructureSource.builder()
                        .providerType(provider).environment("uat").regionId("internal")
                        .productType(InfrastructureProductType.MILVUS).registrationAlias("milvus-self")
                        .instanceId("self-milvus").instanceName("Milvus Cluster")
                        .clusterAlias("milvus-self").safeAttributes(safe).build();
            }
            return copy(source, new InfrastructureResourceKeyFactory().sourceKey(source), safe);
        }

        private static InfrastructureSource copy(
                InfrastructureSource source, String sourceKey, Map<String, String> safeAttributes) {
            return InfrastructureSource.builder()
                    .sourceKey(sourceKey).providerType(source.getProviderType())
                    .environment(source.getEnvironment()).regionId(source.getRegionId())
                    .productType(source.getProductType()).registrationAlias(source.getRegistrationAlias())
                    .instanceId(source.getInstanceId()).instanceName(source.getInstanceName())
                    .clusterAlias(source.getClusterAlias()).namespaceId(source.getNamespaceId())
                    .namespaceName(source.getNamespaceName()).group(source.getGroup())
                    .dataId(source.getDataId()).connectionLocator(source.getConnectionLocator())
                    .safeAttributes(safeAttributes).build();
        }

        private static Map<String, String> attrs(String... values) {
            Map<String, String> result = new LinkedHashMap<>();
            for (int index = 0; index < values.length; index += 2) {
                result.put(values[index], values[index + 1]);
            }
            return result;
        }

        private static void assertResource(ScannedInfrastructureResource resource,
                                           InfrastructureResourceType type,
                                           String name,
                                           String parent) {
            assertNotNull(resource);
            assertEquals(type, resource.getResourceType());
            assertEquals(name, resource.getResourceName());
            assertEquals(parent, resource.getParentPath());
        }

        private static void assertError(
                InfrastructureCatalogErrorCode expected, Runnable operation) {
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class, operation::run);
            assertEquals(expected, exception.getErrorCode());
        }

        private static final class RecordingGateway implements AliyunCloudInventoryGateway {
            private int findInstanceCalls;

            @Override
            public List<CloudInfrastructureInstance> listInstances(
                    String environment, String regionId, InfrastructureProductType productType) {
                throw new AssertionError("Milvus scanner must not list instances");
            }

            @Override
            public java.util.Optional<CloudInfrastructureInstance> findInstance(
                    String environment, String regionId,
                    InfrastructureProductType productType, String instanceId) {
                findInstanceCalls++;
                throw new AssertionError("Milvus scanner must not query the cloud gateway");
            }

            @Override
            public List<CloudNamedResource> listKafkaTopics(
                    String environment, String regionId, String instanceId) {
                throw new AssertionError("Milvus scanner must not call Kafka APIs");
            }

            @Override
            public List<CloudNamedResource> listKafkaConsumerGroups(
                    String environment, String regionId, String instanceId) {
                throw new AssertionError("Milvus scanner must not call Kafka APIs");
            }

            @Override
            public java.util.Optional<CloudNamedResource> findKafkaTopic(
                    String environment, String regionId, String instanceId, String topicName) {
                throw new AssertionError("Milvus scanner must not call Kafka APIs");
            }

            @Override
            public java.util.Optional<CloudNamedResource> findKafkaConsumerGroup(
                    String environment, String regionId, String instanceId, String groupName) {
                throw new AssertionError("Milvus scanner must not call Kafka APIs");
            }

            @Override
            public List<CloudNamedResource> listRocketMqTopics(
                    String environment, String regionId, String instanceId) {
                throw new AssertionError("Milvus scanner must not call RocketMQ APIs");
            }

            @Override
            public List<CloudNamedResource> listRocketMqConsumerGroups(
                    String environment, String regionId, String instanceId) {
                throw new AssertionError("Milvus scanner must not call RocketMQ APIs");
            }

            @Override
            public java.util.Optional<CloudNamedResource> findRocketMqTopic(
                    String environment, String regionId, String instanceId, String topicName) {
                throw new AssertionError("Milvus scanner must not call RocketMQ APIs");
            }

            @Override
            public java.util.Optional<CloudNamedResource> findRocketMqConsumerGroup(
                    String environment, String regionId, String instanceId, String groupName) {
                throw new AssertionError("Milvus scanner must not call RocketMQ APIs");
            }

            private int totalCalls() {
                return findInstanceCalls;
            }
        }

        /** 详列行构造助手（2026-09-02 rowCount/dimension 回填回归锁）。 */
        private static java.util.Map<String, String> row(
                String name, String rowCount, String dimension) {
            java.util.Map<String, String> r = new java.util.LinkedHashMap<>();
            r.put("name", name);
            r.put("rowCount", rowCount);
            r.put("dimension", dimension);
            return r;
        }
    }

}

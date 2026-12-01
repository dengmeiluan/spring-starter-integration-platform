package io.github.dengmeiluan.infra.catalog;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProvider;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProviderRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.*;
import java.time.LocalDateTime;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * ScanPolicyTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureResourceScanSchedulerTest
 * @see InfrastructureScanCoverageTest
 * @see ScanBackoffPolicyTest
 * @see InfrastructureCatalogRuntimeTest
 */
@Suite
@SelectClasses({ScanPolicyTests.InfrastructureResourceScanSchedulerTest.class, ScanPolicyTests.InfrastructureScanCoverageTest.class, ScanPolicyTests.ScanBackoffPolicyTest.class, ScanPolicyTests.InfrastructureCatalogRuntimeTest.class})
public final class ScanPolicyTests {
    private ScanPolicyTests() {
    }

    // ──── InfrastructureResourceScanSchedulerTest ────

    static class InfrastructureResourceScanSchedulerTest {

        private InfrastructureModuleProperties properties;
        private InfrastructureSourceProvider nacosProvider;
        private InfrastructureResourceScanCoordinator coordinator;
        private io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper scanStateMapper;
        private io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper catalogMapper;
        private InfrastructureResourceScanScheduler scheduler;

        @BeforeEach
        void setUp() {
            properties = new InfrastructureModuleProperties();
            properties.getResourceCatalog().setEnabled(true);
            nacosProvider = mock(InfrastructureSourceProvider.class);
            when(nacosProvider.providerType()).thenReturn(InfrastructureProviderType.NACOS);
            when(nacosProvider.discoverSources(any())).thenReturn(
                    InfrastructureSourceDiscovery.success(
                            Collections.emptyList(), Instant.parse("2026-07-31T00:00:00Z")));
            coordinator = mock(InfrastructureResourceScanCoordinator.class);
            scanStateMapper = mock(io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper.class);
            catalogMapper = mock(io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper.class);
            scheduler = new InfrastructureResourceScanScheduler(
                    properties,
                    new InfrastructureSourceProviderRegistry(
                            Collections.singletonList(nacosProvider)),
                    coordinator,
                    new InfrastructureCatalogRuntime(new MockEnvironment()),
                    scanStateMapper);
            scheduler.setCatalogMapper(catalogMapper);
        }

        @Test
        void scheduledScanDeclaresConfigurableInitialDelay() {
            // 1.0.8：首轮扫描 initialDelay 可配（默认 0 保持产线行为）。本地调试栈需要跳过
            // 首轮全量扫描——fixedDelay 只管间隔管不了首轮，首轮与手动验证互抢线程池实证过。
            org.springframework.scheduling.annotation.Scheduled scheduled =
                    Arrays.stream(InfrastructureResourceScanScheduler.class.getDeclaredMethods())
                            .filter(method -> method.getName().equals("scanConfiguredSources"))
                            .findFirst().orElseThrow(AssertionError::new)
                            .getAnnotation(
                                    org.springframework.scheduling.annotation.Scheduled.class);
            assertNotNull(scheduled);
            assertEquals(
                    "${infrastructure.resource-catalog.scan-initial-delay-millis:0}",
                    scheduled.initialDelayString());
        }

        @Test
        void capsSourcesPerRoundAndRotatesCursorWithoutStarvingTail() {
            // 2026-12-01：全量来源一轮跑数小时会拖死宿主。限量后必须轮转起点，
            // 否则第 N+1 个来源永远轮不到——三轮各 2 个应覆盖 5 个来源中的 5 个。
            properties.getResourceCatalog().setScanMaxSourcesPerRound(2);
            when(nacosProvider.discoverSources(any())).thenAnswer(invocation -> {
                InfrastructureScanScope scope = invocation.getArgument(0);
                if ("qa".equals(scope.getEnvironment())
                        && scope.getProductTypes().contains(InfrastructureProductType.MYSQL)) {
                    List<InfrastructureSource> sources = new ArrayList<>();
                    for (int index = 0; index < 5; index++) {
                        sources.add(schedulerSource(scope, "rotate-" + index));
                    }
                    return InfrastructureSourceDiscovery.success(
                            sources, Instant.parse("2026-07-31T00:00:00Z"));
                }
                return InfrastructureSourceDiscovery.success(
                        Collections.emptyList(), Instant.parse("2026-07-31T00:00:00Z"));
            });

            List<String> firstRound = scanRoundSourceKeys();
            List<String> secondRound = scanRoundSourceKeys();
            List<String> thirdRound = scanRoundSourceKeys();

            assertEquals(2, firstRound.size());
            assertEquals(2, secondRound.size());
            assertEquals(2, thirdRound.size());
            assertEquals(2, firstRound.stream().distinct().count());
            assertEquals(0, firstRound.stream().filter(secondRound::contains).count(),
                    "第二轮必须从游标处继续，不能重复扫第一轮来源");
            Set<String> covered = new LinkedHashSet<>(firstRound);
            covered.addAll(secondRound);
            covered.addAll(thirdRound);
            assertEquals(5, covered.size(), "轮转必须覆盖全部来源，尾部不能被饿死");
        }

        private List<String> scanRoundSourceKeys() {
            org.mockito.Mockito.clearInvocations(coordinator);
            scheduler.scanConfiguredSources();
            ArgumentCaptor<InfrastructureSource> captor =
                    ArgumentCaptor.forClass(InfrastructureSource.class);
            verify(coordinator, org.mockito.Mockito.atLeastOnce())
                    .scanAndReconcile(captor.capture(), any());
            List<String> keys = new ArrayList<>();
            for (InfrastructureSource source : captor.getAllValues()) {
                keys.add(source.getSourceKey());
            }
            return keys;
        }

        @Test
        void retiresOrphanRegistryRowsWhenScopeDiscoverySucceeds() {
            // 2026-11-26（2.0.229）：发现成功且非空的 qa×MYSQL 作用域 → 退役该作用域内
            // 本轮未发现的孤儿登记行，并让扫描状态行跟随退役（RETURNING 回读键集合）。
            when(nacosProvider.discoverSources(any())).thenAnswer(invocation -> {
                InfrastructureScanScope scope = invocation.getArgument(0);
                if ("qa".equals(scope.getEnvironment())
                        && scope.getProductTypes().contains(InfrastructureProductType.MYSQL)) {
                    return InfrastructureSourceDiscovery.success(
                            Collections.singletonList(schedulerSource(scope, "live-key")),
                            Instant.parse("2026-07-31T00:00:00Z"));
                }
                return InfrastructureSourceDiscovery.success(
                        Collections.emptyList(), Instant.parse("2026-07-31T00:00:00Z"));
            });
            when(catalogMapper.selectSourceRegistryOrphanKeys(
                    any(), any(), any(), any(), any(), any()))
                    .thenReturn(Collections.singletonList("orphan-key"));
            when(catalogMapper.deleteSourceRegistryRows(any(), any(), any())).thenReturn(2);
            when(scanStateMapper.deleteScanStatesWithoutRegistry(any(), any(), any()))
                    .thenReturn(2);

            scheduler.scanConfiguredSources();

            ArgumentCaptor<List<String>> discovered = ArgumentCaptor.forClass(List.class);
            verify(catalogMapper).selectSourceRegistryOrphanKeys(
                    any(), org.mockito.ArgumentMatchers.eq("qa"),
                    org.mockito.ArgumentMatchers.eq("NACOS"),
                    org.mockito.ArgumentMatchers.eq("MYSQL"),
                    discovered.capture(), any());
            assertEquals(Collections.singletonList("live-key"), discovered.getValue());
            ArgumentCaptor<List<String>> retired = ArgumentCaptor.forClass(List.class);
            verify(scanStateMapper).deleteScanStatesWithoutRegistry(
                    any(), retired.capture(), any());
            assertEquals(Collections.singletonList("orphan-key"), retired.getValue());
        }

        @Test
        void keepsIncompleteDiscoveryScopesOutOfRetirement() {
            // 发现失败/部分成功时不得退役——PARTIAL 里缺失的那部分源可能只是本轮没读到。
            when(nacosProvider.discoverSources(any())).thenReturn(
                    InfrastructureSourceDiscovery.partial(
                            Collections.singletonList(InfrastructureSource.builder()
                                    .sourceKey("partial-key")
                                    .providerType(InfrastructureProviderType.NACOS)
                                    .environment("qa")
                                    .productType(InfrastructureProductType.MYSQL)
                                    .build()),
                            InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                            Instant.parse("2026-07-31T00:00:00Z")));

            scheduler.scanConfiguredSources();

            verify(catalogMapper, never()).selectSourceRegistryOrphanKeys(
                    any(), any(), any(), any(), any(), any());
        }

        @Test
        void neverRetiresWhenDiscoveryIsEmpty() {
            // 空发现集 fail-safe：来源侧全空（Nacos 瞬时读空/配置误删）时宁可不删。
            scheduler.scanConfiguredSources();

            verify(catalogMapper, never()).selectSourceRegistryOrphanKeys(
                    any(), any(), any(), any(), any(), any());
        }

        @Test
        void retirementHonoursDisableSwitch() {
            properties.getResourceCatalog().setSourceRetireEnabled(false);
            when(nacosProvider.discoverSources(any())).thenAnswer(invocation -> {
                InfrastructureScanScope scope = invocation.getArgument(0);
                if ("qa".equals(scope.getEnvironment())
                        && scope.getProductTypes().contains(InfrastructureProductType.MYSQL)) {
                    return InfrastructureSourceDiscovery.success(
                            Collections.singletonList(schedulerSource(scope, "live-key")),
                            Instant.parse("2026-07-31T00:00:00Z"));
                }
                return InfrastructureSourceDiscovery.success(
                        Collections.emptyList(), Instant.parse("2026-07-31T00:00:00Z"));
            });

            scheduler.scanConfiguredSources();

            verify(catalogMapper, never()).selectSourceRegistryOrphanKeys(
                    any(), any(), any(), any(), any(), any());
        }

        private static InfrastructureSource schedulerSource(
                InfrastructureScanScope scope, String sourceKey) {
            return InfrastructureSource.builder()
                    .sourceKey(sourceKey)
                    .providerType(InfrastructureProviderType.NACOS)
                    .environment(scope.getEnvironment())
                    .productType(scope.getProductTypes().iterator().next())
                    .build();
        }

        @Test
        void skipsProductionNacosWhenObservationDisabled() {
            properties.getResourceCatalog().setProductionEnabled(true);
            properties.getResourceCatalog().setProductionProducts(
                    Collections.singletonList("MYSQL"));

            scheduler.scanConfiguredSources();

            assertFalse(scannedEnvironments().contains("prod"));
        }

        @Test
        void scansProductionNacosWhenObservationEnabled() {
            properties.getResourceCatalog().setProductionObservationEnabled(true);
            properties.getResourceCatalog().setProductionObservationProducts(
                    Collections.singletonList("MYSQL"));

            scheduler.scanConfiguredSources();

            List<InfrastructureScanScope> production = new ArrayList<>();
            for (InfrastructureScanScope scope : capturedScopes()) {
                if ("prod".equals(scope.getEnvironment())
                        && scope.getProductTypes().contains(InfrastructureProductType.MYSQL)) {
                    production.add(scope);
                }
            }
            assertFalse(production.isEmpty());
            assertTrue(production.get(0).getRequestedResourceTypes()
                    .contains(InfrastructureResourceType.TABLE));
        }

        @Test
        void productionObservationEnablesKafkaTopicAndConsumerGroupDeepScan() {
            // 用户实报「Kafka topic/消费组在监控里活着，资源中心却没有」：生产观测开启且
            // 产品白名单含 KAFKA 时，调度必须请求 TOPIC + CONSUMER_GROUP 深扫（只读枚举）。
            properties.getResourceCatalog().setProductionObservationEnabled(true);
            properties.getResourceCatalog().setProductionObservationProducts(
                    Collections.singletonList("KAFKA"));

            scheduler.scanConfiguredSources();

            InfrastructureScanScope prodKafka = null;
            for (InfrastructureScanScope scope : capturedScopes()) {
                if ("prod".equals(scope.getEnvironment())
                        && scope.getProductTypes().contains(InfrastructureProductType.KAFKA)) {
                    prodKafka = scope;
                    break;
                }
            }
            assertNotNull(prodKafka, "生产 KAFKA 应在观测开启后被调度");
            assertTrue(prodKafka.getRequestedResourceTypes()
                    .contains(InfrastructureResourceType.TOPIC), "生产 KAFKA 应请求 TOPIC 深扫");
            assertTrue(prodKafka.getRequestedResourceTypes()
                    .contains(InfrastructureResourceType.CONSUMER_GROUP), "生产 KAFKA 应请求 CONSUMER_GROUP 深扫");
        }

        @Test
        void kafkaStaysOutOfProductionWhenObservationListOnlyCoversMysql() {
            // 负控：观测开着，但名单只列 MYSQL——KAFKA 不得混进生产扫描（白名单是收紧阀）
            properties.getResourceCatalog().setProductionObservationEnabled(true);
            properties.getResourceCatalog().setProductionObservationProducts(
                    Collections.singletonList("MYSQL"));

            scheduler.scanConfiguredSources();

            for (InfrastructureScanScope scope : capturedScopes()) {
                if ("prod".equals(scope.getEnvironment())) {
                    assertFalse(scope.getProductTypes().contains(InfrastructureProductType.KAFKA),
                            "KAFKA 不在观测白名单，不应进入生产扫描");
                }
            }
        }

        @Test
        void keepsProductionNacosSkippedForProductsOutsideObservationList() {
            properties.getResourceCatalog().setProductionObservationEnabled(true);
            properties.getResourceCatalog().setProductionObservationProducts(
                    Collections.singletonList("POSTGRESQL"));

            scheduler.scanConfiguredSources();

            boolean observed = false;
            for (InfrastructureScanScope scope : capturedScopes()) {
                if (!"prod".equals(scope.getEnvironment())) {
                    continue;
                }
                assertFalse(scope.getProductTypes().contains(
                        InfrastructureProductType.MYSQL));
                observed = observed || scope.getProductTypes().contains(
                        InfrastructureProductType.POSTGRESQL);
            }
            assertTrue(observed);
        }

        @Test
        void keepsNonProductionScansUnchangedWhenObservationDisabled() {
            scheduler.scanConfiguredSources();

            List<String> environments = scannedEnvironments();
            assertTrue(environments.contains("dev"));
            assertTrue(environments.contains("qa"));
            assertTrue(environments.contains("uat"));
            assertFalse(environments.contains("prod"));
        }

        @Test
        void skipsEverythingWhenCatalogDisabled() {
            properties.getResourceCatalog().setEnabled(false);

            scheduler.scanConfiguredSources();

            verify(nacosProvider, never()).discoverSources(any());
        }

        @Test
        void skipsSourcesStillInBackoffWindow() {
            // T14：退避未到期的来源本轮不提交扫描——失败来源不再每轮白打网络不通的目标
            InfrastructureSource blocked = InfrastructureSource.builder()
                    .sourceKey("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
                    .providerType(InfrastructureProviderType.NACOS)
                    .environment("qa")
                    .productType(InfrastructureProductType.MYSQL)
                    .build();
            when(nacosProvider.discoverSources(any())).thenReturn(
                    InfrastructureSourceDiscovery.success(
                            Collections.singletonList(blocked), Instant.parse("2026-07-31T00:00:00Z")));
            when(scanStateMapper.selectBackoffBlockedSourceKeys(
                    org.mockito.ArgumentMatchers.eq(InfrastructureCatalogOrigin.REAL),
                    org.mockito.ArgumentMatchers.any()))
                    .thenReturn(Collections.singletonList(blocked.getSourceKey()));

            scheduler.scanConfiguredSources();

            verify(coordinator, never()).scanAndReconcile(
                    org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anySet());
        }

        private List<InfrastructureScanScope> capturedScopes() {
            ArgumentCaptor<InfrastructureScanScope> captor =
                    ArgumentCaptor.forClass(InfrastructureScanScope.class);
            verify(nacosProvider, org.mockito.Mockito.atLeastOnce()).discoverSources(captor.capture());
            return captor.getAllValues();
        }

        private List<String> scannedEnvironments() {
            List<String> environments = new ArrayList<>();
            for (InfrastructureScanScope scope : capturedScopes()) {
                if (!environments.contains(scope.getEnvironment())) {
                    environments.add(scope.getEnvironment());
                }
            }
            return environments;
        }

        @Test
        void productionDeepScanListStillDrivesDeepTypesWhenObservationDisabled() {
            properties.getResourceCatalog().setProductionEnabled(true);
            properties.getResourceCatalog().setProductionProducts(
                    Arrays.asList("MYSQL", "RDS"));
            properties.getResourceCatalog().setProductionDeepScanProducts(
                    Collections.singletonList("RDS"));

            scheduler.scanConfiguredSources();

            assertFalse(scannedEnvironments().contains("prod"));
        }

        @Test
        void requestsQueueAndExchangeForRabbitMqDeepScanInTestEnvironments() {
            scheduler.scanConfiguredSources();

            List<InfrastructureScanScope> rabbitScopes = new ArrayList<>();
            for (InfrastructureScanScope scope : capturedScopes()) {
                if (scope.getProductTypes().contains(InfrastructureProductType.RABBITMQ)) {
                    rabbitScopes.add(scope);
                }
            }
            assertFalse(rabbitScopes.isEmpty(), "RABBITMQ 应被纳入调度扫描");
            for (InfrastructureScanScope scope : rabbitScopes) {
                assertTrue(scope.getRequestedResourceTypes().contains(
                        InfrastructureResourceType.QUEUE),
                        scope.getEnvironment() + " 应请求 QUEUE 深扫");
                assertTrue(scope.getRequestedResourceTypes().contains(
                        InfrastructureResourceType.EXCHANGE),
                        scope.getEnvironment() + " 应请求 EXCHANGE 深扫");
            }
        }

        @Test
        void requestsCollectionForMilvusDeepScanInTestEnvironments() {
            scheduler.scanConfiguredSources();

            List<InfrastructureScanScope> milvusScopes = new ArrayList<>();
            for (InfrastructureScanScope scope : capturedScopes()) {
                if (scope.getProductTypes().contains(InfrastructureProductType.MILVUS)) {
                    milvusScopes.add(scope);
                }
            }
            assertFalse(milvusScopes.isEmpty(), "MILVUS 应被纳入调度扫描");
            for (InfrastructureScanScope scope : milvusScopes) {
                assertTrue(scope.getRequestedResourceTypes().contains(
                        InfrastructureResourceType.COLLECTION),
                        scope.getEnvironment() + " 应请求 COLLECTION 深扫");
            }
        }
    }


    // ──── InfrastructureScanCoverageTest ────

    /**
     * {@link InfrastructureScanCoverage} 合约测试——输入边界验证与值对象不变式。
     */
    static class InfrastructureScanCoverageTest {

        @Test
        void computesUnscheduledAsRegistryMinusScanned() {
            // 已登记 10 个来源,其中 SUCCESS 3 / PARTIAL 2 / FAILED 1,则 6 个已调度,4 个未调度
            InfrastructureScanCoverage coverage = InfrastructureScanCoverage.of(10, Arrays.asList(
                new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.SUCCESS, 3),
                new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.PARTIAL, 2),
                new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.FAILED, 1)
            ));

            assertEquals(10, coverage.getRegisteredSourceCount());
            assertEquals(3, coverage.getSuccessCount());
            assertEquals(2, coverage.getPartialCount());
            assertEquals(1, coverage.getFailedCount());
            assertEquals(4, coverage.getUnscheduledCount());
        }

        @Test
        void neverReportsNegativeUnscheduledWhenScanStateOutrunsRegistry() {
            // scan_state 有 10 行,但已登记来源只有 7 个(可能刚退役了 3 个)——未调度数不得为负
            InfrastructureScanCoverage coverage = InfrastructureScanCoverage.of(7, Arrays.asList(
                new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.SUCCESS, 6),
                new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.PARTIAL, 3),
                new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.FAILED, 1)
            ));

            assertEquals(0, coverage.getUnscheduledCount(), "扫描状态行数超出已登记来源时,未调度数应为 0 而非负数");
        }

        @Test
        void emptyRegistryProducesZeroAcrossAllMetrics() {
            // 无已登记来源时,所有维度为 0
            InfrastructureScanCoverage coverage = InfrastructureScanCoverage.of(0, Collections.emptyList());
            assertEquals(0, coverage.getRegisteredSourceCount());
            assertEquals(0, coverage.getSuccessCount());
            assertEquals(0, coverage.getPartialCount());
            assertEquals(0, coverage.getFailedCount());
            assertEquals(0, coverage.getUnscheduledCount());
        }

        @Test
        void countsAllThreeStatusesSeparately() {
            // 验证三种已知状态各自计数互不混淆
            InfrastructureScanCoverage coverage = InfrastructureScanCoverage.of(20, Arrays.asList(
                new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.SUCCESS, 8),
                new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.PARTIAL, 5),
                new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.FAILED, 3)
            ));

            assertEquals(20, coverage.getRegisteredSourceCount());
            assertEquals(8, coverage.getSuccessCount());
            assertEquals(5, coverage.getPartialCount());
            assertEquals(3, coverage.getFailedCount());
            assertEquals(4, coverage.getUnscheduledCount(), "20 已登记 - 16 已扫描 = 4 未调度");
        }
    }


    // ──── ScanBackoffPolicyTest ────

    /**
     * 退避梯度锁（T14）：300/600/1200/2400/3600 封顶、成功复位、防御分支。
     */
    static class ScanBackoffPolicyTest {

        private static final LocalDateTime NOW = LocalDateTime.of(2026, 8, 13, 12, 0, 0);
        private static final int MAX = 3600;

        @Test
        void failuresGrowExponentiallyAndCapAtMax() {
            int[] expectedSeconds = {300, 600, 1200, 2400, 3600, 3600, 3600};
            for (int previous = 0; previous < expectedSeconds.length; previous++) {
                ScanBackoffPolicy.Decision decision =
                        ScanBackoffPolicy.next(previous, false, NOW, MAX);
                assertEquals(previous + 1, decision.getConsecutiveFailures());
                assertEquals(NOW.plusSeconds(expectedSeconds[previous]), decision.getNextAttemptAfter(),
                        "previous=" + previous);
            }
        }

        @Test
        void tenthConsecutiveFailureStaysCapped() {
            ScanBackoffPolicy.Decision decision = ScanBackoffPolicy.next(9, false, NOW, MAX);
            assertEquals(10, decision.getConsecutiveFailures());
            assertEquals(NOW.plusSeconds(MAX), decision.getNextAttemptAfter());
        }

        @Test
        void successResetsBackoff() {
            ScanBackoffPolicy.Decision decision = ScanBackoffPolicy.next(7, true, NOW, MAX);
            assertEquals(0, decision.getConsecutiveFailures());
            assertNull(decision.getNextAttemptAfter());
        }

        @Test
        void negativeFailuresAreTreatedAsZero() {
            ScanBackoffPolicy.Decision decision = ScanBackoffPolicy.next(-3, false, NOW, MAX);
            assertEquals(1, decision.getConsecutiveFailures());
            assertEquals(NOW.plusSeconds(300), decision.getNextAttemptAfter());
        }

        @Test
        void invalidMaxBackoffIsRejected() {
            assertThrows(IllegalArgumentException.class,
                    () -> ScanBackoffPolicy.next(0, false, NOW, 60));
        }
    }


    // ──── InfrastructureCatalogRuntimeTest ────

    static class InfrastructureCatalogRuntimeTest {

        @Test
        void normalRuntimeIsAlwaysReal() {
            InfrastructureCatalogRuntime runtime =
                    new InfrastructureCatalogRuntime(new MockEnvironment());

            assertEquals(InfrastructureCatalogOrigin.REAL, runtime.origin());
        }

        @Test
        void e2eProfileIsAlwaysE2eAndRejectsRealProviderActions() {
            MockEnvironment environment = new MockEnvironment();
            environment.setActiveProfiles("e2e");
            InfrastructureCatalogRuntime runtime =
                    new InfrastructureCatalogRuntime(environment);

            assertEquals(InfrastructureCatalogOrigin.E2E, runtime.origin());
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    runtime::requireRealProviderAction);
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                    exception.getErrorCode());
        }
    }

}

package io.github.dengmeiluan.infra.catalog;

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
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructureResourceScanSchedulerTest {

    private InfrastructureModuleProperties properties;
    private InfrastructureSourceProvider nacosProvider;
    private InfrastructureResourceScanCoordinator coordinator;
    private io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper scanStateMapper;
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
        scheduler = new InfrastructureResourceScanScheduler(
                properties,
                new InfrastructureSourceProviderRegistry(
                        Collections.singletonList(nacosProvider)),
                coordinator,
                new InfrastructureCatalogRuntime(new MockEnvironment()),
                scanStateMapper);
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

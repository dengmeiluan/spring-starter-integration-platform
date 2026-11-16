package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceCatalogService;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceLocatorServiceImpl;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanCoordinator;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScannerRegistry;
import io.github.dengmeiluan.infra.link.InfrastructureAliyunConsoleLinkBuilder;
import io.github.dengmeiluan.infra.link.InfrastructureSelfHostedConsoleLinkBuilder;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProviderRegistry;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsAggregateVO;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Task 7：catalogStats 切投影表唯一路径（「聚合表未就绪降级物理表」分支删除，
 * 对齐 Task 6 决策）。2.0.0 性能终局（V7）：GROUPING SETS 单查询一次扫描输出
 * 全部五个统计（替代旧 5 聚合并行查询——DB 侧 worker 竞争实测 900ms）；
 * 权限为先经源注册表解析授权 source_key 数组（selectAuthorizedSourceKeys，
 * 数百行小表毫秒级）再单列 IN 下推。语义保持：物理计数 = sum(member_count)；
 * 越权修复先例——无权组/解析空集 → 零计数不触查询（fail-closed）。
 */
@ExtendWith(MockitoExtension.class)
class InfrastructureResourceCatalogStatsServiceTest {

    private static final InfrastructureAccessScope VIEW =
            new InfrastructureAccessScope(true, false);
    private static final InfrastructureAccessScope NONE =
            new InfrastructureAccessScope(false, false);
    private static final Instant NOW = Instant.parse("2026-07-24T03:00:00Z");
    /** V7 授权 source_key（64 位 hex，过 LOCATOR_SOURCE_KEY 防御正则）。 */
    private static final List<String> AUTHORIZED_KEYS = Collections.singletonList(
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");

    @Mock
    private InfrastructureResourceCatalogMapper catalogMapper;
    @Mock
    private InfrastructureResourceScanStateMapper scanStateMapper;
    @Mock
    private InfrastructureResourcePolicy policy;
    @Mock
    private InfrastructureSourceProviderRegistry providerRegistry;
    @Mock
    private InfrastructureResourceScannerRegistry scannerRegistry;
    @Mock
    private InfrastructureResourceScanCoordinator coordinator;
    @Mock
    private InfrastructureResourceCatalogService catalogService;
    @Mock
    private InfrastructureAliyunConsoleLinkBuilder aliyunLinkBuilder;
    @Mock
    private InfrastructureSelfHostedConsoleLinkBuilder selfHostedLinkBuilder;
    @Mock
    private InfrastructureResourceSearchDocMapper docMapper;

    private InfrastructureResourceLocatorServiceImpl service;

    @BeforeEach
    void setUp() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.getResourceCatalog().setEnabled(true);
        service = new InfrastructureResourceLocatorServiceImpl(
                catalogMapper, scanStateMapper, policy, providerRegistry,
                scannerRegistry, coordinator, catalogService,
                aliyunLinkBuilder, selfHostedLinkBuilder,
                properties, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC),
                new InfrastructureCatalogRuntime(new MockEnvironment()));
        service.setSearchDocMapper(docMapper);
    }

    @AfterEach
    void shutdownService() throws Exception {
        if (service != null) {
            // shutdown() 为包私有方法，这里通过反射释放实时搜索线程池
            java.lang.reflect.Method shutdown = InfrastructureResourceLocatorServiceImpl
                    .class.getDeclaredMethod("shutdown");
            shutdown.setAccessible(true);
            shutdown.invoke(service);
        }
    }

    @Test
    void statsAssembleTotalsAndTypeCountsFromGroupingSetsRows() {
        stubAllowedScope();
        when(docMapper.statsAggregate(eq(InfrastructureCatalogOrigin.REAL),
                eq(AUTHORIZED_KEYS)))
                .thenReturn(Arrays.asList(
                        aggRow(null, null, null, 7L, 12L),
                        aggRow("TABLE", null, null, 5L, null),
                        aggRow("TOPIC", null, null, 2L, null)));

        InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);

        assertEquals(7L, result.getLogicalCount());
        assertEquals(12L, result.getPhysicalCount());
        assertEquals(2, result.getTypeCounts().size());
        assertEquals("TABLE", result.getTypeCounts().get(0).getResourceType());
        assertEquals(5L, result.getTypeCounts().get(0).getLogicalCount());
        assertEquals("TOPIC", result.getTypeCounts().get(1).getResourceType());
        assertEquals(2L, result.getTypeCounts().get(1).getLogicalCount());
        // 未涉结构/产品维度：GROUPING SETS 未输出该分组行，VO 得空列表而非 null
        assertTrue(result.getStructureCounts().isEmpty());
        assertTrue(result.getProductTypeCounts().isEmpty());
        // 投影唯一路径：聚合表 catalogGroup* 与物理表降级 catalog* mapper 已随 2.0.0 退役删除
    }

    @Test
    void statsAssembleProductStructureCrossRowsForHeatmap() {
        stubAllowedScope();
        when(docMapper.statsAggregate(eq(InfrastructureCatalogOrigin.REAL),
                eq(AUTHORIZED_KEYS)))
                .thenReturn(Arrays.asList(
                        aggRow(null, null, null, 10L, 20L),
                        aggRow(null, "CONSISTENT", "MYSQL", 8L, null),
                        aggRow(null, "STRUCTURE_DRIFT", "MYSQL", 2L, null),
                        aggRow(null, "CONSISTENT", "KAFKA", 5L, null),
                        aggRow("TABLE", null, null, 9L, null),
                        aggRow(null, null, "MYSQL", 10L, null)));

        InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);

        // 交叉行（product×structure 均非空）单独成列表：产品名升序、同产品计数降序
        assertEquals(3, result.getProductStructureCounts().size());
        assertEquals("KAFKA", result.getProductStructureCounts().get(0).getProductType());
        assertEquals("MYSQL", result.getProductStructureCounts().get(1).getProductType());
        assertEquals("CONSISTENT", result.getProductStructureCounts().get(1).getStructureStatus());
        assertEquals(8L, result.getProductStructureCounts().get(1).getLogicalCount());
        assertEquals("STRUCTURE_DRIFT", result.getProductStructureCounts().get(2).getStructureStatus());
        // 交叉行不得被误归单维行（判定顺序在单维之前）
        assertEquals(1, result.getProductTypeCounts().size());
        assertEquals(10L, result.getProductTypeCounts().get(0).getLogicalCount());
        assertEquals(1, result.getTypeCounts().size());
    }

    @Test
    void statsTypeCountsAreReturnedAsImmutableList() {
        stubAllowedScope();
        when(docMapper.statsAggregate(eq(InfrastructureCatalogOrigin.REAL),
                eq(AUTHORIZED_KEYS)))
                .thenReturn(Arrays.asList(
                        aggRow(null, null, null, 1L, 1L),
                        aggRow("TABLE", null, null, 1L, null)));

        InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);

        assertThrows(UnsupportedOperationException.class,
                () -> result.getTypeCounts().add(typeCount("TOPIC", 1L)));
    }

    @Test
    void statsResolvesAuthorizedSourceKeysAndPushesThemIntoAggregateQuery() {
        // 权限下推（V7 终局）：allowed 下推源注册表解析（selectAuthorizedSourceKeys），
        // 解析出的 source_key 数组下推 GROUPING SETS 单查询（EXISTS 半连接）
        List<InfrastructureAllowedLocation> allowed = stubAllowedScope();
        when(docMapper.statsAggregate(any(), anyList()))
                .thenReturn(Collections.singletonList(aggRow(null, null, null, 1L, 2L)));

        service.catalogStats(VIEW);

        verify(catalogMapper).selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), eq(allowed));
        verify(docMapper).statsAggregate(
                eq(InfrastructureCatalogOrigin.REAL), eq(AUTHORIZED_KEYS));
    }

    @Test
    void emptyAllowedScopeYieldsZeroStatsWithoutProjectionQueries() {
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(Collections.emptyList());

        InfrastructureCatalogStatsVO result = service.catalogStats(VIEW);

        assertEquals(0L, result.getLogicalCount());
        assertEquals(0L, result.getPhysicalCount());
        assertTrue(result.getTypeCounts().isEmpty());
        assertTrue(result.getStructureCounts().isEmpty());
        assertTrue(result.getProductTypeCounts().isEmpty());
        verify(catalogMapper, never()).selectAuthorizedSourceKeys(any(), any());
        verify(docMapper, never()).statsAggregate(any(), any());
    }

    @Test
    void nullRowsFromMapperIsRejectedAsInternalError() {
        stubAllowedScope();
        when(docMapper.statsAggregate(any(), anyList())).thenReturn(null);

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class, () -> service.catalogStats(VIEW));
        assertEquals(InfrastructureCatalogErrorCode.INTERNAL_ERROR, exception.getErrorCode());
    }

    @Test
    void nullLogicalCountRowIsRejectedAsInternalError() {
        stubAllowedScope();
        when(docMapper.statsAggregate(any(), anyList()))
                .thenReturn(Collections.singletonList(
                        aggRow(null, null, null, null, null)));

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class, () -> service.catalogStats(VIEW));
        assertEquals(InfrastructureCatalogErrorCode.INTERNAL_ERROR, exception.getErrorCode());
    }

    @Test
    void viewlessScopeIsRejectedBeforeQueryingMapper() {
        assertThrows(InfrastructureCatalogException.class,
                () -> service.catalogStats(NONE));

        verifyNoInteractions(catalogMapper, docMapper);
        verifyNoInteractions(policy);
    }

    @Test
    void nullScopeIsRejectedBeforeQueryingMapper() {
        assertThrows(InfrastructureCatalogException.class,
                () -> service.catalogStats(null));

        verifyNoInteractions(catalogMapper, docMapper);
        verifyNoInteractions(policy);
    }

    private List<InfrastructureAllowedLocation> stubAllowedScope() {
        InfrastructureAllowedLocation allowed = InfrastructureAllowedLocation.builder()
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment("uat")
                .regionId("cn-test-1")
                .productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("rocket-a")
                .instanceId("instance-a")
                .build();
        List<InfrastructureAllowedLocation> scope = Collections.singletonList(allowed);
        when(policy.allowedCatalogScope(eq(VIEW),
                eq(InfrastructureCatalogAction.SEARCH), anySet()))
                .thenReturn(scope);
        when(catalogMapper.selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), eq(scope)))
                .thenReturn(AUTHORIZED_KEYS);
        return scope;
    }

    /** GROUPING SETS 扁平行（非空维度列判定分组；全 null 维度 = 总计行）。 */
    private static InfrastructureCatalogStatsAggregateVO aggRow(
            String resourceType, String structureStatus, String productType,
            Long logicalCount, Long memberSum) {
        InfrastructureCatalogStatsAggregateVO row =
                new InfrastructureCatalogStatsAggregateVO();
        row.setResourceType(resourceType);
        row.setStructureStatus(structureStatus);
        row.setProductType(productType);
        row.setLogicalCount(logicalCount);
        row.setMemberSum(memberSum);
        return row;
    }

    private static InfrastructureCatalogStatsVO.TypeCount typeCount(
            String resourceType, long logicalCount) {
        InfrastructureCatalogStatsVO.TypeCount typeCount =
                new InfrastructureCatalogStatsVO.TypeCount();
        typeCount.setResourceType(resourceType);
        typeCount.setLogicalCount(logicalCount);
        return typeCount;
    }
}

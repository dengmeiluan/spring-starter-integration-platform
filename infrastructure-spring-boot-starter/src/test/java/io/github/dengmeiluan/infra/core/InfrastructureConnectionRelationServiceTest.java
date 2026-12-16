package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionConfigCoordinateProjection;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionResourceLocationProjection;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedConfigVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

/**
 * 2026-11-22 波14 连接→资源/配置反查读侧单测（mock mapper）：
 * null（反查不可得）/ 空集（确实没有）/ 连接不存在（400 文案）三态互不混同，
 * 聚合与去重在服务层的正确性。SQL 语义（join/排序）由 H2 契约测试承担
 * （{@code io.github.dengmeiluan.infra.mapper.ConnectionRelationSqlContractTest}）。
 */
class InfrastructureConnectionRelationServiceTest {

    private InfrastructureConnectionSnapshotMapper snapshotMapper;
    private InfrastructureSecurityContext securityContext;
    private InfrastructureCatalogRuntime runtime;
    private InfrastructureConnectionRelationService service;

    @BeforeEach
    void setUp() {
        snapshotMapper = mock(InfrastructureConnectionSnapshotMapper.class);
        securityContext = mock(InfrastructureSecurityContext.class);
        runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        service = new InfrastructureConnectionRelationService(
                snapshotMapper, securityContext, runtime);
    }

    @Test
    void publishedExistenceCheckReadFailureIsNotReportedAsMissing() {
        org.mockito.Mockito.when(snapshotMapper.selectPublishedRecordByConnectionId(anyString()))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException(
                        "### Error querying database. Cause: canceling statement due to statement timeout"));
        BizException error = assertThrows(BizException.class,
                () -> service.relatedResources("connection-1", true));
        assertTrue(error.getMessage().contains("快照暂不可读"),
                "读库失败必须与「连接不存在」区分：" + error.getMessage());
        assertNotNull(error.getCause(), "数据面故障必须保留 cause 供上层分类");
    }

    private void loginWithResourcePermission(boolean allowed) {
        when(securityContext.currentUser()).thenReturn(new InfraUser(1L, "alice",
                allowed ? new HashSet<>(Collections.singletonList(
                        InfrastructureConnectionRelationService.PERMISSION_RESOURCE_LOCATOR_VIEW))
                        : Collections.<String>emptySet()));
    }

    private void connectionExists() {
        when(snapshotMapper.selectPublishedRecordByConnectionId("conn-1"))
                .thenReturn(new InfrastructureConnectionSnapshotRecord());
    }

    private static InfrastructureConnectionResourceLocationProjection location(
            String resourceKey, String logicalName, String displayName,
            String productType, String environment) {
        InfrastructureConnectionResourceLocationProjection row =
                new InfrastructureConnectionResourceLocationProjection();
        row.setResourceKey(resourceKey);
        row.setLogicalResourceName(logicalName);
        row.setDisplayName(displayName);
        row.setProductType(productType);
        row.setEnvironment(environment);
        return row;
    }

    private static InfrastructureConnectionConfigCoordinateProjection coordinate(
            String namespaceId, String group, String dataId, String environment) {
        InfrastructureConnectionConfigCoordinateProjection row =
                new InfrastructureConnectionConfigCoordinateProjection();
        row.setNamespaceId(namespaceId);
        row.setConfigGroup(group);
        row.setDataId(dataId);
        row.setEnvironment(environment);
        return row;
    }

    // ── relatedResources ──

    @Test
    void relatedResourcesAggregatesLocationsByResourceKey() {
        connectionExists();
        loginWithResourcePermission(true);
        when(snapshotMapper.selectResourceLocationsByConnectionId(
                eq("REAL"), eq("conn-1"))).thenReturn(Arrays.asList(
                location("rk-1", "orders", "订单库", "MYSQL", "dev"),
                location("rk-1", "orders", "订单库", "MYSQL", "prod"),
                location("rk-2", null, null, "REDIS", "prod")));
        List<InfrastructureConnectionRelatedResourceVO> result =
                service.relatedResources("conn-1");
        assertEquals(2, result.size());
        InfrastructureConnectionRelatedResourceVO first = result.get(0);
        assertEquals("rk-1", first.getResourceKey());
        assertEquals("orders", first.getLogicalResourceName());
        assertEquals("订单库", first.getDisplayName());
        assertEquals("MYSQL", first.getProductType());
        assertEquals(Arrays.asList("dev", "prod"), first.getEnvironments());
        assertEquals(2, first.getLocationCount());
        assertEquals(Collections.singletonList("prod"),
                result.get(1).getEnvironments());
        assertEquals(1, result.get(1).getLocationCount());
    }

    @Test
    void relatedResourcesNullWhenCallerLacksResourceDomainPermission() {
        connectionExists();
        loginWithResourcePermission(false);
        assertNull(service.relatedResources("conn-1"));
        // 降级不该浪费一次目录查询（ResourceCountService 三选一判例：fail-closed 在查库前）
        Mockito.verify(snapshotMapper, never())
                .selectResourceLocationsByConnectionId(anyString(), anyString());
    }

    @Test
    void relatedResourcesNullOnLookupFailure() {
        connectionExists();
        loginWithResourcePermission(true);
        when(snapshotMapper.selectResourceLocationsByConnectionId(anyString(), anyString()))
                .thenThrow(new RuntimeException("mysql://root:pwd@host:3306 denied"));
        assertNull(service.relatedResources("conn-1"));
    }

    @Test
    void relatedResourcesEmptyListMeansNoResourcesOnSharedSourceKey() {
        connectionExists();
        loginWithResourcePermission(true);
        when(snapshotMapper.selectResourceLocationsByConnectionId(anyString(), anyString()))
                .thenReturn(Collections.<InfrastructureConnectionResourceLocationProjection>emptyList());
        assertNotNull(service.relatedResources("conn-1"));
        assertTrue(service.relatedResources("conn-1").isEmpty());
    }

    @Test
    void relatedResourcesSkipsDirtyRowsWithBlankResourceKey() {
        connectionExists();
        loginWithResourcePermission(true);
        when(snapshotMapper.selectResourceLocationsByConnectionId(anyString(), anyString()))
                .thenReturn(Arrays.asList(
                        location("  ", "x", "y", "MYSQL", "dev"),
                        null,
                        location("rk-1", "orders", "订单库", "MYSQL", "prod")));
        List<InfrastructureConnectionRelatedResourceVO> result =
                service.relatedResources("conn-1");
        assertEquals(1, result.size());
        assertEquals("rk-1", result.get(0).getResourceKey());
    }

    // ── relatedConfigs ──

    @Test
    void relatedConfigsProjectsDefinitionCoordinates() {
        connectionExists();
        when(snapshotMapper.selectConfigCoordinatesByConnectionId("conn-1"))
                .thenReturn(Collections.singletonList(
                        coordinate("ns-1", "DEFAULT_GROUP", "db_conn.properties", "prod")));
        List<InfrastructureConnectionRelatedConfigVO> result =
                service.relatedConfigs("conn-1");
        assertEquals(1, result.size());
        InfrastructureConnectionRelatedConfigVO config = result.get(0);
        assertEquals("ns-1", config.getNamespaceId());
        assertEquals("DEFAULT_GROUP", config.getGroup());
        assertEquals("db_conn.properties", config.getDataId());
        assertEquals("prod", config.getEnvironment());
    }

    @Test
    void relatedConfigsDeduplicatesAndDropsBlankDataIdRows() {
        connectionExists();
        when(snapshotMapper.selectConfigCoordinatesByConnectionId("conn-1"))
                .thenReturn(Arrays.asList(
                        coordinate("ns-1", "g", "a.properties", "prod"),
                        coordinate("ns-1", "g", "a.properties", "prod"),
                        coordinate(null, null, null, "prod")));
        List<InfrastructureConnectionRelatedConfigVO> result =
                service.relatedConfigs("conn-1");
        assertEquals(1, result.size());
        assertEquals("a.properties", result.get(0).getDataId());
    }

    @Test
    void relatedConfigsNullOnLookupFailure() {
        connectionExists();
        when(snapshotMapper.selectConfigCoordinatesByConnectionId(anyString()))
                .thenThrow(new RuntimeException("lookup failed"));
        assertNull(service.relatedConfigs("conn-1"));
    }

    // ── 连接存在性三态不混同 ──

    @Test
    void unknownConnectionIsRejectedForBothEndpoints() {
        when(snapshotMapper.selectPublishedRecordByConnectionId("gone"))
                .thenReturn(null);
        BizException resources = assertThrows(BizException.class,
                () -> service.relatedResources("gone"));
        BizException configs = assertThrows(BizException.class,
                () -> service.relatedConfigs("gone"));
        assertEquals("连接不存在或已过期", resources.getMessage());
        assertEquals("连接不存在或已过期", configs.getMessage());
    }

    @Test
    void existenceLookupFailureIsReportedAsSnapshotReadDegradedNotMissing() {
        // 2026-11-26 语义翻转（有意的契约变更）：读库失败不再伪装成「连接不存在」。
        // 旧契约把库打嗝翻成 400 参数错误，MCP 客户端会去改参数而不是等重试。
        when(snapshotMapper.selectPublishedRecordByConnectionId(anyString()))
                .thenThrow(new RuntimeException("db down"));
        BizException ex = assertThrows(BizException.class,
                () -> service.relatedResources("conn-1"));
        assertTrue(ex.getMessage().contains("快照暂不可读"), ex.getMessage());
        assertNotNull(ex.getCause(), "数据面故障必须保留 cause 供上层分类");
    }

    @Test
    void publishedExistenceReadFailureFallsBackToLiveSnapshotMembership() {
        // 2.0.200 实测遗留：读库是抛 57014 而不是返回 null——异常分支此前不过 L1 第二来源，
        // 于是 related 对 list 里明明存在的连接判「快照暂不可读」。
        org.mockito.Mockito.when(snapshotMapper.selectPublishedRecordByConnectionId(anyString()))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException(
                        "statement timeout"));
        org.mockito.Mockito.when(
                snapshotMapper.selectResourceLocationsByConnectionId(anyString(), anyString()))
                .thenReturn(Collections.<InfrastructureConnectionResourceLocationProjection>emptyList());
        loginWithResourcePermission(true);

        InfrastructureConnectionRelationService lenient =
                new InfrastructureConnectionRelationService(
                        snapshotMapper, securityContext, runtime,
                        new java.util.function.Predicate<String>() {
                            @Override
                            public boolean test(String id) {
                                return "conn-live".equals(id);
                            }
                        });
        List<InfrastructureConnectionRelatedResourceVO> rows =
                lenient.relatedResources("conn-live", true);
        assertNotNull(rows, "读库异常时 L1 有该连接也必须放行");
        assertEquals(0, rows.size());
    }

    @Test
    void publishedRecordMissFallsBackToLiveSnapshotMembership() {
        // §6.9：get/list 从 L1 快照服务，反查只看 PUBLISHED 记录行——重启后两边短暂不齐时，
        // 同一个 id 会「看得到、反查说没有」。存在性闸门现在接受第二来源。
        when(snapshotMapper.selectPublishedRecordByConnectionId(anyString())).thenReturn(null);
        when(snapshotMapper.selectResourceLocationsByConnectionId(anyString(), anyString()))
                .thenReturn(Collections.<InfrastructureConnectionResourceLocationProjection>emptyList());
        loginWithResourcePermission(true);

        InfrastructureConnectionRelationService lenient =
                new InfrastructureConnectionRelationService(
                        snapshotMapper, securityContext, runtime,
                        new java.util.function.Predicate<String>() {
                            @Override
                            public boolean test(String id) {
                                return "conn-live".equals(id);
                            }
                        });
        List<InfrastructureConnectionRelatedResourceVO> rows =
                lenient.relatedResources("conn-live", true);
        assertNotNull(rows, "L1 里有该连接时不得再报「不存在」");
        assertEquals(0, rows.size());

        InfrastructureConnectionRelationService strict =
                new InfrastructureConnectionRelationService(
                        snapshotMapper, securityContext, runtime,
                        new java.util.function.Predicate<String>() {
                            @Override
                            public boolean test(String id) {
                                return false;
                            }
                        });
        BizException expired = assertThrows(BizException.class,
                () -> strict.relatedResources("conn-live", true));
        assertEquals(InfrastructureConnectionRelationService.CONNECTION_EXPIRED,
                expired.getMessage(), "两侧都没有才是真不存在");
    }

    @Test
    void blankConnectionIdIsRejectedWithoutTouchingMappers() {
        assertThrows(BizException.class, () -> service.relatedResources(" "));
        assertThrows(BizException.class, () -> service.relatedConfigs(null));
        Mockito.verify(snapshotMapper, never())
                .selectPublishedRecordByConnectionId(anyString());
    }

    @Test
    void constructorRejectsMissingDependencies() {
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureConnectionRelationService(
                        null, securityContext,
                        mock(InfrastructureCatalogRuntime.class)));
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureConnectionRelationService(
                        snapshotMapper, null,
                        mock(InfrastructureCatalogRuntime.class)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void constructorToleratesEmptySnapshotCacheObjectProviderWithoutNpe() {
        org.springframework.beans.factory.ObjectProvider<InfrastructureConnectionSnapshotCache> emptyProvider =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(emptyProvider.getIfAvailable()).thenReturn(null);
        InfrastructureConnectionRelationService svc = new InfrastructureConnectionRelationService(
                snapshotMapper, securityContext, runtime, emptyProvider);
        connectionExists();
        loginWithResourcePermission(true);
        when(snapshotMapper.selectResourceLocationsByConnectionId(anyString(), anyString()))
                .thenReturn(Collections.<InfrastructureConnectionResourceLocationProjection>emptyList());
        assertNotNull(svc.relatedResources("conn-1"));
    }
}

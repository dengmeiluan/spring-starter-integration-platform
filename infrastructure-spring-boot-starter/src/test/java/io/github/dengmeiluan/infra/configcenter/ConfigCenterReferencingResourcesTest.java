package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigReferencingResourcesVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 配置→资源位置反查（listReferencingResources，2026-11-22）的服务层行为锁：
 * <ul>
 *   <li>命中：行透传 + limit+1 截断判定（truncated）；</li>
 *   <li>无资源读权限（viewAllowed=false）→ accessible=false 空列表（诚实降级不 403，
 *       且不触授权链/SQL）；</li>
 *   <li>目录上下文未装配（未调 setCatalogLookup）→ inaccessible（接口 default 判例同源）；</li>
 *   <li>授权判据链复用：policy.allowedCatalogScope(SEARCH, 全类型) + 授权来源键预解析
 *       半连接下推；授权来源键空 → accessible=true 空列表（有权但无可反查来源）；</li>
 *   <li>查询异常 fail-closed：不抛 500 形态，空列表 + REFERENCING_LOOKUP_FAILED；</li>
 *   <li>limit 钳制：上限 50（mapper 收到 51 = 上限+1）、非正数回落默认 20。</li>
 * </ul>
 */
class ConfigCenterReferencingResourcesTest {

    private InfrastructureResourceCatalogMapper catalogMapper;
    private InfrastructureResourcePolicy policy;
    private InfrastructureCatalogRuntime runtime;
    private DefaultInfrastructureConfigCenterService service;

    @BeforeEach
    void setUp() {
        catalogMapper = mock(InfrastructureResourceCatalogMapper.class);
        policy = mock(InfrastructureResourcePolicy.class);
        runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        MseNacosGateway gateway = mock(MseNacosGateway.class);
        NacosDataPlaneClient client = mock(NacosDataPlaneClient.class);
        InfrastructureConfigCenterProperties props = new InfrastructureConfigCenterProperties();
        props.setEnabled(true);
        service = new DefaultInfrastructureConfigCenterService(
                props, new InfrastructureModuleProperties(), gateway, client);
        service.setCatalogLookup(catalogMapper, policy, runtime);
    }

    private static InfrastructureAccessScope access(boolean viewAllowed) {
        return new InfrastructureAccessScope(viewAllowed, false);
    }

    private static InfrastructureConfigReferencingResourcesVO.Item item(
            String resourceKey, String resourceName) {
        InfrastructureConfigReferencingResourcesVO.Item row =
                new InfrastructureConfigReferencingResourcesVO.Item();
        row.setResourceKey(resourceKey);
        row.setResourceName(resourceName);
        row.setResourceType("TABLE");
        row.setEnvironment("qa");
        row.setProductType("MYSQL");
        row.setLogicalFamilyKey(null);
        row.setLocationHealth("HEALTHY");
        return row;
    }

    private void stubAuthorizedSourceKeys() {
        // allowed 非空才会走到授权来源键预解析（空 allowed 短路判例同 locator 服务）
        when(policy.allowedCatalogScope(any(), any(), any())).thenReturn(
                Collections.singletonList(
                        io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation
                                .builder()
                                .environment("qa")
                                .build()));
        StringBuilder key = new StringBuilder();
        for (int i = 0; i < 64; i++) {
            key.append('a');
        }
        when(catalogMapper.selectAuthorizedSourceKeys(any(), anyList()))
                .thenReturn(Collections.singletonList(key.toString()));
    }

    @Test
    void lookupReturnsRowsWithTruncatedFlagWhenOverLimit() {
        stubAuthorizedSourceKeys();
        List<InfrastructureConfigReferencingResourcesVO.Item> rows = Arrays.asList(
                item("k1", "t1"), item("k2", "t2"), item("k3", "t3"));
        when(catalogMapper.selectReferencingResources(
                any(), any(), any(), anyString(), anyList(), anyInt()))
                .thenReturn(rows);

        InfrastructureConfigReferencingResourcesVO vo =
                service.listReferencingResources(
                        "n-qa", "DEFAULT_GROUP", "app.properties", 2, access(true));

        assertTrue(vo.isAccessible());
        assertTrue("取回 3 行（limit+1）超 limit=2，必须如实标 truncated", vo.isTruncated());
        assertEquals("截断到 limit", 2, vo.getResources().size());
        assertSame("行原样透传，不做第二套投影", rows.get(0), vo.getResources().get(0));
        assertNull(vo.getErrorCode());
    }

    @Test
    void lookupClampsLimitToMax50AndDefaultsNonPositiveTo20() {
        stubAuthorizedSourceKeys();
        when(catalogMapper.selectReferencingResources(
                any(), any(), any(), anyString(), anyList(), anyInt()))
                .thenReturn(Collections.emptyList());

        service.listReferencingResources(null, null, "a.properties", 500, access(true));
        verify(catalogMapper).selectReferencingResources(
                any(), any(), any(), anyString(), anyList(), eq(51));

        service.listReferencingResources(null, null, "a.properties", 0, access(true));
        verify(catalogMapper).selectReferencingResources(
                any(), any(), any(), anyString(), anyList(), eq(21));
    }

    @Test
    void lookupPassesCoordinatesWithBlankFiltersNormalizedToNull() {
        stubAuthorizedSourceKeys();
        when(catalogMapper.selectReferencingResources(
                any(), any(), any(), anyString(), anyList(), anyInt()))
                .thenReturn(Collections.emptyList());

        service.listReferencingResources(" n-qa ", "  ", " app.properties ", 20, access(true));

        verify(catalogMapper).selectReferencingResources(
                eq(InfrastructureCatalogOrigin.REAL),
                eq("n-qa"), isNull(), eq("app.properties"), anyList(), eq(21));
    }

    @Test
    void lookupWithoutResourceViewPermissionDegradesToInaccessibleWithoutTouchingCatalog() {
        InfrastructureConfigReferencingResourcesVO vo =
                service.listReferencingResources("n-qa", "G", "a.properties", 20, access(false));

        assertFalse("无资源读权限必须 accessible=false（与「没有引用」可区分）", vo.isAccessible());
        assertTrue(vo.getResources().isEmpty());
        assertNull(vo.getErrorCode());
        verifyNoInteractions(policy);
        verify(catalogMapper, never()).selectReferencingResources(
                any(), any(), any(), anyString(), anyList(), anyInt());
    }

    @Test
    void lookupWithoutCatalogWiringDegradesToInaccessible() {
        DefaultInfrastructureConfigCenterService bare =
                new DefaultInfrastructureConfigCenterService(
                        new InfrastructureConfigCenterProperties(),
                        new InfrastructureModuleProperties(),
                        mock(MseNacosGateway.class), mock(NacosDataPlaneClient.class));

        InfrastructureConfigReferencingResourcesVO vo =
                bare.listReferencingResources("n-qa", "G", "a.properties", 20, access(true));

        assertFalse("目录上下文未装配（配置中心单独开门）→ 不可达，不伪造空引用", vo.isAccessible());
        assertTrue(vo.getResources().isEmpty());
        assertNull(vo.getErrorCode());
    }

    @Test
    void lookupWithEmptyAuthorizedSourceKeysIsAccessibleEmptyList() {
        when(policy.allowedCatalogScope(any(), any(), any())).thenReturn(Collections.emptyList());
        when(catalogMapper.selectAuthorizedSourceKeys(any(), anyList()))
                .thenReturn(Collections.emptyList());

        InfrastructureConfigReferencingResourcesVO vo =
                service.listReferencingResources("n-qa", "G", "a.properties", 20, access(true));

        assertTrue("有权限但授权来源集为空：accessible=true 空列表（确实没有可反查来源）",
                vo.isAccessible());
        assertTrue(vo.getResources().isEmpty());
        verify(catalogMapper, never()).selectReferencingResources(
                any(), any(), any(), anyString(), anyList(), anyInt());
    }

    @Test
    void lookupReusesAuthorizationChainWithSearchActionAndAllResourceTypes() {
        stubAuthorizedSourceKeys();
        when(catalogMapper.selectReferencingResources(
                any(), any(), any(), anyString(), anyList(), anyInt()))
                .thenReturn(Collections.emptyList());

        service.listReferencingResources("n-qa", "G", "a.properties", 20, access(true));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Set<io.github.dengmeiluan.infra.catalog.InfrastructureResourceType>>
                typesCaptor = ArgumentCaptor.forClass((java.lang.Class) java.util.Set.class);
        verify(policy).allowedCatalogScope(
                eq(access(true)),
                eq(io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction.SEARCH),
                typesCaptor.capture());
        assertEquals("请求全类型（locator options 同款 EnumSet.allOf）",
                java.util.EnumSet.allOf(
                        io.github.dengmeiluan.infra.catalog.InfrastructureResourceType.class),
                typesCaptor.getValue());
        verify(catalogMapper).selectAuthorizedSourceKeys(
                eq(InfrastructureCatalogOrigin.REAL), anyList());
    }

    @Test
    void lookupFailsClosedWithErrorCodeOnQueryException() {
        stubAuthorizedSourceKeys();
        when(catalogMapper.selectReferencingResources(
                any(), any(), any(), anyString(), anyList(), anyInt()))
                .thenThrow(new IllegalStateException("boom"));

        InfrastructureConfigReferencingResourcesVO vo =
                service.listReferencingResources("n-qa", "G", "a.properties", 20, access(true));

        assertTrue(vo.isAccessible());
        assertTrue(vo.getResources().isEmpty());
        assertEquals("查询异常不 500：空列表 + 降级码（不是「没有引用」的结论）",
                InfrastructureConfigReferencingResourcesVO.ERROR_LOOKUP_FAILED,
                vo.getErrorCode());
        assertNotNull(vo.getErrorCode());
    }

    @Test
    void lookupDegradesToInaccessibleOnCatalogException() {
        when(policy.allowedCatalogScope(any(), any(), any())).thenThrow(
                new io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException(
                        io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode
                                .CATALOG_NOT_READY));

        InfrastructureConfigReferencingResourcesVO vo =
                service.listReferencingResources("n-qa", "G", "a.properties", 20, access(true));

        assertFalse("目录未就绪（授权链裁决异常）→ 目录侧不可达", vo.isAccessible());
        assertTrue(vo.getResources().isEmpty());
        assertNull(vo.getErrorCode());
    }
}

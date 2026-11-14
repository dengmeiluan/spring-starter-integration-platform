package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionResourceCountProjection;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionResourceCountMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 连接→资源关联计数的<b>读侧</b>契约（Task 11）。
 *
 * <p>这里锁的核心是<b>权限判断</b>：这个数字横跨两个权限域——
 * 键是连接（{@code infra:connection:view} 的地盘），量的是资源
 * （{@code infra:resource-locator:view} 的地盘）。</p>
 */
class InfrastructureConnectionResourceCountServiceTest {

    private static final String CONNECTION_VIEW = "infra:connection:view";
    private static final String RESOURCE_VIEW = "infra:resource-locator:view";

    private final InfrastructureConnectionResourceCountMapper mapper =
            mock(InfrastructureConnectionResourceCountMapper.class);
    private final InfrastructureSecurityContext securityContext =
            mock(InfrastructureSecurityContext.class);

    private final InfrastructureConnectionResourceCountService service =
            new InfrastructureConnectionResourceCountService(mapper, securityContext,
                    new InfrastructureCatalogRuntime(new MockEnvironment()));

    private void loginWith(String... permissions) {
        Set<String> granted = new HashSet<String>(Arrays.asList(permissions));
        when(securityContext.currentUser()).thenReturn(new InfraUser(7L, "tester", granted));
    }

    private static InfrastructureConnectionResourceCountProjection row(String id, Long count) {
        InfrastructureConnectionResourceCountProjection projection =
                new InfrastructureConnectionResourceCountProjection();
        projection.setConnectionId(id);
        projection.setResourceCount(count);
        return projection;
    }

    // ===================== 权限判断 =====================

    /**
     * <b>只有连接查看权 ≠ 能看到资源基数。</b>
     *
     * <p>物化表存的是<b>全量</b>计数，不含资源侧的行级授权裁剪
     * （{@code TrustedLocationFilter} 按每个用户的 allowedCatalogLocations 逐条比对
     * provider/env/region/instance/namespace/group/dataId/resourceType，每人一份，
     * 无法预聚合成一列数）。把它发给只有连接权的用户，等于隔着权限边界告诉他
     * 「这条连接底下挂着 38 个资源对象」——那正是 Task 7 记过的
     * 「无连接查看权的用户可枚举连接维度分布」的镜像，也是 Task 8c 把 RESOURCE
     * 挡在统一搜索可读白名单外的同一处缺口。</p>
     *
     * <p>关键是<b>降级方式</b>：返回空而不是抛异常——他仍然看得到连接列表，
     * 只是没有那个数字。把整个列表接口挡掉才是错的（他本就有权看连接）。</p>
     */
    @Test
    void connectionViewAloneDoesNotRevealResourceCardinality() {
        loginWith(CONNECTION_VIEW);

        assertTrue(service.countsByConnectionId("v1", Collections.singletonList("c1")).isEmpty());
        verifyNoInteractions(mapper);
    }

    /** 有资源域查看权才给数——这个数量的是资源，权限就该由资源域决定。 */
    @Test
    void resourceLocatorViewIsWhatUnlocksTheCount() {
        loginWith(CONNECTION_VIEW, RESOURCE_VIEW);
        when(mapper.selectByConnectionIds(anyString(), anyString(), anyList()))
                .thenReturn(Arrays.asList(row("c1", 38L), row("c2", 0L)));

        Map<String, Long> counts =
                service.countsByConnectionId("v1", Arrays.asList("c1", "c2"));

        assertEquals(Long.valueOf(38L), counts.get("c1"));
        assertEquals(Long.valueOf(0L), counts.get("c2"));
    }

    /** 未登录 fail-closed。 */
    @Test
    void anonymousGetsNothing() {
        when(securityContext.currentUser()).thenReturn(null);

        assertTrue(service.countsByConnectionId("v1", Collections.singletonList("c1")).isEmpty());
        verifyNoInteractions(mapper);
    }

    /** 权限集合为 null 不得抛 NPE——宿主实现可能返回没有权限集的用户。 */
    @Test
    void aUserWithNullPermissionsFailsClosedInsteadOfThrowing() {
        when(securityContext.currentUser()).thenReturn(new InfraUser(7L, "tester", null));

        assertTrue(service.countsByConnectionId("v1", Collections.singletonList("c1")).isEmpty());
        verifyNoInteractions(mapper);
    }

    // ===================== origin 口径 =====================

    /**
     * <b>计数表的 origin 是 REAL/E2E，不是连接投影的 "DEFAULT"。</b>
     *
     * <p>两张表的 {@code catalog_origin} 是两个互不相干的命名空间：
     * {@code infra_connection_search_doc} 用 {@code CONNECTION_CATALOG_ORIGIN = "DEFAULT"}，
     * 而计数表继承自 {@code infra_resource_catalog} 的 REAL / E2E。
     * 顺手拿连接侧那个常量传进来，查询会<b>一行都匹配不到</b>——
     * 不报错，只是每条连接的计数都变成「不知道」。</p>
     */
    @Test
    void countOriginComesFromTheCatalogRuntimeNotTheConnectionProjectionOrigin() {
        loginWith(RESOURCE_VIEW);
        when(mapper.selectByConnectionIds(anyString(), anyString(), anyList()))
                .thenReturn(Collections.<InfrastructureConnectionResourceCountProjection>emptyList());

        service.countsByConnectionId("v1", Collections.singletonList("c1"));

        ArgumentCaptor<String> origin = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(mapper).selectByConnectionIds(
                origin.capture(), eq("v1"), anyList());
        assertEquals("REAL", origin.getValue(),
                "计数表的 origin 必须取自 InfrastructureCatalogRuntime（REAL/E2E），"
                        + "不是连接投影的 DEFAULT——传错会静默查不到任何行");
    }

    // ===================== 降级与入参 =====================

    /**
     * <b>计数查询失败必须降级成「没有数字」，不能让连接列表整个 500。</b>
     * 抽屉里的一个数字没有资格决定主干页面能不能打开。
     */
    @Test
    void aFailingCountQueryDegradesToNoNumbersInsteadOfBreakingTheList() {
        loginWith(RESOURCE_VIEW);
        when(mapper.selectByConnectionIds(anyString(), anyString(), anyList()))
                .thenThrow(new IllegalStateException("boom"));

        assertTrue(service.countsByConnectionId("v1", Collections.singletonList("c1")).isEmpty());
    }

    /** 空 id 集合短路——{@code in ()} 是非法 SQL，靠 catch 兜住只是把不该发的查询记成 warn。 */
    @Test
    void emptyOrBlankConnectionIdsShortCircuitWithoutQuerying() {
        loginWith(RESOURCE_VIEW);

        assertTrue(service.countsByConnectionId("v1", Collections.<String>emptyList()).isEmpty());
        assertTrue(service.countsByConnectionId("v1", null).isEmpty());
        assertTrue(service.countsByConnectionId("v1", Arrays.asList(null, "  ")).isEmpty());
        verifyNoInteractions(mapper);
    }

    /** 快照版本缺失时不查：不锁代际会退化成 connection_id 的全表扫描。 */
    @Test
    void missingSnapshotVersionShortCircuitsBecauseTheQueryWouldScanEveryGeneration() {
        loginWith(RESOURCE_VIEW);

        assertTrue(service.countsByConnectionId(null, Collections.singletonList("c1")).isEmpty());
        assertTrue(service.countsByConnectionId("   ", Collections.singletonList("c1")).isEmpty());
        verifyNoInteractions(mapper);
    }

    /** id 去重后下推——同一页不会有重复连接，但调用方传什么不该由本类假设。 */
    @Test
    void connectionIdsAreDeduplicatedBeforeBeingPushedDown() {
        loginWith(RESOURCE_VIEW);
        when(mapper.selectByConnectionIds(anyString(), anyString(), anyList()))
                .thenReturn(Collections.<InfrastructureConnectionResourceCountProjection>emptyList());

        service.countsByConnectionId("v1", Arrays.asList("c1", "c1", null, "c2"));

        ArgumentCaptor<List<String>> ids = captor();
        org.mockito.Mockito.verify(mapper).selectByConnectionIds(
                anyString(), anyString(), ids.capture());
        assertEquals(Arrays.asList("c1", "c2"), ids.getValue());
    }

    /**
     * mapper 返回的脏行（null 行 / null id / null 计数）一律跳过而不是塞进 map。
     * 塞进去的话，「0 项」与「不知道」会在前端合流——那是两件事。
     */
    @Test
    void dirtyProjectionRowsAreSkippedSoUnknownNeverMasqueradesAsZero() {
        loginWith(RESOURCE_VIEW);
        when(mapper.selectByConnectionIds(anyString(), anyString(), anyList()))
                .thenReturn(Arrays.asList(null, row(null, 3L), row("c2", null), row("c3", 5L)));

        Map<String, Long> counts =
                service.countsByConnectionId("v1", Arrays.asList("c1", "c2", "c3"));

        assertEquals(Collections.singletonMap("c3", 5L), counts);
        assertNull(counts.get("c2"), "计数为 null 的行不该以 0 的形态出现");
    }

    /** mapper 返回 null 视同无命中，不 NPE。 */
    @Test
    void aNullResultSetIsTreatedAsNoCounts() {
        loginWith(RESOURCE_VIEW);
        when(mapper.selectByConnectionIds(anyString(), anyString(), anyList())).thenReturn(null);

        assertTrue(service.countsByConnectionId("v1", Collections.singletonList("c1")).isEmpty());
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<String>> captor() {
        return (ArgumentCaptor<List<String>>) (ArgumentCaptor<?>)
                ArgumentCaptor.forClass(List.class);
    }
}

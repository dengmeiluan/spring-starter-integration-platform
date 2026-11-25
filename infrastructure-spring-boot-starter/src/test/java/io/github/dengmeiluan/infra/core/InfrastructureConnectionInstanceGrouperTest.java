package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionInstanceQuery;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 实例视图分组口径（2026-11-25）。
 *
 * <p>守四件事：同实例合并、未标注不合并、检索能命中孩子行的配置坐标、分页前的两个
 * 总数（实例组数 vs 配置条目数）。</p>
 */
class InfrastructureConnectionInstanceGrouperTest {

    @Test
    void groupsRowsOfSameInstanceAndCollectsEnvironmentsAndHealthyCount() {
        List<InfrastructureConnectionVO> rows = Arrays.asList(
                row("c1", "MYSQL", "inst-1", "订单库", "qa", "order-a", "HEALTHY"),
                row("c2", "MYSQL", "inst-1", "订单库", "uat", "order-b", null),
                row("c3", "MYSQL", "inst-1", "订单库", "qa", "order-c", "HEALTHY"));

        InfrastructureConnectionInstanceListVO result =
                InfrastructureConnectionInstanceGrouper.group(full(rows), new InfrastructureConnectionInstanceQuery());

        assertEquals(1, result.getInstances().size());
        assertEquals(1L, result.getTotal());
        assertEquals(3L, result.getTotalConnections());
        InfrastructureConnectionInstanceVO group = result.getInstances().get(0);
        assertEquals("inst-1", group.getInstanceId());
        assertEquals(3, group.getConnectionCount());
        assertEquals(2, group.getHealthyCount());
        assertEquals(Arrays.asList("qa", "uat"), group.getEnvironments());
        assertEquals("订单库", group.getInstanceName());
        assertFalse(group.isUnassigned());
    }

    @Test
    void blankInstanceIdRowsAreNeverMergedAndAreMarkedUnassigned() {
        List<InfrastructureConnectionVO> rows = Arrays.asList(
                row("c1", "MYSQL", "", "订单库", "qa", "order-a", null),
                row("c2", "MYSQL", null, "用户库", "qa", "user-a", null));

        InfrastructureConnectionInstanceListVO result =
                InfrastructureConnectionInstanceGrouper.group(full(rows), new InfrastructureConnectionInstanceQuery());

        assertEquals(2, result.getInstances().size(), "两行未标注实例必须各自成组");
        for (InfrastructureConnectionInstanceVO group : result.getInstances()) {
            assertTrue(group.isUnassigned());
            assertEquals(1, group.getConnectionCount());
            assertTrue(group.getInstanceName().endsWith("（未标注实例）"),
                    "displayName 必须带上未标注后缀，不能伪装成有名实例：" + group.getInstanceName());
        }
        assertEquals(2L, result.getTotalConnections());
    }

    @Test
    void sameInstanceIdUnderDifferentProductsStaysSeparate() {
        List<InfrastructureConnectionVO> rows = Arrays.asList(
                row("c1", "MYSQL", "shared-id", "A", "qa", "a", null),
                row("c2", "REDIS", "shared-id", "B", "qa", "b", null));

        InfrastructureConnectionInstanceListVO result =
                InfrastructureConnectionInstanceGrouper.group(full(rows), new InfrastructureConnectionInstanceQuery());

        assertEquals(2, result.getInstances().size(), "去重键必须含 productType");
    }

    @Test
    void keywordMatchesChildDataIdEndpointAndConnectionId() {
        List<InfrastructureConnectionVO> rows = Arrays.asList(
                row("c1", "MYSQL", "inst-1", "订单库", "qa", "spring-order.yaml", null),
                row("c2", "MYSQL", "inst-2", "用户库", "qa", "spring-user.yaml", null));

        InfrastructureConnectionInstanceQuery byDataId = new InfrastructureConnectionInstanceQuery();
        byDataId.setKeyword("ORDER");
        assertEquals(1, InfrastructureConnectionInstanceGrouper.group(full(rows), byDataId).getInstances().size());

        InfrastructureConnectionInstanceQuery byEndpoint = new InfrastructureConnectionInstanceQuery();
        byEndpoint.setKeyword("10.0.0.9");
        List<InfrastructureConnectionVO> distinctEndpoints = Arrays.asList(
                row("c1", "MYSQL", "inst-1", "订单库", "qa", "a", null),
                row("c2", "MYSQL", "inst-2", "用户库", "qa", "b", null)
                        .toBuilder().endpointSummary("10.0.0.9:3306").build());
        assertEquals(1, InfrastructureConnectionInstanceGrouper
                .group(full(distinctEndpoints), byEndpoint).getInstances().size());
    }

    @Test
    void productAndEnvironmentFiltersApplyBeforeGrouping() {
        List<InfrastructureConnectionVO> rows = Arrays.asList(
                row("c1", "MYSQL", "inst-1", "订单库", "qa", "a", null),
                row("c2", "MYSQL", "inst-1", "订单库", "prd", "b", null),
                row("c3", "REDIS", "inst-2", "缓存", "qa", "c", null));

        InfrastructureConnectionInstanceQuery query = new InfrastructureConnectionInstanceQuery();
        query.setProductTypes(Collections.singletonList("MYSQL"));
        query.setEnvironments(Collections.singletonList("qa"));
        InfrastructureConnectionInstanceListVO result =
                InfrastructureConnectionInstanceGrouper.group(full(rows), query);

        assertEquals(1, result.getInstances().size());
        assertEquals(1L, result.getTotalConnections());
        assertEquals(1, result.getInstances().get(0).getConnectionCount());
    }

    @Test
    void paginationKeepsPrePageTotals() {
        List<InfrastructureConnectionVO> rows = new ArrayList<InfrastructureConnectionVO>();
        for (int i = 0; i < 5; i++) {
            rows.add(row("c" + i, "MYSQL", "inst-" + i, "库" + i, "qa", "d" + i, null));
        }

        InfrastructureConnectionInstanceQuery query = new InfrastructureConnectionInstanceQuery();
        query.setPageNum(2);
        query.setPageSize(2);
        InfrastructureConnectionInstanceListVO result =
                InfrastructureConnectionInstanceGrouper.group(full(rows), query);

        assertEquals(2, result.getInstances().size(), "第二页剩 2 组");
        assertEquals(5L, result.getTotal(), "total 是分页前的实例组数");
        assertEquals(5L, result.getTotalConnections());
        assertNotEquals("inst-0", result.getInstances().get(0).getInstanceId());
    }

    @Test
    void unknownFilterFieldIsRejectedInsteadOfSilentlyIgnored() {
        assertThrows(Exception.class, () -> new ObjectMapper().readValue(
                "{\"keyword\":\"x\",\"name\":\"不应该被忽略\"}",
                InfrastructureConnectionInstanceQuery.class));
    }

    private static InfrastructureConnectionVO row(String connectionId, String productType, String instanceId,
                                                  String instanceName, String environment, String dataId,
                                                  String healthState) {
        return InfrastructureConnectionVO.builder()
                .connectionId(connectionId)
                .productType(productType)
                .instanceId(instanceId)
                .instanceName(instanceName)
                .displayName(instanceName + "-" + dataId)
                .environment(environment)
                .dataId(dataId)
                .namespace("public")
                .group("DEFAULT_GROUP")
                .endpointSummary("10.0.0.1:3306")
                .healthState(healthState)
                .build();
    }

    private static InfrastructureConnectionListVO full(List<InfrastructureConnectionVO> rows) {
        return new InfrastructureConnectionListVO(
                rows, null, Collections.<String>emptyList(), null, true,
                "snap-v1", null, null,
                Collections.<io.github.dengmeiluan.infra.vo.InfrastructureConnectionSourceStatusVO>emptyList());
    }
}

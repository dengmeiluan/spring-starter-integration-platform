package io.github.dengmeiluan.infra.web;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.core.InfrastructureBatchExportService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionRelationService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService;
import io.github.dengmeiluan.infra.core.InfrastructureSuggestFacade;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourcesVO;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 2026-12-01 用户实报「点关联资源加载太多，非常卡顿」的端点回归：
 * 生产实测单连接反查 4,239 行 / 950KB、40,795 行 / 9.4MB / 7.3s，抽屉全量渲染必卡。
 * 契约：必须走 SQL LIMIT 下推的 {@code relatedResourcesPage(connectionId, bounded)}，
 * 默认 200、上限 500、total 为聚合真值、truncated 如实；null（反查不可得）原样透传。
 */
class ConnectionRelatedResourcesEndpointTest {

    private final InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
    private final InfrastructureConnectionRelationService relationService =
            mock(InfrastructureConnectionRelationService.class);

    private InfrastructureConnectionController controller() {
        return new InfrastructureConnectionController(
                service, new ObjectMapper(),
                mock(InfrastructureBatchExportService.class),
                mock(InfrastructureRedisKeyProbeService.class),
                mock(InfrastructureSecurityContext.class),
                mock(InfrastructureSuggestFacade.class),
                relationService);
    }

    private static List<InfrastructureConnectionRelatedResourceVO> rows(int n) {
        List<InfrastructureConnectionRelatedResourceVO> list = new ArrayList<InfrastructureConnectionRelatedResourceVO>(n);
        for (int i = 0; i < n; i += 1) {
            list.add(new InfrastructureConnectionRelatedResourceVO(
                    "rk-" + i, null, "res-" + i, "MYSQL",
                    Collections.singletonList("uat"), 1));
        }
        return list;
    }

    @Test
    void defaultLimitTruncatesLargeResultButKeepsRealTotal() {
        when(relationService.relatedResourcesPage("conn-1", 200))
                .thenReturn(new InfrastructureConnectionRelatedResourcesVO(4239, true, rows(200)));
        ResponseEntity<Result<InfrastructureConnectionRelatedResourcesVO>> response =
                controller().relatedResources("conn-1", 200);
        InfrastructureConnectionRelatedResourcesVO body = response.getBody().getData();
        assertEquals(4239, body.getTotal(), "total 必须是聚合真值（折叠头 N 处 依赖它）");
        assertTrue(body.isTruncated(), "4,239 行按默认 200 必须标记截断");
        assertEquals(200, body.getRows().size(), "默认只回 200 行（不再 9.4MB 整包）");
        verify(relationService).relatedResourcesPage("conn-1", 200);
        verify(relationService, never()).relatedResources(anyString());
    }

    @Test
    void limitIsClampedToCeiling() {
        when(relationService.relatedResourcesPage("conn-1", 500))
                .thenReturn(new InfrastructureConnectionRelatedResourcesVO(1200, true, rows(500)));
        InfrastructureConnectionRelatedResourcesVO body =
                controller().relatedResources("conn-1", 9999).getBody().getData();
        assertEquals(500, body.getRows().size(), "limit 上限 500（防止调用方把闸门调没）");
        assertEquals(1200, body.getTotal());
        assertTrue(body.isTruncated());
        verify(relationService).relatedResourcesPage("conn-1", 500);
        verify(relationService, never()).relatedResources(anyString());
    }

    @Test
    void smallResultIsNotTruncatedAndKeepsAllRows() {
        when(relationService.relatedResourcesPage("conn-1", 200))
                .thenReturn(new InfrastructureConnectionRelatedResourcesVO(3, false, rows(3)));
        InfrastructureConnectionRelatedResourcesVO body =
                controller().relatedResources("conn-1", 200).getBody().getData();
        assertEquals(3, body.getTotal());
        assertFalse(body.isTruncated(), "3 行 < 200 不得标截断（前端据此决定显示前 N 条提示）");
        assertEquals(3, body.getRows().size());
        verify(relationService).relatedResourcesPage("conn-1", 200);
        verify(relationService, never()).relatedResources(anyString());
    }

    @Test
    void nullMeansLookupUnavailableAndStaysNull() {
        when(relationService.relatedResourcesPage("conn-1", 200)).thenReturn(null);
        assertNull(controller().relatedResources("conn-1", 200).getBody().getData(),
                "null=反查不可得（无资源域权限/降级），与空集分立——不得被包成 {total:0}");
        verify(relationService).relatedResourcesPage("conn-1", 200);
        verify(relationService, never()).relatedResources(anyString());
    }
}

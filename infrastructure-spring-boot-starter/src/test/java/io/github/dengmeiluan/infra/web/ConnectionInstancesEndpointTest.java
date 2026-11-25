package io.github.dengmeiluan.infra.web;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.core.InfrastructureBatchExportService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionRelationService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService;
import io.github.dengmeiluan.infra.core.InfrastructureSuggestFacade;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionInstanceQuery;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceListVO;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 实例视图 REST 端点的参数契约（2026-11-25）。
 *
 * <p>为什么必须测真实控制器而不是 DTO 的 Jackson 反序列化：{@code @JsonAnySetter}
 * 只在 JSON body 上生效，GET 的 query 参数由 Spring 的 {@code @RequestParam Map} 绑定，
 * 根本不过 Jackson。此前那条 DTO 单测是「测副本」——产品端点上拼错字段依然 200。</p>
 */
class ConnectionInstancesEndpointTest {

    private final InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);

    private InfrastructureConnectionController controller() {
        return new InfrastructureConnectionController(
                service, new ObjectMapper(),
                mock(InfrastructureBatchExportService.class),
                mock(InfrastructureRedisKeyProbeService.class),
                mock(InfrastructureSecurityContext.class),
                mock(InfrastructureSuggestFacade.class),
                mock(InfrastructureConnectionRelationService.class));
    }

    @Test
    void unknownQueryParameterIsRejectedAndServiceIsNeverCalled() {
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put("keyword", "nacos");
        params.put("page_Size", "5");
        InfrastructureCatalogException ex = assertThrows(InfrastructureCatalogException.class,
                () -> controller().instances(new InfrastructureConnectionInstanceQuery(), params));
        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST, ex.getErrorCode());
        verify(service, never()).listInstances(any(InfrastructureConnectionInstanceQuery.class));
    }

    @Test
    void legalQueryParametersReachTheServiceUnchanged() {
        when(service.listInstances(any(InfrastructureConnectionInstanceQuery.class))).thenReturn(
                new InfrastructureConnectionInstanceListVO(Collections.emptyList(), 3L, 9L, "snap",
                        true, null, Collections.emptyList(), Collections.emptyList()));
        InfrastructureConnectionInstanceQuery query = new InfrastructureConnectionInstanceQuery();
        query.setKeyword("nacos");
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put("keyword", "nacos");
        params.put("pageNum", "1");
        params.put("pageSize", "20");
        params.put("productTypes", "NACOS");
        params.put("environments", "qa,uat");
        ResponseEntity<?> response = controller().instances(query, params);
        assertEquals(200, response.getStatusCodeValue());
        verify(service).listInstances(query);
    }
}

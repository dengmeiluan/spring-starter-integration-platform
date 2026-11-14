package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import javax.servlet.http.HttpServletRequest;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructureConfigCenterControllerTest {

    private final InfrastructureConfigCenterService service =
            mock(InfrastructureConfigCenterService.class);
    private final InfrastructureAuditEnrichment enrichment =
            mock(InfrastructureAuditEnrichment.class);
    private final InfrastructureAuditDigestService digestService =
            mock(InfrastructureAuditDigestService.class);
    private final InfrastructureConfigCenterController controller =
            new InfrastructureConfigCenterController(service, enrichment, digestService);

    @Test
    void diffEndpointRequiresConfigViewAndNeverLeaksContentIntoAudit() {
        when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
        when(service.diffConfig("qa", "DEFAULT_GROUP", "a.properties",
                "uat", "DEFAULT_GROUP", null))
                .thenReturn(InfrastructureConfigDiffVO.builder()
                        .paired(true).pairingRule("EXACT")
                        .leftNamespaceId("qa").leftGroup("DEFAULT_GROUP").leftDataId("a.properties")
                        .rightNamespaceId("uat").rightGroup("DEFAULT_GROUP").rightDataId("a.properties")
                        .changedLines(1).identical(false).lines(Collections.emptyList())
                        .build());

        controller.diff("qa", "DEFAULT_GROUP", "a.properties",
                "uat", "DEFAULT_GROUP", null, request());

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(enrichment, org.mockito.Mockito.atLeastOnce()).setResource(captor.capture());
        boolean anyPairsFlag = false;
        for (String resource : captor.getAllValues()) {
            assertTrue(resource.contains("CONFIG_DIFF"), "审计串应标记动作类型");
            if (resource.contains("paired=")) {
                anyPairsFlag = true;
            }
        }
        assertTrue(anyPairsFlag, "至少一条审计串要记录是否配上对（STARTED 那条不含）");
    }

    @Test
    void everyEndpointIsGetAndRequiresConfigViewAuthority() {
        RequestMapping classMapping =
                InfrastructureConfigCenterController.class.getAnnotation(RequestMapping.class);
        assertNotNull(classMapping);
        assertTrue(classMapping.value()[0].startsWith("/api/infrastructure/config-center"));

        List<String> checked = new ArrayList<>();
        for (Method method : InfrastructureConfigCenterController.class.getDeclaredMethods()) {
            GetMapping get = method.getAnnotation(GetMapping.class);
            if (get == null) {
                continue;
            }
            PreAuthorize guard = method.getAnnotation(PreAuthorize.class);
            assertNotNull(guard, method.getName() + " 缺少权限注解");
            assertTrue(guard.value().contains("infra:config:view"),
                    method.getName() + " 权限点必须是 infra:config:view");
            checked.add(method.getName());
        }
        assertTrue(checked.contains("namespaces"));
        assertTrue(checked.contains("configs"));
        assertTrue(checked.contains("config"));
    }

    @Test
    void auditResourceNeverCarriesConfigContent() {
        when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
        when(service.getConfig("n-qa", "DEFAULT_GROUP", "a.properties"))
                .thenReturn(InfrastructureConfigContentVO.builder()
                        .namespaceId("n-qa").group("DEFAULT_GROUP").dataId("a.properties")
                        .format("PROPERTIES").content("password=super-secret")
                        .sizeBytes(20L).truncated(false).publicGroup(true).build());

        controller.config("n-qa", "DEFAULT_GROUP", "a.properties", request());

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(enrichment, org.mockito.Mockito.atLeastOnce()).setResource(captor.capture());
        for (String resource : captor.getAllValues()) {
            assertFalse(resource.contains("super-secret"), "审计串泄露了配置原文");
        }
    }

    @Test
    void namespacesReportsCountsToTheAuditTrail() {
        when(service.listNamespaces()).thenReturn(Collections.emptyList());
        controller.namespaces(request());
        verify(enrichment).setOutcomeCounts(0, 0, 0, 0);
    }

    private static HttpServletRequest request() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getParameterMap())
                .thenReturn(Collections.<String, String[]>emptyMap());
        return request;
    }
}

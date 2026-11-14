package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.model.MseNamespace;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ConfigCenterNamespaceResolutionTest {

    private MseNacosGateway gateway;
    private NacosDataPlaneClient client;
    private InfrastructureConfigCenterProperties props;
    private InfrastructureModuleProperties module;
    private DefaultInfrastructureConfigCenterService service;

    @BeforeEach
    void setUp() {
        gateway = mock(MseNacosGateway.class);
        client = mock(NacosDataPlaneClient.class);
        props = new InfrastructureConfigCenterProperties();
        module = new InfrastructureModuleProperties();
        module.setNacosDataPlaneInstances(singleInstance("qa", "mse-1", "cn-hangzhou"));
        service = new DefaultInfrastructureConfigCenterService(props, module, gateway, client);
    }

    @Test
    void registeredScopeOnlyReturnsRegisteredNamespaces() {
        props.setEnabled(true);
        props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
        props.setNamespaces(Collections.singletonList(ns("n-qa", "qa", "qa")));

        List<InfrastructureConfigNamespaceVO> result = service.listNamespaces();

        assertEquals(1, result.size());
        assertEquals("n-qa", result.get(0).getNamespaceId());
        assertEquals("REGISTERED", result.get(0).getScope());
        verifyNoInteractions(gateway);
    }

    @Test
    void allScopeDiscoversFromGatewayAndMarksResponseAsAll() {
        props.setEnabled(true);
        props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.ALL);
        when(gateway.listNamespaces(any(), anyString(), anyString()))
                .thenReturn(Arrays.asList(new MseNamespace("n1", "qa"), new MseNamespace("n2", "prd")));

        List<InfrastructureConfigNamespaceVO> result = service.listNamespaces();

        assertEquals(2, result.size());
        assertEquals("ALL", result.get(0).getScope());
        assertEquals("n1", result.get(0).getNamespaceId());
        assertEquals("n2", result.get(1).getNamespaceId());
    }

    @Test
    void unregisteredNamespaceIdIsRejectedWithNamespaceNotVisible() {
        props.setEnabled(true);
        props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
        props.setNamespaces(Collections.singletonList(ns("n-qa", "qa", "qa")));

        InfrastructureConfigCenterException ex = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.listConfigs("n-not-registered", null, null, 1, 50));
        assertEquals("NAMESPACE_NOT_VISIBLE", ex.getCode());
        verifyNoInteractions(client);
    }

    @Test
    void blankNamespaceIdIsAlsoNotVisible() {
        props.setEnabled(true);
        props.setNamespaces(Collections.singletonList(ns("n-qa", "qa", "qa")));
        InfrastructureConfigCenterException ex = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.getConfig("  ", null, "a.properties"));
        assertEquals("NAMESPACE_NOT_VISIBLE", ex.getCode());
    }

    private static InfrastructureConfigCenterProperties.Namespace ns(
            String id, String name, String environment) {
        InfrastructureConfigCenterProperties.Namespace namespace =
                new InfrastructureConfigCenterProperties.Namespace();
        namespace.setNamespaceId(id);
        namespace.setNamespaceName(name);
        namespace.setEnvironment(environment);
        return namespace;
    }

    private static Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> singleInstance(
            String environment, String instanceId, String regionId) {
        InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        instance.setEnabled(true);
        instance.setEnvironment(environment);
        instance.setInstanceId(instanceId);
        instance.setRegionId(regionId);
        instance.setServerAddress("mse-qa.example.com:8848");
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> map =
                new LinkedHashMap<>();
        map.put("default", instance);
        return map;
    }
}

package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.model.NacosConfigListenerItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 监听者查询（listConfigListeners，2026-11-20）的服务层行为锁：坐标透传、
 * LISTENER_NOT_AVAILABLE 原样上抛（REST→409 / MCP→available:false 的判例源头）、
 * 可见性守卫（命名空间与 group 白名单同 getConfig 判例）、意外失败翻译成超时码。
 */
class ConfigCenterListenersTest {

    private MseNacosGateway gateway;
    private NacosDataPlaneClient client;
    private InfrastructureConfigCenterProperties props;
    private DefaultInfrastructureConfigCenterService service;

    @BeforeEach
    void setUp() {
        gateway = mock(MseNacosGateway.class);
        client = mock(NacosDataPlaneClient.class);
        props = new InfrastructureConfigCenterProperties();
        props.setEnabled(true);
        props.setScope(InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
        props.setNamespaces(Collections.singletonList(ns("n-qa")));
        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        module.setNacosDataPlaneInstances(instances("qa"));
        service = new DefaultInfrastructureConfigCenterService(props, module, gateway, client);
    }

    @Test
    void listListenersResolvesNamespaceAndPassesCoordinatesThrough() {
        java.util.List<NacosConfigListenerItem> listeners = Arrays.asList(
                new NacosConfigListenerItem("10.0.0.1", "orders", "Nacos-Java-Client:v2.1.0",
                        "a1b2c3", "RUNNING"),
                new NacosConfigListenerItem("10.0.0.2", null, null, null, null));
        when(client.listConfigListeners(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties")))
                .thenReturn(listeners);

        InfrastructureConfigListenersVO vo =
                service.listConfigListeners("n-qa", null, "app.properties");

        assertTrue(vo.isAvailable());
        assertEquals("n-qa", vo.getNamespaceId());
        assertEquals("DEFAULT_GROUP", vo.getGroup(), "空分组归一为 DEFAULT_GROUP（与 getConfig 同口径）");
        assertEquals("app.properties", vo.getDataId());
        assertEquals(2, vo.getListeners().size());
        assertSame(listeners.get(0), vo.getListeners().get(0), "行原样透传，不做第二套投影");
        verify(client).listConfigListeners(any(), anyString(), anyString(), eq("n-qa"),
                eq("DEFAULT_GROUP"), eq("app.properties"));
    }

    @Test
    void listListenersPropagatesListenerNotAvailableInsteadOfEmptyList() {
        when(client.listConfigListeners(any(), anyString(), anyString(), eq("n-qa"),
                anyString(), anyString()))
                .thenThrow(new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.LISTENER_NOT_AVAILABLE));

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.listConfigListeners("n-qa", "DEFAULT_GROUP", "app.properties"));

        assertEquals(InfrastructureConfigCenterErrorCode.LISTENER_NOT_AVAILABLE,
                exception.getErrorCode(),
                "能力不可用必须上抛——被 catch 成空列表会把推送故障误判成正常");
    }

    @Test
    void listListenersRejectsInvisibleNamespaceBeforeTouchingTheDataPlane() {
        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.listConfigListeners("n-unknown", "DEFAULT_GROUP", "app.properties"));

        assertEquals(InfrastructureConfigCenterErrorCode.NAMESPACE_NOT_VISIBLE,
                exception.getErrorCode());
        verifyNoInteractions(client);
    }

    @Test
    void listListenersRejectsHiddenGroupLikeGetConfig() {
        props.setGroups(Collections.singletonList("DEFAULT_GROUP"));

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.listConfigListeners("n-qa", "ORDER_GROUP", "app.properties"));

        assertEquals(InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND,
                exception.getErrorCode(),
                "可见性开关必须同时管住「谁在监听它」——白名单外的分组连存在性都不该被探到");
        verifyNoInteractions(client);
    }

    @Test
    void listListenersTranslatesUnexpectedFailuresToTimeout() {
        when(client.listConfigListeners(any(), anyString(), anyString(), eq("n-qa"),
                anyString(), anyString()))
                .thenThrow(new RuntimeException("Read timed out"));

        InfrastructureConfigCenterException exception = assertThrows(
                InfrastructureConfigCenterException.class,
                () -> service.listConfigListeners("n-qa", "DEFAULT_GROUP", "app.properties"));

        assertEquals(InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT,
                exception.getErrorCode());
    }

    private static InfrastructureConfigCenterProperties.Namespace ns(String namespaceId) {
        InfrastructureConfigCenterProperties.Namespace namespace =
                new InfrastructureConfigCenterProperties.Namespace();
        namespace.setNamespaceId(namespaceId);
        namespace.setNamespaceName(namespaceId);
        namespace.setEnvironment("qa");
        return namespace;
    }

    private static Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances(
            String environment) {
        InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        instance.setEnabled(true);
        instance.setEnvironment(environment);
        instance.setInstanceId("mse-1");
        instance.setRegionId("cn-hangzhou");
        instance.setServerAddress("mse-qa.example.com:8848");
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> map =
                new LinkedHashMap<String, InfrastructureModuleProperties.NacosDataPlaneInstance>();
        map.put(environment, instance);
        return map;
    }
}

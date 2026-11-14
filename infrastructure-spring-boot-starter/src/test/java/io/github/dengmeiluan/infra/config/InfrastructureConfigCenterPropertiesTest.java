package io.github.dengmeiluan.infra.config;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureConfigCenterPropertiesTest {

    @Test
    void defaultsToDisabledAndAllScope() {
        // 2026-11-13 用户确认：默认 ALL（打开就能看见所有命名空间的配置）；
        // 代价是 MSE 上新建的命名空间自动进入所有人视野——这是明确接受的风险，
        // 页面以常驻横幅把「范围=全部（含未登记）」说清楚。
        InfrastructureConfigCenterProperties props = new InfrastructureConfigCenterProperties();
        assertFalse(props.isEnabled());
        assertEquals(InfrastructureConfigCenterProperties.ConfigCenterScope.ALL, props.getScope());
        assertTrue(props.getNamespaces().isEmpty());
        assertTrue(props.getGroups().isEmpty());
    }

    @Test
    void nullCollectionsNeverEscapeAsNull() {
        InfrastructureConfigCenterProperties props = new InfrastructureConfigCenterProperties();
        props.setNamespaces(null);
        props.setGroups(null);
        assertNotNull(props.getNamespaces());
        assertNotNull(props.getGroups());
    }

    @Test
    void enabledRegisteredScopeWithoutNamespacesFailsFastAtStartup() {
        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        module.getConfigCenter().setEnabled(true);
        // 默认已是 ALL，这里显式切回 REGISTERED 才谈得上「没登记」这个前提
        module.getConfigCenter().setScope(
                InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
        IllegalStateException ex = assertThrows(IllegalStateException.class, module::validateConfigCenter);
        assertTrue(ex.getMessage().contains("infrastructure.config-center"));
    }

    @Test
    void enabledAllScopeNeedsNoRegistration() {
        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        module.getConfigCenter().setEnabled(true);
        module.getConfigCenter().setScope(
                InfrastructureConfigCenterProperties.ConfigCenterScope.ALL);
        module.validateConfigCenter();
    }

    @Test
    void registeredNamespacesAreEnoughToBoot() {
        InfrastructureModuleProperties module = new InfrastructureModuleProperties();
        InfrastructureConfigCenterProperties.Namespace ns =
                new InfrastructureConfigCenterProperties.Namespace();
        ns.setNamespaceId("n-qa");
        ns.setNamespaceName("qa");
        module.getConfigCenter().setEnabled(true);
        module.getConfigCenter().setNamespaces(Collections.singletonList(ns));
        module.validateConfigCenter();
        assertEquals(1, module.getConfigCenter().getNamespaces().size());
    }

    @Test
    void groupsAreKeptInOrder() {
        InfrastructureConfigCenterProperties props = new InfrastructureConfigCenterProperties();
        props.setGroups(Arrays.asList("DEFAULT_GROUP", "ORDER_GROUP"));
        assertEquals(Arrays.asList("DEFAULT_GROUP", "ORDER_GROUP"), props.getGroups());
    }
}

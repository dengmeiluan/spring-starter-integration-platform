package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 启动期幂等云多环境存量自愈器单元测试。
 */
class InfrastructureCloudEnvironmentHealerTest {

    private static InfrastructureModuleProperties enabledProperties() {
        InfrastructureModuleProperties props = new InfrastructureModuleProperties();
        props.getResourceCatalog().setEnabled(true);
        return props;
    }

    private static InfrastructureCatalogRuntime runtime(InfrastructureCatalogOrigin origin) {
        InfrastructureCatalogRuntime rt = mock(InfrastructureCatalogRuntime.class);
        when(rt.origin()).thenReturn(origin);
        return rt;
    }

    private static Map<String, Object> sourceRow(String sourceKey, String instanceName, String safeAttrsJson) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("sourceKey", sourceKey);
        row.put("instanceName", instanceName);
        row.put("safeAttributes", safeAttrsJson);
        return row;
    }

    @Test
    void healsMisclassifiedProdCloudSourcesAndRefreshesAffectedLogicalIdentities() {
        InfrastructureResourceCatalogMapper catalogMapper = mock(InfrastructureResourceCatalogMapper.class);
        InfrastructureLogicalGroupMaintenanceService maintenance =
                mock(InfrastructureLogicalGroupMaintenanceService.class);

        when(catalogMapper.selectActiveCloudSourcesForEnvHeal(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Arrays.asList(
                        sourceRow("src-qa2", "qa2-rmq-5-tx", "{}"),
                        sourceRow("src-uat2", "uat2-kafka-tx", "{\"displayName\":\"uat2-kafka-tx\"}"),
                        sourceRow("src-dev", "dev-amqp-ali", null),
                        sourceRow("src-sit", "sit-rmq-01", "{}"),
                        sourceRow("src-tagged", "shared-cluster-01", "{\"env\":\"uat\"}"),
                        sourceRow("src-prd", "prd-rmq-price", "{}"),
                        sourceRow("src-unnamed", "rmq-shared-001", "{}")));
        when(catalogMapper.selectActiveIdentitiesBySourceKey(InfrastructureCatalogOrigin.REAL, "src-qa2"))
                .thenReturn(Arrays.asList("id-1", "id-2"));
        when(catalogMapper.selectActiveIdentitiesBySourceKey(InfrastructureCatalogOrigin.REAL, "src-uat2"))
                .thenReturn(Arrays.asList("id-2", "id-3"));
        when(catalogMapper.selectActiveIdentitiesBySourceKey(InfrastructureCatalogOrigin.REAL, "src-dev"))
                .thenReturn(Collections.singletonList("id-4"));
        when(catalogMapper.selectActiveIdentitiesBySourceKey(InfrastructureCatalogOrigin.REAL, "src-sit"))
                .thenReturn(Collections.singletonList("id-5"));
        when(catalogMapper.selectActiveIdentitiesBySourceKey(InfrastructureCatalogOrigin.REAL, "src-tagged"))
                .thenReturn(Collections.singletonList("id-6"));

        InfrastructureCloudEnvironmentHealer healer = new InfrastructureCloudEnvironmentHealer(
                enabledProperties(), runtime(InfrastructureCatalogOrigin.REAL), catalogMapper, maintenance);

        int healed = healer.healIfNeeded();
        assertEquals(5, healed);

        // qa2 / uat2 / dev / sit(->qa) / tagged(->uat) 全部修正并写入 cloudAccountEnv=prod
        verify(catalogMapper).updateCloudSourceEnvironment(
                InfrastructureCatalogOrigin.REAL, "src-qa2", "qa", "prod");
        verify(catalogMapper).updateSourceRegistryEnvironment(
                InfrastructureCatalogOrigin.REAL, "src-qa2", "qa");
        verify(catalogMapper).updateCloudSourceEnvironment(
                InfrastructureCatalogOrigin.REAL, "src-uat2", "uat", "prod");
        verify(catalogMapper).updateSourceRegistryEnvironment(
                InfrastructureCatalogOrigin.REAL, "src-uat2", "uat");
        verify(catalogMapper).updateCloudSourceEnvironment(
                InfrastructureCatalogOrigin.REAL, "src-dev", "dev", "prod");
        verify(catalogMapper).updateSourceRegistryEnvironment(
                InfrastructureCatalogOrigin.REAL, "src-dev", "dev");
        verify(catalogMapper).updateCloudSourceEnvironment(
                InfrastructureCatalogOrigin.REAL, "src-sit", "qa", "prod");
        verify(catalogMapper).updateSourceRegistryEnvironment(
                InfrastructureCatalogOrigin.REAL, "src-sit", "qa");
        verify(catalogMapper).updateCloudSourceEnvironment(
                InfrastructureCatalogOrigin.REAL, "src-tagged", "uat", "prod");
        verify(catalogMapper).updateSourceRegistryEnvironment(
                InfrastructureCatalogOrigin.REAL, "src-tagged", "uat");

        // 真实 prd 与无线索 prod 行保持原样，绝不误改
        verify(catalogMapper, never()).updateCloudSourceEnvironment(
                eq(InfrastructureCatalogOrigin.REAL), eq("src-prd"), anyString(), anyString());
        verify(catalogMapper, never()).updateCloudSourceEnvironment(
                eq(InfrastructureCatalogOrigin.REAL), eq("src-unnamed"), anyString(), anyString());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Set<String>> identitiesCaptor = ArgumentCaptor.forClass(Set.class);
        verify(maintenance, times(1)).refreshIdentities(
                eq(InfrastructureCatalogOrigin.REAL), identitiesCaptor.capture());
        assertEquals(
                new LinkedHashSet<String>(Arrays.asList("id-1", "id-2", "id-3", "id-4", "id-5", "id-6")),
                identitiesCaptor.getValue());
    }

    @Test
    void idempotentNoOpWhenAllRemainingCloudSourcesAreTrueProd() {
        InfrastructureResourceCatalogMapper catalogMapper = mock(InfrastructureResourceCatalogMapper.class);
        InfrastructureLogicalGroupMaintenanceService maintenance =
                mock(InfrastructureLogicalGroupMaintenanceService.class);
        when(catalogMapper.selectActiveCloudSourcesForEnvHeal(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Collections.singletonList(sourceRow("src-prd", "prd-rmq-price", "{}")));

        InfrastructureCloudEnvironmentHealer healer = new InfrastructureCloudEnvironmentHealer(
                enabledProperties(), runtime(InfrastructureCatalogOrigin.REAL), catalogMapper, maintenance);

        assertEquals(0, healer.healIfNeeded());
        verify(catalogMapper, never()).updateCloudSourceEnvironment(any(), anyString(), anyString(), anyString());
        verify(catalogMapper, never()).updateSourceRegistryEnvironment(any(), anyString(), anyString());
        verifyNoInteractions(maintenance);
    }

    @Test
    void skipsWhenOriginIsNotRealOrCatalogDisabled() {
        InfrastructureResourceCatalogMapper catalogMapper = mock(InfrastructureResourceCatalogMapper.class);
        InfrastructureLogicalGroupMaintenanceService maintenance =
                mock(InfrastructureLogicalGroupMaintenanceService.class);

        InfrastructureCloudEnvironmentHealer e2eHealer = new InfrastructureCloudEnvironmentHealer(
                enabledProperties(), runtime(InfrastructureCatalogOrigin.E2E), catalogMapper, maintenance);
        assertEquals(0, e2eHealer.healIfNeeded());

        InfrastructureModuleProperties disabled = new InfrastructureModuleProperties();
        disabled.getResourceCatalog().setEnabled(false);
        InfrastructureCloudEnvironmentHealer disabledHealer = new InfrastructureCloudEnvironmentHealer(
                disabled, runtime(InfrastructureCatalogOrigin.REAL), catalogMapper, maintenance);
        assertEquals(0, disabledHealer.healIfNeeded());

        verifyNoInteractions(catalogMapper);
        verifyNoInteractions(maintenance);
    }

    @Test
    void healSafelySwallowsDatabaseExceptionsWithoutBlockingStartup() {
        InfrastructureResourceCatalogMapper catalogMapper = mock(InfrastructureResourceCatalogMapper.class);
        InfrastructureLogicalGroupMaintenanceService maintenance =
                mock(InfrastructureLogicalGroupMaintenanceService.class);
        when(catalogMapper.selectActiveCloudSourcesForEnvHeal(InfrastructureCatalogOrigin.REAL))
                .thenThrow(new RuntimeException("connection timeout"));

        InfrastructureCloudEnvironmentHealer healer = new InfrastructureCloudEnvironmentHealer(
                enabledProperties(), runtime(InfrastructureCatalogOrigin.REAL), catalogMapper, maintenance);

        assertDoesNotThrow(healer::healSafely);
        verifyNoInteractions(maintenance);
    }
}

package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.MseCluster;
import io.github.dengmeiluan.infra.model.MseNamespace;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InfrastructureDirectNacosMseGatewayTest {

    @Test
    void fixedDataPlaneInstancesBypassMseControlPlaneDiscovery() {
        InfrastructureModuleProperties properties = properties();
        InfrastructureAliyunMseNacosGateway controlPlane = mock(InfrastructureAliyunMseNacosGateway.class);
        NacosDataPlaneClient dataPlane = mock(NacosDataPlaneClient.class);
        InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                properties, controlPlane, dataPlane);

        List<MseCluster> clusters = gateway.listClusters(
                AliyunCredentialDomain.TEST, "cn-shanghai", 1, 100);
        List<MseNamespace> namespaces = gateway.listNamespaces(
                AliyunCredentialDomain.TEST, "cn-shanghai", "mse-a1b2c3d4");

        assertEquals(2, clusters.size());
        assertEquals("mse-a1b2c3d4", clusters.get(0).getInstanceId());
        assertEquals("aliyun-qa", clusters.get(0).getName());
        assertEquals(Arrays.asList("intl-qa", "qa", "qa-spider"),
                namespaces.stream()
                        .map(MseNamespace::getNamespaceId)
                        .collect(java.util.stream.Collectors.toList()));
        verifyNoInteractions(controlPlane, dataPlane);
    }

    @Test
    void fixedDataPlaneInstanceRejectsNamespaceOutsideConfiguredList() {
        InfrastructureModuleProperties properties = properties();
        NacosDataPlaneClient dataPlane = mock(NacosDataPlaneClient.class);
        InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                properties, mock(InfrastructureAliyunMseNacosGateway.class), dataPlane);

        assertThrows(BizException.class, () -> gateway.listConfigs(
                AliyunCredentialDomain.TEST, "cn-shanghai", "mse-a1b2c3d4",
                "dev", "public", 1, 100));
        verifyNoInteractions(dataPlane);
    }

    @Test
    void fixedDataPlaneInstanceDelegatesMetadataReadWithExactCoordinates() {
        InfrastructureModuleProperties properties = properties();
        InfrastructureAliyunMseNacosGateway controlPlane = mock(InfrastructureAliyunMseNacosGateway.class);
        NacosDataPlaneClient dataPlane = mock(NacosDataPlaneClient.class);
        NacosConfigMetadata metadata = new NacosConfigMetadata(
                "mysql_demo_conn.properties", "public", "properties");
        when(dataPlane.listConfigs(
                AliyunCredentialDomain.TEST,
                "mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848",
                "mse-a1b2c3d4", "qa-spider", "public", 1, 100))
                .thenReturn(Collections.singletonList(metadata));
        InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                properties, controlPlane, dataPlane);

        List<NacosConfigMetadata> result = gateway.listConfigs(
                AliyunCredentialDomain.TEST, "cn-shanghai", "mse-a1b2c3d4",
                "qa-spider", "public", 1, 100);

        assertEquals(Collections.singletonList(metadata), result);
        verify(dataPlane).listConfigs(
                AliyunCredentialDomain.TEST,
                "mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848",
                "mse-a1b2c3d4", "qa-spider", "public", 1, 100);
        verifyNoInteractions(controlPlane);
    }

    @Test
    void derivesInstanceIdAndFixedPortFromRegisteredMseHost() {
        InfrastructureModuleProperties properties = properties();
        InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                properties.getNacosDataPlaneInstances().get("aliyun-qa");
        instance.setInstanceId("");
        instance.setServerAddress("mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com");
        InfrastructureAliyunMseNacosGateway controlPlane = mock(InfrastructureAliyunMseNacosGateway.class);
        NacosDataPlaneClient dataPlane = mock(NacosDataPlaneClient.class);
        when(dataPlane.listConfigs(
                AliyunCredentialDomain.TEST,
                "mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848",
                "mse-a1b2c3d4", "qa", "public", 1, 100))
                .thenReturn(Collections.emptyList());
        InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                properties, controlPlane, dataPlane);

        List<MseCluster> clusters = gateway.listClusters(
                AliyunCredentialDomain.TEST, "cn-shanghai", 1, 100);
        gateway.listConfigs(AliyunCredentialDomain.TEST, "cn-shanghai",
                "mse-a1b2c3d4", "qa", "public", 1, 100);

        assertEquals("mse-a1b2c3d4", clusters.get(0).getInstanceId());
        verify(dataPlane).listConfigs(
                AliyunCredentialDomain.TEST,
                "mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848",
                "mse-a1b2c3d4", "qa", "public", 1, 100);
        verifyNoInteractions(controlPlane);
    }

    @Test
    void productionCredentialDomainDoesNotReuseTestRegistrations() {
        InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                properties(), mock(InfrastructureAliyunMseNacosGateway.class),
                mock(NacosDataPlaneClient.class));

        assertEquals(Collections.emptyList(), gateway.listClusters(
                AliyunCredentialDomain.PROD, "cn-shanghai", 1, 100));
    }

    @Test
    void productionCredentialDomainDiscoversOnlyProductionRegistrations() {
        InfrastructureModuleProperties properties = properties();
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances =
                new LinkedHashMap<>(properties.getNacosDataPlaneInstances());
        instances.put("aliyun-prod", instance(
                "prd", "mse-c1d2e3f4", "aliyun-prod",
                "mse-c1d2e3f4-nacos-ans.mse.aliyuncs.com:8848", "prd"));
        properties.setNacosDataPlaneInstances(instances);
        InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                properties, mock(InfrastructureAliyunMseNacosGateway.class),
                mock(NacosDataPlaneClient.class));

        List<MseCluster> clusters = gateway.listClusters(
                AliyunCredentialDomain.PROD, "cn-shanghai", 1, 100);

        assertEquals(1, clusters.size());
        assertEquals("aliyun-prod", clusters.get(0).getName());
    }
    @Test
    void testCredentialDomainIgnoresEnabledProductionRuntime() {
        InfrastructureModuleProperties properties = properties();
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances =
                new LinkedHashMap<>(properties.getNacosDataPlaneInstances());
        instances.put("aliyun-prod", instance(
                "prd", "mse-c1d2e3f4", "prd-config-nacos",
                "mse-c1d2e3f4-nacos-ans.mse.aliyuncs.com:8848", "prd"));
        properties.setNacosDataPlaneInstances(instances);
        InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                properties, mock(InfrastructureAliyunMseNacosGateway.class),
                mock(NacosDataPlaneClient.class));

        List<MseCluster> clusters = gateway.listClusters(
                AliyunCredentialDomain.TEST, "cn-shanghai", 1, 100);

        assertEquals(2, clusters.size());
    }


    @Test
    void mismatchedEndpointRegistrationFailsBeforeItCanBeDiscovered() {
        InfrastructureModuleProperties properties = properties();
        properties.getNacosDataPlaneInstances().get("aliyun-qa")
                .setServerAddress("mse-deadbeef-nacos-ans.mse.aliyuncs.com:8848");
        InfrastructureDirectNacosMseGateway gateway = new InfrastructureDirectNacosMseGateway(
                properties, mock(InfrastructureAliyunMseNacosGateway.class),
                mock(NacosDataPlaneClient.class));

        assertThrows(BizException.class, () -> gateway.listClusters(
                AliyunCredentialDomain.TEST, "cn-shanghai", 1, 100));
    }

    private InfrastructureModuleProperties properties() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances =
                new LinkedHashMap<>();
        instances.put("aliyun-qa", instance(
                "qa", "mse-a1b2c3d4", "aliyun-qa",
                "mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848", "qa"));
        instances.put("aliyun-uat", instance(
                "uat", "mse-b1c2d3e4", "aliyun-uat",
                "mse-b1c2d3e4-nacos-ans.mse.aliyuncs.com:8848", "uat"));
        properties.setNacosDataPlaneInstances(instances);
        return properties;
    }

    private InfrastructureModuleProperties.NacosDataPlaneInstance instance(
            String environment,
            String instanceId,
            String instanceName,
            String serverAddress,
            String namespace) {
        InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        instance.setEnabled(true);
        instance.setEnvironment(environment);
        instance.setRegionId("cn-shanghai");
        instance.setInstanceId(instanceId);
        instance.setInstanceName(instanceName);
        instance.setServerAddress(serverAddress);
        instance.setNamespaceIds("qa".equals(namespace)
                ? Arrays.asList("intl-qa", "qa", "qa-spider")
                : Collections.singletonList(namespace));
        return instance;
    }
}

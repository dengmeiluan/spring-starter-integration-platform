package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class InfrastructureSourceMetadataEnricherTest {

    @Test
    void enrichesOnlyAnExactConfiguredSourceMatch() {
        InfrastructureModuleProperties.NacosDataPlaneInstance registration = registration(
                "uat", "ALIYUN_MSE", "cn-test", "instance-id",
                "Configured instance", "https://nacos.example.test:8848",
                "namespace-id", "UAT namespace");
        InfrastructureSourceMetadataEnricher enricher = enricher(registration);

        InfrastructureSourceMetadata metadata = enricher.enrich(source(
                "Different display name", "namespace-id", "Different namespace name"));

        assertEquals("uat", metadata.getEnvironment());
        assertEquals("ALIYUN_MSE", metadata.getProviderType());
        assertEquals("registration-0", metadata.getRegistrationAlias());
        assertEquals("cn-test", metadata.getRegionId());
        assertEquals("instance-id", metadata.getInstanceId());
        assertEquals("Configured instance", metadata.getInstanceName());
        assertEquals("https://nacos.example.test:8848", metadata.getNacosServerAddress());
        assertEquals("namespace-id", metadata.getNamespaceId());
        assertEquals("UAT namespace", metadata.getNamespaceName());
        assertNull(metadata.getReasonCode());
    }

    @Test
    void enrichesSourceWhenInstanceIdIsDerivedFromTrustedMseServerAddress() {
        InfrastructureModuleProperties.NacosDataPlaneInstance registration = registration(
                "qa", "ALIYUN_MSE", "cn-test", "",
                "Configured instance",
                "mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848",
                "namespace-id", "QA namespace");
        InfrastructureSourceMetadataEnricher enricher = enricher(registration);
        SourceLocator source = new SourceLocator(
                "connection-id", "source-key", "cn-test", "mse-a1b2c3d4",
                "Runtime instance", "namespace-id", "Runtime namespace",
                "public", "mysql_conn.properties", "properties",
                "DATABASE", "MYSQL");

        InfrastructureSourceMetadata metadata = enricher.enrich(source);

        assertEquals("qa", metadata.getEnvironment());
        assertEquals("ALIYUN_MSE", metadata.getProviderType());
        assertEquals("mse-a1b2c3d4", metadata.getInstanceId());
        assertEquals("mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848",
                metadata.getNacosServerAddress());
        assertNull(metadata.getReasonCode());
    }

    @Test
    void supportsAnExplicitNamespaceIdListWithoutGuessingItsDisplayName() {
        InfrastructureModuleProperties.NacosDataPlaneInstance registration = registration(
                "qa", "NACOS", "cn-test", "instance-id",
                "Configured instance", "nacos.example.test:8848",
                null, null);
        registration.setNamespaceIds(Arrays.asList("namespace-a", "namespace-b"));
        InfrastructureSourceMetadataEnricher enricher = enricher(registration);

        InfrastructureSourceMetadata metadata = enricher.enrich(source(
                "Runtime instance", "namespace-b", "Runtime namespace"));

        assertEquals("qa", metadata.getEnvironment());
        assertEquals("NACOS", metadata.getProviderType());
        assertEquals("namespace-b", metadata.getNamespaceId());
        assertEquals("Runtime namespace", metadata.getNamespaceName());
        assertNull(metadata.getReasonCode());
    }

    @Test
    void missingRegistrationReturnsSafeCoordinatesAndActionableReason() {
        InfrastructureSourceMetadata metadata = enricher().enrich(source(
                "Runtime instance", "namespace-id", "Runtime namespace"));

        assertNull(metadata.getEnvironment());
        assertNull(metadata.getProviderType());
        assertEquals("cn-test", metadata.getRegionId());
        assertEquals("instance-id", metadata.getInstanceId());
        assertEquals("Runtime instance", metadata.getInstanceName());
        assertNull(metadata.getNacosServerAddress());
        assertEquals("namespace-id", metadata.getNamespaceId());
        assertEquals("Runtime namespace", metadata.getNamespaceName());
        assertEquals("SOURCE_METADATA_NOT_CONFIGURED", metadata.getReasonCode());
    }

    @Test
    void duplicateExactRegistrationsReturnAmbiguousWithoutChoosingAnAddress() {
        InfrastructureModuleProperties.NacosDataPlaneInstance first = registration(
                "uat", "ALIYUN_MSE", "cn-test", "instance-id",
                "First", "https://first.example.test:8848",
                "namespace-id", "First namespace");
        InfrastructureModuleProperties.NacosDataPlaneInstance second = registration(
                "uat", "ALIYUN_MSE", "cn-test", "instance-id",
                "Second", "https://second.example.test:8848",
                "namespace-id", "Second namespace");

        InfrastructureSourceMetadata metadata = enricher(first, second).enrich(source(
                "Runtime instance", "namespace-id", "Runtime namespace"));

        assertNull(metadata.getEnvironment());
        assertNull(metadata.getProviderType());
        assertNull(metadata.getNacosServerAddress());
        assertEquals("SOURCE_METADATA_AMBIGUOUS", metadata.getReasonCode());
    }

    @Test
    void unsafeConfiguredServerAddressIsNotReturned() {
        InfrastructureModuleProperties.NacosDataPlaneInstance registration = registration(
                "uat", "ALIYUN_MSE", "cn-test", "instance-id",
                "Configured instance", "https://user@nacos.example.test:8848?token=value",
                "namespace-id", "UAT namespace");

        InfrastructureSourceMetadata metadata = enricher(registration).enrich(source(
                "Runtime instance", "namespace-id", "Runtime namespace"));

        assertNull(metadata.getNacosServerAddress());
        assertEquals("SOURCE_METADATA_INVALID", metadata.getReasonCode());
    }

    private static InfrastructureSourceMetadataEnricher enricher(
            InfrastructureModuleProperties.NacosDataPlaneInstance... registrations) {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> values = new LinkedHashMap<>();
        for (int index = 0; index < registrations.length; index++) {
            values.put("registration-" + index, registrations[index]);
        }
        properties.setNacosDataPlaneInstances(values);
        return new InfrastructureSourceMetadataEnricher(properties);
    }

    private static InfrastructureModuleProperties.NacosDataPlaneInstance registration(
            String environment,
            String providerType,
            String regionId,
            String instanceId,
            String instanceName,
            String serverAddress,
            String namespaceId,
            String namespaceName) {
        InfrastructureModuleProperties.NacosDataPlaneInstance value =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        value.setEnabled(true);
        value.setEnvironment(environment);
        value.setProviderType(providerType);
        value.setRegionId(regionId);
        value.setInstanceId(instanceId);
        value.setInstanceName(instanceName);
        value.setServerAddress(serverAddress);
        value.setNamespaceId(namespaceId);
        value.setNamespaceName(namespaceName);
        value.setNamespaceIds(namespaceId == null
                ? Collections.emptyList() : Collections.singletonList(namespaceId));
        return value;
    }

    private static SourceLocator source(
            String instanceName, String namespaceId, String namespaceName) {
        return new SourceLocator(
                "connection-id", "source-key", "cn-test", "instance-id", instanceName,
                namespaceId, namespaceName, "public", "mysql_conn.properties",
                "properties", "DATABASE", "MYSQL");
    }
}

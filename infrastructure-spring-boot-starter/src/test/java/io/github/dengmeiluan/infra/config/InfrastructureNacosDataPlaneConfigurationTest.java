package io.github.dengmeiluan.infra.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.ClassPathResource;

import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureNacosDataPlaneConfigurationTest {

    @Test
    void applicationConfigurationRegistersFiveFixedRuntimeMappings()
            throws Exception {
        InfrastructureModuleProperties properties = bindApplicationYaml();
        assertEquals(Arrays.asList(
                        "dev-qa-config-nacos", "uat-config-nacos", "qa2-config-nacos",
                        "uat2-config-nacos"),
                properties.getInstances());
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances =
                properties.getNacosDataPlaneInstances();

        assertEquals(Arrays.asList(
                        "aliyun-qa", "aliyun-uat", "tencent-qa",
                        "tencent-uat", "aliyun-prod"),
                Arrays.asList(instances.keySet().toArray(new String[0])));
        assertEquals(Arrays.asList("intl-qa", "qa", "qa-spider", "uat"),
                properties.getNamespaces());
        assertMapping(instances.get("aliyun-qa"), "qa", "ALIYUN_MSE", "dev-qa-config-nacos",
                Arrays.asList("intl-qa", "qa", "qa-spider"));
        assertMapping(instances.get("aliyun-uat"), "uat", "ALIYUN_MSE", "uat-config-nacos",
                Arrays.asList("uat"));
        assertMapping(instances.get("tencent-qa"), "qa", "TENCENT_MSE", "qa2-config-nacos",
                Arrays.asList("qa"));
        assertMapping(instances.get("tencent-uat"), "uat", "TENCENT_MSE", "uat2-config-nacos",
                Arrays.asList("uat"));
        assertEquals(Arrays.asList("public"), instances.get("aliyun-qa").getGroups());
        assertEquals(Arrays.asList("public"), instances.get("aliyun-uat").getGroups());
        assertEquals(Arrays.asList("*"), instances.get("tencent-qa").getGroups());
        assertEquals(Arrays.asList("*"), instances.get("tencent-uat").getGroups());
    }

    @Test
    void aliyunProdIsTheOnlyProdDomainAliasThroughTheSingleMappingFact()
            throws Exception {
        // ENV-05/ENV-11: aliyun-prod maps environment prod and is the only
        // alias whose environment reaches the PROD credential domain via
        // AliyunCredentialDomain.forEnvironment; the four test aliases all
        // land in the TEST domain through the same single mapping fact.
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances =
                bindApplicationYaml().getNacosDataPlaneInstances();

        assertEquals("prod", instances.get("aliyun-prod").getEnvironment());
        for (Map.Entry<String, InfrastructureModuleProperties.NacosDataPlaneInstance> entry
                : instances.entrySet()) {
            AliyunCredentialDomain domain = AliyunCredentialDomain.forEnvironment(
                    entry.getValue().getEnvironment());
            if ("aliyun-prod".equals(entry.getKey())) {
                assertEquals(AliyunCredentialDomain.PROD, domain);
            } else {
                assertEquals(AliyunCredentialDomain.TEST, domain,
                        "test alias must map to the TEST domain: " + entry.getKey());
            }
        }
    }

    @Test
    void registrationPropertiesCannotOverrideTheCredentialDomainMapping() {
        // ENV-05: a registration cannot smuggle a production environment past
        // AliyunCredentialDomain.forEnvironment with a non-canonical alias —
        // startup validation must fail for values such as "prd".
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        registration.setEnabled(true);
        registration.setEnvironment("prd");
        registration.setProviderType("ALIYUN_MSE");
        registration.setRegionId("cn-shanghai");
        properties.setNacosDataPlaneInstances(
                Collections.singletonMap("aliyun-prod", registration));

        assertThrows(RuntimeException.class,
                properties::validateNacosDataPlaneInstances);
    }

    @Test
    void canonicalRegistrationEnvironmentsPassStartupValidation() throws Exception {
        bindApplicationYaml().validateNacosDataPlaneInstances();
    }

    private InfrastructureModuleProperties bindApplicationYaml() throws Exception {
        MutablePropertySources sources = new MutablePropertySources();
        Logger yamlLogger = (Logger) LoggerFactory.getLogger(
                "org.springframework.boot.env.OriginTrackedYamlLoader");
        Level previousLevel = yamlLogger.getLevel();
        try {
            yamlLogger.setLevel(Level.OFF);
            new YamlPropertySourceLoader().load(
                    "application", new ClassPathResource("application.yml"))
                    .forEach(sources::addLast);
        } finally {
            yamlLogger.setLevel(previousLevel);
        }
        PropertySourcesPropertyResolver resolver =
                new PropertySourcesPropertyResolver(sources);
        Binder binder = new Binder(ConfigurationPropertySources.from(sources), value ->
                value instanceof String
                        ? resolver.resolvePlaceholders((String) value)
                        : value);
        return binder.bind(
                "infrastructure",
                Bindable.of(InfrastructureModuleProperties.class)).get();
    }

    private void assertMapping(
            InfrastructureModuleProperties.NacosDataPlaneInstance instance,
            String environment,
            String providerType,
            String name,
            java.util.List<String> namespaceIds) {
        assertFalse(instance.isEnabled());
        assertEquals(environment, instance.getEnvironment());
        assertEquals(providerType, instance.getProviderType());
        assertEquals("cn-shanghai", instance.getRegionId());
        assertEquals(name, instance.getInstanceName());
        assertEquals(namespaceIds, instance.getNamespaceIds());
        assertTrue(instance.getInstanceId() == null || instance.getInstanceId().isEmpty());
        assertTrue(instance.getServerAddress() == null || instance.getServerAddress().isEmpty());
    }
}

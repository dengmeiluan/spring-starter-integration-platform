package io.github.dengmeiluan.infra.config;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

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
import io.github.dengmeiluan.infra.spi.ConsoleSecurityContext;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * AutoConfigurationTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureNacosDataPlaneConfigurationTest
 * @see InfrastructureConsoleModeAutoConfigurationTest
 */
@Suite
@SelectClasses({AutoConfigurationTests.InfrastructureNacosDataPlaneConfigurationTest.class, AutoConfigurationTests.InfrastructureConsoleModeAutoConfigurationTest.class})
public final class AutoConfigurationTests {
    private AutoConfigurationTests() {
    }

    // ──── InfrastructureNacosDataPlaneConfigurationTest ────

    static class InfrastructureNacosDataPlaneConfigurationTest {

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


    // ──── InfrastructureConsoleModeAutoConfigurationTest ────

    /**
     * 独立模式内置鉴权接线：mode=client（默认）不装配；mode=console 补内置控制台用户。
     * 直接单测 ConsoleSecurityContext 的鉴权形状（非空 token 通过、空 token 拒绝）。
     */
    static class InfrastructureConsoleModeAutoConfigurationTest {

        private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(InfrastructureConsoleModeAutoConfiguration.class));

        @Test
        void noBuiltInContextInClientMode() {
            runner.run(context -> assertThat(context).doesNotHaveBean(InfrastructureSecurityContext.class));
        }

        @Test
        void builtInContextProvidedInConsoleMode() {
            runner.withPropertyValues("infrastructure.mode=console").run(context -> {
                assertThat(context).hasSingleBean(InfrastructureSecurityContext.class);
                InfraUser user = context.getBean(InfrastructureSecurityContext.class).currentUser();
                assertTrue(user.hasPermission("infra:connection:view"));
                assertTrue(user.hasPermission("infra:resource-locator:config"));
            });
        }

        @Test
        void consoleContextGrantsAllPermissionsButRejectsBlankToken() {
            ConsoleSecurityContext context = new ConsoleSecurityContext();
            assertTrue(context.currentUser().hasPermission("infra:connection:refresh"));
            assertNull(context.authenticateToken(null));
            assertNull(context.authenticateToken("   "));
            assertTrue(context.authenticateToken("any").hasPermission("infra:connection:view"));
        }

        @Test
        void consoleModeFailsFastOnProductionProfiles() {
            runner.withPropertyValues("infrastructure.mode=console", "spring.profiles.active=prod")
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(context.getStartupFailure())
                                .hasRootCauseInstanceOf(IllegalStateException.class)
                                .hasMessageContaining("infrastructure.mode=console");
                    });
            runner.withPropertyValues("infrastructure.mode=console", "spring.profiles.active=cn-prd")
                    .run(context -> assertThat(context).hasFailed());
            runner.withPropertyValues("infrastructure.mode=console", "spring.profiles.active=dev")
                    .run(context -> assertThat(context).hasSingleBean(InfrastructureSecurityContext.class));
        }
    }

}

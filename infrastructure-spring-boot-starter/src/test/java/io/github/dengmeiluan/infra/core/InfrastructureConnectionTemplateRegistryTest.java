package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.registry.InfrastructureProductCapabilityRegistry;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureConnectionTemplateRegistryTest {

    private static final InfrastructureProductCapabilityRegistry PRODUCTS =
            new InfrastructureProductCapabilityRegistry();

    private static final InfrastructureTemplateKey KEY_2312 =
            new InfrastructureTemplateKey(
                    "NACOS", "SPRING_BOOT", "2.3.12.RELEASE",
                    "PROPERTIES", "ENV_REFERENCE");

    @Test
    void requiresExactKeyAndNeverFallsBackAcrossStackVersions() {
        InfrastructureConnectionTemplateRenderer renderer = renderer(KEY_2312,
                InfrastructureTemplateCompatibility.NATIVE_TEMPLATE, false);
        InfrastructureConnectionTemplateRegistry registry =
                new InfrastructureConnectionTemplateRegistry(
                        Collections.singletonList(renderer), PRODUCTS);

        assertSame(renderer, registry.require(KEY_2312));
        assertEquals(InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                registry.require(KEY_2312).compatibility());
        assertThrows(BizException.class, () -> registry.require(
                new InfrastructureTemplateKey(
                        "NACOS", "SPRING_BOOT", "2.3.13.RELEASE",
                        "PROPERTIES", "ENV_REFERENCE")));
        assertThrows(BizException.class, () -> registry.require(
                new InfrastructureTemplateKey(
                        "NACOS", "SPRING_BOOT", "2.4+",
                        "PROPERTIES", "ENV_REFERENCE")));
    }

    @Test
    void rejectsDuplicateExactKeysAtConstruction() {
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureConnectionTemplateRegistry(Arrays.asList(
                        renderer(KEY_2312,
                                InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                                false),
                        renderer(KEY_2312,
                                InfrastructureTemplateCompatibility.ASSISTED_COPY,
                                false)), PRODUCTS));
    }

    @Test
    void rejectsTemplateDeclaringUnregisteredOrUnknownApplicableProduct() {
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureConnectionTemplateRegistry(
                        Collections.singletonList(renderer(KEY_2312,
                                InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                                false, Collections.singleton("MONGODB"))),
                        PRODUCTS));
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureConnectionTemplateRegistry(
                        Collections.singletonList(renderer(KEY_2312,
                                InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                                false, Collections.singleton(
                                        InfrastructureProductCapabilityRegistry
                                                .UNKNOWN_PRODUCT_KEY))),
                        PRODUCTS));
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureConnectionTemplateRegistry(
                        Collections.singletonList(renderer(KEY_2312,
                                InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                                false, Collections.<String>emptySet())),
                        PRODUCTS));
    }

    @Test
    void everyProductionTemplateDeclaresProductsTargetToolSecretAndRiskLevel() {
        InfrastructureConnectionTemplateRegistry registry = productionRegistry();
        Set<String> allowedRiskLevels = new HashSet<>(Arrays.asList(
                InfrastructureConnectionTemplateRenderer.RISK_SAFE_METADATA,
                InfrastructureConnectionTemplateRenderer.RISK_SHORT_LIVED_SECRET,
                InfrastructureConnectionTemplateRenderer.RISK_HIGH_RISK_ADMIN));

        assertFalse(registry.renderers().isEmpty());
        for (InfrastructureConnectionTemplateRenderer renderer : registry.renderers()) {
            assertFalse(renderer.applicableProducts().isEmpty(),
                    "缺少适用产品声明: " + renderer.key());
            for (String product : renderer.applicableProducts()) {
                assertTrue(PRODUCTS.contains(product),
                        "适用产品未在产品注册表注册: " + product
                                + " @ " + renderer.key());
                assertNotEquals(
                        InfrastructureProductCapabilityRegistry.UNKNOWN_PRODUCT_KEY,
                        product, "适用产品不允许为 UNKNOWN: " + renderer.key());
            }
            assertTrue(renderer.targetTool() != null
                            && !renderer.targetTool().trim().isEmpty(),
                    "缺少目标工具声明: " + renderer.key());
            assertTrue(allowedRiskLevels.contains(renderer.riskLevel()),
                    "非法风险等级: " + renderer.riskLevel() + " @ " + renderer.key());
            assertFalse(renderer.containsShortLivedSecret(),
                    "占位符模板不应包含短时秘密: " + renderer.key());
        }
    }

    @Test
    void springBoot2312PropertiesTemplateRemainsRegisteredWithSafeMetadata() {
        InfrastructureConnectionTemplateRenderer renderer =
                productionRegistry().require(KEY_2312);

        assertEquals(Collections.singleton("NACOS"), renderer.applicableProducts());
        assertEquals("SPRING_BOOT", renderer.targetTool());
        assertEquals(InfrastructureConnectionTemplateRenderer.RISK_SAFE_METADATA,
                renderer.riskLevel());
        assertFalse(renderer.containsShortLivedSecret());
    }

    @Test
    void nacosCoordinatesTemplateCarriesPlaceholderOnlyCredentials() throws Exception {
        InfrastructureConnectionTemplateRenderer renderer =
                productionRegistry().require(new InfrastructureTemplateKey(
                        "NACOS", "NATIVE", "ANY", "JSON", "SAFE_METADATA"));
        assertEquals("NACOS", renderer.targetTool());
        assertEquals(InfrastructureConnectionTemplateRenderer.RISK_SAFE_METADATA,
                renderer.riskLevel());

        try (InfrastructureTemplateContext context =
                     InfrastructureTemplateContext.builder()
                             .connection(InfrastructureConnectionVO.builder()
                                     .connectionId("synthetic-nacos")
                                     .productType("NACOS")
                                     .nacosServerAddress(
                                             "https://nacos.example.test:8848")
                                     .namespaceId("qa")
                                     .group("public")
                                     .build())
                             .resolvedFields(Collections.singletonMap(
                                     "password", "synthetic-secret-value"))
                             .build()) {
            Map<String, byte[]> rendered = renderer.render(context);
            String json = new String(rendered.get("nacos-coordinates.json"),
                    StandardCharsets.UTF_8);
            String lowered = json.toLowerCase(Locale.ROOT);

            assertTrue(json.contains("\"namespaceId\":\"qa\""));
            assertFalse(json.contains("synthetic-secret-value"));
            assertFalse(lowered.contains("password"));
            assertFalse(lowered.contains("username"));
        }
    }

    @Test
    void assistedCopyClientTemplatesAreFlaggedHighRiskAdmin() {
        InfrastructureConnectionTemplateRegistry registry = productionRegistry();
        InfrastructureConnectionTemplateRenderer dataGrip = registry.require(
                new InfrastructureTemplateKey("DATABASE", "DATAGRIP",
                        "VERSION_PENDING", "FIELD_MAP", "ENV_REFERENCE"));
        InfrastructureConnectionTemplateRenderer dBeaver = registry.require(
                new InfrastructureTemplateKey("DATABASE", "DBEAVER",
                        "VERSION_PENDING", "FIELD_MAP", "ENV_REFERENCE"));
        InfrastructureConnectionTemplateRenderer navicat = registry.require(
                new InfrastructureTemplateKey("DATABASE", "NAVICAT",
                        "VERSION_PENDING", "FIELD_MAP", "ENV_REFERENCE"));
        InfrastructureConnectionTemplateRenderer redisDesktop = registry.require(
                new InfrastructureTemplateKey("REDIS", "REDIS_DESKTOP",
                        "VERSION_PENDING", "FIELD_MAP", "ENV_REFERENCE"));
        InfrastructureConnectionTemplateRenderer elasticsearchDesktop =
                registry.require(new InfrastructureTemplateKey(
                        "ELASTICSEARCH", "ELASTICSEARCH_DESKTOP",
                        "VERSION_PENDING", "FIELD_MAP", "ENV_REFERENCE"));

        for (InfrastructureConnectionTemplateRenderer assisted : Arrays.asList(
                dataGrip, dBeaver, navicat, redisDesktop, elasticsearchDesktop)) {
            assertEquals(InfrastructureConnectionTemplateRenderer.RISK_HIGH_RISK_ADMIN,
                    assisted.riskLevel(), "辅助复制模板应为高危: " + assisted.key());
        }
        assertEquals("DATAGRIP", dataGrip.targetTool());
        assertEquals("DBEAVER", dBeaver.targetTool());
        assertEquals("NAVICAT", navicat.targetTool());
        assertTrue(dataGrip.applicableProducts().contains("MYSQL"));
        assertTrue(dataGrip.applicableProducts().contains("POSTGRESQL"));
        assertFalse(dataGrip.applicableProducts().contains("REDIS"));
        assertEquals(Collections.singleton("REDIS"),
                redisDesktop.applicableProducts());

        InfrastructureConnectionTemplateRenderer jdbcProperties = registry.require(
                new InfrastructureTemplateKey("DATABASE", "SPRING_BOOT",
                        "2.3.12.RELEASE", "PROPERTIES", "ENV_REFERENCE"));
        assertEquals(InfrastructureConnectionTemplateRenderer.RISK_SAFE_METADATA,
                jdbcProperties.riskLevel());
        assertTrue(jdbcProperties.applicableProducts().containsAll(Arrays.asList(
                "MYSQL", "POLARDB_MYSQL", "POSTGRESQL", "POLARDB_POSTGRESQL",
                "ORACLE", "SQLSERVER")));
    }

    @Test
    void supportedFormatsRemainBackendOwnedAndExcludeCredentialsWhenNotGranted() {
        InfrastructureConnectionTemplateRegistry registry =
                new InfrastructureConnectionTemplateRegistry(
                        Collections.singletonList(renderer(KEY_2312,
                                InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                                false)), PRODUCTS);
        InfrastructureConnectionVO writeBlockedProduction =
                InfrastructureConnectionVO.builder()
                        .connectionId("synthetic-prod-write")
                        .environment("prd")
                        .productType("NACOS")
                        .allowedExportFormats(Collections.singletonList(
                                "SAFE_METADATA_JSON"))
                        .allowedActions(Collections.singletonList(
                                "EXPORT_SAFE_METADATA"))
                        .build();

        assertEquals(Collections.singletonList("SAFE_METADATA_JSON"),
                registry.supportedFormats(writeBlockedProduction));
        assertFalse(registry.supportedFormats(writeBlockedProduction)
                .contains("CREDENTIALS"));
    }

    @Test
    void templateCompatibilityUsesTheConnectionProductAndNacosSourceCoordinates() {
        InfrastructureTemplateKey dataGrip = new InfrastructureTemplateKey(
                "DATABASE", "DATAGRIP", "VERSION_PENDING",
                "FIELD_MAP", "ENV_REFERENCE");
        InfrastructureTemplateKey redisDesktop = new InfrastructureTemplateKey(
                "REDIS", "REDIS_DESKTOP", "VERSION_PENDING",
                "FIELD_MAP", "ENV_REFERENCE");
        InfrastructureConnectionTemplateRegistry registry =
                new InfrastructureConnectionTemplateRegistry(Arrays.asList(
                        renderer(KEY_2312,
                                InfrastructureTemplateCompatibility.NATIVE_TEMPLATE, false),
                        renderer(dataGrip,
                                InfrastructureTemplateCompatibility.ASSISTED_COPY, false,
                                new HashSet<>(Arrays.asList("MYSQL", "POSTGRESQL"))),
                        renderer(redisDesktop,
                                InfrastructureTemplateCompatibility.ASSISTED_COPY, false)),
                        PRODUCTS);
        InfrastructureConnectionVO mysql = InfrastructureConnectionVO.builder()
                .productType("MYSQL")
                .architectureType("DATABASE")
                .nacosServerAddress("https://nacos.example.test")
                .namespaceId("qa")
                .build();
        InfrastructureConnectionVO redis = InfrastructureConnectionVO.builder()
                .productType("REDIS")
                .architectureType("CACHE")
                .build();

        assertEquals(true, registry.supports(mysql, dataGrip));
        assertEquals(false, registry.supports(redis, dataGrip));
        assertEquals(true, registry.supports(redis, redisDesktop));
        assertEquals(true, registry.supports(mysql, KEY_2312));
        assertEquals(false, registry.supports(redis, KEY_2312));
    }

    private static InfrastructureConnectionTemplateRegistry productionRegistry() {
        return new InfrastructureConnectionConfiguration()
                .infrastructureConnectionTemplateRegistry(PRODUCTS);
    }

    private static InfrastructureConnectionTemplateRenderer renderer(
            InfrastructureTemplateKey key,
            InfrastructureTemplateCompatibility compatibility,
            boolean requiresCredential) {
        return renderer(key, compatibility, requiresCredential, null);
    }

    private static InfrastructureConnectionTemplateRenderer renderer(
            InfrastructureTemplateKey key,
            InfrastructureTemplateCompatibility compatibility,
            boolean requiresCredential,
            Set<String> applicableProducts) {
        return new InfrastructureConnectionTemplateRenderer() {
            @Override
            public InfrastructureTemplateKey key() {
                return key;
            }

            @Override
            public InfrastructureTemplateCompatibility compatibility() {
                return compatibility;
            }

            @Override
            public boolean requiresCredential() {
                return requiresCredential;
            }

            @Override
            public Set<String> applicableProducts() {
                return applicableProducts == null
                        ? InfrastructureConnectionTemplateRenderer.super
                                .applicableProducts()
                        : applicableProducts;
            }

            @Override
            public Map<String, byte[]> render(InfrastructureTemplateContext context) {
                return Collections.emptyMap();
            }
        };
    }
}

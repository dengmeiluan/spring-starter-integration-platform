package io.github.dengmeiluan.infra.link;

import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureConsolePageType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.reflect.Method;
import java.net.URI;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureAliyunConsoleLinkBuilderTest {

    private InfrastructureModuleProperties properties;
    private InfrastructureAliyunConsoleTemplateRegistry registry;
    private InfrastructureAliyunConsoleLinkBuilder builder;

    @BeforeEach
    void setUp() {
        properties = new InfrastructureModuleProperties();
        properties.getResourceCatalog().setEnabled(true);
        properties.getResourceCatalog().setAliyunRegions(
                Collections.singletonList("cn-hangzhou"));
        Map<String, AliyunCatalogSourceRegistration> sources = new LinkedHashMap<>();
        sources.put("kafka-a", registration(InfrastructureProductType.KAFKA, "kafka-1"));
        sources.put("rocket-a", registration(InfrastructureProductType.ROCKETMQ, "rocket-1"));
        sources.put("es-a", registration(InfrastructureProductType.ELASTICSEARCH, "es-1"));
        sources.put("redis-a", registration(InfrastructureProductType.REDIS, "redis-1"));
        sources.put("polar-a", registration(InfrastructureProductType.POLARDB, "polar-1"));
        properties.getResourceCatalog().setAliyunSources(sources);
        registry = new InfrastructureAliyunConsoleTemplateRegistry();
        builder = new InfrastructureAliyunConsoleLinkBuilder(properties, registry);
    }

    @ParameterizedTest(name = "registered tuple {0}")
    @MethodSource("registeredTuples")
    void buildsExactlyTheImmutableRegisteredTuple(
            String label, InfrastructureProductType product,
            InfrastructureConsolePageType page, InfrastructureResourceType resource,
            String expected) {
        URI result = builder.build(row(product, resource), page);

        assertEquals(expected, result.toString());
        assertEquals("https", result.getScheme());
        assertTrue(registry.allowedHosts().contains(result.getHost()));
        assertEquals(null, result.getUserInfo());
        assertEquals(null, result.getFragment());
        assertFalse(result.toString().contains("spm="));
        assertFalse(result.toString().contains("AccessKey"));
    }

    @Test
    void configuredRegionsUseCanonicalMembership() {
        properties.getResourceCatalog().setAliyunRegions(
                Collections.singletonList(Normalizer.normalize(
                        " CN-HANGZHOU ", Normalizer.Form.NFD)));

        URI result = builder.build(row(InfrastructureProductType.KAFKA,
                InfrastructureResourceType.INSTANCE), InfrastructureConsolePageType.INSTANCE);

        assertEquals("https://kafka.console.aliyun.com/region/cn-hangzhou/instances",
                result.toString());
    }

    @Test
    void configuredInstanceIdsUseCanonicalMembershipWithSavedCoordinates() {
        String configuredId = Normalizer.normalize(
                " KAFKA-CAF\u00c9-1 ", Normalizer.Form.NFD);
        AliyunCatalogSourceRegistration registration = registration(
                InfrastructureProductType.KAFKA, configuredId);
        properties.getResourceCatalog().setAliyunSources(
                Collections.singletonMap("kafka-a", registration));
        InfrastructureResourceCatalog saved = row(
                InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC);
        saved.setInstanceId("kafka-caf\u00e9-1");

        URI result = builder.build(saved, InfrastructureConsolePageType.TOPIC);

        assertEquals("/cn-hangzhou/instances/kafka-caf%C3%A9-1/topics",
                result.getRawPath());
    }

    @ParameterizedTest(name = "unregistered tuple {0}")
    @MethodSource("unregisteredTuples")
    void everyNonListedTupleFailsClosed(
            String label, InfrastructureProductType product,
            InfrastructureConsolePageType page, InfrastructureResourceType resource) {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> builder.build(row(product, resource), page));

        assertEquals(InfrastructureCatalogErrorCode.CONSOLE_LINK_UNAVAILABLE,
                exception.getErrorCode());
    }

    @Test
    void reencodesStoredSegmentsAndRejectsUnsafeOrUntrustedCoordinates() {
        AliyunCatalogSourceRegistration spaced = registration(
                InfrastructureProductType.KAFKA, "kafka instance");
        properties.getResourceCatalog().setAliyunSources(
                Collections.singletonMap("kafka-space", spaced));
        InfrastructureResourceCatalog spacedRow = row(
                InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC);
        spacedRow.setRegistrationAlias("kafka-space");
        spacedRow.setInstanceId("kafka instance");
        URI encoded = builder.build(spacedRow, InfrastructureConsolePageType.TOPIC);
        assertTrue(encoded.getRawPath().contains("kafka%20instance"));

        for (String unsafe : Arrays.asList(
                "../kafka-1", "kafka%2f1", "kafka%252f1", "kafka?x", "kafka#x",
                "kafka\r\nX", "kafka@evil.example")) {
            AliyunCatalogSourceRegistration unsafeRegistration = registration(
                    InfrastructureProductType.KAFKA, unsafe);
            properties.getResourceCatalog().setAliyunSources(
                    Collections.singletonMap("kafka-unsafe", unsafeRegistration));
            InfrastructureResourceCatalog unsafeRow = row(
                    InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC);
            unsafeRow.setRegistrationAlias("kafka-unsafe");
            unsafeRow.setInstanceId(unsafe);
            assertUnavailable(unsafeRow, InfrastructureConsolePageType.TOPIC);
        }
    }

    @ParameterizedTest(name = "dot instance segment {0}")
    @MethodSource("dynamicInstanceTuples")
    void rejectsExactDotForEveryDynamicInstanceSegment(
            String label, InfrastructureProductType product,
            InfrastructureConsolePageType page, InfrastructureResourceType resource) {
        AliyunCatalogSourceRegistration dot = registration(product, ".");
        properties.getResourceCatalog().setAliyunSources(
                Collections.singletonMap(alias(product), dot));
        InfrastructureResourceCatalog saved = row(product, resource);
        saved.setInstanceId(".");

        assertUnavailable(saved, page);
    }

    @Test
    void rejectsPageResourceMismatchUnregisteredRegionAndAlteredStoredInstance() {
        assertUnavailable(row(InfrastructureProductType.KAFKA,
                InfrastructureResourceType.TOPIC), InfrastructureConsolePageType.INSTANCE);

        InfrastructureResourceCatalog unknownRegion = row(
                InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE);
        unknownRegion.setRegionId("cn-beijing");
        assertUnavailable(unknownRegion, InfrastructureConsolePageType.INSTANCE);

        InfrastructureResourceCatalog alteredInstance = row(
                InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC);
        alteredInstance.setInstanceId("kafka-other");
        assertUnavailable(alteredInstance, InfrastructureConsolePageType.TOPIC);

        assertUnavailable(row(InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE), InfrastructureConsolePageType.INSTANCE);
    }

    @Test
    void registryIsImmutableAndBuilderHasNoCallerCoordinateOverride() {
        assertThrows(UnsupportedOperationException.class,
                () -> registry.templates().clear());
        for (Method method : InfrastructureAliyunConsoleLinkBuilder.class.getMethods()) {
            if (method.getName().equals("build")) {
                assertEquals(2, method.getParameterTypes().length);
                assertEquals(InfrastructureResourceCatalog.class,
                        method.getParameterTypes()[0]);
                assertEquals(InfrastructureConsolePageType.class,
                        method.getParameterTypes()[1]);
            }
        }
    }

    @Test
    void reparsesUriAndAcceptsOnlyFixedQueryKeysAndValues() {
        URI rocket = builder.build(row(InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.INSTANCE), InfrastructureConsolePageType.INSTANCE);
        assertEquals("resourceGroupId=", rocket.getRawQuery());
        assertEquals("ons.console.aliyun.com", rocket.getHost());

        URI polar = builder.build(row(InfrastructureProductType.POLARDB,
                InfrastructureResourceType.INSTANCE), InfrastructureConsolePageType.INSTANCE);
        assertEquals("selectMenuProducts=polardb", polar.getRawQuery());
        assertEquals("yaochi.console.aliyun.com", polar.getHost());
    }

    private void assertUnavailable(
            InfrastructureResourceCatalog row, InfrastructureConsolePageType page) {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class, () -> builder.build(row, page));
        assertEquals(InfrastructureCatalogErrorCode.CONSOLE_LINK_UNAVAILABLE,
                exception.getErrorCode());
    }

    private static Stream<Arguments> registeredTuples() {
        return Stream.of(
                Arguments.of("KAFKA INSTANCE", InfrastructureProductType.KAFKA,
                        InfrastructureConsolePageType.INSTANCE, InfrastructureResourceType.INSTANCE,
                        "https://kafka.console.aliyun.com/region/cn-hangzhou/instances"),
                Arguments.of("KAFKA TOPIC", InfrastructureProductType.KAFKA,
                        InfrastructureConsolePageType.TOPIC, InfrastructureResourceType.TOPIC,
                        "https://kafkanext.console.aliyun.com/cn-hangzhou/instances/kafka-1/topics"),
                Arguments.of("KAFKA CONSUMER_GROUP", InfrastructureProductType.KAFKA,
                        InfrastructureConsolePageType.CONSUMER_GROUP, InfrastructureResourceType.CONSUMER_GROUP,
                        "https://kafkanext.console.aliyun.com/cn-hangzhou/instances/kafka-1/groups"),
                Arguments.of("ROCKETMQ INSTANCE", InfrastructureProductType.ROCKETMQ,
                        InfrastructureConsolePageType.INSTANCE, InfrastructureResourceType.INSTANCE,
                        "https://ons.console.aliyun.com/region/cn-hangzhou/instances?resourceGroupId="),
                Arguments.of("ROCKETMQ TOPIC", InfrastructureProductType.ROCKETMQ,
                        InfrastructureConsolePageType.TOPIC, InfrastructureResourceType.TOPIC,
                        "https://ons.console.aliyun.com/region/cn-hangzhou/instance/rocket-1/topics"),
                Arguments.of("ROCKETMQ CONSUMER_GROUP", InfrastructureProductType.ROCKETMQ,
                        InfrastructureConsolePageType.CONSUMER_GROUP, InfrastructureResourceType.CONSUMER_GROUP,
                        "https://ons.console.aliyun.com/region/cn-hangzhou/instance/rocket-1/groups"),
                Arguments.of("ELASTICSEARCH INSTANCE", InfrastructureProductType.ELASTICSEARCH,
                        InfrastructureConsolePageType.INSTANCE, InfrastructureResourceType.INSTANCE,
                        "https://elasticsearch.console.aliyun.com/cn-hangzhou/instances/es-1/base"),
                Arguments.of("REDIS INSTANCE", InfrastructureProductType.REDIS,
                        InfrastructureConsolePageType.INSTANCE, InfrastructureResourceType.INSTANCE,
                        "https://kvstore.console.aliyun.com/Redis/instance/cn-hangzhou"),
                Arguments.of("POLARDB INSTANCE", InfrastructureProductType.POLARDB,
                        InfrastructureConsolePageType.INSTANCE, InfrastructureResourceType.INSTANCE,
                        "https://yaochi.console.aliyun.com/overview?selectMenuProducts=polardb"));
    }

    private static Stream<Arguments> dynamicInstanceTuples() {
        return Stream.of(
                Arguments.of("KAFKA TOPIC", InfrastructureProductType.KAFKA,
                        InfrastructureConsolePageType.TOPIC, InfrastructureResourceType.TOPIC),
                Arguments.of("KAFKA CONSUMER_GROUP", InfrastructureProductType.KAFKA,
                        InfrastructureConsolePageType.CONSUMER_GROUP,
                        InfrastructureResourceType.CONSUMER_GROUP),
                Arguments.of("ROCKETMQ TOPIC", InfrastructureProductType.ROCKETMQ,
                        InfrastructureConsolePageType.TOPIC, InfrastructureResourceType.TOPIC),
                Arguments.of("ROCKETMQ CONSUMER_GROUP", InfrastructureProductType.ROCKETMQ,
                        InfrastructureConsolePageType.CONSUMER_GROUP,
                        InfrastructureResourceType.CONSUMER_GROUP),
                Arguments.of("ELASTICSEARCH INSTANCE", InfrastructureProductType.ELASTICSEARCH,
                        InfrastructureConsolePageType.INSTANCE, InfrastructureResourceType.INSTANCE));
    }

    private static Stream<Arguments> unregisteredTuples() {
        List<Arguments> result = new ArrayList<>();
        for (InfrastructureProductType product : InfrastructureProductType.values()) {
            for (InfrastructureConsolePageType page : InfrastructureConsolePageType.values()) {
                for (InfrastructureResourceType resource : InfrastructureResourceType.values()) {
                    if (!isRegistered(product, page, resource)) {
                        result.add(Arguments.of(product + ":" + page + ":" + resource,
                                product, page, resource));
                    }
                }
            }
        }
        return result.stream();
    }

    private static boolean isRegistered(
            InfrastructureProductType product, InfrastructureConsolePageType page,
            InfrastructureResourceType resource) {
        return (product == InfrastructureProductType.KAFKA
                && page == InfrastructureConsolePageType.INSTANCE
                && resource == InfrastructureResourceType.INSTANCE)
                || (product == InfrastructureProductType.KAFKA
                && page == InfrastructureConsolePageType.TOPIC
                && resource == InfrastructureResourceType.TOPIC)
                || (product == InfrastructureProductType.KAFKA
                && page == InfrastructureConsolePageType.CONSUMER_GROUP
                && resource == InfrastructureResourceType.CONSUMER_GROUP)
                || (product == InfrastructureProductType.ROCKETMQ
                && page == InfrastructureConsolePageType.INSTANCE
                && resource == InfrastructureResourceType.INSTANCE)
                || (product == InfrastructureProductType.ROCKETMQ
                && page == InfrastructureConsolePageType.TOPIC
                && resource == InfrastructureResourceType.TOPIC)
                || (product == InfrastructureProductType.ROCKETMQ
                && page == InfrastructureConsolePageType.CONSUMER_GROUP
                && resource == InfrastructureResourceType.CONSUMER_GROUP)
                || (product == InfrastructureProductType.ELASTICSEARCH
                && page == InfrastructureConsolePageType.INSTANCE
                && resource == InfrastructureResourceType.INSTANCE)
                || (product == InfrastructureProductType.REDIS
                && page == InfrastructureConsolePageType.INSTANCE
                && resource == InfrastructureResourceType.INSTANCE)
                || (product == InfrastructureProductType.POLARDB
                && page == InfrastructureConsolePageType.INSTANCE
                && resource == InfrastructureResourceType.INSTANCE);
    }

    private static InfrastructureResourceCatalog row(
            InfrastructureProductType product, InfrastructureResourceType resource) {
        InfrastructureResourceCatalog row = new InfrastructureResourceCatalog();
        row.setResourceKey("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        row.setSourceKey("source-key");
        row.setProviderType(InfrastructureProviderType.ALIYUN);
        row.setEnvironment("uat");
        row.setRegionId("cn-hangzhou");
        row.setProductType(product);
        row.setResourceType(resource);
        row.setResourceName(resource == InfrastructureResourceType.INSTANCE
                ? instanceId(product) : "topic-name");
        row.setParentPath(null);
        row.setRegistrationAlias(alias(product));
        row.setInstanceId(instanceId(product));
        row.setInstanceName("Display");
        row.setActive(true);
        return row;
    }

    private static String alias(InfrastructureProductType product) {
        switch (product) {
            case KAFKA:
                return "kafka-a";
            case ROCKETMQ:
                return "rocket-a";
            case ELASTICSEARCH:
                return "es-a";
            case REDIS:
                return "redis-a";
            case POLARDB:
                return "polar-a";
            default:
                return "rds-a";
        }
    }

    private static String instanceId(InfrastructureProductType product) {
        switch (product) {
            case KAFKA:
                return "kafka-1";
            case ROCKETMQ:
                return "rocket-1";
            case ELASTICSEARCH:
                return "es-1";
            case REDIS:
                return "redis-1";
            case POLARDB:
                return "polar-1";
            default:
                return "rds-1";
        }
    }

    private static AliyunCatalogSourceRegistration registration(
            InfrastructureProductType product, String instanceId) {
        AliyunCatalogSourceRegistration registration = new AliyunCatalogSourceRegistration();
        registration.setEnabled(true);
        registration.setEnvironment("uat");
        registration.setRegionId("cn-hangzhou");
        registration.setProductType(product);
        registration.setInstanceIds(new LinkedHashSet<>(Collections.singleton(instanceId)));
        return registration;
    }
}

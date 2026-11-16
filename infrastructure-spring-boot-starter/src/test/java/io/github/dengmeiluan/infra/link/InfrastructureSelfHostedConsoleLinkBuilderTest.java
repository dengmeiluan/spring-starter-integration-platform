package io.github.dengmeiluan.infra.link;

import io.github.dengmeiluan.infra.config.SelfHostedRocketMqClusterRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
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

import java.net.URI;
import java.util.Collections;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InfrastructureSelfHostedConsoleLinkBuilderTest {

    private InfrastructureSelfHostedRocketMqProperties properties;
    private InfrastructureSelfHostedConsoleLinkBuilder builder;

    @BeforeEach
    void setUp() {
        properties = properties("https://rocket.invalid:9443/dashboard");
        builder = new InfrastructureSelfHostedConsoleLinkBuilder(properties);
    }

    @Test
    void buildsOnlyFixedTopicAndConsumerGroupPathsWithoutCallerData() {
        URI topic = builder.build(row(InfrastructureResourceType.TOPIC),
                InfrastructureConsolePageType.TOPIC);
        URI consumer = builder.build(row(InfrastructureResourceType.CONSUMER_GROUP),
                InfrastructureConsolePageType.CONSUMER_GROUP);

        assertEquals("https://rocket.invalid:9443/dashboard/topic/list.query", topic.toString());
        assertEquals("https://rocket.invalid:9443/dashboard/consumer/group.query", consumer.toString());
        assertNull(topic.getUserInfo());
        assertNull(topic.getQuery());
        assertNull(topic.getFragment());
        assertFalse(topic.toString().contains("order-events"));
        assertFalse(topic.toString().contains("synthetic-user"));
        assertFalse(topic.toString().contains("synthetic-password"));
    }

    @ParameterizedTest
    @MethodSource("unsupportedCombinations")
    void unsupportedResourceAndPageCombinationsFailClosed(
            InfrastructureResourceType resourceType,
            InfrastructureConsolePageType pageType) {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> builder.build(row(resourceType), pageType));

        assertUnavailable(exception);
    }

    @ParameterizedTest
    @MethodSource("unsafeBaseUris")
    void rejectsRegistrationUriInjection(String baseUri) {
        properties.getClusters().get("rocket-a").setBaseUri(baseUri);

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> builder.build(row(InfrastructureResourceType.TOPIC),
                        InfrastructureConsolePageType.TOPIC));

        assertUnavailable(exception);
    }

    @Test
    void rejectsStaleInactiveOrCallerControlledRows() {
        InfrastructureResourceCatalog inactive = row(InfrastructureResourceType.TOPIC);
        inactive.setActive(false);
        assertUnavailable(assertThrows(InfrastructureCatalogException.class,
                () -> builder.build(inactive, InfrastructureConsolePageType.TOPIC)));

        InfrastructureResourceCatalog invalidKey = row(InfrastructureResourceType.TOPIC);
        invalidKey.setResourceKey("not-a-key");
        assertUnavailable(assertThrows(InfrastructureCatalogException.class,
                () -> builder.build(invalidKey, InfrastructureConsolePageType.TOPIC)));

        InfrastructureResourceCatalog invalidAlias = row(InfrastructureResourceType.TOPIC);
        invalidAlias.setRegistrationAlias("Rocket-A");
        assertUnavailable(assertThrows(InfrastructureCatalogException.class,
                () -> builder.build(invalidAlias, InfrastructureConsolePageType.TOPIC)));

        InfrastructureResourceCatalog staleEnvironment = row(InfrastructureResourceType.TOPIC);
        staleEnvironment.setEnvironment("qa");
        assertUnavailable(assertThrows(InfrastructureCatalogException.class,
                () -> builder.build(staleEnvironment, InfrastructureConsolePageType.TOPIC)));

        InfrastructureResourceCatalog staleRegion = row(InfrastructureResourceType.TOPIC);
        staleRegion.setRegionId("other-region");
        assertUnavailable(assertThrows(InfrastructureCatalogException.class,
                () -> builder.build(staleRegion, InfrastructureConsolePageType.TOPIC)));

        InfrastructureResourceCatalog staleInstance = row(InfrastructureResourceType.TOPIC);
        staleInstance.setInstanceId("other-instance");
        assertUnavailable(assertThrows(InfrastructureCatalogException.class,
                () -> builder.build(staleInstance, InfrastructureConsolePageType.TOPIC)));

        InfrastructureResourceCatalog callerData = row(InfrastructureResourceType.TOPIC);
        callerData.setResourceName("https://caller.invalid/topic?password=secret");
        assertEquals("https://rocket.invalid:9443/dashboard/topic/list.query",
                builder.build(callerData, InfrastructureConsolePageType.TOPIC).toString());
    }

    @Test
    void revalidatesCurrentRegistrationOnEveryBuildAndNeverLeaksCredentials() {
        builder.build(row(InfrastructureResourceType.TOPIC), InfrastructureConsolePageType.TOPIC);
        properties.getClusters().get("rocket-a").setInstanceId("../mutated");

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> builder.build(row(InfrastructureResourceType.TOPIC),
                        InfrastructureConsolePageType.TOPIC));

        assertUnavailable(exception);
        assertFalse(exception.toString().contains("synthetic-user"));
        assertFalse(exception.toString().contains("synthetic-password"));
        assertFalse(builder.toString().contains("synthetic-user"));
        assertFalse(builder.toString().contains("synthetic-password"));
    }

    private static Stream<Arguments> unsupportedCombinations() {
        return Stream.of(
                Arguments.of(InfrastructureResourceType.INSTANCE,
                        InfrastructureConsolePageType.INSTANCE),
                Arguments.of(InfrastructureResourceType.TOPIC,
                        InfrastructureConsolePageType.CONSUMER_GROUP),
                Arguments.of(InfrastructureResourceType.CONSUMER_GROUP,
                        InfrastructureConsolePageType.TOPIC),
                Arguments.of(InfrastructureResourceType.TABLE,
                        InfrastructureConsolePageType.TOPIC));
    }

    private static Stream<String> unsafeBaseUris() {
        return Stream.of(
                "http://rocket.invalid/dashboard",
                "https://synthetic-user:synthetic-password@rocket.invalid/dashboard",
                "https://rocket.invalid%2eevil.invalid/dashboard",
                "https://rocket.invalid/dashboard?next=/topic/list.query",
                "https://rocket.invalid/dashboard#fragment",
                "https://rocket.invalid/dashboard/../admin",
                "https://rocket.invalid/dashboard/%2Fadmin",
                "https://rocket.invalid/dashboard/%252Fadmin",
                "https://rocket.invalid/dashboard%0d%0aX-Test:injected",
                "https://ROCKET.invalid/dashboard",
                "https://rocket.invalid:0/dashboard",
                "https://rocket.invalid:65536/dashboard",
                "https://rocket.invalid//dashboard",
                "https://rocket.invalid/dashboard/");
    }

    private static InfrastructureSelfHostedRocketMqProperties properties(String baseUri) {
        SelfHostedRocketMqClusterRegistration registration = new SelfHostedRocketMqClusterRegistration();
        registration.setEnabled(true);
        registration.setEnvironment("prod");
        registration.setRegionId("on-premise");
        registration.setInstanceId("rocket-instance-a");
        registration.setBaseUri(baseUri);
        InfrastructureSelfHostedRocketMqProperties result = new InfrastructureSelfHostedRocketMqProperties();
        result.setEnabled(true);
        result.setUsername("synthetic-user");
        result.setPassword("synthetic-password");
        result.setClusters(Collections.singletonMap("rocket-a", registration));
        return result;
    }

    private static InfrastructureResourceCatalog row(InfrastructureResourceType resourceType) {
        InfrastructureResourceCatalog result = new InfrastructureResourceCatalog();
        result.setResourceKey(repeat('a', 64));
        result.setSourceKey(repeat('b', 64));
        result.setProviderType(InfrastructureProviderType.SELF_HOSTED);
        result.setEnvironment("prod");
        result.setRegionId("on-premise");
        result.setProductType(InfrastructureProductType.ROCKETMQ);
        result.setResourceType(resourceType);
        result.setResourceName("order-events");
        result.setRegistrationAlias("rocket-a");
        result.setInstanceId("rocket-instance-a");
        result.setInstanceName("rocket-instance-a");
        result.setActive(true);
        return result;
    }

    private static void assertUnavailable(InfrastructureCatalogException exception) {
        assertEquals(InfrastructureCatalogErrorCode.CONSOLE_LINK_UNAVAILABLE,
                exception.getErrorCode());
        assertEquals(exception.getErrorCode().getSafeMessage(), exception.getMessage());
        assertFalse(exception.toString().contains("rocket.invalid"));
        assertFalse(exception.toString().contains("synthetic-user"));
        assertFalse(exception.toString().contains("synthetic-password"));
    }

    private static String repeat(char value, int length) {
        return String.join("", Collections.nCopies(length, String.valueOf(value)));
    }
}

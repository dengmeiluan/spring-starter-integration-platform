package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.config.SelfHostedRocketMqClusterRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.web.client.RestTemplate;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureSelfHostedRocketMqProviderTest {

    private static final Instant NOW = Instant.parse("2026-07-22T00:00:00Z");

    @ParameterizedTest
    @MethodSource("environments")
    void discoversSafeOfflineSourceInEveryEnvironment(String environment) {
        InfrastructureSelfHostedRocketMqProperties properties = properties(environment);
        InfrastructureSourceDiscovery result = provider(properties).discoverSources(scope(environment));

        assertEquals(InfrastructureProviderType.SELF_HOSTED, provider(properties).providerType());
        assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
        assertNull(result.getErrorCode());
        assertEquals(NOW, result.getAttemptedAt());
        assertEquals(1, result.getSources().size());
        InfrastructureSource source = result.getSources().get(0);
        assertEquals(InfrastructureProviderType.SELF_HOSTED, source.getProviderType());
        assertEquals(InfrastructureProductType.ROCKETMQ, source.getProductType());
        assertEquals(environment, source.getEnvironment());
        assertEquals("on-premise", source.getRegionId());
        assertEquals("rocket-a", source.getRegistrationAlias());
        assertEquals("rocket-a", source.getClusterAlias());
        assertEquals("rocket-instance-a", source.getInstanceId());
        assertEquals("rocket-instance-a", source.getInstanceName());
        assertNull(source.getConnectionLocator());
        assertTrue(source.getSafeAttributes().isEmpty());
        assertFalse(source.toString().contains("rocket.invalid"));
        assertFalse(source.toString().contains("synthetic-password"));
    }

    @Test
    void providerConstructorAndFieldsHaveNoGatewayOrHttpDependency() {
        Constructor<?>[] constructors = InfrastructureSelfHostedRocketMqProvider.class.getDeclaredConstructors();
        assertEquals(1, constructors.length);
        assertEquals(Arrays.asList(
                InfrastructureSelfHostedRocketMqProperties.class,
                InfrastructureSelfHostedRocketMqCredentialGuard.class,
                Clock.class), Arrays.asList(constructors[0].getParameterTypes()));
        for (Field field : InfrastructureSelfHostedRocketMqProvider.class.getDeclaredFields()) {
            assertFalse(SelfHostedRocketMqGateway.class.isAssignableFrom(field.getType()));
            assertFalse(RestTemplate.class.isAssignableFrom(field.getType()));
        }
    }

    @Test
    void providerProductAndResourceFiltersAreStrictAndOffline() {
        InfrastructureSelfHostedRocketMqProperties properties = properties("qa");
        InfrastructureSelfHostedRocketMqProvider provider = provider(properties);

        assertTrue(provider.discoverSources(scope("qa", set(InfrastructureProviderType.ALIYUN),
                Collections.emptySet(), set(InfrastructureResourceType.INSTANCE),
                Collections.emptySet(), Collections.emptySet())).getSources().isEmpty());
        assertTrue(provider.discoverSources(scope("qa", Collections.emptySet(),
                set(InfrastructureProductType.REDIS), set(InfrastructureResourceType.INSTANCE),
                Collections.emptySet(), Collections.emptySet())).getSources().isEmpty());

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> provider.discoverSources(scope("qa", Collections.emptySet(),
                        set(InfrastructureProductType.ROCKETMQ),
                        set(InfrastructureResourceType.TABLE),
                        Collections.emptySet(), Collections.emptySet())));
        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST, exception.getErrorCode());
    }

    @Test
    void foreignProviderAndProductReturnEmptyBeforeCheckingSelfHostedAlias() {
        InfrastructureSelfHostedRocketMqProperties properties = properties("qa");

        InfrastructureSourceDiscovery result = provider(properties).discoverSources(scope(
                "qa", set(InfrastructureProviderType.ALIYUN),
                set(InfrastructureProductType.RDS),
                set(InfrastructureResourceType.INSTANCE),
                Collections.emptySet(), set("unknown-alias")));

        assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
        assertTrue(result.getSources().isEmpty());
        assertNull(result.getErrorCode());
    }

    @Test
    void exactCanonicalRegionAndAliasFiltersSelectRegistration() {
        InfrastructureSelfHostedRocketMqProperties properties = properties("uat");
        InfrastructureSelfHostedRocketMqProvider provider = provider(properties);

        InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                "uat", Collections.emptySet(), Collections.emptySet(),
                set(InfrastructureResourceType.TOPIC, InfrastructureResourceType.CONSUMER_GROUP),
                set("on-premise"), set("rocket-a")));

        assertEquals(1, result.getSources().size());
        assertThrows(InfrastructureCatalogException.class, () -> provider.discoverSources(scope(
                "uat", Collections.emptySet(), Collections.emptySet(),
                set(InfrastructureResourceType.TOPIC), set(" On-Premise "), set("rocket-a"))));
        assertThrows(InfrastructureCatalogException.class, () -> provider.discoverSources(scope(
                "uat", Collections.emptySet(), Collections.emptySet(),
                set(InfrastructureResourceType.TOPIC), set("on-premise"), set("Rocket-A"))));
    }

    @Test
    void keepsValidRegistrationWhenAnotherIsInvalidAndFailsWhenAllAreInvalid() {
        InfrastructureSelfHostedRocketMqProperties properties = properties("dev");
        Map<String, SelfHostedRocketMqClusterRegistration> registrations = new LinkedHashMap<>();
        registrations.put("rocket-a", properties.getClusters().get("rocket-a"));
        registrations.put("rocket-b", registration("dev", "https://rocket-b.invalid", "rocket-instance-b"));
        registrations.get("rocket-b").setBaseUri("http://rocket-b.invalid");
        properties.setClusters(registrations);

        InfrastructureSourceDiscovery partial = provider(properties).discoverSources(scope("dev"));
        assertEquals(InfrastructureScanStatus.PARTIAL, partial.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL, partial.getErrorCode());
        assertEquals(Collections.singletonList("rocket-a"),
                Collections.singletonList(partial.getSources().get(0).getRegistrationAlias()));

        registrations.get("rocket-a").setBaseUri("http://rocket.invalid");
        InfrastructureSourceDiscovery failed = provider(properties).discoverSources(scope("dev"));
        assertEquals(InfrastructureScanStatus.FAILED, failed.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED, failed.getErrorCode());
        assertTrue(failed.getSources().isEmpty());
    }

    @Test
    void canonicalDuplicateAliasesDistrustBothInsteadOfFirstWins() {
        InfrastructureSelfHostedRocketMqProperties properties = properties("dev");
        Map<String, SelfHostedRocketMqClusterRegistration> registrations = new LinkedHashMap<>();
        registrations.put("rocket-a", registration("dev", "https://rocket.invalid", "instance-a"));
        registrations.put("ROCKET-A", registration("dev", "https://rocket-copy.invalid", "instance-copy"));
        registrations.put("rocket-safe", registration("dev", "https://rocket-safe.invalid", "instance-safe"));
        properties.setClusters(registrations);

        InfrastructureSourceDiscovery result = provider(properties).discoverSources(scope("dev"));

        assertEquals(InfrastructureScanStatus.PARTIAL, result.getStatus());
        assertEquals(1, result.getSources().size());
        assertEquals("rocket-safe", result.getSources().get(0).getRegistrationAlias());
    }

    @Test
    void sourceKeyDependsOnlyOnStableCanonicalAliasButCurrentMetadataIsRevalidated() {
        InfrastructureSelfHostedRocketMqProperties properties = properties("dev");
        InfrastructureSelfHostedRocketMqProvider provider = provider(properties);
        String originalKey = provider.discoverSources(scope("dev")).getSources().get(0).getSourceKey();

        SelfHostedRocketMqClusterRegistration current = properties.getClusters().get("rocket-a");
        current.setEnvironment("prod");
        current.setRegionId("secondary");
        current.setInstanceId("rocket-instance-renamed");
        InfrastructureSource changed = provider.discoverSources(scope("prod")).getSources().get(0);
        assertEquals(originalKey, changed.getSourceKey());
        assertEquals("secondary", changed.getRegionId());
        assertEquals("rocket-instance-renamed", changed.getInstanceId());

        current.setInstanceId("../stale");
        InfrastructureSourceDiscovery invalid = provider.discoverSources(scope("prod"));
        assertEquals(InfrastructureScanStatus.FAILED, invalid.getStatus());

        InfrastructureSelfHostedRocketMqProperties other = properties("prod");
        Map<String, SelfHostedRocketMqClusterRegistration> renamed = new LinkedHashMap<>();
        renamed.put("rocket-b", other.getClusters().get("rocket-a"));
        other.setClusters(renamed);
        String otherKey = provider(other).discoverSources(scope("prod")).getSources().get(0).getSourceKey();
        assertFalse(originalKey.equals(otherKey));
    }

    @Test
    void explicitUnknownOrDisabledAliasIsRejected() {
        InfrastructureSelfHostedRocketMqProperties properties = properties("dev");
        SelfHostedRocketMqClusterRegistration disabled = registration(
                "dev", "https://disabled.invalid", "disabled-instance");
        disabled.setEnabled(false);
        Map<String, SelfHostedRocketMqClusterRegistration> registrations = new LinkedHashMap<>(properties.getClusters());
        registrations.put("disabled", disabled);
        properties.setClusters(registrations);
        InfrastructureSelfHostedRocketMqProvider provider = provider(properties);

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                assertThrows(InfrastructureCatalogException.class,
                        () -> provider.discoverSources(scopeWithAlias("dev", "disabled")))
                        .getErrorCode());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                assertThrows(InfrastructureCatalogException.class,
                        () -> provider.discoverSources(scopeWithAlias("dev", "unknown")))
                        .getErrorCode());
    }

    @ParameterizedTest
    @MethodSource("environments")
    void invalidGlobalCredentialSwitchFailsBeforeDiscoveryForEveryEnvironment(String environment) {
        InfrastructureSelfHostedRocketMqProperties properties = properties(environment);
        properties.setUsername(" ");

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> provider(properties).discoverSources(scope(environment)));

        assertEquals(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED,
                exception.getErrorCode());
        assertEquals(exception.getErrorCode().getSafeMessage(), exception.getMessage());
    }

    @Test
    void credentialGuardIsTheFirstObservableDependencyCall() {
        InfrastructureSelfHostedRocketMqProperties properties = properties("dev");
        properties.setPassword(" ");
        AtomicInteger clockCalls = new AtomicInteger();
        Clock throwingClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                clockCalls.incrementAndGet();
                throw new AssertionError("Clock must not be called before credential guard");
            }
        };
        InfrastructureSelfHostedRocketMqProvider provider = new InfrastructureSelfHostedRocketMqProvider(
                properties, new InfrastructureSelfHostedRocketMqCredentialGuard(properties), throwingClock);

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> provider.discoverSources(scope("dev")));

        assertEquals(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED,
                exception.getErrorCode());
        assertEquals(0, clockCalls.get());
    }

    private static InfrastructureSelfHostedRocketMqProvider provider(InfrastructureSelfHostedRocketMqProperties properties) {
        return new InfrastructureSelfHostedRocketMqProvider(
                properties,
                new InfrastructureSelfHostedRocketMqCredentialGuard(properties),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static InfrastructureSelfHostedRocketMqProperties properties(String environment) {
        InfrastructureSelfHostedRocketMqProperties result = new InfrastructureSelfHostedRocketMqProperties();
        result.setEnabled(true);
        result.setUsername("synthetic-user");
        result.setPassword("synthetic-password");
        result.setClusters(Collections.singletonMap("rocket-a",
                registration(environment, "https://rocket.invalid", "rocket-instance-a")));
        return result;
    }

    private static SelfHostedRocketMqClusterRegistration registration(
            String environment, String baseUri, String instanceId) {
        SelfHostedRocketMqClusterRegistration result = new SelfHostedRocketMqClusterRegistration();
        result.setEnabled(true);
        result.setEnvironment(environment);
        result.setRegionId("on-premise");
        result.setInstanceId(instanceId);
        result.setBaseUri(baseUri);
        return result;
    }

    private static InfrastructureScanScope scope(String environment) {
        return scope(environment, set(InfrastructureProviderType.SELF_HOSTED),
                set(InfrastructureProductType.ROCKETMQ),
                set(InfrastructureResourceType.INSTANCE),
                Collections.emptySet(), Collections.emptySet());
    }

    private static InfrastructureScanScope scopeWithAlias(String environment, String alias) {
        return scope(environment, set(InfrastructureProviderType.SELF_HOSTED),
                set(InfrastructureProductType.ROCKETMQ),
                set(InfrastructureResourceType.INSTANCE),
                Collections.emptySet(), set(alias));
    }

    private static InfrastructureScanScope scope(
            String environment,
            Set<InfrastructureProviderType> providers,
            Set<InfrastructureProductType> products,
            Set<InfrastructureResourceType> resources,
            Set<String> regions,
            Set<String> aliases) {
        return InfrastructureScanScope.builder()
                .environment(environment)
                .providerTypes(providers)
                .productTypes(products)
                .requestedResourceTypes(resources)
                .regionIds(regions)
                .registrationAliases(aliases)
                .build();
    }

    @SafeVarargs
    private static <T> Set<T> set(T... values) {
        return new LinkedHashSet<>(Arrays.asList(values));
    }

    private static Stream<String> environments() {
        return Stream.of("dev", "qa", "uat", "prod");
    }
}

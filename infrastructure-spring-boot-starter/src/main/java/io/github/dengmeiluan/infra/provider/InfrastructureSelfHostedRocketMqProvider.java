package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.config.SelfHostedRocketMqClusterRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceIdentityValidator;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class InfrastructureSelfHostedRocketMqProvider implements InfrastructureSourceProvider {

    private static final Set<String> ENVIRONMENTS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("dev", "qa", "uat", "prod")));
    private static final Set<InfrastructureResourceType> SUPPORTED_RESOURCES =
            Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.TOPIC,
                    InfrastructureResourceType.CONSUMER_GROUP)));
    private static final Pattern IDENTITY = Pattern.compile(
            "^[a-z0-9][a-z0-9._-]{0,255}$");
    private static final Pattern HOST = Pattern.compile(
            "^[a-z0-9](?:[a-z0-9.-]{0,251}[a-z0-9])?$");

    private final InfrastructureSelfHostedRocketMqProperties properties;
    private final InfrastructureSelfHostedRocketMqCredentialGuard credentialGuard;
    private final Clock clock;
    private final InfrastructureResourceIdentityValidator identityValidator =
            new InfrastructureResourceIdentityValidator();
    private final InfrastructureResourceKeyFactory keyFactory =
            new InfrastructureResourceKeyFactory();

    public InfrastructureSelfHostedRocketMqProvider(
            InfrastructureSelfHostedRocketMqProperties properties,
            InfrastructureSelfHostedRocketMqCredentialGuard credentialGuard,
            Clock clock) {
        this.properties = properties;
        this.credentialGuard = credentialGuard;
        this.clock = clock;
    }

    @Override
    public InfrastructureProviderType providerType() {
        return InfrastructureProviderType.SELF_HOSTED;
    }

    @Override
    public InfrastructureSourceDiscovery discoverSources(InfrastructureScanScope scope) {
        // Short-circuit FIRST: when the scheduler iterates all providers × all products,
        // this SELF_HOSTED provider is invoked for non-ROCKETMQ products too.
        // Return an empty success immediately before any validation or credential checks,
        // which would otherwise throw INVALID_REQUEST or READONLY_CREDENTIAL_REQUIRED
        // and flood the logs with thousands of warnings per scan cycle.
        if (scope != null && ((!scope.getProviderTypes().isEmpty()
                && !scope.getProviderTypes().contains(InfrastructureProviderType.SELF_HOSTED))
                || (!scope.getProductTypes().isEmpty()
                && !scope.getProductTypes().contains(InfrastructureProductType.ROCKETMQ)))) {
            return InfrastructureSourceDiscovery.success(Collections.emptyList(), clock.instant());
        }
        // 未启用自建 RocketMQ 且未显式指定别名时直接静默返回空集，避免每轮扫描刷 READONLY_CREDENTIAL_REQUIRED WARN
        if ((properties == null || !properties.isEnabled())
                && (scope == null || scope.getRegistrationAliases() == null || scope.getRegistrationAliases().isEmpty())) {
            return InfrastructureSourceDiscovery.success(Collections.emptyList(), clock.instant());
        }
        validateScope(scope);
        credentialGuard.requireAvailable();
        Instant attemptedAt = clock.instant();
        requireRequestedAliasesAvailable(scope);

        Map<String, Integer> canonicalAliasCounts = canonicalAliasCounts();
        List<InfrastructureSource> sources = new ArrayList<>();
        Set<String> sourceKeys = new HashSet<>();
        int invalid = 0;
        for (Map.Entry<String, SelfHostedRocketMqClusterRegistration> entry
                : properties.getClusters().entrySet()) {
            SelfHostedRocketMqClusterRegistration registration = entry.getValue();
            if (registration == null) {
                invalid++;
                continue;
            }
            if (!registration.isEnabled()) {
                continue;
            }
            try {
                String alias = requireCanonical(entry.getKey(), 256);
                if (canonicalAliasCounts.get(alias) != 1) {
                    invalid++;
                    continue;
                }
                Registration current = validate(alias, registration);
                if (!matches(scope, current)) {
                    continue;
                }
                InfrastructureSource source = source(current);
                if (!sourceKeys.add(source.getSourceKey())) {
                    sources.removeIf(existing -> existing.getSourceKey().equals(source.getSourceKey()));
                    invalid++;
                    continue;
                }
                sources.add(source);
            } catch (InfrastructureCatalogException exception) {
                invalid++;
            }
        }
        if (invalid > 0 && sources.isEmpty()) {
            return InfrastructureSourceDiscovery.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED, attemptedAt);
        }
        if (invalid > 0) {
            return InfrastructureSourceDiscovery.partial(
                    sources, InfrastructureCatalogErrorCode.SOURCE_PARTIAL, attemptedAt);
        }
        return InfrastructureSourceDiscovery.success(sources, attemptedAt);
    }

    private Registration validate(
            String alias, SelfHostedRocketMqClusterRegistration registration) {
        String environment = requireCanonicalEnvironment(registration.getEnvironment());
        String regionId = requireCanonical(registration.getRegionId(), 64);
        String instanceId = requireCanonical(registration.getInstanceId(), 256);
        requireBaseUri(registration.getBaseUri());
        return new Registration(alias, environment, regionId, instanceId);
    }

    private InfrastructureSource source(Registration registration) {
        InfrastructureSource candidate = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.SELF_HOSTED)
                .environment(registration.environment)
                .regionId(registration.regionId)
                .productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias(registration.alias)
                .instanceId(registration.instanceId)
                .instanceName(registration.instanceId)
                .clusterAlias(registration.alias)
                .connectionLocator(null)
                .safeAttributes(Collections.emptyMap())
                .build();
        identityValidator.validateSource(candidate);
        return InfrastructureSource.builder()
                .sourceKey(keyFactory.sourceKey(candidate))
                .providerType(candidate.getProviderType())
                .environment(candidate.getEnvironment())
                .regionId(candidate.getRegionId())
                .productType(candidate.getProductType())
                .registrationAlias(candidate.getRegistrationAlias())
                .instanceId(candidate.getInstanceId())
                .instanceName(candidate.getInstanceName())
                .clusterAlias(candidate.getClusterAlias())
                .connectionLocator(null)
                .safeAttributes(Collections.emptyMap())
                .build();
    }

    private boolean matches(InfrastructureScanScope scope, Registration registration) {
        return scope.getEnvironment().equals(registration.environment)
                && (scope.getRegionIds().isEmpty()
                || scope.getRegionIds().contains(registration.regionId))
                && (scope.getRegistrationAliases().isEmpty()
                || scope.getRegistrationAliases().contains(registration.alias));
    }

    private void validateScope(InfrastructureScanScope scope) {
        if (scope == null || !ENVIRONMENTS.contains(scope.getEnvironment())
                || hasNull(scope.getProviderTypes()) || hasNull(scope.getProductTypes())
                || hasNull(scope.getRequestedResourceTypes())
                || (!scope.getRequestedResourceTypes().isEmpty()
                && !SUPPORTED_RESOURCES.containsAll(scope.getRequestedResourceTypes()))) {
            throw invalidRequest();
        }
        for (String region : scope.getRegionIds()) {
            requireCanonical(region, 64);
        }
        for (String alias : scope.getRegistrationAliases()) {
            requireCanonical(alias, 256);
        }
    }

    private void requireRequestedAliasesAvailable(InfrastructureScanScope scope) {
        for (String alias : scope.getRegistrationAliases()) {
            SelfHostedRocketMqClusterRegistration registration = properties.getClusters().get(alias);
            if (registration == null || !registration.isEnabled()) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
        }
    }

    private Map<String, Integer> canonicalAliasCounts() {
        Map<String, Integer> result = new HashMap<>();
        for (Map.Entry<String, SelfHostedRocketMqClusterRegistration> entry
                : properties.getClusters().entrySet()) {
            if (entry.getValue() == null || !entry.getValue().isEnabled()) {
                continue;
            }
            try {
                String alias = canonical(entry.getKey());
                result.put(alias, result.getOrDefault(alias, 0) + 1);
            } catch (InfrastructureCatalogException ignored) {
                // The main validation loop records the invalid registration.
            }
        }
        return result;
    }

    private static boolean hasNull(Set<?> values) {
        return values == null || values.contains(null);
    }

    private static URI requireBaseUri(String value) {
        try {
            if (value == null || value.isEmpty() || !value.equals(value.trim())
                    || !value.equals(Normalizer.normalize(value, Normalizer.Form.NFC))
                    || hasControl(value) || value.indexOf('%') >= 0
                    || value.indexOf('\\') >= 0) {
                throw registrationInvalid();
            }
            URI uri = new URI(value);
            String host = uri.getHost();
            String rawPath = uri.getRawPath();
            if (!"https".equals(uri.getScheme()) || host == null
                    || !host.equals(host.toLowerCase(Locale.ROOT))
                    || !HOST.matcher(host).matches() || host.contains("..")
                    || uri.getUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || !validPort(uri.getPort())
                    || !exactAuthority(uri, host) || rawPath == null
                    || rawPath.contains("//") || rawPath.endsWith("/")
                    || !rawPath.equals(uri.normalize().getRawPath())
                    || !value.equals(uri.toASCIIString())) {
                throw registrationInvalid();
            }
            return uri;
        } catch (URISyntaxException | IllegalArgumentException exception) {
            throw registrationInvalid();
        }
    }

    private static boolean exactAuthority(URI uri, String host) {
        String expected = uri.getPort() == -1
                ? host : host + ":" + uri.getPort();
        return expected.equals(uri.getRawAuthority());
    }

    private static boolean validPort(int port) {
        return port == -1 || port >= 1 && port <= 65535;
    }

    private static boolean hasControl(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    private static String requireCanonicalEnvironment(String value) {
        String environment = requireCanonical(value, 32);
        if (!ENVIRONMENTS.contains(environment)) {
            throw registrationInvalid();
        }
        return environment;
    }

    private static String requireCanonical(String value, int maximumLength) {
        String result = canonical(value);
        if (!result.equals(value) || result.length() > maximumLength) {
            throw registrationInvalid();
        }
        return result;
    }

    private static String canonical(String value) {
        if (value == null) {
            throw registrationInvalid();
        }
        String result = Normalizer.normalize(value.trim(), Normalizer.Form.NFC)
                .toLowerCase(Locale.ROOT);
        if (!IDENTITY.matcher(result).matches() || result.contains("..")) {
            throw registrationInvalid();
        }
        return result;
    }

    private static InfrastructureCatalogException invalidRequest() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.INVALID_REQUEST);
    }

    private static InfrastructureCatalogException registrationInvalid() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
    }

    private static final class Registration {
        private final String alias;
        private final String environment;
        private final String regionId;
        private final String instanceId;

        private Registration(
                String alias, String environment, String regionId, String instanceId) {
            this.alias = alias;
            this.environment = environment;
            this.regionId = regionId;
            this.instanceId = instanceId;
        }
    }
}

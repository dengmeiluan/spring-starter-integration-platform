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
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class InfrastructureSelfHostedConsoleLinkBuilder {

    private static final Pattern RESOURCE_KEY = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern IDENTITY = Pattern.compile(
            "^[a-z0-9][a-z0-9._-]{0,255}$");
    private static final Pattern HOST = Pattern.compile(
            "^[a-z0-9](?:[a-z0-9.-]{0,251}[a-z0-9])?$");

    private final InfrastructureSelfHostedRocketMqProperties properties;

    public InfrastructureSelfHostedConsoleLinkBuilder(InfrastructureSelfHostedRocketMqProperties properties) {
        this.properties = properties;
    }

    public URI build(
            InfrastructureResourceCatalog resource,
            InfrastructureConsolePageType pageType) {
        try {
            return buildValidated(resource, pageType);
        } catch (InfrastructureCatalogException exception) {
            if (exception.getErrorCode()
                    == InfrastructureCatalogErrorCode.CONSOLE_LINK_UNAVAILABLE) {
                throw exception;
            }
            throw unavailable();
        } catch (RuntimeException exception) {
            throw unavailable();
        }
    }

    private URI buildValidated(
            InfrastructureResourceCatalog resource,
            InfrastructureConsolePageType pageType) {
        String path = pagePath(resource, pageType);
        if (properties == null || !properties.isEnabled()
                || resource == null || !Boolean.TRUE.equals(resource.getActive())
                || resource.getProviderType() != InfrastructureProviderType.SELF_HOSTED
                || resource.getProductType() != InfrastructureProductType.ROCKETMQ
                || !validKey(resource.getResourceKey())
                || !validKey(resource.getSourceKey())) {
            throw unavailable();
        }
        String alias = requireCanonical(resource.getRegistrationAlias(), 256);
        SelfHostedRocketMqClusterRegistration registration = requireRegistration(alias);
        if (!resource.getEnvironment().equals(
                        requireEnvironment(registration.getEnvironment()))
                || !resource.getRegionId().equals(
                        requireCanonical(registration.getRegionId(), 64))
                || !resource.getInstanceId().equals(
                        requireCanonical(registration.getInstanceId(), 256))) {
            throw unavailable();
        }
        URI baseUri = requireBaseUri(registration.getBaseUri());
        URI result = parse(baseUri.toASCIIString() + path);
        if (!"https".equals(result.getScheme())
                || !baseUri.getHost().equals(result.getHost())
                || baseUri.getPort() != result.getPort()
                || result.getUserInfo() != null || result.getRawQuery() != null
                || result.getRawFragment() != null
                || !result.getRawPath().equals(baseUri.getRawPath() + path)) {
            throw unavailable();
        }
        return result;
    }

    private static String pagePath(
            InfrastructureResourceCatalog resource,
            InfrastructureConsolePageType pageType) {
        if (resource != null && resource.getResourceType() == InfrastructureResourceType.TOPIC
                && pageType == InfrastructureConsolePageType.TOPIC) {
            return "/topic/list.query";
        }
        if (resource != null
                && resource.getResourceType() == InfrastructureResourceType.CONSUMER_GROUP
                && pageType == InfrastructureConsolePageType.CONSUMER_GROUP) {
            return "/consumer/group.query";
        }
        throw unavailable();
    }

    private SelfHostedRocketMqClusterRegistration requireRegistration(String alias) {
        Map<String, SelfHostedRocketMqClusterRegistration> registrations =
                properties.getClusters();
        if (registrations == null) {
            throw unavailable();
        }
        Set<String> aliases = new HashSet<>();
        for (Map.Entry<String, SelfHostedRocketMqClusterRegistration> entry
                : registrations.entrySet()) {
            if (entry.getValue() == null || !entry.getValue().isEnabled()) {
                continue;
            }
            String current = canonical(entry.getKey());
            if (!aliases.add(current)) {
                throw unavailable();
            }
        }
        SelfHostedRocketMqClusterRegistration registration = registrations.get(alias);
        if (registration == null || !registration.isEnabled()
                || !alias.equals(registrationKey(registrations, registration))) {
            throw unavailable();
        }
        return registration;
    }

    private static String registrationKey(
            Map<String, SelfHostedRocketMqClusterRegistration> registrations,
            SelfHostedRocketMqClusterRegistration registration) {
        for (Map.Entry<String, SelfHostedRocketMqClusterRegistration> entry
                : registrations.entrySet()) {
            if (entry.getValue() == registration) {
                return requireCanonical(entry.getKey(), 256);
            }
        }
        throw unavailable();
    }

    private static URI requireBaseUri(String value) {
        URI uri = parse(value);
        String host = uri.getHost();
        String rawPath = uri.getRawPath();
        if (value == null || value.isEmpty() || !value.equals(value.trim())
                || !value.equals(Normalizer.normalize(value, Normalizer.Form.NFC))
                || hasControl(value) || value.indexOf('%') >= 0
                || value.indexOf('\\') >= 0 || !"https".equals(uri.getScheme())
                || host == null || !host.equals(host.toLowerCase(Locale.ROOT))
                || !HOST.matcher(host).matches() || host.contains("..")
                || uri.getUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || !validPort(uri.getPort())
                || !exactAuthority(uri, host) || rawPath == null
                || rawPath.contains("//") || rawPath.endsWith("/")
                || !rawPath.equals(uri.normalize().getRawPath())
                || !value.equals(uri.toASCIIString())) {
            throw unavailable();
        }
        return uri;
    }

    private static boolean exactAuthority(URI uri, String host) {
        String expected = uri.getPort() == -1
                ? host : host + ":" + uri.getPort();
        return expected.equals(uri.getRawAuthority());
    }

    private static boolean validPort(int port) {
        return port == -1 || port >= 1 && port <= 65535;
    }

    private static URI parse(String value) {
        try {
            return new URI(value);
        } catch (URISyntaxException | NullPointerException exception) {
            throw unavailable();
        }
    }

    private static String requireEnvironment(String value) {
        String environment = requireCanonical(value, 32);
        if (!"dev".equals(environment) && !"qa".equals(environment)
                && !"uat".equals(environment) && !"prod".equals(environment)) {
            throw unavailable();
        }
        return environment;
    }

    private static String requireCanonical(String value, int maximumLength) {
        String canonical = canonical(value);
        if (!canonical.equals(value) || canonical.length() > maximumLength) {
            throw unavailable();
        }
        return canonical;
    }

    private static String canonical(String value) {
        if (value == null) {
            throw unavailable();
        }
        String canonical = Normalizer.normalize(value.trim(), Normalizer.Form.NFC)
                .toLowerCase(Locale.ROOT);
        if (!IDENTITY.matcher(canonical).matches() || canonical.contains("..")) {
            throw unavailable();
        }
        return canonical;
    }

    private static boolean validKey(String value) {
        return value != null && RESOURCE_KEY.matcher(value).matches();
    }

    private static boolean hasControl(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    private static InfrastructureCatalogException unavailable() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.CONSOLE_LINK_UNAVAILABLE);
    }
}

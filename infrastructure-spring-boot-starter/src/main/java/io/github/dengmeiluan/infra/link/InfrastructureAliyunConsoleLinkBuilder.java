package io.github.dengmeiluan.infra.link;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCloudEnvironmentResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureConsolePageType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceIdentityValidator;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Component
public class InfrastructureAliyunConsoleLinkBuilder {

    private static final Pattern RESOURCE_KEY = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern REGION = Pattern.compile("^[a-z0-9][a-z0-9-]{0,63}$");
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final InfrastructureModuleProperties properties;
    private final InfrastructureAliyunConsoleTemplateRegistry registry;
    private final InfrastructureResourceIdentityValidator identityValidator =
            new InfrastructureResourceIdentityValidator();

    public InfrastructureAliyunConsoleLinkBuilder(
            InfrastructureModuleProperties properties,
            InfrastructureAliyunConsoleTemplateRegistry registry) {
        this.properties = properties;
        this.registry = registry;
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
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        if (catalog == null || !catalog.isEnabled()
                || resource == null || pageType == null
                || resource.getProviderType() != InfrastructureProviderType.ALIYUN
                || !Boolean.TRUE.equals(resource.getActive())
                || resource.getResourceKey() == null
                || !RESOURCE_KEY.matcher(resource.getResourceKey()).matches()) {
            throw unavailable();
        }
        InfrastructureAliyunConsoleTemplateRegistry.Template template = registry.find(
                resource.getProductType(), pageType, resource.getResourceType())
                .orElseThrow(InfrastructureAliyunConsoleLinkBuilder::unavailable);
        AliyunCatalogSourceRegistration registration = requireRegistration(
                catalog, resource);
        String region = requireRegion(resource.getRegionId());
        String instanceId = requireSegment(resource.getInstanceId(), 256);
        requireSegment(resource.getResourceName(), 512);
        if (registration.getInstanceIds() != null && !registration.getInstanceIds().isEmpty()
                && !containsCanonical(
                        registration.getInstanceIds(), resource.getInstanceId())) {
            throw unavailable();
        }

        String rawPath = template.getPathTemplate()
                .replace("{region}", encodeSegment(region))
                .replace("{instanceId}", encodeSegment(instanceId));
        String rawQuery = query(template.getQuery());
        String value = "https://" + template.getHost() + rawPath
                + (rawQuery == null ? "" : "?" + rawQuery);
        URI uri = parse(value);
        revalidate(uri, template, rawPath, rawQuery);
        return uri;
    }

    private AliyunCatalogSourceRegistration requireRegistration(
            InfrastructureModuleProperties.ResourceCatalog catalog,
            InfrastructureResourceCatalog resource) {
        validateCatalog(catalog);
        String alias = canonical(resource.getRegistrationAlias());
        if (!alias.equals(resource.getRegistrationAlias())) {
            throw unavailable();
        }
        AliyunCatalogSourceRegistration registration = null;
        for (Map.Entry<String, AliyunCatalogSourceRegistration> entry
                : catalog.getAliyunSources().entrySet()) {
            if (alias.equals(canonical(entry.getKey()))) {
                registration = entry.getValue();
                break;
            }
        }
        if (registration == null || !registration.isEnabled()
                || !environmentMatches(registration, resource)
                || !resource.getRegionId().equals(canonical(registration.getRegionId()))
                || resource.getProductType() != registration.getProductType()
                || !productionAllowed(catalog, resource)) {
            throw unavailable();
        }
        return registration;
    }

    private static boolean environmentMatches(
            AliyunCatalogSourceRegistration registration,
            InfrastructureResourceCatalog resource) {
        String resourceEnv = resource.getEnvironment();
        String regEnv = registration.getEnvironment();
        if (resourceEnv == null || regEnv == null) {
            return false;
        }
        if (resourceEnv.equals(regEnv)) {
            return true;
        }
        if (!"prod".equals(regEnv)
                || !InfrastructureCloudEnvironmentResolver.isCanonicalCatalogEnvironment(resourceEnv)) {
            return false;
        }
        if (InfrastructureCloudEnvironmentResolver.isMultiEnvironmentCloudAccount(
                regEnv, registration.getInstanceIds())) {
            return true;
        }
        String accountEnv = extractCloudAccountEnv(resource.getSafeAttributes());
        return "prod".equals(accountEnv);
    }

    private static String extractCloudAccountEnv(String safeAttributesJson) {
        if (safeAttributesJson == null || safeAttributesJson.trim().isEmpty()) {
            return null;
        }
        try {
            JsonNode node = OBJECT_MAPPER.readTree(safeAttributesJson);
            if (node == null || !node.isObject()) {
                return null;
            }
            JsonNode value = node.get(InfrastructureCloudEnvironmentResolver.CLOUD_ACCOUNT_ENV_KEY);
            if (value == null || value.isNull()) {
                return null;
            }
            return InfrastructureCloudEnvironmentResolver.normalizeEnvironment(value.asText());
        } catch (Exception ignored) {
            return null;
        }
    }

    private void validateCatalog(InfrastructureModuleProperties.ResourceCatalog catalog) {
        try {
            InfrastructureModuleProperties.ResourceCatalog current =
                    new InfrastructureModuleProperties.ResourceCatalog();
            current.setAliyunRegions(catalog.getAliyunRegions());
            current.setAliyunSources(catalog.getAliyunSources());
            identityValidator.validateCatalogRegistrations(current);
        } catch (InfrastructureCatalogException exception) {
            throw unavailable();
        }
    }

    private static boolean productionAllowed(
            InfrastructureModuleProperties.ResourceCatalog catalog,
            InfrastructureResourceCatalog resource) {
        if (!"prod".equals(resource.getEnvironment())) {
            return "dev".equals(resource.getEnvironment())
                    || "qa".equals(resource.getEnvironment())
                    || "uat".equals(resource.getEnvironment());
        }
        return catalog.isProductionEnabled()
                && catalog.getProductionProducts() != null
                && catalog.getProductionProducts().contains(
                resource.getProductType().name());
    }

    private String requireRegion(String value) {
        String region = canonical(value);
        if (!region.equals(value) || !REGION.matcher(region).matches()
                || properties.getResourceCatalog().getAliyunRegions() == null
                || !containsCanonical(
                properties.getResourceCatalog().getAliyunRegions(), region)) {
            throw unavailable();
        }
        return region;
    }

    private static boolean containsCanonical(
            Iterable<String> values, String expected) {
        if (values == null) {
            return false;
        }
        String canonicalExpected = canonical(expected);
        for (String value : values) {
            if (canonicalExpected.equals(canonical(value))) {
                return true;
            }
        }
        return false;
    }

    private static String requireSegment(String value, int maximumLength) {
        if (value == null) {
            throw unavailable();
        }
        String normalized = Normalizer.normalize(value.trim(), Normalizer.Form.NFC);
        String lower = normalized.toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || normalized.length() > maximumLength
                || !normalized.equals(value)
                || ".".equals(normalized)
                || normalized.contains("..")
                || normalized.indexOf('/') >= 0
                || normalized.indexOf('\\') >= 0
                || normalized.indexOf('%') >= 0
                || normalized.indexOf('?') >= 0
                || normalized.indexOf('#') >= 0
                || normalized.indexOf('@') >= 0
                || normalized.indexOf(':') >= 0
                || lower.contains("accesskey")
                || lower.contains("spm=")) {
            throw unavailable();
        }
        for (int index = 0; index < normalized.length(); index++) {
            if (Character.isISOControl(normalized.charAt(index))) {
                throw unavailable();
            }
        }
        return normalized;
    }

    private static String query(Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (result.length() > 0) {
                result.append('&');
            }
            result.append(encodeSegment(entry.getKey()))
                    .append('=')
                    .append(encodeSegment(entry.getValue()));
        }
        return result.toString();
    }

    private static String encodeSegment(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        StringBuilder result = new StringBuilder(bytes.length);
        for (byte current : bytes) {
            int valueByte = current & 0xff;
            if (unreserved(valueByte)) {
                result.append((char) valueByte);
            } else {
                result.append('%')
                        .append(HEX[valueByte >>> 4])
                        .append(HEX[valueByte & 0x0f]);
            }
        }
        return result.toString();
    }

    private static boolean unreserved(int value) {
        return value >= 'A' && value <= 'Z'
                || value >= 'a' && value <= 'z'
                || value >= '0' && value <= '9'
                || value == '-' || value == '.' || value == '_'
                || value == '~';
    }

    private static URI parse(String value) {
        try {
            return new URI(value);
        } catch (URISyntaxException exception) {
            throw unavailable();
        }
    }

    private void revalidate(
            URI uri,
            InfrastructureAliyunConsoleTemplateRegistry.Template template,
            String rawPath,
            String rawQuery) {
        if (!"https".equals(uri.getScheme())
                || uri.getUserInfo() != null
                || uri.getFragment() != null
                || uri.getPort() != -1
                || !template.getHost().equals(uri.getHost())
                || !template.getHost().equals(uri.getRawAuthority())
                || !registry.allowedHosts().contains(uri.getHost())
                || !rawPath.equals(uri.getRawPath())
                || !rawPath.equals(uri.normalize().getRawPath())
                || !equals(rawQuery, uri.getRawQuery())
                || !template.getQuery().equals(parseQuery(uri.getRawQuery()))) {
            throw unavailable();
        }
        String lower = uri.toString().toLowerCase(Locale.ROOT);
        if (lower.contains("spm=") || lower.contains("accesskey")) {
            throw unavailable();
        }
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        if (rawQuery == null) {
            return Collections.emptyMap();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (String component : rawQuery.split("&", -1)) {
            int separator = component.indexOf('=');
            if (separator < 0) {
                throw unavailable();
            }
            String name = component.substring(0, separator);
            String value = component.substring(separator + 1);
            if (result.put(name, value) != null) {
                throw unavailable();
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static boolean equals(Object first, Object second) {
        return first == null ? second == null : first.equals(second);
    }

    private static String canonical(String value) {
        if (value == null) {
            throw unavailable();
        }
        String normalized = Normalizer.normalize(value.trim(), Normalizer.Form.NFC);
        if (normalized.isEmpty()) {
            throw unavailable();
        }
        return normalized.toLowerCase(Locale.ROOT);
    }

    private static InfrastructureCatalogException unavailable() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.CONSOLE_LINK_UNAVAILABLE);
    }
}

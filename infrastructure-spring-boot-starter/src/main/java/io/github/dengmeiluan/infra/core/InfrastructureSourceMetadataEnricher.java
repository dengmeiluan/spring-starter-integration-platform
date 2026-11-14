package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class InfrastructureSourceMetadataEnricher {

    static final String NOT_CONFIGURED = "SOURCE_METADATA_NOT_CONFIGURED";
    static final String AMBIGUOUS = "SOURCE_METADATA_AMBIGUOUS";
    static final String INVALID = "SOURCE_METADATA_INVALID";
    private static final Pattern MSE_SERVER_ADDRESS = Pattern.compile(
            "^(mse-[a-z0-9]{8,64})-nacos-ans\\.mse\\.aliyuncs\\.com(?::8848)?$");

    private final InfrastructureModuleProperties properties;

    public InfrastructureSourceMetadataEnricher(InfrastructureModuleProperties properties) {
        this.properties = properties;
    }

    public InfrastructureSourceMetadata enrich(SourceLocator source) {
        if (source == null) {
            return unresolved(null, INVALID);
        }
        List<Map.Entry<String, InfrastructureModuleProperties.NacosDataPlaneInstance>> matches =
                matches(source);
        if (matches.isEmpty()) {
            return unresolved(source, NOT_CONFIGURED);
        }
        if (matches.size() != 1) {
            return unresolved(source, AMBIGUOUS);
        }
        Map.Entry<String, InfrastructureModuleProperties.NacosDataPlaneInstance> match = matches.get(0);
        InfrastructureModuleProperties.NacosDataPlaneInstance registration = match.getValue();
        String serverAddress = safeServerAddress(registration.getServerAddress());
        if (!clean(registration.getEnvironment())
                || !clean(registration.getProviderType())
                || serverAddress == null) {
            return unresolved(source, INVALID);
        }
        String instanceName = clean(registration.getInstanceName())
                ? registration.getInstanceName() : source.getInstanceName();
        String namespaceName = source.getNamespace();
        if (source.getNamespaceId().equals(registration.getNamespaceId())
                && clean(registration.getNamespaceName())) {
            namespaceName = registration.getNamespaceName();
        }
        return new InfrastructureSourceMetadata(
                registration.getEnvironment(),
                registration.getProviderType(),
                match.getKey(),
                source.getRegionId(),
                source.getInstanceId(),
                instanceName,
                serverAddress,
                source.getNamespaceId(),
                namespaceName,
                null);
    }

    private List<Map.Entry<String, InfrastructureModuleProperties.NacosDataPlaneInstance>> matches(
            SourceLocator source) {
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> configured =
                properties.getNacosDataPlaneInstances();
        if (configured == null || configured.isEmpty()) {
            return Collections.emptyList();
        }
        List<Map.Entry<String, InfrastructureModuleProperties.NacosDataPlaneInstance>> matches =
                new ArrayList<>();
        for (Map.Entry<String, InfrastructureModuleProperties.NacosDataPlaneInstance> entry
                : configured.entrySet()) {
            InfrastructureModuleProperties.NacosDataPlaneInstance registration = entry.getValue();
            if (registration != null
                    && registration.isEnabled()
                    && source.getRegionId().equals(registration.getRegionId())
                    && source.getInstanceId().equals(registeredInstanceId(registration))
                    && containsNamespace(registration, source.getNamespaceId())) {
                matches.add(entry);
            }
        }
        return matches;
    }

    private String registeredInstanceId(
            InfrastructureModuleProperties.NacosDataPlaneInstance registration) {
        if (clean(registration.getInstanceId())) {
            return registration.getInstanceId();
        }
        String serverAddress = safeServerAddress(registration.getServerAddress());
        Matcher matcher = MSE_SERVER_ADDRESS.matcher(
                serverAddress == null ? "" : serverAddress);
        return matcher.matches() ? matcher.group(1) : null;
    }

    private boolean containsNamespace(
            InfrastructureModuleProperties.NacosDataPlaneInstance registration,
            String namespaceId) {
        if (namespaceId == null) {
            return false;
        }
        if (namespaceId.equals(registration.getNamespaceId())) {
            return true;
        }
        List<String> namespaceIds = registration.getNamespaceIds();
        return namespaceIds != null && namespaceIds.contains(namespaceId);
    }

    private InfrastructureSourceMetadata unresolved(SourceLocator source, String reasonCode) {
        return new InfrastructureSourceMetadata(
                null,
                null,
                null,
                source == null ? null : source.getRegionId(),
                source == null ? null : source.getInstanceId(),
                source == null ? null : source.getInstanceName(),
                null,
                source == null ? null : source.getNamespaceId(),
                source == null ? null : source.getNamespace(),
                reasonCode);
    }

    private String safeServerAddress(String value) {
        if (!clean(value)) {
            return null;
        }
        String candidate = value.trim();
        boolean explicitScheme = candidate.contains("://");
        try {
            URI uri = new URI(explicitScheme ? candidate : "nacos://" + candidate);
            String scheme = uri.getScheme();
            if (explicitScheme
                    && !"http".equalsIgnoreCase(scheme)
                    && !"https".equalsIgnoreCase(scheme)) {
                return null;
            }
            if (uri.getHost() == null
                    || uri.getUserInfo() != null
                    || uri.getQuery() != null
                    || uri.getFragment() != null
                    || uri.getPath() != null && !uri.getPath().isEmpty()
                    && !"/".equals(uri.getPath())) {
                return null;
            }
            return candidate;
        } catch (URISyntaxException exception) {
            return null;
        }
    }

    private boolean clean(String value) {
        return value != null && !value.trim().isEmpty() && value.equals(value.trim());
    }
}

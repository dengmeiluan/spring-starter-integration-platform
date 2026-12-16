package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.MseCluster;
import io.github.dengmeiluan.infra.model.MseNamespace;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Primary
@Component
public class InfrastructureDirectNacosMseGateway implements MseNacosGateway {
    private static final Pattern TEST_ENVIRONMENT =
            Pattern.compile("^(dev|qa|uat)$");
    private static final Pattern MSE_SERVER_ADDRESS = Pattern.compile(
            "^(mse-[a-z0-9]{8,64})-nacos-ans\\.mse\\.aliyuncs\\.com(?::8848)?$");
    private static final String MSE_HOST_SUFFIX =
            "-nacos-ans.mse.aliyuncs.com:8848";
    private static final String INVALID_CONFIGURATION =
            "Nacos 数据面配置无效";

    private final InfrastructureModuleProperties properties;
    private final InfrastructureAliyunMseNacosGateway controlPlane;
    private final NacosDataPlaneClient dataPlane;

    public InfrastructureDirectNacosMseGateway(
            InfrastructureModuleProperties properties,
            InfrastructureAliyunMseNacosGateway controlPlane,
            NacosDataPlaneClient dataPlane) {
        this.properties = properties;
        this.controlPlane = controlPlane;
        this.dataPlane = dataPlane;
    }

    @Override
    public List<MseCluster> listClusters(
            AliyunCredentialDomain domain, String regionId, int pageNum, int pageSize) {
        requireSupportedDomain(domain);
        if (!directEnabled()) {
            return controlPlane.listClusters(domain, regionId, pageNum, pageSize);
        }
        if (pageNum < 1 || pageSize < 1) {
            throw invalidConfiguration();
        }
        List<MseCluster> clusters = new ArrayList<>();
        for (InfrastructureModuleProperties.NacosDataPlaneInstance instance : instances().values()) {
            if (!instance.isEnabled() || !regionId.equals(instance.getRegionId())
                    || !matchesDomain(domain, instance.getEnvironment())) {
                continue;
            }
            requireValid(domain, instance);
            clusters.add(new MseCluster(
                    resolvedInstanceId(instance), instance.getInstanceName(), regionId));
        }
        int from = Math.min((pageNum - 1) * pageSize, clusters.size());
        int to = Math.min(from + pageSize, clusters.size());
        return Collections.unmodifiableList(new ArrayList<>(clusters.subList(from, to)));
    }

    @Override
    public List<MseNamespace> listNamespaces(
            AliyunCredentialDomain domain, String regionId, String instanceId) {
        requireSupportedDomain(domain);
        if (!directEnabled()) {
            return controlPlane.listNamespaces(domain, regionId, instanceId);
        }
        InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                requireInstance(domain, regionId, instanceId);
        requireValid(domain, instance);
        List<MseNamespace> namespaces = new ArrayList<>();
        for (String namespaceId : namespaceIds(instance)) {
            namespaces.add(new MseNamespace(namespaceId, namespaceId));
        }
        return Collections.unmodifiableList(namespaces);
    }

    @Override
    public List<NacosConfigMetadata> listConfigs(
            AliyunCredentialDomain domain,
            String regionId,
            String instanceId,
            String namespaceId,
            String group,
            int pageNum,
            int pageSize) {
        requireSupportedDomain(domain);
        if (!directEnabled()) {
            return controlPlane.listConfigs(
                    domain, regionId, instanceId, namespaceId, group, pageNum, pageSize);
        }
        InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                requireInstance(domain, regionId, instanceId, namespaceId);
        return dataPlane.listConfigs(domain,
                canonicalServerAddress(instance), instanceId, namespaceId,
                group, pageNum, pageSize);
    }

    @Override
    public String getConfigContent(
            AliyunCredentialDomain domain,
            String regionId,
            String instanceId,
            String namespaceId,
            String group,
            String dataId) {
        requireSupportedDomain(domain);
        if (!directEnabled()) {
            return controlPlane.getConfigContent(
                    domain, regionId, instanceId, namespaceId, group, dataId);
        }
        InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                requireInstance(domain, regionId, instanceId, namespaceId);
        return dataPlane.getConfigContent(domain,
                canonicalServerAddress(instance), instanceId, namespaceId, group, dataId);
    }

    private InfrastructureModuleProperties.NacosDataPlaneInstance requireInstance(
            AliyunCredentialDomain domain, String regionId, String instanceId) {
        for (InfrastructureModuleProperties.NacosDataPlaneInstance instance : instances().values()) {
            if (instance.isEnabled()
                    && regionId.equals(instance.getRegionId())
                    && matchesDomain(domain, instance.getEnvironment())
                    && instanceId.equals(resolvedInstanceId(instance))) {
                requireValid(domain, instance);
                return instance;
            }
        }
        throw invalidConfiguration();
    }

    private InfrastructureModuleProperties.NacosDataPlaneInstance requireInstance(
            AliyunCredentialDomain domain, String regionId, String instanceId,
            String namespaceId) {
        InfrastructureModuleProperties.NacosDataPlaneInstance instance =
                requireInstance(domain, regionId, instanceId);
        if (!namespaceIds(instance).contains(namespaceId)) {
            throw invalidConfiguration();
        }
        return instance;
    }

    private void requireValid(
            AliyunCredentialDomain domain,
            InfrastructureModuleProperties.NacosDataPlaneInstance instance) {
        if (instance == null
                || !matchesDomain(domain, instance.getEnvironment())
                || blank(instance.getRegionId())
                || blank(instance.getInstanceName())
                || blank(instance.getServerAddress())
                || !validNamespaces(instance)
                || blank(resolvedInstanceId(instance))
                || (!blank(instance.getInstanceId())
                && !instance.getInstanceId().equals(resolvedInstanceId(instance)))) {
            throw invalidConfiguration();
        }
    }

    private boolean validNamespaces(
            InfrastructureModuleProperties.NacosDataPlaneInstance instance) {
        List<String> namespaceIds = namespaceIds(instance);
        if (namespaceIds.isEmpty()) {
            return false;
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String namespaceId : namespaceIds) {
            if (blank(namespaceId) || !unique.add(namespaceId)) {
                return false;
            }
        }
        return true;
    }

    private List<String> namespaceIds(
            InfrastructureModuleProperties.NacosDataPlaneInstance instance) {
        if (instance == null) {
            return Collections.emptyList();
        }
        List<String> configured = instance.getNamespaceIds();
        if (configured != null && !configured.isEmpty()) {
            return configured;
        }
        if (blank(instance.getNamespaceId()) || blank(instance.getNamespaceName())
                || !instance.getNamespaceId().equals(instance.getNamespaceName())) {
            return Collections.emptyList();
        }
        return Collections.singletonList(instance.getNamespaceId());
    }

    private String resolvedInstanceId(
            InfrastructureModuleProperties.NacosDataPlaneInstance instance) {
        Matcher matcher = MSE_SERVER_ADDRESS.matcher(
                instance == null ? "" : value(instance.getServerAddress()));
        return matcher.matches() ? matcher.group(1) : "";
    }

    private String canonicalServerAddress(
            InfrastructureModuleProperties.NacosDataPlaneInstance instance) {
        return resolvedInstanceId(instance) + MSE_HOST_SUFFIX;
    }

    private void requireSupportedDomain(AliyunCredentialDomain domain) {
        if (domain != AliyunCredentialDomain.TEST
                && domain != AliyunCredentialDomain.PROD) {
            throw new BizException("Nacos 凭据域无效");
        }
    }

    private boolean directEnabled() {
        return !instances().isEmpty();
    }

    private boolean matchesDomain(AliyunCredentialDomain domain, String environment) {
        String normalized = value(environment).trim().toLowerCase(java.util.Locale.ROOT);
        if (domain == AliyunCredentialDomain.TEST) {
            return TEST_ENVIRONMENT.matcher(normalized).matches();
        }
        if (domain == AliyunCredentialDomain.PROD) {
            return "prd".equals(normalized)
                    || "prod".equals(normalized)
                    || "production".equals(normalized);
        }
        return false;
    }

    private Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances() {
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances =
                properties.getNacosDataPlaneInstances();
        return instances == null ? Collections.emptyMap() : instances;
    }

    private String value(String value) {
        return value == null ? "" : value;
    }

    private boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private BizException invalidConfiguration() {
        return new BizException(INVALID_CONFIGURATION);
    }
}

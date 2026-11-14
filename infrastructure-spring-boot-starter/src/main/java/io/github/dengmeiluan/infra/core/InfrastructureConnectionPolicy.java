package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Objects;
import java.util.regex.Pattern;

@Component
public class InfrastructureConnectionPolicy {
    private static final String WILDCARD_GROUP = "*";
    private static final Pattern CONNECTION_FILE = Pattern.compile(
            "^[A-Za-z0-9._-]+_conn\\.(properties|yaml|yml|json)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PRODUCTION_TOKEN = Pattern.compile(
            "(^|[^a-z0-9])(prd|prod|production)[0-9]*([^a-z0-9]|$)",
            Pattern.CASE_INSENSITIVE);

    private final InfrastructureModuleProperties properties;

    public InfrastructureConnectionPolicy(InfrastructureModuleProperties properties) {
        this.properties = properties;
    }

    public void requireEnabled() {
        if (!properties.isEnabled()) {
            throw new BizException("基础设施连接功能未启用");
        }
    }

    public void requireAllowed(String region, String instance, String namespace, String group) {
        requireNonProduction(region);
        requireNonProduction(instance);
        requireNonProduction(namespace);
        requireNonProduction(group);
        if (!properties.getRegions().contains(region)
                || !properties.getInstances().contains(instance)
                || !properties.getNamespaces().contains(namespace)
                || !(properties.getGroups().contains(group)
                || properties.getGroups().contains(WILDCARD_GROUP))) {
            throw new BizException("请求的基础设施范围不在测试环境白名单内");
        }
    }

    public void requireConnectionDataId(String dataId) {
        requireNonProduction(dataId);
        if (!isConnectionDataId(dataId)) {
            throw new BizException("配置不是允许的连接配置");
        }
    }

    public static boolean isConnectionDataId(String dataId) {
        return dataId != null
                && !PRODUCTION_TOKEN.matcher(dataId).find()
                && CONNECTION_FILE.matcher(dataId).matches();
    }

    public static boolean matchesConfiguredGroup(
            String configuredGroup, String actualGroup) {
        return WILDCARD_GROUP.equals(configuredGroup)
                || Objects.equals(configuredGroup, actualGroup);
    }

    public void requireNonProduction(String value) {
        if (value != null && PRODUCTION_TOKEN.matcher(value).find()) {
            throw new BizException("禁止访问生产环境基础设施");
        }
    }

    public void requireNonProduction(Collection<String> values) {
        if (values == null) {
            return;
        }
        for (String value : values) {
            requireNonProduction(value);
        }
    }

    boolean allowsStandardCredentialAccess(SourceLocator source) {
        if (source == null) {
            return false;
        }
        try {
            requireAllowed(source.getRegionId(), source.getInstanceName(),
                    source.getNamespace(), source.getGroup());
            requireConnectionDataId(source.getDataId());
            return true;
        } catch (BizException exception) {
            return false;
        }
    }
}

package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.config.NacosCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.SelfHostedRocketMqClusterRegistration;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class InfrastructureResourceIdentityValidator {

    private static final int ENUM_MAX_LENGTH = 32;
    private static final int ENVIRONMENT_MAX_LENGTH = 32;
    private static final int REGION_MAX_LENGTH = 64;
    private static final int COORDINATE_MAX_LENGTH = 256;
    private static final int RESOURCE_NAME_MAX_LENGTH = 512;
    private static final int PARENT_PATH_MAX_LENGTH = 1024;
    public void validateSource(InfrastructureSource source) {
        if (source == null || source.getProviderType() == null || source.getProductType() == null) {
            throw invalidRequest();
        }
        validateEnum(source.getProviderType().name());
        validateEnum(source.getProductType().name());
        validateIdentity(source.getEnvironment(), ENVIRONMENT_MAX_LENGTH, true);
        validateIdentity(source.getRegionId(), REGION_MAX_LENGTH, true);
        validateIdentity(source.getRegistrationAlias(), COORDINATE_MAX_LENGTH, true);
        validateOptionalIdentity(source.getInstanceName(), COORDINATE_MAX_LENGTH);
        switch (source.getProviderType()) {
            case ALIYUN:
            case TENCENT:
                validateIdentity(source.getInstanceId(), COORDINATE_MAX_LENGTH, true);
                break;
            case NACOS:
                validateIdentity(source.getInstanceId(), COORDINATE_MAX_LENGTH, true);
                validateOptionalIdentity(source.getClusterAlias(), COORDINATE_MAX_LENGTH);
                validateIdentity(source.getNamespaceId(), COORDINATE_MAX_LENGTH, true);
                validateNamespaceName(source.getNamespaceName(), null);
                validateExactNacosCoordinate(source.getGroup());
                validateExactNacosCoordinate(source.getDataId());
                break;
            case SELF_HOSTED:
                validateIdentity(source.getInstanceId(), COORDINATE_MAX_LENGTH, true);
                validateIdentity(source.getClusterAlias(), COORDINATE_MAX_LENGTH, true);
                break;
            default:
                throw invalidRequest();
        }
    }

    public void validateResource(ScannedInfrastructureResource resource) {
        if (resource == null || resource.getResourceType() == null) {
            throw invalidRequest();
        }
        validateEnum(resource.getResourceType().name());
        validateIdentity(resource.getResourceName(), RESOURCE_NAME_MAX_LENGTH, true);
        validateOptionalIdentity(resource.getParentPath(), PARENT_PATH_MAX_LENGTH);
    }

    public void validateLogicalMetadata(ScannedInfrastructureResource resource) {
        validateResource(resource);
        validateLogicalIdentity(
                null, resource.getResourceType(), resource.getParentPath(),
                resource.getLogicalResourceName());
        if (resource.getShardPattern() == null) {
            throw invalidRequest();
        }
        if (resource.getShardPattern() == InfrastructureShardPattern.PHYSICAL_ONLY) {
            if (!resource.getResourceName().equals(resource.getLogicalResourceName())) {
                throw invalidRequest();
            }
        } else if (!shardPatternCarrier(resource.getResourceType())
                || resource.getResourceName().equals(resource.getLogicalResourceName())) {
            throw invalidRequest();
        }
        if (resource.getStructureFingerprint() != null
                && !resource.getStructureFingerprint().matches("[0-9a-f]{64}")) {
            throw invalidRequest();
        }
        if (resource.getResourceType() != InfrastructureResourceType.TABLE
                && resource.getStructureFingerprint() != null) {
            throw invalidRequest();
        }
    }

    /**
     * 允许携带非物理分片形态的资源类型（2026-09-24 扩至 TOPIC/CONSUMER_GROUP）：
     * topic 与消费组同样存在 `_YYYY_MM` 月度、数字槽位等分片命名族
     * （bond_price_mix_trade_flow_2018_08 ~ _2023_08 实测 1877 行/71 族），
     * 扫描桶确认后的成员与 TABLE 同待遇；其余中间件类型维持物理形态硬约束。
     */
    private static boolean shardPatternCarrier(InfrastructureResourceType resourceType) {
        return resourceType == InfrastructureResourceType.TABLE
                || resourceType == InfrastructureResourceType.TOPIC
                || resourceType == InfrastructureResourceType.CONSUMER_GROUP;
    }

    public void validateLogicalIdentity(
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            String parentPath,
            String logicalResourceName) {
        if (resourceType == null) {
            throw invalidRequest();
        }
        if (productType != null) {
            validateEnum(productType.name());
        }
        validateEnum(resourceType.name());
        validateIdentity(logicalResourceName, RESOURCE_NAME_MAX_LENGTH, true);
        validateOptionalIdentity(parentPath, PARENT_PATH_MAX_LENGTH);
    }

    public String validateNamespaceName(String registeredName, String discoveredName) {
        String registered = normalizeDisplayName(registeredName);
        if (!blank(discoveredName)) {
            String discovered = normalizeDisplayName(discoveredName);
            if (!registered.equals(discovered)) {
                throw invalidRequest();
            }
        }
        return registered;
    }

    public void validateCatalogRegistrations(InfrastructureModuleProperties.ResourceCatalog catalog) {
        validateCatalogRegistrations(catalog, false);
    }

    /**
     * Validates the current catalog registrations.
     *
     * <p>When {@code allowProduction} is false a production Nacos registration is treated as
     * inert rather than as a fatal catalog error. Failing the whole catalog would drop the
     * dev/qa/uat locations as collateral damage, which hides working environments instead of
     * hiding production.</p>
     */
    public void validateCatalogRegistrations(
            InfrastructureModuleProperties.ResourceCatalog catalog, boolean allowProduction) {
        if (catalog == null) {
            throw registrationInvalid();
        }
        Set<String> regions = new HashSet<>();
        if (catalog.getAliyunRegions() != null) {
            for (String region : catalog.getAliyunRegions()) {
                if (!regions.add(canonicalIdentity(region, REGION_MAX_LENGTH, true))) {
                    throw registrationInvalid();
                }
            }
        }
        Set<String> stableIdentities = new HashSet<>();
        Set<String> aliyunAliases = new HashSet<>();
        if (catalog.getAliyunSources() != null) {
            for (Map.Entry<String, AliyunCatalogSourceRegistration> entry
                    : catalog.getAliyunSources().entrySet()) {
                if (entry.getValue() == null) {
                    throw registrationInvalid();
                }
                if (entry.getValue().isEnabled()) {
                    if (!aliyunAliases.add(validateAlias(entry.getKey()))) {
                        throw registrationInvalid();
                    }
                    validateAliyunRegistration(entry.getValue(), regions, stableIdentities);
                }
            }
        }
        Set<String> tencentAliases = new HashSet<>();
        if (catalog.getTencentSources() != null) {
            for (Map.Entry<String, AliyunCatalogSourceRegistration> entry
                    : catalog.getTencentSources().entrySet()) {
                if (entry.getValue() == null) {
                    throw registrationInvalid();
                }
                if (entry.getValue().isEnabled()) {
                    if (!tencentAliases.add(validateAlias(entry.getKey()))) {
                        throw registrationInvalid();
                    }
                    validateTencentRegistration(entry.getValue(), stableIdentities);
                }
            }
        }
        Set<String> nacosAliases = new HashSet<>();
        if (catalog.getNacosSources() != null) {
            for (Map.Entry<String, NacosCatalogSourceRegistration> entry
                    : catalog.getNacosSources().entrySet()) {
                if (entry.getValue() == null) {
                    throw registrationInvalid();
                }
                if (entry.getValue().isEnabled()) {
                    if (!allowProduction && "prod".equals(canonicalEnvironment(
                            entry.getValue().getEnvironment()))) {
                        continue;
                    }
                    if (!nacosAliases.add(validateAlias(entry.getKey()))) {
                        throw registrationInvalid();
                    }
                    validateNacosRegistration(
                            entry.getKey(), entry.getValue(), allowProduction);
                    registerNacosStableIdentities(entry.getValue(), stableIdentities);
                }
            }
        }
    }

    public void validateNacosRegistration(String alias, NacosCatalogSourceRegistration registration) {
        validateNacosRegistration(alias, registration, false);
    }

    /**
     * Validates a single Nacos registration.
     *
     * <p>{@code allowProduction} is only ever true on the read-only observation path, which is
     * itself gated by {@code production-observation-enabled}. Every other caller keeps the
     * unconditional production ban.</p>
     */
    public void validateNacosRegistration(
            String alias,
            NacosCatalogSourceRegistration registration,
            boolean allowProduction) {
        validateAlias(alias);
        if (registration == null || !registration.isEnabled()
                || (!allowProduction && "prod".equals(
                canonicalEnvironment(registration.getEnvironment())))) {
            throw registrationInvalid();
        }
        validateEnvironment(registration.getEnvironment());
        canonicalIdentity(registration.getRegionId(), REGION_MAX_LENGTH, true);
        canonicalIdentity(registration.getMseInstanceId(), COORDINATE_MAX_LENGTH, true);
        canonicalIdentity(registration.getNamespaceId(), COORDINATE_MAX_LENGTH, true);
        validateNamespaceName(registration.getNamespaceName(), null);
        if (registration.getAllowedProducts() == null || registration.getAllowedProducts().isEmpty()) {
            throw registrationInvalid();
        }
        for (InfrastructureProductType product : registration.getAllowedProducts()) {
            if (product == null) {
                throw registrationInvalid();
            }
            validateEnum(product.name());
        }
        if (registration.getAllowedGroupDataIds() == null
                || registration.getAllowedGroupDataIds().isEmpty()) {
            throw registrationInvalid();
        }
        Set<String> canonicalGroups = new HashSet<>();
        for (Map.Entry<String, Set<String>> entry : registration.getAllowedGroupDataIds().entrySet()) {
            String canonicalGroup = canonicalExactNacosCoordinate(entry.getKey());
            if (!canonicalGroups.add(canonicalGroup)) {
                throw registrationInvalid();
            }
            if (entry.getValue() == null || entry.getValue().isEmpty()) {
                throw registrationInvalid();
            }
            Set<String> canonicalDataIds = new HashSet<>();
            for (String dataId : entry.getValue()) {
                if (!canonicalDataIds.add(canonicalExactNacosCoordinate(dataId))) {
                    throw registrationInvalid();
                }
            }
        }
    }

    public void validateSelfHostedRegistration(
            String alias, SelfHostedRocketMqClusterRegistration registration) {
        validateAlias(alias);
        if (registration == null || !registration.isEnabled()) {
            throw registrationInvalid();
        }
        validateEnvironment(registration.getEnvironment());
        validateIdentity(registration.getRegionId(), REGION_MAX_LENGTH, true);
        validateIdentity(registration.getInstanceId(), COORDINATE_MAX_LENGTH, true);
        validateHttpsUri(registration.getBaseUri());
    }

    public void validateSelfHostedRegistrations(
            Map<String, SelfHostedRocketMqClusterRegistration> registrations) {
        if (registrations == null) {
            throw registrationInvalid();
        }
        Set<String> aliases = new HashSet<>();
        Set<String> providerIdentities = new HashSet<>();
        for (Map.Entry<String, SelfHostedRocketMqClusterRegistration> entry : registrations.entrySet()) {
            if (entry.getValue() == null) {
                throw registrationInvalid();
            }
            if (!entry.getValue().isEnabled()) {
                continue;
            }
            String alias = validateAlias(entry.getKey());
            if (!aliases.add(alias)) {
                throw registrationInvalid();
            }
            validateSelfHostedRegistration(entry.getKey(), entry.getValue());
            String identity = tupleKey(
                    "SELF_HOSTED",
                    validateEnvironment(entry.getValue().getEnvironment()),
                    canonicalIdentity(entry.getValue().getRegionId(), REGION_MAX_LENGTH, true),
                    canonicalIdentity(entry.getValue().getInstanceId(), COORDINATE_MAX_LENGTH, true));
            if (!providerIdentities.add(identity)) {
                throw registrationInvalid();
            }
        }
    }

    public boolean matchesNacosLocation(
            String alias,
            NacosCatalogSourceRegistration registration,
            InfrastructureAllowedLocation location) {
        if (location == null || location.getProviderType() != InfrastructureProviderType.NACOS) {
            return false;
        }
        try {
            if (!canonicalAlias(alias).equals(canonicalIdentity(
                    location.getRegistrationAlias(), COORDINATE_MAX_LENGTH, true))) {
                return false;
            }
            validateNacosRegistration(alias, registration);
            return canonicalEnvironment(registration.getEnvironment()).equals(
                            canonicalIdentity(location.getEnvironment(), ENVIRONMENT_MAX_LENGTH, true))
                    && canonicalIdentity(registration.getRegionId(), REGION_MAX_LENGTH, true).equals(
                            canonicalIdentity(location.getRegionId(), REGION_MAX_LENGTH, true))
                    && registration.getAllowedProducts().contains(location.getProductType())
                    && canonicalIdentity(registration.getMseInstanceId(), COORDINATE_MAX_LENGTH, true).equals(
                            canonicalIdentity(location.getInstanceId(), COORDINATE_MAX_LENGTH, true))
                    && canonicalIdentity(registration.getNamespaceId(), COORDINATE_MAX_LENGTH, true).equals(
                            canonicalIdentity(location.getNamespaceId(), COORDINATE_MAX_LENGTH, true))
                    && validateNamespaceName(registration.getNamespaceName(), location.getNamespaceName()).equals(
                            normalizeDisplayName(location.getNamespaceName()))
                    && allowedDataId(registration, location.getGroup(), location.getDataId());
        } catch (InfrastructureCatalogException exception) {
            return false;
        }
    }

    private static void validateAliyunRegistration(
            AliyunCatalogSourceRegistration registration,
            Set<String> regions,
            Set<String> stableIdentities) {
        String environment = validateEnvironment(registration.getEnvironment());
        String region = canonicalIdentity(registration.getRegionId(), REGION_MAX_LENGTH, true);
        if (!regions.contains(region)) {
            throw registrationInvalid();
        }
        if (registration.getProductType() == null) {
            throw registrationInvalid();
        }
        validateEnum(registration.getProductType().name());
        // 2026-11-28：instanceIds 可为空 = **纳管该产品全部实例**（云 API 枚举到什么就是什么）。
        // 此前强制非空，导致新开实例永远不会被盘点来源发现，必须人工改配置才能纳入。
        // 非空时仍按白名单精确纳管（既有语义不变）。
        if (registration.getInstanceIds() != null) {
            for (String instanceId : registration.getInstanceIds()) {
                if (!stableIdentities.add(tupleKey(
                        "ALIYUN", environment, region, registration.getProductType().name(),
                        canonicalIdentity(instanceId, COORDINATE_MAX_LENGTH, true)))) {
                    throw registrationInvalid();
                }
            }
        }
    }

    /**
     * 2026-11-30：腾讯云来源登记校验。region 不要求属于 aliyun-regions（腾讯 region
     * 是 ap-* 形态），只做 canonical 非空校验；空 instance-ids = 全部实例。
     */
    private static void validateTencentRegistration(
            AliyunCatalogSourceRegistration registration,
            Set<String> stableIdentities) {
        String environment = validateEnvironment(registration.getEnvironment());
        String region = canonicalIdentity(registration.getRegionId(), REGION_MAX_LENGTH, true);
        if (registration.getProductType() == null) {
            throw registrationInvalid();
        }
        validateEnum(registration.getProductType().name());
        if (registration.getInstanceIds() != null) {
            for (String instanceId : registration.getInstanceIds()) {
                if (!stableIdentities.add(tupleKey(
                        "TENCENT", environment, region, registration.getProductType().name(),
                        canonicalIdentity(instanceId, COORDINATE_MAX_LENGTH, true)))) {
                    throw registrationInvalid();
                }
            }
        }
    }

    private static String validateAlias(String alias) {
        return canonicalIdentity(alias, COORDINATE_MAX_LENGTH, true);
    }

    private static String validateEnvironment(String environment) {
        validateIdentity(environment, ENVIRONMENT_MAX_LENGTH, true);
        String canonical = canonicalEnvironment(environment);
        if (!environment.equals(canonical)
                || (!"dev".equals(canonical) && !"qa".equals(canonical)
                && !"uat".equals(canonical) && !"prod".equals(canonical))) {
            throw registrationInvalid();
        }
        return canonical;
    }

    private static void registerNacosStableIdentities(
            NacosCatalogSourceRegistration registration, Set<String> stableIdentities) {
        String environment = validateEnvironment(registration.getEnvironment());
        String region = canonicalIdentity(registration.getRegionId(), REGION_MAX_LENGTH, true);
        String instance = canonicalIdentity(registration.getMseInstanceId(), COORDINATE_MAX_LENGTH, true);
        String namespace = canonicalIdentity(registration.getNamespaceId(), COORDINATE_MAX_LENGTH, true);
        for (InfrastructureProductType product : registration.getAllowedProducts()) {
            for (Map.Entry<String, Set<String>> entry : registration.getAllowedGroupDataIds().entrySet()) {
                for (String dataId : entry.getValue()) {
                    String identity = tupleKey(
                            "NACOS", environment, region, instance, namespace, product.name(),
                            canonicalExactNacosCoordinate(entry.getKey()),
                            canonicalExactNacosCoordinate(dataId));
                    if (!stableIdentities.add(identity)) {
                        throw registrationInvalid();
                    }
                }
            }
        }
    }

    private static String canonicalEnvironment(String environment) {
        return environment == null ? "" : canonical(environment);
    }

    private static void validateHttpsUri(String value) {
        if (value == null) {
            throw registrationInvalid();
        }
        String normalized = normalize(value);
        if (normalized.isEmpty() || normalized.length() > COORDINATE_MAX_LENGTH
                || InfrastructureSafeText.hasIsoControl(normalized)
                || InfrastructureSafeText.hasUserInfo(normalized)) {
            throw registrationInvalid();
        }
        try {
            URI uri = new URI(normalized);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
                throw registrationInvalid();
            }
        } catch (URISyntaxException exception) {
            throw registrationInvalid();
        }
    }

    private static boolean allowedDataId(
            NacosCatalogSourceRegistration registration, String group, String dataId) {
        if (group == null || dataId == null || registration.getAllowedGroupDataIds() == null) {
            return false;
        }
        String canonicalGroup = canonicalExactNacosCoordinate(group);
        String canonicalDataId = canonicalExactNacosCoordinate(dataId);
        for (Map.Entry<String, Set<String>> entry : registration.getAllowedGroupDataIds().entrySet()) {
            if (!canonicalGroup.equals(canonicalExactNacosCoordinate(entry.getKey()))) {
                continue;
            }
            for (String allowedDataId : entry.getValue()) {
                if (canonicalDataId.equals(canonicalExactNacosCoordinate(allowedDataId))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String canonicalAlias(String alias) {
        return canonicalIdentity(alias, COORDINATE_MAX_LENGTH, true);
    }

    private static String normalizeDisplayName(String value) {
        return validateIdentity(value, COORDINATE_MAX_LENGTH, true);
    }

    private static void validateEnum(String value) {
        validateIdentity(value, ENUM_MAX_LENGTH, true);
    }

    private static void validateOptionalIdentity(String value, int maxLength) {
        if (value != null && !value.trim().isEmpty()) {
            validateIdentity(value, maxLength, false);
        }
    }

    private static String validateIdentity(String value, int maxLength, boolean required) {
        if (value == null) {
            throw invalidRequest();
        }
        String normalized = normalize(value);
        if ((required && normalized.isEmpty()) || normalized.length() > maxLength
                || InfrastructureSafeText.hasIsoControl(normalized)
                || InfrastructureSafeText.isUrl(normalized)
                || InfrastructureSafeText.hasUserInfo(normalized)
                || InfrastructureSafeText.isCredentialShaped(normalized)) {
            throw invalidRequest();
        }
        return normalized;
    }

    private static String validateExactNacosCoordinate(String value) {
        String normalized = validateIdentity(value, COORDINATE_MAX_LENGTH, true);
        if (normalized.indexOf('*') >= 0 || normalized.indexOf('?') >= 0) {
            throw invalidRequest();
        }
        return normalized;
    }

    private static String canonicalExactNacosCoordinate(String value) {
        return canonical(validateExactNacosCoordinate(value));
    }

    private static String canonicalIdentity(String value, int maxLength, boolean required) {
        return canonical(validateIdentity(value, maxLength, required));
    }

    static String canonical(String value) {
        return normalize(value).toLowerCase(Locale.ROOT);
    }

    private static String tupleKey(String... values) {
        StringBuilder result = new StringBuilder();
        for (String value : values) {
            String component = value == null ? "" : value;
            result.append(component.length()).append(':').append(component).append('|');
        }
        return result.toString();
    }

    static String normalize(String value) {
        return InfrastructureSafeText.normalize(value);
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static InfrastructureCatalogException invalidRequest() {
        return new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INVALID_REQUEST);
    }

    private static InfrastructureCatalogException registrationInvalid() {
        return new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
    }
}

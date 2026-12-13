package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.config.NacosCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.SelfHostedRocketMqClusterRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionPolicy;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCloudEnvironmentResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureRefreshScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceIdentityValidator;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class InfrastructureResourcePolicy {
    private static final Pattern MSE_SERVER_ADDRESS = Pattern.compile(
            "^(mse-[a-z0-9]{8,64})-nacos-ans\\.mse\\.aliyuncs\\.com(?::8848)?$");
    // 2.0.26：补生产命名空间（intl-prd/spider/prd，与 yml aliyun-prod namespace-ids
    // 对齐）。旧白名单缺 prod 段时,生产观测开启会让 ns=prd 校验失败 → 整个 data-plane
    // 注册表被判无效 → 全部 Nacos allowedLocation 消失（prod RABBITMQ 两源
    // SOURCE_DISABLED 的根因;KAFKA/ROCKETMQ 因走 nacos-sources 直连注册而幸免）。
    private static final Pattern DATA_PLANE_NAMESPACE = Pattern.compile(
            "^(dev|qa|uat|intl-qa|qa-spider|prod|prd|intl-prd|spider)$");
    private static final Pattern DATA_PLANE_COORDINATE = Pattern.compile(
            "^[a-z0-9][a-z0-9._-]{0,255}$");
    private static final Set<InfrastructureProductType> NACOS_CONNECTION_PRODUCTS =
            Collections.unmodifiableSet(EnumSet.of(
                    InfrastructureProductType.MYSQL,
                    InfrastructureProductType.POSTGRESQL,
                    InfrastructureProductType.POLARDB_MYSQL,
                    InfrastructureProductType.POLARDB_POSTGRESQL,
                    InfrastructureProductType.KAFKA,
                    InfrastructureProductType.ROCKETMQ,
                    InfrastructureProductType.RABBITMQ,
                    InfrastructureProductType.ELASTICSEARCH,
                    InfrastructureProductType.REDIS,
                    InfrastructureProductType.MILVUS,
                    // 2026-11-29：对象存储（OSS/COS）纳入 Nacos 连接授权面。
                    // 此前该集合恒定 10 项，OSS 六条连接因此**没有任何允许位置**——
                    // 扫描器装配了也永远不会被派发（/options.productTypes 只回 10 项，
                    // /sources 无 OSS 源），表现为「资源恒 null」。可达性由端点探针验证，
                    // 资源层只产 INSTANCE（桶）。
                    InfrastructureProductType.OSS,
                    // 2026-11-29：Oracle / SQL Server 迁入枚举后必须同时进授权面——
                    // 否则与 OSS 事故同型：连接在目录里可见，却没有任何允许位置，扫描器永不派发。
                    InfrastructureProductType.ORACLE,
                    InfrastructureProductType.SQLSERVER));

    private final InfrastructureModuleProperties properties;
    private final InfrastructureSelfHostedRocketMqProperties selfHostedProperties;
    private final InfrastructureSelfHostedRocketMqCredentialGuard selfHostedCredentialGuard;
    private final InfrastructureResourceIdentityValidator identityValidator =
            new InfrastructureResourceIdentityValidator();

    public InfrastructureResourcePolicy(
            InfrastructureModuleProperties properties,
            InfrastructureSelfHostedRocketMqProperties selfHostedProperties,
            InfrastructureSelfHostedRocketMqCredentialGuard selfHostedCredentialGuard) {
        this.properties = properties;
        this.selfHostedProperties = selfHostedProperties;
        this.selfHostedCredentialGuard = selfHostedCredentialGuard;
    }

    public void requireCatalogEnabled() {
        if (properties == null || properties.getResourceCatalog() == null
                || !properties.getResourceCatalog().isEnabled()) {
            throw error(InfrastructureCatalogErrorCode.CATALOG_NOT_READY);
        }
    }

    public void requireNacosEnvironment(String environment) {
        requireCatalogEnabled();
        String canonical = requireEnvironment(environment);
        if ("prod".equals(canonical)) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        }
    }

    /**
     * Accepts production Nacos only while the read-only observation switch is on.
     *
     * <p>Anything else delegates to {@link #requireNacosEnvironment(String)} so the
     * dev/qa/uat rules and the rejection error code stay byte-identical.</p>
     */
    public void requireNacosObservationEnvironment(String environment) {
        requireCatalogEnabled();
        String canonical = requireEnvironment(environment);
        if (!"prod".equals(canonical) || !catalog().isProductionObservationEnabled()) {
            requireNacosEnvironment(canonical);
        }
    }

    /**
     * Read-only probe for callers that must decide whether production stays in scope.
     *
     * <p>Deliberately does not call {@link #requireCatalogEnabled()}: throwing here would make a
     * disabled catalog surface {@code CATALOG_NOT_READY} earlier than before, changing the error
     * code of an existing rejection path. The catalog gate still applies on every real action.</p>
     */
    public boolean productionObservationEnabled() {
        return properties != null && properties.getResourceCatalog() != null
                && properties.getResourceCatalog().isProductionObservationEnabled();
    }

    public void requireCloudScope(
            String environment, InfrastructureProductType productType) {
        requireCatalogEnabled();
        String canonical = requireEnvironment(environment);
        requireProduct(productType);
        if ("prod".equals(canonical)
                && (!catalog().isProductionEnabled()
                || !containsProduct(catalog().getProductionProducts(), productType))) {
            throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
        }
    }

    public void requireProductionAccess(boolean hasView, boolean hasConfig) {
        if (!hasView || !hasConfig) {
            throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
        }
    }

    public void requireLiveSearchEnvironment(String environment) {
        requireCatalogEnabled();
        if ("prod".equals(requireEnvironment(environment))) {
            throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
        }
    }

    public void requireProductionAction(
            String environment,
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            InfrastructureCatalogAction action,
            InfrastructureAccessScope access) {
        requireCatalogEnabled();
        String canonical = requireEnvironment(environment);
        requireProduct(productType);
        requireResourceType(resourceType);
        requireAction(action);
        if (!supports(productType, resourceType)) {
            throw error(InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE);
        }
        if (!"prod".equals(canonical)) {
            return;
        }
        if (access == null) {
            throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
        }
        if (observeOnlyAction(action) && productionObservationAllowed(productType)) {
            if (!access.isViewAllowed()) {
                throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
            }
            return;
        }
        requireProductionAccess(access.isViewAllowed(), access.isConfigAllowed());
        if (action == InfrastructureCatalogAction.LIVE_SEARCH
                || !catalog().isProductionEnabled()
                || !containsProduct(catalog().getProductionProducts(), productType)) {
            throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
        }
        if ((resourceType != InfrastructureResourceType.INSTANCE
                || action == InfrastructureCatalogAction.DEEP_SCAN)
                && !containsProduct(
                catalog().getProductionDeepScanProducts(), productType)) {
            throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
        }
    }

    public void requireProductionLocation(
            InfrastructureResourceCatalog location,
            InfrastructureCatalogAction action,
            InfrastructureAccessScope access) {
        requireCatalogEnabled();
        if (location == null || location.getProviderType() == null
                || location.getProductType() == null
                || location.getResourceType() == null) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        }
        if (location.getActive() != null && !location.getActive()) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        requireActionAccess(action, access);
        if (location.getProviderType() == InfrastructureProviderType.NACOS) {
            if (observeOnlyAction(action)) {
                requireNacosObservationEnvironment(location.getEnvironment());
            } else {
                requireNacosEnvironment(location.getEnvironment());
            }
        } else {
            requireEnvironment(location.getEnvironment());
        }
        if (!supports(location.getProviderType(),
                location.getProductType(), location.getResourceType())) {
            throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
        }
        if (action == InfrastructureCatalogAction.LIVE_SEARCH) {
            requireLiveSearchEnvironment(location.getEnvironment());
        }
        requireProductionAction(
                location.getEnvironment(), location.getProductType(),
                location.getResourceType(), action, access);

        InfrastructureAllowedLocation requested = allowedLocation(location);
        boolean matched = false;
        for (InfrastructureAllowedLocation registered : registeredLocations()) {
            if (sameLocation(registered, requested)) {
                matched = true;
                break;
            }
        }
        if (!matched) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
    }

    /** 宿主控制台基地址（Nacos 解析资源的详情自链接用；空=不提供链接）。 */
    public String consoleBaseUrl() {
        return properties == null ? "" : properties.getConsoleBaseUrl();
    }

    public List<InfrastructureAllowedLocation> registeredLocations() {
        requireCatalogEnabled();
        Map<String, InfrastructureAllowedLocation> result = new LinkedHashMap<>();
        addAliyunLocations(result);
        addTencentLocations(result);
        addNacosLocations(result);
        addNacosDataPlaneLocations(result);
        addSelfHostedLocations(result);
        return Collections.unmodifiableList(new ArrayList<>(result.values()));
    }

    public List<InfrastructureAllowedLocation> allowedCatalogScope(
            InfrastructureAccessScope access,
            InfrastructureCatalogAction action,
            Set<InfrastructureResourceType> requestedResourceTypes) {
        requireCatalogEnabled();
        Set<InfrastructureResourceType> resourceTypes =
                requireResourceTypes(requestedResourceTypes);
        requireActionAccess(action, access);

        List<InfrastructureAllowedLocation> allowed = new ArrayList<>();
        for (InfrastructureAllowedLocation location : registeredLocations()) {
            if (!supportsAny(location.getProviderType(),
                    location.getProductType(), resourceTypes)) {
                continue;
            }
            Set<InfrastructureResourceType> allowedTypes = new LinkedHashSet<>();
            for (InfrastructureResourceType resourceType : resourceTypes) {
                if (!supports(location.getProviderType(),
                        location.getProductType(), resourceType)) {
                    continue;
                }
                try {
                    if (action == InfrastructureCatalogAction.LIVE_SEARCH) {
                        requireLiveSearchEnvironment(location.getEnvironment());
                    }
                    requireProductionAction(
                            location.getEnvironment(), location.getProductType(),
                            resourceType, action, access);
                    allowedTypes.add(resourceType);
                } catch (InfrastructureCatalogException exception) {
                    if (exception.getErrorCode() != InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN
                            && exception.getErrorCode()
                            != InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID) {
                        throw exception;
                    }
                }
            }
            if (!allowedTypes.isEmpty()) {
                allowed.add(scopedLocation(location, allowedTypes));
            }
        }
        return Collections.unmodifiableList(allowed);
    }

    private static InfrastructureAllowedLocation scopedLocation(
            InfrastructureAllowedLocation location,
            Set<InfrastructureResourceType> allowedResourceTypes) {
        return InfrastructureAllowedLocation.builder()
                .providerType(location.getProviderType())
                .environment(location.getEnvironment())
                .regionId(location.getRegionId())
                .productType(location.getProductType())
                .registrationAlias(location.getRegistrationAlias())
                .instanceId(location.getInstanceId())
                .namespaceId(location.getNamespaceId())
                .namespaceName(location.getNamespaceName())
                .group(location.getGroup())
                .dataId(location.getDataId())
                .connectionDataIds(location.isConnectionDataIds())
                .allowedResourceTypes(Collections.unmodifiableSet(
                        new LinkedHashSet<>(allowedResourceTypes)))
                .build();
    }

    public void requireScheduledScan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes) {
        requireCatalogEnabled();
        Set<InfrastructureResourceType> resourceTypes =
                requireResourceTypes(requestedResourceTypes);
        if (source == null || source.getProviderType() == null
                || source.getProductType() == null) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        }
        String environment = requireEnvironment(source.getEnvironment());
        if (source.getProviderType() == InfrastructureProviderType.NACOS) {
            requireNacosObservationEnvironment(environment);
        }
        for (InfrastructureResourceType resourceType : resourceTypes) {
            if (!supports(source.getProviderType(),
                    source.getProductType(), resourceType)) {
                throw error(InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE);
            }
        }

        if (source.getProviderType() == InfrastructureProviderType.NACOS
                && !nacosLocatorMatchesSource(source)) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }

        InfrastructureAllowedLocation requested = allowedLocation(source);
        if (source.getProviderType() == InfrastructureProviderType.SELF_HOSTED
                && !same(source.getClusterAlias(), source.getRegistrationAlias())) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        boolean matched = false;
        for (InfrastructureAllowedLocation registered : registeredLocations()) {
            if (sameLocation(registered, requested)) {
                matched = true;
                break;
            }
        }
        if (!matched) {
            System.err.println(String.format(
                    "[SCHEDULED-NO-MATCH] prod=%s env=%s region=%s alias=%s inst=%s "
                            + "nsId=%s nsName=%s group=%s dataId=%s connIds=%s regCount=%d",
                    requested.getProductType(), requested.getEnvironment(),
                    requested.getRegionId(), requested.getRegistrationAlias(),
                    requested.getInstanceId(), requested.getNamespaceId(),
                    requested.getNamespaceName(), requested.getGroup(),
                    requested.getDataId(), requested.isConnectionDataIds(),
                    registeredLocations().size()));
            throw error(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }

        if ("prod".equals(environment)) {
            boolean observation = productionObservationAllowed(source.getProductType());
            if (!observation
                    && (!catalog().isProductionEnabled()
                    || !containsProduct(catalog().getProductionProducts(),
                    source.getProductType()))) {
                throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
            }
            // Observation must cover the deeper types too, otherwise production would only
            // ever hold instance rows and no table would be searchable.
            if (!observation && containsNonInstance(resourceTypes)
                    && !containsProduct(catalog().getProductionDeepScanProducts(),
                    source.getProductType())) {
                throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
            }
        }
    }

    public List<InfrastructureAllowedLocation> requireRefreshScope(
            InfrastructureRefreshScope scope, InfrastructureAccessScope access) {
        requireCatalogEnabled();
        if (scope == null || scope.getProviderType() == null
                || scope.getProductType() == null
                || scope.getRegistrationAlias() == null
                || scope.getRegistrationAlias().trim().isEmpty()
                || !scope.getRegistrationAlias().equals(
                canonical(scope.getRegistrationAlias()))) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        }
        String environment = requireEnvironment(scope.getEnvironment());
        if (scope.getProviderType() == InfrastructureProviderType.NACOS) {
            // 2.0.10 修正：定向刷新走观察版环境校验——与调度器路径（productionObservationAllowed
            // 放行 prod nacos）语义一致。此前误用严格版 requireNacosEnvironment（无条件禁 prod），
            // 导致「观察模式开启 + production-enabled 全开」下手动刷新 prod 源仍被
            // SOURCE_REGISTRATION_INVALID 拒绝（实测 2026-08-21：NACOS/prod/aliyun-prod 与
            // options 注册清单逐字段一致仍被拒；ALIYUN 枚举又过不了 388 行的位置匹配——
            // 两个校验器 provider 期望相反的表象即源于此）。
            requireNacosObservationEnvironment(environment);
        }
        Set<InfrastructureResourceType> resourceTypes =
                requireResourceTypes(scope.getRequestedResourceTypes());
        for (InfrastructureResourceType resourceType : resourceTypes) {
            if (!supports(scope.getProviderType(),
                    scope.getProductType(), resourceType)) {
                throw error(InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE);
            }
        }
        List<InfrastructureAllowedLocation> visible = allowedCatalogScope(
                access, InfrastructureCatalogAction.REFRESH, resourceTypes);

        List<InfrastructureAllowedLocation> result = new ArrayList<>();
        for (InfrastructureAllowedLocation location : visible) {
            if (location.getProviderType() == scope.getProviderType()
                    && location.getProductType() == scope.getProductType()
                    && environment.equals(location.getEnvironment())
                    && scope.getRegistrationAlias().equals(
                    location.getRegistrationAlias())) {
                result.add(location);
            }
        }
        if (result.isEmpty()) {
            // 2026-11-28：这是 /refresh 报 SOURCE_DISABLED 的**真正首个抛点**（前面两轮改的是
            // 下游分支，永远走不到）。按 scope 过滤后为空，通常意味着「该 provider/product/alias/
            // environment 未登记」，或登记了但当前角色看不到——两者处置完全不同，必须说清。
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                    "该范围没有可刷新的已登记来源（provider=" + scope.getProviderType()
                            + ", product=" + scope.getProductType()
                            + ", alias=" + scope.getRegistrationAlias()
                            + ", environment=" + environment
                            + "）；请在资源目录登记该来源，或确认当前角色可见该范围");
        }
        return Collections.unmodifiableList(result);
    }

    private void addAliyunLocations(Map<String, InfrastructureAllowedLocation> result) {
        InfrastructureModuleProperties.ResourceCatalog catalog = catalog();
        if (catalog.getAliyunSources() == null || !validAliyunRegistrations(catalog)) {
            return;
        }
        for (Map.Entry<String, AliyunCatalogSourceRegistration> entry
                : catalog.getAliyunSources().entrySet()) {
            AliyunCatalogSourceRegistration registration = entry.getValue();
            if (registration == null || !registration.isEnabled()) {
                continue;
            }
            try {
                InfrastructureModuleProperties.ResourceCatalog single =
                        new InfrastructureModuleProperties.ResourceCatalog();
                single.setAliyunRegions(catalog.getAliyunRegions());
                single.setAliyunSources(Collections.singletonMap(
                        entry.getKey(), registration));
                identityValidator.validateCatalogRegistrations(single);
                // 2026-11-29 2.0.373：instance-ids: [] 在发现侧表示「纳管该产品全部实例」，
                // 授权侧此前循环空列表 = 0 个坐标 —— 云来源全部 SOURCE_DISABLED，
                // 云 RocketMQ5 的 INSTANCE/TOPIC/CONSUMER_GROUP 永远不入目录（产线实证）。
                // 空列表落成一条「实例通配」坐标（instanceId=null，仅 ALIYUN 生效）。
                java.util.List<String> instanceIds = registration.getInstanceIds() == null
                        ? java.util.Collections.<String>emptyList()
                        : new java.util.ArrayList<>(registration.getInstanceIds());
                String accountEnv = requireEnvironment(registration.getEnvironment());
                String regionId = canonical(registration.getRegionId());
                String alias = canonical(entry.getKey());
                if (instanceIds.isEmpty()) {
                    // 多环境企业主云账号（prod + 空 instanceIds）同时托管 dev/qa/uat/prod 实例：
                    // 产出 4 个规范环境的实例通配坐标，prod 条目仍 100% 受生产观测/权限红线约束。
                    if (InfrastructureCloudEnvironmentResolver.isMultiEnvironmentCloudAccount(
                            accountEnv, instanceIds)) {
                        for (String targetEnv : InfrastructureCloudEnvironmentResolver.CANONICAL_CATALOG_ENVIRONMENTS) {
                            put(result, InfrastructureAllowedLocation.builder()
                                    .providerType(InfrastructureProviderType.ALIYUN)
                                    .environment(targetEnv)
                                    .regionId(regionId)
                                    .productType(registration.getProductType())
                                    .registrationAlias(alias)
                                    .instanceId(null)
                                    .build());
                        }
                    } else {
                        put(result, InfrastructureAllowedLocation.builder()
                                .providerType(InfrastructureProviderType.ALIYUN)
                                .environment(accountEnv)
                                .regionId(regionId)
                                .productType(registration.getProductType())
                                .registrationAlias(alias)
                                .instanceId(null)
                                .build());
                    }
                    continue;
                }
                for (String instanceId : instanceIds) {
                    put(result, InfrastructureAllowedLocation.builder()
                            .providerType(InfrastructureProviderType.ALIYUN)
                            .environment(accountEnv)
                            .regionId(regionId)
                            .productType(registration.getProductType())
                            .registrationAlias(alias)
                            .instanceId(canonical(instanceId))
                            .build());
                }
            } catch (InfrastructureCatalogException exception) {
                // Invalid current registrations are inert.
            }
        }
    }

    /** 2026-11-30：腾讯云来源登记（与 aliyun-sources 同形态；空 instance-ids = 全部实例）。 */
    private void addTencentLocations(Map<String, InfrastructureAllowedLocation> result) {
        InfrastructureModuleProperties.ResourceCatalog catalog = catalog();
        if (catalog.getTencentSources() == null || !validTencentRegistrations(catalog)) {
            return;
        }
        for (Map.Entry<String, AliyunCatalogSourceRegistration> entry
                : catalog.getTencentSources().entrySet()) {
            AliyunCatalogSourceRegistration registration = entry.getValue();
            if (registration == null || !registration.isEnabled()) {
                continue;
            }
            try {
                InfrastructureModuleProperties.ResourceCatalog single =
                        new InfrastructureModuleProperties.ResourceCatalog();
                single.setAliyunRegions(catalog.getAliyunRegions());
                single.setTencentSources(Collections.singletonMap(
                        entry.getKey(), registration));
                identityValidator.validateCatalogRegistrations(single);
                java.util.List<String> instanceIds = registration.getInstanceIds() == null
                        ? java.util.Collections.<String>emptyList()
                        : new java.util.ArrayList<>(registration.getInstanceIds());
                String accountEnv = requireEnvironment(registration.getEnvironment());
                String regionId = canonical(registration.getRegionId());
                String alias = canonical(entry.getKey());
                if (instanceIds.isEmpty()) {
                    // 多环境企业主云账号（prod + 空 instanceIds）同时托管 dev/qa/uat/prod 实例：
                    // 产出 4 个规范环境的实例通配坐标，prod 条目仍 100% 受生产观测/权限红线约束。
                    if (InfrastructureCloudEnvironmentResolver.isMultiEnvironmentCloudAccount(
                            accountEnv, instanceIds)) {
                        for (String targetEnv : InfrastructureCloudEnvironmentResolver.CANONICAL_CATALOG_ENVIRONMENTS) {
                            put(result, InfrastructureAllowedLocation.builder()
                                    .providerType(InfrastructureProviderType.TENCENT)
                                    .environment(targetEnv)
                                    .regionId(regionId)
                                    .productType(registration.getProductType())
                                    .registrationAlias(alias)
                                    .instanceId(null)
                                    .build());
                        }
                    } else {
                        put(result, InfrastructureAllowedLocation.builder()
                                .providerType(InfrastructureProviderType.TENCENT)
                                .environment(accountEnv)
                                .regionId(regionId)
                                .productType(registration.getProductType())
                                .registrationAlias(alias)
                                .instanceId(null)
                                .build());
                    }
                    continue;
                }
                for (String instanceId : instanceIds) {
                    put(result, InfrastructureAllowedLocation.builder()
                            .providerType(InfrastructureProviderType.TENCENT)
                            .environment(accountEnv)
                            .regionId(regionId)
                            .productType(registration.getProductType())
                            .registrationAlias(alias)
                            .instanceId(canonical(instanceId))
                            .build());
                }
            } catch (InfrastructureCatalogException exception) {
                // Invalid current registrations are inert.
            }
        }
    }

    private void addNacosLocations(Map<String, InfrastructureAllowedLocation> result) {
        Map<String, NacosCatalogSourceRegistration> registrations =
                catalog().getNacosSources();
        if (registrations == null || !validNacosRegistrations(registrations)) {
            return;
        }
        for (Map.Entry<String, NacosCatalogSourceRegistration> entry
                : registrations.entrySet()) {
            NacosCatalogSourceRegistration registration = entry.getValue();
            if (registration == null || !registration.isEnabled()) {
                continue;
            }
            try {
                identityValidator.validateNacosRegistration(
                        entry.getKey(), registration,
                        catalog().isProductionObservationEnabled());
                for (InfrastructureProductType productType
                        : registration.getAllowedProducts()) {
                    for (Map.Entry<String, Set<String>> groupEntry
                            : registration.getAllowedGroupDataIds().entrySet()) {
                        for (String dataId : groupEntry.getValue()) {
                            put(result, InfrastructureAllowedLocation.builder()
                                    .providerType(InfrastructureProviderType.NACOS)
                                    .environment(requireEnvironment(
                                            registration.getEnvironment()))
                                    .regionId(canonical(registration.getRegionId()))
                                    .productType(productType)
                                    .registrationAlias(canonical(entry.getKey()))
                                    .instanceId(canonical(
                                            registration.getMseInstanceId()))
                                    .namespaceId(canonical(
                                            registration.getNamespaceId()))
                                    .namespaceName(display(
                                            registration.getNamespaceName()))
                                    .group(canonical(groupEntry.getKey()))
                                    .dataId(canonical(dataId))
                                    .build());
                        }
                    }
                }
            } catch (InfrastructureCatalogException exception) {
                // Invalid current registrations are inert.
            }
        }
    }

    private void addNacosDataPlaneLocations(
            Map<String, InfrastructureAllowedLocation> result) {
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> registrations =
                properties.getNacosDataPlaneInstances();
        List<String> groups = properties.getGroups();
        if (registrations == null || registrations.isEmpty()
                || groups == null || groups.isEmpty()
                || !validDataPlaneRegistrations(registrations, groups)) {
            return;
        }
        for (Map.Entry<String, InfrastructureModuleProperties.NacosDataPlaneInstance> entry
                : registrations.entrySet()) {
            InfrastructureModuleProperties.NacosDataPlaneInstance registration = entry.getValue();
            if (registration == null || !registration.isEnabled()
                    || !dataPlaneEnvironmentInScope(registration.getEnvironment())) {
                continue;
            }
            String alias = canonical(entry.getKey());
            String environment = requireEnvironment(registration.getEnvironment());
            String region = canonical(registration.getRegionId());
            String instanceId = resolvedDataPlaneInstanceId(registration);
            for (String namespaceId : dataPlaneNamespaceIds(registration)) {
                String namespace = canonical(namespaceId);
                for (String groupValue : groups) {
                    String group = canonical(groupValue);
                    for (InfrastructureProductType productType
                            : NACOS_CONNECTION_PRODUCTS) {
                        put(result, InfrastructureAllowedLocation.builder()
                                .providerType(InfrastructureProviderType.NACOS)
                                .environment(environment)
                                .regionId(region)
                                .productType(productType)
                                .registrationAlias(alias)
                                .instanceId(instanceId)
                                .namespaceId(namespace)
                                .namespaceName(namespace)
                                .group(group)
                                .connectionDataIds(true)
                                .build());
                    }
                }
            }
        }
    }

    private static boolean validDataPlaneRegistrations(
            Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> registrations,
            List<String> groups) {
        Set<String> aliases = new LinkedHashSet<>();
        try {
            for (String group : groups) {
                if (!"*".equals(group) && !validDataPlaneCoordinate(group)) {
                    return false;
                }
            }
            for (Map.Entry<String, InfrastructureModuleProperties.NacosDataPlaneInstance> entry
                    : registrations.entrySet()) {
                InfrastructureModuleProperties.NacosDataPlaneInstance registration = entry.getValue();
                if (registration == null || !registration.isEnabled()
                        || !isNonProductionEnvironment(registration.getEnvironment())) {
                    continue;
                }
                String alias = canonical(entry.getKey());
                String instanceId = resolvedDataPlaneInstanceId(registration);
                if (!aliases.add(alias)
                        || !validDataPlaneCoordinate(alias)
                        || !validDataPlaneCoordinate(registration.getRegionId())
                        || !validDataPlaneCoordinate(instanceId)
                        || blank(registration.getInstanceName())
                        || !registration.getInstanceName().equals(
                        registration.getInstanceName().trim())
                        || (!blank(registration.getInstanceId())
                        && !instanceId.equals(registration.getInstanceId()))
                        || dataPlaneNamespaceIds(registration).isEmpty()) {
                    return false;
                }
                Set<String> namespaces = new LinkedHashSet<>();
                for (String namespaceId : dataPlaneNamespaceIds(registration)) {
                    if (!DATA_PLANE_NAMESPACE.matcher(value(namespaceId)).matches()
                            || !namespaceId.equals(canonical(namespaceId))
                            || !namespaces.add(namespaceId)) {
                        return false;
                    }
                }
            }
            return !aliases.isEmpty();
        } catch (InfrastructureCatalogException exception) {
            return false;
        }
    }

    private static List<String> dataPlaneNamespaceIds(
            InfrastructureModuleProperties.NacosDataPlaneInstance registration) {
        if (registration == null) {
            return Collections.emptyList();
        }
        List<String> configured = registration.getNamespaceIds();
        if (configured != null && !configured.isEmpty()) {
            return configured;
        }
        if (blank(registration.getNamespaceId())
                || !registration.getNamespaceId().equals(
                registration.getNamespaceName())) {
            return Collections.emptyList();
        }
        return Collections.singletonList(registration.getNamespaceId());
    }

    private static String resolvedDataPlaneInstanceId(
            InfrastructureModuleProperties.NacosDataPlaneInstance registration) {
        Matcher matcher = MSE_SERVER_ADDRESS.matcher(
                registration == null ? "" : value(registration.getServerAddress()));
        return matcher.matches() ? matcher.group(1) : "";
    }

    private static boolean validDataPlaneCoordinate(String value) {
        return value != null && value.equals(value.trim())
                && DATA_PLANE_COORDINATE.matcher(value).matches();
    }

    private static boolean isNonProductionEnvironment(String value) {
        return "dev".equals(value) || "qa".equals(value) || "uat".equals(value);
    }

    /**
     * 数据面实例是否纳入资源目录扫描范围：非生产环境始终纳入；生产环境仅在
     * 生产只读观测开启（productionObservationEnabled）时纳入，避免默认扫描生产。
     */
    private boolean dataPlaneEnvironmentInScope(String value) {
        if (isNonProductionEnvironment(value)) {
            return true;
        }
        return "prod".equals(value) && productionObservationEnabled();
    }

    private void addSelfHostedLocations(
            Map<String, InfrastructureAllowedLocation> result) {
        if (selfHostedProperties == null || selfHostedCredentialGuard == null) {
            return;
        }
        try {
            selfHostedCredentialGuard.requireAvailable();
        } catch (InfrastructureCatalogException exception) {
            return;
        }
        Map<String, SelfHostedRocketMqClusterRegistration> registrations =
                selfHostedProperties.getClusters();
        if (registrations == null) {
            return;
        }
        try {
            identityValidator.validateSelfHostedRegistrations(registrations);
        } catch (InfrastructureCatalogException exception) {
            return;
        }
        for (Map.Entry<String, SelfHostedRocketMqClusterRegistration> entry
                : registrations.entrySet()) {
            SelfHostedRocketMqClusterRegistration registration = entry.getValue();
            if (registration == null || !registration.isEnabled()) {
                continue;
            }
            try {
                identityValidator.validateSelfHostedRegistration(
                        entry.getKey(), registration);
                put(result, InfrastructureAllowedLocation.builder()
                        .providerType(InfrastructureProviderType.SELF_HOSTED)
                        .environment(requireEnvironment(registration.getEnvironment()))
                        .regionId(canonical(registration.getRegionId()))
                        .productType(InfrastructureProductType.ROCKETMQ)
                        .registrationAlias(canonical(entry.getKey()))
                        .instanceId(canonical(registration.getInstanceId()))
                        .build());
            } catch (InfrastructureCatalogException exception) {
                // Invalid current registrations are inert.
            }
        }
    }

    private static InfrastructureAllowedLocation allowedLocation(
            InfrastructureResourceCatalog location) {
        return InfrastructureAllowedLocation.builder()
                .providerType(location.getProviderType())
                .environment(canonical(location.getEnvironment()))
                .regionId(canonical(location.getRegionId()))
                .productType(location.getProductType())
                .registrationAlias(canonical(location.getRegistrationAlias()))
                .instanceId(canonical(location.getInstanceId()))
                .namespaceId(canonicalNullable(location.getNamespaceId()))
                .namespaceName(displayNullable(location.getNamespaceName()))
                .group(canonicalNullable(location.getConfigGroup()))
                .dataId(canonicalNullable(location.getDataId()))
                .build();
    }

    private boolean validAliyunRegistrations(
            InfrastructureModuleProperties.ResourceCatalog catalog) {
        try {
            InfrastructureModuleProperties.ResourceCatalog current =
                    new InfrastructureModuleProperties.ResourceCatalog();
            current.setAliyunRegions(catalog.getAliyunRegions());
            current.setAliyunSources(catalog.getAliyunSources());
            identityValidator.validateCatalogRegistrations(current);
            return true;
        } catch (InfrastructureCatalogException exception) {
            return false;
        }
    }

    private boolean validTencentRegistrations(
            InfrastructureModuleProperties.ResourceCatalog catalog) {
        try {
            InfrastructureModuleProperties.ResourceCatalog current =
                    new InfrastructureModuleProperties.ResourceCatalog();
            current.setAliyunRegions(catalog.getAliyunRegions());
            current.setTencentSources(catalog.getTencentSources());
            identityValidator.validateCatalogRegistrations(current);
            return true;
        } catch (InfrastructureCatalogException exception) {
            return false;
        }
    }

    private boolean validNacosRegistrations(
            Map<String, NacosCatalogSourceRegistration> registrations) {
        try {
            InfrastructureModuleProperties.ResourceCatalog current =
                    new InfrastructureModuleProperties.ResourceCatalog();
            current.setNacosSources(registrations);
            identityValidator.validateCatalogRegistrations(
                    current, catalog().isProductionObservationEnabled());
            return true;
        } catch (InfrastructureCatalogException exception) {
            return false;
        }
    }

    private static InfrastructureAllowedLocation allowedLocation(
            InfrastructureSource source) {
        return InfrastructureAllowedLocation.builder()
                .providerType(source.getProviderType())
                .environment(canonical(source.getEnvironment()))
                .regionId(canonical(source.getRegionId()))
                .productType(source.getProductType())
                .registrationAlias(canonical(source.getRegistrationAlias()))
                .instanceId(canonical(source.getInstanceId()))
                .namespaceId(canonicalNullable(source.getNamespaceId()))
                .namespaceName(displayNullable(source.getNamespaceName()))
                .group(canonicalNullable(source.getGroup()))
                .dataId(canonicalNullable(source.getDataId()))
                .build();
    }

    private static boolean nacosLocatorMatchesSource(InfrastructureSource source) {
        if (source.getConnectionLocator() == null) {
            return false;
        }
        try {
            io.github.dengmeiluan.infra.model.SourceLocator locator =
                    source.getConnectionLocator();
            boolean matched = source.getProductType().name().equals(locator.getProductType())
                    && canonical(source.getRegionId()).equals(canonical(locator.getRegionId()))
                    && canonical(source.getInstanceId()).equals(canonical(locator.getInstanceId()))
                    && canonical(source.getNamespaceId()).equals(canonical(locator.getNamespaceId()))
                    && Objects.equals(display(source.getNamespaceName()),
                    display(locator.getNamespace()))
                    && canonical(source.getGroup()).equals(canonical(locator.getGroup()))
                    && canonical(source.getDataId()).equals(canonical(locator.getDataId()));
            if (!matched) {
                System.err.println(String.format(
                        "[LOCATOR-MISMATCH] srcProduct=%s locProduct=%s | "
                                + "srcRegion=%s locRegion=%s | "
                                + "srcInstance=%s locInstance=%s | "
                                + "srcNsId=%s locNsId=%s | "
                                + "srcNsName=%s locNs=%s | "
                                + "srcGroup=%s locGroup=%s | "
                                + "srcDataId=%s locDataId=%s | "
                                + "env=%s alias=%s",
                        source.getProductType(), locator.getProductType(),
                        source.getRegionId(), locator.getRegionId(),
                        source.getInstanceId(), locator.getInstanceId(),
                        source.getNamespaceId(), locator.getNamespaceId(),
                        source.getNamespaceName(), locator.getNamespace(),
                        source.getGroup(), locator.getGroup(),
                        source.getDataId(), locator.getDataId(),
                        source.getEnvironment(), source.getRegistrationAlias()));
            }
            return matched;
        } catch (InfrastructureCatalogException exception) {
            return false;
        }
    }

    private static void put(
            Map<String, InfrastructureAllowedLocation> result,
            InfrastructureAllowedLocation location) {
        result.putIfAbsent(locationKey(location), location);
    }

    /** 2026-11-30：ALIYUN/TENCENT 空 instance-ids 的通配坐标（instanceId=null）。 */
    private static boolean cloudWildcard(InfrastructureAllowedLocation location) {
        return location != null && location.getInstanceId() == null
                && (location.getProviderType() == InfrastructureProviderType.ALIYUN
                || location.getProviderType() == InfrastructureProviderType.TENCENT);
    }

    private static boolean sameLocation(
            InfrastructureAllowedLocation first,
            InfrastructureAllowedLocation second) {
        if (first == null || second == null
                || first.getProviderType() != second.getProviderType()
                || first.getProductType() != second.getProductType()
                || !Objects.equals(first.getEnvironment(), second.getEnvironment())
                || !Objects.equals(first.getRegionId(), second.getRegionId())
                || !Objects.equals(first.getRegistrationAlias(),
                second.getRegistrationAlias())
                // ALIYUN 空 instance-ids 的通配坐标（instanceId=null）匹配任意实例——
                // sameLocation 两侧都可能承载通配（调用点注册坐标/请求坐标顺序不一），
                // 任一侧是 ALIYUN 通配即跳过实例比较。
                || (!(cloudWildcard(first) || cloudWildcard(second))
                        && !Objects.equals(first.getInstanceId(), second.getInstanceId()))
                || !Objects.equals(first.getNamespaceId(), second.getNamespaceId())
                || !Objects.equals(first.getNamespaceName(), second.getNamespaceName())
                || !matchesRegisteredGroup(first, second.getGroup())) {
            return false;
        }
        if (first.isConnectionDataIds()) {
            return first.getProviderType() == InfrastructureProviderType.NACOS
                    && first.getDataId() == null
                    && InfrastructureConnectionPolicy.isConnectionDataId(
                    second.getDataId());
        }
        return !second.isConnectionDataIds()
                && Objects.equals(first.getDataId(), second.getDataId());
    }

    private static boolean matchesRegisteredGroup(
            InfrastructureAllowedLocation registered, String actualGroup) {
        return registered.isConnectionDataIds()
                ? InfrastructureConnectionPolicy.matchesConfiguredGroup(
                registered.getGroup(), actualGroup)
                : Objects.equals(registered.getGroup(), actualGroup);
    }

    private static String locationKey(InfrastructureAllowedLocation location) {
        return String.valueOf(location.getProviderType()) + '\u0000'
                + value(location.getEnvironment()) + '\u0000'
                + value(location.getRegionId()) + '\u0000'
                + String.valueOf(location.getProductType()) + '\u0000'
                + value(location.getRegistrationAlias()) + '\u0000'
                + value(location.getInstanceId()) + '\u0000'
                + value(location.getNamespaceId()) + '\u0000'
                + value(location.getNamespaceName()) + '\u0000'
                + value(location.getGroup()) + '\u0000'
                + value(location.getDataId()) + '\u0000'
                + location.isConnectionDataIds();
    }

    private static void requireActionAccess(
            InfrastructureCatalogAction action, InfrastructureAccessScope access) {
        requireAction(action);
        if (access == null || !access.isViewAllowed()
                || (requiresConfig(action) && !access.isConfigAllowed())) {
            throw error(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
        }
    }

    /**
     * The actions a read-only production observer may perform.
     *
     * <p>{@code VERIFY}, {@code REFRESH}, {@code LIVE_SEARCH} and {@code DEEP_SCAN} already
     * require config through {@link #requiresConfig}. {@code CONSOLE_LINK} stays out because
     * a console link is an entry point into a writable console.</p>
     */
    private static boolean observeOnlyAction(InfrastructureCatalogAction action) {
        return action == InfrastructureCatalogAction.OPTIONS
                || action == InfrastructureCatalogAction.SEARCH
                || action == InfrastructureCatalogAction.DETAIL;
    }

    private boolean productionObservationAllowed(InfrastructureProductType productType) {
        return catalog().isProductionObservationEnabled()
                && containsProduct(
                catalog().getProductionObservationProducts(), productType);
    }

    private static boolean requiresConfig(InfrastructureCatalogAction action) {
        return action == InfrastructureCatalogAction.VERIFY
                || action == InfrastructureCatalogAction.REFRESH
                || action == InfrastructureCatalogAction.LIVE_SEARCH
                || action == InfrastructureCatalogAction.DEEP_SCAN;
    }

    private static Set<InfrastructureResourceType> requireResourceTypes(
            Set<InfrastructureResourceType> resourceTypes) {
        if (resourceTypes == null || resourceTypes.isEmpty()
                || resourceTypes.contains(null)) {
            throw error(InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(resourceTypes));
    }

    private static boolean supportsAny(
            InfrastructureProviderType providerType,
            InfrastructureProductType productType,
            Set<InfrastructureResourceType> resourceTypes) {
        for (InfrastructureResourceType resourceType : resourceTypes) {
            if (supports(providerType, productType, resourceType)) {
                return true;
            }
        }
        return false;
    }

    private static boolean supports(
            InfrastructureProviderType providerType,
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType) {
        if (providerType == InfrastructureProviderType.NACOS) {
            if (productType == InfrastructureProductType.MYSQL
                    || productType == InfrastructureProductType.POLARDB_MYSQL) {
                return resourceType == InfrastructureResourceType.INSTANCE
                        || resourceType == InfrastructureResourceType.DATABASE
                        || resourceType == InfrastructureResourceType.TABLE;
            }
            if (productType == InfrastructureProductType.POSTGRESQL
                    || productType == InfrastructureProductType.POLARDB_POSTGRESQL
                    // 2026-11-29：Oracle/SQL Server 与 PG 同形态（库·模式·表）——
                    // 漏此分支会让定向刷新在策略层直接 UNSUPPORTED_RESOURCE_TYPE。
                    || productType == InfrastructureProductType.ORACLE
                    || productType == InfrastructureProductType.SQLSERVER) {
                return resourceType == InfrastructureResourceType.INSTANCE
                        || resourceType == InfrastructureResourceType.DATABASE
                        || resourceType == InfrastructureResourceType.SCHEMA
                        || resourceType == InfrastructureResourceType.TABLE;
            }
            if (productType == InfrastructureProductType.KAFKA
                    || productType == InfrastructureProductType.ROCKETMQ) {
                return resourceType == InfrastructureResourceType.INSTANCE
                        || resourceType == InfrastructureResourceType.TOPIC
                        || resourceType == InfrastructureResourceType.CONSUMER_GROUP;
            }
            if (productType == InfrastructureProductType.RABBITMQ) {
                return resourceType == InfrastructureResourceType.INSTANCE
                        || resourceType == InfrastructureResourceType.QUEUE
                        || resourceType == InfrastructureResourceType.EXCHANGE;
            }
            if (productType == InfrastructureProductType.MILVUS) {
                return resourceType == InfrastructureResourceType.INSTANCE
                        || resourceType == InfrastructureResourceType.COLLECTION;
            }
            if (productType == InfrastructureProductType.ELASTICSEARCH) {
                return resourceType == InfrastructureResourceType.INSTANCE
                        || resourceType == InfrastructureResourceType.INDEX
                        || resourceType == InfrastructureResourceType.ALIAS
                        || resourceType == InfrastructureResourceType.DATA_STREAM;
            }
            return productType != null
                    && NACOS_CONNECTION_PRODUCTS.contains(productType)
                    && resourceType == InfrastructureResourceType.INSTANCE;
        }
        return supports(productType, resourceType);
    }

    private static boolean supports(
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType) {
        if (productType == null || resourceType == null) {
            return false;
        }
        if (productType.isDatabase()) {
            return resourceType == InfrastructureResourceType.INSTANCE
                    || resourceType == InfrastructureResourceType.DATABASE
                    || resourceType == InfrastructureResourceType.SCHEMA
                    || resourceType == InfrastructureResourceType.TABLE;
        }
        if (productType == InfrastructureProductType.KAFKA
                || productType == InfrastructureProductType.ROCKETMQ) {
            return resourceType == InfrastructureResourceType.INSTANCE
                    || resourceType == InfrastructureResourceType.TOPIC
                    || resourceType == InfrastructureResourceType.CONSUMER_GROUP;
        }
        if (productType == InfrastructureProductType.RABBITMQ) {
            return resourceType == InfrastructureResourceType.INSTANCE
                    || resourceType == InfrastructureResourceType.QUEUE
                    || resourceType == InfrastructureResourceType.EXCHANGE;
        }
        if (productType == InfrastructureProductType.MILVUS) {
            return resourceType == InfrastructureResourceType.INSTANCE
                    || resourceType == InfrastructureResourceType.COLLECTION;
        }
        if (productType == InfrastructureProductType.ELASTICSEARCH) {
            return resourceType == InfrastructureResourceType.INSTANCE
                    || resourceType == InfrastructureResourceType.INDEX
                    || resourceType == InfrastructureResourceType.ALIAS
                    || resourceType == InfrastructureResourceType.DATA_STREAM;
        }
        if (productType == InfrastructureProductType.REDIS) {
            return resourceType == InfrastructureResourceType.INSTANCE;
        }
        if (productType == InfrastructureProductType.OSS) {
            // 2026-11-29：对象存储只有 INSTANCE（桶）。此处不补会让
            // EnumSet.allOf 遍历（options 的空过滤查询）撞 OSS 直接 400
            // —— 与 54/69 轮 NACOS 漏映射同一类事故。
            return resourceType == InfrastructureResourceType.INSTANCE;
        }
        if (productType == InfrastructureProductType.NACOS) {
            // 69 轮：与 locator supportedResourceTypes 对齐（NACOS→SERVICE）；
            // 54 轮加枚举值时两处映射都漏了，空过滤查询经 allOf 遍历即 400。
            return resourceType == InfrastructureResourceType.SERVICE;
        }
        return false;
    }

    private static boolean containsNonInstance(
            Set<InfrastructureResourceType> resourceTypes) {
        for (InfrastructureResourceType resourceType : resourceTypes) {
            if (resourceType != InfrastructureResourceType.INSTANCE) {
                return true;
            }
        }
        return false;
    }

    private InfrastructureModuleProperties.ResourceCatalog catalog() {
        return properties.getResourceCatalog();
    }

    private static boolean containsProduct(
            List<String> values, InfrastructureProductType productType) {
        if (values == null || productType == null) {
            return false;
        }
        for (String value : values) {
            if (productType.name().equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static String requireEnvironment(String environment) {
        if (environment == null
                || !("dev".equals(environment) || "qa".equals(environment)
                || "uat".equals(environment) || "prod".equals(environment))) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        }
        return environment;
    }

    private static void requireProduct(InfrastructureProductType productType) {
        if (productType == null) {
            throw error(InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE);
        }
    }

    private static void requireResourceType(InfrastructureResourceType resourceType) {
        if (resourceType == null) {
            throw error(InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE);
        }
    }

    private static void requireAction(InfrastructureCatalogAction action) {
        if (action == null) {
            throw error(InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
    }

    private static boolean same(String first, String second) {
        return first != null && second != null
                && canonical(first).equals(canonical(second));
    }

    private static String canonical(String value) {
        if (value == null) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        }
        return display(value).toLowerCase(Locale.ROOT);
    }

    private static String canonicalNullable(String value) {
        return value == null || value.trim().isEmpty() ? null : canonical(value);
    }

    private static String display(String value) {
        if (value == null) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        }
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFC);
    }

    private static String displayNullable(String value) {
        return value == null || value.trim().isEmpty() ? null : display(value);
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static InfrastructureCatalogException error(
            InfrastructureCatalogErrorCode errorCode) {
        return new InfrastructureCatalogException(errorCode);
    }
}

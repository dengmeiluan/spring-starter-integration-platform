package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProvider;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProviderRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.DependsOn;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Component
@DependsOn("infrastructureSchemaMigrator")
public class InfrastructureResourceScanScheduler {
    private static final Logger log = LoggerFactory.getLogger(
            InfrastructureResourceScanScheduler.class);
    private static final List<String> NON_PRODUCTION_ENVIRONMENTS =
            Collections.unmodifiableList(Arrays.asList("dev", "qa", "uat"));

    private final InfrastructureModuleProperties properties;
    private final InfrastructureSourceProviderRegistry providerRegistry;
    private final InfrastructureResourceScanCoordinator coordinator;
    private final InfrastructureCatalogRuntime runtime;
    /** T14：退避中来源的跳过判定（scan_state 读侧）。 */
    private final io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper scanStateMapper;

    public InfrastructureResourceScanScheduler(
            InfrastructureModuleProperties properties,
            InfrastructureSourceProviderRegistry providerRegistry,
            InfrastructureResourceScanCoordinator coordinator,
            InfrastructureCatalogRuntime runtime,
            io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper scanStateMapper) {
        if (properties == null || providerRegistry == null || coordinator == null
                || runtime == null || scanStateMapper == null) {
            throw new IllegalArgumentException("Infrastructure scan scheduler dependencies are required");
        }
        this.properties = properties;
        this.providerRegistry = providerRegistry;
        this.coordinator = coordinator;
        this.runtime = runtime;
        this.scanStateMapper = scanStateMapper;
    }

    // 1.0.8：initialDelay 可配（默认 0 保持产线启动即扫）——本地/调试栈可调大跳过首轮，
    // 避免与手动验证互抢线程池（fixedDelay 只管间隔，管不了首轮）。
    @Scheduled(fixedDelayString =
            "${infrastructure.resource-catalog.scan-fixed-delay-millis:300000}",
            initialDelayString =
            "${infrastructure.resource-catalog.scan-initial-delay-millis:0}")
    public void scanConfiguredSources() {
        runConfiguredSources(false);
    }

    /**
     * 手动「刷新全部来源」入口（2026-11-24）：绕过协调器批次复用与扫描器签名跳过。
     * 调度节拍继续走 {@link #scanConfiguredSources()}（复用是有意的省成本）；
     * 但用户按下刷新时，30 分钟批次复用会让整次刷新直接返回上轮批次、什么都没重扫——
     * 这正是「刷新一直无法得到最新同步结果」的主路径根因。
     */
    public void scanConfiguredSourcesForced() {
        runConfiguredSources(true);
    }

    private void runConfiguredSources(boolean bypassReuseCaches) {
        if (runtime.origin() != InfrastructureCatalogOrigin.REAL) {
            return;
        }
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        if (catalog == null || !catalog.isEnabled()) {
            return;
        }
        List<String> environments = new ArrayList<>(NON_PRODUCTION_ENVIRONMENTS);
        // Read-only observation is a second, independent reason to walk production.
        if (catalog.isProductionEnabled() || catalog.isProductionObservationEnabled()) {
            environments.add("prod");
        }
        // T14：退避中来源一次查出，全轮共享跳过（避免每源一次点查）
        List<String> blockedKeys = scanStateMapper.selectBackoffBlockedSourceKeys(
                runtime.origin(), java.time.LocalDateTime.now());
        Set<String> backoffBlocked = blockedKeys == null
                ? Collections.emptySet() : new HashSet<>(blockedKeys);
        for (String environment : environments) {
            for (InfrastructureProductType productType : InfrastructureProductType.values()) {
                if (productionProductDisabled(catalog, environment, productType)) {
                    continue;
                }
                Set<InfrastructureResourceType> requested =
                        scheduledResourceTypes(catalog, productType, environment);
                InfrastructureScanScope scope = InfrastructureScanScope.builder()
                        .environment(environment)
                        .providerTypes(Collections.emptySet())
                        .productTypes(Collections.singleton(productType))
                        .requestedResourceTypes(requested)
                        .regionIds(configuredRegions(catalog))
                        .registrationAliases(Collections.emptySet())
                        .build();
                scanProviders(catalog, scope, productType, requested, backoffBlocked,
                        bypassReuseCaches);
            }
        }
    }

    private void scanProviders(
            InfrastructureModuleProperties.ResourceCatalog catalog,
            InfrastructureScanScope scope,
            InfrastructureProductType productType,
            Set<InfrastructureResourceType> requested,
            Set<String> backoffBlocked,
            boolean bypassReuseCaches) {
        for (InfrastructureSourceProvider provider : providerRegistry.all()) {
            InfrastructureProviderType providerType;
            try {
                providerType = provider.providerType();
            } catch (RuntimeException exception) {
                logProviderTypeFailure(scope, productType, errorCode(exception));
                continue;
            }
            if (providerType == null) {
                continue;
            }
            if ("prod".equals(scope.getEnvironment())
                    && providerType == InfrastructureProviderType.NACOS
                    && !productionObservationAllowed(catalog, productType)) {
                continue;
            }
            InfrastructureSourceDiscovery discovery;
            try {
                discovery = provider.discoverSources(scope);
            } catch (RuntimeException exception) {
                logDiscoveryFailure(scope, providerType, productType, errorCode(exception));
                continue;
            }
            if (discovery == null) {
                continue;
            }
            logDiscoveryStatus(scope, providerType, productType, discovery);
            for (InfrastructureSource source : discovery.getSources()) {
                if (backoffBlocked.contains(source.getSourceKey())) {
                    // T14：退避未到期，本轮跳过（失败来源不再每轮白打）
                    continue;
                }
                if (!safeSource(source, scope, providerType, productType)) {
                    continue;
                }
                try {
                    if (bypassReuseCaches) {
                        coordinator.markManualRefresh(source);
                    }
                    coordinator.scanAndReconcile(source, requested);
                } catch (RuntimeException exception) {
                    logScanFailure(scope, providerType, productType, errorCode(exception));
                    // A failed source must not prevent the remaining configured sources.
                }
            }
        }
    }

    private static void logProviderTypeFailure(
            InfrastructureScanScope scope,
            InfrastructureProductType productType,
            InfrastructureCatalogErrorCode errorCode) {
        log.warn("Infrastructure provider type lookup failed environment={} product={} "
                        + "status={} errorCode={}",
                scope.getEnvironment(), productType, InfrastructureScanStatus.FAILED, errorCode);
    }

    private static void logDiscoveryFailure(
            InfrastructureScanScope scope,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType,
            InfrastructureCatalogErrorCode errorCode) {
        log.warn("Infrastructure source discovery failed environment={} provider={} product={} "
                        + "status={} errorCode={}",
                scope.getEnvironment(), providerType, productType,
                InfrastructureScanStatus.FAILED, errorCode);
    }

    private static void logDiscoveryStatus(
            InfrastructureScanScope scope,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType,
            InfrastructureSourceDiscovery discovery) {
        InfrastructureScanStatus status = discovery.getStatus();
        if (status != InfrastructureScanStatus.PARTIAL
                && status != InfrastructureScanStatus.FAILED) {
            return;
        }
        InfrastructureCatalogErrorCode errorCode = discovery.getErrorCode() == null
                ? InfrastructureCatalogErrorCode.INTERNAL_ERROR : discovery.getErrorCode();
        log.warn("Infrastructure source discovery incomplete environment={} provider={} product={} "
                        + "status={} errorCode={}",
                scope.getEnvironment(), providerType, productType, status, errorCode);
    }

    private static void logScanFailure(
            InfrastructureScanScope scope,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType,
            InfrastructureCatalogErrorCode errorCode) {
        log.warn("Infrastructure source scan failed environment={} provider={} product={} "
                        + "status={} errorCode={}",
                scope.getEnvironment(), providerType, productType,
                InfrastructureScanStatus.FAILED, errorCode);
    }

    private static InfrastructureCatalogErrorCode errorCode(RuntimeException exception) {
        if (exception instanceof InfrastructureCatalogException) {
            InfrastructureCatalogErrorCode errorCode =
                    ((InfrastructureCatalogException) exception).getErrorCode();
            if (errorCode != null) {
                return errorCode;
            }
        }
        return InfrastructureCatalogErrorCode.INTERNAL_ERROR;
    }

    private static boolean safeSource(
            InfrastructureSource source,
            InfrastructureScanScope scope,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType) {
        return source != null
                && source.getSourceKey() != null
                && !source.getSourceKey().trim().isEmpty()
                && source.getProviderType() == providerType
                && source.getProductType() == productType
                && scope.getEnvironment().equals(source.getEnvironment());
    }

    private static boolean productionProductDisabled(
            InfrastructureModuleProperties.ResourceCatalog catalog,
            String environment,
            InfrastructureProductType productType) {
        return "prod".equals(environment)
                && !productionObservationAllowed(catalog, productType)
                && (catalog.getProductionProducts() == null
                || !catalog.getProductionProducts().contains(productType.name()));
    }

    /**
     * Mirrors {@code InfrastructureResourcePolicy#productionObservationAllowed} so the scheduler
     * never discovers a production source the policy would later refuse to scan.
     */
    private static boolean productionObservationAllowed(
            InfrastructureModuleProperties.ResourceCatalog catalog,
            InfrastructureProductType productType) {
        return catalog.isProductionObservationEnabled()
                && catalog.getProductionObservationProducts() != null
                && catalog.getProductionObservationProducts().contains(productType.name());
    }

    private static Set<String> configuredRegions(
            InfrastructureModuleProperties.ResourceCatalog catalog) {
        List<String> configured = catalog.getAliyunRegions();
        return configured == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(configured));
    }

    private static Set<InfrastructureResourceType> scheduledResourceTypes(
            InfrastructureModuleProperties.ResourceCatalog catalog,
            InfrastructureProductType productType,
            String environment) {
        Set<InfrastructureResourceType> result =
                EnumSet.of(InfrastructureResourceType.INSTANCE);
        boolean deep = !"prod".equals(environment)
                || productionObservationAllowed(catalog, productType)
                || catalog.getProductionDeepScanProducts() != null
                && catalog.getProductionDeepScanProducts().contains(productType.name());
        if (deep && productType.isDatabase()) {
            result.add(InfrastructureResourceType.DATABASE);
            result.add(InfrastructureResourceType.SCHEMA);
            result.add(InfrastructureResourceType.TABLE);
        } else if (deep && (productType == InfrastructureProductType.KAFKA
                || productType == InfrastructureProductType.ROCKETMQ)) {
            result.add(InfrastructureResourceType.TOPIC);
            result.add(InfrastructureResourceType.CONSUMER_GROUP);
        } else if (deep && productType == InfrastructureProductType.ELASTICSEARCH) {
            result.add(InfrastructureResourceType.INDEX);
            result.add(InfrastructureResourceType.ALIAS);
            result.add(InfrastructureResourceType.DATA_STREAM);
        } else if (deep && productType == InfrastructureProductType.RABBITMQ) {
            result.add(InfrastructureResourceType.QUEUE);
            result.add(InfrastructureResourceType.EXCHANGE);
        } else if (deep && productType == InfrastructureProductType.MILVUS) {
            result.add(InfrastructureResourceType.COLLECTION);
        }
        return Collections.unmodifiableSet(result);
    }
}

package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.model.MseCluster;
import io.github.dengmeiluan.infra.model.MseNamespace;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParserRegistry;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class DefaultInfrastructureConnectionResolver implements InfrastructureConnectionResolver {

    private static final Logger log = LoggerFactory.getLogger(DefaultInfrastructureConnectionResolver.class);

    private static final String WILDCARD_GROUP = "*";
    private static final String UNSUPPORTED_TYPE = "该基础设施类型尚未适配";
    private static final String INVALID_LOCATOR = "连接定位信息无效";
    private static final String DISCOVERY_FAILURE = "基础设施发现结果异常";
    private static final String INVALID_ALLOWLIST = "基础设施白名单配置无效";
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_PAGES = 100;
    // Bounds third-party discovery while allowing up to 10,000 test-environment rows.
    private static final int MAX_ITEMS = 10_000;
    /** Bound metadata calls across all concurrent discovery requests. */
    private static final int NAMESPACE_DISCOVERY_CONCURRENCY = 4;
    private static final ExecutorService NAMESPACE_DISCOVERY_EXECUTOR =
            Executors.newThreadPerTaskExecutor(
                    Thread.ofVirtual().name("infra-nacos-namespace-discovery-", 0).factory());
    private static final Semaphore NAMESPACE_DISCOVERY_PERMITS =
            new Semaphore(NAMESPACE_DISCOVERY_CONCURRENCY);
    private static final Pattern MSE_SERVER_ADDRESS = Pattern.compile(
            "^(mse-[a-z0-9]{8,64})-nacos-ans\\.mse\\.aliyuncs\\.com(?::8848)?$");

    private final MseNacosGateway gateway;
    private final InfrastructureConnectionPolicy policy;
    private final InfrastructureModuleProperties properties;
    private final ConfigDocumentDecoder decoder;
    private final InfrastructureTypeDetector typeDetector;
    private final InfrastructureConnectionParserRegistry parserRegistry;

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(
                NAMESPACE_DISCOVERY_EXECUTOR::shutdown,
                "infra-nacos-namespace-discovery-shutdown"));
    }

    public DefaultInfrastructureConnectionResolver(MseNacosGateway gateway,
                                                   InfrastructureConnectionPolicy policy,
                                                   InfrastructureModuleProperties properties,
                                                   ConfigDocumentDecoder decoder,
                                                   InfrastructureTypeDetector typeDetector,
                                                   InfrastructureConnectionParserRegistry parserRegistry) {
        this.gateway = gateway;
        this.policy = policy;
        this.properties = properties;
        this.decoder = decoder;
        this.typeDetector = typeDetector;
        this.parserRegistry = parserRegistry;
    }

    @Override
    public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
        return discoverSources(query, ignored -> { });
    }

    @Override
    public List<SourceLocator> discoverSources(
            InfrastructureConnectionQuery query, Consumer<String> warningConsumer) {
        policy.requireEnabled();
        rejectProductionConfiguredAllowlists();
        InfrastructureConnectionQuery effectiveQuery =
                InfrastructureConnectionQueryNormalizer.normalize(query);

        List<String> regions = narrow(properties.getRegions(), effectiveQuery.getRegions());
        List<String> instances = narrow(properties.getInstances(), effectiveQuery.getInstances());
        List<String> namespaces = narrow(properties.getNamespaces(), effectiveQuery.getNamespaces());
        List<SourceLocator> sources = new ArrayList<>();
        InfrastructureCatalogException firstSourceFailure = null;
        int successfulSources = 0;
        for (String region : regions) {
            for (MseCluster cluster : listAllClusters(AliyunCredentialDomain.TEST, region)) {
                if (!instances.contains(cluster.getName())) {
                    continue;
                }
                try {
                    List<String> groups = discoveryGroups(
                            cluster, properties.getGroups(), effectiveQuery.getGroups());
                    discoverNamespaces(AliyunCredentialDomain.TEST, effectiveQuery,
                            region, cluster, namespaces, groups, sources);
                    successfulSources++;
                } catch (InfrastructureCatalogException exception) {
                    if (exception.getErrorCode()
                            != InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED) {
                        throw exception;
                    }
                    if (firstSourceFailure == null) {
                        firstSourceFailure = exception;
                    }
                    warningConsumer.accept("Nacos 源 " + cluster.getName()
                            + " 暂不可用，已保留其他来源结果");
                }
            }
        }
        try {
            successfulSources += discoverProductionSources(
                    effectiveQuery, sources, warningConsumer);
        } catch (InfrastructureCatalogException exception) {
            if (firstSourceFailure == null) {
                firstSourceFailure = exception;
            }
        }
        if (successfulSources == 0 && firstSourceFailure != null) {
            throw firstSourceFailure;
        }
        return Collections.unmodifiableList(sources);
    }

    private void discoverNamespaces(AliyunCredentialDomain domain,
                                    InfrastructureConnectionQuery query,
                                    String region,
                                    MseCluster cluster,
                                    List<String> namespaces,
                                    List<String> groups,
                                    List<SourceLocator> sources) {
        List<MseNamespace> visibleNamespaces = new ArrayList<>();
        for (MseNamespace namespace : listNamespaces(domain, region, cluster.getInstanceId())) {
            if (namespaces.contains(namespace.getShowName())) {
                visibleNamespaces.add(namespace);
            }
        }
        for (int from = 0; from < visibleNamespaces.size();
             from += NAMESPACE_DISCOVERY_CONCURRENCY) {
            int to = Math.min(from + NAMESPACE_DISCOVERY_CONCURRENCY, visibleNamespaces.size());
            List<Future<List<SourceLocator>>> futures = new ArrayList<>(to - from);
            for (MseNamespace namespace : visibleNamespaces.subList(from, to)) {
                futures.add(NAMESPACE_DISCOVERY_EXECUTOR.submit(() -> {
                    NAMESPACE_DISCOVERY_PERMITS.acquire();
                    try {
                        return discoverNamespace(domain, query, region, cluster, namespace, groups);
                    } finally {
                        NAMESPACE_DISCOVERY_PERMITS.release();
                    }
                }));
            }
            for (Future<List<SourceLocator>> future : futures) {
                try {
                    sources.addAll(future.get());
                } catch (InterruptedException interrupted) {
                    for (Future<List<SourceLocator>> pending : futures) {
                        pending.cancel(true);
                    }
                    Thread.currentThread().interrupt();
                    throw new BizException(DISCOVERY_FAILURE);
                } catch (ExecutionException failure) {
                    for (Future<List<SourceLocator>> pending : futures) {
                        pending.cancel(true);
                    }
                    Throwable cause = failure.getCause();
                    if (cause instanceof RuntimeException) {
                        throw (RuntimeException) cause;
                    }
                    throw new BizException(DISCOVERY_FAILURE, failure);
                }
            }
        }
    }

    private List<SourceLocator> discoverNamespace(
            AliyunCredentialDomain domain,
            InfrastructureConnectionQuery query,
            String region,
            MseCluster cluster,
            MseNamespace namespace,
            List<String> groups) {
        List<SourceLocator> sources = new ArrayList<>();
        for (String group : groups) {
            policy.requireAllowed(region, cluster.getName(), namespace.getShowName(), group);
            for (NacosConfigMetadata metadata : listAllConfigs(
                    domain, region, cluster.getInstanceId(), namespace.getNamespaceId(), group)) {
                if (!isAllowedDataId(metadata.getDataId())) {
                    continue;
                }
                policy.requireAllowed(region, cluster.getName(),
                        namespace.getShowName(), metadata.getGroup());
                SourceLocator source = source(
                        region, cluster, namespace, metadata.getGroup(), metadata);
                if (matches(query, source)) {
                    sources.add(source);
                }
            }
        }
        return sources;
    }

    private List<MseCluster> listAllClusters(
            AliyunCredentialDomain domain, String region) {
        Map<String, MseCluster> clusters = new LinkedHashMap<>();
        Set<String> fullPageFingerprints = new HashSet<>();
        int pageNum = 1;
        int pageSize = pageSize();
        int itemCount = 0;
        while (true) {
            requirePageNumber(pageNum);
            List<MseCluster> page = gateway.listClusters(
                    domain, region, pageNum, pageSize);
            requirePage(page);
            itemCount = addItemCount(itemCount, page.size());
            for (MseCluster cluster : page) {
                requireCluster(region, cluster);
            }
            rejectRepeatedFullPage(
                    page.size(), pageSize, clusterPageFingerprint(page), fullPageFingerprints);
            for (MseCluster cluster : page) {
                MseCluster previous = clusters.putIfAbsent(cluster.getInstanceId(), cluster);
                if (previous != null && !previous.equals(cluster)) {
                    throw discoveryFailure();
                }
            }
            if (page.size() < pageSize) {
                return new ArrayList<>(clusters.values());
            }
            pageNum++;
        }
    }

    private List<MseNamespace> listNamespaces(
            AliyunCredentialDomain domain, String region, String instanceId) {
        List<MseNamespace> response = gateway.listNamespaces(
                domain, region, instanceId);
        requirePage(response);
        if (response.size() > MAX_ITEMS) {
            throw discoveryFailure();
        }
        Map<String, MseNamespace> namespaces = new LinkedHashMap<>();
        for (MseNamespace namespace : response) {
            requireNamespace(namespace);
            MseNamespace previous = namespaces.putIfAbsent(namespace.getNamespaceId(), namespace);
            if (previous != null && !previous.equals(namespace)) {
                throw discoveryFailure();
            }
        }
        return new ArrayList<>(namespaces.values());
    }

    private List<NacosConfigMetadata> listAllConfigs(AliyunCredentialDomain domain,
                                                     String region,
                                                     String instanceId,
                                                     String namespaceId,
                                                     String group) {
        Map<String, NacosConfigMetadata> configs = new LinkedHashMap<>();
        Set<String> fullPageFingerprints = new HashSet<>();
        int pageNum = 1;
        int pageSize = pageSize();
        int itemCount = 0;
        while (true) {
            requirePageNumber(pageNum);
            List<NacosConfigMetadata> page = gateway.listConfigs(
                    domain,
                    region, instanceId, namespaceId, group, pageNum, pageSize);
            requirePage(page);
            itemCount = addItemCount(itemCount, page.size());
            for (NacosConfigMetadata metadata : page) {
                requireConfig(group, metadata);
            }
            rejectRepeatedFullPage(
                    page.size(), pageSize, configPageFingerprint(page), fullPageFingerprints);
            for (NacosConfigMetadata metadata : page) {
                NacosConfigMetadata previous = configs.putIfAbsent(
                        configIdentity(metadata), metadata);
                if (previous != null && !previous.equals(metadata)) {
                    throw discoveryFailure();
                }
            }
            if (page.size() < pageSize) {
                return new ArrayList<>(configs.values());
            }
            pageNum++;
        }
    }

    private int pageSize() {
        return Math.min(MAX_PAGE_SIZE, Math.max(1, properties.getPageSize()));
    }

    private void requirePageNumber(int pageNum) {
        if (pageNum < 1 || pageNum > MAX_PAGES) {
            throw discoveryFailure();
        }
    }

    private int addItemCount(int current, int pageSize) {
        if (pageSize > MAX_ITEMS - current) {
            throw discoveryFailure();
        }
        return current + pageSize;
    }

    private void requirePage(List<?> page) {
        if (page == null || page.stream().anyMatch(item -> item == null)) {
            throw discoveryFailure();
        }
    }

    private void requireCluster(String region, MseCluster cluster) {
        if (isBlank(cluster.getInstanceId())
                || isBlank(cluster.getName())
                || isBlank(cluster.getRegionId())
                || !region.equals(cluster.getRegionId())) {
            throw discoveryFailure();
        }
    }

    private void requireNamespace(MseNamespace namespace) {
        if (isBlank(namespace.getNamespaceId()) || isBlank(namespace.getShowName())) {
            throw discoveryFailure();
        }
    }

    private void requireConfig(String group, NacosConfigMetadata metadata) {
        if (isBlank(metadata.getDataId())
                || isBlank(metadata.getGroup())
                || isBlank(metadata.getFormat())
                || (!WILDCARD_GROUP.equals(group) && !group.equals(metadata.getGroup()))) {
            throw discoveryFailure();
        }
        policy.requireNonProduction(metadata.getGroup());
    }

    private String configIdentity(NacosConfigMetadata metadata) {
        return metadata.getGroup() + '\0' + metadata.getDataId();
    }

    private void rejectRepeatedFullPage(int itemCount,
                                        int pageSize,
                                        String fingerprint,
                                        Set<String> fingerprints) {
        if (itemCount == pageSize && !fingerprints.add(fingerprint)) {
            throw discoveryFailure();
        }
    }

    private String clusterPageFingerprint(List<MseCluster> page) {
        List<String> values = new ArrayList<>(page.size() * 3);
        for (MseCluster cluster : page) {
            values.add(cluster.getInstanceId());
            values.add(cluster.getName());
            values.add(cluster.getRegionId());
        }
        return InfrastructureSourceKeyDigest.digest(values.toArray(new String[0]));
    }

    private String configPageFingerprint(List<NacosConfigMetadata> page) {
        List<String> values = new ArrayList<>(page.size() * 3);
        for (NacosConfigMetadata metadata : page) {
            values.add(metadata.getDataId());
            values.add(metadata.getGroup());
            values.add(metadata.getFormat());
        }
        return InfrastructureSourceKeyDigest.digest(values.toArray(new String[0]));
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private BizException discoveryFailure() {
        return new BizException(DISCOVERY_FAILURE);
    }

    private SourceLocator source(String region,
                                 MseCluster cluster,
                                 MseNamespace namespace,
                                 String group,
                                 NacosConfigMetadata metadata) {
        Optional<String> detected = typeDetector.detect(metadata.getDataId());
        String productType = detected.orElse("UNKNOWN");
        String category = category(productType);
        String sourceKey = physicalSourceKey(
                region, cluster.getInstanceId(), namespace.getNamespaceId(),
                group, metadata.getDataId());
        return new SourceLocator(
                connectionId(sourceKey, cluster.getName(), namespace.getShowName(),
                        metadata.getFormat(), category, productType),
                sourceKey,
                region,
                cluster.getInstanceId(),
                cluster.getName(),
                namespace.getNamespaceId(),
                namespace.getShowName(),
                group,
                metadata.getDataId(),
                metadata.getFormat(),
                category,
                productType);
    }

    @Override
    public <T> T withResolvedConnection(SourceLocator source,
                                        Function<ResolvedInfrastructureConnection, T> callback) {
        policy.requireEnabled();
        rejectProductionConfiguredAllowlists();
        AliyunCredentialDomain domain = credentialDomain(source);
        requireSource(source, domain);
        Map<String, String> values = null;
        Map<String, String> scopedValues = null;
        ResolvedInfrastructureConnection resolved = null;
        try {
            String content = gateway.getConfigContent(
                    domain,
                    source.getRegionId(), source.getInstanceId(), source.getNamespaceId(),
                    source.getGroup(), source.getDataId());
            values = decoder.decode(source.getConfigFormat(), content);
            scopedValues = scopedValues(source, values);
            resolved = parserRegistry.parse(source, scopedValues);
            return callback.apply(resolved);
        } finally {
            if (resolved != null) {
                resolved.close();
            }
            if (scopedValues != null) {
                scopedValues.clear();
            }
            if (values != null) {
                values.clear();
            }
        }
    }

    private int discoverProductionSources(
            InfrastructureConnectionQuery query,
            List<SourceLocator> sources,
            Consumer<String> warningConsumer) {
        InfrastructureCatalogException firstFailure = null;
        int attemptedSources = 0;
        int successfulSources = 0;
        Set<String> discoveredInstances = new HashSet<>();
        for (InfrastructureModuleProperties.NacosDataPlaneInstance registration
                : properties.getNacosDataPlaneInstances().values()) {
            if (!isProductionRegistration(registration)
                    || !matchesFilter(query.getRegions(), registration.getRegionId())
                    || !matchesFilter(query.getInstances(), registration.getInstanceName())) {
                continue;
            }
            String instanceId = registeredInstanceId(registration);
            String instanceKey = registration.getRegionId() + '\n' + instanceId;
            if (!discoveredInstances.add(instanceKey)) {
                continue;
            }
            attemptedSources++;
            try {
                MseCluster cluster = requireRegisteredCluster(registration,
                        listAllClusters(AliyunCredentialDomain.PROD,
                                registration.getRegionId()));
                discoverProductionNamespaces(query, registration, cluster, sources);
                successfulSources++;
            } catch (InfrastructureCatalogException exception) {
                if (firstFailure == null) {
                    firstFailure = exception;
                }
                warningConsumer.accept("Nacos 来源 " + registration.getInstanceName()
                        + " 暂不可用，已保留其他来源结果");
            }
        }
        if (attemptedSources > 0 && successfulSources == 0 && firstFailure != null) {
            throw firstFailure;
        }
        return successfulSources;
    }

    private MseCluster requireRegisteredCluster(
            InfrastructureModuleProperties.NacosDataPlaneInstance registration,
            List<MseCluster> clusters) {
        MseCluster match = null;
        String instanceId = registeredInstanceId(registration);
        for (MseCluster cluster : clusters) {
            if (registration.getRegionId().equals(cluster.getRegionId())
                    && instanceId.equals(cluster.getInstanceId())
                    && registration.getInstanceName().equals(cluster.getName())) {
                if (match != null) {
                    throw discoveryFailure();
                }
                match = cluster;
            }
        }
        if (match == null) {
            throw discoveryFailure();
        }
        return match;
    }

    private void discoverProductionNamespaces(
            InfrastructureConnectionQuery query,
            InfrastructureModuleProperties.NacosDataPlaneInstance registration,
            MseCluster cluster,
            List<SourceLocator> sources) {
        Set<String> allowedNamespaces = new HashSet<>(registeredNamespaceIds(registration));
        List<String> groups = productionGroups(registration, query.getGroups());
        for (MseNamespace namespace : listNamespaces(
                AliyunCredentialDomain.PROD, cluster.getRegionId(), cluster.getInstanceId())) {
            if (!allowedNamespaces.contains(namespace.getNamespaceId())
                    || !(matchesFilter(query.getNamespaces(), namespace.getNamespaceId())
                    || matchesFilter(query.getNamespaces(), namespace.getShowName()))) {
                continue;
            }
            for (String group : groups) {
                for (NacosConfigMetadata metadata : listAllConfigs(
                        AliyunCredentialDomain.PROD,
                        cluster.getRegionId(), cluster.getInstanceId(),
                        namespace.getNamespaceId(), group)) {
                    if (!isAllowedDataId(metadata.getDataId())) {
                        continue;
                    }
                    SourceLocator source = source(
                            cluster.getRegionId(), cluster, namespace,
                            metadata.getGroup(), metadata);
                    if (matches(query, source)) {
                        sources.add(source);
                    }
                }
            }
        }
    }

    private List<String> productionGroups(
            InfrastructureModuleProperties.NacosDataPlaneInstance registration,
            List<String> requested) {
        List<String> configured = registration.getGroups();
        if (configured == null || configured.isEmpty()) {
            configured = Collections.singletonList("public");
        }
        requireValidConfiguredAllowlist(configured);
        if (configured.contains(WILDCARD_GROUP)) {
            return Collections.singletonList(WILDCARD_GROUP);
        }
        // 请求条件含通配符 * 表示"所有 group"，此时返回全部已配置 group 而非空。
        // narrow 用严格相等匹配，不识别 *，会导致 prod 扫描时 group 列表为空、拉不到配置。
        if (requested == null || requested.isEmpty()
                || requested.contains(WILDCARD_GROUP)) {
            return configured;
        }
        return narrow(configured, requested);
    }

    private Map<String, String> scopedValues(
            SourceLocator source, Map<String, String> values) {
        String group = source.getGroup().toLowerCase(Locale.ROOT).replace('-', '_');
        String dataId = source.getDataId().toLowerCase(Locale.ROOT);
        int extension = dataId.lastIndexOf('.');
        String prefix = group + '.' + dataId.substring(0, extension) + '.';
        if (!containsPrefix(values.keySet(), prefix)) {
            String sharedPrefix = sharedGroupScope(group, values.keySet());
            if (sharedPrefix != null) {
                prefix = sharedPrefix;
            }
        }
        Map<String, String> scoped = new LinkedHashMap<>();
        try {
            for (Map.Entry<String, String> entry : values.entrySet()) {
                String key = entry.getKey();
                String scopedKey = key.startsWith(prefix)
                        ? key.substring(prefix.length()) : key;
                if (scopedKey.isEmpty()
                        || scoped.putIfAbsent(scopedKey, entry.getValue()) != null) {
                    throw discoveryFailure();
                }
            }
            return scoped;
        } catch (RuntimeException exception) {
            scoped.clear();
            throw exception;
        }
    }

    private String sharedGroupScope(String group, Set<String> keys) {
        String groupPrefix = group + '.';
        String sharedPrefix = null;
        for (String key : keys) {
            if (key == null || !key.startsWith(groupPrefix)) {
                return null;
            }
            int fieldSeparator = key.lastIndexOf('.');
            if (fieldSeparator <= groupPrefix.length()) {
                return null;
            }
            String candidate = key.substring(0, fieldSeparator + 1);
            if (sharedPrefix == null) {
                sharedPrefix = candidate;
            } else if (!sharedPrefix.equals(candidate)) {
                return null;
            }
        }
        return sharedPrefix;
    }

    private boolean containsPrefix(Set<String> keys, String prefix) {
        for (String key : keys) {
            if (key != null && key.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private void requireSource(
            SourceLocator source, AliyunCredentialDomain domain) {
        if (source == null) {
            throw new BizException(UNSUPPORTED_TYPE);
        }
        if (domain == AliyunCredentialDomain.TEST) {
            policy.requireAllowed(source.getRegionId(), source.getInstanceName(),
                    source.getNamespace(), source.getGroup());
        }
        policy.requireConnectionDataId(source.getDataId());
        String expectedSourceKey = physicalSourceKey(
                source.getRegionId(), source.getInstanceId(), source.getNamespaceId(),
                source.getGroup(), source.getDataId());
        if (!expectedSourceKey.equals(source.getConnectionSourceKey())) {
            // 73 轮诊断：产线 reveal 400 无法定位是哪一环失配，落 WARN 留痕
            log.warn("[LOCATOR-MISMATCH] sourceKey mismatch expected={} actual={} region={} instance={} ns={} group={} dataId={}",
                    expectedSourceKey, source.getConnectionSourceKey(),
                    source.getRegionId(), source.getInstanceId(), source.getNamespaceId(),
                    source.getGroup(), source.getDataId());
            throw new BizException(INVALID_LOCATOR);
        }
        String expectedConnectionId = connectionId(
                expectedSourceKey, source.getInstanceName(), source.getNamespace(),
                source.getConfigFormat(), source.getCategory(), source.getProductType());
        if (!expectedConnectionId.equals(source.getConnectionId())) {
            log.warn("[LOCATOR-MISMATCH] connectionId mismatch expected={} actual={}",
                    expectedConnectionId, source.getConnectionId());
            throw new BizException(INVALID_LOCATOR);
        }
        String detectedType = typeDetector.detect(source.getDataId()).orElse("UNKNOWN");
        if ("UNKNOWN".equals(detectedType)
                || !detectedType.equals(source.getProductType())
                || !category(detectedType).equals(source.getCategory())) {
            throw new BizException(UNSUPPORTED_TYPE);
        }
    }

    private boolean isAllowedDataId(String dataId) {
        try {
            policy.requireConnectionDataId(dataId);
            return true;
        } catch (BizException exception) {
            return false;
        }
    }

    private boolean matches(InfrastructureConnectionQuery query, SourceLocator source) {
        if (!matchesGroupFilter(query.getGroups(), source.getGroup())
                || !matchesFilter(query.getCategories(), source.getCategory())
                || !matchesFilter(query.getProductTypes(), source.getProductType())) {
            return false;
        }
        String keyword = normalize(query.getKeyword());
        return keyword.isEmpty()
                || contains(source.getRegionId(), keyword)
                || contains(source.getInstanceName(), keyword)
                || contains(source.getNamespace(), keyword)
                || contains(source.getGroup(), keyword)
                || contains(source.getDataId(), keyword)
                || contains(source.getCategory(), keyword)
                || contains(source.getProductType(), keyword);
    }

    private boolean matchesGroupFilter(List<String> filters, String value) {
        if (filters == null || filters.isEmpty()) {
            return true;
        }
        String normalizedValue = normalize(value);
        return filters.stream().anyMatch(filter -> {
            String normalizedFilter = normalize(filter);
            return WILDCARD_GROUP.equals(normalizedFilter)
                    || normalizedFilter.equals(normalizedValue);
        });
    }

    private boolean matchesFilter(List<String> filters, String value) {
        if (filters == null || filters.isEmpty()) {
            return true;
        }
        String normalizedValue = normalize(value);
        return filters.stream().anyMatch(filter -> normalize(filter).equals(normalizedValue));
    }

    private List<String> narrow(List<String> allowed, List<String> requested) {
        List<String> configured = allowed == null ? Collections.emptyList() : allowed;
        if (requested == null || requested.isEmpty()) {
            return new ArrayList<>(configured);
        }
        List<String> narrowed = new ArrayList<>();
        for (String value : configured) {
            if (matchesFilter(requested, value)) {
                narrowed.add(value);
            }
        }
        return narrowed;
    }

    private List<String> discoveryGroups(
            MseCluster cluster, List<String> allowed, List<String> requested) {
        InfrastructureModuleProperties.NacosDataPlaneInstance runtime = fixedRuntime(cluster);
        List<String> instanceGroups = runtime == null ? Collections.emptyList()
                : runtime.getGroups();
        if (instanceGroups != null && !instanceGroups.isEmpty()) {
            requireValidConfiguredAllowlist(instanceGroups);
            policy.requireNonProduction(instanceGroups);
            if (instanceGroups.contains(WILDCARD_GROUP)) {
                return Collections.singletonList(WILDCARD_GROUP);
            }
            return narrow(instanceGroups, requested);
        }
        if (allowed != null && allowed.contains(WILDCARD_GROUP)) {
            return Collections.singletonList(WILDCARD_GROUP);
        }
        return runtime == null
                ? narrow(allowed, requested)
                : narrow(Collections.singletonList("public"), requested);
    }

    private InfrastructureModuleProperties.NacosDataPlaneInstance fixedRuntime(
            MseCluster cluster) {
        for (InfrastructureModuleProperties.NacosDataPlaneInstance runtime
                : properties.getNacosDataPlaneInstances().values()) {
            if (!runtime.isEnabled()
                    || !cluster.getName().equals(runtime.getInstanceName())
                    || (!isBlank(runtime.getRegionId())
                    && !cluster.getRegionId().equals(runtime.getRegionId()))
                    || (!isBlank(runtime.getInstanceId())
                    && !cluster.getInstanceId().equals(runtime.getInstanceId()))) {
                continue;
            }
            return runtime;
        }
        return null;
    }

    private AliyunCredentialDomain credentialDomain(SourceLocator source) {
        if (source == null) {
            return AliyunCredentialDomain.TEST;
        }
        AliyunCredentialDomain matchedDomain = null;
        for (InfrastructureModuleProperties.NacosDataPlaneInstance registration
                : properties.getNacosDataPlaneInstances().values()) {
            if (!matchesRegistration(source, registration)) {
                continue;
            }
            AliyunCredentialDomain current = domainForEnvironment(registration.getEnvironment());
            if (current == null || matchedDomain != null) {
                throw new BizException(INVALID_LOCATOR);
            }
            matchedDomain = current;
        }
        return matchedDomain == null ? AliyunCredentialDomain.TEST : matchedDomain;
    }

    private boolean matchesRegistration(
            SourceLocator source,
            InfrastructureModuleProperties.NacosDataPlaneInstance registration) {
        if (registration == null || !registration.isEnabled()
                || !source.getRegionId().equals(registration.getRegionId())
                || !source.getInstanceId().equals(registeredInstanceId(registration))
                || !source.getInstanceName().equals(registration.getInstanceName())
                || !registeredNamespaceIds(registration).contains(source.getNamespaceId())) {
            return false;
        }
        List<String> groups = registration.getGroups();
        return groups == null || groups.isEmpty()
                ? "public".equals(source.getGroup())
                : groups.stream().anyMatch(group ->
                InfrastructureConnectionPolicy.matchesConfiguredGroup(
                        group, source.getGroup()));
    }

    private boolean isProductionRegistration(
            InfrastructureModuleProperties.NacosDataPlaneInstance registration) {
        return registration != null
                && registration.isEnabled()
                && domainForEnvironment(registration.getEnvironment())
                == AliyunCredentialDomain.PROD;
    }

    private AliyunCredentialDomain domainForEnvironment(String environment) {
        String normalized = normalize(environment);
        if ("dev".equals(normalized) || "qa".equals(normalized)
                || "uat".equals(normalized)) {
            return AliyunCredentialDomain.TEST;
        }
        if ("prd".equals(normalized) || "prod".equals(normalized)
                || "production".equals(normalized)) {
            return AliyunCredentialDomain.PROD;
        }
        return null;
    }

    private String registeredInstanceId(
            InfrastructureModuleProperties.NacosDataPlaneInstance registration) {
        if (registration == null) {
            return "";
        }
        if (!isBlank(registration.getInstanceId())) {
            return registration.getInstanceId();
        }
        Matcher matcher = MSE_SERVER_ADDRESS.matcher(
                registration.getServerAddress() == null
                        ? "" : registration.getServerAddress());
        return matcher.matches() ? matcher.group(1) : "";
    }

    private List<String> registeredNamespaceIds(
            InfrastructureModuleProperties.NacosDataPlaneInstance registration) {
        if (registration == null) {
            return Collections.emptyList();
        }
        List<String> namespaceIds = registration.getNamespaceIds();
        if (namespaceIds != null && !namespaceIds.isEmpty()) {
            return namespaceIds;
        }
        return isBlank(registration.getNamespaceId())
                ? Collections.emptyList()
                : Collections.singletonList(registration.getNamespaceId());
    }

    private void rejectProductionConfiguredAllowlists() {
        requireValidConfiguredAllowlist(properties.getRegions());
        requireValidConfiguredAllowlist(properties.getInstances());
        requireValidConfiguredAllowlist(properties.getNamespaces());
        requireValidConfiguredAllowlist(properties.getGroups());
        policy.requireNonProduction(properties.getRegions());
        policy.requireNonProduction(properties.getInstances());
        policy.requireNonProduction(properties.getNamespaces());
        policy.requireNonProduction(properties.getGroups());
    }

    private void requireValidConfiguredAllowlist(List<String> values) {
        if (values == null) {
            throw new BizException(INVALID_ALLOWLIST);
        }
        Set<String> unique = new HashSet<>();
        for (String value : values) {
            if (value == null
                    || value.trim().isEmpty()
                    || !value.equals(value.trim())
                    || !unique.add(value)) {
                throw new BizException(INVALID_ALLOWLIST);
            }
        }
    }

    private String category(String productType) {
        if ("MYSQL".equals(productType)
                || "POLARDB_MYSQL".equals(productType)
                || "POSTGRESQL".equals(productType)
                || "POLARDB_POSTGRESQL".equals(productType)
                || "ORACLE".equals(productType)
                || "SQLSERVER".equals(productType)) {
            return "DATABASE";
        }
        if ("REDIS".equals(productType)) {
            return "CACHE";
        }
        if ("ELASTICSEARCH".equals(productType)) {
            return "SEARCH";
        }
        if ("KAFKA".equals(productType)
                || "ROCKETMQ".equals(productType)
                || "RABBITMQ".equals(productType)) {
            return "MESSAGE_QUEUE";
        }
        if ("MILVUS".equals(productType)) {
            return "VECTOR_DATABASE";
        }
        if ("OSS".equals(productType)) {
            return "OBJECT_STORAGE";
        }
        if ("CANAL".equals(productType) || "KETTLEPACK".equals(productType)) {
            return "DATA_PIPELINE";
        }
        if ("DINGTALK".equals(productType)) {
            return "INTEGRATION";
        }
        return "UNKNOWN";
    }

    private String physicalSourceKey(String regionId,
                                     String instanceId,
                                     String namespaceId,
                                     String group,
                                     String dataId) {
        // 75 轮：算法提取到 InfrastructureSourceKeyDigest——快照行读侧（toLocator）
        // 重算旧摘要键时必须与这里逐字节同构，共享单实现防漂移
        return InfrastructureSourceKeyDigest.digest(
                regionId, instanceId, namespaceId, group, dataId);
    }

    private String connectionId(String sourceKey,
                                String instanceName,
                                String namespace,
                                String configFormat,
                                String category,
                                String productType) {
        return "infra-" + InfrastructureSourceKeyDigest.digest(
                sourceKey, instanceName, namespace, configFormat, category, productType);
    }

    private boolean contains(String value, String keyword) {
        return normalize(value).contains(keyword);
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}

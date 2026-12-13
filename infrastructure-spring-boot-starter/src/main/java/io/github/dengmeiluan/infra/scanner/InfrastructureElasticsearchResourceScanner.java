package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.ElasticsearchCatalogDataPlane;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCloudEnvironmentResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceIdentityValidator;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanCacheBudget;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.catalog.SafeResourceAttributeValidator;
import io.github.dengmeiluan.infra.catalog.ScannedInfrastructureResource;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/** Closed, read-only Elasticsearch scanner with NACOS data-plane deep scan. */
@Component
public class InfrastructureElasticsearchResourceScanner implements InfrastructureResourceScanner {
    private static final Logger log = LoggerFactory.getLogger(
            InfrastructureElasticsearchResourceScanner.class);
    private static final Set<InfrastructureResourceType> RESOURCE_TYPES =
            Collections.unmodifiableSet(EnumSet.of(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.INDEX,
                    InfrastructureResourceType.ALIAS,
                    InfrastructureResourceType.DATA_STREAM));

    private final AliyunCloudInventoryGateway cloudGateway;
    private final InfrastructureResourcePolicy policy;
    private final InfrastructureConnectionResolver resolver;
    private final ElasticsearchCatalogDataPlane dataPlane;
    private final InfrastructureModuleProperties properties;
    private final InfrastructureResourceIdentityValidator identityValidator =
            new InfrastructureResourceIdentityValidator();
    private final InfrastructureResourceKeyFactory keyFactory =
            new InfrastructureResourceKeyFactory();
    private final SafeResourceAttributeValidator attributeValidator =
            new SafeResourceAttributeValidator();
    /**
     * 2026-09-15 签名跳过（GC 治理延伸）：索引/别名/数据流名称清单签名与上一轮一致
     * 且 TTL 内 → 直接复用上一轮资源，跳过详列枚举。大集群详列曾打满 30s 协调器
     * 超时（elapsedMs=30053）成为 CPU 波峰。TTL 与上限共用
     * scan-structure-skip-ttl-seconds（默认 1800，<=0 关闭跳过）。
     */
    private final ConcurrentHashMap<String, CachedEsScan> esScanCache =
            new ConcurrentHashMap<>();
    /** 手动刷新穿透标记：ThreadLocal 防并发扫描的源互相串扰（scan 全程同线程）。 */
    private final ThreadLocal<Boolean> forceRescan = new ThreadLocal<>();
    /**
     * 2026-12-07 内存治理（与协调器批次复用缓存同批修复）：esScanCache 原先无条目上限、
     * 无总量上限、过期条目永不移除（TTL 关闭时也照写不读），整源资源对象一直钉在堆里。
     * 生产 OOM 证据见 InfrastructureScanCacheBudget。现：写入时主动清过期、条目数 256 +
     * 资源总量 scan-batch-reuse-max-total-resources 双预算，超出按缓存时间从旧到新淘汰。
     */
    private final Object esScanCacheLock = new Object();
    private static final int ES_SCAN_CACHE_MAX_ENTRIES = 256;

    public InfrastructureElasticsearchResourceScanner(
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourcePolicy policy,
            InfrastructureConnectionResolver resolver,
            ElasticsearchCatalogDataPlane dataPlane,
            InfrastructureModuleProperties properties) {
        if (cloudGateway == null || policy == null || resolver == null
                || dataPlane == null || properties == null) {
            throw new IllegalArgumentException("Elasticsearch scanner dependencies are required");
        }
        this.cloudGateway = cloudGateway;
        this.policy = policy;
        this.resolver = resolver;
        this.dataPlane = dataPlane;
        this.properties = properties;
    }

    /** ES 源签名缓存条目：仅最近一次详列成功的成果（含 INSTANCE 行）。 */
    private static final class CachedEsScan {
        final String signatureSha;
        final List<ScannedInfrastructureResource> resources;
        final Instant cachedAt;

        CachedEsScan(String signatureSha,
                     List<ScannedInfrastructureResource> resources,
                     Instant cachedAt) {
            this.signatureSha = signatureSha;
            this.resources = Collections.unmodifiableList(resources);
            this.cachedAt = cachedAt;
        }
    }

    private boolean esSkipTtlEnabled() {
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        return catalog != null && catalog.getScanStructureSkipTtlSeconds() > 0;
    }

    private boolean withinEsSkipTtl(CachedEsScan cached) {
        if (!esSkipTtlEnabled()) {
            return false;
        }
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        long ttl = catalog == null ? 1800 : catalog.getScanStructureSkipTtlSeconds();
        long ageSeconds = Duration.between(cached.cachedAt, Instant.now()).getSeconds();
        return ageSeconds <= ttl;
    }

    /** 2026-12-07：ES 签名复用缓存写入（清过期 + 双预算淘汰），见 esScanCacheLock 注释。 */
    private void storeEsScan(String sourceKey, CachedEsScan entry) {
        if (!esSkipTtlEnabled()) {
            // TTL 关闭时命中判定恒 false，缓存只写不读——不再持有任何条目。
            esScanCache.clear();
            return;
        }
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        int maxTotal = catalog == null ? 0 : Math.max(0, catalog.getScanBatchReuseMaxTotalResources());
        if (maxTotal > 0 && entry.resources.size() > maxTotal) {
            log.info("[ES-DEEP-SCAN] skip signature cache: resources exceed total budget "
                    + "sourceKey={} resources={} totalBudget={}",
                    sourceKey, entry.resources.size(), maxTotal);
            esScanCache.remove(sourceKey);
            return;
        }
        synchronized (esScanCacheLock) {
            int expired = InfrastructureScanCacheBudget.purgeExpired(
                    esScanCache, cached -> !withinEsSkipTtl(cached));
            esScanCache.put(sourceKey, entry);
            int evicted = InfrastructureScanCacheBudget.evictOldestOverBudget(
                    esScanCache,
                    cached -> cached.cachedAt,
                    cached -> cached.resources.size(),
                    ES_SCAN_CACHE_MAX_ENTRIES,
                    maxTotal,
                    sourceKey);
            if (expired > 0 || evicted > 0) {
                log.info("[ES-DEEP-SCAN] signature cache trimmed expired={} evicted={} entries={}",
                        expired, evicted, esScanCache.size());
            }
        }
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.ELASTICSEARCH);
    }

    /**
     * 2026-11-24 手动刷新：本轮跳过 ES 清单签名复用，全量详列。
     * 自动扫描仍走 2 参版本继续复用（大集群详列曾打满 30s 协调器超时）。
     */
    @Override
    public InfrastructureScanBatch scan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes,
            Consumer<InfrastructureScanProgress> progressObserver,
            boolean bypassReuseCaches) {
        if (!bypassReuseCaches) {
            return scan(source, requestedResourceTypes);
        }
        forceRescan.set(Boolean.TRUE);
        try {
            log.info("[ES-DEEP-SCAN] manual refresh bypasses signature-skip sourceKey={}",
                    source == null ? "null" : source.getSourceKey());
            return scan(source, requestedResourceTypes);
        } finally {
            forceRescan.remove();
        }
    }

    @Override
    public InfrastructureScanBatch scan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes) {
        Instant started = Instant.now();
        log.info("[ES-SCAN] scan called sourceKey={} provider={} env={} requested={}",
                source == null ? "null" : source.getSourceKey(),
                source == null ? "null" : source.getProviderType(),
                source == null ? "null" : source.getEnvironment(),
                requestedResourceTypes);
        Set<InfrastructureResourceType> requested =
                validateRequested(source, requestedResourceTypes);
        InfrastructureCatalogErrorCode policyError = scheduledPolicyError(source, requested);
        if (policyError != null) {
            log.warn("[ES-SCAN] policy rejected sourceKey={} error={}",
                    source.getSourceKey(), policyError);
            return InfrastructureScanBatch.failed(policyError, started);
        }
        if (source.getProviderType() == InfrastructureProviderType.SELF_HOSTED) {
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
        }
        if (source.getProviderType() != InfrastructureProviderType.ALIYUN
                && source.getProviderType() != InfrastructureProviderType.NACOS) {
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
        }

        List<ScannedInfrastructureResource> resources = new ArrayList<>();
        resources.add(sourceInstance(source));
        Set<InfrastructureResourceType> deep = EnumSet.copyOf(requested);
        deep.remove(InfrastructureResourceType.INSTANCE);
        if (deep.isEmpty()) {
            return InfrastructureScanBatch.success(resources, started, elapsed(started));
        }
        if (source.getProviderType() == InfrastructureProviderType.NACOS) {
            return nacosDeepScan(resources, source, deep, started);
        }
        // ALIYUN: the typed gateway exposes no ES index/alias methods yet; fail closed.
        return InfrastructureScanBatch.partial(resources,
                InfrastructureCatalogErrorCode.SOURCE_DISABLED, started, elapsed(started));
    }

    /**
     * 轻量探针（2026-09-15）：仅拉名称版清单拼结构签名，不做详列。
     * 名单为空视为探针失败（fail-closed 语义与详列一致），返回 null 退回全量详列。
     */
    private String esProbeSignature(String baseUri, String username,
                                    char[] password, int timeout,
                                    Set<InfrastructureResourceType> deep) {
        StringBuilder signal = new StringBuilder();
        boolean any = false;
        if (deep.contains(InfrastructureResourceType.INDEX)) {
            List<String> names = dataPlane.listIndices(baseUri, username, password, timeout);
            if (names == null) {
                return null;
            }
            List<String> sorted = new ArrayList<>(names);
            java.util.Collections.sort(sorted);
            for (String name : sorted) {
                signal.append('I').append('#').append(name).append('\n');
                any = true;
            }
        }
        if (deep.contains(InfrastructureResourceType.ALIAS)) {
            List<String> names = dataPlane.listAliases(baseUri, username, password, timeout);
            if (names == null) {
                return null;
            }
            List<String> sorted = new ArrayList<>(names);
            java.util.Collections.sort(sorted);
            for (String name : sorted) {
                signal.append('A').append('#').append(name).append('\n');
                any = true;
            }
        }
        if (deep.contains(InfrastructureResourceType.DATA_STREAM)) {
            List<String> names = dataPlane.listDataStreams(baseUri, username, password, timeout);
            if (names == null) {
                return null;
            }
            List<String> sorted = new ArrayList<>(names);
            java.util.Collections.sort(sorted);
            for (String name : sorted) {
                signal.append('D').append('#').append(name).append('\n');
                any = true;
            }
        }
        return any ? sha256Hex(signal.toString()) : null;
    }

    private static String sha256Hex(String text) {
        try {
            java.security.MessageDigest digest =
                    java.security.MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hashed.length * 2);
            for (byte b : hashed) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16))
                        .append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private InfrastructureScanBatch nacosDeepScan(
            List<ScannedInfrastructureResource> resources,
            InfrastructureSource source,
            Set<InfrastructureResourceType> deep,
            Instant started) {
        if (!isTestEnvironment(source.getEnvironment())
                || source.getConnectionLocator() == null) {
            log.warn("[ES-DEEP-SCAN] skipped sourceKey={} environment={} hasLocator={}",
                    source.getSourceKey(), source.getEnvironment(),
                    source.getConnectionLocator() != null);
            return InfrastructureScanBatch.partial(resources,
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, started, elapsed(started));
        }
        InfrastructureCatalogErrorCode error;
        String[] sigHolder = new String[1];
        try {
            error = resolver.withResolvedConnection(
                    source.getConnectionLocator(), connection -> {
                        if (connection == null) {
                            log.warn("[ES-DEEP-SCAN] resolved connection is NULL sourceKey={}",
                                    source.getSourceKey());
                            return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                        }
                        Map<String, String> fields = connection.getSafeFields();
                        String baseUri = esBaseUri(fields);
                        if (baseUri == null) {
                            log.warn("[ES-DEEP-SCAN] base uri unavailable sourceKey={} fieldKeys={}",
                                    source.getSourceKey(), fields.keySet());
                            return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                        }
                        String username = fields.get("username");
                        char[] password = connection.supportsReveal("password")
                                ? connection.reveal("password").toCharArray()
                                : new char[0];
                        try {
                            int timeout = properties.getVerification()
                                    .getOperationTimeoutSeconds();
                            // 轻量探针：名称版清单（窄 _cat 调用）拼签名，与上一轮一致
                            // 且 TTL 内 → 复用上一轮资源，跳过详列枚举（GC 治理）。
                            CachedEsScan cached = Boolean.TRUE.equals(forceRescan.get())
                                    ? null : esScanCache.get(source.getSourceKey());
                            if (cached != null && withinEsSkipTtl(cached)) {
                                String probeSig = esProbeSignature(baseUri, username,
                                        password, timeout, deep);
                                if (probeSig != null && probeSig.equals(cached.signatureSha)) {
                                    log.info("[ES-DEEP-SCAN] structure unchanged, skip detailed "
                                            + "enumeration sourceKey={} resources={} ageSeconds={}",
                                            source.getSourceKey(), cached.resources.size(),
                                            Duration.between(cached.cachedAt, Instant.now())
                                                    .getSeconds());
                                    // 2026-10-20 修复：缓存条目含上一轮 INSTANCE 行（put 时入口行
                                    // 已入列），原样 addAll 会与本轮入口行同 type+name 重复，
                                    // toEntities 按 resourceKey 去重即抛 INVALID_REQUEST、整批被拒
                                    // ——只并入深度行，INSTANCE 以本轮入口行为准。
                                    for (ScannedInfrastructureResource cachedResource : cached.resources) {
                                        if (cachedResource.getResourceType()
                                                != InfrastructureResourceType.INSTANCE) {
                                            resources.add(cachedResource);
                                        }
                                    }
                                    sigHolder[0] = probeSig;
                                    return null;
                                }
                            }
                            log.info("[ES-DEEP-SCAN] starting enumeration sourceKey={} base={} "
                                    + "timeoutSeconds={}", source.getSourceKey(), baseUri, timeout);
                            if (deep.contains(InfrastructureResourceType.INDEX)) {
                                // 2026-09-01 元信息增强：详列版本带健康/分片/文档数/存储/UUID，
                                // validator 白名单（health/primaryShards/replicaShards/docsCount/
                                // storeSize/uuid）放行后进 safe_attributes
                                java.util.List<java.util.Map<String, String>> indexDetails =
                                        dataPlane.listIndicesDetailed(baseUri, username,
                                                password, timeout);
                                log.info("[ES-DEEP-SCAN] indicesDetailed={} sourceKey={}",
                                        indexDetails == null ? -1 : indexDetails.size(), source.getSourceKey());
                                appendIndexResources(resources, indexDetails);
                                // 临时诊断：收录后 resources 计数（闭环后移除）
                                log.info("[ES-DEEP-SCAN] after-index-append resources={} first={}",
                                        resources.size(),
                                        resources.size() > 1
                                                ? resources.get(1).getResourceName() : "n/a");
                            }
                            if (deep.contains(InfrastructureResourceType.ALIAS)) {
                                // 2026-09-01 元信息增强：详列版本带 indexCount（别名→所属索引计数）
                                java.util.List<java.util.Map<String, String>> aliasDetails =
                                        dataPlane.listAliasesDetailed(baseUri, username,
                                                password, timeout);
                                log.info("[ES-DEEP-SCAN] aliasesDetailed={} sourceKey={}",
                                        aliasDetails == null ? -1 : aliasDetails.size(), source.getSourceKey());
                                appendResourceMaps(resources, InfrastructureResourceType.ALIAS,
                                        "alias", aliasDetails);
                            }
                            if (deep.contains(InfrastructureResourceType.DATA_STREAM)) {
                                // 2026-09-01 元信息增强：数据流代际/后备索引数
                                java.util.List<java.util.Map<String, String>> streamDetails =
                                        dataPlane.listDataStreamsDetailed(baseUri, username,
                                                password, timeout);
                                log.info("[ES-DEEP-SCAN] dataStreamsDetailed={} sourceKey={}",
                                        streamDetails == null ? -1 : streamDetails.size(), source.getSourceKey());
                                appendResourceMaps(resources, InfrastructureResourceType.DATA_STREAM,
                                        "name", streamDetails);
                            }
                            // 成功轮：写缓存（含本次探针签名），下轮据此签名跳过
                            sigHolder[0] = esProbeSignature(baseUri, username,
                                    password, timeout, deep);
                            if (sigHolder[0] != null) {
                                storeEsScan(source.getSourceKey(),
                                        new CachedEsScan(sigHolder[0], resources,
                                                Instant.now()));
                            }
                            return null;
                        } finally {
                            Arrays.fill(password, '\0');
                        }
                    });
        } catch (InfrastructureCatalogException exception) {
            // 2026-09-18 降噪批（与 DB scanner 同口径）：不可达/枚举失败是运行态，
            // 降 WARN 不进 ERROR 告警面板；顺带补上堆栈便于追查。
            log.warn("[ES-DEEP-SCAN] catalog exception sourceKey={} code={} msg={}",
                    source.getSourceKey(), exception.getErrorCode(), exception.getMessage(),
                    exception);
            return InfrastructureScanBatch.partial(resources,
                    sourceErrorCode(exception.getErrorCode()), started, elapsed(started));
        } catch (RuntimeException exception) {
            // 2026-09-18 降噪批顺带补堆栈（原只打 message 难定位）；
            // 未分类 RuntimeException 兜底保持 ERROR（真缺陷信号）。
            log.error("[ES-DEEP-SCAN] runtime exception sourceKey={} type={} msg={}",
                    source.getSourceKey(), exception.getClass().getSimpleName(),
                    exception.getMessage(), exception);
            return InfrastructureScanBatch.partial(resources,
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL, started, elapsed(started));
        }
        log.info("[ES-DEEP-SCAN] finished sourceKey={} error={} resourceCount={} elapsedMs={}",
                source.getSourceKey(), error, resources.size(), elapsed(started));
        return error == null
                ? InfrastructureScanBatch.success(resources, started, elapsed(started))
                : InfrastructureScanBatch.partial(resources, error, started, elapsed(started));
    }

    @Override
    public io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO indexMapping(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        validateTarget(source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        if (target.getResourceType() != InfrastructureResourceType.INDEX) {
            throw invalidRequest();
        }
        if (source.getConnectionLocator() == null) {
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return resolver.withResolvedConnection(source.getConnectionLocator(), connection -> {
            if (connection == null) {
                throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            Map<String, String> fields = connection.getSafeFields();
            String baseUri = esBaseUri(fields);
            if (baseUri == null) {
                throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            char[] password = connection.supportsReveal("password")
                    ? connection.reveal("password").toCharArray()
                    : new char[0];
            try {
                // 1.0.19：完整定义（mappings+settings）服务端 pretty-print（用户实测：mapping 要格式化、settings 缺失）
                String mapping = dataPlane.getIndexDefinition(baseUri, fields.get("username"), password,
                        properties.getVerification().getOperationTimeoutSeconds(),
                        target.getResourceName());
                return new io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO(
                        mapping == null ? "" : mapping);
            } finally {
                java.util.Arrays.fill(password, '\0');
            }
        });
    }

    private static String esBaseUri(Map<String, String> fields) {
        String uris = fields.get("uris");
        if (!hasText(uris)) {
            return null;
        }
        String first = uris.split(",", -1)[0].trim();
        String scheme = fields.get("scheme");
        if (hasText(scheme) && !first.startsWith(scheme + "://")) {
            first = scheme + "://" + first;
        }
        return first;
    }

    /** 2026-09-01：INDEX 详列收录——每行 KV 直接作为 safe_attributes（validator 过滤未声明键）。 */
    private void appendIndexResources(
            List<ScannedInfrastructureResource> resources,
            java.util.List<java.util.Map<String, String>> indexRows) {
        if (indexRows == null) {
            throw sourcePartial();
        }
        Set<String> identities = new java.util.LinkedHashSet<>();
        for (java.util.Map<String, String> row : indexRows) {
            String name = row.get("index");
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            // index 键是行标识不是属性——不剥离会被 validator 白名单拒绝
            java.util.Map<String, String> attributes = new java.util.LinkedHashMap<>(row);
            attributes.remove("index");
            ScannedInfrastructureResource resource;
            try {
                resource = ScannedInfrastructureResource.builder()
                        .resourceType(InfrastructureResourceType.INDEX)
                        .resourceName(name)
                        .parentPath(null)
                        .safeAttributes(attributeValidator.validate(
                                InfrastructureProductType.ELASTICSEARCH,
                                InfrastructureResourceType.INDEX,
                                attributes))
                        .build();
            } catch (RuntimeException rejected) {
                // 2026-09-01 产线实证：_cat health 为小写被 closed 规则拒绝——单行
                // 校验失败降级收录名字，行不丢（大写规范化已在 dataPlane 侧处理）
                resource = ScannedInfrastructureResource.builder()
                        .resourceType(InfrastructureResourceType.INDEX)
                        .resourceName(name)
                        .parentPath(null)
                        .safeAttributes(java.util.Collections.emptyMap())
                        .build();
            }
            identityValidator.validateResource(resource);
            String identity = resource.getResourceType() + "\u0000" + resource.getResourceName();
            if (identities.add(identity)) {
                resources.add(resource);
            }
        }
    }

    /** 2026-09-01 元信息增强：详列行通用收录——nameKey 取资源名，其余键过 validator 白名单。 */
    private void appendResourceMaps(
            List<ScannedInfrastructureResource> resources,
            InfrastructureResourceType type,
            String nameKey,
            java.util.List<java.util.Map<String, String>> rows) {
        if (rows == null) {
            throw sourcePartial();
        }
        Set<String> identities = new java.util.LinkedHashSet<>();
        for (java.util.Map<String, String> row : rows) {
            String name = row.get(nameKey);
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            ScannedInfrastructureResource resource;
            try {
                resource = ScannedInfrastructureResource.builder()
                        .resourceType(type)
                        .resourceName(name)
                        .parentPath(null)
                        .safeAttributes(attributeValidator.validate(
                                InfrastructureProductType.ELASTICSEARCH, type,
                                stripNameKey(row, nameKey)))
                        .build();
            } catch (RuntimeException rejected) {
                // 属性校验失败降级收录名字，行不丢
                resource = ScannedInfrastructureResource.builder()
                        .resourceType(type)
                        .resourceName(name)
                        .parentPath(null)
                        .safeAttributes(java.util.Collections.emptyMap())
                        .build();
            }
            identityValidator.validateResource(resource);
            String identity = type + "\u0000" + name;
            if (identities.add(identity)) {
                resources.add(resource);
            }
        }
    }

    /** name 键是行标识不是属性——不剥离会被 validator 白名单拒绝（同 INDEX 分支的 index 键）。 */
    private static java.util.Map<String, String> stripNameKey(
            java.util.Map<String, String> row, String nameKey) {
        java.util.Map<String, String> attributes = new java.util.LinkedHashMap<>(row);
        attributes.remove(nameKey);
        return attributes;
    }

    private void appendStrings(
            List<ScannedInfrastructureResource> resources,
            InfrastructureResourceType type,
            List<String> values) {
        if (values == null) {
            throw sourcePartial();
        }
        Set<String> identities = new java.util.LinkedHashSet<>();
        for (String value : values) {
            if (value == null || value.trim().isEmpty()) {
                continue;
            }
            ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                    .resourceType(type)
                    .resourceName(value)
                    .parentPath(null)
                    .safeAttributes(attributeValidator.validate(
                            InfrastructureProductType.ELASTICSEARCH, type,
                            Collections.emptyMap()))
                    .build();
            identityValidator.validateResource(resource);
            String identity = resource.getResourceType() + "\u0000" + resource.getResourceName();
            if (identities.add(identity)) {
                resources.add(resource);
            }
        }
    }

    private static boolean isTestEnvironment(String value) {
        // 政策修订（2026-08-21 产品 owner 确认）：生产环境带写权限的连接允许
        // 元数据扫描（资源定位/生成）——本扫描器对源只发元数据读（listTopics/
        // describeTopics 等），结构性无写。prod 与 dev/qa/uat 同等放行。
        if (!hasText(value)) {
            return false;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return "DEV".equals(normalized) || "QA".equals(normalized)
                || "UAT".equals(normalized) || "PROD".equals(normalized);
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    @Override
    public InfrastructureVerificationResult verify(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureVerifyScope scope) {
        Instant started = Instant.now();
        validateTarget(source, target, scope);
        if (scope == InfrastructureVerifyScope.ALL_LOCATIONS) {
            throw invalidRequest();
        }
        InfrastructureCatalogErrorCode policyError = scheduledPolicyError(
                source, Collections.singleton(target.getResourceType()));
        if (policyError != null) {
            return result(source, target, InfrastructureVerificationStatus.FAILED,
                    policyError, null, started);
        }
        if (source.getProviderType() != InfrastructureProviderType.ALIYUN
                || target.getResourceType() != InfrastructureResourceType.INSTANCE) {
            return result(source, target, InfrastructureVerificationStatus.FAILED,
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, null, started);
        }

        try {
            Optional<CloudInfrastructureInstance> found = cloudGateway.findInstance(
                    InfrastructureCloudEnvironmentResolver.credentialEnvironment(source),
                    source.getRegionId(),
                    InfrastructureProductType.ELASTICSEARCH,
                    source.getInstanceId());
            if (found == null) {
                throw sourcePartial();
            }
            if (!found.isPresent()) {
                return result(source, target, InfrastructureVerificationStatus.NOT_FOUND,
                        InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, null, started);
            }
            CloudInfrastructureInstance value = found.get();
            if (!source.getInstanceId().equals(value.getInstanceId())) {
                throw sourcePartial();
            }
            ScannedInfrastructureResource resource;
            try {
                resource = cloudInstance(value);
            } catch (InfrastructureCatalogException exception) {
                throw sourcePartial();
            }
            return resourceMatches(target, source, resource)
                    ? result(source, target, InfrastructureVerificationStatus.FOUND,
                    null, resource, started)
                    : result(source, target, InfrastructureVerificationStatus.NOT_FOUND,
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, null, started);
        } catch (InfrastructureCatalogException exception) {
            return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                    sourceErrorCode(exception.getErrorCode()), null, started);
        } catch (RuntimeException exception) {
            return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL, null, started);
        }
    }

    private Set<InfrastructureResourceType> validateRequested(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requested) {
        validateSource(source);
        if (requested == null || requested.isEmpty() || requested.contains(null)) {
            throw invalidRequest();
        }
        Set<InfrastructureResourceType> result =
                EnumSet.noneOf(InfrastructureResourceType.class);
        for (InfrastructureResourceType type : requested) {
            if (!RESOURCE_TYPES.contains(type)) {
                throw invalidRequest();
            }
            result.add(type);
        }
        result.add(InfrastructureResourceType.INSTANCE);
        return result;
    }

    private void validateTarget(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureVerifyScope scope) {
        validateSource(source);
        if (target == null || scope == null
                || target.getProductType() != InfrastructureProductType.ELASTICSEARCH
                || target.getResourceType() == null
                || !RESOURCE_TYPES.contains(target.getResourceType())
                || target.getResourceName() == null
                || target.getResourceName().trim().isEmpty()
                || target.getParentPath() != null
                && !target.getParentPath().trim().isEmpty()) {
            throw invalidRequest();
        }
        identityValidator.validateResource(ScannedInfrastructureResource.builder()
                .resourceType(target.getResourceType()).resourceName(target.getResourceName())
                .parentPath(null).safeAttributes(Collections.emptyMap()).build());
    }

    private void validateSource(InfrastructureSource source) {
        identityValidator.validateSource(source);
        if (source.getProductType() != InfrastructureProductType.ELASTICSEARCH
                || source.getSourceKey() == null
                || !source.getSourceKey().equals(keyFactory.sourceKey(source))) {
            throw invalidRequest();
        }
        attributeValidator.validate(InfrastructureProductType.ELASTICSEARCH,
                InfrastructureResourceType.INSTANCE, source.getSafeAttributes());
    }

    private ScannedInfrastructureResource sourceInstance(InfrastructureSource source) {
        return resource(InfrastructureResourceType.INSTANCE, source.getInstanceId(),
                source.getSafeAttributes());
    }

    private ScannedInfrastructureResource cloudInstance(CloudInfrastructureInstance value) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.putAll(attributeValidator.validate(InfrastructureProductType.ELASTICSEARCH,
                InfrastructureResourceType.INSTANCE, value.getAttributes()));
        put(attributes, "displayName", value.getInstanceName());
        put(attributes, "status", value.getStatus());
        put(attributes, "version", value.getVersion());
        put(attributes, "specification", value.getSpecification());
        return resource(InfrastructureResourceType.INSTANCE, value.getInstanceId(), attributes);
    }

    private ScannedInfrastructureResource resource(
            InfrastructureResourceType type, String name, Map<String, ?> attributes) {
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(type).resourceName(name).parentPath(null)
                .safeAttributes(attributeValidator.validate(
                        InfrastructureProductType.ELASTICSEARCH, type, attributes))
                .build();
        identityValidator.validateResource(resource);
        return resource;
    }

    private boolean resourceMatches(
            InfrastructureVerificationTarget target,
            InfrastructureSource source,
            ScannedInfrastructureResource resource) {
        if (target.getResourceType() != resource.getResourceType()
                || !target.getResourceName().equals(resource.getResourceName())) {
            return false;
        }
        return target.getResourceKey() == null || target.getResourceKey().trim().isEmpty()
                || target.getResourceKey().equals(keyFactory.resourceKey(source, resource));
    }

    private InfrastructureCatalogErrorCode scheduledPolicyError(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requested) {
        try {
            policy.requireScheduledScan(source, requested);
            return null;
        } catch (InfrastructureCatalogException exception) {
            return exception.getErrorCode();
        } catch (RuntimeException exception) {
            return InfrastructureCatalogErrorCode.INTERNAL_ERROR;
        }
    }

    private InfrastructureVerificationResult result(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureVerificationStatus status,
            InfrastructureCatalogErrorCode error,
            ScannedInfrastructureResource resource,
            Instant started) {
        return InfrastructureVerificationResult.builder().status(status)
                .sourceKey(source.getSourceKey()).resourceKey(target.getResourceKey())
                .resource(resource).errorCode(error).attemptedAt(started)
                .durationMillis(elapsed(started)).build();
    }

    private static void put(Map<String, Object> attributes, String name, String value) {
        if (value != null && !value.trim().isEmpty()) {
            attributes.put(name, value);
        }
    }

    private long elapsed(Instant started) {
        return Math.max(0L, System.currentTimeMillis() - started.toEpochMilli());
    }

    private static InfrastructureCatalogErrorCode sourceErrorCode(
            InfrastructureCatalogErrorCode errorCode) {
        if (errorCode == InfrastructureCatalogErrorCode.SOURCE_TIMEOUT
                || errorCode == InfrastructureCatalogErrorCode.SOURCE_BUSY
                || errorCode == InfrastructureCatalogErrorCode.RATE_LIMITED
                || errorCode == InfrastructureCatalogErrorCode.SOURCE_PARTIAL
                || errorCode == InfrastructureCatalogErrorCode.SOURCE_DISABLED
                || errorCode == InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED) {
            return errorCode;
        }
        return InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
    }

    private static InfrastructureCatalogException invalidRequest() {
        return new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INVALID_REQUEST);
    }

    private static InfrastructureCatalogException sourcePartial() {
        return new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
    }
}

package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceIdentityValidator;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.catalog.ScannedInfrastructureResource;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 只读对象存储（OSS/COS）资源扫描器（2026-11-29）。
 *
 * <p>为什么需要：OSS 六条连接此前**没有任何扫描器**，资源数恒为 null——用户要求
 * 「每个链接都要精确验证可靠性、正常配置都要能生成资源」，这里是空白。本扫描器只做
 * **零网络**的确定事实：连接配置里的 bucket 就是该连接的对象存储空间，按 INSTANCE 入目录
 * （与 Redis「实例即唯一资源」同形态）。</p>
 *
 * <p>刻意不做的事：不列举对象（object）——那需要云 OpenAPI（阿里云 OSS / 腾讯 COS
 * ListObjects）与读权限，当前未接入；**不臆造**对象清单，宁可少一层。
 * 端点可达性由 {@code InfrastructureEndpointReachabilityConnectionVerifier} 负责。</p>
 */
@Component
public class InfrastructureObjectStorageResourceScanner implements InfrastructureResourceScanner {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureObjectStorageResourceScanner.class);

    private final InfrastructureConnectionResolver connectionResolver;
    private final InfrastructureResourceIdentityValidator identityValidator =
            new InfrastructureResourceIdentityValidator();
    private final InfrastructureResourceKeyFactory keyFactory = new InfrastructureResourceKeyFactory();
    private final io.github.dengmeiluan.infra.catalog.SafeResourceAttributeValidator attributeValidator =
            new io.github.dengmeiluan.infra.catalog.SafeResourceAttributeValidator();

    public InfrastructureObjectStorageResourceScanner(
            InfrastructureConnectionResolver connectionResolver) {
        if (connectionResolver == null) {
            throw new IllegalArgumentException("Object storage scanner resolver is required");
        }
        this.connectionResolver = connectionResolver;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.OSS);
    }

    /**
     * 能力声明：本扫描器只产 INSTANCE（桶）。
     *
     * <p>必须显式声明——协调器的 {@code intersectSupported} 会拿它与请求类型求交集，
     * 空集直接 INVALID_REQUEST（生产实测：OSS 六条连接恒定
     * {@code scan failed product=OSS errorCode=INVALID_REQUEST}，资源永远 0）。</p>
     */
    @Override
    public Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType) {
        return productType == InfrastructureProductType.OSS
                ? Collections.singleton(InfrastructureResourceType.INSTANCE)
                : null;
    }

    @Override
    public InfrastructureScanBatch scan(InfrastructureSource source,
                                        Set<InfrastructureResourceType> requestedResourceTypes) {
        Instant started = Instant.now();
        validateSource(source);
        Set<InfrastructureResourceType> requested = requestedResourceTypes;
        if (requested == null || requested.isEmpty()
                || !requested.contains(InfrastructureResourceType.INSTANCE)) {
            throw new IllegalArgumentException("Object storage scan supports INSTANCE only");
        }
        Set<String> buckets = bucketsOf(source);
        log.info("[OSS-SCAN] sourceKey={} env={} instance={} buckets={} url={}",
                source.getSourceKey(), source.getEnvironment(), source.getInstanceId(),
                buckets, safeAttribute(source, "url"));
        if (buckets.isEmpty()) {
            // 解析结果里没有 bucket：不是「空租户」，是本连接没有可识别的存储空间。
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL, started);
        }
        ArrayList<ScannedInfrastructureResource> resources = new ArrayList<>(buckets.size());
        String endpoint = safeAttribute(source, "url");
        for (String bucket : buckets) {
            Map<String, String> attributes = new LinkedHashMap<>();
            if (endpoint != null) {
                attributes.put("endpointUrl", endpoint);
            }
            resources.add(ScannedInfrastructureResource.builder()
                    .resourceType(InfrastructureResourceType.INSTANCE)
                    .resourceName(bucket)
                    .parentPath(null)
                    .safeAttributes(attributeValidator.validate(
                            InfrastructureProductType.OSS,
                            InfrastructureResourceType.INSTANCE, attributes))
                    .build());
        }
        log.info("[OSS-SCAN] completed resources={} sourceKey={}", resources.size(),
                source.getSourceKey());
        return InfrastructureScanBatch.success(resources, started,
                Math.max(0L, java.time.Duration.between(started, Instant.now()).toMillis()));
    }

    /**
     * bucket 来源：优先解析器落库的 safeFields.bucket（source.safeAttributes），
     * 其次实时解析连接（配置可能已变更）。只取非空、去重；不猜默认桶名。
     */
    private Set<String> bucketsOf(InfrastructureSource source) {
        Set<String> buckets = new LinkedHashSet<>();
        String fromSource = safeAttribute(source, "bucket");
        if (fromSource != null) {
            buckets.add(fromSource);
        }
        if (!buckets.isEmpty()) {
            return buckets;
        }
        try {
            return connectionResolver.withResolvedConnection(
                    source.getConnectionLocator(), connection -> {
                        Set<String> resolved = new LinkedHashSet<>();
                        if (connection != null) {
                            String bucket = connection.getSafeFields().get("bucket");
                            if (bucket != null && !bucket.trim().isEmpty()) {
                                resolved.add(bucket.trim());
                            }
                        }
                        return resolved;
                    });
        } catch (RuntimeException failure) {
            // 解析失败必须留痕：静默返回空集会被上层记成 SOURCE_PARTIAL，
            // 表现为「OSS 有连接、有源，却永远 0 资源」——本次事故就卡在这里。
            log.warn("[OSS-SCAN] resolve failed sourceKey={} instance={} type={} msg={}",
                    source.getSourceKey(), source.getInstanceId(),
                    failure.getClass().getSimpleName(), failure.getMessage());
            return buckets;
        }
    }

    private static String safeAttribute(InfrastructureSource source, String key) {
        Map<String, ?> attributes = source.getSafeAttributes();
        if (attributes == null) {
            return null;
        }
        Object value = attributes.get(key);
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() || "null".equals(text) ? null : text;
    }

    @Override
    public InfrastructureVerificationResult verify(InfrastructureSource source,
                                                   InfrastructureVerificationTarget target,
                                                   InfrastructureVerifyScope scope) {
        // 端点可达性由 EndpointReachability 验证器负责；此处只做「资源名就是桶名」的确认。
        Instant started = Instant.now();
        validateSource(source);
        boolean matches = target != null
                && target.getResourceType() == InfrastructureResourceType.INSTANCE
                && bucketsOf(source).contains(String.valueOf(target.getResourceName()).trim());
        return InfrastructureVerificationResult.builder()
                .status(matches
                        ? InfrastructureVerificationStatus.FOUND
                        : InfrastructureVerificationStatus.NOT_FOUND)
                .errorCode(matches ? null : InfrastructureCatalogErrorCode.SOURCE_PARTIAL)
                .attemptedAt(Instant.now())
                .durationMillis(Math.max(0L,
                        java.time.Duration.between(started, Instant.now()).toMillis()))
                .build();
    }

    private void validateSource(InfrastructureSource source) {
        identityValidator.validateSource(source);
        if (source.getProductType() != InfrastructureProductType.OSS
                || source.getSourceKey() == null
                || !source.getSourceKey().equals(keyFactory.sourceKey(source))) {
            throw new IllegalArgumentException("Object storage source is invalid");
        }
    }
}
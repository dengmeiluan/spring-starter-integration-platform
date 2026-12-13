package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCloudEnvironmentResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceIdentityValidator;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.catalog.SafeResourceAttributeValidator;
import io.github.dengmeiluan.infra.catalog.ScannedInfrastructureResource;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.RedisCatalogDataPlane;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Read-only Redis instance metadata scanner. */
@Component
public class InfrastructureRedisMetadataScanner implements InfrastructureResourceScanner {
    private static final Logger log = LoggerFactory.getLogger(InfrastructureRedisMetadataScanner.class);

    private final AliyunCloudInventoryGateway cloudGateway;
    private final InfrastructureResourcePolicy policy;
    private final InfrastructureConnectionResolver connectionResolver;
    private final RedisCatalogDataPlane dataPlane;
    private final InfrastructureResourceIdentityValidator identityValidator =
            new InfrastructureResourceIdentityValidator();
    private final InfrastructureResourceKeyFactory keyFactory =
            new InfrastructureResourceKeyFactory();
    private final SafeResourceAttributeValidator attributeValidator =
            new SafeResourceAttributeValidator();

    public InfrastructureRedisMetadataScanner(
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourcePolicy policy,
            InfrastructureConnectionResolver connectionResolver,
            RedisCatalogDataPlane dataPlane) {
        if (cloudGateway == null || policy == null || connectionResolver == null
                || dataPlane == null) {
            throw new IllegalArgumentException("Redis metadata scanner dependencies are required");
        }
        this.cloudGateway = cloudGateway;
        this.policy = policy;
        this.connectionResolver = connectionResolver;
        this.dataPlane = dataPlane;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.REDIS);
    }

    @Override
    public InfrastructureScanBatch scan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes) {
        Instant started = Instant.now();
        Set<InfrastructureResourceType> requested =
                validateRequested(source, requestedResourceTypes);
        InfrastructureCatalogErrorCode policyError = scheduledPolicyError(source, requested);
        if (policyError != null) {
            return InfrastructureScanBatch.failed(policyError, started);
        }
        if (source.getProviderType() != InfrastructureProviderType.ALIYUN
                && source.getProviderType() != InfrastructureProviderType.NACOS) {
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
        }
        ScannedInfrastructureResource instance = sourceInstance(source);
        if (source.getProviderType() == InfrastructureProviderType.NACOS
                && source.getConnectionLocator() != null) {
            // 2026-09-02 INFO 只读回填（keyspace 合计/版本）：失败降级源属性，不编造
            Map<String, Object> attributes = new LinkedHashMap<>();
            attributes.putAll(attributeValidator.validate(InfrastructureProductType.REDIS,
                    InfrastructureResourceType.INSTANCE, instance.getSafeAttributes()));
            Map<String, String> info = fetchInstanceInfo(source);
            String version = info.get("version");
            if (version != null && !attributes.containsKey("version")) {
                attributes.put("version", version);
            }
            String keyCount = info.get("keyCount");
            if (keyCount != null) {
                attributes.put("keyCount", keyCount);
            }
            String dbCount = info.get("dbCount");
            if (dbCount != null) {
                attributes.put("dbCount", dbCount);
            }
            instance = resource(source.getInstanceId(), attributes);
        }
        return InfrastructureScanBatch.success(
                Collections.singletonList(instance), started, elapsed(started));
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
                source, Collections.singleton(InfrastructureResourceType.INSTANCE));
        if (policyError != null) {
            return result(source, target, InfrastructureVerificationStatus.FAILED,
                    policyError, null, started);
        }
        if (source.getProviderType() != InfrastructureProviderType.ALIYUN) {
            return result(source, target, InfrastructureVerificationStatus.FAILED,
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, null, started);
        }

        try {
            Optional<CloudInfrastructureInstance> found = cloudGateway.findInstance(
                    InfrastructureCloudEnvironmentResolver.credentialEnvironment(source),
                    source.getRegionId(),
                    InfrastructureProductType.REDIS,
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
        if (requested == null || requested.size() != 1
                || !requested.contains(InfrastructureResourceType.INSTANCE)) {
            throw invalidRequest();
        }
        return Collections.singleton(InfrastructureResourceType.INSTANCE);
    }

    private void validateTarget(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureVerifyScope scope) {
        validateSource(source);
        if (target == null || scope == null
                || target.getProductType() != InfrastructureProductType.REDIS
                || target.getResourceType() != InfrastructureResourceType.INSTANCE
                || target.getResourceName() == null
                || target.getResourceName().trim().isEmpty()
                || target.getParentPath() != null
                && !target.getParentPath().trim().isEmpty()) {
            throw invalidRequest();
        }
        identityValidator.validateResource(ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName(target.getResourceName()).parentPath(null)
                .safeAttributes(Collections.emptyMap()).build());
    }

    private void validateSource(InfrastructureSource source) {
        identityValidator.validateSource(source);
        if (source.getProductType() != InfrastructureProductType.REDIS
                || source.getSourceKey() == null
                || !source.getSourceKey().equals(keyFactory.sourceKey(source))) {
            throw invalidRequest();
        }
        attributeValidator.validate(InfrastructureProductType.REDIS,
                InfrastructureResourceType.INSTANCE, source.getSafeAttributes());
    }

    /** INFO 只读回填：resolve 连接取 host/port/凭据，INFO 失败返回空 map（不编造）。 */
    private Map<String, String> fetchInstanceInfo(InfrastructureSource source) {
        try {
            return connectionResolver.withResolvedConnection(
                    source.getConnectionLocator(), connection -> {
                        if (connection == null) {
                            return Collections.<String, String>emptyMap();
                        }
                        Map<String, String> fields = connection.getSafeFields();
                        String host = fields.get("host");
                        int port = 6379;
                        try {
                            port = Integer.parseInt(fields.getOrDefault("port", "6379").trim());
                        } catch (NumberFormatException ignored) {
                            // 非法端口按默认 6379，fetch 失败自然降级
                        }
                        String revealed = connection.supportsReveal("password")
                                ? connection.reveal("password") : null;
                        char[] password = hasText(revealed)
                                ? revealed.toCharArray() : new char[0];
                        try {
                            return dataPlane.fetchInstanceInfo(
                                    host, port, Boolean.parseBoolean(fields.get("ssl")),
                                    fields.get("username"),
                                    password,
                                    5, 5);
                        } finally {
                            java.util.Arrays.fill(password, '\0');
                        }
                    });
        } catch (RuntimeException exception) {
            // 2026-09-18 可观测性补口：INFO 回填失败降级语义不变（返回空 map 不编造），
            // 但不再静默——连接长期不通此前完全不可见。
            log.warn("[REDIS-SCAN] instance info failed sourceKey={} type={} msg={}",
                    source.getSourceKey(), exception.getClass().getSimpleName(),
                    exception.getMessage());
            return Collections.emptyMap();
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private ScannedInfrastructureResource sourceInstance(InfrastructureSource source) {
        return resource(source.getInstanceId(), source.getSafeAttributes());
    }

    private ScannedInfrastructureResource cloudInstance(CloudInfrastructureInstance value) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.putAll(attributeValidator.validate(InfrastructureProductType.REDIS,
                InfrastructureResourceType.INSTANCE, value.getAttributes()));
        put(attributes, "displayName", value.getInstanceName());
        put(attributes, "version", value.getVersion());
        put(attributes, "specification", value.getSpecification());
        return resource(value.getInstanceId(), attributes);
    }

    private ScannedInfrastructureResource resource(String name, Map<String, ?> attributes) {
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName(name).parentPath(null)
                .safeAttributes(attributeValidator.validate(InfrastructureProductType.REDIS,
                        InfrastructureResourceType.INSTANCE, attributes))
                .build();
        identityValidator.validateResource(resource);
        return resource;
    }

    private boolean resourceMatches(
            InfrastructureVerificationTarget target,
            InfrastructureSource source,
            ScannedInfrastructureResource resource) {
        if (!target.getResourceName().equals(resource.getResourceName())) {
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

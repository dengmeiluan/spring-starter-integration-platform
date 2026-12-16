package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.EnvironmentDomains;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.MilvusCatalogDataPlane;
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
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Closed, read-only Milvus resource scanner.
 *
 * <p>Instance metadata is always derived from the {@link InfrastructureSource} so a
 * connection-backed Milvus source is immediately searchable without any data plane
 * access. COLLECTION enumeration uses the read-only Milvus REST API through
 * {@link MilvusCatalogDataPlane} for NACOS sources in test environments; ALIYUN
 * sources still fail closed until a cloud collection API lands.</p>
 */
@Component
public class InfrastructureMilvusResourceScanner implements InfrastructureResourceScanner {
    private static final Logger log = LoggerFactory.getLogger(InfrastructureMilvusResourceScanner.class);
    private static final Set<InfrastructureResourceType> RESOURCE_TYPES =
            Collections.unmodifiableSet(EnumSet.of(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.COLLECTION));

    private final AliyunCloudInventoryGateway cloudGateway;
    private final InfrastructureResourcePolicy policy;
    private final InfrastructureConnectionResolver resolver;
    private final MilvusCatalogDataPlane dataPlane;
    private final InfrastructureModuleProperties properties;
    private final InfrastructureResourceIdentityValidator identityValidator =
            new InfrastructureResourceIdentityValidator();
    private final InfrastructureResourceKeyFactory keyFactory =
            new InfrastructureResourceKeyFactory();
    private final SafeResourceAttributeValidator attributeValidator =
            new SafeResourceAttributeValidator();

    public InfrastructureMilvusResourceScanner(
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourcePolicy policy,
            InfrastructureConnectionResolver resolver,
            MilvusCatalogDataPlane dataPlane,
            InfrastructureModuleProperties properties) {
        if (cloudGateway == null || policy == null || resolver == null
                || dataPlane == null || properties == null) {
            throw new IllegalArgumentException("Milvus scanner dependencies are required");
        }
        this.cloudGateway = cloudGateway;
        this.policy = policy;
        this.resolver = resolver;
        this.dataPlane = dataPlane;
        this.properties = properties;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.MILVUS);
    }

    @Override
    public InfrastructureScanBatch scan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes) {
        Instant started = Instant.now();
        log.info("[MILVUS-SCAN] scan called sourceKey={} provider={} env={} requested={} source={}",
                source == null ? "null" : source.getSourceKey(),
                source == null ? "null" : source.getProviderType(),
                source == null ? "null" : source.getEnvironment(),
                requestedResourceTypes, source);
        try {
            return scanInternal(source, requestedResourceTypes, started);
        } catch (RuntimeException exception) {
            log.error("[MILVUS-SCAN] scan failed sourceKey={} type={} msg={}",
                    source == null ? "null" : source.getSourceKey(),
                    exception.getClass().getSimpleName(), exception.getMessage(), exception);
            throw exception;
        }
    }

    private InfrastructureScanBatch scanInternal(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes,
            Instant started) {
        Set<InfrastructureResourceType> requested =
                validateRequested(source, requestedResourceTypes);
        InfrastructureCatalogErrorCode policyError = scheduledPolicyError(source, requested);
        if (policyError != null) {
            /* 深扫哑剧防线（2026-09-04）：这三个静默 return 曾让「深扫未触发」排障两轮无果
               （本地进程旧 jar + 零日志分支叠加）——每个分支显式留痕，scan called 之后必有下文 */
            log.info("[MILVUS-SCAN] skipped by policy sourceKey={} env={} requested={} reason={}",
                    source.getSourceKey(), source.getEnvironment(), requested, policyError);
            return InfrastructureScanBatch.failed(policyError, started);
        }
        if (source.getProviderType() != InfrastructureProviderType.ALIYUN
                && source.getProviderType() != InfrastructureProviderType.NACOS) {
            log.info("[MILVUS-SCAN] unsupported provider sourceKey={} provider={}",
                    source.getSourceKey(), source.getProviderType());
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
        }

        List<ScannedInfrastructureResource> resources = new ArrayList<>();
        Set<String> identities = new LinkedHashSet<>();
        append(resources, identities, instance(source));
        Set<InfrastructureResourceType> deep = EnumSet.copyOf(requested);
        deep.remove(InfrastructureResourceType.INSTANCE);
        if (deep.isEmpty()) {
            log.info("[MILVUS-SCAN] instance-only requested sourceKey={} — no deep types, "
                    + "COLLECTION 枚举需要请求里带 COLLECTION", source.getSourceKey());
            return success(resources, started);
        }
        // NACOS: enumerate COLLECTION through the read-only REST API
        // (test environments only; production keeps instance-only observation).
        if (source.getProviderType() == InfrastructureProviderType.NACOS) {
            return nacosDeepScan(resources, identities, source, deep, started);
        }
        // ALIYUN: the typed gateway exposes no Milvus collection methods yet.
        // Fail closed with an explicit code instead of inventing an API.
        return partial(resources, InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
    }

    private InfrastructureScanBatch nacosDeepScan(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            InfrastructureSource source,
            Set<InfrastructureResourceType> deep,
            Instant started) {
        if (!isTestEnvironment(source.getEnvironment())
                || source.getConnectionLocator() == null) {
            log.warn("[MILVUS-DEEP-SCAN] skipped sourceKey={} environment={} locator={}",
                    source.getSourceKey(), source.getEnvironment(),
                    source.getConnectionLocator() == null);
            return partial(resources, InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
        }
        InfrastructureCatalogErrorCode error;
        try {
            error = resolver.withResolvedConnection(
                    source.getConnectionLocator(), connection -> {
                        if (connection == null) {
                            log.warn("[MILVUS-DEEP-SCAN] resolved connection is NULL sourceKey={}",
                                    source.getSourceKey());
                            return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                        }
                        Map<String, String> fields = connection.getSafeFields();
                        String baseUri = baseUri(fields);
                        if (baseUri == null) {
                            log.warn("[MILVUS-DEEP-SCAN] base uri unavailable sourceKey={} fields={}",
                                    source.getSourceKey(), fields.keySet());
                            return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                        }
                        // 红线收口：一律优先只读账号 roUser/ro_passwd；生产及保护域绝不回退 rwUser/rw_passwd
                        boolean productionDomain = EnvironmentDomains.isProductionDomain(source.getEnvironment());
                        String username = fields.get("roUser");
                        String passwordField = "ro_passwd";
                        if (!hasText(username)) {
                            if (productionDomain) {
                                log.warn("[MILVUS-DEEP-SCAN] production read-only account required sourceKey={} env={}",
                                        source.getSourceKey(), source.getEnvironment());
                                return InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED;
                            }
                            username = fields.get("rwUser");
                            passwordField = "rw_passwd";
                        }
                        if (!hasText(username)) {
                            log.warn("[MILVUS-DEEP-SCAN] no account sourceKey={}",
                                    source.getSourceKey());
                            return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                        }
                        final String credentialField = passwordField;
                        String revealed = connection.supportsReveal(credentialField)
                                ? connection.reveal(credentialField) : null;
                        char[] password = revealed == null ? new char[0] : revealed.toCharArray();
                        log.info("[MILVUS-DEEP-SCAN] starting enumeration sourceKey={} base={} "
                                        + "username={} deep={} passwordPresent={}",
                                source.getSourceKey(), baseUri, username, deep,
                                password.length > 0);
                        try {
                            int timeout = properties.getVerification()
                                    .getOperationTimeoutSeconds();
                            if (deep.contains(InfrastructureResourceType.COLLECTION)) {
                                // 2026-09-02 rowCount/dimension 回填：详列行
                                // {name, rowCount?, dimension?}，单 collection 的
                                // stats/describe 不可得时仅缺属性，行不丢。
                                List<java.util.Map<String, String>> collections =
                                        dataPlane.listCollectionsDetailed(
                                                baseUri, username, password, timeout);
                                log.info("[MILVUS-DEEP-SCAN] collections={} sourceKey={}",
                                        collections == null ? "null" : collections.size(),
                                        source.getSourceKey());
                                appendCollectionDetails(resources, identities, collections);
                            }
                            return null;
                        } finally {
                            Arrays.fill(password, '\0');
                        }
                    });
        } catch (InfrastructureCatalogException exception) {
            // 2026-09-18 降噪批（与 DB scanner 同口径）：不可达/枚举失败是运行态，
            // 降 WARN 不进 ERROR 告警面板。
            log.warn("[MILVUS-DEEP-SCAN] catalog exception sourceKey={} code={} msg={}",
                    source.getSourceKey(), exception.getErrorCode(),
                    exception.getMessage(), exception);
            return partial(resources, sourceErrorCode(exception.getErrorCode()), started);
        } catch (RuntimeException exception) {
            log.error("[MILVUS-DEEP-SCAN] runtime exception sourceKey={} type={} msg={}",
                    source.getSourceKey(), exception.getClass().getSimpleName(),
                    exception.getMessage(), exception);
            return partial(resources, InfrastructureCatalogErrorCode.SOURCE_PARTIAL, started);
        }
        log.info("[MILVUS-DEEP-SCAN] finished sourceKey={} error={} resourceCount={}",
                source.getSourceKey(), error, resources.size());
        return error == null ? success(resources, started)
                : partial(resources, error, started);
    }

    /**
     * Builds the Milvus REST endpoint from the resolved connection fields.
     * The parser stores host as {@code host:port}; proxyPort carries the
     * HTTP-facing port when present.
     */
    private static String baseUri(Map<String, String> fields) {
        String host = fields.get("endpointHost");
        String port = fields.get("proxyPort");
        if (!hasText(host) || !digitsOnly(port)) {
            host = fields.get("host");
            if (!hasText(host) || host.indexOf(':') < 0) {
                return null;
            }
            int split = host.lastIndexOf(':');
            // 2026-09-04 修：先取 port 再截短 host——原顺序在截短后的 host 上取
            // substring(split+1) 恒为空串，回退分支从未生效
            port = host.substring(split + 1);
            host = host.substring(0, split);
        }
        int portValue;
        try {
            portValue = Integer.parseInt(port);
        } catch (NumberFormatException exception) {
            return null;
        }
        if (portValue < 1 || portValue > 65_535) {
            return null;
        }
        return "http://" + host + ":" + portValue;
    }

    private void appendStrings(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            InfrastructureResourceType type,
            List<String> names) {
        if (names == null) {
            return;
        }
        for (String name : names) {
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                    .resourceType(type)
                    .resourceName(name.trim())
                    .parentPath(null)
                    .safeAttributes(attributeValidator.validate(
                            InfrastructureProductType.MILVUS, type, Collections.emptyMap()))
                    .build();
            identityValidator.validateResource(resource);
            append(resources, identities, resource);
        }
    }

    /** 2026-09-02：COLLECTION 详列收录——rowCount/dimension 过 validator 白名单。 */
    private void appendCollectionDetails(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            List<java.util.Map<String, String>> rows) {
        if (rows == null) {
            return;
        }
        for (java.util.Map<String, String> row : rows) {
            String name = row.get("name");
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            java.util.Map<String, String> attributes = new java.util.LinkedHashMap<>(row);
            attributes.remove("name");
            ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                    .resourceType(InfrastructureResourceType.COLLECTION)
                    .resourceName(name.trim())
                    .parentPath(null)
                    .safeAttributes(attributeValidator.validate(
                            InfrastructureProductType.MILVUS,
                            InfrastructureResourceType.COLLECTION, attributes))
                    .build();
            identityValidator.validateResource(resource);
            append(resources, identities, resource);
        }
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
        if (source.getProviderType() == InfrastructureProviderType.NACOS) {
            return verifyNacosNamed(source, target, started);
        }
        if (source.getProviderType() != InfrastructureProviderType.ALIYUN) {
            return result(source, target, InfrastructureVerificationStatus.FAILED,
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, null, started);
        }

        try {
            if (target.getResourceType() == InfrastructureResourceType.INSTANCE) {
                return verifyInstance(source, target, started);
            }
            // No Milvus collection lookup exists on the gateway yet; fail closed
            // rather than returning NOT_FOUND for resources we could never see.
            return result(source, target, InfrastructureVerificationStatus.FAILED,
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, null, started);
        } catch (InfrastructureCatalogException exception) {
            return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                    sourceErrorCode(exception.getErrorCode()), null, started);
        } catch (RuntimeException exception) {
            return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL, null, started);
        }
    }

    private InfrastructureVerificationResult verifyNacosNamed(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Instant started) {
        if (!isTestEnvironment(source.getEnvironment())
                || source.getConnectionLocator() == null) {
            return result(source, target, InfrastructureVerificationStatus.FAILED,
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, null, started);
        }
        try {
            Boolean found = resolver.withResolvedConnection(
                    source.getConnectionLocator(), connection -> {
                        if (connection == null) {
                            throw new InfrastructureCatalogException(
                                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
                        }
                        Map<String, String> fields = connection.getSafeFields();
                        String baseUri = baseUri(fields);
                        if (baseUri == null) {
                            throw new InfrastructureCatalogException(
                                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
                        }
                        // 红线收口：一律优先只读账号 roUser/ro_passwd；生产及保护域绝不回退 rwUser/rw_passwd
                        boolean productionDomain = EnvironmentDomains.isProductionDomain(source.getEnvironment());
                        String username = fields.get("roUser");
                        String passwordField = "ro_passwd";
                        if (!hasText(username)) {
                            if (productionDomain) {
                                throw new InfrastructureCatalogException(
                                        InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED);
                            }
                            username = fields.get("rwUser");
                            passwordField = "rw_passwd";
                        }
                        if (!hasText(username)) {
                            throw new InfrastructureCatalogException(
                                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
                        }
                        final String credentialField = passwordField;
                        String revealed = connection.supportsReveal(credentialField)
                                ? connection.reveal(credentialField) : null;
                        char[] password = revealed == null ? new char[0] : revealed.toCharArray();
                        try {
                            int timeout = properties.getVerification()
                                    .getOperationTimeoutSeconds();
                            if (target.getResourceType() == InfrastructureResourceType.COLLECTION) {
                                return dataPlane.listCollections(
                                        baseUri, username, password, timeout)
                                        .contains(target.getResourceName());
                            }
                            return Boolean.FALSE;
                        } finally {
                            Arrays.fill(password, '\0');
                        }
                    });
            if (Boolean.TRUE.equals(found)) {
                ScannedInfrastructureResource resource = namedResource(
                        target.getResourceType(), target.getResourceName());
                return result(source, target, InfrastructureVerificationStatus.FOUND,
                        null, resource, started);
            }
            return result(source, target, InfrastructureVerificationStatus.NOT_FOUND,
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, null, started);
        } catch (InfrastructureCatalogException exception) {
            return result(source, target, InfrastructureVerificationStatus.FAILED,
                    sourceErrorCode(exception.getErrorCode()), null, started);
        } catch (RuntimeException exception) {
            return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL, null, started);
        }
    }

    private ScannedInfrastructureResource namedResource(
            InfrastructureResourceType type, String name) {
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(type)
                .resourceName(name)
                .parentPath(null)
                .safeAttributes(attributeValidator.validate(
                        InfrastructureProductType.MILVUS, type, Collections.emptyMap()))
                .build();
        identityValidator.validateResource(resource);
        return resource;
    }

    private InfrastructureVerificationResult verifyInstance(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Instant started) {
        Optional<CloudInfrastructureInstance> found = cloudGateway.findInstance(
                InfrastructureCloudEnvironmentResolver.credentialEnvironment(source),
                source.getRegionId(),
                InfrastructureProductType.MILVUS, source.getInstanceId());
        if (found == null) {
            throw sourcePartial();
        }
        if (!found.isPresent()) {
            return result(source, target, InfrastructureVerificationStatus.NOT_FOUND,
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, null, started);
        }
        if (!source.getInstanceId().equals(found.get().getInstanceId())) {
            throw sourcePartial();
        }
        ScannedInfrastructureResource resource = instance(source);
        return resourceMatches(target, source, resource)
                ? result(source, target, InfrastructureVerificationStatus.FOUND,
                null, resource, started)
                : result(source, target, InfrastructureVerificationStatus.NOT_FOUND,
                InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, null, started);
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
                || target.getProductType() != InfrastructureProductType.MILVUS
                || target.getResourceType() == null
                || !RESOURCE_TYPES.contains(target.getResourceType())
                || target.getResourceName() == null
                || target.getResourceName().trim().isEmpty()
                || target.getParentPath() != null
                && !target.getParentPath().trim().isEmpty()) {
            throw invalidRequest();
        }
        identityValidator.validateResource(ScannedInfrastructureResource.builder()
                .resourceType(target.getResourceType())
                .resourceName(target.getResourceName())
                .parentPath(null)
                .safeAttributes(Collections.emptyMap())
                .build());
    }

    private void validateSource(InfrastructureSource source) {
        identityValidator.validateSource(source);
        if (source.getProductType() != InfrastructureProductType.MILVUS
                || source.getSourceKey() == null
                || !source.getSourceKey().equals(keyFactory.sourceKey(source))) {
            throw invalidRequest();
        }
        attributeValidator.validate(InfrastructureProductType.MILVUS,
                InfrastructureResourceType.INSTANCE, source.getSafeAttributes());
    }

    private ScannedInfrastructureResource instance(InfrastructureSource source) {
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName(source.getInstanceId())
                .parentPath(null)
                .safeAttributes(attributeValidator.validate(
                        InfrastructureProductType.MILVUS,
                        InfrastructureResourceType.INSTANCE, source.getSafeAttributes()))
                .build();
        identityValidator.validateResource(resource);
        return resource;
    }

    private void append(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            ScannedInfrastructureResource resource) {
        String identity = resource.getResourceType() + "\u0000"
                + (resource.getParentPath() == null ? "" : resource.getParentPath())
                + "\u0000" + resource.getResourceName();
        if (identities.add(identity)) {
            resources.add(resource);
        }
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
        return InfrastructureVerificationResult.builder()
                .status(status).sourceKey(source.getSourceKey())
                .resourceKey(target.getResourceKey()).resource(resource)
                .errorCode(error).attemptedAt(started).durationMillis(elapsed(started)).build();
    }

    private InfrastructureScanBatch success(
            List<ScannedInfrastructureResource> resources, Instant started) {
        return InfrastructureScanBatch.success(resources, started, elapsed(started));
    }

    private InfrastructureScanBatch partial(
            List<ScannedInfrastructureResource> resources,
            InfrastructureCatalogErrorCode error,
            Instant started) {
        return InfrastructureScanBatch.partial(resources, error, started, elapsed(started));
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
                || errorCode == InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED
                || errorCode == InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED
                || errorCode == InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED) {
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

    private static boolean digitsOnly(String value) {
        if (!hasText(value)) {
            return false;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (!Character.isDigit(trimmed.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}

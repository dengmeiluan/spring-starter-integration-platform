package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.KafkaCatalogDataPlane;
import io.github.dengmeiluan.infra.core.KafkaTopicMetadata;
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
import io.github.dengmeiluan.infra.catalog.MiddlewareFamilyConfirmer;
import io.github.dengmeiluan.infra.catalog.SafeResourceAttributeValidator;
import io.github.dengmeiluan.infra.catalog.ScannedInfrastructureResource;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureTencentCloudReader;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Closed, read-only Kafka resource scanner backed by the typed Aliyun gateway and a read-only data plane. */
@Component
public class InfrastructureKafkaResourceScanner implements InfrastructureResourceScanner {
    private static final Logger log = LoggerFactory.getLogger(InfrastructureKafkaResourceScanner.class);

    private static final Set<InfrastructureResourceType> RESOURCE_TYPES =
            Collections.unmodifiableSet(EnumSet.of(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.TOPIC,
                    InfrastructureResourceType.CONSUMER_GROUP));

    private final AliyunCloudInventoryGateway cloudGateway;

    /**
     * 2026-11-30：腾讯云 CKAFKA 读链（可选装配）。null 时 TENCENT 来源如实
     * SOURCE_DISABLED（不猜测、不调用阿里云 SDK）。
     */
    private InfrastructureTencentCloudReader tencentReader;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTencentReader(InfrastructureTencentCloudReader reader) {
        this.tencentReader = reader;
    }
    private final InfrastructureResourcePolicy policy;
    private final InfrastructureConnectionResolver resolver;
    private final KafkaCatalogDataPlane dataPlane;
    private final InfrastructureModuleProperties properties;
    private final InfrastructureResourceIdentityValidator identityValidator =
            new InfrastructureResourceIdentityValidator();
    private final InfrastructureResourceKeyFactory keyFactory =
            new InfrastructureResourceKeyFactory();
    private final SafeResourceAttributeValidator attributeValidator =
            new SafeResourceAttributeValidator();

    public InfrastructureKafkaResourceScanner(
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourcePolicy policy,
            InfrastructureConnectionResolver resolver,
            KafkaCatalogDataPlane dataPlane,
            InfrastructureModuleProperties properties) {
        if (cloudGateway == null || policy == null || resolver == null
                || dataPlane == null || properties == null) {
            throw new IllegalArgumentException("Kafka scanner dependencies are required");
        }
        this.cloudGateway = cloudGateway;
        this.policy = policy;
        this.resolver = resolver;
        this.dataPlane = dataPlane;
        this.properties = properties;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.KAFKA);
    }

    @Override
    public InfrastructureScanBatch scan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes) {
        Instant started = Instant.now();
        Set<InfrastructureResourceType> requested = validateRequested(source, requestedResourceTypes);
        InfrastructureCatalogErrorCode policyError = scheduledPolicyError(source, requested);
        if (policyError != null) {
            return InfrastructureScanBatch.failed(policyError, started);
        }
        if (source.getProviderType() != InfrastructureProviderType.ALIYUN
                && source.getProviderType() != InfrastructureProviderType.NACOS
                && source.getProviderType() != InfrastructureProviderType.TENCENT) {
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
        }

        List<ScannedInfrastructureResource> resources = new java.util.ArrayList<>();
        Set<String> identities = new LinkedHashSet<>();
        append(resources, identities, instance(source));
        Set<InfrastructureResourceType> deep = EnumSet.copyOf(requested);
        deep.remove(InfrastructureResourceType.INSTANCE);
        if (deep.isEmpty()) {
            return success(resources, started);
        }
        if (source.getProviderType() == InfrastructureProviderType.NACOS) {
            return nacosDeepScan(resources, identities, source, deep, started);
        }

        try {
            if (source.getProviderType() == InfrastructureProviderType.TENCENT
                    && tencentReader == null) {
                return InfrastructureScanBatch.failed(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
            }
            String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
            if (deep.contains(InfrastructureResourceType.TOPIC)) {
                appendNamed(resources, identities, InfrastructureResourceType.TOPIC, source,
                        source.getProviderType() == InfrastructureProviderType.TENCENT
                                ? tencentReader.listKafkaTopics(
                                credEnv, source.getRegionId(),
                                source.getInstanceId())
                                : cloudGateway.listKafkaTopics(
                                credEnv, source.getRegionId(),
                                source.getInstanceId()));
            }
            if (deep.contains(InfrastructureResourceType.CONSUMER_GROUP)) {
                appendNamed(resources, identities, InfrastructureResourceType.CONSUMER_GROUP, source,
                        source.getProviderType() == InfrastructureProviderType.TENCENT
                                ? tencentReader.listKafkaConsumerGroups(
                                credEnv, source.getRegionId(),
                                source.getInstanceId())
                                : cloudGateway.listKafkaConsumerGroups(
                                credEnv, source.getRegionId(),
                                source.getInstanceId()));
            }
            return success(resources, started);
        } catch (InfrastructureCatalogException exception) {
            // 2026-09-18 可观测性补口：枚举失败（含不可达/超时）此前静默降级，
            // 长期不通完全不可见。与降噪批同口径：WARN 带上下文，不打堆栈。
            log.warn("[KAFKA-SCAN] enumeration failed sourceKey={} code={} msg={}",
                    source.getSourceKey(), exception.getErrorCode(), exception.getMessage());
            return partialBatch(resources,
                    sourceErrorCode(exception.getErrorCode()), started);
        } catch (RuntimeException exception) {
            log.warn("[KAFKA-SCAN] enumeration failed sourceKey={} type={} msg={}",
                    source.getSourceKey(), exception.getClass().getSimpleName(),
                    exception.getMessage());
            return partialBatch(resources,
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL, started);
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
        if (source.getProviderType() != InfrastructureProviderType.ALIYUN
                && source.getProviderType() != InfrastructureProviderType.TENCENT) {
            return result(source, target, InfrastructureVerificationStatus.FAILED,
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, null, started);
        }

        try {
            if (target.getResourceType() == InfrastructureResourceType.INSTANCE) {
                return verifyInstance(source, target, started);
            }
            return verifyNamed(source, target, started);
        } catch (InfrastructureCatalogException exception) {
            return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                    sourceErrorCode(exception.getErrorCode()), null, started);
        } catch (RuntimeException exception) {
            return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL, null, started);
        }
    }

    private InfrastructureVerificationResult verifyInstance(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Instant started) {
        Optional<CloudInfrastructureInstance> found;
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        if (source.getProviderType() == InfrastructureProviderType.TENCENT) {
            if (tencentReader == null) {
                throw sourcePartial();
            }
            Optional<CloudNamedResource> tencentInstance = tencentReader.findInstance(
                    "CKAFKA", credEnv, source.getRegionId(),
                    source.getInstanceId());
            found = tencentInstance.isPresent()
                    ? Optional.of(new CloudInfrastructureInstance(
                    tencentInstance.get().getName(), tencentInstance.get().getName(),
                    null, null, null, tencentInstance.get().getAttributes()))
                    : Optional.<CloudInfrastructureInstance>empty();
        } else {
            found = cloudGateway.findInstance(
                    credEnv, source.getRegionId(),
                    InfrastructureProductType.KAFKA, source.getInstanceId());
        }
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
                        String bootstrap = fields.get("bootstrap.servers");
                        if (!hasText(bootstrap)) {
                            throw new InfrastructureCatalogException(
                                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
                        }
                        String securityProtocol = normalized(
                                fields.get("security.protocol"), "PLAINTEXT");
                        String saslMechanism = normalized(
                                fields.get("sasl.mechanism"), "PLAIN");
                        if (!safeSecurityProtocol(securityProtocol)
                                || !safeSaslMechanism(saslMechanism)) {
                            throw new InfrastructureCatalogException(
                                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
                        }
                        char[] password = connection.supportsReveal("password")
                                ? connection.reveal("password").toCharArray()
                                : new char[0];
                        try {
                            int connectTimeout = properties.getVerification()
                                    .getConnectTimeoutSeconds();
                            int operationTimeout = properties.getVerification()
                                    .getOperationTimeoutSeconds();
                            if (target.getResourceType() == InfrastructureResourceType.TOPIC) {
                                return dataPlane.listTopics(bootstrap, securityProtocol,
                                        saslMechanism, fields.get("username"), password,
                                        connectTimeout, operationTimeout)
                                        .contains(target.getResourceName());
                            }
                            if (target.getResourceType() == InfrastructureResourceType.CONSUMER_GROUP) {
                                return dataPlane.listConsumerGroups(bootstrap, securityProtocol,
                                        saslMechanism, fields.get("username"), password,
                                        connectTimeout, operationTimeout)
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
                        InfrastructureProductType.KAFKA, type, Collections.emptyMap()))
                .build();
        identityValidator.validateResource(resource);
        return resource;
    }

    private InfrastructureVerificationResult verifyNamed(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Instant started) {
        Optional<CloudNamedResource> found;
        boolean tencent = source.getProviderType() == InfrastructureProviderType.TENCENT;
        if (tencent && tencentReader == null) {
            throw sourcePartial();
        }
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        if (target.getResourceType() == InfrastructureResourceType.TOPIC) {
            found = tencent
                    ? tencentReader.findKafkaTopic(credEnv, source.getRegionId(),
                    source.getInstanceId(), target.getResourceName())
                    : cloudGateway.findKafkaTopic(
                    credEnv, source.getRegionId(),
                    source.getInstanceId(), target.getResourceName());
        } else {
            found = tencent
                    ? tencentReader.findKafkaConsumerGroup(
                    credEnv, source.getRegionId(),
                    source.getInstanceId(), target.getResourceName())
                    : cloudGateway.findKafkaConsumerGroup(
                    credEnv, source.getRegionId(),
                    source.getInstanceId(), target.getResourceName());
        }
        if (found == null) {
            throw sourcePartial();
        }
        if (!found.isPresent()) {
            return result(source, target, InfrastructureVerificationStatus.NOT_FOUND,
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, null, started);
        }
        CloudNamedResource named = found.get();
        if (!target.getResourceName().equals(named.getName())) {
            throw sourcePartial();
        }
        ScannedInfrastructureResource resource;
        try {
            resource = namedResource(target.getResourceType(), named, carrierOf(source));
        } catch (InfrastructureCatalogException exception) {
            throw sourcePartial();
        }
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
        Set<InfrastructureResourceType> result = EnumSet.noneOf(InfrastructureResourceType.class);
        for (InfrastructureResourceType type : requested) {
            if (!RESOURCE_TYPES.contains(type)) {
                throw invalidRequest();
            }
            result.add(type);
        }
        result.add(InfrastructureResourceType.INSTANCE);
        return result;
    }

    /** 1.0.5：TOPIC 配置白名单（definition 区展示；敏感/噪声键不外泄）。 */
    private static final List<String> TOPIC_CONFIG_WHITELIST = Collections.unmodifiableList(
            Arrays.asList("cleanup.policy", "compression.type", "delete.retention.ms",
                    "max.message.bytes", "message.timestamp.type", "min.insync.replicas",
                    "retention.bytes", "retention.ms", "segment.bytes", "segment.ms"));

    @Override
    public io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO topicConfigs(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        validateTarget(source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        if (target.getResourceType() != InfrastructureResourceType.TOPIC) {
            throw invalidRequest();
        }
        if (source.getProviderType() == InfrastructureProviderType.TENCENT) {
            return cloudDefinition(source, target, true);
        }
        if (source.getConnectionLocator() == null) {
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return resolver.withResolvedConnection(source.getConnectionLocator(), connection -> {
            if (connection == null) {
                throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            Map<String, String> fields = connection.getSafeFields();
            String bootstrap = fields.get("bootstrap.servers");
            if (!hasText(bootstrap)) {
                throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            String securityProtocol = normalized(fields.get("security.protocol"), "PLAINTEXT");
            String saslMechanism = normalized(fields.get("sasl.mechanism"), "PLAIN");
            if (!safeSecurityProtocol(securityProtocol) || !safeSaslMechanism(saslMechanism)) {
                throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            char[] password = connection.supportsReveal("password")
                    ? connection.reveal("password").toCharArray()
                    : new char[0];
            try {
                Map<String, String> configs = dataPlane.describeTopicConfigs(
                        bootstrap, securityProtocol, saslMechanism,
                        fields.get("username"), password,
                        properties.getVerification().getConnectTimeoutSeconds(),
                        properties.getVerification().getOperationTimeoutSeconds(),
                        target.getResourceName());
                return new io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO(
                        formatTopicConfigs(configs));
            } finally {
                Arrays.fill(password, '\0');
            }
        });
    }

    /**
     * 2026-09-01：KAFKA 消费组详情（懒加载端点）。复刻 topicConfigs 的安全链与
     * 数据面调用；输出 state/成员/committed 分区/lag 快照 KV 文本。
     */
    @Override
    public io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO consumerGroupDetails(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        validateTarget(source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        if (target.getResourceType() != InfrastructureResourceType.CONSUMER_GROUP) {
            throw invalidRequest();
        }
        if (source.getProviderType() == InfrastructureProviderType.TENCENT) {
            return cloudDefinition(source, target, false);
        }
        if (source.getConnectionLocator() == null) {
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return resolver.withResolvedConnection(source.getConnectionLocator(), connection -> {
            if (connection == null) {
                throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            Map<String, String> fields = connection.getSafeFields();
            String bootstrap = fields.get("bootstrap.servers");
            if (!hasText(bootstrap)) {
                throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            String securityProtocol = normalized(fields.get("security.protocol"), "PLAINTEXT");
            String saslMechanism = normalized(fields.get("sasl.mechanism"), "PLAIN");
            if (!safeSecurityProtocol(securityProtocol) || !safeSaslMechanism(saslMechanism)) {
                throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            char[] password = connection.supportsReveal("password")
                    ? connection.reveal("password").toCharArray()
                    : new char[0];
            try {
                Map<String, String> details = dataPlane.describeConsumerGroupDetails(
                        bootstrap, securityProtocol, saslMechanism,
                        fields.get("username"), password,
                        properties.getVerification().getConnectTimeoutSeconds(),
                        properties.getVerification().getOperationTimeoutSeconds(),
                        target.getResourceName());
                return new io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO(
                        formatConsumerGroupDetails(details));
            } finally {
                Arrays.fill(password, '\0');
            }
        });
    }

    /**
     * 腾讯云 CKAFKA 定义（2026-11-30）：云来源没有连接串（instanceId 即坐标），
     * 定义只能走云 OpenAPI DescribeTopicDetail / DescribeConsumerGroup。此前直接按
     * connectionLocator 判 SOURCE_DISABLED，目录里可打开的腾讯 Topic 定义区恒空。
     */
    private io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO cloudDefinition(
            InfrastructureSource source, InfrastructureVerificationTarget target, boolean topic) {
        if (tencentReader == null) {
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource> found;
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        try {
            found = topic
                    ? tencentReader.findKafkaTopic(credEnv, source.getRegionId(),
                            source.getInstanceId(), target.getResourceName())
                    : tencentReader.findKafkaConsumerGroup(credEnv, source.getRegionId(),
                            source.getInstanceId(), target.getResourceName());
        } catch (RuntimeException exception) {
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        if (found == null || !found.isPresent()) {
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }
        StringBuilder text = new StringBuilder();
        java.util.List<String> keys =
                new java.util.ArrayList<>(found.get().getAttributes().keySet());
        java.util.Collections.sort(keys);
        for (String key : keys) {
            text.append(key).append(" = ")
                    .append(found.get().getAttributes().get(key)).append((char) 10);
        }
        return new io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO(
                text.toString().trim());
    }

    /** 消费组详情白名单序 KV 文本（等宽行）；空 map → 空串。 */
    private static String formatConsumerGroupDetails(Map<String, String> details) {
        if (details == null || details.isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (String key : java.util.Arrays.asList(
                "state", "memberCount", "members", "committedPartitions", "lagTotal", "lagMax")) {
            String value = details.get(key);
            if (value != null && !value.isEmpty()) {
                text.append(key).append(" = ").append(value).append('\n');
            }
        }
        return text.toString().trim();
    }

    /** 白名单序 KV 文本（等宽行）；空 map → 空串（fail-closed 由前端呈现留白态）。 */
    private static String formatTopicConfigs(Map<String, String> configs) {
        if (configs == null || configs.isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (String key : TOPIC_CONFIG_WHITELIST) {
            String value = configs.get(key);
            if (value != null) {
                text.append(key).append(" = ").append(value).append('\n');
            }
        }
        return text.toString().trim();
    }

    private void validateTarget(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureVerifyScope scope) {
        validateSource(source);
        if (target == null || scope == null
                || target.getProductType() != InfrastructureProductType.KAFKA
                || target.getResourceType() == null
                || !RESOURCE_TYPES.contains(target.getResourceType())
                || target.getResourceName() == null
                || target.getResourceName().trim().isEmpty()
                || target.getParentPath() != null && !target.getParentPath().trim().isEmpty()) {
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
        if (source.getProductType() != InfrastructureProductType.KAFKA
                || source.getSourceKey() == null
                || !source.getSourceKey().equals(keyFactory.sourceKey(source))) {
            throw invalidRequest();
        }
        attributeValidator.validate(InfrastructureProductType.KAFKA,
                InfrastructureResourceType.INSTANCE, source.getSafeAttributes());
    }

    private InfrastructureScanBatch nacosDeepScan(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            InfrastructureSource source,
            Set<InfrastructureResourceType> deep,
            Instant started) {
        if (!isTestEnvironment(source.getEnvironment())
                || source.getConnectionLocator() == null) {
            return InfrastructureScanBatch.partial(resources,
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, started, elapsed(started));
        }
        InfrastructureCatalogErrorCode error;
        try {
            error = resolver.withResolvedConnection(
                    source.getConnectionLocator(), connection -> {
                        if (connection == null) {
                            return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                        }
                        Map<String, String> fields = connection.getSafeFields();
                        String bootstrap = fields.get("bootstrap.servers");
                        if (!hasText(bootstrap)) {
                            return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                        }
                        String securityProtocol = normalized(
                                fields.get("security.protocol"), "PLAINTEXT");
                        String saslMechanism = normalized(
                                fields.get("sasl.mechanism"), "PLAIN");
                        if (!safeSecurityProtocol(securityProtocol)
                                || !safeSaslMechanism(saslMechanism)) {
                            return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                        }
                        char[] password = connection.supportsReveal("password")
                                ? connection.reveal("password").toCharArray()
                                : new char[0];
                        try {
                            int connectTimeout = properties.getVerification()
                                    .getConnectTimeoutSeconds();
                            int operationTimeout = properties.getVerification()
                                    .getOperationTimeoutSeconds();
                            if (deep.contains(InfrastructureResourceType.TOPIC)) {
                                List<String> topicNames = dataPlane.listTopics(
                                        bootstrap, securityProtocol,
                                        saslMechanism, fields.get("username"), password,
                                        connectTimeout, operationTimeout);
                                // 元信息增强：批量 describeTopics 填分区/副本数；
                                // 增强可弃，失败不拖垮名字级收录。
                                Map<String, KafkaTopicMetadata> topicMeta =
                                        topicMetadataSafely(bootstrap, securityProtocol,
                                                saslMechanism, fields.get("username"), password,
                                                connectTimeout, operationTimeout);
                                appendTopics(resources, identities, topicNames, topicMeta);
                            }
                            if (deep.contains(InfrastructureResourceType.CONSUMER_GROUP)) {
                                appendStrings(resources, identities,
                                        InfrastructureResourceType.CONSUMER_GROUP,
                                        dataPlane.listConsumerGroups(bootstrap, securityProtocol,
                                                saslMechanism, fields.get("username"), password,
                                                connectTimeout, operationTimeout));
                            }
                            return null;
                        } finally {
                            Arrays.fill(password, '\0');
                        }
                    });
        } catch (InfrastructureCatalogException exception) {
            // 2026-09-18 可观测性补口：深扫枚举失败不再静默（WARN 同口径，不打堆栈）。
            log.warn("[KAFKA-SCAN] enumeration failed sourceKey={} code={} msg={}",
                    source.getSourceKey(), exception.getErrorCode(), exception.getMessage());
            return partialBatch(resources,
                    sourceErrorCode(exception.getErrorCode()), started);
        } catch (RuntimeException exception) {
            log.warn("[KAFKA-SCAN] enumeration failed sourceKey={} type={} msg={}",
                    source.getSourceKey(), exception.getClass().getSimpleName(),
                    exception.getMessage());
            return partialBatch(resources,
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL, started);
        }
        return error == null
                ? success(resources, started)
                : partialBatch(resources, error, started);
    }

    private Map<String, KafkaTopicMetadata> topicMetadataSafely(
            String bootstrap,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeout,
            int operationTimeout) {
        try {
            Map<String, KafkaTopicMetadata> meta = dataPlane.describeTopicMetadata(
                    bootstrap, securityProtocol, saslMechanism, username, password,
                    connectTimeout, operationTimeout);
            return meta == null ? Collections.emptyMap() : meta;
        } catch (RuntimeException exception) {
            return Collections.emptyMap();
        }
    }

    private void appendTopics(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            List<String> names,
            Map<String, KafkaTopicMetadata> metas) {
        if (names == null) {
            throw sourcePartial();
        }
        for (String name : names) {
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            KafkaTopicMetadata meta = metas.get(name);
            Map<String, Object> attributes = new LinkedHashMap<>();
            if (meta != null) {
                attributes.put("partitionCount", String.valueOf(meta.getPartitionCount()));
                attributes.put("replicaCount", String.valueOf(meta.getReplicaCount()));
            }
            ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                    .resourceType(InfrastructureResourceType.TOPIC)
                    .resourceName(name)
                    .parentPath(null)
                    .safeAttributes(attributeValidator.validate(
                            InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC,
                            attributes))
                    .build();
            identityValidator.validateResource(resource);
            append(resources, identities, resource);
        }
    }

    private void appendStrings(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            InfrastructureResourceType type,
            List<String> values) {
        if (values == null) {
            throw sourcePartial();
        }
        for (String value : values) {
            if (value == null || value.trim().isEmpty()) {
                continue;
            }
            ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                    .resourceType(type)
                    .resourceName(value)
                    .parentPath(null)
                    .safeAttributes(attributeValidator.validate(
                            InfrastructureProductType.KAFKA, type,
                            Collections.emptyMap()))
                    .build();
            identityValidator.validateResource(resource);
            append(resources, identities, resource);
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

    private static boolean safeSecurityProtocol(String value) {
        return "PLAINTEXT".equals(value) || "SSL".equals(value)
                || "SASL_PLAINTEXT".equals(value) || "SASL_SSL".equals(value);
    }

    private static boolean safeSaslMechanism(String value) {
        return "PLAIN".equals(value) || "SCRAM-SHA-256".equals(value)
                || "SCRAM-SHA-512".equals(value);
    }

    private static String normalized(String value, String fallback) {
        return hasText(value) ? value.trim().toUpperCase(Locale.ROOT) : fallback;
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private ScannedInfrastructureResource instance(InfrastructureSource source) {
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName(source.getInstanceId())
                .parentPath(null)
                .safeAttributes(attributeValidator.validate(InfrastructureProductType.KAFKA,
                        InfrastructureResourceType.INSTANCE, source.getSafeAttributes()))
                .build();
        identityValidator.validateResource(resource);
        return resource;
    }

    private void appendNamed(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            InfrastructureResourceType type,
            InfrastructureSource source,
            List<CloudNamedResource> values) {
        if (values == null) {
            throw sourcePartial();
        }
        for (CloudNamedResource value : values) {
            if (value == null) {
                throw sourcePartial();
            }
            ScannedInfrastructureResource resource;
            try {
                resource = namedResource(type, value, carrierOf(source));
            } catch (InfrastructureCatalogException exception) {
                throw sourcePartial();
            }
            append(resources, identities, resource);
        }
    }

    private ScannedInfrastructureResource namedResource(
            InfrastructureResourceType type, CloudNamedResource value,
            Map<String, String> carrier) {
        Map<String, Object> merged = new java.util.LinkedHashMap<String, Object>();
        if (value.getAttributes() != null) {
            merged.putAll(value.getAttributes());
        }
        merged.putAll(carrier);
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(type)
                .resourceName(value.getName())
                .parentPath(null)
                .safeAttributes(attributeValidator.validate(
                        InfrastructureProductType.KAFKA, type, merged))
                .build();
        identityValidator.validateResource(resource);
        return resource;
    }

    /**
     * 云盘点来源的承载坐标（2026-11-28）：与 RocketMQ/队列同一套语义。ALIYUN 来源的
     * instanceId 本身就是云实例 id；非云来源返回空，不写假坐标。
     */
    private static Map<String, String> carrierOf(InfrastructureSource source) {
        Map<String, String> carrier = new java.util.LinkedHashMap<String, String>();
        if (source == null || !hasText(source.getInstanceId())
                || (source.getProviderType() != InfrastructureProviderType.ALIYUN
                && source.getProviderType() != InfrastructureProviderType.TENCENT)) {
            return carrier;
        }
        carrier.put("carrierProvider", source.getProviderType() == InfrastructureProviderType.TENCENT
                ? "tencent" : "aliyun");
        carrier.put("carrierInstanceId", source.getInstanceId());
        if (hasText(source.getRegionId())) {
            carrier.put("carrierRegionId", source.getRegionId());
        }
        String cloudAccountEnv = source.getSafeAttributes() == null
                ? null : source.getSafeAttributes().get(InfrastructureCloudEnvironmentResolver.CLOUD_ACCOUNT_ENV_KEY);
        if (hasText(cloudAccountEnv)) {
            carrier.put(InfrastructureCloudEnvironmentResolver.CLOUD_ACCOUNT_ENV_KEY, cloudAccountEnv.trim());
        }
        return carrier;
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
        return InfrastructureScanBatch.success(
                MiddlewareFamilyConfirmer.confirm(resources, identityValidator),
                started, elapsed(started));
    }

    /**
     * 2026-09-24：partial 出口统一走桶确认（枚举半途失败桶缺角，但同族已见
     * ≥2 成员归族仍成立）——所有出参批次的一致性由本方法保证。
     */
    private InfrastructureScanBatch partialBatch(
            List<ScannedInfrastructureResource> resources,
            InfrastructureCatalogErrorCode error,
            Instant started) {
        return InfrastructureScanBatch.partial(
                MiddlewareFamilyConfirmer.confirm(resources, identityValidator),
                error, started, elapsed(started));
    }

    private long elapsed(Instant started) {
        return Math.max(0L, System.currentTimeMillis() - started.toEpochMilli());
    }

    private static InfrastructureCatalogErrorCode sourceErrorCode(
            InfrastructureCatalogErrorCode errorCode) {
        if (errorCode == InfrastructureCatalogErrorCode.SOURCE_TIMEOUT
                || errorCode == InfrastructureCatalogErrorCode.SOURCE_BUSY
                || errorCode == InfrastructureCatalogErrorCode.RATE_LIMITED
                || errorCode == InfrastructureCatalogErrorCode.SOURCE_PARTIAL) {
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

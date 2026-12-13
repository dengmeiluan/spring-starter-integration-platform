package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.RocketMqCatalogDataPlane;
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
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureTencentCloudReader;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.SelfHostedRocketMqGateway;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.remoting.exception.RemotingException;
import org.apache.rocketmq.tools.admin.DefaultMQAdminExt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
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

/** Closed, read-only RocketMQ inventory scanner. */
@Component
public class InfrastructureRocketMqResourceScanner implements InfrastructureResourceScanner {
    private static final Logger log = LoggerFactory.getLogger(InfrastructureRocketMqResourceScanner.class);

    private static final Set<InfrastructureResourceType> RESOURCE_TYPES =
            Collections.unmodifiableSet(EnumSet.of(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.TOPIC,
                    InfrastructureResourceType.CONSUMER_GROUP));

    private static final String RETRY_TOPIC_PREFIX = "%RETRY%";
    private static final String DLQ_TOPIC_PREFIX = "%DLQ%";

    private final AliyunCloudInventoryGateway cloudGateway;

    /**
     * 2026-11-30：腾讯云 TROCKET 读链（可选装配）。null 时 TENCENT 来源如实
     * SOURCE_DISABLED（不猜测、不调用阿里云 SDK）。
     */
    private InfrastructureTencentCloudReader tencentReader;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTencentReader(InfrastructureTencentCloudReader reader) {
        this.tencentReader = reader;
    }
    private final SelfHostedRocketMqGateway selfHostedGateway;
    private final InfrastructureResourcePolicy policy;
    private final InfrastructureConnectionResolver resolver;
    private final RocketMqCatalogDataPlane dataPlane;
    private final InfrastructureModuleProperties properties;
    private final InfrastructureResourceIdentityValidator identityValidator =
            new InfrastructureResourceIdentityValidator();
    private final InfrastructureResourceKeyFactory keyFactory =
            new InfrastructureResourceKeyFactory();
    private final SafeResourceAttributeValidator attributeValidator =
            new SafeResourceAttributeValidator();

    public InfrastructureRocketMqResourceScanner(
            AliyunCloudInventoryGateway cloudGateway,
            SelfHostedRocketMqGateway selfHostedGateway,
            InfrastructureResourcePolicy policy,
            InfrastructureConnectionResolver resolver,
            RocketMqCatalogDataPlane dataPlane,
            InfrastructureModuleProperties properties) {
        if (cloudGateway == null || selfHostedGateway == null || policy == null
                || resolver == null || dataPlane == null || properties == null) {
            throw new IllegalArgumentException("RocketMQ scanner dependencies are required");
        }
        this.cloudGateway = cloudGateway;
        this.selfHostedGateway = selfHostedGateway;
        this.policy = policy;
        this.resolver = resolver;
        this.dataPlane = dataPlane;
        this.properties = properties;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.ROCKETMQ);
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

        List<ScannedInfrastructureResource> resources = new ArrayList<>();
        Set<String> identities = new LinkedHashSet<>();
        append(resources, identities, sourceInstance(source));

        Set<InfrastructureResourceType> deep = EnumSet.copyOf(requested);
        deep.remove(InfrastructureResourceType.INSTANCE);
        if (deep.isEmpty()) {
            return success(resources, started);
        }
        if (source.getProviderType() == InfrastructureProviderType.NACOS) {
            return nacosDeepScan(resources, identities, source, deep, started);
        }

        InfrastructureCatalogErrorCode error = null;
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        if (source.getProviderType() == InfrastructureProviderType.ALIYUN) {
            // 2026-11-28：云来源盘点缺可观测性——此前成功路径没有任何日志，
            // 「扫了没」与「扫了但 0 条」分不清（线上排查云入库全靠猜）。
            log.info("[ROCKETMQ-SCAN] aliyun cloud deep scan env={} credEnv={} region={} instance={} types={}",
                    source.getEnvironment(), credEnv, source.getRegionId(), source.getInstanceId(), deep);
            if (deep.contains(InfrastructureResourceType.TOPIC)) {
                error = merge(error, appendCloudList(resources, identities,
                        InfrastructureResourceType.TOPIC, source,
                        () -> cloudGateway.listRocketMqTopics(
                                credEnv, source.getRegionId(),
                                source.getInstanceId())));
            }
            if (deep.contains(InfrastructureResourceType.CONSUMER_GROUP)) {
                error = merge(error, appendCloudList(resources, identities,
                        InfrastructureResourceType.CONSUMER_GROUP, source,
                        () -> cloudGateway.listRocketMqConsumerGroups(
                                credEnv, source.getRegionId(),
                                source.getInstanceId())));
            }
        } else if (source.getProviderType() == InfrastructureProviderType.TENCENT) {
            if (tencentReader == null) {
                return InfrastructureScanBatch.failed(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
            }
            log.info("[ROCKETMQ-SCAN] tencent cloud deep scan env={} credEnv={} region={} instance={} types={}",
                    source.getEnvironment(), credEnv, source.getRegionId(), source.getInstanceId(), deep);
            if (deep.contains(InfrastructureResourceType.TOPIC)) {
                error = merge(error, appendCloudList(resources, identities,
                        InfrastructureResourceType.TOPIC, source,
                        () -> tencentReader.listRocketMqTopics(
                                credEnv, source.getRegionId(),
                                source.getInstanceId())));
            }
            if (deep.contains(InfrastructureResourceType.CONSUMER_GROUP)) {
                error = merge(error, appendCloudList(resources, identities,
                        InfrastructureResourceType.CONSUMER_GROUP, source,
                        () -> tencentReader.listRocketMqConsumerGroups(
                                credEnv, source.getRegionId(),
                                source.getInstanceId())));
            }
        } else if (source.getProviderType() == InfrastructureProviderType.SELF_HOSTED) {
            if (deep.contains(InfrastructureResourceType.TOPIC)) {
                error = merge(error, appendSelfHostedList(resources, identities,
                        InfrastructureResourceType.TOPIC,
                        () -> selfHostedGateway.listTopics(source.getClusterAlias())));
            }
            if (deep.contains(InfrastructureResourceType.CONSUMER_GROUP)) {
                error = merge(error, appendSelfHostedList(resources, identities,
                        InfrastructureResourceType.CONSUMER_GROUP,
                        () -> selfHostedGateway.listConsumerGroups(source.getClusterAlias())));
            }
        } else {
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
        }
        return error == null ? success(resources, started) : partial(resources, error, started);
    }

    private InfrastructureScanBatch nacosDeepScan(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            InfrastructureSource source,
            Set<InfrastructureResourceType> deep,
            Instant started) {
        if (!isTestEnvironment(source.getEnvironment())
                || source.getConnectionLocator() == null) {
            return partial(resources, InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
        }
        InfrastructureCatalogErrorCode error;
        try {
            error = resolver.withResolvedConnection(
                    source.getConnectionLocator(), connection -> {
                        if (connection == null) {
                            return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                        }
                        String namesrvAddr = connection.getSafeFields().get("namesrvaddr");
                        if (!hasText(namesrvAddr)) {
                            return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                        }
                        int timeout = properties.getVerification()
                                .getOperationTimeoutSeconds();
                        if (deep.contains(InfrastructureResourceType.TOPIC)) {
                            // 2026-09-02 queueNum 回填：详列行 {topic, queueNum}，
                            // 路由不可得的 topic 仅缺该属性，行不丢。
                            appendTopicDetails(resources, identities,
                                    dataPlane.listTopicsDetailed(namesrvAddr, timeout));
                        }
                        if (deep.contains(InfrastructureResourceType.CONSUMER_GROUP)) {
                            // 2026-09-02 消费者元信息回填：topic→消费组聚合 +
                            // 在线状态/订阅条目数（均为 broker/nameserver 只读）。
                            appendGroupDetails(resources, identities,
                                    dataPlane.listConsumerGroupsDetailed(
                                            namesrvAddr, timeout));
                        }
                        return null;
                    });
        } catch (InfrastructureCatalogException exception) {
            // 2026-09-18 可观测性补口：枚举失败（含不可达/超时）此前静默降级，
            // 与降噪批同口径：WARN 带上下文，不打堆栈。
            log.warn("[ROCKETMQ-SCAN] enumeration failed sourceKey={} code={} msg={}",
                    source.getSourceKey(), exception.getErrorCode(), exception.getMessage());
            return partial(resources, sourceErrorCode(exception.getErrorCode()), started);
        } catch (RuntimeException exception) {
            log.warn("[ROCKETMQ-SCAN] enumeration failed sourceKey={} type={} msg={}",
                    source.getSourceKey(), exception.getClass().getSimpleName(),
                    exception.getMessage());
            return partial(resources, InfrastructureCatalogErrorCode.SOURCE_PARTIAL, started);
        }
        return error == null ? success(resources, started)
                : partial(resources, error, started);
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
                            InfrastructureProductType.ROCKETMQ, type,
                            Collections.emptyMap()))
                    .build();
            identityValidator.validateResource(resource);
            append(resources, identities, resource);
        }
    }

    /** 2026-09-02：消费者组详列收录——state/subscriptionCount 过白名单。 */
    private void appendGroupDetails(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            List<java.util.Map<String, String>> rows) {
        if (rows == null) {
            throw sourcePartial();
        }
        for (java.util.Map<String, String> row : rows) {
            String name = row.get("group");
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            java.util.Map<String, String> attributes = new java.util.LinkedHashMap<>(row);
            attributes.remove("group");
            append(resources, identities, resource(
                    InfrastructureResourceType.CONSUMER_GROUP, name, attributes));
        }
    }

    /** 2026-09-02：TOPIC 详列收录——queueNum 过 validator 白名单，topicRole 照常派生。 */
    private void appendTopicDetails(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            List<java.util.Map<String, String>> rows) {
        if (rows == null) {
            throw sourcePartial();
        }
        for (java.util.Map<String, String> row : rows) {
            String name = row.get("topic");
            if (name == null || name.trim().isEmpty()) {
                continue;
            }
            java.util.Map<String, Object> attributes = new java.util.LinkedHashMap<>();
            String queueNum = row.get("queueNum");
            if (queueNum != null) {
                attributes.put("queueNum", queueNum);
            }
            append(resources, identities, resource(
                    InfrastructureResourceType.TOPIC, name, attributes));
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
        Optional<CloudInfrastructureInstance> found = cloudGateway.findInstance(
                InfrastructureCloudEnvironmentResolver.credentialEnvironment(source),
                source.getRegionId(),
                InfrastructureProductType.ROCKETMQ, source.getInstanceId());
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
                        String namesrvAddr = connection.getSafeFields().get("namesrvaddr");
                        if (!hasText(namesrvAddr)) {
                            throw new InfrastructureCatalogException(
                                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
                        }
                        int timeout = properties.getVerification()
                                .getOperationTimeoutSeconds();
                        if (target.getResourceType() == InfrastructureResourceType.TOPIC) {
                            return dataPlane.listTopics(namesrvAddr, timeout)
                                    .contains(target.getResourceName());
                        }
                        if (target.getResourceType() == InfrastructureResourceType.CONSUMER_GROUP) {
                            // RocketMQ 4.x exposes no name-server level consumer-group
                            // enumeration; the data plane stays closed for this type.
                            return dataPlane.listConsumerGroups(namesrvAddr, timeout)
                                    .contains(target.getResourceName());
                        }
                        return Boolean.FALSE;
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
                        InfrastructureProductType.ROCKETMQ, type, Collections.emptyMap()))
                .build();
        identityValidator.validateResource(resource);
        return resource;
    }

    private InfrastructureVerificationResult verifyNamed(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Instant started) {
        Optional<CloudNamedResource> found;
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        if (target.getResourceType() == InfrastructureResourceType.TOPIC) {
            found = cloudGateway.findRocketMqTopic(
                    credEnv, source.getRegionId(),
                    source.getInstanceId(), target.getResourceName());
        } else {
            found = cloudGateway.findRocketMqConsumerGroup(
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
        CloudNamedResource value = found.get();
        if (!target.getResourceName().equals(value.getName())) {
            throw sourcePartial();
        }
        ScannedInfrastructureResource resource;
        try {
            resource = cloudNamed(target.getResourceType(), value, carrierOf(source));
        } catch (InfrastructureCatalogException exception) {
            throw sourcePartial();
        }
        return resourceMatches(target, source, resource)
                ? result(source, target, InfrastructureVerificationStatus.FOUND,
                null, resource, started)
                : result(source, target, InfrastructureVerificationStatus.NOT_FOUND,
                InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, null, started);
    }

    /**
     * 2026-11-29 2.0.377：RocketMQ 消费组定义（云来源）。
     *
     * <p>产线全量核对发现：云端消费组点开「定义」返回 400 UNSUPPORTED —— scanner 只有
     * KAFKA 实现 consumerGroupDetails，RocketMQ 默认抛 UnsupportedOperationException。
     * 云来源（ALIYUN, rmq-cn-*）转发 5.0 {@code GetConsumerGroup}，把 data 标量展平成
     * 稳定 KV 文本（与面板同源同字段，不编造位点）。</p>
     */
    @Override
    public InfrastructureResourceDefinitionVO consumerGroupDetails(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        validateSource(source);
        if (target == null
                || target.getResourceType() != InfrastructureResourceType.CONSUMER_GROUP
                || !hasText(target.getResourceName())) {
            throw invalidRequest();
        }
        if (source.getProviderType() != InfrastructureProviderType.ALIYUN
                && source.getProviderType() != InfrastructureProviderType.TENCENT) {
            throw new UnsupportedOperationException(
                    "RocketMQ consumer group details require ALIYUN or TENCENT cloud source");
        }
        if (source.getProviderType() == InfrastructureProviderType.TENCENT
                && tencentReader == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource> found;
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        try {
            found = source.getProviderType() == InfrastructureProviderType.TENCENT
                    ? tencentReader.findRocketMqConsumerGroup(
                            credEnv, source.getRegionId(),
                            source.getInstanceId(), target.getResourceName())
                    : cloudGateway.findRocketMqConsumerGroup(
                            credEnv, source.getRegionId(),
                            source.getInstanceId(), target.getResourceName());
        } catch (RuntimeException exception) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        if (found == null || !found.isPresent()) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }
        StringBuilder text = new StringBuilder();
        text.append("consumerGroupId=").append(found.get().getName()).append((char) 10);
        java.util.List<String> keys =
                new java.util.ArrayList<>(found.get().getAttributes().keySet());
        java.util.Collections.sort(keys);
        for (String key : keys) {
            text.append(key).append('=')
                    .append(found.get().getAttributes().get(key)).append((char) 10);
        }
        return new InfrastructureResourceDefinitionVO(text.toString());
    }

    @Override
    public InfrastructureResourceDefinitionVO topicConfigs(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        validateSource(source);
        if (target == null
                || target.getResourceType() != InfrastructureResourceType.TOPIC
                || !hasText(target.getResourceName())) {
            throw invalidRequest();
        }

        // 2026-11-29 2.0.378：云来源（ALIYUN, rmq-cn-*）走 5.0 getTopic；
        // 此前一律要求 NACOS 连接，云端 Topic 点「配置」返回 503 SOURCE_PARTIAL（实测）。
        if (source.getProviderType() == InfrastructureProviderType.ALIYUN) {
            return cloudTopicConfig(source, target);
        }
        if (source.getProviderType() == InfrastructureProviderType.TENCENT) {
            return tencentTopicConfig(source, target);
        }
        // 其余（NACOS）需要 name-server 地址
        if (source.getProviderType() != InfrastructureProviderType.NACOS
                || source.getConnectionLocator() == null) {
            throw new UnsupportedOperationException(
                "RocketMQ topic config requires Nacos or ALIYUN cloud source");
        }

        return resolver.withResolvedConnection(
            source.getConnectionLocator(),
            connection -> {
                if (connection == null) {
                    throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
                }

                String namesrvAddr = connection.getSafeFields().get("namesrvaddr");
                if (!hasText(namesrvAddr)) {
                    throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
                }

                String topicName = target.getResourceName();

                // 创建 admin 客户端（复用 dataPlane 的模式）
                DefaultMQAdminExt admin = new DefaultMQAdminExt();
                admin.setNamesrvAddr(namesrvAddr);
                admin.setAdminExtGroup("infra-topic-config-reader");
                admin.setInstanceName("infra-config-" + System.currentTimeMillis());

                try {
                    admin.start();

                    // 获取 topic 配置（从第一个 broker 获取）
                    org.apache.rocketmq.common.TopicConfig topicConfig =
                        admin.examineTopicConfig(namesrvAddr.split("[,;]")[0], topicName);

                    if (topicConfig == null) {
                        throw new InfrastructureCatalogException(
                            InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
                    }

                    // 构建 KV 文本（与 Kafka 格式对齐）
                    StringBuilder sb = new StringBuilder();
                    sb.append("writeQueueNums = ").append(topicConfig.getWriteQueueNums()).append("\n");
                    sb.append("readQueueNums = ").append(topicConfig.getReadQueueNums()).append("\n");
                    sb.append("perm = ").append(topicConfig.getPerm()).append("\n");
                    sb.append("topicSysFlag = ").append(topicConfig.getTopicSysFlag()).append("\n");
                    sb.append("order = ").append(topicConfig.isOrder()).append("\n");

                    return new InfrastructureResourceDefinitionVO(sb.toString());

                } catch (MQClientException | RemotingException | InterruptedException e) {
                    throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
                } catch (Exception e) {
                    throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.INTERNAL_ERROR);
                } finally {
                    try {
                        admin.shutdown();
                    } catch (Exception ignored) {
                        // shutdown is best-effort
                    }
                }
            });
    }

    private static String flattenDefinition(
            io.github.dengmeiluan.infra.provider.model.CloudNamedResource resource) {
        java.util.List<String> keys = new java.util.ArrayList<>(resource.getAttributes().keySet());
        java.util.Collections.sort(keys);
        StringBuilder text = new StringBuilder();
        for (String key : keys) {
            text.append(key).append('=').append(resource.getAttributes().get(key)).append((char) 10);
        }
        return text.toString();
    }

    /** 腾讯云 Topic 配置：TROCKET {@code DescribeTopic} 标量字段展平为 KV（同面板同源）。 */
    private InfrastructureResourceDefinitionVO tencentTopicConfig(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        if (tencentReader == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource> found;
        try {
            found = tencentReader.findRocketMqTopic(
                    InfrastructureCloudEnvironmentResolver.credentialEnvironment(source),
                    source.getRegionId(),
                    source.getInstanceId(), target.getResourceName());
        } catch (RuntimeException exception) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        if (found == null || !found.isPresent()) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }
        return new InfrastructureResourceDefinitionVO(flattenDefinition(found.get()));
    }

    /** 云 Topic 配置：5.0 {@code getTopic} 的标量字段展平为 KV（与面板同源，不编造队列数）。 */
    private InfrastructureResourceDefinitionVO cloudTopicConfig(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource> found;
        try {
            found = cloudGateway.findRocketMqTopic(
                    InfrastructureCloudEnvironmentResolver.credentialEnvironment(source),
                    source.getRegionId(),
                    source.getInstanceId(), target.getResourceName());
        } catch (RuntimeException exception) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        if (found == null || !found.isPresent()) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }
        StringBuilder text = new StringBuilder();
        java.util.List<String> keys =
                new java.util.ArrayList<>(found.get().getAttributes().keySet());
        java.util.Collections.sort(keys);
        for (String key : keys) {
            text.append(key).append('=')
                    .append(found.get().getAttributes().get(key)).append((char) 10);
        }
        return new InfrastructureResourceDefinitionVO(text.toString());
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
                || target.getProductType() != InfrastructureProductType.ROCKETMQ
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
        if (source.getProductType() != InfrastructureProductType.ROCKETMQ
                || source.getSourceKey() == null
                || !source.getSourceKey().equals(keyFactory.sourceKey(source))) {
            throw invalidRequest();
        }
        attributeValidator.validate(InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.INSTANCE, source.getSafeAttributes());
    }

    private ScannedInfrastructureResource sourceInstance(InfrastructureSource source) {
        return resource(InfrastructureResourceType.INSTANCE, source.getInstanceId(),
                source.getSafeAttributes());
    }

    private ScannedInfrastructureResource cloudInstance(CloudInfrastructureInstance value) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.putAll(attributeValidator.validate(InfrastructureProductType.ROCKETMQ,
                InfrastructureResourceType.INSTANCE, value.getAttributes()));
        put(attributes, "displayName", value.getInstanceName());
        put(attributes, "status", value.getStatus());
        put(attributes, "version", value.getVersion());
        put(attributes, "specification", value.getSpecification());
        return resource(InfrastructureResourceType.INSTANCE, value.getInstanceId(), attributes);
    }

    private ScannedInfrastructureResource cloudNamed(
            InfrastructureResourceType type, CloudNamedResource value,
            Map<String, String> carrier) {
        Map<String, Object> merged = new java.util.LinkedHashMap<String, Object>();
        if (value.getAttributes() != null) {
            merged.putAll(value.getAttributes());
        }
        merged.putAll(carrier);
        return resource(type, value.getName(), merged);
    }

    private ScannedInfrastructureResource selfHostedNamed(
            InfrastructureResourceType type, String name) {
        return resource(type, name, Collections.emptyMap());
    }

    private ScannedInfrastructureResource resource(
            InfrastructureResourceType type, String name, Map<String, ?> attributes) {
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(type).resourceName(name).parentPath(null)
                .safeAttributes(attributeValidator.validate(
                        InfrastructureProductType.ROCKETMQ, type,
                        withTopicRole(type, name, attributes)))
                .build();
        identityValidator.validateResource(resource);
        return resource;
    }

    private InfrastructureCatalogErrorCode appendCloudList(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            InfrastructureResourceType type,
            InfrastructureSource source,
            CloudListSupplier supplier) {
        List<CloudNamedResource> values;
        try {
            values = supplier.load();
        } catch (InfrastructureCatalogException exception) {
            // 2026-09-18 可观测性补口：云上枚举失败不再静默（helper 无 source 上下文，
            // 以资源类型标识；降级语义不变）。
            log.warn("[ROCKETMQ-SCAN] cloud {} enumeration failed code={} msg={}",
                    type, exception.getErrorCode(), exception.getMessage());
            return sourceErrorCode(exception.getErrorCode());
        } catch (RuntimeException exception) {
            log.warn("[ROCKETMQ-SCAN] cloud {} enumeration failed type={} msg={}",
                    type, exception.getClass().getSimpleName(), exception.getMessage());
            return InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
        }
        if (values == null) {
            log.warn("[ROCKETMQ-SCAN] cloud {} enumeration returned null", type);
            return InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
        }
        log.info("[ROCKETMQ-SCAN] cloud {} enumerated={}", type, values.size());
        InfrastructureCatalogErrorCode error = null;
        for (CloudNamedResource value : values) {
            try {
                if (value == null) {
                    throw sourcePartial();
                }
                append(resources, identities, cloudNamed(type, value,
                        carrierOf(source)));
            } catch (InfrastructureCatalogException exception) {
                error = InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
            }
        }
        return error;
    }

    /**
     * 云盘点来源的承载坐标（2026-11-28）：ALIYUN 来源的 instanceId 本身就是云实例 id，
     * 直接作为 carrier* 写入——与 RabbitMQ 队列同一套语义，位置能回答「落在哪个云实例」。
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

    private InfrastructureCatalogErrorCode appendSelfHostedList(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            InfrastructureResourceType type,
            TextListSupplier supplier) {
        List<String> values;
        try {
            values = supplier.load();
        } catch (InfrastructureCatalogException exception) {
            // 2026-09-18 可观测性补口：自建枚举失败不再静默（降级语义不变）。
            log.warn("[ROCKETMQ-SCAN] self-hosted {} enumeration failed code={} msg={}",
                    type, exception.getErrorCode(), exception.getMessage());
            return sourceErrorCode(exception.getErrorCode());
        } catch (RuntimeException exception) {
            log.warn("[ROCKETMQ-SCAN] self-hosted {} enumeration failed type={} msg={}",
                    type, exception.getClass().getSimpleName(), exception.getMessage());
            return InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
        }
        if (values == null) {
            return InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
        }
        InfrastructureCatalogErrorCode error = null;
        for (String value : values) {
            try {
                append(resources, identities, selfHostedNamed(type, value));
            } catch (InfrastructureCatalogException exception) {
                error = InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
            }
        }
        return error;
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
        return InfrastructureScanBatch.success(
                MiddlewareFamilyConfirmer.confirm(resources, identityValidator),
                started, elapsed(started));
    }

    private InfrastructureScanBatch partial(
            List<ScannedInfrastructureResource> resources,
            InfrastructureCatalogErrorCode error,
            Instant started) {
        // 2026-09-24：partial 出口同样桶确认（枚举半途失败桶缺角，同族已见
        // ≥2 成员归族仍成立）。
        return InfrastructureScanBatch.partial(
                MiddlewareFamilyConfirmer.confirm(resources, identityValidator),
                error, started, elapsed(started));
    }

    private long elapsed(Instant started) {
        return Math.max(0L, System.currentTimeMillis() - started.toEpochMilli());
    }

    /**
     * 为 TOPIC 资源派生投递链路角色。RocketMQ 用命名约定表达重试/死信 topic：
     * {@code %RETRY%<group>} 与 {@code %DLQ%<group>}。此派生纯字符串解析，
     * 不产生任何 broker 调用，也不改变已有属性。
     */
    private static Map<String, Object> withTopicRole(
            InfrastructureResourceType type, String name, Map<String, ?> attributes) {
        Map<String, Object> merged = new LinkedHashMap<>();
        if (attributes != null) {
            merged.putAll(attributes);
        }
        if (type != InfrastructureResourceType.TOPIC || name == null) {
            return merged;
        }
        String role = "NORMAL";
        String group = null;
        if (name.startsWith(RETRY_TOPIC_PREFIX)) {
            role = "RETRY";
            group = name.substring(RETRY_TOPIC_PREFIX.length());
        } else if (name.startsWith(DLQ_TOPIC_PREFIX)) {
            role = "DLQ";
            group = name.substring(DLQ_TOPIC_PREFIX.length());
        }
        merged.put("topicRole", role);
        if (group != null && !group.trim().isEmpty()) {
            merged.put("linkedGroup", group);
        }
        return merged;
    }

    private static void put(Map<String, Object> attributes, String name, String value) {
        if (value != null && !value.trim().isEmpty()) {
            attributes.put(name, value);
        }
    }

    private static InfrastructureCatalogErrorCode merge(
            InfrastructureCatalogErrorCode current,
            InfrastructureCatalogErrorCode next) {
        if (current == null || current == InfrastructureCatalogErrorCode.SOURCE_PARTIAL) {
            return next == null ? current : next;
        }
        return current;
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

    @FunctionalInterface
    private interface CloudListSupplier {
        List<CloudNamedResource> load();
    }

    @FunctionalInterface
    private interface TextListSupplier {
        List<String> load();
    }
}

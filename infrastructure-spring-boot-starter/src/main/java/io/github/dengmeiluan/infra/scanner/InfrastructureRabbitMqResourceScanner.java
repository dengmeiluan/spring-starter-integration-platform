package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.RabbitMqCatalogDataPlane;
import io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.catalog.SafeResourceAttributeValidator;
import io.github.dengmeiluan.infra.catalog.ScannedInfrastructureResource;
import io.github.dengmeiluan.infra.cloud.AliyunAmqpQueueInventory;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureTencentCloudReader;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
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
 * Closed, read-only RabbitMQ resource scanner.
 *
 * <p>Instance metadata is always derived from the {@link InfrastructureSource} so a
 * connection-backed RabbitMQ source is immediately searchable without any data plane
 * access. QUEUE/EXCHANGE enumeration uses the read-only RabbitMQ management HTTP API
 * through {@link RabbitMqCatalogDataPlane} for NACOS sources in test environments;
 * ALIYUN sources still fail closed until a cloud queue API lands.</p>
 */
@Component
public class InfrastructureRabbitMqResourceScanner implements InfrastructureResourceScanner {
    private static final Logger log = LoggerFactory.getLogger(InfrastructureRabbitMqResourceScanner.class);
    private static final Set<InfrastructureResourceType> RESOURCE_TYPES =
            Collections.unmodifiableSet(EnumSet.of(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.QUEUE,
                    InfrastructureResourceType.EXCHANGE));

    private static final int DEFAULT_MANAGEMENT_PORT = 15672;
    private static final int TLS_MANAGEMENT_PORT = 15671;

    private final AliyunCloudInventoryGateway cloudGateway;

    /**
     * 2026-11-30：腾讯云 TRABBIT 读链（可选装配）。null 时 TENCENT 来源如实
     * SOURCE_DISABLED（不猜测、不调用阿里云 SDK）。
     */
    private InfrastructureTencentCloudReader tencentReader;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTencentReader(InfrastructureTencentCloudReader reader) {
        this.tencentReader = reader;
    }
    private final InfrastructureResourcePolicy policy;
    private final InfrastructureConnectionResolver resolver;
    private final RabbitMqCatalogDataPlane dataPlane;
    /**
     * 2026-11-28：云侧 RabbitMQ 队列名单（多厂商）。阿里云 AMQP 与腾讯 TDMQ 都是
     * 「云托管、无 15672」，旧实现整段让位 → 目录 QUEUE=0。这里只取「队列名」这一种身份，
     * 属性留给实时卡；厂商由各实现的 {@code supports(host)} 自述，扫描器不硬编码。
     */
    private final java.util.List<io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory>
            cloudQueueInventories;
    private final InfrastructureModuleProperties properties;
    private final InfrastructureResourceIdentityValidator identityValidator =
            new InfrastructureResourceIdentityValidator();
    private final InfrastructureResourceKeyFactory keyFactory =
            new InfrastructureResourceKeyFactory();
    private final SafeResourceAttributeValidator attributeValidator =
            new SafeResourceAttributeValidator();

    /** 未解析的配置占位符名(如 {@code ${rabbitmq.queue.x}}):不是业务资源,不入目录。 */
    private static final java.util.regex.Pattern PLACEHOLDER_NAME =
            java.util.regex.Pattern.compile("\\$\\{[^{}]*\\}");

    /** 包级可见:门禁直接判「这个名字该不该入库」。 */
    static boolean placeholderName(String value) {
        return value != null && PLACEHOLDER_NAME.matcher(value.trim()).matches();
    }

    public InfrastructureRabbitMqResourceScanner(
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourcePolicy policy,
            InfrastructureConnectionResolver resolver,
            RabbitMqCatalogDataPlane dataPlane,
            InfrastructureModuleProperties properties) {
        this(cloudGateway, policy, resolver, dataPlane, properties,
                (org.springframework.beans.factory.ObjectProvider<
                        io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory>) null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public InfrastructureRabbitMqResourceScanner(
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourcePolicy policy,
            InfrastructureConnectionResolver resolver,
            RabbitMqCatalogDataPlane dataPlane,
            InfrastructureModuleProperties properties,
            org.springframework.beans.factory.ObjectProvider<
                    io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory> cloudQueueProvider) {
        this.cloudQueueInventories = cloudQueueProvider == null
                ? java.util.Collections.emptyList()
                : cloudQueueProvider.stream().collect(java.util.stream.Collectors.toList());
        if (cloudGateway == null || policy == null || resolver == null
                || dataPlane == null || properties == null) {
            throw new IllegalArgumentException("RabbitMQ scanner dependencies are required");
        }
        this.cloudGateway = cloudGateway;
        this.policy = policy;
        this.resolver = resolver;
        this.dataPlane = dataPlane;
        this.properties = properties;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.RABBITMQ);
    }

    @Override
    public InfrastructureScanBatch scan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes) {
        Instant started = Instant.now();
        log.info("[RABBITMQ-SCAN] scan called sourceKey={} provider={} env={} requested={} source={}",
                source == null ? "null" : source.getSourceKey(),
                source == null ? "null" : source.getProviderType(),
                source == null ? "null" : source.getEnvironment(),
                requestedResourceTypes, source);
        try {
            return scanInternal(source, requestedResourceTypes, started);
        } catch (RuntimeException exception) {
            log.error("[RABBITMQ-SCAN] scan failed sourceKey={} type={} msg={}",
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
            return InfrastructureScanBatch.failed(policyError, started);
        }
        if (source.getProviderType() != InfrastructureProviderType.ALIYUN
                && source.getProviderType() != InfrastructureProviderType.NACOS
                && source.getProviderType() != InfrastructureProviderType.TENCENT) {
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
        }

        List<ScannedInfrastructureResource> resources = new ArrayList<>();
        Set<String> identities = new LinkedHashSet<>();
        append(resources, identities, instance(source));
        Set<InfrastructureResourceType> deep = EnumSet.copyOf(requested);
        deep.remove(InfrastructureResourceType.INSTANCE);
        if (deep.isEmpty()) {
            return success(resources, started);
        }
        // NACOS: enumerate QUEUE/EXCHANGE through the read-only management API
        // (test environments only; production keeps instance-only observation).
        if (source.getProviderType() == InfrastructureProviderType.NACOS) {
            return nacosDeepScan(resources, identities, source, deep, started);
        }
        // ALIYUN：云盘点来源（实例来自云 OpenAPI，本就是云实例 id）。队列走云名单枚举，
        // 与 NACOS 派生来源写同一套 carrier* 承载坐标。此前这里直接 SOURCE_DISABLED，
        // 导致「登记了阿里云盘点来源」时 RABBITMQ 队列永远入不了库（2.0.298 之后仍如此）。
        if (source.getProviderType() == InfrastructureProviderType.ALIYUN) {
            return aliyunDeepScan(resources, identities, source, deep, started);
        }
        if (source.getProviderType() == InfrastructureProviderType.TENCENT) {
            return tencentDeepScan(resources, identities, source, deep, started);
        }
        return partial(resources, InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
    }

    /**
     * 云盘点来源的 RABBITMQ 深扫：实例 id 来自云目录（不是连接串），直接喂给云名单实现。
     * 无 QUERY 实现（如腾讯 TDMQ 未授权账号）→ 空名单 → PARTIAL，绝不臆造队列。
     */
    private InfrastructureScanBatch aliyunDeepScan(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            InfrastructureSource source,
            Set<InfrastructureResourceType> deep,
            Instant started) {
        boolean wantsQueue = deep.contains(InfrastructureResourceType.QUEUE);
        boolean wantsExchange = deep.contains(InfrastructureResourceType.EXCHANGE);
        if (!wantsQueue && !wantsExchange) {
            return success(resources, started);
        }
        RabbitMqCloudQueueInventory candidate = null;
        for (RabbitMqCloudQueueInventory inventory : cloudQueueInventories) {
            if (inventory != null && inventory.supports(source.getInstanceId())) {
                candidate = inventory;
                break;
            }
        }
        if (candidate == null) {
            if (!wantsQueue) {
                // 只要求交换机且当前云侧无对应名单实现（如腾讯）→ 如实缺席（成功、不臆造）
                return success(resources, started);
            }
            // 云实例 id 不是任何已知云 MQ 形态（如 mse-* 登记实例误配为 ALIYUN 来源）
            log.warn("[RABBITMQ-DEEP-SCAN] aliyun source instance not a cloud MQ id sourceKey={} "
                    + "instance={}", source.getSourceKey(), source.getInstanceId());
            return partial(resources, InfrastructureCatalogErrorCode.SOURCE_PARTIAL, started);
        }
        Map<String, String> carrier = new java.util.LinkedHashMap<String, String>();
        carrier.put("carrierProvider", cloudInventoryProviderTag(candidate));
        carrier.put("carrierInstanceId", source.getInstanceId());
        if (hasText(source.getRegionId())) {
            carrier.put("carrierRegionId", source.getRegionId());
        }
        String cloudAccountEnv = source.getSafeAttributes() == null
                ? null : source.getSafeAttributes().get(InfrastructureCloudEnvironmentResolver.CLOUD_ACCOUNT_ENV_KEY);
        if (hasText(cloudAccountEnv)) {
            carrier.put(InfrastructureCloudEnvironmentResolver.CLOUD_ACCOUNT_ENV_KEY, cloudAccountEnv.trim());
        }
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        boolean queueAbsent = false;
        if (wantsQueue) {
            List<String> queues;
            try {
                queues = candidate.listQueues(credEnv, source.getRegionId(),
                        source.getInstanceId(), null);
            } catch (RuntimeException failure) {
                log.warn("[RABBITMQ-DEEP-SCAN] aliyun queue enumeration failed sourceKey={} instance={} "
                        + "msg={}", source.getSourceKey(), source.getInstanceId(), failure.getMessage());
                return partial(resources, InfrastructureCatalogErrorCode.SOURCE_PARTIAL, started);
            }
            if (queues == null || queues.isEmpty()) {
                queueAbsent = true;
            } else {
                appendStrings(resources, identities, InfrastructureResourceType.QUEUE, queues, carrier);
                log.info("[RABBITMQ-DEEP-SCAN] aliyun cloud-managed queues={} sourceKey={} instance={}",
                        queues.size(), source.getSourceKey(), source.getInstanceId());
            }
        }
        if (wantsExchange) {
            // 2026-11-29：阿里云 ListExchanges 是官方只读接口（此前误判「无交换机读接口」）；
            // 腾讯侧默认空＝该云暂无接口，如实缺席、不臆造。
            List<String> exchanges;
            try {
                exchanges = candidate.listExchanges(credEnv, source.getRegionId(),
                        source.getInstanceId(), null);
            } catch (RuntimeException failure) {
                log.warn("[RABBITMQ-DEEP-SCAN] aliyun exchange enumeration failed sourceKey={} instance={} "
                        + "msg={}", source.getSourceKey(), source.getInstanceId(), failure.getMessage());
                return partial(resources, InfrastructureCatalogErrorCode.SOURCE_PARTIAL, started);
            }
            if (exchanges != null && !exchanges.isEmpty()) {
                appendStrings(resources, identities, InfrastructureResourceType.EXCHANGE, exchanges, carrier);
                log.info("[RABBITMQ-DEEP-SCAN] aliyun cloud-managed exchanges={} sourceKey={} instance={}",
                        exchanges.size(), source.getSourceKey(), source.getInstanceId());
            }
        }
        // 队列缺席仍是「可疑的部分结果」（云实例应有队列）；交换机缺席按设计如实成功。
        if (queueAbsent) {
            return partial(resources, InfrastructureCatalogErrorCode.SOURCE_PARTIAL, started);
        }
        return success(resources, started);
    }

    /** 腾讯云 TRABBIT：队列走 DescribeRabbitMQServerlessQueues（vhost 默认 /）。 */
    private InfrastructureScanBatch tencentDeepScan(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            InfrastructureSource source,
            Set<InfrastructureResourceType> deep,
            Instant started) {
        if (tencentReader == null) {
            return partial(resources, InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
        }
        boolean wantsQueue = deep.contains(InfrastructureResourceType.QUEUE);
        boolean wantsExchange = deep.contains(InfrastructureResourceType.EXCHANGE);
        if (!wantsQueue) {
            // 腾讯 TDMQ 无交换机读接口：只要求交换机时如实缺席，不臆造。
            return success(resources, started);
        }
        List<String> queues;
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        try {
            queues = queueNames(tencentReader.listRabbitMqQueues(
                    credEnv, source.getRegionId(),
                    source.getInstanceId(), "/"));
        } catch (RuntimeException failure) {
            log.warn("[RABBITMQ-DEEP-SCAN] tencent queue enumeration failed sourceKey={} instance={} "
                    + "msg={}", source.getSourceKey(), source.getInstanceId(), failure.getMessage());
            return partial(resources, InfrastructureCatalogErrorCode.SOURCE_PARTIAL, started);
        }
        Map<String, String> carrier = new java.util.LinkedHashMap<String, String>();
        carrier.put("carrierProvider", "tencent");
        carrier.put("carrierInstanceId", source.getInstanceId());
        if (hasText(source.getRegionId())) {
            carrier.put("carrierRegionId", source.getRegionId());
        }
        String cloudAccountEnv = source.getSafeAttributes() == null
                ? null : source.getSafeAttributes().get(InfrastructureCloudEnvironmentResolver.CLOUD_ACCOUNT_ENV_KEY);
        if (hasText(cloudAccountEnv)) {
            carrier.put(InfrastructureCloudEnvironmentResolver.CLOUD_ACCOUNT_ENV_KEY, cloudAccountEnv.trim());
        }
        if (queues.isEmpty()) {
            return partial(resources, InfrastructureCatalogErrorCode.SOURCE_PARTIAL, started);
        }
        appendStrings(resources, identities, InfrastructureResourceType.QUEUE, queues, carrier);
        log.info("[RABBITMQ-DEEP-SCAN] tencent queues={} sourceKey={} instance={}",
                queues.size(), source.getSourceKey(), source.getInstanceId());
        return success(resources, started);
    }

    private static List<String> queueNames(
            List<io.github.dengmeiluan.infra.provider.model.CloudNamedResource> values) {
        List<String> names = new ArrayList<String>();
        if (values == null) {
            return names;
        }
        for (io.github.dengmeiluan.infra.provider.model.CloudNamedResource value : values) {
            if (value != null && hasText(value.getName())) {
                names.add(value.getName());
            }
        }
        return names;
    }

    private InfrastructureScanBatch nacosDeepScan(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            InfrastructureSource source,
            Set<InfrastructureResourceType> deep,
            Instant started) {
        if (!isTestEnvironment(source.getEnvironment())
                || source.getConnectionLocator() == null) {
            log.warn("[RABBITMQ-DEEP-SCAN] skipped sourceKey={} environment={} locator={}",
                    source.getSourceKey(), source.getEnvironment(),
                    source.getConnectionLocator() == null);
            return partial(resources, InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
        }
        InfrastructureCatalogErrorCode error;
        try {
            error = resolver.withResolvedConnection(
                    source.getConnectionLocator(), connection -> {
                        if (connection == null) {
                            log.warn("[RABBITMQ-DEEP-SCAN] resolved connection is NULL sourceKey={}",
                                    source.getSourceKey());
                            return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                        }
                        Map<String, String> fields = connection.getSafeFields();
                        String host = fields.get("host");
                        String port = fields.get("port");
                        if (!hasText(host) || !digitsOnly(port)) {
                            log.warn("[RABBITMQ-DEEP-SCAN] host/port unavailable sourceKey={} fields={}",
                                    source.getSourceKey(), fields.keySet());
                            return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                        }
                        boolean ssl = "true".equalsIgnoreCase(fields.get("ssl"));
                        String managementBase = managementBaseUri(host, port, ssl);
                        if (managementBase == null) {
                            log.warn("[RABBITMQ-DEEP-SCAN] management base unavailable host={} port={}",
                                    host, port);
                            return InfrastructureCatalogErrorCode.SOURCE_DISABLED;
                        }
                        // 云托管（阿里云 AMQP / 腾讯 TDMQ）：无 15672 management API，
                        // 只走各自云 OpenAPI 取队列名。厂商判断交给实现 supports(host)。
                        io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory cloudInventory =
                                cloudInventoryFor(host);
                        if (cloudInventory != null) {
                            String cloudInstanceId = cloudInstanceIdOf(host);
                            if (cloudInstanceId == null) {
                                log.warn("[RABBITMQ-DEEP-SCAN] cloud host 无实例段 host={} "
                                        + "sourceKey={}", host, source.getSourceKey());
                                return InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
                            }
                            String cloudRegion = cloudRegionForCall(source.getRegionId(), host);
                            String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
                            Map<String, String> carrier = new java.util.LinkedHashMap<String, String>();
                            carrier.put("carrierProvider", cloudInventoryProviderTag(cloudInventory));
                            carrier.put("carrierInstanceId", cloudInstanceId);
                            if (hasText(cloudRegion)) {
                                carrier.put("carrierRegionId", cloudRegion);
                            }
                            String cloudAccountEnv = source.getSafeAttributes() == null
                                    ? null : source.getSafeAttributes().get(
                                    InfrastructureCloudEnvironmentResolver.CLOUD_ACCOUNT_ENV_KEY);
                            if (hasText(cloudAccountEnv)) {
                                carrier.put(InfrastructureCloudEnvironmentResolver.CLOUD_ACCOUNT_ENV_KEY,
                                        cloudAccountEnv.trim());
                            }
                            if (deep.contains(InfrastructureResourceType.QUEUE)) {
                                List<String> cloudQueues = cloudInventory.listQueues(
                                        credEnv, cloudRegion,
                                        cloudInstanceId, fields.get("virtualHost"));
                                log.info("[RABBITMQ-DEEP-SCAN] cloud-managed via cloud-api queues={} "
                                                + "sourceKey={} host={} cloudInstance={} (registryInstance={})",
                                        cloudQueues.size(), source.getSourceKey(), host,
                                        cloudInstanceId, source.getInstanceId());
                                if (cloudQueues.isEmpty()) {
                                    return InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
                                }
                                // 承载坐标随队列入库：目录行的 provider/instance 是登记侧
                                // （Nacos 配置实例），真正承载队列的是云实例——另记 carrier* 键，
                                // 位置投影透出，不改 resourceKey（instanceId 参与 sourceKey）。
                                // 地域必须取自主机（source.regionId 是登记地域，实测可能是 cn-test
                                // 而非云实例真实地域 cn-shanghai）；virtualHost 形如 "/" 不合
                                // PLAIN_FORMAT 且已在连接字段里，不重复记。
                                appendStrings(resources, identities,
                                        InfrastructureResourceType.QUEUE, cloudQueues, carrier);
                            }
                            if (deep.contains(InfrastructureResourceType.EXCHANGE)) {
                                // 2026-11-29：阿里云 ListExchanges 是官方只读接口（此前误判
                                // 「云 OpenAPI 未提供读接口」）；腾讯默认空＝暂无接口，如实缺席。
                                List<String> cloudExchanges = cloudInventory.listExchanges(
                                        credEnv, cloudRegion,
                                        cloudInstanceId, fields.get("virtualHost"));
                                log.info("[RABBITMQ-DEEP-SCAN] cloud-managed via cloud-api exchanges={} "
                                                + "sourceKey={} host={} cloudInstance={}",
                                        cloudExchanges.size(), source.getSourceKey(), host, cloudInstanceId);
                                if (!cloudExchanges.isEmpty()) {
                                    appendStrings(resources, identities,
                                            InfrastructureResourceType.EXCHANGE, cloudExchanges, carrier);
                                }
                            }
                            return null;
                        }
                        String virtualHost = fields.get("virtualHost");
                        String username = fields.get("username");
                        char[] password = connection.supportsReveal("password")
                                ? connection.reveal("password").toCharArray()
                                : new char[0];
                        log.info("[RABBITMQ-DEEP-SCAN] starting enumeration sourceKey={} base={} "
                                        + "username={} vhost={} deep={} passwordPresent={}",
                                source.getSourceKey(), managementBase, username,
                                virtualHost, deep, password.length > 0);
                        try {
                            int timeout = properties.getVerification()
                                    .getOperationTimeoutSeconds();
                            if (deep.contains(InfrastructureResourceType.QUEUE)) {
                                List<String> queues = dataPlane.listQueues(
                                        managementBase, virtualHost,
                                        username, password, timeout);
                                log.info("[RABBITMQ-DEEP-SCAN] queues={} sourceKey={}",
                                        queues == null ? "null" : queues.size(),
                                        source.getSourceKey());
                                appendStrings(resources, identities,
                                        InfrastructureResourceType.QUEUE, queues);
                            }
                            if (deep.contains(InfrastructureResourceType.EXCHANGE)) {
                                List<String> exchanges = dataPlane.listExchanges(
                                        managementBase, virtualHost,
                                        username, password, timeout);
                                log.info("[RABBITMQ-DEEP-SCAN] exchanges={} sourceKey={}",
                                        exchanges == null ? "null" : exchanges.size(),
                                        source.getSourceKey());
                                appendStrings(resources, identities,
                                        InfrastructureResourceType.EXCHANGE, exchanges);
                            }
                            return null;
                        } finally {
                            Arrays.fill(password, '\0');
                        }
                    });
        } catch (InfrastructureCatalogException exception) {
            // 2026-09-18 降噪批（与 DB scanner 同口径）：不可达/枚举失败是运行态，
            // 降 WARN 不进 ERROR 告警面板。
            log.warn("[RABBITMQ-DEEP-SCAN] catalog exception sourceKey={} code={} msg={}",
                    source.getSourceKey(), exception.getErrorCode(),
                    exception.getMessage(), exception);
            return partial(resources, sourceErrorCode(exception.getErrorCode()), started);
        } catch (RuntimeException exception) {
            log.error("[RABBITMQ-DEEP-SCAN] runtime exception sourceKey={} type={} msg={}",
                    source.getSourceKey(), exception.getClass().getSimpleName(),
                    exception.getMessage(), exception);
            return partial(resources, InfrastructureCatalogErrorCode.SOURCE_PARTIAL, started);
        }
        log.info("[RABBITMQ-DEEP-SCAN] finished sourceKey={} error={} resourceCount={}",
                source.getSourceKey(), error, resources.size());
        return error == null ? success(resources, started)
                : partial(resources, error, started);
    }

    private static String managementBaseUri(String host, String port, boolean ssl) {
        int amqpPort;
        try {
            amqpPort = Integer.parseInt(port);
        } catch (NumberFormatException exception) {
            return null;
        }
        if (amqpPort < 1 || amqpPort > 65_535) {
            return null;
        }
        int managementPort = ssl ? TLS_MANAGEMENT_PORT : DEFAULT_MANAGEMENT_PORT;
        return (ssl ? "https" : "http") + "://" + host + ":" + managementPort;
    }

    /** 按主机挑云队列实现；无实现声明支持则返回 null（走标准 management 路径）。 */
    private io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory cloudInventoryFor(String host) {
        for (io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory candidate
                : cloudQueueInventories) {
            if (candidate != null && candidate.supports(host)) {
                return candidate;
            }
        }
        return null;
    }

    /** 云实例 id：阿里云 AMQP 与腾讯 TDMQ 都是主机首段。 */
    static String cloudInstanceIdOf(String host) {
        String aliyun = AliyunAmqpQueueInventory.aliyunAmqpInstanceId(host);
        if (aliyun != null) {
            return aliyun;
        }
        return tdmqInstanceId(host);
    }

    /**
     * Tencent TDMQ instances advertise RabbitMQ-compatible AMQP endpoints but do
     * not expose the standard management HTTP API ({@code /api/queues}). Deep
     * enumeration over 15672/15671 would hang, so QUEUE 走云 OpenAPI（见上），
     * 交换机/绑定在云侧无对应读接口时如实缺席。
     */
    private static boolean isTencentTdmq(String host) {
        if (host == null || host.trim().isEmpty()) {
            return false;
        }
        String value = host.trim().toLowerCase(Locale.ROOT);
        return value.contains(".amqp.tencenttdmq.com")
                || value.startsWith("amqp-")
                || value.startsWith("amqps-");
    }

    /**
     * 从 TDMQ 主机名首段取**云实例 id**（{@code amqp-5xbxzjrj-sh-…} → {@code amqp-5xbxzjrj}）。
     *
     * <p>不能用 {@code source.getInstanceId()}：那是连接登记所在的 Nacos 实例（{@code mse-*}），
     * 拿它调云 API 会被判 {@code instance does not exist}（2026-11-28 生产实证）。</p>
     */
    static String tdmqInstanceId(String host) {
        if (host == null) {
            return null;
        }
        String value = host.trim().toLowerCase(Locale.ROOT);
        int dot = value.indexOf('.');
        String head = dot > 0 ? value.substring(0, dot) : value;
        if (!head.startsWith("amqp-") && !head.startsWith("amqps-")) {
            return null;
        }
        // amqp-<8 位实例码>-<地域>-<更长后缀>：实例码后紧跟 '-' + 地域段
        int first = head.indexOf('-');
        int second = head.indexOf('-', first + 1);
        if (first < 0 || second < 0) {
            return null;
        }
        String id = head.substring(0, second);
        return id.length() > "amqp-".length() ? id : null;
    }

    private void appendStrings(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            InfrastructureResourceType type,
            List<String> values) {
        appendStrings(resources, identities, type, values, Collections.emptyMap());
    }

    private void appendStrings(
            List<ScannedInfrastructureResource> resources,
            Set<String> identities,
            InfrastructureResourceType type,
            List<String> values,
            Map<String, String> attributes) {
        if (values == null) {
            throw sourcePartial();
        }
        for (String value : values) {
            if (value == null || value.trim().isEmpty()) {
                continue;
            }
            // 2026-11-30 生产脏例:云实例上真实存在名为 "${rabbitmq.queue.xxx}" 的队列
            // (生产端占位符未解析就声明了队列),入库后资源中心出现环境变量样的名字。
            // 这类名字不是业务队列(是配置未解析的产物),不入目录;其余名字原样保留。
            if (placeholderName(value)) {
                log.warn("[RABBITMQ-SCAN] 跳过未解析占位符资源 type={} name={}", type, value);
                continue;
            }
            ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                    .resourceType(type)
                    .resourceName(value)
                    .parentPath(null)
                    .safeAttributes(attributeValidator.validate(
                            InfrastructureProductType.RABBITMQ, type, attributes))
                    .build();
            identityValidator.validateResource(resource);
            append(resources, identities, resource);
        }
    }

    /** 承载队列的云厂商标签（仅用于 carrierProvider 属性，便于前端区分 amqp/tdmq 面板）。 */
    private static String cloudInventoryProviderTag(
            io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory inventory) {
        String name = inventory.getClass().getSimpleName().toLowerCase(Locale.ROOT);
        if (name.contains("tencent")) {
            return "tencent";
        }
        return "aliyun";
    }

    /**
     * 从主机解析云实例地域。阿里云 AMQP 主机形如
     * {@code <instanceId>.mq-amqp.<region>-<数字>-a-internal.aliyuncs.com}——地域紧跟在
     * {@code .mq-amqp.} 之后、到首个 {@code -<数字>} 为止（实例 id 自身也含 {@code cn-zvp}，
     * 全文正则会把实例段误当地域，实测踩过）。腾讯 TDMQ 无 {@code .mq-amqp.} 段 → null（不写）。
     */
    static String cloudRegionFromHost(String host) {
        if (!hasText(host)) {
            return null;
        }
        String value = host.toLowerCase(Locale.ROOT);
        int marker = value.indexOf(".mq-amqp.");
        if (marker < 0) {
            return null;
        }
        String tail = value.substring(marker + ".mq-amqp.".length());
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("^(cn-[a-z]+)(?=-\\d)").matcher(tail);
        return matcher.find() ? matcher.group(1) : null;
    }

    /**
     * 腾讯 TDMQ RabbitMQ 主机里的**地域短码 → 完整地域 id**(2026-11-28 生产实证)。
     *
     * <p>主机形如 {@code amqp-<实例码>-<地域短码>-<后缀>.amqp.tencenttdmq.com};短码
     * 不能直接当 region 传给腾讯 OpenAPI(实测 {@code sh} → {@code InvalidParameterValue}),
     * 必须换算成 {@code ap-shanghai} 这类完整地域。连接登记的地域是**配置中心**的
     * {@code cn-shanghai}(阿里云口径),对腾讯 API 非法——这正是「专享版 RabbitMQ 队列恒 0」的另一半根因。
     * 未收录的短码返回 null(退回登记地域,由云侧如实报错,不猜测)。</p>
     */
    static String tencentRegionFromHost(String host) {
        if (!hasText(host)) {
            return null;
        }
        String value = host.trim().toLowerCase(Locale.ROOT);
        if (!value.contains(".amqp.tencenttdmq.com") && !value.startsWith("amqp-")
                && !value.startsWith("amqps-")) {
            return null;
        }
        String head = value.contains(".") ? value.substring(0, value.indexOf('.')) : value;
        String[] parts = head.split("-");
        // 需要 amqp-<码>-<地域>-...:parts[0]=amqp、parts[1]=实例码、parts[2]=地域短码。
        if (parts.length < 3 || !(parts[0].equals("amqp") || parts[0].equals("amqps"))) {
            return null;
        }
        return TENCENT_REGION_BY_CODE.get(parts[2]);
    }

    /** 腾讯云地域短码(主站/常用)→ 完整地域 id。只收录确定项,未收录返回 null。 */
    private static final Map<String, String> TENCENT_REGION_BY_CODE = buildTencentRegionMap();

    private static Map<String, String> buildTencentRegionMap() {
        Map<String, String> map = new java.util.HashMap<String, String>();
        map.put("sh", "ap-shanghai");
        map.put("gz", "ap-guangzhou");
        map.put("bj", "ap-beijing");
        map.put("nj", "ap-nanjing");
        map.put("cd", "ap-chengdu");
        map.put("cq", "ap-chongqing");
        map.put("hk", "ap-hongkong");
        map.put("sg", "ap-singapore");
        map.put("jp", "ap-tokyo");
        map.put("kr", "ap-seoul");
        return java.util.Collections.unmodifiableMap(map);
    }

    /** 云调用应使用的地域:优先主机推导(阿里云/腾讯各一套),否则退回连接登记地域。 */
    static String cloudRegionForCall(String registryRegion, String host) {
        String derived = cloudRegionFromHost(host);
        if (!hasText(derived)) {
            derived = tencentRegionFromHost(host);
        }
        return hasText(derived) ? derived : registryRegion;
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
        return hasText(value) && value.matches("[0-9]{1,5}");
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
            if (source.getProviderType() == InfrastructureProviderType.TENCENT
                    && target.getResourceType() == InfrastructureResourceType.QUEUE) {
                if (tencentReader == null) {
                    return result(source, target, InfrastructureVerificationStatus.FAILED,
                            InfrastructureCatalogErrorCode.SOURCE_DISABLED, null, started);
                }
                boolean present = queueNames(tencentReader.listRabbitMqQueues(
                        InfrastructureCloudEnvironmentResolver.credentialEnvironment(source),
                        source.getRegionId(),
                        source.getInstanceId(), "/")).contains(target.getResourceName());
                return result(source, target,
                        present ? InfrastructureVerificationStatus.FOUND
                                : InfrastructureVerificationStatus.NOT_FOUND,
                        present ? null : InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND,
                        present ? namedResource(target.getResourceType(), target.getResourceName())
                                : null,
                        started);
            }
            // No RabbitMQ queue/exchange lookup exists on the gateway yet; fail closed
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
                        String host = fields.get("host");
                        String port = fields.get("port");
                        if (!hasText(host) || !digitsOnly(port)) {
                            throw new InfrastructureCatalogException(
                                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
                        }
                        boolean ssl = "true".equalsIgnoreCase(fields.get("ssl"));
                        String managementBase = managementBaseUri(host, port, ssl);
                        if (managementBase == null) {
                            throw new InfrastructureCatalogException(
                                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
                        }
                        String virtualHost = fields.get("virtualHost");
                        String username = fields.get("username");
                        char[] password = connection.supportsReveal("password")
                                ? connection.reveal("password").toCharArray()
                                : new char[0];
                        try {
                            int timeout = properties.getVerification()
                                    .getOperationTimeoutSeconds();
                            if (target.getResourceType() == InfrastructureResourceType.QUEUE) {
                                return dataPlane.listQueues(managementBase, virtualHost,
                                        username, password, timeout)
                                        .contains(target.getResourceName());
                            }
                            if (target.getResourceType() == InfrastructureResourceType.EXCHANGE) {
                                return dataPlane.listExchanges(managementBase, virtualHost,
                                        username, password, timeout)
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
                        InfrastructureProductType.RABBITMQ, type, Collections.emptyMap()))
                .build();
        identityValidator.validateResource(resource);
        return resource;
    }

    private InfrastructureVerificationResult verifyInstance(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Instant started) {
        Optional<CloudInfrastructureInstance> found;
        String credEnv = InfrastructureCloudEnvironmentResolver.credentialEnvironment(source);
        if (source.getProviderType() == InfrastructureProviderType.TENCENT) {
            if (tencentReader == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource> tencentInstance =
                    tencentReader.findInstance("TRABBIT", credEnv,
                            source.getRegionId(), source.getInstanceId());
            found = tencentInstance.isPresent()
                    ? Optional.of(new CloudInfrastructureInstance(
                    tencentInstance.get().getName(), tencentInstance.get().getName(),
                    null, null, null, tencentInstance.get().getAttributes()))
                    : Optional.<CloudInfrastructureInstance>empty();
        } else {
            found = cloudGateway.findInstance(
                credEnv, source.getRegionId(),
                InfrastructureProductType.RABBITMQ, source.getInstanceId());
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
                || target.getProductType() != InfrastructureProductType.RABBITMQ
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
        if (source.getProductType() != InfrastructureProductType.RABBITMQ
                || source.getSourceKey() == null
                || !source.getSourceKey().equals(keyFactory.sourceKey(source))) {
            throw invalidRequest();
        }
        attributeValidator.validate(InfrastructureProductType.RABBITMQ,
                InfrastructureResourceType.INSTANCE, source.getSafeAttributes());
    }

    private ScannedInfrastructureResource instance(InfrastructureSource source) {
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName(source.getInstanceId())
                .parentPath(null)
                .safeAttributes(attributeValidator.validate(
                        InfrastructureProductType.RABBITMQ,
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
}

package io.github.dengmeiluan.infra.provider;

import com.aliyun.tea.TeaException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.aliyun.AliyunRocketMq5SdkClient;
import com.aliyun.teaopenapi.models.Config;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import io.github.dengmeiluan.infra.security.InfrastructureAliyunCredentialProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.SocketTimeoutException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

@Component
public class DefaultInfrastructureAliyunCloudInventoryGateway
        implements AliyunCloudInventoryGateway {

    private static final Logger log = LoggerFactory.getLogger(
            DefaultInfrastructureAliyunCloudInventoryGateway.class);
    private static final Pattern REGION = Pattern.compile(
            "^[a-z0-9][a-z0-9-]{0,63}$");
    private static final Pattern SAFE_REQUEST_ID = Pattern.compile(
            "^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$");
    private static final String UNAVAILABLE = "unavailable";
    private static final int MAX_PAGES = 100;

    private final InfrastructureModuleProperties properties;
    private final InfrastructureAliyunCredentialProvider credentialProvider;
    private final ClientFactory clientFactory;
    private final Map<ClientKey, Object> clients = new ConcurrentHashMap<>();
    private final Map<ClientKey, Object> clientLocks = new ConcurrentHashMap<>();

    @Autowired
    public DefaultInfrastructureAliyunCloudInventoryGateway(
            InfrastructureModuleProperties properties,
            InfrastructureAliyunCredentialProvider credentialProvider) {
        this(properties, credentialProvider, new SdkClientFactory());
    }

    DefaultInfrastructureAliyunCloudInventoryGateway(
            InfrastructureModuleProperties properties,
            InfrastructureAliyunCredentialProvider credentialProvider,
            ClientFactory clientFactory) {
        this.properties = properties;
        this.credentialProvider = credentialProvider;
        this.clientFactory = clientFactory;
    }

    @Override
    public List<CloudInfrastructureInstance> listInstances(
            String environment, String regionId, InfrastructureProductType productType) {
        AliyunCredentialDomain domain = AliyunCredentialDomain.forEnvironment(environment);
        requireQueryOperation(productType, QueryOperation.LIST_INSTANCES);
        String region = requireRegion(regionId);
        switch (productType) {
            case RDS:
                return invoke("describeDBInstances", () -> toInstances(
                        loadPages((page, size) -> rdsClient(domain, region)
                                .describeDBInstances(new InstanceRequest(
                                        region, null, page, size)),
                                RawInstance::getInstanceId)));
            case POLARDB:
                return invoke("describeDBClusters", () -> toInstances(
                        loadPages(polarPageSize(), (page, size) -> polarClient(domain, region)
                                .describeDBClusters(new InstanceRequest(
                                        region, null, page, size)),
                                RawInstance::getInstanceId)));
            case KAFKA:
                return invoke("getInstanceList", () -> toInstances(
                        cap(kafkaClient(domain, region).getInstanceList(
                                new InstanceRequest(region, null, 1, pageSize())))));
            case ROCKETMQ:
                return invoke("onsInstanceInServiceList", () -> {
                    List<CloudInfrastructureInstance> merged = new ArrayList<>(toInstances(
                            cap(rocketClient(domain, region).onsInstanceInServiceList(
                                    new InstanceRequest(region, null, 1, pageSize())))));
                    // 2026-11-27：RocketMQ 4.0(ONS) 与 5.0(rocketmq20220801) 并集——同一产品下列实例不再漏 5.0。
                    try {
                        Set<String> seen = new HashSet<>();
                        for (CloudInfrastructureInstance instance : merged) {
                            seen.add(instance.getInstanceId());
                        }
                        JsonNode body = MAPPER.readTree(rocketMq5Client(domain, region).listInstances(1, 100));
                        int rmq5Count = body.path("data").path("list").size();
                        log.info("[ALIYUN-INVENTORY] ROCKETMQ5 instances parsed={}", rmq5Count);
                        for (JsonNode node : body.path("data").path("list")) {
                            String id = node.path("instanceId").asText("");
                            if (id.isEmpty() || !seen.add(id)) {
                                continue;
                            }
                            Map<String, String> attributes = new LinkedHashMap<>();
                            attributes.put("cloudProduct", "ROCKETMQ5");
                            merged.add(new CloudInfrastructureInstance(
                                    id,
                                    node.path("instanceName").asText(id),
                                    node.path("status").asText(""),
                                    node.path("version").asText(""),
                                    "",
                                    attributes));
                        }
                    } catch (Exception exception) {
                        // 5.0 权限/网络不可得时保持 4.0 结果，不把整轮盘点打成失败；
                        // 但必须留痕——此前静默吞掉导致「有 6 个 5.0 实例却盘点 0」无从排查。
                        log.warn("[ALIYUN-INVENTORY] ROCKETMQ5 枚举失败，仅保留 ONS 结果: {}",
                                exception.toString());
                    }
                    return merged;
                });
            case ELASTICSEARCH:
                return invoke("listInstance", () -> toInstances(
                        loadPages((page, size) -> esClient(domain, region)
                                .listInstance(new InstanceRequest(
                                        region, null, page, size)),
                                RawInstance::getInstanceId)));
            case REDIS:
                return invoke("describeInstances", () -> toInstances(
                        loadPages(redisPageSize(), (page, size) -> redisClient(domain, region)
                                .describeInstances(new InstanceRequest(
                                        region, null, page, size)),
                                RawInstance::getInstanceId)));
            case RABBITMQ:
                // 2026-11-28：此前 AMQP 只能由「连接 host 反推实例 id」进入目录——
                // 账号里存在、但没有连接指向的 RabbitMQ 实例永远不入库。用户要求
                // 「所有 topic/consumer 元信息正确入库」，实例本身也必须能被枚举。
                return invoke("listInstances", () -> amqpInstances(domain, region));
            default:
                throw error(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
    }

    /**
     * 阿里云 AMQP（RabbitMQ）实例枚举。返回体是 {@code {data:{instances:[{instanceId,...}]}}}，
     * 与其它产品 {instanceId} 扁平列表不同，这里按实例逐条映射出 id/name/status。
     */
    private List<CloudInfrastructureInstance> amqpInstances(
            AliyunCredentialDomain domain, String region) {
        try {
            String json = amqpClient(domain, region).listInstances(pageSize());
            List<CloudInfrastructureInstance> parsed = parseAmqpInstances(json);
            log.info("[ALIYUN-INVENTORY] AMQP instances parsed={} jsonLength={}", parsed.size(),
                    json == null ? -1 : json.length());
            return parsed;
        } catch (Exception exception) {
            log.warn("[ALIYUN-INVENTORY] AMQP instances 读取失败: {}", exception.toString());
            throw error(InfrastructureCatalogErrorCode.SOURCE_UNREACHABLE);
        }
    }

    /**
     * AMQP ListInstances 响应解析（纯函数，便于门禁用真实样例锁形状）。
     *
     * <p>真实响应：
     * {@code {"requestId":"…","data":{"maxResults":1,"nextToken":"","instances":[{"instanceId":"amqp-cn-…","instanceName":"…","instanceType":"PROFESSIONAL","status":"SERVING",…}]}}}。
     * 键名与 V1 SDK 的 {@code getData().getInstances()} 反射结果一致（2026-11-28 实测）。
     */
    static List<CloudInfrastructureInstance> parseAmqpInstances(String json) throws Exception {
        JsonNode root = MAPPER.readTree(json);
        JsonNode instances = root.path("data").path("instances");
        if (instances.isMissingNode()) {
            // 兼容直接给顶层 instances 的形态，避免上游换包装时静默归零
            instances = root.path("instances");
        }
        List<CloudInfrastructureInstance> result = new ArrayList<>();
        for (JsonNode node : instances) {
            String id = node.path("instanceId").asText("");
            if (id.isEmpty()) {
                continue;
            }
            Map<String, String> attributes = new LinkedHashMap<>();
            attributes.put("cloudProduct", "AMQP");
            result.add(new CloudInfrastructureInstance(
                    id,
                    node.path("instanceName").asText(id),
                    node.path("status").asText(""),
                    "",                                  // version：AMQP 无版本字段
                    node.path("instanceType").asText(""), // specification：PROFESSIONAL 等
                    attributes));
        }
        return result;
    }

    @Override
    public Optional<CloudInfrastructureInstance> findInstance(
            String environment,
            String regionId,
            InfrastructureProductType productType,
            String instanceId) {
        AliyunCredentialDomain domain = AliyunCredentialDomain.forEnvironment(environment);
        requireQueryOperation(productType, QueryOperation.FIND_INSTANCE);
        String region = requireRegion(regionId);
        String id = requireIdentity(instanceId);
        switch (productType) {
            case RDS:
                return invoke("describeDBInstances", () -> exactInstance(
                        rdsClient(domain, region).describeDBInstances(
                                new InstanceRequest(region, id, 1, 1)), id));
            case POLARDB:
                return invoke("describeDBClusters", () -> exactInstance(
                        polarClient(domain, region).describeDBClusters(
                                new InstanceRequest(region, id, 1, 30)), id));
            case KAFKA:
                return invoke("getInstanceList", () -> exactInstance(
                        cap(kafkaClient(domain, region).getInstanceList(
                                new InstanceRequest(region, id, 1, 1))), id));
            case ELASTICSEARCH:
                return invoke("listInstance", () -> exactInstance(
                        esClient(domain, region).listInstance(
                                new InstanceRequest(region, id, 1, 1)), id));
            case REDIS:
                return invoke("describeInstances", () -> exactInstance(
                        redisClient(domain, region).describeInstances(
                                new InstanceRequest(region, id, 1, 1)), id));
            case ROCKETMQ:
            default:
                throw error(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
    }

    @Override
    public List<CloudNamedResource> listKafkaTopics(
            String environment, String regionId, String instanceId) {
        AliyunCredentialDomain domain = AliyunCredentialDomain.forEnvironment(environment);
        requireQueryOperation(InfrastructureProductType.KAFKA,
                QueryOperation.LIST_KAFKA_TOPICS);
        String region = requireRegion(regionId);
        String instance = requireIdentity(instanceId);
        return invoke("getTopicList", () -> toNamedResources(
                loadPages((page, size) -> kafkaClient(domain, region).getTopicList(
                        new NamedRequest(region, instance, null, page, size)),
                        RawNamedResource::getName)));
    }

    @Override
    public List<CloudNamedResource> listKafkaConsumerGroups(
            String environment, String regionId, String instanceId) {
        AliyunCredentialDomain domain = AliyunCredentialDomain.forEnvironment(environment);
        requireQueryOperation(InfrastructureProductType.KAFKA,
                QueryOperation.LIST_KAFKA_GROUPS);
        String region = requireRegion(regionId);
        String instance = requireIdentity(instanceId);
        return invoke("getConsumerList", () -> toNamedResources(
                loadPages((page, size) -> kafkaClient(domain, region).getConsumerList(
                        new NamedRequest(region, instance, null, page, size)),
                        RawNamedResource::getName)));
    }

    @Override
    public Optional<CloudNamedResource> findKafkaTopic(
            String environment, String regionId, String instanceId, String topicName) {
        AliyunCredentialDomain domain = AliyunCredentialDomain.forEnvironment(environment);
        requireQueryOperation(InfrastructureProductType.KAFKA,
                QueryOperation.FIND_KAFKA_TOPIC);
        String region = requireRegion(regionId);
        String instance = requireIdentity(instanceId);
        String topic = requireIdentity(topicName);
        return invoke("getTopicList", () -> exactNamed(
                kafkaClient(domain, region).getTopicList(
                        new NamedRequest(region, instance, topic, 1, 1)), topic));
    }

    @Override
    public Optional<CloudNamedResource> findKafkaConsumerGroup(
            String environment, String regionId, String instanceId, String groupName) {
        AliyunCredentialDomain domain = AliyunCredentialDomain.forEnvironment(environment);
        requireQueryOperation(InfrastructureProductType.KAFKA,
                QueryOperation.FIND_KAFKA_GROUP);
        String region = requireRegion(regionId);
        String instance = requireIdentity(instanceId);
        String group = requireIdentity(groupName);
        return invoke("getConsumerList", () -> exactNamed(
                kafkaClient(domain, region).getConsumerList(
                        new NamedRequest(region, instance, group, 1, 1)), group));
    }

    @Override
    public List<CloudNamedResource> listRocketMqTopics(
            String environment, String regionId, String instanceId) {
        AliyunCredentialDomain domain = AliyunCredentialDomain.forEnvironment(environment);
        requireQueryOperation(InfrastructureProductType.ROCKETMQ,
                QueryOperation.LIST_ROCKETMQ_TOPICS);
        String region = requireRegion(regionId);
        String instance = requireIdentity(instanceId);
        if (isRocketMq5Instance(instance)) {
            return invoke("rocketmq5ListTopics", () -> collectRocketMq5Pages(
                    page -> rocketMq5Client(domain, region).listTopics(instance, page, 100),
                    "topicName"));
        }
        return invoke("onsTopicList", () -> toNamedResources(cap(
                rocketClient(domain, region).onsTopicList(
                        new NamedRequest(region, instance, null, 1, pageSize())))));
    }

    @Override
    public List<CloudNamedResource> listRocketMqConsumerGroups(
            String environment, String regionId, String instanceId) {
        AliyunCredentialDomain domain = AliyunCredentialDomain.forEnvironment(environment);
        requireQueryOperation(InfrastructureProductType.ROCKETMQ,
                QueryOperation.LIST_ROCKETMQ_GROUPS);
        String region = requireRegion(regionId);
        String instance = requireIdentity(instanceId);
        if (isRocketMq5Instance(instance)) {
            return invoke("rocketmq5ListConsumerGroups", () -> collectRocketMq5Pages(
                    page -> rocketMq5Client(domain, region)
                            .listConsumerGroups(instance, page, 100),
                    "consumerGroupId"));
        }
        return invoke("onsGroupList", () -> toNamedResources(cap(
                rocketClient(domain, region).onsGroupList(
                        new NamedRequest(region, instance, null, 1, pageSize())))));
    }

    @Override
    public Optional<CloudNamedResource> findRocketMqTopic(
            String environment, String regionId, String instanceId, String topicName) {
        AliyunCredentialDomain domain = AliyunCredentialDomain.forEnvironment(environment);
        requireQueryOperation(InfrastructureProductType.ROCKETMQ,
                QueryOperation.FIND_ROCKETMQ_TOPIC);
        String region = requireRegion(regionId);
        String instance = requireIdentity(instanceId);
        String topic = requireIdentity(topicName);
        if (isRocketMq5Instance(instance)) {
            return invoke("rocketmq5TopicDetail", () -> parseRocketMq5Detail(
                    rocketMq5Client(domain, region).topicDetail(instance, topic),
                    topic, "topicName"));
        }
        return invoke("onsTopicList", () -> exactNamed(cap(
                rocketClient(domain, region).onsTopicList(
                        new NamedRequest(region, instance, topic, 1, 1))), topic));
    }

    @Override
    public Optional<CloudNamedResource> findRocketMqConsumerGroup(
            String environment, String regionId, String instanceId, String groupName) {
        AliyunCredentialDomain domain = AliyunCredentialDomain.forEnvironment(environment);
        requireQueryOperation(InfrastructureProductType.ROCKETMQ,
                QueryOperation.FIND_ROCKETMQ_GROUP);
        String region = requireRegion(regionId);
        String instance = requireIdentity(instanceId);
        String group = requireIdentity(groupName);
        if (isRocketMq5Instance(instance)) {
            return invoke("rocketmq5ConsumerGroupDetail", () -> parseRocketMq5Detail(
                    rocketMq5Client(domain, region).consumerDetail(instance, group),
                    group, "consumerGroupId"));
        }
        return invoke("onsGroupList", () -> exactNamed(cap(
                rocketClient(domain, region).onsGroupList(
                        new NamedRequest(region, instance, group, 1, 1))), group));
    }

    private Optional<CloudInfrastructureInstance> exactInstance(
            Page<RawInstance> page, String expected) {
        return exactInstance(requireOnePage(page), expected);
    }

    private Optional<CloudInfrastructureInstance> exactInstance(
            List<RawInstance> instances, String expected) {
        if (instances.isEmpty()) {
            return Optional.empty();
        }
        if (instances.size() != 1 || instances.get(0) == null
                || !expected.equals(instances.get(0).getInstanceId())) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        return Optional.of(toInstance(instances.get(0)));
    }

    private Optional<CloudNamedResource> exactNamed(
            Page<RawNamedResource> page, String expected) {
        return exactNamed(requireOnePage(page), expected);
    }

    private Optional<CloudNamedResource> exactNamed(
            List<RawNamedResource> resources, String expected) {
        if (resources.isEmpty()) {
            return Optional.empty();
        }
        if (resources.size() != 1 || resources.get(0) == null
                || !expected.equals(resources.get(0).getName())) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        return Optional.of(toNamedResource(resources.get(0)));
    }

    private <T> List<T> requireOnePage(Page<T> page) {
        if (page == null || page.getPageNumber() != 1
                || page.getTotal() < 0 || page.getTotal() > 1
                || page.getItems().size() != page.getTotal()
                || page.getItems().contains(null)) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        return page.getItems();
    }

    private <T> List<T> loadPages(
            PageLoader<T> loader,
            IdentityExtractor<T> identityExtractor) throws Exception {
        return loadPages(pageSize(), loader, identityExtractor);
    }

    private <T> List<T> loadPages(
            int pageSize,
            PageLoader<T> loader,
            IdentityExtractor<T> identityExtractor) throws Exception {
        List<T> result = new ArrayList<>();
        Set<String> fingerprints = new HashSet<>();
        Set<String> identities = new HashSet<>();
        int pageNumber = 1;
        int expectedTotal = -1;
        while (true) {
            if (pageNumber > MAX_PAGES) {
                throw error(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
            }
            Page<T> page = loader.load(pageNumber, pageSize);
            if (page == null || page.getPageNumber() != pageNumber
                    || page.getTotal() < 0 || page.getTotal() > maximumItems()) {
                throw error(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
            }
            if (expectedTotal < 0) {
                expectedTotal = page.getTotal();
            } else if (expectedTotal != page.getTotal()) {
                throw error(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
            }
            String fingerprint = fingerprint(page.getItems());
            if (!page.getItems().isEmpty() && !fingerprints.add(fingerprint)) {
                throw error(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
            }
            for (T item : page.getItems()) {
                String identity = item == null
                        ? null : identityExtractor.identity(item);
                if (identity == null || identity.trim().isEmpty()
                        || !identities.add(identity)) {
                    throw error(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
                }
            }
            result.addAll(page.getItems());
            if (result.size() > maximumItems() || result.size() > expectedTotal) {
                throw error(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
            }
            if (result.size() == expectedTotal) {
                return Collections.unmodifiableList(result);
            }
            if (page.getItems().isEmpty()) {
                throw error(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
            }
            pageNumber++;
        }
    }

    private <T> List<T> cap(List<T> values) {
        if (values == null || values.size() > maximumItems()) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        return Collections.unmodifiableList(new ArrayList<>(values));
    }

    private static String fingerprint(List<?> values) {
        StringBuilder result = new StringBuilder();
        for (Object value : values) {
            String text = String.valueOf(value);
            result.append(text.length()).append(':').append(text).append('|');
        }
        return result.toString();
    }

    private static List<CloudInfrastructureInstance> toInstances(
            List<RawInstance> values) {
        List<CloudInfrastructureInstance> result = new ArrayList<>();
        for (RawInstance value : values) {
            if (value != null) {
                result.add(toInstance(value));
            }
        }
        return Collections.unmodifiableList(result);
    }

    private static CloudInfrastructureInstance toInstance(RawInstance value) {
        return new CloudInfrastructureInstance(
                value.getInstanceId(), value.getInstanceName(),
                value.getStatus(), value.getVersion(),
                value.getSpecification(), value.getAttributes());
    }

    private static List<CloudNamedResource> toNamedResources(
            List<RawNamedResource> values) {
        List<CloudNamedResource> result = new ArrayList<>();
        for (RawNamedResource value : values) {
            if (value != null) {
                result.add(toNamedResource(value));
            }
        }
        return Collections.unmodifiableList(result);
    }

    private static CloudNamedResource toNamedResource(RawNamedResource value) {
        return new CloudNamedResource(value.getName(), value.getAttributes());
    }

    private String requireRegion(String value) {
        if (value == null || !value.equals(canonical(value))
                || !REGION.matcher(value).matches()
                || properties.getResourceCatalog() == null
                || properties.getResourceCatalog().getAliyunRegions() == null
                || !containsCanonical(
                properties.getResourceCatalog().getAliyunRegions(), value)) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return value;
    }

    private static boolean containsCanonical(
            Iterable<String> values, String expected) {
        if (values == null) {
            return false;
        }
        String canonicalExpected = canonical(expected);
        for (String value : values) {
            if (canonicalExpected.equals(canonical(value))) {
                return true;
            }
        }
        return false;
    }

    private static void requireQueryOperation(
            InfrastructureProductType productType,
            QueryOperation operation) {
        boolean allowed;
        switch (operation) {
            case LIST_INSTANCES:
                allowed = productType == InfrastructureProductType.RDS
                        || productType == InfrastructureProductType.POLARDB
                        || productType == InfrastructureProductType.KAFKA
                        || productType == InfrastructureProductType.ROCKETMQ
                        || productType == InfrastructureProductType.ELASTICSEARCH
                        || productType == InfrastructureProductType.REDIS
                        || productType == InfrastructureProductType.RABBITMQ;
                break;
            case FIND_INSTANCE:
                allowed = productType == InfrastructureProductType.RDS
                        || productType == InfrastructureProductType.POLARDB
                        || productType == InfrastructureProductType.KAFKA
                        || productType == InfrastructureProductType.ELASTICSEARCH
                        || productType == InfrastructureProductType.REDIS;
                break;
            case LIST_KAFKA_TOPICS:
            case LIST_KAFKA_GROUPS:
            case FIND_KAFKA_TOPIC:
            case FIND_KAFKA_GROUP:
                allowed = productType == InfrastructureProductType.KAFKA;
                break;
            case LIST_ROCKETMQ_TOPICS:
            case LIST_ROCKETMQ_GROUPS:
            case FIND_ROCKETMQ_TOPIC:
            case FIND_ROCKETMQ_GROUP:
                allowed = productType == InfrastructureProductType.ROCKETMQ;
                break;
            default:
                allowed = false;
        }
        if (!allowed) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
    }

    private static String requireIdentity(String value) {
        if (value == null || value.length() > 512
                || !value.equals(Normalizer.normalize(
                value.trim(), Normalizer.Form.NFC))
                || value.isEmpty() || value.contains("..")
                || value.indexOf('*') >= 0 || value.indexOf('?') >= 0
                || value.indexOf('/') >= 0 || value.indexOf('\\') >= 0
                || value.indexOf('%') >= 0 || value.indexOf('#') >= 0
                || value.indexOf(',') >= 0 || value.indexOf(';') >= 0) {
            throw error(InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                throw error(InfrastructureCatalogErrorCode.INVALID_REQUEST);
            }
        }
        return value;
    }

    private int pageSize() {
        int configured = properties.getPageSize();
        return configured > 0 ? Math.min(configured, 100) : 100;
    }

    private int polarPageSize() {
        int configured = pageSize();
        if (configured <= 30) {
            return 30;
        }
        if (configured <= 50) {
            return 50;
        }
        return 100;
    }

    private int redisPageSize() {
        return Math.min(pageSize(), 50);
    }

    private int maximumItems() {
        int configured = properties.getResourceCatalog()
                .getMaxResourcesPerSource();
        return configured > 0 ? configured : 10_000;
    }

    private RdsClient rdsClient(
            AliyunCredentialDomain domain, String region) throws Exception {
        return (RdsClient) clientFor(domain, InfrastructureProductType.RDS, region,
                () -> clientFactory.createRds(config(domain, region)));
    }

    private PolarClient polarClient(
            AliyunCredentialDomain domain, String region) throws Exception {
        return (PolarClient) clientFor(domain, InfrastructureProductType.POLARDB, region,
                () -> clientFactory.createPolar(config(domain, region)));
    }

    private KafkaClient kafkaClient(
            AliyunCredentialDomain domain, String region) throws Exception {
        return (KafkaClient) clientFor(domain, InfrastructureProductType.KAFKA, region,
                () -> clientFactory.createKafka(config(domain, region)));
    }

    private RocketClient rocketClient(
            AliyunCredentialDomain domain, String region) throws Exception {
        return (RocketClient) clientFor(domain, InfrastructureProductType.ROCKETMQ, region,
                () -> clientFactory.createRocket(config(domain, region)));
    }

    private EsClient esClient(
            AliyunCredentialDomain domain, String region) throws Exception {
        return (EsClient) clientFor(domain, InfrastructureProductType.ELASTICSEARCH, region,
                () -> clientFactory.createElasticsearch(config(domain, region)));
    }

    private RedisClient redisClient(
            AliyunCredentialDomain domain, String region) throws Exception {
        return (RedisClient) clientFor(domain, InfrastructureProductType.REDIS, region,
                () -> clientFactory.createRedis(config(domain, region)));
    }

    private Object clientFor(
            AliyunCredentialDomain domain,
            InfrastructureProductType productType,
            String region,
            ClientCreator creator) throws Exception {
        ClientKey key = new ClientKey(domain, productType, region);
        Object existing = clients.get(key);
        if (existing != null) {
            return existing;
        }
        Object lock = clientLocks.computeIfAbsent(key, ignored -> new Object());
        synchronized (lock) {
            existing = clients.get(key);
            if (existing == null) {
                existing = creator.create();
                clients.put(key, existing);
            }
            return existing;
        }
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static boolean isRocketMq5Instance(String instanceId) {
        return instanceId != null && instanceId.toLowerCase(Locale.ROOT).startsWith("rmq-");
    }

    private AliyunRocketMq5SdkClient rocketMq5Client(
            AliyunCredentialDomain domain, String region) throws Exception {
        com.aliyun.credentials.Client credential = credentialProvider.create(domain);
        String accessKeyId = credential.getAccessKeyId();
        String accessKeySecret = credential.getAccessKeySecret();
        if (accessKeyId == null || accessKeySecret == null) {
            throw new IllegalStateException("aliyun credential missing for rocketmq5");
        }
        return new AliyunRocketMq5SdkClient(accessKeyId, accessKeySecret, region, MAPPER);
    }

    private io.github.dengmeiluan.infra.aliyun.AliyunAmqpSdkClient amqpClient(
            AliyunCredentialDomain domain, String region) throws Exception {
        com.aliyun.credentials.Client credential = credentialProvider.create(domain);
        String accessKeyId = credential.getAccessKeyId();
        String accessKeySecret = credential.getAccessKeySecret();
        if (accessKeyId == null || accessKeySecret == null) {
            throw new IllegalStateException("aliyun credential missing for amqp");
        }
        return new io.github.dengmeiluan.infra.aliyun.AliyunAmqpSdkClient(
                accessKeyId, accessKeySecret, region, MAPPER);
    }

    private static List<CloudNamedResource> parseRocketMq5Names(String json, String field) throws Exception {
        List<CloudNamedResource> names = new ArrayList<>();
        for (JsonNode node : MAPPER.readTree(json).path("data").path("list")) {
            String name = node.path(field).asText("");
            if (!name.isEmpty()) {
                names.add(new CloudNamedResource(name, Collections.<String, String>emptyMap()));
            }
        }
        return names;
    }

    /** RocketMQ5 分页枚举：pageSize 上限 100，逐页直到不满页；超 50 页记 SOURCE_PARTIAL。 */
    static List<CloudNamedResource> collectRocketMq5Pages(
            RocketMq5PageLoader loader, String field) throws Exception {
        List<CloudNamedResource> all = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int pageNumber = 1; pageNumber <= 50; pageNumber++) {
            List<CloudNamedResource> part = parseRocketMq5Names(
                    loader.load(pageNumber), field);
            for (CloudNamedResource item : part) {
                if (item != null && seen.add(item.getName())) {
                    all.add(item);
                }
            }
            if (part.size() < 100) {
                return all;
            }
        }
        throw error(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
    }

    interface RocketMq5PageLoader {
        String load(int pageNumber) throws Exception;
    }

    /** RocketMQ5 单个资源详情：data 节点展平为属性 KV（标量值，排除空值）。 */
    static Optional<CloudNamedResource> parseRocketMq5Detail(
            String json, String expectedName, String nameField) throws Exception {
        JsonNode data = MAPPER.readTree(json).path("data");
        if (data.isMissingNode() || data.isNull()) {
            return Optional.empty();
        }
        String name = data.path(nameField).asText("");
        if (!expectedName.equals(name)) {
            return Optional.empty();
        }
        Map<String, String> attributes = new LinkedHashMap<>();
        java.util.Iterator<Map.Entry<String, JsonNode>> fields = data.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            if (nameField.equals(field.getKey()) || field.getValue() == null
                    || field.getValue().isNull() || !field.getValue().isValueNode()) {
                continue;
            }
            attributes.put(field.getKey(), field.getValue().asText());
        }
        return Optional.of(new CloudNamedResource(name, attributes));
    }

    private Config config(
            AliyunCredentialDomain domain, String region) throws Exception {
        return SdkClientFactory.buildConfig(
                credentialProvider.create(domain), region,
                properties.getRequestTimeoutSeconds());
    }

    private <T> T invoke(String method, Operation<T> operation) {
        try {
            return operation.execute();
        } catch (InfrastructureCatalogException exception) {
            throw exception;
        } catch (Exception exception) {
            log.warn("Aliyun inventory read failed method={} requestId={}",
                    method, requestId(exception));
            if (isTimeout(exception)) {
                throw error(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT);
            }
            if (isRateLimited(exception)) {
                throw error(InfrastructureCatalogErrorCode.RATE_LIMITED);
            }
            throw error(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED);
        }
    }

    private static boolean isTimeout(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SocketTimeoutException
                    || current instanceof TimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static boolean isRateLimited(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof TeaException
                    && Integer.valueOf(429).equals(
                    ((TeaException) current).getStatusCode())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static String requestId(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            String value = null;
            if (current instanceof GatewayResponseException) {
                value = ((GatewayResponseException) current).requestId;
            } else if (current instanceof TeaException) {
                Map<String, Object> data = ((TeaException) current).getData();
                if (data != null) {
                    for (Map.Entry<String, Object> entry : data.entrySet()) {
                        if (entry.getKey() != null
                                && "requestId".equalsIgnoreCase(entry.getKey())
                                && entry.getValue() instanceof String) {
                            value = (String) entry.getValue();
                            break;
                        }
                    }
                }
            }
            if (value != null) {
                return SAFE_REQUEST_ID.matcher(value).matches()
                        ? value : UNAVAILABLE;
            }
            current = current.getCause();
        }
        return UNAVAILABLE;
    }

    private static String canonical(String value) {
        return value == null ? "" : Normalizer.normalize(
                value.trim(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    private static InfrastructureCatalogException error(
            InfrastructureCatalogErrorCode errorCode) {
        return new InfrastructureCatalogException(errorCode);
    }

    interface ClientFactory {
        RdsClient createRds(Config config) throws Exception;

        PolarClient createPolar(Config config) throws Exception;

        KafkaClient createKafka(Config config) throws Exception;

        RocketClient createRocket(Config config) throws Exception;

        EsClient createElasticsearch(Config config) throws Exception;

        RedisClient createRedis(Config config) throws Exception;
    }

    interface RdsClient {
        Page<RawInstance> describeDBInstances(InstanceRequest request) throws Exception;
    }

    interface PolarClient {
        Page<RawInstance> describeDBClusters(InstanceRequest request) throws Exception;
    }

    interface KafkaClient {
        List<RawInstance> getInstanceList(InstanceRequest request) throws Exception;

        Page<RawNamedResource> getTopicList(NamedRequest request) throws Exception;

        Page<RawNamedResource> getConsumerList(NamedRequest request) throws Exception;
    }

    interface RocketClient {
        List<RawInstance> onsInstanceInServiceList(InstanceRequest request) throws Exception;

        List<RawNamedResource> onsTopicList(NamedRequest request) throws Exception;

        List<RawNamedResource> onsGroupList(NamedRequest request) throws Exception;
    }

    interface EsClient {
        Page<RawInstance> listInstance(InstanceRequest request) throws Exception;
    }

    interface RedisClient {
        Page<RawInstance> describeInstances(InstanceRequest request) throws Exception;
    }

    static final class InstanceRequest {
        private final String regionId;
        private final String instanceId;
        private final int pageNumber;
        private final int pageSize;

        InstanceRequest(
                String regionId, String instanceId,
                int pageNumber, int pageSize) {
            this.regionId = regionId;
            this.instanceId = instanceId;
            this.pageNumber = pageNumber;
            this.pageSize = pageSize;
        }

        String getRegionId() {
            return regionId;
        }

        String getInstanceId() {
            return instanceId;
        }

        int getPageNumber() {
            return pageNumber;
        }

        int getPageSize() {
            return pageSize;
        }
    }

    static final class NamedRequest {
        private final String regionId;
        private final String instanceId;
        private final String filter;
        private final int pageNumber;
        private final int pageSize;

        NamedRequest(
                String regionId, String instanceId, String filter,
                int pageNumber, int pageSize) {
            this.regionId = regionId;
            this.instanceId = instanceId;
            this.filter = filter;
            this.pageNumber = pageNumber;
            this.pageSize = pageSize;
        }

        String getRegionId() {
            return regionId;
        }

        String getInstanceId() {
            return instanceId;
        }

        String getFilter() {
            return filter;
        }

        int getPageNumber() {
            return pageNumber;
        }

        int getPageSize() {
            return pageSize;
        }
    }

    static final class Page<T> {
        private final int pageNumber;
        private final int pageSize;
        private final List<T> items;
        private final int total;

        Page(int pageNumber, int pageSize, List<T> items, int total) {
            this.pageNumber = pageNumber;
            this.pageSize = pageSize;
            this.items = items == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(items));
            this.total = total;
        }

        int getPageNumber() {
            return pageNumber;
        }

        int getPageSize() {
            return pageSize;
        }

        List<T> getItems() {
            return items;
        }

        int getTotal() {
            return total;
        }
    }

    static final class RawInstance {
        private final String instanceId;
        private final String instanceName;
        private final String status;
        private final String version;
        private final String specification;
        private final Map<String, String> attributes;

        RawInstance(
                String instanceId, String instanceName, String status,
                String version, String specification,
                Map<String, String> attributes) {
            this.instanceId = instanceId;
            this.instanceName = instanceName;
            this.status = status;
            this.version = version;
            this.specification = specification;
            this.attributes = attributes == null
                    ? Collections.emptyMap()
                    : Collections.unmodifiableMap(
                    new LinkedHashMap<>(attributes));
        }

        String getInstanceId() {
            return instanceId;
        }

        String getInstanceName() {
            return instanceName;
        }

        String getStatus() {
            return status;
        }

        String getVersion() {
            return version;
        }

        String getSpecification() {
            return specification;
        }

        Map<String, String> getAttributes() {
            return attributes;
        }

        @Override
        public String toString() {
            return instanceId == null ? "null" : instanceId;
        }
    }

    static final class RawNamedResource {
        private final String name;
        private final Map<String, String> attributes;

        RawNamedResource(String name, Map<String, String> attributes) {
            this.name = name;
            this.attributes = attributes == null
                    ? Collections.emptyMap()
                    : Collections.unmodifiableMap(
                    new LinkedHashMap<>(attributes));
        }

        String getName() {
            return name;
        }

        Map<String, String> getAttributes() {
            return attributes;
        }

        @Override
        public String toString() {
            return name == null ? "null" : name;
        }
    }

    @FunctionalInterface
    private interface PageLoader<T> {
        Page<T> load(int pageNumber, int pageSize) throws Exception;
    }

    @FunctionalInterface
    private interface IdentityExtractor<T> {
        String identity(T value);
    }

    @FunctionalInterface
    private interface ClientCreator {
        Object create() throws Exception;
    }

    @FunctionalInterface
    private interface Operation<T> {
        T execute() throws Exception;
    }

    private static final class ClientKey {
        private final AliyunCredentialDomain credentialDomain;
        private final InfrastructureProductType productType;
        private final String region;

        private ClientKey(
                AliyunCredentialDomain credentialDomain,
                InfrastructureProductType productType,
                String region) {
            this.credentialDomain = credentialDomain;
            this.productType = productType;
            this.region = region;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof ClientKey)) {
                return false;
            }
            ClientKey key = (ClientKey) other;
            return credentialDomain == key.credentialDomain
                    && productType == key.productType
                    && region.equals(key.region);
        }

        @Override
        public int hashCode() {
            int result = credentialDomain.hashCode();
            result = 31 * result + productType.hashCode();
            return 31 * result + region.hashCode();
        }
    }

    private enum QueryOperation {
        LIST_INSTANCES,
        FIND_INSTANCE,
        LIST_KAFKA_TOPICS,
        LIST_KAFKA_GROUPS,
        FIND_KAFKA_TOPIC,
        FIND_KAFKA_GROUP,
        LIST_ROCKETMQ_TOPICS,
        LIST_ROCKETMQ_GROUPS,
        FIND_ROCKETMQ_TOPIC,
        FIND_ROCKETMQ_GROUP
    }

    private static final class GatewayResponseException extends RuntimeException {
        private final String requestId;

        private GatewayResponseException(String requestId) {
            this.requestId = requestId;
        }
    }

    static final class SdkClientFactory implements ClientFactory {
        @Override
        public RdsClient createRds(Config config) throws Exception {
            com.aliyun.rds20140815.Client client =
                    new com.aliyun.rds20140815.Client(config);
            return request -> mapRds(client.describeDBInstances(
                    buildRdsRequest(request)), request);
        }

        @Override
        public PolarClient createPolar(Config config) throws Exception {
            com.aliyun.polardb20170801.Client client =
                    new com.aliyun.polardb20170801.Client(config);
            return request -> mapPolar(client.describeDBClusters(
                    buildPolarRequest(request)), request);
        }

        @Override
        public KafkaClient createKafka(Config config) throws Exception {
            com.aliyun.alikafka20190916.Client client =
                    new com.aliyun.alikafka20190916.Client(config);
            return new KafkaClient() {
                @Override
                public List<RawInstance> getInstanceList(
                        InstanceRequest request) throws Exception {
                    return mapKafkaInstances(client.getInstanceList(
                            buildKafkaInstanceRequest(request)));
                }

                @Override
                public Page<RawNamedResource> getTopicList(
                        NamedRequest request) throws Exception {
                    return mapKafkaTopics(client.getTopicList(
                            buildKafkaTopicRequest(request)), request);
                }

                @Override
                public Page<RawNamedResource> getConsumerList(
                        NamedRequest request) throws Exception {
                    return mapKafkaConsumers(client.getConsumerList(
                            buildKafkaConsumerRequest(request)), request);
                }
            };
        }

        @Override
        public RocketClient createRocket(Config config) throws Exception {
            com.aliyun.ons20190214.Client client =
                    new com.aliyun.ons20190214.Client(config);
            return new RocketClient() {
                @Override
                public List<RawInstance> onsInstanceInServiceList(
                        InstanceRequest request) throws Exception {
                    return mapRocketInstances(client.onsInstanceInServiceList(
                            buildRocketInstanceRequest(request)));
                }

                @Override
                public List<RawNamedResource> onsTopicList(
                        NamedRequest request) throws Exception {
                    return mapRocketTopics(client.onsTopicList(
                            buildRocketTopicRequest(request)));
                }

                @Override
                public List<RawNamedResource> onsGroupList(
                        NamedRequest request) throws Exception {
                    return mapRocketGroups(client.onsGroupList(
                            buildRocketGroupRequest(request)));
                }
            };
        }

        @Override
        public EsClient createElasticsearch(Config config) throws Exception {
            com.aliyun.elasticsearch20170613.Client client =
                    new com.aliyun.elasticsearch20170613.Client(config);
            return request -> mapElasticsearch(client.listInstance(
                    buildElasticsearchRequest(request)), request);
        }

        @Override
        public RedisClient createRedis(Config config) throws Exception {
            com.aliyun.r_kvstore20150101.Client client =
                    new com.aliyun.r_kvstore20150101.Client(config);
            return request -> mapRedis(client.describeInstances(
                    buildRedisRequest(request)), request);
        }

        static Config buildConfig(
                com.aliyun.credentials.Client credential,
                String region,
                int timeoutSeconds) throws Exception {
            int timeoutMillis = Math.max(1, timeoutSeconds) * 1000;
            return new Config()
                    .setCredential(credential)
                    .setRegionId(region)
                    .setConnectTimeout(timeoutMillis)
                    .setReadTimeout(timeoutMillis);
        }

        static com.aliyun.rds20140815.models.DescribeDBInstancesRequest
        buildRdsRequest(InstanceRequest request) {
            return new com.aliyun.rds20140815.models.DescribeDBInstancesRequest()
                    .setRegionId(request.getRegionId())
                    .setDBInstanceId(request.getInstanceId())
                    .setPageNumber(request.getPageNumber())
                    .setPageSize(request.getPageSize());
        }

        static com.aliyun.polardb20170801.models.DescribeDBClustersRequest
        buildPolarRequest(InstanceRequest request) {
            return new com.aliyun.polardb20170801.models.DescribeDBClustersRequest()
                    .setRegionId(request.getRegionId())
                    .setDBClusterIds(request.getInstanceId())
                    .setPageNumber(request.getPageNumber())
                    .setPageSize(request.getPageSize());
        }

        static com.aliyun.alikafka20190916.models.GetInstanceListRequest
        buildKafkaInstanceRequest(InstanceRequest request) {
            com.aliyun.alikafka20190916.models.GetInstanceListRequest result =
                    new com.aliyun.alikafka20190916.models.GetInstanceListRequest()
                            .setRegionId(request.getRegionId());
            if (request.getInstanceId() != null) {
                result.setInstanceId(Collections.singletonList(
                        request.getInstanceId()));
            }
            return result;
        }

        static com.aliyun.alikafka20190916.models.GetTopicListRequest
        buildKafkaTopicRequest(NamedRequest request) {
            return new com.aliyun.alikafka20190916.models.GetTopicListRequest()
                    .setRegionId(request.getRegionId())
                    .setInstanceId(request.getInstanceId())
                    .setTopic(request.getFilter())
                    .setCurrentPage(String.valueOf(request.getPageNumber()))
                    .setPageSize(String.valueOf(request.getPageSize()));
        }

        static com.aliyun.alikafka20190916.models.GetConsumerListRequest
        buildKafkaConsumerRequest(NamedRequest request) {
            return new com.aliyun.alikafka20190916.models.GetConsumerListRequest()
                    .setRegionId(request.getRegionId())
                    .setInstanceId(request.getInstanceId())
                    .setConsumerId(request.getFilter())
                    .setCurrentPage(request.getPageNumber())
                    .setPageSize(request.getPageSize());
        }

        static com.aliyun.ons20190214.models.OnsInstanceInServiceListRequest
        buildRocketInstanceRequest(InstanceRequest request) {
            return new com.aliyun.ons20190214.models.OnsInstanceInServiceListRequest()
                    .setNeedResourceInfo(false);
        }

        static com.aliyun.ons20190214.models.OnsTopicListRequest
        buildRocketTopicRequest(NamedRequest request) {
            return new com.aliyun.ons20190214.models.OnsTopicListRequest()
                    .setInstanceId(request.getInstanceId())
                    .setTopic(request.getFilter());
        }

        static com.aliyun.ons20190214.models.OnsGroupListRequest
        buildRocketGroupRequest(NamedRequest request) {
            return new com.aliyun.ons20190214.models.OnsGroupListRequest()
                    .setInstanceId(request.getInstanceId())
                    .setGroupId(request.getFilter());
        }

        static com.aliyun.elasticsearch20170613.models.ListInstanceRequest
        buildElasticsearchRequest(InstanceRequest request) {
            return new com.aliyun.elasticsearch20170613.models.ListInstanceRequest()
                    .setInstanceId(request.getInstanceId())
                    .setPage(request.getPageNumber())
                    .setSize(request.getPageSize());
        }

        static com.aliyun.r_kvstore20150101.models.DescribeInstancesRequest
        buildRedisRequest(InstanceRequest request) {
            return new com.aliyun.r_kvstore20150101.models.DescribeInstancesRequest()
                    .setRegionId(request.getRegionId())
                    .setInstanceIds(request.getInstanceId())
                    .setPageNumber(request.getPageNumber())
                    .setPageSize(request.getPageSize());
        }

        static Page<RawInstance> mapRds(
                com.aliyun.rds20140815.models.DescribeDBInstancesResponse response,
                InstanceRequest request) {
            com.aliyun.rds20140815.models.DescribeDBInstancesResponseBody body =
                    response == null ? null : response.getBody();
            if (body == null) {
                throw new GatewayResponseException(null);
            }
            List<RawInstance> result = new ArrayList<>();
            if (body.getItems() != null
                    && body.getItems().getDBInstance() != null) {
                for (com.aliyun.rds20140815.models.DescribeDBInstancesResponseBody.DescribeDBInstancesResponseBodyItemsDBInstance item
                        : body.getItems().getDBInstance()) {
                    Map<String, String> attributes = new LinkedHashMap<>();
                    put(attributes, "engine", upper(item.getEngine()));
                    result.add(new RawInstance(
                            item.getDBInstanceId(), item.getDBInstanceDescription(),
                            status(item.getDBInstanceStatus()), item.getEngineVersion(),
                            item.getDBInstanceClass(), attributes));
                }
            }
            return new Page<>(integer(body.getPageNumber(), request.getPageNumber()),
                    integer(body.getPageRecordCount(), result.size()), result,
                    integer(body.getTotalRecordCount(), -1));
        }

        static Page<RawInstance> mapPolar(
                com.aliyun.polardb20170801.models.DescribeDBClustersResponse response,
                InstanceRequest request) {
            com.aliyun.polardb20170801.models.DescribeDBClustersResponseBody body =
                    response == null ? null : response.getBody();
            if (body == null) {
                throw new GatewayResponseException(null);
            }
            List<RawInstance> result = new ArrayList<>();
            if (body.getItems() != null
                    && body.getItems().getDBCluster() != null) {
                for (com.aliyun.polardb20170801.models.DescribeDBClustersResponseBody.DescribeDBClustersResponseBodyItemsDBCluster item
                        : body.getItems().getDBCluster()) {
                    Map<String, String> attributes = new LinkedHashMap<>();
                    put(attributes, "engine", upper(item.getDBType()));
                    put(attributes, "dbType", upper(item.getDBType()));
                    result.add(new RawInstance(
                            item.getDBClusterId(), item.getDBClusterDescription(),
                            status(item.getDBClusterStatus()), item.getDBVersion(),
                            item.getDBNodeClass(), attributes));
                }
            }
            return new Page<>(integer(body.getPageNumber(), request.getPageNumber()),
                    integer(body.getPageRecordCount(), result.size()), result,
                    integer(body.getTotalRecordCount(), -1));
        }

        static List<RawInstance> mapKafkaInstances(
                com.aliyun.alikafka20190916.models.GetInstanceListResponse response) {
            com.aliyun.alikafka20190916.models.GetInstanceListResponseBody body =
                    response == null ? null : response.getBody();
            requireKafka(body == null ? null : body.getSuccess(),
                    body == null ? null : body.getRequestId());
            List<RawInstance> result = new ArrayList<>();
            if (body.getInstanceList() != null
                    && body.getInstanceList().getInstanceVO() != null) {
                for (com.aliyun.alikafka20190916.models.GetInstanceListResponseBody.GetInstanceListResponseBodyInstanceListInstanceVO item
                        : body.getInstanceList().getInstanceVO()) {
                    result.add(new RawInstance(
                            item.getInstanceId(), item.getName(),
                            kafkaStatus(item.getViewInstanceStatusCode(),
                                    item.getServiceStatus()), null,
                            first(item.getSpecType(), item.getIoMaxSpec()),
                            Collections.emptyMap()));
                }
            }
            return result;
        }

        static Page<RawNamedResource> mapKafkaTopics(
                com.aliyun.alikafka20190916.models.GetTopicListResponse response,
                NamedRequest request) {
            com.aliyun.alikafka20190916.models.GetTopicListResponseBody body =
                    response == null ? null : response.getBody();
            requireKafka(body == null ? null : body.getSuccess(),
                    body == null ? null : body.getRequestId());
            List<RawNamedResource> result = new ArrayList<>();
            if (body.getTopicList() != null
                    && body.getTopicList().getTopicVO() != null) {
                for (com.aliyun.alikafka20190916.models.GetTopicListResponseBody.GetTopicListResponseBodyTopicListTopicVO item
                        : body.getTopicList().getTopicVO()) {
                    Map<String, String> attributes = new LinkedHashMap<>();
                    if (item.getPartitionNum() != null) {
                        attributes.put("partitionCount",
                                String.valueOf(item.getPartitionNum()));
                    }
                    result.add(new RawNamedResource(item.getTopic(), attributes));
                }
            }
            return new Page<>(integer(body.getCurrentPage(), request.getPageNumber()),
                    integer(body.getPageSize(), result.size()), result,
                    integer(body.getTotal(), -1));
        }

        static Page<RawNamedResource> mapKafkaConsumers(
                com.aliyun.alikafka20190916.models.GetConsumerListResponse response,
                NamedRequest request) {
            com.aliyun.alikafka20190916.models.GetConsumerListResponseBody body =
                    response == null ? null : response.getBody();
            requireKafka(body == null ? null : body.getSuccess(),
                    body == null ? null : body.getRequestId());
            List<RawNamedResource> result = new ArrayList<>();
            if (body.getConsumerList() != null
                    && body.getConsumerList().getConsumerVO() != null) {
                for (com.aliyun.alikafka20190916.models.GetConsumerListResponseBody.GetConsumerListResponseBodyConsumerListConsumerVO item
                        : body.getConsumerList().getConsumerVO()) {
                    result.add(new RawNamedResource(
                            item.getConsumerId(), Collections.emptyMap()));
                }
            }
            return new Page<>(integer(body.getCurrentPage(), request.getPageNumber()),
                    integer(body.getPageSize(), result.size()), result,
                    integer(body.getTotal(), -1));
        }

        static List<RawInstance> mapRocketInstances(
                com.aliyun.ons20190214.models.OnsInstanceInServiceListResponse response) {
            com.aliyun.ons20190214.models.OnsInstanceInServiceListResponseBody body =
                    response == null ? null : response.getBody();
            if (body == null) {
                throw new GatewayResponseException(null);
            }
            List<RawInstance> result = new ArrayList<>();
            if (body.getData() != null
                    && body.getData().getInstanceVO() != null) {
                for (com.aliyun.ons20190214.models.OnsInstanceInServiceListResponseBody.OnsInstanceInServiceListResponseBodyDataInstanceVO item
                        : body.getData().getInstanceVO()) {
                    result.add(new RawInstance(
                            item.getInstanceId(), item.getInstanceName(),
                            rocketStatus(item.getInstanceStatus()), null,
                            item.getInstanceType() == null ? null
                                    : String.valueOf(item.getInstanceType()),
                            Collections.emptyMap()));
                }
            }
            return result;
        }

        static List<RawNamedResource> mapRocketTopics(
                com.aliyun.ons20190214.models.OnsTopicListResponse response) {
            com.aliyun.ons20190214.models.OnsTopicListResponseBody body =
                    response == null ? null : response.getBody();
            if (body == null) {
                throw new GatewayResponseException(null);
            }
            List<RawNamedResource> result = new ArrayList<>();
            if (body.getData() != null
                    && body.getData().getPublishInfoDo() != null) {
                for (com.aliyun.ons20190214.models.OnsTopicListResponseBody.OnsTopicListResponseBodyDataPublishInfoDo item
                        : body.getData().getPublishInfoDo()) {
                    result.add(new RawNamedResource(
                            item.getTopic(), Collections.emptyMap()));
                }
            }
            return result;
        }

        static List<RawNamedResource> mapRocketGroups(
                com.aliyun.ons20190214.models.OnsGroupListResponse response) {
            com.aliyun.ons20190214.models.OnsGroupListResponseBody body =
                    response == null ? null : response.getBody();
            if (body == null) {
                throw new GatewayResponseException(null);
            }
            List<RawNamedResource> result = new ArrayList<>();
            if (body.getData() != null
                    && body.getData().getSubscribeInfoDo() != null) {
                for (com.aliyun.ons20190214.models.OnsGroupListResponseBody.OnsGroupListResponseBodyDataSubscribeInfoDo item
                        : body.getData().getSubscribeInfoDo()) {
                    result.add(new RawNamedResource(
                            item.getGroupId(), Collections.emptyMap()));
                }
            }
            return result;
        }

        static Page<RawInstance> mapElasticsearch(
                com.aliyun.elasticsearch20170613.models.ListInstanceResponse response,
                InstanceRequest request) {
            com.aliyun.elasticsearch20170613.models.ListInstanceResponseBody body =
                    response == null ? null : response.getBody();
            if (body == null) {
                throw new GatewayResponseException(null);
            }
            List<RawInstance> result = new ArrayList<>();
            if (body.getResult() != null) {
                for (com.aliyun.elasticsearch20170613.models.ListInstanceResponseBody.ListInstanceResponseBodyResult item
                        : body.getResult()) {
                    result.add(new RawInstance(
                            item.getInstanceId(), item.getDescription(),
                            status(item.getStatus()), item.getEsVersion(),
                            item.getNodeSpec() == null ? null
                                    : item.getNodeSpec().getSpec(),
                            Collections.emptyMap()));
                }
            }
            int total = body.getHeaders() == null
                    ? -1
                    : integer(body.getHeaders().getXTotalCount(), -1);
            return new Page<>(request.getPageNumber(), request.getPageSize(),
                    result, total);
        }

        static Page<RawInstance> mapRedis(
                com.aliyun.r_kvstore20150101.models.DescribeInstancesResponse response,
                InstanceRequest request) {
            com.aliyun.r_kvstore20150101.models.DescribeInstancesResponseBody body =
                    response == null ? null : response.getBody();
            if (body == null) {
                throw new GatewayResponseException(null);
            }
            List<RawInstance> result = new ArrayList<>();
            if (body.getInstances() != null
                    && body.getInstances().getKVStoreInstance() != null) {
                for (com.aliyun.r_kvstore20150101.models.DescribeInstancesResponseBody.DescribeInstancesResponseBodyInstancesKVStoreInstance item
                        : body.getInstances().getKVStoreInstance()) {
                    Map<String, String> attributes = new LinkedHashMap<>();
                    if (item.getCapacity() != null) {
                        attributes.put("capacity", item.getCapacity() + "MB");
                    }
                    result.add(new RawInstance(
                            item.getInstanceId(), item.getInstanceName(),
                            status(item.getInstanceStatus()), item.getEngineVersion(),
                            item.getInstanceClass(), attributes));
                }
            }
            return new Page<>(integer(body.getPageNumber(), request.getPageNumber()),
                    integer(body.getPageSize(), request.getPageSize()), result,
                    integer(body.getTotalCount(), -1));
        }

        private static void requireKafka(Boolean success, String requestId) {
            if (!Boolean.TRUE.equals(success)) {
                throw new GatewayResponseException(requestId);
            }
        }

        private static int integer(Integer value, int fallback) {
            return value == null ? fallback : value;
        }

        private static int integer(Long value, int fallback) {
            if (value == null) {
                return fallback;
            }
            if (value < 0 || value > Integer.MAX_VALUE) {
                throw new GatewayResponseException(null);
            }
            return value.intValue();
        }

        private static String first(String first, String second) {
            return first == null || first.trim().isEmpty() ? second : first;
        }

        private static String upper(String value) {
            return value == null ? null : value.trim().toUpperCase(Locale.ROOT);
        }

        private static void put(
                Map<String, String> target, String name, String value) {
            if (value != null && !value.trim().isEmpty()) {
                target.put(name, value);
            }
        }

        private static String kafkaStatus(
                Integer viewStatus, Integer legacyStatus) {
            if (viewStatus == null) {
                return kafkaLegacyStatus(legacyStatus);
            }
            switch (viewStatus) {
                case 0:
                case 1:
                    return "CREATING";
                case 2:
                    return "RUNNING";
                case 3:
                    return "STOPPED";
                case 5:
                case 6:
                    return "UNAVAILABLE";
                case 7:
                case 8:
                case 21:
                case 22:
                case 30:
                    return "UPDATING";
                case 36:
                case 101:
                case 102:
                case 103:
                    return "FAILED";
                default:
                    return "UNKNOWN";
            }
        }

        private static String kafkaLegacyStatus(Integer value) {
            if (value == null) {
                return "UNKNOWN";
            }
            switch (value) {
                case 0:
                case 1:
                case 2:
                case 3:
                    return "CREATING";
                case 5:
                    return "RUNNING";
                case 6:
                case 8:
                case 11:
                case 30:
                    return "UPDATING";
                case 10:
                case 15:
                    return "UNAVAILABLE";
                default:
                    return "UNKNOWN";
            }
        }

        private static String rocketStatus(Integer value) {
            if (value == null) {
                return "UNKNOWN";
            }
            switch (value) {
                case 0:
                    return "CREATING";
                case 5:
                    return "RUNNING";
                case 7:
                    return "UPDATING";
                default:
                    return "UNKNOWN";
            }
        }

        private static String status(String value) {
            if (value == null) {
                return "UNKNOWN";
            }
            String normalized = value.trim().toUpperCase(Locale.ROOT)
                    .replace('-', '_').replace(' ', '_');
            if ("RUNNING".equals(normalized) || "ACTIVE".equals(normalized)
                    || "NORMAL".equals(normalized)) {
                return "RUNNING";
            }
            if ("STOPPED".equals(normalized)) {
                return "STOPPED";
            }
            if ("CREATING".equals(normalized)
                    || "INITIALIZING".equals(normalized)) {
                return "CREATING";
            }
            if ("UPDATING".equals(normalized)) {
                return "UPDATING";
            }
            if ("FAILED".equals(normalized) || "ERROR".equals(normalized)) {
                return "FAILED";
            }
            if ("AVAILABLE".equals(normalized)) {
                return "AVAILABLE";
            }
            if ("UNAVAILABLE".equals(normalized)) {
                return "UNAVAILABLE";
            }
            if ("ONLINE".equals(normalized)) {
                return "ONLINE";
            }
            if ("OFFLINE".equals(normalized)) {
                return "OFFLINE";
            }
            if ("DELETING".equals(normalized)) {
                return "DELETING";
            }
            if ("STARTING".equals(normalized)) {
                return "STARTING";
            }
            return "UNKNOWN";
        }
    }
}

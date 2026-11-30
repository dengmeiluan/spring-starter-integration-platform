package io.github.dengmeiluan.infra.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceIdentityValidator;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;
import io.github.dengmeiluan.infra.catalog.SafeResourceAttributeValidator;
import io.github.dengmeiluan.infra.cloud.InfrastructureCloudMetadataService;
import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 腾讯云 OpenAPI 来源盘点（2026-11-30）。
 *
 * <p>背景：腾讯云 AK/SK 早已配置且 {@code cloud/query} 运行时读族齐全
 * （TROCKET/CKAFKA/TRABBIT），但 **没有来源登记 Provider** —— 腾讯实例从未进入
 * 资源目录（用户核查「腾讯云 rocketmq/rabbitmq/kafka 元数据」时暴露）。本类补上
 * 与 {@link InfrastructureAliyunCloudInventoryProvider} 同形态的发现通道：</p>
 *
 * <ul>
 *   <li>配置：{@code infrastructure.resource-catalog.tencent-sources}，产品用目录产品名
 *       （ROCKETMQ/KAFKA/RABBITMQ），空 instance-ids = 纳管该产品全部实例；</li>
 *   <li>云产品映射：ROCKETMQ→TROCKET、KAFKA→CKAFKA、RABBITMQ→TRABBIT；</li>
 *   <li>实例列表用各产品自己的 JSON 形状（TROCKET Response.Data[]、CKAFKA
 *       Response.Result.InstanceList[]、TRABBIT Response.Instances[]），按 TotalCount
 *       有界翻页（100/页，上限 50 页）。</li>
 * </ul>
 *
 * <p>本类只负责「实例 → 来源」；TOPIC/CONSUMER_GROUP/QUEUE 深扫由各扫描器的
 * TENCENT 分支完成（同一条 {@link InfrastructureCloudMetadataService} 读链）。</p>
 */
@Component
public class InfrastructureTencentCloudInventoryProvider implements InfrastructureSourceProvider {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureTencentCloudInventoryProvider.class);

    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 50;

    private static final Map<InfrastructureProductType, String> CLOUD_PRODUCTS;
    private static final Set<InfrastructureProductType> SUPPORTED_PRODUCTS;

    static {
        Map<InfrastructureProductType, String> products =
                new LinkedHashMap<InfrastructureProductType, String>();
        products.put(InfrastructureProductType.ROCKETMQ, "TROCKET");
        products.put(InfrastructureProductType.KAFKA, "CKAFKA");
        products.put(InfrastructureProductType.RABBITMQ, "TRABBIT");
        CLOUD_PRODUCTS = Collections.unmodifiableMap(products);
        SUPPORTED_PRODUCTS = Collections.unmodifiableSet(
                new LinkedHashSet<InfrastructureProductType>(products.keySet()));
    }

    private final InfrastructureCloudMetadataService cloud;
    private final InfrastructureModuleProperties properties;
    private final Clock clock;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final InfrastructureResourceIdentityValidator identityValidator =
            new InfrastructureResourceIdentityValidator();
    private final InfrastructureResourceKeyFactory keyFactory =
            new InfrastructureResourceKeyFactory();
    private final SafeResourceAttributeValidator attributeValidator =
            new SafeResourceAttributeValidator();

    public InfrastructureTencentCloudInventoryProvider(
            InfrastructureCloudMetadataService cloud,
            InfrastructureModuleProperties properties,
            Clock clock) {
        if (cloud == null || properties == null) {
            throw new IllegalArgumentException("Tencent inventory provider dependencies are required");
        }
        this.cloud = cloud;
        this.properties = properties;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public InfrastructureProviderType providerType() {
        return InfrastructureProviderType.TENCENT;
    }

    @Override
    public InfrastructureSourceDiscovery discoverSources(InfrastructureScanScope scope) {
        Instant attemptedAt = clock.instant();
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        if (catalog == null || !catalog.isEnabled()) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        if (scope == null || scope.getRequestedResourceTypes() == null
                || !scope.getRequestedResourceTypes().contains(
                InfrastructureResourceType.INSTANCE)) {
            return InfrastructureSourceDiscovery.success(
                    Collections.<InfrastructureSource>emptyList(), attemptedAt);
        }
        if (!validRegistrations(catalog)) {
            log.warn("[TENCENT-DISCOVERY] 登记校验不通过，本轮不盘点（检查 tencent-sources 的 "
                    + "environment/region-id/product-type）");
            return InfrastructureSourceDiscovery.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED, attemptedAt);
        }

        Map<String, InfrastructureSource> sources = new LinkedHashMap<String, InfrastructureSource>();
        int successfulCalls = 0;
        int failedCalls = 0;
        for (Map.Entry<String, AliyunCatalogSourceRegistration> entry
                : catalog.getTencentSources().entrySet()) {
            AliyunCatalogSourceRegistration registration = entry.getValue();
            if (registration == null || !registration.isEnabled()) {
                continue;
            }
            String alias = canonical(entry.getKey());
            String regionId = canonical(registration.getRegionId());
            InfrastructureProductType productType = registration.getProductType();
            if (!scopeMatches(scope, registration, alias, regionId, productType)
                    || !productionAllowed(catalog, scope.getEnvironment(), productType)) {
                continue;
            }
            List<CloudInstance> instances;
            try {
                instances = listInstances(registration.getEnvironment(), regionId, productType);
            } catch (RuntimeException exception) {
                failedCalls++;
                log.warn("[TENCENT-DISCOVERY] listInstances 失败 alias={} product={} msg={}",
                        alias, productType, exception.getMessage());
                continue;
            }
            if (instances == null) {
                failedCalls++;
                continue;
            }
            successfulCalls++;
            Set<String> allow = new LinkedHashSet<String>();
            if (registration.getInstanceIds() != null) {
                for (String instanceId : registration.getInstanceIds()) {
                    allow.add(canonical(instanceId));
                }
            }
            for (CloudInstance instance : instances) {
                String instanceId;
                try {
                    instanceId = canonical(instance.instanceId);
                    identityValidator.validateSource(probe(registration, alias, instanceId));
                } catch (InfrastructureCatalogException invalid) {
                    continue;
                }
                if (!allow.isEmpty() && !allow.contains(instanceId)) {
                    continue;
                }
                InfrastructureSource source = source(registration, alias, instance, instanceId);
                InfrastructureSource previous = sources.putIfAbsent(source.getSourceKey(), source);
                if (previous != null && !previous.equals(source)) {
                    log.warn("[TENCENT-DISCOVERY] duplicate sourceKey alias={} instance={}",
                            alias, instanceId);
                }
            }
        }

        if (failedCalls > 0 && successfulCalls == 0) {
            return InfrastructureSourceDiscovery.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED, attemptedAt);
        }
        List<InfrastructureSource> safeSources =
                new ArrayList<InfrastructureSource>(sources.values());
        log.info("[TENCENT-DISCOVERY] env={} products={} discoveredSources={} "
                        + "failedCalls={}",
                scope.getEnvironment(), scope.getProductTypes(), safeSources.size(), failedCalls);
        if (failedCalls > 0) {
            return InfrastructureSourceDiscovery.partial(
                    safeSources,
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                    attemptedAt);
        }
        if (safeSources.isEmpty()) {
            // 调用成功却零来源：region 写错/账号在该区无实例，显式 PARTIAL 让 /sources 可见。
            return InfrastructureSourceDiscovery.partial(
                    safeSources,
                    InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_EMPTY,
                    attemptedAt);
        }
        return InfrastructureSourceDiscovery.success(safeSources, attemptedAt);
    }

    private boolean scopeMatches(InfrastructureScanScope scope,
                                 AliyunCatalogSourceRegistration registration,
                                 String alias, String regionId,
                                 InfrastructureProductType productType) {
        return scope.getEnvironment().equals(registration.getEnvironment())
                && SUPPORTED_PRODUCTS.contains(productType)
                && (scope.getRegistrationAliases().isEmpty()
                || scope.getRegistrationAliases().contains(alias))
                && (scope.getRegionIds().isEmpty()
                || scope.getRegionIds().contains(regionId))
                && (scope.getProductTypes().isEmpty()
                || scope.getProductTypes().contains(productType));
    }

    private List<CloudInstance> listInstances(String environment, String regionId,
                                              InfrastructureProductType productType) {
        String cloudProduct = CLOUD_PRODUCTS.get(productType);
        List<CloudInstance> all = new ArrayList<CloudInstance>();
        Set<String> seen = new HashSet<String>();
        for (int page = 0; page < MAX_PAGES; page++) {
            Map<String, Object> args = new LinkedHashMap<String, Object>();
            args.put("region", regionId);
            args.put("environment", environment);
            args.put("limit", PAGE_SIZE);
            args.put("offset", page * PAGE_SIZE);
            Map<String, Object> out = cloud.query(
                    InfrastructureProviderType.TENCENT.name().toLowerCase(Locale.ROOT),
                    cloudProduct, "instances", args);
            if (out == null || !Boolean.TRUE.equals(out.get("available"))) {
                return null;
            }
            if (out.get("code") != null) {
                return null;
            }
            JsonNode root = objectMapper.valueToTree(out.get("result"));
            JsonNode response = root.path("result").path("Response");
            if (response.isMissingNode()) {
                response = root.path("Response");
            }
            JsonNode list = instancesNode(response, productType);
            if (list == null || !list.isArray()) {
                return all;
            }
            int added = 0;
            for (JsonNode item : list) {
                String id = text(item, "InstanceId");
                if (id == null || id.isEmpty() || !seen.add(id)) {
                    continue;
                }
                all.add(new CloudInstance(id, text(item, "InstanceName"), text(item, "Status")));
                added++;
            }
            long total = longValue(response, "TotalCount");
            if (added == 0 || list.size() < PAGE_SIZE
                    || (total > 0 && all.size() >= total)) {
                break;
            }
        }
        return all;
    }

    private static JsonNode instancesNode(JsonNode response, InfrastructureProductType productType) {
        if (productType == InfrastructureProductType.ROCKETMQ) {
            return response.path("Data");
        }
        if (productType == InfrastructureProductType.KAFKA) {
            return response.path("Result").path("InstanceList");
        }
        return response.path("Instances");
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asText();
    }

    private static long longValue(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? -1L : value.asLong(-1L);
    }

    private InfrastructureSource probe(AliyunCatalogSourceRegistration registration,
                                       String alias, String instanceId) {
        return InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.TENCENT)
                .environment(canonical(registration.getEnvironment()))
                .regionId(canonical(registration.getRegionId()))
                .productType(registration.getProductType())
                .registrationAlias(alias)
                .instanceId(instanceId)
                .safeAttributes(Collections.<String, String>emptyMap())
                .build();
    }

    private InfrastructureSource source(AliyunCatalogSourceRegistration registration,
                                        String alias, CloudInstance instance,
                                        String instanceId) {
        Map<String, Object> attributes = new LinkedHashMap<String, Object>();
        putIfPresent(attributes, "displayName", instance.instanceName);
        if (registration.getProductType() == InfrastructureProductType.ROCKETMQ
                || registration.getProductType() == InfrastructureProductType.RABBITMQ) {
            putIfPresent(attributes, "cloudProduct",
                    CLOUD_PRODUCTS.get(registration.getProductType()));
        }
        Map<String, String> safeAttributes = attributeValidator.validate(
                registration.getProductType(),
                InfrastructureResourceType.INSTANCE,
                attributes);
        InfrastructureSource draft = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.TENCENT)
                .environment(canonical(registration.getEnvironment()))
                .regionId(canonical(registration.getRegionId()))
                .productType(registration.getProductType())
                .registrationAlias(alias)
                .instanceId(instanceId)
                .instanceName(safeAttributes.get("displayName"))
                .safeAttributes(safeAttributes)
                .build();
        String sourceKey = keyFactory.sourceKey(draft);
        return InfrastructureSource.builder()
                .sourceKey(sourceKey)
                .providerType(draft.getProviderType())
                .environment(draft.getEnvironment())
                .regionId(draft.getRegionId())
                .productType(draft.getProductType())
                .registrationAlias(draft.getRegistrationAlias())
                .instanceId(draft.getInstanceId())
                .instanceName(draft.getInstanceName())
                .safeAttributes(draft.getSafeAttributes())
                .build();
    }

    private boolean validRegistrations(InfrastructureModuleProperties.ResourceCatalog catalog) {
        try {
            InfrastructureModuleProperties.ResourceCatalog current =
                    new InfrastructureModuleProperties.ResourceCatalog();
            current.setTencentSources(catalog.getTencentSources());
            identityValidator.validateCatalogRegistrations(current);
            for (AliyunCatalogSourceRegistration registration
                    : current.getTencentSources().values()) {
                if (registration.isEnabled()
                        && !SUPPORTED_PRODUCTS.contains(registration.getProductType())) {
                    return false;
                }
            }
            return true;
        } catch (InfrastructureCatalogException exception) {
            return false;
        }
    }

    /** 与策略同口径：prod 仅当观察白名单或 legacy production 白名单命中才盘点。 */
    static boolean productionAllowed(
            InfrastructureModuleProperties.ResourceCatalog catalog,
            String environment,
            InfrastructureProductType productType) {
        if (!"prod".equals(environment)) {
            return true;
        }
        String name = productType.name();
        return (catalog.isProductionObservationEnabled()
                && catalog.getProductionObservationProducts() != null
                && catalog.getProductionObservationProducts().contains(name))
                || (catalog.isProductionEnabled()
                && catalog.getProductionProducts() != null
                && catalog.getProductionProducts().contains(name));
    }

    private static void putIfPresent(Map<String, Object> target, String key, String value) {
        if (value != null && !value.trim().isEmpty()) {
            target.put(key, value.trim());
        }
    }

    private static String canonical(String value) {
        if (value == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static final class CloudInstance {
        final String instanceId;
        final String instanceName;
        final String status;

        CloudInstance(String instanceId, String instanceName, String status) {
            this.instanceId = instanceId;
            this.instanceName = instanceName;
            this.status = status;
        }
    }
}

package io.github.dengmeiluan.infra.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureDataSourceConfig;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 启动期幂等存量云资源环境自愈器。
 *
 * <p>背景：企业单云账号（如 {@code tencent-prod-*} / {@code aliyun-prod-*}）同时托管
 * {@code dev}/{@code qa}/{@code uat}/{@code prod} 多环境实例。此前系统将云账号凭据域与
 * 实例真实业务环境混为一谈，导致存量 {@code qa2-*} / {@code uat2-*} / {@code dev-*} 实例及其
 * 子资源在 {@code infra_resource_catalog}、{@code infra_resource_source_registry}、
 * {@code infra_resource_logical_group} 与 {@code infra_resource_search_doc} 中被误写为
 * {@code environment='prod'}。</p>
 *
 * <p>本组件监听 {@link ApplicationReadyEvent}，在守护线程中幂等检查并修正上述存量行：
 * <ol>
 *   <li>仅当 {@code runtime.origin() == REAL} 且 {@code resource-catalog.enabled == true} 时执行；</li>
 *   <li>对每个标记为 {@code prod} 的 ALIYUN/TENCENT 来源调用
 *       {@link InfrastructureCloudEnvironmentResolver#resolvedCatalogEnvironment} 判定真实环境；</li>
 *   <li>若真实环境为 {@code dev}/{@code qa}/{@code uat}，原子更新 catalog 与 source_registry，
 *       保留 {@code safe_attributes.cloudAccountEnv='prod'}，并调用
 *       {@link InfrastructureLogicalGroupMaintenanceService#refreshIdentities} 同步刷新逻辑组与检索投影；</li>
 *   <li>全部异常仅记录 WARN，绝不阻断应用启动；0 条需修正时毫秒级幂等返回。</li>
 * </ol>
 * </p>
 */
@Component
public class InfrastructureCloudEnvironmentHealer
        implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureCloudEnvironmentHealer.class);

    private static final Set<String> NON_PROD_CATALOG_ENVIRONMENTS =
            Collections.unmodifiableSet(new LinkedHashSet<String>(
                    Arrays.asList("dev", "qa", "uat")));

    private static final String SOURCE_ACCOUNT_ENV = "prod";

    private final InfrastructureModuleProperties properties;
    private final InfrastructureCatalogRuntime runtime;
    private final InfrastructureResourceCatalogMapper catalogMapper;
    private final InfrastructureLogicalGroupMaintenanceService logicalGroupMaintenanceService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private TransactionTemplate transactionTemplate;
    private InfrastructureResourceReadCache resourceReadCache;

    @Autowired(required = false)
    public void setResourceReadCache(InfrastructureResourceReadCache resourceReadCache) {
        this.resourceReadCache = resourceReadCache;
    }

    @Autowired
    public InfrastructureCloudEnvironmentHealer(
            InfrastructureModuleProperties properties,
            InfrastructureCatalogRuntime runtime,
            InfrastructureResourceCatalogMapper catalogMapper,
            InfrastructureLogicalGroupMaintenanceService logicalGroupMaintenanceService) {
        this.properties = properties;
        this.runtime = runtime;
        this.catalogMapper = catalogMapper;
        this.logicalGroupMaintenanceService = logicalGroupMaintenanceService;
    }

    @Autowired(required = false)
    @Qualifier(InfrastructureDataSourceConfig.TRANSACTION_TEMPLATE_BEAN)
    public void setTransactionTemplate(TransactionTemplate transactionTemplate) {
        this.transactionTemplate = transactionTemplate;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (!shouldRun()) {
            return;
        }
        Thread healer = new Thread(this::healSafely, "infra-cloud-env-healer");
        healer.setDaemon(true);
        healer.start();
    }

    /** 异常全捕获，只打 WARN，绝不阻断宿主应用启动。 */
    void healSafely() {
        try {
            healIfNeeded();
        } catch (RuntimeException failure) {
            log.warn("[CLOUD-ENV-HEAL] 存量云资源环境自愈失败（已跳过，不影响启动）: {}",
                    failure.getMessage(), failure);
        }
    }

    /**
     * 执行一次幂等存量环境自愈，返回修正的 {@code source_key} 数量。
     */
    public int healIfNeeded() {
        if (!shouldRun() || catalogMapper == null) {
            return 0;
        }
        long startedAt = System.currentTimeMillis();
        InfrastructureCatalogOrigin origin = runtime.origin();
        List<Map<String, Object>> candidates = catalogMapper.selectActiveCloudSourcesForEnvHeal(origin);
        if (candidates == null || candidates.isEmpty()) {
            log.info("[CLOUD-ENV-HEAL] 存量云资源环境校验通过，无需修正 origin={} elapsedMs={}",
                    origin, System.currentTimeMillis() - startedAt);
            return 0;
        }

        List<HealPlan> plans = new ArrayList<HealPlan>();
        for (Map<String, Object> row : candidates) {
            if (row == null) {
                continue;
            }
            String sourceKey = stringValue(row, "sourceKey", "sourcekey", "source_key");
            if (sourceKey == null || sourceKey.trim().isEmpty()) {
                continue;
            }
            String instanceName = stringValue(row, "instanceName", "instancename", "instance_name");
            String safeAttributesJson = stringValue(row, "safeAttributes", "safeattributes", "safe_attributes");
            Map<String, String> parsedAttrs = parseSafeAttributes(safeAttributesJson);
            String targetEnv = InfrastructureCloudEnvironmentResolver.resolvedCatalogEnvironment(
                    SOURCE_ACCOUNT_ENV, instanceName, parsedAttrs);
            if (targetEnv != null && NON_PROD_CATALOG_ENVIRONMENTS.contains(targetEnv)) {
                plans.add(new HealPlan(sourceKey.trim(), instanceName, targetEnv, SOURCE_ACCOUNT_ENV));
            }
        }

        if (plans.isEmpty()) {
            log.info("[CLOUD-ENV-HEAL] 存量云资源环境校验通过，checked={} 无需修正 origin={} elapsedMs={}",
                    candidates.size(), origin, System.currentTimeMillis() - startedAt);
            return 0;
        }

        final int[] refreshedCount = new int[1];
        Runnable apply = new Runnable() {
            @Override
            public void run() {
                Set<String> affectedIdentities = new LinkedHashSet<String>();
                for (HealPlan plan : plans) {
                    catalogMapper.updateCloudSourceEnvironment(
                            origin, plan.sourceKey, plan.targetEnv, plan.accountEnv);
                    catalogMapper.updateSourceRegistryEnvironment(
                            origin, plan.sourceKey, plan.targetEnv);
                    List<String> identities = catalogMapper.selectActiveIdentitiesBySourceKey(
                            origin, plan.sourceKey);
                    if (identities != null) {
                        for (String identity : identities) {
                            if (identity != null && !identity.trim().isEmpty()) {
                                affectedIdentities.add(identity.trim());
                            }
                        }
                    }
                }
                refreshedCount[0] = affectedIdentities.size();
                if (!affectedIdentities.isEmpty() && logicalGroupMaintenanceService != null) {
                    logicalGroupMaintenanceService.refreshIdentities(origin, affectedIdentities);
                }
            }
        };

        if (transactionTemplate != null) {
            transactionTemplate.execute(status -> {
                apply.run();
                return null;
            });
        } else {
            apply.run();
        }
        if (resourceReadCache != null) {
            resourceReadCache.invalidateAll();
        }

        log.info("[CLOUD-ENV-HEAL] 存量云资源多环境自愈完成 origin={} healedSources={} "
                        + "refreshedIdentities={} elapsedMs={}",
                origin, plans.size(), refreshedCount[0], System.currentTimeMillis() - startedAt);
        return plans.size();
    }

    private boolean shouldRun() {
        if (runtime == null || runtime.origin() != InfrastructureCatalogOrigin.REAL) {
            return false;
        }
        InfrastructureModuleProperties.ResourceCatalog catalog =
                properties == null ? null : properties.getResourceCatalog();
        return catalog != null && catalog.isEnabled();
    }

    private Map<String, String> parseSafeAttributes(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            if (root == null || !root.isObject()) {
                return Collections.emptyMap();
            }
            Map<String, String> parsed = new LinkedHashMap<String, String>();
            Iterator<Map.Entry<String, JsonNode>> fields = root.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                JsonNode val = entry.getValue();
                if (val != null && !val.isNull() && val.isValueNode()) {
                    parsed.put(entry.getKey(), val.asText());
                }
            }
            return parsed;
        } catch (Exception ignored) {
            return Collections.emptyMap();
        }
    }

    private static String stringValue(Map<String, Object> row, String... keys) {
        for (String key : keys) {
            Object val = row.get(key);
            if (val != null) {
                return String.valueOf(val);
            }
        }
        return null;
    }

    private static final class HealPlan {
        final String sourceKey;
        final String instanceName;
        final String targetEnv;
        final String accountEnv;

        HealPlan(String sourceKey, String instanceName, String targetEnv, String accountEnv) {
            this.sourceKey = sourceKey;
            this.instanceName = instanceName;
            this.targetEnv = targetEnv;
            this.accountEnv = accountEnv;
        }
    }
}

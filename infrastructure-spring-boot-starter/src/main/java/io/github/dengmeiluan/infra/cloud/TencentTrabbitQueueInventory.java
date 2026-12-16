package io.github.dengmeiluan.infra.cloud;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.core.RabbitMqCloudQueueInventory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 腾讯云 TDMQ RabbitMQ Serverless 队列名单（2026-11-28，只读）。
 *
 * <p>走既有的 {@code infra_connections.cloud-api} 同一条服务链（
 * {@link InfrastructureCloudMetadataService} + {@code TencentOpenApiClient}），
 * 产品 TRABBIT / 操作 queues；凭据按环境域取。**只回队列名**：列级属性（消息数/消费者）
 * 由实时卡 {@code cloud-detail} 按需拉，目录只记身份，不存易漂移的计数。</p>
 *
 * <p>fail-closed：未装配、未配置凭据、云侧报错、响应里找不到队列数组——一律空列表。</p>
 */
@Component("infraTencentTrabbitQueueInventory")
public class TencentTrabbitQueueInventory implements RabbitMqCloudQueueInventory {

    private static final Logger log = LoggerFactory.getLogger(TencentTrabbitQueueInventory.class);
    private static final int PAGE_LIMIT = 200;
    /** 有界翻页上限（200×20=4000 队列/实例）：防异常响应把扫描拖成无限循环。 */
    private static final int MAX_PAGES = 20;
    private static final int MAX_NAME_LENGTH = 256;

    private final ObjectProvider<InfrastructureCloudMetadataService> cloudProvider;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public TencentTrabbitQueueInventory(ObjectProvider<InfrastructureCloudMetadataService> cloudProvider) {
        this.cloudProvider = cloudProvider;
    }

    @Override
    public boolean supports(String host) {
        if (host == null) {
            return false;
        }
        String value = host.trim().toLowerCase(Locale.ROOT);
        return value.contains(".amqp.tencenttdmq.com")
                || (!value.contains(".mq-amqp.") && (value.startsWith("amqp-") || value.startsWith("amqps-")));
    }

    @Override
    public List<String> listQueues(String environment, String region, String instanceId, String virtualHost) {
        InfrastructureCloudMetadataService cloud = cloudProvider.getIfAvailable();
        if (cloud == null || region == null || region.trim().isEmpty()
                || instanceId == null || instanceId.trim().isEmpty()) {
            return Collections.emptyList();
        }
        // 2026-11-28 生产实证:单个专享实例有 400 个队列,单页 Limit=200 会静默截断到 200。
        // 翻页直到空页/满 MAX_PAGES;每页独立失败不吞整轮(已取到的队列保留)。
        Set<String> all = new LinkedHashSet<String>();
        int offset = 0;
        for (int page = 0; page < MAX_PAGES; page++) {
            List<String> batch = queryPage(cloud, environment, region, instanceId, virtualHost, offset);
            if (batch == null) {
                return all.isEmpty() ? Collections.emptyList() : new ArrayList<String>(all);
            }
            all.addAll(batch);
            if (batch.size() < PAGE_LIMIT) {
                return new ArrayList<String>(all);
            }
            offset += PAGE_LIMIT;
        }
        log.info("[TDMQ-QUEUE] pagination capped at {} pages ({} queues) env={} instance={}",
                MAX_PAGES, all.size(), environment, instanceId);
        return new ArrayList<String>(all);
    }

    /** 单页;返回 null 表示云调用失败(整轮该实例无结果),空列表表示该页确实没有队列。 */
    private List<String> queryPage(InfrastructureCloudMetadataService cloud, String environment,
                                  String region, String instanceId, String virtualHost, int offset) {
        try {
            java.util.Map<String, Object> args = new java.util.LinkedHashMap<String, Object>();
            args.put("region", region.trim());
            args.put("instanceId", instanceId.trim());
            args.put("environment", environment == null ? "" : environment);
            args.put("limit", PAGE_LIMIT);
            args.put("offset", offset);
            if (virtualHost != null && !virtualHost.trim().isEmpty()) {
                args.put("virtualHost", virtualHost.trim());
            }
            java.util.Map<String, Object> out =
                    cloud.query("tencent", "TRABBIT", "queues", args);
            if (out == null || !Boolean.TRUE.equals(out.get("available"))
                    || out.get("code") != null) {
                log.info("[TDMQ-QUEUE] cloud-api unavailable code={} env={} instance={} offset={}",
                        out == null ? "null" : out.get("code"), environment, instanceId, offset);
                return null;
            }
            return extractQueueNames(out.get("result"));
        } catch (RuntimeException failure) {
            log.warn("[TDMQ-QUEUE] enumeration failed env={} instance={} offset={} msg={}",
                    environment, instanceId, offset, failure.getMessage());
            return null;
        }
    }

    /** 只认 QueueInfoList[].QueueName（腾讯数据结构），递归兼容大写变体；超长/空名丢弃。 */
    List<String> extractQueueNames(Object result) {
        if (result == null) {
            return Collections.emptyList();
        }
        JsonNode root;
        try {
            root = objectMapper.valueToTree(result);
        } catch (IllegalArgumentException failure) {
            return Collections.emptyList();
        }
        Set<String> names = new LinkedHashSet<String>();
        collect(root, names, 0);
        return new ArrayList<String>(names);
    }

    private void collect(JsonNode node, Set<String> names, int depth) {
        if (node == null || depth > 8) {
            return;
        }
        if (node.isArray()) {
            for (JsonNode item : node) {
                collect(item, names, depth + 1);
            }
            return;
        }
        if (!node.isObject()) {
            return;
        }
        for (String key : new String[]{"QueueName", "queueName", "Name", "name"}) {
            JsonNode value = node.get(key);
            if (value != null && value.isTextual()) {
                String name = value.asText("").trim();
                if (!name.isEmpty() && name.length() <= MAX_NAME_LENGTH
                        && !"null".equals(name.toLowerCase(Locale.ROOT))) {
                    names.add(name);
                }
                break;
            }
        }
        for (JsonNode child : node) {
            if (child.isContainerNode()) {
                collect(child, names, depth + 1);
            }
        }
    }
}

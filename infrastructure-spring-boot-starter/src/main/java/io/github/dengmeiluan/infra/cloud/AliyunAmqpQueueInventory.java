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
 * 阿里云 AMQP（RabbitMQ）队列名单（2026-11-28，只读）。
 *
 * <p>阿里云 AMQP 的接入点是 {@code amqp-cn-xxxx.mq-amqp.<region>-….aliyuncs.com:5672}——
 * **云托管，没有 15672 management HTTP**，因此通用分支枚举恒空（生产 QUEUE=0 的一侧）。
 * 云 OpenAPI {@code amqp-open ListQueues} 能直接列队列（生产实测返回真实业务队列），
 * 本类把它接成目录的 QUEUE 身份来源。</p>
 *
 * <p>vhost：连接串里通常没有，云侧默认 {@code /}（实测 ListVirtualHosts 只回 {@code /}）；
 * 传入非空则优先用它。**只回队列名**，属性留给实时卡。</p>
 */
@Component("infraAliyunAmqpQueueInventory")
public class AliyunAmqpQueueInventory implements RabbitMqCloudQueueInventory {

    private static final Logger log = LoggerFactory.getLogger(AliyunAmqpQueueInventory.class);
    private static final int PAGE_LIMIT = 100;
    private static final int MAX_NAME_LENGTH = 256;
    private static final String DEFAULT_VHOST = "/";

    private final ObjectProvider<InfrastructureCloudMetadataService> cloudProvider;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AliyunAmqpQueueInventory(ObjectProvider<InfrastructureCloudMetadataService> cloudProvider) {
        this.cloudProvider = cloudProvider;
    }

    @Override
    public boolean supports(String host) {
        return aliyunAmqpInstanceId(host) != null;
    }

    @Override
    public List<String> listQueues(String environment, String region, String instanceId, String virtualHost) {
        InfrastructureCloudMetadataService cloud = cloudProvider.getIfAvailable();
        if (cloud == null || region == null || region.trim().isEmpty()
                || instanceId == null || instanceId.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String vhost = virtualHost == null || virtualHost.trim().isEmpty()
                ? DEFAULT_VHOST : virtualHost.trim();
        try {
            java.util.Map<String, Object> args = new java.util.LinkedHashMap<String, Object>();
            args.put("region", region.trim());
            args.put("instanceId", instanceId.trim());
            args.put("virtualHost", vhost);
            args.put("environment", environment == null ? "" : environment);
            args.put("limit", PAGE_LIMIT);
            args.put("offset", 0);
            java.util.Map<String, Object> out = cloud.query("aliyun", "AMQP", "queues", args);
            if (out == null || !Boolean.TRUE.equals(out.get("available"))
                    || out.get("code") != null) {
                log.info("[AMQP-QUEUE] cloud-api unavailable code={} env={} instance={}",
                        out == null ? "null" : out.get("code"), environment, instanceId);
                return Collections.emptyList();
            }
            return extractQueueNames(out.get("result"));
        } catch (RuntimeException failure) {
            log.warn("[AMQP-QUEUE] enumeration failed env={} instance={} msg={}",
                    environment, instanceId, failure.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 阿里云 AMQP 接入点首段即云实例 id：
     * {@code amqp-cn-zvp2ct6pk004.mq-amqp.…} → {@code amqp-cn-zvp2ct6pk004}。
     * 只认 {@code .mq-amqp.} 域，避免把腾讯 TDMQ 主机误判过来。
     */
    public static String aliyunAmqpInstanceId(String host) {
        if (host == null) {
            return null;
        }
        String value = host.trim().toLowerCase(Locale.ROOT);
        if (!value.contains(".mq-amqp.") || !value.contains("aliyuncs.com")) {
            return null;
        }
        int dot = value.indexOf('.');
        String head = dot > 0 ? value.substring(0, dot) : value;
        return head.startsWith("amqp-cn-") && head.length() > "amqp-cn-".length() ? head : null;
    }

    /** 只认 queues[].name；去重、去空、限长。 */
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
        if (node == null || depth > 10) {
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
        // 只在 queue 形状的对象上取 name（含 ownerId/vhostName 等特征键），
        // 避免误把 vhost 的 name 当队列名。
        boolean queueLike = node.has("ownerId") || node.has("vhostName") || node.has("autoDeleteState");
        if (queueLike) {
            JsonNode name = node.get("name");
            if (name != null && name.isTextual()) {
                String value = name.asText("").trim();
                if (!value.isEmpty() && value.length() <= MAX_NAME_LENGTH
                        && !"null".equals(value.toLowerCase(Locale.ROOT))) {
                    names.add(value);
                }
            }
        }
        for (JsonNode child : node) {
            if (child.isContainerNode()) {
                collect(child, names, depth + 1);
            }
        }
    }
}

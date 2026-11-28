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
        // 业务环境 ≠ 凭据域：环境只映射到 test|prod 两个域（prod/prd→prod，其余→test），
        // 生产实例的 AK 可能只配在 test 域。若按环境选中的域未配置而另一域已配置，
        // 有界回退到已配置域（不跨域猜测两套不同凭据的场景），并记日志留痕实际用的域。
        String domain = credentialDomain(cloud, environment);
        List<String> names = queryQueues(cloud, domain, environment, region, instanceId, vhost);
        if (names == null) {
            String alternate = alternateConfiguredDomain(cloud, domain);
            if (alternate != null) {
                log.info("[AMQP-QUEUE] domain unconfigured, fallback domain={} env={} instance={}",
                        alternate, environment, instanceId);
                names = queryQueues(cloud, alternate, environment, region, instanceId, vhost);
            }
        }
        return names == null ? Collections.emptyList() : names;
    }

    /** 返回 null 表示「该域未配置」需要回退；空列表表示域已配置但确实没有队列（不触发回退）。 */
    private List<String> queryQueues(InfrastructureCloudMetadataService cloud, String domain,
                                     String environment, String region, String instanceId, String vhost) {
        try {
            java.util.Map<String, Object> args = new java.util.LinkedHashMap<String, Object>();
            args.put("region", region.trim());
            args.put("instanceId", instanceId.trim());
            args.put("virtualHost", vhost);
            args.put("environment", domain);
            args.put("limit", PAGE_LIMIT);
            args.put("offset", 0);
            java.util.Map<String, Object> out = cloud.query("aliyun", "AMQP", "queues", args);
            if (out == null) {
                return Collections.emptyList();
            }
            if ("CLOUD_API_NOT_CONFIGURED".equals(out.get("code"))) {
                return null;
            }
            if (!Boolean.TRUE.equals(out.get("available")) || out.get("code") != null) {
                log.info("[AMQP-QUEUE] cloud-api unavailable code={} env={} instance={}",
                        out.get("code"), environment, instanceId);
                return Collections.emptyList();
            }
            return extractQueueNames(out.get("result"));
        } catch (RuntimeException failure) {
            log.warn("[AMQP-QUEUE] enumeration failed env={} instance={} msg={}",
                    environment, instanceId, failure.getMessage());
            return Collections.emptyList();
        }
    }

    /** 环境 → 凭据域（与 InfrastructureCloudApiProperties.DomainHolder.forEnvironment 同口径）。 */
    private static String credentialDomain(InfrastructureCloudMetadataService cloud, String environment) {
        String env = environment == null ? "" : environment.trim().toLowerCase(Locale.ROOT);
        return ("prod".equals(env) || "prd".equals(env) || "production".equals(env)) ? "prod" : "test";
    }

    /** 仅当另一侧（test|prod）已配置且当前域确实未配置时返回它；否则 null（不回退、不猜测）。 */
    @SuppressWarnings("unchecked")
    private String alternateConfiguredDomain(InfrastructureCloudMetadataService cloud, String domain) {
        try {
            java.util.Map<String, Object> availability = cloud.availability();
            Object aliyun = availability == null ? null : availability.get("aliyun");
            if (!(aliyun instanceof java.util.Map)) {
                return null;
            }
            java.util.Map<String, Object> state = (java.util.Map<String, Object>) aliyun;
            boolean prod = "prod".equals(domain);
            String currentKey = prod ? "prodConfigured" : "testConfigured";
            String otherKey = prod ? "testConfigured" : "prodConfigured";
            boolean current = Boolean.TRUE.equals(state.get(currentKey));
            boolean other = Boolean.TRUE.equals(state.get(otherKey));
            if (current || !other) {
                return null;
            }
            return prod ? "test" : "prod";
        } catch (RuntimeException ignored) {
            return null;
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

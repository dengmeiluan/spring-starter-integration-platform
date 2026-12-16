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
    /** 官方 MaxResults 上限就是 100（传 200 回 InvalidMaxResults），故只能翻页。 */
    private static final int MAX_PAGES = 20;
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
        return listNames(environment, region, instanceId, virtualHost, "queues", "AMQP-QUEUE");
    }

    /** 交换机名单（2026-11-29）：与队列同链同分页，走官方 {@code ListExchanges}。 */
    @Override
    public List<String> listExchanges(String environment, String region, String instanceId, String virtualHost) {
        return listNames(environment, region, instanceId, virtualHost, "exchanges", "AMQP-EXCHANGE");
    }

    private List<String> listNames(String environment, String region, String instanceId,
                                   String virtualHost, String operation, String tag) {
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
        PageResult first = queryAll(cloud, domain, environment, region, instanceId, vhost, operation, tag);
        if (first == null) {
            String alternate = alternateConfiguredDomain(cloud, domain);
            if (alternate != null) {
                log.info("[{}] domain unconfigured, fallback domain={} env={} instance={}",
                        tag, alternate, environment, instanceId);
                first = queryAll(cloud, alternate, environment, region, instanceId, vhost, operation, tag);
            }
        }
        return first == null ? Collections.<String>emptyList() : first.names;
    }

    /**
     * 全量名单（有界翻页）。返回 {@code null} 仅表示「该域未配置」（需回退）；调用失败/确实无名单
     * 返回空 PageResult（不触发回退，因为不是配置问题）。
     */
    private PageResult queryAll(InfrastructureCloudMetadataService cloud, String domain,
                                String environment, String region, String instanceId, String vhost,
                                String operation, String tag) {
        // 2026-11-28 生产实证：单实例队列 >200，MaxResults 上限 100 且带 nextToken——
        // 只取首 100 会静默丢掉后段。有界翻页（100×20=2000 上限）。
        Set<String> all = new LinkedHashSet<String>();
        String nextToken = null;
        for (int page = 0; page < MAX_PAGES; page++) {
            PageResult pageResult = queryPage(
                    cloud, domain, environment, region, instanceId, vhost, operation, tag, nextToken);
            if (pageResult == null) {
                return null;
            }
            if (pageResult.unavailable) {
                return new PageResult(new ArrayList<String>(all), null, true);
            }
            all.addAll(pageResult.names);
            if (pageResult.nextToken == null || pageResult.names.size() < PAGE_LIMIT) {
                return new PageResult(new ArrayList<String>(all), null, false);
            }
            nextToken = pageResult.nextToken;
        }
        log.info("[{}] pagination capped at {} pages ({} names) env={} instance={}",
                tag, MAX_PAGES, all.size(), environment, instanceId);
        return new PageResult(new ArrayList<String>(all), null, false);
    }

    /** 单页结果；names + 下一页 token（null 表示没有下一页）+ 是否调用失败。 */
    private static final class PageResult {
        final List<String> names;
        final String nextToken;
        final boolean unavailable;

        PageResult(List<String> names, String nextToken, boolean unavailable) {
            this.names = names;
            this.nextToken = nextToken;
            this.unavailable = unavailable;
        }
    }

    /** 单页；返回 null 表示该域未配置（需回退）。 */
    private PageResult queryPage(InfrastructureCloudMetadataService cloud, String domain,
                                String environment, String region, String instanceId, String vhost,
                                String operation, String tag, String nextToken) {
        try {
            java.util.Map<String, Object> args = new java.util.LinkedHashMap<String, Object>();
            args.put("region", region.trim());
            args.put("instanceId", instanceId.trim());
            args.put("virtualHost", vhost);
            args.put("environment", domain);
            args.put("limit", PAGE_LIMIT);
            args.put("offset", 0);
            if (nextToken != null && !nextToken.isEmpty()) {
                args.put("nextToken", nextToken);
            }
            java.util.Map<String, Object> out = cloud.query("aliyun", "AMQP", operation, args);
            if (out == null) {
                return new PageResult(Collections.<String>emptyList(), null, true);
            }
            if ("CLOUD_API_NOT_CONFIGURED".equals(out.get("code"))) {
                return null;
            }
            if (!Boolean.TRUE.equals(out.get("available")) || out.get("code") != null) {
                log.info("[{}] cloud-api unavailable code={} env={} instance={}",
                        tag, out.get("code"), environment, instanceId);
                return new PageResult(Collections.<String>emptyList(), null, true);
            }
            Object result = out.get("result");
            return new PageResult(extractQueueNames(result), extractNextToken(result), false);
        } catch (RuntimeException failure) {
            log.warn("[{}] enumeration failed env={} instance={} msg={}",
                    tag, environment, instanceId, failure.getMessage());
            return new PageResult(Collections.<String>emptyList(), null, true);
        }
    }

    /** 取 data.nextToken（官方 SDK 响应结构 {@code {data:{nextToken,queues[]}}}）。 */
    String extractNextToken(Object result) {
        if (result == null) {
            return null;
        }
        JsonNode root;
        try {
            root = objectMapper.valueToTree(result);
        } catch (IllegalArgumentException failure) {
            return null;
        }
        JsonNode node = root;
        if (node.has("data")) {
            node = node.get("data");
        }
        if (node.has("nextToken")) {
            JsonNode token = node.get("nextToken");
            return token != null && token.isTextual() && !token.asText().isEmpty()
                    ? token.asText() : null;
        }
        return null;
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
        // 只在 queue/exchange 形状的对象上取 name（含 ownerId/vhostName/autoDeleteState 等特征键），
        // 避免误把 vhost 的 name 当资源名。2026-11-29：交换机额外以 exchangeType 识别
        // （ExchangeVO 的 vHostName 是大写 H，不能只靠 vhostName）。
        boolean queueLike = node.has("ownerId") || node.has("vhostName") || node.has("autoDeleteState")
                || node.has("exchangeType");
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

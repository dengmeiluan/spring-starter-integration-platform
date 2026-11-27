package io.github.dengmeiluan.infra.cloud;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 资源级「实时数据」（2026-11-27）：拿到已入库的 TOPIC / CONSUMER_GROUP 资源 → 用其坐标
 * （regionId/instanceId/环境）走厂商 OpenAPI 实时拉取位点与在线状态。
 *
 * <p>REST（资源抽屉）与 MCP（infra_resources.cloud-detail）共用本服务，保证同一份判据：
 * 云坐标取自资源目录（不是调用方口述），厂商/产品未指定时按候选表逐个试，返回 attempts 证据；
 * 无云坐标 → 结构化 CLOUD_LOCATION_NOT_FOUND，且不发起任何云调用。只读，永不含凭据。</p>
 */
@Component
public class InfrastructureResourceCloudDetailService {

    private static final List<String[]> ALL_CANDIDATES = Arrays.asList(
            new String[]{"aliyun", "ROCKETMQ5"},
            new String[]{"aliyun", "ONS"},
            new String[]{"aliyun", "ALIKAFKA"},
            new String[]{"tencent", "TROCKET"},
            new String[]{"tencent", "CKAFKA"});

    private final InfrastructureResourceLocatorService locator;
    private final InfrastructureCloudMetadataService cloud;

    public InfrastructureResourceCloudDetailService(
            ObjectProvider<InfrastructureResourceLocatorService> locatorProvider,
            ObjectProvider<InfrastructureCloudMetadataService> cloudProvider) {
        this.locator = locatorProvider.getIfAvailable();
        this.cloud = cloudProvider.getIfAvailable();
    }

    public Map<String, Object> detail(String resourceKey, String operation, String topic, String groupId,
                                      String provider, String product, String environment,
                                      InfrastructureAccessScope access) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        if (locator == null) {
            out.put("available", Boolean.FALSE);
            out.put("code", "RESOURCE_LOCATOR_NOT_ASSEMBLED");
            return out;
        }
        if (cloud == null) {
            out.put("available", Boolean.FALSE);
            out.put("code", "CLOUD_SERVICE_NOT_ASSEMBLED");
            return out;
        }
        InfrastructureResourceDetailVO detail = locator.detail(resourceKey, access);
        String resourceType = detail.getResource() == null || detail.getResource().getResourceType() == null
                ? "" : detail.getResource().getResourceType().name();
        String resourceName = detail.getResource() == null ? null : detail.getResource().getLogicalResourceName();
        InfrastructureResourceLocationVO loc = pickLocation(detail.getLocations(), environment);
        Map<String, Object> resource = new LinkedHashMap<String, Object>();
        resource.put("resourceKey", resourceKey);
        resource.put("resourceType", resourceType);
        resource.put("resourceName", resourceName);
        out.put("resource", resource);
        if (loc == null || blank(loc.getInstanceId()) || blank(loc.getRegionId())) {
            out.put("available", Boolean.FALSE);
            out.put("code", "CLOUD_LOCATION_NOT_FOUND");
            out.put("hint", "该资源没有可用的云坐标（regionId/instanceId）；直连类资源请走既有定义/元信息面板");
            return out;
        }
        String env = blank(environment) ? loc.getEnvironment() : environment;
        String op = blank(operation) || "auto".equalsIgnoreCase(operation)
                ? defaultOperation(resourceType) : operation;
        String topicName = !blank(topic) ? topic
                : (blank(loc.getPhysicalResourceName()) ? resourceName : loc.getPhysicalResourceName());
        String groupName = !blank(groupId) ? groupId
                : ("CONSUMER_GROUP".equals(resourceType) ? resourceName : null);

        Map<String, Object> location = new LinkedHashMap<String, Object>();
        location.put("regionId", loc.getRegionId());
        location.put("instanceId", loc.getInstanceId());
        location.put("instanceName", loc.getInstanceName());
        location.put("environment", env);
        out.put("location", location);
        out.put("operation", op);
        if (topicName != null) {
            out.put("topic", topicName);
        }
        if (groupName != null) {
            out.put("groupId", groupName);
        }
        if ("topic-detail".equals(op) && blank(topicName)) {
            out.put("available", Boolean.FALSE);
            out.put("code", "TOPIC_NAME_UNRESOLVED");
            return out;
        }
        if ("consumer-detail".equals(op) && blank(groupName)) {
            out.put("available", Boolean.FALSE);
            out.put("code", "GROUP_ID_UNRESOLVED");
            out.put("hint", "消费组详情需要 groupId 参数（TOPIC 面板的消费组行会显式带上）");
            return out;
        }

        List<String[]> candidates = orderedByInstance(candidates(provider, product), loc.getInstanceId());
        List<Map<String, Object>> attempts = new ArrayList<Map<String, Object>>();
        Map<String, Object> last = null;
        for (String[] candidate : candidates) {
            Map<String, Object> args = new LinkedHashMap<String, Object>();
            args.put("region", loc.getRegionId());
            args.put("instanceId", loc.getInstanceId());
            args.put("environment", env == null ? "" : env);
            args.put("limit", 20);
            args.put("offset", 0);
            if (topicName != null) {
                args.put("topic", topicName);
            }
            if (groupName != null) {
                args.put("groupId", groupName);
            }
            Map<String, Object> attempt = new LinkedHashMap<String, Object>();
            attempt.put("provider", candidate[0]);
            attempt.put("product", candidate[1]);
            long startedAt = System.currentTimeMillis();
            try {
                Map<String, Object> result = cloud.query(candidate[0], candidate[1], op, args);
                boolean errorEnvelope = hasErrorEnvelope(result);
                attempt.put("code", result.get("code") == null && errorEnvelope ? "ERROR_ENVELOPE" : result.get("code"));
                attempt.put("ms", System.currentTimeMillis() - startedAt);
                attempts.add(attempt);
                if (result.get("code") == null && !errorEnvelope) {
                    out.put("available", Boolean.TRUE);
                    out.put("provider", candidate[0]);
                    out.put("product", candidate[1]);
                    out.put("result", result);
                    out.put("attempts", attempts);
                    return out;
                }
                last = result;
            } catch (IllegalArgumentException e) {
                attempt.put("code", "INVALID_ARGUMENTS");
                attempt.put("message", e.getMessage());
                attempt.put("ms", System.currentTimeMillis() - startedAt);
                attempts.add(attempt);
            }
        }
        out.put("available", Boolean.TRUE);
        out.put("code", "CLOUD_LOCATION_PRODUCT_MISMATCH");
        out.put("hint", "所有候选产品都未取到数据；可用 provider/product 显式指定（见 attempts）");
        out.put("attempts", attempts);
        if (last != null) {
            out.put("last", last);
        }
        return out;
    }

    private static String defaultOperation(String resourceType) {
        if ("CONSUMER_GROUP".equals(resourceType)) {
            return "consumer-detail";
        }
        return "topic-detail";
    }

    private static List<String[]> candidates(String provider, String product) {
        if (!blank(provider) && !blank(product)) {
            return java.util.Collections.singletonList(new String[]{provider.toLowerCase(), product.toUpperCase()});
        }
        List<String[]> picked = new ArrayList<String[]>();
        for (String[] candidate : ALL_CANDIDATES) {
            if (!blank(provider) && !candidate[0].equalsIgnoreCase(provider)) {
                continue;
            }
            picked.add(candidate);
        }
        return picked;
    }

    /**
     * 腾讯云错误体是 {@code {"Response":{"Error":{...}}}}（无顶层 code）；阿里云 tea 错误通常带顶层 code。
     * {@code cloud.query} 把厂商原始 JSON 放在外层 {@code result} 键下，故要往下一层找。
     * 两者都算失败，避免「假成功」。
     */
    static boolean hasErrorEnvelope(Map<String, Object> result) {
        if (result == null) {
            return false;
        }
        if (envelopeHasError(result)) {
            return true;
        }
        Object nested = result.get("result");
        return nested instanceof Map && envelopeHasError((Map<?, ?>) nested);
    }

    private static boolean envelopeHasError(Map<?, ?> map) {
        Object response = map.get("Response");
        if (response instanceof Map) {
            Object error = ((Map<?, ?>) response).get("Error");
            if (error instanceof Map && !((Map<?, ?>) error).isEmpty()) {
                return true;
            }
        }
        Object error = map.get("Error");
        return error instanceof Map && !((Map<?, ?>) error).isEmpty();
    }

    /** 按实例前缀把最可能的产品排前（rmq-*→TROCKET/CKAFKA 变体、amqp-*、MQ_INST_*、alikafka_*、ckafka-*、mse-*）。 */
    private static List<String[]> orderedByInstance(List<String[]> base, String instanceId) {
        if (blank(instanceId)) {
            return base;
        }
        String id = instanceId.toLowerCase();
        String first = null;
        if (id.startsWith("ckafka-")) {
            first = "CKAFKA";
        } else if (id.startsWith("amqp-")) {
            first = "AMQP";
        } else if (id.startsWith("mq_inst_")) {
            first = "ONS";
        } else if (id.startsWith("alikafka_") || id.startsWith("alikafka-")) {
            first = "ALIKAFKA";
        } else if (id.startsWith("rmq-")) {
            first = "TROCKET";
        }
        if (first == null) {
            return base;
        }
        List<String[]> ordered = new ArrayList<String[]>();
        for (String[] candidate : base) {
            if (first.equals(candidate[1])) {
                ordered.add(candidate);
            }
        }
        for (String[] candidate : base) {
            if (!first.equals(candidate[1])) {
                ordered.add(candidate);
            }
        }
        return ordered;
    }

    private static InfrastructureResourceLocationVO pickLocation(List<InfrastructureResourceLocationVO> locations,
                                                                 String environment) {
        if (locations == null || locations.isEmpty()) {
            return null;
        }
        InfrastructureResourceLocationVO fallback = null;
        for (InfrastructureResourceLocationVO location : locations) {
            if (blank(location.getInstanceId()) || blank(location.getRegionId())) {
                continue;
            }
            if (!blank(environment) && environment.equals(location.getEnvironment())) {
                return location;
            }
            if (fallback == null) {
                fallback = location;
            }
        }
        return fallback;
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }
}

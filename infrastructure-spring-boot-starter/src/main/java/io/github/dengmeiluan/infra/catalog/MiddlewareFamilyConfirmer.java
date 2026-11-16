package io.github.dengmeiluan.infra.catalog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 2026-09-24 中间件分片族确认（topic/CG 漏合根治）：Kafka/RocketMQ 扫描器的
 * 批量出口统一调用——对 TOPIC/CONSUMER_GROUP 资源做「扫描桶内同 type+pattern+
 * logicalName ≥2 成员才归族」确认，与表侧 InfrastructureDatabaseResourceScanner 的桶门槛同构。
 * 命中者重建为分片成员（logicalResourceName/shardPattern 改写，名字与属性不动），
 * 孤例保持物理形态。名字分类走 {@link LogicalTableNameClassifier#classifyTopicName}
 * （topic 名合法字符含 '-'/'.'）；'%RETRY%'/'%DLQ%' 系统名含非法字符天然不匹配。
 * partial 批同样确认：枚举半途失败时桶缺角，但同族已见 ≥2 成员时归族仍成立。
 */
public final class MiddlewareFamilyConfirmer {

    private static final char KEY_SEPARATOR = '\u0000';
    private static final LogicalTableNameClassifier CLASSIFIER =
            new LogicalTableNameClassifier();

    private MiddlewareFamilyConfirmer() {
    }

    public static List<ScannedInfrastructureResource> confirm(
            List<ScannedInfrastructureResource> resources,
            InfrastructureResourceIdentityValidator validator) {
        Map<String, LogicalTableNameClassifier.Match> matches =
                new LinkedHashMap<>();
        Map<String, Integer> bucketSizes = new HashMap<>();
        for (ScannedInfrastructureResource resource : resources) {
            if (!isShardFamilyCandidate(resource)) {
                continue;
            }
            LogicalTableNameClassifier.Match match =
                    classifyTopic(resource.getResourceName());
            if (match == null || !match.isCandidate()) {
                continue;
            }
            matches.put(identityKey(resource), match);
            bucketSizes.merge(bucketKey(resource, match), 1, Integer::sum);
        }
        if (matches.isEmpty()) {
            return resources;
        }
        List<ScannedInfrastructureResource> confirmed =
                new ArrayList<>(resources.size());
        boolean changed = false;
        for (ScannedInfrastructureResource resource : resources) {
            LogicalTableNameClassifier.Match match =
                    matches.get(identityKey(resource));
            if (match == null
                    || bucketSizes.getOrDefault(
                            bucketKey(resource, match), 0) < 2) {
                confirmed.add(resource);
                continue;
            }
            changed = true;
            ScannedInfrastructureResource member =
                    ScannedInfrastructureResource.builder()
                            .resourceType(resource.getResourceType())
                            .resourceName(resource.getResourceName())
                            .parentPath(resource.getParentPath())
                            .logicalResourceName(match.getLogicalName())
                            .shardPattern(match.getPattern())
                            .safeAttributes(resource.getSafeAttributes())
                            .build();
            validator.validateResource(member);
            confirmed.add(member);
        }
        return changed ? confirmed : resources;
    }

    private static boolean isShardFamilyCandidate(ScannedInfrastructureResource resource) {
        return resource.getResourceType() == InfrastructureResourceType.TOPIC
                || resource.getResourceType()
                        == InfrastructureResourceType.CONSUMER_GROUP;
    }

    private static LogicalTableNameClassifier.Match classifyTopic(String name) {
        try {
            return CLASSIFIER.classifyTopicName(name);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static String identityKey(ScannedInfrastructureResource resource) {
        return resource.getResourceType().name() + KEY_SEPARATOR
                + resource.getResourceName();
    }

    private static String bucketKey(
            ScannedInfrastructureResource resource,
            LogicalTableNameClassifier.Match match) {
        return resource.getResourceType().name() + KEY_SEPARATOR
                + match.getPattern().name() + KEY_SEPARATOR
                + match.getLogicalName();
    }
}

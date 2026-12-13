package io.github.dengmeiluan.infra.core;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Read-only Kafka data-plane catalog enumeration backed by a broker admin client.
 *
 * <p>Only list-style metadata queries are exposed ({@code ListTopics}/{@code ListConsumerGroups}).
 * No produce, consume, configuration mutation or partition-management operation is available.
 * Implementations must fail closed: any authentication, authorization or timeout failure
 * yields an empty result so the catalog never records speculative rows.</p>
 */
public interface KafkaCatalogDataPlane {

    /**
     * Lists topic names from the broker admin protocol (read-only).
     *
     * @return a non-null list of topic names, or an empty list when the broker is
     *         unreachable, authentication failed or the query timed out
     */
    List<String> listTopics(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds);

    /**
     * Lists consumer group ids from the broker admin protocol (read-only).
     *
     * @return a non-null list of consumer group ids, or an empty list on failure
     */
    List<String> listConsumerGroups(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds);

    /**
     * 2026-09-01：消费组详情只读快照（describe + committed/latest offsets）。
     * 返回 KV：state / memberCount / members(摘要) / committedPartitions / lagTotal / lagMax。
     * 组不存在或调用失败时返回空 map（前端呈现留白态）。默认实现空 map（可选能力）。
     */
    default Map<String, String> describeConsumerGroupDetails(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds,
            String groupId) {
        return java.util.Collections.emptyMap();
    }

    /**
     * Describes topic partition/replication metadata via the read-only admin protocol
     * (one batched {@code DescribeTopics} call against the broker metadata cache — no
     * data-path traffic). Fail-closed like the list operations: any failure yields an
     * empty map and the catalog keeps name-level topic rows.
     *
     * @return a non-null map of topic name to partition/replica metadata, empty on failure
     */
    default Map<String, KafkaTopicMetadata> describeTopicMetadata(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        return Collections.emptyMap();
    }

    /**
     * 2026-09-04 topic 元信息面板聚合快照：describeTopics（分区路由）+ describeConfigs +
     * 双端 listOffsets（earliest/latest）+ 关联消费组扫描（活跃分配或本 topic 提交记录
     * 命中即关联，lag=latest−committed）。单个 Admin 会话内完成。
     * fail-closed：完全失败返回 {@link KafkaTopicPanelSnapshot#empty()}，
     * 子面失败只缺对应字段。默认实现空快照（可选能力）。
     */
    default KafkaTopicPanelSnapshot describeTopicPanel(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds,
            String topic,
            int maxGroups) {
        return KafkaTopicPanelSnapshot.empty();
    }

    /**
     * 2026-09-05 消费组面板聚合快照：describeConsumerGroups（状态/成员/分配）+
     * listConsumerGroupOffsets（committed）+ listOffsets（latest）求分区级 lag。
     * 单个 Admin 会话内完成；fail-closed：失败返回
     * {@link KafkaConsumerGroupPanelSnapshot#empty()}。默认实现空快照（可选能力）。
     */
    default KafkaConsumerGroupPanelSnapshot describeConsumerGroupPanel(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds,
            String groupId,
            int maxPartitions) {
        return KafkaConsumerGroupPanelSnapshot.empty();
    }

    /**
     * 1.0.5 定义区：单 topic 配置只读拉取（DescribeConfigs，无数据面流量）。
     * fail-closed 同 list 系：失败返回空 map（调用方以空定义文本呈现，不记推测行）。
     */
    default Map<String, String> describeTopicConfigs(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds,
            String topic) {
        return Collections.emptyMap();
    }

    /**
     * 2026-11-21 波10 R183 集群元信息：{@code describeCluster} 只读元数据（broker 数/
     * controller id/cluster id——与 DescribeTopics 同安全级的元数据面，无数据面流量）。
     * 返回 KV 白名单 brokerCount/controllerId/clusterId。fail-closed：失败返回空 map
     * （调用方缺对应条目，不编造）。默认实现空 map（可选能力）。
     */
    default Map<String, String> describeClusterDetails(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        return Collections.emptyMap();
    }

    /**
     * Kafka 实例面板聚合快照：单个 {@code AdminClient} 会话内并发取 cluster/topics/metadata/groups，
     * 消除原先 4 次串行新建/销毁 AdminClient 握手开销。默认实现委托既有 4 方法以兼容所有测试 stub。
     */
    default InstancePanelSnapshot describeInstancePanel(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        List<String> topics = listTopics(bootstrapServers, securityProtocol, saslMechanism,
                username, password, connectTimeoutSeconds, operationTimeoutSeconds);
        Map<String, KafkaTopicMetadata> topicMetadata = topics.isEmpty()
                ? Collections.<String, KafkaTopicMetadata>emptyMap()
                : describeTopicMetadata(bootstrapServers, securityProtocol, saslMechanism,
                        username, password, connectTimeoutSeconds, operationTimeoutSeconds);
        List<String> groups = listConsumerGroups(bootstrapServers, securityProtocol, saslMechanism,
                username, password, connectTimeoutSeconds, operationTimeoutSeconds);
        Map<String, String> cluster = describeClusterDetails(bootstrapServers, securityProtocol, saslMechanism,
                username, password, connectTimeoutSeconds, operationTimeoutSeconds);
        return new InstancePanelSnapshot(topics, topicMetadata, groups, cluster);
    }

    final class InstancePanelSnapshot {
        private final List<String> topics;
        private final Map<String, KafkaTopicMetadata> topicMetadata;
        private final List<String> groups;
        private final Map<String, String> cluster;

        public InstancePanelSnapshot(
                List<String> topics,
                Map<String, KafkaTopicMetadata> topicMetadata,
                List<String> groups,
                Map<String, String> cluster) {
            this.topics = topics == null ? Collections.<String>emptyList() : topics;
            this.topicMetadata = topicMetadata == null
                    ? Collections.<String, KafkaTopicMetadata>emptyMap() : topicMetadata;
            this.groups = groups == null ? Collections.<String>emptyList() : groups;
            this.cluster = cluster == null ? Collections.<String, String>emptyMap() : cluster;
        }

        public List<String> getTopics() {
            return topics;
        }

        public Map<String, KafkaTopicMetadata> getTopicMetadata() {
            return topicMetadata;
        }

        public List<String> getGroups() {
            return groups;
        }

        public Map<String, String> getCluster() {
            return cluster;
        }
    }
}

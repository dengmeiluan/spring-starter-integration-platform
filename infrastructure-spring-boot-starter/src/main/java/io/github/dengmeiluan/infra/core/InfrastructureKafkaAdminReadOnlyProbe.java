package io.github.dengmeiluan.infra.core;

import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.Config;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.admin.ConsumerGroupListing;
import org.apache.kafka.clients.admin.MemberDescription;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.TopicPartitionInfo;
import org.apache.kafka.common.config.SaslConfigs;
import org.apache.kafka.common.errors.AuthenticationException;
import org.apache.kafka.common.errors.AuthorizationException;
import org.apache.kafka.common.KafkaFuture;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

@Component
public class InfrastructureKafkaAdminReadOnlyProbe implements InfrastructureKafkaConnectionVerifier.Probe, KafkaCatalogDataPlane {

    @Override
    public InfrastructureKafkaConnectionVerifier.ProbeOutcome describeCluster(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        Properties config = buildConfig(bootstrapServers, securityProtocol, saslMechanism,
                username, password, connectTimeoutSeconds, operationTimeoutSeconds);
        if (config == null) {
            return InfrastructureKafkaConnectionVerifier.ProbeOutcome.AUTH_FAILED;
        }
        try (Admin admin = Admin.create(config)) {
            Collection<?> nodes = admin.describeCluster().nodes()
                    .get(operationTimeoutSeconds, TimeUnit.SECONDS);
            return nodes != null && !nodes.isEmpty()
                    ? InfrastructureKafkaConnectionVerifier.ProbeOutcome.REACHABLE
                    : InfrastructureKafkaConnectionVerifier.ProbeOutcome.UNREACHABLE;
        } catch (ExecutionException exception) {
            return failure(exception.getCause());
        } catch (AuthenticationException exception) {
            return InfrastructureKafkaConnectionVerifier.ProbeOutcome.AUTH_FAILED;
        } catch (AuthorizationException exception) {
            return InfrastructureKafkaConnectionVerifier.ProbeOutcome.PERMISSION_LIMITED;
        } catch (RuntimeException exception) {
            return failure(exception);
        } catch (Exception exception) {
            return InfrastructureKafkaConnectionVerifier.ProbeOutcome.UNREACHABLE;
        } finally {
            config.clear();
        }
    }

    @Override
    public List<String> listTopics(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        Properties config = buildConfig(bootstrapServers, securityProtocol, saslMechanism,
                username, password, connectTimeoutSeconds, operationTimeoutSeconds);
        if (config == null) {
            return Collections.emptyList();
        }
        try (Admin admin = Admin.create(config)) {
            Collection<String> names = admin.listTopics().names()
                    .get(operationTimeoutSeconds, TimeUnit.SECONDS);
            if (names == null || names.isEmpty()) {
                return Collections.emptyList();
            }
            List<String> result = new ArrayList<>(names);
            Collections.sort(result);
            return Collections.unmodifiableList(result);
        } catch (Exception exception) {
            return Collections.emptyList();
        } finally {
            config.clear();
        }
    }

    @Override
    public List<String> listConsumerGroups(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        Properties config = buildConfig(bootstrapServers, securityProtocol, saslMechanism,
                username, password, connectTimeoutSeconds, operationTimeoutSeconds);
        if (config == null) {
            return Collections.emptyList();
        }
        try (Admin admin = Admin.create(config)) {
            Collection<ConsumerGroupListing> groups = admin.listConsumerGroups().all()
                    .get(operationTimeoutSeconds, TimeUnit.SECONDS);
            if (groups == null || groups.isEmpty()) {
                return Collections.emptyList();
            }
            List<String> result = new ArrayList<>();
            for (ConsumerGroupListing group : groups) {
                if (group != null && group.groupId() != null
                        && !group.groupId().trim().isEmpty()) {
                    result.add(group.groupId());
                }
            }
            Collections.sort(result);
            return Collections.unmodifiableList(result);
        } catch (Exception exception) {
            return Collections.emptyList();
        } finally {
            config.clear();
        }
    }

    @Override
    public Map<String, String> describeTopicConfigs(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds,
            String topic) {
        Properties config = buildConfig(bootstrapServers, securityProtocol, saslMechanism,
                username, password, connectTimeoutSeconds, operationTimeoutSeconds);
        if (config == null || topic == null || topic.isEmpty()) {
            return Collections.emptyMap();
        }
        try (Admin admin = Admin.create(config)) {
            return fetchTopicConfigs(admin, operationTimeoutSeconds, topic);
        } catch (Exception exception) {
            return Collections.emptyMap();
        } finally {
            config.clear();
        }
    }

    /**
     * 2026-09-01：消费组详情只读快照。describeConsumerGroups 取 state 与成员分配，
     * committed offsets 与 latest offsets 求差算 lag（lagTotal/lagMax）。
     * 全程只读 admin 调用；组不存在/无权限/调用失败返回空 map（fail-closed 留白）。
     */
    @Override
    public Map<String, String> describeConsumerGroupDetails(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds,
            String groupId) {
        Properties config = buildConfig(bootstrapServers, securityProtocol, saslMechanism,
                username, password, connectTimeoutSeconds, operationTimeoutSeconds);
        if (config == null || groupId == null || groupId.isEmpty()) {
            return Collections.emptyMap();
        }
        try (Admin admin = Admin.create(config)) {
            ConsumerGroupDescription description = admin.describeConsumerGroups(
                    Collections.singleton(groupId)).all()
                    .get(operationTimeoutSeconds, TimeUnit.SECONDS).get(groupId);
            if (description == null) {
                return Collections.emptyMap();
            }
            Map<TopicPartition, OffsetAndMetadata> committed = admin
                    .listConsumerGroupOffsets(groupId)
                    .partitionsToOffsetAndMetadata().get(operationTimeoutSeconds, TimeUnit.SECONDS);
            if (committed == null) {
                committed = Collections.emptyMap();
            }
            Map<TopicPartition, Long> latest = new java.util.LinkedHashMap<>();
            if (!committed.isEmpty()) {
                Map<TopicPartition, OffsetSpec> specs = new java.util.LinkedHashMap<>();
                for (TopicPartition partition : committed.keySet()) {
                    specs.put(partition, OffsetSpec.latest());
                }
                admin.listOffsets(specs).all()
                        .get(operationTimeoutSeconds, TimeUnit.SECONDS)
                        .forEach((partition, result) -> latest.put(partition, result.offset()));
            }
            long lagTotal = 0;
            long lagMax = 0;
            int lagPartitions = 0;
            for (Map.Entry<TopicPartition, OffsetAndMetadata> entry : committed.entrySet()) {
                Long end = latest.get(entry.getKey());
                long lag = end == null ? 0 : end - entry.getValue().offset();
                if (lag < 0) {
                    lag = 0;
                }
                lagTotal += lag;
                lagMax = Math.max(lagMax, lag);
                lagPartitions += 1;
            }
            StringBuilder membersText = new StringBuilder();
            int memberCount = 0;
            try {
                Collection<MemberDescription> members = description.members();
                memberCount = members == null ? 0 : members.size();
                for (MemberDescription member : members) {
                    if (membersText.length() > 0) {
                        membersText.append("; ");
                    }
                    membersText.append(member.consumerId() == null ? "?" : member.consumerId());
                }
            } catch (Exception memberFailure) {
                membersText.setLength(0);
            }
            Map<String, String> result = new java.util.LinkedHashMap<>();
            result.put("state", description.state() == null ? "UNKNOWN" : description.state().toString());
            result.put("memberCount", String.valueOf(memberCount));
            if (membersText.length() > 0) {
                String text = membersText.toString();
                result.put("members", text.length() > 400 ? text.substring(0, 400) + "…" : text);
            }
            result.put("committedPartitions", String.valueOf(lagPartitions));
            result.put("lagTotal", String.valueOf(lagTotal));
            result.put("lagMax", String.valueOf(lagMax));
            return result;
        } catch (Exception exception) {
            return Collections.emptyMap();
        } finally {
            config.clear();
        }
    }

    @Override
    public Map<String, KafkaTopicMetadata> describeTopicMetadata(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        Properties config = buildConfig(bootstrapServers, securityProtocol, saslMechanism,
                username, password, connectTimeoutSeconds, operationTimeoutSeconds);
        if (config == null) {
            return Collections.emptyMap();
        }
        try (Admin admin = Admin.create(config)) {
            Collection<String> names = admin.listTopics().names()
                    .get(operationTimeoutSeconds, TimeUnit.SECONDS);
            if (names == null || names.isEmpty()) {
                return Collections.emptyMap();
            }
            Map<String, TopicDescription> descriptions = admin.describeTopics(names)
                    .allTopicNames().get(operationTimeoutSeconds, TimeUnit.SECONDS);
            if (descriptions == null || descriptions.isEmpty()) {
                return Collections.emptyMap();
            }
            Map<String, KafkaTopicMetadata> result = new LinkedHashMap<>();
            for (Map.Entry<String, TopicDescription> entry : descriptions.entrySet()) {
                TopicDescription description = entry.getValue();
                if (description == null || description.partitions() == null
                        || description.partitions().isEmpty()) {
                    continue;
                }
                TopicPartitionInfo first = description.partitions().get(0);
                int replicas = first == null || first.replicas() == null
                        ? 0 : first.replicas().size();
                result.put(entry.getKey(), new KafkaTopicMetadata(
                        description.partitions().size(), replicas));
            }
            return result;
        } catch (Exception exception) {
            return Collections.emptyMap();
        } finally {
            config.clear();
        }
    }

    /**
     * 2026-09-04 topic 面板聚合快照：单个 Admin 会话内取分区路由/配置/双端位点/关联消费组。
     * 子面独立 try/catch（路由失败不拖垮配置，消费组扫描失败不拖垮分区面）；
     * 消费组按名称序截断 {@code maxGroups} 后再过滤关联（截断标志如实上抛）。
     */
    @Override
    public KafkaTopicPanelSnapshot describeTopicPanel(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds,
            String topic,
            int maxGroups) {
        Properties config = buildConfig(bootstrapServers, securityProtocol, saslMechanism,
                username, password, connectTimeoutSeconds, operationTimeoutSeconds);
        if (config == null || topic == null || topic.isEmpty() || maxGroups <= 0) {
            return KafkaTopicPanelSnapshot.empty();
        }
        try (Admin admin = Admin.create(config)) {
            // 1. 分区路由（leader/replicas/isr；失败则位点/消费组 lag 无从发起，全降级）
            List<TopicPartitionInfo> partitionInfos = new ArrayList<>();
            try {
                TopicDescription description = admin.describeTopics(Collections.singleton(topic))
                        .allTopicNames().get(operationTimeoutSeconds, TimeUnit.SECONDS)
                        .get(topic);
                if (description != null && description.partitions() != null) {
                    partitionInfos.addAll(description.partitions());
                }
            } catch (Exception partitionFailure) {
                partitionInfos.clear();
            }
            // 2. 配置（复用同一 Admin 会话）
            Map<String, String> configs = fetchTopicConfigs(admin, operationTimeoutSeconds, topic);
            // 3. 双端位点（earliest/latest 各一批；缺端记 null 不编造）
            Map<Integer, Long> earliest = listTopicOffsets(
                    admin, operationTimeoutSeconds, topic, partitionInfos, OffsetSpec.earliest());
            Map<Integer, Long> latest = listTopicOffsets(
                    admin, operationTimeoutSeconds, topic, partitionInfos, OffsetSpec.latest());
            List<KafkaTopicPanelSnapshot.PartitionRow> partitionRows = new ArrayList<>();
            for (TopicPartitionInfo info : partitionInfos) {
                if (info == null) {
                    continue;
                }
                partitionRows.add(new KafkaTopicPanelSnapshot.PartitionRow(
                        info.partition(),
                        info.leader() == null ? -1 : (int) info.leader().id(),
                        info.replicas() == null ? 0 : info.replicas().size(),
                        info.isr() == null ? 0 : info.isr().size(),
                        earliest.get(info.partition()),
                        latest.get(info.partition())));
            }
            // 4. 关联消费组（活跃分配或本 topic 提交记录命中）
            List<KafkaTopicPanelSnapshot.GroupRow> groupRows = new ArrayList<>();
            boolean truncated = false;
            try {
                List<String> groupIds = new ArrayList<>(listConsumerGroupIds(
                        admin, operationTimeoutSeconds));
                truncated = groupIds.size() > maxGroups;
                if (truncated) {
                    groupIds = groupIds.subList(0, maxGroups);
                }
                Map<String, ConsumerGroupDescription> descriptions =
                        admin.describeConsumerGroups(groupIds).all()
                                .get(operationTimeoutSeconds, TimeUnit.SECONDS);
                for (String groupId : groupIds) {
                    KafkaTopicPanelSnapshot.GroupRow row = topicGroupRow(
                            admin, operationTimeoutSeconds, topic, latest,
                            groupId, descriptions == null ? null : descriptions.get(groupId));
                    if (row != null) {
                        groupRows.add(row);
                    }
                }
            } catch (Exception groupFailure) {
                groupRows.clear();
            }
            return new KafkaTopicPanelSnapshot(configs, partitionRows, groupRows, truncated);
        } catch (Exception exception) {
            return KafkaTopicPanelSnapshot.empty();
        } finally {
            config.clear();
        }
    }

    /**
     * 2026-09-05 消费组面板聚合快照：单个 Admin 会话内取组状态/成员分配 +
     * committed 位点 + latest 位点求分区级 lag。分区行以 committed 为锚
     * （topic 自然序），超过 {@code maxPartitions} 截断并如实上抛标志；
     * 消费实例列来自成员分配反查（组空闲时为 null）。
     */
    @Override
    public KafkaConsumerGroupPanelSnapshot describeConsumerGroupPanel(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds,
            String groupId,
            int maxPartitions) {
        Properties config = buildConfig(bootstrapServers, securityProtocol, saslMechanism,
                username, password, connectTimeoutSeconds, operationTimeoutSeconds);
        if (config == null || groupId == null || groupId.isEmpty() || maxPartitions <= 0) {
            return KafkaConsumerGroupPanelSnapshot.empty();
        }
        try (Admin admin = Admin.create(config)) {
            /*
             * 2026-11-25：两次往返**并行**发起。生产实测串行时「这个消费组在线吗/滞后多少」
             * 要 1848ms（贴 2s 软预算）：describeConsumerGroups 与 listConsumerGroupOffsets
             * 各自 RTT 叠加，而它们互不依赖（都只要 groupId）。并行后是 max(两次) 而非 sum。
             * 失败仍各自隔离成 null——一个查不到不该连坐另一个。
             */
            KafkaFuture<Map<String, ConsumerGroupDescription>> describeFuture =
                    admin.describeConsumerGroups(Collections.singleton(groupId)).all();
            KafkaFuture<Map<TopicPartition, OffsetAndMetadata>> offsetsFuture =
                    admin.listConsumerGroupOffsets(groupId).partitionsToOffsetAndMetadata();
            ConsumerGroupDescription description = null;
            try {
                description = describeFuture.get(operationTimeoutSeconds, TimeUnit.SECONDS).get(groupId);
            } catch (Exception describeFailure) {
                description = null;
            }
            Map<TopicPartition, OffsetAndMetadata> committed = null;
            try {
                committed = offsetsFuture.get(operationTimeoutSeconds, TimeUnit.SECONDS);
            } catch (Exception offsetsFailure) {
                committed = null;
            }
            if (description == null && (committed == null || committed.isEmpty())) {
                return KafkaConsumerGroupPanelSnapshot.empty();
            }
            // 分区→消费实例（活跃分配反查；组空闲/再平衡中无分配）
            Map<TopicPartition, String> assignedConsumers = new LinkedHashMap<>();
            if (description != null && description.members() != null) {
                for (MemberDescription member : description.members()) {
                    if (member == null || member.assignment() == null
                            || member.assignment().topicPartitions() == null) {
                        continue;
                    }
                    String consumerId = member.consumerId() == null
                            ? "?" : member.consumerId();
                    for (TopicPartition partition : member.assignment().topicPartitions()) {
                        assignedConsumers.put(partition, consumerId);
                    }
                }
            }
            List<Map.Entry<TopicPartition, OffsetAndMetadata>> committedEntries =
                    new ArrayList<>(committed == null
                            ? Collections.<TopicPartition, OffsetAndMetadata>emptyMap().entrySet()
                            : committed.entrySet());
            committedEntries.sort((left, right) -> {
                int byTopic = left.getKey().topic().compareTo(right.getKey().topic());
                return byTopic != 0 ? byTopic
                        : Integer.compare(left.getKey().partition(), right.getKey().partition());
            });
            boolean truncated = committedEntries.size() > maxPartitions;
            if (truncated) {
                committedEntries = committedEntries.subList(0, maxPartitions);
            }
            Map<TopicPartition, Long> latest = new LinkedHashMap<>();
            if (!committedEntries.isEmpty()) {
                Map<TopicPartition, OffsetSpec> specs = new LinkedHashMap<>();
                for (Map.Entry<TopicPartition, OffsetAndMetadata> entry : committedEntries) {
                    specs.put(entry.getKey(), OffsetSpec.latest());
                }
                try {
                    admin.listOffsets(specs).all()
                            .get(operationTimeoutSeconds, TimeUnit.SECONDS)
                            .forEach((partition, result) ->
                                    latest.put(partition, result.offset()));
                } catch (Exception latestFailure) {
                    latest.clear();
                }
            }
            List<KafkaConsumerGroupPanelSnapshot.PartitionRow> rows = new ArrayList<>();
            for (Map.Entry<TopicPartition, OffsetAndMetadata> entry : committedEntries) {
                TopicPartition partition = entry.getKey();
                Long end = latest.get(partition);
                Long lag = end == null ? null
                        : Math.max(0L, end - entry.getValue().offset());
                rows.add(new KafkaConsumerGroupPanelSnapshot.PartitionRow(
                        partition.topic(), partition.partition(),
                        entry.getValue().offset(), end, lag,
                        assignedConsumers.get(partition)));
            }
            return new KafkaConsumerGroupPanelSnapshot(
                    description == null || description.state() == null
                            ? null : description.state().toString(),
                    description == null || description.members() == null
                            ? 0 : description.members().size(),
                    rows, truncated);
        } catch (Exception exception) {
            return KafkaConsumerGroupPanelSnapshot.empty();
        } finally {
            config.clear();
        }
    }

    /**
     * 2026-11-21 波10 R183 集群元信息：describeCluster 只读元数据（broker 数/
     * controller id/cluster id），超时与 DescribeTopics 同款。与
     * {@link #describeCluster}（连接探活的 ProbeOutcome 语义）不同名——本方法
     * 返回数据面 KV 白名单。fail-closed：任何失败返回空 map。
     */
    @Override
    public Map<String, String> describeClusterDetails(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        Properties config = buildConfig(bootstrapServers, securityProtocol, saslMechanism,
                username, password, connectTimeoutSeconds, operationTimeoutSeconds);
        if (config == null) {
            return Collections.emptyMap();
        }
        try (Admin admin = Admin.create(config)) {
            // 单次 describeCluster 取三面（nodes/controllerId/clusterId 各一个 future）
            org.apache.kafka.clients.admin.DescribeClusterResult cluster =
                    admin.describeCluster();
            Collection<?> nodes = cluster.nodes()
                    .get(operationTimeoutSeconds, TimeUnit.SECONDS);
            Map<String, String> result = new LinkedHashMap<>();
            if (nodes != null) {
                result.put("brokerCount", String.valueOf(nodes.size()));
            }
            try {
                org.apache.kafka.common.Node controller = cluster.controller()
                        .get(operationTimeoutSeconds, TimeUnit.SECONDS);
                if (controller != null) {
                    result.put("controllerId", String.valueOf(controller.id()));
                }
            } catch (Exception controllerFailure) {
                // controller 面失败只缺该键（/controller 选举间隙可无 controller）
            }
            try {
                String clusterId = cluster.clusterId()
                        .get(operationTimeoutSeconds, TimeUnit.SECONDS);
                if (clusterId != null && !clusterId.isEmpty()) {
                    result.put("clusterId", clusterId);
                }
            } catch (Exception clusterIdFailure) {
                // clusterId 面失败只缺该键（旧 broker 可不支持）
            }
            return result;
        } catch (Exception exception) {
            return Collections.emptyMap();
        } finally {
            config.clear();
        }
    }

    /** 消费组是否与本 topic 关联（活跃分配或提交记录），命中返回行否则 null。 */
    private static KafkaTopicPanelSnapshot.GroupRow topicGroupRow(
            Admin admin, int operationTimeoutSeconds, String topic,
            Map<Integer, Long> latest, String groupId, ConsumerGroupDescription description) {
        try {
            Map<TopicPartition, OffsetAndMetadata> committed = admin
                    .listConsumerGroupOffsets(groupId)
                    .partitionsToOffsetAndMetadata().get(operationTimeoutSeconds, TimeUnit.SECONDS);
            long lagTotal = 0;
            int committedPartitions = 0;
            if (committed != null) {
                for (Map.Entry<TopicPartition, OffsetAndMetadata> entry : committed.entrySet()) {
                    if (!topic.equals(entry.getKey().topic())) {
                        continue;
                    }
                    committedPartitions += 1;
                    Long end = latest.get(entry.getKey().partition());
                    if (end != null) {
                        long lag = end - entry.getValue().offset();
                        if (lag > 0) {
                            lagTotal += lag;
                        }
                    }
                }
            }
            int assigned = 0;
            if (description != null && description.members() != null) {
                for (MemberDescription member : description.members()) {
                    if (member == null || member.assignment() == null
                            || member.assignment().topicPartitions() == null) {
                        continue;
                    }
                    for (TopicPartition partition : member.assignment().topicPartitions()) {
                        if (topic.equals(partition.topic())) {
                            assigned += 1;
                        }
                    }
                }
            }
            if (committedPartitions == 0 && assigned == 0) {
                return null;
            }
            return new KafkaTopicPanelSnapshot.GroupRow(
                    groupId,
                    description == null || description.state() == null
                            ? "UNKNOWN" : description.state().toString(),
                    description == null || description.members() == null
                            ? 0 : description.members().size(),
                    lagTotal, committedPartitions);
        } catch (Exception groupFailure) {
            return null;
        }
    }

    /** 单 spec 批量位点（earliest 或 latest）；失败返回空 map（分区行该端记 null）。 */
    private static Map<Integer, Long> listTopicOffsets(
            Admin admin, int operationTimeoutSeconds, String topic,
            List<TopicPartitionInfo> partitionInfos, OffsetSpec spec) {
        Map<Integer, Long> result = new LinkedHashMap<>();
        if (partitionInfos.isEmpty()) {
            return result;
        }
        Map<TopicPartition, OffsetSpec> specs = new LinkedHashMap<>();
        for (TopicPartitionInfo info : partitionInfos) {
            if (info != null) {
                specs.put(new TopicPartition(topic, info.partition()), spec);
            }
        }
        try {
            admin.listOffsets(specs).all()
                    .get(operationTimeoutSeconds, TimeUnit.SECONDS)
                    .forEach((partition, offsets) ->
                            result.put(partition.partition(), offsets.offset()));
        } catch (Exception offsetFailure) {
            result.clear();
        }
        return result;
    }

    private static List<String> listConsumerGroupIds(
            Admin admin, int operationTimeoutSeconds) throws Exception {
        Collection<ConsumerGroupListing> groups = admin.listConsumerGroups().all()
                .get(operationTimeoutSeconds, TimeUnit.SECONDS);
        List<String> result = new ArrayList<>();
        if (groups != null) {
            for (ConsumerGroupListing group : groups) {
                if (group != null && group.groupId() != null
                        && !group.groupId().trim().isEmpty()) {
                    result.add(group.groupId());
                }
            }
        }
        Collections.sort(result);
        return result;
    }

    /** 单 topic 全量配置（共享调用方 Admin 会话）；失败返回空 map。 */
    private static Map<String, String> fetchTopicConfigs(
            Admin admin, int operationTimeoutSeconds, String topic) {
        try {
            ConfigResource resource = new ConfigResource(ConfigResource.Type.TOPIC, topic);
            Map<ConfigResource, Config> described = admin.describeConfigs(
                    Collections.singleton(resource)).all()
                    .get(operationTimeoutSeconds, TimeUnit.SECONDS);
            Config entry = described == null ? null : described.get(resource);
            if (entry == null) {
                return Collections.emptyMap();
            }
            Map<String, String> result = new LinkedHashMap<>();
            for (ConfigEntry item : entry.entries()) {
                if (item != null && item.name() != null && item.value() != null) {
                    result.put(item.name(), item.value());
                }
            }
            return result;
        } catch (Exception configFailure) {
            return Collections.emptyMap();
        }
    }

    private Properties buildConfig(
            String bootstrapServers,
            String securityProtocol,
            String saslMechanism,
            String username,
            char[] password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        if (bootstrapServers == null || bootstrapServers.trim().isEmpty()) {
            return null;
        }
        Properties config = new Properties();
        config.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        config.put(AdminClientConfig.CLIENT_ID_CONFIG,
                "infra-readonly-catalog-" + System.nanoTime());
        config.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG,
                operationTimeoutSeconds * 1000);
        config.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG,
                operationTimeoutSeconds * 1000);
        config.put(AdminClientConfig.RECONNECT_BACKOFF_MAX_MS_CONFIG,
                Math.min(connectTimeoutSeconds * 1000, 1000));
        config.put(CommonClientConfigs.SECURITY_PROTOCOL_CONFIG, securityProtocol);
        if (securityProtocol != null && securityProtocol.startsWith("SASL_")) {
            if (username == null || username.trim().isEmpty()
                    || password == null || password.length == 0) {
                return null;
            }
            config.put(SaslConfigs.SASL_MECHANISM, saslMechanism);
            config.put(SaslConfigs.SASL_JAAS_CONFIG,
                    loginModule(saslMechanism) + " required username=\""
                            + escape(username) + "\" password=\""
                            + escape(new String(password)) + "\";");
        }
        return config;
    }

    private InfrastructureKafkaConnectionVerifier.ProbeOutcome failure(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof AuthenticationException) {
                return InfrastructureKafkaConnectionVerifier.ProbeOutcome.AUTH_FAILED;
            }
            if (current instanceof AuthorizationException) {
                return InfrastructureKafkaConnectionVerifier.ProbeOutcome.PERMISSION_LIMITED;
            }
            current = current.getCause();
        }
        return InfrastructureKafkaConnectionVerifier.ProbeOutcome.UNREACHABLE;
    }

    private String loginModule(String mechanism) {
        return "PLAIN".equals(mechanism)
                ? "org.apache.kafka.common.security.plain.PlainLoginModule"
                : "org.apache.kafka.common.security.scram.ScramLoginModule";
    }

    private String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}

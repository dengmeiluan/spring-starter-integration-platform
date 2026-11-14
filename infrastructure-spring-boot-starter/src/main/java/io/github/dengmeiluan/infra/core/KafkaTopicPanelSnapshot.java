package io.github.dengmeiluan.infra.core;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 2026-09-04 KAFKA topic 元信息面板只读快照：分区路由 + 双端位点 + 配置 + 关联消费组，
 * 由 {@link KafkaCatalogDataPlane#describeTopicPanel} 在单个 Admin 会话内聚合。
 *
 * <p>各字段独立降级（describeTopics 失败不拖垮 configs，消费组扫描失败不拖垮分区面），
 * 空集=该面不可得，调用方按 fail-closed 呈现，不编造占位值。
 */
public final class KafkaTopicPanelSnapshot {

    private final Map<String, String> configs;
    private final List<PartitionRow> partitions;
    private final List<GroupRow> groups;
    private final boolean groupsTruncated;

    public KafkaTopicPanelSnapshot(
            Map<String, String> configs,
            List<PartitionRow> partitions,
            List<GroupRow> groups,
            boolean groupsTruncated) {
        this.configs = configs == null
                ? Collections.emptyMap() : Collections.unmodifiableMap(configs);
        this.partitions = partitions == null
                ? Collections.emptyList() : Collections.unmodifiableList(partitions);
        this.groups = groups == null
                ? Collections.emptyList() : Collections.unmodifiableList(groups);
        this.groupsTruncated = groupsTruncated;
    }

    public static KafkaTopicPanelSnapshot empty() {
        return new KafkaTopicPanelSnapshot(null, null, null, false);
    }

    public Map<String, String> getConfigs() {
        return configs;
    }

    public List<PartitionRow> getPartitions() {
        return partitions;
    }

    public List<GroupRow> getGroups() {
        return groups;
    }

    /** 集群消费组数超过扫描上限被截断（面板需如实标注，避免「无消费组」误读）。 */
    public boolean isGroupsTruncated() {
        return groupsTruncated;
    }

    /** 单分区路由行；leader=-1 表示无 leader；位点为 null 表示该端不可得（fail-closed）。 */
    public static final class PartitionRow {
        private final int partition;
        private final int leader;
        private final int replicaCount;
        private final int isrCount;
        private final Long earliest;
        private final Long latest;

        public PartitionRow(int partition, int leader, int replicaCount, int isrCount,
                Long earliest, Long latest) {
            this.partition = partition;
            this.leader = leader;
            this.replicaCount = replicaCount;
            this.isrCount = isrCount;
            this.earliest = earliest;
            this.latest = latest;
        }

        public int getPartition() {
            return partition;
        }

        public int getLeader() {
            return leader;
        }

        public int getReplicaCount() {
            return replicaCount;
        }

        public int getIsrCount() {
            return isrCount;
        }

        public Long getEarliest() {
            return earliest;
        }

        public Long getLatest() {
            return latest;
        }
    }

    /**
     * 关联消费组行：成员分配含本 topic 分区（活跃）或在本 topic 有提交记录（历史）。
     * lagTotal 基于 latest 位点与 committed 差值，负值钳 0（与组详情口径一致）。
     */
    public static final class GroupRow {
        private final String groupId;
        private final String state;
        private final int memberCount;
        private final long lagTotal;
        private final int committedPartitions;

        public GroupRow(String groupId, String state, int memberCount,
                long lagTotal, int committedPartitions) {
            this.groupId = groupId;
            this.state = state;
            this.memberCount = memberCount;
            this.lagTotal = lagTotal;
            this.committedPartitions = committedPartitions;
        }

        public String getGroupId() {
            return groupId;
        }

        public String getState() {
            return state;
        }

        public int getMemberCount() {
            return memberCount;
        }

        public long getLagTotal() {
            return lagTotal;
        }

        public int getCommittedPartitions() {
            return committedPartitions;
        }
    }
}

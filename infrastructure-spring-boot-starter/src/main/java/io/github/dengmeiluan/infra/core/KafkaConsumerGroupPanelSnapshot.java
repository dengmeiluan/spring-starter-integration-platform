package io.github.dengmeiluan.infra.core;

import java.util.Collections;
import java.util.List;

/**
 * 2026-09-05 KAFKA 消费组元信息面板只读快照：组状态/成员（含客户端 IP/Client ID）+ 分区级堆积明细
 * （committed/latest/lag/消费实例），由 {@link KafkaCatalogDataPlane#
 * describeConsumerGroupPanel} 在单个 Admin 会话内聚合。
 *
 * <p>与 {@code describeConsumerGroupDetails}（definition 端点的 KV 汇总）互补：
 * 面板需要的是分区级行数据与在线成员明细。子面独立降级，空集=该面不可得，不编造占位值。
 */
public final class KafkaConsumerGroupPanelSnapshot {

    private final String state;
    private final int memberCount;
    private final List<PartitionRow> partitions;
    private final boolean partitionsTruncated;
    private final List<MemberRow> members;
    private final boolean memberDetailsPresent;

    public KafkaConsumerGroupPanelSnapshot(
            String state, int memberCount, List<PartitionRow> partitions,
            boolean partitionsTruncated) {
        this.state = state;
        this.memberCount = memberCount;
        this.partitions = partitions == null
                ? Collections.emptyList() : Collections.unmodifiableList(partitions);
        this.partitionsTruncated = partitionsTruncated;
        this.members = Collections.emptyList();
        this.memberDetailsPresent = false;
    }

    public KafkaConsumerGroupPanelSnapshot(
            String state, int memberCount, List<PartitionRow> partitions,
            boolean partitionsTruncated, List<MemberRow> members) {
        this.state = state;
        this.memberCount = memberCount;
        this.partitions = partitions == null
                ? Collections.emptyList() : Collections.unmodifiableList(partitions);
        this.partitionsTruncated = partitionsTruncated;
        this.members = members == null
                ? Collections.emptyList() : Collections.unmodifiableList(members);
        this.memberDetailsPresent = true;
    }

    public static KafkaConsumerGroupPanelSnapshot empty() {
        return new KafkaConsumerGroupPanelSnapshot(null, 0, null, false);
    }

    /** 组不存在或整面不可得（区别于组存在但零提交分区）。 */
    public boolean isEmpty() {
        return state == null && partitions.isEmpty() && members.isEmpty();
    }

    public String getState() {
        return state;
    }

    public int getMemberCount() {
        return memberCount;
    }

    public List<PartitionRow> getPartitions() {
        return partitions;
    }

    public List<MemberRow> getMembers() {
        return members;
    }

    /** 是否由支持在线成员详情的新版快照构造（用于兼容旧 4 参单测面板节数预期）。 */
    public boolean hasMemberDetails() {
        return memberDetailsPresent || !members.isEmpty();
    }

    /** 提交分区数超过扫描上限被截断（面板需如实标注，避免误读为全部）。 */
    public boolean isPartitionsTruncated() {
        return partitionsTruncated;
    }

    /** 在线消费成员（保留 MemberDescription.clientId 与 host 客户端 IP）。 */
    public static final class MemberRow {
        private final String clientId;
        private final String clientHost;
        private final String consumerId;
        private final int assignedPartitions;

        public MemberRow(String clientId, String clientHost, String consumerId, int assignedPartitions) {
            this.clientId = clientId;
            this.clientHost = clientHost;
            this.consumerId = consumerId;
            this.assignedPartitions = assignedPartitions;
        }

        public String getClientId() {
            return clientId;
        }

        public String getClientHost() {
            return clientHost;
        }

        public String getConsumerId() {
            return consumerId;
        }

        public int getAssignedPartitions() {
            return assignedPartitions;
        }
    }

    /**
     * 单分区堆积行：committed=null 表示该分区已分配给在线成员但尚未提交位点；
     * latest=null 表示最新位点不可得（lag 记 null 不编造）。
     * consumerId 为该分区当前被分配给的消费实例（组空闲时为 null）。
     */
    public static final class PartitionRow {
        private final String topic;
        private final int partition;
        private final Long committed;
        private final Long latest;
        private final Long lag;
        private final String consumerId;

        public PartitionRow(String topic, int partition, Long committed,
                Long latest, Long lag, String consumerId) {
            this.topic = topic;
            this.partition = partition;
            this.committed = committed;
            this.latest = latest;
            this.lag = lag;
            this.consumerId = consumerId;
        }

        public String getTopic() {
            return topic;
        }

        public int getPartition() {
            return partition;
        }

        public Long getCommitted() {
            return committed;
        }

        public Long getLatest() {
            return latest;
        }

        public Long getLag() {
            return lag;
        }

        public String getConsumerId() {
            return consumerId;
        }
    }
}

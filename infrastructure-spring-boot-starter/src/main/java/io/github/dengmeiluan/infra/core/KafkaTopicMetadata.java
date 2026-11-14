package io.github.dengmeiluan.infra.core;

/**
 * Kafka topic 的只读目录元信息（分区数/副本数），来自 AdminClient 的批量
 * DescribeTopics 调用。不可用小整数表示，避免把 broker 原生对象泄漏进目录层。
 */
public final class KafkaTopicMetadata {

    private final int partitionCount;
    private final int replicaCount;

    public KafkaTopicMetadata(int partitionCount, int replicaCount) {
        this.partitionCount = partitionCount;
        this.replicaCount = replicaCount;
    }

    public int getPartitionCount() {
        return partitionCount;
    }

    public int getReplicaCount() {
        return replicaCount;
    }
}

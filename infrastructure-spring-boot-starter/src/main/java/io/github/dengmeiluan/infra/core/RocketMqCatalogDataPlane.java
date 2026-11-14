package io.github.dengmeiluan.infra.core;

import java.util.List;

/**
 * Read-only RocketMQ name-server enumeration (topics/consumer groups).
 *
 * <p>Uses the RocketMQ admin protocol through the client tools, querying only
 * list-style metadata ({@code fetchAllTopicList}/{@code fetchAllConsumerGroupList}).
 * Implementations must fail closed: any connection, timeout or query failure yields an
 * empty result so the catalog never records speculative rows.</p>
 */
public interface RocketMqCatalogDataPlane {

    /**
     * Lists topic names from the RocketMQ name-server (read-only).
     *
     * @param namesrvAddr comma/semicolon separated name-server addresses
     * @param timeoutSeconds query timeout
     * @return non-null topic name list, empty on failure
     */
    List<String> listTopics(String namesrvAddr, int timeoutSeconds);

    /**
     * Topic 详列（2026-09-02 queueNum 回填）：每行 {@code topic} + 写队列总数
     * （跨 broker 合计，name-server 路由内存查找）。单个 topic 路由不可得时
     * 该行仅缺 {@code queueNum}，不丢行；整体失败返回空列表（fail closed）。
     */
    List<java.util.Map<String, String>> listTopicsDetailed(
            String namesrvAddr, int timeoutSeconds);

    /**
     * Lists consumer group names from the RocketMQ name-server (read-only).
     *
     * @return non-null consumer group name list, empty on failure
     */
    List<String> listConsumerGroups(String namesrvAddr, int timeoutSeconds);

    /**
     * 消费者组详列（2026-09-02 消费者元信息回填）：以 topic 维度
     * {@code queryTopicConsumeByWho} 聚合消费组全集，再逐组
     * {@code examineConsumerConnectionInfo} 取在线状态与订阅条目数。
     * 行 {@code group}/{@code state(ONLINE|OFFLINE|UNKNOWN)}/{@code subscriptionCount}；
     * 整体失败返回空列表（fail closed）。
     */
    List<java.util.Map<String, String>> listConsumerGroupsDetailed(
            String namesrvAddr, int timeoutSeconds);
}

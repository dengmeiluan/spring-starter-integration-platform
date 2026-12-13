package io.github.dengmeiluan.infra.core;

import java.util.List;

/**
 * Read-only RabbitMQ management API enumeration (queues/exchanges).
 *
 * <p>Only list-style GET endpoints of the management HTTP API are used. Implementations
 * must fail closed: any non-200 response, timeout, authentication failure or malformed
 * payload yields an empty result so the catalog never records speculative rows.</p>
 */
public interface RabbitMqCatalogDataPlane {

    /**
     * Lists queue names of the virtual host via the management API (read-only).
     *
     * @param managementBaseUri the management HTTP base, e.g. {@code http://host:15672}
     * @param virtualHost the virtual host to scope the query, may be null for the default {@code /}
     * @param username management API user
     * @param password management API password
     * @param timeoutSeconds request timeout
     * @return non-null queue name list, empty on failure
     */
    List<String> listQueues(
            String managementBaseUri,
            String virtualHost,
            String username,
            char[] password,
            int timeoutSeconds);

    /**
     * Lists exchange names of the virtual host via the management API (read-only).
     *
     * @return non-null exchange name list, empty on failure
     */
    List<String> listExchanges(
            String managementBaseUri,
            String virtualHost,
            String username,
            char[] password,
            int timeoutSeconds);

    /**
     * 2026-11-21 波8 R166 B4 元信息面板：单队列详情（read-only
     * {@code GET /api/queues/{vhost}/{name}}）。行键为白名单子集
     * （name/type/state/durable/auto_delete/exclusive/consumers/messages/
     * messages_ready/messages_unacknowledged/arguments）——不透传整个 JSON，
     * 面板口径在实现侧一次收窄。fail-closed：失败/不存在返回 null（调用方以
     * 「暂无详列数据」如实呈现，不编造）。
     *
     * @param queueName 队列名（实现方须按 RabbitMQ 命名字符集校验，防路径注入）
     * @return 白名单行，或 null（失败）
     */
    default java.util.Map<String, String> getQueueDetail(
            String managementBaseUri,
            String virtualHost,
            String username,
            char[] password,
            int timeoutSeconds,
            String queueName) {
        return null;
    }

    /**
     * 2026-11-21 波8 R166 B4 元信息面板：exchange 绑定关系（read-only
     * {@code GET /api/exchanges/{vhost}/{name}/bindings/source}——以本 exchange 为
     * source 的绑定，即「消息从这里流向哪些目的地」）。行键
     * destination/destination_type/routing_key/properties_key。fail-closed：失败返回
     * 空列表（与 listQueues 的空语义同款：绑定面缺席不炸面板，note 如实说明）。
     */
    default java.util.List<java.util.Map<String, String>> listExchangeBindings(
            String managementBaseUri,
            String virtualHost,
            String username,
            char[] password,
            int timeoutSeconds,
            String exchangeName) {
        return java.util.Collections.emptyList();
    }

    /**
     * 2026-11-21 波10 R183 RabbitMQ INSTANCE 面板：集群概览（read-only
     * {@code GET /api/overview}，集群级端点无 vhost 段）。行键为白名单收窄子集
     * （product_version/cluster_name/queue_total/messages/messages_ready/
     * messages_unacknowledged/publish_rate/deliver_get_rate——嵌套节点拍平命名，
     * 不透传整个 JSON，面板口径在实现侧一次收窄）。fail-closed：失败/响应不含
     * 任何白名单键返回 null（调用方以「暂无集群概览」如实呈现，不编造）。
     */
    default java.util.Map<String, String> getOverview(
            String managementBaseUri,
            String username,
            char[] password,
            int timeoutSeconds) {
        return null;
    }

    /** 队列详情与消费者明细一次快照（单次 GET /api/queues/{vhost}/{name} 同时提取 KV 与 consumer_details）。 */
    final class QueueDetailSnapshot {
        private final java.util.Map<String, String> detail;
        private final java.util.List<java.util.Map<String, String>> consumers;

        public QueueDetailSnapshot(
                java.util.Map<String, String> detail,
                java.util.List<java.util.Map<String, String>> consumers) {
            this.detail = detail;
            this.consumers = consumers == null
                    ? java.util.Collections.emptyList()
                    : java.util.Collections.unmodifiableList(consumers);
        }

        public java.util.Map<String, String> getDetail() {
            return detail;
        }

        public java.util.List<java.util.Map<String, String>> getConsumers() {
            return consumers;
        }
    }

    default QueueDetailSnapshot getQueueDetailSnapshot(
            String managementBaseUri,
            String virtualHost,
            String username,
            char[] password,
            int timeoutSeconds,
            String queueName) {
        return new QueueDetailSnapshot(
                getQueueDetail(managementBaseUri, virtualHost, username, password, timeoutSeconds, queueName),
                java.util.Collections.emptyList());
    }

    /** 队列入向绑定关系（read-only {@code GET /api/queues/{vhost}/{name}/bindings}）。 */
    default java.util.List<java.util.Map<String, String>> listQueueBindings(
            String managementBaseUri,
            String virtualHost,
            String username,
            char[] password,
            int timeoutSeconds,
            String queueName) {
        return java.util.Collections.emptyList();
    }
}

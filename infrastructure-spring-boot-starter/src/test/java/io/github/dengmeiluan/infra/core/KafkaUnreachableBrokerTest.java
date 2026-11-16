package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **不可达 broker 的 fail-closed 行为**（2026-11-16 从 KafkaCatalogDataPlaneTest 拆出）。
 *
 * <h3>为什么单独立类</h3>
 * 这三个用例会真的连 {@code 127.0.0.1:1} 并等 Kafka 客户端超时（连接 1s / 操作 2s + 重试），
 * 实测整个类 14.9s 里绝大部分耗在这三个上。它们和另外 10 个「参数缺失即 fail-closed」的
 * 纯内存用例混在一个测试类里，surefire 就没法把长尾摊到别的 fork 上——
 * 拆开后快用例不必排在慢用例后面等。
 *
 * <h3>断言未改</h3>
 * 方法体与拆分前逐字一致，仅类名/注释不同。
 */
class KafkaUnreachableBrokerTest {

    private final InfrastructureKafkaAdminReadOnlyProbe probe = new InfrastructureKafkaAdminReadOnlyProbe();

        @Test
        void unreachableBrokerYieldsEmptyListNotException() {
            List<String> topics = probe.listTopics(
                    "127.0.0.1:1", "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 1, 2);
            assertNotNull(topics);
            assertEquals(0, topics.size());
        }

        @Test
        void topicPanelFailsClosedOnUnreachableBroker() {
            KafkaTopicPanelSnapshot snapshot = probe.describeTopicPanel(
                    "127.0.0.1:1", "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 1, 2,
                    "orders-events", 50);
            assertNotNull(snapshot);
            assertTrue(snapshot.getPartitions().isEmpty());
            assertTrue(snapshot.getGroups().isEmpty());
        }

        @Test
        void consumerGroupPanelFailsClosedOnUnreachableBroker() {
            KafkaConsumerGroupPanelSnapshot snapshot = probe.describeConsumerGroupPanel(
                    "127.0.0.1:1", "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 1, 2,
                    "billing-svc", 100);
            assertNotNull(snapshot);
            assertTrue(snapshot.isEmpty());
            assertTrue(snapshot.getPartitions().isEmpty());
        }
}

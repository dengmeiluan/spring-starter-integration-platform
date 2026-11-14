package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KafkaCatalogDataPlaneTest {

    private final KafkaAdminReadOnlyProbe probe = new KafkaAdminReadOnlyProbe();

    @Test
    void listTopicsFailsClosedWhenBootstrapServersAreMissing() {
        List<String> topics = probe.listTopics(
                null, "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 3, 5);
        assertNotNull(topics);
        assertTrue(topics.isEmpty());
    }

    @Test
    void listTopicsFailsClosedForBlankBootstrapServers() {
        List<String> topics = probe.listTopics(
                "   ", "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 3, 5);
        assertNotNull(topics);
        assertTrue(topics.isEmpty());
    }

    @Test
    void listTopicsFailsClosedWhenSaslCredentialsAreMissing() {
        List<String> topics = probe.listTopics(
                "broker-a:9092", "SASL_PLAINTEXT", "PLAIN", null, null, 3, 5);
        assertNotNull(topics);
        assertTrue(topics.isEmpty());
    }

    @Test
    void listConsumerGroupsFailsClosedWhenBootstrapServersAreMissing() {
        List<String> groups = probe.listConsumerGroups(
                null, "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 3, 5);
        assertNotNull(groups);
        assertTrue(groups.isEmpty());
    }

    @Test
    void listConsumerGroupsFailsClosedWhenSaslCredentialsAreMissing() {
        List<String> groups = probe.listConsumerGroups(
                "broker-a:9092", "SASL_SSL", "SCRAM-SHA-256", "", new char[0], 3, 5);
        assertNotNull(groups);
        assertTrue(groups.isEmpty());
    }

    @Test
    void unreachableBrokerYieldsEmptyListNotException() {
        List<String> topics = probe.listTopics(
                "127.0.0.1:1", "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 1, 2);
        assertNotNull(topics);
        assertEquals(0, topics.size());
    }

    @Test
    void topicPanelFailsClosedWhenBootstrapServersAreMissing() {
        KafkaTopicPanelSnapshot snapshot = probe.describeTopicPanel(
                null, "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 3, 5,
                "orders-events", 50);
        assertNotNull(snapshot);
        assertTrue(snapshot.getPartitions().isEmpty());
        assertTrue(snapshot.getGroups().isEmpty());
        assertTrue(snapshot.getConfigs().isEmpty());
        assertFalse(snapshot.isGroupsTruncated());
    }

    @Test
    void topicPanelFailsClosedForBlankTopic() {
        KafkaTopicPanelSnapshot snapshot = probe.describeTopicPanel(
                "broker-a:9092", "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 3, 5,
                "  ", 50);
        assertNotNull(snapshot);
        assertTrue(snapshot.getPartitions().isEmpty());
    }

    @Test
    void topicPanelFailsClosedWhenSaslCredentialsAreMissing() {
        KafkaTopicPanelSnapshot snapshot = probe.describeTopicPanel(
                "broker-a:9092", "SASL_SSL", "SCRAM-SHA-256", "user", new char[0],
                3, 5, "orders-events", 50);
        assertNotNull(snapshot);
        assertTrue(snapshot.getPartitions().isEmpty());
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
    void consumerGroupPanelFailsClosedWhenBootstrapServersAreMissing() {
        KafkaConsumerGroupPanelSnapshot snapshot = probe.describeConsumerGroupPanel(
                null, "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 3, 5,
                "billing-svc", 100);
        assertNotNull(snapshot);
        assertTrue(snapshot.isEmpty());
        assertTrue(snapshot.getPartitions().isEmpty());
        assertFalse(snapshot.isPartitionsTruncated());
    }

    @Test
    void consumerGroupPanelFailsClosedForBlankGroupId() {
        KafkaConsumerGroupPanelSnapshot snapshot = probe.describeConsumerGroupPanel(
                "broker-a:9092", "PLAINTEXT", "PLAIN", "user", new char[]{'p'}, 3, 5,
                "  ", 100);
        assertNotNull(snapshot);
        assertTrue(snapshot.isEmpty());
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

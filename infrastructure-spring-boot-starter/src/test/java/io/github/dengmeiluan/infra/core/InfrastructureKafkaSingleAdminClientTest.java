package io.github.dengmeiluan.infra.core;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ConsumerGroupListing;
import org.apache.kafka.clients.admin.DescribeClusterResult;
import org.apache.kafka.clients.admin.DescribeTopicsResult;
import org.apache.kafka.clients.admin.ListConsumerGroupsResult;
import org.apache.kafka.clients.admin.ListTopicsResult;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartitionInfo;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructureKafkaSingleAdminClientTest {

    @Test
    void describeInstancePanelReusesSingleAdminClient() {
        InfrastructureKafkaAdminReadOnlyProbe probe = new InfrastructureKafkaAdminReadOnlyProbe();
        AtomicInteger adminCreates = new AtomicInteger(0);
        Admin admin = mock(Admin.class);

        Node broker = new Node(1, "127.0.0.1", 9092);
        DescribeClusterResult clusterResult = mock(DescribeClusterResult.class);
        when(clusterResult.nodes()).thenReturn(KafkaFuture.completedFuture(Collections.singletonList(broker)));
        when(clusterResult.controller()).thenReturn(KafkaFuture.completedFuture(broker));
        when(clusterResult.clusterId()).thenReturn(KafkaFuture.completedFuture("cluster-abc"));
        when(admin.describeCluster()).thenReturn(clusterResult);

        Set<String> topicNames = new LinkedHashSet<>(Arrays.asList("orders", "payments"));
        ListTopicsResult topicsResult = mock(ListTopicsResult.class);
        when(topicsResult.names()).thenReturn(KafkaFuture.completedFuture(topicNames));
        when(admin.listTopics()).thenReturn(topicsResult);

        Map<String, TopicDescription> descMap = new LinkedHashMap<>();
        TopicPartitionInfo p0 = new TopicPartitionInfo(0, broker, Collections.singletonList(broker),
                Collections.singletonList(broker));
        TopicPartitionInfo p1 = new TopicPartitionInfo(1, broker, Collections.singletonList(broker),
                Collections.singletonList(broker));
        descMap.put("orders", new TopicDescription("orders", false, Arrays.asList(p0, p1)));
        descMap.put("payments", new TopicDescription("payments", false, Collections.singletonList(p0)));
        DescribeTopicsResult describeTopicsResult = mock(DescribeTopicsResult.class);
        when(describeTopicsResult.allTopicNames()).thenReturn(KafkaFuture.completedFuture(descMap));
        when(admin.describeTopics(anyCollection())).thenReturn(describeTopicsResult);

        Collection<ConsumerGroupListing> groupListings =
                Collections.singletonList(new ConsumerGroupListing("order-consumer", false));
        ListConsumerGroupsResult groupsResult = mock(ListConsumerGroupsResult.class);
        when(groupsResult.all()).thenReturn(KafkaFuture.completedFuture(groupListings));
        when(admin.listConsumerGroups()).thenReturn(groupsResult);

        probe.setAdminFactory(cfg -> {
            adminCreates.incrementAndGet();
            return admin;
        });

        KafkaCatalogDataPlane.InstancePanelSnapshot snapshot = probe.describeInstancePanel(
                "127.0.0.1:9092", "PLAINTEXT", "PLAIN", null, new char[0], 3, 5);

        assertEquals(1, adminCreates.get(), "实例面板必须复用单个 AdminClient，绝不 4 次串行建连");
        assertEquals(Arrays.asList("orders", "payments"), snapshot.getTopics());
        assertEquals(2, snapshot.getTopicMetadata().get("orders").getPartitionCount());
        assertEquals(Collections.singletonList("order-consumer"), snapshot.getGroups());
        assertEquals("1", snapshot.getCluster().get("brokerCount"));
        assertEquals("cluster-abc", snapshot.getCluster().get("clusterId"));
        verify(admin).close();
    }
}

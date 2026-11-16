package io.github.dengmeiluan.infra.core;

import org.apache.rocketmq.common.protocol.body.TopicList;
import org.apache.rocketmq.tools.admin.DefaultMQAdminExt;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DefaultInfrastructureRocketMqCatalogDataPlaneTest {

    @Test
    void listTopicsFailsClosedWhenNamesrvIsMissing() {
        DefaultInfrastructureRocketMqCatalogDataPlane dataPlane = new DefaultInfrastructureRocketMqCatalogDataPlane();
        assertTrue(dataPlane.listTopics(null, 5).isEmpty());
        assertTrue(dataPlane.listTopics("   ", 5).isEmpty());
    }

    @Test
    void listTopicsParsesNamesAndFiltersInternalTopics() throws Exception {
        DefaultMQAdminExt admin = mock(DefaultMQAdminExt.class);
        TopicList topics = mock(TopicList.class);
        when(topics.getTopicList()).thenReturn(new LinkedHashSet<>(Arrays.asList(
                "orders", "payments", "%RETRY%orders", "%DLQ%orders")));
        when(admin.fetchAllTopicList()).thenReturn(topics);
        DefaultInfrastructureRocketMqCatalogDataPlane dataPlane =
                new DefaultInfrastructureRocketMqCatalogDataPlane() {
                    @Override
                    DefaultMQAdminExt newAdmin(String namesrvAddr) {
                        return admin;
                    }
                };

        assertEquals(Arrays.asList("orders", "payments"),
                dataPlane.listTopics("10.0.0.1:9876", 5));
    }

    @Test
    void listConsumerGroupsStaysClosedUntilAnEnumerationApiLands() {
        DefaultInfrastructureRocketMqCatalogDataPlane dataPlane = new DefaultInfrastructureRocketMqCatalogDataPlane();
        assertNotNull(dataPlane.listConsumerGroups("10.0.0.1:9876", 5));
        assertTrue(dataPlane.listConsumerGroups("10.0.0.1:9876", 5).isEmpty());
    }

    @Test
    void listTopicsFailsClosedOnQueryFailure() throws Exception {
        DefaultMQAdminExt admin = mock(DefaultMQAdminExt.class);
        doThrow(new RuntimeException("namesrv unreachable"))
                .when(admin).fetchAllTopicList();
        DefaultInfrastructureRocketMqCatalogDataPlane dataPlane =
                new DefaultInfrastructureRocketMqCatalogDataPlane() {
                    @Override
                    DefaultMQAdminExt newAdmin(String namesrvAddr) {
                        return admin;
                    }
                };

        assertNotNull(dataPlane.listTopics("10.0.0.1:9876", 5));
        assertTrue(dataPlane.listTopics("10.0.0.1:9876", 5).isEmpty());
    }

    @Test
    void listTopicsFailsClosedOnStartFailure() throws Exception {
        DefaultMQAdminExt admin = mock(DefaultMQAdminExt.class);
        doThrow(new RuntimeException("start failed")).when(admin).start();
        DefaultInfrastructureRocketMqCatalogDataPlane dataPlane =
                new DefaultInfrastructureRocketMqCatalogDataPlane() {
                    @Override
                    DefaultMQAdminExt newAdmin(String namesrvAddr) {
                        return admin;
                    }
                };

        assertTrue(dataPlane.listTopics("10.0.0.1:9876", 5).isEmpty());
    }
}

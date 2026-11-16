package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.tools.admin.DefaultMQAdminExt;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 面板探针连接纪律回归（2026-09-17 连接泄露专项审计 P1）：admin.start() 失败路径
 * 不经过下方业务 try/finally-shutdown，必须就地回收——否则不可达 RocketMQ 源每轮
 * 面板刷新/验证重试都累积一组孤儿 netty 事件循环线程（同 Lettuce 产线泄漏教训）。
 */
class DefaultInfrastructureRocketMqTopicPanelProbeLeakTest {

    @Test
    void collectClosesAdminWhenStartFails() throws Exception {
        DefaultMQAdminExt admin = mock(DefaultMQAdminExt.class);
        MQClientException startFailure = new MQClientException("connect to namesrv failed", null);
        doThrow(startFailure).when(admin).start();
        DefaultInfrastructureRocketMqTopicPanelProbe probe = new DefaultInfrastructureRocketMqTopicPanelProbe() {
            @Override
            DefaultMQAdminExt newAdmin(org.apache.rocketmq.remoting.RPCHook rpcHook,
                                       String firstNamesrv, String instancePrefix) {
                return admin;
            }
        };

        assertThrows(InfrastructureCatalogException.class,
                () -> probe.collect("10.0.0.1:9876", null, null, null, "orders", 20));
        verify(admin).shutdown();
    }

    @Test
    void collectGroupClosesAdminWhenStartFails() throws Exception {
        DefaultMQAdminExt admin = mock(DefaultMQAdminExt.class);
        doThrow(new RuntimeException("connect timeout"))
                .when(admin).start();
        DefaultInfrastructureRocketMqTopicPanelProbe probe = new DefaultInfrastructureRocketMqTopicPanelProbe() {
            @Override
            DefaultMQAdminExt newAdmin(org.apache.rocketmq.remoting.RPCHook rpcHook,
                                       String firstNamesrv, String instancePrefix) {
                return admin;
            }
        };

        assertThrows(InfrastructureCatalogException.class,
                () -> probe.collectGroup("10.0.0.1:9876", null, null, null, "order-group", 50));
        verify(admin).shutdown();
    }

    @Test
    void collectStartFailureMapsToSourcePartial() throws Exception {
        DefaultMQAdminExt admin = mock(DefaultMQAdminExt.class);
        doThrow(new RuntimeException("boom"))
                .when(admin).start();
        DefaultInfrastructureRocketMqTopicPanelProbe probe = new DefaultInfrastructureRocketMqTopicPanelProbe() {
            @Override
            DefaultMQAdminExt newAdmin(org.apache.rocketmq.remoting.RPCHook rpcHook,
                                       String firstNamesrv, String instancePrefix) {
                return admin;
            }
        };

        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> probe.collect("10.0.0.1:9876", null, null, null, "orders", 20));
        assertTrue(exception.getErrorCode() != null);
    }
}

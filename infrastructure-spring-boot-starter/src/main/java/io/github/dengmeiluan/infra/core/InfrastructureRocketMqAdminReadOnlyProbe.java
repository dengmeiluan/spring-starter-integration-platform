package io.github.dengmeiluan.infra.core;

import org.apache.rocketmq.acl.common.AclClientRPCHook;
import org.apache.rocketmq.acl.common.SessionCredentials;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.common.protocol.ResponseCode;
import org.apache.rocketmq.common.protocol.body.ClusterInfo;
import org.apache.rocketmq.common.protocol.route.TopicRouteData;
import org.apache.rocketmq.remoting.RPCHook;
import org.apache.rocketmq.tools.admin.DefaultMQAdminExt;
import org.springframework.stereotype.Component;

import java.util.Locale;

@Component
public class InfrastructureRocketMqAdminReadOnlyProbe implements InfrastructureRocketMqConnectionVerifier.Probe {

    /** 按 topic 路由探测时使用的系统 topic：所有 RocketMQ 部署必存在（事务半消息）。 */
    static final String ROUTE_PROBE_TOPIC = "RMQ_SYS_TRANS_HALF_TOPIC";

    @Override
    public InfrastructureRocketMqConnectionVerifier.ProbeOutcome queryCluster(
            String nameserver,
            String accessKey,
            char[] secretKey,
            char[] token,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        RPCHook rpcHook = rpcHook(accessKey, secretKey, token);
        long timeoutMillis = Math.max(
                connectTimeoutSeconds, operationTimeoutSeconds) * 1000L;
        DefaultMQAdminExt admin = rpcHook == null
                ? new DefaultMQAdminExt(timeoutMillis)
                : new DefaultMQAdminExt(rpcHook, timeoutMillis);
        admin.setNamesrvAddr(nameserver);
        admin.setInstanceName("infra-readonly-verifier-" + System.nanoTime());
        admin.setVipChannelEnabled(false);
        try {
            admin.start();
            ClusterInfo cluster = admin.examineBrokerClusterInfo();
            return cluster != null && cluster.getBrokerAddrTable() != null
                    && !cluster.getBrokerAddrTable().isEmpty()
                    ? InfrastructureRocketMqConnectionVerifier.ProbeOutcome.REACHABLE
                    : InfrastructureRocketMqConnectionVerifier.ProbeOutcome.UNREACHABLE;
        } catch (Exception clusterFailure) {
            // 2026-11-29 实测：腾讯云 TDMQ（RocketMQ 5.x）namesrv 不支持请求码 106
            // （集群信息）与 206（全部 topic），但支持 105（按 topic 查路由）。
            // 旧实现把「服务端应答 CODE:3 request type 106 not supported」也译成
            // 不可达 —— 生产 15 条 TDMQ 因此被误标「网络不可达」，而宿主 TCP 实测连通。
            // 这里回落按 topic 路由判定：服务端权威应答即证明链路可达。
            TopicRouteProbe route = probeTopicRoute(admin);
            InfrastructureRocketMqConnectionVerifier.ProbeOutcome decided =
                    RocketMqTopicRouteFallback.decide(route);
            if (decided != null) {
                return decided;
            }
            return clientFailure(clusterFailure);
        } finally {
            admin.shutdown();
        }
    }

    /** 只读按 topic 查路由；任何异常都收敛为「未应答」，绝不外抛。 */
    private TopicRouteProbe probeTopicRoute(DefaultMQAdminExt admin) {
        try {
            TopicRouteData route = admin.examineTopicRouteInfo(ROUTE_PROBE_TOPIC);
            boolean usable = route != null && route.getQueueDatas() != null
                    && !route.getQueueDatas().isEmpty();
            return TopicRouteProbe.answered(usable);
        } catch (MQClientException exception) {
            if (exception.getResponseCode() == ResponseCode.TOPIC_NOT_EXIST) {
                // 系统 topic 都不存在也说明服务端读了请求并权威答复（链路可达）。
                return TopicRouteProbe.answered(false);
            }
            return TopicRouteProbe.silent();
        } catch (Exception exception) {
            return TopicRouteProbe.silent();
        }
    }

    private RPCHook rpcHook(String accessKey, char[] secretKey, char[] token) {
        if (accessKey == null || accessKey.trim().isEmpty()
                || secretKey == null || secretKey.length == 0) {
            return null;
        }
        SessionCredentials credentials = new SessionCredentials(
                accessKey, new String(secretKey),
                token == null || token.length == 0 ? null : new String(token));
        return new AclClientRPCHook(credentials);
    }

    private InfrastructureRocketMqConnectionVerifier.ProbeOutcome clientFailure(Throwable failure) {
        Throwable current = failure;
        StringBuilder messages = new StringBuilder();
        while (current != null && messages.length() < 2048) {
            if (current instanceof MQClientException
                    && ((MQClientException) current).getResponseCode()
                    == ResponseCode.NO_PERMISSION) {
                return InfrastructureRocketMqConnectionVerifier.ProbeOutcome.PERMISSION_LIMITED;
            }
            if (current.getMessage() != null) {
                messages.append(' ').append(current.getMessage().toUpperCase(Locale.ROOT));
            }
            current = current.getCause();
        }
        String value = messages.toString();
        if (value.contains("ACCESSKEY") || value.contains("SIGNATURE")
                || value.contains("AUTHENTICATION")) {
            return InfrastructureRocketMqConnectionVerifier.ProbeOutcome.AUTH_FAILED;
        }
        return InfrastructureRocketMqConnectionVerifier.ProbeOutcome.UNREACHABLE;
    }

    /** 按 topic 路由探测的结果：服务端是否给出了权威应答，以及路由是否可用。 */
    static final class TopicRouteProbe {
        final boolean answered;
        final boolean usable;

        private TopicRouteProbe(boolean answered, boolean usable) {
            this.answered = answered;
            this.usable = usable;
        }

        static TopicRouteProbe answered(boolean usable) {
            return new TopicRouteProbe(true, usable);
        }

        static TopicRouteProbe silent() {
            return new TopicRouteProbe(false, false);
        }
    }
}

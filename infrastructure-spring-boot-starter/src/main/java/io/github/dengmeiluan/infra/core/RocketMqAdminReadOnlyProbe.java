package io.github.dengmeiluan.infra.core;

import org.apache.rocketmq.acl.common.AclClientRPCHook;
import org.apache.rocketmq.acl.common.SessionCredentials;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.common.protocol.ResponseCode;
import org.apache.rocketmq.common.protocol.body.ClusterInfo;
import org.apache.rocketmq.remoting.RPCHook;
import org.apache.rocketmq.tools.admin.DefaultMQAdminExt;
import org.springframework.stereotype.Component;

import java.util.Locale;

@Component
public class RocketMqAdminReadOnlyProbe implements RocketMqConnectionVerifier.Probe {

    @Override
    public RocketMqConnectionVerifier.ProbeOutcome queryCluster(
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
                    ? RocketMqConnectionVerifier.ProbeOutcome.REACHABLE
                    : RocketMqConnectionVerifier.ProbeOutcome.UNREACHABLE;
        } catch (MQClientException exception) {
            return clientFailure(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return RocketMqConnectionVerifier.ProbeOutcome.UNREACHABLE;
        } catch (Exception exception) {
            return clientFailure(exception);
        } finally {
            admin.shutdown();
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

    private RocketMqConnectionVerifier.ProbeOutcome clientFailure(Throwable failure) {
        Throwable current = failure;
        StringBuilder messages = new StringBuilder();
        while (current != null && messages.length() < 2048) {
            if (current instanceof MQClientException
                    && ((MQClientException) current).getResponseCode()
                    == ResponseCode.NO_PERMISSION) {
                return RocketMqConnectionVerifier.ProbeOutcome.PERMISSION_LIMITED;
            }
            if (current.getMessage() != null) {
                messages.append(' ').append(current.getMessage().toUpperCase(Locale.ROOT));
            }
            current = current.getCause();
        }
        String value = messages.toString();
        if (value.contains("ACCESSKEY") || value.contains("SIGNATURE")
                || value.contains("AUTHENTICATION")) {
            return RocketMqConnectionVerifier.ProbeOutcome.AUTH_FAILED;
        }
        return RocketMqConnectionVerifier.ProbeOutcome.UNREACHABLE;
    }
}

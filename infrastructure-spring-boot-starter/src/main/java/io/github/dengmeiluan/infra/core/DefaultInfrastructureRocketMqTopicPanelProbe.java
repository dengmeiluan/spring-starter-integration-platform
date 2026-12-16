package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import org.apache.rocketmq.acl.common.AclClientRPCHook;
import org.apache.rocketmq.acl.common.SessionCredentials;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.common.TopicConfig;
import org.apache.rocketmq.common.admin.ConsumeStats;
import org.apache.rocketmq.common.admin.OffsetWrapper;
import org.apache.rocketmq.common.protocol.body.GroupList;
import org.apache.rocketmq.common.protocol.route.QueueData;
import org.apache.rocketmq.common.protocol.route.TopicRouteData;
import org.apache.rocketmq.remoting.RPCHook;
import org.apache.rocketmq.tools.admin.DefaultMQAdminExt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * DefaultMQAdminExt 只读面板探针实现（2026-09-04）。与 InfrastructureRocketMqAdminReadOnlyProbe
 * 同纪律：ACL hook 按 AK/SK 可选拼装、实例名隔离、vipChannel 关、用完即关。
 *
 * <p>失败语义（哑剧防线，第九轮教训）：路由整体不可得必须上抛域码（触发调用方
 * 多位置 fail-over）并留痕原因；消费组查询失败只缺块、note 如实标注，不静默。
 */
@Component
public class DefaultInfrastructureRocketMqTopicPanelProbe implements RocketMqTopicPanelProbe {

    private static final Logger log =
            LoggerFactory.getLogger(DefaultInfrastructureRocketMqTopicPanelProbe.class);
    private static final int OPERATION_TIMEOUT_MILLIS = 10_000;
    static final long GROUP_STATS_DEADLINE_MS = 1750L;
    private static final ExecutorService GROUP_STATS_POOL = Executors.newFixedThreadPool(8, runnable -> {
        Thread thread = new Thread(runnable, "infra-rmq-group-stats");
        thread.setDaemon(true);
        return thread;
    });

    @Override
    public RocketMqTopicPanelProbe.TopicPanelData collect(
            String namesrvAddr, String accessKey, char[] secretKey, char[] token,
            String topic, int maxGroups) {
        InfrastructureCancelContext.checkCancelled();
        String firstNamesrv = namesrvAddr.split("[,;]")[0].trim();
        RPCHook rpcHook = rpcHook(accessKey, secretKey, token);
        final DefaultMQAdminExt admin = newAdmin(rpcHook, firstNamesrv, "infra-topic-panel-");
        try {
            admin.start();
        } catch (MQClientException exception) {
            log.warn("[RMQ-PANEL] admin start failed nameserver={} topic={} reason={}",
                    firstNamesrv, topic, exception.getMessage());
            // start 失败不经过下方 finally-shutdown，须就地回收（同 Lettuce connect
            // 失败就地 shutdown：不可达源每轮重试否则累积孤儿 netty 线程组）
            closeAdminQuietly(admin);
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        } catch (RuntimeException exception) {
            log.warn("[RMQ-PANEL] admin start failed nameserver={} topic={} reason={}",
                    firstNamesrv, topic, String.valueOf(exception.getMessage()));
            closeAdminQuietly(admin);
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        try (InfrastructureCancelContext.Scope cancelScope = InfrastructureCancelContext.register(new Runnable() {
            @Override
            public void run() {
                closeAdminQuietly(admin);
            }
        })) {
            TopicRouteData route;
            try {
                route = admin.examineTopicRouteInfo(topic);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                log.warn("[RMQ-PANEL] route interrupted nameserver={} topic={}",
                        firstNamesrv, topic);
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
            } catch (Exception exception) {
                // 路由不可得 = 源侧错误：上抛触发多位置 fail-over（不是静默空块）
                log.warn("[RMQ-PANEL] route failed nameserver={} topic={} reason={}",
                        firstNamesrv, topic, exception.getMessage());
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
            }
            List<Map<String, String>> routeRows = routeRows(route);
            Map<String, String> config = new LinkedHashMap<>();
            // examineTopicConfig 的 addr 语义是 broker 地址（GET_TOPIC_CONFIG 直发该地址），
            // 传 name server 会静默超时——从路由取首台 master（brokerAddrs key=0）
            String masterBrokerAddr = masterBrokerAddr(route);
            if (masterBrokerAddr != null) {
                try {
                    TopicConfig topicConfig =
                            admin.examineTopicConfig(masterBrokerAddr, topic);
                    if (topicConfig != null) {
                        config.put("readQueueNums", String.valueOf(topicConfig.getReadQueueNums()));
                        config.put("writeQueueNums", String.valueOf(topicConfig.getWriteQueueNums()));
                        config.put("perm", String.valueOf(topicConfig.getPerm()));
                        config.put("order", String.valueOf(topicConfig.isOrder()));
                        config.put("topicSysFlag", String.valueOf(topicConfig.getTopicSysFlag()));
                    }
                } catch (Exception exception) {
                    log.info("[RMQ-PANEL] topicConfig unavailable topic={} broker={} reason={}",
                            topic, masterBrokerAddr, exception.getMessage());
                }
            } else {
                log.info("[RMQ-PANEL] no master broker in route topic={}", topic);
            }
            return groupRows(admin, topic, maxGroups, routeRows, config);
        } catch (InfrastructureCatalogException exception) {
            throw exception;
        } finally {
            try {
                admin.shutdown();
            } catch (Exception ignored) {
                // shutdown is best-effort
            }
        }
    }

    private RocketMqTopicPanelProbe.TopicPanelData groupRows(
            final DefaultMQAdminExt admin, final String topic, int maxGroups,
            List<Map<String, String>> routeRows, Map<String, String> config) {
        List<Map<String, String>> groupRows = new ArrayList<>();
        boolean truncated = false;
        boolean failed = false;
        int total = 0;
        org.apache.rocketmq.common.protocol.body.GroupList consumeByWho;
        try {
            InfrastructureCancelContext.checkCancelled();
            consumeByWho = admin.queryTopicConsumeByWho(topic);
        } catch (Exception exception) {
            log.info("[RMQ-PANEL] consumeByWho failed topic={} reason={}",
                    topic, exception.getMessage());
            return new RocketMqTopicPanelProbe.TopicPanelData(
                    routeRows, config, groupRows, false, 0, true);
        }
        Set<String> groups = consumeByWho == null ? null : consumeByWho.getGroupList();
        if (groups != null && !groups.isEmpty()) {
            total = groups.size();
            List<String> ordered = new ArrayList<>(groups);
            Collections.sort(ordered);
            if (ordered.size() > maxGroups) {
                ordered = ordered.subList(0, maxGroups);
                truncated = true;
            }
            long deadline = Math.min(
                    System.currentTimeMillis() + GROUP_STATS_DEADLINE_MS,
                    InfrastructureCancelContext.deadlineMillis());
            List<Future<Map<String, String>>> futures = new ArrayList<>(ordered.size());
            for (final String group : ordered) {
                futures.add(GROUP_STATS_POOL.submit(InfrastructureCancelContext.wrapCallable(
                        new Callable<Map<String, String>>() {
                            @Override
                            public Map<String, String> call() {
                                InfrastructureCancelContext.checkCancelled();
                                try {
                                    ConsumeStats stats = admin.examineConsumeStats(group, topic);
                                    return groupRow(group, stats);
                                } catch (Exception exception) {
                                    // 该组对当前 topic 无有效位点（未订阅/无权限）：跳过该组不编造
                                    log.debug("[RMQ-PANEL] group stats unavailable topic={} group={} reason={}",
                                            topic, group, exception.getMessage());
                                    return null;
                                }
                            }
                        })));
            }
            try {
                for (Future<Map<String, String>> future : futures) {
                    InfrastructureCancelContext.checkCancelled();
                    long remaining = deadline - System.currentTimeMillis();
                    if (remaining <= 0L) {
                        truncated = true;
                        break;
                    }
                    try {
                        Map<String, String> row = future.get(remaining, TimeUnit.MILLISECONDS);
                        if (row != null) {
                            groupRows.add(row);
                        }
                    } catch (java.util.concurrent.TimeoutException timeout) {
                        truncated = true;
                        break;
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        truncated = true;
                        break;
                    } catch (Exception ignored) {
                        // 单个消费组统计失败不阻断其余消费组
                    }
                }
            } finally {
                for (Future<Map<String, String>> future : futures) {
                    if (!future.isDone()) {
                        future.cancel(true);
                    }
                }
            }
        }
        return new RocketMqTopicPanelProbe.TopicPanelData(
                routeRows, config, groupRows, truncated, total, failed);
    }

    private Map<String, String> groupRow(String group, ConsumeStats stats) {
        long brokerOffset = 0;
        long consumerOffset = 0;
        long lastTimestamp = -1;
        if (stats != null && stats.getOffsetTable() != null) {
            for (OffsetWrapper wrapper : stats.getOffsetTable().values()) {
                if (wrapper == null) {
                    continue;
                }
                brokerOffset += wrapper.getBrokerOffset();
                consumerOffset += wrapper.getConsumerOffset();
                lastTimestamp = Math.max(lastTimestamp, wrapper.getLastTimestamp());
            }
        }
        long lag = Math.max(0, brokerOffset - consumerOffset);
        Map<String, String> row = new LinkedHashMap<>();
        row.put("group", group);
        row.put("brokerOffset", String.valueOf(brokerOffset));
        row.put("consumerOffset", String.valueOf(consumerOffset));
        row.put("lag", String.valueOf(lag));
        row.put("lastTimestamp", lastTimestamp > 0
                ? String.valueOf(lastTimestamp) : "");
        row.put("consumeTps", stats == null
                ? "0" : String.valueOf(Math.round(stats.getConsumeTps() * 10.0) / 10.0));
        return row;
    }

    /** 路由中的首台 master broker 地址（brokerAddrs key=0L；漂移语义按 rocketmq 官方约定）。 */
    private static String masterBrokerAddr(TopicRouteData route) {
        if (route == null || route.getBrokerDatas() == null) {
            return null;
        }
        for (org.apache.rocketmq.common.protocol.route.BrokerData brokerData
                : route.getBrokerDatas()) {
            if (brokerData == null || brokerData.getBrokerAddrs() == null) {
                continue;
            }
            String master = brokerData.getBrokerAddrs().get(0L);
            if (master != null && !master.trim().isEmpty()) {
                return master;
            }
        }
        return null;
    }

    private List<Map<String, String>> routeRows(TopicRouteData route) {
        if (route == null || route.getQueueDatas() == null) {
            return Collections.emptyList();
        }
        List<Map<String, String>> rows = new ArrayList<>();
        for (QueueData queueData : route.getQueueDatas()) {
            if (queueData == null) {
                continue;
            }
            Map<String, String> row = new LinkedHashMap<>();
            row.put("broker", queueData.getBrokerName());
            row.put("readQueues", String.valueOf(queueData.getReadQueueNums()));
            row.put("writeQueues", String.valueOf(queueData.getWriteQueueNums()));
            row.put("perm", String.valueOf(queueData.getPerm()));
            rows.add(row);
        }
        return rows;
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

    /** admin 构造收敛点（测试覆盖注入点）：ACL hook 可选、实例名隔离、vipChannel 关。 */
    DefaultMQAdminExt newAdmin(RPCHook rpcHook, String firstNamesrv, String instancePrefix) {
        DefaultMQAdminExt admin = rpcHook == null
                ? new DefaultMQAdminExt(OPERATION_TIMEOUT_MILLIS)
                : new DefaultMQAdminExt(rpcHook, OPERATION_TIMEOUT_MILLIS);
        admin.setNamesrvAddr(firstNamesrv);
        admin.setInstanceName(instancePrefix + System.nanoTime());
        admin.setVipChannelEnabled(false);
        return admin;
    }

    /** start 失败路径的就地回收（shutdown is best-effort；未启动实例 shutdown 幂等无害）。 */
    private static void closeAdminQuietly(DefaultMQAdminExt admin) {
        try {
            admin.shutdown();
        } catch (Exception ignored) {
            // shutdown is best-effort
        }
    }

    @Override
    public RocketMqTopicPanelProbe.GroupPanelData collectGroup(
            String namesrvAddr, String accessKey, char[] secretKey, char[] token,
            String group, int maxQueueRows) {
        InfrastructureCancelContext.checkCancelled();
        String firstNamesrv = namesrvAddr.split("[,;]")[0].trim();
        RPCHook rpcHook = rpcHook(accessKey, secretKey, token);
        final DefaultMQAdminExt admin = newAdmin(rpcHook, firstNamesrv, "infra-group-panel-");
        try {
            admin.start();
        } catch (MQClientException | RuntimeException exception) {
            log.warn("[RMQ-GROUP-PANEL] admin start failed nameserver={} group={} reason={}",
                    firstNamesrv, group, String.valueOf(exception.getMessage()));
            closeAdminQuietly(admin);
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        try (InfrastructureCancelContext.Scope cancelScope = InfrastructureCancelContext.register(new Runnable() {
            @Override
            public void run() {
                closeAdminQuietly(admin);
            }
        })) {
            // 组粒度全量位点（topic=null 聚合全部订阅）。判据按异常形态分（本仓 rocketmq
            // 构件为公司 nexus 精简版，ResponseCode 无 CONSUME_STATS_NOT_EXIST 常量）：
            // broker 业务拒绝（组不存在/无位点/不允许查询，MQClientException|MQBrokerException
            // 携业务码）=离线组或集群策略，按缺块降级不 fail-over；但仍须调用 examineConsumerConnectionInfo，
            // 确保在线客户端 IP 永不因 consumeStats 报错而丢失！
            ConsumeStats stats;
            try {
                InfrastructureCancelContext.checkCancelled();
                stats = admin.examineConsumeStats(group, null);
            } catch (org.apache.rocketmq.client.exception.MQClientException
                    | org.apache.rocketmq.client.exception.MQBrokerException exception) {
                log.info("[RMQ-GROUP-PANEL] group stats business-denied (fetching live connections anyway) "
                                + "nameserver={} group={} reason={}",
                        firstNamesrv, group, String.valueOf(exception.getMessage()));
                List<Map<String, String>> connections = connectionRows(admin, group);
                return new RocketMqTopicPanelProbe.GroupPanelData(
                        new ArrayList<>(), connections, 0, true, false, 0, false);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                log.warn("[RMQ-GROUP-PANEL] consumeStats interrupted nameserver={} group={}",
                        firstNamesrv, group);
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
            } catch (Exception exception) {
                log.warn("[RMQ-GROUP-PANEL] consumeStats failed nameserver={} group={} reason={}",
                        firstNamesrv, group, exception.getMessage());
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
            }
            List<Map<String, String>> queueRows = queueRows(stats);
            boolean truncated = queueRows.size() > maxQueueRows;
            int total = queueRows.size();
            if (truncated) {
                queueRows = new ArrayList<>(queueRows.subList(0, maxQueueRows));
            }
            return new RocketMqTopicPanelProbe.GroupPanelData(
                    queueRows, connectionRows(admin, group),
                    stats == null ? 0 : stats.getConsumeTps(),
                    false, truncated, total, false);
        } finally {
            try {
                admin.shutdown();
            } catch (Exception ignored) {
                // shutdown is best-effort
            }
        }
    }

    /** 队列位点行：topic 自然序、同 topic 内 broker/queueId 序——展示序（堆积降序）归 provider。 */
    private List<Map<String, String>> queueRows(ConsumeStats stats) {
        if (stats == null || stats.getOffsetTable() == null
                || stats.getOffsetTable().isEmpty()) {
            return new ArrayList<>();
        }
        List<Map<String, String>> rows = new ArrayList<>();
        for (Map.Entry<org.apache.rocketmq.common.message.MessageQueue,
                org.apache.rocketmq.common.admin.OffsetWrapper> entry
                : stats.getOffsetTable().entrySet()) {
            org.apache.rocketmq.common.message.MessageQueue queue = entry.getKey();
            org.apache.rocketmq.common.admin.OffsetWrapper wrapper = entry.getValue();
            if (queue == null || wrapper == null) {
                continue;
            }
            long brokerOffset = wrapper.getBrokerOffset();
            long consumerOffset = wrapper.getConsumerOffset();
            long lag = Math.max(0, brokerOffset - consumerOffset);
            Map<String, String> row = new LinkedHashMap<>();
            row.put("topic", queue.getTopic());
            row.put("broker", queue.getBrokerName());
            row.put("queueId", String.valueOf(queue.getQueueId()));
            row.put("brokerOffset", String.valueOf(brokerOffset));
            row.put("consumerOffset", String.valueOf(consumerOffset));
            row.put("lag", String.valueOf(lag));
            row.put("lastTimestamp", wrapper.getLastTimestamp() > 0
                    ? String.valueOf(wrapper.getLastTimestamp()) : "");
            rows.add(row);
        }
        rows.sort((left, right) -> {
            int byTopic = left.get("topic").compareTo(right.get("topic"));
            if (byTopic != 0) {
                return byTopic;
            }
            int byBroker = left.get("broker").compareTo(right.get("broker"));
            if (byBroker != 0) {
                return byBroker;
            }
            return Integer.compare(Integer.parseInt(left.get("queueId")),
                    Integer.parseInt(right.get("queueId")));
        });
        return rows;
    }

    /** 在线消费实例（失败只缺块：实例面不拖垮位点面，前端如实标注）。 */
    private List<Map<String, String>> connectionRows(DefaultMQAdminExt admin, String group) {
        List<Map<String, String>> rows = new ArrayList<>();
        org.apache.rocketmq.common.protocol.body.ConsumerConnection connection;
        try {
            // 本仓精简构件的 admin 方法名（stock 为 examineConsumerConnectionList）
            connection = admin.examineConsumerConnectionInfo(group);
        } catch (Exception exception) {
            log.info("[RMQ-GROUP-PANEL] consumerConnection failed group={} reason={}",
                    group, exception.getMessage());
            return rows;
        }
        if (connection == null || connection.getConnectionSet() == null) {
            return rows;
        }
        for (org.apache.rocketmq.common.protocol.body.Connection client
                : connection.getConnectionSet()) {
            if (client == null) {
                continue;
            }
            Map<String, String> row = new LinkedHashMap<>();
            row.put("clientAddr", client.getClientAddr());
            row.put("clientId", client.getClientId());
            row.put("clientVersion", org.apache.rocketmq.common.MQVersion.getVersionDesc(
                    client.getVersion()));
            row.put("language", client.getLanguage() == null
                    ? "" : client.getLanguage().name());
            rows.add(row);
        }
        rows.sort((left, right) -> left.get("clientAddr").compareTo(right.get("clientAddr")));
        return rows;
    }
}

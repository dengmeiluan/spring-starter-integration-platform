package io.github.dengmeiluan.infra.core;

import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.common.protocol.body.TopicList;
import org.apache.rocketmq.common.protocol.route.QueueData;
import org.apache.rocketmq.common.protocol.route.TopicRouteData;
import org.apache.rocketmq.remoting.exception.RemotingException;
import org.apache.rocketmq.tools.admin.DefaultMQAdminExt;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * RocketMQ name-server read-only enumerator backed by {@link DefaultMQAdminExt}.
 *
 * <p>Only list-style admin queries are used. Every failure path returns an empty list
 * (fail closed); no topic creation, deletion or configuration mutation is exposed.</p>
 *
 * <p>Consumer-group enumeration is intentionally <strong>not fabricated</strong>: the
 * RocketMQ 4.x admin protocol exposes no name-server level "all consumer groups"
 * query ({@code getAllSubscriptionGroup} requires a broker address and
 * {@code queryTopicConsumeByWho} is per-topic), so {@link #listConsumerGroups}
 * stays closed until a RocketMQ 5.x/management console API lands.</p>
 */
@Component
public class DefaultInfrastructureRocketMqCatalogDataPlane implements RocketMqCatalogDataPlane {

    private static final AtomicLong INSTANCE_SEQUENCE = new AtomicLong();
    private static final int MAX_ITEMS = 5000;
    private static final int MAX_ITEM_LENGTH = 256;

    @Override
    public List<String> listTopics(String namesrvAddr, int timeoutSeconds) {
        if (!hasText(namesrvAddr)) {
            return Collections.emptyList();
        }
        DefaultMQAdminExt admin = newAdmin(namesrvAddr);
        try {
            admin.start();
            TopicList topics = admin.fetchAllTopicList();
            if (topics == null) {
                return Collections.emptyList();
            }
            Set<String> names = topics.getTopicList();
            if (names == null || names.isEmpty()) {
                return Collections.emptyList();
            }
            return sanitize(names);
        } catch (Exception exception) {
            return Collections.emptyList();
        } finally {
            shutdownQuietly(admin);
        }
    }

    @Override
    public List<java.util.Map<String, String>> listTopicsDetailed(
            String namesrvAddr, int timeoutSeconds) {
        if (!hasText(namesrvAddr)) {
            return Collections.emptyList();
        }
        DefaultMQAdminExt admin = newAdmin(namesrvAddr);
        try {
            admin.start();
            TopicList topics = admin.fetchAllTopicList();
            Set<String> names = topics == null ? null : topics.getTopicList();
            List<String> sanitized = names == null || names.isEmpty()
                    ? Collections.<String>emptyList() : sanitize(names);
            if (sanitized.isEmpty()) {
                return Collections.emptyList();
            }
            // 路由查询是 name-server 内存查找（无 broker IO），逐 topic 代价可接受；
            // 单 topic 路由失败只缺 queueNum 不丢行。
            List<java.util.Map<String, String>> result = new ArrayList<>();
            for (String topic : sanitized) {
                java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                row.put("topic", topic);
                Integer queueNum = writeQueueNum(admin, topic);
                if (queueNum != null) {
                    row.put("queueNum", String.valueOf(queueNum));
                }
                result.add(row);
            }
            return result;
        } catch (Exception exception) {
            return Collections.emptyList();
        } finally {
            shutdownQuietly(admin);
        }
    }

    /** topic 写队列总数（跨 broker 合计）——路由不可得时 null，行仍保留。 */
    private Integer writeQueueNum(DefaultMQAdminExt admin, String topic) {
        try {
            TopicRouteData route = admin.examineTopicRouteInfo(topic);
            if (route == null || route.getQueueDatas() == null) {
                return null;
            }
            int write = 0;
            for (QueueData queueData : route.getQueueDatas()) {
                if (queueData != null && queueData.getWriteQueueNums() > 0) {
                    write += queueData.getWriteQueueNums();
                }
            }
            return write > 0 ? write : null;
        } catch (Exception exception) {
            return null;
        }
    }

    @Override
    public List<String> listConsumerGroups(String namesrvAddr, int timeoutSeconds) {
        // No name-server level consumer-group enumeration exists on RocketMQ 4.x;
        // fail closed instead of fabricating results.
        return Collections.emptyList();
    }

    @Override
    public List<java.util.Map<String, String>> listConsumerGroupsDetailed(
            String namesrvAddr, int timeoutSeconds) {
        if (!hasText(namesrvAddr)) {
            return Collections.emptyList();
        }
        DefaultMQAdminExt admin = newAdmin(namesrvAddr);
        try {
            admin.start();
            // 4.x 无"列出全部消费组"接口：以 topic 维度 queryTopicConsumeByWho
            // 聚合出消费组全集（每 topic 一次 broker 读，单 topic 失败跳过）。
            java.util.Set<String> groups = new java.util.LinkedHashSet<>();
            TopicList topics = admin.fetchAllTopicList();
            Set<String> names = topics == null ? null : topics.getTopicList();
            if (names != null) {
                for (String topic : sanitize(names)) {
                    try {
                        org.apache.rocketmq.common.protocol.body.GroupList consumed =
                                admin.queryTopicConsumeByWho(topic);
                        if (consumed != null && consumed.getGroupList() != null) {
                            groups.addAll(consumed.getGroupList());
                        }
                    } catch (Exception ignored) {
                        // 无消费者的 topic 属常态，跳过不丢已聚合组
                    }
                }
            }
            List<java.util.Map<String, String>> result = new ArrayList<>();
            for (String group : groups) {
                if (result.size() >= MAX_ITEMS) {
                    break;
                }
                java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
                row.put("group", group);
                Integer[] online = subscriptionFootprint(admin, group);
                if (online[0] >= 0) {
                    row.put("state", online[0] > 0 ? "ONLINE" : "OFFLINE");
                    row.put("subscriptionCount", String.valueOf(online[1]));
                } else {
                    row.put("state", "UNKNOWN");
                }
                result.add(row);
            }
            return result;
        } catch (Exception exception) {
            return Collections.emptyList();
        } finally {
            shutdownQuietly(admin);
        }
    }

    /** [在线连接数, 订阅条目数]；探查失败 [-1, -1]→UNKNOWN。 */
    private Integer[] subscriptionFootprint(DefaultMQAdminExt admin, String group) {
        try {
            org.apache.rocketmq.common.protocol.body.ConsumerConnection connection =
                    admin.examineConsumerConnectionInfo(group);
            if (connection == null) {
                return new Integer[]{-1, -1};
            }
            int connections = connection.getConnectionSet() == null
                    ? 0 : connection.getConnectionSet().size();
            int subscriptions = connection.getSubscriptionTable() == null
                    ? 0 : connection.getSubscriptionTable().size();
            return new Integer[]{connections, subscriptions};
        } catch (Exception exception) {
            return new Integer[]{-1, -1};
        }
    }

    DefaultMQAdminExt newAdmin(String namesrvAddr) {
        DefaultMQAdminExt admin = new DefaultMQAdminExt();
        admin.setNamesrvAddr(namesrvAddr);
        admin.setAdminExtGroup("infra-readonly-admin");
        admin.setInstanceName("infra-readonly-" + INSTANCE_SEQUENCE.incrementAndGet());
        return admin;
    }

    private static List<String> sanitize(Set<String> names) {
        if (names.size() > MAX_ITEMS) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<>();
        for (String name : names) {
            if (name == null || name.isEmpty() || name.length() > MAX_ITEM_LENGTH) {
                continue;
            }
            // RocketMQ internal topics carry a leading '%' (RETRY/DLQ queues).
            if (name.charAt(0) == '%') {
                continue;
            }
            if (name.indexOf(' ') >= 0 || name.indexOf('\t') >= 0
                    || name.indexOf('\r') >= 0 || name.indexOf('\n') >= 0) {
                continue;
            }
            result.add(name);
        }
        Collections.sort(result);
        return Collections.unmodifiableList(result);
    }

    private static void shutdownQuietly(DefaultMQAdminExt admin) {
        try {
            admin.shutdown();
        } catch (RuntimeException ignored) {
            // shutdown is best-effort; the connection pool is released on JVM exit
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}

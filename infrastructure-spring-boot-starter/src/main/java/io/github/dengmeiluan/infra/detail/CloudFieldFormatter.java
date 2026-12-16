package io.github.dengmeiluan.infra.detail;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 云 OpenAPI 原始字段 → 控制台式中文（2026-11-30，用户反馈「面板全是 result.Response.Tps
 * 这种裸键，不直观」）。
 *
 * <p>只做展示层映射：键名翻译、枚举翻译、epoch 毫秒转本地时间、每秒/小时补单位。
 * 未登记的键保留原名原值——宁可不翻译，也不猜语义。</p>
 */
public final class CloudFieldFormatter {

    private static final DateTimeFormatter TIME = DateTimeFormatter
            .ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private static final Map<String, String> LABELS;
    private static final Map<String, String> ENUMS;

    static {
        Map<String, String> labels = new LinkedHashMap<String, String>();
        labels.put("InstanceId", "实例 ID");
        labels.put("Topic", "Topic");
        labels.put("ConsumerGroup", "消费组");
        labels.put("GroupName", "消费组");
        labels.put("ConsumerGroupName", "消费组");
        labels.put("TopicName", "Topic");
        labels.put("TopicId", "Topic ID");
        labels.put("TopicType", "消息类型");
        labels.put("QueueNum", "队列数");
        labels.put("TopicQueueNum", "队列数");
        labels.put("PartitionNum", "分区数");
        labels.put("ReplicaNum", "副本数");
        labels.put("MsgTTL", "消息保留时长");
        labels.put("Remark", "描述");
        labels.put("Note", "备注");
        labels.put("CreatedTime", "创建时间");
        labels.put("CreateTime", "创建时间");
        labels.put("LastUpdateTime", "最后更新时间");
        labels.put("SubscriptionCount", "订阅 Group 数");
        labels.put("SubscribeTopicNum", "订阅 Topic 数");
        labels.put("AutoExpireDelete", "到期自动删除");
        labels.put("AutoExpireTime", "自动过期时间");
        labels.put("IsOnline", "在线");
        labels.put("ConsumeEnable", "消费开启");
        labels.put("ConsumeMessageOrderly", "顺序消费");
        labels.put("ConsumeType", "消费方式");
        labels.put("ConsumeModel", "消费模式");
        labels.put("MessageModel", "消费模式");
        labels.put("MaxRetryTimes", "最大重试次数");
        labels.put("RetryPolicy", "重试策略");
        labels.put("DeadLetterTargetTopic", "死信 Topic");
        labels.put("SubString", "订阅规则");
        labels.put("ExpressionType", "过滤类型");
        labels.put("ConsumerLag", "堆积量");
        labels.put("ConsumerNum", "在线消费者数");
        labels.put("Tps", "TPS");
        labels.put("LiteTopic", "Lite Topic");
        labels.put("CleanUpPolicy", "清理策略");
        labels.put("Retention", "保留时长");
        labels.put("MaxMessageBytes", "最大消息字节");
        labels.put("MinInsyncReplicas", "最小同步副本");
        labels.put("SegmentMs", "段滚动时长");
        labels.put("SegmentBytes", "段字节数");
        labels.put("RetentionBytes", "保留字节");
        labels.put("LogMsgTimestampType", "时间戳类型");
        labels.put("UncleanLeaderElectionEnable", "允许非同步副本选主");
        labels.put("Status", "状态");
        labels.put("EnableWhiteList", "白名单");
        labels.put("IpWhiteListCount", "白名单 IP 数");
        labels.put("ForwardStatus", "转储开关");
        labels.put("ForwardCosBucket", "转储 COS 桶");
        labels.put("TotalTopic", "订阅 Topic 数");
        labels.put("TotalPartition", "分区总数");
        labels.put("SubscribedTopics", "订阅 Topic");
        labels.put("ConsumersNumber", "消费者数");
        labels.put("MessageHeapCount", "堆积消息数");
        labels.put("MessageRateIn", "入队速率");
        labels.put("MessageRateOut", "出队速率");
        labels.put("QueueType", "队列类型");
        labels.put("Durable", "持久化");
        labels.put("AutoDelete", "自动删除");
        labels.put("Exclusive", "独占");
        labels.put("Policy", "策略");
        labels.put("VirtualHost", "VHost");
        labels.put("Node", "节点");
        labels.put("State", "消费组状态");
        labels.put("TotalLag", "总堆积量");
        labels.put("TotalReadyCount", "待消费总量");
        labels.put("TotalInflightCount", "在途消息总量");
        labels.put("ReadyCount", "待消费");
        labels.put("InflightCount", "在途");
        labels.put("DeliveryDuration", "投递耗时（ms）");
        labels.put("LastConsumeTimestamp", "最后消费时间");
        labels.put("PartitionCount", "分区数");
        labels.put("BrokerOffset", "最新位点");
        labels.put("ConsumerOffset", "提交位点");
        labels.put("ClientId", "Client ID");
        labels.put("ClientIp", "客户端地址");
        labels.put("MemberId", "Member ID");
        labels.put("MaxSendTps", "最大发送 TPS");
        labels.put("MaxReceiveTps", "最大接收 TPS");
        labels.put("LiteTopicExpiration", "Lite Topic 过期");
        labels.put("DeliveryOrderType", "投递顺序");
        labels.put("FixedIntervalRetryTime", "重试间隔（分）");
        labels.put("RegionId", "地域");
        labels.put("RequestId", null);
        LABELS = Collections.unmodifiableMap(labels);

        Map<String, String> enums = new LinkedHashMap<String, String>();
        enums.put("FIFO", "顺序消息");
        enums.put("NORMAL", "普通消息");
        enums.put("DELAY", "延时消息");
        enums.put("TRANSACTION", "事务消息");
        enums.put("PUSH", "推送（PUSH）");
        enums.put("PULL", "拉取（PULL）");
        enums.put("CLUSTERING", "集群消费（CLUSTERING）");
        enums.put("BROADCASTING", "广播消费（BROADCASTING）");
        enums.put("RUNNING", "运行中");
        enums.put("STABLE", "稳定（Stable）");
        enums.put("DEAD", "无成员（Dead）");
        enums.put("EMPTY", "空闲（Empty）");
        enums.put("PREPARING_REBALANCE", "重平衡中（Preparing）");
        enums.put("Orderly", "顺序（Orderly）");
        enums.put("Concurrent", "并发（Concurrent）");
        enums.put("FixedRetryPolicy", "固定间隔重试");
        enums.put("true", "是");
        enums.put("false", "否");
        ENUMS = Collections.unmodifiableMap(enums);
    }

    private CloudFieldFormatter() {
    }

    /** 中文标签；null = 该键是噪声（RequestId），不展示；未登记返回原键。 */
    public static String label(String key) {
        if (key == null) {
            return null;
        }
        if (LABELS.containsKey(key)) {
            return LABELS.get(key);
        }
        int dot = key.lastIndexOf('.');
        String tail = dot >= 0 ? key.substring(dot + 1) : key;
        return LABELS.containsKey(tail) ? LABELS.get(tail) : key;
    }

    /** 枚举/布尔/时间/单位的展示值。 */
    public static String value(String key, String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
        if (ENUMS.containsKey(text)) {
            return ENUMS.get(text);
        }
        String tail = key == null ? "" : key.substring(key.lastIndexOf('.') + 1);
        if (isEpochMillis(tail, text)) {
            return TIME.format(Instant.ofEpochMilli(Long.parseLong(text)));
        }
        if ("MsgTTL".equals(tail) && text.matches("[0-9]+")) {
            return text + " 小时";
        }
        return text;
    }

    private static boolean isEpochMillis(String key, String text) {
        if (!(key.endsWith("Time") || key.endsWith("Timestamp") || key.endsWith("Created"))
                || !text.matches("[0-9]{12,}")) {
            return false;
        }
        long value = Long.parseLong(text);
        // 0 / -1 是「未发生」哨兵（TROCKET LastUpdateTime=-1），不当时间展示。
        return value > 0;
    }
}

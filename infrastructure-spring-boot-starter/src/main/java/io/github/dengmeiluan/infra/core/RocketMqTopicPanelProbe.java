package io.github.dengmeiluan.infra.core;

import lombok.Value;

import java.util.List;
import java.util.Map;

/**
 * RocketMQ topic 面板数据探针（2026-09-04 元信息产品化）。
 *
 * <p>与 {@link InfrastructureRocketMqAdminReadOnlyProbe} 同纪律：DefaultMQAdminExt 只读调用
 * （路由/配置/消费位点），ACL hook 按 AK/SK 可选拼装、实例名隔离、用完即关。
 * seam 化是为了面板 provider 可单测（admin 客户端为 concrete 类，无法 stub）。
 */
public interface RocketMqTopicPanelProbe {

    /**
     * 采集 topic 路由/配置/关联消费组堆积。
     *
     * @param namesrvAddr name server 地址（多地址逗号分隔，取首个，与 topicConfigs 同判）
     * @param accessKey   ACL AK（可空；空则不带 hook，与验证器同源取法）
     * @param secretKey   ACL SK（与 accessKey 成对；调用方负责用后清零）
     * @param token       ACL token（可空）
     * @param topic       topic 名
     * @param maxGroups   消费组行数上限（防大集群长尾拖垮请求）
     * @throws InfrastructureCatalogException 路由整体不可得（name server 不可达/topic 不存在）
     *         ——交给调用方 fail-over 换下一个位置；「路由可得但消费组查询失败」不算源侧
     *         错误，按缺块降级（见 TopicPanelData.groupsFailed）。
     */
    TopicPanelData collect(
            String namesrvAddr, String accessKey, char[] secretKey, char[] token,
            String topic, int maxGroups);

    /**
     * 采集消费组组粒度面板数据（2026-09-05 第二十九轮）：组全量位点
     * （examineConsumeStats(group,null)）+ 在线消费实例
     * （examineConsumerConnectionList）。
     *
     * @throws InfrastructureCatalogException 组位点整体不可得（name server 不可达/
     *         集群拒绝查询）——交给调用方 fail-over；组不存在/无位点
     *         （CONSUME_STATS_NOT_EXIST）不算错误，按离线组缺块降级（见
     *         GroupPanelData.statsNotExist）；实例查询失败只缺块降级。
     */
    GroupPanelData collectGroup(
            String namesrvAddr, String accessKey, char[] secretKey, char[] token,
            String group, int maxQueueRows);

    /** 采集结果：三块原始行，面板 provider 负责格式化（口径单一炮位在 provider）。 */
    @Value
    class TopicPanelData {
        /** 路由行：broker/readQueues/writeQueues/perm。 */
        List<Map<String, String>> routeRows;
        /** topic 配置 KV（order/topicSysFlag 等，键已定）。 */
        Map<String, String> config;
        /** 消费组行：group/brokerOffset/consumerOffset/lag/lastTimestamp/consumeTps。 */
        List<Map<String, String>> groupRows;
        /** 消费组是否被截断（真实总数 > maxGroups）。 */
        boolean groupsTruncated;
        /** 截断前的真实消费组数（未截断时与 groupRows.size() 相等）。 */
        int totalGroups;
        /** 消费组关联查询失败（路由正常）：true 时前端标注「消费组查询不可用」。 */
        boolean groupsFailed;
    }

    /** 消费组面板采集结果（行键已定，格式化炮位在 provider）。 */
    @Value
    class GroupPanelData {
        /** 队列位点行：topic/broker/queueId/brokerOffset/consumerOffset/lag/lastTimestamp。 */
        List<Map<String, String>> queueRows;
        /** 在线消费实例行：clientAddr/clientId/clientVersion/language。 */
        List<Map<String, String>> connectionRows;
        /** 组聚合消费 TPS（examineConsumeStats 直出）。 */
        double consumeTps;
        /** 组不存在或全集群无位点（CONSUME_STATS_NOT_EXIST）——离线组的正常形态。 */
        boolean statsNotExist;
        /** 队列行是否被截断（真实队列数 > maxQueueRows）。 */
        boolean truncated;
        /** 截断前的真实队列行数（未截断时与 queueRows.size() 相等）。 */
        int totalQueues;
        /** 在线实例查询失败：true 时前端标注「实例查询不可用」，不拖垮位点面。 */
        boolean connectionsFailed;
    }
}

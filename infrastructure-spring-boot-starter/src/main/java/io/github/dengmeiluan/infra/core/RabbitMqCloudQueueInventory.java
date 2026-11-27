package io.github.dengmeiluan.infra.core;

import java.util.List;

/**
 * 云侧 RabbitMQ（当前为腾讯云 TDMQ RabbitMQ Serverless）只读名单枚举（2026-11-28）。
 *
 * <p>存在理由：TDMQ 实例的连接串是 {@code amqp-*.amqp.tencenttdmq.com}，**没有**标准
 * RabbitMQ management HTTP API（15672），因此 {@link RabbitMqCatalogDataPlane} 那一路
 * 在它上面永远为空——实测目录里 QUEUE=0 就是这么来的。云厂商自己的 OpenAPI
 * （DescribeRabbitMQServerlessQueues）能列出队列名，用它把行列进目录，实时位点再走
 * {@code infra_resources.cloud-detail}。</p>
 *
 * <p>契约：只读、有界、fail-closed——任何失败/未配置返回空列表，绝不编造行；
 * 实现不得回显任何密钥。</p>
 */
public interface RabbitMqCloudQueueInventory {

    /**
     * 列出云 RabbitMQ 实例在某虚拟主机下的队列名。
     *
     * @param environment 环境（决定云凭据域）
     * @param region      地域
     * @param instanceId  云实例 id（amqp-* / rmq-* 形态）
     * @param virtualHost 虚拟主机（可为空 = 云侧默认）
     * @return 非空队列名列表；失败/未配置返回空列表
     */
    List<String> listQueues(String environment, String region, String instanceId, String virtualHost);
}

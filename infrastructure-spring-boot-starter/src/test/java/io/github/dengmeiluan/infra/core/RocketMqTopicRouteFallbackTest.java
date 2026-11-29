package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.core.InfrastructureRocketMqConnectionVerifier.ProbeOutcome;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * RocketMQ 按 topic 路由回落判定门禁（2026-11-29）。
 *
 * <p>锁住一件事：**服务端已权威应答（含明确回 TOPIC_NOT_EXIST）不能再译成不可达**。
 * 生产根因实录：腾讯云 TDMQ 对集群信息（106）/全部 topic（206）回
 * {@code CODE:3 request type ... not supported}，旧实现直接判定「网络不可达」，
 * 把 15 条实际 TCP 连通的 TDMQ 连接误标；本条门禁防止这个回归。
 *
 * <p>同时锁住反向：按 topic 探测**没有**应答（静默）时必须返回 null，
 * 交回原异常分类——否则连接超时的真不可达会被误判为可达。
 */
class RocketMqTopicRouteFallbackTest {

    @Test
    void authoritativeAnswerMeansReachable() {
        assertEquals(ProbeOutcome.REACHABLE,
                RocketMqTopicRouteFallback.decide(
                        InfrastructureRocketMqAdminReadOnlyProbe.TopicRouteProbe.answered(true)),
                "拿到路由即证明链路可达，不能因为集群信息接口不支持就判不可达");
    }

    @Test
    void topicNotExistIsStillAnAuthoritativeAnswer() {
        assertEquals(ProbeOutcome.REACHABLE,
                RocketMqTopicRouteFallback.decide(
                        InfrastructureRocketMqAdminReadOnlyProbe.TopicRouteProbe.answered(false)),
                "服务端明确回 TOPIC_NOT_EXIST 也是读了请求并权威答复，链路可达");
    }

    @Test
    void silentProbeDefersToOriginalClassification() {
        // 负控：没有应答（连接超时/拒绝）绝不能在这里被当成可达，
        // 必须返回 null 交回原异常分类（最终可落 UNREACHABLE）。
        assertNull(RocketMqTopicRouteFallback.decide(
                        InfrastructureRocketMqAdminReadOnlyProbe.TopicRouteProbe.silent()),
                "无应答时不得判定可达");
        assertNull(RocketMqTopicRouteFallback.decide(null),
                "空结果不得判定可达");
    }
}

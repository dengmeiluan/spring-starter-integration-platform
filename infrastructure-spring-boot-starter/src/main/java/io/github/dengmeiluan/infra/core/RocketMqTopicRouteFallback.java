package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.core.InfrastructureRocketMqConnectionVerifier.ProbeOutcome;

/**
 * RocketMQ 集群信息（请求码 106）不可用时，按 topic 路由探测结果的判定（2026-11-29）。
 *
 * <p>背景：腾讯云 TDMQ（RocketMQ 5.x）namesrv 对 106（集群信息）与 206（全部 topic）
 * 均回 {@code CODE:3 request type ... not supported}，但 105（按 topic 查路由）正常工作。
 * 旧探针把「服务端已应答但不支持该请求码」一并译成不可达——生产 15 条因此被误标
 * 「网络不可达」，而它们在宿主上 TCP 实测连通、资源扫描也产出过资源。
 *
 * <p>判据：服务端对按 topic 路由请求给出了**权威应答**（拿到路由，或明确回
 * TOPIC_NOT_EXIST）即证明链路可达——这与「连不上」是两回事。只有真正没有应答
 * （连接超时/拒绝/未知主机）才交回原异常分类，才可能落到不可达。
 *
 * <p>本类只做纯判定，不含 IO，便于单测与负控。
 */
final class RocketMqTopicRouteFallback {

    private RocketMqTopicRouteFallback() {
    }

    /**
     * @return 判定结果；{@code null} 表示按 topic 探测也未获得应答，交由原异常分类处理。
     */
    static ProbeOutcome decide(InfrastructureRocketMqAdminReadOnlyProbe.TopicRouteProbe route) {
        if (route == null || !route.answered) {
            return null;
        }
        return ProbeOutcome.REACHABLE;
    }
}

package io.github.dengmeiluan.infra.configcenter;

import lombok.Value;

/**
 * 配置回滚结果（2026-11-22 一键回滚）。与 {@link InfrastructureConfigPublishResult}
 * 同信封风格：坐标三件 + md5 + 服务端时刻，另带回滚源 {@code nid}——事后对账
 * 「这次回滚落到哪个历史版本」的第一手事实（与审计行的 ROLLBACK_FROM_nid 溯源码同源）。
 *
 * <p>{@code md5} 是<b>回滚后内容</b>（历史版本 nid 的原文）的 MD5 十六进制小写——
 * 编辑器下一次保存应把它当作新的 baseMd5（与 GET /config 的 ETag 头同算法，可直接互换）。
 */
@Value
public class InfrastructureConfigRollbackResult {

    String namespaceId;
    String group;
    String dataId;
    /** 回滚到的历史版本 id（回滚动作的源事实）。 */
    long nid;
    /** 回滚后内容（历史版本原文）的 MD5（hex 小写）；下一次发布的 baseMd5。 */
    String md5;
    /** 回滚落地的时刻（epoch 毫秒，服务端时钟）。 */
    long rolledBackAtEpochMs;
}

package io.github.dengmeiluan.infra.configcenter;

import lombok.Value;

/**
 * 配置删除结果（2026-11-21 波10 DELETE 链）。与 {@link InfrastructureConfigPublishResult}
 * 同信封风格：坐标三件 + md5 + 服务端时刻。
 *
 * <p>{@code deletedMd5} 是<b>被删内容</b>（删除时刻远端原文）的 MD5 十六进制小写——
 * 事后对账「删掉的是哪个版本」的第一手事实（与 Nacos /history 的版本 md5 可互查）；
 * 回滚恢复时也可据此从 history 定位该版本原文。
 */
@Value
public class InfrastructureConfigDeleteResult {

    String namespaceId;
    String group;
    String dataId;
    /** 被删内容的 MD5（hex 小写）；无锁删除（expectedMd5 空）时同样是删除前远端原文的 MD5。 */
    String deletedMd5;
    /** 删除落地的时刻（epoch 毫秒，服务端时钟）。 */
    long deletedAtEpochMs;
}

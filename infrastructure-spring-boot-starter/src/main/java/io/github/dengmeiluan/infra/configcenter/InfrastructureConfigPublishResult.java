package io.github.dengmeiluan.infra.configcenter;

import lombok.Value;

/**
 * 配置发布结果（2026-11-21 配置写路径）。
 *
 * <p>{@code md5} 是**发布后内容**（请求里的 content）的 MD5 十六进制小写——编辑器下一次
 * 保存应把它当作新的 baseMd5（无需再拉一次原文取码）。与 GET /config 的 ETag 头同算
 * 法（UTF-8 字节的 MD5），两值可直接互换。
 */
@Value
public class InfrastructureConfigPublishResult {

    String namespaceId;
    String group;
    String dataId;
    /** 发布后内容的 MD5（hex 小写）；下一次发布的 baseMd5。 */
    String md5;
    /** 发布落地的时刻（epoch 毫秒，服务端时钟）。 */
    long publishedAtEpochMs;
}

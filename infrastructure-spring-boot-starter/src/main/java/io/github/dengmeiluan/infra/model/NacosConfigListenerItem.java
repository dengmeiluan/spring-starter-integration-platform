package io.github.dengmeiluan.infra.model;

import lombok.Value;

/**
 * Nacos 配置监听者的一条记录（2026-11-20）：某个客户端实例当前正在监听某份配置。
 *
 * <p><b>字段全部可空且防御性解析</b>：Nacos v1 监听端点在不同版本/数据面（自建 Nacos
 * 1.x/2.x、MSE）上的响应形态不一致（ip / clientIp / appIP、appName / app、agent /
 * userAgent 等命名漂移），解析器「可用什么取什么」，缺失保留 {@code null}——
 * null 是「数据面没回填」，不得当成空串或占位值伪造事实。
 *
 * <p>安全口径：监听者只有连接元数据（地址/应用/agent/状态/客户端侧 md5），
 * 不含配置内容，也不含凭据——客户端 md5 是数据一致性指纹，不是秘密。
 */
@Value
public class NacosConfigListenerItem {
    /** 监听客户端地址（ip/clientIp/appIP 的归一；未回填为 null）。 */
    String ip;
    /** 监听客户端应用名（appName/app 的归一；未回填为 null）。 */
    String appName;
    /** 客户端 agent（Nacos-Java-Client:vX / Nacos-Go 等；未回填为 null）。 */
    String agent;
    /** 客户端持有版本的 md5（与服务端不一致=该实例还没收到最新配置；未回填为 null）。 */
    String md5;
    /** 监听状态（如 RUNNING；未回填为 null）。 */
    String status;

    public NacosConfigListenerItem(
            String ip, String appName, String agent, String md5, String status) {
        this.ip = ip;
        this.appName = appName;
        this.agent = agent;
        this.md5 = md5;
        this.status = status;
    }
}

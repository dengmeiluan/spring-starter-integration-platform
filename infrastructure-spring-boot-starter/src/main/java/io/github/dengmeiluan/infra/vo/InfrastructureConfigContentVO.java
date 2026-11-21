package io.github.dengmeiluan.infra.vo;

import lombok.Builder;
import lombok.Value;

/**
 * 服务配置中心：单份配置原文。
 *
 * <p>{@code truncated} 为真时 {@code content} 已被截断到
 * {@code infrastructure.config-center.max-content-chars}——页面与 MCP 都必须显式说明，
 * 否则读者会以为看到的是全文。
 */
@Value
@Builder
public class InfrastructureConfigContentVO {

    String namespaceId;
    String group;
    String dataId;
    String format;
    String content;
    long sizeBytes;
    boolean truncated;
    boolean publicGroup;

    /**
     * 内容是否已脱敏（生产命名空间默认脱敏：账号/密钥类键的值被打码）。
     *
     * <p>页面必须显式提示，否则读者会把打码值当成真实配置内容去比对。
     */
    boolean masked;

    /**
     * 出参内容的 MD5（hex 小写，2026-11-21 配置写路径）——MCP 面 publish-config
     * 乐观锁的取码通道：调用方把它原样回传为下次 publish-config 的 baseMd5。
     *
     * <p>REST 面不走这个字段（走 GET /config 的 ETag 响应头，同一算法同一值），
     * 服务层不填充——恒 null 由 MCP invoker 出口计算（对<b>本 key 实际拿到的
     * content</b> 算：脱敏/截断后的出参；受限档与远端原文 MD5 必然不等 → 发布恒
     * PUBLISH_CONFLICT，「没看到全文就不该能覆盖写」的 fail-closed 与 REST 同款）。
     */
    String md5;
}

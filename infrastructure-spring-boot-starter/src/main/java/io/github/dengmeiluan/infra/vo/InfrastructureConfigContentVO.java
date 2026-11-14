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
}

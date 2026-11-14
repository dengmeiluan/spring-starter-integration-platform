package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.time.Instant;

/**
 * 平台链接出参：结构性防泄漏——不存在 secret 字段（连密文都不出），
 * 仅以 hasSecret 布尔位告知前端是否已配置凭据。
 */
@Value
public class InfrastructurePlatformLinkVO {
    Long id;
    String platformGroup;
    String linkName;
    String environment;
    String url;
    String account;
    boolean hasSecret;
    String remark;
    Integer sortNo;
    String updatedBy;
    Instant updatedAt;
}

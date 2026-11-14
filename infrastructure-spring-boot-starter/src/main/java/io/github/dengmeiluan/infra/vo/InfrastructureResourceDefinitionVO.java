package io.github.dengmeiluan.infra.vo;

import lombok.Value;

/**
 * 资源定义文本（KAFKA TOPIC 配置 / ES INDEX mapping 等「定义等价物」的通用承载）。
 * definitionText 为完整可读文本（KV 等宽行或 JSON 原文），前端不解析、只着色渲染。
 */
@Value
public class InfrastructureResourceDefinitionVO {
    String definitionText;
}

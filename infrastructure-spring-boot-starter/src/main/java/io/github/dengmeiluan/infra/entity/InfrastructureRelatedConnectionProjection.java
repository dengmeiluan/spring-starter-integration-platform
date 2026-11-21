package io.github.dengmeiluan.infra.entity;

import lombok.Data;

/**
 * 2026-11-21 波10 R184 资源→连接反查投影行（connection_id/连接名/provider_type）。
 * 显式 resultMap 映射（Task 3 C1 判例：未开 mapUnderscoreToCamelCase，
 * resultType + snake_case 列会静默落 null）。
 */
@Data
public class InfrastructureRelatedConnectionProjection {
    private String connectionId;
    private String connectionName;
    private String providerType;
}

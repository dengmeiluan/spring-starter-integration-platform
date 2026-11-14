package io.github.dengmeiluan.infra.entity;

import lombok.Data;

/**
 * reconcile 存量比对的关键列投影（T13）：只取 resource_key + logical_family_key，
 * 不再把 safe_attributes JSON 等宽列全量读进堆（3.6 万资源来源的内存预算）。
 * logicalIdentity 与 catalog GENERATED 列同规则：coalesce(logical_family_key, resource_key)。
 */
@Data
public class InfrastructureResourceCatalogKeyProjection {
    private String resourceKey;
    private String logicalFamilyKey;

    public String getLogicalIdentity() {
        return logicalFamilyKey != null ? logicalFamilyKey : resourceKey;
    }
}

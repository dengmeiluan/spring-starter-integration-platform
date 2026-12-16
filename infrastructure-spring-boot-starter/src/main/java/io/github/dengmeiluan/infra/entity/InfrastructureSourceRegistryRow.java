package io.github.dengmeiluan.infra.entity;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import lombok.Data;

/**
 * 源注册表行投影（infra_resource_source_registry）。
 *
 * <p>一张表就是「来源目录」的事实源：每次扫描把来源坐标与资源类型写进来，
 * 键是 (catalog_origin, source_key, resource_type)。`/sources` 端点只读它 +
 * 扫描状态表，不拼装任何未持久化的字段——控制台上的「接入与规则」页因此
 * 展示的是真实注册情况，而不是一份手写的示例。
 */
@Data
public class InfrastructureSourceRegistryRow {

    private InfrastructureCatalogOrigin catalogOrigin;
    private String sourceKey;
    private InfrastructureProviderType providerType;
    private String environment;
    private String regionId;
    private String registrationAlias;
    private InfrastructureProductType productType;
    private String instanceId;
    private String namespaceId;
    private String namespaceName;
    private String configGroup;
    private String dataId;
    private InfrastructureResourceType resourceType;
}

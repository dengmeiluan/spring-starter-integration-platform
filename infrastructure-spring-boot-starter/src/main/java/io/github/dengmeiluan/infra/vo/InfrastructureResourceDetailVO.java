package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Value
public class InfrastructureResourceDetailVO {
    InfrastructureResourceGroupVO resource;
    List<InfrastructureResourceStructureVariantVO> structureVariants;
    List<InfrastructureResourceLocationVO> locations;
    List<InfrastructureResourceScanStateVO> scanStates;
    InfrastructureResourceActionCapabilitiesVO capabilities;
    List<InfrastructureResourceLocationHealthVO> locationHealth;
    /**
     * 2026-11-21 波10 R184 资源→连接反查：引用该资源的连接行（id/name/provider，
     * 按位置 source_key join 快照记录）。
     *
     * <p><b>null 与空集是两件事（V14 resourceCount 同款契约）</b>：
     * null = 反查不可得（快照 mapper 未装配或查询降级），前端不该渲染任何连接区；
     * 空集 = 查过了、确实没有连接引用该资源，该显示「无关联连接」。
     * 一视同仁地当「无」处理就是把「没查到」伪装成「没有」。</p>
     */
    List<InfrastructureRelatedConnectionVO> relatedConnections;

    public InfrastructureResourceDetailVO(
            InfrastructureResourceGroupVO resource,
            List<InfrastructureResourceLocationVO> locations,
            List<InfrastructureResourceScanStateVO> scanStates) {
        this(resource, Collections.emptyList(), locations, scanStates);
    }

    public InfrastructureResourceDetailVO(
            InfrastructureResourceGroupVO resource,
            List<InfrastructureResourceStructureVariantVO> structureVariants,
            List<InfrastructureResourceLocationVO> locations,
            List<InfrastructureResourceScanStateVO> scanStates) {
        this(resource, structureVariants, locations, scanStates, null);
    }

    public InfrastructureResourceDetailVO(
            InfrastructureResourceGroupVO resource,
            List<InfrastructureResourceStructureVariantVO> structureVariants,
            List<InfrastructureResourceLocationVO> locations,
            List<InfrastructureResourceScanStateVO> scanStates,
            InfrastructureResourceActionCapabilitiesVO capabilities) {
        this(resource, structureVariants, locations, scanStates, capabilities,
                Collections.emptyList());
    }

    public InfrastructureResourceDetailVO(
            InfrastructureResourceGroupVO resource,
            List<InfrastructureResourceStructureVariantVO> structureVariants,
            List<InfrastructureResourceLocationVO> locations,
            List<InfrastructureResourceScanStateVO> scanStates,
            InfrastructureResourceActionCapabilitiesVO capabilities,
            List<InfrastructureResourceLocationHealthVO> locationHealth) {
        this(resource, structureVariants, locations, scanStates, capabilities,
                locationHealth, null);
    }

    public InfrastructureResourceDetailVO(
            InfrastructureResourceGroupVO resource,
            List<InfrastructureResourceStructureVariantVO> structureVariants,
            List<InfrastructureResourceLocationVO> locations,
            List<InfrastructureResourceScanStateVO> scanStates,
            InfrastructureResourceActionCapabilitiesVO capabilities,
            List<InfrastructureResourceLocationHealthVO> locationHealth,
            List<InfrastructureRelatedConnectionVO> relatedConnections) {
        this.resource = resource;
        this.structureVariants = immutableCopy(structureVariants);
        this.locations = immutableCopy(locations);
        this.scanStates = immutableCopy(scanStates);
        this.capabilities = capabilities;
        this.locationHealth = immutableCopy(locationHealth);
        // 2026-11-21 波10 P1-2：与其余五 List 字段同走 immutableCopy；但 immutableCopy
        // 会把 null 归一成空列表，这里 null 语义必须保真（null=反查不可得，空集=查过
        // 没有），先判 null 再拷贝
        this.relatedConnections = relatedConnections == null
                ? null : immutableCopy(relatedConnections);
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        return Collections.unmodifiableList(new ArrayList<>(
                values == null ? Collections.emptyList() : values));
    }
}

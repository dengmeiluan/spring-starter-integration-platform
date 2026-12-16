package io.github.dengmeiluan.infra.vo;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import lombok.Value;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Value
public class InfrastructureResourceGroupVO {
    String resourceKey;
    String resourceName;
    String logicalResourceName;
    InfrastructureProductType productType;
    InfrastructureResourceType resourceType;
    List<String> environments;
    int instanceCount;
    int physicalResourceCount;
    int structureVariantCount;
    InfrastructureStructureStatus structureStatus;
    List<InfrastructureShardPattern> shardPatterns;
    int databaseCount;
    List<String> parentPaths;
    String catalogStatus;
    Instant lastSeenAt;
    /**
     * 2026-11-22 波14 W-J4（M1 缺口）：资源首次发现时间（catalog 行 first_seen_at 的
     * 组聚合 = 组内最早一次，min）——回答「这个资源我们盯了多久」。null=列缺席/未记录
     * （存量行无值或全组都无值），不造默认。lastSeenAt 取组内 max，两者合成
     * 「首次发现 ~ 最近活跃」的时间窗。
     */
    Instant firstSeenAt;
    /**
     * 2026-11-22 V21 用户侧标注的负责人（search 列装配阶段批量回填，@Value 不可变
     * 故走 {@link #withOwnerName} 复制）。缺席 = null（未标注或 note mapper 未装配）；
     * detail 出参不走本字段（那边的 owner/note 挂在 DetailVO 上，与 note 同读同值）。
     */
    String ownerName;

    public InfrastructureResourceGroupVO(
            String resourceKey,
            String resourceName,
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            List<String> environments,
            int instanceCount,
            String catalogStatus,
            Instant lastSeenAt) {
        this(resourceKey, resourceName, resourceName, productType, resourceType,
                environments, instanceCount, instanceCount,
                resourceType == InfrastructureResourceType.TABLE ? 1 : 0,
                resourceType == InfrastructureResourceType.TABLE
                        ? InfrastructureStructureStatus.UNFINGERPRINTED
                        : InfrastructureStructureStatus.NOT_APPLICABLE,
                Collections.singletonList(InfrastructureShardPattern.PHYSICAL_ONLY),
                resourceType == InfrastructureResourceType.TABLE ? 1 : 0,
                Collections.emptyList(),
                catalogStatus, lastSeenAt);
    }

    public InfrastructureResourceGroupVO(
            String resourceKey,
            String resourceName,
            String logicalResourceName,
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            List<String> environments,
            int instanceCount,
            int physicalResourceCount,
            int structureVariantCount,
            InfrastructureStructureStatus structureStatus,
            List<InfrastructureShardPattern> shardPatterns,
            int databaseCount,
            List<String> parentPaths,
            String catalogStatus,
            Instant lastSeenAt) {
        this(resourceKey, resourceName, logicalResourceName, productType,
                resourceType, environments, instanceCount, physicalResourceCount,
                structureVariantCount, structureStatus, shardPatterns,
                databaseCount, parentPaths, catalogStatus, lastSeenAt, null);
    }

    /** 2026-11-22 V21 十七参形态：firstSeenAt 缺席 = null（2026-11-22 波14 W-J4 起不再是全参）。 */
    InfrastructureResourceGroupVO(
            String resourceKey,
            String resourceName,
            String logicalResourceName,
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            List<String> environments,
            int instanceCount,
            int physicalResourceCount,
            int structureVariantCount,
            InfrastructureStructureStatus structureStatus,
            List<InfrastructureShardPattern> shardPatterns,
            int databaseCount,
            List<String> parentPaths,
            String catalogStatus,
            Instant lastSeenAt,
            String ownerName) {
        this(resourceKey, resourceName, logicalResourceName, productType,
                resourceType, environments, instanceCount, physicalResourceCount,
                structureVariantCount, structureStatus, shardPatterns,
                databaseCount, parentPaths, catalogStatus, lastSeenAt, null, ownerName);
    }

    /** 2026-11-22 波14 W-J4 全参形态：唯一赋值点（final 单次赋值纪律）。 */
    public InfrastructureResourceGroupVO(
            String resourceKey,
            String resourceName,
            String logicalResourceName,
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            List<String> environments,
            int instanceCount,
            int physicalResourceCount,
            int structureVariantCount,
            InfrastructureStructureStatus structureStatus,
            List<InfrastructureShardPattern> shardPatterns,
            int databaseCount,
            List<String> parentPaths,
            String catalogStatus,
            Instant lastSeenAt,
            Instant firstSeenAt,
            String ownerName) {
        this.resourceKey = resourceKey;
        this.resourceName = resourceName;
        this.logicalResourceName = logicalResourceName;
        this.productType = productType;
        this.resourceType = resourceType;
        this.environments = Collections.unmodifiableList(new ArrayList<>(
                environments == null ? Collections.emptyList() : environments));
        this.instanceCount = instanceCount;
        this.physicalResourceCount = physicalResourceCount;
        this.structureVariantCount = structureVariantCount;
        this.structureStatus = structureStatus;
        this.shardPatterns = Collections.unmodifiableList(new ArrayList<>(
                shardPatterns == null ? Collections.emptyList() : shardPatterns));
        this.databaseCount = databaseCount;
        this.parentPaths = Collections.unmodifiableList(new ArrayList<>(
                parentPaths == null ? Collections.emptyList() : parentPaths));
        this.catalogStatus = catalogStatus;
        this.lastSeenAt = lastSeenAt;
        this.firstSeenAt = firstSeenAt;
        this.ownerName = ownerName;
    }

    /**
     * 2026-11-22 V21：owner 回填的复制形态——@Value 不可变，search 列装配在
     * GroupVO 产出后按 note 表批量回填，用本方法换取带 owner 的副本（其余字段
     * 原样共享，List 字段本就不可变）。
     */
    public InfrastructureResourceGroupVO withOwnerName(String ownerName) {
        return new InfrastructureResourceGroupVO(
                resourceKey, resourceName, logicalResourceName, productType,
                resourceType, environments, instanceCount, physicalResourceCount,
                structureVariantCount, structureStatus, shardPatterns,
                databaseCount, parentPaths, catalogStatus, lastSeenAt,
                firstSeenAt, ownerName);
    }

    @Override
    public String toString() {
        return "InfrastructureResourceGroupVO(productType=" + productType
                + ", resourceType=" + resourceType
                + ", instanceCount=" + instanceCount
                + ", catalogStatus=" + catalogStatus + ")";
    }
}

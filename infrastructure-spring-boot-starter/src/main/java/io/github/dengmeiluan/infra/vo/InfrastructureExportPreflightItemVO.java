package io.github.dengmeiluan.infra.vo;

import lombok.Value;

@Value
public class InfrastructureExportPreflightItemVO {
    String connectionId;
    String category;
    String reasonCode;
    /**
     * Plan2-B1：连接健康域文案唯一来源=InfrastructureHealthNarrative，随行下发；
     * 前端不再自备健康码文案表。流程域码（如 EXPORT_PERMISSION_REQUIRED，讲「这次操作怎么了」）
     * 不在 narrative 内，本字段为 null，由前端流程文案兜底。
     */
    String reasonText;
    String environment;
    String productType;
    String providerType;
    String displayName;
    /**
     * 导出预检明细表没有 Data ID / Namespace 列，而同一个配置名在当前快照里会跳跃实例和
     * namespace 重复出现（实测 483 条中 476 条与同名兄弟撞车）。不把来源坐标带出去，
     * 用户就只能在几行完全相同的明细上确认导出生产凭据。
     */
    String instanceName;
    String namespace;
    int sourceReferenceCount;
    int compatibleTemplateCount;
    int skippedTemplateCount;

    public InfrastructureExportPreflightItemVO(
            String connectionId,
            String category,
            String reasonCode,
            String environment,
            String productType) {
        this(connectionId, category, reasonCode, null, environment, productType,
                null, null, null, null, 1, 0, 0);
    }

    public InfrastructureExportPreflightItemVO(
            String connectionId,
            String category,
            String reasonCode,
            String reasonText,
            String environment,
            String productType,
            String providerType,
            String displayName,
            String instanceName,
            String namespace,
            int sourceReferenceCount,
            int compatibleTemplateCount,
            int skippedTemplateCount) {
        this.connectionId = connectionId;
        this.category = category;
        this.reasonCode = reasonCode;
        this.reasonText = reasonText;
        this.environment = environment;
        this.productType = productType;
        this.providerType = providerType;
        this.displayName = displayName;
        this.instanceName = instanceName;
        this.namespace = namespace;
        this.sourceReferenceCount = sourceReferenceCount;
        this.compatibleTemplateCount = compatibleTemplateCount;
        this.skippedTemplateCount = skippedTemplateCount;
    }
}

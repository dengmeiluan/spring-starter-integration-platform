package io.github.dengmeiluan.infra.vo;

import lombok.Value;

/**
 * 2026-11-21 波10 R184 资源→连接反查：资源详情随行下发的「引用该资源的连接」行
 * （按位置 source_key join 快照记录得出，REST 无新端点——进既有 detail 出参）。
 *
 * <p><b>无凭据字段是契约</b>：只有 id/name/provider 三字段——detail VO 若被 MCP 面
 * 序列化带出，本行也不构成凭据旁路（对齐面板 VO 护栏判例）。</p>
 */
@Value
public class InfrastructureRelatedConnectionVO {
    /** 连接 ID（连接中心主键，前端跳转键）。 */
    String id;
    /** 连接展示名（displayName；坏 record_json 行回退 instanceName/dataId）。 */
    String name;
    /** 连接 providerType（NACOS/ALIYUN/SELF_HOSTED）。 */
    String provider;
}

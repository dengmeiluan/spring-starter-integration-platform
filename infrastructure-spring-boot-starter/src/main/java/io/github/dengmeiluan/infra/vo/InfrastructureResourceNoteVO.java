package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.time.Instant;

/**
 * 资源 owner/备注标签出参（V21 infra_resource_note）。
 *
 * <p><b>行不存在 ≠ 出错</b>：GET note 对未标注资源返回本 VO 且 ownerName/note 为
 * null——「没标注」是合法业务态，不是 404。resourceKey 回显让前端把响应与行对上，
 * 不需要调用方自带回显（detail 装配的 owner/note 与本端点同源同值）。</p>
 *
 * <p>updatedAt 缺席（null）= 从未标注过；upsert 后必有值。updatedBy 展示语义同
 * 平台链接（宿主 username），不携带任何身份系统能力。</p>
 */
@Value
public class InfrastructureResourceNoteVO {
    String resourceKey;
    String ownerName;
    String note;
    String updatedBy;
    Instant updatedAt;
}

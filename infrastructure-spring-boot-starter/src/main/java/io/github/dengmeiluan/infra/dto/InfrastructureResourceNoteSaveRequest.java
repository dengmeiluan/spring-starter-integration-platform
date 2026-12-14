package io.github.dengmeiluan.infra.dto;

import lombok.Data;

import jakarta.validation.constraints.Size;

/**
 * PUT note 请求体（V21）。resourceKey 走 URL query（PUT 语义：目标由 URL 指定），
 * body 只携带内容——owner/note 两字段均可 null（清空标注）。
 *
 * <p>长度上界与 V21 列宽逐字一致（owner_name 128 / note 1024）：Java 侧先挡
 * 超长得 400 可执行文案，而不是让 DB 报 500 英文异常（SavedViewService 同判例）。
 * 字符级防线（ISO 控制字符）在服务层与长度校验同点执行。</p>
 */
@Data
public class InfrastructureResourceNoteSaveRequest {

    @Size(max = 128)
    private String ownerName;

    @Size(max = 1024)
    private String note;
}

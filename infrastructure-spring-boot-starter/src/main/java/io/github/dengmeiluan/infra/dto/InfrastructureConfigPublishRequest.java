package io.github.dengmeiluan.infra.dto;

import lombok.Data;

/**
 * 配置发布请求体（{@code POST /api/infrastructure/config-center/publish}）。
 *
 * <p>与 {@code McpKeySpec} 同判例：可空 = 未提供的校验语义表达不了「content 是要发布的
 * 全文」，必填字段（namespaceId/dataId/content/baseMd5）的守卫落在 controller（空白
 * 即 BizException 400），坐标合法性由服务层按既有链裁决。
 *
 * <p>{@code baseMd5} 是乐观锁前置条件：编辑器从 GET /config 的 ETag 头取到的内容 MD5。
 * 发布前服务端会重读远端原文并比对——不等即 PUBLISH_CONFLICT（远端已被别人修改，
 * 刷新后重试），绝不无锁覆盖。
 */
@Data
public class InfrastructureConfigPublishRequest {

    /** 目标命名空间（必填）。 */
    private String namespaceId;

    /** 目标分组；空 = public 分组（与 GET /config 同口径）。 */
    private String group;

    /** 目标 Data ID（必填）。 */
    private String dataId;

    /** 要发布的配置全文（必填；发布的就是全文，不是增量补丁）。 */
    private String content;

    /** 编辑器取码时的远端内容 MD5（必填；来自 GET /config 的 ETag 头）。 */
    private String baseMd5;
}

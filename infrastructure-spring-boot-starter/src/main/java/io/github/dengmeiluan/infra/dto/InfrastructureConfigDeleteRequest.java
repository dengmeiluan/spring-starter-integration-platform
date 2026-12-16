package io.github.dengmeiluan.infra.dto;

import lombok.Data;

/**
 * 配置删除请求体（{@code POST /api/infrastructure/config-center/delete}，2026-11-21 波10
 * DELETE 链）。与 {@link InfrastructureConfigPublishRequest} 同判例：必填守卫落在
 * controller（空白即 BizException 400），坐标合法性由服务层按既有链裁决。
 *
 * <p>{@code expectedMd5} 是删除的乐观锁前置条件：想删的版本内容 MD5（与 publish 的
 * baseMd5 同来源——GET /config 的 ETag 头 / get-config 回执的 md5 字段，两值同算法）。
 * <b>可空 = 跳过比对直接删</b>（无锁删除，明知而为之的调用方才允许；MCP 面刻意必填，
 * 见 McpToolInvoker delete-config 分支注释）。Nacos v1 DELETE 无 casMd5，比对只能由
 * service 层在删除前重读远端原文完成——比对与删除之间存在 TOCTOU 窗口，语义边界见
 * service 实现的 javadoc。
 */
@Data
public class InfrastructureConfigDeleteRequest extends StrictJsonBody {

    /** 目标命名空间（必填；public 命名空间无条件拒删——共享命名空间红线）。 */
    private String namespaceId;

    /** 目标分组；空 = public 分组（与 GET /config 同口径）。 */
    private String group;

    /** 目标 Data ID（必填）。 */
    private String dataId;

    /** 想删的版本内容 MD5（可空=跳过比对；非空且与远端当前不符 → DELETE_CONFLICT）。 */
    private String expectedMd5;
}

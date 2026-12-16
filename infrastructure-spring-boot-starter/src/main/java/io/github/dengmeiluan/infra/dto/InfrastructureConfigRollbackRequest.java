package io.github.dengmeiluan.infra.dto;

import lombok.Data;

/**
 * 配置回滚请求体（{@code POST /api/infrastructure/config-center/rollback}，2026-11-22
 * 一键回滚）。与 {@link InfrastructureConfigPublishRequest} 同判例：必填守卫落在
 * controller（空白即 BizException 400），坐标合法性由服务层按既有链裁决。
 *
 * <p>回滚语义 = 「把历史版本 nid 的原文以 CAS 发布为当前内容」——不是新建、不是删除，
 * 内容来源是数据面 history 而非调用方手敲，所以入参带 {@code nid} 而不带 {@code content}
 * （原文绝不经手前端往返：多一跳复制就多一份外泄面，且打码后的历史原文回传等于内容损坏）。
 *
 * <p>{@code expectedMd5} 是回滚的乐观锁前置条件：调用方视角里的「当前内容」MD5
 * （与 publish 的 baseMd5 同来源——GET /config 的 ETag 头）。服务端会重读远端原文比对，
 * 不等即 {@code ROLLBACK_CONFLICT}（远端已被别人改，刷新后重试）——回滚是覆盖写，
 * 绝不允许无锁盲滚把别人的新版本盖掉。与 delete 的 expectedMd5 <b>可空=无锁</b> 刻意
 * 不同：无锁删除尚可用「删后回读」兜底发现，无锁回滚的覆盖写没有任何事后校验手段。
 */
@Data
public class InfrastructureConfigRollbackRequest extends StrictJsonBody {

    /** 目标命名空间（必填；public 命名空间无条件拒——共享命名空间红线，回滚就是写入）。 */
    private String namespaceId;

    /** 目标分组；空 = public 分组（与 GET /config 同口径）。 */
    private String group;

    /** 目标 Data ID（必填）。 */
    private String dataId;

    /** 回滚到的历史版本 id（必填，&gt;0；来自 GET /history 记录的 nid）。 */
    private Long nid;

    /** 调用方视角当前内容的 MD5（必填；来自 GET /config 的 ETag 头，引号形态可原样回传）。 */
    private String expectedMd5;
}

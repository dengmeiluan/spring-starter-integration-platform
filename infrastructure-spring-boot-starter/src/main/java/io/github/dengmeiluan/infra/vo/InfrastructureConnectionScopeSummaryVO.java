package io.github.dengmeiluan.infra.vo;

import lombok.Value;

/**
 * 2.0.32 连接 KPI 的筛选范围聚合（分页前口径）。
 *
 * <p>此前前端 KPI 只能统计当前页 records，与 total/分段器口径分裂
 * （「本页 100」对「全部 289」）。服务端在投影分页同一 where 下对全量
 * 命中做四类计数；超阈值（{@code SCOPE_SUMMARY_MAX_ROWS}）降级为 null，
 * 前端回退本页口径并如实标注。</p>
 *
 * <p>四类谓词与前端 connectionsView.summarizeConnectionWorkbench 镜像
 * （字段全部来自本服务产出的 VO，无二次推导），改动须双侧同步。</p>
 */
@Value
public class InfrastructureConnectionScopeSummaryVO {
    /** 筛选命中总数（与列表 total 同源）。 */
    long total;
    /** 可直接复用：非旧快照 + 解析成功 + 访问模式可写读查 + 连通非阻断 + 凭据证明可用 + 复制/显示通道任一开放。 */
    long directlyUsable;
    /** 待验证：未验证且具备验证动作资格。 */
    long notVerified;
    /** 仅元数据（accessMode=METADATA_ONLY）。 */
    long metadataOnly;
    /** 生产环境连接数。 */
    long production;
}

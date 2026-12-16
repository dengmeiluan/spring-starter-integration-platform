package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.List;

/**
 * 2026-12-01 P0（用户实报「点关联资源加载太多，非常卡顿」）：连接→资源反查回包有界化。
 *
 * <p>生产实测：mysql_archive_conn 反查 4,239 行 / 950KB，mysql_third_conn 40,795 行 /
 * 9.4MB / 7.3s——抽屉把全部行一次性渲染，浏览器必卡。契约改为「总数 + 本页行 + 截断位」，
 * 前端按 total 如实提示「显示前 N 条」，其余走资源中心。</p>
 *
 * <p><b>null 语义不变</b>：整个回包为 null = 反查不可得（无资源域权限 / 查询降级），
 * 与空集（同源坐标下确实没有）分立。</p>
 */
@Value
public class InfrastructureConnectionRelatedResourcesVO {
    /** 聚合后的总行数（不受 limit 影响）——前端据此提示真实总量。 */
    int total;
    /** 本页行数是否小于 total（true=被 limit 截断）。 */
    boolean truncated;
    /** 本次返回的行（最多 limit 条）。 */
    List<InfrastructureConnectionRelatedResourceVO> rows;
}

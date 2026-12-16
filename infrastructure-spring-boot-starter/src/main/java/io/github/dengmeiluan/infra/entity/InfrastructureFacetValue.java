package io.github.dengmeiluan.infra.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * infra_facet_value 行：一个维度下的一个候选值及其计数（facet 值域物化）。
 * 由 InfrastructureFacetValueRebuildService 在快照 publish 事务内整表重算写入，
 * 供命令面板「敲值不敲 key」的 suggest 检索。
 */
@Data
public class InfrastructureFacetValue {
    private Long id;
    private String snapshotVersion;
    /** 筛选维度，取值见 {@code InfrastructureFacetValueRebuilder#DIMENSIONS}。 */
    private String dimension;
    /** 维度原值，如 prod。 */
    private String value;
    /** 中文显示名，如「生产」；无标签表的自由值回落原值，永不为 null。 */
    private String label;
    /**
     * {@link #label} 的小写规范化形式（V10/V7 加的列），suggest 的 LIKE 只比这一列。
     *
     * <p>存在理由：LIKE 的大小写敏感性由宿主库 collation 决定（MySQL 默认不敏感、
     * PG 默认敏感），而本模块是被多宿主依赖的 starter。不落这一列，就等于把
     * 「敲 PROD 能否命中 prod」交给部署环境决定。由写入侧统一用
     * {@code toLowerCase(Locale.ROOT)} 填充——Locale.ROOT 而非默认 locale：
     * 土耳其语 locale 下 "I".toLowerCase() 得到点下 i，宿主的 JVM locale 同样
     * 不该影响检索行为。
     */
    private String labelLower;
    /** {@link #value} 的小写规范化形式，理由同 {@link #labelLower}。 */
    private String valueLower;
    private Long count;
    private LocalDateTime updateTime;

    /**
     * 相对占比，供命令面板候选项右侧的横条渲染——
     * 不读数字也能看出哪个桶大。total 为 0（或 count 为 null）时返回 0，不抛除零异常。
     */
    public double share(long total) {
        if (total <= 0 || count == null) {
            return 0.0;
        }
        return (double) count / (double) total;
    }
}

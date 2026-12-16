package io.github.dengmeiluan.infra.vo;

import lombok.Builder;
import lombok.Value;

/**
 * 服务配置中心的一条配置文件（Data ID）。
 *
 * <p>{@code sizeBytes} 用包装类型：数据面不返回大小时为 {@code null}，页面不显示——
 * 不编造 0（0 字节是一个有意义的值，与「不知道」必须可区分）。
 *
 * <p>{@code publicGroup} 用于页面标注分组可见性：不做打码意味着更要让人一眼看清
 * 自己在看什么范围的内容。
 */
@Value
@Builder
public class InfrastructureConfigEntryVO {

    String dataId;
    String group;
    String format;
    boolean publicGroup;
    Long sizeBytes;
    /**
     * 当前内容 md5（2026-11-21 最近变更列）：数据面 list 回了才有，否则 null——
     * 页面据此显示 md5 短码 chip；null 不显示（判例同 sizeBytes）。
     */
    String md5;
    /** 最近变更时间（epoch millis）；null = 数据面没给（判例同 sizeBytes）。 */
    Long lastModifiedMillis;
}

package io.github.dengmeiluan.infra.model;

import lombok.Value;

/**
 * 一条配置的列表元数据（dataId/group/format + 变更指纹）。
 *
 * <p>2026-11-21 写侧闭环（最近变更列）：扩 {@code md5} / {@code lastModifiedMillis}
 * 两字段——数据面 list 响应（Nacos OpenApi 的 pageItems）里有 md5 / mtime 时解析回填，
 * 没有就保持 null（null 是「数据面没给」，不得当 0 或空串）。连接中心等既有调用点
 * 走三参构造，天然拿到 null，零行为变化。
 */
@Value
public class NacosConfigMetadata {
    String dataId;
    String group;
    String format;
    /** 该配置当前内容的 md5（数据面 list 回了才有）；null = 数据面没给。 */
    String md5;
    /** 最近变更时间（epoch millis，数据面 list 的 mtime）；null = 数据面没给。 */
    Long lastModifiedMillis;

    /** 兼容构造（既有调用点：连接中心/gateway/测试）——md5/lastModified 语义为「没给」。 */
    public NacosConfigMetadata(String dataId, String group, String format) {
        this(dataId, group, format, null, null);
    }

    public NacosConfigMetadata(String dataId, String group, String format,
                               String md5, Long lastModifiedMillis) {
        this.dataId = dataId;
        this.group = group;
        this.format = format;
        this.md5 = md5;
        this.lastModifiedMillis = lastModifiedMillis;
    }
}

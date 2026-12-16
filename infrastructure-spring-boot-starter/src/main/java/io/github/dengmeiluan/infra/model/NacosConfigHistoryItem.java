package io.github.dengmeiluan.infra.model;

import lombok.Value;

/**
 * Nacos 配置历史的一条版本记录（列表条目，不含原文——原文按 {@code nid} 单条取）。
 *
 * <p>字段名对齐 Nacos v1 history 端点返回的真实 JSON（小驼峰）：
 * {@code id}（历史记录主键，即查询参数 {@code nid}）→ {@code nid}；
 * {@code lastModifiedTime} → {@code lastModifiedAt}（原样文本透传：可能是 ISO 字符串
 * 也可能是 epoch 毫秒，取决于数据面的序列化配置——不猜格式、不做时区换算）；
 * {@code md5} 同名。解析容错：字段缺失时对应值为 {@code null}/{@code 0}，不抛错。
 *
 * <p>2026-11-20 补齐操作人三件（srcUser / srcIp / opType）：<b>审计要回答「谁改的」</b>——
 * 只有版本时间与 md5 时，「某次生产改动是谁做的」要去翻 Nacos 控制台才能定位。
 * 三者可空（数据面未回填时诚实保留 {@code null}，不伪造「nacos」「unknown」之类的占位值，
 * 占位值会被下游当成事实）。opType 是数据面的操作类型短码（如 I/U/D），原样透传不翻译。
 */
@Value
public class NacosConfigHistoryItem {
    long nid;
    String lastModifiedAt;
    String md5;
    /** 操作人（数据面的 srcUser；未回填为 null——是「没记录」不是「匿名」）。 */
    String srcUser;
    /** 操作来源 IP（数据面的 srcIp；未回填为 null）。 */
    String srcIp;
    /** 操作类型短码（数据面的 opType，如 I/U/D；未回填为 null，原样透传不翻译）。 */
    String opType;

    public NacosConfigHistoryItem(
            long nid, String lastModifiedAt, String md5,
            String srcUser, String srcIp, String opType) {
        this.nid = nid;
        this.lastModifiedAt = lastModifiedAt;
        this.md5 = md5;
        this.srcUser = srcUser;
        this.srcIp = srcIp;
        this.opType = opType;
    }

    /** 三字段兼容构造（操作人三件全 null）：历史解析器之外的老调用点与测试替身仍用三件套形态。 */
    public NacosConfigHistoryItem(long nid, String lastModifiedAt, String md5) {
        this(nid, lastModifiedAt, md5, null, null, null);
    }
}

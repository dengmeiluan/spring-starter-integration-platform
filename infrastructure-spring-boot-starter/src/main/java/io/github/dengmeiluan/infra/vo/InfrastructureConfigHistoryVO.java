package io.github.dengmeiluan.infra.vo;

import lombok.Builder;
import lombok.Value;

import java.util.List;

/**
 * 服务配置中心：某份配置的变更历史（版本记录列表，不含原文）。
 *
 * <p><b>诚实降级契约</b>：数据面不支持历史查询时服务层直接抛
 * {@code HISTORY_NOT_AVAILABLE}（REST → 409；MCP 包装成 {@code available:false}
 * 的结构化返回）——本 VO 只在**成功路径**出现，因此 {@code available} 恒为
 * {@code true}，字段保留是为了让成功响应自证「这个数据面支持历史查询」。
 *
 * <p>{@code totalCount} / {@code totalPages} 为 -1 / {@code null} 时表示数据面
 * 这一次没给——不得当成 0（0 会被读成「只有一页」，据此翻页会提前停）。
 */
@Value
@Builder
public class InfrastructureConfigHistoryVO {

    String namespaceId;
    String group;
    String dataId;
    /** 数据面支持历史查询（成功路径恒 true；不可用形态见类注释）。 */
    boolean available;
    int pageNum;
    int pageSize;
    /** 数据面声明的总条数；-1 表示未提供。 */
    long totalCount;
    /** 数据面声明的总页数；null 表示未提供。 */
    Integer totalPages;
    List<HistoryItemVO> records;

    /**
     * 一条版本记录：nid 用于下钻原文（get-history / history-content）。
     *
     * <p>2026-11-20 补操作人三件（srcUser / srcIp / opType）：审计定位「这次改动谁做的、
     * 从哪台机器」不再需要去翻 Nacos 控制台。三者可空且诚实保留 null——数据面没回填就是
     * 「没记录」，不伪造占位值。原文仍走既有脱敏链：操作人**元数据**不是配置内容，
     * 不在打码范围（打码纪律的落点是「凭据值不出现在返回体」，srcUser/srcIp 不是凭据值）。
     */
    @Value
    public static class HistoryItemVO {
        long nid;
        /** 最后修改时间（数据面原样文本：ISO 字符串或 epoch 毫秒，不换算）。 */
        String lastModifiedAt;
        String md5;
        /** 操作人（数据面 srcUser；未回填为 null——「没记录」不是「匿名」）。 */
        String srcUser;
        /** 操作来源 IP（数据面 srcIp；未回填为 null）。 */
        String srcIp;
        /** 操作类型短码（数据面 opType，如 I/U/D；未回填为 null，原样透传）。 */
        String opType;

        public HistoryItemVO(long nid, String lastModifiedAt, String md5,
                             String srcUser, String srcIp, String opType) {
            this.nid = nid;
            this.lastModifiedAt = lastModifiedAt;
            this.md5 = md5;
            this.srcUser = srcUser;
            this.srcIp = srcIp;
            this.opType = opType;
        }

        /** 三字段兼容构造（操作人三件全 null）：既有调用点与测试替身不受字段扩充牵连。 */
        public HistoryItemVO(long nid, String lastModifiedAt, String md5) {
            this(nid, lastModifiedAt, md5, null, null, null);
        }
    }
}

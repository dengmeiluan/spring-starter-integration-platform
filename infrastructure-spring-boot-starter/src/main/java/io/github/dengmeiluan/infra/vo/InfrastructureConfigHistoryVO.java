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

    /** 一条版本记录：nid 用于下钻原文（get-history / history-content）。 */
    @Value
    public static class HistoryItemVO {
        long nid;
        /** 最后修改时间（数据面原样文本：ISO 字符串或 epoch 毫秒，不换算）。 */
        String lastModifiedAt;
        String md5;
    }
}

package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;

import java.util.List;

/**
 * 服务配置中心：按 命名空间 → 分组 → Data ID 浏览配置文件并读取原文。
 *
 * <p><b>与连接中心的分工</b>：连接中心把配置**解析**成可用的连接（解析不了的不进列表），
 * 本服务**直通原文**——任何 Data ID 都必须能看。这是两者不能合并的根本原因：
 * 连接中心的降级策略（解析失败即丢弃）对本服务是数据丢失。
 *
 * <p><b>三个失败必须可区分</b>（见 {@code InfrastructureConfigCenterErrorCode}）：
 * 命名空间不可见、数据面超时、配置不存在。任何一个被渲染成空列表都是事故——用户会把
 * 「没拿到」读成「没有」。
 */
public interface InfrastructureConfigCenterService {

    /** 可见命名空间列表；响应带 scope 标记（REGISTERED / ALL）。 */
    List<InfrastructureConfigNamespaceVO> listNamespaces();

    /**
     * 某命名空间下的配置文件分页。
     *
     * @param namespaceId 必须属于可见集合，否则抛 {@code NAMESPACE_NOT_VISIBLE}
     * @param group       可空；为空表示不按分组过滤
     * @param keyword     可空；Data ID 子串匹配
     */
    PageResult<InfrastructureConfigEntryVO> listConfigs(
            String namespaceId, String group, String keyword, int pageNum, int pageSize);

    /** 单份配置原文；超过阈值时截断并置 {@code truncated}。 */
    InfrastructureConfigContentVO getConfig(String namespaceId, String group, String dataId);

    /**
     * 跨环境对比两份配置。
     *
     * <p>{@code rightDataId} 为空时按 {@code leftDataId} 自动配对：先严格同名，再按
     * 「去掉环境前缀/后缀后同名」匹配；仍配不上则返回 {@code paired=false}——
     * 调用方必须把它呈现成「未配对」，不得当成「无差异」。
     *
     * @param rightDataId 显式指定右侧 Data ID（手动纠正配对用）；为空则自动配对
     */
    InfrastructureConfigDiffVO diffConfig(
            String leftNamespaceId, String leftGroup, String leftDataId,
            String rightNamespaceId, String rightGroup, String rightDataId);

    /**
     * 跨命名空间的「分组索引」检索（服务端缓存，默认 60s 刷新）。
     *
     * <p>为什么要这个端点：前端做跨命名空间按 group 检索时只能全量拉配置再过滤
     * （qa/uat/prd 合计约 1351 条），既是流量放大，也让换关键字每次都重拉。
     * 服务端缓存索引后，关键字检索在内存完成。
     *
     * <p>为什么不走 Nacos 通配：实测 {@code group=*kw*} 在 MSE 上直接 504 网关超时，
     * {@code group=kw} 又是精确匹配——索引是唯一不依赖通配的可行路径。
     *
     * @param keyword 可空；为空返回全部分组
     */
    List<InfrastructureConfigGroupVO> listGroups(String keyword);

    /**
     * 某份配置的变更历史（版本记录列表，不含原文）。
     *
     * <p><b>数据面能力探测</b>：数据面不支持历史查询时抛
     * {@code InfrastructureConfigCenterException(HISTORY_NOT_AVAILABLE)}——调用方必须
     * 如实呈现「该数据面不支持历史查询」，不得 catch 成空列表伪造「没有历史」。
     *
     * @param group 可空；为空按 public 分组（与 {@link #getConfig} 同口径）
     */
    InfrastructureConfigHistoryVO listHistory(
            String namespaceId, String group, String dataId, int pageNum, int pageSize);

    /**
     * 某个历史版本的配置原文（{@code nid} 来自 {@link #listHistory} 的记录）。
     *
     * <p>脱敏纪律与 {@link #getConfig} 同一条链：生产命名空间默认打码
     * （{@code masked=true} 如实标记）。不可用语义同 {@link #listHistory}。
     */
    InfrastructureConfigHistoryContentVO getHistoryContent(
            String namespaceId, String group, String dataId, long nid);
}

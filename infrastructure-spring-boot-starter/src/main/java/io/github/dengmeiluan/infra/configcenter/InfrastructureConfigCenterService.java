package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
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
}

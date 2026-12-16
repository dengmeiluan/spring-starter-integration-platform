package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.vo.InfrastructureSuggestVO;

import java.util.List;

/** facet suggest 的编排入口：取当前 published 快照 → 查物化表 → 重排限流 → 转 VO。 */
public interface InfrastructureSuggestFacade {

    /**
     * @param keyword 用户原始输入（可能是中文标签「生产」或原值「prod」）
     * @param limit   候选数上限，实现内经 InfrastructureSuggestService.clampLimit 收敛
     * @return 空白输入返回空列表——空态由命令面板的最近使用与常用命令承担
     */
    List<InfrastructureSuggestVO> suggestFacets(String keyword, int limit);
}

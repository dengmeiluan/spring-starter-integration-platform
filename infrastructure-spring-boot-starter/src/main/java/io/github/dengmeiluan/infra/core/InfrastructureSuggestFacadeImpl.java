package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshot;
import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper;
import io.github.dengmeiluan.infra.vo.InfrastructureSuggestVO;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

/**
 * facet suggest 编排。
 *
 * <p>快照坐标取自 {@code InfrastructureConnectionSnapshotMapper.selectPublishedSnapshot()}
 * 而非 {@code InfrastructureConnectionSnapshotStore}：后者没有暴露 version / recordCount
 * 的方法，而它带一个 {@code noOp()} 静态实现，往接口上加方法会波及该实现与所有测试替身。
 * 快照主表的 snapshot_version / record_count 两列本就是这两个语义的权威来源，直连 mapper
 * 是波及面最小的选择。
 *
 * <p>不加 {@code @Transactional}：两次读、无写。本模块的 PG 数据源与宿主 {@code @Primary}
 * MySQL 事务管理器不同源（{@code InfrastructureConnectionSnapshotStoreImpl} 记着 2.0.5 事故），
 * 加了只会得到一个名存实亡的事务。
 */
@Service
public class InfrastructureSuggestFacadeImpl implements InfrastructureSuggestFacade {

    private final InfrastructureFacetValueMapper facetValueMapper;
    private final InfrastructureConnectionSnapshotMapper snapshotMapper;

    public InfrastructureSuggestFacadeImpl(InfrastructureFacetValueMapper facetValueMapper,
                                           InfrastructureConnectionSnapshotMapper snapshotMapper) {
        this.facetValueMapper = facetValueMapper;
        this.snapshotMapper = snapshotMapper;
    }

    @Override
    public List<InfrastructureSuggestVO> suggestFacets(String keyword, int limit) {
        String normalized = InfrastructureSuggestService.normalizeKeyword(keyword);
        if (normalized.isEmpty()) {
            return Collections.emptyList();
        }
        InfrastructureConnectionSnapshot snapshot = snapshotMapper.selectPublishedSnapshot();
        if (snapshot == null || snapshot.getSnapshotVersion() == null) {
            // 尚无 published 快照（首次启动或发布中）：物化表里也不会有对应行，
            // 返回空列表而不是报错——命令面板此时退回空态，与「敲不出东西」体验一致。
            return Collections.emptyList();
        }
        // 喂给 SQL 的是「小写规范化 + 转义」后的 LIKE 模式（比对 label_lower / value_lower
        // 两列，使大小写语义不随宿主 collation 漂移；%/_ 回归字面量），喂给 Java 侧重排的
        // 仍是原词——精确命中判定内部自己做同款小写归一，交原词才能让「100%」进精确档。
        List<InfrastructureFacetValue> pool = facetValueMapper.searchByLabelPrefix(
                snapshot.getSnapshotVersion(),
                InfrastructureSuggestService.likePattern(normalized),
                InfrastructureSuggestService.fetchSize(limit));
        long total = snapshot.getRecordCount() == null ? 0L : snapshot.getRecordCount().longValue();
        return InfrastructureSuggestService.toSuggestions(
                InfrastructureSuggestService.rankAndTrim(pool, normalized, limit), total);
    }
}

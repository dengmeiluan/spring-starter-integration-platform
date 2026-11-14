package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshot;
import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper;
import io.github.dengmeiluan.infra.vo.InfrastructureSuggestVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * suggest 编排的接线守卫。本类只盯两件在「纯函数层测试」里看不见、
 * 但一旦接错就直接影响用户所见的事：
 * <ol>
 *   <li>喂给 SQL 的关键词必须是<b>转义过</b>的 LIKE 模式（否则用户敲 % 捞回整个值域）；</li>
 *   <li>喂给 Java 侧重排的必须是<b>未转义</b>的原词（否则「100%」这类词永远进不了精确档）。</li>
 * </ol>
 * 这两件事互为反面，写在一个类里，改动其中一处时另一处会立刻红。
 */
class InfrastructureSuggestFacadeImplTest {

    private InfrastructureFacetValue facet(String dimension, String value, String label, long count) {
        InfrastructureFacetValue row = new InfrastructureFacetValue();
        row.setDimension(dimension);
        row.setValue(value);
        row.setLabel(label);
        row.setCount(count);
        return row;
    }

    private InfrastructureConnectionSnapshot snapshot(String version, Long recordCount) {
        InfrastructureConnectionSnapshot snapshot = new InfrastructureConnectionSnapshot();
        snapshot.setSnapshotVersion(version);
        snapshot.setRecordCount(recordCount == null ? null : recordCount.intValue());
        return snapshot;
    }

    @Test
    void keywordReachingSqlIsEscapedWhileRankingStillSeesTheRawWord() {
        InfrastructureFacetValueMapper facetMapper = mock(InfrastructureFacetValueMapper.class);
        InfrastructureConnectionSnapshotMapper snapshotMapper =
                mock(InfrastructureConnectionSnapshotMapper.class);
        when(snapshotMapper.selectPublishedSnapshot()).thenReturn(snapshot("v-1", 100L));
        // 池子里两行：精确等于原词「100%」的那行必须排在前面。若实现把转义后的
        // 「100!%」拿去做精确比对，精确档失效，count 更大的 100%-b 会排到前面。
        when(facetMapper.searchByLabelPrefix(anyString(), anyString(), anyInt())).thenReturn(
                Arrays.asList(
                        facet("group", "100%-b", "100%-b", 90L),
                        facet("group", "100%", "100%", 5L)));

        List<InfrastructureSuggestVO> result =
                new InfrastructureSuggestFacadeImpl(facetMapper, snapshotMapper)
                        .suggestFacets("  100%  ", 8);

        ArgumentCaptor<String> keyword = ArgumentCaptor.forClass(String.class);
        verify(facetMapper).searchByLabelPrefix(anyString(), keyword.capture(), anyInt());
        assertEquals("100!%", keyword.getValue(),
                "喂给 SQL 的必须是转义过的 LIKE 模式，且首尾空白已被 normalizeKeyword 去掉");

        assertEquals("100%", result.get(0).getValue(),
                "精确命中判定必须拿未转义的原词，否则含 % 的关键词永远进不了精确档");
        assertTrue(result.get(0).getShare() <= 1.0, "share 不得超过 1");
    }

    @Test
    void noPublishedSnapshotYieldsEmptyListWithoutTouchingTheFacetTable() {
        InfrastructureFacetValueMapper facetMapper = mock(InfrastructureFacetValueMapper.class);
        InfrastructureConnectionSnapshotMapper snapshotMapper =
                mock(InfrastructureConnectionSnapshotMapper.class);
        when(snapshotMapper.selectPublishedSnapshot()).thenReturn(null);

        assertEquals(Collections.emptyList(),
                new InfrastructureSuggestFacadeImpl(facetMapper, snapshotMapper)
                        .suggestFacets("prod", 8));
    }
}

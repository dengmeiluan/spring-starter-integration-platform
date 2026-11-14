package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * M-3（顺手）+ I-1：Normalizer 分页/排序边界直测。
 * <ul>
 * <li>pageNum：0/1/10_000/10_001——上界对齐资源侧
 *     {@code InfrastructureResourceLocatorServiceImpl.MAX_PAGE_NUMBER} 先例，
 *     超界即拒绝（INVALID_REQUEST 语义，无钳制），防 (pageNum-1)*pageSize 的
 *     int 溢出变负（负 OFFSET 在 PG 直接 500）；</li>
 * <li>pageSize：0/20/1000/1001——&lt;1 回默认 20，&gt;1000 截断 1000（2.0.18 随控制台档位放宽）；</li>
 * <li>sortOrder："DESC "（大小写+空白）/"name"/null——仅 desc 有别，其余收敛 asc。</li>
 * </ul>
 */
class ConnectionQueryNormalizerTest {

    @Test
    void pageNumLowerBoundConvergesAndUpperBoundRejects() {
        assertEquals(1, InfrastructureConnectionQueryNormalizer.pageNum(0));
        assertEquals(1, InfrastructureConnectionQueryNormalizer.pageNum(1));
        assertEquals(1, InfrastructureConnectionQueryNormalizer.pageNum(-5));
        // 上界含端点：10_000 直通（(10_000-1)*1000=9_999_000 仍为安全正 int）
        assertEquals(10_000, InfrastructureConnectionQueryNormalizer.pageNum(10_000));
        // 超上界拒绝（对齐资源侧先例——钳制会静默返回误导性页）
        assertEquals("分页页码超出上限", assertThrows(BizException.class,
                () -> InfrastructureConnectionQueryNormalizer.pageNum(10_001)).getMessage());
        assertEquals("分页页码超出上限", assertThrows(BizException.class,
                () -> InfrastructureConnectionQueryNormalizer.pageNum(Integer.MAX_VALUE))
                .getMessage());
    }

    @Test
    void pageSizeBounds() {
        assertEquals(20, InfrastructureConnectionQueryNormalizer.pageSize(0));
        assertEquals(20, InfrastructureConnectionQueryNormalizer.pageSize(-1));
        assertEquals(20, InfrastructureConnectionQueryNormalizer.pageSize(20));
        assertEquals(100, InfrastructureConnectionQueryNormalizer.pageSize(100));
        assertEquals(1000, InfrastructureConnectionQueryNormalizer.pageSize(1000));
        assertEquals(1000, InfrastructureConnectionQueryNormalizer.pageSize(1001));
        assertEquals(1000, InfrastructureConnectionQueryNormalizer.pageSize(Integer.MAX_VALUE));
    }

    @Test
    void sortOrderBounds() {
        assertEquals("desc", InfrastructureConnectionQueryNormalizer.sortOrder("DESC "));
        assertEquals("desc", InfrastructureConnectionQueryNormalizer.sortOrder(" desc\t"));
        assertEquals("desc", InfrastructureConnectionQueryNormalizer.sortOrder("desc"));
        // 非方向串（含排序键名/注入尝试）一律收敛 asc
        assertEquals("asc", InfrastructureConnectionQueryNormalizer.sortOrder("name"));
        assertEquals("asc", InfrastructureConnectionQueryNormalizer.sortOrder(null));
        assertEquals("asc", InfrastructureConnectionQueryNormalizer.sortOrder(""));
        assertEquals("asc", InfrastructureConnectionQueryNormalizer.sortOrder(
                "desc; drop table"));
    }

    @Test
    void normalizeKeepsValidBoundsAndRejectsOverflowPage() {
        InfrastructureConnectionQuery edge = new InfrastructureConnectionQuery();
        edge.setPageNum(10_000);
        edge.setPageSize(100);
        InfrastructureConnectionQuery normalized =
                InfrastructureConnectionQueryNormalizer.normalize(edge);
        assertEquals(10_000, normalized.getPageNum());
        assertEquals(100, normalized.getPageSize());

        InfrastructureConnectionQuery overflow = new InfrastructureConnectionQuery();
        overflow.setPageNum(10_001);
        assertEquals("分页页码超出上限", assertThrows(BizException.class,
                () -> InfrastructureConnectionQueryNormalizer.normalize(overflow))
                .getMessage());

        // null query → 默认契约（pageNum=1/pageSize=20/name/asc）
        InfrastructureConnectionQuery defaults =
                InfrastructureConnectionQueryNormalizer.normalize(null);
        assertEquals(1, defaults.getPageNum());
        assertEquals(20, defaults.getPageSize());
        assertEquals("name", defaults.getSortBy());
        assertEquals("asc", defaults.getSortOrder());
    }
}

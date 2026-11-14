package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Task 6 组装契约：检索投影链路的白名单下推（Router 片段）与 1 起页码 offset 数学。
 * 纯 JVM——不触 mapper/SQL，锁定 Service 组装层契约。
 */
class ResourceSearchProjectionTest {

    @Test
    void searchAssemblesProjectionQueryWithWhitelistPushdown() {
        SearchQueryRouter.Filters f = new SearchQueryRouter.Filters(
                null, null, Arrays.asList("qa"), null, Arrays.asList(
                        "a3f5b7c9d1e2f3a4b5c6d7e8f9a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e",
                        "b7c9d1e2f3a4b5c6d7e8f9a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e6f7a8b9"));
        SearchQueryRouter.Routed r = SearchQueryRouter.route("bond", null, f);
        assertTrue(r.whereSql.contains("search_text ||| 'bond'"));
        assertTrue(r.whereSql.contains("logical_identity in ("
                + "'a3f5b7c9d1e2f3a4b5c6d7e8f9a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e',"
                + "'b7c9d1e2f3a4b5c6d7e8f9a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e6f7a8b9')"));
        assertTrue(r.whereSql.contains("('qa' = any(environments))"));
        assertEquals("pdb.score(id) desc", r.orderBySql);
    }

    @Test
    void offsetMathIsOneBased() {
        assertEquals(0, InfrastructureResourceLocatorServiceImpl.offsetOf(1, 20));
        assertEquals(20, InfrastructureResourceLocatorServiceImpl.offsetOf(2, 20));
        assertEquals(380, InfrastructureResourceLocatorServiceImpl.offsetOf(20, 20));
        // 页码/页大小下界钳 1：非法输入按第 1 页语义处理，不产生负 offset
        assertEquals(0, InfrastructureResourceLocatorServiceImpl.offsetOf(0, 20));
        assertEquals(0, InfrastructureResourceLocatorServiceImpl.offsetOf(-3, 20));
    }
}

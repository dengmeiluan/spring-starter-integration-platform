package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 跨环境定位的环境过滤（2026-11-27）：`tableMetadata` / `detailPanels` 带 environment 时
 * 只在目标环境的位置里选——这是「生产这张表多少行、和测试差多少」可靠的前提。
 *
 * <p>四条不变量：null/空不过滤（原 fail-over 行为零变化）；大小写不敏感命中；
 * 未标环境的位置**不冒充**任何环境；无匹配返回空（调用方转 SOURCE_DISABLED）。</p>
 */
class EnvironmentLocationFilterTest {

    @Test
    void nullOrBlankEnvironmentKeepsOriginalList() {
        List<InfrastructureResourceCatalog> locations = locations("qa", "prod");
        assertSame(locations,
                InfrastructureResourceLocatorServiceImpl.filterLocationsByEnvironment(locations, null));
        assertSame(locations,
                InfrastructureResourceLocatorServiceImpl.filterLocationsByEnvironment(locations, "  "));
    }

    @Test
    void filtersToRequestedEnvironmentCaseInsensitively() {
        List<InfrastructureResourceCatalog> filtered =
                InfrastructureResourceLocatorServiceImpl.filterLocationsByEnvironment(
                        locations("qa", "prod"), "PROD");
        assertEquals(1, filtered.size());
        assertEquals("prod", filtered.get(0).getEnvironment());
    }

    @Test
    void unlabeledLocationNeverMatchesExplicitEnvironment() {
        // 未标环境（null/空白）的位置不属于任何环境，不能拿它冒充生产或测试。
        List<InfrastructureResourceCatalog> filtered =
                InfrastructureResourceLocatorServiceImpl.filterLocationsByEnvironment(
                        locations(null, "  ", "qa"), "qa");
        assertEquals(1, filtered.size());
        assertEquals("qa", filtered.get(0).getEnvironment());
    }

    @Test
    void noMatchingEnvironmentYieldsEmptyForCallerToFailClosed() {
        assertTrue(InfrastructureResourceLocatorServiceImpl.filterLocationsByEnvironment(
                locations("qa", "uat"), "prod").isEmpty());
    }

    private static List<InfrastructureResourceCatalog> locations(String... environments) {
        List<InfrastructureResourceCatalog> list = new ArrayList<>();
        for (String environment : environments) {
            InfrastructureResourceCatalog row = new InfrastructureResourceCatalog();
            row.setEnvironment(environment);
            list.add(row);
        }
        return list;
    }
}

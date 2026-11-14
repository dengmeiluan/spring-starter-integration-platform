package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;

/** 规格 DoD：内存检索零残留——类删除即通过；死索引与死开关同步退役守卫。 */
class MemoryRetirementTest {
    @Test
    void logicalGroupQueryEngineIsRetired() {
        assertThrows(ClassNotFoundException.class,
                () -> Class.forName("io.github.dengmeiluan.infra.catalog.LogicalGroupQueryEngine"));
    }

    /** 2.0.0：memory-search-enabled 开关已移除——投影是唯一检索路径，维护链无条件装配。 */
    @Test
    void resourceCatalogPropertiesExposeNoMemorySearchToggle() throws Exception {
        assertThrows(NoSuchFieldException.class, () -> Class.forName(
                        "io.github.dengmeiluan.infra.config.InfrastructureModuleProperties$ResourceCatalog")
                .getDeclaredField("memorySearchEnabled"));
    }

    /** 2.0.0/V6：死索引 idx_infra_logical_group_search_sort 退役脚本存在且幂等（DROP INDEX IF EXISTS）。 */
    @Test
    void v6RetiresDeadLogicalGroupSearchIndexIdempotently() throws IOException {
        String sql = new String(Files.readAllBytes(Paths.get(
                "src/main/resources/infra-schema-pg/V6__drop_dead_logical_group_search_index.sql")),
                StandardCharsets.UTF_8);
        assertTrue(sql.contains("DROP INDEX IF EXISTS idx_infra_logical_group_search_sort"));
    }
}

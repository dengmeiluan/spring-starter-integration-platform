package io.github.dengmeiluan.infra.schema;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V34MigrationSqlTest {

    @Test
    void addsIdempotentCoveringIndexesWithoutDestructiveDdlOrAnotherBm25Index() throws Exception {
        String sql = StreamUtils.copyToString(
                new ClassPathResource("infra-schema-pg/V34__perf_covering_indexes_and_rollups.sql")
                        .getInputStream(),
                StandardCharsets.UTF_8);
        String normalized = sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");

        assertTrue(normalized.contains("create index if not exists idx_infra_resource_catalog_active_product_identity"));
        assertTrue(normalized.contains("catalog_origin, active, product_type, logical_identity"));
        assertTrue(normalized.contains("create index if not exists idx_infra_source_registry_authz"));
        assertTrue(normalized.contains("create index if not exists idx_infra_logical_group_product_identity"));
        assertTrue(normalized.contains("create index if not exists idx_infra_resource_search_doc_stats_cover"));
        assertTrue(normalized.contains("create index if not exists idx_infra_unified_search_config_scope on infra_unified_search_doc (object_type, lower(environment), namespace_id)"));
        assertTrue(normalized.contains("create index if not exists idx_infra_unified_search_link_type on infra_unified_search_doc (object_type, lower(environment))"));
        assertTrue(normalized.contains("alter table if exists infra_unified_search_doc alter column object_key type varchar(768)"));
        assertTrue(normalized.indexOf("alter table if exists infra_unified_search_doc")
                < normalized.indexOf("idx_infra_unified_search_config_scope"),
                "Widen object_key before creating indexes referencing it");
        assertFalse(normalized.contains("title, subtitle"),
                "Avoid packing wide VARCHAR(512) title/subtitle into PG B-tree keys (2,704-byte tuple ceiling)");
        assertFalse(normalized.contains("namespace_id, object_key)"),
                "Avoid packing VARCHAR(768) object_key into PG B-tree keys (2,704-byte tuple ceiling)");
        assertFalse(normalized.contains("drop table"));
        assertFalse(normalized.contains("truncate "));
        assertFalse(normalized.contains("delete from"));
        assertFalse(normalized.contains("using bm25"),
                "V30 already owns the only BM25 index on infra_unified_search_doc");
    }

    @Test
    void coordinateColumnWideningIsRepeatableInTheH2CompatibilityMode() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:v34_" + System.nanoTime()
                        + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE infra_unified_search_doc (object_key VARCHAR(256))");
        String sql = "ALTER TABLE IF EXISTS infra_unified_search_doc "
                + "ALTER COLUMN object_key TYPE VARCHAR(768)";

        jdbc.execute(sql);
        jdbc.execute(sql);

        String coordinate = "x".repeat(300);
        jdbc.update("INSERT INTO infra_unified_search_doc (object_key) VALUES (?)", coordinate);
        Integer storedLength = jdbc.queryForObject(
                "SELECT CHAR_LENGTH(object_key) FROM infra_unified_search_doc", Integer.class);
        assertTrue(storedLength != null && storedLength.intValue() == coordinate.length());
    }
}

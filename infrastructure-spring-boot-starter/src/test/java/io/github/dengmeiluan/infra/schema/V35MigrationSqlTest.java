package io.github.dengmeiluan.infra.schema;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V35MigrationSqlTest {

    private static final Map<String, String> PREVIOUS_MIGRATION_HASHES = Map.of(
            "V28__mcp_and_audit_tables.sql", "F0C1CAE5525966A51755970CDDBD83FE70872F2E6EE22A3D0CC54726E35D4D5D",
            "V29__config_snapshot_and_dependency_graph.sql", "78B1E6FCD97610E12E5184E4066E02D0C510A7895F75306FC380304789CF91A8",
            "V30__unified_search_expand_types.sql", "D854F6771E9B7197FA0CA23E59A2B7CEEF79479A7D8CD6CDB0201E9EB19F1A82",
            "V31__unified_search_exact_prefix_indexes.sql", "6C52CFEFB6A931F6947CB17116F12BEE8CDE8C8690A8062CE8E85252AC485643",
            "V32__shedlock_and_audit_indexes.sql", "050A083F3C334501540D873DE9E6AA1531AD0AC23ADA7DE9B626551188441286",
            "V33__mcp_key_bucket4j_state.sql", "16F81A510445D7B520782802A887CDFB58FB0587A8503E65C9ACE7FA1EB5B500",
            "V34__perf_covering_indexes_and_rollups.sql", "343751C7546D3F1A24C36D3A308E7D931E0E8166F7160CC09B6C6A2F53F60044");

    @Test
    void addsRepeatableSourceCountBackfillAndNarrowIndexes() throws Exception {
        String sql = migrationSql();
        String normalized = sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");

        assertTrue(normalized.contains("set local lock_timeout = '10s'"));
        assertTrue(normalized.contains("add column if not exists source_count integer not null default 1"));
        assertTrue(normalized.contains("count(distinct source_key) as source_count"));
        assertTrue(normalized.contains("source_count is distinct from active_sources.source_count"));
        assertTrue(normalized.contains("set source_count = g.source_count"));
        assertTrue(normalized.contains("d.source_count is distinct from g.source_count"));
        assertTrue(normalized.contains("create index if not exists idx_infra_resource_search_doc_stats_v35"));
        assertTrue(normalized.contains("(catalog_origin, product_type, source_count) include (logical_identity, member_count, structure_status)"));
        assertFalse(normalized.contains("idx_infra_resource_catalog_active_missing"),
                "V35 must not create unused partial index on 2M-row infra_resource_catalog");
        assertFalse(normalized.contains("using bm25"), "V35 must not add another BM25 index");

        for (String indexSql : normalized.split(";")) {
            if (indexSql.contains("create index")) {
                assertFalse(indexSql.contains("varchar(512)") || indexSql.contains("varchar(768)"),
                        "V35 B-tree indexes must not use wide VARCHAR keys");
                assertFalse(indexSql.contains("name_exact") || indexSql.contains("display_name"),
                        "V35 covering index must retain narrow keys");
            }
        }
    }

    @Test
    void sourceCountColumnMigrationStatementsAreRepeatableInH2PostgreSqlMode() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:v35_" + System.nanoTime()
                        + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE infra_resource_logical_group (logical_identity VARCHAR(64))");
        jdbc.execute("CREATE TABLE infra_resource_search_doc (logical_identity VARCHAR(64))");

        jdbc.execute("ALTER TABLE IF EXISTS infra_resource_logical_group "
                + "ADD COLUMN IF NOT EXISTS source_count INTEGER NOT NULL DEFAULT 1");
        jdbc.execute("ALTER TABLE IF EXISTS infra_resource_logical_group "
                + "ADD COLUMN IF NOT EXISTS source_count INTEGER NOT NULL DEFAULT 1");
        jdbc.execute("ALTER TABLE IF EXISTS infra_resource_search_doc "
                + "ADD COLUMN IF NOT EXISTS source_count INTEGER NOT NULL DEFAULT 1");
        jdbc.execute("ALTER TABLE IF EXISTS infra_resource_search_doc "
                + "ADD COLUMN IF NOT EXISTS source_count INTEGER NOT NULL DEFAULT 1");
        jdbc.update("INSERT INTO infra_resource_logical_group (logical_identity) VALUES ('group-1')");

        assertEquals(Integer.valueOf(1), jdbc.queryForObject(
                "SELECT source_count FROM infra_resource_logical_group", Integer.class));
    }

    @Test
    void previousMigrationsV28ThroughV34RemainByteForByteUnchanged() throws Exception {
        for (Map.Entry<String, String> expected : PREVIOUS_MIGRATION_HASHES.entrySet()) {
            byte[] bytes = new ClassPathResource("infra-schema-pg/" + expected.getKey())
                    .getInputStream().readAllBytes();
            assertEquals(expected.getValue(), sha256(bytes), expected.getKey());
        }
    }

    private static String migrationSql() throws Exception {
        return StreamUtils.copyToString(
                new ClassPathResource("infra-schema-pg/V35__perf_source_count_and_reconciliation_index.sql")
                        .getInputStream(),
                StandardCharsets.UTF_8);
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().withUpperCase().formatHex(
                MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}

package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureUnifiedSearchPgNativeTest {

    @Test
    void v28V29V30MigrationsDefinePgNativeExtremePerformanceIndexesAndConstraints() throws Exception {
        String v28 = readResource("infra-schema-pg/V28__mcp_and_audit_tables.sql");
        assertTrue(v28.contains("fillfactor = 80"), "V28 infra_mcp_key must use fillfactor=80 for HOT updates");
        assertTrue(v28.contains("allow_write BOOLEAN"), "V28 must include explicit allow_write column");
        assertTrue(v28.contains("INCLUDE (tool, action, ok, ms)"), "V28 must define covering index on infra_mcp_call");
        assertTrue(v28.contains("USING bm25"), "V28 must define pg_search bm25 index");

        String v29 = readResource("infra-schema-pg/V29__config_snapshot_and_dependency_graph.sql");
        assertTrue(v29.contains("CREATE TABLE IF NOT EXISTS infra_config_snapshot"));
        assertTrue(v29.contains("CREATE TABLE IF NOT EXISTS infra_dependency_edge"));
        assertTrue(v29.contains("referenced_hosts"));
        assertTrue(v29.contains("INCLUDE (data_id, nacos_md5, content_size_bytes, has_secrets)"));
        assertTrue(v29.contains("INCLUDE (edge_type, target_type, target_key"));
        assertTrue(v29.contains("USING bm25"));

        String v30 = readResource("infra-schema-pg/V30__unified_search_expand_types.sql");
        assertTrue(v30.contains("'CONFIG'"));
        assertTrue(v30.contains("'MCP_KEY'"));
        assertTrue(v30.contains("namespace_id"));
        assertTrue(v30.contains("USING bm25"));
    }

    private static String readResource(String path) throws Exception {
        ClassPathResource res = new ClassPathResource(path);
        return StreamUtils.copyToString(res.getInputStream(), StandardCharsets.UTF_8);
    }
}

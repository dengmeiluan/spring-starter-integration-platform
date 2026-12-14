package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;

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

    @Test
    void v31GuardsPgTrgmBeforeTrigramIndexesWithActionablePrivilegeFailure() throws Exception {
        String v31 = readResource("infra-schema-pg/V31__unified_search_exact_prefix_indexes.sql");
        int guardStart = v31.indexOf("DO $$");
        int guardEnd = v31.indexOf("$$;", guardStart);
        assertTrue(guardStart >= 0 && guardEnd > guardStart, "V31 必须包含完整扩展守卫块");
        String guard = v31.substring(guardStart, guardEnd);
        assertTrue(guard.contains("IF NOT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_trgm')"));
        assertTrue(guard.contains("CREATE EXTENSION IF NOT EXISTS pg_trgm;"));
        assertTrue(guard.contains("EXCEPTION WHEN insufficient_privilege THEN"));
        assertTrue(guard.contains("RAISE EXCEPTION 'Flyway V31 requires PostgreSQL extension pg_trgm (please ask DBA to run: CREATE EXTENSION pg_trgm;)'"));
        assertTrue(guard.contains("JOIN pg_namespace n ON n.oid = e.extnamespace"),
                "V31 必须动态解析 pg_trgm 实际安装 schema（兼容非 public 扩展 schema）");
        assertTrue(guard.contains("set_config(") && guard.contains("'search_path'"),
                "V31 必须在当前迁移事务内临时追加 pg_trgm 所在 schema 到 search_path");
        assertFalse(guard.contains("WHEN OTHERS"), "其他迁移故障必须继续抛出");
        assertTrue(guardEnd < v31.indexOf("gin_trgm_ops"), "扩展前置必须在 GIN 索引之前执行");
    }

    @Test
    void v31DefinesIdempotentExactPrefixAndTrigramIndexes() throws Exception {
        String v31 = readResource("infra-schema-pg/V31__unified_search_exact_prefix_indexes.sql")
                .toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ");
        String[] indexes = {
                "create index if not exists idx_infra_unified_search_exact on infra_unified_search_doc (object_type, lower(object_key))",
                "create index if not exists idx_infra_unified_search_title_exact on infra_unified_search_doc (object_type, lower(title))",
                "create index if not exists idx_infra_unified_search_key_prefix on infra_unified_search_doc (lower(object_key) text_pattern_ops)",
                "create index if not exists idx_infra_unified_search_title_prefix on infra_unified_search_doc (lower(title) text_pattern_ops)",
                "create index if not exists idx_infra_cfg_snap_data_id_lower on infra_config_snapshot (lower(data_id) text_pattern_ops)",
                "create index if not exists idx_infra_cfg_snap_data_id_trgm on infra_config_snapshot using gin (lower(data_id) gin_trgm_ops)",
                "create index if not exists idx_infra_cfg_snap_content_trgm on infra_config_snapshot using gin (lower(content_masked) gin_trgm_ops)"
        };
        for (String index : indexes) {
            assertTrue(v31.contains(index), "V31 缺少索引定义: " + index);
        }
        assertEquals(7, occurrences(v31, "create index if not exists "),
                "V31 必须恰好包含七条 IF NOT EXISTS 索引语句");
        assertEquals(7, occurrences(v31, "create index "),
                "V31 不能包含非幂等 CREATE INDEX 语句");
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int offset = 0;
        while ((offset = text.indexOf(needle, offset)) >= 0) {
            count++;
            offset += needle.length();
        }
        return count;
    }

    private static String readResource(String path) throws Exception {
        ClassPathResource res = new ClassPathResource(path);
        return StreamUtils.copyToString(res.getInputStream(), StandardCharsets.UTF_8);
    }
}

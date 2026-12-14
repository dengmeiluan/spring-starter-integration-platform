package io.github.dengmeiluan.infra.schema;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V32MigrationSqlTest {

    @Test
    void definesShedLockAndIndexOnlyMetadataAndAuditIndexesIdempotently() throws Exception {
        String sql = StreamUtils.copyToString(
                new ClassPathResource("infra-schema-pg/V32__shedlock_and_audit_indexes.sql").getInputStream(),
                StandardCharsets.UTF_8);
        String normalized = sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        assertTrue(normalized.contains("create table if not exists shedlock ("));
        assertTrue(normalized.contains("name varchar(64) primary key"));
        assertTrue(normalized.contains("lock_until timestamp not null"));
        assertTrue(normalized.contains("locked_at timestamp not null"));
        assertTrue(normalized.contains("locked_by varchar(255) not null"));
        assertTrue(normalized.contains("create index if not exists idx_infra_sec_audit_request_at"));
        assertTrue(normalized.contains("create index if not exists idx_infra_sec_audit_guard_at"));
        assertTrue(normalized.contains("create index if not exists idx_infra_sec_audit_owner_at"));
        assertTrue(normalized.contains("create index if not exists idx_infra_cfg_snap_coordinate_metadata"));
        assertTrue(normalized.contains("include (nacos_md5, has_secrets, line_count)"));
        assertTrue(normalized.contains("drop index if exists idx_infra_sec_audit_bm25;"),
                "pg_search 单表仅允许一个 BM25 索引，V32 必须先幂等移除 V28 窄索引再建全字段超集索引");
        assertTrue(normalized.contains("create index if not exists idx_infra_sec_audit_bm25_all"));
        assertTrue(normalized.contains("channel, outcome, domain, environment, risk_level"));
        assertFalse(normalized.contains("drop table"));
    }
}

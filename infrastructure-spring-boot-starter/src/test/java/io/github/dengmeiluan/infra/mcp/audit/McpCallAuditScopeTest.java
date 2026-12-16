package io.github.dengmeiluan.infra.mcp.audit;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-20 G4②：调用留档的 credential_scope 快照列（调用时刻该 key 的口径）。
 *
 * <p>为什么留档要带口径快照：口径可以原地改（PUT /keys/{id}），事后复盘
 * 「这批调用当时看得到多深的凭据坐标」时，只看 key 当前档会答错——快照列在调用
 * 落账时定格，改口径不影响历史行的解释。升级前的存量行读回 null（诚实，
 * 与 argsDigest 同判：null 是「当时没记」，不是「full」）。
 */
class McpCallAuditScopeTest {

    private static int counter = 0;

    private static DataSource dataSource() {
        counter++;
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl("jdbc:h2:mem:mcp_call_scope_" + counter
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    private static McpCallAudit audit(String keyId, String credentialScope) {
        McpCallAudit record = new McpCallAudit();
        record.setMethod("tools/call");
        record.setTool("infra_connections");
        record.setAt(1_700_000_000_000L);
        record.setOk(true);
        record.setMs(5L);
        record.setBillable(true);
        record.setRequestId("req-scope");
        record.setTransport("streamable-http");
        record.setHttp("POST /mcp");
        record.setKeyId(keyId);
        record.setKeyName("scoped-key");
        record.setCredentialScope(credentialScope);
        return record;
    }

    // ───────────────────────── 记录形状 / REST 透出 ─────────────────────────

    @Test
    void toMapCarriesCredentialScopeSnapshot() {
        Map<String, Object> row = audit("k1", "endpoint-account").toMap();
        assertEquals("endpoint-account", row.get("credentialScope"),
                "calls 行透出调用时刻的口径快照（面板/REST 直接读）");
    }

    @Test
    void toMapLeavesScopeNullForLegacyRowsInsteadOfForgingFull() {
        assertNull(audit("k1", null).toMap().get("credentialScope"),
                "升级前存量行 credentialScope 读回 null——null 是「当时没记」，"
                        + "不伪造 full（与 argsDigest 同判例）");
    }

    // ───────────────────────── JDBC 档往返 / 存量补列 ─────────────────────────

    @Test
    void jdbcRoundTripsCredentialScope() {
        JdbcMcpCallAuditStore store = new JdbcMcpCallAuditStore(dataSource());
        store.append(audit("k1", "meta"));
        store.append(audit(null, "full"));

        List<McpCallAudit> rows = store.list(null, 10);
        assertEquals("full", rows.get(0).getCredentialScope(), "yml key 的口径也随行留档（keyId=null）");
        assertEquals("meta", rows.get(1).getCredentialScope(),
                "JDBC 档：credential_scope 列整行往返不丢（丢了=复盘时口径错档）");
    }

    /**
     * 存量表升级路径（判例同 args_digest）：CREATE TABLE IF NOT EXISTS 不会给已存在的
     * 旧表补列，没这列的旧表会让 INSERT 整体失败——失败被 Recorder 吞掉只 WARN，
     * 等于升级后审计静默全丢。先按旧 schema（无 credential_scope）建表再构造 store，
     * 证明补列后带口径的写入/读回在新旧两代表上都通。
     */
    @Test
    void legacyTableWithoutCredentialScopeIsAlteredAndRoundTrips() {
        DataSource dataSource = dataSource();
        new JdbcTemplate(dataSource).execute("CREATE TABLE IF NOT EXISTS infra_mcp_call ("
                + "id VARCHAR(64) NOT NULL PRIMARY KEY,"
                + "method VARCHAR(96),"
                + "tool VARCHAR(96),"
                + "at_ms BIGINT NOT NULL,"
                + "ok BOOLEAN,"
                + "ms BIGINT NOT NULL,"
                + "billable BOOLEAN,"
                + "request_id VARCHAR(128),"
                + "ip VARCHAR(64),"
                + "remote_ip VARCHAR(64),"
                + "ua VARCHAR(255),"
                + "http VARCHAR(160),"
                + "origin VARCHAR(160),"
                + "transport VARCHAR(32),"
                + "key_id VARCHAR(64),"
                + "key_name VARCHAR(128),"
                + "args_digest VARCHAR(512))");

        // 构造即触发 ensureSchema → ALTER TABLE ADD COLUMN credential_scope（幂等）
        JdbcMcpCallAuditStore store = new JdbcMcpCallAuditStore(dataSource);
        store.append(audit("k1", "endpoint"));

        List<McpCallAudit> rows = store.list(null, 10);
        assertEquals(1, rows.size());
        assertEquals("endpoint", rows.get(0).getCredentialScope(),
                "旧表补列后，带口径的新行必须能写读往返");
    }

    @Test
    void createTableSqlDeclaresCredentialScopeColumn() {
        assertTrue(JdbcMcpCallAuditStore.CREATE_TABLE_SQL.contains("credential_scope"),
                "新建表 DDL 直接含 credential_scope（新宿主不带历史债）");
        assertTrue(JdbcMcpCallAuditStore.CREATE_TABLE_SQL.contains(
                "credential_scope VARCHAR(32)"),
                "列宽与 JdbcMcpKeyStore.credential_scope 同款 VARCHAR(32)（四档 wire 名最长 16）");
    }
}

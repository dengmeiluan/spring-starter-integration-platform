package io.github.dengmeiluan.infra.mcp.key;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JDBC 档：幂等建表 + 整记录往返（含 JSON 账本字段）。
 *
 * <p>用 H2（PostgreSQL 模式）而不是真 PG：本测试要证明的是**方言中立的 DDL 与映射**，
 * 不是 PG 特性。真 PG 上的行为由宿主的实机启动冒烟覆盖（README 自检第 4 步）。
 */
class McpJdbcKeyStoreTest {

    private static int counter = 0;

    private static DataSource dataSource() {
        // 每个测试独立库名：CREATE TABLE IF NOT EXISTS 的幂等性单独由别的用例证明，
        // 这里要的是「干净起点」，否则用例之间会互相看到对方的记录
        counter++;
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl("jdbc:h2:mem:mcp_key_" + counter
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    private static McpKeyRecord record(String id, String hash) {
        McpKeyRecord record = new McpKeyRecord();
        record.setId(id);
        record.setPrefix("infra_mcp_abcd");
        record.setName("jdbc-key");
        record.setOwner("alice");
        record.setRole("OPERATOR");
        record.setKeyHash(hash);
        record.setSecretEncrypted("v1:ZW5jcnlwdGVk");
        record.setAllowedTools(Arrays.asList("infra_connections"));
        record.setPermissions(Arrays.asList("infra:connection:view"));
        record.setRequestsPerMinute(30);
        record.setDailyQuota(100L);
        record.setMonthlyQuota(1000L);
        record.setCreatedAt(1_700_000_000_000L);
        record.setExpiresAt(0L);
        return record;
    }

    @Test
    void schemaCreationIsIdempotent() {
        DataSource dataSource = dataSource();
        new JdbcMcpKeyStore(dataSource, new ObjectMapper());
        // 第二次「启动」必须不抛（宿主重启/多实例并发启动的真实场景）
        JdbcMcpKeyStore second = new JdbcMcpKeyStore(dataSource, new ObjectMapper());
        assertEquals(0, second.list().size());
    }

    /**
     * 2026-11-21 波8：scope_overrides 列（JSON 数组文本）的整记录往返——旧库升级路径
     * 由 ensureColumn 幂等补列（判例同 field_allowlist/namespaces），这里证「写了能读回、
     * 读回的形状逐字一致、null 保持 null（不启用不是空清单的第二态）」。
     */
    @Test
    void scopeOverridesRoundTripThroughJsonColumn() {
        JdbcMcpKeyStore store = new JdbcMcpKeyStore(dataSource(), new ObjectMapper());
        McpKeyRecord record = record("k-ov", "hash-ov");
        Map<String, Object> match = new LinkedHashMap<String, Object>();
        match.put("productType", "MYSQL");
        Map<String, Object> entry = new LinkedHashMap<String, Object>();
        entry.put("match", match);
        entry.put("fieldAllowlist", Arrays.asList("url", "host"));
        entry.put("expiresAt", "2999-01-01T00:00:00Z");
        record.setScopeOverrides(Arrays.asList(entry));
        store.create(record);

        McpKeyRecord loaded = store.findById("k-ov");
        List<Map<String, Object>> overrides = loaded.getScopeOverrides();
        assertEquals(1, overrides.size(), "JSON 列往返不丢条目");
        assertEquals("MYSQL", ((Map<?, ?>) overrides.get(0).get("match")).get("productType"));
        assertEquals(Arrays.asList("url", "host"), overrides.get(0).get("fieldAllowlist"));
        assertEquals("2999-01-01T00:00:00Z", overrides.get(0).get("expiresAt"));

        // 清空（null）：落库形态与「不启用」一致，不是空数组的第二态
        loaded.setScopeOverrides(null);
        store.update(loaded);
        assertNull(store.findById("k-ov").getScopeOverrides(), "null 清空后读回仍为 null");

        // 未设置覆盖的 key（存量形状）：读回 null（ensureColumn 补的列缺省即 null）
        store.create(record("k-plain", "hash-plain"));
        assertNull(store.findById("k-plain").getScopeOverrides());
    }

    @Test
    void createFindByHashUpdateAndRevokeRoundTrip() {
        JdbcMcpKeyStore store = new JdbcMcpKeyStore(dataSource(), new ObjectMapper());
        McpKeyRecord record = record("k1", "hash-1");
        store.create(record);

        McpKeyRecord loaded = store.findById("k1");
        assertNotNull(loaded);
        assertEquals("jdbc-key", loaded.getName());
        assertEquals("alice", loaded.getOwner());
        assertEquals("OPERATOR", loaded.getRole());
        assertEquals(Arrays.asList("infra_connections"), loaded.getAllowedTools());
        assertEquals(Arrays.asList("infra:connection:view"), loaded.getPermissions());
        assertEquals(30, loaded.getRequestsPerMinute());
        assertEquals(100L, loaded.getDailyQuota());
        assertTrue(loaded.isEnabled());
        assertTrue(loaded.isUsable(1_700_000_000_500L));

        assertEquals("k1", store.findByHash("hash-1").getId());
        assertNull(store.findByHash("hash-unknown"));

        // 账本字段往返：这些是 JSON 列，最容易在映射上悄悄丢数据
        record.getToolCounts().put("infra_connections", Long.valueOf(3L));
        record.getDailyCounts().put("2023-11-14", Long.valueOf(3L));
        Map<String, Object> audit = new LinkedHashMap<String, Object>();
        audit.put("action", "create");
        record.getAuditLog().add(audit);
        Map<String, Object> call = new LinkedHashMap<String, Object>();
        call.put("tool", "infra_connections");
        call.put("ok", Boolean.TRUE);
        record.getRecentCalls().add(call);
        record.setRequestCount(3L);
        record.setLastTool("infra_connections");
        record.setWindowStart(1_700_000_000_000L);
        record.setWindowCount(3L);
        record.setDayKey("2023-11-14");
        record.setDayCount(3L);
        record.setMonthKey("2023-11");
        record.setMonthCount(3L);
        store.recordCall(record);

        McpKeyRecord reloaded = store.findById("k1");
        assertEquals(Long.valueOf(3L), reloaded.getToolCounts().get("infra_connections"));
        assertEquals(Long.valueOf(3L), reloaded.getDailyCounts().get("2023-11-14"));
        assertEquals("create", reloaded.getAuditLog().get(0).get("action"));
        assertEquals("infra_connections", reloaded.getRecentCalls().get(0).get("tool"));
        assertEquals(3L, reloaded.getRequestCount());
        assertEquals(3L, reloaded.getWindowCount());
        assertEquals("2023-11-14", reloaded.getDayKey());
        assertEquals("2023-11", reloaded.getMonthKey());

        McpKeyRecord revoked = store.revoke("k1", 1_700_000_100_000L);
        assertNotNull(revoked);
        assertFalse(revoked.isEnabled());
        assertEquals(1_700_000_100_000L, revoked.getRevokedAt());
        assertNull(store.revoke("missing", 1L), "撤销不存在的 id 返回 null（不抛异常）");
    }

    @Test
    void rotateReplacesHashSoOldHashNoLongerMatches() {
        JdbcMcpKeyStore store = new JdbcMcpKeyStore(dataSource(), new ObjectMapper());
        McpKeyRecord record = record("k2", "hash-old");
        store.create(record);

        record.setKeyHash("hash-new");
        store.update(record);

        assertNull(store.findByHash("hash-old"), "旧哈希必须查不到——否则旧明文在轮换后仍然可用");
        assertEquals("k2", store.findByHash("hash-new").getId());
    }

    @Test
    void updateOfMissingRowReturnsNull() {
        JdbcMcpKeyStore store = new JdbcMcpKeyStore(dataSource(), new ObjectMapper());
        assertNull(store.update(record("ghost", "hash-x")), "更新不存在的行返回 null（不静默复活）");
    }

    @Test
    void listReturnsNewestFirst() {
        JdbcMcpKeyStore store = new JdbcMcpKeyStore(dataSource(), new ObjectMapper());
        McpKeyRecord older = record("old", "hash-old");
        older.setCreatedAt(1_700_000_000_000L);
        McpKeyRecord newer = record("new", "hash-new");
        newer.setCreatedAt(1_700_000_500_000L);
        store.create(older);
        store.create(newer);

        assertEquals("new", store.list().get(0).getId());
    }

    @Test
    void tableNameIsTheDocumentedOne() {
        DataSource dataSource = dataSource();
        JdbcMcpKeyStore store = new JdbcMcpKeyStore(dataSource, new ObjectMapper());
        store.create(record("k3", "hash-3"));
        Integer rows = new JdbcTemplate(dataSource)
                .queryForObject("SELECT COUNT(*) FROM infra_mcp_key", Integer.class);
        assertEquals(Integer.valueOf(1), rows, "表名固定为 infra_mcp_key（宿主可据此自行加迁移）");
    }

    // ───────────── 2026-11-21：field_allowlist / namespaces 新列 ─────────────

    @Test
    void fieldAllowlistAndNamespacesRoundTripAndLegacyNullKept() {
        DataSource dataSource = dataSource();
        JdbcMcpKeyStore store = new JdbcMcpKeyStore(dataSource, new ObjectMapper());

        // 新字段记录：JSON 数组文本往返（顺序保留）
        McpKeyRecord scoped = record("scoped", "hash-scoped");
        scoped.setCredentialScope("endpoint-account");
        scoped.setFieldAllowlist(Arrays.asList("url", "username"));
        scoped.setNamespaces(Arrays.asList("ns-a", "ns-b"));
        store.create(scoped);
        McpKeyRecord loaded = store.findById("scoped");
        assertEquals(Arrays.asList("url", "username"), loaded.getFieldAllowlist(),
                "字段白名单 JSON 往返不丢（丢了=重启后静默放宽成不限制）");
        assertEquals(Arrays.asList("ns-a", "ns-b"), loaded.getNamespaces(),
                "命名空间作用域 JSON 往返不丢（丢了=重启后静默失去作用域）");
        assertEquals("endpoint-account", loaded.getCredentialScope());

        // 存量记录：null 保持 null（读取侧按不限制解释，不改写落库值）
        McpKeyRecord legacy = record("legacy", "hash-legacy");
        store.create(legacy);
        assertNull(store.findById("legacy").getFieldAllowlist(), "存量行 null 保持 null");
        assertNull(store.findById("legacy").getNamespaces(), "存量行 null 保持 null");

        // 清空（传 null 落库）后再读回仍是 null；直接核列值确认落的是 NULL 而非 "[]" 或 "null"
        scoped.setFieldAllowlist(null);
        scoped.setNamespaces(null);
        store.update(scoped);
        assertNull(store.findById("scoped").getFieldAllowlist(), "清空后读回 null");
        assertNull(store.findById("scoped").getNamespaces(), "清空后读回 null");
        java.util.Map<String, Object> columns = new JdbcTemplate(dataSource).queryForMap(
                "SELECT field_allowlist, namespaces FROM infra_mcp_key WHERE id = ?", "scoped");
        assertNull(columns.get("FIELD_ALLOWLIST"), "落库形态是 NULL（不是空串/[]/null 字面量）");
        assertNull(columns.get("NAMESPACES"), "落库形态是 NULL（不是空串/[]/null 字面量）");
    }

    @Test
    void missingColumnsOnLegacyTableAreReAddedIdempotently() {
        // 模拟「旧表升级」：先建出带新列的表，再把两列 DROP 掉还原成旧形态，
        // 重新构造 store 必须把列补回来（CREATE TABLE IF NOT EXISTS 不会给旧表补列，
        // 补列靠 ALTER 的幂等重试）——补不回来，升级宿主的第一次读写就整体失败。
        DataSource dataSource = dataSource();
        new JdbcMcpKeyStore(dataSource, new ObjectMapper());
        new JdbcTemplate(dataSource).execute("ALTER TABLE infra_mcp_key DROP COLUMN field_allowlist");
        new JdbcTemplate(dataSource).execute("ALTER TABLE infra_mcp_key DROP COLUMN namespaces");

        JdbcMcpKeyStore upgraded = new JdbcMcpKeyStore(dataSource, new ObjectMapper());
        McpKeyRecord record = record("after-upgrade", "hash-up");
        record.setFieldAllowlist(Arrays.asList("url"));
        record.setNamespaces(Arrays.asList("ns-a"));
        upgraded.create(record);
        assertEquals(Arrays.asList("url"), upgraded.findById("after-upgrade").getFieldAllowlist(),
                "旧表补列后新字段可写可读");
        assertEquals(Arrays.asList("ns-a"), upgraded.findById("after-upgrade").getNamespaces());
        // 再构造一次（列已存在）不抛：幂等补列的「duplicate column」路径
        new JdbcMcpKeyStore(dataSource, new ObjectMapper());
        assertEquals(Arrays.asList("url"), upgraded.findById("after-upgrade").getFieldAllowlist());
    }
}

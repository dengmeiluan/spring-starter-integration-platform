package io.github.dengmeiluan.infra.mcp.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 审计存储两档（内存环形 / JDBC）的往返、排序、按 key 过滤与 prune。
 *
 * <p>用 H2（PostgreSQL 模式）证明**方言中立的 DDL 与映射**，与 {@code McpJdbcKeyStoreTest}
 * 同一口径：真 PG 的行为由宿主实机启动冒烟覆盖。
 */
class McpCallAuditStoreTest {

    private static int counter = 0;

    private static DataSource dataSource() {
        counter++;
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl("jdbc:h2:mem:mcp_call_" + counter
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    private static McpCallAudit audit(String method, String tool, String keyId, long at, boolean ok) {
        McpCallAudit record = new McpCallAudit();
        record.setMethod(method);
        record.setTool(tool);
        record.setAt(at);
        record.setOk(ok);
        record.setMs(7L);
        record.setBillable(McpJsonRpcHandlerBillable.isBillable(method));
        record.setRequestId("req-" + at);
        record.setIp("10.0.0.1");
        record.setRemoteIp("127.0.0.1");
        record.setUa("junit");
        record.setHttp("POST /mcp");
        record.setOrigin("http://localhost");
        record.setTransport("streamable-http");
        record.setKeyId(keyId);
        record.setKeyName(keyId == null ? "bootstrap" : "key-" + keyId);
        return record;
    }

    /** 计量口径断言用的小桥（生产实现是 McpJsonRpcHandler.isBillable，包级可见）。 */
    private static final class McpJsonRpcHandlerBillable {
        static boolean isBillable(String method) {
            return "tools/call".equals(method) || "resources/read".equals(method);
        }
    }

    // ───────────────────────── 分页（offset）─────────────────────────

    @Test
    void offsetSkipsNewestRowsOnBothStores() {
        InMemoryMcpCallAuditStore memory = new InMemoryMcpCallAuditStore();
        for (long at = 1000L; at <= 5000L; at += 1000L) {
            memory.append(audit("tools/call", "infra_connections", "k1", at, true));
        }
        assertEquals(5000L, memory.list(null, 2, 0).get(0).getAt(), "第一页从最新开始");
        assertEquals(3000L, memory.list(null, 2, 2).get(0).getAt(), "offset 2 必须跳过最近两条");
        assertTrue(memory.list(null, 2, 10).isEmpty(), "offset 越界返回空，而不是悄悄回到第一页");

        JdbcMcpCallAuditStore jdbc = new JdbcMcpCallAuditStore(dataSource());
        for (long at = 1000L; at <= 5000L; at += 1000L) {
            jdbc.append(audit("tools/call", "infra_connections", "k1", at, true));
        }
        // JDBC 覆盖成真正的 LIMIT ? OFFSET ?：语义必须与默认实现一致
        assertEquals(5000L, jdbc.list(null, 2, 0).get(0).getAt());
        assertEquals(3000L, jdbc.list(null, 2, 2).get(0).getAt(), "JDBC 的 OFFSET 生效");
        assertEquals(1000L, jdbc.list("k1", 2, 4).get(0).getAt(), "按 key 过滤 + offset 同时生效");
        assertTrue(jdbc.list(null, 2, 10).isEmpty(), "JDBC offset 越界同样返回空");
    }
    // ───────────────────────── 内存档 ─────────────────────────

    @Test
    void inMemoryListsNewestFirstAndFiltersByKey() {
        InMemoryMcpCallAuditStore store = new InMemoryMcpCallAuditStore();
        store.append(audit("tools/call", "infra_connections", "k1", 1000L, true));
        store.append(audit("tools/list", "tools/list", null, 2000L, true));
        store.append(audit("resources/read", "infra://connections", "k1", 3000L, true));

        List<McpCallAudit> all = store.list(null, 10);
        assertEquals(3, all.size());
        assertEquals(3000L, all.get(0).getAt(), "必须按时间倒序（最新在最前）");

        List<McpCallAudit> onlyK1 = store.list("k1", 10);
        assertEquals(2, onlyK1.size());
        for (McpCallAudit record : onlyK1) {
            assertEquals("k1", record.getKeyId());
        }

        assertEquals(1, store.list(null, 1).size(), "limit 生效");
    }

    @Test
    void inMemoryIsRingTruncated() {
        InMemoryMcpCallAuditStore store = new InMemoryMcpCallAuditStore();
        for (int index = 0; index < InMemoryMcpCallAuditStore.CAPACITY + 25; index++) {
            store.append(audit("tools/call", "infra_connections", "k1", index, true));
        }
        assertEquals(InMemoryMcpCallAuditStore.CAPACITY, store.size(),
                "环形档必须丢最旧、保住容量上限（无界增长会把 MCP 无关的线上事故变成 OOM）");
        List<McpCallAudit> rows = store.list(null, 1);
        assertEquals(InMemoryMcpCallAuditStore.CAPACITY + 24L, rows.get(0).getAt(),
                "丢的是最旧的一条，最新一条必须在");
    }

    @Test
    void inMemoryPruneRemovesOnlyExpiredRecords() {
        InMemoryMcpCallAuditStore store = new InMemoryMcpCallAuditStore();
        long now = System.currentTimeMillis();
        store.append(audit("tools/call", "infra_connections", "k1", now, true));
        store.append(audit("tools/call", "infra_connections", "k1", now - 10L * 86_400_000L, true));

        int removed = store.prune(7);
        assertEquals(1, removed, "只删超期的（10 天前那条）");
        assertEquals(1, store.size(), "今天那条必须留着");
    }

    // ───────────────────────── JDBC 档 ─────────────────────────

    @Test
    void jdbcSchemaCreationIsIdempotent() {
        DataSource dataSource = dataSource();
        new JdbcMcpCallAuditStore(dataSource);
        // 第二次「启动」必须不抛（宿主重启 / 多实例并发启动的真实场景）
        JdbcMcpCallAuditStore second = new JdbcMcpCallAuditStore(dataSource);
        assertEquals(0, second.count());
    }

    @Test
    void jdbcRoundTripsEveryField() {
        DataSource dataSource = dataSource();
        JdbcMcpCallAuditStore store = new JdbcMcpCallAuditStore(dataSource);
        store.append(audit("resources/read", "infra://connections", "k1", 1_700_000_000_000L, true));

        List<McpCallAudit> rows = store.list(null, 10);
        assertEquals(1, rows.size());
        McpCallAudit row = rows.get(0);
        assertEquals("resources/read", row.getMethod());
        assertEquals("infra://connections", row.getTool());
        assertEquals(1_700_000_000_000L, row.getAt());
        assertTrue(row.isOk());
        assertEquals(7L, row.getMs());
        assertTrue(row.isBillable(), "resources/read 计费（§8.2 计量口径）");
        assertEquals("req-1700000000000", row.getRequestId());
        assertEquals("10.0.0.1", row.getIp());
        assertEquals("127.0.0.1", row.getRemoteIp());
        assertEquals("junit", row.getUa());
        assertEquals("POST /mcp", row.getHttp());
        assertEquals("http://localhost", row.getOrigin());
        assertEquals("streamable-http", row.getTransport());
        assertEquals("k1", row.getKeyId());
        assertEquals("key-k1", row.getKeyName());
    }

    @Test
    void jdbcFiltersByKeyAndOrdersDesc() {
        JdbcMcpCallAuditStore store = new JdbcMcpCallAuditStore(dataSource());
        store.append(audit("tools/call", "infra_connections", "k1", 1000L, true));
        store.append(audit("tools/list", "tools/list", null, 2000L, true));
        store.append(audit("tools/call", "infra_resources", "k1", 3000L, false));

        assertEquals(3, store.list(null, 10).size());
        assertEquals(3000L, store.list(null, 10).get(0).getAt());
        assertEquals(2, store.list("k1", 10).size());
        assertEquals(0, store.list("k2", 10).size(), "未知 key 不返回记录");
    }

    @Test
    void jdbcPruneDeletesOnlyOlderThanRetention() {
        JdbcMcpCallAuditStore store = new JdbcMcpCallAuditStore(dataSource());
        long now = System.currentTimeMillis();
        store.append(audit("tools/call", "infra_connections", "k1", now, true));
        store.append(audit("tools/call", "infra_connections", "k1", now - 8L * 86_400_000L, true));

        assertEquals(1, store.prune(7));
        assertEquals(1, store.count());
    }

    @Test
    void tableNameIsTheDocumentedOne() {
        DataSource dataSource = dataSource();
        new JdbcMcpCallAuditStore(dataSource).append(
                audit("tools/call", "infra_connections", "k1", 1_700_000_000_000L, true));
        Integer rows = new JdbcTemplate(dataSource)
                .queryForObject("SELECT COUNT(*) FROM infra_mcp_call", Integer.class);
        assertEquals(Integer.valueOf(1), rows, "表名固定为 infra_mcp_call（宿主可据此自行加迁移）");
    }

    // ───────────────────────── 记录形状 ─────────────────────────

    @Test
    void toMapCarriesEverySectionC5Field() {
        McpCallAudit record = audit("tools/call", "infra_connections", "k1", 1000L, true);
        Map<String, Object> row = record.toMap();
        for (String field : new String[] {"method", "tool", "at", "ok", "ms", "billable",
                "requestId", "ip", "remoteIp", "ua", "http", "origin", "transport",
                "keyId", "keyName"}) {
            assertTrue(row.containsKey(field), "审计字段缺失：" + field + "（§C.5 字段表）");
        }
        assertEquals("infra_connections", row.get("tool"));
    }

    @Test
    void toolFallsBackToMethodSoNonToolCallsRemainFilterable() {
        McpCallAudit record = audit("initialize", null, null, 1000L, true);
        assertEquals("initialize", record.toMap().get("tool"),
                "tool 为空时回填 method：留空会让它在任何「按工具筛选」下消失");
    }

    @Test
    void serializationIsStableAsJson() throws Exception {
        Map<String, Object> row = audit("tools/call", "infra_connections", "k1", 1000L, true).toMap();
        String json = new ObjectMapper().writeValueAsString(row);
        assertTrue(json.contains("\"requestId\":\"req-1000\""));
        assertNotNull(new ObjectMapper().readTree(json).get("transport"));
        Map<String, Object> extra = new LinkedHashMap<String, Object>();
        extra.put("k", "v");
        assertNull(extra.get("missing"));
    }
}

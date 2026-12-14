package io.github.dengmeiluan.infra.mcp.audit;

import io.github.dengmeiluan.infra.mcp.McpProperties;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpCallAuditBatchWriterTest {

    private static DataSource freshH2() {
        return new DriverManagerDataSource(
                "jdbc:h2:mem:mcp_call_batch_" + UUID.randomUUID().toString().replace("-", "")
                        + ";DB_CLOSE_DELAY=-1",
                "sa", "");
    }

    @Test
    void asyncBatchRecorderBuffersWritesAndFlushesDeterministicallyWithReadYourOwnWrites() {
        JdbcMcpCallAuditStore store = new JdbcMcpCallAuditStore(freshH2());
        long now = 1_760_000_000_000L;
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(store, new McpProperties(), () -> now);
        recorder.setAsyncBatching(true);
        try {
            for (int i = 0; i < 25; i++) {
                McpCallAudit audit = new McpCallAudit();
                audit.setMethod("tools/call");
                audit.setTool(i % 2 == 0 ? "infra_connections" : "infra_resources");
                audit.setAction(i % 2 == 0 ? "list" : "search");
                audit.setAt(now - i * 1_000L);
                audit.setOk(true);
                audit.setMs(15L + i);
                audit.setBillable(true);
                audit.setKeyId(i < 15 ? "k-alpha" : "k-beta");
                audit.setKeyName(i < 15 ? "alpha" : "beta");
                recorder.enqueue(audit);
            }

            // Reading via recorder flushes buffered batch first (read-your-own-writes)
            List<McpCallAudit> alphaRows = recorder.list("k-alpha", 50);
            assertEquals(15, alphaRows.size());
            assertEquals("list", alphaRows.get(0).getAction());

            // SQL aggregation summarizes per-key and global usage accurately
            McpCallAuditStore.KeyUsageSummary alphaSummary = store.summarizeKeyUsage("k-alpha", 7, 5, now);
            assertEquals(15L, alphaSummary.getTotalCalls());
            assertEquals(5, alphaSummary.getRecentCalls().size());
            assertTrue(alphaSummary.getToolCounts().get("infra_connections") >= 7L);

            McpCallAuditStore.KeyUsageSummary globalSummary = store.summarizeKeyUsage(null, 7, 10, now);
            assertEquals(25L, globalSummary.getTotalCalls());
            Map<String, Long> daily = globalSummary.getDailyCounts();
            assertEquals(25L, daily.values().stream().mapToLong(Long::longValue).sum());
        } finally {
            recorder.destroy();
        }
    }
}

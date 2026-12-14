package io.github.dengmeiluan.infra.mcp.key;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpKeyAtomicQuotaAndCacheTest {

    private static DataSource freshH2() {
        return new DriverManagerDataSource(
                "jdbc:h2:mem:mcp_key_atomic_" + UUID.randomUUID().toString().replace("-", "")
                        + ";DB_CLOSE_DELAY=-1",
                "sa", "");
    }

    @Test
    void concurrentReserveQuotaEnforcesExactRpmLimitWithoutOvershoot() throws Exception {
        JdbcMcpKeyStore store = new JdbcMcpKeyStore(freshH2(), new ObjectMapper());
        AtomicLong clock = new AtomicLong(1_760_000_000_000L);
        McpKeyService service = new McpKeyService(
                new McpProperties(), store, new McpSecretCipher("test-master-key-0123456789abcdef"),
                null, null, clock::get, null);

        McpKeySpec spec = new McpKeySpec();
        spec.setName("burst-key");
        spec.setPermissions(Collections.singletonList("infra:connection:view"));
        spec.setRequestsPerMinute(10);
        spec.setDailyQuota(1000L);
        spec.setMonthlyQuota(10000L);
        McpKeyService.Caller caller = new McpKeyService.Caller("alice", new HashSet<String>(
                Arrays.asList("infra:connection:view", "infra:mcp:key:issue", "infra:mcp:key:manage-all")));
        McpKeyService.Issued issued = service.issue(caller, spec);

        ExecutorService pool = Executors.newFixedThreadPool(16);
        AtomicInteger allowed = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        try {
            List<Callable<Void>> tasks = new ArrayList<Callable<Void>>();
            for (int i = 0; i < 32; i++) {
                tasks.add(() -> {
                    McpKeyRecord authed = service.authenticate(issued.getSecret());
                    assertNotNull(authed);
                    try {
                        service.reserveQuota(authed);
                        allowed.incrementAndGet();
                    } catch (McpKeyException ex) {
                        if ("MCP_RATE_LIMITED".equals(ex.getCode())) {
                            rejected.incrementAndGet();
                        } else {
                            throw ex;
                        }
                    }
                    return null;
                });
            }
            for (Future<Void> f : pool.invokeAll(tasks)) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
            service.destroy();
        }

        assertEquals(10, allowed.get(), "Exactly 10 requests should pass RPM=10 under 16-thread contention");
        assertEquals(22, rejected.get(), "Remaining 22 requests must be rate-limited");
    }

    @Test
    void revokedKeyIsImmediatelyRejectedByAtomicQuotaEvenWithinAuthCacheTtl() {
        JdbcMcpKeyStore store = new JdbcMcpKeyStore(freshH2(), new ObjectMapper());
        AtomicLong clock = new AtomicLong(1_760_000_000_000L);
        McpKeyService service = new McpKeyService(
                new McpProperties(), store, new McpSecretCipher("test-master-key-0123456789abcdef"),
                null, null, clock::get, null);
        try {
            McpKeySpec spec = new McpKeySpec();
            spec.setName("cache-race-key");
            spec.setPermissions(Collections.singletonList("infra:connection:view"));
            McpKeyService.Caller caller = new McpKeyService.Caller("alice", new HashSet<String>(
                    Arrays.asList("infra:connection:view", "infra:mcp:key:issue",
                            "infra:mcp:key:revoke", "infra:mcp:key:manage-all")));
            McpKeyService.Issued issued = service.issue(caller, spec);

            // Warm the 5s auth cache
            McpKeyRecord cached = service.authenticate(issued.getSecret());
            assertNotNull(cached);

            // Simulate external/cross-instance revocation directly in DB (bypassing local cache invalidation)
            store.revoke(cached.getId(), clock.get() + 100L);
            clock.addAndGet(500L);

            // Atomic quota check MUST reject revoked key and evict cache (Review Focus #1)
            McpKeyException ex = assertThrows(McpKeyException.class, () -> service.reserveQuota(cached));
            assertEquals("MCP_KEY_REVOKED_OR_EXPIRED", ex.getCode());

            // Subsequent authenticate must also miss/return null
            assertNull(service.authenticate(issued.getSecret()));
        } finally {
            service.destroy();
        }
    }

    @Test
    void explicitAllowWriteColumnPersistsIndependentlyOfBusinessWritePermissions() {
        JdbcMcpKeyStore store = new JdbcMcpKeyStore(freshH2(), new ObjectMapper());
        McpKeyService service = new McpKeyService(
                new McpProperties(), store, new McpSecretCipher("test-master-key-0123456789abcdef"),
                null, null, System::currentTimeMillis, null);
        try {
            McpKeyService.Caller adminCaller = new McpKeyService.Caller("root", new HashSet<String>(
                    Arrays.asList("infra:mcp:overview", "infra:mcp:key:issue",
                            "infra:mcp:key:revoke", "infra:mcp:key:manage-all")));

            // Read-only ADMIN key: manage-all but explicit allowWrite = false
            McpKeySpec roAdminSpec = new McpKeySpec();
            roAdminSpec.setName("ro-admin");
            roAdminSpec.setRole("ADMIN");
            roAdminSpec.setPermissions(Arrays.asList("infra:mcp:overview", "infra:mcp:key:manage-all"));
            roAdminSpec.setAllowWrite(Boolean.FALSE);
            McpKeyService.Issued roIssued = service.issue(adminCaller, roAdminSpec);
            McpKeyRecord roReloaded = store.findById(roIssued.getRecord().getId());
            assertFalse(roReloaded.allowWrite());

            // Write ADMIN key: no business write permissions, explicit allowWrite = true
            McpKeySpec rwAdminSpec = new McpKeySpec();
            rwAdminSpec.setName("rw-admin");
            rwAdminSpec.setRole("ADMIN");
            rwAdminSpec.setPermissions(Arrays.asList("infra:mcp:overview", "infra:mcp:key:manage-all",
                    "infra:mcp:key:issue", "infra:mcp:key:revoke"));
            rwAdminSpec.setAllowWrite(Boolean.TRUE);
            McpKeyService.Issued rwIssued = service.issue(adminCaller, rwAdminSpec);
            McpKeyRecord rwReloaded = store.findById(rwIssued.getRecord().getId());
            assertTrue(rwReloaded.allowWrite());
        } finally {
            service.destroy();
        }
    }

    @Test
    void recordCallCoalescesStatsAndFlushesOnDemand() {
        JdbcMcpKeyStore store = new JdbcMcpKeyStore(freshH2(), new ObjectMapper());
        AtomicLong clock = new AtomicLong(1_760_000_000_000L);
        McpKeyService service = new McpKeyService(
                new McpProperties(), store, new McpSecretCipher("test-master-key-0123456789abcdef"),
                null, null, clock::get, null);
        try {
            McpKeySpec spec = new McpKeySpec();
            spec.setName("coalesce-key");
            spec.setPermissions(Collections.singletonList("infra:connection:view"));
            McpKeyService.Caller caller = new McpKeyService.Caller("alice", new HashSet<String>(
                    Arrays.asList("infra:connection:view", "infra:mcp:key:issue", "infra:mcp:key:manage-all")));
            McpKeyService.Issued issued = service.issue(caller, spec);
            McpKeyRecord record = store.findById(issued.getRecord().getId());

            for (int i = 0; i < 5; i++) {
                clock.addAndGet(10L);
                service.recordCall(record, "infra_connections", i % 2 == 0, 12L);
            }
            service.flushPendingStats();

            McpKeyRecord reloaded = store.findById(record.getId());
            assertEquals("infra_connections", reloaded.getLastTool());
            assertEquals(2L, reloaded.getErrorCount());
            assertEquals(clock.get(), reloaded.getLastUsedAt());
        } finally {
            service.destroy();
        }
    }
}

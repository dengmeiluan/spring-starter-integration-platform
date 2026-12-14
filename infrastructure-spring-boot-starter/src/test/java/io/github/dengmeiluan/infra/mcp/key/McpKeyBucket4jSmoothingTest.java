package io.github.dengmeiluan.infra.mcp.key;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class McpKeyBucket4jSmoothingTest {

    private static DataSource freshH2() {
        return new DriverManagerDataSource(
                "jdbc:h2:mem:mcp_bucket4j_" + UUID.randomUUID().toString().replace("-", "")
                        + ";DB_CLOSE_DELAY=-1",
                "sa", "");
    }

    private static McpKeyService service(McpKeyStore store, AtomicLong clock) {
        return new McpKeyService(new McpProperties(), store,
                new McpSecretCipher("test-master-key-0123456789abcdef"), null, null, clock::get, null);
    }

    private static McpKeyService.Issued issue(McpKeyService service, int rpm, long dailyQuota) {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("bucket-" + rpm + "-" + dailyQuota);
        spec.setPermissions(Collections.singletonList("infra:connection:view"));
        spec.setRequestsPerMinute(rpm);
        spec.setDailyQuota(dailyQuota);
        spec.setMonthlyQuota(1000L);
        return service.issue(KeyFixtures.operator(), spec);
    }

    @Test
    void sharesGreedyRefillAcrossServicesAndSurvivesServiceRestart() {
        DataSource dataSource = freshH2();
        AtomicLong clock = new AtomicLong(1_760_000_000_000L);
        McpKeyService first = service(new JdbcMcpKeyStore(dataSource, new ObjectMapper()), clock);
        McpKeyService restarted = service(new JdbcMcpKeyStore(dataSource, new ObjectMapper()), clock);
        try {
            McpKeyService.Issued issued = issue(first, 10, 1000L);
            for (int index = 0; index < 10; index++) {
                first.reserveQuota(first.authenticate(issued.getSecret()));
            }

            clock.addAndGet(60_000L);
            for (int index = 0; index < 10; index++) {
                restarted.reserveQuota(restarted.authenticate(issued.getSecret()));
            }

            clock.incrementAndGet();
            McpKeyException limited = assertThrows(McpKeyException.class,
                    () -> first.reserveQuota(first.authenticate(issued.getSecret())));
            assertEquals(McpKeyException.RATE_LIMITED, limited.getCode());
            assertEquals(6, limited.getRetryAfterSeconds(),
                    "the shared bucket must not replenish a second burst at the fixed-window boundary");
            assertEquals(20L, restarted.findById(issued.getRecord().getId()).getRequestCount());
        } finally {
            first.destroy();
            restarted.destroy();
        }
    }

    @Test
    void dailyQuotaRejectionDoesNotConsumeBucketToken() {
        DataSource dataSource = freshH2();
        AtomicLong clock = new AtomicLong(1_760_000_000_000L);
        McpKeyService keyService = service(new JdbcMcpKeyStore(dataSource, new ObjectMapper()), clock);
        try {
            McpKeyService.Issued issued = issue(keyService, 2, 1L);
            keyService.reserveQuota(keyService.authenticate(issued.getSecret()));

            McpKeyException dailyLimit = assertThrows(McpKeyException.class,
                    () -> keyService.reserveQuota(keyService.authenticate(issued.getSecret())));
            assertEquals(McpKeyException.DAILY_QUOTA_EXCEEDED, dailyLimit.getCode());

            McpKeySpec relaxDailyQuota = new McpKeySpec();
            relaxDailyQuota.setDailyQuota(2L);
            keyService.update(KeyFixtures.operator(), issued.getRecord().getId(), relaxDailyQuota);
            keyService.reserveQuota(keyService.authenticate(issued.getSecret()));

            assertEquals(2L, keyService.findById(issued.getRecord().getId()).getRequestCount());
        } finally {
            keyService.destroy();
        }
    }

    @Test
    void requestRateUpdateRefreshesPersistedBucketConfigurationAtomically() throws Exception {
        DataSource dataSource = freshH2();
        AtomicLong clock = new AtomicLong(1_760_000_000_000L);
        McpKeyService keyService = service(new JdbcMcpKeyStore(dataSource, new ObjectMapper()), clock);
        try {
            McpKeyService.Issued issued = issue(keyService, 1, 1000L);
            keyService.reserveQuota(keyService.authenticate(issued.getSecret()));

            clock.addAndGet(15_000L);
            McpKeySpec increaseRate = new McpKeySpec();
            increaseRate.setRequestsPerMinute(4);
            keyService.update(KeyFixtures.operator(), issued.getRecord().getId(), increaseRate);

            byte[] state = new JdbcTemplate(dataSource).queryForObject(
                    "SELECT state_data FROM infra_mcp_key_rate_bucket WHERE key_id=?",
                    byte[].class, issued.getRecord().getId());
            assertNotNull(state);
            try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(state))) {
                assertEquals(4, input.readInt(), "persisted Bucket4j configuration must follow key update");
            }

            clock.addAndGet(15_000L);
            keyService.reserveQuota(keyService.authenticate(issued.getSecret()));
            assertEquals(2L, keyService.findById(issued.getRecord().getId()).getRequestCount());
        } finally {
            keyService.destroy();
        }
    }

    @Test
    void concurrentReservationsAcrossTwoJdbcStoresShareOneExactBucket() throws Exception {
        DataSource dataSource = freshH2();
        AtomicLong clock = new AtomicLong(1_760_000_000_000L);
        McpKeyService first = service(new JdbcMcpKeyStore(dataSource, new ObjectMapper()), clock);
        McpKeyService second = service(new JdbcMcpKeyStore(dataSource, new ObjectMapper()), clock);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            McpKeyService.Issued issued = issue(first, 10, 1000L);
            AtomicInteger admitted = new AtomicInteger();
            AtomicInteger rejected = new AtomicInteger();
            List<Callable<Void>> attempts = new ArrayList<>();
            for (int index = 0; index < 32; index++) {
                McpKeyService caller = index % 2 == 0 ? first : second;
                attempts.add(() -> {
                    try {
                        caller.reserveQuota(caller.authenticate(issued.getSecret()));
                        admitted.incrementAndGet();
                    } catch (McpKeyException ex) {
                        assertEquals(McpKeyException.RATE_LIMITED, ex.getCode());
                        rejected.incrementAndGet();
                    }
                    return null;
                });
            }
            for (Future<Void> result : pool.invokeAll(attempts)) {
                result.get();
            }
            assertEquals(10, admitted.get());
            assertEquals(22, rejected.get());
            assertEquals(10L, first.findById(issued.getRecord().getId()).getRequestCount());
        } finally {
            pool.shutdownNow();
            first.destroy();
            second.destroy();
        }
    }

    @Test
    void storageFailureRollsBackBothBucketStateAndQuotaCounters() {
        DataSource dataSource = freshH2();
        AtomicLong clock = new AtomicLong(1_760_000_000_000L);
        McpKeyService keyService = service(new JdbcMcpKeyStore(dataSource, new ObjectMapper()), clock);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        try {
            McpKeyService.Issued issued = issue(keyService, 1, 1000L);
            jdbc.execute("ALTER TABLE infra_mcp_key ADD CONSTRAINT force_quota_write_failure CHECK (request_count < 1)");
            assertThrows(RuntimeException.class,
                    () -> keyService.reserveQuota(keyService.authenticate(issued.getSecret())));
            assertEquals(0L, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM infra_mcp_key_rate_bucket", Long.class));
            assertEquals(0L, keyService.findById(issued.getRecord().getId()).getRequestCount());

            jdbc.execute("ALTER TABLE infra_mcp_key DROP CONSTRAINT force_quota_write_failure");
            keyService.reserveQuota(keyService.authenticate(issued.getSecret()));
            assertEquals(1L, keyService.findById(issued.getRecord().getId()).getRequestCount());
        } finally {
            keyService.destroy();
        }
    }

    @Test
    void initializesNewPersistentBucketFromExistingMinuteUsageDuringUpgrade() {
        DataSource dataSource = freshH2();
        AtomicLong clock = new AtomicLong(1_760_000_000_000L);
        JdbcMcpKeyStore store = new JdbcMcpKeyStore(dataSource, new ObjectMapper());
        McpKeyService keyService = service(store, clock);
        try {
            McpKeyService.Issued issued = issue(keyService, 2, 1000L);
            String dayKey = McpKeyRecord.utcDayKey(clock.get());
            String monthKey = McpKeyRecord.utcMonthKey(clock.get());
            store.reserveQuotaAtomic(issued.getRecord().getId(), clock.get(), dayKey, monthKey);
            store.reserveQuotaAtomic(issued.getRecord().getId(), clock.get(), dayKey, monthKey);

            McpKeyException limited = assertThrows(McpKeyException.class,
                    () -> keyService.reserveQuota(keyService.authenticate(issued.getSecret())));
            assertEquals(McpKeyException.RATE_LIMITED, limited.getCode());
            assertEquals(30, limited.getRetryAfterSeconds());

            clock.addAndGet(30_000L);
            keyService.reserveQuota(keyService.authenticate(issued.getSecret()));
            assertEquals(3L, keyService.findById(issued.getRecord().getId()).getRequestCount());
        } finally {
            keyService.destroy();
        }
    }
}

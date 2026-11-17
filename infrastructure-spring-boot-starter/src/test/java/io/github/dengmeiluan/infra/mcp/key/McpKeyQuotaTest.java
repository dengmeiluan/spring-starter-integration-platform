package io.github.dengmeiluan.infra.mcp.key;

import io.github.dengmeiluan.infra.mcp.McpProperties;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 配额三档与**判定顺序**。
 *
 * <p>顺序是契约的一部分（docs/MCP.md §8.2、.recon/mcp-alignment.md §C.4）：
 * 固定 60s 窗口 → UTC 日 → UTC 月。这里用可推进的时钟把三个边界都真的跨过去，
 * 而不是靠 {@code Thread.sleep(60_000)} 赌 CI 不慢。
 */
class McpKeyQuotaTest {

    /** 2024-01-15 08:00:00 UTC：远离日/月边界，避免测试自己踩到跨日归零。 */
    private static final long T0 = 1_705_305_600_000L;

    private final KeyFixtures.TestClock clock = new KeyFixtures.TestClock(T0);
    private final McpKeyStore store = new InMemoryMcpKeyStore();
    private final McpProperties properties = KeyFixtures.properties();
    private final McpKeyService service = KeyFixtures.service(store, properties, clock);

    private McpKeyRecord issue(int rpm, long daily, long monthly) {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("quota-" + rpm + "-" + daily + "-" + monthly);
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        spec.setRequestsPerMinute(Integer.valueOf(rpm));
        spec.setDailyQuota(Long.valueOf(daily));
        spec.setMonthlyQuota(Long.valueOf(monthly));
        return service.issue(KeyFixtures.operator(), spec).getRecord();
    }

    private McpKeyRecord reload(McpKeyRecord record) {
        return service.findById(record.getId());
    }

    @Test
    void perMinuteWindowYields429WithRetryAfter() {
        McpKeyRecord record = issue(2, 100, 1000);
        service.reserveQuota(reload(record));
        service.reserveQuota(reload(record));

        McpKeyException failure = assertThrows(McpKeyException.class,
                () -> service.reserveQuota(reload(record)));
        assertEquals(McpKeyException.RATE_LIMITED, failure.getCode());
        assertEquals(429, failure.getStatus().value());
        assertTrue(failure.getRetryAfterSeconds() >= 1 && failure.getRetryAfterSeconds() <= 60,
                "Retry-After 必须落在窗口剩余秒数内，实际：" + failure.getRetryAfterSeconds());

        // 跨过一个窗口后恢复
        clock.advance(60_001L);
        service.reserveQuota(reload(record));
    }

    @Test
    void dailyQuotaYields429() {
        McpKeyRecord record = issue(100, 2, 1000);
        service.reserveQuota(reload(record));
        service.reserveQuota(reload(record));

        McpKeyException failure = assertThrows(McpKeyException.class,
                () -> service.reserveQuota(reload(record)));
        assertEquals(McpKeyException.DAILY_QUOTA_EXCEEDED, failure.getCode());
        assertEquals(429, failure.getStatus().value());

        // 跨到 UTC 次日即恢复（跨日归零靠 dayKey 游标，不靠任何定时任务）
        clock.advance(86_400_000L);
        service.reserveQuota(reload(record));
    }

    @Test
    void monthlyQuotaYields429() {
        McpKeyRecord record = issue(100, 100, 2);
        service.reserveQuota(reload(record));
        service.reserveQuota(reload(record));

        McpKeyException failure = assertThrows(McpKeyException.class,
                () -> service.reserveQuota(reload(record)));
        assertEquals(McpKeyException.MONTHLY_QUOTA_EXCEEDED, failure.getCode());
        assertEquals(429, failure.getStatus().value());
    }

    @Test
    void windowIsCheckedBeforeDayAndMonth() {
        // 三档同时只剩最后一次额度：第二次必须报「窗口」，而不是日/月
        McpKeyRecord record = issue(1, 1, 1);
        service.reserveQuota(reload(record));

        McpKeyException failure = assertThrows(McpKeyException.class,
                () -> service.reserveQuota(reload(record)));
        assertEquals(McpKeyException.RATE_LIMITED, failure.getCode(),
                "窗口判定必须早于日/月，否则「先撞日配额」会让同分钟的每一次重试都白跑");

        // 窗口过去后，同一 UTC 日内下一档必须是「日」
        clock.advance(60_001L);
        McpKeyException daily = assertThrows(McpKeyException.class,
                () -> service.reserveQuota(reload(record)));
        assertEquals(McpKeyException.DAILY_QUOTA_EXCEEDED, daily.getCode(),
                "窗口通过后应撞日配额");

        // 日配额没有真的被消耗（预占在日判定被拒时不记账）
        assertEquals(1L, reload(record).getDayCount(), "被拒的请求不得消耗日额度");

        // 放宽日额度、跨到次日后，剩下的一档必须是「月」
        McpKeySpec relax = new McpKeySpec();
        relax.setDailyQuota(Long.valueOf(100));
        service.update(KeyFixtures.operator(), record.getId(), relax);
        clock.advance(86_400_000L);
        McpKeyException monthly = assertThrows(McpKeyException.class,
                () -> service.reserveQuota(reload(record)));
        assertEquals(McpKeyException.MONTHLY_QUOTA_EXCEEDED, monthly.getCode(),
                "日/窗口都通过后应撞月配额");
    }

    @Test
    void rejectedRequestDoesNotBurnWindowCredit() {
        McpKeyRecord record = issue(5, 1, 100);
        service.reserveQuota(reload(record));
        long windowCountAfterFirst = reload(record).getWindowCount();

        assertThrows(McpKeyException.class, () -> service.reserveQuota(reload(record)));

        assertEquals(windowCountAfterFirst, reload(record).getWindowCount(),
                "被日配额拒掉的请求不得让窗口计数自增——否则调用方会在 429 之后继续 429");
    }

    @Test
    void countsAndDailyLedgerAdvanceTogether() {
        McpKeyRecord record = issue(10, 10, 10);
        service.reserveQuota(reload(record));
        service.reserveQuota(reload(record));

        McpKeyRecord latest = reload(record);
        assertEquals(2L, latest.getRequestCount());
        assertEquals(2L, latest.getWindowCount());
        assertEquals(2L, latest.getDayCount());
        assertEquals(2L, latest.getMonthCount());
        assertEquals(2L, latest.countToday(clock.getAsLong()));
        assertEquals(2L, latest.countThisMonth(clock.getAsLong()));
        assertEquals(McpKeyRecord.utcDayKey(clock.getAsLong()), latest.getDayKey());
        assertEquals(McpKeyRecord.utcMonthKey(clock.getAsLong()), latest.getMonthKey());
    }
}

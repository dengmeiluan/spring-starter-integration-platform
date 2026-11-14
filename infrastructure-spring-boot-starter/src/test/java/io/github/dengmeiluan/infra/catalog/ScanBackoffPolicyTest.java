package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 退避梯度锁（T14）：300/600/1200/2400/3600 封顶、成功复位、防御分支。
 */
class ScanBackoffPolicyTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 8, 13, 12, 0, 0);
    private static final int MAX = 3600;

    @Test
    void failuresGrowExponentiallyAndCapAtMax() {
        int[] expectedSeconds = {300, 600, 1200, 2400, 3600, 3600, 3600};
        for (int previous = 0; previous < expectedSeconds.length; previous++) {
            ScanBackoffPolicy.Decision decision =
                    ScanBackoffPolicy.next(previous, false, NOW, MAX);
            assertEquals(previous + 1, decision.getConsecutiveFailures());
            assertEquals(NOW.plusSeconds(expectedSeconds[previous]), decision.getNextAttemptAfter(),
                    "previous=" + previous);
        }
    }

    @Test
    void tenthConsecutiveFailureStaysCapped() {
        ScanBackoffPolicy.Decision decision = ScanBackoffPolicy.next(9, false, NOW, MAX);
        assertEquals(10, decision.getConsecutiveFailures());
        assertEquals(NOW.plusSeconds(MAX), decision.getNextAttemptAfter());
    }

    @Test
    void successResetsBackoff() {
        ScanBackoffPolicy.Decision decision = ScanBackoffPolicy.next(7, true, NOW, MAX);
        assertEquals(0, decision.getConsecutiveFailures());
        assertNull(decision.getNextAttemptAfter());
    }

    @Test
    void negativeFailuresAreTreatedAsZero() {
        ScanBackoffPolicy.Decision decision = ScanBackoffPolicy.next(-3, false, NOW, MAX);
        assertEquals(1, decision.getConsecutiveFailures());
        assertEquals(NOW.plusSeconds(300), decision.getNextAttemptAfter());
    }

    @Test
    void invalidMaxBackoffIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> ScanBackoffPolicy.next(0, false, NOW, 60));
    }
}

package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.common.BizException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HostPortListParserTest {

    @Test
    void hostnameValidationDoesNotPerformDnsResolution() {
        long start = System.nanoTime();
        assertEquals("unresolvable.invalid:65535",
                HostPortListParser.normalizeSingle("unresolvable.invalid", 65535, "invalid"));
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000L;
        // Guava's literal check is intentionally used only for IP addresses. A hostname
        // is validated by its labels and never handed to InetAddress.getByName.
        org.junit.jupiter.api.Assertions.assertTrue(elapsedMillis < 1000L);
    }

    @Test
    void invalidLiteralAndPortsRemainRejected() {
        assertThrows(BizException.class,
                () -> HostPortListParser.normalizeSingle("010.0.0.1", 6379, "invalid"));
        assertThrows(BizException.class,
                () -> HostPortListParser.normalizeSingle("[::1]bad", 6379, "invalid"));
        assertThrows(BizException.class,
                () -> HostPortListParser.normalizeSingle("127.0.0.1:65536", 6379, "invalid"));
    }
}

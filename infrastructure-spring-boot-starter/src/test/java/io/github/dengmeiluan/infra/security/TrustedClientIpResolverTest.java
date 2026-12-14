package io.github.dengmeiluan.infra.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link IpAllowlistMatcher} 与 {@link TrustedClientIpResolver} 单元测试（W1）。
 */
class TrustedClientIpResolverTest {

    @Test
    void emptyAndInvalidAllowlistFailClosedWithoutDnsBlocking() {
        IpAllowlistMatcher emptyMatcher = IpAllowlistMatcher.empty();
        assertTrue(emptyMatcher.isEmpty());
        assertEquals(0, emptyMatcher.size());
        assertFalse(emptyMatcher.matches("127.0.0.1"));
        assertFalse(emptyMatcher.matches("::1"));
        assertFalse(emptyMatcher.matches(null));
        assertFalse(emptyMatcher.matches(""));

        IpAllowlistMatcher nullCollectionMatcher = IpAllowlistMatcher.of(null);
        assertTrue(nullCollectionMatcher.isEmpty());
        assertFalse(nullCollectionMatcher.matches("127.0.0.1"));

        long startNanos = System.nanoTime();
        IpAllowlistMatcher invalidOnly = IpAllowlistMatcher.of(Arrays.asList(
                " ",
                "",
                "localhost",
                "nonexistent-host.invalid.example.com",
                "127.0.0.1/33",
                "127.0.0.1/-1",
                "::1/129",
                "256.0.0.1",
                "010.0.0.1",
                "192.168.1.1:8080",
                "10.0.0.1/24/8"
        ));
        assertTrue(invalidOnly.isEmpty());
        assertEquals(0, invalidOnly.size());
        assertFalse(invalidOnly.matches("127.0.0.1"));
        assertFalse(invalidOnly.matches("localhost"));
        assertFalse(invalidOnly.matches("nonexistent-host.invalid.example.com"));
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        assertTrue(elapsedMs < 1_000L, "字面校验绝不应触发 DNS 阻塞，耗时(ms)=" + elapsedMs);

        // 合法条目与非法条目混排时：跳过非法条目并保留合法条目，支持逗号分隔
        IpAllowlistMatcher mixed = IpAllowlistMatcher.of(Arrays.asList(
                "127.0.0.1, ::1, invalid.host.local",
                "172.16.21.0/24",
                "bad/cidr"
        ));
        assertFalse(mixed.isEmpty());
        assertEquals(3, mixed.size());
        assertTrue(mixed.matches("127.0.0.1"));
        assertTrue(mixed.matches("::1"));
        assertTrue(mixed.matches("172.16.21.230"));
        assertFalse(mixed.matches("172.16.22.1"));
    }

    @Test
    void normalizeLiteralIpAndIpv6VariantsAndMappedIpv4() {
        assertEquals("127.0.0.1", IpAllowlistMatcher.normalizeLiteralIp(" 127.0.0.1:7791 "));
        assertEquals("172.16.21.230", IpAllowlistMatcher.normalizeLiteralIp("::ffff:172.16.21.230"));
        assertEquals("172.16.21.230", IpAllowlistMatcher.normalizeLiteralIp("[::FFFF:172.16.21.230]:8443"));
        assertEquals("172.16.21.230", IpAllowlistMatcher.normalizeLiteralIp("0:0:0:0:0:ffff:ac10:15e6"));

        assertEquals("::1", IpAllowlistMatcher.normalizeLiteralIp("0:0:0:0:0:0:0:1"));
        assertEquals("::1", IpAllowlistMatcher.normalizeLiteralIp("[0:0:0:0:0:0:0:1]"));
        assertEquals("::1", IpAllowlistMatcher.normalizeLiteralIp("[::1]"));
        assertEquals("::1", IpAllowlistMatcher.normalizeLiteralIp("[::1]:8080"));
        assertEquals("::1", IpAllowlistMatcher.normalizeLiteralIp("0000:0000:0000:0000:0000:0000:0000:0001%lo0"));
        assertEquals("fe80::1", IpAllowlistMatcher.normalizeLiteralIp("fe80::1%eth0"));
        assertEquals("2001:db8::1:0:0:1",
                IpAllowlistMatcher.normalizeLiteralIp("2001:0DB8:0000:0000:0001:0000:0000:0001"));
        assertEquals("2001:db8:0:1:1:1:1:1",
                IpAllowlistMatcher.normalizeLiteralIp("2001:db8:0:1:1:1:1:1"));
        assertEquals("::", IpAllowlistMatcher.normalizeLiteralIp("0:0:0:0:0:0:0:0"));

        assertNull(IpAllowlistMatcher.normalizeLiteralIp(null));
        assertNull(IpAllowlistMatcher.normalizeLiteralIp("   "));
        assertNull(IpAllowlistMatcher.normalizeLiteralIp("localhost"));
        assertNull(IpAllowlistMatcher.normalizeLiteralIp("evil.example.com"));
        assertNull(IpAllowlistMatcher.normalizeLiteralIp("127.0.0.1:0"));
        assertNull(IpAllowlistMatcher.normalizeLiteralIp("127.0.0.1:65536"));
        assertNull(IpAllowlistMatcher.normalizeLiteralIp("127.0.0.1:abc"));
        assertNull(IpAllowlistMatcher.normalizeLiteralIp("127.0.0.1%eth0"));
        assertNull(IpAllowlistMatcher.normalizeLiteralIp("fe80::1%"));
        assertNull(IpAllowlistMatcher.normalizeLiteralIp(":::1"));
        assertNull(IpAllowlistMatcher.normalizeLiteralIp("1::2::3"));
        assertNull(IpAllowlistMatcher.normalizeLiteralIp("[127.0.0.1]"));
        assertNull(IpAllowlistMatcher.normalizeLiteralIp("010.0.0.1"));
        assertNull(IpAllowlistMatcher.normalizeLiteralIp("256.1.1.1"));

        IpAllowlistMatcher loopbackMatcher = IpAllowlistMatcher.of(Arrays.asList("127.0.0.1", "::1"));
        assertTrue(loopbackMatcher.matches("0:0:0:0:0:0:0:1"));
        assertTrue(loopbackMatcher.matches("[0:0:0:0:0:0:0:1]"));
        assertTrue(loopbackMatcher.matches("[::1]"));
        assertTrue(loopbackMatcher.matches("127.0.0.1:7791"));
        assertTrue(loopbackMatcher.matches("::ffff:127.0.0.1"));

        IpAllowlistMatcher crewMatcher = IpAllowlistMatcher.of(Collections.singletonList("172.16.21.0/24"));
        assertTrue(crewMatcher.matches("::ffff:172.16.21.230"));
        assertTrue(crewMatcher.matches("172.16.21.230"));
        assertFalse(crewMatcher.matches("::ffff:172.16.22.230"));
    }

    @Test
    void cidrMaskBoundariesMatchAccurately() {
        IpAllowlistMatcher slash24 = IpAllowlistMatcher.of(Collections.singletonList("172.16.21.99/24"));
        assertTrue(slash24.matches("172.16.21.0"));
        assertTrue(slash24.matches("172.16.21.255"));
        assertFalse(slash24.matches("172.16.20.255"));
        assertFalse(slash24.matches("172.16.22.0"));

        IpAllowlistMatcher slash25 = IpAllowlistMatcher.of(Collections.singletonList("172.16.21.128/25"));
        assertTrue(slash25.matches("172.16.21.128"));
        assertTrue(slash25.matches("172.16.21.255"));
        assertFalse(slash25.matches("172.16.21.127"));

        IpAllowlistMatcher slash32 = IpAllowlistMatcher.of(Collections.singletonList("172.16.21.230/32"));
        assertTrue(slash32.matches("172.16.21.230"));
        assertFalse(slash32.matches("172.16.21.231"));

        IpAllowlistMatcher ipv6Slash64 = IpAllowlistMatcher.of(Collections.singletonList("2001:db8:abcd:0012::/64"));
        assertTrue(ipv6Slash64.matches("2001:db8:abcd:12::1"));
        assertTrue(ipv6Slash64.matches("2001:db8:abcd:12:ffff:ffff:ffff:ffff"));
        assertFalse(ipv6Slash64.matches("2001:db8:abcd:13::1"));
        assertFalse(ipv6Slash64.matches("172.16.21.230"));

        IpAllowlistMatcher ipv6Slash128 = IpAllowlistMatcher.of(Collections.singletonList("::1/128"));
        assertTrue(ipv6Slash128.matches("0:0:0:0:0:0:0:1"));
        assertFalse(ipv6Slash128.matches("::2"));

        IpAllowlistMatcher mappedCidr = IpAllowlistMatcher.of(Collections.singletonList("::ffff:172.16.21.0/120"));
        assertTrue(mappedCidr.matches("172.16.21.230"));
        assertTrue(mappedCidr.matches("::ffff:172.16.21.1"));
        assertFalse(mappedCidr.matches("172.16.22.1"));
    }

    @Test
    void untrustedDirectPeerSpoofingHeadersAreIgnoredAndFlagged() {
        TrustedClientIpResolver resolver = TrustedClientIpResolver.defaultLocalProxy();
        TrustedClientIpResolver.ResolvedClientIp resolved = resolver.resolve(
                "203.0.113.9:54321",
                "127.0.0.1, 10.0.0.1",
                "127.0.0.1"
        );

        assertEquals("203.0.113.9", resolved.getRemoteIp());
        assertEquals("203.0.113.9", resolved.getClientIp());
        assertFalse(resolved.isViaTrustedProxy());
        assertEquals("127.0.0.1", resolved.getClaimedFirstHop());
        assertTrue(resolved.isSpoofSuspected(null));
        assertTrue(resolved.isSpoofSuspected(IpAllowlistMatcher.of(Collections.singletonList("172.16.21.0/24"))));
    }

    @Test
    void trustedNginxDetectsSpoofedLeftLoopbackViaRightToLeftScan() {
        TrustedClientIpResolver resolver = TrustedClientIpResolver.defaultLocalProxy();
        TrustedClientIpResolver.ResolvedClientIp resolved = resolver.resolve(
                "127.0.0.1",
                "127.0.0.1, 192.168.10.175",
                "192.168.10.175"
        );

        assertEquals("127.0.0.1", resolved.getRemoteIp());
        assertEquals("192.168.10.175", resolved.getClientIp());
        assertTrue(resolved.isViaTrustedProxy());
        assertEquals("127.0.0.1", resolved.getClaimedFirstHop());
        assertTrue(resolved.isSpoofSuspected(null));
        assertTrue(resolved.isSpoofSuspected(IpAllowlistMatcher.of(Collections.singletonList("172.16.21.0/24"))));

        // 非压缩 IPv6 回环伪造在左侧同样必须识破
        TrustedClientIpResolver.ResolvedClientIp ipv6Spoof = resolver.resolve(
                "[0:0:0:0:0:0:0:1]",
                "0:0:0:0:0:0:0:1, 192.168.10.175",
                null
        );
        assertEquals("::1", ipv6Spoof.getRemoteIp());
        assertEquals("192.168.10.175", ipv6Spoof.getClientIp());
        assertTrue(ipv6Spoof.isViaTrustedProxy());
        assertTrue(ipv6Spoof.isSpoofSuspected(null));

        // 左侧伪造白名单特权网段 IP 也必须识破
        IpAllowlistMatcher privileged = IpAllowlistMatcher.of(Collections.singletonList("172.16.21.0/24"));
        TrustedClientIpResolver.ResolvedClientIp allowlistSpoof = resolver.resolve(
                "127.0.0.1",
                "172.16.21.230, 192.168.10.175",
                null
        );
        assertEquals("192.168.10.175", allowlistSpoof.getClientIp());
        assertTrue(allowlistSpoof.isSpoofSuspected(privileged));
    }

    @Test
    void legitimateMultiHopCorporateProxyDoesNotTriggerFalsePositive() {
        TrustedClientIpResolver resolver = TrustedClientIpResolver.defaultLocalProxy();
        IpAllowlistMatcher privileged = IpAllowlistMatcher.of(Collections.singletonList("172.16.21.0/24"));

        TrustedClientIpResolver.ResolvedClientIp resolved = resolver.resolve(
                "127.0.0.1",
                "10.20.30.40, 116.231.5.6",
                "116.231.5.6"
        );

        assertEquals("127.0.0.1", resolved.getRemoteIp());
        assertEquals("116.231.5.6", resolved.getClientIp());
        assertTrue(resolved.isViaTrustedProxy());
        assertEquals("10.20.30.40", resolved.getClaimedFirstHop());
        assertFalse(resolved.isSpoofSuspected(null));
        assertFalse(resolved.isSpoofSuspected(privileged));
    }

    @Test
    void malformedRightmostHopOrUnparseableXRealIpFailsClosed() {
        TrustedClientIpResolver resolver = TrustedClientIpResolver.defaultLocalProxy();

        TrustedClientIpResolver.ResolvedClientIp badRight = resolver.resolve(
                "127.0.0.1",
                "127.0.0.1, bad-host.local",
                "127.0.0.1"
        );
        assertTrue(badRight.isViaTrustedProxy());
        assertNull(badRight.getClientIp());
        assertEquals("127.0.0.1", badRight.getClaimedFirstHop());

        TrustedClientIpResolver.ResolvedClientIp trailingComma = resolver.resolve(
                "127.0.0.1",
                "127.0.0.1, ",
                null
        );
        assertTrue(trailingComma.isViaTrustedProxy());
        assertNull(trailingComma.getClientIp());

        TrustedClientIpResolver.ResolvedClientIp badXRealIp = resolver.resolve(
                "127.0.0.1",
                null,
                "localhost"
        );
        assertTrue(badXRealIp.isViaTrustedProxy());
        assertNull(badXRealIp.getClientIp());

        // 若左侧畸形但最右跳是合法非可信客户端，右向左停在最右合法跳（不被左侧垃圾干扰）
        TrustedClientIpResolver.ResolvedClientIp garbageLeft = resolver.resolve(
                "127.0.0.1",
                "garbage, 192.168.10.175",
                null
        );
        assertEquals("192.168.10.175", garbageLeft.getClientIp());
        assertFalse(garbageLeft.isSpoofSuspected(null));
    }

    @Test
    void directLocalConnectionWithoutProxyHeadersPassesCleanly() {
        TrustedClientIpResolver resolver = TrustedClientIpResolver.defaultLocalProxy();
        TrustedClientIpResolver.ResolvedClientIp resolved = resolver.resolve("127.0.0.1:7791", null, null);

        assertEquals("127.0.0.1", resolved.getRemoteIp());
        assertEquals("127.0.0.1", resolved.getClientIp());
        assertTrue(resolved.isViaTrustedProxy());
        assertNull(resolved.getClaimedFirstHop());
        assertFalse(resolved.isSpoofSuspected(null));

        // 仅传 X-Real-IP 无 XFF
        TrustedClientIpResolver.ResolvedClientIp realIpOnly = resolver.resolve("127.0.0.1", "   ", "::ffff:172.16.21.230");
        assertEquals("172.16.21.230", realIpOnly.getClientIp());
        assertTrue(realIpOnly.isViaTrustedProxy());
        assertNull(realIpOnly.getClaimedFirstHop());
        assertFalse(realIpOnly.isSpoofSuspected(null));
    }

    @Test
    void dmCrewViaNginxIsResolvedAndAllowedWithoutSpoofAlert() {
        TrustedClientIpResolver resolver = TrustedClientIpResolver.defaultLocalProxy();
        IpAllowlistMatcher dmCrewAllowlist = IpAllowlistMatcher.of(Collections.singletonList("172.16.21.0/24"));

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", "172.16.21.230");
        request.addHeader("X-Real-IP", "172.16.21.230");

        TrustedClientIpResolver.ResolvedClientIp resolved = resolver.resolve(request);
        assertEquals("127.0.0.1", resolved.getRemoteIp());
        assertEquals("172.16.21.230", resolved.getClientIp());
        assertTrue(resolved.isViaTrustedProxy());
        assertEquals("172.16.21.230", resolved.getClaimedFirstHop());
        assertTrue(dmCrewAllowlist.matches(resolved.getClientIp()));
        assertFalse(resolved.isSpoofSuspected(dmCrewAllowlist));
    }

    @Test
    void directOnlyAndNullRequestAndMultiHeaderAndClaimedHopSanitization() {
        TrustedClientIpResolver directOnly = TrustedClientIpResolver.directOnly();
        TrustedClientIpResolver.ResolvedClientIp ignored = directOnly.resolve("127.0.0.1", "10.0.0.1", "10.0.0.1");
        assertFalse(ignored.isViaTrustedProxy());
        assertEquals("127.0.0.1", ignored.getClientIp());
        assertTrue(ignored.isSpoofSuspected(null));

        TrustedClientIpResolver defaultResolver = TrustedClientIpResolver.defaultLocalProxy();
        TrustedClientIpResolver.ResolvedClientIp nullReq = defaultResolver.resolve((HttpServletRequest) null);
        assertNotNull(nullReq);
        assertNull(nullReq.getClientIp());
        assertNull(nullReq.getRemoteIp());
        assertFalse(nullReq.isViaTrustedProxy());
        assertNull(nullReq.getClaimedFirstHop());
        assertFalse(nullReq.isSpoofSuspected(null));

        // 多条 X-Forwarded-For 头必须按序折叠，避免第二条头被 getHeader() 隐藏
        MockHttpServletRequest multiHeaderReq = new MockHttpServletRequest();
        multiHeaderReq.setRemoteAddr("127.0.0.1");
        multiHeaderReq.addHeader("X-Forwarded-For", "127.0.0.1");
        multiHeaderReq.addHeader("X-Forwarded-For", "192.168.10.175");
        TrustedClientIpResolver.ResolvedClientIp multiResolved = defaultResolver.resolve(multiHeaderReq);
        assertEquals("192.168.10.175", multiResolved.getClientIp());
        assertTrue(multiResolved.isSpoofSuspected(null));

        // 全部跳均为可信反代时，取最左合法规范化跳
        TrustedClientIpResolver chainResolver = new TrustedClientIpResolver(Arrays.asList("127.0.0.1", "10.0.0.0/8"));
        TrustedClientIpResolver.ResolvedClientIp allTrusted = chainResolver.resolve(
                "127.0.0.1",
                "10.0.0.5:8080, 10.0.0.6",
                null
        );
        assertEquals("10.0.0.5", allTrusted.getClientIp());
        assertFalse(allTrusted.isSpoofSuspected(null));

        // claimedFirstHop 安全清洗与 64 字符上限
        StringBuilder longToken = new StringBuilder("  bad\r\nhop-");
        for (int i = 0; i < 80; i++) {
            longToken.append('x');
        }
        TrustedClientIpResolver.ResolvedClientIp sanitized = defaultResolver.resolve(
                "127.0.0.1",
                longToken.toString() + ", 192.168.10.175",
                null
        );
        assertEquals("192.168.10.175", sanitized.getClientIp());
        assertNotNull(sanitized.getClaimedFirstHop());
        assertEquals(64, sanitized.getClaimedFirstHop().length());
        assertFalse(sanitized.getClaimedFirstHop().contains("\r"));
        assertFalse(sanitized.getClaimedFirstHop().contains("\n"));
    }
}

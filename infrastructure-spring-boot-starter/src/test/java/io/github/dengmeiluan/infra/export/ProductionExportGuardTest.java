package io.github.dengmeiluan.infra.export;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.dengmeiluan.infra.spi.InMemoryInfrastructureCache;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 生产导出守卫 / OAuth 票据 / RSA 验签（2026-11-24）。
 *
 * <p>每条判据都成对：放行面 + 拒绝面。拒绝面才是安全能力，必须逐条钉住：
 * 未开启、缺权限、网段外、时间戳过期、nonce 复用、签名被篡改、票据复用、
 * code 换成别人的 token。
 */
class ProductionExportGuardTest {

    private static final String PERMISSION = ProductionExportProperties.PERMISSION;

    private ProductionExportGuard guard(ProductionExportProperties properties,
                                        InMemoryInfrastructureCache cache) {
        return new ProductionExportGuard(properties, cache, new ObjectMapper());
    }

    private ProductionExportProperties enabledForTestCidr() {
        ProductionExportProperties properties = new ProductionExportProperties();
        properties.setEnabled(true);
        properties.setAllowedCidrs(Arrays.asList("10.20.0.0/16", "192.168.1.10"));
        return properties;
    }

    @Test
    void disabledByDefault() {
        ProductionExportGuard guard = guard(new ProductionExportProperties(), new InMemoryInfrastructureCache());
        assertEquals(ProductionExportGuard.REASON_DISABLED,
                guard.evaluate(Collections.singleton(PERMISSION), "10.20.1.2").reason);
    }

    @Test
    void permissionAndCidrAreBothRequired() {
        ProductionExportGuard guard = guard(enabledForTestCidr(), new InMemoryInfrastructureCache());
        assertEquals(ProductionExportGuard.REASON_NO_PERMISSION,
                guard.evaluate(Collections.<String>emptySet(), "10.20.1.2").reason);
        assertEquals(ProductionExportGuard.REASON_IP_NOT_ALLOWED,
                guard.evaluate(Collections.singleton(PERMISSION), "10.21.1.2").reason);
        assertTrue(guard.evaluate(Collections.singleton(PERMISSION), "10.20.1.2").allowed);
        assertTrue(guard.evaluate(Collections.singleton(PERMISSION), "192.168.1.10").allowed);
        // 10.20.255.255 在 /16 内；10.20.0.0 边界也在内
        assertTrue(guard.evaluate(Collections.singleton(PERMISSION), "10.20.255.255").allowed);
        assertTrue(guard.evaluate(Collections.singleton(PERMISSION), "10.20.0.0").allowed);
        assertFalse(guard.evaluate(Collections.singleton(PERMISSION), "10.19.255.255").allowed);
    }

    @Test
    void cidrMatchingHandlesV4V6AndGarbage() {
        assertTrue(ProductionExportGuard.cidrMatches("172.16.8.9", "172.16.0.0/12"));
        assertFalse(ProductionExportGuard.cidrMatches("172.32.8.9", "172.16.0.0/12"));
        assertTrue(ProductionExportGuard.cidrMatches("::1", "::1/128"));
        assertFalse(ProductionExportGuard.cidrMatches("::2", "::1/128"));
        assertFalse(ProductionExportGuard.cidrMatches("localhost", "127.0.0.0/8"), "主机名不得触发 DNS");
        assertFalse(ProductionExportGuard.cidrMatches("1.2.3.4", "1.2.3.4/33"));
        assertFalse(ProductionExportGuard.cidrMatches("1.2.3.4", ""));
    }

    @Test
    void signatureRoundTripAndTamperRejection() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        String publicBase64 = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());

        ProductionExportProperties properties = enabledForTestCidr();
        properties.setRequireSignature(true);
        properties.setTrustedKeys(Collections.singletonMap("partner-a", publicBase64));
        ProductionExportGuard guard = guard(properties, new InMemoryInfrastructureCache());

        String timestamp = String.valueOf(System.currentTimeMillis() / 1000L);
        String nonce = "abcdef0123456789";
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        String canonical = "GET\n/api/infrastructure/connections/dbx-config?scope=all\n"
                + timestamp + "\n" + nonce + "\n" + ProductionExportGuard.sha256Hex(body);
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(canonical.getBytes(StandardCharsets.UTF_8));
        String signature = Base64.getEncoder().encodeToString(signer.sign());

        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put(ProductionExportGuard.HEADER_KEY, "partner-a");
        headers.put(ProductionExportGuard.HEADER_TIMESTAMP, timestamp);
        headers.put(ProductionExportGuard.HEADER_NONCE, nonce);
        headers.put(ProductionExportGuard.HEADER_SIGNATURE, signature);

        ProductionExportGuard.Decision ok = guard.evaluateSigned(
                Collections.singleton(PERMISSION), "10.20.1.2", headers, "GET",
                "/api/infrastructure/connections/dbx-config?scope=all", body);
        assertTrue(ok.allowed, ok.reason);

        // 同一 nonce 再来一次 → 重放拒绝
        ProductionExportGuard.Decision replay = guard.evaluateSigned(
                Collections.singleton(PERMISSION), "10.20.1.2", headers, "GET",
                "/api/infrastructure/connections/dbx-config?scope=all", body);
        assertEquals(ProductionExportGuard.REASON_SIGNATURE_INVALID, replay.reason);

        // 换 nonce 但篡改 body → 签名不匹配
        headers.put(ProductionExportGuard.HEADER_NONCE, "abcdef0123456790");
        ProductionExportGuard.Decision tampered = guard.evaluateSigned(
                Collections.singleton(PERMISSION), "10.20.1.2", headers, "GET",
                "/api/infrastructure/connections/dbx-config?scope=all",
                "{\"x\":1}".getBytes(StandardCharsets.UTF_8));
        assertEquals(ProductionExportGuard.REASON_SIGNATURE_INVALID, tampered.reason);

        // 过期时间戳 → 拒绝
        headers.put(ProductionExportGuard.HEADER_TIMESTAMP,
                String.valueOf(System.currentTimeMillis() / 1000L - 3600));
        assertEquals(ProductionExportGuard.REASON_SIGNATURE_INVALID,
                guard.evaluateSigned(Collections.singleton(PERMISSION), "10.20.1.2", headers,
                        "GET", "/api/infrastructure/connections/dbx-config?scope=all", body).reason);

        // 未登记 keyId → 拒绝
        headers.put(ProductionExportGuard.HEADER_KEY, "unknown");
        assertEquals(ProductionExportGuard.REASON_SIGNATURE_INVALID,
                guard.evaluateSigned(Collections.singleton(PERMISSION), "10.20.1.2", headers,
                        "GET", "/api/infrastructure/connections/dbx-config?scope=all", body).reason);
    }

    @Test
    void signatureRequiredWhenConfigured() {
        ProductionExportProperties properties = enabledForTestCidr();
        properties.setRequireSignature(true);
        ProductionExportGuard guard = guard(properties, new InMemoryInfrastructureCache());
        assertEquals(ProductionExportGuard.REASON_SIGNATURE_REQUIRED,
                guard.evaluateSigned(Collections.singleton(PERMISSION), "10.20.1.2",
                        Collections.<String, String>emptyMap(), "GET", "/x", new byte[0]).reason);
    }

    @Test
    void oauthCodeIsSingleUseAndBoundToSubjectAndIp() {
        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        ProductionExportGuard guard = guard(enabledForTestCidr(), cache);
        ConnectionExportAuthorizationService service =
                new ConnectionExportAuthorizationService(guard, cache, new ObjectMapper());

        Map<String, Object> code = service.authorize(
                Collections.singleton(PERMISSION), "10.20.1.2", "alice");
        String raw = String.valueOf(code.get("code"));

        // 换 token（同人同 IP）成功；code 已消费
        Map<String, Object> token = service.exchange(raw,
                Collections.singleton(PERMISSION), "10.20.1.2", "alice", null);
        assertTrue(service.consumeRestTicket(String.valueOf(token.get("token")), "alice", "10.20.1.2"));
        // 令牌一次性
        assertFalse(service.consumeRestTicket(String.valueOf(token.get("token")), "alice", "10.20.1.2"));
        // code 一次性
        assertThrowsDenied(() -> service.exchange(raw,
                Collections.singleton(PERMISSION), "10.20.1.2", "alice", null));

        // IP 不一致：code 换 token 直接拒
        String second = String.valueOf(service.authorize(
                Collections.singleton(PERMISSION), "10.20.1.2", "alice").get("code"));
        assertThrowsDenied(() -> service.exchange(second,
                Collections.singleton(PERMISSION), "10.20.9.9", "alice", null));

        // 用户不一致：拒
        String third = String.valueOf(service.authorize(
                Collections.singleton(PERMISSION), "10.20.1.2", "alice").get("code"));
        assertThrowsDenied(() -> service.exchange(third,
                Collections.singleton(PERMISSION), "10.20.1.2", "bob", null));
    }

    @Test
    void machineTicketHasSeparateAudience() {
        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        ProductionExportGuard guard = guard(enabledForTestCidr(), cache);
        ConnectionExportAuthorizationService service =
                new ConnectionExportAuthorizationService(guard, cache, new ObjectMapper());

        String code = String.valueOf(service.authorize(
                Collections.singleton(PERMISSION), "10.20.1.2", "alice").get("code"));
        Map<String, Object> mcpToken = service.exchange(code,
                Collections.singleton(PERMISSION), "10.20.1.2", "alice", "mcp");
        String token = String.valueOf(mcpToken.get("token"));
        assertTrue(service.consumeMachineTicket(token));
        assertFalse(service.consumeMachineTicket(token), "一次性");
        // rest 票据不能被 MCP 用
        String restCode = String.valueOf(service.authorize(
                Collections.singleton(PERMISSION), "10.20.1.2", "alice").get("code"));
        String restToken = String.valueOf(service.exchange(restCode,
                Collections.singleton(PERMISSION), "10.20.1.2", "alice", null).get("token"));
        assertFalse(service.consumeMachineTicket(restToken));
    }

    @Test
    void partnerKeysFromFileAreTrusted(@TempDir Path dir) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        String publicBase64 = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        Path file = dir.resolve("trusted-keys.json");
        Files.write(file, ("{\"partner-file\":\"" + publicBase64 + "\"}")
                .getBytes(StandardCharsets.UTF_8));

        ProductionExportProperties properties = enabledForTestCidr();
        properties.setPartnerKeyFile(file.toString());
        ProductionExportGuard guard = guard(properties, new InMemoryInfrastructureCache());

        String timestamp = String.valueOf(System.currentTimeMillis() / 1000L);
        String nonce = "nonce-from-file-01";
        String canonical = "GET\n/export\n" + timestamp + "\n" + nonce + "\n"
                + ProductionExportGuard.sha256Hex(new byte[0]);
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(canonical.getBytes(StandardCharsets.UTF_8));
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put(ProductionExportGuard.HEADER_KEY, "partner-file");
        headers.put(ProductionExportGuard.HEADER_TIMESTAMP, timestamp);
        headers.put(ProductionExportGuard.HEADER_NONCE, nonce);
        headers.put(ProductionExportGuard.HEADER_SIGNATURE,
                Base64.getEncoder().encodeToString(signer.sign()));
        assertNull(guard.verifySignature(headers, "GET", "/export", new byte[0]));
        assertTrue(guard.hasTrustedPartnerKey("partner-file"));
        assertFalse(guard.hasTrustedPartnerKey("missing-key"));
    }

    @Test
    void atomicNonceAntiReplayAllowsExactlyOneConcurrentCallerAndRequirementsExposesMaskedIpAndFlows() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        String publicBase64 = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());

        ProductionExportProperties properties = enabledForTestCidr();
        properties.setTrustedKeys(Collections.singletonMap("partner-conc", publicBase64));
        ProductionExportGuard guard = guard(properties, new InMemoryInfrastructureCache());

        Map<String, Object> reqs = guard.requirements(Collections.singleton(PERMISSION), "10.20.1.2");
        assertEquals("10.20.*.*", reqs.get("clientIp"), "clientIp 必须脱敏展示");
        @SuppressWarnings("unchecked")
        java.util.List<String> flows = (java.util.List<String>) reqs.get("availableFlows");
        assertTrue(flows.contains("non-production"));
        assertTrue(flows.contains("oauth-ticket"));
        assertTrue(flows.contains("rsa-signature"));

        String timestamp = String.valueOf(System.currentTimeMillis() / 1000L);
        String nonce = "concurrent-nonce-0001";
        String canonical = "GET\n/export\n" + timestamp + "\n" + nonce + "\n"
                + ProductionExportGuard.sha256Hex(new byte[0]);
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(canonical.getBytes(StandardCharsets.UTF_8));
        String sig = Base64.getEncoder().encodeToString(signer.sign());

        final Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put(ProductionExportGuard.HEADER_KEY, "partner-conc");
        headers.put(ProductionExportGuard.HEADER_TIMESTAMP, timestamp);
        headers.put(ProductionExportGuard.HEADER_NONCE, nonce);
        headers.put(ProductionExportGuard.HEADER_SIGNATURE, sig);

        int threads = 12;
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(threads);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger allowed = new java.util.concurrent.atomic.AtomicInteger(0);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        try {
            java.util.List<java.util.concurrent.Future<?>> futures =
                    new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    if (guard.evaluateSigned(Collections.singleton(PERMISSION), "10.20.1.2",
                            headers, "GET", "/export", new byte[0]).allowed) {
                        allowed.incrementAndGet();
                    }
                }));
            }
            ready.await();
            start.countDown();
            for (java.util.concurrent.Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, allowed.get(), "并发同一 nonce 重放只能恰好放行 1 次");
    }

    private static void assertThrowsDenied(Runnable runnable) {
        try {
            runnable.run();
            throw new AssertionError("expected ExportDeniedException");
        } catch (ConnectionExportAuthorizationService.ExportDeniedException expected) {
            // ok
        }
    }
}

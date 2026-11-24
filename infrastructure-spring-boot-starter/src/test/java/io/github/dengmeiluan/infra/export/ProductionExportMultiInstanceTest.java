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
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 多实例部署（2026-11-24）：授权与防重放必须**跨实例**成立。
 *
 * <h3>为什么要这条</h3>
 * 生产导出授权链路里有三份状态是「实例本地」做不到的：OAuth 票据、nonce 去重、伙伴公钥文件。
 * 前两者走 {@code InfrastructureCache}（宿主接 Redis 即共享）；后者要求各实例挂同一份
 * {@code partner-key-file}。本测试用**两个独立的 guard/service 实例 + 一份共享 cache**
 * 模拟两台应用：A 签发的票据 B 必须认、A 验过的 nonce B 必须拒。
 *
 * <p>另有一条**如实边界**：两个实例各自用进程内 cache（未接共享存储）时，票据不跨实例——
 * 这是部署配置问题，不是本类逻辑缺陷；测试把它钉成显式事实，避免有人在没接 Redis 的
 * 多实例环境里以为「应该能通」。
 */
class ProductionExportMultiInstanceTest {

    private static final String PERMISSION = ProductionExportProperties.PERMISSION;
    private static final Set<String> SUPER_ADMIN = new java.util.HashSet<String>(Arrays.asList(
            "infra:connection:view", PERMISSION));
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ProductionExportGuard guard(ProductionExportProperties props,
                                               InMemoryInfrastructureCache cache) {
        return new ProductionExportGuard(props, cache, MAPPER);
    }

    private static ProductionExportProperties props(Path keyFile) {
        ProductionExportProperties properties = new ProductionExportProperties();
        properties.setEnabled(true);
        properties.setAllowedCidrs(Collections.singletonList("10.20.0.0/16"));
        properties.setRequireSignature(true);
        if (keyFile != null) {
            properties.setPartnerKeyFile(keyFile.toString());
        }
        return properties;
    }

    private static String sign(KeyPair pair, String timestamp, String nonce) throws Exception {
        String canonical = "GET\n/api/infrastructure/connections/dbx-config?scope=all\n"
                + timestamp + "\n" + nonce + "\n" + ProductionExportGuard.sha256Hex(new byte[0]);
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(canonical.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(signer.sign());
    }

    private static Map<String, String> headers(String keyId, String timestamp, String nonce,
                                               String signature) {
        Map<String, String> map = new LinkedHashMap<String, String>();
        map.put(ProductionExportGuard.HEADER_KEY, keyId);
        map.put(ProductionExportGuard.HEADER_TIMESTAMP, timestamp);
        map.put(ProductionExportGuard.HEADER_NONCE, nonce);
        map.put(ProductionExportGuard.HEADER_SIGNATURE, signature);
        return map;
    }

    @Test
    void oauthTicketIssuedOnInstanceAIsAcceptedOnInstanceB(@TempDir Path dir) {
        InMemoryInfrastructureCache shared = new InMemoryInfrastructureCache();
        ProductionExportGuard a = guard(props(null), shared);
        ProductionExportGuard b = guard(props(null), shared);
        ConnectionExportAuthorizationService serviceA =
                new ConnectionExportAuthorizationService(a, shared, MAPPER);
        ConnectionExportAuthorizationService serviceB =
                new ConnectionExportAuthorizationService(b, shared, MAPPER);

        Map<String, Object> code = serviceA.authorize(SUPER_ADMIN, "10.20.1.2", "alice");
        Map<String, Object> token = serviceA.exchange(String.valueOf(code.get("code")),
                SUPER_ADMIN, "10.20.1.2", "alice", null);
        String raw = String.valueOf(token.get("token"));

        // 票据在 A 签发、B 消费 —— 负载均衡打到另一台也必须能用
        assertTrue(serviceB.consumeRestTicket(raw, "alice", "10.20.1.2"),
                "共享 cache 下，B 实例必须认 A 签发的票据");
        assertFalse(serviceB.consumeRestTicket(raw, "alice", "10.20.1.2"),
                "跨实例消费后仍必须一次性");
    }

    @Test
    void nonceReplayIsRejectedAcrossInstances(@TempDir Path dir) throws Exception {
        InMemoryInfrastructureCache shared = new InMemoryInfrastructureCache();
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        Path keyFile = dir.resolve("trusted-keys.json");
        Files.write(keyFile, ("{\"partner-a\":\""
                + Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()) + "\"}")
                .getBytes(StandardCharsets.UTF_8));

        ProductionExportGuard a = guard(props(keyFile), shared);
        ProductionExportGuard b = guard(props(keyFile), shared);
        String timestamp = String.valueOf(System.currentTimeMillis() / 1000L);
        String nonce = "shared-nonce-0001";
        Map<String, String> headers = headers("partner-a", timestamp, nonce,
                sign(pair, timestamp, nonce));

        assertTrue(a.evaluateSigned(SUPER_ADMIN, "10.20.1.2", headers, "GET",
                "/api/infrastructure/connections/dbx-config?scope=all", new byte[0]).allowed);
        // 同一签名打到另一台：nonce 已在共享 cache 里 → 必须拒（否则多实例=重放窗口×N）
        assertEquals(ProductionExportGuard.REASON_SIGNATURE_INVALID,
                b.evaluateSigned(SUPER_ADMIN, "10.20.1.2", headers, "GET",
                        "/api/infrastructure/connections/dbx-config?scope=all", new byte[0]).reason);
    }

    @Test
    void partnerPublicKeyMustBeSharedAcrossInstances(@TempDir Path dir) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        Path keyFile = dir.resolve("trusted-keys.json");
        Files.write(keyFile, ("{\"partner-a\":\""
                + Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()) + "\"}")
                .getBytes(StandardCharsets.UTF_8));
        // B 实例没挂这份文件（模拟漏配）——必须 fail-closed，而不是"没有公钥就放行"
        Path otherFile = dir.resolve("empty.json");
        Files.write(otherFile, "{}".getBytes(StandardCharsets.UTF_8));

        ProductionExportGuard a = guard(props(keyFile), new InMemoryInfrastructureCache());
        ProductionExportGuard b = guard(props(otherFile), new InMemoryInfrastructureCache());
        String timestamp = String.valueOf(System.currentTimeMillis() / 1000L);
        String nonce = "keyfile-nonce-0001";
        Map<String, String> headers = headers("partner-a", timestamp, nonce,
                sign(pair, timestamp, nonce));

        assertTrue(a.evaluateSigned(SUPER_ADMIN, "10.20.1.2", headers, "GET",
                "/api/infrastructure/connections/dbx-config?scope=all", new byte[0]).allowed);
        assertEquals(ProductionExportGuard.REASON_SIGNATURE_INVALID,
                b.evaluateSigned(SUPER_ADMIN, "10.20.1.2", headers, "GET",
                        "/api/infrastructure/connections/dbx-config?scope=all", new byte[0]).reason);
    }

    @Test
    void withoutSharedCacheTicketsDoNotCrossInstances(@TempDir Path dir) {
        // 如实边界：进程内 cache 各自独立时，A 的票据 B 不认。多实例必须接宿主共享存储。
        ProductionExportGuard a = guard(props(null), new InMemoryInfrastructureCache());
        ProductionExportGuard b = guard(props(null), new InMemoryInfrastructureCache());
        ConnectionExportAuthorizationService serviceA =
                new ConnectionExportAuthorizationService(a, new InMemoryInfrastructureCache(), MAPPER);
        ConnectionExportAuthorizationService serviceB =
                new ConnectionExportAuthorizationService(b, new InMemoryInfrastructureCache(), MAPPER);

        Map<String, Object> code = serviceA.authorize(SUPER_ADMIN, "10.20.1.2", "alice");
        String token = String.valueOf(serviceA.exchange(String.valueOf(code.get("code")),
                SUPER_ADMIN, "10.20.1.2", "alice", null).get("token"));
        assertFalse(serviceB.consumeRestTicket(token, "alice", "10.20.1.2"),
                "未共享存储时票据不跨实例——这是部署前提，不是缺陷");
    }
}

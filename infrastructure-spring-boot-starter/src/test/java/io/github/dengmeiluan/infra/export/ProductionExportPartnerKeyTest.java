package io.github.dengmeiluan.infra.export;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.spi.InMemoryInfrastructureCache;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 机器密钥签发（2026-11-24）：私钥只回一次、本机只存公钥、回来能验签。
 *
 * <p>用户口径「在这台服务器上生成私钥，然后给指定的服务器生成公钥」——安全的落法是
 * 本机生成密钥对：私钥交给对方服务器，本机只登记公钥并用它验签。本测试把这条闭环
 * 走完：签发 → 文件里只有公钥 → 用返回的私钥签名 → 守卫验签通过 → 再签一次 nonce
 * 复用被拒。
 */
class ProductionExportPartnerKeyTest {

    private static final String PERMISSION = ProductionExportProperties.PERMISSION;
    private static final Set<String> SUPER_ADMIN = new HashSet<String>(java.util.Arrays.asList(
            "infra:connection:view", PERMISSION));

    private final ObjectMapper mapper = new ObjectMapper();

    private ProductionExportGuard guard(Path keyFile, boolean allowGeneration) {
        ProductionExportProperties properties = new ProductionExportProperties();
        properties.setEnabled(true);
        properties.setAllowedCidrs(Collections.singletonList("10.20.0.0/16"));
        properties.setAllowPartnerKeyGeneration(allowGeneration);
        properties.setPartnerKeyFile(keyFile.toString());
        return new ProductionExportGuard(properties, new InMemoryInfrastructureCache(), mapper);
    }

    private HttpServletRequest request() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn("10.20.1.2");
        return request;
    }

    @SuppressWarnings("unchecked")
    @Test
    void issuedPrivateKeySignsAndServerKeepsOnlyPublicKey(@TempDir Path dir) throws Exception {
        Path keyFile = dir.resolve("trusted-keys.json");
        ProductionExportGuard guard = guard(keyFile, true);
        ConnectionExportAuthorizationService auth = new ConnectionExportAuthorizationService(
                guard, new InMemoryInfrastructureCache(), mapper);
        InfrastructureSecurityContext security = mock(InfrastructureSecurityContext.class);
        when(security.currentUser()).thenReturn(new InfraUser(1L, "alice", SUPER_ADMIN));
        InfrastructureConnectionExportController controller =
                new InfrastructureConnectionExportController(security, guard, auth, mapper);

        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("name", "ci-worker-01");
        Result<Map<String, Object>> result = controller.issuePartnerKey(body, request()).getBody();
        assertNotNull(result);
        Map<String, Object> data = result.getData();
        assertEquals("ci-worker-01", data.get("name"));
        String privateKeyPem = String.valueOf(data.get("privateKeyPem"));
        assertTrue(privateKeyPem.contains("BEGIN PRIVATE KEY"), "私钥必须只在此次响应中出现");

        // 本机文件里只有公钥——私钥落盘就是事故
        String stored = new String(Files.readAllBytes(keyFile), StandardCharsets.UTF_8);
        assertTrue(stored.contains("ci-worker-01"));
        assertFalse(stored.contains("PRIVATE KEY"), "本机不得持久化私钥");

        // 用返回的私钥签名 → 守卫验签通过
        String base64Der = privateKeyPem
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        java.security.PrivateKey privateKey = KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64Der)));
        String timestamp = String.valueOf(System.currentTimeMillis() / 1000L);
        String nonce = "partner-nonce-0001";
        String canonical = "GET\n/api/infrastructure/connections/dbx-config?scope=all\n"
                + timestamp + "\n" + nonce + "\n" + ProductionExportGuard.sha256Hex(new byte[0]);
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(privateKey);
        signer.update(canonical.getBytes(StandardCharsets.UTF_8));
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put(ProductionExportGuard.HEADER_KEY, "ci-worker-01");
        headers.put(ProductionExportGuard.HEADER_TIMESTAMP, timestamp);
        headers.put(ProductionExportGuard.HEADER_NONCE, nonce);
        headers.put(ProductionExportGuard.HEADER_SIGNATURE,
                Base64.getEncoder().encodeToString(signer.sign()));
        assertTrue(guard.evaluateSigned(SUPER_ADMIN, "10.20.1.2", headers, "GET",
                "/api/infrastructure/connections/dbx-config?scope=all", new byte[0]).allowed);
        // 同一 nonce 重放拒绝
        assertEquals(ProductionExportGuard.REASON_SIGNATURE_INVALID,
                guard.evaluateSigned(SUPER_ADMIN, "10.20.1.2", headers, "GET",
                        "/api/infrastructure/connections/dbx-config?scope=all", new byte[0]).reason);

        Map<String, String> keys = mapper.readValue(Files.readAllBytes(keyFile),
                new TypeReference<Map<String, String>>() { });
        assertTrue(keys.containsKey("ci-worker-01"));
    }

    @Test
    void generationIsOffByDefault(@TempDir Path dir) {
        ProductionExportGuard guard = guard(dir.resolve("keys.json"), false);
        ConnectionExportAuthorizationService auth = new ConnectionExportAuthorizationService(
                guard, new InMemoryInfrastructureCache(), mapper);
        InfrastructureSecurityContext security = mock(InfrastructureSecurityContext.class);
        when(security.currentUser()).thenReturn(new InfraUser(1L, "alice", SUPER_ADMIN));
        InfrastructureConnectionExportController controller =
                new InfrastructureConnectionExportController(security, guard, auth, mapper);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("name", "ci-worker-02");
        assertEquals(403, controller.issuePartnerKey(body, request()).getStatusCodeValue());
        assertFalse(Files.exists(dir.resolve("keys.json")));
    }

    @Test
    void nonSuperAdminCannotGenerate(@TempDir Path dir) {
        ProductionExportGuard guard = guard(dir.resolve("keys.json"), true);
        ConnectionExportAuthorizationService auth = new ConnectionExportAuthorizationService(
                guard, new InMemoryInfrastructureCache(), mapper);
        InfrastructureSecurityContext security = mock(InfrastructureSecurityContext.class);
        when(security.currentUser()).thenReturn(new InfraUser(
                2L, "viewer", Collections.singleton("infra:connection:view")));
        InfrastructureConnectionExportController controller =
                new InfrastructureConnectionExportController(security, guard, auth, mapper);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("name", "ci-worker-03");
        assertEquals(403, controller.issuePartnerKey(body, request()).getStatusCodeValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void partnerListRevokeImmediateCacheInvalidationAndAudit(@TempDir Path dir) throws Exception {
        Path keyFile = dir.resolve("trusted-keys.json");
        ProductionExportGuard guard = guard(keyFile, true);
        ConnectionExportAuthorizationService auth = new ConnectionExportAuthorizationService(
                guard, new InMemoryInfrastructureCache(), mapper);
        InfrastructureSecurityContext security = mock(InfrastructureSecurityContext.class);
        when(security.currentUser()).thenReturn(new InfraUser(101L, "AliceDisplay", SUPER_ADMIN));
        java.util.List<io.github.dengmeiluan.infra.spi.InfraAuditEvent> events =
                new java.util.ArrayList<io.github.dengmeiluan.infra.spi.InfraAuditEvent>();
        InfrastructureConnectionExportController controller =
                new InfrastructureConnectionExportController(security, guard, auth, mapper, events::add);

        // 1) 签发 partner 密钥
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("name", "jumpbox-01");
        Result<Map<String, Object>> issued = controller.issuePartnerKey(body, request()).getBody();
        assertNotNull(issued);
        String privateKeyPem = String.valueOf(issued.getData().get("privateKeyPem"));
        String expectedFp = String.valueOf(issued.getData().get("publicKeyFingerprint"));

        // 2) GET /partners 列表：返回名称 + SHA-256 指纹，绝不出现私钥
        Result<Map<String, Object>> listed = controller.listPartnerKeys(request()).getBody();
        assertNotNull(listed);
        java.util.List<Map<String, Object>> partners =
                (java.util.List<Map<String, Object>>) listed.getData().get("partners");
        assertEquals(1, partners.size());
        assertEquals("jumpbox-01", partners.get(0).get("name"));
        assertEquals(expectedFp, partners.get(0).get("publicKeyFingerprint"));
        assertFalse(mapper.writeValueAsString(listed).contains("PRIVATE KEY"), "列表绝不得返回私钥");

        // 3) DELETE /partners/{name} 吊销：立即失效内存缓存，紧随其后的签名立刻被拒
        org.springframework.http.ResponseEntity<Result<Map<String, Object>>> revoked =
                controller.revokePartnerKey("jumpbox-01", request());
        assertEquals(200, revoked.getStatusCodeValue());
        assertEquals(Boolean.TRUE, revoked.getBody().getData().get("revoked"));

        // 吊销后列表为空
        Result<Map<String, Object>> afterRevoke = controller.listPartnerKeys(request()).getBody();
        assertEquals(0, ((java.util.List<?>) afterRevoke.getData().get("partners")).size());

        // 用已吊销私钥签名立即被拒（无 mtime 延迟）
        String base64Der = privateKeyPem
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        java.security.PrivateKey privateKey = KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64Der)));
        String ts = String.valueOf(System.currentTimeMillis() / 1000L);
        String nonce = "revoked-nonce-0001";
        String canonical = "GET\n/api/infrastructure/connections/dbx-config?scope=all\n"
                + ts + "\n" + nonce + "\n" + ProductionExportGuard.sha256Hex(new byte[0]);
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(privateKey);
        signer.update(canonical.getBytes(StandardCharsets.UTF_8));
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put(ProductionExportGuard.HEADER_KEY, "jumpbox-01");
        headers.put(ProductionExportGuard.HEADER_TIMESTAMP, ts);
        headers.put(ProductionExportGuard.HEADER_NONCE, nonce);
        headers.put(ProductionExportGuard.HEADER_SIGNATURE,
                Base64.getEncoder().encodeToString(signer.sign()));
        assertEquals(ProductionExportGuard.REASON_SIGNATURE_INVALID,
                guard.evaluateSigned(SUPER_ADMIN, "10.20.1.2", headers, "GET",
                        "/api/infrastructure/connections/dbx-config?scope=all", new byte[0]).reason);

        // 4) 再次吊销不存在的 partner -> 404
        assertEquals(404, controller.revokePartnerKey("jumpbox-01", request()).getStatusCodeValue());

        // 5) OAuth authorize / token 也记审计且绑定不可变 userId（改昵称仍可兑换，换 userId 同昵称被拒）
        Result<Map<String, Object>> authRes = controller.authorize(request()).getBody();
        String code = String.valueOf(authRes.getData().get("code"));
        // 换同昵称的不同 userId -> 403 SUBJECT_MISMATCH
        when(security.currentUser()).thenReturn(new InfraUser(202L, "AliceDisplay", SUPER_ADMIN));
        Map<String, Object> tokenReq = Collections.<String, Object>singletonMap("code", code);
        assertEquals(403, controller.token(tokenReq, request()).getStatusCodeValue());

        // 同 userId 改昵称 -> 成功兑换
        when(security.currentUser()).thenReturn(new InfraUser(101L, "AliceOldNick", SUPER_ADMIN));
        String code2 = String.valueOf(controller.authorize(request()).getBody().getData().get("code"));
        when(security.currentUser()).thenReturn(new InfraUser(101L, "AliceNewNick", SUPER_ADMIN));
        assertEquals(200, controller.token(
                Collections.<String, Object>singletonMap("code", code2), request()).getStatusCodeValue());

        // 6) 审计事件覆盖全链路且绝不泄露私钥/code
        assertTrue(events.stream().anyMatch(e -> "DBX_PARTNER_KEY_ISSUE".equals(e.getAction()) && e.isSuccess()));
        assertTrue(events.stream().anyMatch(e -> "DBX_PARTNER_KEY_REVOKE".equals(e.getAction()) && e.isSuccess()));
        assertTrue(events.stream().anyMatch(e -> "DBX_EXPORT_AUTHORIZE".equals(e.getAction()) && e.isSuccess()));
        assertTrue(events.stream().anyMatch(e -> "DBX_EXPORT_TOKEN".equals(e.getAction()) && e.isSuccess()));
        for (io.github.dengmeiluan.infra.spi.InfraAuditEvent e : events) {
            assertFalse(String.valueOf(e.getResource()).contains("PRIVATE KEY"));
            assertFalse(String.valueOf(e.getResource()).contains(code2));
        }
    }

    @Test
    void nonSuperAdminCannotListOrRevokePartnersAndDenialIsAudited(@TempDir Path dir) {
        ProductionExportGuard guard = guard(dir.resolve("keys.json"), true);
        ConnectionExportAuthorizationService auth = new ConnectionExportAuthorizationService(
                guard, new InMemoryInfrastructureCache(), mapper);
        InfrastructureSecurityContext security = mock(InfrastructureSecurityContext.class);
        when(security.currentUser()).thenReturn(new InfraUser(
                2L, "viewer", Collections.singleton("infra:connection:view")));
        java.util.List<io.github.dengmeiluan.infra.spi.InfraAuditEvent> events =
                new java.util.ArrayList<io.github.dengmeiluan.infra.spi.InfraAuditEvent>();
        InfrastructureConnectionExportController controller =
                new InfrastructureConnectionExportController(security, guard, auth, mapper, events::add);
        assertEquals(403, controller.listPartnerKeys(request()).getStatusCodeValue());
        assertEquals(403, controller.revokePartnerKey("any-partner", request()).getStatusCodeValue());
        assertTrue(events.stream().anyMatch(e ->
                "DBX_PARTNER_KEY_LIST".equals(e.getAction()) && !e.isSuccess()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void byokPublicKeyUploadWorksWithoutServerGenerationAndRejectsWeakOrPrivateKeys(@TempDir Path dir) throws Exception {
        Path keyFile = dir.resolve("byok-keys.json");
        // 关闭服务端密钥对生成，BYOK 上传公钥依然允许
        ProductionExportGuard guard = guard(keyFile, false);
        ConnectionExportAuthorizationService auth = new ConnectionExportAuthorizationService(
                guard, new InMemoryInfrastructureCache(), mapper);
        InfrastructureSecurityContext security = mock(InfrastructureSecurityContext.class);
        when(security.currentUser()).thenReturn(new InfraUser(1L, "alice", SUPER_ADMIN));
        java.util.List<io.github.dengmeiluan.infra.spi.InfraAuditEvent> events =
                new java.util.ArrayList<io.github.dengmeiluan.infra.spi.InfraAuditEvent>();
        InfrastructureConnectionExportController controller =
                new InfrastructureConnectionExportController(security, guard, auth, mapper, events::add);

        // 1) 合法 RSA-2048 BYOK 公钥上传
        java.security.KeyPairGenerator gen2048 = java.security.KeyPairGenerator.getInstance("RSA");
        gen2048.initialize(2048);
        java.security.KeyPair pair2048 = gen2048.generateKeyPair();
        String pubPem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getEncoder().encodeToString(pair2048.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";

        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("name", "byok-bastion-01");
        body.put("publicKeyPem", pubPem);
        org.springframework.http.ResponseEntity<Result<Map<String, Object>>> resp =
                controller.issuePartnerKey(body, request());
        assertEquals(200, resp.getStatusCodeValue());
        Map<String, Object> data = resp.getBody().getData();
        assertEquals("byok", data.get("mode"));
        assertEquals(Integer.valueOf(2048), data.get("keyBits"));
        assertFalse(data.containsKey("privateKeyPem"), "BYOK 模式绝不返回私钥");
        assertTrue(guard.hasTrustedPartnerKey("byok-bastion-01"));

        // 2) 拒绝 1024-bit 弱公钥
        java.security.KeyPairGenerator gen1024 = java.security.KeyPairGenerator.getInstance("RSA");
        gen1024.initialize(1024);
        java.security.KeyPair pair1024 = gen1024.generateKeyPair();
        Map<String, Object> weakBody = new LinkedHashMap<String, Object>();
        weakBody.put("name", "weak-box");
        weakBody.put("publicKeyPem", "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getEncoder().encodeToString(pair1024.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----");
        assertEquals(400, controller.issuePartnerKey(weakBody, request()).getStatusCodeValue());

        // 3) 拒绝误上传的 PRIVATE KEY
        Map<String, Object> privBody = new LinkedHashMap<String, Object>();
        privBody.put("name", "leak-box");
        privBody.put("publicKeyPem", "-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----");
        assertEquals(400, controller.issuePartnerKey(privBody, request()).getStatusCodeValue());

        // 4) @PreAuthorize 收紧校验：写/敏感端点均要求 infra:connection:export-production
        for (String methodName : new String[]{"authorize", "token", "listPartnerKeys", "issuePartnerKey", "revokePartnerKey"}) {
            java.lang.reflect.Method matched = null;
            for (java.lang.reflect.Method m : InfrastructureConnectionExportController.class.getDeclaredMethods()) {
                if (m.getName().equals(methodName)) {
                    matched = m;
                    break;
                }
            }
            assertNotNull(matched, methodName);
            org.springframework.security.access.prepost.PreAuthorize ann =
                    matched.getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class);
            assertNotNull(ann, methodName);
            assertTrue(ann.value().contains(ProductionExportProperties.PERMISSION),
                    methodName + " 必须要求 " + ProductionExportProperties.PERMISSION);
        }
        assertTrue(events.stream().anyMatch(e -> "DBX_PARTNER_KEY_REGISTER".equals(e.getAction()) && e.isSuccess()));
    }
}

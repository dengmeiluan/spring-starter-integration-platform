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

import javax.servlet.http.HttpServletRequest;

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
}

package io.github.dengmeiluan.infra.export;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.dengmeiluan.infra.core.InfrastructureBatchExportService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionRelationService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService;
import io.github.dengmeiluan.infra.core.InfrastructureSuggestFacade;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.spi.InMemoryInfrastructureCache;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.web.InfrastructureConnectionController;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.servlet.http.HttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * REST 生产导出闸门（2026-11-24）：403 / OAuth 直通 / 仅测试域 / RSA 直签。
 *
 * <p>用真实控制器 + 真守卫/票据服务，只 mock 数据面与 HTTP 载体——
 * 这样「缺哪一层」的判定链是产品代码在跑，不是测试里另写一份等价逻辑。
 */
class ProductionExportEndpointTest {

    private static final String PATH = "/api/infrastructure/connections/dbx-config";
    private static final Set<String> SUPER_ADMIN = new HashSet<String>(Arrays.asList(
            "infra:connection:view", ProductionExportProperties.PERMISSION));
    private static final Set<String> VIEWER = new HashSet<String>(
            Collections.singletonList("infra:connection:view"));

    private final InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
    private final InfrastructureSecurityContext securityContext = mock(InfrastructureSecurityContext.class);
    private final ObjectMapper mapper = new ObjectMapper();

    private InfrastructureConnectionController controller(ProductionExportGuard guard,
                                                          ConnectionExportAuthorizationService auth) {
        InfrastructureConnectionController controller = new InfrastructureConnectionController(
                service, mapper,
                mock(InfrastructureBatchExportService.class),
                mock(InfrastructureRedisKeyProbeService.class),
                securityContext,
                mock(InfrastructureSuggestFacade.class),
                mock(InfrastructureConnectionRelationService.class));
        if (guard != null) {
            controller.setProductionExportGateway(guard, auth);
        }
        return controller;
    }

    private void rows() {
        Map<String, String> fields = new LinkedHashMap<String, String>();
        fields.put("host", "10.20.30.40");
        fields.put("port", "3306");
        fields.put("database", "order_db");
        fields.put("username", "order_app");
        InfrastructureConnectionVO prod = InfrastructureConnectionVO.builder()
                .connectionId("c-prod").displayName("订单库").productType("MYSQL")
                .environment("prod").detailFields(fields).build();
        InfrastructureConnectionVO test = InfrastructureConnectionVO.builder()
                .connectionId("c-test").displayName("订单库").productType("POLARDB_MYSQL")
                .environment("qa").detailFields(fields).build();
        InfrastructureConnectionListVO page = new InfrastructureConnectionListVO(
                Arrays.asList(prod, test), null, null, null, false);
        when(service.list(any())).thenReturn(page);
    }

    private ProductionExportProperties enabledProps() {
        ProductionExportProperties properties = new ProductionExportProperties();
        properties.setEnabled(true);
        properties.setAllowedCidrs(Collections.singletonList("10.20.0.0/16"));
        return properties;
    }

    private HttpServletRequest request() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRemoteAddr()).thenReturn("10.20.1.2");
        when(request.getRequestURI()).thenReturn(PATH);
        when(request.getQueryString()).thenReturn("scope=all");
        return request;
    }

    private void login(Set<String> permissions) {
        when(securityContext.currentUser()).thenReturn(
                new InfraUser(1L, "alice", permissions));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> body(ResponseEntity<?> response) throws Exception {
        assertNotNull(response.getBody());
        if (response.getBody() instanceof byte[]) {
            return mapper.readValue((byte[]) response.getBody(),
                    new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() { });
        }
        assertTrue(response.getBody() instanceof Map, "导出/拒绝都应为 JSON 对象");
        return (Map<String, Object>) response.getBody();
    }

    @Test
    void productionRowsDeniedWithoutAuthorizationEvenForSuperAdmin() throws Exception {
        rows();
        login(SUPER_ADMIN);
        ProductionExportGuard guard = new ProductionExportGuard(
                enabledProps(), new InMemoryInfrastructureCache(), mapper);
        ConnectionExportAuthorizationService auth = new ConnectionExportAuthorizationService(
                guard, new InMemoryInfrastructureCache(), mapper);
        ResponseEntity<?> response = controller(guard, auth).dbxConfig("all", null, request());
        assertEquals(403, response.getStatusCodeValue());
        assertEquals("EXPORT_TICKET_REQUIRED", body(response).get("code"));
    }

    @Test
    void disabledGuardDeniesProductionButTestScopeStillWorks() throws Exception {
        rows();
        login(VIEWER);
        ResponseEntity<?> denied = controller(null, null).dbxConfig("all", null, request());
        assertEquals(403, denied.getStatusCodeValue());
        assertEquals(ProductionExportGuard.REASON_DISABLED, body(denied).get("code"));

        ResponseEntity<?> testOnly = controller(null, null).dbxConfig("non-production", null, request());
        assertEquals(200, testOnly.getStatusCodeValue());
        Map<String, Object> payload = body(testOnly);
        assertEquals("non-production", payload.get("scope"));
        assertEquals(1, payload.get("omittedProduction"));
        List<?> connections = (List<?>) payload.get("connections");
        assertEquals(1, connections.size());
    }

    @Test
    void oauthTicketUnlocksProductionExport() throws Exception {
        rows();
        login(SUPER_ADMIN);
        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        ProductionExportGuard guard = new ProductionExportGuard(enabledProps(), cache, mapper);
        ConnectionExportAuthorizationService auth = new ConnectionExportAuthorizationService(guard, cache, mapper);
        Map<String, Object> code = auth.authorize(SUPER_ADMIN, "10.20.1.2", "alice");
        Map<String, Object> token = auth.exchange(String.valueOf(code.get("code")),
                SUPER_ADMIN, "10.20.1.2", "alice", null);

        ResponseEntity<?> response = controller(guard, auth)
                .dbxConfig("all", String.valueOf(token.get("token")), request());
        assertEquals(200, response.getStatusCodeValue());
        Map<String, Object> payload = body(response);
        assertEquals("dbx-config", payload.get("format"));
        assertEquals("all", payload.get("scope"));
        assertEquals(0, payload.get("omittedProduction"));
        List<?> connections = (List<?>) payload.get("connections");
        assertEquals(1, connections.size(), "跨环境同端点合并为一条");
        Map<?, ?> merged = (Map<?, ?>) connections.get(0);
        assertEquals(Boolean.TRUE, merged.get("read_only"));
        assertEquals(Boolean.TRUE, merged.get("is_production"));
        assertEquals("", merged.get("password"));
    }

    @Test
    void expiredOrForeignTicketRejected() throws Exception {
        rows();
        login(SUPER_ADMIN);
        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        ProductionExportGuard guard = new ProductionExportGuard(enabledProps(), cache, mapper);
        ConnectionExportAuthorizationService auth = new ConnectionExportAuthorizationService(guard, cache, mapper);
        // alice 的票据给 bob 用不了（用户绑定）
        Map<String, Object> code = auth.authorize(SUPER_ADMIN, "10.20.1.2", "alice");
        String token = String.valueOf(auth.exchange(String.valueOf(code.get("code")),
                SUPER_ADMIN, "10.20.1.2", "alice", null).get("token"));
        when(securityContext.currentUser()).thenReturn(new InfraUser(2L, "bob", SUPER_ADMIN));
        ResponseEntity<?> response = controller(guard, auth).dbxConfig("all", token, request());
        assertEquals(403, response.getStatusCodeValue());
        assertEquals("EXPORT_TICKET_REQUIRED", body(response).get("code"));
    }

    @Test
    void rsaSignatureUnlocksProductionExport() throws Exception {
        rows();
        login(SUPER_ADMIN);
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        ProductionExportProperties properties = enabledProps();
        properties.setRequireSignature(true);
        properties.setTrustedKeys(Collections.singletonMap("partner-a",
                Base64.getEncoder().encodeToString(pair.getPublic().getEncoded())));
        ProductionExportGuard guard = new ProductionExportGuard(
                properties, new InMemoryInfrastructureCache(), mapper);
        ConnectionExportAuthorizationService auth = new ConnectionExportAuthorizationService(
                guard, new InMemoryInfrastructureCache(), mapper);

        String timestamp = String.valueOf(System.currentTimeMillis() / 1000L);
        String nonce = "nonce-20261124-0001";
        String pathAndQuery = PATH + "?scope=all";
        String canonical = "GET\n" + pathAndQuery + "\n" + timestamp + "\n" + nonce + "\n"
                + ProductionExportGuard.sha256Hex(new byte[0]);
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String signature = Base64.getEncoder().encodeToString(signer.sign());

        HttpServletRequest request = request();
        when(request.getHeader(ProductionExportGuard.HEADER_KEY)).thenReturn("partner-a");
        when(request.getHeader(ProductionExportGuard.HEADER_TIMESTAMP)).thenReturn(timestamp);
        when(request.getHeader(ProductionExportGuard.HEADER_NONCE)).thenReturn(nonce);
        when(request.getHeader(ProductionExportGuard.HEADER_SIGNATURE)).thenReturn(signature);

        ResponseEntity<?> response = controller(guard, auth).dbxConfig("all", null, request);
        assertEquals(200, response.getStatusCodeValue());
        assertEquals("all", body(response).get("scope"));
    }

    @Test
    void testOnlyRowsNeedNoAuthorization() throws Exception {
        Map<String, String> fields = new LinkedHashMap<String, String>();
        fields.put("host", "10.20.31.5");
        fields.put("port", "6379");
        InfrastructureConnectionVO redis = InfrastructureConnectionVO.builder()
                .connectionId("c-cache").displayName("会话缓存").productType("REDIS")
                .environment("qa").detailFields(fields).build();
        when(service.list(any())).thenReturn(new InfrastructureConnectionListVO(
                new ArrayList<InfrastructureConnectionVO>(Collections.singletonList(redis)),
                null, null, null, false));
        login(VIEWER);
        ResponseEntity<?> response = controller(null, null).dbxConfig("all", null, request());
        assertEquals(200, response.getStatusCodeValue(),
                "unexpected body: " + (response.getBody() instanceof byte[]
                        ? new String((byte[]) response.getBody(), java.nio.charset.StandardCharsets.UTF_8)
                        : String.valueOf(response.getBody())));
        Map<String, Object> payload = body(response);
        assertEquals("all", payload.get("scope"));
        assertEquals(0, payload.get("omittedProduction"));
        assertFalse(payload.containsKey("note"));
    }
}

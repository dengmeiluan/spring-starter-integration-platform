package io.github.dengmeiluan.infra.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.audit.InMemoryInfraSecurityAuditStore;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditFilter;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.config.InfrastructureAuditProperties;
import io.github.dengmeiluan.infra.core.InfrastructureBatchExportService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionRelationService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService;
import io.github.dengmeiluan.infra.core.InfrastructureSuggestFacade;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;
import io.github.dengmeiluan.infra.spi.InMemoryInfrastructureCache;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.web.InfrastructureConnectionController;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Task 5（W4）通道二单元测试：DBX 导出与授权端点 Fail-Closed 精确 IP 白名单与抗 XFF 伪造。
 */
class DbxExportIpAllowlistAntiSpoofTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> SUPER_ADMIN = new HashSet<String>(Arrays.asList(
            "infra:connection:view", ProductionExportProperties.PERMISSION));
    private static final List<String> PROD_FIVE_IPS = Arrays.asList(
            "127.0.0.1", "::1", "172.16.100.248", "139.196.51.46", "172.16.21.230");

    private static InfraSecurityAuditService auditService() {
        InfrastructureAuditProperties props = new InfrastructureAuditProperties();
        props.setHmacKey("task5-dbx-allowlist-hmac-key");
        return new InfraSecurityAuditService(
                new InMemoryInfraSecurityAuditStore(),
                new InfrastructureAuditDigestService(props),
                new McpProperties(),
                null);
    }

    private static ProductionExportProperties exportProperties(boolean enabled,
                                                             boolean trustForwardedFor,
                                                             List<String> allowedCidrs) {
        ProductionExportProperties props = new ProductionExportProperties();
        props.setEnabled(enabled);
        props.setTrustForwardedFor(trustForwardedFor);
        props.setAllowedCidrs(allowedCidrs);
        return props;
    }

    private static InfrastructureConnectionService connectionServiceWithProdAndQa() {
        InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
        Map<String, String> fields = new LinkedHashMap<String, String>();
        fields.put("host", "10.20.30.40");
        fields.put("port", "3306");
        fields.put("database", "order_db");
        fields.put("username", "order_app");
        InfrastructureConnectionVO prod = InfrastructureConnectionVO.builder()
                .connectionId("c-prod").displayName("订单库").productType("MYSQL")
                .environment("prod").detailFields(fields).build();
        InfrastructureConnectionVO qa = InfrastructureConnectionVO.builder()
                .connectionId("c-qa").displayName("测试库").productType("MYSQL")
                .environment("qa").detailFields(fields).build();
        when(service.list(any())).thenReturn(new InfrastructureConnectionListVO(
                Arrays.asList(prod, qa), null, null, null, false));
        return service;
    }

    private static InfrastructureSecurityContext superAdminSecurity() {
        InfrastructureSecurityContext sec = mock(InfrastructureSecurityContext.class);
        when(sec.currentUser()).thenReturn(new InfraUser(1L, "ops-admin", SUPER_ADMIN));
        return sec;
    }

    private static MockHttpServletRequest request(String method, String uri, String remoteAddr, String xff) {
        MockHttpServletRequest req = new MockHttpServletRequest(method, uri);
        req.setRemoteAddr(remoteAddr);
        if (xff != null) {
            req.addHeader("X-Forwarded-For", xff);
        }
        return req;
    }

    @Test
    void blocksUntrustedAndSpoofedXffAcrossAllDbxEndpointsWhileAuthorizationDegradesTo200() throws Exception {
        ProductionExportProperties props = exportProperties(true, true, PROD_FIVE_IPS);
        assertEquals(TrustedClientIpResolver.DEFAULT_TRUSTED_PROXIES, props.getTrustedProxies());

        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        ProductionExportGuard guard = new ProductionExportGuard(props, cache, MAPPER);
        ConnectionExportAuthorizationService authService =
                new ConnectionExportAuthorizationService(guard, cache, MAPPER);
        InfraSecurityAuditService audit = auditService();
        InfrastructureSecurityContext sec = superAdminSecurity();

        InfrastructureConnectionExportController exportController =
                new InfrastructureConnectionExportController(sec, guard, authService, MAPPER);
        exportController.setSecurityAuditService(audit);

        InfrastructureConnectionController connController = new InfrastructureConnectionController(
                connectionServiceWithProdAndQa(), MAPPER,
                mock(InfrastructureBatchExportService.class),
                mock(InfrastructureRedisKeyProbeService.class),
                sec,
                mock(InfrastructureSuggestFacade.class),
                mock(InfrastructureConnectionRelationService.class));
        connController.setProductionExportGateway(guard, authService);
        connController.setSecurityAuditService(audit);

        // 1) DBX 口径 1：办公网 IP（192.168.10.175）调 scope=non-production 返回 200（仅测试连接，0 条生产），不触发 IP 拒绝审计
        MockHttpServletRequest officeNonProdReq = request(
                "GET", "/api/infrastructure/connections/dbx-config", "192.168.10.175", null);
        ResponseEntity<?> nonProdAllowed = connController.dbxConfig("non-production", null, null, officeNonProdReq);
        assertEquals(200, nonProdAllowed.getStatusCodeValue());
        assertEquals("non-production", nonProdAllowed.getHeaders().getFirst("X-Infra-Export-Scope"));
        assertEquals("1", nonProdAllowed.getHeaders().getFirst("X-Infra-Export-Omitted-Production"));
        @SuppressWarnings("unchecked")
        Map<String, Object> nonProdPayload = MAPPER.readValue((byte[]) nonProdAllowed.getBody(), Map.class);
        assertEquals("non-production", nonProdPayload.get("scope"));
        assertEquals(Integer.valueOf(1), nonProdPayload.get("omittedProduction"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> nonProdConns = (List<Map<String, Object>>) nonProdPayload.get("connections");
        assertEquals(1, nonProdConns.size());
        assertFalse(String.valueOf(nonProdConns.get(0).get("name")).contains("订单库"));

        // 2) 直连办公网/非法 IP 伪造 XFF: 127.0.0.1 调 scope=all、默认（null scope）与生产授权面全部 403 DBX_EXPORT_IP_DENIED
        MockHttpServletRequest directSpoofDbx = request(
                "GET", "/api/infrastructure/connections/dbx-config", "192.168.10.175", "127.0.0.1");
        ResponseEntity<?> allBlocked = connController.dbxConfig("all", null, null, directSpoofDbx);
        assertEquals(403, allBlocked.getStatusCodeValue());
        assertEquals("no-store", allBlocked.getHeaders().getCacheControl());
        @SuppressWarnings("unchecked")
        Map<String, Object> allBlockedBody = (Map<String, Object>) allBlocked.getBody();
        assertNotNull(allBlockedBody);
        assertEquals("DBX_EXPORT_IP_DENIED", allBlockedBody.get("errorCode"));

        ResponseEntity<?> defaultScopeBlocked = connController.dbxConfig(null, null, null, directSpoofDbx);
        assertEquals(403, defaultScopeBlocked.getStatusCodeValue());
        @SuppressWarnings("unchecked")
        Map<String, Object> defaultBlockedBody = (Map<String, Object>) defaultScopeBlocked.getBody();
        assertEquals("DBX_EXPORT_IP_DENIED", defaultBlockedBody.get("errorCode"));

        ResponseEntity<Result<Map<String, Object>>> authzBlocked = exportController.authorize(
                request("POST", "/api/infrastructure/connections/dbx-config/authorize", "192.168.10.175", "127.0.0.1"));
        assertEquals(403, authzBlocked.getStatusCodeValue());
        assertEquals("DBX_EXPORT_IP_DENIED", authzBlocked.getBody().getData().get("errorCode"));

        ResponseEntity<Result<Map<String, Object>>> tokenBlocked = exportController.token(
                Collections.<String, Object>singletonMap("code", "dummy"),
                request("POST", "/api/infrastructure/connections/dbx-config/token", "192.168.10.175", "127.0.0.1"));
        assertEquals(403, tokenBlocked.getStatusCodeValue());
        assertEquals("DBX_EXPORT_IP_DENIED", tokenBlocked.getBody().getData().get("errorCode"));

        ResponseEntity<Result<Map<String, Object>>> partnersGetBlocked = exportController.listPartnerKeys(
                request("GET", "/api/infrastructure/connections/dbx-config/partners", "192.168.10.175", "127.0.0.1"));
        assertEquals(403, partnersGetBlocked.getStatusCodeValue());
        assertEquals("DBX_EXPORT_IP_DENIED", partnersGetBlocked.getBody().getData().get("errorCode"));

        ResponseEntity<Result<Map<String, Object>>> partnersPostBlocked = exportController.issuePartnerKey(
                Collections.<String, Object>singletonMap("name", "box-1"),
                request("POST", "/api/infrastructure/connections/dbx-config/partners", "192.168.10.175", "127.0.0.1"));
        assertEquals(403, partnersPostBlocked.getStatusCodeValue());

        ResponseEntity<Result<Map<String, Object>>> partnersDelBlocked = exportController.revokePartnerKey(
                "box-1",
                request("DELETE", "/api/infrastructure/connections/dbx-config/partners/box-1", "192.168.10.175", "127.0.0.1"));
        assertEquals(403, partnersDelBlocked.getStatusCodeValue());

        // 3) GET /authorization 在非法 IP 下返回 HTTP 200 降级态（前端仅禁用全量含生产导出，保留仅测试导出）
        ResponseEntity<Result<Map<String, Object>>> authStatus = exportController.status(
                request("GET", "/api/infrastructure/connections/dbx-config/authorization", "192.168.10.175", "127.0.0.1"));
        assertEquals(200, authStatus.getStatusCodeValue());
        Map<String, Object> statusData = authStatus.getBody().getData();
        assertEquals(Boolean.FALSE, statusData.get("allowed"));
        assertEquals(Boolean.FALSE, statusData.get("ipAllowed"));
        assertEquals("DBX_EXPORT_IP_DENIED", statusData.get("reason"));

        // 4) 经可信 Nginx 伪造 XFF: 127.0.0.1, 192.168.10.175 调 scope=all -> 403 + xffSpoofSuspected=true + CRITICAL 审计
        ResponseEntity<?> nginxSpoof = connController.dbxConfig("all", null, null,
                request("GET", "/api/infrastructure/connections/dbx-config", "127.0.0.1", "127.0.0.1, 192.168.10.175"));
        assertEquals(403, nginxSpoof.getStatusCodeValue());

        // 5) 校验 HMAC 安全审计（scope=all + default + 5 个授权面 + nginx spoof scope=all = 8 条）
        InfraSecurityAuditFilter filter = new InfraSecurityAuditFilter();
        filter.setGuardTriggered(InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED);
        List<InfraSecurityAuditRecord> auditRows = audit.query(filter);
        assertEquals(8, auditRows.size());
        for (InfraSecurityAuditRecord rec : auditRows) {
            assertTrue(audit.verifyIntegrity(rec));
            assertTrue(rec.isXffSpoofSuspected());
            assertEquals(InfraSecurityAuditRecord.RISK_CRITICAL, rec.getRiskLevel());
        }
    }

    @Test
    void allowsFiveProdIpsIncludingExpandedIpv6AndFailsClosedWhenEnabledWithEmptyCidrs() throws Exception {
        // 1) enabled=true 但 allowedCidrs 空集 -> scope=all 必须 fail-closed 403，scope=non-production 按口径 1 放行仅测试域
        ProductionExportProperties emptyProps = exportProperties(true, true, Collections.<String>emptyList());
        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        ProductionExportGuard emptyGuard = new ProductionExportGuard(emptyProps, cache, MAPPER);
        ConnectionExportAuthorizationService emptyAuth =
                new ConnectionExportAuthorizationService(emptyGuard, cache, MAPPER);
        InfrastructureSecurityContext sec = superAdminSecurity();

        InfrastructureConnectionController emptyConnCtrl = new InfrastructureConnectionController(
                connectionServiceWithProdAndQa(), MAPPER,
                mock(InfrastructureBatchExportService.class),
                mock(InfrastructureRedisKeyProbeService.class),
                sec,
                mock(InfrastructureSuggestFacade.class),
                mock(InfrastructureConnectionRelationService.class));
        emptyConnCtrl.setProductionExportGateway(emptyGuard, emptyAuth);
        assertEquals(403, emptyConnCtrl.dbxConfig("all", null, null,
                request("GET", "/api/infrastructure/connections/dbx-config", "127.0.0.1", null)).getStatusCodeValue());
        assertEquals(200, emptyConnCtrl.dbxConfig("non-production", null, null,
                request("GET", "/api/infrastructure/connections/dbx-config", "192.168.10.175", null)).getStatusCodeValue());

        InfrastructureConnectionExportController emptyExportCtrl =
                new InfrastructureConnectionExportController(sec, emptyGuard, emptyAuth, MAPPER);
        Map<String, Object> emptyStatus = emptyExportCtrl.status(
                request("GET", "/api/infrastructure/connections/dbx-config/authorization", "127.0.0.1", null))
                .getBody().getData();
        assertEquals(Boolean.FALSE, emptyStatus.get("ipAllowed"));
        assertEquals(Boolean.FALSE, emptyStatus.get("allowed"));
        assertEquals("DBX_EXPORT_IP_DENIED", emptyStatus.get("reason"));

        // 2) 5 个登记生产机 IP（含 0:0:0:0:0:0:0:1 与 Nginx 转 172.16.21.230）正常放行
        ProductionExportProperties fiveProps = exportProperties(true, true, PROD_FIVE_IPS);
        ProductionExportGuard guard = new ProductionExportGuard(fiveProps, cache, MAPPER);
        ConnectionExportAuthorizationService auth =
                new ConnectionExportAuthorizationService(guard, cache, MAPPER);
        InfrastructureConnectionController connCtrl = new InfrastructureConnectionController(
                connectionServiceWithProdAndQa(), MAPPER,
                mock(InfrastructureBatchExportService.class),
                mock(InfrastructureRedisKeyProbeService.class),
                sec,
                mock(InfrastructureSuggestFacade.class),
                mock(InfrastructureConnectionRelationService.class));
        connCtrl.setProductionExportGateway(guard, auth);
        InfrastructureConnectionExportController exportCtrl =
                new InfrastructureConnectionExportController(sec, guard, auth, MAPPER);

        assertTrue(guard.isIpAllowed("0:0:0:0:0:0:0:1"));
        assertTrue(guard.isIpAllowed("::ffff:172.16.21.230"));
        assertFalse(guard.isIpAllowed("192.168.10.59"));

        assertEquals(200, connCtrl.dbxConfig("non-production", null, null,
                request("GET", "/api/infrastructure/connections/dbx-config", "0:0:0:0:0:0:0:1", null))
                .getStatusCodeValue());
        assertEquals(200, connCtrl.dbxConfig("non-production", null, null,
                request("GET", "/api/infrastructure/connections/dbx-config", "127.0.0.1", "172.16.21.230"))
                .getStatusCodeValue());

        Map<String, Object> allowedStatus = exportCtrl.status(
                request("GET", "/api/infrastructure/connections/dbx-config/authorization", "127.0.0.1", "172.16.21.230"))
                .getBody().getData();
        assertEquals(Boolean.TRUE, allowedStatus.get("ipAllowed"));
        assertEquals(Boolean.TRUE, allowedStatus.get("allowed"));
        assertEquals("OK", allowedStatus.get("reason"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void disabledExportWithEmptyCidrsReturnsProductionExportDisabledInsteadOfFalseIpDeniedAudit() {
        ProductionExportProperties disabledProps = exportProperties(false, false, Collections.<String>emptyList());
        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        ProductionExportGuard guard = new ProductionExportGuard(disabledProps, cache, MAPPER);
        ConnectionExportAuthorizationService auth =
                new ConnectionExportAuthorizationService(guard, cache, MAPPER);
        InfraSecurityAuditService audit = auditService();
        InfrastructureSecurityContext sec = superAdminSecurity();

        InfrastructureConnectionExportController exportCtrl =
                new InfrastructureConnectionExportController(sec, guard, auth, MAPPER);
        exportCtrl.setSecurityAuditService(audit);

        // 1) GET /authorization：顶层 ipAllowed 与 nested productionExport.ipAllowed 一致均为 true，原因为 PRODUCTION_EXPORT_DISABLED
        Map<String, Object> statusData = exportCtrl.status(
                request("GET", "/api/infrastructure/connections/dbx-config/authorization", "192.168.10.59", null))
                .getBody().getData();
        assertEquals(Boolean.FALSE, statusData.get("allowed"));
        assertEquals(Boolean.TRUE, statusData.get("ipAllowed"));
        assertEquals(ProductionExportGuard.REASON_DISABLED, statusData.get("reason"));
        Map<String, Object> nested = (Map<String, Object>) statusData.get("productionExport");
        assertNotNull(nested);
        assertEquals(Boolean.TRUE, nested.get("ipAllowed"));

        // 2) 五个门控端点均应返回 PRODUCTION_EXPORT_DISABLED，且不得写出 DBX_EXPORT_IP_DENIED 高危审计
        ResponseEntity<Result<Map<String, Object>>> authResp = exportCtrl.authorize(
                request("POST", "/api/infrastructure/connections/dbx-config/authorize", "192.168.10.59", null));
        assertEquals(403, authResp.getStatusCodeValue());
        assertEquals(ProductionExportGuard.REASON_DISABLED, authResp.getBody().getData().get("code"));

        ResponseEntity<Result<Map<String, Object>>> tokenResp = exportCtrl.token(
                Collections.<String, Object>singletonMap("code", "dummy-code"),
                request("POST", "/api/infrastructure/connections/dbx-config/token", "192.168.10.59", null));
        assertEquals(403, tokenResp.getStatusCodeValue());
        assertEquals(ProductionExportGuard.REASON_DISABLED, tokenResp.getBody().getData().get("code"));

        ResponseEntity<Result<Map<String, Object>>> listResp = exportCtrl.listPartnerKeys(
                request("GET", "/api/infrastructure/connections/dbx-config/partners", "192.168.10.59", null));
        assertEquals(403, listResp.getStatusCodeValue());
        assertEquals(ProductionExportGuard.REASON_DISABLED, listResp.getBody().getData().get("code"));

        ResponseEntity<Result<Map<String, Object>>> issueResp = exportCtrl.issuePartnerKey(
                Collections.<String, Object>singletonMap("name", "box-1"),
                request("POST", "/api/infrastructure/connections/dbx-config/partners", "192.168.10.59", null));
        assertEquals(403, issueResp.getStatusCodeValue());
        assertEquals(ProductionExportGuard.REASON_DISABLED, issueResp.getBody().getData().get("code"));

        ResponseEntity<Result<Map<String, Object>>> revokeResp = exportCtrl.revokePartnerKey(
                "box-1",
                request("DELETE", "/api/infrastructure/connections/dbx-config/partners/box-1", "192.168.10.59", null));
        assertEquals(403, revokeResp.getStatusCodeValue());
        assertEquals(ProductionExportGuard.REASON_DISABLED, revokeResp.getBody().getData().get("code"));

        InfraSecurityAuditFilter ipFilter = new InfraSecurityAuditFilter();
        ipFilter.setGuardTriggered(InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED);
        assertEquals(0, audit.query(ipFilter).size(), "disabled+空CIDR 时绝不得误记 DBX_EXPORT_IP_DENIED");

        // 3) 若 enabled=false 但显式配置了 allowedCidrs，则 IP 白名单仍强制生效
        ProductionExportProperties disabledWithCidr = exportProperties(false, false, Collections.singletonList("10.20.0.0/16"));
        ProductionExportGuard cidrGuard = new ProductionExportGuard(disabledWithCidr, cache, MAPPER);
        ConnectionExportAuthorizationService cidrAuth =
                new ConnectionExportAuthorizationService(cidrGuard, cache, MAPPER);
        InfrastructureConnectionExportController cidrCtrl =
                new InfrastructureConnectionExportController(sec, cidrGuard, cidrAuth, MAPPER);
        cidrCtrl.setSecurityAuditService(audit);

        Map<String, Object> deniedStatus = cidrCtrl.status(
                request("GET", "/api/infrastructure/connections/dbx-config/authorization", "192.168.10.59", null))
                .getBody().getData();
        assertEquals(Boolean.FALSE, deniedStatus.get("ipAllowed"));
        assertEquals(Boolean.FALSE, ((Map<String, Object>) deniedStatus.get("productionExport")).get("ipAllowed"));
        assertEquals("DBX_EXPORT_IP_DENIED", deniedStatus.get("reason"));

        ResponseEntity<Result<Map<String, Object>>> deniedAuth = cidrCtrl.authorize(
                request("POST", "/api/infrastructure/connections/dbx-config/authorize", "192.168.10.59", null));
        assertEquals(403, deniedAuth.getStatusCodeValue());
        assertEquals("DBX_EXPORT_IP_DENIED", deniedAuth.getBody().getData().get("errorCode"));
        assertEquals(1, audit.query(ipFilter).size());

        Map<String, Object> allowedCidrStatus = cidrCtrl.status(
                request("GET", "/api/infrastructure/connections/dbx-config/authorization", "10.20.1.2", null))
                .getBody().getData();
        assertEquals(Boolean.TRUE, allowedCidrStatus.get("ipAllowed"));
        assertEquals(Boolean.TRUE, ((Map<String, Object>) allowedCidrStatus.get("productionExport")).get("ipAllowed"));
        assertEquals(ProductionExportGuard.REASON_DISABLED, allowedCidrStatus.get("reason"));
    }
}

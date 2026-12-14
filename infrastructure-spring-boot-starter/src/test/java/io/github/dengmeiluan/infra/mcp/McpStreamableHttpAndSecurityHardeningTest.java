package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.mcp.key.InMemoryMcpKeyStore;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.mcp.key.McpKeySpec;
import io.github.dengmeiluan.infra.mcp.key.McpSecretCipher;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Task 7 RED/GREEN 契约单测：Streamable HTTP 合规、多认证头、Origin 校验、
 * notifications/cancelled 鉴权与租户隔离、McpScopeEnforcer 资源面隔离、校验前置不扣配额、
 * 协议元数据修正（completions + RFC 5424 8 级日志）、可恢复错误 isError=true 与异步合规信封。
 */
class McpStreamableHttpAndSecurityHardeningTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final InfrastructureAuditLogger NOOP_AUDIT = event -> { };

    private static McpProperties propertiesWithTwoKeys() {
        McpProperties props = new McpProperties();
        props.setEnabled(true);
        props.setAllowedOrigins(Collections.singletonList("https://console.internal"));

        McpProperties.Key keyA = new McpProperties.Key();
        keyA.setName("key-a");
        keyA.setToken("tok-a-secret");
        keyA.setPermissions(Arrays.asList("infra:connection:view", "infra:config:view", "infra:resource-locator:view"));

        McpProperties.Key keyB = new McpProperties.Key();
        keyB.setName("key-b");
        keyB.setToken("tok-b-secret");
        keyB.setPermissions(Arrays.asList("infra:connection:view"));

        props.setKeys(Arrays.asList(keyA, keyB));
        return props;
    }

    @Test
    @SuppressWarnings("unchecked")
    void streamableHttpAuthHeadersSse405Delete204OriginAndProtocolVersion() throws Exception {
        McpProperties props = propertiesWithTwoKeys();
        McpToolRegistry registry = new McpToolRegistry();
        McpAccessService access = new McpAccessService(props, NOOP_AUDIT);
        McpToolDispatcher dispatcher = (principal, tool, action, args) -> Collections.singletonMap("who", principal.getName());
        McpJsonRpcHandler handler = new McpJsonRpcHandler(registry, access, dispatcher, MAPPER, null, null, props, "/mcp");
        McpController controller = new McpController(handler, "/mcp", props, null);

        // 1. X-Mcp-Token & X-Infra-Mcp-Key authentication
        String toolsListBody = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";
        MockHttpServletRequest reqXToken = new MockHttpServletRequest("POST", "/mcp");
        reqXToken.addHeader("X-Mcp-Token", "tok-a-secret");
        reqXToken.addHeader("MCP-Protocol-Version", "2025-06-18");
        ResponseEntity<Object> resXToken = controller.handle(toolsListBody, null, "tok-a-secret", null, reqXToken);
        assertEquals(200, resXToken.getStatusCodeValue());
        assertEquals("2025-06-18", resXToken.getHeaders().getFirst("MCP-Protocol-Version"));
        Map<String, Object> body1 = (Map<String, Object>) resXToken.getBody();
        assertNotNull(body1.get("result"), "X-Mcp-Token must authenticate tools/list");

        MockHttpServletRequest reqInfraKey = new MockHttpServletRequest("POST", "/mcp");
        reqInfraKey.addHeader("X-Infra-Mcp-Key", "tok-b-secret");
        ResponseEntity<Object> resInfraKey = controller.handle(toolsListBody, null, null, "tok-b-secret", reqInfraKey);
        assertEquals(200, resInfraKey.getStatusCodeValue());
        Map<String, Object> body2 = (Map<String, Object>) resInfraKey.getBody();
        assertNotNull(body2.get("result"), "X-Infra-Mcp-Key must authenticate tools/list");

        // 2. GET /mcp with Accept: text/event-stream (without application/json) -> 405 Method Not Allowed
        MockHttpServletRequest reqSse = new MockHttpServletRequest("GET", "/mcp");
        reqSse.addHeader("Accept", "text/event-stream");
        ResponseEntity<?> resSse = controller.discovery(null, null, null, null, null, reqSse);
        assertEquals(405, resSse.getStatusCodeValue());
        String allow = resSse.getHeaders().getFirst("Allow");
        assertNotNull(allow);
        assertTrue(allow.contains("POST") && allow.contains("DELETE"));

        // 3. DELETE /mcp -> 204 No Content
        MockHttpServletRequest reqDelete = new MockHttpServletRequest("DELETE", "/mcp");
        ResponseEntity<Void> resDelete = controller.deleteSession(reqDelete);
        assertEquals(204, resDelete.getStatusCodeValue());

        // 4. Disallowed Origin -> 403 Forbidden; allowlisted Origin -> 200 OK
        MockHttpServletRequest reqEvilOrigin = new MockHttpServletRequest("POST", "/mcp");
        reqEvilOrigin.setServerName("infra.innodealing.com");
        reqEvilOrigin.addHeader("Origin", "https://evil.attacker.example");
        ResponseEntity<Object> resEvil = controller.handle(toolsListBody, "Bearer tok-a-secret", null, null, reqEvilOrigin);
        assertEquals(403, resEvil.getStatusCodeValue());

        MockHttpServletRequest reqGoodOrigin = new MockHttpServletRequest("POST", "/mcp");
        reqGoodOrigin.setServerName("infra.innodealing.com");
        reqGoodOrigin.addHeader("Origin", "https://console.internal");
        ResponseEntity<Object> resGood = controller.handle(toolsListBody, "Bearer tok-a-secret", null, null, reqGoodOrigin);
        assertEquals(200, resGood.getStatusCodeValue());
    }

    @Test
    void notificationsCancelledRequiresAuthAndIsolatesAcrossKeysWithSameJsonRpcId() throws Exception {
        McpProperties props = propertiesWithTwoKeys();
        McpToolRegistry registry = new McpToolRegistry();
        McpAccessService access = new McpAccessService(props, NOOP_AUDIT);

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean interruptedFlag = new AtomicBoolean(false);

        McpToolDispatcher slowDispatcher = (principal, tool, action, args) -> {
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                interruptedFlag.set(true);
                Thread.currentThread().interrupt();
                throw new java.util.concurrent.CancellationException("interrupted");
            }
            return Collections.singletonMap("done", Boolean.TRUE);
        };

        McpJsonRpcHandler handler = new McpJsonRpcHandler(registry, access, slowDispatcher, MAPPER, null, null, props, "/mcp");
        ExecutorService exec = Executors.newSingleThreadExecutor();
        try {
            String callBody = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"infra_connections\",\"arguments\":{\"action\":\"list\"}}}";
            Future<Object> callFuture = exec.submit(() -> handler.handle(callBody, "Bearer tok-a-secret"));
            assertTrue(entered.await(5, TimeUnit.SECONDS), "Key A call must start");

            String cancelBody = "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\",\"params\":{\"requestId\":1,\"reason\":\"hijack\"}}";

            // Unauthenticated cancel must NOT interrupt Key A
            handler.handle(cancelBody, null);
            Thread.sleep(80);
            assertFalse(interruptedFlag.get(), "Unauthenticated notifications/cancelled must not interrupt Key A");
            assertFalse(callFuture.isDone(), "Key A task must still be running after anonymous cancel");

            // Key B cancelling id=1 must NOT interrupt Key A's id=1
            handler.handle(cancelBody, "Bearer tok-b-secret");
            Thread.sleep(80);
            assertFalse(interruptedFlag.get(), "Key B cancelling id=1 must not interrupt Key A's id=1");
            assertFalse(callFuture.isDone(), "Key A task must still be running after cross-key cancel");

            // Key A cancelling its OWN id=1 MUST interrupt Key A
            handler.handle(cancelBody, "Bearer tok-a-secret");
            Object result = callFuture.get(5, TimeUnit.SECONDS);
            assertTrue(interruptedFlag.get(), "Owner Key A cancelling id=1 must interrupt its own in-flight work");
            assertNotNull(result);
        } finally {
            release.countDown();
            exec.shutdownNow();
        }
    }

    @Test
    void scopeEnforcerBlocksCrossEnvironmentConfigAndResourceReads() {
        InfrastructureConfigCenterService cfgSvc = mock(InfrastructureConfigCenterService.class);
        InfrastructureResourceLocatorService resSvc = mock(InfrastructureResourceLocatorService.class);
        when(resSvc.search(any(InfrastructureResourceQuery.class), any(InfrastructureAccessScope.class)))
                .thenReturn(new PageResult<InfrastructureResourceGroupVO>(0L, Collections.<InfrastructureResourceGroupVO>emptyList()));

        McpResourceReader reader = new McpResourceReader(null, resSvc, null, cfgSvc, MAPPER);

        Set<String> perms = new LinkedHashSet<String>(Arrays.asList("infra:config:view", "infra:resource-locator:view"));
        McpCredentialPolicy qaOnlyPolicy = new McpCredentialPolicy(
                McpCredentialScope.ENDPOINT, null, null,
                Collections.singleton("qa"), null, System.currentTimeMillis());
        McpPrincipal qaPrincipal = new McpPrincipal("qa-agent", perms, false,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "key-qa", qaOnlyPolicy);

        // 1. qa-only key reading infra://configs/prd/app.yml -> SCOPE_FORBIDDEN (-32003)
        McpException cfgEx = assertThrows(McpException.class,
                () -> reader.read(qaPrincipal, "infra://configs/prd/app.yml"));
        assertEquals(-32003, cfgEx.getCode());
        assertTrue(cfgEx.getMessage().contains("SCOPE_FORBIDDEN"), "Actual: " + cfgEx.getMessage());

        // 2. qa-only key reading infra://resources?environment=prod -> SCOPE_FORBIDDEN (-32003)
        McpException resEx = assertThrows(McpException.class,
                () -> reader.read(qaPrincipal, "infra://resources?environment=prod"));
        assertEquals(-32003, resEx.getCode());
        assertTrue(resEx.getMessage().contains("SCOPE_FORBIDDEN"), "Actual: " + resEx.getMessage());

        // 3. qa-only key reading infra://resources (no env filter) pushes down environments=["qa"]
        reader.read(qaPrincipal, "infra://resources");
        ArgumentCaptor<InfrastructureResourceQuery> captor = ArgumentCaptor.forClass(InfrastructureResourceQuery.class);
        verify(resSvc).search(captor.capture(), any(InfrastructureAccessScope.class));
        assertEquals(Collections.singletonList("qa"), captor.getValue().getEnvironments());
    }

    @Test
    @SuppressWarnings("unchecked")
    void preQuotaValidationDoesNotBurnQuotaAndRecoverableErrorsReturnIsErrorTrue() throws Exception {
        McpProperties props = new McpProperties();
        props.setEnabled(true);
        McpToolRegistry registry = new McpToolRegistry();
        InMemoryMcpKeyStore store = new InMemoryMcpKeyStore();
        McpKeyService keyService = new McpKeyService(props, store, new McpSecretCipher("test-master-key"), registry, NOOP_AUDIT);

        Set<String> callerPerms = new LinkedHashSet<String>(Arrays.asList(
                "infra:mcp:key:issue", "infra:connection:view", "infra:config:view"));
        McpKeyService.Caller caller = new McpKeyService.Caller("alice", callerPerms);
        McpKeySpec spec = new McpKeySpec();
        spec.setName("quota-test-key");
        spec.setRole("VIEWER");
        spec.setPermissions(Arrays.asList("infra:connection:view", "infra:config:view"));
        spec.setRequestsPerMinute(30);
        spec.setDailyQuota(10L);
        spec.setMonthlyQuota(100L);
        McpKeyService.Issued issued = keyService.issue(caller, spec);

        McpAccessService access = new McpAccessService(props, NOOP_AUDIT, keyService);
        McpToolDispatcher dispatcher = (principal, tool, action, args) -> {
            // Trigger forgiving enum validation failure with validValues
            McpArgumentValidator.enumValue(args, "provider", Arrays.asList("ALIYUN", "TENCENT"));
            return Collections.singletonMap("ok", Boolean.TRUE);
        };
        McpJsonRpcHandler handler = new McpJsonRpcHandler(registry, access, dispatcher, MAPPER, null, null, props, "/mcp");

        // 1. Typo action must NOT burn quota & must return isError=true with validValues
        String badAction = "{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"infra_connections\",\"arguments\":{\"action\":\"list-typo\"}}}";
        Map<String, Object> badActionRes = (Map<String, Object>) handler.handle(badAction, "Bearer " + issued.getSecret());
        Map<String, Object> badActionResult = (Map<String, Object>) badActionRes.get("result");
        assertNotNull(badActionResult, "Recoverable action error should return result(isError=true), got: " + badActionRes);
        assertEquals(Boolean.TRUE, badActionResult.get("isError"));
        assertNull(badActionResult.get("structuredContent"), "isError=true must omit structuredContent");
        List<Map<String, Object>> badContent = (List<Map<String, Object>>) badActionResult.get("content");
        Map<String, Object> errPayload = MAPPER.readValue(String.valueOf(badContent.get(0).get("text")), Map.class);
        assertEquals("ACTION_UNSUPPORTED", errPayload.get("errorCode"));
        assertTrue(((List<?>) errPayload.get("validValues")).contains("list"));

        McpKeyRecord afterBadAction = store.findById(issued.getRecord().getId());
        assertEquals(0L, afterBadAction.getDayCount(), "Typo action must NOT burn daily quota");

        // 2. ArgumentValidationException inside dispatcher -> isError=true + validValues JSON
        String badEnum = "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"infra_connections\",\"arguments\":{\"action\":\"cloud-api\",\"provider\":\"AWS\"}}}";
        Map<String, Object> badEnumRes = (Map<String, Object>) handler.handle(badEnum, "Bearer " + issued.getSecret());
        Map<String, Object> badEnumResult = (Map<String, Object>) badEnumRes.get("result");
        assertNotNull(badEnumResult);
        assertEquals(Boolean.TRUE, badEnumResult.get("isError"));
        assertNull(badEnumResult.get("structuredContent"));
        List<Map<String, Object>> enumContent = (List<Map<String, Object>>) badEnumResult.get("content");
        Map<String, Object> enumErr = MAPPER.readValue(String.valueOf(enumContent.get(0).get("text")), Map.class);
        assertEquals("ENUM_INVALID", enumErr.get("errorCode"));
        assertEquals(Arrays.asList("ALIYUN", "TENCENT"), enumErr.get("validValues"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void protocolMetadataCompletionsPrefixAdminFilterRfc5424LogLevelsAndCompliantAsyncReceipt() throws Exception {
        McpProperties props = propertiesWithTwoKeys();
        McpToolRegistry registry = new McpToolRegistry();
        McpAccessService access = new McpAccessService(props, NOOP_AUDIT);
        McpToolDispatcher slowDispatcher = (principal, tool, action, args) -> {
            try {
                Thread.sleep(400L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Collections.singletonMap("finished", Boolean.TRUE);
        };
        McpJsonRpcHandler handler = new McpJsonRpcHandler(registry, access, slowDispatcher, MAPPER, null, null, props, "/mcp");
        handler.useSoftBudgetForTest(60L);

        // 1. initialize returns capabilities.completions (not completion)
        Map<String, Object> initRes = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}",
                null);
        Map<String, Object> caps = (Map<String, Object>) ((Map<String, Object>) initRes.get("result")).get("capabilities");
        assertTrue(caps.containsKey("completions"), "Must declare standard 'completions' capability");
        assertFalse(caps.containsKey("completion"), "Must remove non-standard 'completion' typo");

        // 2. completion/complete filters by prefix AND hides admin tool actions from non-admin key
        Map<String, Object> compPrefix = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"completion/complete\","
                        + "\"params\":{\"ref\":{\"type\":\"ref/tool\",\"name\":\"tool/infra_connections\"},"
                        + "\"argument\":{\"name\":\"action\",\"value\":\"ver\"}}}",
                "Bearer tok-a-secret");
        Map<String, Object> compObj = (Map<String, Object>) ((Map<String, Object>) compPrefix.get("result")).get("completion");
        List<String> values = (List<String>) compObj.get("values");
        assertTrue(values.contains("verify"));
        assertTrue(values.contains("verification-history"));
        assertFalse(values.contains("list"), "Prefix 'ver' must filter out non-matching actions");

        Map<String, Object> compAdmin = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"completion/complete\","
                        + "\"params\":{\"ref\":{\"type\":\"ref/tool\",\"name\":\"tool/infra_admin_read\"},"
                        + "\"argument\":{\"name\":\"action\",\"value\":\"\"}}}",
                "Bearer tok-a-secret");
        List<String> adminValues = (List<String>) ((Map<String, Object>) ((Map<String, Object>) compAdmin.get("result"))
                .get("completion")).get("values");
        assertTrue(adminValues.isEmpty(), "Non-admin key must not complete admin tool actions");

        // 3. logging/setLevel supports all 8 RFC 5424 levels
        for (String level : Arrays.asList("debug", "info", "notice", "warning", "error", "critical", "alert", "emergency")) {
            Map<String, Object> logRes = (Map<String, Object>) handler.handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"logging/setLevel\",\"params\":{\"level\":\"" + level + "\"}}",
                    "Bearer tok-a-secret");
            assertNull(logRes.get("error"), "RFC 5424 level must be accepted: " + level);
        }

        // 4. Soft budget overflow promotes to compliant isError=false + async=true + infra_tasks nextCall
        Map<String, Object> asyncRes = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\","
                        + "\"params\":{\"name\":\"infra_connections\",\"arguments\":{\"action\":\"verify\",\"connectionId\":\"c1\"}}}",
                "Bearer tok-a-secret");
        Map<String, Object> asyncResult = (Map<String, Object>) asyncRes.get("result");
        assertNotNull(asyncResult, "Async promotion must return compliant result envelope, not -32004 error");
        assertEquals(Boolean.FALSE, asyncResult.get("isError"));
        Map<String, Object> sc = (Map<String, Object>) asyncResult.get("structuredContent");
        assertEquals("verify", sc.get("action"));
        assertEquals(Boolean.TRUE, sc.get("ok"));
        assertEquals(Boolean.TRUE, sc.get("async"));
        Map<String, Object> data = (Map<String, Object>) sc.get("data");
        assertNotNull(data.get("taskId"));
        Map<String, Object> nextCall = (Map<String, Object>) data.get("nextCall");
        assertEquals("infra_tasks", nextCall.get("tool"));
    }
}

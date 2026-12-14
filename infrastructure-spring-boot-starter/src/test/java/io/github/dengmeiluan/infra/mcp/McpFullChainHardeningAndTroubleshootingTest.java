package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.core.RedisKeyProbeOutcome;
import io.github.dengmeiluan.infra.core.RedisKeyProbeResult;
import io.github.dengmeiluan.infra.export.ConnectionExportAuthorizationService;
import io.github.dengmeiluan.infra.export.ProductionExportGuard;
import io.github.dengmeiluan.infra.export.ProductionExportProperties;
import io.github.dengmeiluan.infra.mcp.key.InMemoryMcpKeyStore;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.mcp.key.McpKeySpec;
import io.github.dengmeiluan.infra.mcp.key.McpSecretCipher;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.InMemoryInfrastructureCache;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceStructureVariantVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.MGF1ParameterSpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MCP 全链路 P0 安全加固、真取消与跨实例懒持久化 TaskStore、AI 一站式排障动作综合单测。
 */
class McpFullChainHardeningAndTroubleshootingTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // ───────────────────────── P0-1: findConnectionPage 越权旁路封堵 ─────────────────────────

    @Test
    void connectionGetBlocksOutOfScopeFindByIdWithoutExistenceOracle() {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        InfrastructureConnectionVO prodRow = InfrastructureConnectionVO.builder()
                .connectionId("c-prod-1")
                .displayName("核心订单库")
                .environment("prod")
                .namespace("ns-prod")
                .productType("MYSQL")
                .build();
        when(connections.findById("c-prod-1")).thenReturn(prodRow);

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                connections,
                mock(InfrastructureResourceLocatorService.class));

        McpCredentialPolicy qaPolicy = new McpCredentialPolicy(
                McpCredentialScope.FULL, null,
                new HashSet<String>(Collections.singletonList("ns-qa")),
                new HashSet<String>(Collections.singletonList("qa")),
                null, 0L);
        McpPrincipal scoped = scopedPrincipal("qa-agent", qaPolicy, "infra:connection:view");

        McpException outOfScope = assertThrows(McpException.class, () ->
                invoker.invoke(scoped, "infra_connections", "get", args("connectionId", "c-prod-1")));
        McpException trulyMissing = assertThrows(McpException.class, () ->
                invoker.invoke(scoped, "infra_connections", "get", args("connectionId", "c-missing")));

        assertEquals(-32602, outOfScope.getCode());
        assertEquals(trulyMissing.getCode(), outOfScope.getCode());
        assertTrue(outOfScope.getMessage().contains("不存在"),
                "越权点查必须返回与不存在同口径文案（零存在性侧信道）：" + outOfScope.getMessage());

        // 同域连接放行
        InfrastructureConnectionVO qaRow = InfrastructureConnectionVO.builder()
                .connectionId("c-qa-1")
                .displayName("测试订单库")
                .environment("qa")
                .namespace("ns-qa")
                .productType("MYSQL")
                .build();
        when(connections.findById("c-qa-1")).thenReturn(qaRow);
        @SuppressWarnings("unchecked")
        Map<String, Object> allowed = (Map<String, Object>) invoker.invoke(
                scoped, "infra_connections", "get", args("connectionId", "c-qa-1"));
        assertNotNull(allowed.get("connection"));
    }

    // ───────────────────────── P0-2: redis-key-probe 作用域 + 便捷定位 ─────────────────────────

    @Test
    void redisKeyProbeEnforcesConnectionScopeAndSupportsErgonomicLookup() {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        InfrastructureRedisKeyProbeService probe = mock(InfrastructureRedisKeyProbeService.class);
        InfrastructureConnectionVO prodRedis = InfrastructureConnectionVO.builder()
                .connectionId("r-prod")
                .displayName("生产缓存")
                .environment("prod")
                .namespace("ns-prod")
                .productType("REDIS")
                .build();
        InfrastructureConnectionVO qaRedis1 = InfrastructureConnectionVO.builder()
                .connectionId("r-qa-1")
                .displayName("会话缓存QA")
                .environment("qa")
                .namespace("ns-qa")
                .productType("REDIS")
                .build();
        InfrastructureConnectionVO qaRedis2 = InfrastructureConnectionVO.builder()
                .connectionId("r-qa-2")
                .displayName("订单缓存QA")
                .environment("qa")
                .namespace("ns-qa")
                .productType("REDIS")
                .build();
        when(connections.findById("r-prod")).thenReturn(prodRedis);

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                connections,
                mock(InfrastructureResourceLocatorService.class));
        invoker.setRedisKeyProbeService(probe);

        McpCredentialPolicy qaPolicy = new McpCredentialPolicy(
                McpCredentialScope.FULL, null,
                new HashSet<String>(Collections.singletonList("ns-qa")),
                new HashSet<String>(Collections.singletonList("qa")),
                null, 0L);
        McpPrincipal scoped = scopedPrincipal("qa-agent", qaPolicy, "infra:connection:view");

        // 1) 指定越权 connectionId 必须在调 probe 前直接拦下
        McpException blocked = assertThrows(McpException.class, () ->
                invoker.invoke(scoped, "infra_connections", "redis-key-probe",
                        args("connectionId", "r-prod", "key", "session:1")));
        assertEquals(-32602, blocked.getCode());
        verify(probe, never()).probe(anyString(), anyString());

        // 2) 省略 connectionId，唯一命中可见 QA Redis 连接时自动探活
        when(connections.list(any())).thenReturn(new InfrastructureConnectionListVO(
                Arrays.asList(prodRedis, qaRedis1), null, Collections.<String>emptyList(), null, true));
        when(probe.probe("r-qa-1", "session:1")).thenReturn(
                new RedisKeyProbeResult("r-qa-1", "session:1", RedisKeyProbeOutcome.FOUND,
                        "hash", Long.valueOf(120L), null, false, Long.valueOf(8L), "ok"));
        Object singleResult = invoker.invoke(scoped, "infra_connections", "redis-key-probe",
                args("environment", "qa", "keyword", "会话", "key", "session:1"));
        assertTrue(singleResult instanceof io.github.dengmeiluan.infra.vo.RedisKeyProbeResultVO);
        assertEquals(Long.valueOf(8L),
                ((io.github.dengmeiluan.infra.vo.RedisKeyProbeResultVO) singleResult).getCardinality());

        // 3) 命中多条可见 Redis 时返回安全候选列表（不含密码/凭据）
        when(connections.list(any())).thenReturn(new InfrastructureConnectionListVO(
                Arrays.asList(qaRedis1, qaRedis2), null, Collections.<String>emptyList(), null, true));
        @SuppressWarnings("unchecked")
        Map<String, Object> ambiguous = (Map<String, Object>) invoker.invoke(
                scoped, "infra_connections", "redis-key-probe",
                args("environment", "qa", "key", "session:1"));
        assertEquals("AMBIGUOUS_CONNECTION", ambiguous.get("outcome"));
        assertEquals(Integer.valueOf(2), ambiguous.get("candidateCount"));
    }

    // ───────────────────────── P0-3: Nacos 生产写硬禁令（McpProductionGuard） ─────────────────────────

    @Test
    void nacosWritesToProductionAreHardBannedByMcpProductionGuard() {
        InfrastructureConfigCenterService configCenter = mock(InfrastructureConfigCenterService.class);
        when(configCenter.listNamespaces()).thenReturn(Arrays.asList(
                InfrastructureConfigNamespaceVO.builder()
                        .namespaceId("uuid-prod-001").namespaceName("order-live").environment("prod").build(),
                InfrastructureConfigNamespaceVO.builder()
                        .namespaceId("uuid-qa-001").namespaceName("order-qa").environment("qa").build()));

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                configCenter);

        McpPrincipal writer = new McpPrincipal("ops-writer",
                new HashSet<String>(Arrays.asList("infra:config:view", "infra:config:write")), true);

        // publish-config / delete-config / rollback-config 针对 prod / public / UUID 生产命名空间一律 -32003
        for (String prodNs : Arrays.asList("prod", "public", "ns-prod", "uuid-prod-001")) {
            McpException pubEx = assertThrows(McpException.class, () ->
                    invoker.invoke(writer, "infra_config_center", "publish-config",
                            args("namespaceId", prodNs, "dataId", "app.yml",
                                    "content", "k: v", "baseMd5", "abc", "confirm", Boolean.TRUE)));
            assertEquals(-32003, pubEx.getCode(), "publish 必须硬禁生产命名空间 " + prodNs);

            McpException delEx = assertThrows(McpException.class, () ->
                    invoker.invoke(writer, "infra_config_center", "delete-config",
                            args("namespaceId", prodNs, "dataId", "app.yml",
                                    "expectedMd5", "abc", "confirm", Boolean.TRUE)));
            assertEquals(-32003, delEx.getCode(), "delete 必须硬禁生产命名空间 " + prodNs);

            McpException rbEx = assertThrows(McpException.class, () ->
                    invoker.invoke(writer, "infra_config_center", "rollback-config",
                            args("namespaceId", prodNs, "dataId", "app.yml",
                                    "nid", Long.valueOf(12L), "expectedMd5", "abc", "confirm", Boolean.TRUE)));
            assertEquals(-32003, rbEx.getCode(), "rollback 必须硬禁生产命名空间 " + prodNs);
        }
        verify(configCenter, never()).publish(any());
        verify(configCenter, never()).deleteConfig(any());
        verify(configCenter, never()).rollback(any());

        // UUID 命名空间若元数据确认为 qa，则放行至 service
        when(configCenter.publish(any())).thenReturn(
                new io.github.dengmeiluan.infra.configcenter.InfrastructureConfigPublishResult(
                        "uuid-qa-001", "DEFAULT_GROUP", "app.yml", "newmd5", 1000L));
        @SuppressWarnings("unchecked")
        Map<String, Object> receipt = (Map<String, Object>) invoker.invoke(
                writer, "infra_config_center", "publish-config",
                args("namespaceId", "uuid-qa-001", "dataId", "app.yml",
                        "content", "k: v", "baseMd5", "abc", "confirm", Boolean.TRUE));
        assertEquals("newmd5", receipt.get("md5"));
    }

    // ───────────────────────── P0-4: dbx-config 生产导出守卫 + CIDR + RSA 混合加密 + 审计 ─────────────────────────

    @Test
    void dbxConfigEnforcesEnabledGuardCidrHybridRsaEncryptionAndAudit() throws Exception {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        Map<String, String> fields = new LinkedHashMap<String, String>();
        fields.put("host", "10.20.30.40");
        fields.put("port", "3306");
        fields.put("database", "order_db");
        fields.put("roUser", "order_ro");
        InfrastructureConnectionVO prod = InfrastructureConnectionVO.builder()
                .connectionId("c-prod").displayName("订单库").productType("MYSQL")
                .environment("prod").detailFields(fields).build();
        InfrastructureConnectionVO qa = InfrastructureConnectionVO.builder()
                .connectionId("c-qa").displayName("订单库").productType("MYSQL")
                .environment("qa").detailFields(fields).build();
        when(connections.list(any())).thenReturn(new InfrastructureConnectionListVO(
                Arrays.asList(prod, qa), null, null, null, false));

        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair partnerPair = gen.generateKeyPair();
        KeyPair wrongPair = gen.generateKeyPair();

        ProductionExportProperties props = new ProductionExportProperties();
        props.setEnabled(false); // 先测未开启必须 fail-closed
        props.setAllowMcpProductionExport(true);
        props.setAllowedCidrs(Collections.singletonList("10.20.0.0/16"));
        props.setTrustedKeys(Collections.singletonMap("bastion-01",
                Base64.getEncoder().encodeToString(partnerPair.getPublic().getEncoded())));

        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        ProductionExportGuard guard = new ProductionExportGuard(props, cache, MAPPER);
        ConnectionExportAuthorizationService auth = new ConnectionExportAuthorizationService(guard, cache, MAPPER);

        List<InfraAuditEvent> audits = new ArrayList<InfraAuditEvent>();
        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                connections,
                mock(InfrastructureResourceLocatorService.class));
        invoker.setProductionExportGateway(auth, props);
        invoker.setProductionExportGuard(guard);
        invoker.setAuditLogger(audits::add);
        invoker.setObjectMapper(MAPPER);

        McpPrincipal superAdmin = new McpPrincipal("super-ops",
                new HashSet<String>(Arrays.asList("infra:connection:view", ProductionExportProperties.PERMISSION)),
                false);

        // 1) enabled=false 即使开启 allowMcpProductionExport 也必须 fail-closed
        McpCallContext allowedCtx = new McpCallContext();
        allowedCtx.setRemoteIp("10.20.1.9");
        McpCallContext prev = McpCallContext.enter(allowedCtx);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> disabledResp = (Map<String, Object>) invoker.invoke(
                    superAdmin, "infra_connections", "dbx-config", args());
            assertEquals("non-production", disabledResp.get("scope"));
            assertEquals(Integer.valueOf(1), disabledResp.get("omittedProduction"));
        } finally {
            McpCallContext.restore(prev);
        }

        // 2) 开启 enabled=true，但外部 IP 伪造 XFF（trustForwardedFor=false）必须被拒
        props.setEnabled(true);
        McpCallContext spoofedCtx = new McpCallContext();
        spoofedCtx.setRemoteIp("192.168.99.9");
        spoofedCtx.setIp("10.20.1.9"); // 伪造 XFF 不得信任
        prev = McpCallContext.enter(spoofedCtx);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> ipDenied = (Map<String, Object>) invoker.invoke(
                    superAdmin, "infra_connections", "dbx-config", args());
            assertEquals("non-production", ipDenied.get("scope"));
            assertTrue(String.valueOf(ipDenied.get("note")).contains(ProductionExportGuard.REASON_IP_NOT_ALLOWED));
        } finally {
            McpCallContext.restore(prev);
        }

        // 3) 命中白名单 IP + 未知 encryptForKeyId 必须 fail-closed（不降级明文）
        prev = McpCallContext.enter(allowedCtx);
        try {
            McpException missingKey = assertThrows(McpException.class, () ->
                    invoker.invoke(superAdmin, "infra_connections", "dbx-config",
                            args("encryptForKeyId", "unknown-key")));
            assertEquals(-32602, missingKey.getCode());
            assertTrue(missingKey.getMessage().contains("PARTNER_KEY_NOT_FOUND"));

            // 4) 合法 partner keyId：返回 RSA-OAEP-256 + AES-256-GCM 混合密文信封
            @SuppressWarnings("unchecked")
            Map<String, Object> envelope = (Map<String, Object>) invoker.invoke(
                    superAdmin, "infra_connections", "dbx-config",
                    args("encryptForKeyId", "bastion-01"));
            assertEquals(Boolean.TRUE, envelope.get("encrypted"));
            assertEquals("bastion-01", envelope.get("keyId"));
            assertFalse(envelope.containsKey("connections"));

            // 用合法私钥解密还原完整 JSON，错误私钥解不开
            byte[] wrappedKey = Base64.getDecoder().decode(String.valueOf(envelope.get("encryptedKeyBase64")));
            byte[] iv = Base64.getDecoder().decode(String.valueOf(envelope.get("ivBase64")));
            byte[] ciphertext = Base64.getDecoder().decode(String.valueOf(envelope.get("ciphertextBase64")));
            OAEPParameterSpec oaep = new OAEPParameterSpec(
                    "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);
            Cipher rsaDec = Cipher.getInstance("RSA/ECB/OAEPPadding");
            rsaDec.init(Cipher.DECRYPT_MODE, partnerPair.getPrivate(), oaep);
            byte[] aesKey = rsaDec.doFinal(wrappedKey);
            Cipher aesDec = Cipher.getInstance("AES/GCM/NoPadding");
            aesDec.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aesKey, "AES"), new GCMParameterSpec(128, iv));
            Map<String, Object> decrypted = MAPPER.readValue(aesDec.doFinal(ciphertext),
                    new TypeReference<Map<String, Object>>() { });
            assertEquals("dbx-config", decrypted.get("format"));
            assertEquals("all", decrypted.get("scope"));
            assertEquals(Integer.valueOf(0), decrypted.get("omittedProduction"));

            Cipher wrongDec = Cipher.getInstance("RSA/ECB/OAEPPadding");
            wrongDec.init(Cipher.DECRYPT_MODE, wrongPair.getPrivate(), oaep);
            assertThrows(Exception.class, () -> wrongDec.doFinal(wrappedKey));
        } finally {
            McpCallContext.restore(prev);
        }

        // 5) 审计记录同时覆盖成功加密与拒绝事件
        assertTrue(audits.stream().anyMatch(e ->
                "DBX_PRODUCTION_EXPORT".equals(e.getAction()) && e.isSuccess()
                        && e.getResource().contains("encrypted=true")
                        && e.getResource().contains("bastion-01")));
        assertTrue(audits.stream().anyMatch(e ->
                "DBX_PRODUCTION_EXPORT".equals(e.getAction()) && !e.isSuccess()
                        && ProductionExportGuard.REASON_IP_NOT_ALLOWED.equals(e.getErrorMsg())));
    }

    // ───────────────────────── P0-5 + P1: tasks 隔离 + tasks/cancel 触发 CancelContext + 跨实例结果 + 懒持久化 ─────────────────────────

    @Test
    void tasksOwnerIsolationCancelContextPropagationAndLazyPersistence() throws Exception {
        McpProperties props = new McpProperties();
        McpKeyService keyService = new McpKeyService(
                props, new InMemoryMcpKeyStore(), new McpSecretCipher(null),
                new McpToolRegistry(), new NoOpInfrastructureAuditLogger());
        McpKeySpec specA = new McpKeySpec();
        specA.setName("agent-a");
        specA.setPermissions(Collections.singletonList("infra:resource-locator:view"));
        McpKeySpec specB = new McpKeySpec();
        specB.setName("agent-b");
        specB.setPermissions(Collections.singletonList("infra:resource-locator:view"));
        McpKeyService.Caller adminCaller = new McpKeyService.Caller("admin",
                new HashSet<String>(Arrays.asList("infra:mcp:key:manage-all", "infra:resource-locator:view")));
        String tokenA = keyService.issue(adminCaller, specA).getSecret();
        String tokenB = keyService.issue(adminCaller, specB).getSecret();

        McpAccessService access = new McpAccessService(props, new NoOpInfrastructureAuditLogger(), keyService);
        InMemoryInfrastructureCache sharedCache = new InMemoryInfrastructureCache();

        CountDownLatch workerEntered = new CountDownLatch(1);
        CountDownLatch cancelHookFired = new CountDownLatch(1);
        AtomicBoolean observedCancelled = new AtomicBoolean(false);
        AtomicReference<CountDownLatch> releaseSlow = new AtomicReference<CountDownLatch>(new CountDownLatch(1));

        McpToolDispatcher dispatcher = (principal, tool, action, args) -> {
            if ("fast".equals(args.get("keyword"))) {
                Map<String, Object> ok = new LinkedHashMap<String, Object>();
                ok.put("fast", Boolean.TRUE);
                return ok;
            }
            InfrastructureCancelContext.CancelToken token = InfrastructureCancelContext.current();
            assertNotNull(token, "tools/call 工作线程必须绑定 InfrastructureCancelContext");
            InfrastructureCancelContext.register(() -> {
                observedCancelled.set(true);
                cancelHookFired.countDown();
            });
            workerEntered.countDown();
            try {
                releaseSlow.get().await(15, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                observedCancelled.set(true);
                Thread.currentThread().interrupt();
            }
            Map<String, Object> slowResult = new LinkedHashMap<String, Object>();
            slowResult.put("source", "instance-A");
            slowResult.put("rows", Integer.valueOf(42));
            return slowResult;
        };

        McpJsonRpcHandler instanceA = new McpJsonRpcHandler(
                new McpToolRegistry(), access, dispatcher, MAPPER,
                null, null, props, "/mcp", sharedCache);
        McpJsonRpcHandler instanceB = new McpJsonRpcHandler(
                new McpToolRegistry(), access, dispatcher, MAPPER,
                null, null, props, "/mcp", sharedCache);

        // 1) 懒持久化：快速同步调用 (<2s) 绝不落任务表也不写 Redis
        Object fastResp = instanceA.handle(toolSearchReq(1, "fast"), "Bearer " + tokenA);
        assertTrue(String.valueOf(fastResp).contains("fast"));
        assertEquals(0, instanceA.taskStoreSizeForTest(), "2s 内同步完成的调用绝不创建 McpTaskStore 任务");

        // 2) 慢调用转异步：仅此时懒创建任务
        Object asyncResp = instanceA.handle(toolSearchReq(2, "slow-cancel"), "Bearer " + tokenA);
        String taskId = extractTaskId(String.valueOf(asyncResp));
        assertTrue(workerEntered.await(5, TimeUnit.SECONDS));
        assertEquals(1, instanceA.taskStoreSizeForTest());

        // 3) 属主严格隔离：B 查 A 的任务 → NOT_FOUND（零存在性侧信道）；B 取消 A 的任务 → NOT_FOUND
        String bGet = String.valueOf(instanceB.handle(tasksReq(3, "tasks/get", taskId), "Bearer " + tokenB));
        assertTrue(bGet.contains("不存在或已过期"), "跨 key tasks/get 必须报不存在：" + bGet);
        String bCancel = String.valueOf(instanceA.handle(tasksReq(4, "tasks/cancel", taskId), "Bearer " + tokenB));
        assertTrue(bCancel.contains("不存在或已过期"), "跨 key tasks/cancel 必须报不存在：" + bCancel);

        // 4) tasks/list 只返回当前 key 自己的任务
        @SuppressWarnings("unchecked")
        Map<String, Object> listB = (Map<String, Object>) instanceA.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tasks/list\"}", "Bearer " + tokenB);
        assertEquals(Integer.valueOf(0), ((Map<?, ?>) listB.get("result")).get("count"));
        @SuppressWarnings("unchecked")
        Map<String, Object> listA = (Map<String, Object>) instanceA.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tasks/list\"}", "Bearer " + tokenA);
        assertEquals(Integer.valueOf(1), ((Map<?, ?>) listA.get("result")).get("count"));

        // 5) A 调用 tasks/cancel 必须立即触发 InfrastructureCancelContext 取消钩子并标 CANCELLED
        @SuppressWarnings("unchecked")
        Map<String, Object> cancelA = (Map<String, Object>) instanceA.handle(
                tasksReq(7, "tasks/cancel", taskId), "Bearer " + tokenA);
        assertEquals("CANCELLED", ((Map<?, ?>) cancelA.get("result")).get("status"));
        assertTrue(cancelHookFired.await(3, TimeUnit.SECONDS), "tasks/cancel 必须立即触发底层 CancelContext 钩子");
        assertTrue(observedCancelled.get());

        // 6) 跨实例真实结果序列化：A 执行慢任务并完成，B 从共享缓存取回真实 result 载荷
        CountDownLatch slowDoneLatch = new CountDownLatch(1);
        releaseSlow.set(slowDoneLatch);
        Object asyncResp2 = instanceA.handle(toolSearchReq(8, "slow-ok"), "Bearer " + tokenA);
        String taskId2 = extractTaskId(String.valueOf(asyncResp2));
        slowDoneLatch.countDown();
        // 等待工作线程落盘完成
        Map<?, ?> doneResult = null;
        for (int i = 0; i < 30; i++) {
            @SuppressWarnings("unchecked")
            Map<String, Object> polled = (Map<String, Object>) instanceB.handle(
                    tasksReq(9 + i, "tasks/get", taskId2), "Bearer " + tokenA);
            Map<?, ?> res = (Map<?, ?>) polled.get("result");
            if (res != null && "SUCCEEDED".equals(res.get("status"))) {
                doneResult = res;
                break;
            }
            Thread.sleep(50L);
        }
        assertNotNull(doneResult, "实例 B 必须跨共享缓存读到 SUCCEEDED 任务");
        Map<?, ?> crossPayload = (Map<?, ?>) doneResult.get("result");
        assertNotNull(crossPayload, "跨实例 tasks/get 必须返回序列化到 Redis 的真实 result");
        assertEquals("instance-A", crossPayload.get("source"));
        assertEquals(Integer.valueOf(42), crossPayload.get("rows"));
    }

    @Test
    void taskStoreCapsOversizedRedisResultAt512KbWithBoundedNotice() {
        InMemoryInfrastructureCache shared = new InMemoryInfrastructureCache();
        McpTaskStore storeA = new McpTaskStore(shared, MAPPER);
        McpTaskStore storeB = new McpTaskStore(shared, MAPPER);

        McpTaskStore.Task task = storeA.create("big-query", "key-1");
        char[] chars = new char[600 * 1024];
        Arrays.fill(chars, 'x');
        Map<String, Object> huge = new LinkedHashMap<String, Object>();
        huge.put("blob", new String(chars));
        storeA.succeed(task, huge);

        McpTaskStore.Task loaded = storeB.getForOwner(task.taskId, "key-1");
        assertNotNull(loaded);
        assertEquals(McpTaskStore.Status.SUCCEEDED, loaded.status);
        assertTrue(loaded.resultTruncated);
        assertTrue(loaded.result instanceof Map);
        Map<?, ?> notice = (Map<?, ?>) loaded.result;
        assertEquals(Boolean.TRUE, notice.get("truncated"));
        assertEquals("RESULT_TOO_LARGE", notice.get("reasonCode"));
        assertEquals(Integer.valueOf(McpTaskStore.MAX_SERIALIZED_RESULT_BYTES), notice.get("maxBytes"));
    }

    // ───────────────────────── P1: table-inspect / topic-health / detail-panels refresh / index-mapping / keyDiff ─────────────────────────

    @Test
    void tableInspectResolvesTableHostingRedactedConnectionsStatsStorageAndDdlInOneCall() {
        InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);

        InfrastructureResourceGroupVO group = new InfrastructureResourceGroupVO(
                "rk-orders", "t_orders", InfrastructureProductType.MYSQL, InfrastructureResourceType.TABLE,
                Collections.singletonList("prod"), 1, "ACTIVE", Instant.now());
        when(resources.search(any(), any())).thenReturn(
                new PageResult<InfrastructureResourceGroupVO>(1L, Collections.singletonList(group)));

        InfrastructureResourceLocationVO loc = new InfrastructureResourceLocationVO(
                "rk-orders", "prod", InfrastructureProviderType.ALIYUN, InfrastructureProductType.MYSQL,
                "mysql-prod", "cn-shanghai", "rm-prod01", "核心订单库", "order_db",
                null, "prod", null, null, Collections.<String, String>emptyMap(), Instant.now());
        InfrastructureResourceDetailVO detail = new InfrastructureResourceDetailVO(
                group,
                Collections.singletonList(new InfrastructureResourceStructureVariantVO(
                        "v-abc123", 1, Collections.singletonList("prod"))),
                Collections.singletonList(loc),
                Collections.emptyList(), null, Collections.emptyList(),
                Collections.singletonList(new InfrastructureRelatedConnectionVO("conn-prod", "订单主库", "NACOS")));
        when(resources.detail(eq("rk-orders"), any())).thenReturn(detail);

        InfrastructureConnectionVO prodConn = InfrastructureConnectionVO.builder()
                .connectionId("conn-prod").displayName("订单主库").environment("prod").productType("MYSQL")
                .endpointSummary("rm-prod01.mysql.rds:3306/order_db").principalSummary("order_rw")
                .accessMode("READ_WRITE").healthState("HEALTHY").build();
        when(connections.findById("conn-prod")).thenReturn(prodConn);

        InfrastructureTableMetadataVO meta = new InfrastructureTableMetadataVO(
                "t_orders", "prod", InfrastructureProviderType.ALIYUN, "rm-prod01", "核心订单库",
                "order_db", Instant.now(), "订单主表",
                Collections.singletonList(new InfrastructureTableColumnVO(
                        "id", "bigint", null, null, null, false, null, 1, false, true, "主键")),
                Collections.singletonList(new InfrastructureTableIndexVO(
                        "PRIMARY", true, true, Collections.singletonList("id"), Collections.<Integer>emptyList())),
                "CREATE TABLE t_orders (id BIGINT PRIMARY KEY)", null, false,
                Long.valueOf(120000L), "information_schema.tables.TABLE_ROWS", null,
                Long.valueOf(4096000L), Long.valueOf(1024000L), Long.valueOf(5120000L));
        when(resources.tableMetadata(eq("rk-orders"), isNull(), eq("prod"), any())).thenReturn(meta);

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class), connections, resources);
        McpPrincipal p = new McpPrincipal("ai-agent",
                new HashSet<String>(Arrays.asList("infra:resource-locator:view", "infra:connection:view")), false);

        @SuppressWarnings("unchecked")
        Map<String, Object> inspected = (Map<String, Object>) invoker.invoke(
                p, "infra_resources", "table-inspect",
                args("tableName", "t_orders", "environment", "prod", "database", "order_db",
                        "includeDdl", Boolean.TRUE));

        assertEquals("rk-orders", inspected.get("resourceKey"));
        assertEquals("t_orders", inspected.get("tableName"));
        assertEquals("order_db", inspected.get("database"));
        assertEquals(Long.valueOf(120000L), inspected.get("estimatedRows"));
        assertEquals(Long.valueOf(4096000L), inspected.get("dataBytes"));
        assertEquals(Long.valueOf(1024000L), inspected.get("indexBytes"));
        assertEquals(Long.valueOf(5120000L), inspected.get("totalBytes"));
        assertNotNull(inspected.get("ddl"));
        List<?> connSummaries = (List<?>) inspected.get("connections");
        assertEquals(1, connSummaries.size());
        Map<?, ?> connSummary = (Map<?, ?>) connSummaries.get(0);
        assertEquals(Boolean.TRUE, connSummary.get("readOnly"), "生产连接摘要必须标记只读");
        assertNull(connSummary.get("principalSummary"), "生产连接摘要绝不暴露写账号");
    }

    @Test
    void topicHealthAggregatesPartitionsGroupsOnlineConsumersLagAndStatus() {
        InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
        InfrastructureResourceGroupVO group = new InfrastructureResourceGroupVO(
                "rk-topic-order", "order_created", InfrastructureProductType.KAFKA, InfrastructureResourceType.TOPIC,
                Collections.singletonList("prod"), 1, "ACTIVE", Instant.now());
        when(resources.search(any(), any())).thenReturn(
                new PageResult<InfrastructureResourceGroupVO>(1L, Collections.singletonList(group)));
        InfrastructureResourceLocationVO loc = new InfrastructureResourceLocationVO(
                "rk-topic-order", "prod", InfrastructureProviderType.ALIYUN, InfrastructureProductType.KAFKA,
                "kafka-prod", "cn-shanghai", "alikafka-01", "订单Kafka", null,
                null, "prod", null, null, Collections.<String, String>emptyMap(), Instant.now());
        when(resources.detail(eq("rk-topic-order"), any())).thenReturn(
                new InfrastructureResourceDetailVO(group, Collections.singletonList(loc), Collections.emptyList()));

        InfrastructureResourcePanelVO.Section overview = new InfrastructureResourcePanelVO.Section(
                "overview", "Topic 概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                Arrays.asList(
                        new InfrastructureResourcePanelVO.Entry("分区数", "12", null,
                                InfrastructureResourcePanelVO.EntryState.NEUTRAL),
                        new InfrastructureResourcePanelVO.Entry("关联消费组数", "2", null,
                                InfrastructureResourcePanelVO.EntryState.NEUTRAL),
                        new InfrastructureResourcePanelVO.Entry("在线消费组数", "1", null,
                                InfrastructureResourcePanelVO.EntryState.OK),
                        new InfrastructureResourcePanelVO.Entry("消费总堆积", "1,250", null,
                                InfrastructureResourcePanelVO.EntryState.WARN),
                        new InfrastructureResourcePanelVO.Entry("消费健康状态", "存在堆积", null,
                                InfrastructureResourcePanelVO.EntryState.WARN)),
                null, null, null, null);
        InfrastructureResourcePanelVO.Section groupsSec = new InfrastructureResourcePanelVO.Section(
                "groups", "关联消费组", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("消费组", "状态", "成员数", "总堆积", "已提交分区"),
                Arrays.asList(
                        Arrays.asList("cg-billing", "Stable", "3", "1,250", "12"),
                        Arrays.asList("cg-audit", "Empty", "0", "0", "12")),
                null);
        InfrastructureResourcePanelVO panel = new InfrastructureResourcePanelVO(
                "KAFKA_TOPIC", System.currentTimeMillis(), 60, Arrays.asList(overview, groupsSec));
        when(resources.detailPanels(eq("rk-topic-order"), eq("prod"), any())).thenReturn(panel);

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                resources);
        McpPrincipal p = new McpPrincipal("ai-agent",
                new HashSet<String>(Collections.singletonList("infra:resource-locator:view")), false);

        @SuppressWarnings("unchecked")
        Map<String, Object> health = (Map<String, Object>) invoker.invoke(
                p, "infra_resources", "topic-health",
                args("topicName", "order_created", "environment", "prod"));

        assertEquals("order_created", health.get("topicName"));
        assertEquals("KAFKA", health.get("productType"));
        assertEquals(Integer.valueOf(12), health.get("partitionCount"));
        assertEquals(Integer.valueOf(2), health.get("consumerGroupCount"));
        assertEquals(Integer.valueOf(1), health.get("onlineConsumerCount"));
        assertEquals(Long.valueOf(1250L), health.get("totalLag"));
        assertEquals("LAGGING", health.get("healthStatus"));
        assertEquals(2, ((List<?>) health.get("consumerGroups")).size());
    }

    @Test
    void detailPanelsRefreshIndexMappingSettingsAndConfigDiffKeyDiffWorkEndToEnd() {
        InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
        InfrastructureConfigCenterService configCenter = mock(InfrastructureConfigCenterService.class);

        // 1) detail-panels refresh=true 绕过缓存直接走 4 参重载
        InfrastructureResourcePanelVO panel = new InfrastructureResourcePanelVO(
                "KAFKA_TOPIC", System.currentTimeMillis(), 60, Collections.emptyList());
        when(resources.detailPanels(eq("rk-1"), eq("qa"), eq(true), any())).thenReturn(panel);

        // 2) index-mapping 支持 environment 并抽出 _settings
        InfrastructureResourceDefinitionVO esDef = new InfrastructureResourceDefinitionVO(
                "{\"mappings\":{\"properties\":{}},\"settings\":{\"index\":{\"number_of_shards\":\"3\",\"number_of_replicas\":\"1\"}}}");
        when(resources.indexMapping(eq("idx-1"), eq("prod"), any())).thenReturn(esDef);

        // 3) config diff 保留并按口径脱敏 keyDiff
        InfrastructureConfigDiffVO rawDiff = InfrastructureConfigDiffVO.builder()
                .paired(true).pairingRule("EXACT")
                .leftNamespaceId("ns-qa").rightNamespaceId("ns-prod")
                .leftDataId("app.properties").rightDataId("app.properties")
                .changedLines(2).identical(false)
                .lines(Collections.singletonList(InfrastructureConfigDiffVO.DiffLineVO.builder()
                        .kind("CHANGED").leftNumber(1).rightNumber(1)
                        .left("db.host=10.0.0.1").right("db.host=10.0.0.2").build()))
                .keyDiff(InfrastructureConfigDiffVO.KeyDiffVO.builder()
                        .onlyInLeft(Collections.singletonList(InfrastructureConfigDiffVO.KeyValueEntryVO.builder()
                                .key("feature.flag").value("true").build()))
                        .onlyInRight(Collections.emptyList())
                        .changed(Collections.singletonList(InfrastructureConfigDiffVO.ChangedKeyEntryVO.builder()
                                .key("db.host").leftValue("10.0.0.1").rightValue("10.0.0.2")
                                .valueDiffMasked(false).build()))
                        .sameCount(5)
                        .build())
                .build();
        when(configCenter.diffConfig("ns-qa", null, "app.properties", "ns-prod", null, null, false, false))
                .thenReturn(rawDiff);

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                resources, configCenter);

        McpPrincipal metaKey = scopedPrincipal("meta-agent",
                new McpCredentialPolicy(McpCredentialScope.META, null, null),
                "infra:resource-locator:view", "infra:config:view");

        invoker.invoke(metaKey, "infra_resources", "detail-panels",
                args("resourceKey", "rk-1", "environment", "qa", "refresh", Boolean.TRUE));
        verify(resources).detailPanels(eq("rk-1"), eq("qa"), eq(true), any());

        @SuppressWarnings("unchecked")
        Map<String, Object> idxRes = (Map<String, Object>) invoker.invoke(
                metaKey, "infra_resources", "index-mapping",
                args("resourceKey", "idx-1", "environment", "prod"));
        Map<?, ?> settings = (Map<?, ?>) idxRes.get("settings");
        assertNotNull(settings);
        assertEquals("3", settings.get("number_of_shards"));
        assertEquals("1", settings.get("number_of_replicas"));
        assertEquals("prod", idxRes.get("environment"));

        InfrastructureConfigDiffVO diffRes = (InfrastructureConfigDiffVO) invoker.invoke(
                metaKey, "infra_config_center", "diff",
                args("leftNamespaceId", "ns-qa", "leftDataId", "app.properties", "rightNamespaceId", "ns-prod"));
        assertNotNull(diffRes.getKeyDiff(), "受限档 diff 必须保留并脱敏 keyDiff");
        assertEquals(5, diffRes.getKeyDiff().getSameCount());
        assertEquals("******", diffRes.getKeyDiff().getChanged().get(0).getLeftValue(),
                "META 档 keyDiff 里的 host 字段值必须脱敏");
        assertTrue(diffRes.getKeyDiff().getChanged().get(0).isValueDiffMasked());
    }

    // ───────────────────────── 辅助 ─────────────────────────

    private static McpPrincipal scopedPrincipal(String name, McpCredentialPolicy policy, String... perms) {
        return new McpPrincipal(name, new HashSet<String>(Arrays.asList(perms)),
                false, McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "key-" + name, policy);
    }

    private static Map<String, Object> args(Object... kvs) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kvs.length; i += 2) {
            map.put(String.valueOf(kvs[i]), kvs[i + 1]);
        }
        return map;
    }

    private static String toolSearchReq(int id, String keyword) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"infra_resources\",\"arguments\":{\"action\":\"search\","
                + "\"keyword\":\"" + keyword + "\"}}}";
    }

    private static String tasksReq(int id, String method, String taskId) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"" + method
                + "\",\"params\":{\"taskId\":\"" + taskId + "\"}}";
    }

    private static String extractTaskId(String raw) {
        Matcher matcher = Pattern.compile("(task-[a-f0-9]+)").matcher(raw);
        assertTrue(matcher.find(), "应返回包含 taskId 的 ASYNC_ACCEPTED 回执，实际=" + raw);
        return matcher.group(1);
    }
}

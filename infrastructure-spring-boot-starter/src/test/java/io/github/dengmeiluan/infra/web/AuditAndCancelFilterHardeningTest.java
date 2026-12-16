package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfraUnifiedSearchDocMaintainer;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanScheduler;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.config.InfrastructureAuditProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.configcenter.ConfigContentSearcher;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceNoteSaveRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceRefreshRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureStaleRefreshRequest;
import io.github.dengmeiluan.infra.entity.InfrastructurePlatformLink;
import io.github.dengmeiluan.infra.mapper.InfrastructurePlatformLinkMapper;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.mcp.key.InMemoryMcpKeyStore;
import io.github.dengmeiluan.infra.mcp.key.McpKeyException;
import io.github.dengmeiluan.infra.mcp.key.McpKeyPermissions;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.mcp.key.McpKeySpec;
import io.github.dengmeiluan.infra.mcp.key.McpSecretCipher;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkCipher;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkServiceImpl;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceNoteVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceRefreshVO;
import io.github.dengmeiluan.infra.vo.InfrastructureStaleRefreshVO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.prepost.PreAuthorize;

import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import java.io.IOException;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 覆盖 P0-3（PlatformLink / McpKeyService.revealSecret / ResourceLocatorController 审计与权限收口）
 * 与 P0-6（InfrastructureCancelContextFilter 真取消过滤 + ConfigContentSearcher 取消感知）。
 */
class AuditAndCancelFilterHardeningTest {

    private static InfrastructureSecurityContext userCtx(final long id, final String name) {
        return new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return new InfraUser(id, name, Collections.singleton("infra:resource-locator:config"));
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return currentUser();
            }
        };
    }

    @Test
    void platformLinkControllerAndServiceAuditAllMutationsAndSecretsWithoutLeakingPlaintext() {
        InfrastructurePlatformLinkMapper mapper = mock(InfrastructurePlatformLinkMapper.class);
        InfrastructurePlatformLinkCipher cipher = mock(InfrastructurePlatformLinkCipher.class);
        when(cipher.encrypt("TopSecretPwd!2026")).thenReturn("ENC_CIPHER_TEXT");
        when(cipher.decrypt("ENC_CIPHER_TEXT")).thenReturn("TopSecretPwd!2026");

        final InfrastructurePlatformLink stored = new InfrastructurePlatformLink();
        stored.setId(42L);
        stored.setPlatformGroup("监控");
        stored.setLinkName("Grafana");
        stored.setEnvironment("qa");
        stored.setUrl("https://grafana.example.invalid");
        stored.setSecretCipher("ENC_CIPHER_TEXT");

        doAnswer(inv -> {
            InfrastructurePlatformLink arg = inv.getArgument(0);
            arg.setId(42L);
            return 1;
        }).when(mapper).insert(any(InfrastructurePlatformLink.class));
        when(mapper.selectActiveById(42L)).thenReturn(stored);
        when(mapper.updateActive(any(InfrastructurePlatformLink.class))).thenReturn(1);
        when(mapper.logicalDelete(eq(42L), any())).thenReturn(1);

        List<InfraAuditEvent> events = new ArrayList<InfraAuditEvent>();
        InfrastructurePlatformLinkServiceImpl svc = new InfrastructurePlatformLinkServiceImpl(
                mapper, cipher, new InfrastructureModuleProperties(),
                Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC),
                userCtx(7L, "alice"), mock(InfraUnifiedSearchDocMaintainer.class));
        svc.setAuditLogger(events::add);

        InfrastructurePlatformLinkController controller = new InfrastructurePlatformLinkController(
                svc, new NoOpInfrastructureAuditEnrichment());
        controller.setAuditLogger(events::add);
        controller.setSecurityContext(userCtx(7L, "alice"));

        InfrastructurePlatformLinkSaveRequest saveReq = new InfrastructurePlatformLinkSaveRequest();
        saveReq.setPlatformGroup("监控");
        saveReq.setLinkName("Grafana");
        saveReq.setEnvironment("qa");
        saveReq.setUrl("https://grafana.example.invalid");
        saveReq.setPassword("TopSecretPwd!2026");

        controller.create(saveReq);
        controller.update(42L, saveReq);
        controller.reveal(42L);
        controller.copy(42L);
        controller.delete(42L);

        // 5 个动作各落恰好 1 条审计（控制器抑制服务层重复）
        assertEquals(5, events.size());
        assertEquals("PLATFORM_LINK_CREATE", events.get(0).getAction());
        assertEquals("PLATFORM_LINK_UPDATE", events.get(1).getAction());
        assertEquals("PLATFORM_LINK_SECRET_REVEAL", events.get(2).getAction());
        assertEquals("PLATFORM_LINK_SECRET_COPY", events.get(3).getAction());
        assertEquals("PLATFORM_LINK_DELETE", events.get(4).getAction());
        for (InfraAuditEvent ev : events) {
            assertTrue(ev.isSuccess());
            assertFalse(String.valueOf(ev.getResource()).contains("TopSecretPwd!2026"),
                    "审计绝不得记录明文密码");
            assertFalse(String.valueOf(ev.getErrorMsg()).contains("TopSecretPwd!2026"));
        }
    }

    @Test
    void mcpKeyServiceRevealSecretRequiresOwnerOrAdminAndAuditsSuccessAndDenial() {
        List<InfraAuditEvent> events = new ArrayList<InfraAuditEvent>();
        McpProperties props = new McpProperties();
        McpSecretCipher cipher = new McpSecretCipher("test-mcp-secret-cipher-key-2026");
        McpKeyService service = new McpKeyService(
                props, new InMemoryMcpKeyStore(), cipher, new McpToolRegistry(), events::add);

        McpKeyService.Caller alice = new McpKeyService.Caller("alice",
                Collections.singleton(McpKeyPermissions.KEY_ISSUE));
        McpKeyService.Caller bob = new McpKeyService.Caller("bob",
                Collections.singleton(McpKeyPermissions.KEY_ISSUE));
        McpKeyService.Caller admin = new McpKeyService.Caller("superadmin",
                Collections.singleton(McpKeyPermissions.KEY_MANAGE_ALL));

        McpKeySpec spec = new McpKeySpec();
        spec.setName("alice-key");
        McpKeyService.Issued issued = service.issue(alice, spec);
        String keyId = issued.getRecord().getId();
        String plaintext = issued.getSecret();
        events.clear();

        // 1) owner 取回成功并审计（绝不泄露明文）
        assertEquals(plaintext, service.revealSecret(alice, keyId));
        assertEquals(1, events.size());
        assertEquals("key.reveal", events.get(0).getAction());
        assertTrue(events.get(0).isSuccess());
        assertFalse(events.get(0).getResource().contains(plaintext));

        // 2) 非 owner 取回拒绝（403）并审计失败
        McpKeyException denied = assertThrows(McpKeyException.class, () -> service.revealSecret(bob, keyId));
        assertEquals(403, denied.getStatus().value());
        assertEquals(2, events.size());
        assertEquals("key.reveal", events.get(1).getAction());
        assertFalse(events.get(1).isSuccess());
        assertTrue(events.get(1).getErrorMsg().contains("FORBIDDEN"));

        // 3) null caller fail-closed 拒绝并审计
        assertThrows(McpKeyException.class, () -> service.revealSecret(null, keyId));
        assertEquals(3, events.size());
        assertFalse(events.get(2).isSuccess());

        // 4) ADMIN 跨人取回成功并审计
        assertEquals(plaintext, service.revealSecret(admin, keyId));
        assertEquals(4, events.size());
        assertTrue(events.get(3).isSuccess());
    }

    @Test
    void resourceLocatorControllerAuditsMutationsSupportsIndexMappingEnvAndRequiresViewOnRefreshSingle() throws Exception {
        InfrastructureResourceLocatorService service = mock(InfrastructureResourceLocatorService.class);
        InfrastructureResourceScanScheduler scheduler = mock(InfrastructureResourceScanScheduler.class);
        InfrastructureAuditDigestService digestService =
                new InfrastructureAuditDigestService(new InfrastructureAuditProperties());

        when(service.upsertNote(eq("rk-1"), any(), any(), any()))
                .thenReturn(new InfrastructureResourceNoteVO("rk-1", "alice", "note", "alice", null));
        when(service.setSourceMatchEnabled(eq("src-1"), eq(false), any()))
                .thenReturn(Collections.<String, Object>singletonMap("enabled", Boolean.FALSE));
        when(service.refreshSingleResource(eq("rk-1"), any())).thenReturn("SUCCESS");
        when(service.refresh(any(), any()))
                .thenReturn(new InfrastructureResourceRefreshVO("SUCCESS", 1, 1, 0, null));
        when(scheduler.refreshStaleSources(any(), anyInt(), anyInt(), any(), anyBoolean()))
                .thenReturn(new InfrastructureStaleRefreshVO(
                        3600, Collections.singletonList("qa"), true, 1, 1, false,
                        0, 0, 0, 0, 0, Collections.<InfrastructureStaleRefreshVO.Row>emptyList()));
        when(service.indexMapping(eq("es-idx-1"), eq("prod"), any()))
                .thenReturn(new InfrastructureResourceDefinitionVO("{\"mappings\":{}}"));

        List<InfraAuditEvent> events = new ArrayList<InfraAuditEvent>();
        InfrastructureResourceLocatorController ctrl = new InfrastructureResourceLocatorController(
                service, digestService, scheduler, new NoOpInfrastructureAuditEnrichment());
        ctrl.setAuditLogger(events::add);
        ctrl.setSecurityContext(userCtx(9L, "ops"));

        MockHttpServletRequest noteReq = new MockHttpServletRequest("PUT", "/api/infrastructure/resource-locator/note");
        noteReq.addParameter("resourceKey", "rk-1");
        InfrastructureResourceNoteSaveRequest noteBody = new InfrastructureResourceNoteSaveRequest();
        noteBody.setOwnerName("alice");
        noteBody.setNote("备注");
        ctrl.putNote("rk-1", noteBody, noteReq);

        ctrl.setSourceMatchEnabled("src-1",
                Collections.<String, Object>singletonMap("enabled", Boolean.FALSE),
                new MockHttpServletRequest("POST", "/api/infrastructure/resource-locator/sources/src-1/match-enabled"));

        ctrl.refreshSingle("rk-1",
                new MockHttpServletRequest("POST", "/api/infrastructure/resource-locator/rk-1/refresh-single"));

        InfrastructureResourceRefreshRequest refreshReq = new InfrastructureResourceRefreshRequest();
        refreshReq.setEnvironment("qa");
        refreshReq.setProviderType(InfrastructureProviderType.NACOS);
        refreshReq.setProductType(InfrastructureProductType.MYSQL);
        ctrl.refresh(refreshReq);

        InfrastructureStaleRefreshRequest staleReq = new InfrastructureStaleRefreshRequest();
        staleReq.setDryRun(true);
        ctrl.refreshStale(staleReq);

        // index-mapping 支持可选 environment 查询参数
        MockHttpServletRequest mappingReq = new MockHttpServletRequest(
                "GET", "/api/infrastructure/resource-locator/es-idx-1/index-mapping");
        mappingReq.addParameter("environment", "prod");
        ctrl.indexMapping("es-idx-1", "prod", mappingReq);
        verify(service).indexMapping(eq("es-idx-1"), eq("prod"), any(InfrastructureAccessScope.class));

        // 校验审计事件全覆盖
        assertTrue(events.stream().anyMatch(e -> "RESOURCE_NOTE_UPSERT".equals(e.getAction()) && e.isSuccess()));
        assertTrue(events.stream().anyMatch(e -> "SOURCE_MATCH_ENABLED".equals(e.getAction()) && e.isSuccess()));
        assertTrue(events.stream().anyMatch(e -> "RESOURCE_REFRESH_SINGLE".equals(e.getAction()) && e.isSuccess()));
        assertTrue(events.stream().anyMatch(e -> "RESOURCE_REFRESH".equals(e.getAction()) && e.isSuccess()));
        assertTrue(events.stream().anyMatch(e -> "RESOURCE_REFRESH_STALE".equals(e.getAction()) && e.isSuccess()));

        // /refresh-single @PreAuthorize 必须同时要求 infra:resource-locator:view 与 refresh
        Method refreshSingleMethod = InfrastructureResourceLocatorController.class.getDeclaredMethod(
                "refreshSingle", String.class, jakarta.servlet.http.HttpServletRequest.class);
        PreAuthorize ann = refreshSingleMethod.getAnnotation(PreAuthorize.class);
        assertNotNull(ann);
        assertTrue(ann.value().contains("infra:resource-locator:view"));
        assertTrue(ann.value().contains("infra:resource-locator:refresh"));
    }

    @Test
    void cancelContextFilterBindsTokenCancelsOnClientAbortAndAsyncTimeoutAndCleansUpThreadLocal() throws Exception {
        InfrastructureCancelContextFilter filter = new InfrastructureCancelContextFilter();

        // 1) 正常同步请求：进入 180s 上下文，退出 finally 必然清理 ThreadLocal
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/infrastructure/connections");
        req.addHeader("X-Request-Id", "req-sync-001");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        final AtomicReference<InfrastructureCancelContext.CancelToken> seenToken =
                new AtomicReference<InfrastructureCancelContext.CancelToken>();
        filter.doFilter(req, resp, (r, s) -> {
            seenToken.set(InfrastructureCancelContext.current());
            assertNotNull(seenToken.get());
            assertEquals("req-sync-001", seenToken.get().requestId());
            assertTrue(seenToken.get().remainingMillis() <= InfrastructureCancelContext.DEFAULT_MAX_DURATION_MS);
        });
        assertNull(InfrastructureCancelContext.current(), "finally 必须清理 ThreadLocal");
        assertNull(InfrastructureCancelContext.find("req-sync-001"), "finally 必须从全局注册表注销");

        // 2) 客户端断连（Broken pipe）：立即触发 token.cancel(...)
        MockHttpServletRequest abortReq = new MockHttpServletRequest("GET", "/api/infrastructure/connections");
        abortReq.addHeader("X-Request-Id", "req-abort-002");
        final AtomicReference<InfrastructureCancelContext.CancelToken> abortToken =
                new AtomicReference<InfrastructureCancelContext.CancelToken>();
        assertThrows(IOException.class, () -> filter.doFilter(abortReq, new MockHttpServletResponse(),
                (FilterChain) (r, s) -> {
                    abortToken.set(InfrastructureCancelContext.current());
                    throw new IOException("Broken pipe");
                }));
        assertNotNull(abortToken.get());
        assertTrue(abortToken.get().isCancelled(), "客户端断连必须立刻取消令牌");
        assertNull(InfrastructureCancelContext.current());

        // 3) Servlet 异步请求超时：AsyncListener.onTimeout 触发取消
        MockHttpServletRequest asyncReq = new MockHttpServletRequest("GET", "/api/infrastructure/events/stream");
        asyncReq.setAsyncSupported(true);
        asyncReq.addHeader("X-Request-Id", "req-async-003");
        MockHttpServletResponse asyncResp = new MockHttpServletResponse();
        final AtomicReference<MockAsyncContext> asyncCtxRef = new AtomicReference<MockAsyncContext>();
        filter.doFilter(asyncReq, asyncResp, (r, s) -> {
            asyncCtxRef.set((MockAsyncContext) r.startAsync(r, s));
        });
        InfrastructureCancelContext.CancelToken asyncToken =
                (InfrastructureCancelContext.CancelToken) asyncReq.getAttribute(
                        InfrastructureCancelContextFilter.ATTR_CANCEL_TOKEN);
        assertNotNull(asyncToken);
        assertFalse(asyncToken.isCancelled());
        for (AsyncListener listener : asyncCtxRef.get().getListeners()) {
            listener.onTimeout(new AsyncEvent(asyncCtxRef.get()));
        }
        assertTrue(asyncToken.isCancelled(), "异步超时必须取消令牌");
        assertNull(InfrastructureCancelContext.find("req-async-003"));
    }

    @Test
    void configContentSearcherRespectsCancelContextInPaginationAndWorkers() {
        InfrastructureConfigCenterService service = mock(InfrastructureConfigCenterService.class);
        final InfrastructureCancelContext.CancelToken token =
                InfrastructureCancelContext.create("req-cfg-cancel", 5000L);

        List<InfrastructureConfigEntryVO> fullPage = new ArrayList<InfrastructureConfigEntryVO>(200);
        for (int i = 0; i < 200; i++) {
            fullPage.add(InfrastructureConfigEntryVO.builder()
                    .dataId("d-" + i)
                    .group("DEFAULT_GROUP")
                    .format("properties")
                    .publicGroup(false)
                    .sizeBytes(Long.valueOf(10L))
                    .build());
        }
        when(service.listConfigs(eq("qa"), any(), any(), eq(1), anyInt())).thenAnswer(inv -> {
            // 第一页返回后立即取消，第二页分页循环前必须立即中断
            token.cancel("cancelled during catalog pagination");
            return new PageResult<InfrastructureConfigEntryVO>(400L, fullPage);
        });

        try (InfrastructureCancelContext.Scope ignored = InfrastructureCancelContext.enter(token)) {
            assertThrows(CancellationException.class,
                    () -> ConfigContentSearcher.search(service, "redis", "qa", null));
        }
        verify(service).listConfigs(eq("qa"), any(), any(), eq(1), anyInt());
    }
}

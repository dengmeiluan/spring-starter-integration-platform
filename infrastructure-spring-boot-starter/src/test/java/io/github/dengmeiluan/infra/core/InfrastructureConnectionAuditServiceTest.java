package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Requirements: SAFE-12, EXEC-06.
 *
 * The audit service is the only place that persists handoff decisions and
 * WebSocket audit rows. Every method must emit an event whose module is the
 * literal "基础设施" (never a mojibake form), whose resource is safe and
 * whose deny path carries the rejection reason without echoing secrets.
 *
 * starter 化改造（R4a）：宿主 SysAuditLog 持久层替换为 InfrastructureAuditLogger
 * SPI 事件桩；record() 的 HTTP 审计行增强改经 InfrastructureAuditEnrichment
 * 通道，handoff/websocket 专用事件不镜像 enrichment（SAFE-12 秘钥关键词防护）。
 */
class InfrastructureConnectionAuditServiceTest {

    private InfrastructureAuditLogger auditLogger;
    private InfrastructureAuditEnrichment auditEnrichment;
    private InfrastructureConnectionAuditService service;

    @BeforeEach
    void setUp() {
        auditLogger = mock(InfrastructureAuditLogger.class);
        auditEnrichment = mock(InfrastructureAuditEnrichment.class);
        service = new InfrastructureConnectionAuditService(auditLogger, auditEnrichment);
    }

    @Test
    void newReceiptIdStartsWithInfraPrefix() {
        String receiptId = service.newReceiptId();

        assertTrue(receiptId.startsWith("infra-"), receiptId);
        // The UUID portion has its dashes stripped, so only the "infra-"
        // separator remains.
        String uuidPart = receiptId.substring("infra-".length());
        assertFalse(uuidPart.contains("-"),
                "UUID body must not contain dashes: " + uuidPart);
        // 32 hex chars of a stripped UUID.
        assertEquals(32, uuidPart.length());
    }

    @Test
    void recordWritesInfrastructureModuleAndInternalMethod() {
        InfraUser user = userWith(42L, "alice");
        Map<String, Integer> counts = new HashMap<>();
        counts.put("MYSQL", 3);
        counts.put("REDIS", 2);

        service.record("infra-rcpt", user, "导出凭据文件", "req-1",
                "selection-digest", counts, true, true);

        ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
        verify(auditLogger).audit(captor.capture());
        InfraAuditEvent event = captor.getValue();

        assertEquals("基础设施", event.getModule());
        assertEquals("导出凭据文件", event.getAction());
        assertEquals("INTERNAL", event.getMethod());
        assertEquals("/api/infrastructure/connections/export", event.getUrl());
        assertTrue(event.isSuccess());
        assertEquals("alice", event.getUsername());
        assertEquals(42L, event.getUserId());
        assertTrue(event.getResource().contains("count=5"));
        assertTrue(event.getResource().contains("prodRO=true"));

        // enrichment 通道：resource 摘要先于 audit 事件写入（HTTP AOP 行增强）。
        InOrder inOrder = Mockito.inOrder(auditLogger, auditEnrichment);
        inOrder.verify(auditEnrichment).setResource(event.getResource());
        inOrder.verify(auditLogger).audit(any(InfraAuditEvent.class));
    }

    @Test
    void recordHandoffAllowWritesAllowResultAndNoError() {
        service.recordHandoff(userWith(1L, "bob"), "SHOW_SECRET",
                "conn-abc", "qa", "MYSQL", "password",
                "PROVEN_OBSERVE_ONLY", true, null);

        ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
        verify(auditLogger).audit(captor.capture());
        InfraAuditEvent event = captor.getValue();

        assertEquals("基础设施", event.getModule());
        assertEquals("SHOW_SECRET", event.getAction());
        assertEquals("INTERNAL", event.getMethod());
        assertEquals("/api/infrastructure/connections/handoff", event.getUrl());
        assertTrue(event.isSuccess());
        assertTrue(event.getResource().contains("connection=conn-abc"));
        assertTrue(event.getResource().contains("env=qa"));
        assertTrue(event.getResource().contains("product=MYSQL"));
        assertTrue(event.getResource().contains("format=password"));
        assertTrue(event.getResource().contains("profile=PROVEN_OBSERVE_ONLY"));
        assertTrue(event.getResource().contains("result=ALLOW"));
        // SAFE-12: allow rows must not carry an error message.
        assertEquals(null, event.getErrorMsg());
        // SAFE-12: 专用 handoff 事件不镜像 enrichment（"ro_passwd" 类字段名
        // 会触发宿主审计秘钥关键词防护），HTTP AOP 行保持原样。
        verifyNoInteractions(auditEnrichment);
    }

    @Test
    void recordHandoffDenyWritesDenyResultAndReasonCode() {
        // SAFE-12: the dedicated handoff row is the only place that carries
        // the rejection reason; the HTTP aspect row stays generic.
        service.recordHandoff(userWith(2L, "carol"), "COPY_CONNECTION",
                "conn-xyz", "prod", "POLARDB_MYSQL", "PROPERTIES",
                "UNPROVEN", false, "HANDOFF_DENIED");

        ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
        verify(auditLogger).audit(captor.capture());
        InfraAuditEvent event = captor.getValue();

        assertEquals("基础设施", event.getModule());
        assertFalse(event.isSuccess());
        assertEquals("HANDOFF_DENIED", event.getErrorMsg());
        assertTrue(event.getResource().contains("result=DENY"));
        assertTrue(event.getResource().contains("env=prod"));
        verifyNoInteractions(auditEnrichment);
    }

    @Test
    void recordHandoffClipsOverlongFields() {
        String longId = new String(new char[200]).replace('\0', 'x');

        service.recordHandoff(null, "SHOW_SECRET",
                longId, "qa", "MYSQL", "password",
                "UNPROVEN", true, null);

        ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
        verify(auditLogger).audit(captor.capture());
        InfraAuditEvent event = captor.getValue();

        // Each sub-field is clipped individually (connection 64, env 16,
        // product 32, format 40, profile 40, result 4) and joined with
        // semicolons, so the total is bounded but not minimal.
        char[] xs = new char[65];
        java.util.Arrays.fill(xs, 'x');
        assertFalse(event.getResource().contains(new String(xs)),
                "connection id must be clipped to 64 chars");
        // null user is tolerated: no NPE, userId/username stay null.
        assertEquals(null, event.getUserId());
        assertEquals(null, event.getUsername());
    }

    @Test
    void recordWebSocketWritesInfrastructureModuleAndWsMethod() {
        service.recordWebSocket("infra-rcpt-ws", userWith(7L, "dave"),
                "MODULE_MANAGER_REQUEST", "request-42", "job-1",
                null, true);

        ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
        verify(auditLogger).audit(captor.capture());
        InfraAuditEvent event = captor.getValue();

        // SAFE-12 regression: the module name must be the literal
        // "基础设施" in UTF-8, never the mojibake form that crept in
        // through a double-encoding round-trip.
        assertEquals("基础设施", event.getModule());
        assertEquals("MODULE_MANAGER_REQUEST", event.getAction());
        assertEquals("WS", event.getMethod());
        assertEquals("/ws/infrastructure#MODULE_MANAGER_REQUEST", event.getUrl());
        assertTrue(event.isSuccess());
        assertTrue(event.getResource().startsWith("receipt=infra-rcpt-ws"));
        assertTrue(event.getResource().contains("job=job-1"));
        // success path must not carry an error message.
        assertEquals(null, event.getErrorMsg());
    }

    @Test
    void recordWebSocketFailureWritesReasonCode() {
        service.recordWebSocket("infra-rcpt-ws", userWith(8L, "eve"),
                "MODULE_MANAGER_REQUEST", "request-99", "job-2",
                "PERMISSION_DENIED", false);

        ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
        verify(auditLogger).audit(captor.capture());
        InfraAuditEvent event = captor.getValue();

        assertEquals("基础设施", event.getModule());
        assertFalse(event.isSuccess());
        assertEquals("PERMISSION_DENIED", event.getErrorMsg());
    }

    @Test
    void recordWebSocketDigestsRequestId() {
        // The raw request id must never be persisted; the resource must
        // carry a SHA-256 digest (12 hex chars) instead.
        service.recordWebSocket("infra-rcpt-ws", null,
                "MODULE_MANAGER_REQUEST", "sensitive-payload-value",
                "job-3", null, true);

        ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
        verify(auditLogger).audit(captor.capture());
        InfraAuditEvent event = captor.getValue();

        assertFalse(event.getResource().contains("sensitive-payload-value"));
        assertTrue(event.getResource().contains("request="));
        // digest() produces exactly 12 hex chars; the resource must not
        // contain the raw value anywhere.
        assertFalse(event.getResource().contains("sensitive"));
    }

    @Test
    void auditPersistenceFailureIsSwallowed() {
        // Audit persistence must never propagate into the caller.
        Mockito.doThrow(new RuntimeException("db down"))
                .when(auditLogger).audit(any(InfraAuditEvent.class));

        service.recordHandoff(null, "SHOW_SECRET", "conn-1",
                "qa", "MYSQL", "password", "UNPROVEN", true, null);
        service.record("infra-rcpt", null, "EXPORT", "req-1",
                "digest", Collections.emptyMap(), false, true);
        service.recordWebSocket("infra-rcpt-ws", null,
                "MODULE_MANAGER_REQUEST", "req-2", "job-1",
                null, true);

        // No exception escaped; audit was attempted for each.
        verify(auditLogger, times(3)).audit(any(InfraAuditEvent.class));
    }

    @Test
    void recordHandoffResourceNeverEchoesSecretBodies() {
        // SAFE-15: even if the caller passes a reveal field name that
        // happens to look like a secret, the resource must be sanitized
        // by the clip() helper (non-ASCII/alphanumeric replaced with _).
        service.recordHandoff(null, "SHOW_SECRET",
                "conn-1", "qa", "MYSQL", "ro_passwd",
                "UNPROVEN", true, null);

        ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
        verify(auditLogger).audit(captor.capture());
        InfraAuditEvent event = captor.getValue();

        assertTrue(event.getResource().contains("format=ro_passwd"));
        assertFalse(event.getResource().contains("ro_passwd="));
    }

    private static InfraUser userWith(Long id, String username) {
        return new InfraUser(id, username, Collections.emptySet());
    }
}

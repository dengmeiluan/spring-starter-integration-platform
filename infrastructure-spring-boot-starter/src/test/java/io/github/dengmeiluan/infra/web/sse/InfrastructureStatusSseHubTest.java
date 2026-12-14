package io.github.dengmeiluan.infra.web.sse;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionAuditService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionCoordinator;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionJobVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionProgressVO;
import io.github.dengmeiluan.infra.web.ws.InfraEventMessage;
import io.github.dengmeiluan.infra.web.ws.InfraEventType;
import io.github.dengmeiluan.infra.web.ws.InfrastructureConnectionWebSocketHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructureStatusSseHubTest {

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final List<InfrastructureStatusSseHub> hubsToClose = new ArrayList<InfrastructureStatusSseHub>();

    @AfterEach
    void tearDown() {
        for (InfrastructureStatusSseHub hub : hubsToClose) {
            hub.shutdown();
        }
        hubsToClose.clear();
    }

    private InfrastructureStatusSseHub register(InfrastructureStatusSseHub hub) {
        hubsToClose.add(hub);
        return hub;
    }

    /** 记录所有发出的 SSE 帧文本（含 event / comment / data），并可按需模拟 IOException 失效。 */
    private static final class RecordingSseEmitter extends SseEmitter {
        final List<String> frames = new CopyOnWriteArrayList<String>();
        final AtomicBoolean failNextSend = new AtomicBoolean(false);
        final AtomicBoolean completed = new AtomicBoolean(false);
        volatile CountDownLatch sendLatch;

        RecordingSseEmitter(long timeout) {
            super(timeout);
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (failNextSend.get()) {
                throw new IOException("Broken pipe");
            }
            StringBuilder sb = new StringBuilder();
            Set<ResponseBodyEmitter.DataWithMediaType> items = builder.build();
            for (ResponseBodyEmitter.DataWithMediaType item : items) {
                sb.append(item.getData());
            }
            frames.add(sb.toString());
            CountDownLatch latch = sendLatch;
            if (latch != null) {
                latch.countDown();
            }
        }

        @Override
        public synchronized void complete() {
            completed.set(true);
            super.complete();
        }
    }

    @Test
    void subscribeEmitsInitialSnapshotEvent() {
        List<RecordingSseEmitter> created = new ArrayList<RecordingSseEmitter>();
        InfrastructureStatusSseHub hub = register(new InfrastructureStatusSseHub(
                objectMapper, 10, 60_000L, 0L,
                timeout -> {
                    RecordingSseEmitter emitter = new RecordingSseEmitter(timeout);
                    created.add(emitter);
                    return emitter;
                },
                Runnable::run));

        Map<String, Object> snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("timestampEpochMs", Long.valueOf(123456L));
        snapshot.put("status", "READY");

        SseEmitter emitter = hub.subscribe(snapshot);

        assertNotNull(emitter);
        assertEquals(1, hub.activeSubscriberCount());
        assertEquals(1, created.size());
        assertEquals(1, created.get(0).frames.size());
        String frame = created.get(0).frames.get(0);
        assertTrue(frame.contains("event:snapshot"), "首帧必须为 snapshot 事件: " + frame);
        assertTrue(frame.contains("\"status\":\"READY\""), "首帧必须携带初始快照载荷: " + frame);
    }

    @Test
    void publishFansOutToAllActiveSubscribers() throws Exception {
        List<RecordingSseEmitter> created = new ArrayList<RecordingSseEmitter>();
        InfrastructureStatusSseHub hub = register(new InfrastructureStatusSseHub(
                objectMapper, 10, 60_000L, 0L,
                timeout -> {
                    RecordingSseEmitter emitter = new RecordingSseEmitter(timeout);
                    created.add(emitter);
                    return emitter;
                },
                null));

        hub.subscribe(Collections.<String, Object>singletonMap("k", "v1"));
        hub.subscribe(Collections.<String, Object>singletonMap("k", "v2"));
        assertEquals(2, hub.activeSubscriberCount());

        CountDownLatch delivered = new CountDownLatch(2);
        created.get(0).sendLatch = delivered;
        created.get(1).sendLatch = delivered;

        hub.publish(InfraEventType.CATALOG_STATS_UPDATED,
                Collections.<String, Object>singletonMap("logicalCount", Long.valueOf(88L)));

        assertTrue(delivered.await(2, TimeUnit.SECONDS), "异步广播应在 2s 内送达全部订阅者");
        for (RecordingSseEmitter emitter : created) {
            assertEquals(2, emitter.frames.size());
            String frame = emitter.frames.get(1);
            assertTrue(frame.contains("event:CATALOG_STATS_UPDATED"), frame);
            assertTrue(frame.contains("\"logicalCount\":88"), frame);
        }
    }

    @Test
    void deadEmittersAreCleanedUpSafelyWithoutAffectingHealthySubscribers() {
        List<RecordingSseEmitter> created = new ArrayList<RecordingSseEmitter>();
        InfrastructureStatusSseHub hub = register(new InfrastructureStatusSseHub(
                objectMapper, 10, 60_000L, 0L,
                timeout -> {
                    RecordingSseEmitter emitter = new RecordingSseEmitter(timeout);
                    created.add(emitter);
                    return emitter;
                },
                Runnable::run));

        hub.subscribe(Collections.<String, Object>emptyMap());
        hub.subscribe(Collections.<String, Object>emptyMap());
        assertEquals(2, hub.activeSubscriberCount());

        created.get(0).failNextSend.set(true);

        hub.publish(InfraEventType.INFRA_CONNECTION_PROGRESS,
                Collections.<String, Object>singletonMap("stage", "VERIFY"));

        assertEquals(1, hub.activeSubscriberCount(), "写入 IOException 的死订阅者必须立即摘除");
        assertTrue(created.get(0).completed.get(), "失效订阅者必须被关闭");
        assertEquals(2, created.get(1).frames.size(), "健康订阅者必须继续收到事件");
        assertTrue(created.get(1).frames.get(1).contains("event:INFRA_CONNECTION_PROGRESS"));

        // 心跳同样保持健康连接并下发 :ping + heartbeat
        hub.sendHeartbeat();
        assertEquals(3, created.get(1).frames.size());
        String hb = created.get(1).frames.get(2);
        assertTrue(hb.contains(":ping"), "心跳必须含 SSE 注释保活: " + hb);
        assertTrue(hb.contains("event:heartbeat"), "心跳必须含 heartbeat 事件: " + hb);
    }

    @Test
    void maxSubscriberCapEnforcedWith503() {
        InfrastructureStatusSseHub hub = register(new InfrastructureStatusSseHub(
                objectMapper, 2, 60_000L, 0L,
                RecordingSseEmitter::new,
                Runnable::run));

        hub.subscribe(Collections.<String, Object>emptyMap());
        hub.subscribe(Collections.<String, Object>emptyMap());
        assertEquals(2, hub.activeSubscriberCount());

        ResponseStatusException rejected = assertThrows(ResponseStatusException.class,
                () -> hub.subscribe(Collections.<String, Object>emptyMap()));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, rejected.getStatusCode());
        assertEquals(2, hub.activeSubscriberCount());
    }

    @Test
    void sseControllerSetsRequiredProxyHeadersAndAuthorityGuard() throws Exception {
        Method stream = InfrastructureStatusSseController.class.getDeclaredMethod(
                "stream", HttpServletResponse.class);
        PreAuthorize guard = stream.getAnnotation(PreAuthorize.class);
        assertNotNull(guard);
        assertEquals("hasAuthority('infra:connection:view') or hasAuthority('infra:resource-locator:view')",
                guard.value());

        List<RecordingSseEmitter> created = new ArrayList<RecordingSseEmitter>();
        InfrastructureStatusSseHub hub = register(new InfrastructureStatusSseHub(
                objectMapper, 10, 60_000L, 0L,
                timeout -> {
                    RecordingSseEmitter emitter = new RecordingSseEmitter(timeout);
                    created.add(emitter);
                    return emitter;
                },
                Runnable::run));
        InfrastructureStatusSseController controller = new InfrastructureStatusSseController(
                hub, new InfrastructureConnectionSnapshotCache(), null, null);
        HttpServletResponse response = mock(HttpServletResponse.class);

        long start = System.currentTimeMillis();
        SseEmitter emitter = controller.stream(response);
        long elapsed = System.currentTimeMillis() - start;

        assertNotNull(emitter);
        assertTrue(elapsed < 100L, "SSE 首帧快照不得阻塞，实际耗时=" + elapsed + "ms");
        verify(response).setHeader("Cache-Control", "no-store, no-cache");
        verify(response).setHeader("X-Accel-Buffering", "no");
        assertEquals(1, created.get(0).frames.size());
        assertTrue(created.get(0).frames.get(0).contains("\"connections\""));
        assertTrue(created.get(0).frames.get(0).contains("\"resources\""));
    }

    @SuppressWarnings("unchecked")
    @Test
    void webSocketProgressEventsAreMirroredToSseHub() throws Exception {
        List<RecordingSseEmitter> created = new ArrayList<RecordingSseEmitter>();
        InfrastructureStatusSseHub hub = register(new InfrastructureStatusSseHub(
                objectMapper, 10, 60_000L, 0L,
                timeout -> {
                    RecordingSseEmitter emitter = new RecordingSseEmitter(timeout);
                    created.add(emitter);
                    return emitter;
                },
                Runnable::run));
        hub.subscribe(Collections.<String, Object>emptyMap());

        InfrastructureSecurityContext securityContext = mock(InfrastructureSecurityContext.class);
        InfrastructureConnectionCoordinator coordinator = mock(InfrastructureConnectionCoordinator.class);
        InfrastructureConnectionAuditService auditService = mock(InfrastructureConnectionAuditService.class);
        InfrastructureConnectionWebSocketHandler handler = new InfrastructureConnectionWebSocketHandler(
                objectMapper, securityContext, coordinator, auditService, hub);

        WebSocketSession session = mock(WebSocketSession.class);
        Map<String, Object> attrs = new LinkedHashMap<String, Object>();
        when(session.getAttributes()).thenReturn(attrs);
        when(session.getUri()).thenReturn(URI.create("ws://localhost/ws/infrastructure?token=tok-1"));
        when(session.isOpen()).thenReturn(true);
        InfraUser user = new InfraUser(1L, "admin",
                new LinkedHashSet<String>(Arrays.asList("infra:connection:view", "infra:connection:refresh")));
        when(securityContext.authenticateToken("tok-1")).thenReturn(user);
        when(auditService.newReceiptId()).thenReturn("rcpt-1");
        ArgumentCaptor<Consumer<InfrastructureConnectionProgressVO>> sinkCaptor =
                ArgumentCaptor.forClass(Consumer.class);
        when(coordinator.startRefresh(eq("req-sse"), any(), eq(1L), eq("rcpt-1"), sinkCaptor.capture()))
                .thenReturn(new InfrastructureConnectionJobVO(
                        "job-sse", "req-sse", "REFRESH", "RUNNING",
                        Instant.parse("2026-12-07T00:00:00Z"), null, 0, 5, null, "rcpt-1"));

        handler.afterConnectionEstablished(session);
        Map<String, Object> reqData = new LinkedHashMap<String, Object>();
        reqData.put("requestId", "req-sse");
        reqData.put("action", "REFRESH");
        reqData.put("payload", Collections.<String, Object>emptyMap());
        handler.handleMessage(session, new TextMessage(objectMapper.writeValueAsString(
                new InfraEventMessage(InfraEventType.INFRA_CONNECTION_REQUEST, null, null, reqData))));

        sinkCaptor.getValue().accept(new InfrastructureConnectionProgressVO(
                "req-sse", "job-sse", "BUILD_SNAPSHOT", "COMPLETED",
                5, 5, null, null, 42L, null, "Safe snapshot published"));

        List<String> frames = created.get(0).frames;
        assertTrue(frames.stream().anyMatch(f -> f.contains("event:INFRA_CONNECTION_PROGRESS")
                && f.contains("\"stage\":\"BUILD_SNAPSHOT\"")),
                "WS 推送的进度事件必须同步镜像到 SSE 订阅者，实际帧=" + frames);
    }
}

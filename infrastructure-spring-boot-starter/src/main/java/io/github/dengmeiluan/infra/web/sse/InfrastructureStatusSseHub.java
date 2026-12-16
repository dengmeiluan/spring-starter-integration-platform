package io.github.dengmeiluan.infra.web.sse;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongFunction;

/**
 * 基础设施实时状态 SSE 广播中心。
 *
 * <p>职责：
 * <ul>
 *   <li>维护有界活跃 {@link SseEmitter} 订阅者（默认上限 200；超限快速拒绝 503，防止连接耗尽）；</li>
 *   <li>单个轻量守护调度线程每 20s 发送一次心跳（{@code :ping} + {@code event:heartbeat}），
 *       避免 nginx / 反向代理回收空闲 SSE 长连接，并即时清理失效 emitter；</li>
 *   <li>{@link #publish(String, Object)} 全链路非阻塞、JSON 预序列化一次后异步扇出，
 *       永不阻塞扫描线程或业务主链；单客户端写入异常就地吞掉并摘除。</li>
 * </ul>
 */
public class InfrastructureStatusSseHub {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureStatusSseHub.class);

    public static final int DEFAULT_MAX_SUBSCRIBERS = 200;
    public static final long DEFAULT_EMITTER_TIMEOUT_MILLIS = 30 * 60_000L;
    public static final long DEFAULT_HEARTBEAT_INTERVAL_MILLIS = 20_000L;
    private static final int DISPATCH_QUEUE_CAPACITY = 512;

    private final ObjectMapper objectMapper;
    private final int maxSubscribers;
    private final long emitterTimeoutMillis;
    private final LongFunction<SseEmitter> emitterFactory;
    private final Set<SseEmitter> subscribers = Collections.newSetFromMap(
            new ConcurrentHashMap<SseEmitter, Boolean>());
    private final ScheduledExecutorService heartbeatScheduler;
    private final Executor dispatchExecutor;
    private final boolean ownsDispatchExecutor;

    public InfrastructureStatusSseHub(ObjectMapper objectMapper) {
        this(objectMapper, DEFAULT_MAX_SUBSCRIBERS, DEFAULT_EMITTER_TIMEOUT_MILLIS,
                DEFAULT_HEARTBEAT_INTERVAL_MILLIS, SseEmitter::new, null);
    }

    InfrastructureStatusSseHub(
            ObjectMapper objectMapper,
            int maxSubscribers,
            long emitterTimeoutMillis,
            long heartbeatIntervalMillis,
            LongFunction<SseEmitter> emitterFactory,
            Executor dispatchExecutor) {
        this.objectMapper = objectMapper == null
                ? new ObjectMapper().findAndRegisterModules() : objectMapper;
        this.maxSubscribers = Math.max(1, maxSubscribers);
        this.emitterTimeoutMillis = Math.max(0L, emitterTimeoutMillis);
        this.emitterFactory = emitterFactory == null ? SseEmitter::new : emitterFactory;
        if (dispatchExecutor != null) {
            this.dispatchExecutor = dispatchExecutor;
            this.ownsDispatchExecutor = false;
        } else {
            this.dispatchExecutor = createDispatchExecutor();
            this.ownsDispatchExecutor = true;
        }
        this.heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "infra-sse-heartbeat");
                thread.setDaemon(true);
                return thread;
            }
        });
        if (heartbeatIntervalMillis > 0L) {
            this.heartbeatScheduler.scheduleAtFixedRate(
                    this::sendHeartbeat,
                    heartbeatIntervalMillis,
                    heartbeatIntervalMillis,
                    TimeUnit.MILLISECONDS);
        }
    }

    private static ExecutorService createDispatchExecutor() {
        final AtomicInteger seq = new AtomicInteger();
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                1, 2, 60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<Runnable>(DISPATCH_QUEUE_CAPACITY),
                new ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable runnable) {
                        Thread thread = new Thread(runnable, "infra-sse-dispatch-" + seq.incrementAndGet());
                        thread.setDaemon(true);
                        return thread;
                    }
                },
                new ThreadPoolExecutor.DiscardOldestPolicy());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    /**
     * 订阅实时状态流并立即下发首帧 {@code snapshot} 事件。
     * 订阅者数达上限时抛出 HTTP 503（{@link ResponseStatusException}）。
     */
    public SseEmitter subscribe(Map<String, Object> initialSnapshot) {
        if (subscribers.size() >= maxSubscribers) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "INFRA_SSE_SUBSCRIBER_LIMIT_REACHED");
        }
        SseEmitter emitter = emitterFactory.apply(emitterTimeoutMillis);
        synchronized (subscribers) {
            if (subscribers.size() >= maxSubscribers) {
                completeQuietly(emitter);
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE, "INFRA_SSE_SUBSCRIBER_LIMIT_REACHED");
            }
            subscribers.add(emitter);
        }
        emitter.onCompletion(() -> subscribers.remove(emitter));
        emitter.onTimeout(() -> {
            subscribers.remove(emitter);
            completeQuietly(emitter);
        });
        emitter.onError(throwable -> subscribers.remove(emitter));

        Map<String, Object> snapshotPayload = initialSnapshot == null
                ? Collections.<String, Object>emptyMap()
                : new LinkedHashMap<String, Object>(initialSnapshot);
        String json = serializeSafely(snapshotPayload);
        if (json != null) {
            sendEventToEmitter(emitter, "snapshot", json, false);
        }
        return emitter;
    }

    /**
     * 非阻塞广播业务事件：序列化一次 JSON，异步扇出至全部活跃订阅者；
     * 永不抛出异常或阻塞业务/扫描线程。
     */
    public void publish(String eventName, Object payload) {
        if (eventName == null || eventName.trim().isEmpty() || subscribers.isEmpty()) {
            return;
        }
        final String normalizedEvent = eventName.trim();
        final String json = serializeSafely(payload);
        if (json == null) {
            return;
        }
        try {
            dispatchExecutor.execute(() -> fanOut(normalizedEvent, json, false));
        } catch (RuntimeException rejected) {
            log.debug("[infra-sse] 广播任务被拒绝，跳过事件 event={}", normalizedEvent);
        }
    }

    /** 发送心跳注释与 heartbeat 事件，保持反向代理连接活跃并清理死连接。 */
    public void sendHeartbeat() {
        if (subscribers.isEmpty()) {
            return;
        }
        Map<String, Object> payload = Collections.<String, Object>singletonMap(
                "ts", Long.valueOf(System.currentTimeMillis()));
        String json = serializeSafely(payload);
        if (json == null) {
            return;
        }
        fanOut("heartbeat", json, true);
    }

    public int activeSubscriberCount() {
        return subscribers.size();
    }

    public int maxSubscribers() {
        return maxSubscribers;
    }

    @PreDestroy
    public void shutdown() {
        heartbeatScheduler.shutdownNow();
        if (ownsDispatchExecutor && dispatchExecutor instanceof ExecutorService) {
            ((ExecutorService) dispatchExecutor).shutdownNow();
        }
        for (SseEmitter emitter : subscribers.toArray(new SseEmitter[0])) {
            subscribers.remove(emitter);
            completeQuietly(emitter);
        }
    }

    private void fanOut(String eventName, String json, boolean withPingComment) {
        for (SseEmitter emitter : subscribers.toArray(new SseEmitter[0])) {
            sendEventToEmitter(emitter, eventName, json, withPingComment);
        }
    }

    private void sendEventToEmitter(
            SseEmitter emitter, String eventName, String json, boolean withPingComment) {
        if (emitter == null) {
            return;
        }
        try {
            SseEmitter.SseEventBuilder builder = SseEmitter.event()
                    .name(eventName)
                    .data(json);
            if (withPingComment) {
                builder.comment("ping");
            }
            synchronized (emitter) {
                emitter.send(builder);
            }
        } catch (IOException | RuntimeException ex) {
            subscribers.remove(emitter);
            completeQuietly(emitter);
            log.debug("[infra-sse] 清理失效订阅者 event={} reason={}", eventName, ex.getClass().getSimpleName());
        }
    }

    private String serializeSafely(Object payload) {
        try {
            return objectMapper.writeValueAsString(
                    payload == null ? Collections.<String, Object>emptyMap() : payload);
        } catch (Exception ex) {
            log.debug("[infra-sse] 事件序列化失败: {}", ex.getMessage());
            return null;
        }
    }

    private static void completeQuietly(SseEmitter emitter) {
        if (emitter == null) {
            return;
        }
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
        }
    }
}

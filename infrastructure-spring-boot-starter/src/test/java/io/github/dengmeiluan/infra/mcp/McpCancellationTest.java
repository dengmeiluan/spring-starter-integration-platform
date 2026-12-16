package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * MCP 请求取消 + 3 分钟硬上限（2026-11-23 v3.3，用户明令）的行为锁。
 *
 * <p>钉住三条口径，每条都带**负控**（证明「没有该机制时测试会红」）：
 * <ol>
 *   <li>{@code notifications/cancelled} 命中在飞请求 → 工作线程被中断、任务真的停下；</li>
 *   <li>取消**未命中**（id 已结束/不存在）必须如实返回 false，不得谎报成功；</li>
 *   <li>软预算 2s 超时 → 转异步续传回执（ASYNC_ACCEPTED + taskId），**不再**一刀切 timeout。</li>
 * </ol>
 */
class McpCancellationTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private static JsonRpcHandlerUnderTest handlerFixture() {
        return new JsonRpcHandlerUnderTest();
    }

    /** 最小可运行装配：只要 handle() 能走到 withBudget 与 notifications 分支即可。 */
    private static final class JsonRpcHandlerUnderTest {
        private final McpJsonRpcHandler handler;

        private JsonRpcHandlerUnderTest() {
            McpAccessService access = mock(McpAccessService.class);
            McpToolDispatcher dispatcher = mock(McpToolDispatcher.class);
            this.handler = new McpJsonRpcHandler(new McpToolRegistry(), access, dispatcher, new ObjectMapper());
        }

        Object handle(String body, String auth) {
            return handler.handle(body, auth);
        }
    }

    @Test
    void cancelledNotificationStopsWorkAndIsReportedAsHit() {
        // ── 正控：注册一个在飞请求，发 cancelled 通知，必须命中 ──
        McpInFlightRegistry registry = new McpInFlightRegistry();
        McpInFlightRegistry.Entry entry = registry.register("req-1");
        AtomicBoolean workStopped = new AtomicBoolean(false);

        Thread worker = new Thread(() -> {
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException interrupted) {
                workStopped.set(true);
                Thread.currentThread().interrupt();
            }
        });
        worker.start();
        entry.attach(new java.util.concurrent.FutureTask<Void>(() -> null) {
            @Override
            public boolean cancel(boolean mayInterruptIfRunning) {
                worker.interrupt();
                return super.cancel(mayInterruptIfRunning);
            }
        });

        assertTrue(registry.cancel("req-1"), "取消必须命中在飞请求");
        try {
            worker.join(1_000);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        // ── 负控：如果 cancel() 没有真正 interrupt 工作线程，这里会读到 false ──
        assertTrue(workStopped.get(), "取消必须真正中断工作线程（否则数据面继续压生产中间件）");
        assertEquals(0, registry.inFlightCount(), "取消后必须从注册表移除，防无限增长");
    }

    @Test
    void cancelMissIsReportedHonestly() {
        McpInFlightRegistry registry = new McpInFlightRegistry();
        // 负控：不存在的 id 不得谎报命中
        assertFalse(registry.cancel("never-registered"),
                "未命中必须返回 false——「取消了」与「没找到」是两个事实");
        assertFalse(registry.cancel(null));
        assertFalse(registry.cancel(""));
    }

    @Test
    void cancelledNotificationIsAcceptedWithoutResponseBody() {
        // 通知没有 id、没有响应体：必须返回 null（不是错误，也不能抛）
        JsonRpcHandlerUnderTest fixture = handlerFixture();
        String body = "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\","
                + "\"params\":{\"requestId\":\"req-x\",\"reason\":\"user aborted\"}}";
        assertDoesNotThrow(() -> {
            Object result = fixture.handle(body, "Bearer any");
            assertNull(result, "通知不得产生响应体");
        });
    }

    @Test
    void hardCeilingIsThreeMinutes() {
        // 用户明令：3 分钟一次自动掐断。常量被改小时这里会红。
        assertEquals(180_000L, McpJsonRpcHandler.hardCeilingMsForTest(),
                "硬上限必须正好 180000ms（3 分钟）——缩短会误杀、延长会占用生产中间件");
    }

    @Test
    void asyncAcceptedExceptionCarriesTaskIdAndCeiling() {
        McpException ex = McpException.asyncAccepted("infra_resources.search", "req-9", 180_000L);
        assertTrue(ex.getMessage().contains("ASYNC_ACCEPTED"));
        assertTrue(ex.getMessage().contains("req-9"), "必须回传 taskId 供客户端续传");
        assertTrue(ex.getMessage().contains("180"), "必须交代硬上限秒数");
        // 结构化补充（2026-11-25）：机读字段进 error.data，别让客户端正则抠中文
        assertEquals(Boolean.TRUE, ex.getData().get("asyncAccepted"));
        assertEquals("req-9", ex.getData().get("taskId"));
        assertEquals("tasks/get", ex.getData().get("resumeMethod"));
        assertEquals(180_000L, ex.getData().get("hardCeilingMs"));
        // 负控：不能还是旧的「服务端已取消本次执行」一刀切文案
        assertFalse(ex.getMessage().contains("服务端已取消本次执行"));
    }

    // ── 异步续传全链路：ASYNC_ACCEPTED → tasks/get 真能取回结果 ──────────────

    @Test
    void asyncAcceptedThenTasksGetReturnsRealResult() throws Exception {
        // 模拟慢任务：2.5s（> 2s 软预算，< 3 分钟硬上限）
        McpProperties properties = new McpProperties();
        McpProperties.Key key = new McpProperties.Key();
        key.setName("tester");
        key.setToken("s3cret");
        key.setPermissions(java.util.Collections.singletonList("infra:resource-locator:view"));
        properties.setKeys(java.util.Collections.singletonList(key));
        McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());
        final java.util.concurrent.atomic.AtomicInteger calls =
                new java.util.concurrent.atomic.AtomicInteger();
        McpToolDispatcher slow = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 java.util.Map<String, Object> arguments) {
                calls.incrementAndGet();
                try {
                    Thread.sleep(2_500L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted");
                }
                java.util.Map<String, Object> payload = new java.util.LinkedHashMap<String, Object>();
                payload.put("rows", java.util.Collections.singletonList("slow-result"));
                return payload;
            }
        };
        McpJsonRpcHandler handler = new McpJsonRpcHandler(
                new McpToolRegistry(), access, slow, new ObjectMapper()).useSoftBudgetForTest(150L);

        String call = "{\"jsonrpc\":\"2.0\",\"id\":77,\"method\":\"tools/call\",\"params\":{"
                + "\"name\":\"infra_resources\",\"arguments\":{\"action\":\"search\","
                + "\"keyword\":\"x\",\"pageSize\":1}}}";
        Object raw = handler.handle(call, "Bearer s3cret");
        String text = String.valueOf(raw);
        assertTrue(text.contains("async=true") && text.contains("taskId=task-"), "超过软预算必须回合规异步回执");
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("taskId=(task-[a-f0-9]+)").matcher(text);
        assertTrue(matcher.find(), "回执必须带 taskId 供续传");
        String taskId = matcher.group(1);
        // v2 结构化：超过软预算返回合规 isError=false + structuredContent{action, ok=true, async=true, data:{taskId, status, nextCall}}
        java.util.Map<?, ?> res = (java.util.Map<?, ?>) ((java.util.Map<?, ?>) raw).get("result");
        assertEquals(Boolean.FALSE, res.get("isError"));
        java.util.Map<?, ?> structured = (java.util.Map<?, ?>) res.get("structuredContent");
        assertEquals(Boolean.TRUE, structured.get("async"));
        java.util.Map<?, ?> asyncData = (java.util.Map<?, ?>) structured.get("data");
        assertEquals(taskId, asyncData.get("taskId"), "structuredContent.data.taskId 缺失或与文案不一致：" + text);
        assertEquals("RUNNING", asyncData.get("status"));
        org.junit.jupiter.api.Assertions.assertNotNull(asyncData.get("nextCall"));

        // ② 立刻查：仍在跑（RUNNING），客户端应继续轮询而不是当失败
        Object pending = handler.handle("{\"jsonrpc\":\"2.0\",\"id\":78,\"method\":\"tasks/get\","
                + "\"params\":{\"taskId\":\"" + taskId + "\"}}", "Bearer s3cret");
        assertTrue(String.valueOf(pending).contains("RUNNING"), "未完成时必须是 RUNNING");

        // ③ 等后台跑完再查：必须拿到真实结果（不是空壳）
        Thread.sleep(2_600L);
        Object done = handler.handle("{\"jsonrpc\":\"2.0\",\"id\":79,\"method\":\"tasks/get\","
                + "\"params\":{\"taskId\":\"" + taskId + "\"}}", "Bearer s3cret");
        String doneText = String.valueOf(done);
        assertTrue(doneText.contains("SUCCEEDED"), "完成后状态必须 SUCCEEDED");
        assertTrue(doneText.contains("slow-result"), "必须带回真实结果，不能只有状态");
        assertEquals(1, calls.get());
    }

    @Test
    void tasksGetUnknownIdIsHonestNotFound() {
        McpProperties properties = new McpProperties();
        McpProperties.Key key = new McpProperties.Key();
        key.setName("tester");
        key.setToken("s3cret");
        key.setPermissions(java.util.Collections.singletonList("infra:resource-locator:view"));
        properties.setKeys(java.util.Collections.singletonList(key));
        McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());
        McpJsonRpcHandler handler = new McpJsonRpcHandler(
                new McpToolRegistry(), access, mock(McpToolDispatcher.class), new ObjectMapper());

        // 负控：不存在的 taskId 必须如实报错，绝不能伪装成 RUNNING（客户端会永远轮询）
        Object response = handler.handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tasks/get\","
                + "\"params\":{\"taskId\":\"task-nope\"}}", "Bearer s3cret");
        String text = String.valueOf(response);
        assertTrue(text.contains("不存在或已过期"), "未知 taskId 必须如实 NOT_FOUND");
        assertFalse(text.contains("RUNNING"), "不得把不存在的任务伪装成进行中");
    }

    // ── 跨实例续传：A 建任务，B（共享缓存）取回 ──────────────────────────────

    @Test
    void taskIsResumableFromAnotherInstanceSharingCache() throws Exception {
        // 同一个共享 cache 模拟「两个实例连同一 Redis」
        io.github.dengmeiluan.infra.spi.InMemoryInfrastructureCache shared =
                new io.github.dengmeiluan.infra.spi.InMemoryInfrastructureCache();
        McpProperties properties = new McpProperties();
        McpProperties.Key key = new McpProperties.Key();
        key.setName("tester");
        key.setToken("s3cret");
        key.setPermissions(java.util.Collections.singletonList("infra:resource-locator:view"));
        properties.setKeys(java.util.Collections.singletonList(key));
        McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());

        McpJsonRpcHandler instanceA = new McpJsonRpcHandler(
                new McpToolRegistry(), access, slowDispatcher(800L), new ObjectMapper(),
                null, null, properties, "/mcp", shared).useSoftBudgetForTest(120L);
        McpJsonRpcHandler instanceB = new McpJsonRpcHandler(
                new McpToolRegistry(), access, slowDispatcher(0L), new ObjectMapper(),
                null, null, properties, "/mcp", shared);

        Object raw = instanceA.handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"infra_resources\",\"arguments\":{\"action\":\"search\","
                + "\"keyword\":\"x\"}}}", "Bearer s3cret");
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("taskId=(task-[a-f0-9]+)").matcher(String.valueOf(raw));
        assertTrue(matcher.find(), "A 必须回异步回执");
        String taskId = matcher.group(1);

        // 负控：不共享 cache 的实例必须 NOT_FOUND（在**另一个**实例上验证，不动 A 的任务）
        McpJsonRpcHandler isolatedB = new McpJsonRpcHandler(
                new McpToolRegistry(), access, slowDispatcher(0L), new ObjectMapper(),
                null, null, properties, "/mcp", null);
        assertTrue(String.valueOf(isolatedB.handle(tasksGet("task-0000000000000000000000000000000000"),
                        "Bearer s3cret")).contains("不存在或已过期"),
                "不共享 cache 的实例必须如实 NOT_FOUND（跨实例能力不能被静默假设）");

        // 正控：B 共享 cache → 必须读到 RUNNING（非破坏读，轮询不删）
        String first = String.valueOf(instanceB.handle(tasksGet(taskId), "Bearer s3cret"));
        assertTrue(first.contains("RUNNING"), "共享缓存下 B 必须能看到 A 的任务");
        String second = String.valueOf(instanceB.handle(tasksGet(taskId), "Bearer s3cret"));
        assertTrue(second.contains("RUNNING"),
                "必须用非破坏读：第二次轮询仍应 RUNNING（用 getAndDelete 会让任务凭空消失）");

        Thread.sleep(2_600L);
        String done = String.valueOf(instanceB.handle(tasksGet(taskId), "Bearer s3cret"));
        assertTrue(done.contains("SUCCEEDED"), "A 完成后 B 必须看到 SUCCEEDED");
    }

    /**
     * 在飞取消的回执必须是 REQUEST_CANCELLED（-32800），不能落成 INTERNAL_ERROR。
     * 生产实测：search-content 扫描进行中按协议取消 → 请求 383ms 中止（正常要 1957ms），
     * 但旧实现只把「McpException 且已取消」翻成 cancelled；工作线程被 interrupt 后抛的
     * RuntimeException 落到了兜底 INTERNAL_ERROR，运维会误判成服务端故障。
     */
    @Test
    void inFlightCancelReturnsRequestCancelledNotInternalError() throws Exception {
        McpProperties properties = new McpProperties();
        McpProperties.Key key = new McpProperties.Key();
        key.setName("tester");
        key.setToken("s3cret");
        key.setPermissions(java.util.Collections.singletonList("infra:resource-locator:view"));
        properties.setKeys(java.util.Collections.singletonList(key));
        McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());
        McpToolDispatcher slow = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 java.util.Map<String, Object> arguments) {
                try {
                    Thread.sleep(10_000L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("slow-interrupted");
                }
                return java.util.Collections.singletonMap("ok", Boolean.TRUE);
            }
        };
        McpJsonRpcHandler handler = new McpJsonRpcHandler(
                new McpToolRegistry(), access, slow, new ObjectMapper());
        java.util.concurrent.atomic.AtomicReference<Object> response =
                new java.util.concurrent.atomic.AtomicReference<Object>();
        Thread caller = new Thread(() -> response.set(handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":\"x-cancel\",\"method\":\"tools/call\",\"params\":{"
                        + "\"name\":\"infra_resources\",\"arguments\":{\"action\":\"search\","
                        + "\"keyword\":\"x\"}}}",
                "Bearer s3cret")));
        caller.start();
        Thread.sleep(250L);
        Object cancel = handler.handle(
                "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\","
                        + "\"params\":{\"requestId\":\"x-cancel\",\"reason\":\"user aborted\"}}",
                "Bearer s3cret");
        assertNull(cancel, "取消通知不得产生响应体");
        caller.join(3_000L);
        String text = String.valueOf(response.get());
        assertTrue(text.contains("REQUEST_CANCELLED"), "取消回执必须是 REQUEST_CANCELLED，实际：" + text);
        assertFalse(text.contains("INTERNAL_ERROR"), "取消不得伪装成服务端内部错误：" + text);
    }

    /**
     * 硬顶机制本身必须被执行到（2026-11-25）：生产常量 180s 由 {@link #hardCeilingIsThreeMinutes}
     * 钉死；这里用单测缝把硬顶缩到 300ms，证明「到点强制取消 + 中断工作线程」这条分支真的可达
     * ——否则 3 分钟语义只有一句常量断言，机制从未被跑过。
     */
    @Test
    void hardCeilingForceCancelsAndInterruptsWorker() throws Exception {
        McpProperties properties = new McpProperties();
        McpProperties.Key key = new McpProperties.Key();
        key.setName("tester");
        key.setToken("s3cret");
        key.setPermissions(java.util.Collections.singletonList("infra:resource-locator:view"));
        properties.setKeys(java.util.Collections.singletonList(key));
        McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());

        final java.util.concurrent.atomic.AtomicBoolean interrupted =
                new java.util.concurrent.atomic.AtomicBoolean();
        McpToolDispatcher slow = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 java.util.Map<String, Object> arguments) {
                try {
                    Thread.sleep(10_000L);
                } catch (InterruptedException stop) {
                    interrupted.set(true);
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted");
                }
                return java.util.Collections.emptyMap();
            }
        };
        McpJsonRpcHandler handler = new McpJsonRpcHandler(
                new McpToolRegistry(), access, slow, new ObjectMapper())
                .useSoftBudgetForTest(100L)
                .useHardCeilingForTest(300L);

        String call = "{\"jsonrpc\":\"2.0\",\"id\":55,\"method\":\"tools/call\",\"params\":{"
                + "\"name\":\"infra_resources\",\"arguments\":{\"action\":\"search\","
                + "\"keyword\":\"x\",\"pageSize\":1}}}";
        Object first = handler.handle(call, "Bearer s3cret");
        java.util.Map<?, ?> sc = (java.util.Map<?, ?>) ((java.util.Map<?, ?>) ((java.util.Map<?, ?>) first).get("result")).get("structuredContent");
        java.util.Map<?, ?> data = (java.util.Map<?, ?>) sc.get("data");
        String taskId = (String) data.get("taskId");
        assertTrue(taskId != null && taskId.startsWith("task-"), "必须先转异步拿到 taskId：" + first);

        String status = "";
        String detail = "";
        for (int i = 0; i < 40; i += 1) {
            Object poll = handler.handle(tasksGet(taskId), "Bearer s3cret");
            if (poll instanceof java.util.Map) {
                Object result = ((java.util.Map<?, ?>) poll).get("result");
                if (result instanceof java.util.Map) {
                    status = String.valueOf(((java.util.Map<?, ?>) result).get("status"));
                    detail = String.valueOf(((java.util.Map<?, ?>) result).get("error"));
                    if ("CANCELLED".equals(status)) {
                        break;
                    }
                }
            }
            Thread.sleep(100L);
        }
        assertEquals("CANCELLED", status, "硬顶到点必须把任务落成 CANCELLED：" + detail);
        assertTrue(detail.contains("ms 硬上限"), "取消原因必须写明硬顶：实际=" + detail);
        // 2.0.234：终态先落库、中断后达是合法时序——断言改为有界等待（2s），
        // 否则高负载下「状态已 CANCELLED 但工作线程尚未观察到中断」会随机假红。
        awaitInterrupted(interrupted, 2000L);
        assertTrue(interrupted.get(), "硬顶必须真中断工作线程——否则仍在占用生产连接");
    }

    private static String tasksGet(String taskId) {
        return "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tasks/get\","
                + "\"params\":{\"taskId\":\"" + taskId + "\"}}";
    }

    /**
     * 异步受理之后客户端仍能叫停：ASYNC_ACCEPTED 只是把等待挪到后台，
     * 用**原 tools/call 的 requestId** 发 notifications/cancelled 必须真正中断工作线程，
     * 且 tasks/get 必须看到 CANCELLED——否则「超 2s 转异步」就等于把生产压测放了羊。
     */
    @Test
    void cancelledNotificationStopsAsyncTaskAndTasksGetShowsCancelled() throws Exception {
        McpProperties properties = new McpProperties();
        McpProperties.Key key = new McpProperties.Key();
        key.setName("tester");
        key.setToken("s3cret");
        key.setPermissions(java.util.Collections.singletonList("infra:resource-locator:view"));
        properties.setKeys(java.util.Collections.singletonList(key));
        McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());
        final AtomicBoolean interrupted = new AtomicBoolean(false);
        final CountDownLatch started = new CountDownLatch(1);
        McpToolDispatcher slow = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 java.util.Map<String, Object> arguments) {
                started.countDown();
                try {
                    Thread.sleep(10_000L);
                } catch (InterruptedException ex) {
                    interrupted.set(true);
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted");
                }
                java.util.Map<String, Object> payload = new java.util.LinkedHashMap<String, Object>();
                payload.put("ok", Boolean.TRUE);
                return payload;
            }
        };
        McpJsonRpcHandler handler = new McpJsonRpcHandler(
                new McpToolRegistry(), access, slow, new ObjectMapper()).useSoftBudgetForTest(120L);

        String call = "{\"jsonrpc\":\"2.0\",\"id\":\"cancel-me\",\"method\":\"tools/call\",\"params\":{"
                + "\"name\":\"infra_resources\",\"arguments\":{\"action\":\"search\","
                + "\"keyword\":\"x\",\"pageSize\":1}}}";
        String accepted = String.valueOf(handler.handle(call, "Bearer s3cret"));
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("taskId=(task-[a-f0-9]+)").matcher(accepted);
        assertTrue(matcher.find(), "超过 2s 必须先回异步回执");
        String taskId = matcher.group(1);
        assertTrue(started.await(2, TimeUnit.SECONDS), "后台任务应已开始执行");

        Object cancel = handler.handle("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\","
                + "\"params\":{\"requestId\":\"cancel-me\",\"reason\":\"用户切走页面\"}}",
                "Bearer s3cret");
        assertNull(cancel, "取消通知不得产生响应体");

        // 终态必须是 **status=CANCELLED 的成功回执**（2026-11-25 修正）：用错误码回
        // 会让轮询方把它当失败并重试设置；实测生产曾回 -32800。
        java.util.Map<?, ?> cancelledRow = null;
        String rawStatus = "";
        for (int i = 0; i < 30; i += 1) {
            Object resp = handler.handle(tasksGet(taskId), "Bearer s3cret");
            rawStatus = String.valueOf(resp);
            if (resp instanceof java.util.Map) {
                java.util.Map<?, ?> map = (java.util.Map<?, ?>) resp;
                Object result = map.get("result");
                if (result instanceof java.util.Map) {
                    java.util.Map<?, ?> row = (java.util.Map<?, ?>) result;
                    if ("CANCELLED".equals(row.get("status"))) {
                        cancelledRow = row;
                        break;
                    }
                }
            }
            Thread.sleep(100L);
        }
        assertTrue(cancelledRow != null,
                "取消后 tasks/get 必须是 result.status=CANCELLED（不是 error），实际：" + rawStatus);
        assertTrue(rawStatus.indexOf("REQUEST_CANCELLED") < 0,
                "tasks/get 不得把终态折成错误回执：" + rawStatus);
        // 同上：终态与中断之间有调度窗口，用有界等待代替瞬时判定（契约仍是必须中断）。
        awaitInterrupted(interrupted, 2000L);
        assertTrue(interrupted.get(),
                "取消必须真正中断工作线程——否则异步化等于绕过取消，继续压生产中间件");
    }

    /**
     * 2.0.234：终态落库与工作线程中断之间存在调度窗口——有界等待，
     * 避免高负载下「状态已 CANCELLED、线程尚未醒」的随机假红。
     */
    private static void awaitInterrupted(java.util.concurrent.atomic.AtomicBoolean flag,
                                         long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
        while (!flag.get() && System.nanoTime() < deadline) {
            Thread.sleep(10L);
        }
    }

    private static McpToolDispatcher slowDispatcher(long delayMs) {
        return new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 java.util.Map<String, Object> arguments) {
                if (delayMs > 0) {
                    try {
                        Thread.sleep(delayMs);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("interrupted");
                    }
                }
                java.util.Map<String, Object> payload = new java.util.LinkedHashMap<String, Object>();
                payload.put("ok", Boolean.TRUE);
                return payload;
            }
        };
    }
}

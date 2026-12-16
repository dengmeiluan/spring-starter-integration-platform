package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 异步在飞上限（2026-11-26，生产打嗝期间的自我保护）。
 *
 * <p>生产实测：宿主 PG 连接池只有 8；数据面一打嗝，无上限的异步提交会让新请求排在
 * 池外等连接，每个都吃满 2s 再转异步——越转越堵。本类钉住两条口径：
 * <ol>
 *   <li>在飞任务达到上限后，第 N+1 个请求必须**快速**回 -32029（SERVER_BUSY + Retry-After），
 *       而不是再转一个异步任务；</li>
 *   <li>任务收尾后名额必须归还——否则一次打嗝会让服务端永久 429。</li>
 * </ol>
 */
class McpBusyAdmissionTest {

    private static McpJsonRpcHandler handlerWith(McpToolDispatcher dispatcher) {
        McpProperties properties = new McpProperties();
        McpProperties.Key key = new McpProperties.Key();
        key.setName("tester");
        key.setToken("s3cret");
        key.setPermissions(java.util.Collections.singletonList("infra:resource-locator:view"));
        properties.setKeys(java.util.Collections.singletonList(key));
        McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());
        return new McpJsonRpcHandler(new McpToolRegistry(), access, dispatcher, new ObjectMapper());
    }

    private static final String CALL = "{\"jsonrpc\":\"2.0\",\"id\":%d,\"method\":\"tools/call\",\"params\":{"
            + "\"name\":\"infra_resources\",\"arguments\":{\"action\":\"search\",\"keyword\":\"x\",\"pageSize\":1}}}";

    @Test
    @SuppressWarnings("unchecked")
    void ninthConcurrentTaskFailsFastWithServerBusyAndRecovers() throws Exception {
        final McpToolDispatcher slow = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 Map<String, Object> arguments) {
                try {
                    Thread.sleep(800L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                return java.util.Collections.singletonMap("rows", java.util.Collections.singletonList("x"));
            }
        };
        McpJsonRpcHandler handler = handlerWith(slow).useSoftBudgetForTest(120L);
        int max = McpJsonRpcHandler.MAX_INFLIGHT_TOOL_TASKS;

        ExecutorService fire = Executors.newFixedThreadPool(max);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> inflight = new ArrayList<Future<Object>>();
        for (int i = 0; i < max; i++) {
            final int id = 100 + i;
            inflight.add(fire.submit(() -> {
                start.await();
                return handler.handle(String.format(CALL, id), "Bearer s3cret");
            }));
        }
        start.countDown();
        // 等大家把名额都占上（每个请求 2s 软预算后才返回 ASYNC_ACCEPTED）
        for (Future<Object> f : inflight) {
            String text = String.valueOf(f.get(5, TimeUnit.SECONDS));
            assertTrue(text.contains("async=true") && text.contains("taskId=task-"), "前 N 个必须正常转异步：" + text);
        }

        long t0 = System.nanoTime();
        Map<String, Object> busy = (Map<String, Object>) handler.handle(String.format(CALL, 999), "Bearer s3cret");
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        Map<String, Object> error = (Map<String, Object>) busy.get("error");
        assertTrue(error != null, "第 N+1 个必须快速拒绝：" + busy);
        assertEquals(McpException.RATE_LIMITED_CODE, error.get("code"), "必须是 429 语义的 -32029：" + busy);
        String message = String.valueOf(error.get("message"));
        assertTrue(message.contains("SERVER_BUSY"), "必须带可枚举 SERVER_BUSY：" + message);
        assertTrue(elapsedMs < 1_500, "拒绝必须快（实测 " + elapsedMs + "ms），不得再排 2s 预算");

        // 收尾后名额归还：等慢任务结束再发一个，必须重新可用
        Thread.sleep(1_200L);
        String after = String.valueOf(handler.handle(String.format(CALL, 1001), "Bearer s3cret"));
        assertTrue(after.contains("async=true") && after.contains("taskId=task-"), "名额未归还（会永久 429）：" + after);
        assertFalse(after.contains("SERVER_BUSY"), "恢复后不得再回 BUSY：" + after);
        Thread.sleep(1_000L);
        fire.shutdownNow();
    }
}

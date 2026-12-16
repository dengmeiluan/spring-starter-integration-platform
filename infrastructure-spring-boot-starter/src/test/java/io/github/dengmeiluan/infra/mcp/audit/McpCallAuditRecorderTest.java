package io.github.dengmeiluan.infra.mcp.audit;

import io.github.dengmeiluan.infra.mcp.McpProperties;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 保留期夹取、prune 闸门与「写失败不影响执行」。
 *
 * <p>三条都是 §C.5 的硬要求，而且都容易「实现得很像但语义错」：
 * ① 保留期 < 7 必须抬到 7（不是「照配置丢审计」）；
 * ② prune 每小时最多一次（不是每次请求都 DELETE）；
 * ③ store 抛异常必须被吞（不是让业务调用失败）。
 */
class McpCallAuditRecorderTest {

    private static McpProperties properties(int retentionDays) {
        McpProperties properties = new McpProperties();
        properties.setAuditRetentionDays(retentionDays);
        return properties;
    }

    private static McpCallAudit audit(long at) {
        McpCallAudit record = new McpCallAudit();
        record.setMethod("tools/call");
        record.setTool("infra_connections");
        record.setAt(at);
        record.setOk(true);
        record.setBillable(true);
        record.setRequestId("req");
        return record;
    }

    /** 记录 prune 调用的假存储。 */
    private static final class RecordingStore implements McpCallAuditStore {
        final List<McpCallAudit> appended = new ArrayList<McpCallAudit>();
        final List<Integer> prunedWith = new ArrayList<Integer>();
        RuntimeException failure;

        @Override
        public void append(McpCallAudit record) {
            if (failure != null) {
                throw failure;
            }
            appended.add(record);
        }

        @Override
        public List<McpCallAudit> list(String keyId, int limit) {
            return new ArrayList<McpCallAudit>(appended);
        }

        @Override
        public int prune(int retentionDays) {
            prunedWith.add(Integer.valueOf(retentionDays));
            return 0;
        }
    }

    // ───────────────────────── 保留期 ─────────────────────────

    @Test
    void retentionBelowSevenIsLiftedToSeven() {
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(
                new InMemoryMcpCallAuditStore(), properties(1));
        assertEquals(7, recorder.retentionDays(),
                "低于 7 一律按 7 处理——事故复盘期不够等于没留");
    }

    @Test
    void retentionAboveSevenIsHonoured() {
        assertEquals(30, new McpCallAuditRecorder(
                new InMemoryMcpCallAuditStore(), properties(30)).retentionDays());
        assertEquals(90, new McpCallAuditRecorder(
                new InMemoryMcpCallAuditStore(), properties(90)).retentionDays());
    }

    @Test
    void pruneUsesTheClampedRetention() {
        RecordingStore store = new RecordingStore();
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(store, properties(2));
        recorder.maybePrune();
        assertEquals(1, store.prunedWith.size());
        assertEquals(Integer.valueOf(7), store.prunedWith.get(0),
                "prune 收到的是生效值（>=7），不是配置原值");
    }

    // ───────────────────────── prune 闸门 ─────────────────────────

    @Test
    void pruneRunsAtMostOncePerHour() {
        final List<Long> clock = new ArrayList<Long>();
        clock.add(Long.valueOf(1_700_000_000_000L));
        RecordingStore store = new RecordingStore();
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(store, properties(30),
                () -> clock.get(0).longValue());

        assertTrue(recorder.maybePrune(), "首次调用必须真的 prune（启动后第一件事就是把超期记录清掉）");
        assertFalse(recorder.maybePrune(), "同一小时内不得再次 prune");

        // 推进 59 分钟：仍在窗口内
        clock.set(0, Long.valueOf(clock.get(0).longValue() + 3_540_000L));
        assertFalse(recorder.maybePrune());

        // 推进到 61 分钟：允许
        clock.set(0, Long.valueOf(clock.get(0).longValue() + 120_000L));
        assertTrue(recorder.maybePrune(), "超过 1 小时必须再 prune 一次");
        assertEquals(2, store.prunedWith.size());
    }

    @Test
    void pruneIsTriggeredLazilyByRecordingNotByABackgroundThread() {
        final List<Long> clock = new ArrayList<Long>();
        clock.add(Long.valueOf(1_700_000_000_000L));
        RecordingStore store = new RecordingStore();
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(store, properties(30),
                () -> clock.get(0).longValue());

        assertEquals(0, store.prunedWith.size(), "构造时不 prune（没有调度器，也不该在启动期打库）");
        recorder.record(audit(clock.get(0).longValue()));
        assertEquals(1, store.prunedWith.size(), "下一次请求顺带判定并 prune");
        assertEquals(1, store.appended.size());
    }

    // ───────────────────────── 写失败不影响执行 ─────────────────────────

    @Test
    void appendFailureIsSwallowedSoTheToolCallStillSucceeds() {
        RecordingStore store = new RecordingStore();
        store.failure = new IllegalStateException("audit table is read-only");
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(store, properties(30));

        // 不抛：审计库抖动不能让所有工具调用失败（§C.5 末条）
        recorder.record(audit(1000L));
        assertEquals(1, store.prunedWith.size(), "append 失败后仍然要 prune（只读库正是最该清理的时候）");
    }

    @Test
    void listFailureDegradesToEmptyInsteadOfThrowing() {
        RecordingStore store = new RecordingStore();
        McpCallAuditStore broken = new McpCallAuditStore() {
            @Override
            public void append(McpCallAudit record) {
            }

            @Override
            public List<McpCallAudit> list(String keyId, int limit) {
                throw new IllegalStateException("db down");
            }

            @Override
            public int prune(int retentionDays) {
                return 0;
            }
        };
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(broken, properties(30));
        assertTrue(recorder.list(null, 10).isEmpty(),
                "读失败按空结果返回：面板显示空列表胜过整页 500");
        assertEquals(0, store.appended.size());
    }

    // ───────────────────────── 来源标注 ─────────────────────────

    @Test
    void inMemoryStoreIsReportedAsMemoryNotPersistent() {
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(
                new InMemoryMcpCallAuditStore(), properties(30));
        assertEquals("memory", recorder.source(), "内存档不得标成 persistent——面板上那是撒谎");
        assertFalse(recorder.isDurable());
        assertEquals("memory", recorder.storeKind());
    }

    @Test
    void inMemoryPruneOnlyDeletesExpired() {
        InMemoryMcpCallAuditStore store = new InMemoryMcpCallAuditStore();
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(store, properties(7));
        long now = System.currentTimeMillis();
        store.append(audit(now));
        store.append(audit(now - 8L * 86_400_000L));

        assertEquals(1, recorder.pruneNow(7));
        assertEquals(1, store.size());
    }
}

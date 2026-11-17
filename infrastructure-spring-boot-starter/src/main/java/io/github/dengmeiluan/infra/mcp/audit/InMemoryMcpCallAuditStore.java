package io.github.dengmeiluan.infra.mcp.audit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;

/**
 * 默认档：进程内环形缓冲（容量 {@value #CAPACITY} 条，超出丢最旧）。
 *
 * <p><b>为什么是环形而不是无限列表</b>：审计存储是**没有宿主 DDL 权限时**的兜底，
 * 而兜底的职责是「别让控制台 500、别把堆吃穿」，不是「替宿主长期保管账本」。
 * 无限增长的内存档会在跑一段时间后把 OOM 变成一次与 MCP 无关的线上事故。
 *
 * <p>容量定 {@value #CAPACITY}：30 天 × 每天 1 万次调用 ≈ 30 万条，远超进程内该有的量；
 * 一天按几百到几千次算，{@value #CAPACITY} 条足够覆盖「最近几小时到几天」的排障窗口。
 * 需要全量账本的宿主请接主 {@code DataSource}（自动换成
 * {@link JdbcMcpCallAuditStore}，表 {@code infra_mcp_call}）。
 *
 * <p>一旦被截断，面板看到的就不是全量——所以 {@link #list(String, int)} 的调用方
 * 必须把来源如实标成 {@code persistent} 之外的档，且响应里带 {@code retentionDays}。
 * 本实现的「持久」语义 = 「进程活着期间」：重启即空，与 {@code InMemoryMcpKeyStore} 同一个边界。
 */
public class InMemoryMcpCallAuditStore implements McpCallAuditStore {

    /** 环形容量（写死在类里而不是配置项：它只影响兜底档的排障窗口，不该成为调优面）。 */
    static final int CAPACITY = 5000;

    /** 采用 addLast 语义的环形缓冲（LinkedList 的 removeFirst 是 O(1)，不需要自己写索引）。 */
    private final LinkedList<McpCallAudit> records = new LinkedList<McpCallAudit>();

    @Override
    public synchronized void append(McpCallAudit record) {
        if (record == null) {
            return;
        }
        records.addLast(record);
        while (records.size() > CAPACITY) {
            records.removeFirst();
        }
    }

    @Override
    public synchronized List<McpCallAudit> list(String keyId, int limit) {
        int effective = Math.max(1, limit);
        List<McpCallAudit> rows = new ArrayList<McpCallAudit>();
        // 从尾部（最新）往头部（最旧）扫，凑够 limit 即停：limit 常是 50/500，
        // 没必要为了取前 50 条把 5000 条全走一遍。
        java.util.Iterator<McpCallAudit> iterator = records.descendingIterator();
        while (iterator.hasNext() && rows.size() < effective) {
            McpCallAudit record = iterator.next();
            if (keyId != null && !keyId.equals(record.getKeyId())) {
                continue;
            }
            rows.add(record);
        }
        return Collections.unmodifiableList(rows);
    }

    @Override
    public synchronized int prune(int retentionDays) {
        long floor = System.currentTimeMillis() - Math.max(1, retentionDays) * 86_400_000L;
        int removed = 0;
        java.util.Iterator<McpCallAudit> iterator = records.iterator();
        while (iterator.hasNext()) {
            if (iterator.next().getAt() < floor) {
                iterator.remove();
                removed++;
            }
        }
        return removed;
    }

    /** 当前条数（测试与启动日志用；不参与对外契约）。 */
    public synchronized int size() {
        return records.size();
    }
}

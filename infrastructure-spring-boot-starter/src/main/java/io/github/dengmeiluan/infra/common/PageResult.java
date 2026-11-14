package io.github.dengmeiluan.infra.common;

import java.util.List;

/**
 * 与 quotehub com.quotehub.admin.common.PageResult 契约一致：字段名零改动。
 * 原类用 Lombok 生成访问器，本仓无 Lombok，等价手写展开。
 */
public class PageResult<T> {

    private long total;
    private List<T> records;
    private boolean totalReliable = true;

    public PageResult() {
    }

    public PageResult(long total, List<T> records) {
        this.total = total;
        this.records = records;
    }

    public long getTotal() {
        return total;
    }

    public void setTotal(long total) {
        this.total = total;
    }

    public List<T> getRecords() {
        return records;
    }

    public void setRecords(List<T> records) {
        this.records = records;
    }

    /**
     * {@code total} 是否是可依赖的真实总数。
     *
     * <p>默认 {@code true}（连接/资源中心的 total 来自数据库 COUNT，本来就是真值）。
     * 只有当底层数据源**没提供总数**、只能拿本页长度兜底时才置 {@code false}——
     * 调用方据此判断「还有没有下一页」时必须先看这个标记，否则会在第一页就停。
     */
    public boolean isTotalReliable() {
        return totalReliable;
    }

    public void setTotalReliable(boolean totalReliable) {
        this.totalReliable = totalReliable;
    }
}

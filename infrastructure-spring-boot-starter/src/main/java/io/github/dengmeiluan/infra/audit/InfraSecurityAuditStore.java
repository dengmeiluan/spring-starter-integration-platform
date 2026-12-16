package io.github.dengmeiluan.infra.audit;

import java.util.List;

/**
 * 统一安全审计存储 SPI。
 *
 * <p>默认两档实现：
 * <ul>
 *   <li>{@link JdbcInfraSecurityAuditStore}：落宿主主 {@code DataSource} 表 {@code infra_security_audit}（持久化）；</li>
 *   <li>{@link InMemoryInfraSecurityAuditStore}：进程内环形缓冲（容量 4000，无主库或建表受限时兜底）。</li>
 * </ul>
 * 宿主可通过注册自定义 {@code InfraSecurityAuditStore} Bean 替换落盘底座（例如写 SIEM / ClickHouse）。</p>
 */
public interface InfraSecurityAuditStore {

    /** 追加一条不可变安全审计记录。 */
    void append(InfraSecurityAuditRecord record);

    /** 批量追加不可变安全审计记录（PG 下支持单事务 {@code SET LOCAL synchronous_commit = off}）。 */
    default void appendBatch(List<InfraSecurityAuditRecord> batch, boolean asyncCommit) {
        if (batch == null || batch.isEmpty()) {
            return;
        }
        for (InfraSecurityAuditRecord rec : batch) {
            append(rec);
        }
    }

    /** 按筛选条件时间倒序分页查询。 */
    List<InfraSecurityAuditRecord> query(InfraSecurityAuditFilter filter);

    /** 按同一筛选条件统计命中总数（真分页 total）。 */
    long count(InfraSecurityAuditFilter filter);

    /** 时间窗内全通道 KPI 汇总（from/to 均可空，表示不限边界）。 */
    InfraSecurityAuditSummary summary(Long from, Long to);

    /** 清理超过 retentionDays 天的历史留档，返回删除条数。 */
    int prune(int retentionDays);
}

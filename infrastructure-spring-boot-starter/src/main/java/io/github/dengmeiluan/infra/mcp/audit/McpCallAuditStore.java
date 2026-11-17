package io.github.dengmeiluan.infra.mcp.audit;

import java.util.List;

/**
 * MCP 调用审计存储 SPI（P2，契约见 {@code docs/MCP.md} §8.2 与
 * {@code .recon/mcp-alignment.md} §C.5）。
 *
 * <p>三个方法就是全部能力面，刻意不做「按时间窗 / 按状态 / 按来源筛选」这些参数：
 * 面板的九列筛选是**展示层**的事，把它下推到 SPI 等于要求每个宿主实现同一套查询语法，
 * 而宿主真正要定制的通常只是「写到哪」。存储只负责存、取、清。
 *
 * <p><b>写入失败绝不能影响工具执行</b>（§C.5 末条）：实现可以抛，调用方
 * （{@link McpCallAuditRecorder}）一律 catch + WARN。这是本 SPI 唯一的强约束——
 * 一条写不进去的审计不该让已经成功的业务调用变成失败响应。
 *
 * <p>默认实现 {@link InMemoryMcpCallAuditStore}（进程内环形）；宿主主 {@code DataSource}
 * 可用时自动换 {@link JdbcMcpCallAuditStore}（表 {@code infra_mcp_call}）。
 */
public interface McpCallAuditStore {

    /** 追加一条。允许抛 RuntimeException（调用方会吞掉并 WARN）。 */
    void append(McpCallAudit record);

    /**
     * 按时间倒序取最近 {@code limit} 条。
     *
     * @param keyId 非空时只取该 key 的记录；null = 全部
     * @param limit 调用方已夹到合法区间（1..2000），实现不必再夹
     */
    List<McpCallAudit> list(String keyId, int limit);

    /**
     * 删除早于 {@code retentionDays} 天的记录，返回删除条数。
     *
     * <p>保留期语义：**小于 7 天按 7 天算**（事故复盘期不够等于没留）。夹取由
     * {@code McpProperties#getAuditRetentionDays()} 与 {@link McpCallAuditRecorder} 负责，
     * 实现按收到的天数照做即可。
     */
    int prune(int retentionDays);
}

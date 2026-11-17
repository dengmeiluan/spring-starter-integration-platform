package io.github.dengmeiluan.infra.mcp.key;

import java.util.List;

/**
 * MCP 密钥持久化 SPI（宿主可整体替换为 Bean）。
 *
 * <p><b>为什么在 P1 就抽 SPI 而不是先写死内存/库表</b>：docs/MCP.md §7 已经写明
 * 「多实例部署时 key 配置应一致（或改由 McpKeyStore SPI 统一管理，后续切片）」。
 * 本切片就是那个后续切片。SPI 的粒度刻意做成**整记录读写**而不是「加一列/加一次计数」：
 * 一条 key 的全部状态（配额游标、用量账本、审计尾巴）在业务上是一个整体，
 * 拆成细粒度 setter 会让每个宿主实现都要重复实现一遍合并逻辑，而合并逻辑正是
 * 「计数写丢」这一类事故的来源。
 *
 * <h3>三个约定（实现方必须满足，否则配额与轮换语义会失真）</h3>
 * <ol>
 *   <li>{@link #update}/{@link #recordCall} 不得改变 {@code id}；{@link #revoke} 只置
 *       {@code enabled=false} + {@code revokedAt}，**不得删行**（审计要留证）。</li>
 *   <li>{@link #findByHash} 是认证主链：未命中必须返回 {@code null} 而不是抛异常——
 *       「查不到」与「存储故障」是两种语义，前者要静默回落到 yml bootstrap key。</li>
 *   <li>每用户活跃 key 数上限由 service 校验，store 不做业务裁决：store 只需如实列出全部记录。</li>
 * </ol>
 *
 * <p>参考实现的 {@code McpKeyStore} 还带「连接级权限覆盖」的重载；本仓没有连接授权模型
 * （权限串即边界），故不设该重载——**没有的能力不做成空实现**，否则宿主会以为它生效了。
 */
public interface McpKeyStore {

    /** 全量记录（含已撤销的——面板要能看见撤销痕迹）。 */
    List<McpKeyRecord> list();

    /** 按主键取；未命中返回 null。 */
    McpKeyRecord findById(String id);

    /** 按 {@code SHA-256(明文)} 取；未命中返回 null（认证主链，见类注释约定 2）。 */
    McpKeyRecord findByHash(String keyHash);

    /** 新建（id 已由 service 生成）。返回落盘后的记录。 */
    McpKeyRecord create(McpKeyRecord record);

    /** 原地更新（保留 id 与哈希，语义见 PUT 契约）。返回更新后的记录。 */
    McpKeyRecord update(McpKeyRecord record);

    /** 撤销：置 enabled=false + revokedAt。返回撤销后的记录；未命中返回 null。 */
    McpKeyRecord revoke(String id, long revokedAt);

    /** 落一次调用的计量（计数 / 日账 / 工具账 / 最近调用预览）。 */
    void recordCall(McpKeyRecord record);
}

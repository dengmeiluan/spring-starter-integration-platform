package io.github.dengmeiluan.infra.spi;

/** 短时 KV 缓存适配点（当前唯一用途：导出确认 token，TTL 60s，读即删）。 */
public interface InfrastructureCache {
    void set(String key, String value, long ttlSeconds);
    /** 读即删；不存在或已过期返回 null。 */
    String getAndDelete(String key);

    /**
     * **非破坏读**（2026-11-23 v3.5）：存在返回存活值，不存在/已过期返回 null，**不删除**。
     *
     * <p>为什么必须有：MCP 异步续传的 `tasks/get` 要支持**重复轮询**——客户端每 500ms
     * 问一次「好了吗」，若沿用 `getAndDelete`，第一次轮询就把状态删掉，第二次直接 NOT_FOUND，
     * 用户会看到「任务凭空消失」。这是与「一次性确认 token」完全相反的读取语义。
     *
     * <p>向后兼容：以 default 方法加入，**既有实现（含宿主自定义）零改动即可编译**。
     * 默认实现返回 null 表示「本实现不支持非破坏读」——调用方据此降级为进程内语义，
     * 而不是静默给错答案（见 {@code McpTaskStore}）。
     */
    default String get(String key) {
        return null;
    }
}

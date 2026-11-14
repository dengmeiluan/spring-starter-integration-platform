package io.github.dengmeiluan.infra.spi;

/** 审计落库适配点。starter 内 HTTP/WS 写操作显式调用；成功失败都记录。 */
public interface InfrastructureAuditLogger {
    /** @param event 审计事件（不可变值对象）：method 为 HTTP 方法或 "WS" 或 "INTERNAL"，
     * url 为请求路径或 "/ws/infrastructure#<ACTION>"；resource 为 SAFE-12 合规摘要。 */
    void audit(InfraAuditEvent event);
}

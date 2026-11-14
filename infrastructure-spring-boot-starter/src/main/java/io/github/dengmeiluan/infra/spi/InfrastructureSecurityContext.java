package io.github.dengmeiluan.infra.spi;

/** 宿主安全设施适配点。宿主必须提供实现，否则启动失败（InfrastructureSpiGuard）。 */
public interface InfrastructureSecurityContext {
    /** HTTP 链路：从宿主安全上下文取当前用户；未登录返回 null。 */
    InfraUser currentUser();
    /** WS 链路：校验 token 合法性（含黑名单/在线会话），有效返回用户，无效返回 null。
     *  调用频次（F1 per-message 重认证）：WS 握手一次 + 每条 INFRA_CONNECTION_REQUEST
     *  消息一次——连接存活期内令牌吊销/权限调整对下一条消息即时生效。宿主实现应使其
     *  廉价：JWT 本地解析 + 缓存化黑名单查询，避免每条消息产生全库往返。 */
    InfraUser authenticateToken(String token);
}

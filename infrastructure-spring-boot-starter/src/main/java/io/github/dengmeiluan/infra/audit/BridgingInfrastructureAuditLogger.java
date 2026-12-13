package io.github.dengmeiluan.infra.audit;

import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Supplier;

/**
 * 透明桥接装饰器：包住任意 {@link InfrastructureAuditLogger} Bean（含宿主
 * {@code QuoteHubInfrastructureAuditLogger} 与默认 {@link NoOpInfrastructureAuditLogger}），
 * 让既有全部 UI / REST / WS / INTERNAL {@code auditLogger.audit(...)} 写操作自动双路进入
 * {@link InfraSecurityAuditService}，同时原样透传给底层宿主审计实现。
 *
 * <p>两条防重 / 防循环约束：
 * <ol>
 *   <li>当 {@link InfraSecurityAuditService#isMirroringToHost()} 为 true 时，说明正在把 MCP
 *       关键事件镜像回宿主 {@code sys_audit_log}，本桥接器只透传底层宿主、绝不再次写入统一账本；</li>
 *   <li>当 {@code McpCallAuditRecorder} 已挂载到 {@link InfraSecurityAuditService} 时，跳过
 *       {@code McpAccessService#audit} 发出的通用 {@code tool.action} 行（该调用已由
 *       {@code recordFromMcpCall} 带完整 {@code argsDigest / ip / durationMs / keyId} 落盘），
 *       避免一次 MCP 调用在统一账本里出现两条重复行；专门的 {@code DBX_PRODUCTION_EXPORT}
 *       等安全决策事件仍照常收录。</li>
 * </ol>
 */
public class BridgingInfrastructureAuditLogger implements InfrastructureAuditLogger {

    private static final Logger log = LoggerFactory.getLogger(BridgingInfrastructureAuditLogger.class);

    private final InfrastructureAuditLogger delegate;
    private final Supplier<InfraSecurityAuditService> auditServiceSupplier;

    public BridgingInfrastructureAuditLogger(InfrastructureAuditLogger delegate,
                                             Supplier<InfraSecurityAuditService> auditServiceSupplier) {
        this.delegate = delegate;
        this.auditServiceSupplier = auditServiceSupplier;
    }

    public InfrastructureAuditLogger getDelegate() {
        return delegate;
    }

    @Override
    public void audit(InfraAuditEvent event) {
        bridgeAndDelegate(delegate, auditServiceSupplier, event);
    }

    static void bridgeAndDelegate(InfrastructureAuditLogger delegate,
                                  Supplier<InfraSecurityAuditService> auditServiceSupplier,
                                  InfraAuditEvent event) {
        if (delegate != null) {
            delegate.audit(event);
        }
        if (event == null || InfraSecurityAuditService.isMirroringToHost() || auditServiceSupplier == null) {
            return;
        }
        try {
            InfraSecurityAuditService service = auditServiceSupplier.get();
            if (service == null) {
                return;
            }
            if (service.isMcpRecorderAttached() && isGenericMcpAccessServiceEvent(event)) {
                return;
            }
            service.recordFromInfraEvent(event);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 桥接安全审计写入失败（不影响宿主审计与业务流）：{}", ex.getMessage());
        }
    }

    /**
     * 识别 {@code McpAccessService#audit} 产出的通用调用行（{@code module="infrastructure-mcp"} +
     * {@code method="MCP"} + {@code url="/mcp#<tool>.<action>"} + {@code action="<tool>.<action>"}），
     * 区别于 {@code DBX_PRODUCTION_EXPORT} 等专门安全决策事件。
     */
    static boolean isGenericMcpAccessServiceEvent(InfraAuditEvent event) {
        return "infrastructure-mcp".equals(event.getModule())
                && "MCP".equals(event.getMethod())
                && event.getUrl() != null && event.getUrl().startsWith("/mcp#")
                && event.getAction() != null && event.getAction().indexOf('.') > 0;
    }

    /**
     * 专用于包装 {@link NoOpInfrastructureAuditLogger} 的子类桥接器：保持
     * {@code bean instanceof NoOpInfrastructureAuditLogger} 恒成立（兼容
     * {@code AuditDefaultsTests} 契约），同时照常将全部事件桥接进入统一安全审计账本。
     */
    public static final class BridgingNoOp extends NoOpInfrastructureAuditLogger {

        private final NoOpInfrastructureAuditLogger delegate;
        private final Supplier<InfraSecurityAuditService> auditServiceSupplier;

        public BridgingNoOp(NoOpInfrastructureAuditLogger delegate,
                            Supplier<InfraSecurityAuditService> auditServiceSupplier) {
            this.delegate = delegate;
            this.auditServiceSupplier = auditServiceSupplier;
        }

        public NoOpInfrastructureAuditLogger getDelegate() {
            return delegate;
        }

        @Override
        public void audit(InfraAuditEvent event) {
            bridgeAndDelegate(delegate, auditServiceSupplier, event);
        }
    }
}

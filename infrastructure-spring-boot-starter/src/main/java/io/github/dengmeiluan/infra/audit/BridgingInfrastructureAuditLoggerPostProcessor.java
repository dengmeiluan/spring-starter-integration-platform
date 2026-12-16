package io.github.dengmeiluan.infra.audit;

import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;

/**
 * Spring {@link BeanPostProcessor}：自动包装容器内的 {@link InfrastructureAuditLogger} Bean，
 * 零改动接入全部既有 UI / REST / WS / ConfigCenter / DBX / MCP Key 审计事件。
 *
 * <p>刻意仅持有 {@link BeanFactory} 并懒查 {@link InfraSecurityAuditService}，避免在 BPP 初始化期
 * 提前触发 {@code DataSource} 或属性 Bean 的过早实例化。</p>
 */
public class BridgingInfrastructureAuditLoggerPostProcessor implements BeanPostProcessor {

    private final BeanFactory beanFactory;

    public BridgingInfrastructureAuditLoggerPostProcessor(BeanFactory beanFactory) {
        this.beanFactory = beanFactory;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        if (!(bean instanceof InfrastructureAuditLogger)) {
            return bean;
        }
        if (bean instanceof BridgingInfrastructureAuditLogger
                || bean instanceof BridgingInfrastructureAuditLogger.BridgingNoOp) {
            return bean;
        }
        java.util.function.Supplier<InfraSecurityAuditService> serviceSupplier = () -> {
            try {
                return beanFactory.getBeanProvider(InfraSecurityAuditService.class).getIfAvailable();
            } catch (RuntimeException ex) {
                return null;
            }
        };
        if (bean instanceof NoOpInfrastructureAuditLogger) {
            return new BridgingInfrastructureAuditLogger.BridgingNoOp(
                    (NoOpInfrastructureAuditLogger) bean, serviceSupplier);
        }
        return new BridgingInfrastructureAuditLogger((InfrastructureAuditLogger) bean, serviceSupplier);
    }
}

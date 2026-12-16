package io.github.dengmeiluan.infra.spi;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 默认空实现：宿主未装配审计适配点时丢弃审计事件，不阻断写操作。
 *  丢弃不静默（F2）：默认注册分支启动期打 WARN（InfrastructureAutoConfiguration），
 *  每条被丢弃事件留 DEBUG 痕迹（event.toString() 全字段摘要，resource 已是
 *  SAFE-12 摘要，无敏感字段顾虑）。 */
public class NoOpInfrastructureAuditLogger implements InfrastructureAuditLogger {

    private static final Logger log =
            LoggerFactory.getLogger(NoOpInfrastructureAuditLogger.class);

    @Override
    public void audit(InfraAuditEvent event) {
        log.debug("[Infrastructure] 审计事件被丢弃（宿主未提供 InfrastructureAuditLogger 实现）：{}", event);
    }
}

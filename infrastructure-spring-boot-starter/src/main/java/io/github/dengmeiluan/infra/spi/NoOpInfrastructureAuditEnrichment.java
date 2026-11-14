package io.github.dengmeiluan.infra.spi;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 默认空实现：宿主未装配审计增强通道时丢弃 enrich 字段，HTTP AOP 审计行仅缺增强字段，不阻断。
 *  丢弃不静默（F2）：默认注册分支启动期打 WARN（InfrastructureAutoConfiguration），
 *  每次丢弃留 DEBUG 痕迹。 */
public class NoOpInfrastructureAuditEnrichment implements InfrastructureAuditEnrichment {

    private static final Logger log =
            LoggerFactory.getLogger(NoOpInfrastructureAuditEnrichment.class);

    @Override
    public void setResource(String resource) {
        log.debug("[Infrastructure] 审计增强字段被丢弃（宿主未提供 InfrastructureAuditEnrichment 实现）：resource={}", resource);
    }

    @Override
    public void setOutcomeCounts(int candidateCount, int successCount, int failureCount, int timeoutCount) {
        log.debug("[Infrastructure] 审计增强字段被丢弃（宿主未提供 InfrastructureAuditEnrichment 实现）：candidateCount={}, successCount={}, failureCount={}, timeoutCount={}",
                candidateCount, successCount, failureCount, timeoutCount);
    }

    @Override
    public void setErrorCode(String errorCode) {
        log.debug("[Infrastructure] 审计增强字段被丢弃（宿主未提供 InfrastructureAuditEnrichment 实现）：errorCode={}", errorCode);
    }
}

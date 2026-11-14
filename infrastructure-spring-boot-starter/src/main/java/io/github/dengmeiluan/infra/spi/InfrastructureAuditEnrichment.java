package io.github.dengmeiluan.infra.spi;

/** 请求作用域审计增强通道：starter 写操作把 resource 摘要/结果计数 enrich 到宿主 HTTP AOP 审计行。
 *  宿主 adapter 桥接宿主 request-scoped 审计上下文（quotehub: AuditContext，含秘钥关键词防护）。
 *  默认 no-op：宿主不实现时 HTTP AOP 行仅缺 enrich 字段，不阻断。 */
public interface InfrastructureAuditEnrichment {
    void setResource(String resource);
    void setOutcomeCounts(int candidateCount, int successCount, int failureCount, int timeoutCount);
    /** 写宿主审计上下文的 errorCode 字段（F3：宿主 GlobalExceptionHandler 的
     *  AuditContext.setErrorCode 喂码点经本通道续接；与
     *  InfrastructureErrorCodeExtractorImpl 分工不同而非映射一致——extractor 供宿主
     *  审计切面兜底提取、对 BizException 返回 null，本通道由异常处理点直写、
     *  BizException 喂其 message）。识别不了的异常传 null 或不调用；
     *  宿主 adapter 桥接到宿主审计上下文。 */
    void setErrorCode(String errorCode);
}

package io.github.dengmeiluan.infra.spi;

/** 宿主审计切面记录 errorCode 的提取钩子；默认实现随后续审计切面迁移任务（Task 3）提供。 */
public interface InfraErrorCodeExtractor {
    /** 能识别返回错误码字符串（如 SCOPE_FORBIDDEN），否则 null。 */
    String extractErrorCode(Throwable t);
}

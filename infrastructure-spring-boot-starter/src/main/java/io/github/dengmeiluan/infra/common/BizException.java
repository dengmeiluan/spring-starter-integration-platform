package io.github.dengmeiluan.infra.common;

/** 与 quotehub com.quotehub.admin.common.BizException 契约一致（逐字迁移，仅改 package）。 */
public class BizException extends RuntimeException {

    public BizException(String message) {
        super(message);
    }
}

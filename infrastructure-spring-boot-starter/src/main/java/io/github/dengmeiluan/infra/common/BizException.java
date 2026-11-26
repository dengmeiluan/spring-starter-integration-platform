package io.github.dengmeiluan.infra.common;

/** 与 quotehub com.quotehub.admin.common.BizException 契约一致（逐字迁移，仅改 package）。 */
public class BizException extends RuntimeException {

    public BizException(String message) {
        super(message);
    }

    /**
     * 2026-11-26：保留底层 cause——装配层要沿异常链识别「数据面故障」并决定是否走
     * 快照兜底；把 cause 丢在 catch 里会让上层只能看到业务文案，兜底永远不触发。
     */
    public BizException(String message, Throwable cause) {
        super(message, cause);
    }
}

package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 异常上下文（2026-11-28）：同一错误码在不同场景需要说清「为什么」。
 *
 * <p>动机：线上 `/refresh` 对未登记来源回 {@code SOURCE_DISABLED}，用户无法区分
 * 「该 provider/product 从未登记」与「来源存在但被禁用」——两者处置完全不同。
 * 加 detail 后 message 可读，但 {@code errorCode} 不变（前端仍按码判据）。
 */
class InfrastructureCatalogExceptionDetailTest {

    @Test
    void detailIsAppendedToMessageButCodeUnchanged() {
        InfrastructureCatalogException exception = new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                "未找到可刷新的来源（provider=ALIYUN, product=ROCKETMQ）");

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, exception.getErrorCode(),
                "码不能因上下文变化——前端判据按码走");
        assertTrue(exception.getMessage().startsWith(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED.getSafeMessage()),
                "固定文案必须在最前，便于既有日志检索");
        assertTrue(exception.getMessage().contains("provider=ALIYUN"),
                "上下文必须可读，用户才能判断是没登记还是被禁用");
    }

    @Test
    void blankDetailKeepsLegacyMessage() {
        String legacy = InfrastructureCatalogErrorCode.SOURCE_DISABLED.getSafeMessage();
        assertEquals(legacy, new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_DISABLED, null).getMessage());
        assertEquals(legacy, new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_DISABLED, "  ").getMessage());
    }

    @Test
    void nullCodeFallsBackToInternalError() {
        InfrastructureCatalogException exception = new InfrastructureCatalogException(null, "x");
        assertEquals(InfrastructureCatalogErrorCode.INTERNAL_ERROR, exception.getErrorCode());
        assertFalse(exception.getMessage().trim().isEmpty());
    }
}

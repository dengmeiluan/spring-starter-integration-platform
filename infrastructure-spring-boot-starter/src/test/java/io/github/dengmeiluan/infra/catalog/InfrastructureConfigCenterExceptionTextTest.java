package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-21 波10 R182：配置域异常的 message 收口（对照 catalog 面 getSafeMessage 先例）。
 *
 * <p>此前双参构造把 cause 原文拼进 message（{@code code + ": " + cause.getMessage()}）——
 * Nacos SDK 原文常带 serverAddr/user 坐标，异常一旦透到 MCP/REST 出参就是内部坐标泄漏。
 * 收口后：message 只含稳定码（任何出口直接展示都安全）；cause 完整保留在异常链上
 * （服务端日志打堆栈即可对账，不靠 message）；{@link #getSafeMessage} 提供「固定文案」
 * 出口（码即文案，与 InfrastructureCatalogErrorCode.getSafeMessage 同一消费形态）。</p>
 */
class InfrastructureConfigCenterExceptionTextTest {

    private static final String NACOS_RAW =
            "ErrCode:403, ErrMsg:user not found, serverAddr:11.163.16.24:8848, userName:nacos";

    @Test
    void twoArgConstructorMessageCarriesOnlyTheStableCode() {
        InfrastructureConfigCenterException ex = new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT,
                new RuntimeException(NACOS_RAW));
        assertEquals("DATA_PLANE_TIMEOUT", ex.getMessage(),
                "message 只含稳定码——Nacos SDK 原文不得拼进（出口透 message 即泄漏坐标）");
        assertFalse(ex.getMessage().contains("serverAddr"), "serverAddr 坐标不得出现");
        assertFalse(ex.getMessage().contains("userName"), "userName 坐标不得出现");
    }

    @Test
    void causeIsPreservedOnTheExceptionChainForServerSideLogs() {
        RuntimeException cause = new RuntimeException(NACOS_RAW);
        InfrastructureConfigCenterException ex = new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.PUBLISH_REJECTED, cause);
        assertSame(cause, ex.getCause(),
                "cause 保留在异常链上——服务端日志打一次堆栈就能对账原文，不靠 message");
    }

    @Test
    void nullCauseStillYieldsCodeOnlyMessage() {
        InfrastructureConfigCenterException ex = new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND, null);
        assertEquals("CONFIG_NOT_FOUND", ex.getMessage(), "null cause 不产生残缺拼接");
    }

    @Test
    void safeMessageIsTheStableCodeForDisplayAtAnyExit() {
        InfrastructureConfigCenterException ex = new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.NAMESPACE_NOT_VISIBLE,
                new RuntimeException(NACOS_RAW));
        assertEquals("NAMESPACE_NOT_VISIBLE", ex.getSafeMessage(),
                "getSafeMessage=固定文案（码即文案），与 catalog 面 getSafeMessage 同消费形态");
        assertTrue(ex.getCode().equals(ex.getSafeMessage()), "与 getCode 单一事实源一致");
    }
}

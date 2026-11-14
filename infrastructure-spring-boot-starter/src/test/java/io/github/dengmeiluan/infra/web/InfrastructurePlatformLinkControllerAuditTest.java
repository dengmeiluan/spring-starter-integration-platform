package io.github.dengmeiluan.infra.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 审计串消毒纪律：platformGroup 等自由文本进入 `;` 分隔审计串前
 * 必须经 safeAuditValue 替换分隔/控制字符（防审计字段注入/日志行劈裂）。
 */
class InfrastructurePlatformLinkControllerAuditTest {

    @Test
    void safeAuditValueNeutralizesDelimitersAndControlChars() {
        assertEquals("foo_status_FORGED",
                InfrastructurePlatformLinkController.safeAuditValue("foo;status=FORGED"));
        assertEquals("a_b_c_d_e",
                InfrastructurePlatformLinkController.safeAuditValue("a\rb\nc;d=e"));
        assertEquals("", InfrastructurePlatformLinkController.safeAuditValue(null));
    }

    @Test
    void safeAuditValueKeepsLegitGroupNamesReadable() {
        assertEquals("hermes", InfrastructurePlatformLinkController.safeAuditValue("hermes"));
        assertEquals("代码扫描-内网",
                InfrastructurePlatformLinkController.safeAuditValue("代码扫描-内网"));
    }
}

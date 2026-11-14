package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParseException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureHealthNarrativeTest {

    @Test
    void healthyVerdictNarratesNothing() {
        InfrastructureHealthNarration narration = InfrastructureHealthNarrative.narrate(
                new InfrastructureHealthVerdict(InfrastructureConnectionHealthState.HEALTHY, null, "NONE"));

        assertNull(narration.reasonText());
        assertEquals("NONE", narration.nextActionCode());
        assertNull(narration.nextActionLabel());
    }

    @Test
    void blockedCredentialVerdictCarriesPlainLanguageAndButtonLabel() {
        InfrastructureHealthNarration narration = InfrastructureHealthNarrative.narrate(
                new InfrastructureHealthVerdict(
                        InfrastructureConnectionHealthState.BLOCKED,
                        "CREDENTIAL_FIELD_MISSING",
                        "COMPLETE_CREDENTIAL"));

        assertEquals("凭据里缺 password 字段，连接串拼不出来", narration.reasonText());
        assertEquals("补全凭据", narration.nextActionLabel());
    }

    @Test
    void existingFrontendCopyIsPreservedVerbatim() {
        assertEquals("连接配置缺少必要字段，请检查来源配置结构",
                InfrastructureHealthNarrative.reasonText("REQUIRED_FIELDS_MISSING"));
        assertEquals("目标连接不可达，请检查网络与安全组",
                InfrastructureHealthNarrative.reasonText("TARGET_UNREACHABLE"));
        assertEquals("生产只读能力需要完成预检与二次确认",
                InfrastructureHealthNarrative.reasonText("PRODUCTION_READ_ONLY_APPROVAL_REQUIRED"));
    }

    @Test
    void unknownReasonCodeReturnsNullInsteadOfThrowing() {
        assertNull(InfrastructureHealthNarrative.reasonText("NO_SUCH_CODE"));
    }

    @Test
    void incompleteReadOnlyCredentialShapeNarratesTheMissingProbeNotPermissionLimit() {
        // 20260921 校准：凭据形态不完整 = 探针根本没连上，叙事必须与事实一致；
        // 真实权限失败（AUTH_PERMISSION_LIMITED）的既有文案逐字保留。
        assertEquals("只读凭据形态不完整，无法执行只读验证",
                InfrastructureHealthNarrative.reasonText("READONLY_CREDENTIAL_INCOMPLETE"));
        assertEquals("目标可连接但查询权限受限，请补充只读权限",
                InfrastructureHealthNarrative.reasonText("AUTH_PERMISSION_LIMITED"));
    }

    @Test
    void everyNextActionCodeUsedByHealthEvaluationHasALabel() {
        for (String code : new String[] {"VIEW_SOURCE_CONFIG", "COMPLETE_CREDENTIAL", "READONLY_PRECHECK", "RETRY_VERIFY", "RUN_VERIFY"}) {
            String label = InfrastructureHealthNarrative.nextActionLabel(code);
            assertNotNull(label, code);
            assertTrue(label.length() <= 6, code + " 的按钮文案应短于 6 字，实际：" + label);
        }
        assertNull(InfrastructureHealthNarrative.nextActionLabel("NONE"));
    }

    /**
     * 守卫：解析失败码经 InfrastructureConnectionHealth.evaluate() 原样透传成 healthReasonCode，
     * 白名单外的码一律被兜底成 CONFIG_VALUE_INVALID——所以白名单就是用户可见解析失败码的全集。
     * 遍历白名单本身而非硬编码抄一遍：parser 新增码时本测试自动收紧，文案漏跟进立刻失败。
     */
    @Test
    void everyParseFailureReasonCodeHasPlainLanguageText() {
        List<String> missing = new ArrayList<String>();
        for (String code : InfrastructureConnectionParseException.allowedReasonCodes()) {
            String text = InfrastructureHealthNarrative.reasonText(code);
            if (text == null || text.trim().isEmpty()) {
                missing.add(code);
            }
        }
        assertTrue(missing.isEmpty(), "以下解析失败码没有人话文案，用户会看到裸机器码：" + missing);
    }
}

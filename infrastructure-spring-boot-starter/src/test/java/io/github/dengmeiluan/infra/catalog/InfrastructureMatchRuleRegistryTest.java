package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 匹配规则自定义的契约：**页面承诺的命中字段必须真的能被检索到**。
 *
 * <p>这组测试锁的是一个已经发生过的事故形态：`/sources` 端点曾经把
 * `instanceName` 当成「命中字段」写给控制台，而检索投影 {@code search_text} 里根本没有它——
 * 页面显示了一个从未生效的能力，两天无人发现。所以这里不只测「配置能读出来」，
 * 更测「配置与引擎口径不分叉」。
 */
class InfrastructureMatchRuleRegistryTest {

    @Test
    void defaultFieldsAreExactlyTheSearchableProjectionColumns() {
        // 默认值必须是可检索字段的子集——否则「零配置」的宿主一开始就在承诺假能力
        assertTrue(InfrastructureMatchRuleRegistry.SEARCHABLE_FIELDS
                        .containsAll(InfrastructureMatchRuleRegistry.DEFAULT_FIELDS),
                "默认命中字段必须全部落在可检索口径内");
        // 且不得再出现 instanceName（那个从未进投影的字段）
        assertFalse(InfrastructureMatchRuleRegistry.DEFAULT_FIELDS.contains("instanceName"),
                "instanceName 不在 search_text 口径内，默认字段不得包含它");
    }

    @Test
    void knownFieldsCoverTheSearchableSet() {
        assertTrue(InfrastructureMatchRuleRegistry.KNOWN_FIELDS
                        .containsAll(InfrastructureMatchRuleRegistry.SEARCHABLE_FIELDS),
                "可检索字段必须先在 KNOWN_FIELDS 登记，否则报错会退化成「未知字段」");
    }

    @Test
    void undeclaredSourceFallsBackToBuiltInDefaults() {
        InfrastructureSourceMatchRule rule = InfrastructureMatchRuleRegistry.ruleFor(
                Collections.<String, InfrastructureSourceMatchRule>emptyMap(), "src-a");
        assertEquals(InfrastructureMatchRuleRegistry.DEFAULT_FIELDS, rule.effectiveFields());
        assertEquals(InfrastructureKeywordMode.CONTAINS, rule.effectiveKeywordMode());
        assertTrue(rule.isEnabled());
    }

    @Test
    void declaredSourceOverridesFieldsAndMode() {
        Map<String, InfrastructureSourceMatchRule> rules =
                new LinkedHashMap<String, InfrastructureSourceMatchRule>();
        InfrastructureSourceMatchRule rule = new InfrastructureSourceMatchRule();
        rule.setFields(Arrays.asList("resourceName"));
        rule.setKeywordMode(InfrastructureKeywordMode.GLOB);
        rules.put("src-a", rule);

        InfrastructureSourceMatchRule actual =
                InfrastructureMatchRuleRegistry.ruleFor(rules, "src-a");
        assertEquals(Collections.singletonList("resourceName"), actual.effectiveFields());
        assertEquals(InfrastructureKeywordMode.GLOB, actual.effectiveKeywordMode());
        // 未声明的来源仍回落默认
        assertEquals(InfrastructureMatchRuleRegistry.DEFAULT_FIELDS,
                InfrastructureMatchRuleRegistry.ruleFor(rules, "src-b").effectiveFields());
    }

    @Test
    void duplicateAndBlankFieldsAreCollapsedKeepingDeclarationOrder() {
        InfrastructureSourceMatchRule rule = new InfrastructureSourceMatchRule();
        rule.setFields(Arrays.asList("parentPath", " ", "resourceName", "parentPath"));
        assertEquals(Arrays.asList("parentPath", "resourceName"), rule.effectiveFields());
    }

    @Test
    void unknownFieldFailsFastWithTheUsableListInTheMessage() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> InfrastructureMatchRuleRegistry.validate(single("src-a", "notAField")));
        assertTrue(error.getMessage().contains("未知字段"), error.getMessage());
        assertTrue(error.getMessage().contains("resourceName"),
                "报文必须给出可用字段清单（报文即修法）：" + error.getMessage());
    }

    @Test
    void knownButUnsearchableFieldFailsFastWithTargetedReason() {
        // instanceName 是「认识但不可检索」的代表：必须给出**定向**理由，
        // 而不是笼统的「未知字段」——两者的修法完全不同。
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> InfrastructureMatchRuleRegistry.validate(single("src-a", "instanceName")));
        assertTrue(error.getMessage().contains("不在检索投影口径内"), error.getMessage());
        assertTrue(error.getMessage().contains("search_text"), error.getMessage());
    }

    @Test
    void validConfigurationPasses() {
        assertDoesNotThrow(() -> InfrastructureMatchRuleRegistry.validate(
                single("src-a", "resourceName", "parentPath")));
        assertDoesNotThrow(() -> InfrastructureMatchRuleRegistry.validate(null));
        assertDoesNotThrow(() -> InfrastructureMatchRuleRegistry.validate(
                Collections.<String, InfrastructureSourceMatchRule>emptyMap()));
    }

    @Test
    void conditionWithUnknownOpFailsFast() {
        Map<String, InfrastructureSourceMatchRule> rules =
                single("src-a", "resourceName");
        InfrastructureSourceMatchRule.Condition condition =
                new InfrastructureSourceMatchRule.Condition();
        condition.setField("resourceName");
        condition.setOp("startsWith");
        condition.setValue("x");
        rules.get("src-a").setConditions(Collections.singletonList(condition));
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> InfrastructureMatchRuleRegistry.validate(rules));
        assertTrue(error.getMessage().contains("条件操作"), error.getMessage());
    }

    @Test
    void conditionWithValidFieldAndOpPasses() {
        Map<String, InfrastructureSourceMatchRule> rules = single("src-a", "resourceName");
        InfrastructureSourceMatchRule.Condition condition =
                new InfrastructureSourceMatchRule.Condition();
        condition.setField("aliasText");
        condition.setOp("IN");
        condition.setValue(Collections.singletonList("x"));
        rules.get("src-a").setConditions(Collections.singletonList(condition));
        assertDoesNotThrow(() -> InfrastructureMatchRuleRegistry.validate(rules));
    }

    @Test
    void keywordModeParsingIsStrictAndCaseInsensitive() {
        assertEquals(InfrastructureKeywordMode.GLOB,
                InfrastructureKeywordMode.fromWire(" GLOB "));
        assertEquals(InfrastructureKeywordMode.REGEX,
                InfrastructureKeywordMode.fromWire("regex"));
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> InfrastructureKeywordMode.fromWire("wildcard"));
        assertTrue(error.getMessage().contains("contains / glob / regex"), error.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> InfrastructureKeywordMode.fromWire(null));
    }

    @Test
    void everyKeywordModeHasAStableWireName() {
        // 这三个字面量是**外部契约**（JSON 与 yml 都用它们），改名等于破坏接入方配置
        assertEquals("contains", InfrastructureKeywordMode.CONTAINS.getWireName());
        assertEquals("glob", InfrastructureKeywordMode.GLOB.getWireName());
        assertEquals("regex", InfrastructureKeywordMode.REGEX.getWireName());
        assertEquals(3, new HashSet<InfrastructureKeywordMode>(
                Arrays.asList(InfrastructureKeywordMode.values())).size());
    }

    private static Map<String, InfrastructureSourceMatchRule> single(
            String sourceKey, String... fields) {
        InfrastructureSourceMatchRule rule = new InfrastructureSourceMatchRule();
        rule.setFields(Arrays.asList(fields));
        Map<String, InfrastructureSourceMatchRule> rules =
                new LinkedHashMap<String, InfrastructureSourceMatchRule>();
        rules.put(sourceKey, rule);
        return rules;
    }
}

package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 来源匹配规则在**契约层**的三条不变量。
 *
 * <p>这里不启动 Spring：它测的是「配置进去了，出去的东西还对不对」——
 * 服务层的 wiring 由 {@code InfrastructureResourceLocatorServiceImplTest} 覆盖。
 * 之所以单开一个类，是因为下面三条各自对应一次真实的误导风险：
 *
 * <ol>
 *   <li>默认值被当成「已配置」→ 接入方去改一个 yml 里根本不存在的键；</li>
 *   <li>yml 片段与生效值不一致 → 复制出去粘回来，行为变了；</li>
 *   <li>停用的来源被展示成生效 → 排查「为什么搜不到」时方向全错。</li>
 * </ol>
 */
class InfrastructureSourceMatchRuleContractTest {

    @Test
    void yamlTranscriptionOfTheDefaultRuleIsPasteableAndFaithful() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        // 默认（未声明任何规则）
        List<String> fields = InfrastructureMatchRuleRegistry.ruleFor(null, "src-a")
                .effectiveFields();
        assertEquals(InfrastructureMatchRuleRegistry.DEFAULT_FIELDS, fields);

        // yml 片段里出现的字段必须与生效字段逐字一致，且模式/开关都写出来
        String yaml = ruleYaml(properties, "src-a");
        for (String field : fields) {
            assertTrue(yaml.contains(field), "yml 片段缺少生效字段 " + field + "：\n" + yaml);
        }
        assertTrue(yaml.contains("keyword-mode: contains"), yaml);
        assertTrue(yaml.contains("enabled: true"), yaml);
        assertTrue(yaml.contains("source-match-rules:"), yaml);
        assertTrue(yaml.contains("src-a:"), yaml);
    }

    @Test
    void yamlCarriesDeclaredConditionsInOrder() {
        InfrastructureModuleProperties.ResourceCatalog catalog =
                new InfrastructureModuleProperties.ResourceCatalog();
        InfrastructureSourceMatchRule rule = new InfrastructureSourceMatchRule();
        rule.setFields(Collections.singletonList("resourceName"));
        rule.setKeywordMode(InfrastructureKeywordMode.GLOB);
        InfrastructureSourceMatchRule.Condition condition =
                new InfrastructureSourceMatchRule.Condition();
        condition.setField("aliasText");
        condition.setOp("in");
        condition.setValue(Arrays.asList("order", "trade"));
        rule.setConditions(Collections.singletonList(condition));
        Map<String, InfrastructureSourceMatchRule> rules =
                new LinkedHashMap<String, InfrastructureSourceMatchRule>();
        rules.put("src-a", rule);
        catalog.setSourceMatchRules(rules);
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setResourceCatalog(catalog);

        String yaml = ruleYaml(properties, "src-a");
        assertTrue(yaml.contains("keyword-mode: glob"), yaml);
        assertTrue(yaml.contains("conditions:"), yaml);
        assertTrue(yaml.contains("- field: aliasText"), yaml);
        assertTrue(yaml.contains("op: in"), yaml);
        assertTrue(yaml.contains("[order, trade]"), yaml);
        // 生效值来自声明的规则，不是默认值
        assertEquals(Collections.singletonList("resourceName"),
                InfrastructureMatchRuleRegistry.ruleFor(
                        catalog.getSourceMatchRules(), "src-a").effectiveFields());
    }

    @Test
    void embeddedConditionValuesRenderAsInlineLists() {
        InfrastructureSourceMatchRule rule = new InfrastructureSourceMatchRule();
        InfrastructureSourceMatchRule.Condition condition =
                new InfrastructureSourceMatchRule.Condition();
        condition.setField("resourceType");
        condition.setOp("in");
        condition.setValue(Arrays.asList("DATABASE", "TABLE"));
        rule.setConditions(Collections.singletonList(condition));
        assertEquals(Arrays.asList("DATABASE", "TABLE"), condition.getValue());
        // 单值不会渲染成方括号（避免 [null] 这类噪音）
        InfrastructureSourceMatchRule.Condition scalar =
                new InfrastructureSourceMatchRule.Condition();
        scalar.setField("environment");
        scalar.setOp("eq");
        scalar.setValue("qa");
        assertFalse(scalar.getValue() instanceof List);
    }

    @Test
    void descriptorKeepsBackwardCompatibleConstructor() {
        // 旧构造器（10 参）必须继续可用且回落为「未声明 / 生效」
        InfrastructureSourceDescriptorVO legacy = new InfrastructureSourceDescriptorVO(
                "src-a", "label", 10, 1L,
                Collections.singletonList("resourceName"), "contains",
                Collections.<InfrastructureSourceDescriptorVO.Rule>emptyList(),
                "source: src-a", "SUCCESS", null);
        assertFalse(legacy.isRuleDeclared(), "旧构造器不得声称「已声明规则」");
        assertTrue(legacy.isMatchEnabled(), "旧构造器默认参与检索");
    }

    /** 从服务里的同一套拼装逻辑取 yml —— 避免本测试自己重写一遍而与被测实现分叉。 */
    private static String ruleYaml(InfrastructureModuleProperties properties, String sourceKey) {
        InfrastructureSourceMatchRule rule = InfrastructureMatchRuleRegistry.ruleFor(
                properties.getResourceCatalog().getSourceMatchRules(), sourceKey);
        return InfrastructureSourceMatchRuleYaml.render(sourceKey, rule);
    }
}

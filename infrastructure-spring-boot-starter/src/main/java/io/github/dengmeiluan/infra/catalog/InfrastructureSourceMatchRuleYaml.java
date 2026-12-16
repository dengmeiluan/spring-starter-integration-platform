package io.github.dengmeiluan.infra.catalog;

import java.util.List;

/**
 * 把「生效的匹配规则」渲染成可直接粘贴的 yml 片段。
 *
 * <p>抽成独立类的原因很实际：这段拼装被**两个消费者**同时依赖——接口下发
 * （`InfrastructureSourceDescriptorVO#matchRuleYaml`）与测试断言。如果测试自己再写一遍格式化，
 * 两边就一定会分叉，而分叉的表现是「页面复制出去能跑、测试仍然绿」。单一实现才守得住。
 *
 * <p>输出刻意是**完整前缀**（{@code infrastructure.resource-catalog.source-match-rules.*}），
 * 不是裸的一条规则：接入方拿到的应该是一段能直接落到 {@code application.yml} 的文字。
 */
public final class InfrastructureSourceMatchRuleYaml {

    private InfrastructureSourceMatchRuleYaml() {
    }

    /** 渲染某个来源的匹配规则。 */
    public static String render(String sourceKey, InfrastructureSourceMatchRule rule) {
        InfrastructureSourceMatchRule effective = rule == null
                ? new InfrastructureSourceMatchRule() : rule;
        StringBuilder text = new StringBuilder();
        text.append("infrastructure:\n");
        text.append("  resource-catalog:\n");
        text.append("    source-match-rules:\n");
        text.append("      ").append(sourceKey == null || sourceKey.isEmpty()
                ? "<source_key>" : sourceKey).append(":\n");
        text.append("        fields: [")
                .append(String.join(", ", effective.effectiveFields()))
                .append("]\n");
        text.append("        keyword-mode: ")
                .append(effective.effectiveKeywordMode().getWireName()).append('\n');
        text.append("        enabled: ").append(effective.isEnabled()).append('\n');
        List<InfrastructureSourceMatchRule.Condition> conditions = effective.getConditions();
        if (conditions != null && !conditions.isEmpty()) {
            text.append("        conditions:\n");
            for (InfrastructureSourceMatchRule.Condition condition : conditions) {
                if (condition == null) {
                    continue;
                }
                text.append("          - field: ").append(condition.getField()).append('\n');
                text.append("            op: ").append(condition.getOp()).append('\n');
                text.append("            value: ").append(renderValue(condition.getValue()))
                        .append('\n');
            }
        }
        return text.toString().trim();
    }

    /**
     * 值的渲染：List 用内联数组（{@code [a, b]}），标量原样。
     *
     * <p>null 渲染成空串而不是字面量 {@code null}——后者粘进 yml 会变成字符串 "null"，
     * 那比缺值更难排查。
     */
    static String renderValue(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof List) {
            StringBuilder rendered = new StringBuilder("[");
            boolean first = true;
            for (Object item : (List<?>) value) {
                if (!first) {
                    rendered.append(", ");
                }
                rendered.append(String.valueOf(item));
                first = false;
            }
            return rendered.append(']').toString();
        }
        return String.valueOf(value);
    }
}

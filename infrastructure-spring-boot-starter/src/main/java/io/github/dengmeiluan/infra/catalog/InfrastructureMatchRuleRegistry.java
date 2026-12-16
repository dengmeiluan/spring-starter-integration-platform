package io.github.dengmeiluan.infra.catalog;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 匹配规则注册表：**字段白名单 + 检索口径 + 来源规则解析**的唯一入口。
 *
 * <p>为什么需要它：匹配规则会变成 yml 配置项，而配置项里的字段名最终决定「搜得到什么」。
 * 一个拼错的字段名如果只是静默失效，代价是**搜不到东西却显示一切正常**——
 * 这类故障在生产上最难定位（用户以为没有这个资源）。所以：
 * <ol>
 *   <li>{@link #KNOWN_FIELDS}：认识的字段全集（可用字段的背书清单）；</li>
 *   <li>{@link #SEARCHABLE_FIELDS}：真正进入检索投影 {@code search_text} 的字段子集；</li>
 *   <li>配置里出现 {@code KNOWN} 之外的字段，或 {@code KNOWN} 但不在 {@code SEARCHABLE}
 *       里的字段（例如此前的 {@code instanceName}），**启动即失败**并给出可用清单。</li>
 * </ol>
 */
public final class InfrastructureMatchRuleRegistry {

    /** 内置默认命中字段：检索投影 search_text 的拼接口径（resourceName + logicalResourceName + parentPath）。 */
    public static final List<String> DEFAULT_FIELDS = Collections.unmodifiableList(
            Arrays.asList("resourceName", "logicalResourceName", "parentPath"));

    /** 认识的字段全集（未来的字段先在这里登记，再决定能不能检索）。 */
    public static final Set<String> KNOWN_FIELDS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList(
                    "resourceName", "logicalResourceName", "parentPath",
                    "displayName", "aliasText",
                    // 下面三个是「认识但不可检索」的：投影里没有它们。
                    // 保留在 KNOWN 里，是为了在启动期给出**定向**报错（「这个字段不存在于检索投影」），
                    // 而不是笼统的「未知字段」。
                    "instanceName", "namespaceId", "dataId")));

    /**
     * 真正可检索的字段：等于 {@code infra_resource_search_doc.search_text} 的拼接口径。
     *
     * <p>口径由 {@code InfraSearchDocMaintainer#buildResourceSearchText} 与
     * V5 迁移的存量回填逐字一致地维护（两处同改）。<b>改这里就必须同时改那两处</b>，
     * 否则页面承诺的命中字段与检索实际口径再次分叉——这正是 2026-11-13 修掉的那个 bug。
     */
    public static final Set<String> SEARCHABLE_FIELDS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList(
                    "resourceName", "logicalResourceName", "parentPath")));

    /** 条件里可用的比较操作（与 SQL 侧支持的方言对齐）。 */
    public static final Set<String> KNOWN_OPS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList("in", "eq", "ne", "prefix")));

    private InfrastructureMatchRuleRegistry() {
    }

    /**
     * 取某来源实际生效的规则：未声明 → 内置默认。
     *
     * @param rules      yml 里的规则表（可为 null）
     * @param sourceKey  来源键（可为 null）
     */
    public static InfrastructureSourceMatchRule ruleFor(
            Map<String, InfrastructureSourceMatchRule> rules, String sourceKey) {
        InfrastructureSourceMatchRule declared =
                rules == null || sourceKey == null ? null : rules.get(sourceKey);
        if (declared == null) {
            InfrastructureSourceMatchRule fallback = new InfrastructureSourceMatchRule();
            fallback.setFields(new java.util.ArrayList<String>(DEFAULT_FIELDS));
            fallback.setKeywordMode(InfrastructureKeywordMode.CONTAINS);
            return fallback;
        }
        return declared;
    }

    /**
     * 校验整张规则表（启动期调用）。任一规则非法即抛 {@link IllegalArgumentException}，
     * 报文里带**可用字段清单**——报文即修法。
     */
    public static void validate(Map<String, InfrastructureSourceMatchRule> rules) {
        if (rules == null || rules.isEmpty()) {
            return;
        }
        StringBuilder problems = new StringBuilder();
        for (Map.Entry<String, InfrastructureSourceMatchRule> entry : rules.entrySet()) {
            InfrastructureSourceMatchRule rule = entry.getValue();
            if (rule == null) {
                continue;
            }
            for (String field : rule.effectiveFields()) {
                if (!KNOWN_FIELDS.contains(field)) {
                    problems.append("\n  - ").append(entry.getKey()).append(": 未知字段 '")
                            .append(field).append("'，可用字段：").append(KNOWN_FIELDS);
                } else if (!SEARCHABLE_FIELDS.contains(field)) {
                    problems.append("\n  - ").append(entry.getKey()).append(": 字段 '")
                            .append(field).append("' 不在检索投影口径内（BM25 只检索 search_text），")
                            .append("当前可检索字段：").append(SEARCHABLE_FIELDS);
                }
            }
            if (rule.getConditions() != null) {
                for (InfrastructureSourceMatchRule.Condition condition : rule.getConditions()) {
                    if (condition == null) {
                        continue;
                    }
                    if (condition.getField() == null
                            || !KNOWN_FIELDS.contains(condition.getField().trim())) {
                        problems.append("\n  - ").append(entry.getKey())
                                .append(": 条件字段 '").append(condition.getField())
                                .append("' 未知，可用字段：").append(KNOWN_FIELDS);
                    }
                    if (condition.getOp() == null
                            || !KNOWN_OPS.contains(condition.getOp().trim().toLowerCase(
                            java.util.Locale.ROOT))) {
                        problems.append("\n  - ").append(entry.getKey())
                                .append(": 条件操作 '").append(condition.getOp())
                                .append("' 未知，可用操作：").append(KNOWN_OPS);
                    }
                }
            }
        }
        if (problems.length() > 0) {
            throw new IllegalArgumentException(
                    "infrastructure.resource-catalog.source-match-rules 配置非法：" + problems);
        }
    }
}

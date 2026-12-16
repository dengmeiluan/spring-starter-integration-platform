package io.github.dengmeiluan.infra.catalog;

import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 来源级关键字匹配规则（yml: {@code infrastructure.resource-catalog.source-match-rules.<source>}）。
 *
 * <p>这是「匹配规则自定义」的**唯一事实源**：控制台「接入与规则」页展示的命中字段与关键字模式，
 * 必须逐字来自这里，而不是页面上的常量。2026-11-13 之前 {@code /sources} 端点写死
 * {@code ["resourceName","logicalResourceName","parentPath","instanceName"] + contains}，
 * 其中 {@code instanceName} 根本不在检索投影的 {@code search_text} 里——
 * 等于向接入方承诺了一个从未生效的命中字段。
 *
 * <h3>唯一的引擎限制（说清比藏着好）</h3>
 * 资源检索走 pg_search BM25，关键词**只命中投影的 {@code search_text} 列**，
 * 因此：
 * <ul>
 *   <li>{@code fields} 里的字段会先校验白名单（{@link #KNOWN_FIELDS}），再校验
 *       <b>是否在 search_text 口径内</b>（{@link InfrastructureMatchRuleRegistry#SEARCHABLE_FIELDS}）。
 *       不在口径内的字段启动即失败，不静默丢弃。</li>
 *   <li>多个字段是**与**语义（全部命中才算命中），因为 BM25 只检索一列拼接文本。</li>
 *   <li>{@link InfrastructureKeywordMode#REGEX} 与 {@link InfrastructureKeywordMode#GLOB}
 *       在服务端**统一翻译成 pg_search 的正则/通配语法**（{@code pdb.regex}），
 *       不是把用户输入里的 * / ? 原样信任。见 {@link KeywordMatcher}。</li>
 * </ul>
 */
@Data
public class InfrastructureSourceMatchRule {

    /**
     * 命中字段（顺序不影响语义，按声明顺序展示）。
     *
     * <p>空 = 用内置默认四字段。**不要**用它表达「不检索」——那是 {@code enabled=false} 的事。
     */
    private List<String> fields = new ArrayList<String>();

    /** 关键字模式；null = {@link InfrastructureKeywordMode#CONTAINS}。 */
    private InfrastructureKeywordMode keywordMode;

    /** 一组固定的值命中条件（与关键词检索独立，先于关键词过滤）。 */
    private List<Condition> conditions = new ArrayList<Condition>();

    /** 为 false 时该来源不参与检索（仍在来源目录里可见，标为「已停用」）。 */
    private boolean enabled = true;

    /** 单条自定义命中条件（字段 / 比较操作 / 取值）。 */
    @Data
    public static class Condition {
        private String field;
        private String op;
        private Object value;
    }

    /** 实际生效的匹配模式（null 归一到 CONTAINS）。 */
    public InfrastructureKeywordMode effectiveKeywordMode() {
        return keywordMode == null ? InfrastructureKeywordMode.CONTAINS : keywordMode;
    }

    /** 实际生效的命中字段（空集合归一到内置默认）。 */
    public List<String> effectiveFields() {
        if (fields == null || fields.isEmpty()) {
            return InfrastructureMatchRuleRegistry.DEFAULT_FIELDS;
        }
        Set<String> deduped = new LinkedHashSet<String>();
        for (String field : fields) {
            if (field != null && !field.trim().isEmpty()) {
                deduped.add(field.trim());
            }
        }
        return new ArrayList<String>(deduped);
    }
}

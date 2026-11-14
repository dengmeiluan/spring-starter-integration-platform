package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 来源声明（控制台「接入与规则」页的数据面）。
 *
 * <p>契约由 `GET /api/infrastructure/resource-locator/sources` 下发，字段语义见
 * `docs/SPI-CONTRACT.md`：
 * <ul>
 *   <li>{@code sourceId}：来源键（opaque，扫描状态/审计/契约共用同一个值）</li>
 *   <li>{@code priority}：合并顺序，数字小的先命中；默认实现按授权来源顺序编号（10/20/…）</li>
 *   <li>{@code keywordFields} / {@code keywordMode}：关键词命中哪些字段、怎么匹配</li>
 *   <li>{@code rules}：可读的命中条件（字段 / 操作符 / 值）</li>
 *   <li>{@code contract}：去掉数据的 YAML 骨架，供接入方复制成自己的适配器起点</li>
 * </ul>
 *
 * <p>本 VO 只承载**已持久化的事实**（源注册表 + 扫描状态）；没有默认值的字段宁可为空，
 * 也不在服务端编造。
 */
@Value
public class InfrastructureSourceDescriptorVO {

    String sourceId;
    String sourceLabel;
    int priority;
    long itemCount;
    List<String> keywordFields;
    String keywordMode;
    List<Rule> rules;
    String contract;
    /** 扫描状态（SUCCESS / PARTIAL / FAILED / 未扫描为 null）——控制台用于弱化或提示。 */
    String scanStatus;
    /** 最近一次成功扫描时间（ISO-8601，未扫描为 null）。 */
    String lastSuccessAt;

    @Value
    public static class Rule {
        String field;
        String op;
        Object value;

        public Rule(String field, String op, Object value) {
            this.field = field;
            this.op = op;
            this.value = value;
        }
    }

    /**
     * 该来源**自定义了**匹配规则（yml `source-match-rules` 里有这一项）。
     *
     * <p>与控制台的关系：只有 {@code declared=true} 的规则才有「自定义」标记与 yml 键可复制；
     * {@code false} 表示展示的是内置默认值——把它当成「已配置」会让接入方去改一个不存在的键。
     */
    boolean ruleDeclared;
    /** 该来源是否参与检索（yml {@code enabled}）；{@code false} 的规则声明了但不生效。 */
    boolean matchEnabled;
    /**
     * 该来源可用的 yml 键（不含取值）：接入方照着它写配置。
     * 例：{@code infrastructure.resource-catalog.source-match-rules.<source_key>.fields}
     */
    String matchRuleKey;

    /** 匹配规则对应的 yml 片段（去数据、可直接粘贴），非生效规则的转录。 */
    String matchRuleYaml;

    public InfrastructureSourceDescriptorVO(
            String sourceId,
            String sourceLabel,
            int priority,
            long itemCount,
            List<String> keywordFields,
            String keywordMode,
            List<Rule> rules,
            String contract,
            String scanStatus,
            String lastSuccessAt) {
        this(sourceId, sourceLabel, priority, itemCount, keywordFields, keywordMode, rules,
                contract, scanStatus, lastSuccessAt, false, true, null, null);
    }

    public InfrastructureSourceDescriptorVO(
            String sourceId,
            String sourceLabel,
            int priority,
            long itemCount,
            List<String> keywordFields,
            String keywordMode,
            List<Rule> rules,
            String contract,
            String scanStatus,
            String lastSuccessAt,
            boolean ruleDeclared,
            boolean matchEnabled,
            String matchRuleKey,
            String matchRuleYaml) {
        this.sourceId = sourceId;
        this.sourceLabel = sourceLabel;
        this.priority = priority;
        this.itemCount = itemCount;
        this.keywordFields = immutableCopy(keywordFields);
        this.keywordMode = keywordMode;
        this.rules = immutableCopy(rules);
        this.contract = contract;
        this.scanStatus = scanStatus;
        this.lastSuccessAt = lastSuccessAt;
        this.ruleDeclared = ruleDeclared;
        this.matchEnabled = matchEnabled;
        this.matchRuleKey = matchRuleKey;
        this.matchRuleYaml = matchRuleYaml;
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        return Collections.unmodifiableList(new ArrayList<>(
                values == null ? Collections.emptyList() : values));
    }
}

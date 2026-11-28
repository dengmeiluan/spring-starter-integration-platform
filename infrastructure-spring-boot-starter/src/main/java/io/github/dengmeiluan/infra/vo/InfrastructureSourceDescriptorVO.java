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
    /**
     * 2026-11-21 波9 W-J2（P2）：扫描失败原因码（InfrastructureCatalogErrorCode 枚举名，
     * 来自扫描状态表的 error_code 列）——回答「这个源为什么 FAILED」。成功/未扫描为 null。
     */
    String errorCode;
    /**
     * 退避到期时间（ISO-8601，扫描状态表的 next_attempt_after）——回答「什么时候重试」。
     * null=当前不在退避期（正常调度节奏里没有「下次预计」的概念，不造倒计时假象）。
     */
    String nextAttemptAt;
    /**
     * 连续失败次数（指数退避依据；成功复位 0）——区分瞬时抖动与持续故障。
     * null=未记录（未扫描或存量行无该列值）。
     */
    Integer consecutiveFailures;
    /**
     * 2026-11-22 波14 W-J4（S4 缺口）：最近一次扫描**尝试**时间（ISO-8601，扫描状态表
     * 的 last_attempt_at）——与 {@link #lastSuccessAt} 分工：失败轮也有尝试时间。
     * 命名与详情侧 {@code InfrastructureResourceScanStateVO#lastAttemptAt} 同名同义。
     * null=未扫描（未记录，不造默认）。
     */
    String lastAttemptAt;
    /**
     * 2026-11-22 波14 W-J4（S4 缺口）：最近一轮扫描耗时毫秒（扫描状态表的
     * duration_millis）。null=未记录（未扫描或存量行无该列值）。
     */
    Long durationMillis;
    /**
     * 2026-11-22 波14 W-J4（S4 缺口）：最近一轮扫描上报的资源数（扫描状态表的
     * resource_count，命名与详情侧 {@code InfrastructureResourceScanStateVO#resourceCount}
     * 一致）。与 {@link #itemCount} 当前同源，但语义各自声明——后者是「目录条目数」的
     * 展示口径。null=未记录（未扫描），不造 0 假象。
     */
    Integer resourceCount;

    /**
     * 2026-11-28：本来源登记的实例名集合（source registry 行的 instanceName，去重）。
     *
     * <p>为什么必须有：{@code sourceLabel} 第三段是**注册别名**（{@code tencent-qa}），不是
     * Nacos 实例名；控制台按「产品 · 环境 · 实例」匹配连接时，别名永远配不上
     * {@code qa2-config-nacos}，于是 171 条可达连接被显示成「未匹配来源」——而它们的资源
     * 其实都在（连接抽屉能列出 1153/40660 条）。本字段给前端真实的匹配键。</p>
     */
    List<String> instanceNames;

    /**
     * 2026-11-28：来源的产品与环境（**结构化下发**，不要前端去拆 sourceLabel）。
     *
     * <p>生产实测：{@code sourceLabel} 用全角间隔号 {@code ·} 拼接，宿主响应头
     * {@code Content-Type: application/json} 不带 charset，浏览器按 UTF-8 解码时把
     * GBK 字节读成乱码——前端 {@code split(' · ')} 永远切不开，产品/环境全成空串，
     * 可达连接被整体判成「未匹配来源」。分隔符是展示细节，不该承担解析职责。</p>
     */
    String productType;
    String environment;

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
        this(sourceId, sourceLabel, priority, itemCount, keywordFields, keywordMode,
                rules, contract, scanStatus, lastSuccessAt, ruleDeclared, matchEnabled,
                matchRuleKey, matchRuleYaml, null, null, null);
    }

    /**
     * 2026-11-21 波9 W-J2（P2）：errorCode/nextAttemptAt/consecutiveFailures
     * 来自扫描状态表（scan_state 的 error_code/next_attempt_after/consecutive_failures），
     * 让 sources 出参能答「这个源为什么 FAILED/什么时候重试」。
     * 2026-11-22 波14 W-J4 起本形态不再是全参——lastAttemptAt/durationMillis/
     * resourceCount 三字段由此后追加的二十参构造承载，本形态出参为 null
     * （null=未填充，不是「没有记录」）。
     */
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
            String matchRuleYaml,
            String errorCode,
            String nextAttemptAt,
            Integer consecutiveFailures) {
        this(sourceId, sourceLabel, priority, itemCount, keywordFields, keywordMode,
                rules, contract, scanStatus, lastSuccessAt, ruleDeclared, matchEnabled,
                matchRuleKey, matchRuleYaml, errorCode, nextAttemptAt,
                consecutiveFailures, null, null, null);
    }

    /**
     * 2026-11-22 波14 W-J4 全参构造——lastAttemptAt/durationMillis/resourceCount
     * 来自扫描状态表（scan_state 的 last_attempt_at/duration_millis/resource_count），
     * 让 sources 出参能答「这个源上次什么时候试的/扫了多久/扫到几个」。旧构造路径
     * 三字段为 null——null=未填充，不是「没有记录」（与 errorCode 三字段同口径）。
     */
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
            String matchRuleYaml,
            String errorCode,
            String nextAttemptAt,
            Integer consecutiveFailures,
            String lastAttemptAt,
            Long durationMillis,
            Integer resourceCount) {
        this(sourceId, sourceLabel, priority, itemCount, keywordFields, keywordMode, rules,
                contract, scanStatus, lastSuccessAt, ruleDeclared, matchEnabled,
                matchRuleKey, matchRuleYaml, errorCode, nextAttemptAt, consecutiveFailures,
                lastAttemptAt, durationMillis, resourceCount, null);
    }

    /** 2026-11-28 全参（含 instanceNames）：前端按「产品 · 环境 · 实例名」匹配用。 */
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
            String matchRuleYaml,
            String errorCode,
            String nextAttemptAt,
            Integer consecutiveFailures,
            String lastAttemptAt,
            Long durationMillis,
            Integer resourceCount,
            List<String> instanceNames) {
        this(sourceId, sourceLabel, priority, itemCount, keywordFields, keywordMode, rules,
                contract, scanStatus, lastSuccessAt, ruleDeclared, matchEnabled,
                matchRuleKey, matchRuleYaml, errorCode, nextAttemptAt, consecutiveFailures,
                lastAttemptAt, durationMillis, resourceCount, instanceNames, null, null);
    }

    /** 2026-11-28 全参（含实例名集合 + 结构化产品/环境）：前端靠这三项匹配连接。 */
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
            String matchRuleYaml,
            String errorCode,
            String nextAttemptAt,
            Integer consecutiveFailures,
            String lastAttemptAt,
            Long durationMillis,
            Integer resourceCount,
            List<String> instanceNames,
            String productType,
            String environment) {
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
        this.errorCode = errorCode;
        this.nextAttemptAt = nextAttemptAt;
        this.consecutiveFailures = consecutiveFailures;
        this.lastAttemptAt = lastAttemptAt;
        this.durationMillis = durationMillis;
        this.resourceCount = resourceCount;
        this.instanceNames = immutableCopy(instanceNames);
        this.productType = productType;
        this.environment = environment;
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        return Collections.unmodifiableList(new ArrayList<>(
                values == null ? Collections.emptyList() : values));
    }
}

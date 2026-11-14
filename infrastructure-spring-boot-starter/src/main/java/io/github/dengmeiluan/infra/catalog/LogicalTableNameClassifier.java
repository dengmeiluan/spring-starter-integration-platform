package io.github.dengmeiluan.infra.catalog;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Classifies only the conservative shard suffixes supported by the catalog:
 * numeric slots use a suffix of 1 to 4 digits, while day/month patterns are
 * matched first; merging still requires at least 2 tables per base name to be
 * confirmed during scanning. 2026-09-23：新增 pg_partman 分区后缀 `_pN`/`_wN`
 * （PARTITION，仅小写，置于 NUMERIC_SLOT 之后尝试）。2026-09-24：新增
 * {@link #classifyTopicName(String)}——topic/消费组名入口，后缀规则与表侧完全
 * 同套，仅 base 校验放宽（名字合法字符含 '-'/'.'、允许数字开头）。
 */
public final class LogicalTableNameClassifier {

    private static final int MAX_TABLE_NAME_LENGTH = 256;
    private static final Pattern COMPACT_DAY =
            Pattern.compile("^(.+)_([0-9]{4})([0-9]{2})([0-9]{2})$");
    private static final Pattern SEPARATED_DAY =
            Pattern.compile("^(.+)_([0-9]{4})_([0-9]{2})_([0-9]{2})$");
    private static final Pattern COMPACT_MONTH =
            Pattern.compile("^(.+)_([0-9]{4})([0-9]{2})$");
    private static final Pattern SEPARATED_MONTH =
            Pattern.compile("^(.+)_([0-9]{4})_([0-9]{2})$");
    private static final Pattern NUMERIC_SLOT =
            Pattern.compile("^(.+)_([0-9]{1,4})$");
    /** 2026-09-23：pg_partman 分区后缀，仅收小写 p/w + 1~4 位数字（大写不收，保守）。 */
    private static final Pattern PARTITION =
            Pattern.compile("^(.+)_([pw][0-9]{1,4})$");

    public Match classify(String tableName) {
        return classify(tableName, LogicalTableNameClassifier::eligibleBase);
    }

    /**
     * topic/消费组名入口（2026-09-24）：后缀规则与日期合法性校验同
     * {@link #classify(String)}，仅 base 校验换 {@link #eligibleTopicBase}——
     * Kafka/RocketMQ 命名字符集含 '-'/'.'，且允许数字开头。是否真归族仍由
     * 扫描桶 ≥2 成员门槛把关，孤例不因放宽而误合。
     */
    public Match classifyTopicName(String name) {
        return classify(name, LogicalTableNameClassifier::eligibleTopicBase);
    }

    private Match classify(String value, Predicate<String> baseEligibility) {
        String safeName = requireSafeName(value);
        Match day = matchDay(safeName, SEPARATED_DAY, baseEligibility);
        if (day == null) {
            day = matchDay(safeName, COMPACT_DAY, baseEligibility);
        }
        if (day != null) {
            return day;
        }

        Match month = matchMonth(safeName, SEPARATED_MONTH, baseEligibility);
        if (month == null) {
            month = matchMonth(safeName, COMPACT_MONTH, baseEligibility);
        }
        if (month != null) {
            return month;
        }

        Matcher slot = NUMERIC_SLOT.matcher(safeName);
        if (slot.matches() && baseEligibility.test(slot.group(1))) {
            return Match.candidate(
                    slot.group(1), InfrastructureShardPattern.NUMERIC_SLOT);
        }
        // PARTITION 置于 NUMERIC_SLOT 之后：`_pN`/`_wN` 首字符非数字，与槽位互斥。
        Matcher partition = PARTITION.matcher(safeName);
        if (partition.matches() && baseEligibility.test(partition.group(1))) {
            return Match.candidate(
                    partition.group(1), InfrastructureShardPattern.PARTITION);
        }
        return Match.physical(safeName);
    }

    private static Match matchDay(
            String name, Pattern pattern, Predicate<String> baseEligibility) {
        Matcher matcher = pattern.matcher(name);
        if (!matcher.matches() || !baseEligibility.test(matcher.group(1))) {
            return null;
        }
        try {
            LocalDate.of(
                    Integer.parseInt(matcher.group(2)),
                    Integer.parseInt(matcher.group(3)),
                    Integer.parseInt(matcher.group(4)));
            return Match.candidate(
                    matcher.group(1), InfrastructureShardPattern.DAY);
        } catch (DateTimeException | NumberFormatException exception) {
            return null;
        }
    }

    private static Match matchMonth(
            String name, Pattern pattern, Predicate<String> baseEligibility) {
        Matcher matcher = pattern.matcher(name);
        if (!matcher.matches() || !baseEligibility.test(matcher.group(1))) {
            return null;
        }
        try {
            YearMonth.of(
                    Integer.parseInt(matcher.group(2)),
                    Integer.parseInt(matcher.group(3)));
            return Match.candidate(
                    matcher.group(1), InfrastructureShardPattern.MONTH);
        } catch (DateTimeException | NumberFormatException exception) {
            return null;
        }
    }

    private static String requireSafeName(String value) {
        if (value == null || value.isEmpty()
                || value.length() > MAX_TABLE_NAME_LENGTH
                || !value.equals(value.trim())) {
            throw new IllegalArgumentException("Unsafe table name");
        }
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                throw new IllegalArgumentException("Unsafe table name");
            }
        }
        return value;
    }

    private static boolean eligibleBase(String value) {
        if (value == null || value.isEmpty()
                || !Character.isLetter(value.charAt(0))
                || !Character.isLetterOrDigit(value.charAt(value.length() - 1))) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (!Character.isLetterOrDigit(current)
                    && current != '_' && current != '$') {
                return false;
            }
        }
        return true;
    }

    /**
     * topic/消费组 base：字母数字开头结尾，中间允许 {@code _ $ - .}——
     * Kafka/RocketMQ 的名字合法字符集（比表侧多 '-'/'.' 与数字开头）。
     */
    private static boolean eligibleTopicBase(String value) {
        if (value == null || value.isEmpty()
                || !Character.isLetterOrDigit(value.charAt(0))
                || !Character.isLetterOrDigit(value.charAt(value.length() - 1))) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (!Character.isLetterOrDigit(current)
                    && current != '_' && current != '$'
                    && current != '-' && current != '.') {
                return false;
            }
        }
        return true;
    }

    public static final class Match {
        private final String logicalName;
        private final InfrastructureShardPattern pattern;
        private final boolean candidate;

        private Match(
                String logicalName,
                InfrastructureShardPattern pattern,
                boolean candidate) {
            this.logicalName = logicalName;
            this.pattern = pattern;
            this.candidate = candidate;
        }

        private static Match candidate(
                String logicalName, InfrastructureShardPattern pattern) {
            return new Match(logicalName, pattern, true);
        }

        private static Match physical(String physicalName) {
            return new Match(
                    physicalName, InfrastructureShardPattern.PHYSICAL_ONLY, false);
        }

        public String getLogicalName() {
            return logicalName;
        }

        public InfrastructureShardPattern getPattern() {
            return pattern;
        }

        public boolean isCandidate() {
            return candidate;
        }

        @Override
        public String toString() {
            return "Match(pattern=" + pattern + ", candidate=" + candidate + ")";
        }
    }
}

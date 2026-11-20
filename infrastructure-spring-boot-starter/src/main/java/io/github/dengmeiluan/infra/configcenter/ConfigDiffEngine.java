package io.github.dengmeiluan.infra.configcenter;

import java.util.ArrayList;
import java.util.List;

/**
 * 配置对比的**纯函数核心**：行级差异 + 跨环境 Data ID 配对。
 *
 * <p>抽成纯函数是因为这两件事都容易出「看起来对但实际错」的错，而且都没有 I/O：
 * <ol>
 *   <li><b>配对</b>：严格同名配不上时，去掉环境前缀/后缀再试一次。配不上的绝不能
 *       显示成「无差异」——那会让用户以为比对过。</li>
 *   <li><b>行差异</b>：只做行级（不做字符级）。配置文件的排障是「这一行还在不在、
 *       改成了什么」，字符级高亮在大段 YAML 里反而看不清。</li>
 * </ol>
 */
final class ConfigDiffEngine {

    private ConfigDiffEngine() {
    }

    /** 一行的差异类型。 */
    enum LineKind {
        /** 两边都有且相同。 */
        SAME,
        /** 只有左边有（右侧被删除）。 */
        REMOVED,
        /** 只有右边有（右侧新增）。 */
        ADDED,
        /** 同位置但内容不同（修改）。 */
        CHANGED
    }

    /** 并排展示的一行：left/right 可能为 null（该侧没有这一行）。 */
    static final class DiffLine {
        final LineKind kind;
        final int leftNumber;
        final int rightNumber;
        final String left;
        final String right;

        DiffLine(LineKind kind, int leftNumber, String left, int rightNumber, String right) {
            this.kind = kind;
            this.leftNumber = leftNumber;
            this.left = left;
            this.rightNumber = rightNumber;
            this.right = right;
        }
    }

    /** 差异汇总，供页面读数带与 MCP 响应用。 */
    static final class Summary {
        final int added;
        final int removed;
        final int changed;

        Summary(int added, int removed, int changed) {
            this.added = added;
            this.removed = removed;
            this.changed = changed;
        }

        boolean identical() {
            return added == 0 && removed == 0 && changed == 0;
        }
    }

    /**
     * 行级 diff（最长公共子序列）——既有口径，等价于两开关全关。
     */
    static List<DiffLine> diff(String left, String right) {
        return diff(left, right, false, false);
    }

    /**
     * 行级 diff（最长公共子序列），带可选的「不算差异」开关（2026-11-21 R149）。
     *
     * <p><b>为什么要有这两个开关</b>：跨环境排障时，两份配置常因编辑器/格式化器不同
     * 产生大片注释漂移或缩进漂移，真实键值差异被淹没在几十行 +/- 里。开关让调用方
     * 按需把这类「无信息量」的差异从判定里剔除——但<b>默认两开关全关，既有行为零变化</b>：
     * 「看起来只是缩进不同」有时正是问题本身（YAML 的缩进就是语义），默认必须照样报。</p>
     *
     * <p><b>语义边界（三条，违反任何一条就是事故）</b>：
     * <ol>
     *   <li>开关只影响「算不算差异」，<b>不改展示文本</b>——DiffLine 输出仍携带两侧
     *       原文（缩进、注释符号原样保留），否则用户看到的 diff 与判定口径对不上。</li>
     *   <li>被开关消解的差异行按 <b>unchanged（SAME）</b>处理：不进 +/- 列表、不计入
     *       {@link #summarize} 计数；单侧独有的可忽略行输出为 SAME 且另一侧行号 0 /
     *       文本 null（该侧确实没有这一行）。</li>
     *   <li>开关的豁免范围收窄：<b>ignoreWhitespace</b> 只归一比较用的行文本
     *       （trim 首尾空白含 \t，纯空白行因此彼此相等且可被消解）；
     *       <b>ignoreComments</b> 只豁免注释行（trim 后以 {@code #} 或 {@code //}
     *       起头——「# 前置空白也识别」要求判定在 trim 后做）。真实键值差异
     *       在任何开关组合下都必须照常报出。</li>
     * </ol></p>
     *
     * <p>实现口径：LCS 用「比较键」（归一后的行）配对，输出用原文行；消解发生在
     * {@link #mergeAdjacentReplacements} <b>之前</b>——否则单侧注释行会与相邻的
     * 真实变更行错误地合并成 CHANGED（2026-11-21 判例：left {@code a=1/# n/c=3} vs
     * right {@code a=1/c=4} 开 ignoreComments，先合并会把 {@code # n} 与 {@code c=4}
     * 配成一行 CHANGED，注释行"吸收"了真实差异）。</p>
     */
    static List<DiffLine> diff(String left, String right,
            boolean ignoreWhitespace, boolean ignoreComments) {
        String[] leftLines = splitLines(left);
        String[] rightLines = splitLines(right);
        String[] leftKeys = comparisonKeys(leftLines, ignoreWhitespace, ignoreComments);
        String[] rightKeys = comparisonKeys(rightLines, ignoreWhitespace, ignoreComments);
        int n = leftLines.length;
        int m = rightLines.length;

        int[][] lcs = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                lcs[i][j] = leftKeys[i].equals(rightKeys[j])
                        ? lcs[i + 1][j + 1] + 1
                        : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }

        List<DiffLine> raw = new ArrayList<DiffLine>();
        int i = 0;
        int j = 0;
        while (i < n && j < m) {
            if (leftKeys[i].equals(rightKeys[j])) {
                // SAME 行带两侧原文：键相等但原文可能不同（缩进漂移/注释文案漂移）
                raw.add(new DiffLine(LineKind.SAME, i + 1, leftLines[i], j + 1, rightLines[j]));
                i++;
                j++;
            } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
                raw.add(new DiffLine(LineKind.REMOVED, i + 1, leftLines[i], 0, null));
                i++;
            } else {
                raw.add(new DiffLine(LineKind.ADDED, 0, null, j + 1, rightLines[j]));
                j++;
            }
        }
        while (i < n) {
            raw.add(new DiffLine(LineKind.REMOVED, i + 1, leftLines[i], 0, null));
            i++;
        }
        while (j < m) {
            raw.add(new DiffLine(LineKind.ADDED, 0, null, j + 1, rightLines[j]));
            j++;
        }
        return mergeAdjacentReplacements(
                dissolveIgnorable(raw, ignoreWhitespace, ignoreComments));
    }

    /**
     * 注释行的比较键哨兵：任何真实配置行都不会以 NUL 开头，保证所有注释行
     * （无论 # 还是 //、文案如何）在键空间里彼此相等、且不与任何内容行撞键。
     */
    private static final String COMMENT_KEY = "\u0000comment";

    /** 比较键 = 「判定相等」用的行文本：注释行归一为哨兵；其余按开关归一或保持原文。 */
    private static String[] comparisonKeys(String[] lines,
            boolean ignoreWhitespace, boolean ignoreComments) {
        String[] keys = new String[lines.length];
        for (int index = 0; index < lines.length; index++) {
            String trimmed = lines[index].trim();
            if (ignoreComments && (trimmed.startsWith("#") || trimmed.startsWith("//"))) {
                keys[index] = COMMENT_KEY;
            } else {
                keys[index] = ignoreWhitespace ? trimmed : lines[index];
            }
        }
        return keys;
    }

    /** 该行是否是当前开关组合下的「可忽略行」（注释行，或 ignoreWhitespace 下的纯空白行）。 */
    private static boolean ignorable(String line,
            boolean ignoreWhitespace, boolean ignoreComments) {
        String trimmed = line.trim();
        if (ignoreComments && (trimmed.startsWith("#") || trimmed.startsWith("//"))) {
            return true;
        }
        return ignoreWhitespace && trimmed.isEmpty();
    }

    /**
     * 把单侧独有且属于可忽略行的 REMOVED/ADDED 转成 SAME（消解）。
     *
     * <p>为什么不是直接丢弃：调用方（页面并排展示）需要行号连续的上下文，且
     * 「这行注释被忽略了」本身是要能被看到的——只是不再算差异、不进计数。
     * 两侧都有的可忽略行已在 LCS 里按哨兵键配成 SAME，不经过这里。</p>
     */
    private static List<DiffLine> dissolveIgnorable(List<DiffLine> raw,
            boolean ignoreWhitespace, boolean ignoreComments) {
        if (!ignoreWhitespace && !ignoreComments) {
            return raw;
        }
        List<DiffLine> dissolved = new ArrayList<DiffLine>(raw.size());
        for (DiffLine line : raw) {
            if (line.kind == LineKind.REMOVED
                    && ignorable(line.left, ignoreWhitespace, ignoreComments)) {
                dissolved.add(new DiffLine(LineKind.SAME, line.leftNumber, line.left, 0, null));
            } else if (line.kind == LineKind.ADDED
                    && ignorable(line.right, ignoreWhitespace, ignoreComments)) {
                dissolved.add(new DiffLine(LineKind.SAME, 0, null, line.rightNumber, line.right));
            } else {
                dissolved.add(line);
            }
        }
        return dissolved;
    }

    /** 相邻的 REMOVED+ADDED 合并成一行 CHANGED；段内配对，多余的保持单向。 */
    private static List<DiffLine> mergeAdjacentReplacements(List<DiffLine> raw) {
        List<DiffLine> merged = new ArrayList<DiffLine>();
        int index = 0;
        while (index < raw.size()) {
            if (raw.get(index).kind != LineKind.REMOVED && raw.get(index).kind != LineKind.ADDED) {
                merged.add(raw.get(index));
                index++;
                continue;
            }
            // 收集一整段连续的变更块
            List<DiffLine> removed = new ArrayList<DiffLine>();
            List<DiffLine> added = new ArrayList<DiffLine>();
            while (index < raw.size()
                    && (raw.get(index).kind == LineKind.REMOVED || raw.get(index).kind == LineKind.ADDED)) {
                DiffLine line = raw.get(index);
                if (line.kind == LineKind.REMOVED) {
                    removed.add(line);
                } else {
                    added.add(line);
                }
                index++;
            }
            int paired = Math.min(removed.size(), added.size());
            for (int k = 0; k < paired; k++) {
                merged.add(new DiffLine(LineKind.CHANGED,
                        removed.get(k).leftNumber, removed.get(k).left,
                        added.get(k).rightNumber, added.get(k).right));
            }
            for (int k = paired; k < removed.size(); k++) {
                merged.add(removed.get(k));
            }
            for (int k = paired; k < added.size(); k++) {
                merged.add(added.get(k));
            }
        }
        return merged;
    }

    static Summary summarize(List<DiffLine> lines) {
        int added = 0;
        int removed = 0;
        int changed = 0;
        for (DiffLine line : lines) {
            if (line.kind == LineKind.ADDED) {
                added++;
            } else if (line.kind == LineKind.REMOVED) {
                removed++;
            } else if (line.kind == LineKind.CHANGED) {
                changed++;
            }
        }
        return new Summary(added, removed, changed);
    }

    /**
     * 去掉 Data ID 里的环境标识，用于跨环境配对。
     *
     * <p>{@code qa-order-service.properties} → {@code order-service.properties}；
     * {@code order-service-qa.properties} → {@code order-service.properties}。
     * 只认同环境名边界（前后是 {@code -}、{@code _}、{@code .} 或开头/结尾），
     * 避免把 {@code spreadsheet.properties} 里的 "prd" 误伤。
     */
    static String normalizeDataId(String dataId, String environment) {
        if (dataId == null || environment == null || environment.trim().isEmpty()) {
            return dataId == null ? null : dataId.trim();
        }
        String env = environment.trim().toLowerCase();
        String original = dataId;
        String lower = dataId.toLowerCase();

        if (lower.startsWith(env) && boundaryAt(dataId, env.length())) {
            String stripped = dataId.substring(env.length());
            stripped = stripLeadingSeparator(stripped);
            if (!stripped.isEmpty()) {
                return stripped;
            }
        }
        int dot = lower.lastIndexOf('.');
        String stem = dot < 0 ? dataId : dataId.substring(0, dot);
        String suffix = dot < 0 ? "" : dataId.substring(dot);
        String lowerStem = stem.toLowerCase();
        if (lowerStem.endsWith(env) && stem.length() > env.length()) {
            int envStart = stem.length() - env.length();
            // 「order-service-qa」里 qa 前面必须是分隔符；「approval」里的 prd 不算
            if (boundaryBefore(stem, envStart)) {
                String trimmed = stripTrailingSeparator(stem.substring(0, envStart));
                if (!trimmed.isEmpty()) {
                    return trimmed + suffix;
                }
            }
        }
        return original.trim();
    }

    private static boolean boundaryAt(String value, int index) {
        if (index <= 0 || index >= value.length()) {
            return true;
        }
        char ch = value.charAt(index);
        return ch == '-' || ch == '_' || ch == '.';
    }

    /**
     * 环境名结尾处的前一个字符是否为分隔符。
     * 与 {@link #boundaryAt} 的区别：这里检查的是「环境名左侧」的边界，
     * 例如 {@code order-service-qa} 里 {@code qa} 前面的那个 {@code -}。
     */
    private static boolean boundaryBefore(String value, int envStart) {
        if (envStart <= 0) {
            return true;
        }
        char ch = value.charAt(envStart - 1);
        return ch == '-' || ch == '_' || ch == '.';
    }

    private static String stripLeadingSeparator(String value) {
        int start = 0;
        while (start < value.length()
                && (value.charAt(start) == '-' || value.charAt(start) == '_' || value.charAt(start) == '.')) {
            start++;
        }
        return value.substring(start);
    }

    private static String stripTrailingSeparator(String value) {
        int end = value.length();
        while (end > 0
                && (value.charAt(end - 1) == '-' || value.charAt(end - 1) == '_' || value.charAt(end - 1) == '.')) {
            end--;
        }
        return value.substring(0, end);
    }

    private static String[] splitLines(String content) {
        if (content == null || content.isEmpty()) {
            return new String[0];
        }
        // 统一换行符后再切，避免 CRLF 与 LF 被当成不同行
        return content.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
    }
}

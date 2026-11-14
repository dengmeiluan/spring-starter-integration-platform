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
     * 行级 diff（最长公共子序列）。
     *
     * <p>「修改」的判定：相邻的一对 REMOVED + ADDED 若发生在同一位置，合并成一行 CHANGED
     * ——排障时「这行从 A 改成了 B」比「删了一行、加了一行」好读得多。
     */
    static List<DiffLine> diff(String left, String right) {
        String[] leftLines = splitLines(left);
        String[] rightLines = splitLines(right);
        int n = leftLines.length;
        int m = rightLines.length;

        int[][] lcs = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                lcs[i][j] = leftLines[i].equals(rightLines[j])
                        ? lcs[i + 1][j + 1] + 1
                        : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }

        List<DiffLine> raw = new ArrayList<DiffLine>();
        int i = 0;
        int j = 0;
        while (i < n && j < m) {
            if (leftLines[i].equals(rightLines[j])) {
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
        return mergeAdjacentReplacements(raw);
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

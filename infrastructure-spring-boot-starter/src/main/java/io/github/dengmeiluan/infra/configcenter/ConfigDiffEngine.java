package io.github.dengmeiluan.infra.configcenter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MappingIterator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;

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
    /** Myers 最大编辑步数上限：典型配置差异在几十行内 O((N+M)D) 瞬时完成，极端大差异有界退化避免 OOM/卡顿。 */
    private static final int MAX_MYERS_D = 2048;
    private static final int MAX_KV_DEPTH = 64;

    private static final ObjectMapper JSON_MAPPER = new ObjectMapper();
    private static final ObjectMapper YAML_MAPPER = new ObjectMapper(new YAMLFactory());

    static List<DiffLine> diff(String left, String right,
            boolean ignoreWhitespace, boolean ignoreComments) {
        String[] leftLines = splitLines(left);
        String[] rightLines = splitLines(right);
        String[] leftKeys = comparisonKeys(leftLines, ignoreWhitespace, ignoreComments);
        String[] rightKeys = comparisonKeys(rightLines, ignoreWhitespace, ignoreComments);
        int n = leftLines.length;
        int m = rightLines.length;

        // ① 剥离公共前缀与公共后缀（O(min(N, M))），大幅缩小实际对比窗口
        int prefix = 0;
        while (prefix < n && prefix < m && leftKeys[prefix].equals(rightKeys[prefix])) {
            prefix++;
        }
        int suffix = 0;
        while (suffix < (n - prefix) && suffix < (m - prefix)
                && leftKeys[n - 1 - suffix].equals(rightKeys[m - 1 - suffix])) {
            suffix++;
        }

        List<DiffLine> raw = new ArrayList<DiffLine>(Math.max(n, m));
        for (int idx = 0; idx < prefix; idx++) {
            raw.add(new DiffLine(LineKind.SAME, idx + 1, leftLines[idx], idx + 1, rightLines[idx]));
        }

        int nMid = n - prefix - suffix;
        int mMid = m - prefix - suffix;
        if (nMid == 0) {
            for (int j = 0; j < mMid; j++) {
                int r = prefix + j;
                raw.add(new DiffLine(LineKind.ADDED, 0, null, r + 1, rightLines[r]));
            }
        } else if (mMid == 0) {
            for (int i = 0; i < nMid; i++) {
                int l = prefix + i;
                raw.add(new DiffLine(LineKind.REMOVED, l + 1, leftLines[l], 0, null));
            }
        } else {
            appendMyersDiff(raw, leftLines, rightLines, leftKeys, rightKeys, prefix, nMid, mMid);
        }

        for (int s = suffix - 1; s >= 0; s--) {
            int l = n - 1 - s;
            int r = m - 1 - s;
            raw.add(new DiffLine(LineKind.SAME, l + 1, leftLines[l], r + 1, rightLines[r]));
        }

        return mergeAdjacentReplacements(
                dissolveIgnorable(raw, ignoreWhitespace, ignoreComments));
    }

    /**
     * Myers 最短编辑脚本（O((N+M)D)），带 {@link #MAX_MYERS_D} 有界退化护栏：
     * 避免原 O(N*M) DP 在大配置文件上产生平方级内存/时间开销。
     */
    private static void appendMyersDiff(
            List<DiffLine> out,
            String[] leftLines,
            String[] rightLines,
            String[] leftKeys,
            String[] rightKeys,
            int prefix,
            int nMid,
            int mMid) {
        int maxD = Math.min(nMid + mMid, MAX_MYERS_D);
        int offset = maxD;
        int[] v = new int[2 * maxD + 1];
        List<int[]> trace = new ArrayList<int[]>();
        int foundD = -1;

        for (int d = 0; d <= maxD; d++) {
            for (int k = -d; k <= d; k += 2) {
                int x;
                if (k == -d || (k != d && v[offset + k - 1] < v[offset + k + 1])) {
                    x = v[offset + k + 1];
                } else {
                    x = v[offset + k - 1] + 1;
                }
                int y = x - k;
                while (x < nMid && y < mMid
                        && leftKeys[prefix + x].equals(rightKeys[prefix + y])) {
                    x++;
                    y++;
                }
                v[offset + k] = x;
                if (x >= nMid && y >= mMid) {
                    foundD = d;
                    break;
                }
            }
            int sliceLen = 2 * d + 1;
            int[] snap = new int[sliceLen];
            System.arraycopy(v, offset - d, snap, 0, sliceLen);
            trace.add(snap);
            if (foundD >= 0) {
                break;
            }
        }

        if (foundD < 0) {
            // 超过编辑距离上限：有界线性退化，杜绝平方级内存膨胀
            for (int i = 0; i < nMid; i++) {
                int l = prefix + i;
                out.add(new DiffLine(LineKind.REMOVED, l + 1, leftLines[l], 0, null));
            }
            for (int j = 0; j < mMid; j++) {
                int r = prefix + j;
                out.add(new DiffLine(LineKind.ADDED, 0, null, r + 1, rightLines[r]));
            }
            return;
        }

        List<DiffLine> reversed = new ArrayList<DiffLine>(nMid + mMid);
        int x = nMid;
        int y = mMid;
        for (int d = foundD; d >= 1; d--) {
            int[] prev = trace.get(d - 1);
            int prevOffset = d - 1;
            int k = x - y;
            int prevK;
            if (k == -d || (k != d && prev[k - 1 + prevOffset] < prev[k + 1 + prevOffset])) {
                prevK = k + 1;
            } else {
                prevK = k - 1;
            }
            int prevX = prev[prevK + prevOffset];
            int prevY = prevX - prevK;
            while (x > prevX && y > prevY) {
                int l = prefix + x - 1;
                int r = prefix + y - 1;
                reversed.add(new DiffLine(LineKind.SAME, l + 1, leftLines[l], r + 1, rightLines[r]));
                x--;
                y--;
            }
            if (x == prevX) {
                int r = prefix + prevY;
                reversed.add(new DiffLine(LineKind.ADDED, 0, null, r + 1, rightLines[r]));
            } else {
                int l = prefix + prevX;
                reversed.add(new DiffLine(LineKind.REMOVED, l + 1, leftLines[l], 0, null));
            }
            x = prevX;
            y = prevY;
        }
        while (x > 0 && y > 0) {
            int l = prefix + x - 1;
            int r = prefix + y - 1;
            reversed.add(new DiffLine(LineKind.SAME, l + 1, leftLines[l], r + 1, rightLines[r]));
            x--;
            y--;
        }
        Collections.reverse(reversed);
        out.addAll(reversed);
    }

    // ── 结构化 KV 对比（面向控制台与 AI Agent）──────────────────────────────────

    /**
     * 对 .properties / .yml / .yaml / .json 两份<b>未脱敏原文</b>计算结构化 KV 差异。
     *
     * <p>安全与准确性双保证：
     * <ol>
     *   <li>比较在脱敏前基于原文 SHA-256 完成：两环境口令不同即使脱敏后同为 {@code ******}，
     *       仍准确归入 {@code changed} 并置 {@code valueDiffMasked=true}，绝不误报 SAME；</li>
     *   <li>所有出参值强制过 {@link ConfigSecretMasker#maskValue}，明文凭据绝不进入 {@code keyDiff}。</li>
     * </ol>
     * 任一侧为不支持格式或语法无法解析时返回 {@code null}（不阻断行级 diff）。
     */
    static InfrastructureConfigDiffVO.KeyDiffVO diffKeys(
            String leftFormat, String rawLeft,
            String rightFormat, String rawRight) {
        String lf = normalizeStructuredFormat(leftFormat);
        String rf = normalizeStructuredFormat(rightFormat);
        if (lf == null || rf == null) {
            return null;
        }
        Map<String, String> leftMap = parseStructuredMap(lf, rawLeft);
        Map<String, String> rightMap = parseStructuredMap(rf, rawRight);
        if (leftMap == null || rightMap == null) {
            return null;
        }

        List<InfrastructureConfigDiffVO.KeyValueEntryVO> onlyInLeft =
                new ArrayList<InfrastructureConfigDiffVO.KeyValueEntryVO>();
        List<InfrastructureConfigDiffVO.KeyValueEntryVO> onlyInRight =
                new ArrayList<InfrastructureConfigDiffVO.KeyValueEntryVO>();
        List<InfrastructureConfigDiffVO.ChangedKeyEntryVO> changed =
                new ArrayList<InfrastructureConfigDiffVO.ChangedKeyEntryVO>();
        int sameCount = 0;

        for (Map.Entry<String, String> entry : leftMap.entrySet()) {
            String key = entry.getKey();
            String leftRaw = entry.getValue();
            if (!rightMap.containsKey(key)) {
                onlyInLeft.add(InfrastructureConfigDiffVO.KeyValueEntryVO.builder()
                        .key(key)
                        .value(ConfigSecretMasker.maskValue(key, leftRaw))
                        .build());
                continue;
            }
            String rightRaw = rightMap.get(key);
            if (rawHash(leftRaw).equals(rawHash(rightRaw))) {
                sameCount++;
            } else {
                String maskedLeft = ConfigSecretMasker.maskValue(key, leftRaw);
                String maskedRight = ConfigSecretMasker.maskValue(key, rightRaw);
                boolean valueDiffMasked = !Objects.equals(leftRaw, maskedLeft)
                        || !Objects.equals(rightRaw, maskedRight);
                changed.add(InfrastructureConfigDiffVO.ChangedKeyEntryVO.builder()
                        .key(key)
                        .leftValue(maskedLeft)
                        .rightValue(maskedRight)
                        .valueDiffMasked(valueDiffMasked)
                        .build());
            }
        }

        for (Map.Entry<String, String> entry : rightMap.entrySet()) {
            String key = entry.getKey();
            if (!leftMap.containsKey(key)) {
                onlyInRight.add(InfrastructureConfigDiffVO.KeyValueEntryVO.builder()
                        .key(key)
                        .value(ConfigSecretMasker.maskValue(key, entry.getValue()))
                        .build());
            }
        }

        return InfrastructureConfigDiffVO.KeyDiffVO.builder()
                .onlyInLeft(onlyInLeft)
                .onlyInRight(onlyInRight)
                .changed(changed)
                .sameCount(sameCount)
                .build();
    }

    private static String normalizeStructuredFormat(String format) {
        if (format == null) {
            return null;
        }
        String f = format.trim().toLowerCase(Locale.ROOT);
        if (f.startsWith(".")) {
            f = f.substring(1);
        }
        if ("properties".equals(f)) {
            return "properties";
        }
        if ("yml".equals(f) || "yaml".equals(f)) {
            return "yaml";
        }
        if ("json".equals(f)) {
            return "json";
        }
        return null;
    }

    private static Map<String, String> parseStructuredMap(String format, String content) {
        if (content == null || content.trim().isEmpty()) {
            return new LinkedHashMap<String, String>();
        }
        try {
            if ("properties".equals(format)) {
                final Map<String, String> ordered = new LinkedHashMap<String, String>();
                Properties props = new Properties() {
                    @Override
                    public synchronized Object put(Object key, Object value) {
                        if (key != null) {
                            ordered.put(String.valueOf(key), value == null ? "" : String.valueOf(value));
                        }
                        return super.put(key, value);
                    }
                };
                props.load(new StringReader(content));
                return ordered;
            }
            if ("json".equals(format)) {
                JsonNode root = JSON_MAPPER.readTree(content);
                if (root == null || root.isMissingNode() || root.isNull()) {
                    return new LinkedHashMap<String, String>();
                }
                if (!root.isObject() && !root.isArray()) {
                    return null;
                }
                Map<String, String> flattened = new LinkedHashMap<String, String>();
                flattenNode(root, "", 0, flattened);
                return flattened;
            }
            if ("yaml".equals(format)) {
                MappingIterator<JsonNode> docs = YAML_MAPPER.readerFor(JsonNode.class).readValues(content);
                List<JsonNode> docList = new ArrayList<JsonNode>();
                while (docs.hasNext()) {
                    JsonNode doc = docs.next();
                    if (doc != null && !doc.isMissingNode() && !doc.isNull()) {
                        docList.add(doc);
                    }
                }
                Map<String, String> flattened = new LinkedHashMap<String, String>();
                for (int idx = 0; idx < docList.size(); idx++) {
                    JsonNode doc = docList.get(idx);
                    if (!doc.isObject() && !doc.isArray()) {
                        return null;
                    }
                    String prefix = docList.size() > 1 ? "[" + idx + "]" : "";
                    flattenNode(doc, prefix, 0, flattened);
                }
                return flattened;
            }
            return null;
        } catch (Exception ex) {
            return null;
        }
    }

    private static void flattenNode(JsonNode node, String path, int depth, Map<String, String> out) {
        if (depth > MAX_KV_DEPTH) {
            out.put(path, node.toString());
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            if (!fields.hasNext()) {
                if (!path.isEmpty()) {
                    out.put(path, "{}");
                }
                return;
            }
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                String nextPath = path.isEmpty() ? field.getKey() : path + "." + field.getKey();
                flattenNode(field.getValue(), nextPath, depth + 1, out);
            }
            return;
        }
        if (node.isArray()) {
            if (node.size() == 0) {
                if (!path.isEmpty()) {
                    out.put(path, "[]");
                }
                return;
            }
            for (int i = 0; i < node.size(); i++) {
                String nextPath = path + "[" + i + "]";
                flattenNode(node.get(i), nextPath, depth + 1, out);
            }
            return;
        }
        if (!path.isEmpty()) {
            out.put(path, node.isNull() ? null : node.asText());
        }
    }

    private static String rawHash(String rawValue) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] input = rawValue == null
                    ? new byte[]{0}
                    : ("\u0001" + rawValue).getBytes(StandardCharsets.UTF_8);
            byte[] hash = digest.digest(input);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >>> 4) & 0x0f, 16));
                sb.append(Character.forDigit(b & 0x0f, 16));
            }
            return sb.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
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

package io.github.dengmeiluan.infra.catalog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 检索模式路由（规格 D3）：确定性（EXACT/PREFIX）→B-tree 片段；相关性（默认/通配符/容错）
 * →BM25 pdb.* 片段。产出 SQL 片段进 mapper ${} 拼接——所有值必须经
 * validateLiteral 白名单校验（标识符字符集），杜绝拼接注入面。
 *
 * <p>environments 多值组合为 OR 语义（与现有 UI 环境多选一致），单值与多值统一
 * 括号直出：{@code and ('qa' = any(environments) or 'uat' = any(environments))}。
 *
 * <p>bpchar 依赖说明：logical_identity 列为 CHAR(64)（存 sha256 hex）。权限白名单
 * identity 值从 DB 读回时可能带尾随空格（bpchar padding）——validateLiteral 白名单
 * 允许空格，且 PG 对 bpchar 比较按语义右侧忽略尾随空格，{@code in ('xxx ')} 与
 * CHAR(64) 存储值可正常相等（Task 3 教训，勿收紧空格规则）。
 */
public final class SearchQueryRouter {

    public enum Mode { DEFAULT, EXACT, PREFIX, CONTAINS }

    /** 结构化 facet 过滤（值均已通过上层枚举校验）。 */
    public static final class Filters {
        final List<String> productTypes;
        final List<String> resourceTypes;
        final List<String> environments;
        final List<String> structureStatuses;
        final List<String> logicalIdentities; // 权限白名单（非全开时）
        final String parentPath; // 所属库等值过滤（可空；Task 6 透传旧链路 parent_path_sample 维度）
        public Filters(List<String> p, List<String> r, List<String> e,
                List<String> s, List<String> ids) {
            this(p, r, e, s, ids, null);
        }

        public Filters(List<String> p, List<String> r, List<String> e,
                List<String> s, List<String> ids, String parentPath) {
            this.productTypes = p == null ? Collections.emptyList() : p;
            this.resourceTypes = r == null ? Collections.emptyList() : r;
            this.environments = e == null ? Collections.emptyList() : e;
            this.structureStatuses = s == null ? Collections.emptyList() : s;
            this.logicalIdentities = ids == null ? Collections.emptyList() : ids;
            this.parentPath = parentPath != null && parentPath.isEmpty()
                    ? null : parentPath;
        }
    }

    public static final class Routed {
        public final String whereSql;
        public final String orderBySql;
        Routed(String whereSql, String orderBySql) {
            this.whereSql = whereSql;
            this.orderBySql = orderBySql;
        }
    }

    public static String keyword(String raw) {
        return raw == null ? null : raw.trim();
    }

    /**
     * 路由检索条件为 where/orderBy SQL 片段。
     *
     * <p>输入契约（调用方无需预处理）：
     * <ul>
     * <li>keyword 会先经 {@link #keyword(String)} 归一（trim；null 安全），
     * null/空串/纯空白均视为无关键词，不拼关键词片段；</li>
     * <li>mode 为 null 时按 {@link Mode#DEFAULT} 处理；</li>
     * <li>filters 为 null 时视为无结构化过滤。</li>
     * </ul>
     */
    public static Routed route(String keyword, Mode mode, Filters filters) {
        keyword = keyword(keyword);
        Mode m = mode == null ? Mode.DEFAULT : mode;
        StringBuilder where = new StringBuilder();
        if (keyword != null && !keyword.isEmpty()) {
            validateLiteral(keyword);
            String segment = keywordWhere(keyword, m);
            if (segment != null) {
                appendSegment(where, segment);
            }
        }
        if (filters != null) {
            appendFilters(where, filters);
        }
        // bm25 探测：|||/&&&/@@@ 三类片段已覆盖全部相关性分支产物（fuzzy 分支亦含 |||）。
        // 不得以子串 "fuzzy" 探测——纯 B-tree 片段含该子串（如关键词 "fuzzy_test"）会被误切
        // pdb.score 排序，违反规格 D3 确定性模式必走 B-tree 排序。
        boolean bm25 = where.indexOf("|||") >= 0 || where.indexOf("&&&") >= 0
                || where.indexOf("@@@") >= 0;
        String orderBy = bm25 ? "pdb.score(id) desc" : "display_name asc, id asc";
        return new Routed(where.toString(), orderBy);
    }

    /**
     * 片段以 "and " 开头（无前导空格）——mapper 拼接点 #{origin} ${whereSql} 已含分隔空格。
     * 仅 "~"（前缀后为空容错词）返回 null，表示跳过关键词片段不拼 where。
     */
    private static String keywordWhere(String keyword, Mode mode) {
        switch (mode) {
        case EXACT:
            return "and name_exact = '" + keyword + "'";
        case PREFIX:
            return "and name_exact >= '" + keyword + "' and name_exact < '"
                    + keyword + "'||chr(0xffff)";
        default:
            // DEFAULT / CONTAINS：BM25 分支单点维护（连接侧检索投影以 search_text 列复用）
            return keywordWhereOn("search_text", keyword);
        }
    }

    /**
     * 相关性检索分支（默认/CONTAINS）在指定列上的 where 片段（Task 8 跨包复用：
     * 连接检索投影 infra_connection_search_doc 以同款 search_text 列复用本方法，
     * BM25 语法（|||/&&&/@@@/fuzzy）只在这一处维护）。
     * <p>调用契约：keyword 非空且已通过 {@link #keyword(String)} 归一与
     * {@link #validateLiteral(String)} 白名单校验；column 由调用方硬编码列名
     * （资源侧/连接侧投影表均为 search_text），非用户输入。</p>
     * <p>返回片段以 "and " 开头；仅 "~"（前缀后为空容错词）返回 null 表示跳过。</p>
     *
     * <h3>包含模式 = 多重 LIKE（2026-11-24 用户令「关键词多重 like，像 SQL 编辑器补全」）</h3>
     * <ul>
     *   <li>空格 / {@code _} / {@code -} 都按**词分隔符**处理：{@code quickfix_datafeed}
     *       与 {@code quickfix datafeed} 同义（中间件命名两种写法都常见）；</li>
     *   <li>每个词做**子串**匹配并 AND：{@code iss_rate} 能命中 {@code iss_fee_rate}
     *       （BM25 分词只认整 token，做不到这种片段补全）；</li>
     *   <li>{@code -} 不再是 BM25 的否定前缀——用户实报按
     *       {@code -quickfix_datafeed_origin-bak} 检索得 0 行、资源却在库里；</li>
     *   <li>全部词均须命中同一行 {@code search_text}（该列是名称/别名/坐标的拼接，
     *       等价「跨字段多重 LIKE」）；</li>
     *   <li>不产生 {@code |||}/{@code &&&}/{@code @@@} 片段 → 排序落确定性的
     *       {@code display_name asc}（相关性排序只留给 fuzzy/regex 两个显式分支）。</li>
     * </ul>
     * <p>性能：{@code ilike '%词%'} 走顺序扫；万行级实测在预算内，百万行级需 DBA 对
     * {@code search_text} 预建 {@code pg_trgm} GIN 索引（与既有大表索引前置纪律一致）。</p>
     */
    public static String keywordWhereOn(String column, String keyword) {
        if (keyword.startsWith("~")) {
            if (keyword.length() > 1) {
                return "and " + column + " ||| '" + keyword.substring(1) + "'::pdb.fuzzy(1)";
            }
            return null;
        }
        if (keyword.contains("*") || keyword.contains("?")) {
            return "and " + column + " @@@ pdb.regex('" + toAnchoredRegex(keyword) + "')";
        }
        List<String> words = new ArrayList<>();
        for (String part : keyword.replace('_', ' ').replace('-', ' ').split("\\s+")) {
            if (!part.isEmpty() && !"%".equals(part)) {
                words.add(part);
            }
        }
        if (words.isEmpty()) {
            return null;
        }
        StringBuilder clause = new StringBuilder("and (");
        for (int i = 0; i < words.size(); i++) {
            if (i > 0) {
                clause.append(" and ");
            }
            clause.append(column).append(" ilike '%").append(words.get(i)).append("%'");
        }
        return clause.append(')').toString();
    }

    /**
     * qa_*bond → ^qa_.*bond$；正则元字符逐一转义后只还原 * 与 ? 的通配语义。
     * <p>public 化（Task 8）：连接检索侧（core 包）与路由侧共用同一通配转义实现。</p>
     */
    public static String toAnchoredRegex(String wildcard) {
        StringBuilder sb = new StringBuilder("^");
        for (char c : wildcard.toCharArray()) {
            if (c == '*') {
                sb.append(".*");
            } else if (c == '?') {
                sb.append('.');
            } else if ("\\.[]{}()+^$|".indexOf(c) >= 0) {
                sb.append('\\').append(c);
            } else {
                sb.append(c);
            }
        }
        return sb.append('$').toString();
    }

    private static void appendFilters(StringBuilder where, Filters f) {
        f.productTypes.forEach(SearchQueryRouter::validateLiteral);
        f.resourceTypes.forEach(SearchQueryRouter::validateLiteral);
        f.environments.forEach(SearchQueryRouter::validateLiteral);
        f.structureStatuses.forEach(SearchQueryRouter::validateLiteral);
        f.logicalIdentities.forEach(SearchQueryRouter::validateLiteral);
        if (!f.productTypes.isEmpty()) {
            appendSegment(where, "and product_type in (" + quoted(f.productTypes) + ')');
        }
        if (!f.resourceTypes.isEmpty()) {
            appendSegment(where, "and resource_type in (" + quoted(f.resourceTypes) + ')');
        }
        if (!f.environments.isEmpty()) {
            // OR 语义（UI 环境多选）；单/多值统一括号直出，保持片段形态确定
            appendSegment(where, "and (" + anyEnvironments(f.environments) + ')');
        }
        if (!f.structureStatuses.isEmpty()) {
            appendSegment(where, "and structure_status in (" + quoted(f.structureStatuses) + ')');
        }
        if (f.parentPath != null) {
            // 与旧 SQL 路径 parent_path_sample = #{parentPath} 等值语义一致（库包含表视图）
            validateLiteral(f.parentPath);
            appendSegment(where, "and parent_path = '" + f.parentPath + "'");
        }
        if (!f.logicalIdentities.isEmpty()) {
            appendSegment(where, "and logical_identity in (" + quoted(f.logicalIdentities) + ')');
        }
    }

    private static String anyEnvironments(List<String> environments) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < environments.size(); i++) {
            if (i > 0) {
                sb.append(" or ");
            }
            sb.append('\'').append(environments.get(i)).append("' = any(environments)");
        }
        return sb.toString();
    }

    /** 片段间以单空格连接；首片段无前导空格（mapper 拼接点已含分隔空格）。 */
    private static void appendSegment(StringBuilder where, String segment) {
        if (where.length() > 0) {
            where.append(' ');
        }
        where.append(segment);
    }

    /** 标识符白名单（预编译，避免每次调用重复编译正则）。 */
    private static final Pattern LITERAL_WHITELIST =
            Pattern.compile("[\\w\\u4e00-\\u9fa5.\\- /?*~]+");

    /**
     * 标识符白名单：字母数字 _ - . 中文 UTF-8 与空格；引号/分号/注释符直接拒绝。
     * <p>public 化（Task 8）：连接检索侧（core 包）构造 where 片段时复用同一注入面防线。</p>
     */
    public static void validateLiteral(String value) {
        if (!LITERAL_WHITELIST.matcher(value).matches()) {
            throw new IllegalArgumentException("非法检索字符: " + value);
        }
    }

    private static String quoted(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (String v : values) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append('\'').append(v).append('\'');
        }
        return sb.toString();
    }

    private SearchQueryRouter() {
    }
}

package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 2026-11-19 斥候缺口 #6/#9：MCP 只读列表的游标续页（nextCursor）编解码与切片算法。
 *
 * <p><b>为什么补游标</b>：连接目录/资源检索此前只有 pageNum 偏移翻页——数据在两次
 * 调用之间漂移（插入/删除/刷新改写快照）时，偏移窗口会漏行或重行，模型拿着残缺目录
 * 去排障会得出「连接没了」的错误结论。游标把「下一页从哪继续」钉在**数据位置**上
 * 而不是窗口偏移上，天然抗漂移。
 *
 * <p><b>cursor 形态</b>：不透明 Base64(JSON)。调用方只做「原样回传」，不允许解读、
 * 不允许手工拼——内部结构没有兼容承诺（v 字段留演进位）。两种模式：
 * <ul>
 * <li><b>key 模式</b>（调用方显式带了 sortBy）：游标编码末行的排序键值 + 稳定键 +
 *     末行所在页码（起点提示）。续页按「(排序键, 稳定键) 复合大于游标值」过滤取
 *     pageSize+1 行（多取一行用于探测还有没有下一页），与 sortBy/排序方向同语义
 *     ——这是真键分页（keyset），行在窗口前漂移不漏、窗口后漂移不重。</li>
 * <li><b>page 模式</b>（默认序，未带 sortBy）：默认序对 MCP 是未承诺的服务端实现
 *     细节（资源侧带关键词时是 BM25 打分序，根本取不出可比较的键），只能编码
 *     「下一页页码 + 末行稳定键」做**尽力防重**：续页掐掉与上页末行同稳定键的头部
 *     行。首版诚实：默认序下整页级漂移窗口仍存在（插入多于一行时仍可能漏/重），
 *     彻底去重要靠稳定键集合比对，本版不做——推荐客户端带 sortBy 用游标。</li>
 * </ul>
 *
 * <p><b>取舍与已知边界</b>（写给 review）：
 * <ul>
 * <li>SQL 排序的并列决胜列是投影表 id，游标用业务稳定键（connectionId/resourceKey）
 *     决胜——排序键同值的行两套决胜序可能不一致，极端并列场景会跳/重个别行；
 *     时间戳排序键截断到毫秒（Instant.toEpochMilli），同毫秒内并列同理。</li>
 * <li>字符串比较先忽略大小写再精确决胜（贴近常见 DB collation），无法逐字对齐
 *     部署库的排序规则——键过滤的目的只是「排除已服务行」，轻微口径差只影响
 *     并列边界，不放大。</li>
 * <li>key 模式从起点提示页向后扫描（服务接口只有 pageNum/pageSize 形态，键过滤
 *     无法下推 SQL），漂移越大扫的页越多；扫描页数有硬上限 {@link #MAX_SCAN_PAGES}，
 *     到上限时如实返回已收集行 + 继续游标，不静默截断谎称「翻完了」。</li>
 * <li>pageSize 钉死在游标里，续页改 pageSize 一律 -32602：page 模式的页码算术
 *     依赖窗口不变；key 模式本可放宽，但两种模式两套规则的心智成本高于收益。</li>
 * </ul>
 */
public final class McpListCursor {

    /** key 模式单次续页最多向后扫描的页数（漂移兜底：防一次游标调用拉穿整个目录）。 */
    public static final int MAX_SCAN_PAGES = 50;

    /** 游标 JSON 只含字符串/整数/null，裸 mapper 足够（不碰 Instant 等需要 jsr310 的类型）。 */
    private static final ObjectMapper JSON = new ObjectMapper();

    private McpListCursor() {
    }

    /** 单页数据源：按页码取一页；返回 null 表示数据面缺席（服务返回 null，非「空页」）。 */
    public interface PageSource<T> {
        List<T> fetch(int pageNum);
    }

    /** 行的排序键规范形：数值键转十进制字符串、时间键转 epoch 毫秒字符串；null 保留。 */
    public interface ValueOf<T> {
        String value(T row);
    }

    /** 行的稳定键（连接 connectionId / 资源 resourceKey）：唯一且跨调用不变。 */
    public interface KeyOf<T> {
        String key(T row);
    }

    /** 解码后的游标上下文。mode=page 时 sortBy 恒 null、pageNum 是「下一页页码」；mode=key 时 pageNum 是「末行所在页」（起点提示）。 */
    public static final class Decoded {
        public final String mode;
        public final String sortBy;
        public final String sortOrder;
        public final int pageNum;
        public final int pageSize;
        public final String lastValue;
        public final String lastKey;

        public Decoded(String mode, String sortBy, String sortOrder,
                int pageNum, int pageSize, String lastValue, String lastKey) {
            this.mode = mode;
            this.sortBy = sortBy;
            this.sortOrder = sortOrder;
            this.pageNum = pageNum;
            this.pageSize = pageSize;
            this.lastValue = lastValue;
            this.lastKey = lastKey;
        }
    }

    /** 切片结果：records=本页行，nextCursor=null 表示没有更多；absent=数据面缺席。 */
    public static final class Served<T> {
        public final List<T> records;
        public final String nextCursor;
        public final boolean absent;

        public Served(List<T> records, String nextCursor, boolean absent) {
            this.records = records;
            this.nextCursor = nextCursor;
            this.absent = absent;
        }
    }

    /**
     * 取调用参数里的 cursor：null=首页（调用方没带游标）。带游标时与 pageNum 互斥——
     * 同传说明调用端把两种翻页方式混用了，静默选一边会让模型以为另一种也生效了，
     * -32602 一轮自我纠正。空白游标也是 -32602：要么不传（首页/偏移翻页），要么传
     * nextCursor 原值，「传了但传空」没有合法语义。
     */
    public static Decoded take(Map<String, Object> args, String tool) {
        Object raw = args.get("cursor");
        if (raw == null) {
            return null;
        }
        if (args.get("pageNum") != null) {
            throw McpException.invalidParams("cursor 与 pageNum 互斥（游标自带续页位置）："
                    + "请只传其一——首页用 pageNum，续页把上一响应的 nextCursor 原样回传到 cursor");
        }
        if (!(raw instanceof String)) {
            throw McpException.invalidParams("参数 \"cursor\" 必须是字符串"
                    + "（上一响应 nextCursor 的原值），实际收到: " + raw.getClass().getSimpleName());
        }
        String value = ((String) raw).trim();
        if (value.isEmpty()) {
            throw McpException.invalidParams("参数 \"cursor\" 不得为空白："
                    + "要么不传（首页/偏移翻页），要么传上一响应 nextCursor 的原值");
        }
        return decode(value, tool);
    }

    /** 编码：URL-safe Base64（无填充），JSON 字段名收缩（lv/lk）控制游标长度。 */
    public static String encode(String tool, String mode, String sortBy, String sortOrder,
                         int pageNum, int pageSize, String lastValue, String lastKey) {
        Map<String, Object> json = new java.util.LinkedHashMap<String, Object>();
        json.put("v", Integer.valueOf(1));
        json.put("tool", tool);
        json.put("mode", mode);
        json.put("sortBy", sortBy);
        json.put("sortOrder", sortOrder);
        json.put("pageNum", Integer.valueOf(pageNum));
        json.put("pageSize", Integer.valueOf(pageSize));
        json.put("lv", lastValue);
        json.put("lk", lastKey);
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(json));
        } catch (JsonProcessingException ex) {
            // 编码输入全部是本类控制的字符串/整数，到这里是实现 bug 而非调用方问题
            throw McpException.internal("游标编码失败: " + ex.getMessage());
        }
    }

    /** 解码：Base64/JSON/字段类型/工具绑定任一不对齐都是 -32602（坏游标，别猜语义）。 */
    public static Decoded decode(String raw, String expectedTool) {
        Map<?, ?> json;
        try {
            json = JSON.readValue(Base64.getUrlDecoder().decode(raw), Map.class);
        } catch (Exception ex) {
            throw McpException.invalidParams("cursor 无法解析（应为上一响应 nextCursor 的原值，"
                    + "不接受手工构造或跨工具混用）");
        }
        if (!Integer.valueOf(1).equals(numberOrNull(json.get("v")))) {
            throw McpException.invalidParams("cursor 版本不认识：请用上一响应 nextCursor 的原值");
        }
        if (!expectedTool.equals(json.get("tool"))) {
            // 连接的游标拿到资源工具上用，键语义完全对不上——张冠李戴必须拦下而不是碰运气
            throw McpException.invalidParams("cursor 与工具不匹配（属于 " + json.get("tool")
                    + "）：请用本工具上一响应的 nextCursor");
        }
        String mode = stringOrNull(json.get("mode"));
        boolean keyMode = "key".equals(mode);
        if (!keyMode && !"page".equals(mode)) {
            throw McpException.invalidParams("cursor 的 mode 非法");
        }
        String sortBy = stringOrNull(json.get("sortBy"));
        if (keyMode && sortBy == null) {
            throw McpException.invalidParams("cursor 缺 sortBy（key 模式必须携带排序上下文）");
        }
        String sortOrder = stringOrNull(json.get("sortOrder"));
        if (!"asc".equals(sortOrder) && !"desc".equals(sortOrder)) {
            throw McpException.invalidParams("cursor 的 sortOrder 非法");
        }
        Integer pageNum = intOrNull(json.get("pageNum"));
        Integer pageSize = intOrNull(json.get("pageSize"));
        if (pageNum == null || pageNum.intValue() < 1 || pageSize == null || pageSize.intValue() < 1) {
            throw McpException.invalidParams("cursor 的分页字段非法（pageNum/pageSize 必须 ≥1）");
        }
        String lastKey = stringOrNull(json.get("lk"));
        if (lastKey == null || lastKey.isEmpty()) {
            throw McpException.invalidParams("cursor 缺末行稳定键");
        }
        return new Decoded(mode, sortBy, sortOrder, pageNum.intValue(), pageSize.intValue(),
                stringOrNull(json.get("lv")), lastKey);
    }

    /**
     * key 模式续页：从「游标末行所在页 + 1」起向后扫页，按复合键 (排序值, 稳定键)
     * 大于游标值过滤（方向感知），收集到 pageSize+1 行即停——第 pageSize+1 行只用于
     * 探测「还有更多」，不进本页、只用于编下一个游标。扫到空页=翻完（nextCursor
     * 置 null）；扫到页数上限=如实带游标返回已收集行（还有未扫完的可能，不能谎称翻完）。
     */
    public static <T> Served<T> serveKeyset(String tool, Decoded cursor, boolean numeric,
                                     PageSource<T> source, ValueOf<T> valueOf, KeyOf<T> keyOf) {
        boolean desc = "desc".equals(cursor.sortOrder);
        List<T> collected = new ArrayList<T>();
        List<Integer> collectedPages = new ArrayList<Integer>();
        boolean exhausted = false;
        boolean absent = false;
        int page = cursor.pageNum + 1;
        for (int scanned = 0; scanned < MAX_SCAN_PAGES; scanned++, page++) {
            List<T> rows = source.fetch(page);
            if (rows == null) {
                // 首页即 null 是数据面缺席（服务未装配/测试替身），保留旧 null 语义
                absent = collected.isEmpty();
                break;
            }
            if (rows.isEmpty()) {
                exhausted = true;
                break;
            }
            for (T row : rows) {
                if (row == null) {
                    continue;
                }
                if (isAfter(valueOf.value(row), keyOf.key(row),
                        cursor.lastValue, cursor.lastKey, numeric, desc)) {
                    collected.add(row);
                    collectedPages.add(Integer.valueOf(page));
                    if (collected.size() > cursor.pageSize) {
                        break;
                    }
                }
            }
            if (collected.size() > cursor.pageSize) {
                break;
            }
        }
        boolean more = collected.size() > cursor.pageSize;
        List<T> serve = more
                ? new ArrayList<T>(collected.subList(0, cursor.pageSize))
                : collected;
        String next = null;
        if (!serve.isEmpty() && (more || !exhausted)) {
            T last = serve.get(serve.size() - 1);
            next = encode(tool, "key", cursor.sortBy, cursor.sortOrder,
                    collectedPages.get(serve.size() - 1).intValue(), cursor.pageSize,
                    valueOf.value(last), keyOf.key(last));
        }
        return new Served<T>(serve, next, absent);
    }

    /**
     * page 模式续页（默认序的尽力防重）：按游标页码取页，掐掉与上页末行同稳定键的
     * 头部行（一行级漂移的重复防线），非空即继续发游标。整页级漂移窗口仍在——
     * 首版取舍见类注释，推荐客户端带 sortBy 用游标。
     */
    public static <T> Served<T> servePage(String tool, Decoded cursor,
                                   PageSource<T> source, KeyOf<T> keyOf) {
        List<T> rows = source.fetch(cursor.pageNum);
        if (rows == null) {
            return new Served<T>(Collections.<T>emptyList(), null, true);
        }
        List<T> records = new ArrayList<T>(rows);
        while (!records.isEmpty() && records.get(0) != null
                && keyOf.key(records.get(0)) != null
                && keyOf.key(records.get(0)).equals(cursor.lastKey)) {
            records.remove(0);
        }
        String next = records.isEmpty() ? null
                : encode(tool, "page", null, cursor.sortOrder, cursor.pageNum + 1, cursor.pageSize,
                        null, keyOf.key(records.get(records.size() - 1)));
        return new Served<T>(records, next, false);
    }

    /**
     * 行是否在游标之后（该进本页）：先比排序值（asc 语义、null 恒在后——与 SQL
     * nulls last 双向一致），并列再比稳定键（方向随排序方向反转，对齐 SQL 的
     * id asc/desc 决胜列语义）。
     */
    public static boolean isAfter(String rowValue, String rowKey, String cursorValue, String cursorKey,
                           boolean numeric, boolean desc) {
        int cmp = compareAsc(rowValue, cursorValue, numeric);
        if (cmp != 0) {
            // 仅两侧都非空才受方向反转：nulls last 是双向语义，desc 不把 null 翻到前面
            if (desc && rowValue != null && cursorValue != null) {
                cmp = -cmp;
            }
            return cmp > 0;
        }
        int keyCmp = (rowKey == null ? "" : rowKey).compareTo(cursorKey == null ? "" : cursorKey);
        return desc ? keyCmp < 0 : keyCmp > 0;
    }

    /** 排序值比较（asc 语义，null 视为 +∞）。数值键按 long 比，文本键先忽略大小写再精确决胜。 */
    private static int compareAsc(String a, String b, boolean numeric) {
        if (a == null && b == null) {
            return 0;
        }
        if (a == null) {
            return 1;
        }
        if (b == null) {
            return -1;
        }
        if (numeric) {
            return Long.compare(parseNumeric(a), parseNumeric(b));
        }
        int ci = String.CASE_INSENSITIVE_ORDER.compare(a, b);
        return ci != 0 ? ci : a.compareTo(b);
    }

    private static long parseNumeric(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            // 正常链路里游标值与行值都由本类按同一种键规范化，到这里=游标被篡改/错配
            throw McpException.invalidParams("cursor 的排序值与数值型 sortBy 语义不符: \"" + value + "\"");
        }
    }

    private static Number numberOrNull(Object value) {
        return value instanceof Number ? (Number) value : null;
    }

    private static String stringOrNull(Object value) {
        return value instanceof String ? (String) value : null;
    }

    private static Integer intOrNull(Object value) {
        Number number = numberOrNull(value);
        if (number == null) {
            return null;
        }
        // Jackson 反序列化整数可能是 Integer/Long，统一走 long 再收窄（分页字段远小于 int 上界）
        return Integer.valueOf((int) number.longValue());
    }
}

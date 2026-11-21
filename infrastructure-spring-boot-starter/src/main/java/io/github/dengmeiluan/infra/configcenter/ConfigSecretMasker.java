package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 配置原文脱敏：**生产命名空间**下把「账号/密钥类键」的值打码，键名与结构保持原样。
 *
 * <p>为什么要有它：服务配置中心按设计是「原文、不过滤」，但生产配置里躺着数据库口令、
 * Redis 密码、AK/SK 这类凭据——2026-11-17 宿主实测确认，未脱敏时读一份
 * {@code *_conn.properties} 会直接返回 {@code passwd=...} 明文。连接中心/资源中心的既有
 * 纪律是「凭据不随列表与详情外泄，显示/复制单独授权并留审计」，配置原文必须遵守同一条线，
 * 否则它就成了绕过该纪律的旁路。
 *
 * <p>取舍：只打**值**、保留键名与缩进（读者仍能看出有哪些配置项、结构是否正确）；
 * 打码统一为 {@value #MASK}，不保留长度信息（避免泄露口令长度）。非生产环境不脱敏——
 * 联调需要看真值，且这些环境的凭据不承载生产权限。
 *
 * <p><b>2026-11-21 P0 档位感知</b>：连接面已按 {@link McpCredentialScope} 四档裁剪凭据
 * 坐标，但本类的脱敏原是一套与 scope 无关的固定正则——受限档（如 meta）的 key 只要带
 * {@code infra:config:view}，仍能从 {@code *_conn.properties} 读到连接串+账号原文，
 * 配置面成了连接面裁剪的旁路。{@link #mask(String, McpCredentialScope)} 把同一档位口径
 * 延伸到配置面：full/endpoint-account 只打秘钥类（后者的连接坐标与账号按连接面语义
 * 保留），endpoint 加打账号类键，meta 连 host/port/url 一起遮蔽。原入口
 * {@link #mask(String)} 语义=full 不变——服务层的生产脱敏没有 key 维度，REST 面不随
 * MCP 档位收紧。
 */
public final class ConfigSecretMasker {

    static final String MASK = "******";

    /** 行级 `key = value` / `key: value` / `"key": "value"`，容忍注释前缀与结尾逗号。 */
    private static final Pattern LINE = Pattern.compile(
            "^(\\s*)(\"?)([A-Za-z0-9_.\\-]+)\\2(\\s*[:=]\\s*)(.*?)(\\s*,?\\s*)$");

    /** 同一行里出现多组 `"key": "value"` 的 JSON（行级匹配覆盖不到，单独再过一遍）。 */
    private static final Pattern JSON_PAIR = Pattern.compile(
            "(\"([A-Za-z0-9_.\\-]+)\"\\s*:\\s*\")([^\"]*)(\")");

    /** 键名命中即视为凭据。宁可多打码：漏打是事故，多打只是不方便。 */
    private static final Pattern SECRET_KEY = Pattern.compile(
            "(?i).*(pass(word|wd)?|pwd|secret|token|access[._-]?key|secret[._-]?key"
                    + "|private[._-]?key|credential|authorization|api[._-]?key).*");

    /**
     * 只读凭据键：连接中心对 {@code credentialMode=READ_ONLY_PREFIX} 的通道是**放行**的
     * （{@code InfrastructureSecretAccessPolicy} 会交付 {@code ro_passwd} 并留 WARN 审计，
     * 2.0.21 起的既定设计——只读账号泄露风险低）。配置中心必须同一口径，否则同一个
     * 只读口令在连接中心点「显示」能拿到、在配置原文里却被打码，两处自相矛盾。
     *
     * <p>注意只放行**明确带 {@code ro_} 前缀**的键：{@code rw_passwd}/{@code passwd}
     * 这类读写凭据仍然打码。
     */
    private static final Pattern READ_ONLY_KEY = Pattern.compile("(?i)^ro[._-].*");

    /**
     * 账号类键（username/user/principal/account…）：endpoint 档起打码——连接面该档
     * {@code McpCredentialScope#revealsPrincipal} 已置 false（principalSummary=null），
     * 配置面若仍放行 {@code jdbc.username=}，账号就换了条道透出。与 SECRET_KEY 同哲学：
     * 子串匹配，宁可多打（{@code max_user_connections} 这类含 user 子串的键在 endpoint
     * 档连坐）——漏打是旁路，多打只是不方便。
     */
    private static final Pattern ACCOUNT_KEY = Pattern.compile("(?i).*(user|principal|account).*");

    /**
     * 连接坐标键（url/uri/host/port/endpoint/address/jdbc…）：meta 档起打码——连接面该档
     * {@code revealsEndpoint} 也已置 false，配置面必须同口径遮蔽连接串，否则 meta 档 key
     * 在配置原文里照样能拼出「连哪儿」。
     */
    private static final Pattern ENDPOINT_KEY = Pattern.compile(
            "(?i).*(url|uri|host|port|endpoint|address|jdbc).*");

    /**
     * URL **值**内嵌凭据的形态：{@code ?password=xxx} 查询参数（user/username 也算——
     * 账号同样是凭据坐标）或 {@code scheme://user:pass@host} 凭据段（用户名段可空——
     * Redis 常见的 {@code redis://:password@host:6379}；密码段必须非空，空用户名+空密码的
     * {@code scheme://@host} 不算凭据形态）。endpoint-account/
     * endpoint 档保留 url 类键，保留的本意是「连接坐标可见」，不是「凭据借 url 之身透出」
     * ——值命中即整值打码（不做段级剥离：剥半截 URL 与打码形似，读者无法区分）。
     * full 档不做值检测：原入口「只按键名打码」是 2026-11-17 起的既定行为，不因档位化收紧。
     */
    private static final Pattern URL_EMBEDDED_SECRET = Pattern.compile(
            "(?i)([?&](user(name)?|pass(word|wd)?|pwd|secret|token|api[._-]?key"
                    + "|access[._-]?key|signature)="
                    + "|[a-z][a-z0-9+.-]*://[^/@:\\s]*:[^/@\\s]+@)");

    private ConfigSecretMasker() {
    }

    /**
     * 键名是否属于「必须打码」的凭据（full 档语义，兼容原入口——REST 面共用，无 key 维度）。
     * 等价于 {@link #isMaskedKey(String, McpCredentialScope) isMaskedKey(key, FULL)}。
     */
    public static boolean isSecretKey(String key) {
        return isMaskedKey(key, McpCredentialScope.FULL);
    }

    /**
     * 指定档位下该键是否必须打码（纯键名判定；url 类键**值内嵌凭据**的打码见
     * {@link #maskedValue}，那要看值不看键）。
     *
     * <p>档位语义与 {@link McpCredentialScope} 连接面同源：
     * <ul>
     *   <li>full / endpoint-account：只打秘钥类——endpoint-account 在连接面能看到
     *       endpoint+principal 摘要，配置面相应保留 host/port/url/username；</li>
     *   <li>endpoint：加打账号类键（连接面 principalSummary 置 null）；</li>
     *   <li>meta：再加打连接坐标键（连接面 endpointSummary 也置 null）——受限档视
     *       一切命名空间按生产纪律，连接信息在配置面全遮蔽。</li>
     * </ul>
     *
     * <p>判定用**最后一段**而不是整串：配置键普遍带命名空间前缀
     * （{@code public.mysql_innodealing_conn.ro_passwd}），按整串匹配会让
     * {@code ro_} 的只读豁免永远命中不了。
     *
     * <p><b>ro_ 豁免只在 full 档维持</b>：连接中心放行 {@code ro_passwd}「显示」的前提是
     * 该动作经 allowedRevealFields 授权，而受限档（{@code applyTo}）连 allowedRevealFields
     * 都清空了——只读口令在受限档同样不可揭示，配置面若继续豁免 ro_ 就成了那道封堵的旁路。
     */
    public static boolean isMaskedKey(String key, McpCredentialScope scope) {
        return isMaskedKey(key, scope, null);
    }

    /**
     * 字段感知判定（2026-11-21，allowlist overload）：键可见 iff 档位允许
     * <b>且</b>（allowlist 为 null/空 = 不限制，或键 ∈ allowlist）。
     *
     * <p>allowlist 的词汇表是连接行 detailFields 键（{@code url/username/…}，无前缀），
     * 而配置键普遍带命名空间前缀（{@code public.mysql_conn.jdbc.url}）——按整串
     * 精确匹配会让前缀键永远命不中，allowlist 形同虚设。故与 {@link #isMaskedKey}
     * 的 ro_ 豁免同判例：取<b>最后一段</b>（叶段）做精确匹配（无子串/无模式）。
     * 档位已判打码的键（秘钥类等）本恒 true，allowlist 不能反向豁免——只收不放。
     */
    public static boolean isMaskedKey(String key, McpCredentialScope scope, Set<String> fieldAllowlist) {
        if (key == null) {
            return false;
        }
        if (scopeMasked(key, scope)) {
            return true;
        }
        if (fieldAllowlist == null || fieldAllowlist.isEmpty()) {
            return false;
        }
        return !fieldAllowlist.contains(leafKey(key));
    }

    /** 档位判定本体（2026-11-21 从两参入口抽出：两个公开 overload 共用，零第二套口径）。 */
    private static boolean scopeMasked(String key, McpCredentialScope scope) {
        McpCredentialScope effective = scope == null ? McpCredentialScope.FULL : scope;
        String leaf = leafKey(key);
        if (effective == McpCredentialScope.FULL && READ_ONLY_KEY.matcher(leaf).matches()) {
            return false;
        }
        if (SECRET_KEY.matcher(key).matches()) {
            return true;
        }
        if (effective == McpCredentialScope.FULL || effective == McpCredentialScope.ENDPOINT_ACCOUNT) {
            return false;
        }
        if (ACCOUNT_KEY.matcher(key).matches()) {
            return true;
        }
        return effective == McpCredentialScope.META && ENDPOINT_KEY.matcher(key).matches();
    }

    /** 取叶段键名（最后一个 {@code .} 之后；判例见 ro_ 豁免——配置键普遍带命名空间前缀）。 */
    private static String leafKey(String key) {
        int dot = key.lastIndexOf('.');
        return dot >= 0 && dot < key.length() - 1 ? key.substring(dot + 1) : key;
    }

    /**
     * 键值对在指定档位下是否必须打码：键名命中（{@link #isMaskedKey}），或
     * endpoint-account/endpoint 档保留的 url 类键值内嵌凭据段
     * （{@link #URL_EMBEDDED_SECRET}——meta 档 url 键本身已打，无需值检测；full 档
     * 不做值检测，理由见该 Pattern 的注释）。allowlist 透传给键名判定：键不可见
     * 则整值打码；键可见但值内嵌凭据段的仍整值打码（可见的是连接坐标，不是凭据）。
     */
    private static boolean maskedValue(String key, String value, McpCredentialScope scope,
                                       Set<String> fieldAllowlist) {
        if (isMaskedKey(key, scope, fieldAllowlist)) {
            return true;
        }
        return (scope == McpCredentialScope.ENDPOINT_ACCOUNT || scope == McpCredentialScope.ENDPOINT)
                && ENDPOINT_KEY.matcher(key).matches()
                && value != null && URL_EMBEDDED_SECRET.matcher(value).find();
    }

    /** 返回脱敏后的文本（full 档语义）；无命中时原样返回（调用方可据此判断是否真的改动了内容）。 */
    public static String mask(String content) {
        return mask(content, McpCredentialScope.FULL);
    }

    /**
     * 按凭据档位脱敏（{@link #mask(String)} 的档位化形态；null scope 按 full——与
     * {@code McpCredentialScope.ofStored} 的存量回落同口径，MCP 面之外没有档位概念）。
     * 幂等：已打码的值再过任何档位都零变化。
     */
    public static String mask(String content, McpCredentialScope scope) {
        return mask(content, scope, null);
    }

    /**
     * 字段感知脱敏（2026-11-21，allowlist overload）：在档位判定之上再按字段白名单
     * 交集——键可见 iff 档位允许且（allowlist null/空 或 叶段 ∈ allowlist，见
     * {@link #isMaskedKey(String, McpCredentialScope, Set)}）。allowlist=null 时与
     * 两参入口**完全同一实现**（委托而非分叉），零第二套口径；幂等性同两参形态。
     */
    public static String mask(String content, McpCredentialScope scope, Set<String> fieldAllowlist) {
        if (content == null || content.isEmpty()) {
            return content;
        }
        McpCredentialScope effective = scope == null ? McpCredentialScope.FULL : scope;
        StringBuilder out = new StringBuilder(content.length());
        String[] lines = content.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                out.append('\n');
            }
            out.append(maskJsonPairs(maskLine(lines[i], effective, fieldAllowlist),
                    effective, fieldAllowlist));
        }
        return out.toString();
    }

    /** 行内可能有多组 `"key": "value"`（JSON），按配对再打一遍。 */
    private static String maskJsonPairs(String line, McpCredentialScope scope, Set<String> fieldAllowlist) {
        Matcher m = JSON_PAIR.matcher(line);
        StringBuffer sb = new StringBuffer();
        boolean changed = false;
        while (m.find()) {
            if (!maskedValue(m.group(2), m.group(3), scope, fieldAllowlist) || MASK.equals(m.group(3))) {
                continue;
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + MASK + m.group(4)));
            changed = true;
        }
        if (!changed) {
            return line;
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String maskLine(String line, McpCredentialScope scope, Set<String> fieldAllowlist) {
        Matcher m = LINE.matcher(line);
        if (!m.matches() || !maskedValue(m.group(3), m.group(5), scope, fieldAllowlist)) {
            return line;
        }
        String value = m.group(5);
        if (value == null || value.isEmpty() || MASK.equals(value.trim())) {
            return line;
        }
        String quote = m.group(2);
        String maskedValue = quote.isEmpty() ? MASK : quote + MASK + quote;
        return m.group(1) + quote + m.group(3) + quote + m.group(4) + maskedValue + m.group(6);
    }
}

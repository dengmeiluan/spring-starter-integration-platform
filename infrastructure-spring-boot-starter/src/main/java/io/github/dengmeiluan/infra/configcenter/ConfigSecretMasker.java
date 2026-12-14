package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;

import java.util.Set;
import com.google.re2j.Matcher;
import com.google.re2j.Pattern;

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

    /** 行级 `key = value` / `key: value` / `"key": "value"`，容忍 YAML 列表前缀、数组下标、引号与结尾逗号（排除 `scheme://` 误拆）。 */
    private static final Pattern LINE = Pattern.compile(
            "^(\\s*(?:-\\s+)?)(['\"]?)([A-Za-z0-9_.\\-\\[\\]]+)['\"]?(\\s*(?:=|:)\\s*)(.*?)(\\s*,?\\s*)$");

    /** 同一行里出现多组 `"key": "value"` 的 JSON（行级匹配覆盖不到，单独再过一遍；值支持 `\"` 等转义）。 */
    private static final Pattern JSON_PAIR = Pattern.compile(
            "(\"([A-Za-z0-9_.\\-]+)\"\\s*:\\s*\")((?:[^\"\\\\]|\\\\.)*)(\")");

    /** 键名命中即视为凭据。宁可多打码：漏打是事故，多打只是不方便。 */
    private static final Pattern SECRET_KEY = Pattern.compile(
            "(?i).*(pass(word|wd)?|pwd|secret|token|access[._-]?key|secret[._-]?key"
                    + "|private[._-]?key|credential|authorization|api[._-]?key).*");
    private static final Pattern MASKED_SECRET_PLACEHOLDER = Pattern.compile(
            "(?i)(?:\\*{4,}|\\b(?:redacted|masked)\\b|(?:\\[|<|__|\\$\\{)(?:redacted|masked)(?:\\]|>|__|\\}))");

    /*
     * 2026-11-27 行为变更（生产实测驱动）：原实现的 {@code ^ro[._-]} 只读豁免已**移除**。
     * 起因：线上 `intl-prd` 实测 `rw_passwd=******` 但 `ro_passwd=tYYS…` **明文**——
     * 任何持 `infra:config:view` 的登录用户静默读原文即可拿到生产只读库口令。
     *
     * 原注释的理由（「与连接中心 READ_ONLY_PREFIX 放行同口径，避免两处矛盾」）不成立：
     * 连接中心显示只读口令是**显式动作**（allowedRevealFields 授权 + WARN 审计），而配置
     * 原文是**全量静默下发**——风险不对等。移除豁免不改连接中心显示能力（那是
     * InfrastructureSecretAccessPolicy 的独立链路），只是堵住配置面这条旁路。
     * 只读账号同样能读全库数据，仍属生产凭据，按用户红线「生产凭据最小扩散」一律打码。
     */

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
            "(?i)([?&;](user(name)?|pass(word|wd)?|pwd|secret|secret[._-]?key|client[._-]?secret"
                    + "|app[._-]?secret|token|access[._-]?token|auth[._-]?token|api[._-]?key"
                    + "|access[._-]?key|signature)="
                    + "|[a-z][a-z0-9+.-]*://[^/@:\\s]*:[^/@\\s]+@)");

    /** YAML 列表项中的独立 URL（无 key 前缀），允许尾部逗号或行内 `# 注释`，命中内嵌凭据时整值打码。 */
    private static final Pattern YAML_LIST_URL = Pattern.compile(
            "^(\\s*-\\s+)(['\"]?)([a-zA-Z][a-zA-Z0-9+.-]*://[^\\s'\"]+?)['\"]?(\\s*(?:,\\s*(?:#.*)?|\\s+#.*)?)$");

    /** JSON 数组 / 独立双引号字符串值（顺序逐串消费，排除带后置 `:` 的对象键名，支持 `\"` 转义）。 */
    private static final Pattern JSON_STANDALONE_STRING = Pattern.compile(
            "\"((?:[^\"\\\\]|\\\\.)*)\"(\\s*:)?");

    /** YAML 块标量头（`|` / `|-` / `|+` / `>` / `>-` / `>+`，可带缩进数字与 `# 注释`）。 */
    private static final Pattern YAML_BLOCK_SCALAR = Pattern.compile(
            "^\\s*[|>](?:[+-]\\d*|\\d+[+-]?)?(?:\\s+#.*)?\\s*$");

    /** YAML 列表项起始行判定（用于在 `- secretKey: |` 块内遇到同级 `-` 或同级键时退出块状态）。 */
    private static final Pattern YAML_DASH_START = Pattern.compile("^\\s*-\\s+.*");

    /** PEM 私钥块起止边界（含 PKCS#8/PKCS#1/EC/DSA/OPENSSH/ENCRYPTED/PGP PRIVATE KEY）。 */
    private static final Pattern PEM_PRIVATE_KEY_BEGIN = Pattern.compile(
            "-----BEGIN [A-Z0-9 ]*PRIVATE KEY(?: BLOCK)?-----");
    private static final Pattern PEM_PRIVATE_KEY_END = Pattern.compile(
            "-----END [A-Z0-9 ]*(?:PRIVATE )?KEY(?: BLOCK)?-----");
    private static final Pattern SCHEME_LINE = Pattern.compile("^\\s*[A-Za-z][A-Za-z0-9+.-]*://");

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
     * 键值对在指定档位下是否必须打码：键名命中（{@link #isMaskedKey}），或值内嵌 URL 凭据段
     * （{@link #URL_EMBEDDED_SECRET}：含 {@code scheme://user:pass@host}、{@code redis://:pass@host}、
     * {@code mongodb://user:pass@host}、{@code ?password=...} 等）。
     *
     * <p>2026-12-07 安全收口：FULL 档同样执行 {@link #URL_EMBEDDED_SECRET} 值检测，
     * 防止内嵌在 JDBC/Redis/MongoDB/AMQP 等连接串中的密码借非 password 键（如 {@code url}）泄露。</p>
     */
    private static boolean maskedValue(String key, String value, McpCredentialScope scope,
                                       Set<String> fieldAllowlist) {
        if (isMaskedKey(key, scope, fieldAllowlist)) {
            return true;
        }
        return containsInlineSecret(value);
    }

    private static boolean containsInlineSecret(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        if (URL_EMBEDDED_SECRET.matcher(value).find()) {
            return true;
        }
        return PEM_PRIVATE_KEY_BEGIN.matcher(value).find()
                && PEM_PRIVATE_KEY_END.matcher(value).find();
    }

    /**
     * 对单个键值对的值按 FULL 档做脱敏（用于结构化 KV diff 等已解析出键值结构的场景）。
     * 键名命中凭据或值内嵌 URL 凭据 → 整值替换为 {@value #MASK}；内嵌 JSON 密钥对与独立 URL 串同样打码。
     */
    public static String maskValue(String key, String rawValue) {
        if (rawValue == null || rawValue.isEmpty() || MASK.equals(rawValue.trim())) {
            return rawValue;
        }
        if (maskedValue(key, rawValue, McpCredentialScope.FULL, null)) {
            return MASK;
        }
        String result = maskJsonPairs(rawValue, McpCredentialScope.FULL, null);
        return maskStandaloneUrlStrings(result);
    }

    /** 返回脱敏后的文本（full 档语义）；无命中时原样返回（调用方可据此判断是否真的改动了内容）。 */
    public static String mask(String content) {
        return mask(content, McpCredentialScope.FULL);
    }

    /** True when a sensitive field contains the redaction placeholder rather than a credential value. */
    public static boolean containsMaskedSecretPlaceholder(String content) {
        if (content == null || content.isEmpty()) {
            return false;
        }
        int sensitiveBlockIndent = -1;
        for (String line : content.split("\\n", -1)) {
            String trimmed = line.trim();
            if (sensitiveBlockIndent >= 0) {
                if (trimmed.isEmpty()) {
                    continue;
                }
                int indentation = leadingWhitespace(line).length();
                if (indentation <= sensitiveBlockIndent) {
                    sensitiveBlockIndent = -1;
                } else if (MASKED_SECRET_PLACEHOLDER.matcher(line).find()) {
                    return true;
                } else {
                    continue;
                }
            }

            Matcher linePair = SCHEME_LINE.matcher(line).find() ? null : LINE.matcher(line);
            if (linePair != null && linePair.matches() && isSecretKey(linePair.group(3))) {
                String value = linePair.group(5);
                if (hasMaskedPlaceholder(value)
                        && (isSecretKey(linePair.group(3)) || URL_EMBEDDED_SECRET.matcher(value).find())) {
                    return true;
                }
                String trimmedValue = value == null ? "" : value.trim();
                if (trimmedValue.isEmpty() || YAML_BLOCK_SCALAR.matcher(trimmedValue).matches()) {
                    sensitiveBlockIndent = leadingWhitespace(line).length();
                }
            } else if (linePair != null && linePair.matches()
                    && URL_EMBEDDED_SECRET.matcher(linePair.group(5)).find()
                    && hasMaskedPlaceholder(linePair.group(5))) {
                return true;
            }

            Matcher jsonPair = JSON_PAIR.matcher(line);
            while (jsonPair.find()) {
                String value = jsonPair.group(3);
                if ((isSecretKey(jsonPair.group(2)) || URL_EMBEDDED_SECRET.matcher(value).find())
                        && hasMaskedPlaceholder(value)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasMaskedPlaceholder(String value) {
        return value != null && MASKED_SECRET_PLACEHOLDER.matcher(value).find();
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
        String[] rawLines = content.split("\n", -1);
        int yamlBlockStopIndent = -1;
        int yamlBlockKeyCol = -1;
        boolean inPemBlock = false;
        boolean inPropertiesContinuation = false;

        for (int i = 0; i < rawLines.length; i++) {
            if (i > 0) {
                out.append('\n');
            }
            String rawLine = rawLines[i];
            boolean hasCr = rawLine.endsWith("\r");
            String line = hasCr ? rawLine.substring(0, rawLine.length() - 1) : rawLine;
            String maskedLine = null;

            if (inPropertiesContinuation) {
                if (line.trim().isEmpty()) {
                    inPropertiesContinuation = false;
                    maskedLine = line;
                } else {
                    boolean continues = hasUnescapedTrailingBackslash(line);
                    maskedLine = leadingWhitespace(line) + MASK;
                    inPropertiesContinuation = continues;
                }
            } else if (yamlBlockStopIndent >= 0) {
                if (line.trim().isEmpty()) {
                    maskedLine = line;
                } else {
                    int indent = leadingWhitespace(line).length();
                    boolean stopsBlock = indent <= yamlBlockStopIndent
                            || (yamlBlockKeyCol >= 0 && indent <= yamlBlockKeyCol
                            && (YAML_DASH_START.matcher(line).matches() || LINE.matcher(line).matches()));
                    if (!stopsBlock) {
                        maskedLine = leadingWhitespace(line) + MASK;
                    } else {
                        yamlBlockStopIndent = -1;
                        yamlBlockKeyCol = -1;
                    }
                }
            }

            if (maskedLine == null && inPemBlock) {
                Matcher endMatch = PEM_PRIVATE_KEY_END.matcher(line);
                if (endMatch.find()) {
                    inPemBlock = false;
                    String beforeEnd = line.substring(0, endMatch.start());
                    String trimmedBefore = beforeEnd.trim();
                    if (!trimmedBefore.isEmpty() && !"\"".equals(trimmedBefore) && !"'".equals(trimmedBefore)) {
                        maskedLine = leadingWhitespace(beforeEnd) + MASK + line.substring(endMatch.start());
                    } else {
                        maskedLine = line;
                    }
                } else if (line.trim().isEmpty()) {
                    maskedLine = line;
                } else {
                    maskedLine = leadingWhitespace(line) + MASK;
                }
            }

            if (maskedLine == null) {
                Matcher headerCheck = LINE.matcher(line);
                if (headerCheck.matches()
                        && headerCheck.group(4).contains(":")
                        && YAML_BLOCK_SCALAR.matcher(headerCheck.group(5)).matches()
                        && isMaskedKey(headerCheck.group(3), effective, fieldAllowlist)) {
                    String prefix = headerCheck.group(1);
                    int dashIdx = prefix.indexOf('-');
                    if (dashIdx >= 0) {
                        yamlBlockStopIndent = dashIdx;
                        yamlBlockKeyCol = prefix.length();
                    } else {
                        yamlBlockStopIndent = prefix.length();
                        yamlBlockKeyCol = -1;
                    }
                    maskedLine = line;
                }
            }

            if (maskedLine == null) {
                if (headerCheckContinuationProperties(line, effective, fieldAllowlist)) {
                    maskedLine = maskLine(line, effective, fieldAllowlist);
                    inPropertiesContinuation = true;
                } else {
                    Matcher pemBegin = PEM_PRIVATE_KEY_BEGIN.matcher(line);
                    if (pemBegin.find() && !PEM_PRIVATE_KEY_END.matcher(line).find()) {
                        inPemBlock = true;
                        String tail = line.substring(pemBegin.end());
                        if (hasHarmfulPemTail(tail)) {
                            maskedLine = line.substring(0, pemBegin.end()) + MASK;
                        } else {
                            maskedLine = line;
                        }
                    } else {
                        String afterLine = maskLine(line, effective, fieldAllowlist);
                        String afterPairs = maskJsonPairs(afterLine, effective, fieldAllowlist);
                        maskedLine = maskStandaloneUrlStrings(afterPairs);
                        if (PEM_PRIVATE_KEY_BEGIN.matcher(maskedLine).find()
                                && PEM_PRIVATE_KEY_END.matcher(maskedLine).find()) {
                            maskedLine = maskInlinePemBody(maskedLine);
                        }
                    }
                }
            }

            out.append(maskedLine);
            if (hasCr) {
                out.append('\r');
            }
        }
        return out.toString();
    }

    private static boolean headerCheckContinuationProperties(
            String line, McpCredentialScope scope, Set<String> fieldAllowlist) {
        if (!hasUnescapedTrailingBackslash(line)) {
            return false;
        }
        Matcher m = SCHEME_LINE.matcher(line).find() ? null : LINE.matcher(line);
        if (m == null || !m.matches() || !m.group(4).contains("=")) {
            return false;
        }
        return maskedValue(m.group(3), m.group(5), scope, fieldAllowlist) && !isAlreadyMasked(m.group(5));
    }

    private static boolean hasUnescapedTrailingBackslash(String line) {
        if (line == null || line.isEmpty()) {
            return false;
        }
        int count = 0;
        for (int i = line.length() - 1; i >= 0 && line.charAt(i) == '\\'; i--) {
            count++;
        }
        return (count & 1) == 1;
    }

    private static String leadingWhitespace(String line) {
        int i = 0;
        while (i < line.length() && Character.isWhitespace(line.charAt(i))) {
            i++;
        }
        return i == 0 ? "" : line.substring(0, i);
    }

    private static boolean hasHarmfulPemTail(String tail) {
        String trimmed = tail == null ? "" : tail.trim();
        if (trimmed.isEmpty() || "\\".equals(trimmed) || "|".equals(trimmed)
                || "\"".equals(trimmed) || "'".equals(trimmed) || ",".equals(trimmed)) {
            return false;
        }
        return !trimmed.startsWith("#");
    }

    private static String maskInlinePemBody(String line) {
        Matcher begin = PEM_PRIVATE_KEY_BEGIN.matcher(line);
        Matcher end = PEM_PRIVATE_KEY_END.matcher(line);
        if (begin.find() && end.find() && end.start() >= begin.end()) {
            return line.substring(0, begin.end()) + MASK + line.substring(end.start());
        }
        return line;
    }

    /** JSON 数组元素或独立双引号 URL 字符串（无 `"key":` 前缀）：命中内嵌凭据或单行 PEM 私钥时替换为 `"******"`。 */
    private static String maskStandaloneUrlStrings(String line) {
        Matcher m = JSON_STANDALONE_STRING.matcher(line);
        StringBuffer sb = new StringBuffer();
        boolean changed = false;
        while (m.find()) {
            // 紧随 `:` 的是 JSON 对象键名，原样跳过（不干扰后续值串起止配对）
            if (m.group(2) != null) {
                continue;
            }
            String inner = m.group(1);
            if (MASK.equals(inner.trim()) || !containsInlineSecret(inner)) {
                continue;
            }
            m.appendReplacement(sb, Matcher.quoteReplacement("\"" + MASK + "\""));
            changed = true;
        }
        if (!changed) {
            return line;
        }
        m.appendTail(sb);
        return sb.toString();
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
        Matcher listUrl = YAML_LIST_URL.matcher(line);
        if (listUrl.matches()) {
            if (URL_EMBEDDED_SECRET.matcher(listUrl.group(3)).find()) {
                String quote = listUrl.group(2);
                String masked = quote.isEmpty() ? MASK : quote + MASK + quote;
                return listUrl.group(1) + masked + listUrl.group(4);
            }
            return line;
        }
        // RE2J intentionally has no look-around. Keep the old `:(?!//)` boundary
        // by excluding URI scheme lines before applying the linear-time key matcher.
        Matcher m = SCHEME_LINE.matcher(line).find() ? null : LINE.matcher(line);
        if (m == null || !m.matches() || !maskedValue(m.group(3), m.group(5), scope, fieldAllowlist)) {
            return line;
        }
        String quote = m.group(2);
        String value = m.group(5);
        // 同一行含多组 JSON 键值对时交由 maskJsonPairs 逐对脱敏，避免吞掉后半行非秘钥键
        if ("\"".equals(quote) && value != null && value.trim().startsWith("\"") && countJsonPairs(line) > 1) {
            return line;
        }
        // `"webhooks": ["https://u:p@h", "https://safe"]`：非凭据键的 JSON 数组交由独立字符串 pass 精准打码
        String trimmedVal = value == null ? "" : value.trim();
        if ("\"".equals(quote) && trimmedVal.startsWith("[") && !isMaskedKey(m.group(3), scope, fieldAllowlist)) {
            String candidate = maskStandaloneUrlStrings(line);
            if (!candidate.equals(line) && !URL_EMBEDDED_SECRET.matcher(candidate).find()) {
                return candidate;
            }
        }
        if (isAlreadyMasked(value)) {
            return line;
        }
        String maskedValue = quote.isEmpty() ? MASK : quote + MASK + quote;
        return m.group(1) + quote + m.group(3) + quote + m.group(4) + maskedValue + m.group(6);
    }

    private static int countJsonPairs(String line) {
        Matcher m = JSON_PAIR.matcher(line);
        int count = 0;
        while (m.find()) {
            count++;
            if (count > 1) {
                return count;
            }
        }
        return count;
    }

    private static boolean isAlreadyMasked(String value) {
        if (value == null) {
            return false;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty() || MASK.equals(trimmed)) {
            return true;
        }
        return ("\"" + MASK + "\"").equals(trimmed) || ("'" + MASK + "'").equals(trimmed);
    }
}

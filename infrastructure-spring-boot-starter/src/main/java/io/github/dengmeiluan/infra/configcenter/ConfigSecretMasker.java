package io.github.dengmeiluan.infra.configcenter;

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

    private ConfigSecretMasker() {
    }

    /**
     * 键名是否属于「必须打码」的凭据。
     *
     * <p>判定用**最后一段**而不是整串：配置键普遍带命名空间前缀
     * （{@code public.mysql_innodealing_conn.ro_passwd}），按整串匹配会让
     * {@code ro_} 的只读豁免永远命中不了。
     */
    public static boolean isSecretKey(String key) {
        if (key == null) {
            return false;
        }
        String leaf = key;
        int dot = key.lastIndexOf('.');
        if (dot >= 0 && dot < key.length() - 1) {
            leaf = key.substring(dot + 1);
        }
        if (READ_ONLY_KEY.matcher(leaf).matches()) {
            return false;
        }
        return SECRET_KEY.matcher(key).matches();
    }

    /** 返回脱敏后的文本；无命中时原样返回（调用方可据此判断是否真的改动了内容）。 */
    public static String mask(String content) {
        if (content == null || content.isEmpty()) {
            return content;
        }
        StringBuilder out = new StringBuilder(content.length());
        String[] lines = content.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                out.append('\n');
            }
            out.append(maskJsonPairs(maskLine(lines[i])));
        }
        return out.toString();
    }

    /** 行内可能有多组 `"key": "value"`（JSON），按配对再打一遍。 */
    private static String maskJsonPairs(String line) {
        Matcher m = JSON_PAIR.matcher(line);
        StringBuffer sb = new StringBuffer();
        boolean changed = false;
        while (m.find()) {
            if (!isSecretKey(m.group(2)) || MASK.equals(m.group(3))) {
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

    private static String maskLine(String line) {
        Matcher m = LINE.matcher(line);
        if (!m.matches() || !isSecretKey(m.group(3))) {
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

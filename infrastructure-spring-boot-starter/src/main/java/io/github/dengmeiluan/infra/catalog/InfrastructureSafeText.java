package io.github.dengmeiluan.infra.catalog;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 文本形态判定工具（2026-11-21 波10 起跨包复用：MCP 审计 argsDigest 与日志脱敏族）。
 * 类此前 package-private，public 化只为让 {@link #isCredentialShaped} 单一事实源
 * 跨包生效——在调用方复制正则才是更大的面。
 */
public final class InfrastructureSafeText {

    private static final Pattern URL_PATTERN = Pattern.compile(
            "(?i)^[a-z][a-z0-9+.-]*://.*$");
    private static final Pattern USERINFO_PATTERN = Pattern.compile(
            ".*[^\\s/:]+:[^\\s@]+@[^\\s]+.*");
    private static final Pattern CREDENTIAL_PATTERN = Pattern.compile(
            "(?i).*(?:^|[?&;\\s])(?:password|passwd|pwd|token|secret|credential|access[_-]?key|username|user)\\s*[:=].*");
    /**
     * 2026-11-22 波10 R186（兵蚁「宽词误报」清尾）：解析器语法错误的**固定搭配**——
     * {@code unexpected token: '}'} / {@code unknown token 'SELECT'} 家族。token 在
     * 这些搭配里指**语法符号**（表达式/SQL 求值器的高频报错文案），不是凭据；不豁免的
     * 话整条文案被 {@code ***} 吞掉，语法错误现场（哪个符号、哪一行）一起丢失。
     * 只豁免「限定词+token+[:=]」这个搭配点本身：同串若还有真凭据形态
     * （如 {@code unexpected token: '}', password=x}），剥掉搭配后 CREDENTIAL_PATTERN
     * 仍命中——宁可多吞不少吞的保守方向不变。
     */
    private static final Pattern PARSER_TOKEN_PHRASE = Pattern.compile(
            "(?i)(?:unexpected|unknown|unrecognized)\\s+token\\s*[:=]");
    private static final Pattern CREDENTIAL_KEY_PATTERN = Pattern.compile(
            ".*(password|passwd|pwd|token|secret|credential|access[_-]?key|username|user).*");

    private InfrastructureSafeText() {
    }

    static String normalize(String value) {
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFC);
    }

    static boolean isUrl(String value) {
        return URL_PATTERN.matcher(value).matches();
    }

    static boolean hasUserInfo(String value) {
        return USERINFO_PATTERN.matcher(value).matches();
    }

    /**
     * 值是否呈凭据形态（{@code passwd=xxx} / {@code password: xxx} 等）——键名判定之外的双保险。
     *
     * <p>2026-11-22 R186：先剥掉解析器语法错误搭配（{@link #PARSER_TOKEN_PHRASE}）再判
     * ——token 一词在 {@code unexpected token:} 里是语法符号不是凭据（宽词误报的唯一
     * 实测形态；{@code user} 一词经同批语料验证无误报——「user guide:」等形态因词后
     * 必须紧跟 {@code :=} 天然不命中，JDBC {@code user=root} 是账号坐标、按判例该吞）。
     */
    public static boolean isCredentialShaped(String value) {
        String candidate = value == null ? ""
                : PARSER_TOKEN_PHRASE.matcher(value).replaceAll(" ");
        return CREDENTIAL_PATTERN.matcher(candidate).matches();
    }

    /**
     * 日志文案兜底（2026-11-21 波10 R182）：呈凭据形态的文案整值 {@code ***}，普通报文
     * 原样——日志族的 WARN/ERROR 文案此前直接拼 {@code ex.getMessage()}（MySQL 的
     * {@code Access denied ... (using password: YES)}、Nacos SDK 的 serverAddr/userName
     * 坐标整条进日志）；堆栈本身无凭据（throwable 参数不动），<b>文案才有</b>。
     */
    public static String maskCredentialShaped(String value) {
        return value != null && isCredentialShaped(value) ? "***" : value;
    }

    static boolean isCredentialKey(String value) {
        return CREDENTIAL_KEY_PATTERN.matcher(normalize(value).toLowerCase(Locale.ROOT)).matches();
    }

    static boolean hasIsoControl(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }
}

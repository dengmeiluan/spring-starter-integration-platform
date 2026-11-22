package io.github.dengmeiluan.infra.mcp.key;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 凭据字段目录（2026-11-21 字段级 allowlist）：连接行 {@code detailFields} 键的
 * <b>合法全集 + 三族分组 + 密码类拒绝清单</b>，供签发/改口径校验、口径试算
 * （scope-preview）与（未来）前端选项下发共用一份真相。
 *
 * <p><b>为什么要有目录而不是任由调用方写字符串</b>：allowlist 是白名单语义，
 * 白名单拼错一个键名不会报错、只会静默少放行一个字段——而「以为给了 url、
 * 实际写成 urls」在面板上表现为「怎么都放不出来」，排障无从下手。校验层
 * （{@code McpKeyService}）用 {@link #isAllowableField} 把未知字段挡成 400 并回显
 * 合法全集，目录就是那套全集的唯一出处。
 *
 * <p><b>键全集从哪来</b>：各 {@code *ConnectionParser} 落进 {@code safeFields} 的键
 * 并集（parser 决定「什么是坐标/账号」，本目录只做分组与拒绝，不发明新键）。
 * 三族分组决定 allowlist 交集后的摘要归零判据（见 {@link McpCredentialPolicy}）：
 * <ul>
 *   <li>{@link #ENDPOINT_FIELDS}：连接坐标族——allowlist 与该族交集为空时
 *       {@code endpointSummary} 置 null；</li>
 *   <li>{@link #PRINCIPAL_FIELDS}：账号族（AK 属账号不属密码：用户诉求是
 *       「最多能查到连接串/账号」，AK/SK 对里的 AK 就是账号）——交集为空时
 *       {@code principalSummary} 置 null；</li>
 *   <li>{@link #OTHER_FIELDS}：其余描述性字段（库名/凭据模式/集成类型），
 *       只参与交集过滤，不影响两个摘要。</li>
 * </ul>
 *
 * <p><b>密码类拒绝清单</b>：{@link #SECRET_FIELD_PATTERN}（词汇表与
 * {@code ConfigSecretMasker#SECRET_KEY} 同族，但刻意**不含** accessKey——那是账号）。
 * 密码类字段任何档、任何 allowlist 都不可见：校验层直接拒绝它进 allowlist
 * （400 带合法全集），而不是「收下但运行期当没看见」——静默忽略会让签发人
 * 以为密码可见性被精确控制了。
 */
public final class McpKeyFieldCatalog {

    /**
     * 连接坐标族：url/endpoint/endpointHost/host/port/scheme/addresses/uris/bucket/
     * proxyPort/roHost/ssl/virtualHost/namesrvaddr/namespace/serviceName（virtualHost 起
     * 来自 RabbitMQ/RocketMQ/Oracle parser 的实际 safeFields 键；endpoint 为
     * ServiceIntegrationConnectionParser OSS/阿里云分支 properties.put("endpoint", safeUrl)
     * 的真实产出键——波11 档内明细语义暴露的目录缺口）。
     */
    public static final Set<String> ENDPOINT_FIELDS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList(
                    "url", "endpoint", "endpointHost", "host", "port", "scheme", "addresses",
                    "uris", "bucket", "proxyPort", "roHost", "ssl",
                    "virtualHost", "namesrvaddr", "namespace", "serviceName")));

    /** 账号族：username/rwUser/roUser/accessKey/accesskey（RocketMQ 小写形态）。 */
    public static final Set<String> PRINCIPAL_FIELDS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList(
                    "username", "rwUser", "roUser", "accessKey", "accesskey")));

    /** 其余描述性字段：库名/凭据模式/集成类型。 */
    public static final Set<String> OTHER_FIELDS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList(
                    "database", "credentialMode", "integrationType")));

    /**
     * 合法字段全集（= 三族并集；声明序即展示序：坐标族 → 账号族 → 其他）。
     * 报错消息与前端选项下发都用它，不各拼各的。
     */
    private static final List<String> ALL_FIELDS;

    static {
        LinkedHashSet<String> all = new LinkedHashSet<String>();
        all.addAll(ENDPOINT_FIELDS);
        all.addAll(PRINCIPAL_FIELDS);
        all.addAll(OTHER_FIELDS);
        ALL_FIELDS = Collections.unmodifiableList(new ArrayList<String>(all));
    }

    /**
     * 密码类字段拒绝模式：password/passwd/pwd/secret…/token/apiKey/credential/
     * authorization/privateKey 子串命中即拒（词汇表与 ConfigSecretMasker.SECRET_KEY
     * 同族；accessKey 刻意不在内——AK 是账号，SK（含 secret 子串）才是密码）。
     */
    private static final Pattern SECRET_FIELD_PATTERN = Pattern.compile(
            "(?i).*(pass(word|wd)?|pwd|secret|token|api[._-]?key|credential"
                    + "|authorization|private[._-]?key).*");

    private McpKeyFieldCatalog() {
    }

    /** 合法字段全集（只读副本，声明序即展示序）。 */
    public static List<String> allFields() {
        return ALL_FIELDS;
    }

    /** 该字段是否可进 allowlist：在全集内且非密码类。 */
    public static boolean isAllowableField(String field) {
        return field != null && ALL_FIELDS.contains(field);
    }

    /** 该字段是否密码类（任何档/任何 allowlist 都不可见，校验层据此 400）。 */
    public static boolean isSecretField(String field) {
        return field != null && SECRET_FIELD_PATTERN.matcher(field).matches();
    }

    /** 字段所属族（"endpoint" / "principal" / "other"；未知返回 null）。 */
    public static String familyOf(String field) {
        if (field == null) {
            return null;
        }
        if (ENDPOINT_FIELDS.contains(field)) {
            return "endpoint";
        }
        if (PRINCIPAL_FIELDS.contains(field)) {
            return "principal";
        }
        if (OTHER_FIELDS.contains(field)) {
            return "other";
        }
        return null;
    }

    /** 合法全集的展示串（报错消息用，「前->后」审计串不用它——那里只回显实际值）。 */
    public static String describeAllFields() {
        return ALL_FIELDS.toString();
    }
}

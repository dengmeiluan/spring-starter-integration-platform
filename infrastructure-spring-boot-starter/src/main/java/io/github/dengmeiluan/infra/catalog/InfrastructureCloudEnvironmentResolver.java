package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 云资源「运行环境 vs 账号凭据环境」共享解析器。
 *
 * <p>背景：单云账号（如 {@code tencent-prod-*} / {@code aliyun-prod-*}）往往同时托管
 * {@code qa2-rmq-5-tx}、{@code uat2-rmq-5-tx}、{@code prd-rmq-price} 等多环境实例。
 * 来源登记只写云账号环境（{@code prod}），导致按 {@code ?environment=uat/qa} 查面板
 * 503 {@code SOURCE_DISABLED}、按 {@code ?environment=prod} 误选中 {@code qa2-*} 实例。</p>
 *
 * <p>本解析器将两类语义显式分离：
 * <ul>
 *   <li>{@link #effectiveEnvironment}：实例真实承载的业务环境（云标签 → 实例名正则 → 登记环境）；</li>
 *   <li>{@link #credentialEnvironment}：调用云 OpenAPI 鉴权所需的 AK/SK 账号环境
 *       （优先 {@code safeAttributes.cloudAccountEnv}，回退登记环境）。</li>
 * </ul>
 * </p>
 */
public final class InfrastructureCloudEnvironmentResolver {

    public static final String CLOUD_ACCOUNT_ENV_KEY = "cloudAccountEnv";

    /** 目录与 SQL 校验合法的 4 个规范环境（有序，与 logical_group 环境排序一致）。 */
    public static final List<String> CANONICAL_CATALOG_ENVIRONMENTS =
            Collections.unmodifiableList(Arrays.asList("dev", "qa", "uat", "prod"));

    private static final Set<String> CANONICAL_CATALOG_ENVIRONMENT_SET =
            Collections.unmodifiableSet(new LinkedHashSet<String>(CANONICAL_CATALOG_ENVIRONMENTS));

    private static final Pattern INSTANCE_ENV_PATTERN = Pattern.compile(
            "(^|[^a-z])(uat|qa|sit|test|dev|prd|prod)([0-9]*)([^a-z]|$)");

    private InfrastructureCloudEnvironmentResolver() {
    }

    /**
     * 解析实例真实生效环境：
     * <ol>
     *   <li>优先检查 {@code safeAttributes} 中的云标签（{@code env} / {@code environment} / {@code stage}）；</li>
     *   <li>其次按词边界正则从 {@code instanceName} 提取环境前缀/词元；</li>
     *   <li>最后回退到规范化后的 {@code registeredEnv}。</li>
     * </ol>
     */
    public static String effectiveEnvironment(
            String registeredEnv,
            String instanceName,
            Map<String, String> safeAttributes) {
        String inferred = inferredEnvironment(instanceName, safeAttributes);
        if (inferred != null) {
            return inferred;
        }
        return normalizeEnvironment(registeredEnv);
    }

    /**
     * 仅基于云标签和实例名推断环境（不回退到 {@code registeredEnv}）；
     * 返回 {@code null} 表示无法从标签或实例名确定环境（需回退登记环境）。
     */
    public static String inferredEnvironment(
            String instanceName,
            Map<String, String> safeAttributes) {
        String fromTags = fromCloudTags(safeAttributes);
        if (fromTags != null) {
            return fromTags;
        }
        return fromInstanceName(instanceName);
    }

    /**
     * 面向资源目录入库的 fail-closed 环境解析（强制收口到 {@code dev/qa/uat/prod} 四规范环境）：
     * <ol>
     *   <li>规范化云账号凭据域 {@code accountEnv}；</li>
     *   <li>基于云标签与实例名调用 {@link #inferredEnvironment} 推断业务环境；</li>
     *   <li><b>Fail-Closed 生产红线</b>：若 {@code accountEnv} 不是 {@code "prod"}（即 dev/qa/uat），
     *       即使实例名/标签含 {@code prd}/{@code prod}，绝不允许提升为 {@code "prod"}，直接回退 {@code accountEnv}；</li>
     *   <li>若推断结果为 {@code "test"}（如 {@code sit-*} / {@code test-*}），安全映射为 {@code "qa"}
     *       以通过目录身份校验与 SQL 规范环境约束；无推断线索时回退 {@code accountEnv}。</li>
     * </ol>
     */
    public static String resolvedCatalogEnvironment(
            String accountEnv,
            String instanceName,
            Map<String, String> safeAttributes) {
        String normalizedAccount = normalizeEnvironment(accountEnv);
        String fallback = "test".equals(normalizedAccount) ? "qa" : normalizedAccount;
        String inferred = inferredEnvironment(instanceName, safeAttributes);
        if (inferred == null) {
            return fallback;
        }
        String catalogInferred = "test".equals(inferred) ? "qa" : inferred;
        if (!"prod".equals(normalizedAccount) && "prod".equals(catalogInferred)) {
            return fallback;
        }
        if (CANONICAL_CATALOG_ENVIRONMENT_SET.contains(catalogInferred)) {
            return catalogInferred;
        }
        return fallback;
    }

    /**
     * 判断是否为多环境企业主云账号：凭据域挂在 {@code prod} 且 {@code instanceIds} 留空（通配纳管全部实例）。
     * 这类单云账号通常同时托管 dev/qa/uat/prod 多环境实例，允许各环境扫描轮次按实例真实环境分别认领。
     */
    public static boolean isMultiEnvironmentCloudAccount(
            String accountEnv,
            Collection<String> instanceIds) {
        return "prod".equals(normalizeEnvironment(accountEnv))
                && (instanceIds == null || instanceIds.isEmpty());
    }

    /** 是否属于资源目录合法的 4 个规范环境（dev/qa/uat/prod）。 */
    public static boolean isCanonicalCatalogEnvironment(String environment) {
        return environment != null && CANONICAL_CATALOG_ENVIRONMENT_SET.contains(environment);
    }

    public static String effectiveEnvironment(InfrastructureResourceLocationVO location) {
        if (location == null) {
            return null;
        }
        return effectiveEnvironment(
                location.getEnvironment(),
                location.getInstanceName(),
                location.getSafeAttributes());
    }

    public static String effectiveEnvironment(InfrastructureSource source) {
        if (source == null) {
            return null;
        }
        return effectiveEnvironment(
                source.getEnvironment(),
                source.getInstanceName(),
                source.getSafeAttributes());
    }

    public static String effectiveEnvironment(
            InfrastructureResourceCatalog row,
            Map<String, String> parsedSafeAttributes) {
        if (row == null) {
            return null;
        }
        return effectiveEnvironment(
                row.getEnvironment(),
                row.getInstanceName(),
                parsedSafeAttributes);
    }

    /**
     * 返回调用云 OpenAPI 鉴权使用的云账号环境：
     * 优先读取 {@code safeAttributes.get("cloudAccountEnv")}，缺席则回退 {@code registeredEnv}。
     */
    public static String credentialEnvironment(
            String registeredEnv,
            Map<String, String> safeAttributes) {
        if (safeAttributes != null) {
            String accountEnv = safeAttributes.get(CLOUD_ACCOUNT_ENV_KEY);
            String normalized = normalizeEnvironment(accountEnv);
            if (normalized != null) {
                return normalized;
            }
        }
        return normalizeEnvironment(registeredEnv);
    }

    public static String credentialEnvironment(InfrastructureSource source) {
        if (source == null) {
            return null;
        }
        return credentialEnvironment(source.getEnvironment(), source.getSafeAttributes());
    }

    public static String credentialEnvironment(InfrastructureResourceLocationVO location) {
        if (location == null) {
            return null;
        }
        return credentialEnvironment(location.getEnvironment(), location.getSafeAttributes());
    }

    /**
     * 规范化环境名：去空白、转小写，并将 {@code prd}/{@code production} 归一为 {@code prod}，
     * {@code sit} 归一为 {@code test}。空白或 {@code null} 返回 {@code null}。
     */
    public static String normalizeEnvironment(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) {
            return null;
        }
        return mapToken(trimmed);
    }

    private static String fromCloudTags(Map<String, String> safeAttributes) {
        if (safeAttributes == null || safeAttributes.isEmpty()) {
            return null;
        }
        String[] tagKeys = {"env", "environment", "stage"};
        for (String key : tagKeys) {
            String direct = safeAttributes.get(key);
            String resolved = resolveTagValue(direct);
            if (resolved != null) {
                return resolved;
            }
        }
        for (Map.Entry<String, String> entry : safeAttributes.entrySet()) {
            String k = entry.getKey();
            if (k == null) {
                continue;
            }
            String lowerKey = k.trim().toLowerCase(Locale.ROOT);
            if ("env".equals(lowerKey) || "environment".equals(lowerKey) || "stage".equals(lowerKey)) {
                String resolved = resolveTagValue(entry.getValue());
                if (resolved != null) {
                    return resolved;
                }
            }
        }
        return null;
    }

    private static String resolveTagValue(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) {
            return null;
        }
        if ("uat".equals(trimmed) || "qa".equals(trimmed) || "sit".equals(trimmed)
                || "test".equals(trimmed) || "dev".equals(trimmed)
                || "prd".equals(trimmed) || "prod".equals(trimmed)
                || "production".equals(trimmed)) {
            return mapToken(trimmed);
        }
        return fromInstanceName(trimmed);
    }

    private static String fromInstanceName(String instanceName) {
        if (instanceName == null) {
            return null;
        }
        String lower = instanceName.trim().toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) {
            return null;
        }
        Matcher matcher = INSTANCE_ENV_PATTERN.matcher(lower);
        if (!matcher.find()) {
            return null;
        }
        return mapToken(matcher.group(2));
    }

    private static String mapToken(String token) {
        if ("prd".equals(token) || "prod".equals(token) || "production".equals(token)) {
            return "prod";
        }
        if ("sit".equals(token) || "test".equals(token)) {
            return "test";
        }
        return token;
    }
}

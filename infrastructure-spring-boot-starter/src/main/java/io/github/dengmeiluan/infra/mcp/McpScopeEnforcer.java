package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * MCP v2 统一作用域与安全隔离执行器（单一 choke point）。
 *
 * <p>集中收口：
 * <ol>
 *   <li>环境作用域交集裁剪：{@code effectiveEnvs = intersect(policy.environments, requestedEnvs)}，
 *       若策略已限定环境且交集为空，fail-closed 抛 {@code SCOPE_FORBIDDEN (-32003)}；</li>
 *   <li>命名空间与环境双向校验：圈定 {@code environments} 的 Key 同样禁止跨环境读 Nacos 命名空间
 *       （自动推断 {@code prd/prod/production -> prod}, {@code uat -> uat}, {@code qa/test/sit -> qa}, {@code dev -> dev}）；</li>
 *   <li>非生产写门禁：统一校验 {@code allowWrite=true} 与禁止写入 {@code prod/prd/production/public}。</li>
 * </ol>
 */
public final class McpScopeEnforcer {

    private static final Set<String> PROD_MARKERS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList("prod", "prd", "production", "online", "release", "pro")));

    private McpScopeEnforcer() {
    }

    public static McpCredentialPolicy policyOf(McpPrincipal principal) {
        return principal == null ? McpCredentialPolicy.FULL_POLICY : principal.getCredentialPolicy();
    }

    /**
     * 计算有效环境列表：{@code intersect(policy.environments, requestedEnvs)}。
     *
     * @return {@code null} 表示调用方与 Key 均未限定环境；非空 List 表示应下推到查询层的有效环境集合
     * @throws McpException 当 Key 限制了环境且与请求环境交集为空时抛 {@code SCOPE_FORBIDDEN (-32003)}
     */
    public static List<String> intersectEnvironments(McpPrincipal principal, Collection<String> requestedEnvs) {
        Set<String> policyEnvs = policyOf(principal).getEnvironments();
        List<String> req = normalizeEnvs(requestedEnvs);
        if (policyEnvs == null || policyEnvs.isEmpty()) {
            return req.isEmpty() ? null : req;
        }
        if (req.isEmpty()) {
            return new ArrayList<String>(policyEnvs);
        }
        List<String> intersected = new ArrayList<String>();
        for (String env : req) {
            if (policyEnvs.contains(env)) {
                intersected.add(env);
            }
        }
        if (intersected.isEmpty()) {
            throw scopeForbidden("请求环境 " + req + " 与当前 Key 允许的环境作用域 " + policyEnvs + " 无交集");
        }
        return intersected;
    }

    /** Require an explicit non-empty environment list for MCP actions whose scope can expand to all environments. */
    public static List<String> requireExplicitEnvironments(
            McpPrincipal principal, Collection<String> requestedEnvs, String actionLabel) {
        List<String> normalized = normalizeEnvs(requestedEnvs);
        if (normalized.isEmpty()) {
            throw McpException.forbidden(actionLabel
                    + " 必须显式提供非空 environments，拒绝默认展开到全环境");
        }
        return intersectEnvironments(principal, normalized);
    }

    /**
     * 校验单个环境是否在 Key 允许范围内。
     */
    public static void requireEnvironmentAllowed(McpPrincipal principal, String environment) {
        if (environment == null || environment.trim().isEmpty()) {
            return;
        }
        String norm = normalizeEnv(environment);
        if (!isEnvironmentAllowed(principal, norm)) {
            throw scopeForbidden("环境 \"" + environment + "\" 不在当前 Key 允许的环境作用域 "
                    + policyOf(principal).getEnvironments() + " 内");
        }
    }

    /**
     * 判断行/资源所属环境是否对当前 Key 可见（fail-closed：限制了环境但行环境为空时不可见）。
     */
    public static boolean isEnvironmentAllowed(McpPrincipal principal, String environment) {
        McpCredentialPolicy policy = policyOf(principal);
        Set<String> allowed = policy.getEnvironments();
        if (allowed == null || allowed.isEmpty()) {
            return true;
        }
        if (environment == null || environment.trim().isEmpty()) {
            return false;
        }
        return allowed.contains(normalizeEnv(environment));
    }

    /**
     * 校验 Nacos 命名空间是否同时通过 Key 的 {@code namespaces} 作用域与 {@code environments} 作用域。
     */
    public static void requireNamespaceAllowed(McpPrincipal principal, String namespaceId, String mappedEnvironment) {
        McpCredentialPolicy policy = policyOf(principal);
        if (namespaceId != null && !namespaceId.trim().isEmpty() && !policy.namespaceAllowed(namespaceId.trim())) {
            throw scopeForbidden("命名空间 \"" + namespaceId + "\" 不在当前 Key 允许的 namespaces 作用域 "
                    + policy.getNamespaces() + " 内");
        }
        String effectiveEnv = (mappedEnvironment != null && !mappedEnvironment.trim().isEmpty())
                ? normalizeEnv(mappedEnvironment)
                : inferEnvironmentFromNamespace(namespaceId);
        if (policy.getEnvironments() != null && !policy.getEnvironments().isEmpty()) {
            if (effectiveEnv == null || !policy.getEnvironments().contains(effectiveEnv)) {
                throw scopeForbidden("命名空间 \"" + namespaceId + "\"（环境=" + (effectiveEnv == null ? "unknown" : effectiveEnv)
                        + "）不在当前 Key 允许的环境作用域 " + policy.getEnvironments() + " 内");
            }
        }
    }

    /**
     * 判断命名空间是否对当前 Key 可见（供列表/搜索过滤使用）。
     */
    public static boolean isNamespaceAllowed(McpPrincipal principal, String namespaceId, String mappedEnvironment) {
        McpCredentialPolicy policy = policyOf(principal);
        if (namespaceId != null && !namespaceId.trim().isEmpty() && !policy.namespaceAllowed(namespaceId.trim())) {
            return false;
        }
        if (policy.getEnvironments() != null && !policy.getEnvironments().isEmpty()) {
            String effectiveEnv = (mappedEnvironment != null && !mappedEnvironment.trim().isEmpty())
                    ? normalizeEnv(mappedEnvironment)
                    : inferEnvironmentFromNamespace(namespaceId);
            return effectiveEnv != null && policy.getEnvironments().contains(effectiveEnv);
        }
        return true;
    }

    /**
     * 计算有效命名空间列表（{@code intersect(policy.namespaces, requested)}）。
     */
    public static List<String> intersectNamespaces(McpPrincipal principal, Collection<String> requestedNamespaces) {
        Set<String> policyNs = policyOf(principal).getNamespaces();
        List<String> req = new ArrayList<String>();
        if (requestedNamespaces != null) {
            for (String ns : requestedNamespaces) {
                if (ns != null && !ns.trim().isEmpty()) {
                    req.add(ns.trim());
                }
            }
        }
        if (policyNs == null || policyNs.isEmpty()) {
            return req.isEmpty() ? null : req;
        }
        if (req.isEmpty()) {
            return new ArrayList<String>(policyNs);
        }
        List<String> intersected = new ArrayList<String>();
        for (String ns : req) {
            if (policyNs.contains(ns)) {
                intersected.add(ns);
            }
        }
        if (intersected.isEmpty()) {
            throw scopeForbidden("请求命名空间 " + req + " 与当前 Key 允许的 namespaces " + policyNs + " 无交集");
        }
        return intersected;
    }

    /**
     * 写操作统一安全门禁：校验 {@code allowWrite=true}、显式 {@code confirm=true}、环境作用域及硬禁生产/public 写入。
     */
    public static void requireNonProdWrite(McpPrincipal principal, String environment,
                                           String namespaceId, boolean confirm, String actionLabel) {
        if (principal == null || !principal.isAllowWrite()) {
            throw McpException.forbidden("WRITE_FORBIDDEN: 当前 MCP Key 未开启写权限（allowWrite=false），禁止执行 " + actionLabel);
        }
        if (!confirm) {
            Map<String, Object> data = new LinkedHashMap<String, Object>();
            data.put("errorCode", "CONFIRM_REQUIRED");
            throw new McpException(-32602, "CONFIRM_REQUIRED: 写动作 " + actionLabel + " 必须显式传入 confirm=true", data);
        }
        if (isProductionEnvironment(environment) || isProductionOrPublicNamespace(namespaceId)) {
            throw McpException.forbidden("PROD_WRITE_FORBIDDEN: 代码层硬禁生产环境或 public 命名空间写入（env="
                    + environment + ", namespace=" + namespaceId + ", action=" + actionLabel + "）");
        }
        if (environment != null && !environment.trim().isEmpty()) {
            requireEnvironmentAllowed(principal, environment);
        }
        if (namespaceId != null && !namespaceId.trim().isEmpty()) {
            requireNamespaceAllowed(principal, namespaceId, environment);
        }
    }

    public static boolean isProductionEnvironment(String environment) {
        if (environment == null || environment.trim().isEmpty()) {
            return false;
        }
        return McpProductionGuard.isProduction(environment);
    }

    public static boolean isProductionOrPublicNamespace(String namespaceId) {
        if (namespaceId == null || namespaceId.trim().isEmpty()) {
            return false;
        }
        String lower = namespaceId.trim().toLowerCase(Locale.ROOT);
        if ("public".equals(lower) || "default".equals(lower)) {
            return true;
        }
        String inferred = inferEnvironmentFromNamespace(lower);
        return "prod".equals(inferred);
    }

    /**
     * 从命名空间 ID 或名称推断标准环境名（dev/qa/uat/prod/public）。
     */
    public static String inferEnvironmentFromNamespace(String namespaceIdOrName) {
        if (namespaceIdOrName == null || namespaceIdOrName.trim().isEmpty()) {
            return null;
        }
        String s = namespaceIdOrName.trim().toLowerCase(Locale.ROOT);
        if ("public".equals(s)) {
            return "public";
        }
        if ("prod".equals(s) || "prd".equals(s) || "production".equals(s) || "pro".equals(s)
                || s.startsWith("prd-") || s.startsWith("prd_") || s.endsWith("-prd") || s.endsWith("_prd")
                || s.startsWith("prod-") || s.startsWith("prod_") || s.endsWith("-prod") || s.endsWith("_prod")
                || s.contains("production")) {
            return "prod";
        }
        if ("uat".equals(s) || s.startsWith("uat-") || s.startsWith("uat_") || s.endsWith("-uat") || s.endsWith("_uat")) {
            return "uat";
        }
        if ("qa".equals(s) || "test".equals(s) || "sit".equals(s)
                || s.startsWith("qa-") || s.startsWith("qa_") || s.endsWith("-qa") || s.endsWith("_qa")
                || s.startsWith("test-") || s.startsWith("sit-")) {
            return "qa";
        }
        if ("dev".equals(s) || s.startsWith("dev-") || s.startsWith("dev_") || s.endsWith("-dev") || s.endsWith("_dev")) {
            return "dev";
        }
        return null;
    }

    public static String normalizeEnv(String environment) {
        if (environment == null) {
            return null;
        }
        String s = environment.trim().toLowerCase(Locale.ROOT);
        if ("prd".equals(s) || "production".equals(s) || "pro".equals(s)) {
            return "prod";
        }
        if ("test".equals(s) || "sit".equals(s)) {
            return "qa";
        }
        return s;
    }

    public static Map<String, Object> scopeSummary(McpPrincipal principal) {
        McpCredentialPolicy policy = policyOf(principal);
        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        summary.put("credentialScope", policy.getCredentialScope().wireName());
        if (policy.getEnvironments() != null && !policy.getEnvironments().isEmpty()) {
            summary.put("environments", new ArrayList<String>(policy.getEnvironments()));
        }
        if (policy.getNamespaces() != null && !policy.getNamespaces().isEmpty()) {
            summary.put("namespaces", new ArrayList<String>(policy.getNamespaces()));
        }
        summary.put("allowWrite", Boolean.valueOf(principal != null && principal.isAllowWrite()));
        return summary;
    }

    public static McpException scopeForbidden(String detail) {
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("errorCode", "SCOPE_FORBIDDEN");
        return new McpException(-32003, "SCOPE_FORBIDDEN: " + detail, data);
    }

    private static List<String> normalizeEnvs(Collection<String> raw) {
        List<String> out = new ArrayList<String>();
        if (raw == null) {
            return out;
        }
        Set<String> seen = new LinkedHashSet<String>();
        for (String item : raw) {
            if (item == null || item.trim().isEmpty()) {
                continue;
            }
            String norm = normalizeEnv(item);
            if (seen.add(norm)) {
                out.add(norm);
            }
        }
        return out;
    }
}

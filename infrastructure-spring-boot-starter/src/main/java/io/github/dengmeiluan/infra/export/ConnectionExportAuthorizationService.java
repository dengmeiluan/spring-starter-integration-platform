package io.github.dengmeiluan.infra.export;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureCache;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 生产导出 OAuth 授权（2026-11-24，用户点名「OAuth 提升体验感」）。
 *
 * <p>语义对齐 OAuth 2.0 授权码模式，但只服务一个资源（DBX 生产导出）：
 * <ol>
 *   <li>{@code POST /connections/dbx-config/authorize}：超管在允许网段点「授权导出」；
 *       通过三层守卫后返回短时 {@code code}（60s、一次性）；</li>
 *   <li>{@code POST /connections/dbx-config/token}：用 {@code code} 换 {@code token}
 *       （120s、一次性、绑定用户 + IP）；</li>
 *   <li>{@code GET /connections/dbx-config?scope=all} + {@code X-Infra-Export-Token}：
 *       消费 token 并放行。token 不复用——一次导出一次授权，审计能对上每一次下载。</li>
 * </ol>
 *
 * <p>为什么不是「点一下按钮就直接导出」：授权与导出分离，才有 OAuth 的四件事——
 * 谁能拿（守卫）、拿多久（TTL）、给谁用（用户+IP 绑定）、用了几次（一次性消费）。
 * 体验上仍是「一次点击」：控制台自动串起三步，用户只看到导出完成。
 *
 * <p>{@code audience=mcp} 的 token 供 MCP 生产导出使用（MCP 传输没有 IP 头，
 * 无法绑定来源地址；仍是一次性 + 120s + 超管权限三重约束）。
 */
public class ConnectionExportAuthorizationService {

    static final String CODE_PREFIX = "infra-export:code:";
    static final String TOKEN_PREFIX = "infra-export:token:";

    public static final String AUDIENCE_REST = "rest";
    public static final String AUDIENCE_MCP = "mcp";

    private final ProductionExportGuard guard;
    private final InfrastructureCache cache;
    private final ObjectMapper objectMapper;
    private final SecureRandom random = new SecureRandom();

    public ConnectionExportAuthorizationService(ProductionExportGuard guard,
                                                InfrastructureCache cache,
                                                ObjectMapper objectMapper) {
        this.guard = guard;
        this.cache = cache;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> status(Set<String> permissions, String clientIp) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("productionExport", guard.requirements(permissions, clientIp));
        ProductionExportGuard.Decision decision = guard.evaluate(permissions, clientIp);
        map.put("allowed", decision.allowed);
        map.put("reason", decision.reason);
        return map;
    }

    /** 不可变主体标识：优先绑定 userId（uid:<id>），避免昵称修改破坏或混淆 OAuth 主体绑定。 */
    public static String subjectOf(InfraUser user) {
        if (user == null) {
            return null;
        }
        if (user.getId() != null) {
            return "uid:" + user.getId();
        }
        return user.getUsername();
    }

    /** 授权码（推荐入口）：绑定不可变 userId（以及 IP）。 */
    public Map<String, Object> authorize(InfraUser user, String clientIp) {
        Set<String> permissions = user == null ? Collections.<String>emptySet() : user.getPermissions();
        return authorizeInternal(permissions, clientIp,
                user == null ? null : user.getId(),
                user == null ? null : user.getUsername());
    }

    /** 授权码：守卫通过才签发（兼容旧调用方，无 userId 时按 username 绑定）。 */
    public Map<String, Object> authorize(Set<String> permissions, String clientIp, String username) {
        return authorizeInternal(permissions, clientIp, null, username);
    }

    private Map<String, Object> authorizeInternal(
            Set<String> permissions, String clientIp, Long userId, String username) {
        ProductionExportGuard.Decision decision = guard.evaluate(permissions, clientIp);
        if (!decision.allowed) {
            throw new ExportDeniedException(decision.reason,
                    guard.requirements(permissions, clientIp));
        }
        String code = randomToken();
        AuthRecord record = new AuthRecord();
        record.audience = AUDIENCE_REST;
        record.userId = userId;
        record.username = username;
        record.ip = ProductionExportGuard.normalizeIp(clientIp);
        record.expiresAt = System.currentTimeMillis() + guard.getProperties().getCodeTtlSeconds() * 1000L;
        cache.set(CODE_PREFIX + ProductionExportGuard.sha256Hex(code.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                write(record), Math.max(1, guard.getProperties().getCodeTtlSeconds()));
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("code", code);
        result.put("expiresInSeconds", guard.getProperties().getCodeTtlSeconds());
        result.put("tokenType", "Bearer");
        return result;
    }

    /** 授权码换 token（推荐入口）：按不可变 userId + IP 严格校验。 */
    public Map<String, Object> exchange(String code, InfraUser user, String clientIp, String audience) {
        Set<String> permissions = user == null ? Collections.<String>emptySet() : user.getPermissions();
        return exchangeInternal(code, permissions, clientIp,
                user == null ? null : user.getId(),
                user == null ? null : user.getUsername(),
                audience);
    }

    /** 授权码换 token（绑定用户 + IP，audience 可选 rest/mcp）。 */
    public Map<String, Object> exchange(String code, Set<String> permissions, String clientIp,
                                        String username, String audience) {
        return exchangeInternal(code, permissions, clientIp, null, username, audience);
    }

    private Map<String, Object> exchangeInternal(
            String code, Set<String> permissions, String clientIp,
            Long userId, String username, String audience) {
        if (ProductionExportGuard.isBlank(code)) {
            throw new ExportDeniedException("EXPORT_CODE_INVALID",
                    guard.requirements(permissions, clientIp));
        }
        String normalizedAudience = AUDIENCE_MCP.equalsIgnoreCase(audience) ? AUDIENCE_MCP : AUDIENCE_REST;
        ProductionExportGuard.Decision decision = guard.evaluate(permissions, clientIp);
        if (!decision.allowed) {
            throw new ExportDeniedException(decision.reason,
                    guard.requirements(permissions, clientIp));
        }
        String cacheKey = CODE_PREFIX
                + ProductionExportGuard.sha256Hex(code.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        AuthRecord record = read(cache.getAndDelete(cacheKey));
        if (record == null || record.expiresAt < System.currentTimeMillis()) {
            throw new ExportDeniedException("EXPORT_CODE_INVALID",
                    guard.requirements(permissions, clientIp));
        }
        if (!subjectMatches(record, userId, username)
                || !same(record.ip, ProductionExportGuard.normalizeIp(clientIp))) {
            // code 与换 token 的人/IP 不一致：如实拒绝，不降级（OAuth 的绑定语义）。
            throw new ExportDeniedException("EXPORT_CODE_SUBJECT_MISMATCH",
                    guard.requirements(permissions, clientIp));
        }
        String token = randomToken();
        AuthRecord tokenRecord = new AuthRecord();
        tokenRecord.audience = normalizedAudience;
        tokenRecord.userId = record.userId != null ? record.userId : userId;
        tokenRecord.username = record.username;
        tokenRecord.ip = record.ip;
        tokenRecord.expiresAt = System.currentTimeMillis() + guard.getProperties().getTicketTtlSeconds() * 1000L;
        cache.set(TOKEN_PREFIX + ProductionExportGuard.sha256Hex(token.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                write(tokenRecord), Math.max(1, guard.getProperties().getTicketTtlSeconds()));
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("token", token);
        result.put("tokenType", "Bearer");
        result.put("expiresInSeconds", guard.getProperties().getTicketTtlSeconds());
        result.put("audience", normalizedAudience);
        return result;
    }

    /** REST 导出（推荐入口）：一次性消费，优先绑定不可变 userId + IP。 */
    public boolean consumeRestTicket(String token, InfraUser user, String clientIp) {
        return consumeRestTicketInternal(token,
                user == null ? null : user.getId(),
                user == null ? null : user.getUsername(),
                clientIp);
    }

    /** REST 导出：一次性消费，绑定用户 + IP（兼容旧调用方）。 */
    public boolean consumeRestTicket(String token, String username, String clientIp) {
        return consumeRestTicketInternal(token, null, username, clientIp);
    }

    private boolean consumeRestTicketInternal(String token, Long userId, String username, String clientIp) {
        AuthRecord record = consume(token);
        if (record == null || record.expiresAt < System.currentTimeMillis()) {
            return false;
        }
        if (!AUDIENCE_REST.equals(record.audience)) {
            return false;
        }
        return subjectMatches(record, userId, username)
                && same(record.ip, ProductionExportGuard.normalizeIp(clientIp));
    }

    private static boolean subjectMatches(AuthRecord record, Long userId, String username) {
        if (record.userId != null) {
            return userId != null && record.userId.equals(userId);
        }
        return same(record.username, username);
    }

    /** MCP 导出：一次性消费，不绑 IP（MCP 传输无来源头）；仍要求超管权限由调用方判定。 */
    public boolean consumeMachineTicket(String token) {
        AuthRecord record = consume(token);
        return record != null
                && record.expiresAt >= System.currentTimeMillis()
                && AUDIENCE_MCP.equals(record.audience);
    }

    private AuthRecord consume(String token) {
        if (ProductionExportGuard.isBlank(token)) {
            return null;
        }
        String cacheKey = TOKEN_PREFIX
                + ProductionExportGuard.sha256Hex(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return read(cache.getAndDelete(cacheKey));
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static boolean same(String left, String right) {
        return left == null ? right == null : left.equals(right);
    }

    private String write(AuthRecord record) {
        try {
            return objectMapper.writeValueAsString(record);
        } catch (Exception ex) {
            throw new IllegalStateException("export authorization record serialization failed", ex);
        }
    }

    private AuthRecord read(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return objectMapper.readValue(raw, AuthRecord.class);
        } catch (Exception ex) {
            return null;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class AuthRecord {
        public String audience;
        public Long userId;
        public String username;
        public String ip;
        public long expiresAt;
    }

    /** 403 载体：控制器按它组装响应（code + 逐条要求 + 仍可用的测试域导出提示）。 */
    public static final class ExportDeniedException extends RuntimeException {
        private final String code;
        private final Map<String, Object> requirements;

        public ExportDeniedException(String code, Map<String, Object> requirements) {
            super(code);
            this.code = code;
            this.requirements = requirements;
        }

        public String getCode() {
            return code;
        }

        public Map<String, Object> getRequirements() {
            return requirements;
        }
    }
}

package io.github.dengmeiluan.infra.mcp.key;

import org.springframework.http.HttpStatus;

/**
 * 密钥面的领域异常：一个异常 = 一个 HTTP 状态 + 一个稳定错误码 + 一句**能直接照做**的报文。
 *
 * <p><b>为什么不用 {@code BizException} 一路 400</b>：密钥面的失败必须可区分——
 * 「已撤销」(409) 与「没找到」(404) 对调用方的处置完全不同（前者要换 key，后者要查 id）；
 * 而「配额超了」(429 + Retry-After) 与「参数不合法」(400) 一个是等一会儿重试，
 * 一个是改报文重试。全压成 400 会让面板只能显示一行红字。
 *
 * <p><b>报文即修法</b>（本仓文化）：每条 message 都写清「改哪个配置/改哪个参数」，
 * 例如配额越界直接给出该角色档的三档上限值，而不是「配额不合法」。
 *
 * <p>本类不依赖 Spring MVC，只借 {@link HttpStatus} 表达目标状态——控制器负责落位，
 * 所以同一批异常可以被 MockMvc、纯单测、以及将来的其它接入面共用。
 */
public class McpKeyException extends RuntimeException {

    /** 未授权（缺登录态 / key 无效）。 */
    public static final String UNAUTHORIZED = "MCP_KEY_UNAUTHORIZED";
    public static final String INVALID_REQUEST = "MCP_KEY_INVALID_REQUEST";
    public static final String FORBIDDEN = "MCP_KEY_FORBIDDEN";
    public static final String NOT_FOUND = "MCP_KEY_NOT_FOUND";
    public static final String REVOKED = "MCP_KEY_REVOKED";
    public static final String EXPIRED = "MCP_KEY_EXPIRED";
    public static final String REVOKED_OR_EXPIRED = "MCP_KEY_REVOKED_OR_EXPIRED";
    public static final String SECRET_NOT_SAVED = "MCP_KEY_SECRET_NOT_SAVED";
    public static final String SECRET_UNREADABLE = "MCP_KEY_SECRET_UNREADABLE";
    public static final String ROLE_INVALID = "MCP_KEY_ROLE_INVALID";
    public static final String ROLE_TOO_HIGH = "MCP_KEY_ROLE_TOO_HIGH";
    public static final String QUOTA_INVALID = "MCP_KEY_QUOTA_INVALID";
    /** 每用户活跃 key 数超限（C.4：10 / ADMIN 100）。 */
    public static final String KEY_LIMIT = "MCP_KEY_LIMIT";
    public static final String RATE_LIMITED = "MCP_RATE_LIMITED";
    public static final String DAILY_QUOTA_EXCEEDED = "MCP_DAILY_QUOTA_EXCEEDED";
    public static final String MONTHLY_QUOTA_EXCEEDED = "MCP_MONTHLY_QUOTA_EXCEEDED";

    private final HttpStatus status;
    private final String code;
    /** >0 时控制器会回写 {@code Retry-After} 响应头（只有 429 才有意义）。 */
    private final int retryAfterSeconds;

    public McpKeyException(HttpStatus status, String code, String message) {
        this(status, code, message, 0);
    }

    public McpKeyException(HttpStatus status, String code, String message, int retryAfterSeconds) {
        super(message);
        this.status = status;
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public int getRetryAfterSeconds() {
        return retryAfterSeconds;
    }

    // ───────────── 工厂 ─────────────

    public static McpKeyException unauthorized(String message) {
        return new McpKeyException(HttpStatus.UNAUTHORIZED, UNAUTHORIZED, message);
    }

    public static McpKeyException invalidRequest(String message) {
        return new McpKeyException(HttpStatus.BAD_REQUEST, INVALID_REQUEST, message);
    }

    public static McpKeyException forbidden(String message) {
        return new McpKeyException(HttpStatus.FORBIDDEN, FORBIDDEN, message);
    }

    public static McpKeyException notFound(String id) {
        return new McpKeyException(HttpStatus.NOT_FOUND, NOT_FOUND,
                "密钥不存在：id=" + id + "；请先 GET /api/infrastructure/mcp/keys 取当前可见的 id 列表再重试");
    }

    public static McpKeyException revokedOrExpired(String id) {
        return new McpKeyException(HttpStatus.UNAUTHORIZED, REVOKED_OR_EXPIRED,
                "密钥已撤销或已过期（id=" + id + "）：请重新签发或更换有效 MCP Key");
    }

    public static McpKeyException revoked(String id) {
        return new McpKeyException(HttpStatus.CONFLICT, REVOKED,
                "密钥已撤销（id=" + id + "）：撤销不可逆，请 POST /api/infrastructure/mcp/keys 重新签发一把");
    }

    public static McpKeyException expired(String id, long expiresAt) {
        return new McpKeyException(HttpStatus.CONFLICT, EXPIRED,
                "密钥已过期（id=" + id + "，expiresAt=" + expiresAt + "）：请 PUT /api/infrastructure/mcp/keys/"
                        + id + " 把 expiresInDays 改成正数续期，或重新签发");
    }

    public static McpKeyException secretNotSaved(String id) {
        return new McpKeyException(HttpStatus.CONFLICT, SECRET_NOT_SAVED,
                "密钥未存密文（id=" + id + "）：这把 key 由旧版本签发，无法回显；"
                        + "请 POST /api/infrastructure/mcp/keys/" + id + "/rotate 轮换一次，新明文即可取回");
    }

    public static McpKeyException secretUnreadable(String id) {
        return new McpKeyException(HttpStatus.CONFLICT, SECRET_UNREADABLE,
                "密钥密文无法解密（id=" + id + "）：通常是 infrastructure.mcp.key-encryption-key "
                        + "与签发时不一致（含「未配置 → 进程内随机密钥 → 重启」这一情形）；"
                        + "请配好固定的 key-encryption-key 后 POST /api/infrastructure/mcp/keys/"
                        + id + "/rotate 重新生成");
    }

    public static McpKeyException roleTooHigh(String requested, String caller) {
        return new McpKeyException(HttpStatus.FORBIDDEN, ROLE_TOO_HIGH,
                "签发角色越权：请求 role=" + requested + "，而签发人上限是 " + caller
                        + "；请把 role 改成不高于 " + caller + "，或由具备 "
                        + McpKeyPermissions.KEY_MANAGE_ALL + " 的账号代签");
    }

    public static McpKeyException quotaInvalid(String field, long requested, long max, String role) {
        return new McpKeyException(HttpStatus.BAD_REQUEST, QUOTA_INVALID,
                "配额越界：" + field + "=" + requested + " 超过 " + role + " 档上限 " + max
                        + "；请把 " + field + " 调到 ≤" + max + "，或改用更高角色档签发");
    }

    public static McpKeyException keyLimit(int limit, String owner, boolean admin) {
        return new McpKeyException(HttpStatus.TOO_MANY_REQUESTS, KEY_LIMIT,
                "活跃密钥数已达上限：" + owner + " 现有 " + limit + " 把未撤销/未过期的 key"
                        + "（上限键：" + (admin ? "infrastructure.mcp.admin-max-keys-per-owner"
                        : "infrastructure.mcp.max-keys-per-owner") + "）；"
                        + "请先撤销不用的 key，或调高该配置项");
    }

    public static McpKeyException rateLimited(int retryAfterSeconds, int limit) {
        return new McpKeyException(HttpStatus.TOO_MANY_REQUESTS, RATE_LIMITED,
                "超出每分钟请求上限（requestsPerMinute=" + limit + "）：请等待 " + retryAfterSeconds
                        + " 秒后重试，或 PUT /api/infrastructure/mcp/keys/{id} 调高 requestsPerMinute",
                Math.max(1, retryAfterSeconds));
    }

    public static McpKeyException dailyQuotaExceeded(long limit) {
        return new McpKeyException(HttpStatus.TOO_MANY_REQUESTS, DAILY_QUOTA_EXCEEDED,
                "超出日配额（dailyQuota=" + limit + "，按 UTC 自然日归零）：请等 UTC 次日 00:00 后重试，"
                        + "或 PUT /api/infrastructure/mcp/keys/{id} 调高 dailyQuota", secondsToNextUtcDay());
    }

    public static McpKeyException monthlyQuotaExceeded(long limit) {
        return new McpKeyException(HttpStatus.TOO_MANY_REQUESTS, MONTHLY_QUOTA_EXCEEDED,
                "超出月配额（monthlyQuota=" + limit + "，按 UTC 自然月归零）：请等 UTC 次月 1 日 00:00 后重试，"
                        + "或 PUT /api/infrastructure/mcp/keys/{id} 调高 monthlyQuota", secondsToNextUtcDay());
    }

    private static int secondsToNextUtcDay() {
        long now = System.currentTimeMillis();
        long nextDay = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneOffset.UTC)
                .toLocalDate().plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli();
        return (int) Math.max(1L, (nextDay - now) / 1000L);
    }
}

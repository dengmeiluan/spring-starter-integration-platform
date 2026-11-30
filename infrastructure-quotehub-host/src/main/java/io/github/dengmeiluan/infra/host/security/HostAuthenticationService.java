package io.github.dengmeiluan.infra.host.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 复用 QuoteHub 身份的认证内核：JWT 验签 → 黑名单 → MySQL 用户 + 权限。
 *
 * <p>HTTP 过滤器（{@link HostJwtAuthenticationFilter}）与 WebSocket 握手
 * （{@code InfrastructureSecurityContext#authenticateToken}）走同一条链路，
 * 避免两套判定出现「页面能进、WS 连不上」或反过来的错位。</p>
 *
 * <p><b>红线</b>：任何日志都不打印 token 本体、Authorization 头、密码。
 * 失败只记原因与（验签通过后的）subject。</p>
 *
 * <p><b>fail-closed 取舍</b>：Redis 探活失败时按「已在黑名单」处理并 WARN。
 * 黑名单是单点登录的吊销手段，探活失败时放行等于让被挤下线的旧 token 复活；
 * 代价是 Redis 故障期间全部请求 401——对内部运维系统这是更安全的一侧。</p>
 */
@Component
public class HostAuthenticationService {

    private static final Logger log = LoggerFactory.getLogger(HostAuthenticationService.class);

    /** 与 QuoteHub {@code TokenBlacklistService} 完全一致的前缀。 */
    private static final String BLACKLIST_KEY_PREFIX = "quotehub:blacklist:";

    private static final String USER_SQL =
            "SELECT id, username, nickname, status FROM sys_user WHERE username = ?";

    /** 与 QuoteHub 登录时装载权限的口径一致：只取启用角色下启用的菜单/按钮权限点。 */
    private static final String PERMISSION_SQL =
            "SELECT DISTINCT m.perms FROM sys_menu m "
                    + "JOIN sys_role_menu rm ON rm.menu_id = m.id "
                    + "JOIN sys_user_role ur ON ur.role_id = rm.role_id "
                    + "JOIN sys_role r ON r.id = ur.role_id AND r.status = 1 "
                    + "WHERE ur.user_id = ? AND m.status = 1 "
                    + "AND m.perms IS NOT NULL AND m.perms != ''";

    private final JdbcTemplate jdbcTemplate;
    private final RedisTemplate<String, Object> redisTemplate;
    /** null = 密钥缺失或过短，所有需要认证的请求一律拒绝（启动期已 ERROR 说明）。 */
    private final SecretKey secretKey;

    /** Redis 故障 WARN 限流（避免每个请求刷一行）。 */
    private volatile long lastRedisWarnAt = 0L;

    public HostAuthenticationService(JdbcTemplate jdbcTemplate,
                                     RedisTemplate<String, Object> redisTemplate,
                                     @Value("${jwt.secret:}") String jwtSecret) {
        this.jdbcTemplate = jdbcTemplate;
        this.redisTemplate = redisTemplate;
        this.secretKey = buildKey(jwtSecret);
    }

    private static SecretKey buildKey(String jwtSecret) {
        if (jwtSecret == null || jwtSecret.trim().isEmpty()) {
            log.error("[QuoteHubInfraHost] JWT_SECRET 未配置：所有 /api/infrastructure/** 与 "
                    + "/ws/infrastructure 请求都会被拒绝（401）。配置与 QuoteHub 主站相同的 JWT_SECRET 后重启。");
            return null;
        }
        try {
            // HS256 要求 >= 256bit。低于该长度时 Keys.hmacShaKeyFor 抛 WeakKeyException，
            // 这里显式失败而不是降级到弱算法。
            return Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException weakness) {
            log.error("[QuoteHubInfraHost] JWT_SECRET 长度不足（HS256 需 >= 32 字节），"
                    + "本服务将拒绝全部认证请求。错误类型：{}", weakness.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * 解析并校验一个 QuoteHub JWT。
     *
     * @return 认证通过的用户；任何一步失败返回 {@code null}（调用方按「未登录」处理）
     */
    public HostUser authenticate(String token) {
        if (token == null || token.trim().isEmpty()) {
            return null;
        }
        if (secretKey == null) {
            return null;
        }
        Claims claims;
        try {
            // parserBuilder 同时完成签名校验与 exp 校验（过期抛 ExpiredJwtException）
            claims = Jwts.parserBuilder()
                    .setSigningKey(secretKey)
                    .build()
                    .parseClaimsJws(token)
                    .getBody();
        } catch (Exception invalid) {
            // 不打印 token；异常类型足够定位（SignatureException / ExpiredJwtException / MalformedJwtException）
            log.debug("JWT 校验失败，按未登录处理: {}", invalid.getClass().getSimpleName());
            return null;
        }

        String username = claims.getSubject();
        String tokenId = claims.getId();
        Date expiration = claims.getExpiration();
        if (username == null || username.trim().isEmpty()) {
            log.debug("JWT 缺少 sub，按未登录处理");
            return null;
        }
        if (tokenId == null || tokenId.trim().isEmpty()) {
            // 与 QuoteHub 现有 WS 语义一致：jti 缺失即会话失效（否则黑名单无从判定）
            log.warn("JWT 缺少 jti，按会话失效处理: sub={}", username);
            return null;
        }
        if (expiration == null || expiration.before(new Date())) {
            log.debug("JWT 缺少 exp 或已过期，按未登录处理: sub={}", username);
            return null;
        }
        if (isBlacklisted(tokenId)) {
            log.warn("JWT 已列入黑名单（会话被挤出），拒绝: sub={}", username);
            return null;
        }
        return loadUser(username);
    }

    /** 黑名单判定；Redis 异常按「已拉黑」处理（fail-closed，见类注释）。 */
    public boolean isBlacklisted(String tokenId) {
        if (tokenId == null) {
            return true;
        }
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(BLACKLIST_KEY_PREFIX + tokenId));
        } catch (RuntimeException redisFailure) {
            long now = System.currentTimeMillis();
            if (now - lastRedisWarnAt > 60_000L) {
                lastRedisWarnAt = now;
                log.warn("[QuoteHubInfraHost] Redis 黑名单探活失败，按 fail-closed 拒绝本次认证: {}",
                        redisFailure.getClass().getSimpleName());
            }
            return true;
        }
    }

    /** 按登录名取用户与权限；停用账号返回 null。 */
    public HostUser loadUser(String username) {
        try {
            List<HostUser> users = jdbcTemplate.query(USER_SQL, (rs, rowNum) -> {
                Integer status = (Integer) rs.getObject("status");
                if (status == null || status != 1) {
                    return null;
                }
                return new HostUser(
                        rs.getLong("id"),
                        rs.getString("username"),
                        rs.getString("nickname"),
                        new HashSet<String>());
            }, username);
            HostUser base = users.isEmpty() ? null : users.get(0);
            if (base == null) {
                // 用户不存在或 status!=1（停用/冻结）：都不发 token 级权限
                log.warn("认证失败：用户不存在或已停用: {}", username);
                return null;
            }
            return new HostUser(base.getId(), base.getUsername(), base.getNickname(), loadPermissions(base.getId()));
        } catch (DataAccessException dbFailure) {
            log.warn("认证失败：读取 sys_user 异常: {}: {}", dbFailure.getClass().getSimpleName(),
                    dbFailure.getMostSpecificCause().getMessage());
            return null;
        }
    }

    private Set<String> loadPermissions(Long userId) {
        List<String> perms = jdbcTemplate.queryForList(PERMISSION_SQL, String.class, userId);
        return new HashSet<>(perms);
    }
}

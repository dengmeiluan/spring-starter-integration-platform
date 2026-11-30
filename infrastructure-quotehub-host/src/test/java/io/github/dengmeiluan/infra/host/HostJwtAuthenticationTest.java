package io.github.dengmeiluan.infra.host;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.BDDMockito.given;

/**
 * 认证链路冒烟：主站签发的 HS256 token → 过滤器 → MySQL 用户/权限 → starter 的
 * {@code @PreAuthorize}。用 H2 的 MySQL 模式造最小的 {@code sys_*} 表，验证
 * {@code HostAuthenticationService} 里那两条 JOIN SQL 真的能跑、权限真的进了 authority。
 *
 * <p>Redis 用 mock：真实 Redis 不可用时本服务是 fail-closed（全部 401），
 * 那样就没法区分「黑名单判定正确」和「Redis 挂了」。mock 让 {@code hasKey} 返回
 * {@code null}（= 未拉黑），需要验证拉黑时再显式 stub。</p>
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:quotehub_auth;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE;IGNORE_UNKNOWN_SETTINGS=TRUE",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.flyway.enabled=false",
                "infrastructure.datasource.url=jdbc:h2:mem:infra_pg_auth;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE;IGNORE_UNKNOWN_SETTINGS=TRUE",
                "infrastructure.datasource.driver-class-name=org.h2.Driver",
                "infrastructure.datasource.username=sa",
                "infrastructure.datasource.password=",
                "infrastructure.datasource.schema=",
                "infrastructure.flyway.enabled=false",
                "infrastructure.schema.auto-ddl=false",
                "infrastructure.resource-catalog.enabled=false",
                "infrastructure.config-center.enabled=false",
                "infrastructure.connection.warmup-delay-millis=0",
                "infrastructure.search.warmup-delay-millis=0",
                "infrastructure.read-pool.warmup-delay-millis=0",
                "jwt.secret=smoke-test-jwt-secret-0123456789abcdef0123456789abcdef",
                "quotehub.infra.sync-token=smoke-sync-token",
                // @MockBean 替换 RedisTemplate 后，Spring Data Redis 的 repository 适配器
                // （redisKeyValueAdapter）会因拿不到 ConnectionFactory 而启动失败——
                // 本模块不用 Redis Repository，测试里直接排除掉。
                "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration"
        })
class HostJwtAuthenticationTest {

    private static final String SECRET = "smoke-test-jwt-secret-0123456789abcdef0123456789abcdef";
    private static final String SESSION_PATH = "/api/infrastructure/session";

    @MockBean
    private RedisTemplate<String, Object> redisTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestRestTemplate restTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void seedQuoteHubPermissionTables() {
        // 与 QuoteHub 生产表同名同列的最小集合：只建认证链路用到的 5 张表
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS sys_user "
                + "(id BIGINT PRIMARY KEY, username VARCHAR(64), nickname VARCHAR(64), status INT)");
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS sys_role "
                + "(id BIGINT PRIMARY KEY, role_key VARCHAR(64), status INT)");
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS sys_menu "
                + "(id BIGINT PRIMARY KEY, perms VARCHAR(128), status INT)");
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS sys_role_menu (role_id BIGINT, menu_id BIGINT)");
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS sys_user_role (user_id BIGINT, role_id BIGINT)");

        jdbcTemplate.execute("DELETE FROM sys_user");
        jdbcTemplate.execute("DELETE FROM sys_role");
        jdbcTemplate.execute("DELETE FROM sys_menu");
        jdbcTemplate.execute("DELETE FROM sys_role_menu");
        jdbcTemplate.execute("DELETE FROM sys_user_role");

        jdbcTemplate.update("INSERT INTO sys_user (id, username, nickname, status) VALUES (9001, 'alice', 'Alice', 1)");
        jdbcTemplate.update("INSERT INTO sys_user (id, username, nickname, status) VALUES (9002, 'bob', 'Bob', 0)");
        jdbcTemplate.update("INSERT INTO sys_role (id, role_key, status) VALUES (1, 'ops', 1)");
        jdbcTemplate.update("INSERT INTO sys_menu (id, perms, status) VALUES (8001, 'infra:connection:view', 1)");
        jdbcTemplate.update("INSERT INTO sys_role_menu (role_id, menu_id) VALUES (1, 8001)");
        jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (9001, 1)");
        jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (9002, 1)");
    }

    @Test
    void validTokenCarriesQuoteHubPermissions() throws Exception {
        ResponseEntity<String> response = callWithToken(token("alice", "jti-ok", 10));

        assertEquals(HttpStatus.OK, response.getStatusCode(), "有效 token 应能读到会话，body=" + response.getBody());
        JsonNode body = objectMapper.readTree(response.getBody());
        assertEquals("Alice", body.path("data").path("username").asText(), "InfraUser.username 取 nickname");
        assertTrue(body.path("data").path("permissions").toString().contains("infra:connection:view"),
                "权限点必须来自 sys_menu 的 perms");
    }

    @Test
    void expiredTokenIsRejected() {
        ResponseEntity<String> response = callWithToken(token("alice", "jti-expired", -5));
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
    }

    @Test
    void blacklistedTokenIsRejected() {
        given(redisTemplate.hasKey("quotehub:blacklist:jti-kicked")).willReturn(true);
        ResponseEntity<String> response = callWithToken(token("alice", "jti-kicked", 10));
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode(), "主站挤下线的会话必须被拒");
    }

    @Test
    void disabledUserIsRejected() {
        ResponseEntity<String> response = callWithToken(token("bob", "jti-bob", 10));
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode(), "sys_user.status!=1 必须拒绝");
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        String foreignToken = Jwts.builder()
                .setId("jti-foreign")
                .setSubject("alice")
                .setExpiration(new Date(System.currentTimeMillis() + 600_000L))
                .signWith(Keys.hmacShaKeyFor("another-secret-0123456789abcdef0123456789abcdef"
                        .getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256)
                .compact();
        ResponseEntity<String> response = callWithToken(foreignToken);
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
    }

    @Test
    void tokenWithoutInfraPermissionIsForbiddenByPreAuthorize() {
        // 追加一个「已登录但没有任何 infra:* 权限」的用户：必须 403（而非 200），
        // 用来证明 @EnableGlobalMethodSecurity 真的生效、而不是把 @PreAuthorize 忽略掉。
        jdbcTemplate.update("INSERT INTO sys_user (id, username, nickname, status) VALUES (9003, 'carol', 'Carol', 1)");
        ResponseEntity<String> response = callWithToken(token("carol", "jti-carol", 10));
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode(),
                "无 infra 权限的用户必须被 @PreAuthorize 拦成 403，实际=" + response.getBody());
    }

    private String token(String username, String tokenId, int ttlMinutes) {
        SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        return Jwts.builder()
                .setId(tokenId)
                .setSubject(username)
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + ttlMinutes * 60_000L))
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    private ResponseEntity<String> callWithToken(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("Authorization", "Bearer " + token);
        return restTemplate.exchange(SESSION_PATH, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }
}

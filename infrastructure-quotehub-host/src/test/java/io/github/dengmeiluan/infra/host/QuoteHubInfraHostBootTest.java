package io.github.dengmeiluan.infra.host;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 启动冒烟：用 H2 的 MySQL / PostgreSQL 兼容模式把整套 Spring 上下文拉起来，
 * 证明「依赖齐全 + 两套数据源不打架 + SPI 守卫通过 + 安全边界生效」，
 * 不依赖任何真实 MySQL / PG / Redis。
 *
 * <p>刻意关掉的东西与原因：</p>
 * <ul>
 *   <li>{@code infrastructure.flyway.enabled=false} + {@code schema.auto-ddl=false}：
 *       H2 跑不了 PG 的 pg_search/V5 迁移，同时让 pg_search 探针静默跳过；</li>
 *   <li>主库不跑 Flyway（{@code spring.flyway.enabled=false}）：主库 schema 归 QuoteHub 主站管。</li>
 * </ul>
 *
 * <p>不验证的东西（真实环境才有意义）：JWT 验签成功路径（需要真实 sys_user 与主站签发的 token）、
 * ES 连接 reveal、Redis 黑名单命中。</p>
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                // ---- 主库：H2 MySQL 模式（审计、sys_user/sys_menu 查询目标） ----
                "spring.datasource.url=jdbc:h2:mem:quotehub_mysql;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE;IGNORE_UNKNOWN_SETTINGS=TRUE",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.flyway.enabled=false",
                // ---- infra 业务库：H2 PostgreSQL 模式（starter 强制 PG 方言） ----
                "infrastructure.datasource.url=jdbc:h2:mem:infra_pg;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE;IGNORE_UNKNOWN_SETTINGS=TRUE",
                "infrastructure.datasource.driver-class-name=org.h2.Driver",
                "infrastructure.datasource.username=sa",
                "infrastructure.datasource.password=",
                // 空 schema：避免 starter 对 H2 执行 SET search_path TO , public
                "infrastructure.datasource.schema=",
                "infrastructure.flyway.enabled=false",
                "infrastructure.schema.auto-ddl=false",
                // ---- 业务开关：只留 MCP，其余外部依赖全部关掉（冒烟不碰真实中间件） ----
                "infrastructure.enabled=true",
                "infrastructure.mcp.enabled=true",
                "infrastructure.resource-catalog.enabled=false",
                "infrastructure.config-center.enabled=false",
                "infrastructure.connection-snapshot.enabled=false",
                // 预热线程延迟归零：失败会立即以 WARN 出现，而不是睡 15s 后被忽略
                "infrastructure.connection.warmup-delay-millis=0",
                "infrastructure.search.warmup-delay-millis=0",
                "infrastructure.read-pool.warmup-delay-millis=0",
                // ---- 认证：占位密钥（>= 32 字节），令牌不对时不放行任何接口 ----
                "jwt.secret=smoke-test-jwt-secret-0123456789abcdef0123456789abcdef",
                "quotehub.infra.sync-token=smoke-sync-token",
                "quotehub.infra.sync-allowed-cidrs=127.0.0.1,::1"
        })
class QuoteHubInfraHostBootTest {

    /**
     * TestRestTemplate 的本地 URI 处理器会自动拼上 server.servlet.context-path（/quotehub/infra），
     * 所以这里只写 Servlet 内路径；再手写 /quotehub/infra 会重复拼接并被 /api/** 规则拦成 401。
     */
    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private TestRestTemplate restTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void contextLoadsWithBothDataSourcesAndSpi() {
        assertNotNull(applicationContext.getBean("dataSource"), "主库 DataSource 必须存在");
        assertNotNull(applicationContext.getBean("infrastructureDataSource"), "infra PG DataSource 必须存在");
        // SPI 守卫：InfrastructureSecurityContext 存在，starter 才肯启动
        assertTrue(applicationContext.containsBean("quoteHubInfrastructureSecurityContext"),
                "宿主必须提供 InfrastructureSecurityContext");
        assertTrue(applicationContext.containsBean("quoteHubInfrastructureAuditLogger"),
                "宿主必须提供 InfrastructureAuditLogger（否则审计被丢弃）");
        assertNotNull(applicationContext.getBean("hostSecurityFilterChain"), "安全过滤链必须装配");
        assertNotNull(applicationContext.getEnvironment().getProperty("spring.data.redis.host"),
                "Spring Boot 3 必须绑定 spring.data.redis.host（不能回退为 SB 2.x 的 spring.redis.*）");
        assertNotNull(applicationContext.getBean(io.github.dengmeiluan.infra.core.InfrastructureConnectionService.class),
                "连接中心服务必须装配");
        jakarta.validation.Validator validator = applicationContext.getBean(jakarta.validation.Validator.class);
        assertNotNull(validator, "spring-boot-starter-validation 必须启用，使 @Valid 约束在运行期生效");
    }

    @Test
    void consoleEntryAndAssetsAreServedUnderAlias() {
        // 2026-12-01：独立宿主对外唯一入口是 /quotehub/infra/console/index.html。
        // 资源 handler 的 pattern 拼错一层会变成 static/console/console/index.html → 入口 404，
        // 这条用真实 HTTP 请求把入口与首个 assets 都点一遍。
        ResponseEntity<String> index = restTemplate.getForEntity("/console/index.html", String.class);
        assertEquals(HttpStatus.OK, index.getStatusCode(),
                "console 入口必须 200，实际 body=" + index.getBody());
        String html = index.getBody();
        assertNotNull(html);
        assertTrue(html.contains("id=\"root\""), "入口必须是控制台 HTML");
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(?:\\./)?assets/[^\"']+\\.js").matcher(html);
        assertTrue(matcher.find(), "index 必须引用 assets（相对路径）");
        ResponseEntity<String> asset = restTemplate.getForEntity(
                "/console/" + matcher.group().replace("./", ""), String.class);
        assertEquals(HttpStatus.OK, asset.getStatusCode(), "入口引用的首个 assets 必须可达");
    }

    @Test
    void healthEndpointIsPublicAndReportsDependencies() throws Exception {
        ResponseEntity<String> response =
                restTemplate.getForEntity("/internal/sync/health", String.class);
        assertEquals(HttpStatus.OK, response.getStatusCode(),
                "health 应匿名可达，实际 body=" + response.getBody()
                        + " headers=" + response.getHeaders());
        JsonNode body = objectMapper.readTree(response.getBody());
        assertEquals(200, body.path("code").asInt());
        assertEquals("UP", body.path("data").path("status").asText());
        // H2 内存库可用
        assertEquals("UP", body.path("data").path("db").asText());
        // 冒烟环境没有 Redis，预期 DOWN（不失败，只证明探针真的在探测）
        assertTrue(body.path("data").has("redis"));
        assertEquals("UP", body.path("data").path("infraPg").asText(),
                "health 必须显式探测 Infra PG 数据源连通性");
        assertEquals("UP", body.path("data").path("infra").asText());
    }

    @Test
    void actuatorHealthIsPublicWithoutDependencyDetails() throws Exception {
        ResponseEntity<String> response = restTemplate.getForEntity("/actuator/health", String.class);
        assertTrue(response.getStatusCode().is2xxSuccessful()
                        || response.getStatusCode() == HttpStatus.SERVICE_UNAVAILABLE,
                "Actuator health 应返回健康状态，实际=" + response.getStatusCode()
                        + " body=" + response.getBody());
        JsonNode body = objectMapper.readTree(response.getBody());
        assertTrue(body.path("status").asText().equals("UP")
                        || body.path("status").asText().equals("DOWN"),
                "Actuator health 应返回标准 UP/DOWN 状态");
        assertFalse(body.has("components"), "Actuator health 不能暴露组件细节");
    }

    @Test
    void actuatorPathsOutsideHealthRemainDenied() {
        ResponseEntity<String> info = restTemplate.getForEntity("/actuator/info", String.class);
        assertTrue(info.getStatusCode() == HttpStatus.UNAUTHORIZED
                        || info.getStatusCode() == HttpStatus.FORBIDDEN,
                "Actuator info 必须拒绝访问，实际=" + info.getStatusCode());

        ResponseEntity<String> postHealth = restTemplate.postForEntity(
                "/actuator/health", null, String.class);
        assertTrue(postHealth.getStatusCode() == HttpStatus.UNAUTHORIZED
                        || postHealth.getStatusCode() == HttpStatus.FORBIDDEN,
                "Actuator health 非 GET 必须拒绝访问，实际=" + postHealth.getStatusCode());
    }

    @Test
    void syncEndpointFailsClosedWithoutToken() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                "/internal/sync/es-connections", String.class);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
    }

    @Test
    void mysqlConnectionEndpointFailsClosedWithoutToken() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                "/internal/sync/mysql-connection?name=x&env=prod", String.class);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
    }

    @Test
    void infrastructureApiRequiresQuoteHubToken() {
        // 没有 Bearer token：不能是 200，也不能是 500
        ResponseEntity<String> response =
                restTemplate.getForEntity("/api/infrastructure/session", String.class);
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
    }

    @Test
    void consoleDirectoryAndIndexBothServeSpaHtml() {
        ResponseEntity<String> dirResp = restTemplate.getForEntity("/console/", String.class);
        assertEquals(HttpStatus.OK, dirResp.getStatusCode(), "/console/ 必须转发至 index.html");
        assertTrue(dirResp.getBody() != null && dirResp.getBody().contains("<div id=\"root\">"),
                "/console/ 必须返回控制台 SPA 挂载点");

        ResponseEntity<String> idxResp = restTemplate.getForEntity("/console/index.html", String.class);
        assertEquals(HttpStatus.OK, idxResp.getStatusCode(), "/console/index.html 必须返回 200");
        assertTrue(idxResp.getBody() != null && idxResp.getBody().contains("<div id=\"root\">"));
    }

    @Test
    void mcpEndpointFailsClosedWhenHostAllowlistIsEmptyByDefault() throws Exception {
        ResponseEntity<String> response = restTemplate.getForEntity("/mcp", String.class);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        JsonNode body = objectMapper.readTree(response.getBody());
        assertEquals("MCP_IP_DENIED", body.path("error").path("data").path("errorCode").asText());
    }
}

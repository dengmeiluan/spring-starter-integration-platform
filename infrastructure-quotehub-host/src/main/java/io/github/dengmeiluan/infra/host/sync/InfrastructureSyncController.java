package io.github.dengmeiluan.infra.host.sync;

import io.github.dengmeiluan.infra.audit.BridgingInfrastructureAuditLogger;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.security.IpAllowlistMatcher;
import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpServletRequest;
import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内部同步端点：供同机 ES 独立服务拉取 ES 连接与凭据，并提供发版脚本用的健康探针。
 *
 * <p><b>路径与鉴权</b>：挂在 {@code /internal/sync/**（对外 /quotehub/infra/internal/sync/**）} 下，
 * 不依赖用户 JWT（调用方是服务而不是人），改用服务令牌
 * {@code X-Infra-Sync-Token} 与 {@code QUOTEHUB_INFRA_SYNC_TOKEN} 做常量时间比较。
 * 令牌未配置或为空时<b>一律 403</b>（fail closed）——运维漏配的后果必须是「拉不到数据」，
 * 而不是「任何人都能拿到 ES 密码」。</p>
 *
 * <p><b>暴露面</b>：nginx 不应把 {@code /internal/} 路径转发到公网；同时本端点自身在所有请求
 * （包括 {@code /health}）最顶层、早于 {@code X-Infra-Sync-Token} 校验执行 Fail-Closed 精确来源 IP 白名单
 * （{@code quotehub.infra.sync-allowed-cidrs} + {@link TrustedClientIpResolver}），未配置或未命中一律 403。</p>
 *
 * <p><b>日志与审计红线</b>：响应体里的密码与请求头里的同步令牌绝不进日志、绝不进审计；
 * 403 拒绝与凭据同步成功/失败一律记录安全审计。</p>
 */
@RestController
@RequestMapping("/internal/sync")
public class InfrastructureSyncController implements BeanFactoryAware {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureSyncController.class);
    private static final String INFRA_READ_DATASOURCE_BEAN = "infrastructureReadDataSource";
    private static final String INFRA_MAINTENANCE_DATASOURCE_BEAN = "infrastructureDataSource";
    private static final int INFRA_PG_HEALTH_QUERY_TIMEOUT_SECONDS = 2;

    private static final String SYNC_TOKEN_HEADER = "X-Infra-Sync-Token";
    private static final String AUDIT_MODULE = "infrastructure-internal-sync";
    private static final String AUDIT_ACTOR = "internal-sync";

    private final EsConnectionSyncService esConnectionSyncService;
    private final MysqlConnectionSyncService mysqlConnectionSyncService;
    private final JdbcTemplate jdbcTemplate;
    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectProvider<InfrastructureConnectionService> connectionServiceProvider;
    private final ObjectProvider<InfrastructureAuditLogger> auditLoggerProvider;
    private final ObjectProvider<InfraSecurityAuditService> securityAuditServiceProvider;
    private final byte[] expectedSyncToken;
    private final IpAllowlistMatcher allowedMatcher;
    private final TrustedClientIpResolver clientIpResolver;
    private volatile BeanFactory beanFactory;

    @Override
    public void setBeanFactory(BeanFactory beanFactory) {
        this.beanFactory = beanFactory;
    }

    public InfrastructureSyncController(EsConnectionSyncService esConnectionSyncService,
                                        MysqlConnectionSyncService mysqlConnectionSyncService,
                                        JdbcTemplate jdbcTemplate,
                                        RedisTemplate<String, Object> redisTemplate,
                                        ObjectProvider<InfrastructureConnectionService> connectionServiceProvider,
                                        @Value("${quotehub.infra.sync-token:}") String syncToken) {
        this(esConnectionSyncService, mysqlConnectionSyncService, jdbcTemplate, redisTemplate,
                connectionServiceProvider, null, null, syncToken, "127.0.0.1,::1", "127.0.0.1,::1");
    }

    public InfrastructureSyncController(EsConnectionSyncService esConnectionSyncService,
                                        MysqlConnectionSyncService mysqlConnectionSyncService,
                                        JdbcTemplate jdbcTemplate,
                                        RedisTemplate<String, Object> redisTemplate,
                                        ObjectProvider<InfrastructureConnectionService> connectionServiceProvider,
                                        ObjectProvider<InfrastructureAuditLogger> auditLoggerProvider,
                                        ObjectProvider<InfraSecurityAuditService> securityAuditServiceProvider,
                                        @Value("${quotehub.infra.sync-token:}") String syncToken) {
        this(esConnectionSyncService, mysqlConnectionSyncService, jdbcTemplate, redisTemplate,
                connectionServiceProvider, auditLoggerProvider, securityAuditServiceProvider,
                syncToken, "127.0.0.1,::1", "127.0.0.1,::1");
    }

    @Autowired
    public InfrastructureSyncController(
            EsConnectionSyncService esConnectionSyncService,
            MysqlConnectionSyncService mysqlConnectionSyncService,
            JdbcTemplate jdbcTemplate,
            RedisTemplate<String, Object> redisTemplate,
            ObjectProvider<InfrastructureConnectionService> connectionServiceProvider,
            ObjectProvider<InfrastructureAuditLogger> auditLoggerProvider,
            ObjectProvider<InfraSecurityAuditService> securityAuditServiceProvider,
            @Value("${quotehub.infra.sync-token:}") String syncToken,
            @Value("${quotehub.infra.sync-allowed-cidrs:}") String syncAllowedCidrs,
            @Value("${quotehub.infra.trusted-proxies:127.0.0.1,::1}") String trustedProxies) {
        this.esConnectionSyncService = esConnectionSyncService;
        this.mysqlConnectionSyncService = mysqlConnectionSyncService;
        this.jdbcTemplate = jdbcTemplate;
        this.redisTemplate = redisTemplate;
        this.connectionServiceProvider = connectionServiceProvider;
        this.auditLoggerProvider = auditLoggerProvider;
        this.securityAuditServiceProvider = securityAuditServiceProvider;
        this.expectedSyncToken = syncToken == null ? new byte[0] : syncToken.getBytes(StandardCharsets.UTF_8);
        this.allowedMatcher = parseMatcher(syncAllowedCidrs);
        this.clientIpResolver = buildIpResolver(trustedProxies);
        if (this.allowedMatcher.isEmpty()) {
            log.warn("[QuoteHubInfraHost] quotehub.infra.sync-allowed-cidrs 未配置或无有效地址："
                    + "/internal/sync/** 将一律返回 403（fail closed）。配置后需重启生效。");
        }
        if (this.expectedSyncToken.length == 0) {
            log.warn("[QuoteHubInfraHost] QUOTEHUB_INFRA_SYNC_TOKEN 未配置："
                    + "{} 将一律返回 403（fail closed）。配置后需重启生效。", SYNC_TOKEN_HEADER);
        }
    }

    /** 兼容旧单测签名（无 HttpServletRequest 入参时从上下文提取，缺省 fail-closed）。 */
    public ResponseEntity<Map<String, Object>> esConnections(String providedToken) {
        return esConnections(providedToken, currentHttpRequest());
    }

    /**
     * 拉取全部 ELASTICSEARCH 连接（含凭据）。
     *
     * <p>返回 {@code {"code":200,"data":[...]}}；单条不可交付时该条带 {@code skipReason}，
     * 整轮失败返回非 200，让下游保留上次快照。</p>
     */
    @GetMapping("/es-connections")
    public ResponseEntity<Map<String, Object>> esConnections(
            @RequestHeader(value = SYNC_TOKEN_HEADER, required = false) String providedToken,
            HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> ipDenied = checkIpAllowlist(
                "es-connections", "/internal/sync/es-connections", request);
        if (ipDenied != null) {
            return ipDenied;
        }
        if (!tokenMatches(providedToken)) {
            log.warn("[InfraSync] 拒绝内部同步请求：服务令牌缺失或不匹配");
            auditSync("INTERNAL_SYNC_ES_CONNECTIONS_DENIED", "/internal/sync/es-connections",
                    false, "FORBIDDEN:INVALID_SYNC_TOKEN",
                    "endpoint=es-connections;reason="
                            + (expectedSyncToken.length == 0 ? "token_unconfigured" : "token_mismatch"));
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .cacheControl(CacheControl.noStore())
                    .body(errorBody(403, "forbidden"));
        }
        try {
            List<EsConnectionSyncItem> items = esConnectionSyncService.listEsConnections();
            int total = items == null ? 0 : items.size();
            int delivered = 0;
            if (items != null) {
                for (EsConnectionSyncItem item : items) {
                    if (item != null && (item.getSkipReason() == null || item.getSkipReason().trim().isEmpty())) {
                        delivered++;
                    }
                }
            }
            auditSync("INTERNAL_SYNC_ES_CONNECTIONS", "/internal/sync/es-connections",
                    true, null,
                    "endpoint=es-connections;total=" + total + ";delivered=" + delivered);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("code", 200);
            body.put("data", items);
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .header("Pragma", "no-cache")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body);
        } catch (IllegalStateException notEnabled) {
            log.warn("[InfraSync] 连接中心未启用：{}", notEnabled.getMessage());
            auditSync("INTERNAL_SYNC_ES_CONNECTIONS", "/internal/sync/es-connections",
                    false, "SERVICE_UNAVAILABLE:INFRA_DISABLED",
                    "endpoint=es-connections;status=503");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(errorBody(503, "连接中心未启用"));
        } catch (io.github.dengmeiluan.infra.common.BizException bizFailure) {
            // 业务异常（如 DATA_STORE_UNAVAILABLE / 快照未就绪）：message 是结构化错误码，
            // 对排障有决定性作用，可回给调用方；不回堆栈、不回任何凭据
            log.warn("[InfraSync] 连接中心业务异常: {}", clip(bizFailure.getMessage(), 200));
            auditSync("INTERNAL_SYNC_ES_CONNECTIONS", "/internal/sync/es-connections",
                    false, "SERVICE_UNAVAILABLE:" + safeTag(bizFailure.getMessage()),
                    "endpoint=es-connections;status=503");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(errorBody(503, clip(bizFailure.getMessage(), 200)));
        } catch (RuntimeException failure) {
            // 其它异常可能带连接串/驱动细节，只回异常类型
            log.warn("[InfraSync] 拉取 ES 连接失败: {}", failure.getClass().getSimpleName());
            auditSync("INTERNAL_SYNC_ES_CONNECTIONS", "/internal/sync/es-connections",
                    false, "INTERNAL_ERROR:" + failure.getClass().getSimpleName(),
                    "endpoint=es-connections;status=500");
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(errorBody(500, "连接中心拉取失败"));
        }
    }

    /** 兼容旧单测签名（无 HttpServletRequest 入参时从上下文提取，缺省 fail-closed）。 */
    public ResponseEntity<Map<String, Object>> mysqlConnection(
            String providedToken, String name, String env) {
        return mysqlConnection(providedToken, name, env, currentHttpRequest());
    }

    /**
     * 解析一条 MYSQL / POLARDB_MYSQL 只读连接（含凭据），供 QuoteHub 主站期货发布使用。
     *
     * <p>{@code name} 匹配 dataId 或 displayName；{@code env} 必须与连接环境标签一致
     * （同名连接跨环境共存，靠标签区分）。失败返回非 200，主站据此报明确业务错误。</p>
     */
    @GetMapping("/mysql-connection")
    public ResponseEntity<Map<String, Object>> mysqlConnection(
            @RequestHeader(value = SYNC_TOKEN_HEADER, required = false) String providedToken,
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "env", required = false) String env,
            HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> ipDenied = checkIpAllowlist(
                "mysql-connection", "/internal/sync/mysql-connection", request);
        if (ipDenied != null) {
            return ipDenied;
        }
        if (!tokenMatches(providedToken)) {
            log.warn("[InfraSync] 拒绝内部同步请求：服务令牌缺失或不匹配");
            auditSync("INTERNAL_SYNC_MYSQL_CONNECTION_DENIED", "/internal/sync/mysql-connection",
                    false, "FORBIDDEN:INVALID_SYNC_TOKEN",
                    "endpoint=mysql-connection;name=" + safeTag(name)
                            + ";env=" + safeTag(env)
                            + ";reason="
                            + (expectedSyncToken.length == 0 ? "token_unconfigured" : "token_mismatch"));
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .cacheControl(CacheControl.noStore())
                    .body(errorBody(403, "forbidden"));
        }
        try {
            MysqlConnectionSyncItem item = mysqlConnectionSyncService.resolve(name, env);
            String resolvedEnv = (item != null && item.getEnv() != null) ? item.getEnv() : env;
            String connId = item == null ? null : item.getConnectionId();
            auditSync("INTERNAL_SYNC_MYSQL_CONNECTION", "/internal/sync/mysql-connection",
                    true, null,
                    "endpoint=mysql-connection;name=" + safeTag(name)
                            + ";env=" + safeTag(resolvedEnv)
                            + ";connectionId=" + safeTag(connId));
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("code", 200);
            body.put("data", item);
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .header("Pragma", "no-cache")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body);
        } catch (IllegalStateException notEnabled) {
            log.warn("[InfraSync] 连接中心未启用：{}", notEnabled.getMessage());
            auditSync("INTERNAL_SYNC_MYSQL_CONNECTION", "/internal/sync/mysql-connection",
                    false, "SERVICE_UNAVAILABLE:INFRA_DISABLED",
                    "endpoint=mysql-connection;name=" + safeTag(name) + ";env=" + safeTag(env) + ";status=503");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(errorBody(503, "连接中心未启用"));
        } catch (io.github.dengmeiluan.infra.common.BizException bizFailure) {
            /* 业务可读原因（未登记/环境不符/凭据受限）回给主站展示，不含凭据 */
            log.warn("[InfraSync] MYSQL 连接解析失败: {}", bizFailure.getMessage());
            auditSync("INTERNAL_SYNC_MYSQL_CONNECTION", "/internal/sync/mysql-connection",
                    false, "SYNC_REJECTED:" + safeTag(bizFailure.getMessage()),
                    "endpoint=mysql-connection;name=" + safeTag(name) + ";env=" + safeTag(env) + ";status=404");
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(errorBody(404, bizFailure.getMessage()));
        } catch (RuntimeException failure) {
            log.warn("[InfraSync] MYSQL 连接解析异常: {}", failure.getClass().getSimpleName());
            auditSync("INTERNAL_SYNC_MYSQL_CONNECTION", "/internal/sync/mysql-connection",
                    false, "INTERNAL_ERROR:" + failure.getClass().getSimpleName(),
                    "endpoint=mysql-connection;name=" + safeTag(name) + ";env=" + safeTag(env) + ";status=500");
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(errorBody(500, "连接中心解析失败"));
        }
    }

    public ResponseEntity<Map<String, Object>> health() {
        return health(currentHttpRequest());
    }

    /**
     * 发版脚本用的健康探针（受同一 IP 白名单保护，仅登记服务器可达）。
     *
     * <p>{@code status} 表示进程存活（能应答即 UP）；{@code db}/{@code redis}/{@code infra}
     * 分别是依赖的即时状态，便于发布脚本区分「起来了但连不上库」与「没起来」。</p>
     */
    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health(HttpServletRequest request) {
        ResponseEntity<Map<String, Object>> ipDenied = checkIpAllowlist(
                "health", "/internal/sync/health", request);
        if (ipDenied != null) {
            return ipDenied;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        boolean infraServiceReady = connectionServiceProvider.getIfAvailable() != null;
        boolean infraPgReady = infraPgUp();
        data.put("status", "UP");
        data.put("db", dbUp() ? "UP" : "DOWN");
        data.put("redis", redisUp() ? "UP" : "DOWN");
        data.put("infraPg", infraPgReady ? "UP" : "DOWN");
        data.put("infra", (infraServiceReady && infraPgReady) ? "UP" : "DOWN");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 200);
        body.put("data", data);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("Pragma", "no-cache")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    private ResponseEntity<Map<String, Object>> checkIpAllowlist(String endpoint,
                                                                 String url,
                                                                 HttpServletRequest request) {
        TrustedClientIpResolver.ResolvedClientIp resolved = clientIpResolver.resolve(request);
        String clientIp = resolved.getClientIp();
        if (!allowedMatcher.isEmpty() && allowedMatcher.matches(clientIp)) {
            return null;
        }
        boolean spoof = resolved.isSpoofSuspected(allowedMatcher);
        log.warn("[InfraSync] 拒绝非法来源 IP 访问内部同步端点: endpoint={} clientIp={} remoteIp={} spoof={}",
                endpoint, safeTag(clientIp), safeTag(resolved.getRemoteIp()), Boolean.valueOf(spoof));
        auditIpDenied(endpoint, url, request, resolved, spoof);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 403);
        body.put("errorCode", InfraSecurityAuditService.GUARD_INTERNAL_SYNC_IP_DENIED);
        body.put("message", "forbidden");
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    private void auditIpDenied(String endpoint,
                               String url,
                               HttpServletRequest request,
                               TrustedClientIpResolver.ResolvedClientIp resolved,
                               boolean spoof) {
        InfraSecurityAuditService securityAudit = securityAuditServiceProvider == null
                ? null : securityAuditServiceProvider.getIfAvailable();
        if (securityAudit != null) {
            try {
                securityAudit.recordGuardDenial(
                        InfraSecurityAuditRecord.CHANNEL_SYSTEM,
                        InfraSecurityAuditRecord.ACTOR_MACHINE,
                        null,
                        AUDIT_ACTOR,
                        InfraSecurityAuditRecord.DOMAIN_SECURITY,
                        AUDIT_MODULE,
                        "INTERNAL_SYNC_IP_BLOCKED",
                        "endpoint=" + endpoint,
                        null,
                        InfraSecurityAuditService.GUARD_INTERNAL_SYNC_IP_DENIED,
                        InfraSecurityAuditRecord.RISK_CRITICAL,
                        "内部同步来源 IP 不在允许白名单内",
                        request,
                        resolved,
                        spoof);
            } catch (RuntimeException ex) {
                log.warn("[InfraSync] 统一安全审计 IP 拒绝写入失败: {}", ex.getClass().getSimpleName());
            }
            auditHostDelegateOnly("INTERNAL_SYNC_IP_BLOCKED", url, false,
                    InfraSecurityAuditService.GUARD_INTERNAL_SYNC_IP_DENIED, "endpoint=" + endpoint);
        } else {
            auditSync("INTERNAL_SYNC_IP_BLOCKED", url, false,
                    InfraSecurityAuditService.GUARD_INTERNAL_SYNC_IP_DENIED, "endpoint=" + endpoint);
        }
    }

    private void auditHostDelegateOnly(String action, String url, boolean success, String errorMsg, String resource) {
        InfrastructureAuditLogger logger = auditLoggerProvider == null ? null : auditLoggerProvider.getIfAvailable();
        if (logger instanceof BridgingInfrastructureAuditLogger) {
            logger = ((BridgingInfrastructureAuditLogger) logger).getDelegate();
        } else if (logger instanceof BridgingInfrastructureAuditLogger.BridgingNoOp) {
            logger = ((BridgingInfrastructureAuditLogger.BridgingNoOp) logger).getDelegate();
        }
        if (logger == null || logger instanceof NoOpInfrastructureAuditLogger) {
            return;
        }
        try {
            logger.audit(InfraAuditEvent.builder()
                    .module(AUDIT_MODULE)
                    .action(action)
                    .username(AUDIT_ACTOR)
                    .method("GET")
                    .url(url)
                    .success(success)
                    .errorMsg(errorMsg == null ? null : clip(errorMsg, 128))
                    .resource(clip(resource, 256))
                    .build());
        } catch (RuntimeException ex) {
            log.warn("[InfraSync] 宿主审计写入失败: {}", ex.getClass().getSimpleName());
        }
    }

    private static IpAllowlistMatcher parseMatcher(String csv) {
        if (csv == null || csv.trim().isEmpty()) {
            return IpAllowlistMatcher.empty();
        }
        return IpAllowlistMatcher.of(Collections.singletonList(csv));
    }

    private static TrustedClientIpResolver buildIpResolver(String trustedProxiesCsv) {
        if (trustedProxiesCsv == null || trustedProxiesCsv.trim().isEmpty()) {
            return TrustedClientIpResolver.directOnly();
        }
        return new TrustedClientIpResolver(Collections.singletonList(trustedProxiesCsv));
    }

    private static HttpServletRequest currentHttpRequest() {
        try {
            RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
            if (attrs instanceof ServletRequestAttributes) {
                return ((ServletRequestAttributes) attrs).getRequest();
            }
        } catch (RuntimeException ignored) {
            // ignore outside servlet request
        }
        return null;
    }

    private boolean dbUp() {
        try {
            Integer probe = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            return probe != null && probe == 1;
        } catch (RuntimeException dbFailure) {
            log.debug("[InfraSync] 健康检查：主库不可用 {}", dbFailure.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * 探测 Infra 独立 PG 数据源真实连通性。
     * 优先走交互读池（connectionTimeout=1.5s），避免 PG 故障时拖慢健康检查；
     * 因 starter 候选守卫关闭了 autowireCandidate，必须按名直取 Bean。
     */
    private boolean infraPgUp() {
        DataSource dataSource = resolveInfraDataSource();
        if (dataSource == null) {
            return beanFactory == null;
        }
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            try {
                statement.setQueryTimeout(INFRA_PG_HEALTH_QUERY_TIMEOUT_SECONDS);
            } catch (SQLFeatureNotSupportedException | AbstractMethodError ignored) {
                // 部分驱动或测试替身不支持 queryTimeout，交由连接池超时兜底
            }
            try (ResultSet rs = statement.executeQuery("SELECT 1")) {
                return rs.next();
            }
        } catch (Exception pgFailure) {
            log.debug("[InfraSync] 健康检查：Infra PG 不可用 {}", pgFailure.getClass().getSimpleName());
            return false;
        }
    }

    private DataSource resolveInfraDataSource() {
        BeanFactory factory = this.beanFactory;
        if (factory == null) {
            return null;
        }
        for (String beanName : new String[]{INFRA_READ_DATASOURCE_BEAN, INFRA_MAINTENANCE_DATASOURCE_BEAN}) {
            if (factory.containsBean(beanName)) {
                try {
                    return factory.getBean(beanName, DataSource.class);
                } catch (RuntimeException ignored) {
                    // 回落下一个候选数据源名
                }
            }
        }
        return null;
    }

    private boolean redisUp() {
        try {
            RedisConnection connection = redisTemplate.getConnectionFactory() == null
                    ? null : redisTemplate.getConnectionFactory().getConnection();
            if (connection == null) {
                return false;
            }
            try {
                return "PONG".equalsIgnoreCase(connection.ping());
            } finally {
                connection.close();
            }
        } catch (RuntimeException redisFailure) {
            log.debug("[InfraSync] 健康检查：Redis 不可用 {}", redisFailure.getClass().getSimpleName());
            return false;
        }
    }

    /** 常量时间比较；任一侧为空一律不匹配（fail closed）。 */
    private boolean tokenMatches(String providedToken) {
        if (expectedSyncToken.length == 0 || providedToken == null) {
            return false;
        }
        byte[] provided = providedToken.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expectedSyncToken, provided);
    }

    private static Map<String, Object> errorBody(int code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("message", message);
        return body;
    }

    /** 错误文案截断：异常 message 可能很长，避免把 1KB 的堆栈摘要塞进响应体。 */
    private static String clip(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private void auditSync(String action, String url, boolean success, String errorMsg, String resource) {
        InfraAuditEvent event = InfraAuditEvent.builder()
                .module(AUDIT_MODULE)
                .action(action)
                .username(AUDIT_ACTOR)
                .method("GET")
                .url(url)
                .success(success)
                .errorMsg(errorMsg == null ? null : clip(errorMsg, 128))
                .resource(clip(resource, 256))
                .build();
        boolean recordedToUnified = false;
        InfrastructureAuditLogger logger = auditLoggerProvider == null ? null : auditLoggerProvider.getIfAvailable();
        if (logger != null && !(logger instanceof NoOpInfrastructureAuditLogger)) {
            try {
                logger.audit(event);
                if (logger.getClass().getName().contains("BridgingInfrastructureAuditLogger")) {
                    recordedToUnified = true;
                }
            } catch (RuntimeException ex) {
                log.warn("[InfraSync] 宿主审计写入失败: {}", ex.getClass().getSimpleName());
            }
        }
        if (!recordedToUnified && securityAuditServiceProvider != null) {
            InfraSecurityAuditService securityAuditService = securityAuditServiceProvider.getIfAvailable();
            if (securityAuditService != null) {
                try {
                    securityAuditService.recordFromInfraEvent(event);
                } catch (RuntimeException ex) {
                    log.warn("[InfraSync] 统一安全审计写入失败: {}", ex.getClass().getSimpleName());
                }
            }
        }
    }

    private static String safeTag(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "-";
        }
        String sanitized = raw.replace('\r', ' ').replace('\n', ' ').replace(';', '_').trim();
        return clip(sanitized, 64);
    }
}

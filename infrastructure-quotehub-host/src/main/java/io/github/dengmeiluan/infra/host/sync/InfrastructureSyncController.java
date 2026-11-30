package io.github.dengmeiluan.infra.host.sync;

import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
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
 * <p><b>暴露面</b>：nginx 不应把 {@code /internal/} 路径转发到公网；本端点本身也不做网段判断，
 * 依赖部署层收敛（见 README「服务令牌轮换」与 nginx 路径清单）。</p>
 *
 * <p><b>日志红线</b>：响应体里的密码绝不进日志；失败只记录异常类型。</p>
 */
@RestController
@RequestMapping("/internal/sync")
public class InfrastructureSyncController {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureSyncController.class);

    private static final String SYNC_TOKEN_HEADER = "X-Infra-Sync-Token";

    private final EsConnectionSyncService esConnectionSyncService;
    private final MysqlConnectionSyncService mysqlConnectionSyncService;
    private final JdbcTemplate jdbcTemplate;
    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectProvider<InfrastructureConnectionService> connectionServiceProvider;
    private final byte[] expectedSyncToken;

    public InfrastructureSyncController(EsConnectionSyncService esConnectionSyncService,
                                        MysqlConnectionSyncService mysqlConnectionSyncService,
                                        JdbcTemplate jdbcTemplate,
                                        RedisTemplate<String, Object> redisTemplate,
                                        ObjectProvider<InfrastructureConnectionService> connectionServiceProvider,
                                        @Value("${quotehub.infra.sync-token:}") String syncToken) {
        this.esConnectionSyncService = esConnectionSyncService;
        this.mysqlConnectionSyncService = mysqlConnectionSyncService;
        this.jdbcTemplate = jdbcTemplate;
        this.redisTemplate = redisTemplate;
        this.connectionServiceProvider = connectionServiceProvider;
        this.expectedSyncToken = syncToken == null ? new byte[0] : syncToken.getBytes(StandardCharsets.UTF_8);
        if (this.expectedSyncToken.length == 0) {
            log.warn("[QuoteHubInfraHost] QUOTEHUB_INFRA_SYNC_TOKEN 未配置："
                    + "{} 将一律返回 403（fail closed）。配置后需重启生效。", SYNC_TOKEN_HEADER);
        }
    }

    /**
     * 拉取全部 ELASTICSEARCH 连接（含凭据）。
     *
     * <p>返回 {@code {"code":200,"data":[...]}}；单条不可交付时该条带 {@code skipReason}，
     * 整轮失败返回非 200，让下游保留上次快照。</p>
     */
    @GetMapping("/es-connections")
    public ResponseEntity<Map<String, Object>> esConnections(
            @RequestHeader(value = SYNC_TOKEN_HEADER, required = false) String providedToken) {
        if (!tokenMatches(providedToken)) {
            log.warn("[InfraSync] 拒绝内部同步请求：服务令牌缺失或不匹配");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(errorBody(403, "forbidden"));
        }
        try {
            List<EsConnectionSyncItem> items = esConnectionSyncService.listEsConnections();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("code", 200);
            body.put("data", items);
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body);
        } catch (IllegalStateException notEnabled) {
            log.warn("[InfraSync] 连接中心未启用：{}", notEnabled.getMessage());
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(errorBody(503, "连接中心未启用"));
        } catch (io.github.dengmeiluan.infra.common.BizException bizFailure) {
            // 业务异常（如 DATA_STORE_UNAVAILABLE / 快照未就绪）：message 是结构化错误码，
            // 对排障有决定性作用，可回给调用方；不回堆栈、不回任何凭据
            log.warn("[InfraSync] 连接中心业务异常: {}", clip(bizFailure.getMessage(), 200));
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(errorBody(503, clip(bizFailure.getMessage(), 200)));
        } catch (RuntimeException failure) {
            // 其它异常可能带连接串/驱动细节，只回异常类型
            log.warn("[InfraSync] 拉取 ES 连接失败: {}", failure.getClass().getSimpleName());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(errorBody(500, "连接中心拉取失败"));
        }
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
            @RequestParam(value = "env", required = false) String env) {
        if (!tokenMatches(providedToken)) {
            log.warn("[InfraSync] 拒绝内部同步请求：服务令牌缺失或不匹配");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(errorBody(403, "forbidden"));
        }
        try {
            MysqlConnectionSyncItem item = mysqlConnectionSyncService.resolve(name, env);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("code", 200);
            body.put("data", item);
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body);
        } catch (IllegalStateException notEnabled) {
            log.warn("[InfraSync] 连接中心未启用：{}", notEnabled.getMessage());
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(errorBody(503, "连接中心未启用"));
        } catch (io.github.dengmeiluan.infra.common.BizException bizFailure) {
            /* 业务可读原因（未登记/环境不符/凭据受限）回给主站展示，不含凭据 */
            log.warn("[InfraSync] MYSQL 连接解析失败: {}", bizFailure.getMessage());
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(errorBody(404, bizFailure.getMessage()));
        } catch (RuntimeException failure) {
            log.warn("[InfraSync] MYSQL 连接解析异常: {}", failure.getClass().getSimpleName());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(errorBody(500, "连接中心解析失败"));
        }
    }

    /**
     * 发版脚本用的健康探针（无鉴权，仅本机端口）。
     *
     * <p>{@code status} 表示进程存活（能应答即 UP）；{@code db}/{@code redis}/{@code infra}
     * 分别是依赖的即时状态，便于发布脚本区分「起来了但连不上库」与「没起来」。</p>
     */
    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("status", "UP");
        data.put("db", dbUp() ? "UP" : "DOWN");
        data.put("redis", redisUp() ? "UP" : "DOWN");
        data.put("infra", connectionServiceProvider.getIfAvailable() != null ? "UP" : "DOWN");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 200);
        body.put("data", data);
        return body;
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
}

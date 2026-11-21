package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.mcp.key.McpKeyException;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;

/**
 * MCP 访问控制：API-key 认证（Bearer）+ 配额预占 + 审计。
 *
 * <p><b>P1 改造的判定顺序（顺序本身就是契约）</b>：
 * <ol>
 *   <li>取 {@code Authorization: Bearer <token>}，缺失/空 → 401；</li>
 *   <li>查 {@link io.github.dengmeiluan.infra.mcp.key.McpKeyStore}（按 {@code SHA-256(明文)} 命中）
 *       → 命中且未撤销未过期 → 通过，principal 标 {@code source=store}；</li>
 *   <li><b>未命中</b>才回落宿主 yml 的 {@code keys}（bootstrap，定长比较）→ 通过则
 *       {@code source=config}；</li>
 *   <li>两条都没命中 → 401。</li>
 * </ol>
 *
 * <p>为什么 store 在前而不是「两边都试一遍取第一个命中」：yml key 不受配额约束，
 * 若把 yml 放在前面，一把 bootstrap key 就能绕过所有配额；而 store 在前意味着
 * 「面板里能撤销的 key」优先于「只能改 yml 重启才能改的 key」——撤销必须真的生效。
 *
 * <h3>为什么认证与计量是两个方法</h3>
 * 契约规定只有 {@code tools/call}（以及将来的 {@code resources/read}）计费，
 * {@code tools/list}、发现、{@code initialize}/{@code ping} 都不计（§C.4 计量口径）。
 * 若把配额预占塞进 {@code authenticate}，客户端每刷一次工具列表就吃掉一次额度——
 * 那是把「探活」变成「付费操作」。
 *
 * <p>不变式：yml key **不受配额约束**（但它照样受写门禁与生产写禁令约束，
 * 那两条不在本类）。
 */
public class McpAccessService {

    private static final Logger log = LoggerFactory.getLogger(McpAccessService.class);

    private final McpProperties properties;
    private final InfrastructureAuditLogger auditLogger;
    /** 可为 null（宿主未装配 store 时退化为纯 yml 认证，兼容既有两参构造的调用方）。 */
    private final McpKeyService keyService;

    public McpAccessService(McpProperties properties, InfrastructureAuditLogger auditLogger) {
        this(properties, auditLogger, null);
    }

    public McpAccessService(McpProperties properties, InfrastructureAuditLogger auditLogger,
                            McpKeyService keyService) {
        this.properties = properties;
        this.auditLogger = auditLogger;
        this.keyService = keyService;
    }

    /** 只认证（不计费）：用于 tools/list 与发现类请求。 */
    public McpPrincipal authenticate(String authorizationHeader) {
        String token = bearerToken(authorizationHeader);
        McpPrincipal principal = principalFromStore(token);
        if (principal != null) {
            return principal;
        }
        return principalFromConfig(token);
    }

    /**
     * 认证但**允许匿名**（P3 服务卡用）：有 Bearer 就解析出 principal（工具白名单要据此收窄），
     * 没有或无效则返回 null。
     *
     * <p>为什么 discovery 需要它：{@code GET /mcp} 与 {@code server/discover} 允许匿名访问
     * （客户端先协商再带 key），但当它**带了** key 时，服务卡里的工具面必须按白名单收窄——
     * 否则客户端会看到一个自己调不动的工具，然后每次都撞 403。
     * 注意这里的「无效 key 不报错」只适用于发现类请求：任何有副作用或读取数据的请求
     * 走的仍是 {@link #authenticate} / {@link #authorizeCall} 的 fail-closed 路径。
     */
    public McpPrincipal authenticateQuietly(String authorizationHeader) {
        if (authorizationHeader == null
                || !authorizationHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        try {
            return authenticate(authorizationHeader);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /**
     * 认证 + 配额预占（计量口径：tools/call）。超限抛 {@link McpException}（错误码 -32029，
     * HTTP 429 + Retry-After 由 {@link McpController} 落位）。
     */
    public McpPrincipal authorizeCall(String authorizationHeader) {
        String token = bearerToken(authorizationHeader);
        McpKeyRecord record = keyService == null ? null : keyService.authenticate(token);
        if (record != null) {
            try {
                keyService.reserveQuota(record);
            } catch (McpKeyException ex) {
                throw McpException.rateLimited(ex.getCode(), ex.getMessage(), ex.getRetryAfterSeconds());
            }
            return storePrincipal(record);
        }
        return principalFromConfig(token);
    }

    /** 一次调用的计量落账（成功失败都记；yml key 不计）。异常不得改变业务结果。 */
    public void recordCall(McpPrincipal principal, String tool, boolean success, long elapsedMillis) {
        if (principal == null || keyService == null || !principal.isStoreKey()) {
            return;
        }
        try {
            McpKeyRecord record = keyService.findById(principal.getKeyId());
            keyService.recordCall(record, tool, success, elapsedMillis);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] MCP 计量落账失败（不影响本次调用结果）：{}", ex.getMessage());
        }
    }

    /** 审计 MCP 调用（成功失败都记）。审计失败吞掉——不得改变业务结果。 */
    public void audit(McpPrincipal principal, String tool, String action, boolean success, String detail) {
        try {
            auditLogger.audit(InfraAuditEvent.builder()
                    .module("infrastructure-mcp")
                    .action(tool + "." + action)
                    .username(principal == null ? "anonymous" : principal.getName())
                    .method("MCP")
                    .url("/mcp#" + tool + "." + action)
                    .success(success)
                    .resource(detail == null ? "" : detail)
                    .build());
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] MCP 审计写入失败（不改变业务结果）：{}", ex.getMessage());
        }
    }

    // ───────────────────────── 内部 ─────────────────────────

    private String bearerToken(String authorizationHeader) {
        if (authorizationHeader == null
                || !authorizationHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw McpException.unauthorized();
        }
        String token = authorizationHeader.substring(7).trim();
        if (token.isEmpty()) {
            throw McpException.unauthorized();
        }
        return token;
    }

    private McpPrincipal principalFromStore(String token) {
        if (keyService == null) {
            return null;
        }
        McpKeyRecord record = keyService.authenticate(token);
        return record == null ? null : storePrincipal(record);
    }

    /**
     * store 记录 → principal。
     *
     * <p>{@code allowWrite} 由「被签发了哪些写权限串」派生（见 {@code McpKeyRecord.allowWrite()}）：
     * 面板签发时没有 allow-write 开关，边界就是权限串本身。写门禁与生产写禁令对
     * store key 与 yml key **完全同构**，因此没有第二条判定路径要维护。
     */
    private McpPrincipal storePrincipal(McpKeyRecord record) {
        // 2026-11-20：凭据口径随记录走（null/未知 → full，存量 key 零变化）。
        // 口径是**签发时定死**的快照——运行期改口径走 PUT /keys/{id}，下次认证生效，
        // 不做热更新（与本类「认证只读记录」的定位一致）。
        // 2026-11-21：改为装配完整策略（口径 + 字段白名单 + 命名空间，记录无字段 → 不限制）。
        return new McpPrincipal(record.getName(), new HashSet<String>(record.getPermissions()),
                record.allowWrite(), McpPrincipal.SOURCE_KEY_STORE,
                new ArrayList<String>(record.getAllowedTools()), record.getId(),
                McpCredentialPolicy.fromKey(record));
    }

    /** 回落：宿主 yml 的 bootstrap key（不受配额约束，principal 标注 source=config）。 */
    private McpPrincipal principalFromConfig(String token) {
        for (McpProperties.Key key : properties.getKeys()) {
            if (key.getToken() != null && !key.getToken().isEmpty()
                    && constantTimeEquals(token, key.getToken())) {
                return new McpPrincipal(key.getName(), new HashSet<String>(key.getPermissions()),
                        key.isAllowWrite(), McpPrincipal.SOURCE_CONFIG,
                        new ArrayList<String>(), null, configKeyScope(key));
            }
        }
        throw McpException.unauthorized();
    }

    /**
     * yml key 的口径装配（2026-11-20 G2）：留空 = full（存量零变化）；
     * 非空但未知 → WARN（带 key 名与原值）后回落 full。
     *
     * <p>为什么 WARN 而不是拒绝进门：bootstrap key 的职责是「总有一把能进门的钥匙」
     * （见 {@link McpProperties} keys 注释），配错口径把它变成 401 等于「换锁的时候把
     * 自己锁在门外」。但静默回落也不行——以为配了 meta 的运维实际握着一把 full key，
     * 那是口径错觉。所以：行为回落、日志喊话。
     */
    private static McpCredentialScope configKeyScope(McpProperties.Key key) {
        String raw = key.getCredentialScope();
        McpCredentialScope parsed = McpCredentialScope.parseStrict(raw);
        if (parsed != null) {
            return parsed;
        }
        if (raw != null && !raw.trim().isEmpty()) {
            log.warn("[Infrastructure] yml key \"{}\" 的 credentialScope=\"{}\" 无法识别"
                            + "（合法值：{}），回落 full——请改正配置；本次按最宽档放行",
                    key.getName(), raw, McpCredentialScope.wireNames());
        }
        return McpCredentialScope.FULL;
    }

    static boolean constantTimeEquals(String left, String right) {
        return MessageDigest.isEqual(left.getBytes(StandardCharsets.UTF_8),
                right.getBytes(StandardCharsets.UTF_8));
    }
}

package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.mcp.key.McpKeyException;
import io.github.dengmeiluan.infra.mcp.key.McpKeyFieldCatalog;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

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
     * 认证 + 配额预占（计量口径：tools/call / resources/read）。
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

    /**
     * 对已认证的 principal 单独预占配额（校验前置模式：参数/工具/动作/作用域校验全部通过后再扣配额）。
     */
    public void reserveQuota(McpPrincipal principal) {
        if (principal == null || !principal.isStoreKey() || keyService == null) {
            return;
        }
        McpKeyRecord record = keyService.findById(principal.getKeyId());
        if (record == null) {
            throw McpException.unauthorized();
        }
        try {
            keyService.reserveQuota(record);
        } catch (McpKeyException ex) {
            if ("REVOKED_OR_EXPIRED".equals(ex.getCode())) {
                throw McpException.unauthorized();
            }
            throw McpException.rateLimited(ex.getCode(), ex.getMessage(), ex.getRetryAfterSeconds());
        }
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
        McpCredentialScope globalDefault = McpCredentialScope.resolveDefault(properties.getDefaultCredentialScope());
        for (McpProperties.Key key : properties.getKeys()) {
            if (key.getToken() != null && !key.getToken().isEmpty()
                    && constantTimeEquals(token, key.getToken())) {
                return new McpPrincipal(key.getName(), new HashSet<String>(key.getPermissions()),
                        key.isAllowWrite(), McpPrincipal.SOURCE_CONFIG,
                        new ArrayList<String>(), null, configKeyPolicy(key, globalDefault));
            }
        }
        throw McpException.unauthorized();
    }

    /**
     * yml key 的凭据策略装配（2026-11-22 细粒度三件套）：credentialScope + fieldAllowlist
     * + namespaces → {@link McpCredentialPolicy}，与 store key 的
     * {@link McpCredentialPolicy#fromKey} 同一条装配链——出口接线（invoker 四出口/连接三点/
     * ResourceReader）只看 policy 一个对象，yml/store 两侧零分叉。
     *
     * <p>校验语义复用 {@code McpKeyService} 签发链的同一判据（词汇表唯一出处
     * {@code McpKeyFieldCatalog}：字段 ∈ 合法全集且非密码类；namespaces 每项非空白），
     * 但<b>处置方式不同</b>——REST 签发链对非法值 400（fail-closed 拒签发），
     * yml 装配链 WARN 后回落（fail-open 警告）。取舍：宿主配置错误不该炸启动
     * （bootstrap key 的职责是「总有一把能进门的钥匙」，见 {@link McpProperties} keys 注释，
     * 配错口径把它变成 401 等于「换锁的时候把自己锁在门外」），但也不能静默放行。
     *
     * <p><b>回落目标是 meta 最严档</b>（2026-11-22 裁决，替代 2026-11-20 G2 的「未知
     * scope 回落 full」）：细粒度配置写错了给 full 是<b>静默放大</b>——运维以为配了
     * 「endpoint 档 + 只看 url」，实际握着一把全量凭据可见的 key，而且没有人会发现；
     * 给 meta 是<b>显式收窄</b>——连接面上凭据坐标立刻全部消失，宿主第一次调用就会发现
     * 「怎么什么都看不到了」，顺着 WARN 日志来修配置。错误配置的两种失败形态里，
     * 「看得太少会立刻被发现」远比「看得太多没人知道」安全。key 本身仍能认证进门
     * （认证与口径是两道门），锁不死自己。
     *
     * <p>回落是整把三件套一起落 meta（不是只丢弃非法的那一件）：三件语义是同一条
     * 「能看到什么」判定链，丢件保留其余件会造出一件配错、其余件照常生效的混合态——
     * 那比整体收窄更难推理（「为什么 url 看得见而 host 看不见」）。
     *
     * <p><b>例外（2026-11-22 终审 P2）：namespaces 维度在回落档保留合法子集</b>——
     * 「整把」的论证只对「凭据口径」（scope + fieldAllowlist，回落=遮凭据）成立；
     * 把 namespaces 也一并置 null 是把「显式收窄」顺手放大成全量可见（凭据遮了但
     * 目录/坐标全量放开），与回落「显式收窄」的初衷自相矛盾。回落只该遮凭据，不该
     * 放大可见范围：namespaces 剔除空白/非法项后的合法子集照常生效；仅当原配置非空
     * 而合法子集为空（全部项非法，无从保留）时才置 null（维度放开）并 WARN 说明。
     */
    private static McpCredentialPolicy configKeyPolicy(McpProperties.Key key, McpCredentialScope globalDefault) {
        McpCredentialScope scope = McpCredentialScope.parseStrict(key.getCredentialScope());
        Set<String> allowlist = null;
        boolean legal = true;
        List<String> normalizedFields = normalizeTrimmed(key.getFieldAllowlist());
        if (!normalizedFields.isEmpty()) {
            for (String field : normalizedFields) {
                if (McpKeyFieldCatalog.isSecretField(field)) {
                    log.warn("[Infrastructure] yml key \"{}\" 的 fieldAllowlist 含密码类字段"
                            + " \"{}\"：密码类字段任何口径都不可见（合法字段是 {}）"
                            + "——该 key 凭据口径回落 meta 档（namespaces 合法子集仍收窄），请改正配置",
                            key.getName(), field, McpKeyFieldCatalog.describeAllFields());
                    legal = false;
                    break;
                }
                if (!McpKeyFieldCatalog.isAllowableField(field)) {
                    log.warn("[Infrastructure] yml key \"{}\" 的 fieldAllowlist 字段 \"{}\""
                            + " 无法识别：合法字段是 {}（留空 = 不限制；密码类字段不可选）"
                            + "——该 key 凭据口径回落 meta 档（namespaces 合法子集仍收窄），请改正配置",
                            key.getName(), field, McpKeyFieldCatalog.describeAllFields());
                    legal = false;
                    break;
                }
            }
            if (legal) {
                allowlist = new LinkedHashSet<String>(normalizedFields);
            }
        }
        Set<String> namespaces = null;
        if (legal && key.getNamespaces() != null && !key.getNamespaces().isEmpty()) {
            for (String item : key.getNamespaces()) {
                if (item == null || item.trim().isEmpty()) {
                    log.warn("[Infrastructure] yml key \"{}\" 的 namespaces 含空白项："
                            + "每一项都必须是非空白的 namespaceId（留空清单 = 不限制）"
                            + "——该 key 凭据口径回落 meta 档（namespaces 合法子集仍收窄），请改正配置",
                            key.getName());
                    legal = false;
                    break;
                }
            }
            if (legal) {
                namespaces = new LinkedHashSet<String>(normalizeTrimmed(key.getNamespaces()));
            }
        }
        if (scope == null && key.getCredentialScope() != null
                && !key.getCredentialScope().trim().isEmpty()) {
            log.warn("[Infrastructure] yml key \"{}\" 的 credentialScope=\"{}\" 无法识别"
                            + "（合法值：{}）——该 key 凭据口径回落 meta 档（namespaces"
                            + " 合法子集仍收窄）（2026-11-22 裁决：配错给 full 是静默放大，"
                            + "给 meta 是显式收窄），请改正配置",
                    key.getName(), key.getCredentialScope(), McpCredentialScope.wireNames());
            legal = false;
        }
        if (!legal) {
            return new McpCredentialPolicy(McpCredentialScope.META, null, fallbackNamespaces(key));
        }
        return new McpCredentialPolicy(scope != null ? scope : globalDefault, allowlist, namespaces);
    }

    /**
     * 回落档的 namespaces 收窄保留（2026-11-22 终审 P2）：取原配置剔除空白项后的
     * 合法子集——回落 meta 只该遮凭据，不该把目录/坐标可见范围顺手放大到全量
     * （「显式收窄」的配置在回落档仍然生效，见 {@link #configKeyPolicy} 例外说明）。
     * 原配置为 null/空 = 本就不限制，维持 null；原配置非空而合法子集为空（全部项
     * 非法，无从保留）才置 null（维度放开）并 WARN 说明。
     */
    private static Set<String> fallbackNamespaces(McpProperties.Key key) {
        List<String> original = key.getNamespaces();
        if (original == null || original.isEmpty()) {
            return null;
        }
        List<String> pruned = normalizeTrimmed(original);
        if (pruned.isEmpty()) {
            log.warn("[Infrastructure] yml key \"{}\" 回落 meta 档时 namespaces 原配置非空"
                    + " 但全部项为空白（无从保留合法子集）：命名空间维度只能放开（null），"
                    + "请改正配置（每项须为非空白 namespaceId；留空清单 = 不限制）",
                    key.getName());
            return null;
        }
        return new LinkedHashSet<String>(pruned);
    }

    /**
     * 清单归一（去空去重、trim、顺序保留）——与 {@code McpKeySpec.normalize} 同一语义。
     * 不直接复用它是因为那是 key 包的 package-private 方法（key 域只读，不改可见性），
     * 本地这六行是同一判据在装配侧的最小落地。
     */
    private static List<String> normalizeTrimmed(List<String> values) {
        LinkedHashSet<String> distinct = new LinkedHashSet<String>();
        if (values != null) {
            for (String value : values) {
                if (value != null && !value.trim().isEmpty()) {
                    distinct.add(value.trim());
                }
            }
        }
        return new ArrayList<String>(distinct);
    }

    static boolean constantTimeEquals(String left, String right) {
        return MessageDigest.isEqual(left.getBytes(StandardCharsets.UTF_8),
                right.getBytes(StandardCharsets.UTF_8));
    }
}

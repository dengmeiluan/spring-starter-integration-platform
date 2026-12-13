package io.github.dengmeiluan.infra.host.sync;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.core.EnvironmentDomains;
import io.github.dengmeiluan.infra.core.InfrastructureAutomationSecretAccess;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Map;

/**
 * 按连接标识 + 环境解析 MYSQL / POLARDB_MYSQL 只读连接，供 QuoteHub 主站期货发布使用。
 *
 * <p>逻辑移植自主站 {@code FuturesPublishDbAccessor.resolveConn}（主站已移除 starter，
 * 不能再进程内直调连接服务）：</p>
 * <ul>
 *   <li>同名连接在连接中心可能跨环境共存，必须按 environment 标签精确匹配；</li>
 *   <li>生产/受保护域（fail-closed，由 {@link EnvironmentDomains#isProductionDomain(String)} 判定）
 *       强制优先使用 {@code roHost/roPort/roUser/ro_passwd}，绝不回退或暴露 {@code rwUser/rw_passwd}；
 *       未配置 {@code roUser} 时，除非具备有效只读证明（{@code PROVEN_OBSERVE_ONLY/PROD_OBSERVE_PROVEN}）
 *       或明确只读标注且未被判为可写（{@code PROVEN_READ_WRITE/READ_WRITE/BLOCKED}），一律拒绝交付；</li>
 *   <li>用户态 reveal 被拒时按序走系统自动化通道，仍然被拒则明确报「凭据交付受限」，绝不绕过审计。</li>
 * </ul>
 *
 * <p><b>密码红线</b>：password 仅经内存写响应体，不进日志、不进异常 message。</p>
 */
@Service
public class MysqlConnectionSyncService {

    private static final Logger log = LoggerFactory.getLogger(MysqlConnectionSyncService.class);

    private static final int PAGE_SIZE = 500;
    private static final int MAX_PAGES = 20;

    private final ObjectProvider<InfrastructureConnectionService> connectionServiceProvider;
    private final ObjectProvider<InfrastructureAutomationSecretAccess> automationProvider;

    public MysqlConnectionSyncService(ObjectProvider<InfrastructureConnectionService> connectionServiceProvider,
                                      ObjectProvider<InfrastructureAutomationSecretAccess> automationProvider) {
        this.connectionServiceProvider = connectionServiceProvider;
        this.automationProvider = automationProvider;
    }

    public MysqlConnectionSyncItem resolve(String connectionName, String env) {
        if (blank(connectionName) || blank(env)) {
            throw new BizException("连接标识与环境不能为空");
        }
        InfrastructureConnectionService connectionService = connectionServiceProvider.getIfAvailable();
        if (connectionService == null) {
            throw new IllegalStateException("连接中心未启用（infrastructure.enabled=false）");
        }
        InfrastructureConnectionVO found = null;
        InfrastructureConnectionVO sameNameOtherEnv = null;
        int page = 1;
        while (true) {
            if (page > MAX_PAGES) {
                throw new BizException("连接中心分页查找 [" + connectionName + "] 超过 " + MAX_PAGES + " 页未命中");
            }
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            query.getProductTypes().add("MYSQL");
            query.getProductTypes().add("POLARDB_MYSQL");
            query.setPageSize(PAGE_SIZE);
            query.setPageNum(page);
            InfrastructureConnectionListVO list = connectionService.list(query);
            if (list == null || list.getRecords() == null || list.getRecords().isEmpty()) {
                break;
            }
            for (InfrastructureConnectionVO candidate : list.getRecords()) {
                boolean nameMatch = connectionName.equals(candidate.getDataId())
                        || connectionName.equals(candidate.getDisplayName());
                if (!nameMatch) {
                    continue;
                }
                if (envMatches(env, candidate.getEnvironment())) {
                    found = candidate;
                } else {
                    sameNameOtherEnv = candidate;
                }
            }
            if (found != null || list.getRecords().size() < PAGE_SIZE) {
                break;
            }
            page++;
        }
        if (found == null) {
            if (sameNameOtherEnv != null) {
                throw new BizException("连接中心找到同名连接 [" + connectionName + "] 但其环境标签为 ["
                        + sameNameOtherEnv.getEnvironment() + "],与目标环境 [" + env + "] 不符");
            }
            throw new BizException("连接中心未找到标识为 [" + connectionName + "] 且环境为 [" + env
                    + "] 的 MYSQL/POLARDB_MYSQL 连接");
        }
        return reveal(connectionService, found, connectionName, env);
    }

    private MysqlConnectionSyncItem reveal(InfrastructureConnectionService connectionService,
                                           InfrastructureConnectionVO connection,
                                           String connectionName, String env) {
        Map<String, String> detail = connection.getDetailFields() == null
                ? java.util.Collections.<String, String>emptyMap() : connection.getDetailFields();
        boolean production = EnvironmentDomains.isProductionDomain(connection.getEnvironment())
                || EnvironmentDomains.isProductionDomain(env);

        String roUser = firstNonBlank(detail.get("roUser"), detail.get("ro_user"),
                detail.get("readOnlyUser"), detail.get("readonlyUser"));
        String rwUser = firstNonBlank(detail.get("rwUser"), detail.get("rw_user"), detail.get("writeUser"));
        String rawHost = production
                ? firstNonBlank(detail.get("roHost"), detail.get("ro_host"), detail.get("readOnlyHost"),
                        detail.get("host"), detail.get("jdbcHost"))
                : firstNonBlank(detail.get("roHost"), detail.get("ro_host"), detail.get("readOnlyHost"),
                        detail.get("host"), detail.get("jdbcHost"));
        String explicitPort = production
                ? firstNonBlank(detail.get("roPort"), detail.get("ro_port"), detail.get("readOnlyPort"),
                        detail.get("port"))
                : firstNonBlank(detail.get("roPort"), detail.get("ro_port"), detail.get("port"));
        String[] parsedHost = splitEndpoint(rawHost);
        String host = parsedHost != null ? parsedHost[0] : null;
        String embeddedPort = parsedHost != null ? parsedHost[1] : null;
        if (blank(host)) {
            String[] endpoint = splitEndpoint(connection.getEndpointSummary());
            if (endpoint != null) {
                host = endpoint[0];
                if (blank(embeddedPort)) {
                    embeddedPort = endpoint[1];
                }
            }
        }
        String port = firstNonBlank(explicitPort, embeddedPort, parsePort(connection.getEndpointSummary()));
        if (blank(host)) {
            throw new BizException("连接 [" + connectionName + "(" + env + ")] 缺少 host/账号信息");
        }

        String username;
        String[] passwordFields;
        if (production) {
            if (isProvenReadWrite(connection)) {
                throw new BizException("连接 [" + connectionName + "(" + env
                        + ")] 生产凭据已被实证为可写账号(PROVEN_READ_WRITE)，拒绝交付");
            }
            if (!blank(roUser)) {
                username = roUser;
                // 若同时存在 rwUser，只允许取 ro_passwd，绝不把通用 password 混给只读同步
                passwordFields = blank(rwUser)
                        ? new String[]{"ro_passwd", "password"}
                        : new String[]{"ro_passwd"};
            } else {
                String candidate = firstNonBlank(detail.get("username"), detail.get("user"),
                        connection.getPrincipalSummary());
                if (blank(candidate)) {
                    if (!blank(rwUser)) {
                        throw new BizException("连接 [" + connectionName + "(" + env
                                + ")] 生产环境未配置只读账号(roUser)，拒绝回退交付可写账号(rwUser)");
                    }
                    throw new BizException("连接 [" + connectionName + "(" + env + ")] 缺少 host/账号信息");
                }
                boolean provenReadOnly = isProvenReadOnly(connection);
                if (!blank(rwUser) && candidate.equalsIgnoreCase(rwUser) && !provenReadOnly) {
                    throw new BizException("连接 [" + connectionName + "(" + env
                            + ")] 生产环境拒绝交付可写账号(rwUser)凭据，需配置 roUser/ro_passwd 或通过只读证明");
                }
                if (isExplicitWriteOrBlockedMode(connection) && !provenReadOnly) {
                    throw new BizException("连接 [" + connectionName + "(" + env
                            + ")] 生产环境凭据非只读模式且未通过只读证明，拒绝交付");
                }
                if (!provenReadOnly && !isReadOnlyAnnotated(connection, detail, candidate)) {
                    throw new BizException("连接 [" + connectionName + "(" + env
                            + ")] 生产环境账号未标注为只读且未通过只读证明，拒绝交付可写凭据");
                }
                username = candidate;
                passwordFields = new String[]{"ro_passwd", "password"};
            }
        } else {
            if (!blank(roUser)) {
                username = roUser;
                passwordFields = new String[]{"ro_passwd", "password"};
            } else {
                username = firstNonBlank(detail.get("username"), detail.get("user"), rwUser,
                        connection.getPrincipalSummary());
                passwordFields = new String[]{"password", "ro_passwd"};
            }
            if (blank(username)) {
                throw new BizException("连接 [" + connectionName + "(" + env + ")] 缺少 host/账号信息");
            }
        }

        if (blank(port)) {
            port = "3306";
        }
        if (connection.getSecretState() != SecretState.AVAILABLE) {
            throw new BizException("连接 [" + connectionName + "(" + env + ")] 凭据状态不可自动交付("
                    + connection.getSecretState() + ")");
        }
        MysqlConnectionSyncItem item = new MysqlConnectionSyncItem();
        item.setConnectionId(connection.getConnectionId() == null ? null : connection.getConnectionId().trim());
        item.setDisplayName(connection.getDisplayName());
        item.setHost(host);
        item.setPort(port);
        item.setUsername(username);
        item.setEnv(connection.getEnvironment());
        item.setPassword(revealPassword(connectionService, connection, production, roUser,
                item.getConnectionId(), connectionName, env, passwordFields));
        return item;
    }

    private String revealPassword(InfrastructureConnectionService connectionService,
                                  InfrastructureConnectionVO connection,
                                  boolean production,
                                  String roUser,
                                  String connectionId,
                                  String connectionName,
                                  String env,
                                  String[] passwordFields) {
        InfrastructureAutomationSecretAccess automation =
                automationProvider == null ? null : automationProvider.getIfAvailable();
        if (!production) {
            boolean hasRoUser = !blank(roUser);
            boolean provenRw = isProvenReadWrite(connection);
            java.util.List<String> allowedRevealFields = connection.getAllowedRevealFields();
            boolean roPasswdAllowed = allowedRevealFields != null && allowedRevealFields.contains("ro_passwd");
            boolean canUseUiReveal = hasRoUser && !provenRw && (roPasswdAllowed || automation == null);
            if (!canUseUiReveal) {
                if (automation == null) {
                    throw new BizException("连接 [" + connectionName + "(" + env + ")] 自动化凭据通道未装配，无法获取非只读凭据");
                }
                BizException lastAutoDenied = null;
                for (String field : passwordFields) {
                    try {
                        InfrastructureSecretVO secret = automation.revealForAutomation(connectionId, field);
                        String value = secret == null ? null : secret.getValue();
                        if (value != null && !value.trim().isEmpty()) {
                            return value;
                        }
                    } catch (BizException denied) {
                        lastAutoDenied = denied;
                    }
                }
                if (lastAutoDenied != null) {
                    throw new BizException("连接 [" + connectionName + "(" + env + ")] 凭据 reveal 被拒绝，请检查连接中心权限");
                }
                throw new BizException("连接 [" + connectionName + "(" + env + ")] reveal 返回的密码为空");
            }
            // 非生产域合法只读（roUser + 非 PROVEN_READ_WRITE + allowedRevealFields 含 ro_passwd）：优先 UI reveal，其余字段直走 automation
            BizException lastDenied = null;
            for (String field : passwordFields) {
                boolean uiFieldAllowed = ("ro_passwd".equals(field) && (roPasswdAllowed || automation == null))
                        || (allowedRevealFields != null && allowedRevealFields.contains(field));
                if (uiFieldAllowed) {
                    try {
                        InfrastructureSecretVO secret = connectionService.reveal(connectionId, field);
                        String value = secret == null ? null : secret.getValue();
                        if (value != null && !value.trim().isEmpty()) {
                            return value;
                        }
                    } catch (BizException denied) {
                        lastDenied = denied;
                    }
                }
                if (automation != null) {
                    try {
                        InfrastructureSecretVO secret = automation.revealForAutomation(connectionId, field);
                        String value = secret == null ? null : secret.getValue();
                        if (value != null && !value.trim().isEmpty()) {
                            return value;
                        }
                    } catch (BizException automationDenied) {
                        lastDenied = automationDenied;
                    }
                }
            }
            if (lastDenied != null) {
                throw new BizException("连接 [" + connectionName + "(" + env + ")] 凭据 reveal 被拒绝，请检查连接中心权限");
            }
            throw new BizException("连接 [" + connectionName + "(" + env + ")] reveal 返回的密码为空");
        }

        BizException lastDenied = null;
        for (String field : passwordFields) {
            try {
                InfrastructureSecretVO secret = connectionService.reveal(connectionId, field);
                String value = secret == null ? null : secret.getValue();
                if (value != null && !value.trim().isEmpty()) {
                    return value;
                }
            } catch (BizException denied) {
                lastDenied = denied;
                if (automation == null) {
                    continue;
                }
                try {
                    InfrastructureSecretVO secret = automation.revealForAutomation(connectionId, field);
                    String value = secret == null ? null : secret.getValue();
                    if (value != null && !value.trim().isEmpty()) {
                        return value;
                    }
                } catch (BizException automationDenied) {
                    lastDenied = automationDenied;
                }
            }
        }
        if (lastDenied != null) {
            /* 不绕过审计：逐字段被拒后明确失败，message 不带上游细节 */
            throw new BizException("连接 [" + connectionName + "(" + env + ")] 凭据 reveal 被拒绝，请检查连接中心权限");
        }
        throw new BizException("连接 [" + connectionName + "(" + env + ")] reveal 返回的密码为空");
    }

    private static boolean isProvenReadWrite(InfrastructureConnectionVO connection) {
        String proof = upper(connection.getPermissionProofStatus());
        return "PROVEN_READ_WRITE".equals(proof);
    }

    private static boolean isProvenReadOnly(InfrastructureConnectionVO connection) {
        String proof = upper(connection.getPermissionProofStatus());
        if ("PROVEN_OBSERVE_ONLY".equals(proof)) {
            return true;
        }
        String actionProfile = upper(connection.getPlatformActionProfile());
        String handoffProfile = upper(connection.getCredentialHandoffProfile());
        return "PROD_OBSERVE_PROVEN".equals(actionProfile) || "PROD_OBSERVE_PROVEN".equals(handoffProfile);
    }

    private static boolean isExplicitWriteOrBlockedMode(InfrastructureConnectionVO connection) {
        String accessMode = upper(connection.getAccessMode());
        if ("READ_WRITE".equals(accessMode) || "BLOCKED".equals(accessMode) || "RESTRICTED".equals(accessMode)) {
            return true;
        }
        String handoff = upper(connection.getCredentialHandoffProfile());
        if ("BLOCKED".equals(handoff)) {
            return true;
        }
        String reason = upper(connection.getReasonCode());
        return "BLOCKED_BY_POLICY".equals(reason) || "PRODUCTION_READ_ONLY_APPROVAL_REQUIRED".equals(reason);
    }

    private static boolean isReadOnlyAnnotated(InfrastructureConnectionVO connection,
                                               Map<String, String> detail,
                                               String username) {
        if ("READ_ONLY".equals(upper(connection.getAccessMode()))) {
            return true;
        }
        if ("PROD_READ_ONLY_ANNOTATED".equals(upper(connection.getPlatformActionProfile()))
                || "PROD_READ_ONLY_ANNOTATED".equals(upper(connection.getCredentialHandoffProfile()))) {
            return true;
        }
        String mode = upper(detail.get("credentialMode"));
        if ("READ_ONLY_PREFIX".equals(mode) || "READ_ONLY".equals(mode)) {
            return true;
        }
        return looksReadOnlyUsername(username);
    }

    private static boolean looksReadOnlyUsername(String username) {
        if (blank(username)) {
            return false;
        }
        String lower = username.trim().toLowerCase(Locale.ROOT);
        if (lower.contains("rw_") || lower.contains("_rw") || lower.contains("write")
                || lower.contains("admin") || "root".equals(lower)) {
            return false;
        }
        return "ro".equals(lower)
                || "readonly".equals(lower)
                || lower.startsWith("ro_")
                || lower.startsWith("ro-")
                || lower.startsWith("readonly")
                || lower.startsWith("read_only")
                || lower.startsWith("reader_")
                || lower.endsWith("_ro")
                || lower.endsWith("-ro")
                || lower.endsWith("_readonly")
                || lower.endsWith("_read_only")
                || lower.endsWith("_reader");
    }

    private static String upper(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    /** 环境标签匹配（忽略大小写；prod 兼容 production/prd 变体），与主站同口径。 */
    private static boolean envMatches(String env, String rawEnvironment) {
        String raw = rawEnvironment == null ? "" : rawEnvironment.trim();
        if (env.equalsIgnoreCase(raw)) {
            return true;
        }
        return "prod".equals(env) && ("production".equalsIgnoreCase(raw) || "prd".equalsIgnoreCase(raw));
    }

    /**
     * 规范化拆分端点为 {@code [host, port]}：
     * <ul>
     *   <li>剥离可选协议前缀（{@code jdbc:mysql://} / {@code mysql://} / {@code tcp://}）与尾随库路径 {@code /db?...}；</li>
     *   <li>多节点逗号列表取首节点；</li>
     *   <li>兼容 {@code host:3306}（PolarDB/Nacos 常见 {@code detailFields.roHost} 形态）与 IPv6 {@code [::1]:3306}，
     *       彻底避免下游按 {@code jdbc:mysql://%s:%s/%s} 拼接出双端口 {@code host:3306:3306} 引发 CommunicationsException。</li>
     * </ul>
     */
    static String[] splitEndpoint(String endpointSummary) {
        if (blank(endpointSummary)) {
            return null;
        }
        String first = endpointSummary.split(",")[0].trim();
        int schemeIdx = first.indexOf("://");
        if (schemeIdx >= 0) {
            first = first.substring(schemeIdx + 3);
        }
        int slashIdx = first.indexOf('/');
        if (slashIdx >= 0) {
            first = first.substring(0, slashIdx);
        }
        int queryIdx = first.indexOf('?');
        if (queryIdx >= 0) {
            first = first.substring(0, queryIdx);
        }
        first = first.trim();
        if (first.isEmpty()) {
            return null;
        }
        if (first.startsWith("[")) {
            int close = first.indexOf(']');
            if (close > 1) {
                String ipv6Host = first.substring(0, close + 1);
                String rest = first.substring(close + 1).trim();
                if (rest.startsWith(":") && isNumericPort(rest.substring(1))) {
                    return new String[]{ipv6Host, rest.substring(1).trim()};
                }
                return new String[]{ipv6Host, null};
            }
        }
        int idx = first.lastIndexOf(':');
        if (idx > 0 && idx < first.length() - 1) {
            String candidatePort = first.substring(idx + 1).trim();
            if (isNumericPort(candidatePort)) {
                return new String[]{first.substring(0, idx).trim(), candidatePort};
            }
        }
        return new String[]{first, null};
    }

    private static boolean isNumericPort(String candidate) {
        if (blank(candidate) || candidate.length() > 5) {
            return false;
        }
        for (int i = 0; i < candidate.length(); i++) {
            if (!Character.isDigit(candidate.charAt(i))) {
                return false;
            }
        }
        int p = Integer.parseInt(candidate);
        return p > 0 && p <= 65535;
    }

    private static String parsePort(String endpointSummary) {
        String[] parts = splitEndpoint(endpointSummary);
        return parts == null ? null : parts[1];
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (!blank(value)) {
                return value.trim();
            }
        }
        return null;
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }
}

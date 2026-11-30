package io.github.dengmeiluan.infra.host.sync;

import io.github.dengmeiluan.infra.common.BizException;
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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 按连接标识 + 环境解析 MYSQL / POLARDB_MYSQL 只读连接，供 QuoteHub 主站期货发布使用。
 *
 * <p>逻辑移植自主站 {@code FuturesPublishDbAccessor.resolveConn}（主站已移除 starter，
 * 不能再进程内直调连接服务）：</p>
 * <ul>
 *   <li>同名连接在连接中心可能跨环境共存，必须按 environment 标签精确匹配；</li>
 *   <li>host 取 {@code detailFields.host/jdbcHost}，port 取 {@code detailFields.port} 或
 *       {@code endpointSummary} 的端口，username 取 {@code detailFields.username/user/rwUser}
 *       再回退 {@code principalSummary}；</li>
 *   <li>密码按 MYSQL 解析形态逐个尝试 {@code password → ro_passwd}，用户态被拒再走系统
 *       自动化通道，仍然被拒则明确报「凭据交付受限」，绝不绕过审计。</li>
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
        String host = firstNonBlank(detail.get("host"), detail.get("jdbcHost"));
        String port = firstNonBlank(detail.get("port"), parsePort(connection.getEndpointSummary()));
        String username = firstNonBlank(detail.get("username"), detail.get("user"), detail.get("rwUser"),
                connection.getPrincipalSummary());
        if (blank(host)) {
            String[] endpoint = splitEndpoint(connection.getEndpointSummary());
            if (endpoint != null) {
                host = endpoint[0];
                if (blank(port)) {
                    port = endpoint[1];
                }
            }
        }
        if (blank(host) || blank(username)) {
            throw new BizException("连接 [" + connectionName + "(" + env + ")] 缺少 host/账号信息");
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
        item.setPassword(revealPassword(connectionService, item.getConnectionId(), connectionName, env));
        return item;
    }

    private String revealPassword(InfrastructureConnectionService connectionService, String connectionId,
                                  String connectionName, String env) {
        InfrastructureAutomationSecretAccess automation = automationProvider.getIfAvailable();
        BizException lastDenied = null;
        for (String field : new String[]{"password", "ro_passwd"}) {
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

    /** 环境标签匹配（忽略大小写；prod 兼容 production/prd 变体），与主站同口径。 */
    private static boolean envMatches(String env, String rawEnvironment) {
        String raw = rawEnvironment == null ? "" : rawEnvironment.trim();
        if (env.equalsIgnoreCase(raw)) {
            return true;
        }
        return "prod".equals(env) && ("production".equalsIgnoreCase(raw) || "prd".equalsIgnoreCase(raw));
    }

    private static String[] splitEndpoint(String endpointSummary) {
        if (blank(endpointSummary)) {
            return null;
        }
        String first = endpointSummary.split(",")[0].trim();
        int idx = first.lastIndexOf(':');
        if (idx <= 0 || idx == first.length() - 1) {
            return idx <= 0 ? new String[]{first, null} : null;
        }
        return new String[]{first.substring(0, idx), first.substring(idx + 1)};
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

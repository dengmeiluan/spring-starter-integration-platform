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
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 从连接中心按页拉取 {@code ELASTICSEARCH} 连接并揭示凭据，供 ES 独立服务同步。
 *
 * <p>逻辑移植自 QuoteHub 主站的 {@code ConnectionCenterEsConnContributor}（去掉 ES console 的
 * 黑名单/改名规则，那属于主站运营配置，不在本服务复制）：</p>
 * <ul>
 *   <li>只读已发布快照 {@code list(productTypes=ELASTICSEARCH, pageNum/pageSize)}，
 *       不触发 Nacos 全量刷新，零控制面压力；</li>
 *   <li>节点取 {@code detailFields.uris}，为空时回落 {@code endpointSummary}
 *       （PROD 未验证连接会剥掉 uris 但保留展示地址）；</li>
 *   <li>凭据走正门 {@code reveal}：服务级闸门（环境域/权限证明/交付画像）与审计落档是连接中心的
 *       既有安全设计，这里逐条尝试、被拒即记 {@code skipReason}，<b>绝不绕过、绝不吞审计</b>；</li>
 *   <li>用户态被拒后回落系统自动化通道（{@code InfrastructureAutomationSecretAccess}），
 *       该通道以系统管理员名义取用，审计随行；</li>
 *   <li>单条失败（不可交付、无节点、转换异常）只写 {@code skipReason}，不中断整轮。</li>
 * </ul>
 *
 * <p><b>密码红线</b>：password 仅经内存写入响应体，不进日志、不进 skipReason、
 * 不进任何异常 message。</p>
 */
@Service
public class EsConnectionSyncService {

    private static final Logger log = LoggerFactory.getLogger(EsConnectionSyncService.class);

    /** 连接中心 Normalizer 上限 1000，取保守值。 */
    private static final int PAGE_SIZE = 500;
    /** 防御上限：500 × 20 = 10000 条，超出视为异常止步。 */
    private static final int MAX_PAGES = 20;

    private static final String PRODUCT_TYPE_ELASTICSEARCH = "ELASTICSEARCH";

    private final ObjectProvider<InfrastructureConnectionService> connectionServiceProvider;
    private final ObjectProvider<InfrastructureAutomationSecretAccess> automationProvider;

    /** 连接 ID → 最近一次成功的 reveal 字段，减少「先试错再成功」造成的被拒审计噪音。 */
    private final Map<String, String> workingFieldCache = new ConcurrentHashMap<>();

    public EsConnectionSyncService(ObjectProvider<InfrastructureConnectionService> connectionServiceProvider,
                                   ObjectProvider<InfrastructureAutomationSecretAccess> automationProvider) {
        this.connectionServiceProvider = connectionServiceProvider;
        this.automationProvider = automationProvider;
    }

    /**
     * 拉取全部 ES 连接（分页）。
     *
     * @throws IllegalStateException 连接中心未装配（{@code infrastructure.enabled=false}）
     * @throws RuntimeException      整轮拉取失败——调用方应回非 200，让下游保留上次快照，
     *                               而不是把「拉不到」当成「没有集群」
     */
    public List<EsConnectionSyncItem> listEsConnections() {
        InfrastructureConnectionService connectionService = connectionServiceProvider.getIfAvailable();
        if (connectionService == null) {
            throw new IllegalStateException("连接中心未启用（infrastructure.enabled=false）");
        }
        List<EsConnectionSyncItem> out = new ArrayList<>();
        long total = Long.MAX_VALUE;
        int page = 1;
        int fetched = 0;
        while (fetched < total && page <= MAX_PAGES) {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            query.getProductTypes().add(PRODUCT_TYPE_ELASTICSEARCH);
            query.setPageSize(PAGE_SIZE);
            query.setPageNum(page);
            InfrastructureConnectionListVO listVO = connectionService.list(query);
            if (listVO == null || listVO.getRecords() == null || listVO.getRecords().isEmpty()) {
                break;
            }
            total = listVO.getTotal();
            for (InfrastructureConnectionVO connection : listVO.getRecords()) {
                out.add(convert(connectionService, connection));
            }
            fetched += listVO.getRecords().size();
            page++;
        }
        log.info("[InfraSync] ES 连接拉取完成：{} 条（total={}）", out.size(), total);
        return out;
    }

    /** 单条转换：不可同步的条目返回带 skipReason 的结果，绝不抛。 */
    private EsConnectionSyncItem convert(InfrastructureConnectionService connectionService,
                                         InfrastructureConnectionVO connection) {
        try {
            if (blank(connection.getConnectionId()) || blank(connection.getDisplayName())) {
                return skip(connection, "sourceId/名称缺失");
            }
            List<String> nodes = resolveNodes(connection);
            if (nodes.isEmpty()) {
                return skip(connection, "无可解析节点");
            }

            EsConnectionSyncItem item = new EsConnectionSyncItem();
            item.setConnectionId(connection.getConnectionId().trim());
            item.setDisplayName(connection.getDisplayName().trim());
            item.setUris(String.join(",", nodes));
            item.setEnv(connection.getEnvironment());
            if (!blank(connection.getPrincipalSummary())) {
                // principalSummary = 探针实际认证的期望账号，即下游建连所需用户名
                item.setUsername(connection.getPrincipalSummary().trim());
            }

            SecretState state = connection.getSecretState();
            if (state == SecretState.NONE) {
                // 无认证集群是合法形态：不需要凭据，也不该触发 reveal 审计
                return item;
            }
            if (state != SecretState.AVAILABLE) {
                return skip(connection, "凭据状态不可自动交付:" + state);
            }
            return revealInto(connectionService, connection, item, nodes);
        } catch (Exception failure) {
            // 只记异常类型，不拼接可能含凭据的 message
            log.warn("[InfraSync] 转换失败 {}: {}", connection.getConnectionId(),
                    failure.getClass().getSimpleName());
            return skip(connection, "转换失败:" + failure.getClass().getSimpleName());
        }
    }

    private List<String> resolveNodes(InfrastructureConnectionVO connection) {
        List<String> nodes = new ArrayList<>();
        String uris = connection.getDetailFields() == null ? null : connection.getDetailFields().get("uris");
        if (uris != null) {
            for (String uri : uris.split(",")) {
                if (!uri.trim().isEmpty()) {
                    nodes.add(uri.trim());
                }
            }
        }
        if (nodes.isEmpty() && !blank(connection.getEndpointSummary())) {
            // 兜底：PROD 域未验证连接的快照会剥掉 detailFields.uris（连接中心脱敏红线），
            // endpointSummary 恒为展示用完整地址（逗号口径与 uris 相同）
            for (String uri : connection.getEndpointSummary().split(",")) {
                if (!uri.trim().isEmpty()) {
                    nodes.add(uri.trim());
                }
            }
        }
        return nodes;
    }

    /**
     * 凭据级联：用户态 reveal（password/BASIC、apiKey/API_KEY）→ 系统自动化通道。
     * 每段成功即止；全部被拒时返回带 skipReason 的条目。
     */
    private EsConnectionSyncItem revealInto(InfrastructureConnectionService connectionService,
                                            InfrastructureConnectionVO connection,
                                            EsConnectionSyncItem item,
                                            List<String> nodes) {
        String connectionId = item.getConnectionId();
        InfrastructureAutomationSecretAccess automation = automationProvider.getIfAvailable();
        String preferred = workingFieldCache.get(connectionId);
        List<String[]> attempts = new ArrayList<>();
        if ("apiKey".equals(preferred)) {
            attempts.add(new String[]{"apiKey", "API_KEY"});
            attempts.add(new String[]{"password", "BASIC"});
        } else {
            attempts.add(new String[]{"password", "BASIC"});
            attempts.add(new String[]{"apiKey", "API_KEY"});
        }

        BizException lastDenied = null;
        for (String[] attempt : attempts) {
            try {
                InfrastructureSecretVO secret = connectionService.reveal(connectionId, attempt[0]);
                item.setPassword(secret == null ? null : secret.getValue());
                item.setAuthType(attempt[1]);
                workingFieldCache.put(connectionId, attempt[0]);
                return item;
            } catch (BizException denied) {
                lastDenied = denied;
                if (automation == null) {
                    continue;
                }
                try {
                    InfrastructureSecretVO secret = automation.revealForAutomation(connectionId, attempt[0]);
                    item.setPassword(secret == null ? null : secret.getValue());
                    item.setAuthType(attempt[1]);
                    workingFieldCache.put(connectionId, attempt[0]);
                    return item;
                } catch (BizException deniedByAutomation) {
                    lastDenied = deniedByAutomation;
                }
            }
        }
        return skip(connection, "凭据交付受限:" + (lastDenied == null ? "未知" : lastDenied.getMessage()));
    }

    private EsConnectionSyncItem skip(InfrastructureConnectionVO connection, String reason) {
        String name = !blank(connection.getDisplayName()) ? connection.getDisplayName().trim()
                : !blank(connection.getDataId()) ? connection.getDataId()
                : String.valueOf(connection.getConnectionId());
        // 这一行是排查「为什么某集群没同步」的唯一入口；不含凭据
        log.info("[InfraSync] 跳过 {}（{}）：{}", name, connection.getConnectionId(), reason);
        EsConnectionSyncItem item = new EsConnectionSyncItem();
        item.setConnectionId(connection.getConnectionId());
        item.setDisplayName(name);
        item.setEnv(connection.getEnvironment());
        item.setSkipReason(reason);
        return item;
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
